package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Comparator;

public final class MigrationApprovalServiceTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-approval-");
        try {
            Files.writeString(root.resolve("up.sql"), "CREATE TABLE clientes(id INT PRIMARY KEY);\n");
            Files.writeString(root.resolve("verify.sql"), "SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='CLIENTES';\n");
            Files.writeString(root.resolve("down.sql"), "DROP TABLE clientes;\n");
            Files.writeString(root.resolve("metadata.json"), "{\"format\":\"adisdb-migration-v1\",\"source\":\"database-devops\",\"requiresApproval\":true}\n");
            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_approval;DB_CLOSE_DELAY=-1")) {
                var evidence = MigrationSandboxService.run(DatabaseType.H2,
                        () -> new MigrationSandboxService.SandboxTarget(DatabaseType.H2, "test", "approval", true, connection,
                                new MigrationSandboxService.IsolationEvidence("h2-memory", "run-approval", "approval", true, true)),
                        root, () -> false);
                if (!evidence.success()) throw new AssertionError("Sandbox evidence was not successful");
                MigrationApprovalService.Approval approval = MigrationApprovalService.write(root, evidence);
                if (!Files.isRegularFile(root.resolve("approval.json"))) throw new AssertionError("approval.json missing");
                if (!MigrationApprovalService.read(root).approvalHash().equals(approval.approvalHash())) throw new AssertionError("approval.json could not be read");
                if (MigrationApprovalService.validateForDeployment(root, DatabaseType.H2) != null) throw new AssertionError("Valid approval was rejected");
                if (!MigrationApprovalService.matches(approval, root, evidence)) throw new AssertionError("Approval did not match original artifact");
                Files.writeString(root.resolve("up.sql"), "CREATE TABLE clientes(id BIGINT PRIMARY KEY);\n");
                if (MigrationApprovalService.matches(approval, root, evidence)) throw new AssertionError("Approval survived artifact mutation");
                if (MigrationApprovalService.validateForDeployment(root, DatabaseType.H2) == null) throw new AssertionError("Mutated approval was accepted");
            }
        } finally {
            try (var files = Files.walk(root)) { for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file); }
        }
        System.out.println("MigrationApprovalServiceTest: OK (hash binding and invalidation)");
    }
}
