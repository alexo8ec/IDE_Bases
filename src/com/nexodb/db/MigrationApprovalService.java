package com.nexodb.db;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nexodb.model.DatabaseType;

/** Creates a review approval bound to the exact migration artifact and sandbox evidence. */
public final class MigrationApprovalService {
    public record Approval(String approvalHash, String artifactHash, String engine, String environment,
                           String identity, String isolationRunId, String initialFingerprint,
                           String finalFingerprint, Instant approvedAt) {
        /** Backwards-compatible constructor for callers that only need the approval context. */
        public Approval(String approvalHash, String artifactHash, String engine, String environment,
                        String identity, String isolationRunId, Instant approvedAt) {
            this(approvalHash, artifactHash, engine, environment, identity, isolationRunId, "", "", approvedAt);
        }
    }

    private MigrationApprovalService() {}

    public static Approval write(Path artifactFolder, MigrationSandboxService.Evidence evidence) throws Exception {
        return write(artifactFolder, evidence, null);
    }

    public static Approval write(Path artifactFolder, MigrationSandboxService.Evidence evidence, String expectedHash) throws Exception {
        Objects.requireNonNull(artifactFolder, "artifactFolder");
        Objects.requireNonNull(evidence, "evidence");
        if (!evidence.success()) throw new IllegalArgumentException("Solo se puede aprobar un sandbox exitoso.");
        Path root = artifactFolder.toAbsolutePath().normalize();
        String artifactHash = artifactHash(root);
        if (expectedHash != null && !expectedHash.equals(artifactHash)) {
            throw new IllegalArgumentException("El artefacto cambió después del ensayo. Vuelve a ejecutarlo.");
        }
        Instant approvedAt = Instant.now();
        String payload = payload(artifactHash, evidence);
        String approvalHash = sha256(payload);
        String json = "{\n" +
                "  \"format\": \"adisdb-approval-v1\",\n" +
                "  \"approvalHash\": \"" + approvalHash + "\",\n" +
                "  \"artifactHash\": \"" + artifactHash + "\",\n" +
                "  \"engine\": \"" + json(evidence.type().name()) + "\",\n" +
                "  \"environment\": \"" + json(evidence.environment()) + "\",\n" +
                "  \"identity\": \"" + json(evidence.identity()) + "\",\n" +
                "  \"isolationRunId\": \"" + json(evidence.isolationRunId()) + "\",\n" +
                "  \"initialFingerprint\": \"" + json(Objects.toString(evidence.initialFingerprint(), "")) + "\",\n" +
                "  \"finalFingerprint\": \"" + json(Objects.toString(evidence.finalFingerprint(), "")) + "\",\n" +
                "  \"approvedAt\": \"" + approvedAt + "\"\n" +
                "}\n";
        Path target = root.resolve("approval.json");
        Path temporary = root.resolve("approval.json.tmp");
        Files.writeString(temporary, json, StandardCharsets.UTF_8);
        try { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (java.nio.file.AtomicMoveNotSupportedException unsupported) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
        return new Approval(approvalHash, artifactHash, evidence.type().name(), evidence.environment(),
                evidence.identity(), evidence.isolationRunId(), Objects.toString(evidence.initialFingerprint(), ""),
                Objects.toString(evidence.finalFingerprint(), ""), approvedAt);
    }

    /** Returns the digest of the files that affect the approval; approval.json is excluded deliberately. */
    public static String artifactHash(Path artifactFolder) throws Exception {
        Path root = artifactFolder.toAbsolutePath().normalize();
        StringBuilder content = new StringBuilder();
        for (String name : new String[]{"up.sql", "down.sql", "verify.sql", "metadata.json"}) {
            Path file = root.resolve(name);
            if (Files.isRegularFile(file)) content.append(name).append('\n').append(BackupCatalog.sha256(file)).append('\n');
        }
        if (!Files.isRegularFile(root.resolve("up.sql")) || !Files.isRegularFile(root.resolve("verify.sql")))
            throw new java.io.IOException("El artefacto debe contener up.sql y verify.sql.");
        return sha256(content.toString());
    }

    public static boolean matches(Approval approval, Path artifactFolder, MigrationSandboxService.Evidence evidence) throws Exception {
        if (approval == null || evidence == null || !evidence.success()) return false;
        String artifactHash = artifactHash(artifactFolder);
        return approval.artifactHash().equals(artifactHash)
                && approval.engine().equals(evidence.type().name())
                && approval.environment().equals(evidence.environment())
                && approval.identity().equals(evidence.identity())
                && approval.isolationRunId().equals(evidence.isolationRunId())
                && approval.approvalHash().equals(sha256(payload(artifactHash, evidence)));
    }

    /** Reads the approval written beside a DevOps migration artifact. */
    public static Approval read(Path artifactFolder) throws Exception {
        Path file = artifactFolder.toAbsolutePath().normalize().resolve("approval.json");
        if (!Files.isRegularFile(file)) throw new java.io.IOException("No existe approval.json en el artefacto.");
        String json = Files.readString(file, StandardCharsets.UTF_8);
        String format = value(json, "format");
        if (!"adisdb-approval-v1".equals(format)) throw new java.io.IOException("Formato de aprobación no compatible.");
        String approvedAt = value(json, "approvedAt");
        return new Approval(value(json, "approvalHash"), value(json, "artifactHash"), value(json, "engine"),
                value(json, "environment"), value(json, "identity"), value(json, "isolationRunId"),
                value(json, "initialFingerprint"), value(json, "finalFingerprint"), Instant.parse(approvedAt));
    }

    /**
     * Validates the approval at the deployment boundary. Legacy migration files are
     * intentionally allowed; only artifacts marked by Database DevOps require this gate.
     */
    public static String validateForDeployment(Path artifactFolder, DatabaseType expectedType) {
        try {
            Path root = artifactFolder.toAbsolutePath().normalize();
            if (!isProtectedArtifact(root)) return null;
            Approval approval = read(root);
            if (expectedType != null && !expectedType.name().equalsIgnoreCase(approval.engine()))
                return "El motor aprobado (" + approval.engine() + ") no coincide con el destino (" + expectedType.name() + ").";
            String actualArtifact = artifactHash(root);
            if (!actualArtifact.equalsIgnoreCase(approval.artifactHash()))
                return "El artefacto cambió después de ser aprobado; vuelve a ejecutar el sandbox.";
            String expectedApproval = sha256(payload(approval.artifactHash(), approval.engine(), approval.environment(),
                    approval.identity(), approval.isolationRunId(), approval.initialFingerprint(), approval.finalFingerprint()));
            if (!expectedApproval.equalsIgnoreCase(approval.approvalHash()))
                return "approval.json no supera la verificación de integridad.";
            return null;
        } catch (Exception error) {
            return error.getMessage() == null ? "No se pudo validar approval.json." : error.getMessage();
        }
    }

    public static boolean isProtectedArtifact(Path artifactFolder) {
        try {
            Path metadata = artifactFolder.toAbsolutePath().normalize().resolve("metadata.json");
            if (!Files.isRegularFile(metadata)) return false;
            String text = Files.readString(metadata, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            return Pattern.compile("\\\"requiresapproval\\\"\\s*:\\s*true", Pattern.CASE_INSENSITIVE).matcher(text).find()
                    || text.contains("database-devops")
                    || text.contains("visual-schema-comparison")
                    || text.contains("adisdb-migration-v1");
        } catch (Exception ignored) {
            // A metadata file that cannot be read must fail closed: it may be a
            // protected DevOps artifact whose approval cannot be verified.
            return true;
        }
    }

    private static String value(String json, String key) throws java.io.IOException {
        Matcher matcher = Pattern.compile("\\\"" + Pattern.quote(key) + "\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)\\\"").matcher(json);
        if (!matcher.find()) throw new java.io.IOException("Falta el campo " + key + " en approval.json.");
        return unescape(matcher.group(1));
    }

    private static String unescape(String value) {
        return value.replace("\\\\", "\\").replace("\\\"", "\"").replace("\\r", "\r").replace("\\n", "\n");
    }

    private static String payload(String artifactHash, MigrationSandboxService.Evidence evidence) {
        return payload(artifactHash, evidence.type().name(), evidence.environment(), evidence.identity(),
                evidence.isolationRunId(), Objects.toString(evidence.initialFingerprint(), ""),
                Objects.toString(evidence.finalFingerprint(), ""));
    }

    private static String payload(String artifactHash, String engine, String environment, String identity,
                                  String isolationRunId, String initialFingerprint, String finalFingerprint) {
        return "adisdb-approval-v1\n" + artifactHash + "\n" + engine + "\n"
                + environment + "\n" + identity + "\n" + isolationRunId + "\n"
                + initialFingerprint + "\n" + finalFingerprint + "\n";
    }

    private static String json(String value) { return Objects.toString(value, "").replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n"); }
    private static String sha256(String value) throws Exception { return sha256(value.getBytes(StandardCharsets.UTF_8)); }
    private static String sha256(byte[] value) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
}
