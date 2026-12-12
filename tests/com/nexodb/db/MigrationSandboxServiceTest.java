package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Isolated H2 and optional native MariaDB tests for the migration sandbox. */
public final class MigrationSandboxServiceTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--structure-h2")) {
            verifyStructuralFixture(DatabaseType.H2,
                    () -> DriverManager.getConnection("jdbc:h2:mem:adisdb_structural_h2;DB_CLOSE_DELAY=-1"));
            verifyH2TriggerPermissions();
            return;
        }
        if (args.length == 1 && args[0].equals("--structure-sqlite")) {
            Path file = Files.createTempFile("adisdb-structure-", ".sqlite");
            try {
                verifyStructuralFixture(DatabaseType.SQLITE,
                        () -> DriverManager.getConnection("jdbc:sqlite:" + file + "?foreign_keys=on"));
            } finally {
                Files.deleteIfExists(file);
            }
            return;
        }
        if (args.length == 4 && args[0].equals("--structure")) {
            verifyNativeStructure(DatabaseType.valueOf(args[1]), Integer.parseInt(args[2]), Path.of(args[3]));
            return;
        }
        if (args.length == 3 && args[0].equals("--structure-localdb")) {
            verifyLocalDbStructure(Integer.parseInt(args[1]), args[2]);
            return;
        }
        if (args.length == 3 && args[0].equals("--structure-oracle")) {
            verifyOracleStructure(Integer.parseInt(args[1]), args[2]);
            return;
        }
        if (args.length == 2 && args[0].equals("--mariadb-fixture")) {
            int port = Integer.parseInt(args[1]);
            if (port <= 1024 || port == 3306) throw new IllegalArgumentException("Use an isolated MariaDB fixture port");
            String database = "adisdb_sandbox_fixture_" + UUID.randomUUID().toString().replace("-", "");
            String url = "jdbc:mariadb://127.0.0.1:" + port;
            try (var server = DriverManager.getConnection(url + "/?sslMode=disable", "root", "");
                 var setup = server.createStatement()) {
                setup.executeUpdate("CREATE DATABASE " + database);
                try {
                    String databaseUrl = url + "/" + database + "?sslMode=disable";
                    ConnectionFactory factory = () -> DriverManager.getConnection(databaseUrl, "root", "");
                    verifyPartialAndDrift(DatabaseType.MARIADB, factory);
                    verifyCancellationDuringUp(DatabaseType.MARIADB, factory);
                    verifyMariaDbPermissions(server, database, databaseUrl);
                    System.out.println("MariaDB fixture: " + server.getMetaData().getDatabaseProductVersion()
                            + " · " + server.getMetaData().getDriverVersion()
                            + " · partial DDL, cancellation, closure and restricted privileges verified");
                } finally {
                    setup.executeUpdate("DROP DATABASE " + database);
                }
            }
            return;
        }
        verifyStreamingDefault();
        verifyOracleFingerprintScope();
        verifyH2TriggerPermissions();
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
        verifyPartialAndDrift(DatabaseType.H2,
                () -> DriverManager.getConnection("jdbc:h2:mem:adisdb_rollback_drift;DB_CLOSE_DELAY=-1"));
        verifyCancellationDuringUp(DatabaseType.H2,
                () -> DriverManager.getConnection("jdbc:h2:mem:adisdb_rollback_cancel;DB_CLOSE_DELAY=-1"));
        verifyStructuralFixture(DatabaseType.H2,
                () -> DriverManager.getConnection("jdbc:h2:mem:adisdb_structural_rollback;DB_CLOSE_DELAY=-1"));
        System.out.println("MigrationSandboxServiceTest: OK (aislamiento H2, verify, limpieza, cancelación y huella estructural)");
    }

    private static void verifyNativeStructure(DatabaseType type, int port, Path fixture) throws Exception {
        String prefix = type == DatabaseType.POSTGRESQL ? "adisdb-pg128-" : "adisdb-maria-editor-";
        if (port <= 1024 || port == type.defaultPort() || !fixture.getFileName().toString().startsWith(prefix))
            throw new IllegalArgumentException("A disposable structural fixture is required");
        boolean postgres = type == DatabaseType.POSTGRESQL;
        if (!postgres && type != DatabaseType.MYSQL && type != DatabaseType.MARIADB)
            throw new IllegalArgumentException("This launcher supports PostgreSQL, MySQL and MariaDB");
        String endpoint = switch (type) {
            case POSTGRESQL -> "jdbc:postgresql://localhost:" + port + "/";
            case MYSQL -> "jdbc:mysql://127.0.0.1:" + port + "/";
            case MARIADB -> "jdbc:mariadb://127.0.0.1:" + port + "/";
            default -> throw new AssertionError(type);
        };
        String tls = switch (type) {
            case POSTGRESQL -> "?sslmode=verify-full&sslrootcert="
                    + java.net.URLEncoder.encode(fixture.resolve("server.crt").toString(), java.nio.charset.StandardCharsets.UTF_8);
            case MYSQL -> "?sslMode=REQUIRED";
            case MARIADB -> "?sslMode=disable";
            default -> throw new AssertionError(type);
        };
        String user = postgres ? "qa" : type == DatabaseType.MYSQL ? "adisdb_fixture" : "root";
        String password = Objects.requireNonNull(System.getenv(postgres
                ? "ADISDB_NATIVE_QA_PASSWORD" : "ADISDB_MARIA_EDITOR_PASSWORD"));
        String database = "adisdb_sync";
        try (var admin = DriverManager.getConnection(endpoint + (postgres ? "postgres" : "") + tls, user, password);
             var sql = admin.createStatement()) {
            try (var data = sql.executeQuery(postgres ? "SHOW data_directory" : "SELECT @@datadir")) {
                if (!data.next() || !Files.isSameFile(fixture.resolve("data"), Path.of(data.getString(1))))
                    throw new IllegalArgumentException("Refusing a server outside the structural fixture");
            }
            sql.execute("CREATE DATABASE " + database);
            verifyStructuralFixture(type, () -> DriverManager.getConnection(endpoint + database + tls, user, password));
        }
    }

    private static void verifyLocalDbStructure(int port, String marker) throws Exception {
        if (port <= 1024 || port == 1433 || !marker.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("A disposable LocalDB fixture is required");
        String connection = "jdbc:sqlserver://127.0.0.1:" + port + ";integratedSecurity=true;encrypt=false;databaseName=";
        try (var admin = DriverManager.getConnection(connection + "master");
             var sql = admin.createStatement();
             var token = sql.executeQuery("SELECT token FROM dbo.adisdb_checkpoint_marker")) {
            if (!token.next() || !marker.equals(token.getString(1)))
                throw new IllegalArgumentException("Refusing a server outside the structural fixture");
            verifyStructuralFixture(DatabaseType.SQLSERVER,
                    () -> DriverManager.getConnection(connection + "adisdb_diagram"));
        }
    }

    private static void verifyOracleStructure(int port, String marker) throws Exception {
        if (port <= 1024 || port == 1521 || !marker.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("A disposable Oracle fixture is required");
        String endpoint = "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1";
        String password = Objects.requireNonNull(System.getenv("ADISDB_QA_ORACLE_PASSWORD"));
        ConnectionFactory factory = () -> DriverManager.getConnection(endpoint, "ADISDB_STRUCTURE", password);
        try (var session = factory.open(); var sql = session.createStatement();
             var token = sql.executeQuery("SELECT token FROM structure_fixture_marker")) {
            if (!token.next() || !marker.equals(token.getString(1)))
                throw new IllegalArgumentException("Refusing a server outside the structural fixture");
            verifyStructuralFixture(DatabaseType.ORACLE, factory);
        }
    }

    private static void verifyOracleFingerprintScope() throws Exception {
        var tables = new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE"};
        var columns = new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE",
                "TYPE_NAME", "COLUMN_SIZE", "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "ORDINAL_POSITION"};
        String[] defaultValue = {"7"};
        List<String> warnings = new ArrayList<>();
        String[] activeSchema = {"ADISDB_LAB"};
        var closed = new AtomicInteger();
        try (var session = MetadataFixture.session("oracle-fingerprint", DatabaseType.ORACLE, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getTables":
                    equal("ADISDB\\_LAB", args[1]);
                    return MetadataFixture.rows(tables, new Object[]{"db1", "SYS", "SCHEDULER$_FWQ_ANT", "TABLE"},
                            new Object[]{"db1", "ADISDB_LAB", "ADISDB_BASELINE", "TABLE"});
                case "getColumns":
                    equal("ADISDB\\_LAB", args[1]);
                    equal("ADISDB\\_BASELINE", args[2]);
                    if (defaultValue[0] == null) return MetadataFixture.rows(columns);
                    return MetadataFixture.rows(columns,
                            new Object[]{"db1", "ADISDB_LAB", "ADISDB_BASELINE", "ID", 2, "NUMBER", 10, 0, 0,
                                    defaultValue[0], 1});
                case "getPrimaryKeys", "getImportedKeys", "getIndexInfo":
                    equal("ADISDB_LAB", args[1]);
                    equal("ADISDB_BASELINE", args[2]);
                    return MetadataFixture.rows(new String[]{"TYPE"});
                default:
                    throw new AssertionError("Unexpected metadata operation: " + method.getName());
            }
        }, (proxy, method, args) -> switch (method.getName()) {
            case "getSchema" -> null;
            case "prepareStatement" -> {
                String query = (String) args[0];
                if (!query.contains("FROM all_source WHERE owner=?")
                        && !query.contains("FROM all_triggers WHERE owner=?")) throw new AssertionError(query);
                yield Proxy.newProxyInstance(MigrationSandboxServiceTest.class.getClassLoader(),
                        new Class<?>[]{java.sql.PreparedStatement.class}, (stmt, operation, input) -> switch (operation.getName()) {
                            case "setString" -> {
                                equal(1, input[0]);
                                equal("ADISDB_LAB", input[1]);
                                yield null;
                            }
                            case "executeQuery" -> MetadataFixture.rows(new String[]{"NAME"});
                            case "close" -> null;
                            default -> throw new AssertionError(operation.getName());
                        });
            }
            case "createStatement" -> Proxy.newProxyInstance(MigrationSandboxServiceTest.class.getClassLoader(),
                    new Class<?>[]{java.sql.Statement.class}, (stmt, operation, input) -> switch (operation.getName()) {
                        case "setQueryTimeout" -> null;
                        case "executeQuery" -> {
                            equal("SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL", input[0]);
                            yield MetadataFixture.track(MetadataFixture.rows(new String[]{"SCHEMA"},
                                    new Object[]{activeSchema[0]}), closed::incrementAndGet);
                        }
                        case "close" -> { closed.incrementAndGet(); yield null; }
                        default -> throw new AssertionError(operation.getName());
                    });
            default -> throw new AssertionError(method.getName());
        })) {
            var connection = session.connection();
            equal(null, connection.getSchema());
            String schema = JdbcDatabaseContext.oracleSchema(connection);
            equal("ADISDB_LAB", schema);
            String initial = MigrationSandboxService.fingerprint(connection, DatabaseType.ORACLE, schema, warnings, "Initial");
            equal(List.of("ADISDB_BASELINE"), PortableBackupService.objects(connection, "")
                    .stream().map(SqlBackupService.ObjectInfo::name).toList());
            activeSchema[0] = "Mixed_Case";
            equal("Mixed_Case", JdbcDatabaseContext.oracleSchema(connection));
            activeSchema[0] = null;
            try {
                JdbcDatabaseContext.oracleSchema(connection);
                throw new AssertionError("A missing Oracle schema must fail closed");
            } catch (SQLException expected) {
                if (!expected.getMessage().contains("esquema activo")) throw expected;
            }
            equal(8, closed.get());
            if (initial == null || !warnings.isEmpty()) throw new AssertionError(warnings);
            defaultValue[0] = "8";
            String changed = MigrationSandboxService.fingerprint(connection, DatabaseType.ORACLE, "ADISDB_LAB", warnings, "Changed");
            if (changed == null || initial.equals(changed)) throw new AssertionError("Schema drift was ignored");
            defaultValue[0] = "7";
            equal(initial, MigrationSandboxService.fingerprint(connection, DatabaseType.ORACLE, "ADISDB_LAB", warnings, "Restored"));
            defaultValue[0] = null;
            equal(null, MigrationSandboxService.fingerprint(connection, DatabaseType.ORACLE, "ADISDB_LAB", warnings, "Unreadable"));
            equal(1, warnings.size());
            if (!warnings.get(0).contains("ADISDB_BASELINE")) throw new AssertionError(warnings);
        }
    }

    private static void verifyStreamingDefault() throws SQLException {
        equal("1:12:ID1:26:NUMBER2:101:01:01:7", readStreamingDefault("7"));
        if (readStreamingDefault("7").equals(readStreamingDefault("8"))) {
            throw new AssertionError("The fingerprint did not capture the changed default");
        }
    }

    private static String readStreamingDefault(String defaultValue) throws SQLException {
        var afterStream = new AtomicBoolean();
        ResultSet row = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                (proxy, method, arguments) -> switch ((String) arguments[0]) {
                    case "COLUMN_NAME" -> "ID";
                    case "DATA_TYPE" -> "2";
                    case "TYPE_NAME" -> "NUMBER";
                    case "COLUMN_SIZE" -> "10";
                    case "DECIMAL_DIGITS", "NULLABLE" -> "0";
                    case "COLUMN_DEF" -> {
                        if (afterStream.get()) throw new SQLException("ORA-17027: Stream has already been closed.");
                        yield defaultValue;
                    }
                    case "ORDINAL_POSITION" -> {
                        afterStream.set(true);
                        yield "1";
                    }
                    default -> throw new AssertionError(arguments[0]);
                });
        return MigrationSandboxService.columnSignature(row);
    }

    @FunctionalInterface
    private interface ConnectionFactory { Connection open() throws Exception; }

    private record StructureChange(String label, String apply, String restore) {}

    private static void verifyStructuralFixture(DatabaseType type, ConnectionFactory factory) throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-structural-rollback-");
        Path up = artifact.resolve("up.sql"), down = artifact.resolve("down.sql");
        Path verify = artifact.resolve("verify.sql"), metadata = artifact.resolve("metadata.json");
        Path approval = artifact.resolve("approval.json");
        try (var setup = factory.open(); var sql = setup.createStatement()) {
            sql.execute("CREATE TABLE adis_base(id INTEGER PRIMARY KEY, measurement INTEGER)");
            sql.execute("CREATE TABLE adis_alternate(id INTEGER PRIMARY KEY, measurement INTEGER)");
            String foreignKey = "ALTER TABLE adis_child ADD CONSTRAINT adis_child_fk FOREIGN KEY(parent_id) REFERENCES ";
            if (type == DatabaseType.SQLITE) {
                for (String statement : sqliteChild("adis_base").split(";\\s*")) sql.execute(statement);
            } else {
                sql.execute("CREATE TABLE adis_child(id INTEGER PRIMARY KEY, parent_id INTEGER)");
                sql.execute("CREATE INDEX adis_child_lookup ON adis_child(parent_id)");
                sql.execute(foreignKey + "adis_base(id)");
            }
            sql.execute("CREATE VIEW adis_view AS SELECT measurement FROM adis_base");
            sql.execute("INSERT INTO adis_base VALUES (1, 10)");
            Files.writeString(verify, "SELECT measurement FROM adis_base;");
            Files.writeString(metadata, "{\"requiresApproval\": true}");
            boolean mysql = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
            String createIndex = "CREATE INDEX adis_drift_index ON adis_base";
            String dropIndex = "DROP INDEX adis_drift_index" + (mysql || type == DatabaseType.SQLSERVER ? " ON adis_base" : "");
            sql.execute(createIndex + "(measurement)");
            String dropForeignKey = "ALTER TABLE adis_child DROP " + (mysql ? "FOREIGN KEY" : "CONSTRAINT") + " adis_child_fk";
            var referenceChange = type == DatabaseType.SQLITE
                    ? new StructureChange("foreign key target", "DROP TABLE adis_child;\n" + sqliteChild("adis_alternate"),
                            "DROP TABLE adis_child;\n" + sqliteChild("adis_base"))
                    : new StructureChange("foreign key target", dropForeignKey + ";\n" + foreignKey + "adis_alternate(id)",
                            dropForeignKey + ";\n" + foreignKey + "adis_base(id)");
            List<StructureChange> changes = new ArrayList<>(List.of(
                    new StructureChange("column", "ALTER TABLE adis_base ADD changed_value INTEGER",
                            "ALTER TABLE adis_base DROP COLUMN changed_value"),
                    new StructureChange("same-name index", dropIndex + ";\n" + createIndex + "(measurement, id)",
                            dropIndex + ";\n" + createIndex + "(measurement)"),
                    new StructureChange("view dependency", "DROP VIEW adis_view;\nCREATE VIEW adis_view AS SELECT measurement FROM adis_alternate",
                            "DROP VIEW adis_view;\nCREATE VIEW adis_view AS SELECT measurement FROM adis_base"),
                    referenceChange));
            addProgrammableChanges(type, sql, changes);
            for (var change : changes) {
                Files.writeString(up, change.apply() + ";");
                Files.writeString(down, "DELETE FROM adis_base WHERE 1=0;");
                var drift = runStructural(type, factory, artifact);
                if (drift.initialFingerprint() == null || drift.finalFingerprint() == null)
                    throw new AssertionError(drift.warnings());
                if (!drift.verifyPassed()) throw new AssertionError(drift.errors());
                equal(true, drift.cleanupSucceeded());
                equal(false, drift.recovered());
                equal(false, drift.success());
                try {
                    MigrationApprovalService.write(artifact, drift);
                    throw new AssertionError("A structural mismatch allowed approval");
                } catch (IllegalArgumentException expected) {
                    equal(false, Files.exists(approval));
                }
                try (var restore = factory.open(); var command = restore.createStatement()) {
                    executeStructure(type, command, change.restore());
                }
                Files.writeString(down, change.restore() + ";");
                var recovered = runStructural(type, factory, artifact);
                if (!recovered.success() || !recovered.recovered()) throw new AssertionError(recovered);
                MigrationApprovalService.write(artifact, recovered);
                equal(null, MigrationApprovalService.validateForDeployment(artifact, type));
                Files.delete(approval);
                System.out.println(type.name() + " " + setup.getMetaData().getDatabaseProductVersion().replaceAll("\\s+", " ")
                        + " · " + setup.getMetaData().getDriverVersion() + " · " + change.label()
                        + " drift rejected, rollback restored, approval verified");
            }
            if (type == DatabaseType.H2 || Boolean.getBoolean("adisdb.test.targetDrift")) {
                try (var destination = factory.open()) {
                    verifyTargetDrift(type, factory, destination, changes);
                }
            }
        } finally {
            for (Path file : List.of(up, verify, down, metadata, approval, artifact)) Files.deleteIfExists(file);
        }
    }

    private static void addProgrammableChanges(DatabaseType type, java.sql.Statement setup,
                                               List<StructureChange> changes) throws SQLException {
        String routine = switch (type) {
            case POSTGRESQL -> "CREATE FUNCTION adis_value(integer) RETURNS integer LANGUAGE sql AS $$SELECT %d$$";
            case MYSQL, MARIADB -> "CREATE FUNCTION adis_value(input_value INTEGER) RETURNS INTEGER DETERMINISTIC RETURN %d";
            case SQLSERVER -> "CREATE FUNCTION adis_value(@input_value INT) RETURNS INT AS BEGIN RETURN %d; END";
            case ORACLE -> "CREATE FUNCTION adis_value(input_value NUMBER) RETURN NUMBER AS BEGIN RETURN %d; END;";
            case H2 -> "CREATE ALIAS adis_value AS 'int value(int value) { return %d; }'";
            default -> null;
        };
        if (routine != null) {
            setup.execute(routine.formatted(10));
            String drop = switch (type) {
                case POSTGRESQL -> "DROP FUNCTION adis_value(integer)";
                case H2 -> "DROP ALIAS adis_value";
                default -> "DROP FUNCTION adis_value";
            };
            if (type == DatabaseType.POSTGRESQL) {
                setup.execute("CREATE FUNCTION adis_value(text) RETURNS text LANGUAGE sql AS $$SELECT $1$$");
                setup.execute("CREATE FUNCTION adis_trigger_fn() RETURNS trigger LANGUAGE plpgsql AS $$BEGIN NEW.measurement := 10; RETURN NEW; END;$$");
                setup.execute("CREATE FUNCTION adis_trigger_alternate() RETURNS trigger LANGUAGE plpgsql AS $$BEGIN NEW.measurement := 20; RETURN NEW; END;$$");
            }
            changes.add(new StructureChange("same-signature routine body", definitionScript(drop, routine.formatted(20)),
                    definitionScript(drop, routine.formatted(10))));
        }
        String trigger = switch (type) {
            case POSTGRESQL -> "CREATE TRIGGER adis_trigger BEFORE INSERT ON adis_base FOR EACH ROW EXECUTE FUNCTION %s()";
            case MYSQL, MARIADB -> "CREATE TRIGGER adis_trigger BEFORE INSERT ON adis_base FOR EACH ROW SET NEW.measurement = %d";
            case SQLSERVER -> "CREATE TRIGGER adis_trigger ON adis_base AFTER INSERT AS SELECT %d";
            case ORACLE -> "CREATE TRIGGER adis_trigger BEFORE INSERT ON adis_base FOR EACH ROW BEGIN :NEW.measurement := %d; END;";
            case SQLITE -> "CREATE TRIGGER adis_trigger AFTER INSERT ON adis_base BEGIN UPDATE adis_base SET measurement = %d WHERE id=NEW.id; END";
            case H2 -> """
                    CREATE TRIGGER adis_trigger BEFORE INSERT ON adis_base FOR EACH ROW
                    AS $$org.h2.api.Trigger create() {
                        return (connection, oldRow, newRow) -> newRow[1] = %d;
                    }$$
                    """;
            default -> throw new IllegalArgumentException(type.name());
        };
        String original = type == DatabaseType.POSTGRESQL ? trigger.formatted("adis_trigger_fn") : trigger.formatted(10);
        String modified = type == DatabaseType.POSTGRESQL ? trigger.formatted("adis_trigger_alternate") : trigger.formatted(20);
        String drop = "DROP TRIGGER adis_trigger" + (type == DatabaseType.POSTGRESQL ? " ON adis_base" : "");
        setup.execute(original);
        changes.add(new StructureChange(type == DatabaseType.POSTGRESQL ? "trigger function dependency" : "trigger body",
                definitionScript(drop, modified), definitionScript(drop, original)));
        if (type == DatabaseType.SQLSERVER || type == DatabaseType.ORACLE || type == DatabaseType.POSTGRESQL) {
            String state = switch (type) {
                case SQLSERVER -> "%s TRIGGER adis_trigger ON adis_base";
                case ORACLE -> "ALTER TRIGGER adis_trigger %s";
                default -> "ALTER TABLE adis_base %s TRIGGER adis_trigger";
            };
            changes.add(new StructureChange("trigger enabled state", state.formatted("DISABLE"), state.formatted("ENABLE")));
        }
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
            setup.execute("CREATE EVENT adis_event ON SCHEDULE EVERY 1 DAY DISABLE DO SET @adis_value = 10");
            changes.add(new StructureChange("event body", "ALTER EVENT adis_event DO SET @adis_value = 20",
                    "ALTER EVENT adis_event DO SET @adis_value = 10"));
        }
    }

    private static void verifyH2TriggerPermissions() throws Exception {
        String url = "jdbc:h2:mem:adisdb_inline_trigger_permissions";
        try (var owner = DriverManager.getConnection(url); var setup = owner.createStatement()) {
            setup.execute("CREATE TABLE adis_base(id INTEGER PRIMARY KEY, measurement INTEGER)");
            addProgrammableChanges(DatabaseType.H2, setup, new ArrayList<>());
            setup.execute("CREATE USER adis_writer PASSWORD ''");
            setup.execute("GRANT SELECT, INSERT ON adis_base TO adis_writer");
            try (var writer = DriverManager.getConnection(url, "adis_writer", "")) {
                List<String> warnings = new ArrayList<>();
                equal(null, MigrationSandboxService.fingerprint(writer, DatabaseType.H2, null, warnings, "Restricted"));
                equal(1, warnings.size());
                if (!warnings.get(0).contains("routine")) throw new AssertionError(warnings);
                setup.execute("DROP ALIAS adis_value");
                warnings.clear();
                equal(null, MigrationSandboxService.fingerprint(writer, DatabaseType.H2, null, warnings, "Restricted"));
                equal(1, warnings.size());
                if (!warnings.get(0).contains("SCRIPT")) throw new AssertionError(warnings);
                System.out.println("H2 denied routine and inline trigger source to the restricted writer; fingerprint unavailable");
            }
        }
    }

    private static String definitionScript(String drop, String create) {
        return "DELIMITER @@@\n" + drop + "@@@\n" + create + "\n@@@\nDELIMITER ;\n";
    }

    private static void executeStructure(DatabaseType type, java.sql.Statement sql, String script) throws Exception {
        try (var reader = new SqlScriptReader(new StringReader(script), type)) {
            SqlScriptReader.Statement statement;
            while ((statement = reader.next()) != null) sql.execute(statement.sql());
        }
    }

    private static String sqliteChild(String parent) {
        return "CREATE TABLE adis_child(id INTEGER PRIMARY KEY, parent_id INTEGER, "
                + "CONSTRAINT adis_child_fk FOREIGN KEY(parent_id) REFERENCES " + parent + "(id));\n"
                + "CREATE INDEX adis_child_lookup ON adis_child(parent_id)";
    }

    private static void verifyTargetDrift(DatabaseType type, ConnectionFactory factory, Connection destination,
                                          List<StructureChange> changes) throws Exception {
        Path root = Files.createTempDirectory("adisdb-target-drift-");
        try {
            var artifact = MigrationArtifactService.write(root, "1", "structure_probe",
                    "CREATE TABLE adis_deploy_probe(id INTEGER PRIMARY KEY);", "DROP TABLE adis_deploy_probe;",
                    type, "database-devops");
            Path folder = artifact.up().getParent();
            var evidence = runStructural(type, factory, folder);
            if (!evidence.success()) throw new AssertionError(evidence);
            var approval = MigrationApprovalService.write(folder, evidence);
            var review = MigrationService.reviewTarget(destination, type, root, "staging");
            equal(List.of("1"), review.versions());
            requireNoDeployment(destination);
            rejectTargetReview(() -> MigrationService.promote(destination, type, root, () -> false));
            rejectTargetReview(() -> MigrationService.migrate(destination, type, root, () -> false, "produccion", review.fingerprint()));
            for (StructureChange change : changes) {
                try (var mutation = factory.open(); var sql = mutation.createStatement()) {
                    executeStructure(type, sql, change.apply());
                }
                try (var current = factory.open()) {
                    var changed = MigrationService.reviewTarget(current, type, root, "staging");
                    equal(false, review.fingerprint().equals(changed.fingerprint()));
                    equal(approval.artifactHash(), MigrationApprovalService.artifactHash(folder));
                    rejectTargetReview(() -> MigrationService.promote(current, type, root, () -> false, "staging", review.fingerprint()));
                    rejectTargetReview(() -> MigrationService.migrate(current, type, root, () -> false, "staging", review.fingerprint()));
                    requireNoDeployment(current);
                }
                try (var repair = factory.open(); var sql = repair.createStatement()) {
                    executeStructure(type, sql, change.restore());
                }
                System.out.println("DESTINATION_DRIFT " + type.name() + " BLOCKED · " + change.label() + " · no deployment or history");
            }
            try (var current = factory.open()) {
                var fresh = MigrationService.reviewTarget(current, type, root, "staging");
                equal(1, MigrationService.promote(current, type, root, () -> false, "staging", fresh.fingerprint()).applied());
                equal(true, tableExistsIgnoreCase(current, "adis_deploy_probe"));
                equal(1, MigrationService.history(current, type).size());
                equal(0, MigrationService.promote(current, type, root, () -> false, "staging", fresh.fingerprint()).applied());
            }
            System.out.println("DESTINATION_REVIEW " + type.name() + " · fresh review allowed one deployment and an idempotent replay");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    @FunctionalInterface
    private interface Deployment { MigrationService.Result apply() throws Exception; }

    private static void rejectTargetReview(Deployment deployment) throws Exception {
        try {
            deployment.apply();
        } catch (MigrationService.TargetReviewException expected) {
            equal("55000", expected.getSQLState());
            return;
        }
        throw new AssertionError("A missing, stale or out-of-scope review was accepted");
    }

    private static void requireNoDeployment(Connection destination) throws SQLException {
        equal(false, tableExistsIgnoreCase(destination, "adis_deploy_probe"));
        equal(false, tableExistsIgnoreCase(destination, MigrationService.HISTORY_TABLE));
    }

    private static boolean tableExistsIgnoreCase(Connection connection, String name) throws SQLException {
        try (var tables = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                if (name.equalsIgnoreCase(tables.getString("TABLE_NAME"))) return true;
            }
            return false;
        }
    }

    private static MigrationSandboxService.Evidence runStructural(DatabaseType type, ConnectionFactory factory,
                                                                   Path artifact) throws Exception {
        String identity = "structural-rollback-fixture";
        var proof = new MigrationSandboxService.IsolationEvidence("fixture", UUID.randomUUID().toString(), identity, true, true);
        return MigrationSandboxService.run(type, () -> new MigrationSandboxService.SandboxTarget(type, "TESTING", identity,
                true, factory.open(), proof), artifact, () -> false);
    }

    private static void verifyCancellationDuringUp(DatabaseType type, ConnectionFactory factory) throws Exception {
        String table = type == DatabaseType.H2 ? "CANCEL_TARGET" : "cancel_target";
        Path artifact = Files.createTempDirectory("adisdb-sandbox-cancel-after-ddl-");
        Path up = artifact.resolve("up.sql"), verify = artifact.resolve("verify.sql"), down = artifact.resolve("down.sql");
        try (var connection = factory.open(); var monitor = factory.open()) {
            Files.writeString(up, "CREATE TABLE " + table + "(id INT PRIMARY KEY);\n"
                    + "INSERT INTO " + table + " VALUES (1);");
            Files.writeString(verify, "SELECT 1;");
            Files.writeString(down, "DROP TABLE " + table + ";");
            String identity = "cancel-after-ddl";
            var proof = new MigrationSandboxService.IsolationEvidence("fixture", "partial-cancel", identity, true, true);
            var closed = new AtomicInteger();
            var target = new MigrationSandboxService.SandboxTarget(type, "TESTING", identity, true, connection,
                    proof, closed::incrementAndGet);

            // Both fixture engines expose committed DDL to another connection.
            // Cancel once the first statement is visible, before the following INSERT.
            var evidence = MigrationSandboxService.run(type, () -> target, artifact, () -> tableExists(monitor, table));
            equal(true, evidence.cancelled());
            equal(false, evidence.success());
            equal(1, evidence.appliedStatements());
            equal(0, evidence.verifyStatements());
            equal(1, evidence.cleanupStatements());
            equal(true, evidence.recovered());
            equal(false, tableExists(monitor, table));
            equal(true, connection.isClosed());
            equal(1, closed.get());
        } finally {
            for (Path file : List.of(up, verify, down, artifact)) Files.deleteIfExists(file);
        }
    }

    private static boolean tableExists(Connection connection, String table) {
        try (var tables = connection.getMetaData().getTables(connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            while (tables.next()) {
                if (table.equals(tables.getString("TABLE_NAME"))) return true;
            }
            return false;
        } catch (SQLException error) {
            throw new IllegalStateException("Could not observe the isolated fixture table", error);
        }
    }

    private static void verifyMariaDbPermissions(Connection admin, String schema, String url) throws Exception {
        String run = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String password = UUID.randomUUID().toString();
        String reader = "adisdb_r_" + run, writer = "adisdb_w_" + run, designer = "adisdb_d_" + run;
        List<String> accounts = new ArrayList<>();
        try (var setup = admin.createStatement()) {
            setup.executeUpdate("CREATE TABLE " + schema + ".permissions_sample(id INT PRIMARY KEY, label VARCHAR(40))");
            setup.executeUpdate("INSERT INTO " + schema + ".permissions_sample VALUES (1, 'original')");
            try {
                createAccount(setup, accounts, reader, password, schema, "SELECT");
                createAccount(setup, accounts, writer, password, schema, "SELECT, INSERT, UPDATE, DELETE");
                createAccount(setup, accounts, designer, password, schema, "SELECT, CREATE, ALTER, DROP");

                try (var connection = DriverManager.getConnection(url, reader, password); var sql = connection.createStatement()) {
                    equal("original", rowLabel(sql, 1));
                    rejectsMariaDbPermission(sql, "INSERT INTO permissions_sample VALUES (2, 'blocked')");
                    rejectsMariaDbPermission(sql, "CREATE TABLE denied_reader(id INT)");
                }

                try (var connection = DriverManager.getConnection(url, writer, password); var sql = connection.createStatement()) {
                    connection.setAutoCommit(false);
                    equal(1, sql.executeUpdate("INSERT INTO permissions_sample VALUES (2, 'added')"));
                    equal(1, sql.executeUpdate("UPDATE permissions_sample SET label='edited' WHERE id=2"));
                    equal("edited", rowLabel(sql, 2));
                    equal(1, sql.executeUpdate("DELETE FROM permissions_sample WHERE id=2"));
                    equal(1, sql.executeUpdate("UPDATE permissions_sample SET label='temporary' WHERE id=1"));
                    connection.rollback();
                    equal("original", rowLabel(sql, 1));
                    rejectsMariaDbPermission(sql, "ALTER TABLE permissions_sample ADD COLUMN denied_writer INT");
                }

                try (var connection = DriverManager.getConnection(url, designer, password); var sql = connection.createStatement()) {
                    equal("original", rowLabel(sql, 1));
                    sql.executeUpdate("CREATE TABLE ddl_sample(id INT PRIMARY KEY)");
                    sql.executeUpdate("ALTER TABLE ddl_sample ADD COLUMN label VARCHAR(40)");
                    rejectsMariaDbPermission(sql, "INSERT INTO ddl_sample VALUES (1, 'blocked')");
                    sql.executeUpdate("DROP TABLE ddl_sample");
                }

                verifySandboxPrivileges(url, password, reader, writer, designer);
            } finally {
                if (!accounts.isEmpty()) setup.executeUpdate("DROP USER " + String.join(", ", accounts));
            }
        }
    }

    private static void verifySandboxPrivileges(String url, String password, String reader, String writer, String designer) throws Exception {
        Path folder = Files.createTempDirectory("adisdb-sandbox-role-");
        Path up = folder.resolve("up.sql"), verify = folder.resolve("verify.sql"), down = folder.resolve("down.sql");
        try {
            Files.writeString(up, "CREATE TABLE role_migration(id INT PRIMARY KEY);");
            Files.writeString(verify, "SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'role_migration';");
            Files.writeString(down, "DROP TABLE role_migration;");
            for (String user : List.of(reader, writer, designer)) {
                String identity = "migration-role-" + user;
                var proof = new MigrationSandboxService.IsolationEvidence("fixture", identity, identity, true, true);
                var evidence = MigrationSandboxService.run(DatabaseType.MARIADB, () ->
                        new MigrationSandboxService.SandboxTarget(DatabaseType.MARIADB, "TESTING", identity, true,
                                DriverManager.getConnection(url, user, password), proof), folder, () -> false);
                boolean canChangeStructure = user.equals(designer);
                equal(canChangeStructure, evidence.success());
                equal(canChangeStructure ? 1 : 0, evidence.appliedStatements());
                equal(canChangeStructure, evidence.recovered());
            }
        } finally {
            for (Path file : List.of(up, verify, down, folder)) Files.deleteIfExists(file);
        }
    }

    private static void createAccount(java.sql.Statement setup, List<String> accounts, String username,
                                      String password, String schema, String privileges) throws SQLException {
        String account = "'" + username + "'@'127.0.0.1'";
        setup.executeUpdate("CREATE USER " + account + " IDENTIFIED BY '" + password + "'");
        accounts.add(account);
        setup.executeUpdate("GRANT " + privileges + " ON " + schema + ".* TO " + account);
    }

    private static void rejectsMariaDbPermission(java.sql.Statement sql, String query) throws SQLException {
        try {
            sql.execute(query);
            throw new AssertionError("Expected MariaDB to deny: " + query);
        } catch (SQLException error) {
            if (error.getErrorCode() != 1142 && error.getErrorCode() != 1044) throw error;
        }
    }

    private static String rowLabel(java.sql.Statement sql, int id) throws SQLException {
        try (var rows = sql.executeQuery("SELECT label FROM permissions_sample WHERE id=" + id)) {
            if (!rows.next()) throw new AssertionError("Missing fixture row " + id);
            return rows.getString(1);
        }
    }

    private static void verifyPartialAndDrift(DatabaseType type, ConnectionFactory factory) throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-sandbox-rollback-");
        Path up = artifact.resolve("up.sql"), verify = artifact.resolve("verify.sql"), down = artifact.resolve("down.sql");
        String identity = "sandbox-regression";
        var proof = new MigrationSandboxService.IsolationEvidence("fixture", "partial-ddl", identity, true, true);
        MigrationSandboxService.SandboxFactory target = () -> new MigrationSandboxService.SandboxTarget(
                type, "TESTING", identity, true, factory.open(), proof);
        try {
            try (var setup = factory.open(); var statement = setup.createStatement()) {
                statement.executeUpdate("CREATE TABLE baseline(id INT PRIMARY KEY)");
            }
            Files.writeString(up, "CREATE TABLE partial_table(id INT PRIMARY KEY);\nINSERT INTO missing_table VALUES (1);");
            Files.writeString(verify, "SELECT 1;");
            Files.writeString(down, "DROP TABLE IF EXISTS partial_table;");
            var partial = MigrationSandboxService.run(type, target, artifact, () -> false);
            equal(false, partial.success());
            equal(1, partial.appliedStatements());
            equal(true, partial.cleanupAttempted());
            equal(true, partial.cleanupSucceeded());
            equal(true, partial.recovered());

            Files.writeString(up, "ALTER TABLE baseline ADD COLUMN unexpected INT;");
            Files.writeString(down, "SELECT 1;");
            var drift = MigrationSandboxService.run(type, target, artifact, () -> false);
            equal(true, drift.verifyPassed());
            equal(true, drift.cleanupSucceeded());
            equal(false, drift.recovered());
            equal(false, drift.success());
            try {
                MigrationApprovalService.write(artifact, drift);
                throw new AssertionError("Column drift should block approval");
            } catch (IllegalArgumentException expected) {
                equal(false, Files.exists(artifact.resolve("approval.json")));
            }

            Files.writeString(up, "SELECT 1;");
            try {
                MigrationSandboxService.run(type, () -> new MigrationSandboxService.SandboxTarget(type, "TESTING",
                        identity, true, factory.open(), proof, () -> { throw new java.io.IOException("fixture cleanup failed"); }),
                        artifact, () -> false);
                throw new AssertionError("Provider cleanup failure should block approval");
            } catch (java.io.IOException expected) {
                equal("fixture cleanup failed", expected.getMessage());
            }
        } finally {
            for (Path file : java.util.List.of(up, verify, down, artifact)) Files.deleteIfExists(file);
        }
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
