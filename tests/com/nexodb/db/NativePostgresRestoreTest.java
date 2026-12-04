package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Explicit native integration fixture. It only writes to a loopback server with the supplied temporary data directory. */
public final class NativePostgresRestoreTest {
    private static final DatabaseType ENGINE = DatabaseType.POSTGRESQL;
    private static final String SOURCE = "adisdb_qa_source";
    private static final String DESTINATION = "adisdb_qa_restore";
    private static final String STAGING = "adisdb_qa_stage";
    private static final String APPROVAL = "adisdb_qa_approval";
    private static final String MAINTENANCE = "adisdb_qa_maintenance";
    private static final String REJECT = "adisdb_qa_reject";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path root = Path.of(args[1]).toRealPath();
        Path driver = Path.of(args[2]).toRealPath();
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var admin = open(port, "postgres", driver, password)) {
            Path data = Path.of(scalar(admin.connection(), "SHOW data_directory")).toRealPath();
            if (port <= 1024 || !root.resolve("data").toRealPath().equals(data))
                throw new IllegalStateException("El servidor no pertenece al laboratorio PostgreSQL.");
            System.out.println(scalar(admin.connection(), "SHOW server_version"));
            for (String db : List.of(SOURCE, DESTINATION, STAGING, APPROVAL, REJECT, MAINTENANCE)) execute(admin.connection(), "CREATE DATABASE " + db);
        }
        for (String database : List.of(APPROVAL, STAGING, REJECT)) {
            try (var target = open(port, database, driver, password)) {
                execute(target.connection(), "CREATE TABLE environment_marker(allowed boolean NOT NULL)");
                execute(target.connection(), "INSERT INTO environment_marker VALUES(" + !REJECT.equals(database) + ")");
            }
        }
        try (var source = open(port, SOURCE, driver, password); var target = open(port, DESTINATION, driver, password)) {
            SandboxProvidersTest.verifyNativeTransfer(ENGINE, source.connection());
            execute(source.connection(), "DROP TABLE transfer_copy, transfer_source");
            verifyBackup(source, target, root);
            verifyInspection(source);
            verifyReconnect(source, target);
        }
        try (var scratch = open(port, MAINTENANCE, driver, password)) {
            verifyMaintenance(scratch);
        }
        verifyPromotion(port, root, driver, password);
        java.util.Arrays.fill(password, '\0');
        System.out.println("NativePostgresRestoreTest: round trip, reconnect, constraints, editor and TLS staging OK");
    }

    private static void verifyMaintenance(JdbcSession session) throws Exception {
        var connection = session.connection();
        execute(connection, "CREATE SCHEMA app_inventory");
        execute(connection, "CREATE TABLE public.parent(id int PRIMARY KEY)");
        execute(connection, "CREATE TABLE app_inventory.child(id int REFERENCES public.parent(id))");
        execute(connection, "CREATE VIEW public.keep_view AS SELECT 1 AS n");
        execute(connection, "INSERT INTO public.parent VALUES(3)");
        execute(connection, "INSERT INTO app_inventory.child VALUES(3)");
        var scope = new SchemaItem(SchemaItem.Kind.SCHEMA, MAINTENANCE, null, MAINTENANCE, "");
        var empty = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
        if (!empty.tables().equals(List.of("app_inventory.child", "public.parent"))) throw new AssertionError(empty.tables());
        DatabaseTableMaintenance.execute(session, empty);
        equal("0", scalar(connection, "SELECT COUNT(*) FROM public.parent"));
        equal("0", scalar(connection, "SELECT COUNT(*) FROM app_inventory.child"));

        execute(connection, "CREATE VIEW public.depends_on_parent AS SELECT id FROM public.parent");
        var drop = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.DROP);
        try {
            DatabaseTableMaintenance.execute(session, drop);
            throw new AssertionError("A dependent view must prevent the drop");
        } catch (SQLException expected) {
            equal("2BP01", expected.getSQLState());
        }
        equal("0", scalar(connection, "SELECT COUNT(*) FROM app_inventory.child"));
        execute(connection, "DROP VIEW public.depends_on_parent");
        DatabaseTableMaintenance.execute(session, drop);
        if (!DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY).tables().isEmpty())
            throw new AssertionError("Tables remain after the confirmed drop");
        equal("1", scalar(connection, "SELECT n FROM public.keep_view"));
        System.out.println("PostgreSQL database maintenance: OK (scoped catalog, FK order, rollback and views)");
    }

    private static void verifyReconnect(JdbcSession source, JdbcSession target) throws SQLException {
        var connection = source.connection();
        connection.setSchema("inventory");
        String old = scalar(connection, "SELECT pg_backend_pid()");
        String independent = scalar(target.connection(), "SELECT pg_backend_pid()");
        equal("1", scalar(target.connection(), "SELECT CASE WHEN pg_terminate_backend("
                + Integer.parseInt(old) + ",5000) THEN 1 ELSE 0 END"));
        ManagedConnection.maintain(connection);
        if (old.equals(scalar(connection, "SELECT pg_backend_pid()")))
            throw new AssertionError("La sesión no abrió una conexión nueva");
        equal(SOURCE, scalar(connection, "SELECT current_database()"));
        equal("inventory", scalar(connection, "SELECT current_schema()"));
        equal("1", scalar(connection, "SELECT COUNT(*) FROM parent"));
        equal(independent, scalar(target.connection(), "SELECT pg_backend_pid()"));
    }

    private static JdbcSession open(int port, String database, Path driver, char[] password) throws Exception {
        var profile = new ConnectionProfile("", database, ENGINE, "127.0.0.1", port, database, "qa",
                ENGINE.buildUrl("127.0.0.1", port, database) + "?sslmode=require", ENGINE.driverClass(), driver.toString(), false);
        return JdbcSession.open(profile, password);
    }

    private static void verifyBackup(JdbcSession source, JdbcSession target, Path root) throws Exception {
        Connection origin = source.connection(), destination = target.connection();
        execute(origin, "CREATE SCHEMA inventory");
        origin.setSchema("inventory");
        execute(origin, "CREATE TABLE parent(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, label text NOT NULL)");
        execute(origin, "CREATE TABLE child(id integer PRIMARY KEY, parent_id bigint REFERENCES parent(id), label text, "
                + "payload bytea, qty int CHECK(qty>=0), data jsonb, doubled int GENERATED ALWAYS AS (qty*2) STORED)");
        execute(origin, "CREATE UNIQUE INDEX qualified_native ON child(lower(label)) INCLUDE (qty) WHERE qty>0");
        execute(origin, "INSERT INTO parent(id,label) OVERRIDING SYSTEM VALUE VALUES(8,'demo')");
        execute(origin, "INSERT INTO child(id,parent_id,label,payload,qty,data) VALUES (1,8,'Español 🌱 '' \\',decode('00ff','hex'),4,'{\"part\":9}'::jsonb)");
        execute(origin, "CREATE VIEW z_base AS SELECT id,data #>> '{part}' AS part FROM child");
        execute(origin, "CREATE VIEW a_nested AS SELECT part FROM z_base");
        Path file = root.resolve("backup.sql");
        var list = PortableBackupService.objects(origin, SOURCE);
        equal(4, list.size());
        var report = PortableBackupService.write(origin, ENGINE, SOURCE, list,
                new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, true, true, true),
                file, new SqlTransferControl(), ignored -> {});
        equal(2L, report.rows());
        var analyzed = SqlImportService.analyze(file, ENGINE, new SqlTransferControl());
        equal(analyzed.statements(), PortableBackupService.restore(destination, ENGINE, analyzed,
                new SqlTransferControl(), ignored -> {}).executed());
        equal("Español 🌱 ' \\", scalar(destination, "SELECT label FROM inventory.child"));
        equal("00ff", scalar(destination, "SELECT encode(payload,'hex') FROM inventory.child"));
        equal("8", scalar(destination, "SELECT doubled FROM inventory.child"));
        equal("9", scalar(destination, "SELECT part FROM inventory.a_nested"));
        reject(destination, "INSERT INTO inventory.child(id,parent_id,qty) VALUES (2,999,1)", "23503");
        reject(destination, "INSERT INTO inventory.child(id,parent_id,qty) VALUES (2,8,-1)", "23514");
        reject(destination, "INSERT INTO inventory.child(id,parent_id,label,qty) SELECT 2,8,upper(label),4 FROM inventory.child WHERE id=1", "23505");
        execute(destination, "INSERT INTO inventory.parent(label) VALUES ('restored')");
        equal("9", scalar(destination, "SELECT MAX(id) FROM inventory.parent"));
        equal("1", scalar(origin, "SELECT COUNT(*) FROM parent"));

        Path damaged = root.resolve("tampered.sql");
        Files.writeString(damaged, "SELECT 1;");
        var before = SqlImportService.analyze(damaged, ENGINE, new SqlTransferControl());
        Files.writeString(damaged, "DELETE FROM inventory.child;");
        try {
            PortableBackupService.restore(destination, ENGINE, before, new SqlTransferControl(), ignored -> {});
            throw new AssertionError("Se aceptó un archivo modificado");
        } catch (java.io.IOException expected) { equal("1", scalar(destination, "SELECT COUNT(*) FROM inventory.child")); }

        Files.writeString(damaged, "INSERT INTO inventory.child(id,qty) VALUES(7,2);\nINVALID SQL;");
        try {
            PortableBackupService.restore(destination, ENGINE, SqlImportService.analyze(damaged, ENGINE, new SqlTransferControl()),
                    new SqlTransferControl(), ignored -> {});
            throw new AssertionError("Se aceptó un archivo inválido");
        } catch (SqlImportService.ImportFailure expected) { equal("0", scalar(destination, "SELECT COUNT(*) FROM inventory.child WHERE id=7")); }
    }

    private static void verifyInspection(JdbcSession source) throws Exception {
        var type = SqlSemanticInspection.inspect("SELECT c.qty, c.missing FROM inventory.child c WHERE c.qty='texto';", ENGINE, 1, source, SOURCE);
        equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "c.missing"),
                new SqlSemanticInspection.Issue(1, "TYPE", "c.qty")), type);
        equal(List.of(), SqlSemanticInspection.inspect("SELECT c.qty FROM inventory.child c WHERE c.qty='42';", ENGINE, 1, source, SOURCE));
        String script = "SELECT 1;\nWITH ready(qty) AS (SELECT child.qty FROM inventory.child)\n"
                + "SELECT ready.missing FROM ready; SELECT child.other FROM inventory.child;";
        var findings = SqlSemanticInspection.findings(script, ENGINE, 11, source, SOURCE);
        equal(List.of(new SqlSemanticInspection.Issue(13, "PROJECTION", "ready.missing"),
                new SqlSemanticInspection.Issue(13, "COLUMN", "child.other")),
                findings.stream().map(SqlSemanticInspection.Finding::issue).toList());
        equal(List.of("missing", "other"), findings.stream().map(f -> script.substring(f.start(), f.end())).toList());
    }

    private static void verifyPromotion(int port, Path root, Path driver, char[] password) throws Exception {
        Path migrations = Files.createDirectory(root.resolve("migrations"));
        Path artifact = Files.createDirectory(migrations.resolve("V1__staging"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"POSTGRESQL\",\"requiresApproval\":true}");
        Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE stage_probe(id integer PRIMARY KEY);\nINSERT INTO stage_probe VALUES(12);");
        Files.writeString(artifact.resolve("verify.sql"), "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        var evidence = MigrationSandboxService.run(ENGINE, () -> {
            JdbcSession sandbox = open(port, APPROVAL, driver, password);
            return new MigrationSandboxService.SandboxTarget(ENGINE, "TESTING", APPROVAL, true, sandbox.connection(),
                    new MigrationSandboxService.IsolationEvidence("PostgreSQL de prueba", "qa-run", APPROVAL, true, true), sandbox);
        }, artifact, () -> false);
        if (!evidence.success()) throw new AssertionError(evidence.errors());
        MigrationApprovalService.write(artifact, evidence);
        String result = promote(root, migrations, STAGING, port, 0);
        if (!result.contains("\"applied\":1")) throw new AssertionError(result);
        if (!promote(root, migrations, STAGING, port, 0).contains("\"applied\":0")) throw new AssertionError("Migración repetida");
        if (!promote(root, migrations, REJECT, port, 1).contains("22000")) throw new AssertionError("Se aceptó verify.sql sin filas");
        try (var staging = open(port, STAGING, driver, password); var rejected = open(port, REJECT, driver, password)) {
            equal("12", scalar(staging.connection(), "SELECT id FROM stage_probe"));
            equal("1", scalar(staging.connection(), "SELECT COUNT(*) FROM adisdb_schema_history WHERE success"));
            equal("0", scalar(rejected.connection(), "SELECT COUNT(*) FROM pg_tables WHERE tablename='stage_probe'"));
        }
    }

    private static String promote(Path root, Path migrations, String db, int port, int exit) throws Exception {
        var executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(executable, "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                "-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli", "migration", "promote",
                "POSTGRESQL", migrations.toString(), "staging", "localhost:" + port + "/" + db, "APLICAR").redirectErrorStream(true);
        var env = process.environment();
        env.put("ADISDB_PROMOTION_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_HOST", "localhost");
        env.put("ADISDB_PROMOTION_PORT", Integer.toString(port));
        env.put("ADISDB_PROMOTION_DATABASE", db);
        env.put("ADISDB_PROMOTION_USER", "qa");
        env.put("ADISDB_PROMOTION_PASSWORD", System.getenv("ADISDB_NATIVE_QA_PASSWORD"));
        env.put("ADISDB_PROMOTION_TLS_CA", root.resolve("server.crt").toString());
        var running = process.start();
        if (!running.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)) {
            running.destroyForcibly();
            throw new AssertionError("La promoción de prueba excedió el tiempo");
        }
        String output = new String(running.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (running.exitValue() != exit) throw new AssertionError(output);
        return output;
    }

    private static void reject(Connection connection, String sql, String state) throws Exception {
        try { execute(connection, sql); }
        catch (SQLException error) { equal(state, error.getSQLState()); return; }
        throw new AssertionError("Se aceptó SQL que viola una restricción");
    }
    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute(sql); }
    }
    private static String scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            if (!rows.next()) throw new AssertionError(sql);
            return rows.getString(1);
        }
    }
    private static void equal(Object expected, Object current) {
        if (!java.util.Objects.equals(expected, current)) throw new AssertionError(expected + " != " + current);
    }
}
