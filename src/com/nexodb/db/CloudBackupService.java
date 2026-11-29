package com.nexodb.db;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;

/**
 * Cloud transfer for verified SQL backups. It intentionally uses ordinary HTTPS
 * PUT/GET endpoints so it works with S3-compatible pre-signed URLs, WebDAV
 * gateways and internal object-storage proxies without bundling cloud SDKs.
 * Credentials are supplied only for the current operation and are never
 * written to task files or logs.
 */
public final class CloudBackupService {
    public record TransferResult(Path file, URI endpoint, long bytes, String sha256, String detail) {}
    public record RestoreCheck(boolean valid, String detail, long bytes, String sha256, long statements, long destructive) {}

    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(30);
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private CloudBackupService() {}

    public static TransferResult upload(Path backup, URI endpoint, char[] bearerToken) throws Exception {
        Path source = requireFile(backup);
        URI target = requireEndpoint(endpoint);
        String sha = sha256(source);
        HttpRequest.Builder request = HttpRequest.newBuilder(target)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/sql")
                .header("X-AdisDB-SHA256", sha)
                .header("X-AdisDB-Bytes", Long.toString(Files.size(source)))
                .PUT(HttpRequest.BodyPublishers.ofFile(source));
        bearer(request, bearerToken);
        HttpResponse<Void> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.discarding());
        requireSuccess(response.statusCode(), "subir el respaldo");
        return new TransferResult(source, target, Files.size(source), sha, "Respaldo subido y verificado localmente.");
    }

    public static TransferResult download(URI endpoint, Path destination, char[] bearerToken, String expectedSha256) throws Exception {
        URI target = requireEndpoint(endpoint);
        Path output = Objects.requireNonNull(destination, "destination").toAbsolutePath().normalize();
        Path parent = output.getParent();
        if (parent == null) throw new IOException("La ruta de restauración no tiene una carpeta válida.");
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".adisdb-cloud-", ".part");
        boolean moved = false;
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(target).timeout(REQUEST_TIMEOUT).GET();
            bearer(request, bearerToken);
            HttpResponse<Path> response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofFile(temporary));
            requireSuccess(response.statusCode(), "descargar el respaldo");
            String actual = sha256(temporary);
            String header = response.headers().firstValue("X-AdisDB-SHA256").orElse("").trim();
            String expected = expectedSha256 == null || expectedSha256.isBlank() ? header : expectedSha256.trim().toLowerCase();
            if (!expected.isBlank() && !expected.matches("[0-9a-f]{64}")) throw new IOException("El SHA-256 cloud no tiene un formato válido.");
            if (!expected.isBlank() && !actual.equalsIgnoreCase(expected)) throw new IOException("El respaldo descargado no coincide con su SHA-256.");
            Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            moved = true;
            return new TransferResult(output, target, Files.size(output), actual, expected.isBlank() ? "Descarga completa; el endpoint no publicó SHA-256." : "Descarga completa y SHA-256 verificado.");
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    /** Verifies the cloud copy before a user chooses a live database restore. */
    public static RestoreCheck restoreTest(Path backup) {
        try {
            Path file = requireFile(backup);
            BackupCatalog.Verification catalog = BackupCatalog.verify(file);
            boolean hasManifest = Files.isRegularFile(BackupCatalog.manifest(file));
            if (hasManifest && !catalog.valid()) return new RestoreCheck(false, catalog.detail(), catalog.size(), catalog.sha256(), 0, 0);
            SqlImportService.Analysis analysis = SqlImportService.analyze(file, new SqlTransferControl());
            String detail = hasManifest ? "El respaldo se puede leer y analizar sin ejecutar SQL." : "El SQL se puede leer y analizar; el destino cloud no incluyó manifiesto lateral.";
            return new RestoreCheck(true, detail, analysis.bytes(), analysis.sha256(), analysis.statements(), analysis.destructive());
        } catch (Exception error) {
            Throwable cause = error;
            while (cause.getCause() != null) cause = cause.getCause();
            return new RestoreCheck(false, Objects.toString(cause.getMessage(), cause.toString()), 0, "", 0, 0);
        }
    }

    private static Path requireFile(Path file) throws IOException {
        Path value = Objects.requireNonNull(file, "backup").toAbsolutePath().normalize();
        if (!Files.isRegularFile(value)) throw new IOException("No existe el archivo de respaldo: " + value);
        return value;
    }

    private static URI requireEndpoint(URI endpoint) {
        URI value = Objects.requireNonNull(endpoint, "endpoint");
        String scheme = Objects.toString(value.getScheme(), "").toLowerCase();
        if (!scheme.equals("https") && !scheme.equals("http")) throw new IllegalArgumentException("El destino cloud debe usar HTTPS.");
        if (value.getUserInfo() != null) throw new IllegalArgumentException("No incluyas usuario o contraseña en la URL cloud.");
        if (value.getHost() == null || value.getHost().isBlank()) throw new IllegalArgumentException("El destino cloud no tiene un host válido.");
        if (scheme.equals("http") && !Set.of("localhost", "127.0.0.1", "::1").contains(value.getHost().toLowerCase())) throw new IllegalArgumentException("El destino cloud debe usar HTTPS; HTTP solo se permite para pruebas locales.");
        return value;
    }

    private static void bearer(HttpRequest.Builder request, char[] token) {
        if (token == null || token.length == 0) return;
        String value = new String(token);
        try { request.header("Authorization", "Bearer " + value); }
        finally { value = ""; }
    }

    private static void requireSuccess(int status, String operation) throws IOException {
        if (status < 200 || status >= 300) throw new IOException("El servidor cloud rechazó " + operation + " (HTTP " + status + ").");
    }

    static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) if (read > 0) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
