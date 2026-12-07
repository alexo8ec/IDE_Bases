package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

public final class NativeMariaDbEditorCancellationTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path directory = Path.of(args[1]).resolve("data");
        if (port < 1024 || port == 3306 || port == 3307
                || !directory.getParent().getFileName().toString().startsWith("adisdb-maria-editor-")
                || !Files.isDirectory(directory.resolve("mysql"))) {
            throw new AssertionError("The disposable MariaDB fixture is required");
        }
        System.setProperty("nexodb.settingsFile", directory.getParent().resolve("settings.properties").toString());
        String url = "jdbc:mariadb://127.0.0.1:" + port + "/mysql";
        var profile = new ConnectionProfile("editor-fixture", "MariaDB editor test", DatabaseType.MARIADB,
                "127.0.0.1", port, "mysql", "root", url, DatabaseType.MARIADB.driverClass(), args[2], false);
        char[] password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, password); var observer = JdbcSession.open(profile, password)) {
            var actual = Path.of(scalar(session, "SELECT @@datadir").toString());
            var observing = Path.of(scalar(observer, "SELECT @@datadir").toString());
            if (!Files.isSameFile(actual, directory) || !Files.isSameFile(observing, directory)) {
                throw new AssertionError("The connection is outside the test directory");
            }
            long connectionId = ((Number) scalar(session, "SELECT CONNECTION_ID()")).longValue();
            verify(session, observer, connectionId, false);
            verify(session, observer, connectionId, true);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
        System.out.println("NativeMariaDbEditorCancellationTest: OK (button, Escape with pending completion, same connection and next result)");
        System.exit(0);
    }

    private static void verify(JdbcSession session, JdbcSession observer, long connectionId, boolean keyboard) throws Exception {
        var busy = new AtomicBoolean();
        var panel = edt(() -> {
            var query = new QueryPanel(status -> {}, busy::set, null);
            var boundSession = QueryPanel.class.getDeclaredField("session");
            boundSession.setAccessible(true);
            boundSession.set(query, session);
            showSql(query, "SELECT SLEEP(30) AS wait_for_editor; SELECT 19");
            return query;
        });
        try (var observing = observer.connection().prepareStatement("""
                 SELECT COUNT(*) FROM information_schema.PROCESSLIST
                 WHERE ID = ? AND STATE = 'User sleep'
                 """)) {
            observing.setQueryTimeout(4);
            observing.setLong(1, connectionId);
            await(() -> {
                try (var rows = observing.executeQuery()) {
                    return rows.next() && rows.getInt(1) == 1;
                }
            }, "waiting for the active MariaDB query");
            if (((Number) scalar(observer, "SELECT 42")).intValue() != 42) {
                throw new AssertionError("The independent connection did not respond");
            }
            edt(() -> {
                if (keyboard) {
                    var pending = (Timer) field(panel, "completionTimer");
                    pending.setInitialDelay(20_000);
                    pending.restart();
                    panel.cancelCurrent();
                } else {
                    ((JButton) field(panel, "cancel")).doClick(0);
                }
                return null;
            });
            await(() -> !busy.get(), keyboard ? "waiting for Escape cancellation" : "waiting for button cancellation");
            if (((Number) scalar(session, "SELECT CONNECTION_ID()")).longValue() != connectionId) {
                throw new AssertionError("The editor replaced the original connection");
            }
            edt(() -> {
                if (((JTabbedPane) field(panel, "outputTabs")).getTabCount() != 1) {
                    throw new AssertionError("The cancelled batch showed other statements");
                }
                showSql(panel, "SELECT 42 AS fixture_value");
                return null;
            });
            await(() -> !busy.get(), "running the next query");
            edt(() -> {
                var tabs = (JTabbedPane) field(panel, "outputTabs");
                if (!(tabs.getComponentAt(0) instanceof QueryResultPanel grid)
                        || ((Number) grid.result().rows().get(0).get(0)).intValue() != 42) {
                    throw new AssertionError("The next query did not return its result");
                }
                return null;
            });
        } finally {
            edt(() -> { panel.disposePanel(); return null; });
        }
    }

    private static Object scalar(JdbcSession session, String sql) throws Exception {
        try (var statement = session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(4);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new AssertionError("Missing fixture scalar");
                return rows.getObject(1);
            }
        }
    }

    private static void showSql(QueryPanel panel, String sql) throws Exception {
        var editor = (SqlEditorPane) field(panel, "editor");
        editor.restoreText(sql);
        editor.setCaretPosition(0);
        panel.executeCurrent();
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        var member = object.getClass().getDeclaredField(name);
        member.setAccessible(true);
        return member.get(object);
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(4, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, String stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Timed out " + stage);
    }
}
