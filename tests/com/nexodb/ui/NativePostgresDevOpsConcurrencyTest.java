package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.lang.reflect.Method;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;

/** Confirms cancellation and unrelated queries stay responsive during a real catalog lock. */
public final class NativePostgresDevOpsConcurrencyTest {
    private static final int TABLES = 220;

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[1]);
        if (!root.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(root.resolve("data/PG_VERSION"))) {
            throw new AssertionError("The disposable PostgreSQL fixture is required");
        }
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        int port = Integer.parseInt(args[0]);
        try (var editor = open(port, root, args[2], "adisdb-devops-editor");
             var observer = open(port, root, args[2], "adisdb-devops-observer");
             var blocker = open(port, root, args[2], "adisdb-devops-blocker")) {
            requireFixture(editor, root);
            requireFixture(observer, root);
            requireFixture(blocker, root);
            try (var ddl = editor.connection().createStatement()) {
                for (int table = 0; table < TABLES; table++) {
                    ddl.execute("CREATE TABLE public.devops_" + table + "(id integer PRIMARY KEY, label text)");
                }
                ddl.execute("CREATE SCHEMA secondary_scope");
                ddl.execute("CREATE TABLE secondary_scope.devops_0(id bigint PRIMARY KEY)");
                ddl.execute("CREATE TABLE secondary_scope.schema_marker(id bigint PRIMARY KEY)");
                ddl.execute("CREATE ROLE devops_restricted_role");
                ddl.execute("GRANT USAGE ON SCHEMA secondary_scope TO devops_restricted_role");
            }
            var project = SqlProjectService.create(root.resolve("project"), "concurrency");
            var panel = edt(() -> new DatabaseDevOpsPanel(editor, "postgres", project, ignored -> {}));
            await(() -> edt(() -> field(panel, "comparisonWorker") == null), "initial comparison");
            var model = edt(() -> ((JTable) field(panel, "table")).getModel());
            if (edt(model::getRowCount) < TABLES) throw new AssertionError("The fixture catalog did not load completely");
            if (!"public".equals(edt(() -> field(panel, "reviewedNamespace")))
                    || edt(() -> contains(model, "schema_marker"))) {
                throw new AssertionError("The comparison crossed the active PostgreSQL schema");
            }
            var modelEvents = new AtomicInteger();
            edt(() -> { model.addTableModelListener(event -> modelEvents.incrementAndGet()); return null; });
            var compare = button(panel, "Comparar ahora");
            var cancel = button(panel, "Cancelar");

            int editorPid;
            try (var statement = editor.connection().createStatement();
                 var pid = statement.executeQuery("SELECT pg_backend_pid()")) {
                if (!pid.next()) throw new AssertionError("The editor backend was not found");
                editorPid = pid.getInt(1);
            }
            try (var state = observer.connection().prepareStatement("""
                         SELECT count(*) FROM pg_catalog.pg_stat_activity
                         WHERE application_name = 'adisdb-devops-editor' AND wait_event_type = 'Lock' AND pid <> ?
                         """);
                 var freeQuery = observer.connection().prepareStatement("SELECT 42")) {
                state.setQueryTimeout(3);
                state.setInt(1, editorPid);
                freeQuery.setQueryTimeout(3);
                exactValue(state, 0);
                exactValue(freeQuery, 42);
                blocker.connection().setAutoCommit(false);
                long independentMillis;
                try (var lock = blocker.connection().createStatement()) {
                    lock.setQueryTimeout(4);
                    lock.execute("LOCK TABLE pg_catalog.pg_class IN ACCESS EXCLUSIVE MODE NOWAIT");
                    edt(() -> { compare.doClick(0); return null; });
                    await(() -> {
                        try (var rows = state.executeQuery()) { return rows.next() && rows.getInt(1) == 1; }
                    }, "blocked catalog reader");
                    long begin = System.nanoTime();
                    exactValue(freeQuery, 42);
                    independentMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
                    edt(() -> {
                        cancel.doClick(0);
                        if (modelEvents.get() != 0) throw new AssertionError("Cancellation changed the displayed catalog");
                        return null;
                    });
                } finally {
                    blocker.connection().rollback();
                    blocker.connection().setAutoCommit(true);
                }
                await(() -> edt(() -> field(panel, "comparisonWorker") == null), "cancelled comparison cleanup");
                if (modelEvents.get() != 0 || !editor.isOpen()) {
                    throw new AssertionError("The cancelled comparison changed rows or closed the editor");
                }
                try (var ddl = editor.connection().createStatement()) {
                    ddl.execute("CREATE TABLE public.devops_added_after_cancel(id integer PRIMARY KEY)");
                }
                edt(() -> { compare.doClick(0); return null; });
                await(() -> edt(() -> field(panel, "comparisonWorker") == null), "retry");
                if (modelEvents.get() != 1 || !edt(() -> contains(model, "devops_added_after_cancel"))) {
                    throw new AssertionError("Retry did not obtain a fresh catalog");
                }
                editor.execute("SET search_path TO secondary_scope, public", 1);
                Method currentScope = panel.getClass().getDeclaredMethod("isReviewedSchemaActive");
                currentScope.setAccessible(true);
                if (Boolean.TRUE.equals(edt(() -> currentScope.invoke(panel)))) {
                    throw new AssertionError("A migration draft accepted an old schema selection");
                }
                edt(() -> { compare.doClick(0); return null; });
                await(() -> edt(() -> field(panel, "comparisonWorker") == null), "schema switch");
                if (!"secondary_scope".equals(edt(() -> field(panel, "reviewedNamespace")))
                        || !edt(() -> contains(model, "schema_marker"))
                        || edt(() -> contains(model, "devops_added_after_cancel"))) {
                    throw new AssertionError("The reused auxiliary session read objects from a different schema");
                }
                if (!Boolean.TRUE.equals(edt(() -> currentScope.invoke(panel)))) {
                    throw new AssertionError("A migration draft did not accept a freshly reviewed schema");
                }
                var change = edt(() -> ((java.util.List<?>) field(panel, "changes")).get(0));
                Method verify = panel.getClass().getDeclaredMethod("verifyFor", change.getClass());
                verify.setAccessible(true);
                String checkSql = edt(() -> (String) verify.invoke(panel, change));
                if (!checkSql.contains("secondary_scope") || !checkSql.contains("BASE TABLE")) {
                    throw new AssertionError("The generated verification did not preserve its schema and object kind");
                }
                try (var check = editor.connection().prepareStatement(checkSql)) { exactValue(check, 1); }

                int eventsBeforeRoleChange = modelEvents.get();
                editor.execute("SET ROLE devops_restricted_role", 1);
                try {
                    edt(() -> { compare.doClick(0); return null; });
                    await(() -> edt(NativePostgresDevOpsConcurrencyTest::errorDialog) != null, "restricted role");
                    edt(() -> {
                        JDialog error = errorDialog();
                        String message = String.valueOf(optionPane(error).getMessage());
                        error.dispose();
                        if (!message.contains("rol activo")) {
                            throw new AssertionError("The panel did not report the role mismatch");
                        }
                        return null;
                    });
                    await(() -> edt(() -> field(panel, "comparisonWorker") == null), "role mismatch cleanup");
                    if (modelEvents.get() != eventsBeforeRoleChange) {
                        throw new AssertionError("The auxiliary role replaced the previous result");
                    }
                } finally {
                    edt(() -> {
                        var error = errorDialog();
                        if (error != null) error.dispose();
                        return null;
                    });
                    editor.execute("RESET ROLE", 1);
                }
                System.out.println("NativePostgresDevOpsConcurrencyTest: OK (" + TABLES + " tables, real catalog lock, "
                        + "independent query in " + independentMillis + " ms, fresh retry, verified schema and role guard, JVM max "
                        + Runtime.getRuntime().maxMemory() / 1_048_576 + " MiB)");
            }
            checkEditorCancellation(editor, observer);
        }
        System.exit(0);
    }

    private static void checkEditorCancellation(JdbcSession session, JdbcSession observer) throws Exception {
        int backend;
        try (var statement = session.connection().createStatement();
             var rows = statement.executeQuery("SELECT pg_backend_pid()")) {
            if (!rows.next()) throw new AssertionError("The editor backend was not found");
            backend = rows.getInt(1);
        }
        var busy = new AtomicBoolean();
        var queryPanel = edt(() -> {
            var panel = new QueryPanel(ignored -> {}, busy::set, null);
            var sessionField = QueryPanel.class.getDeclaredField("session");
            sessionField.setAccessible(true);
            sessionField.set(panel, session);
            var editor = (SqlEditorPane) field(panel, "editor");
            editor.restoreText("SELECT 1 FROM pg_sleep(30); SELECT 19");
            editor.setCaretPosition(0);
            panel.executeCurrent();
            return panel;
        });
        try (var state = observer.connection().prepareStatement("""
                     SELECT count(*) FROM pg_catalog.pg_stat_activity
                     WHERE pid = ? AND wait_event = 'PgSleep'
                     """);
             var independent = observer.connection().prepareStatement("SELECT 42")) {
            state.setQueryTimeout(3);
            state.setInt(1, backend);
            await(() -> {
                try (var rows = state.executeQuery()) {
                    return rows.next() && rows.getInt(1) == 1;
                }
            }, "live SELECT on the editor connection");
            exactValue(independent, 42);
            edt(() -> {
                ((JButton) field(queryPanel, "cancel")).doClick(0);
                return null;
            });
            await(() -> !busy.get(), "cancelling the PostgreSQL statement");
            exactValue(state, 0);
            try (var original = session.connection().prepareStatement("SELECT pg_backend_pid()")) {
                exactValue(original, backend);
            }
            edt(() -> {
                var tabs = (JTabbedPane) field(queryPanel, "outputTabs");
                if (tabs.getTabCount() != 1) throw new AssertionError("The cancelled batch exposed results");
                var editor = (SqlEditorPane) field(queryPanel, "editor");
                editor.restoreText("SELECT 42");
                editor.setCaretPosition(0);
                queryPanel.executeCurrent();
                return null;
            });
            await(() -> !busy.get(), "editor execution after cancellation");
            edt(() -> {
                var tabs = (JTabbedPane) field(queryPanel, "outputTabs");
                if (!(tabs.getComponentAt(0) instanceof QueryResultPanel grid)
                        || !Integer.valueOf(42).equals(grid.result().rows().get(0).get(0))) {
                    throw new AssertionError("The subsequent query did not return its result");
                }
                return null;
            });
            System.out.println("NativePostgresEditorCancellation: OK (TLS, active query cancelled, same backend reused)");
        } finally {
            edt(() -> { queryPanel.disposePanel(); return null; });
        }
    }

    private static JdbcSession open(int port, Path root, String driver, String name) throws Exception {
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(root.resolve("server.crt").toString(), StandardCharsets.UTF_8)
                + "&ApplicationName=" + name;
        var profile = new ConnectionProfile(name, name, DatabaseType.POSTGRESQL, "localhost", port, "postgres",
                "qa", url, DatabaseType.POSTGRESQL.driverClass(), driver, false);
        return JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray());
    }

    private static void requireFixture(JdbcSession session, Path root) throws Exception {
        try (var statement = session.connection().createStatement(); var rows = statement.executeQuery("SHOW data_directory")) {
            if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), root.resolve("data"))) {
                throw new AssertionError("The session is not attached to the disposable server");
            }
        }
    }

    private static void exactValue(java.sql.PreparedStatement statement, int expected) throws Exception {
        try (var rows = statement.executeQuery()) {
            if (!rows.next() || rows.getInt(1) != expected) throw new AssertionError("Expected result " + expected);
        }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
    private static boolean contains(javax.swing.table.TableModel model, String name) {
        for (int row = 0; row < model.getRowCount(); row++) {
            if (name.equals(model.getValueAt(row, 1))) return true;
        }
        return false;
    }
    private static JDialog errorDialog() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()
                    && optionPane(dialog) != null && "Database DevOps".equals(dialog.getTitle())) {
                return dialog;
            }
        }
        return null;
    }
    private static JOptionPane optionPane(Component parent) {
        if (parent instanceof JOptionPane pane) return pane;
        if (parent instanceof Container box) for (var child : box.getComponents()) {
            JOptionPane found = optionPane(child);
            if (found != null) return found;
        }
        return null;
    }
    private static JButton button(Component root, String title) {
        if (root instanceof JButton button && title.equals(button.getText())) return button;
        if (root instanceof Container container) for (var child : container.getComponents()) {
            JButton result = button(child, title);
            if (result != null) return result;
        }
        return null;
    }
    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(4, TimeUnit.SECONDS);
    }
    private static void await(Callable<Boolean> condition, String stage) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(16).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Timed out during " + stage);
    }
}
