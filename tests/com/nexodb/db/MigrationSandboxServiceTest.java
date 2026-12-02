package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real isolated H2 lab for the migration sandbox contract. */
public final class MigrationSandboxServiceTest {
    public static void main(String[] args) throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-sandbox-artifact-");
        try {
            Files.writeString(artifact.resolve("up.sql"),
                    "CREATE TABLE clientes(id INT PRIMARY KEY, nombre VARCHAR(100));\n"
                            + "INSERT INTO clientes VALUES (1, 'Ana');\n");
            Files.writeString(artifact.resolve("verify.sql"), "SELECT COUNT(*) FROM clientes;\n");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE clientes;\n");
            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox;DB_CLOSE_DELAY=-1")) {
                var progress = new java.util.ArrayList<MigrationSandboxService.Progress>();
                MigrationSandboxService.Evidence evidence = MigrationSandboxService.run(
                        DatabaseType.H2,
                        () -> target("h2:adisdb_sandbox", connection),
                        artifact, () -> false, progress::add);
                equal(true, evidence.success());
                equal(true, evidence.verifyPassed());
                equal(true, evidence.cleanupSucceeded());
                equal(true, evidence.recovered());
                equal(MigrationSandboxService.RollbackClass.COMPENSATING, evidence.rollbackClass());
                equal(2, evidence.appliedStatements());
                equal(1, evidence.verifyStatements());
                equal(1, evidence.assertions().size());
                equal(true, evidence.assertions().get(0).passed());
                equal("h2-memory", evidence.isolationProvider());
                equal("run-h2:adisdb_sandbox", evidence.isolationRunId());
                equal(1, evidence.cleanupStatements());
                if (progress.size() < 4) throw new AssertionError("Missing sandbox progress events");
                try (var check = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox;DB_CLOSE_DELAY=-1");
                     var tables = check.getMetaData().getTables(null, null, "CLIENTES", new String[]{"TABLE"})) {
                    if (tables.next()) throw new AssertionError("down.sql did not clean the isolated target");
                }
            }

            Path generatedRoot = Files.createTempDirectory("adisdb-generated-artifact-");
            try {
                var generated = MigrationArtifactService.write(generatedRoot, "1", "crear_clientes",
                        "CREATE TABLE clientes(id INT PRIMARY KEY);", "DROP TABLE clientes;",
                        DatabaseType.H2, "test");
                String verifySql = Files.readString(generated.verify());
                if (!verifySql.contains("INFORMATION_SCHEMA.TABLES")) throw new AssertionError("Generated verify.sql did not inspect the table catalog");
                try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_generated;DB_CLOSE_DELAY=-1")) {
                    var evidence = MigrationSandboxService.run(DatabaseType.H2,
                            () -> target("generated", connection),
                            generated.up().getParent(), () -> false);
                    equal(true, evidence.success());
                    equal(true, evidence.recovered());
                }
            } finally {
                try (var files = Files.walk(generatedRoot)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
                }
            }

            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox_rejected;DB_CLOSE_DELAY=-1")) {
                boolean rejected = false;
                try {
                    MigrationSandboxService.run(DatabaseType.H2,
                            () -> new MigrationSandboxService.SandboxTarget(DatabaseType.H2, "test", "not-isolated", false, connection,
                                    new MigrationSandboxService.IsolationEvidence("h2", "run-rejected", "not-isolated", true, true)),
                            artifact, () -> false);
                } catch (IllegalArgumentException expected) { rejected = true; }
                equal(true, rejected);
            }

            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox_production;DB_CLOSE_DELAY=-1")) {
                boolean rejected = false;
                try {
                    MigrationSandboxService.run(DatabaseType.H2,
                            () -> target("prod", "production", connection),
                            artifact, () -> false);
                } catch (IllegalArgumentException expected) { rejected = true; }
                equal(true, rejected);
            }

            String redacted = MigrationSandboxService.redactJdbcUrl(
                    "jdbc:postgresql://user:super-secret@db.example/app?password=top-secret&ssl=true&token=abc");
            if (redacted.contains("super-secret") || redacted.contains("top-secret") || redacted.contains("abc"))
                throw new AssertionError("Sandbox evidence leaked a credential: " + redacted);
            if (!redacted.contains("<redacted>")) throw new AssertionError("Credential redaction marker missing");

            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox_cancel;DB_CLOSE_DELAY=-1")) {
                AtomicBoolean cancel = new AtomicBoolean(true);
                var evidence = MigrationSandboxService.run(DatabaseType.H2,
                        () -> target("cancel", connection),
                        artifact, cancel::get);
                equal(true, evidence.cancelled());
                equal(false, evidence.success());
            }

            Path failing = Files.createTempDirectory("adisdb-sandbox-failing-");
            try (var connection = DriverManager.getConnection("jdbc:h2:mem:adisdb_sandbox_failing;DB_CLOSE_DELAY=-1")) {
                Files.writeString(failing.resolve("up.sql"), "CREATE TABLE clientes(id INT PRIMARY KEY);\n");
                Files.writeString(failing.resolve("verify.sql"), "SELECT 1;\nSELECT 1 WHERE 1=0;\n");
                Files.writeString(failing.resolve("down.sql"), "DROP TABLE clientes;\n");
                var evidence = MigrationSandboxService.run(DatabaseType.H2,
                        () -> target("verify-failure", connection),
                        failing, () -> false);
                equal(false, evidence.success());
                equal(false, evidence.verifyPassed());
                equal(2, evidence.assertions().size());
                equal(true, evidence.assertions().get(0).passed());
                equal(false, evidence.assertions().get(1).passed());
                equal(true, evidence.cleanupSucceeded());
                equal(true, evidence.recovered());
            } finally {
                try (var files = Files.walk(failing)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
                }
            }
        } finally {
            try (var files = Files.walk(artifact)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println("MigrationSandboxServiceTest: OK (aislamiento H2, verify, limpieza y cancelación)");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " got " + actual);
    }

    private static MigrationSandboxService.SandboxTarget target(String identity, java.sql.Connection connection) {
        return target(identity, "test", connection);
    }

    private static MigrationSandboxService.SandboxTarget target(String identity, String environment, java.sql.Connection connection) {
        return new MigrationSandboxService.SandboxTarget(DatabaseType.H2, environment, identity, true, connection,
                new MigrationSandboxService.IsolationEvidence("h2-memory", "run-" + identity, identity, true, true));
    }
}
