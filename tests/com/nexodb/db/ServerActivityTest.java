package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.SshConfig;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class ServerActivityTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 4) {
            int port = Integer.parseInt(args[1]);
            require(port > 1024 && port <= 65535 && port != 1433 && port != 3306, "Expected an isolated fixture port");
            switch (args[0]) {
                case "--localdb" -> sqlServer(port, args[2], args[3], true);
                case "--sqlserver" -> sqlServer(port, args[2], args[3], false);
                case "--mysql" -> mysql(DatabaseType.MYSQL, port, Path.of(args[2]), args[3]);
                case "--mariadb" -> mysql(DatabaseType.MARIADB, port, Path.of(args[2]), args[3]);
                case "--oracle" -> oracle(port, args[2], args[3]);
                default -> throw new IllegalArgumentException("Unknown native monitor fixture");
            }
            return;
        }
        if (args.length == 3) {
            postgres(Integer.parseInt(args[0]), Path.of(args[1]), args[2]);
            System.out.println("ServerActivityTest: OK (native PostgreSQL, same SQL restarted, denied privilege, role drift and reconnection)");
            return;
        }
        contains(DatabaseType.MYSQL, "PROCESSLIST");
        contains(DatabaseType.MARIADB, "PROCESSLIST");
        contains(DatabaseType.POSTGRESQL, "pg_stat_activity");
        contains(DatabaseType.SQLSERVER, "dm_exec_sessions");
        contains(DatabaseType.ORACLE, "v$session");
        contains(DatabaseType.H2, "INFORMATION_SCHEMA.SESSIONS");
        require(!ServerActivity.supported(DatabaseType.SQLITE), "SQLite should remain informational");
        var observed = new ServerActivity.Session("31,91", "qa", "fixture", "ACTIVE", 2, "",
                "", "", "", false, "test", "abcdef0123456:20260101010203:1");
        require(ServerActivity.controlSql(DatabaseType.ORACLE, observed, false)
                .equals("ALTER SYSTEM CANCEL SQL '31,91,abcdef0123456'"), "Invalid Oracle cancellation grammar");
        require(!ServerActivity.canControl(DatabaseType.SQLSERVER, observed, false)
                && ServerActivity.canControl(DatabaseType.SQLSERVER, observed, true), "SQL Server cannot cancel with KILL");
        Path h2 = Path.of("build/h2-test.jar");
        if (Files.isRegularFile(h2)) h2(h2.toRealPath());
        else System.out.println("ServerActivityTest: H2 integration omitted (missing build/h2-test.jar)");
        System.out.println("ServerActivityTest: OK (dialect activity and reviewed session controls)");
    }

    private static void sqlServer(int port, String marker, String driver, boolean localDb) throws Exception {
        require(marker.matches("[0-9a-f]{32}"), "Expected the SQL Server fixture marker");
        var type = DatabaseType.SQLSERVER;
        var profile = new ConnectionProfile("activity-sqlserver", "Monitor fixture", type, "127.0.0.1", port,
                "master", localDb ? "" : "sa", "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8",
                type.driverClass(), driver, localDb ? AuthenticationMode.WINDOWS : AuthenticationMode.DATABASE,
                SshConfig.disabled(), false);
        char[] secret = localDb ? new char[0] : Objects.requireNonNull(System.getenv("MSSQL_SA_PASSWORD")).toCharArray();
        try (var monitor = JdbcSession.open(profile, secret)) {
            require(marker.equals(StoredObjectService.scalar(monitor.connection(), "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    && (localDb ? "4" : "3").equals(StoredObjectService.scalar(monitor.connection(), "SELECT SERVERPROPERTY('EngineEdition')")),
                    "Refusing a server outside the temporary instance");
            try (var victim = monitor.openAuxiliary(false)) {
                String id = StoredObjectService.scalar(victim.connection(), "SELECT @@SPID");
                var row = observed(monitor, id, false);
                var scope = ServerActivity.controlScope(monitor);
                expect("02000", scope.review(row, false));
                require("1".equals(StoredObjectService.scalar(victim.connection(), "SELECT 1")), "Cancel closed a SQL Server session");
                var outdated = new ServerActivity.Session(row.id(), row.user(), row.database(), row.state(), row.seconds(),
                        row.query(), row.blockedBy(), row.object(), row.transaction(), false, "previous connection", row.queryKey());
                expect("02000", scope.review(outdated, true));
                scope.review(row, true).execute();
                awaitClosed(monitor, id);
            }
        } finally { Arrays.fill(secret, '\0'); }
        System.out.println("ServerActivityTest: OK (native " + (localDb ? "LocalDB" : "SQL Server Developer")
                + ", no KILL through Cancel, stale identity rejected and confirmed close)");
    }

    private static void mysql(DatabaseType type, int port, Path fixture, String driver) throws Exception {
        require(Files.isDirectory(fixture) && (fixture.getFileName().toString().startsWith("adisdb-activity-")
                || fixture.getFileName().toString().equals("sql-transfer-test-data")), "Expected a temporary SQL test directory");
        String url = type == DatabaseType.MARIADB ? "jdbc:mariadb://127.0.0.1:" + port + "/mysql?sslMode=disable"
                : "jdbc:mysql://127.0.0.1:" + port + "/mysql?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        var profile = new ConnectionProfile("activity-" + type, "Monitor fixture", type, "127.0.0.1", port, "mysql",
                "root", url, type.driverClass(), driver, false);
        var worker = Executors.newSingleThreadExecutor();
        try (var monitor = JdbcSession.open(profile, new char[0])) {
            require(Files.isSameFile(fixture, Path.of(StoredObjectService.scalar(monitor.connection(), "SELECT @@datadir"))),
                    "Refusing a server outside the temporary instance");
            if (type == DatabaseType.MYSQL) {
                monitor.execute("UPDATE performance_schema.setup_consumers SET ENABLED='YES' WHERE NAME='events_statements_current'", 1);
            }
            try (var victim = monitor.openAuxiliary(false); var query = victim.connection().createStatement()) {
                String id = StoredObjectService.scalar(victim.connection(), "SELECT CONNECTION_ID()");
                query.setQueryTimeout(16);
                var running = worker.submit(() -> {
                    try (var rows = query.executeQuery("SELECT IF(SLEEP(12)=0,1,0)")) {
                        rows.next();
                        return rows.getInt(1);
                    }
                });
                var row = observed(monitor, id, true);
                ServerActivity.controlScope(monitor).review(row, false).execute();
                try {
                    require(running.get(8, TimeUnit.SECONDS) == 0, "The reviewed query was not interrupted");
                } catch (ExecutionException failure) {
                    if (!(failure.getCause() instanceof SQLException sql) || !"70100".equals(sql.getSQLState())) throw failure;
                }
                require("1".equals(StoredObjectService.scalar(victim.connection(), "SELECT 1")), "Cancel disconnected the victim");
                ServerActivity.controlScope(monitor).review(observed(monitor, id, false), true).execute();
                awaitClosed(monitor, id);
            }
        } finally {
            worker.shutdownNow();
        }
        System.out.println("ServerActivityTest: OK (native " + type + ", query-only cancellation and confirmed close)");
    }

    private static void oracle(int port, String marker, String driver) throws Exception {
        require(port != 1521 && marker.matches("[0-9a-f]{32}"), "Expected an isolated Oracle fixture");
        var worker = Executors.newSingleThreadExecutor();
        try (var monitor = oracleSession(port, driver, "ADISDB_MONITOR");
             var victim = oracleSession(port, driver, "ADISDB_CLIENT")) {
            require(marker.equals(StoredObjectService.scalar(monitor.connection(), "SELECT token FROM ACTIVITY_FIXTURE_MARKER")),
                    "Refusing a server outside the temporary instance");
            String sid = StoredObjectService.scalar(victim.connection(), "SELECT SYS_CONTEXT('USERENV','SID') FROM dual");
            String id = ServerActivity.read(monitor, 100).sessions().stream()
                    .filter(row -> row.id().startsWith(sid + ",") && row.user().equals("ADISDB_CLIENT"))
                    .findFirst().orElseThrow().id();
            try (var query = victim.connection().createStatement()) {
                query.setQueryTimeout(20);
                var running = worker.submit(() -> {
                    try (var rows = query.executeQuery("SELECT DBMS_PIPE.RECEIVE_MESSAGE('ADISDB_MONITOR_FIXTURE',12) FROM dual")) {
                        return rows.next();
                    }
                });
                var pending = observed(monitor, id, true);
                ServerActivity.controlScope(monitor).review(pending, false).execute();
                try {
                    running.get(8, TimeUnit.SECONDS);
                    throw new AssertionError("The reviewed Oracle query was not interrupted");
                } catch (ExecutionException failure) {
                    if (!(failure.getCause() instanceof SQLException sql) || sql.getErrorCode() != 1013) throw failure;
                }
            }
            require("1".equals(StoredObjectService.scalar(victim.connection(), "SELECT 1 FROM dual")), "Cancel disconnected Oracle");
            ServerActivity.controlScope(monitor).review(observed(monitor, id, false), true).execute();
            try (var pin = ManagedConnection.pin(victim.connection())) {
                try {
                    StoredObjectService.scalar(victim.connection(), "SELECT 1 FROM dual");
                    throw new AssertionError("The Oracle session was not terminated");
                } catch (SQLException expected) {
                    if (expected.getErrorCode() != 28 && !Objects.toString(expected.getSQLState(), "").startsWith("08")) throw expected;
                }
            }
        } finally {
            worker.shutdownNow();
        }
        System.out.println("ServerActivityTest: OK (native Oracle Free, SQL_ID cancellation and confirmed close)");
    }

    private static JdbcSession oracleSession(int port, String driver, String user) throws Exception {
        var type = DatabaseType.ORACLE;
        var profile = new ConnectionProfile(user, "Oracle Monitor fixture", type, "127.0.0.1", port, "FREEPDB1", user,
                "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1", type.driverClass(), driver, false);
        char[] secret = Objects.requireNonNull(System.getenv(user + "_PASSWORD"), user).toCharArray();
        try { return JdbcSession.open(profile, secret); }
        finally { Arrays.fill(secret, '\0'); }
    }

    private static void awaitClosed(JdbcSession monitor, String id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (System.nanoTime() < deadline) {
            if (ServerActivity.read(monitor, 100).sessions().stream().noneMatch(row -> row.id().equals(id))) return;
            Thread.sleep(35);
        }
        throw new AssertionError("The confirmed session did not close: " + id);
    }

    private static void h2(Path driver) throws Exception {
        String database = "mem:activity_" + UUID.randomUUID().toString().replace("-", "");
        var profile = new ConnectionProfile("activity-h2", "H2 scratch", DatabaseType.H2, "", 0, database,
                "sa", "jdbc:h2:" + database, DatabaseType.H2.driverClass(), driver.toString(), false);
        var worker = Executors.newSingleThreadExecutor();
        try (var monitor = JdbcSession.open(profile, new char[0]);
             var victim = monitor.openAuxiliary(false)) {
            String victimId = StoredObjectService.scalar(victim.connection(), "SELECT SESSION_ID()");
            String ownId = StoredObjectService.scalar(monitor.connection(), "SELECT SESSION_ID()");
            var own = observed(monitor, ownId, false);
            expect("02000", ServerActivity.controlScope(monitor).review(own, true));
            var old = ServerActivity.controlScope(monitor).review(observed(monitor, victimId, false), true);
            monitor.connection().setAutoCommit(false);
            monitor.connection().rollback();
            monitor.connection().setAutoCommit(true);
            expect("02000", old);
            observed(monitor, victimId, false);
            try (var query = victim.connection().createStatement()) {
                query.setQueryTimeout(15);
                var task = worker.submit(() -> {
                    try (var rows = query.executeQuery("SELECT SUM(X) FROM SYSTEM_RANGE(1, 1000000000) WHERE MOD(X,7)=1")) {
                        return rows.next();
                    }
                });
                var pending = observed(monitor, victimId, true);
                var cancellation = ServerActivity.controlScope(monitor).review(pending, false);
                cancellation.execute();
                expectCancelled(task);
                require("1".equals(StoredObjectService.scalar(victim.connection(), "SELECT 1")),
                        "Cancelling closed the target session");
                expect("02000", cancellation);
            }
            ServerActivity.controlScope(monitor).review(observed(monitor, victimId, false), true).execute();
            require(ServerActivity.read(monitor, 100).sessions().stream().noneMatch(row -> row.id().equals(victimId)),
                    "The confirmed H2 session was not closed");
        } finally {
            worker.shutdownNow();
        }
    }

    private static void postgres(int port, Path fixture, String driver) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(fixture.resolve("data/PG_VERSION")), "Expected a disposable PostgreSQL cluster");
        String password = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        require(password != null && password.matches("[0-9a-f]{32}"), "Expected the disposable fixture credential");
        char[] secret = password.toCharArray();
        var worker = Executors.newSingleThreadExecutor();
        try (var admin = postgresSession(port, fixture, driver, "qa", secret)) {
            require(Files.isSameFile(Path.of(StoredObjectService.scalar(admin.connection(), "SHOW data_directory")),
                    fixture.resolve("data")), "Refusing a server outside the disposable fixture");
            try (var sql = admin.connection().createStatement()) {
                sql.execute("CREATE ROLE fixture_observer LOGIN PASSWORD '" + password + "'");
                sql.execute("CREATE ROLE fixture_client LOGIN PASSWORD '" + password + "'");
                sql.execute("CREATE ROLE fixture_limited");
                sql.execute("GRANT pg_read_all_stats, pg_signal_backend, fixture_limited TO fixture_observer");
            }
            try (var monitor = postgresSession(port, fixture, driver, "fixture_observer", secret);
                 var victim = postgresSession(port, fixture, driver, "fixture_client", secret);
                 var protectedSession = postgresSession(port, fixture, driver, "qa", secret)) {
                String victimId = StoredObjectService.scalar(victim.connection(), "SELECT pg_backend_pid()");
                String monitorId = StoredObjectService.scalar(monitor.connection(), "SELECT pg_backend_pid()");
                expect("02000", ServerActivity.controlScope(monitor).review(observed(monitor, monitorId, false), true));
                try (var query = victim.connection().createStatement()) {
                    query.setQueryTimeout(15);
                    var first = sleep(worker, query);
                    var firstObservation = observed(monitor, victimId, true);
                    var firstReview = ServerActivity.controlScope(monitor).review(firstObservation, false);
                    query.cancel();
                    expectCancelled(first);
                    var second = sleep(worker, query);
                    var secondObservation = observed(monitor, victimId, true);
                    require(secondObservation.query().equals(firstObservation.query())
                            && !secondObservation.queryKey().equals(firstObservation.queryKey()), "Expected the same SQL to restart");
                    expect("02000", firstReview);
                    require(!second.isDone(), "An outdated review cancelled the next query");
                    var beforeRole = ServerActivity.controlScope(monitor).review(secondObservation, false);
                    try (var sql = monitor.connection().createStatement()) {
                        sql.execute("SET ROLE fixture_limited");
                        try { expect("02000", beforeRole); }
                        finally { sql.execute("RESET ROLE"); }
                    }
                    var valid = ServerActivity.controlScope(monitor).review(secondObservation, false);
                    valid.execute();
                    expectCancelled(second);
                    expect("02000", valid);
                    require("1".equals(StoredObjectService.scalar(victim.connection(), "SELECT 1")),
                            "Query cancellation closed the PostgreSQL session");
                }
                try (var query = protectedSession.connection().createStatement()) {
                    query.setQueryTimeout(15);
                    String pid = StoredObjectService.scalar(protectedSession.connection(), "SELECT pg_backend_pid()");
                    var active = sleep(worker, query);
                    try {
                        expect("42501", ServerActivity.controlScope(monitor).review(observed(monitor, pid, true), false));
                        require(!active.isDone(), "The restricted account cancelled a superuser query");
                    } finally {
                        query.cancel();
                        expectCancelled(active);
                    }
                }
                var idle = observed(monitor, victimId, false);
                var previousGeneration = ServerActivity.controlScope(monitor).review(idle, true);
                try (var sql = admin.connection().prepareStatement("SELECT pg_terminate_backend(?)")) {
                    sql.setInt(1, Integer.parseInt(monitorId));
                    try (var rows = sql.executeQuery()) {
                        require(rows.next() && rows.getBoolean(1), "Could not retire the old monitoring connection");
                    }
                }
                ManagedConnection.maintain(monitor.connection());
                expect("02000", previousGeneration);
                ServerActivity.controlScope(monitor).review(observed(monitor, victimId, false), true).execute();
                awaitClosed(monitor, victimId);
                try { victim.close(); }
                catch (SQLException disconnect) {
                    if (!Objects.toString(disconnect.getSQLState(), "").startsWith("08")
                            && !(disconnect.getCause() instanceof java.net.SocketException)) throw disconnect;
                }
            }
        } finally {
            Arrays.fill(secret, '\0');
            worker.shutdownNow();
        }
    }

    private static JdbcSession postgresSession(int port, Path fixture, String driver, String user, char[] secret)
            throws Exception {
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var type = DatabaseType.POSTGRESQL;
        return JdbcSession.open(new ConnectionProfile("activity-" + user, "Activity fixture", type, "localhost", port,
                "postgres", user, url, type.driverClass(), driver, false), secret);
    }

    private static Future<Boolean> sleep(java.util.concurrent.ExecutorService worker, java.sql.Statement statement) {
        return worker.submit(() -> {
            try (var rows = statement.executeQuery("SELECT pg_sleep(12)")) { return rows.next(); }
        });
    }

    private static ServerActivity.Session observed(JdbcSession origin, String id, boolean active) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (System.nanoTime() < deadline) {
            for (var row : ServerActivity.read(origin, 100).sessions()) {
                if (row.id().equals(id) && (!active || !row.queryKey().isBlank())) return row;
            }
            Thread.sleep(35);
        }
        throw new AssertionError("The monitored session did not become visible: " + id);
    }

    private static void expectCancelled(Future<?> query) throws Exception {
        try {
            query.get(8, TimeUnit.SECONDS);
            throw new AssertionError("The statement was not cancelled");
        } catch (ExecutionException failure) {
            if (!(failure.getCause() instanceof SQLException sql) || !"57014".equals(sql.getSQLState())) throw failure;
        }
    }

    private static void expect(String state, ServerActivity.ControlReview review) throws SQLException {
        try {
            review.execute();
            throw new AssertionError("Unexpected administrative action");
        } catch (SQLException failure) {
            if (!state.equals(failure.getSQLState())) throw failure;
        }
    }

    private static void require(boolean check, String message) { if (!check) throw new AssertionError(message); }
    private static void contains(DatabaseType type,String expected){String sql=ServerActivity.activitySql(type);if(!sql.contains(expected)||!sql.toLowerCase().contains("session_id"))throw new AssertionError(type+" monitor SQL invalid");}
}
