package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.Json;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class NativePortableBackupTasksTest {
    private static final String PG_SOURCE = "adisdb_backup_source";
    private static final String TARGET = "adisdb_restore";
    private static final String ID = "00000000-0000-0000-0000-000000000011";
    private static final String DEFAULT_ID = "00000000-0000-0000-0000-000000000022";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[1]);
        require(port >= 1024 && port != 1433 && port != 5432, "Use a disposable server");
        if (args[0].equals("postgres")) postgres(port, Path.of(args[2]), args[3], args[4]);
        else if (args[0].equals("sqlserver")) sqlServer(port, args[2], args[3], Path.of(args[4]), args[5]);
        else throw new AssertionError("Invalid fixture type");
    }

    private static void postgres(int port, Path folder, String driver, String h2) throws Exception {
        require(folder.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(folder.resolve("data/PG_VERSION")), "Missing PostgreSQL fixture");
        String adminSecret = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        String readerSecret = UUID.randomUUID().toString();
        String writerSecret = UUID.randomUUID().toString();
        var admin = pg(port, folder, driver, "postgres", "qa", false);
        try (var server = JdbcSession.open(admin, adminSecret.toCharArray()); var sql = server.connection().createStatement()) {
            require(Path.of(scalar(sql, "SHOW data_directory")).toRealPath().equals(folder.resolve("data").toRealPath()),
                    "Refusing a server outside the fixture");
            sql.execute("CREATE ROLE qa_reader LOGIN PASSWORD '" + readerSecret + "'");
            sql.execute("CREATE ROLE qa_writer LOGIN PASSWORD '" + writerSecret + "'");
            sql.execute("CREATE DATABASE " + PG_SOURCE);
            sql.execute("CREATE DATABASE " + TARGET + " OWNER qa_writer");
            sql.execute("ALTER ROLE qa_reader IN DATABASE " + PG_SOURCE + " SET search_path TO nav, pg_catalog");
        }
        try (var source = JdbcSession.open(pg(port, folder, driver, PG_SOURCE, "qa", false), adminSecret.toCharArray());
             var sql = source.connection().createStatement()) {
            sql.execute("CREATE SCHEMA nav");
            sql.execute("CREATE TABLE nav.parent (id uuid PRIMARY KEY DEFAULT '" + DEFAULT_ID + "'::uuid,"
                    + " document jsonb DEFAULT '{\"ready\":true}'::jsonb, label text DEFAULT 'predeterminado ñ'::text, data bytea)");
            sql.execute("CREATE TABLE nav.child (id int PRIMARY KEY, parent_id uuid NOT NULL REFERENCES nav.parent(id))");
            sql.execute("INSERT INTO nav.parent VALUES ('" + ID + "','{\"valid\":[true,2]}','respaldo ñ',decode('00ff','hex'))");
            sql.execute("INSERT INTO nav.child VALUES (1,'" + ID + "')");
            sql.execute("CREATE VIEW nav.visible AS SELECT label FROM nav.parent");
            sql.execute("GRANT USAGE ON SCHEMA nav TO qa_reader");
            sql.execute("GRANT SELECT ON ALL TABLES IN SCHEMA nav TO qa_reader");
        }
        var reader = pg(port, folder, driver, PG_SOURCE, "qa_reader", true);
        var writer = pg(port, folder, driver, TARGET, "qa_writer", false);
        try (var source = JdbcSession.open(reader, readerSecret.toCharArray());
             var target = JdbcSession.open(writer, writerSecret.toCharArray()); var sql = target.connection().createStatement()) {
            verifyTransfer(source, PG_SOURCE, "nav", h2, true);
            var roles = Map.of(reader.id(), readerSecret, writer.id(), writerSecret);
            verifyScheduledRestore(folder, reader, writer, roles, sql, "nav", "23503");
            sql.execute("CREATE TABLE nav.external_dependency (parent_id uuid REFERENCES nav.parent(id))");
            sql.execute("INSERT INTO nav.external_dependency VALUES ('" + ID + "')");
            try (var tasks = scheduler(folder, reader, writer, roles)) {
                var blocked = tasks.runWithResult("restore").get(35, TimeUnit.SECONDS);
                require(blocked.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED,
                        "Expected the dependency to stop the restore and require review: " + blocked.outcome());
                require("1".equals(scalar(sql, "SELECT COUNT(*) FROM nav.external_dependency")), "An outside row was lost");
                verifyRestored(sql, "nav", "23503");
            }
            verifyPostgresTarget(target, sql, h2);
            System.out.println("PostgreSQL " + target.connection().getMetaData().getDatabaseProductVersion()
                    + ": OK (TLS, repeated scheduled restore, protected external dependency, scoped roles, view, FK, UUID/JSON with H2 in both directions)");
        }
    }

    private static void verifyPostgresTarget(JdbcSession target, Statement targetSql, String driver) throws Exception {
        var profile = new ConnectionProfile("h2-source", "H2 temporary source", DatabaseType.H2, "", 0, "PUBLIC",
                "sa", "jdbc:h2:mem:navicat_postgres_target", DatabaseType.H2.driverClass(), driver, false);
        var table = new SchemaItem(SchemaItem.Kind.TABLE, "NAVICAT_POSTGRES_TARGET", "PUBLIC", "source_copy", "");
        try (var source = JdbcSession.open(profile, new char[0]); var sql = source.connection().createStatement()) {
            sql.execute("CREATE TABLE \"source_copy\" (\"id\" UUID PRIMARY KEY, \"doc\" JSON)");
            sql.execute("INSERT INTO \"source_copy\" VALUES ('" + ID + "', JSON '{\"sample\":true}')");
            var copy = TableCopyService.copyTable(source, table, target, "nav", "inbound_copy",
                    true, true, false, true, TransferCompatibilityPolicy.Mode.STRICT);
            require(copy.inserted() == 1 && ID.equals(scalar(targetSql, "SELECT id FROM nav.inbound_copy")),
                    "PostgreSQL did not accept the converted UUID");
            require("true".equals(scalar(targetSql, "SELECT doc->>'sample' FROM nav.inbound_copy")),
                    "PostgreSQL did not retain a native JSON document");
            var resume = TableCopyService.copyTable(source, table, target, "nav", "inbound_copy", false, true, false, true);
            require(resume.skipped() == 1 && resume.inserted() == 0, "Replaying into PostgreSQL duplicated a key");
        }
    }

    private static void sqlServer(int port, String marker, String driver, Path folder, String h2) throws Exception {
        require(marker.matches("[0-9a-f]{32}") && folder.getFileName().toString().startsWith("AdisDBDiagram"),
                "Missing LocalDB fixture");
        try (var server = JdbcSession.open(localDb(port, driver, "master", false), new char[0]);
             var sql = server.connection().createStatement()) {
            require(marker.equals(scalar(sql, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    && "4".equals(scalar(sql, "SELECT SERVERPROPERTY('EngineEdition')")), "Refusing a server outside LocalDB fixture");
            server.connection().setCatalog("adisdb_diagram");
            sql.execute("CREATE TABLE dbo.parent (id uniqueidentifier PRIMARY KEY DEFAULT '" + DEFAULT_ID + "',"
                    + " label nvarchar(80), data varbinary(20))");
            sql.execute("CREATE TABLE dbo.child (id int PRIMARY KEY, parent_id uniqueidentifier NOT NULL REFERENCES dbo.parent(id))");
            sql.execute("INSERT INTO dbo.parent VALUES ('" + ID + "',N'respaldo ñ',0x00ff)");
            sql.execute("INSERT INTO dbo.child VALUES (1,'" + ID + "')");
            sql.execute("CREATE VIEW dbo.visible AS SELECT label FROM dbo.parent");
        }
        var reader = localDb(port, driver, "adisdb_diagram", true);
        var writer = localDb(port, driver, TARGET, false);
        try (var source = JdbcSession.open(reader, new char[0]);
             var target = JdbcSession.open(writer, new char[0]); var sql = target.connection().createStatement()) {
            verifyTransfer(source, "adisdb_diagram", "dbo", h2, false);
            verifyScheduledRestore(folder, reader, writer, Map.of(reader.id(), "", writer.id(), ""), sql, "dbo", "23000");
            System.out.println("SQL Server LocalDB " + target.connection().getMetaData().getDatabaseProductVersion()
                    + ": OK (repeated scheduled restore to another database, view, FK, UNIQUEIDENTIFIER and its default to H2)");
        }
    }

    private static void verifyScheduledRestore(Path folder, ConnectionProfile reader, ConnectionProfile writer,
                                               Map<String, String> secrets, Statement sql, String schema, String constraintState)
            throws Exception {
        Path backup = scheduled(folder, reader, writer, secrets);
        verifyRestored(sql, schema, constraintState);
        sql.execute("UPDATE " + schema + ".parent SET label='edición de prueba'");
        try (var tasks = scheduler(folder, reader, writer, secrets)) {
            var repeat = tasks.runWithResult("restore").get(35, TimeUnit.SECONDS);
            require(repeat.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state("restore").status());
            verifyRestored(sql, schema, constraintState);
            require(BackupCatalog.verify(backup).valid(), "The backup no longer matches its manifest");
            Path manifest = BackupCatalog.manifest(backup);
            var metadata = AtomicProperties.read(manifest);
            String engine = (String) metadata.setProperty("engine", "MYSQL");
            AtomicProperties.write(manifest, metadata);
            try {
                sql.execute("UPDATE " + schema + ".parent SET label='edición protegida'");
                var wrongEngine = tasks.runWithResult("restore").get(35, TimeUnit.SECONDS);
                require(wrongEngine.outcome() == ScheduledTasks.RunOutcome.FAILED
                        && !tasks.requiresReview("restore"), "An engine mismatch reached the write phase");
                require("edición protegida".equals(scalar(sql, "SELECT label FROM " + schema + ".visible")),
                        "A mismatched engine wrote to the destination");
                sql.execute("UPDATE " + schema + ".parent SET label='respaldo ñ'");
            } finally {
                metadata.setProperty("engine", engine);
                AtomicProperties.write(manifest, metadata);
            }
        }
    }

    private static void verifyTransfer(JdbcSession source, String catalog, String schema, String driver,
                                       boolean json) throws Exception {
        var profile = new ConnectionProfile("h2-transfer", "H2 temporary transfer", DatabaseType.H2, "", 0, "PUBLIC",
                "sa", "jdbc:h2:mem:navicat_transfer", DatabaseType.H2.driverClass(), driver, false);
        var table = new SchemaItem(SchemaItem.Kind.TABLE, catalog, schema, "parent", "");
        try (var target = JdbcSession.open(profile, new char[0]); var sql = target.connection().createStatement()) {
            var report = TableCopyService.copyTable(source, table, target, "PUBLIC", "copied",
                    true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
            require(report.inserted() == 1 && ID.equalsIgnoreCase(scalar(sql, "SELECT \"id\" FROM \"copied\"")),
                    "The copy did not preserve the UUID");
            var resume = TableCopyService.copyTable(source, table, target, "PUBLIC", "copied", false, true, false, true);
            require(resume.skipped() == 1 && resume.inserted() == 0, "The copy did not recognize the converted key");
            sql.execute("INSERT INTO \"copied\" DEFAULT VALUES");
            String where = " WHERE \"id\"='" + DEFAULT_ID + "'";
            require("1".equals(scalar(sql, "SELECT COUNT(*) FROM \"copied\"" + where)),
                    "The translated UUID default was not retained");
            if (json) {
                require(Json.object(scalar(sql, "SELECT \"document\" FROM \"copied\" WHERE \"id\"='" + ID + "'"))
                                .containsKey("valid"),
                        "The copy did not preserve the JSON document");
                require(Json.object(scalar(sql, "SELECT \"document\" FROM \"copied\"" + where)).get("ready").equals(true)
                        && "predeterminado ñ".equals(scalar(sql, "SELECT \"label\" FROM \"copied\"" + where)),
                        "The translated defaults were not retained");
            }
        }
    }

    private static Path scheduled(Path folder, ConnectionProfile reader, ConnectionProfile writer, Map<String, String> secrets)
            throws Exception {
        Path sql;
        try (var tasks = scheduler(folder, reader, writer, secrets)) {
            tasks.put(new ScheduledTasks.Task("backup", "Portable backup", reader.id(), reader.database(),
                    ScheduledTasks.Kind.BACKUP, "", "", folder.resolve("backups").toString(), 10, Instant.now(), true, 2));
            sql = runDue(tasks, "backup");
            var verified = BackupCatalog.verify(sql);
            require(verified.valid(), "The scheduled backup failed verification");
            tasks.put(new ScheduledTasks.Task("restore", "Portable restore", writer.id(), writer.database(),
                    ScheduledTasks.Kind.SQL, sql.toString(), verified.sha256(), folder.resolve("reports").toString(),
                    0, Instant.now(), true));
        }
        try (var tasks = scheduler(folder, reader, writer, secrets)) {
            Path receipt = runDue(tasks, "restore");
            var report = Json.object(Files.readString(receipt));
            require("RESTORED".equals(report.get("outcome")) && TARGET.equals(report.get("database"))
                    && BackupCatalog.verify(sql).sha256().equals(report.get("backupSha256")), "Incorrect restoration report");
        }
        return sql;
    }

    private static Path runDue(ScheduledTasks tasks, String id) throws Exception {
        require(tasks.runDue() == 1 && tasks.awaitIdle(Duration.ofSeconds(35)), "Due task did not complete");
        var state = tasks.state(id);
        require(!state.output().isBlank() && !tasks.requiresReview(id), state.status());
        return Path.of(state.output());
    }

    private static ScheduledTasks scheduler(Path folder, ConnectionProfile reader, ConnectionProfile writer, Map<String, String> secrets) {
        return new ScheduledTasks(folder.resolve("portable-tasks.properties"), Map.of(reader.id(), reader, writer.id(), writer)::get,
                key -> secrets.containsKey(key) ? secrets.get(key).toCharArray() : null, ignored -> {}, false);
    }

    private static void verifyRestored(Statement sql, String schema, String foreignKeyState) throws Exception {
        require("1".equals(scalar(sql, "SELECT COUNT(*) FROM " + schema + ".child"))
                && "respaldo ñ".equals(scalar(sql, "SELECT label FROM " + schema + ".visible")), "Row or view did not restore");
        try {
            sql.execute("INSERT INTO " + schema + ".child VALUES(2,'00000000-0000-0000-0000-000000000099')");
            throw new AssertionError("The restored foreign key was not enforced");
        } catch (SQLException expected) {
            require(foreignKeyState.equals(expected.getSQLState()), "Expected a foreign key violation");
        }
    }

    private static ConnectionProfile pg(int port, Path folder, String driver, String database, String user, boolean readOnly) {
        String url = "jdbc:postgresql://localhost:" + port + "/" + database + "?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(folder.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        return new ConnectionProfile(database, database, DatabaseType.POSTGRESQL, "localhost", port, database,
                user, url, DatabaseType.POSTGRESQL.driverClass(), driver, readOnly);
    }

    private static ConnectionProfile localDb(int port, String driver, String database, boolean readOnly) {
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + database + ";encrypt=false;loginTimeout=8";
        return new ConnectionProfile(database, database, DatabaseType.SQLSERVER, "127.0.0.1", port, database, "",
                url, DatabaseType.SQLSERVER.driverClass(), driver, AuthenticationMode.WINDOWS, SshConfig.disabled(), readOnly);
    }

    private static String scalar(Statement sql, String query) throws SQLException {
        try (var rows = sql.executeQuery(query)) {
            require(rows.next(), "Expected a row from the disposable database");
            return rows.getString(1);
        }
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
}
