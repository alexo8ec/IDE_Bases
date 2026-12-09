package com.nexodb.update;

import com.nexodb.util.AtomicProperties;
import com.nexodb.util.Json;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Opt-in channel trust anchored in an independently provisioned Ed25519 public key. */
final class SignedUpdateManifest {
    static final String KEY_PROPERTY = "nexodb.updateTrustedKey";
    static final int MAX_PROOF_BYTES = 16 * 1024;
    private static final Duration MAX_VALIDITY = Duration.ofDays(30);

    private SignedUpdateManifest() {}

    static URI proofUri(URI channel) {
        if (channel.getRawQuery() != null || channel.getRawFragment() != null || channel.getUserInfo() != null)
            throw new SecurityException("El canal firmado requiere una dirección fija sin parámetros.");
        return URI.create(channel.toASCIIString() + ".proof");
    }

    static byte[] sign(URI channel, byte[] manifest, long sequence, Instant issued, Instant expires,
                       PrivateKey privateKey, PublicKey publicKey) throws Exception {
        proofUri(channel);
        if (sequence < 1) throw new IllegalArgumentException("La secuencia debe ser positiva.");
        if (!expires.isAfter(issued) || expires.isAfter(issued.plus(MAX_VALIDITY)))
            throw new IllegalArgumentException("La vigencia debe ser positiva y de hasta 30 días.");
        byte[] payload = Json.stringify(Map.of("format", "adisdb-update-v1", "channel", channel.toASCIIString(),
                "issued", issued.toString(), "expires", expires.toString(), "sequence", sequence,
                "length", manifest.length, "sha256", hash(manifest))).getBytes(StandardCharsets.UTF_8);
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(privateKey);
        signer.update(payload);
        byte[] signature = signer.sign();
        signer.initVerify(publicKey);
        signer.update(payload);
        if (!signer.verify(signature)) throw new SecurityException("Las claves privada y pública no corresponden.");
        var encoder = Base64.getEncoder();
        return (Json.stringify(Map.of("payload", encoder.encodeToString(payload),
                "signature", encoder.encodeToString(signature))) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    static UpdateService.UpdateInfo verify(URI channel, byte[] manifest, byte[] proof, Path publicKey,
                                           Path stateDirectory, Clock clock) throws Exception {
        byte[] key;
        try (var input = Files.newInputStream(publicKey)) {
            key = input.readNBytes(1025);
        }
        if (key.length > 1024 || proof.length > MAX_PROOF_BYTES)
            throw new SecurityException("La clave o la prueba de firma supera el tamaño permitido.");
        var envelope = Json.object(new String(proof, StandardCharsets.UTF_8));
        var decoder = Base64.getDecoder();
        byte[] payload = decoder.decode(field(envelope, "payload"));
        byte[] signature = decoder.decode(field(envelope, "signature"));
        var verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(key)));
        verifier.update(payload);
        if (!verifier.verify(signature)) throw new SecurityException("La firma del manifiesto no coincide con la clave de confianza.");

        var metadata = Json.object(new String(payload, StandardCharsets.UTF_8));
        String channelId = channel.toASCIIString();
        if (!"adisdb-update-v1".equals(field(metadata, "format")) || !channelId.equals(field(metadata, "channel")))
            throw new SecurityException("La firma pertenece a otro canal o formato de AdisDB.");
        Instant now = clock.instant();
        Instant issued = Instant.parse(field(metadata, "issued"));
        Instant expires = Instant.parse(field(metadata, "expires"));
        if (issued.isAfter(now) || !expires.isAfter(now) || expires.isAfter(issued.plus(MAX_VALIDITY)))
            throw new SecurityException("Los metadatos de actualización están fuera de su periodo de vigencia.");
        long sequence = integer(metadata, "sequence");
        if (sequence < 1 || integer(metadata, "length") != manifest.length || !hash(manifest).equals(field(metadata, "sha256")))
            throw new SecurityException("El manifiesto no coincide con los metadatos firmados.");

        var update = UpdateService.parseManifest(new String(manifest, StandardCharsets.UTF_8));
        if (UpdateService.isNewer(UpdateService.CURRENT_VERSION, update.version()))
            throw new SecurityException("El canal firmado ofrece una versión anterior a la instalada.");
        if (!"file".equalsIgnoreCase(channel.getScheme())) {
            com.nexodb.util.SecureDownload.validate(URI.create(update.downloadUrl()));
        }
        recordVersion(stateDirectory, hash(channelId.getBytes(StandardCharsets.UTF_8)), sequence, hash(payload), update.version());
        return update;
    }

    // Synchronize threads in this process and lock across running copies of AdisDB.
    private static synchronized void recordVersion(Path directory, String channel, long sequence, String proofHash,
                                                   String version) throws IOException {
        Files.createDirectories(directory);
        Path state = directory.resolve(channel + ".properties");
        try (var file = FileChannel.open(directory.resolve(channel + ".lock"), CREATE, WRITE);
             var lock = file.lock()) {
            if (Files.exists(state)) {
                Properties previous = AtomicProperties.read(state);
                long highest = Long.parseLong(previous.getProperty("sequence", ""));
                String lastHash = previous.getProperty("proofHash", "");
                String lastVersion = previous.getProperty("version", "");
                if (highest < 1 || !lastHash.matches("[0-9a-f]{64}") || lastVersion.isBlank()
                        || sequence < highest || (sequence == highest && !lastHash.equals(proofHash))
                        || UpdateService.isNewer(lastVersion, version))
                    throw new SecurityException("El canal firmado repitió o retrocedió los metadatos aceptados.");
                if (sequence == highest) return;
            }
            var next = new Properties();
            next.setProperty("sequence", Long.toString(sequence));
            next.setProperty("proofHash", proofHash);
            next.setProperty("version", version);
            AtomicProperties.write(state, next);
        }
    }

    private static String field(Map<String, Object> fields, String name) {
        if (fields.get(name) instanceof String value) return value;
        throw new SecurityException("La prueba de firma carece de un campo válido: " + name);
    }

    private static long integer(Map<String, Object> fields, String name) {
        if (fields.get(name) instanceof BigDecimal value) return value.longValueExact();
        throw new SecurityException("La prueba de firma carece de un número válido: " + name);
    }

    private static String hash(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}
