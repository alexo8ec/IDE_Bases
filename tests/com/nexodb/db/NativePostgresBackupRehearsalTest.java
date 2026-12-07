package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.AdisDbCli;
import com.nexodb.ui.NativePostgresBackupRehearsalWindowTest;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class NativePostgresBackupRehearsalTest {
    private static final String SCHEMA = "Catálogo QA";

    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[1]);
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) {
            throw new AssertionError("The disposable PostgreSQL fixture is required");
        }
        System.setProperty("nexodb.settingsFile", fixture.resolve("settings.properties").toString());
        int port = Integer.parseInt(args[0]);
        var input = fixture.resolve("backup.sql");
        try (var source = open(port, fixture, args[2], "postgres")) {
            requireFixture(source, fixture);
            var connection = source.connection();
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE adisdb_rehearsal");
                statement.execute("CREATE SCHEMA \"Catálogo QA\"");
                connection.setSchema(SCHEMA);
                statement.execute("CREATE TABLE parent(id bigint PRIMARY KEY, etiqueta text, recurso bytea)");
                statement.execute("CREATE TABLE child(id bigint PRIMARY KEY, parent_id bigint REFERENCES parent(id))");
                statement.execute("CREATE VIEW visible_rows AS SELECT id FROM child");
                statement.execute("INSERT INTO parent VALUES(1,'Verificación',decode('0012ab','hex'))");
                statement.execute("INSERT INTO child VALUES(2,1)");
            }
            var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA,
                    false, false, false, true, true, true);
            SqlBackupService.Report saved;
            try (var reader = source.openAuxiliary(true)) {
                requireFixture(reader, fixture);
                reader.connection().setSchema(SCHEMA);
                saved = SqlBackupService.writeDatabase(reader, "postgres", options, input, new SqlTransferControl());
            }
            BackupCatalog.record(input, "native-rehearsal", "QA", DatabaseType.POSTGRESQL, "postgres", saved.rows());

            var rehearsal = BackupRehearsal.run(input, new SqlTransferControl(), () -> {
                var disposable = open(port, fixture, args[2], "adisdb_rehearsal");
                try {
                    requireFixture(disposable, fixture);
                    String identity = "native-postgres-rehearsal";
                    return new MigrationSandboxService.SandboxTarget(DatabaseType.POSTGRESQL, "TESTING",
                            identity, true, disposable.connection(),
                            new MigrationSandboxService.IsolationEvidence("temporary PostgreSQL TLS cluster",
                                    "rehearsal-fixture", identity, true, true), disposable);
                } catch (Exception error) {
                    disposable.close();
                    throw error;
                }
            });
            if (!rehearsal.passed() || rehearsal.restoredRows() != 2 || rehearsal.tables() != 2 || rehearsal.views() != 1) {
                throw new AssertionError("Review did not count the restored objects: " + rehearsal);
            }
            try (var target = open(port, fixture, args[2], "adisdb_rehearsal")) {
                requireFixture(target, fixture);
                target.connection().setSchema(SCHEMA);
                try (var statement = target.connection().createStatement()) {
                    try (var row = statement.executeQuery("SELECT etiqueta,encode(recurso,'hex') FROM parent")) {
                        if (!row.next() || !"Verificación".equals(row.getString(1)) || !"0012ab".equals(row.getString(2))) {
                            throw new AssertionError("Unicode or binary data changed during restore");
                        }
                    }
                    try {
                        statement.execute("INSERT INTO child VALUES(3,99)");
                        throw new AssertionError("The restored foreign key did not reject an orphan");
                    } catch (java.sql.SQLException expected) {
                        if (!"23503".equals(expected.getSQLState())) throw expected;
                    }
                }
            }
            Path bin = Path.of(System.getenv("ADISDB_QA_PG_BIN"));
            verifyCli(input, bin);
            cancelWhilePreparing(input, bin);
            if (!java.awt.GraphicsEnvironment.isHeadless()) NativePostgresBackupRehearsalWindowTest.verify(input, bin);
            checkCleanup();
        }
        System.out.println("NativePostgresBackupRehearsalTest: OK (portable backup, isolated restoration, named schema, counts, Unicode, bytea and FK)");
        System.exit(0);
    }

    private static void cancelWhilePreparing(Path backup, Path bin) throws Exception {
        var control = new SqlTransferControl();
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var pending = worker.submit(() -> BackupRehearsal.runWithPostgresBinaries(backup, control, bin));
            long deadline = System.nanoTime() + java.time.Duration.ofSeconds(8).toNanos();
            while (!hasTemporaryCluster() && !pending.isDone() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            if (!hasTemporaryCluster() || pending.isDone()) {
                throw new AssertionError("No ongoing PostgreSQL preparation was available to cancel");
            }
            control.cancel();
            try {
                pending.get(15, java.util.concurrent.TimeUnit.SECONDS);
                throw new AssertionError("The rehearsal continued after cancellation during preparation");
            } catch (java.util.concurrent.ExecutionException stopped) {
                if (!(stopped.getCause() instanceof java.util.concurrent.CancellationException)
                        || stopped.getCause().getSuppressed().length != 0) throw stopped;
            }
            checkCleanup();
            System.out.println("NativePostgresBackupRehearsalTest: preparing instance cancelled and removed");
        } finally {
            control.cancel();
            worker.shutdownNow();
        }
    }

    private static void verifyCli(Path backup, Path bin) throws Exception {
        var output = new ByteArrayOutputStream();
        var errors = new ByteArrayOutputStream();
        try (var out = new PrintStream(output, true, StandardCharsets.UTF_8);
             var err = new PrintStream(errors, true, StandardCharsets.UTF_8)) {
            int code = AdisDbCli.run(new String[]{"backup", "rehearse", backup.toString(), "--pg-bin", bin.toString()}, out, err);
            String report = output.toString(StandardCharsets.UTF_8);
            if (code != 0 || !report.contains("\"restoredRows\":2") || !report.contains("\"success\":true")) {
                throw new AssertionError("Local PostgreSQL CLI rehearsal failed: " + errors.toString(StandardCharsets.UTF_8));
            }
        }
        checkCleanup();
        System.out.println("NativePostgresBackupRehearsalTest: CLI PASSED (new cluster, SQL restored and cluster deleted)");
    }

    private static void checkCleanup() throws Exception {
        if (hasTemporaryCluster()) throw new AssertionError("The rehearsal left its temporary cluster behind");
    }

    private static boolean hasTemporaryCluster() throws Exception {
        try (var paths = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return paths.anyMatch(path -> path.getFileName().toString().startsWith("adisdb-backup-postgres-"));
        }
    }

    private static JdbcSession open(int port, Path fixture, String driver, String database) throws Exception {
        String url = "jdbc:postgresql://localhost:" + port + "/" + database + "?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("pg-rehearsal", "Restore fixture", DatabaseType.POSTGRESQL,
                "localhost", port, database, "qa", url, DatabaseType.POSTGRESQL.driverClass(), driver, false);
        char[] token = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try { return JdbcSession.open(profile, token); }
        finally { java.util.Arrays.fill(token, '\0'); }
    }

    private static void requireFixture(JdbcSession session, Path fixture) throws Exception {
        try (var sql = session.connection().createStatement(); var rows = sql.executeQuery("SHOW data_directory")) {
            if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data"))) {
                throw new AssertionError("Refusing a server outside the disposable fixture");
            }
        }
    }
}
