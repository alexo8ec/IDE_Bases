package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** Verifies provider selection without starting containers. */
public final class SandboxProvidersTest {
    public static void main(String[] args) throws Exception {
        require(SandboxProviders.dockerCompose(DatabaseType.MYSQL) != null, "MySQL provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MARIADB) != null, "MariaDB provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.POSTGRESQL) != null, "PostgreSQL provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.SQLSERVER) != null, "SQL Server provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.ORACLE) != null, "Oracle provider missing");
        require(SandboxProviders.sqliteFile("test") != null, "SQLite provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MONGODB) == null, "MongoDB must not accept SQL migrations");
        verifySqliteLifecycle();
        verifySqliteRollback();
        Path temporaryLabs = Files.createTempDirectory("adisdb-provider-test-");
        String previous = System.getProperty("adisdb.labs.dir");
        try {
            System.setProperty("adisdb.labs.dir", temporaryLabs.toString());
            Path prepared = SandboxProviders.prepareLabsForTesting();
            require(Files.isRegularFile(prepared.resolve("docker-compose.yml")), "Compose template was not prepared");
            require(Files.isRegularFile(prepared.resolve(".env")), "Lab credentials were not generated");
            require(Files.readString(prepared.resolve(".env")).contains("MYSQL_PASSWORD="), "Generated credentials are incomplete");
        } finally {
            if (previous == null) System.clearProperty("adisdb.labs.dir"); else System.setProperty("adisdb.labs.dir", previous);
            try (var files = Files.walk(temporaryLabs)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println("SandboxProvidersTest: OK (real-engine provider selection)");
    }

    private static void verifySqliteLifecycle() throws Exception {
        MigrationSandboxService.SandboxTarget target = SandboxProviders.sqliteFile("sqlite-regression").open();
        try {
            require(target.isolated() && !target.connection().isClosed(),
                    "SQLite sandbox did not open an isolated connection");
            try (var statement = target.connection().createStatement(); var rows = statement.executeQuery("SELECT 1")) {
                require(rows.next() && rows.getInt(1) == 1, "SQLite sandbox did not execute a query");
            }
        } finally {
            target.close();
        }
        require(target.connection().isClosed(), "SQLite sandbox connection remained open");
    }

    private static void verifySqliteRollback() throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-sqlite-migration-");
        try {
            MigrationArtifactService.Artifact files = MigrationArtifactService.write(artifact, "1", "sqlite_lab",
                    "CREATE TABLE lab_item(id INTEGER PRIMARY KEY);", "DROP TABLE lab_item;",
                    DatabaseType.SQLITE, "fixture");
            var evidence = MigrationSandboxService.run(DatabaseType.SQLITE, SandboxProviders.sqliteFile("sqlite-rollback"),
                    files.up().getParent(), () -> false);
            require(evidence.success() && evidence.recovered(), "SQLite sandbox rollback failed: " + evidence.errors());
        } finally {
            try (var files = Files.walk(artifact)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
