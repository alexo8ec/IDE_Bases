package com.nexodb.db;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

/** Creates a review approval bound to the exact migration artifact and sandbox evidence. */
public final class MigrationApprovalService {
    public record Approval(String approvalHash, String artifactHash, String engine, String environment,
                           String identity, String isolationRunId, Instant approvedAt) {}

    private MigrationApprovalService() {}

    public static Approval write(Path artifactFolder, MigrationSandboxService.Evidence evidence) throws Exception {
        Objects.requireNonNull(artifactFolder, "artifactFolder");
        Objects.requireNonNull(evidence, "evidence");
        if (!evidence.success()) throw new IllegalArgumentException("Solo se puede aprobar un sandbox exitoso.");
        Path root = artifactFolder.toAbsolutePath().normalize();
        String artifactHash = artifactHash(root);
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
                evidence.identity(), evidence.isolationRunId(), approvedAt);
    }

    /** Returns the digest of the files that affect the approval; approval.json is excluded deliberately. */
    public static String artifactHash(Path artifactFolder) throws Exception {
        Path root = artifactFolder.toAbsolutePath().normalize();
        StringBuilder content = new StringBuilder();
        for (String name : new String[]{"up.sql", "down.sql", "verify.sql", "metadata.json"}) {
            Path file = root.resolve(name);
            if (Files.isRegularFile(file)) content.append(name).append('\n').append(sha256(Files.readAllBytes(file))).append('\n');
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

    private static String payload(String artifactHash, MigrationSandboxService.Evidence evidence) {
        return "adisdb-approval-v1\n" + artifactHash + "\n" + evidence.type().name() + "\n"
                + evidence.environment() + "\n" + evidence.identity() + "\n" + evidence.isolationRunId() + "\n"
                + Objects.toString(evidence.initialFingerprint(), "") + "\n"
                + Objects.toString(evidence.finalFingerprint(), "") + "\n";
    }

    private static String json(String value) { return Objects.toString(value, "").replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n"); }
    private static String sha256(String value) throws Exception { return sha256(value.getBytes(StandardCharsets.UTF_8)); }
    private static String sha256(byte[] value) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
}
