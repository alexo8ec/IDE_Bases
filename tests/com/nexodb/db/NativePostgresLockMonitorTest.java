package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.ui.NativePostgresLockMonitorWindowTest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class NativePostgresLockMonitorTest {
    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[1]);
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) {
            throw new AssertionError("The disposable PostgreSQL fixture is required");
        }
        System.setProperty("nexodb.settingsFile", fixture.resolve("settings.properties").toString());
        int port = Integer.parseInt(args[0]);
        String driver = args[2];
        char[] token = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var monitor = connect(port, fixture, driver, "qa", token);
             var blocker = connect(port, fixture, driver, "qa", token);
             var waiting = connect(port, fixture, driver, "qa", token)) {
            try (var sql = monitor.connection().createStatement();
                 var rows = sql.executeQuery("SHOW data_directory")) {
                require(rows.next() && Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")),
                        "Refusing a server outside the disposable fixture");
            }
            verify(monitor, blocker, waiting, port, fixture, driver, token);
        } finally {
            Arrays.fill(token, '\0');
        }
        System.out.println("NativePostgresLockMonitorTest: OK (actual lock edge, restricted scope, role mismatch and release)");
        System.exit(0);
    }

    private static void verify(JdbcSession monitor, JdbcSession blocker, JdbcSession waiting,
                               int port, Path fixture, String driver, char[] token) throws Exception {
        try (var sql = monitor.connection().createStatement()) {
            sql.execute("CREATE TABLE lock_fixture(id int PRIMARY KEY, label int)");
            sql.execute("INSERT INTO lock_fixture VALUES (1, 0)");
            // The harness generates a disposable hex password for the entire temporary instance.
            sql.execute("CREATE ROLE fixture_observer LOGIN PASSWORD '" + new String(token) + "'");
        }
        int blockerPid = pid(blocker);
        int waitingPid = pid(waiting);
        var threads = Executors.newSingleThreadExecutor();
        blocker.connection().setAutoCommit(false);
        try {
            try (var lock = blocker.connection().createStatement()) {
                lock.executeUpdate("UPDATE lock_fixture SET label=1 WHERE id=1");
            }
            var second = threads.submit(() -> waiting.execute("UPDATE lock_fixture SET label=2 WHERE id=1", 0).updateCount());
            var snapshot = waitForEdge(monitor, waitingPid, blockerPid);
            try {
                PostgresLockMonitor.inspect(waiting, new SqlTransferControl());
                throw new AssertionError("A lock monitor tried to borrow the waiting editor's busy session");
            } catch (SQLException expected) {
                if (!"HY010".equals(expected.getSQLState())) throw expected;
            }
            var observed = snapshot.edges().get(0);
            require("postgres".equals(snapshot.database()) && "qa".equals(snapshot.role())
                            && snapshot.allSessionsVisible() && !snapshot.capped()
                            && observed.queryAgeMillis() != null && observed.queryAgeMillis() >= 0
                            && "qa".equals(observed.waitingRole()) && "qa".equals(observed.blockingRole()),
                    "The snapshot omitted expected facts about the waiting session");
            try (var restricted = connect(port, fixture, driver, "fixture_observer", token)) {
                var limited = PostgresLockMonitor.inspect(restricted, new SqlTransferControl());
                require(!limited.allSessionsVisible() && limited.edges().isEmpty(),
                        "The restricted monitor exposed another role's lock waits");
            }
            try (var sql = monitor.connection().createStatement()) {
                sql.execute("GRANT pg_monitor TO fixture_observer");
            }
            try (var delegated = connect(port, fixture, driver, "fixture_observer", token)) {
                var visible = PostgresLockMonitor.inspect(delegated, new SqlTransferControl());
                require(visible.allSessionsVisible() && visible.edges().stream()
                                .anyMatch(edge -> edge.waitingPid() == waitingPid && edge.blockingPid() == blockerPid),
                        "pg_monitor did not see the actual lock edge");
                try (var sql = delegated.connection().createStatement()) {
                    sql.executeQuery("SELECT label FROM lock_fixture").close();
                    throw new AssertionError("The monitor gained access to table data");
                } catch (SQLException denied) {
                    require("42501".equals(denied.getSQLState()), denied.toString());
                }
            }
            try (var sql = monitor.connection().createStatement()) {
                sql.execute("REVOKE pg_monitor FROM fixture_observer");
            }
            try (var sql = monitor.connection().createStatement()) {
                sql.execute("SET ROLE fixture_observer");
                try {
                    PostgresLockMonitor.inspect(monitor, new SqlTransferControl());
                    throw new AssertionError("Opening an auxiliary session elevated the active role");
                } catch (SQLException expected) {
                    if (!"42501".equals(expected.getSQLState())) throw expected;
                } finally {
                    sql.execute("RESET ROLE");
                }
            }
            require(!second.isDone(), "Inspecting a lock released it");
            if (!java.awt.GraphicsEnvironment.isHeadless()) {
                NativePostgresLockMonitorWindowTest.verify(monitor, waitingPid, blockerPid);
            }
            require(!second.isDone(), "Opening the monitor released the lock");
            blocker.connection().rollback();
            require(second.get(8, TimeUnit.SECONDS) == 1, "The waiting session did not resume");
            require(PostgresLockMonitor.inspect(monitor, new SqlTransferControl()).edges().isEmpty(), "The report kept a resolved lock");
        } finally {
            blocker.connection().rollback();
            threads.shutdownNow();
        }
    }

    private static PostgresLockMonitor.Snapshot waitForEdge(JdbcSession monitor, int waiter, int blocker)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(9).toNanos();
        while (System.nanoTime() < deadline) {
            var snapshot = PostgresLockMonitor.inspect(monitor, new SqlTransferControl());
            if (snapshot.edges().stream().anyMatch(edge -> edge.waitingPid() == waiter && edge.blockingPid() == blocker)) {
                return snapshot;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("PostgreSQL did not return the real wait edge");
    }

    private static int pid(JdbcSession session) throws Exception {
        try (var statement = session.connection().createStatement();
             var rows = statement.executeQuery("SELECT pg_catalog.pg_backend_pid()")) {
            if (!rows.next()) throw new AssertionError("PostgreSQL did not return a backend PID");
            return rows.getInt(1);
        }
    }

    private static JdbcSession connect(int port, Path fixture, String driver, String role, char[] password) throws Exception {
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("lock-monitor-" + role, "Disposable PostgreSQL", DatabaseType.POSTGRESQL,
                "localhost", port, "postgres", role, url, DatabaseType.POSTGRESQL.driverClass(), driver, false);
        return JdbcSession.open(profile, password);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
