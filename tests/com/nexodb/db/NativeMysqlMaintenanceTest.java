package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;

public final class NativeMysqlMaintenanceTest {
    private static final String TARGET = "adisdb_sync";
    private static final String OUTSIDE = "adisdb_sync_restore";
    private static final SchemaItem SCHEMA = new SchemaItem(SchemaItem.Kind.SCHEMA, TARGET, null, TARGET, "");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]);
        require(port > 1024 && port != 3306 && port != 3307
                && fixture.getFileName().toString().startsWith("adisdb-maria-editor-"), "A disposable database is required");
        boolean mysql = args[3].equals("mysql");
        var engine = mysql ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        var profile = new ConnectionProfile("maintenance-fixture", "Temporary maintenance", engine,
                "127.0.0.1", port, "", mysql ? "adisdb_fixture" : "root",
                (mysql ? "jdbc:mysql" : "jdbc:mariadb") + "://127.0.0.1:" + port
                        + (mysql ? "/?sslMode=REQUIRED" : "/?sslMode=disable"),
                engine.driverClass(), args[2], false);
        System.setProperty("nexodb.settingsFile", fixture.resolve("settings.properties").toString());
        try (var editor = JdbcSession.open(profile, System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray())) {
            try (var query = editor.connection().createStatement(); var rows = query.executeQuery("SELECT @@datadir")) {
                require(rows.next() && Files.isSameFile(fixture.resolve("data"), Path.of(rows.getString(1))),
                        "The server is outside the disposable fixture");
            }
            editor.execute("CREATE DATABASE " + TARGET, 0);
            editor.execute("CREATE DATABASE " + OUTSIDE, 0);
            editor.connection().setCatalog(TARGET);
            editor.execute("CREATE TABLE parent(id int PRIMARY KEY)", 0);
            editor.execute("CREATE TABLE child(id int PRIMARY KEY, parent_id int,"
                    + " CONSTRAINT family_fk FOREIGN KEY (parent_id) REFERENCES parent(id))", 0);
            editor.execute("CREATE VIEW sample_view AS SELECT id FROM parent", 0);
            editor.execute("CREATE TABLE " + OUTSIDE + ".guarded(id int PRIMARY KEY,"
                    + " parent_id int, FOREIGN KEY (parent_id) REFERENCES " + TARGET + ".parent(id))", 0);
            try {
                prepare(editor);
                throw new AssertionError("The review accepted a reference from another database");
            } catch (SQLException denied) {
                require(denied.getMessage().contains("guarded"), denied.toString());
            }
            editor.execute("DROP TABLE " + OUTSIDE + ".guarded", 0);
            editor.execute("CREATE TABLE " + OUTSIDE + ".untouched(id int PRIMARY KEY)", 0);
            verifyResponsiveReview(editor);
            var snapshot = prepare(editor);
            require(snapshot.plan().tables().equals(List.of(TARGET + ".child", TARGET + ".parent")), "Wrong dependency order");
            verifyResponsiveDrop(editor, snapshot);
            require(prepare(editor).plan().tables().equals(List.of(TARGET + ".parent")), "Cancellation did not stop the second DROP");
            var remaining = prepare(editor);
            DatabaseTableMaintenance.execute(editor, remaining, remaining.target());
            require(prepare(editor).plan().tables().isEmpty(), "The final reviewed table was not removed");
            editor.execute("SELECT id FROM " + OUTSIDE + ".untouched", 1);
            System.out.println(engine + " " + editor.connection().getMetaData().getDatabaseProductVersion()
                    + ": independent review and lock wait, cancellation, dependency order and external scope OK");
        }
    }

    private static DatabaseTableMaintenance.Review prepare(JdbcSession editor) throws SQLException {
        return DatabaseTableMaintenance.prepare(editor, SCHEMA, TableMaintenance.DROP);
    }

    private static void verifyResponsiveReview(JdbcSession editor) throws Exception {
        var paused = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var control = new DatabaseTableMaintenance.Control((percent, message) -> {
            if (message.contains("claves foráneas")) {
                paused.countDown();
                await(release);
            }
        });
        var workers = Executors.newSingleThreadExecutor();
        try {
            var pending = workers.submit(() -> DatabaseTableMaintenance.prepare(editor, SCHEMA, TableMaintenance.DROP, control));
            require(paused.await(10, TimeUnit.SECONDS), "The review never reached the catalog read");
            invokeEditor(editor);
            control.cancel();
            release.countDown();
            try {
                pending.get(10, TimeUnit.SECONDS);
                throw new AssertionError("A canceled review still returned an approval");
            } catch (java.util.concurrent.ExecutionException stopped) {
                require(stopped.getCause() instanceof SQLException sql && "57014".equals(sql.getSQLState()), stopped.toString());
            }
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
    }

    private static void verifyResponsiveDrop(JdbcSession editor, DatabaseTableMaintenance.Review review) throws Exception {
        var executing = new CountDownLatch(1);
        var stopAfterOne = new CountDownLatch(1);
        var allowNext = new CountDownLatch(1);
        var control = new DatabaseTableMaintenance.Control((percent, message) -> {
            if (percent == 0) executing.countDown();
            if (percent == 50) {
                stopAfterOne.countDown();
                await(allowNext);
            }
        });
        var workers = Executors.newSingleThreadExecutor();
        try (var locker = editor.openAuxiliary(false)) {
            locker.connection().setAutoCommit(false);
            locker.execute("SELECT id FROM child", 1);
            var pending = workers.submit(() -> {
                DatabaseTableMaintenance.execute(editor, review, review.target(), control);
                return null;
            });
            require(executing.await(10, TimeUnit.SECONDS), "DROP did not reach statement execution");
            invokeEditor(editor);
            require(stopAfterOne.getCount() == 1, "DROP did not respect the held metadata lock");
            locker.connection().rollback();
            require(stopAfterOne.await(10, TimeUnit.SECONDS), "DROP did not resume when the lock was released");
            control.cancel();
            allowNext.countDown();
            try {
                pending.get(10, TimeUnit.SECONDS);
                throw new AssertionError("A canceled batch applied every statement");
            } catch (java.util.concurrent.ExecutionException stopped) {
                require(stopped.getCause().getMessage().contains("1/2"), stopped.toString());
            }
        } finally {
            allowNext.countDown();
            workers.shutdownNow();
        }
    }

    private static void invokeEditor(JdbcSession editor) throws Exception {
        var callback = new FutureTask<>(() -> {
            editor.execute("SELECT 1", 1);
            return null;
        });
        SwingUtilities.invokeLater(callback);
        callback.get(3, TimeUnit.SECONDS);
    }

    private static void await(CountDownLatch latch) {
        try { require(latch.await(15, TimeUnit.SECONDS), "Timed out waiting for the test"); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw new AssertionError(stopped); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
