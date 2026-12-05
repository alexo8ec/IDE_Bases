package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/** Verifies provider selection without starting containers. */
public final class SandboxProvidersTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 4 && "--local-sqlserver".equals(args[0])) {
            verifyLocalSqlServerRestore(args[1], args[2], Path.of(args[3]).toRealPath());
            return;
        }
        if (args.length == 2 && args[0].equals("--docker")) {
            verifyDockerLifecycle(DatabaseType.valueOf(args[1]));
            return;
        }
        require(SandboxProviders.dockerCompose(DatabaseType.MYSQL) != null, "MySQL provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MARIADB) != null, "MariaDB provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.POSTGRESQL) != null, "PostgreSQL provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.SQLSERVER) != null, "SQL Server provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.ORACLE) != null, "Oracle provider missing");
        require(SandboxProviders.sqliteFile("test") != null, "SQLite provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MONGODB) == null, "MongoDB must not accept SQL migrations");
        require(SandboxProviders.parsePublishedPort("127.0.0.1:49152\r\n") == 49152, "Compose port was not parsed");
        for (String invalid : new String[]{"0.0.0.0:3306", "127.0.0.1:0", "127.0.0.1:65536",
                "127.0.0.1:49152\n127.0.0.1:49153"}) {
            try {
                SandboxProviders.parsePublishedPort(invalid);
                throw new AssertionError("Invalid Compose endpoint accepted");
            } catch (java.io.IOException expected) { }
        }
        verifySqliteLifecycle();
        verifySqliteRollback();
        verifySqlitePromotion();
        Path temporaryLabs = Files.createTempDirectory("adisdb-provider-test-");
        String previous = System.getProperty("adisdb.labs.dir");
        try {
            System.setProperty("adisdb.labs.dir", temporaryLabs.toString());
            Path prepared = SandboxProviders.prepareLabsForTesting();
            String compose = Files.readString(prepared.resolve("docker-compose.yml"));
            require(compose.lines().filter(line -> line.strip().equals("host_ip: 127.0.0.1")).count() == 6,
                    "Every bundled service should listen on loopback");
            require(!compose.contains("published:"), "The bundled template should let Docker allocate host ports");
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

    private static void verifyDockerLifecycle(DatabaseType type) throws Exception {
        Path root = Files.createTempDirectory("adisdb-docker-test-");
        System.setProperty("adisdb.labs.dir", root.resolve("labs").toString());
        try {
            Path artifact = Files.createDirectory(root.resolve("migration"));
            Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE adisdb_probe(id INTEGER PRIMARY KEY);");
            Files.writeString(artifact.resolve("verify.sql"), "SELECT COUNT(*) FROM adisdb_probe;");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE adisdb_probe;");
            if (type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER) {
                String schema = type == DatabaseType.POSTGRESQL ? "public" : "dbo";
                String translated = RoutineTransfer.draft(DatabaseType.MYSQL, type, SchemaItem.Kind.FUNCTION,
                        "CREATE FUNCTION scale(value INT) RETURNS INT DETERMINISTIC NO SQL RETURN value * 2 + 1",
                        schema, "adisdb_probe_scale");
                Files.writeString(artifact.resolve("up.sql"), translated + "\nCREATE TABLE adisdb_probe(id INTEGER PRIMARY KEY);");
                Files.writeString(artifact.resolve("verify.sql"), "SELECT 1 WHERE " + schema + ".adisdb_probe_scale(3) = 7;");
                String signature = type == DatabaseType.POSTGRESQL ? "(INTEGER)" : "";
                Files.writeString(artifact.resolve("down.sql"), "DROP TABLE adisdb_probe;\nDROP FUNCTION "
                        + schema + ".adisdb_probe_scale" + signature + ";");
            }
            var factory = SandboxProviders.dockerCompose(type);
            require(factory != null, "Docker provider missing for " + type);
            var lifecycleFactory = type == DatabaseType.ORACLE ? oracleWithDefault(factory) : factory;
            var evidence = MigrationSandboxService.run(type, lifecycleFactory, artifact, () -> false);
            require(evidence.success() && evidence.recovered(), "The native migration failed: " + evidence);
            Files.writeString(artifact.resolve("verify.sql"), "SELECT id FROM adisdb_probe WHERE 1=0;");
            var rejected = MigrationSandboxService.run(type, lifecycleFactory, artifact, () -> false);
            require(!rejected.success() && !rejected.verifyPassed() && rejected.recovered(),
                    "Empty verification should fail and roll back: " + rejected);
            if (type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER) {
                try (var target = factory.open()) {
                    verifyNativeTransfer(type, target.connection());
                    if (type == DatabaseType.SQLSERVER) verifySqlServerRestore(target.connection(), root);
                }
            }
            if (type == DatabaseType.ORACLE) verifyOracleRestore(factory, root);
            System.out.println("Native sandbox verified: " + type + " · " + evidence.productVersion());
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static MigrationSandboxService.SandboxFactory oracleWithDefault(MigrationSandboxService.SandboxFactory factory) {
        return () -> {
            var target = factory.open();
            try (var sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE ADISDB_BASELINE (ID NUMBER(10) DEFAULT 7 NOT NULL)");
                return target;
            } catch (Exception error) {
                try (target) {
                    throw error;
                }
            }
        };
    }

    private static void verifyOracleRestore(MigrationSandboxService.SandboxFactory factory, Path root) throws Exception {
        Path backup = root.resolve("oracle-backup.sql");
        try (var origin = factory.open()) {
            var connection = origin.connection();
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE TABLE ADISDB_BACKUP_PROBE (ID NUMBER(10) PRIMARY KEY, LABEL VARCHAR2(80) DEFAULT 'pendiente', PAYLOAD RAW(16))");
                sql.execute("INSERT INTO ADISDB_BACKUP_PROBE VALUES(9,'Réplicá ñ',HEXTORAW('00FF'))");
            }
            var selected = PortableBackupService.objects(connection, "").stream()
                    .filter(object -> "ADISDB_BACKUP_PROBE".equals(object.name())).toList();
            var exported = PortableBackupService.write(connection, DatabaseType.ORACLE, "", selected,
                    new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, false, true, true),
                    backup, new SqlTransferControl(), ignored -> {});
            require(exported.rows() == 1, "Oracle backup should export exactly one row");
        }
        try (var destination = factory.open()) {
            var connection = destination.connection();
            var reviewed = SqlImportService.analyze(backup, DatabaseType.ORACLE, new SqlTransferControl());
            PortableBackupService.restore(connection, DatabaseType.ORACLE, reviewed, new SqlTransferControl(), ignored -> {});
            try (var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("SELECT DATA_TYPE, DATA_LENGTH FROM USER_TAB_COLUMNS "
                        + "WHERE TABLE_NAME='ADISDB_BACKUP_PROBE' AND COLUMN_NAME='PAYLOAD'")) {
                    require(rows.next() && "RAW".equals(rows.getString(1)) && rows.getInt(2) == 16 && !rows.next(),
                            "Oracle RAW length was not preserved");
                }
                try (var rows = sql.executeQuery("SELECT ID,LABEL,RAWTOHEX(PAYLOAD) FROM ADISDB_BACKUP_PROBE")) {
                    require(rows.next() && rows.getInt(1) == 9 && "Réplicá ñ".equals(rows.getString(2))
                            && "00FF".equals(rows.getString(3)) && !rows.next(), "Oracle restored data differs");
                }
                expectConstraintFailure(sql, "INSERT INTO ADISDB_BACKUP_PROBE(ID) VALUES(9)");
                sql.executeUpdate("INSERT INTO ADISDB_BACKUP_PROBE(ID) VALUES(10)");
                try (var rows = sql.executeQuery("SELECT LABEL FROM ADISDB_BACKUP_PROBE WHERE ID=10")) {
                    require(rows.next() && "pendiente".equals(rows.getString(1)), "Oracle column default was lost");
                }
            }
        }
    }

    static void verifyNativeTransfer(DatabaseType type, java.sql.Connection connection) throws Exception {
        boolean postgres = type == DatabaseType.POSTGRESQL;
        String schema = postgres ? "public" : "dbo";
        String catalog = connection.getCatalog();
        String scope = postgres ? schema : catalog;
        var source = new SchemaItem(SchemaItem.Kind.TABLE, catalog, schema, "transfer_source", "");
        try (var statement = connection.createStatement()) {
            if (!postgres) statement.execute(IndexTransfer.SQL_SERVER_INDEX_OPTIONS);
            statement.execute("CREATE TABLE " + schema + ".transfer_source("
                    + "id INTEGER PRIMARY KEY, label VARCHAR(30), included INTEGER, active INTEGER CHECK(active IN (0,1)))");
            statement.execute(postgres
                    ? "CREATE UNIQUE INDEX transfer_special ON public.transfer_source(lower(label)) INCLUDE (included) WHERE active=1"
                    : "CREATE UNIQUE NONCLUSTERED INDEX transfer_special ON dbo.transfer_source(label DESC) INCLUDE (included) WHERE active=1");
            var definition = CheckTransfer.read(connection, type, source, connection, type, postgres ? "\"" : "[",
                    java.util.Map.of("active", true), TransferCompatibilityPolicy.Mode.STRICT);
            require(definition.clauses().size() == 1, "Native CHECK not detected");
            statement.execute("CREATE TABLE " + schema + ".transfer_copy("
                    + "id INTEGER PRIMARY KEY, label VARCHAR(30), included INTEGER, active INTEGER,"
                    + definition.clauses().get(0) + ")");
            var warnings = IndexTransfer.create(connection, type, source, connection, type, scope, "transfer_copy",
                    java.util.List.of("id"), java.util.Set.of("id", "label", "included", "active"),
                    TransferCompatibilityPolicy.Mode.STRICT);
            require(warnings.isEmpty(), "Unexpected native transfer warning: " + warnings);
            statement.execute("INSERT INTO " + schema + ".transfer_copy VALUES(1,'Same',9,1)");
            statement.execute("INSERT INTO " + schema + ".transfer_copy VALUES(2,'Same',9,0)");
            expectConstraintFailure(statement, "INSERT INTO " + schema + ".transfer_copy VALUES(3,'Same',9,2)");
            expectConstraintFailure(statement, "INSERT INTO " + schema + ".transfer_copy VALUES(3,'"
                    + (postgres ? "same" : "Same") + "',9,1)");
            String query = postgres
                    ? "SELECT COUNT(*) FROM pg_indexes WHERE tablename='transfer_copy' AND indexdef LIKE '%INCLUDE%'"
                    : "SELECT COUNT(*) FROM sys.index_columns WHERE object_id=OBJECT_ID('dbo.transfer_copy') AND is_included_column=1";
            try (var rows = statement.executeQuery(query)) {
                require(rows.next() && rows.getInt(1) == 1, "Included column not transferred");
            }
        }
    }

    private static void expectConstraintFailure(java.sql.Statement statement, String sql) throws Exception {
        try {
            statement.execute(sql);
        } catch (java.sql.SQLException error) {
            if (error.getSQLState() != null && error.getSQLState().startsWith("23")) return;
            throw error;
        }
        throw new AssertionError("La copia aceptó datos que violan su restricción o índice.");
    }

    private static void verifySqlServerRestore(java.sql.Connection connection, Path root) throws Exception {
        verifySqlServerRestore(connection, root, "adisdb_restore_probe", true);
    }

    private static void verifyLocalSqlServerRestore(String origin, String destination, Path root) throws Exception {
        require(origin.matches("adisdb_qa_[a-f0-9]{12}_source")
                && destination.equals(origin.replace("_source", "_target")), "SQL Server fixture names are invalid");
        String settings = ";integratedSecurity=true;authenticationScheme=NativeAuthentication;"
                + "encrypt=true;trustServerCertificate=true;loginTimeout=5";
        try (var source = java.sql.DriverManager.getConnection("jdbc:sqlserver://127.0.0.1:1433;databaseName=" + origin + settings);
             var target = java.sql.DriverManager.getConnection("jdbc:sqlserver://127.0.0.1:1433;databaseName=" + destination + settings)) {
            requireSqlServerFixture(source, origin);
            requireSqlServerFixture(target, destination);
            System.out.println("SQL Server " + source.getMetaData().getDatabaseProductVersion());
            verifyNativeTransfer(DatabaseType.SQLSERVER, source);
            verifySqlServerRestore(source, root, destination, false);
        }
        System.out.println("SQL Server JDBC backup and restore: OK");
    }

    private static void requireSqlServerFixture(java.sql.Connection connection, String database) throws Exception {
        require(database.equals(connection.getCatalog()), "Unexpected SQL Server database");
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT token FROM dbo.adisdb_disposable_fixture")) {
            require(rows.next() && database.equals(rows.getString(1)) && !rows.next(),
                    "SQL Server database is missing its disposable fixture marker");
        }
    }

    private static void verifySqlServerRestore(java.sql.Connection connection, Path root, String destination,
                                                boolean createDestination) throws Exception {
        String origin = connection.getCatalog();
        Path backup = root.resolve("sqlserver-backup.sql");
        try (var statement = connection.createStatement()) {
            if (createDestination) statement.execute("CREATE DATABASE [" + destination + "]");
            statement.execute("CREATE TABLE [dbo].[restore_sample](id INT IDENTITY(1,1) PRIMARY KEY,"
                    + "label NVARCHAR(80), data VARBINARY(MAX), qty INT CHECK(qty>=0))");
            statement.execute("CREATE UNIQUE INDEX [restore_filter] ON [dbo].[restore_sample](label) INCLUDE(qty) WHERE qty>0");
            statement.execute("INSERT INTO [dbo].[restore_sample](label,data,qty) VALUES(N'Réplica ñ',0x00FF,4)");
        }
        var selected = PortableBackupService.objects(connection, origin).stream()
                .filter(object -> object.name().equals("restore_sample")).toList();
        PortableBackupService.write(connection, DatabaseType.SQLSERVER, origin, selected,
                new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, false, true, true),
                backup, new SqlTransferControl(), ignored -> {});
        connection.setCatalog(destination);
        try {
            var reviewed = SqlImportService.analyze(backup, DatabaseType.SQLSERVER, new SqlTransferControl());
            PortableBackupService.restore(connection, DatabaseType.SQLSERVER, reviewed, new SqlTransferControl(), ignored -> {});
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT label,data,qty FROM [dbo].[restore_sample] WHERE id=1")) {
                require(rows.next() && rows.getString(1).equals("Réplica ñ")
                        && java.util.Arrays.equals(rows.getBytes(2), new byte[]{0,-1}) && rows.getInt(3) == 4,
                        "Restored SQL Server row differs");
            }
            try (var statement = connection.createStatement()) {
                expectConstraintFailure(statement, "INSERT INTO [dbo].[restore_sample](qty) VALUES(-1)");
                expectConstraintFailure(statement, "INSERT INTO [dbo].[restore_sample](label,qty) VALUES(N'Réplica ñ',1)");
                statement.execute("INSERT INTO [dbo].[restore_sample](label,qty) VALUES(N'Réplica ñ',0)");
            }
        } finally {
            connection.setCatalog(origin);
        }
    }

    private static void verifySqlitePromotion() throws Exception {
        Path root = Files.createTempDirectory("adisdb-promotion-test-");
        try {
            Path migrations = Files.createDirectory(root.resolve("migrations"));
            Path artifact = Files.createDirectory(migrations.resolve("V1__probe"));
            Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE promoted_probe(id INTEGER PRIMARY KEY);");
            Files.writeString(artifact.resolve("verify.sql"), "SELECT COUNT(*) FROM promoted_probe;");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE promoted_probe;");
            Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"SQLITE\",\"requiresApproval\":true}");
            var provider = SandboxProviders.sqliteFile("promotion-test");
            var evidence = MigrationSandboxService.run(DatabaseType.SQLITE, provider, artifact, () -> false);
            require(evidence.success(), "Fixture sandbox failed: " + evidence.errors());
            MigrationApprovalService.write(artifact, evidence);
            Path database = Files.createFile(root.resolve("promotion.sqlite")).toRealPath();
            String rejected = promote(migrations, database, "staging", "APLICAR", 1);
            require(rejected.contains("debe coincidir"), "Wrong environment accepted: " + rejected);
            String applied = promote(migrations, database, "laboratorio", "APLICAR", 0);
            require(applied.contains("\"applied\":1"), "Nothing applied: " + applied);
            String repeated = promote(migrations, database, "laboratorio", "APLICAR", 0);
            require(repeated.contains("\"applied\":0"), "Migration was reapplied: " + repeated);
            Files.writeString(artifact.resolve("verify.sql"), "SELECT 2;");
            String changed = promote(migrations, database, "laboratorio", "APLICAR", 1);
            require(changed.contains("cambió después de ser aprobado"), "Wrong rejection: " + changed);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static String promote(Path migrations, Path database, String environment,
                                  String confirmation, int expectedExit) throws Exception {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(javaExecutable, "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                "-Dadisdb.sqlite.driver=" + System.getProperty("adisdb.sqlite.driver", ""),
                "-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli", "migration", "promote",
                "SQLITE", migrations.toString(), environment, database.toString(), confirmation)
                .redirectErrorStream(true);
        process.environment().put("ADISDB_PROMOTION_DATABASE", database.toString());
        process.environment().put("ADISDB_PROMOTION_ENVIRONMENT", "laboratorio");
        var running = process.start();
        if (!running.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
            running.destroyForcibly();
            throw new AssertionError("Promotion CLI did not finish");
        }
        String output = new String(running.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        require(running.exitValue() == expectedExit, "Unexpected promotion exit: " + output);
        return output;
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
