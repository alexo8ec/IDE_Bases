package com.nexodb.update;

import com.nexodb.util.Json;
import com.nexodb.util.SecureDownload;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Map;

/** Offline signing tool for administrators of an AdisDB update channel. */
public final class UpdateManifestSigner {
    private UpdateManifestSigner() {}

    public static void main(String[] args) {
        if (args.length != 7) {
            System.err.println("UpdateManifestSigner <manifest> <channel-url> <sequence> <days> <private-pkcs8.der> <public-spki.der> <proof>");
            System.exit(2);
        }
        try {
            var keys = KeyFactory.getInstance("Ed25519");
            byte[] material = readBounded(Path.of(args[4]), 1024);
            PrivateKey signer;
            try {
                signer = keys.generatePrivate(new PKCS8EncodedKeySpec(material));
            } finally {
                Arrays.fill(material, (byte) 0);
            }
            var trusted = keys.generatePublic(new X509EncodedKeySpec(readBounded(Path.of(args[5]), 1024)));
            Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            Instant expires = issued.plus(Long.parseLong(args[3]), ChronoUnit.DAYS);
            var output = Path.of(args[6]);
            writeProof(Path.of(args[0]), URI.create(args[1]), Long.parseLong(args[2]), issued, expires,
                    signer, trusted, output);
            System.out.println("Firma Ed25519 verificada. Prueba creada en " + output);
        } catch (Exception failure) {
            System.err.println("No se pudo firmar el manifiesto. " + failure.getMessage());
            System.exit(1);
        }
    }

    static void writeProof(Path manifest, URI channel, long sequence, Instant issued, Instant expires,
                           PrivateKey signer, PublicKey trusted, Path output) throws Exception {
        URI canonical = UpdateService.canonicalManifestUri(channel);
        boolean local = "file".equalsIgnoreCase(canonical.getScheme());
        if (!local) SecureDownload.validate(canonical);
        byte[] bytes = readBounded(manifest, (int) UpdateService.MAX_MANIFEST_BYTES);
        String json = new String(bytes, StandardCharsets.UTF_8);
        var root = Json.object(json);
        if (root.containsKey("platforms")) {
            if (!(root.get("platforms") instanceof Map<?, ?> platforms) || platforms.isEmpty())
                throw new IllegalArgumentException("El manifiesto no enumera paquetes válidos.");
            for (Object key : platforms.keySet()) validateAsset(json, (String) key, local);
        } else {
            validateAsset(json, "windows-x64", local);
        }
        byte[] proof = SignedUpdateManifest.sign(canonical, bytes, sequence, issued, expires, signer, trusted);
        Path destination = output.toAbsolutePath();
        Path staging = Files.createTempFile(destination.getParent(), ".adisdb-proof-", ".tmp");
        try {
            Files.write(staging, proof);
            Files.move(staging, destination);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static void validateAsset(String json, String platform, boolean local) {
        var asset = UpdateService.parseManifest(json, platform);
        if (!local) SecureDownload.validate(URI.create(asset.downloadUrl()));
    }

    private static byte[] readBounded(Path file, int limit) throws IOException {
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) {
                Arrays.fill(bytes, (byte) 0);
                throw new IOException("El archivo supera el tamaño permitido.");
            }
            return bytes;
        }
    }
}
