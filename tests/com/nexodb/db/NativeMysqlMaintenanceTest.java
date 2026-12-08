package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.ui.QueryPanel;
import com.nexodb.ui.SqlEditorPane;
import com.nexodb.util.BackgroundOperations;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import javax.swing.JCheckBox;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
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
            verifyDropPreview(editor, engine);
            verifyResponsiveReview(editor);
            var snapshot = prepare(editor);
            require(snapshot.plan().tables().equals(List.of(TARGET + ".child", TARGET + ".parent")), "Wrong dependency order");
            verifyResponsiveDrop(editor, snapshot);
            require(prepare(editor).plan().tables().equals(List.of(TARGET + ".parent")), "Cancellation did not stop the second DROP");
            var remaining = prepare(editor);
            DatabaseTableMaintenance.execute(editor, remaining, remaining.target());
            require(prepare(editor).plan().tables().isEmpty(), "The final reviewed table was not removed");
            editor.execute("SELECT id FROM " + OUTSIDE + ".untouched", 1);
            verifyDropDatabaseMessages(editor);
            verifyLongTableBatch(editor);
            System.out.println(engine + " " + editor.connection().getMetaData().getDatabaseProductVersion()
                    + ": DROP DATABASE editor messages, confirmed table messages, lock wait, cancellation and external scope OK");
        }
    }

    private static DatabaseTableMaintenance.Review prepare(JdbcSession editor) throws SQLException {
        return DatabaseTableMaintenance.prepare(editor, SCHEMA, TableMaintenance.DROP);
    }

    private static void verifyDropPreview(JdbcSession editor, DatabaseType engine) throws Exception {
        var parsed = SqlExecutionPolicy.droppedDatabase("-- Database maintenance\nDROP DATABASE IF EXISTS `" + TARGET + "`;", engine);
        require(parsed.orElseThrow().equals(TARGET), "The DROP DATABASE target was not parsed");
        require(SqlExecutionPolicy.droppedDatabase("DROP SCHEMA `a``b`;", engine).orElseThrow().equals("a`b"),
                "The MySQL schema alias did not preserve the name");
        require(SqlExecutionPolicy.droppedDatabase("DROP DATABASE " + TARGET + "; SELECT 1", engine).isEmpty(),
                "The preview accepted more than one statement");
        require(SqlExecutionPolicy.droppedDatabase("`DROP` `DATABASE` " + TARGET, engine).isEmpty(),
                "Quoted names were interpreted as keywords");
        var visible = SqlBackupService.dropPreview(editor, parsed.orElseThrow());
        require(visible.stream().map(SqlBackupService.ObjectInfo::name).toList().equals(List.of("child", "parent", "sample_view")),
                "The inventory did not match the selected database: " + visible);
        require(visible.get(2).kind() == SqlBackupService.Kind.VIEW, "A view was reported as a table");
    }

    private static void verifyDropDatabaseMessages(JdbcSession editor) throws Exception {
        editor.connection().setCatalog(OUTSIDE);
        editor.execute("CREATE TABLE " + TARGET + ".held_table(id int PRIMARY KEY)", 0);
        var completed = new CountDownLatch(1);
        var panel = onEdt(() -> {
            var query = new QueryPanel(ignored -> {}, busy -> { if (!busy) completed.countDown(); });
            field("session").set(query, editor);
            field("confirm").set(query, (BiPredicate<String, String>) (title, preview) -> preview.contains("DROP DATABASE"));
            ((JCheckBox) field("readOnly").get(query)).setSelected(false);
            ((SqlEditorPane) field("editor").get(query)).restoreText("-- fixture\nDROP DATABASE `" + TARGET + "`;");
            return query;
        });
        try (var locker = editor.openAuxiliary(false)) {
            locker.connection().setCatalog(TARGET);
            locker.connection().setAutoCommit(false);
            locker.execute("SELECT id FROM held_table", 1);
            SwingUtilities.invokeAndWait(panel::executeCurrent);
            String waiting = "";
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(22);
            while (System.nanoTime() < deadline) {
                waiting = messages(panel);
                if (waiting.contains("Esperando la respuesta del servidor") || completed.getCount() == 0) break;
                Thread.sleep(150);
            }
            require(waiting.contains("Tabla · held_table") && waiting.contains("Vista · sample_view")
                    && waiting.contains("Esperando la respuesta del servidor")
                    && !waiting.contains("El servidor completó"), waiting);
            locker.connection().rollback();
            require(completed.await(12, TimeUnit.SECONDS), "DROP DATABASE did not finish after releasing the lock");
            require(messages(panel).contains("El servidor completó DROP DATABASE · " + TARGET), messages(panel));
            onEdt(() -> {
                var tabs = (JTabbedPane) field("outputTabs").get(panel);
                require(tabs.getSelectedComponent() == field("messagesScroll").get(panel), "Messages was not selected");
                return null;
            });
            require(SqlBackupService.dropPreview(editor, TARGET).isEmpty(), "DROP DATABASE left visible objects");
            editor.execute("SELECT id FROM " + OUTSIDE + ".untouched", 1);
        } finally {
            SwingUtilities.invokeAndWait(panel::disposePanel);
        }
    }

    private static String messages(QueryPanel query) throws Exception {
        return onEdt(() -> ((JTextArea) field("messages").get(query)).getText());
    }

    private static void verifyLongTableBatch(JdbcSession editor) throws Exception {
        editor.execute("CREATE DATABASE " + TARGET, 0);
        try (var seed = editor.connection().createStatement()) {
            for (int index = 0; index < 515; index++) {
                seed.executeUpdate("CREATE TABLE " + TARGET + ".fixture_" + index + "(id int PRIMARY KEY)");
            }
        }
        var review = prepare(editor);
        require(review.plan().tables().size() == 515, "The reviewed batch is incomplete");
        BackgroundOperations.configure(3, 2, 5, false);
        var paused = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var confirmed = new java.util.concurrent.atomic.AtomicInteger();
        var control = new DatabaseTableMaintenance.Control((percent, detail) -> {}, message -> {
            if (message.startsWith("Eliminada") && confirmed.incrementAndGet() == 352) {
                paused.countDown();
                await(resume);
            }
        });
        var operation = BackgroundOperations.create(BackgroundOperations.Kind.MIGRATION, "Mantenimiento de prueba",
                editor.profile().name(), control::cancel, null, 0);
        var workers = Executors.newSingleThreadExecutor();
        try {
            var pending = workers.submit(() -> {
                operation.awaitTurn();
                DatabaseTableMaintenance.execute(editor, review, review.target(), control);
                operation.complete("515 tablas");
                return null;
            });
            require(paused.await(24, TimeUnit.SECONDS), "The batch did not reach the original interruption point");
            var expired = new CountDownLatch(1);
            var ordinary = BackgroundOperations.create(BackgroundOperations.Kind.QUERY, "Operación con plazo",
                    editor.profile().name(), expired::countDown, null);
            ordinary.awaitTurn();
            require(expired.await(8, TimeUnit.SECONDS), "The ordinary deadline did not expire");
            require(ordinary.snapshot().timedOut(), "The ordinary operation did not report its timeout");
            require(operation.snapshot().state() == BackgroundOperations.State.RUNNING,
                    "The maintenance batch expired while waiting between tables");
            invokeEditor(editor);
            resume.countDown();
            pending.get(24, TimeUnit.SECONDS);
            require(confirmed.get() == 515 && operation.snapshot().state() == BackgroundOperations.State.COMPLETED,
                    "Expected all 515 tables to be confirmed");
            require(prepare(editor).plan().tables().isEmpty(), "Some tables remain after the completed batch");
            editor.execute("SELECT id FROM " + OUTSIDE + ".untouched", 1);
            System.out.println("Maintenance batch: 515/515 confirmed after the ordinary deadline, including the last 163 tables");
        } finally {
            resume.countDown();
            operation.close();
            workers.shutdownNow();
        }
    }

    private static java.lang.reflect.Field field(String name) throws ReflectiveOperationException {
        var field = QueryPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T onEdt(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(3, TimeUnit.SECONDS);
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
        var notices = new CopyOnWriteArrayList<String>();
        var control = new DatabaseTableMaintenance.Control((percent, message) -> {
            if (percent == 0) executing.countDown();
            if (percent == 50) {
                stopAfterOne.countDown();
                await(allowNext);
            }
        }, notices::add);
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
            require(notices.stream().noneMatch(message -> message.startsWith("Eliminada")), "A blocked table was reported as deleted");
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
            require(notices.equals(List.of("Eliminando · " + TARGET + ".child", "Eliminada · " + TARGET + ".child")),
                    "Messages did not distinguish dispatch from completed work: " + notices);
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
