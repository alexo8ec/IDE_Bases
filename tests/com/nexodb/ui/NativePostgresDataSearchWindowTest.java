package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.*;

public final class NativePostgresDataSearchWindowTest {
    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[1]);
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) {
            throw new AssertionError("A disposable PostgreSQL fixture is required");
        }
        System.setProperty("nexodb.settingsFile", fixture.resolve("search.properties").toString());
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        var profile = profile(args[0], args[2], fixture);
        try (var session = JdbcSession.open(profile, password);
             var admin = JdbcSession.open(profile, password);
             var observer = JdbcSession.open(profile, password)) {
            try (var sql = admin.connection().createStatement()) {
                try (var rows = sql.executeQuery("SHOW data_directory")) {
                    require(rows.next() && Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")),
                            "Refusing a server outside the disposable fixture");
                }
                sql.execute("CREATE ROLE search_fixture_restricted");
                sql.execute("CREATE SCHEMA search_fixture");
                sql.execute("CREATE SCHEMA search_outside");
                sql.execute("CREATE TABLE search_fixture.\"Ledger\"(name text)");
                sql.execute("CREATE TABLE search_fixture.ledger(description text)");
                sql.execute("CREATE TABLE search_outside.ledger(secret text)");
                sql.execute("INSERT INTO search_fixture.\"Ledger\" VALUES ('catalog fixture')");
                sql.execute("INSERT INTO search_fixture.ledger VALUES ('second fixture')");
                sql.execute("INSERT INTO search_outside.ledger VALUES ('hidden fixture')");
            }
            verify(session, admin, observer);
        } finally {
            Arrays.fill(password, '\0');
        }
        System.out.println("NativePostgresDataSearchWindowTest: OK (TLS, exact scope, two quoted names, cancellation and effective role)");
        System.exit(0);
    }

    private static void verify(JdbcSession session, JdbcSession admin, JdbcSession observer) throws Exception {
        I18n.initialize("es");
        var panel = edt(() -> new DataSearchPanel(session, "search_fixture", "Ledger", sql -> {}));
        var frame = edt(() -> {
            var window = new JFrame("AdisDB");
            window.setContentPane(panel);
            window.setSize(900, 620);
            window.setVisible(true);
            return window;
        });
        var run = field(panel, "run", JButton.class);
        var cancel = field(panel, "cancel", JButton.class);
        var search = field(panel, "search", JTextField.class);
        var results = field(panel, "found", JTable.class);
        var status = field(panel, "status", JLabel.class);
        try {
            await(() -> edt(run::isEnabled), "catalog load");
            edt(() -> {
                search.setText("fixture");
                run.doClick(0);
                return null;
            });
            await(() -> edt(() -> run.isEnabled() && results.getRowCount() == 1), "scoped search");
            require(edt(() -> "Ledger".equals(results.getValueAt(0, 0)) && "1".equals(results.getValueAt(0, 1))),
                    "The search matched a different schema or table");
            admin.connection().setAutoCommit(false);
            try (var sql = admin.connection().createStatement()) {
                sql.execute("LOCK TABLE search_fixture.\"Ledger\" IN ACCESS EXCLUSIVE MODE");
                edt(() -> { run.doClick(0); return null; });
                var lastWait = new java.util.concurrent.atomic.AtomicReference<>("");
                try {
                    await(() -> {
                    try (var statement = observer.connection().createStatement();
                         var rows = statement.executeQuery("""
                             SELECT query FROM pg_catalog.pg_stat_activity
                             WHERE pid <> pg_backend_pid() AND wait_event_type = 'Lock'
                               AND datname = current_database()
                             """)) {
                        if (!rows.next()) return false;
                        String query = rows.getString(1);
                        lastWait.set(query.substring(0, Math.min(query.length(), 95)));
                        return query.startsWith("SELECT * FROM \"search_fixture\".\"Ledger\" WHERE");
                    }
                    }, "a real blocked JDBC search");
                } catch (AssertionError failure) {
                    throw new AssertionError("Status: " + edt(status::getText) + " · Blocked query: " + lastWait.get(), failure);
                }
                edt(() -> { cancel.doClick(0); return null; });
                await(() -> edt(() -> run.isEnabled() && status.getText().equals("Búsqueda cancelada")), "JDBC cancellation");
                try (var rows = sql.executeQuery("SELECT count(*) FROM search_fixture.\"Ledger\"")) {
                    require(rows.next() && rows.getInt(1) == 1, "Cancelling the read closed the lock owner");
                }
            } finally {
                admin.connection().rollback();
                admin.connection().setAutoCommit(true);
            }
            try (var statement = session.connection().createStatement()) {
                statement.execute("SET ROLE search_fixture_restricted");
                edt(() -> { run.doClick(0); return null; });
                await(() -> edt(() -> run.isEnabled() && status.getText().contains("otra cuenta o rol")), "role mismatch");
                require(edt(() -> results.getRowCount() == 0), "The read exceeded the active role");
                statement.execute("RESET ROLE");
            }
            edt(() -> { run.doClick(0); return null; });
            await(() -> edt(() -> run.isEnabled() && results.getRowCount() == 1), "search after reset and cancellation");
        } finally {
            edt(() -> { panel.disposePanel(); frame.dispose(); return null; });
        }
    }

    private static ConnectionProfile profile(String port, String driver, Path fixture) {
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        return new ConnectionProfile("data-search-pg-fixture", "PostgreSQL de prueba", DatabaseType.POSTGRESQL,
                "localhost", Integer.parseInt(port), "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), driver, false);
    }

    private static <T> T field(DataSearchPanel panel, String name, Class<T> type) throws Exception {
        var field = DataSearchPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(panel));
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(20, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, String stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Timed out waiting for " + stage);
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
