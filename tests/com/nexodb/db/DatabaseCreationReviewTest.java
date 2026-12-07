package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Objects;

public final class DatabaseCreationReviewTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 3) postgres(Integer.parseInt(args[0]), Path.of(args[1]), args[2]);
        else if (args.length == 4) {
            int port = Integer.parseInt(args[1]);
            require(port > 1024 && port <= 65535 && port != 3306 && port != 1433, "Expected an isolated fixture port");
            switch (args[0]) {
                case "--mysql" -> mysql(DatabaseType.MYSQL, port, Path.of(args[2]), args[3]);
                case "--mariadb" -> mysql(DatabaseType.MARIADB, port, Path.of(args[2]), args[3]);
                case "--sqlserver" -> sqlServer(port, args[2], args[3]);
                default -> throw new IllegalArgumentException("Unknown database creation fixture");
            }
        } else throw new IllegalArgumentException("Use an isolated engine fixture");
    }

    private static void postgres(int port, Path fixture, String driver) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(fixture.resolve("data/PG_VERSION")), "Expected a temporary PostgreSQL cluster");
        String password = Objects.requireNonNull(System.getenv("ADISDB_NATIVE_QA_PASSWORD"));
        require(password.matches("[0-9a-f]{32}"), "Expected the temporary cluster credential");
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = profile(DatabaseType.POSTGRESQL, port, "postgres", "qa", url, driver);
        char[] secret = password.toCharArray();
        try (var observer = JdbcSession.open(profile, secret); var session = JdbcSession.open(profile, secret)) {
            require(Files.isSameFile(fixture.resolve("data"), Path.of(scalar(observer, "SHOW data_directory"))),
                    "Refusing a server outside the temporary cluster");
            System.setProperty("nexodb.settingsFile", fixture.resolve("create-db-settings.properties").toString());
            System.clearProperty("nexodb.disableDraftPersistence");
            common(session, observer, "Qa_CreateDb", "pg_database", "datname", 63);
            session.connection().setReadOnly(true);
            expectFailure(() -> DatabaseCreationReview.prepare(session, "qa_readonly"));
            session.connection().setReadOnly(false);
            exec(observer, "CREATE ROLE adisdb_fixture_no_createdb");
            var priorRole = DatabaseCreationReview.prepare(session, "qa_changed_role");
            exec(session, "SET ROLE adisdb_fixture_no_createdb");
            expectFailure(() -> priorRole.execute(priorRole.target()));
            var denied = DatabaseCreationReview.prepare(session, "qa_denied");
            require("42501".equals(expectFailure(() -> denied.execute(denied.target())).getSQLState()), "Expected engine denial");
            exec(session, "RESET ROLE");
            var priorBackend = DatabaseCreationReview.prepare(session, "qa_changed_backend");
            long generation = ManagedConnection.generation(session.connection());
            String pid = scalar(session, "SELECT pg_backend_pid()");
            require("true".equals(scalar(observer, "SELECT pg_terminate_backend(" + Integer.parseInt(pid) + ", 5000)::text")),
                    "Expected fixture backend termination");
            ManagedConnection.maintain(session.connection());
            require(ManagedConnection.generation(session.connection()) > generation, "The fixture did not recover its physical connection");
            expectFailure(() -> priorBackend.execute(priorBackend.target()));
            require(!exists(observer, "pg_database", "datname", "qa_changed_role")
                    && !exists(observer, "pg_database", "datname", "qa_denied")
                    && !exists(observer, "pg_database", "datname", "qa_changed_backend"), "A blocked review created a database");
            verifyLostReply(profile, secret, observer);
            if (Boolean.getBoolean("nexodb.test.databaseCreationWindow")) {
                Class.forName("com.nexodb.ui.NativeDatabaseCreationWindowTest")
                        .getMethod("verify", JdbcSession.class, JdbcSession.class).invoke(null, session, observer);
            }
        } finally { Arrays.fill(secret, '\0'); }
        System.out.println("PostgreSQL TLS: exact creation, duplicate, oversized identifier, transactions, read-only, role change, server denial, reconnect and lost reply passed");
    }

    private static void mysql(DatabaseType type, int port, Path data, String driver) throws Exception {
        require(data.getFileName().toString().startsWith("adisdb-create-db-"), "Expected a temporary MySQL/MariaDB directory");
        String url = type == DatabaseType.MYSQL ? "jdbc:mysql://127.0.0.1:" + port + "/mysql?sslMode=DISABLED"
                : "jdbc:mariadb://127.0.0.1:" + port + "/mysql?sslMode=disable";
        var profile = profile(type, port, "mysql", "root", url, driver);
        try (var session = JdbcSession.open(profile, new char[0]); var observer = JdbcSession.open(profile, new char[0])) {
            require(Files.isSameFile(data, Path.of(scalar(observer, "SELECT @@datadir"))), "Refusing a server outside the disposable fixture");
            common(session, observer, "Qa_CreateDb", "information_schema.schemata", "schema_name", 64);
            exec(session, "SET @@session.autocommit = 0");
            expectFailure(() -> DatabaseCreationReview.prepare(session, "qa_server_autocommit"));
            exec(session, "SET @@session.autocommit = 1");
            var priorCatalog = DatabaseCreationReview.prepare(session, "qa_changed_catalog");
            session.connection().setCatalog("information_schema");
            expectFailure(() -> priorCatalog.execute(priorCatalog.target()));
            require(!exists(observer, "information_schema.schemata", "schema_name", "qa_changed_catalog"), "A changed catalog bypassed the review");
        }
        System.out.println(type.displayName() + ": exact creation, duplicate, name size, JDBC and server autocommit and catalog change passed");
    }

    private static void sqlServer(int port, String marker, String driver) throws Exception {
        require(marker.matches("[0-9a-f]{32}"), "Expected a temporary SQL Server marker");
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = profile(DatabaseType.SQLSERVER, port, "master", "sa", url, driver);
        char[] secret = Objects.requireNonNull(System.getenv("MSSQL_SA_PASSWORD")).toCharArray();
        try (var session = JdbcSession.open(profile, secret); var observer = JdbcSession.open(profile, secret)) {
            require(marker.equals(scalar(observer, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    && "3".equals(scalar(observer, "SELECT SERVERPROPERTY('EngineEdition')")), "Refusing a server outside the Debian fixture");
            common(session, observer, "Qa_CreateDb", "sys.databases", "name", 123);
            exec(session, "SET IMPLICIT_TRANSACTIONS ON");
            expectFailure(() -> DatabaseCreationReview.prepare(session, "qa_implicit_tx"));
            exec(session, "SET IMPLICIT_TRANSACTIONS OFF");
        } finally { Arrays.fill(secret, '\0'); }
        System.out.println("SQL Server Developer: exact creation, duplicate, implicit log name limit and implicit transactions passed");
    }

    private static void common(JdbcSession session, JdbcSession observer, String name, String catalog, String column, int maximum)
            throws Exception {
        var review = DatabaseCreationReview.prepare(session, name);
        require(review.sql().equals("CREATE DATABASE " + JdbcDatabaseContext.quote(review.target(), session.profile().type()))
                && !review.endpoint().isBlank() && !review.account().isBlank(), "The review did not show the engine's destination and account");
        expectFailure(() -> review.execute("other"));
        require(!exists(observer, catalog, column, review.target()), "The wrong confirmation created a database");
        review.execute(review.target());
        require(exists(observer, catalog, column, review.target()), "The approved database is missing");
        expectFailure(() -> review.execute(review.target()));
        var duplicate = DatabaseCreationReview.prepare(session, review.target());
        expectFailure(() -> duplicate.execute(duplicate.target()));
        expectFailure(() -> DatabaseCreationReview.prepare(session, "q".repeat(maximum + 1)));
        var stale = DatabaseCreationReview.prepare(session, "qa_transaction_drift");
        session.connection().setAutoCommit(false);
        expectFailure(() -> DatabaseCreationReview.prepare(session, "qa_active_transaction"));
        session.connection().rollback();
        session.connection().setAutoCommit(true);
        expectFailure(() -> stale.execute(stale.target()));
        require(!exists(observer, catalog, column, stale.target()), "A completed transaction reused the review");
    }

    private static void verifyLostReply(ConnectionProfile profile, char[] secret, JdbcSession observer) throws Exception {
        try (var transport = JdbcSession.open(profile, secret)) {
            Connection faulty = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        Object result = invoke(transport.connection(), method, args);
                        if (!method.getName().equals("createStatement")) return result;
                        return Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[]{Statement.class}, (wrapper, call, values) -> {
                            Object reply = invoke(result, call, values);
                            if (call.getName().equals("execute") && values[0].toString().startsWith("CREATE DATABASE ")) {
                                throw new SQLException("Synthetic lost acknowledgement", "08006");
                            }
                            return reply;
                        });
                    });
            var managed = ManagedConnection.wrap(faulty, () -> { throw new AssertionError("The write must not replay"); }, () -> {});
            var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, java.net.URLClassLoader.class);
            constructor.setAccessible(true);
            try (var session = constructor.newInstance(profile, managed, null)) {
                var review = DatabaseCreationReview.prepare(session, "qa_lost_reply");
                SQLException loss = expectFailure(() -> review.execute(review.target()));
                require("08007".equals(loss.getSQLState()), "Lost acknowledgement must require reconnect");
                require(exists(observer, "pg_database", "datname", review.target()), "Fixture never applied the write");
                expectFailure(() -> scalar(session, "SELECT 1"));
                var evidence = AuditLog.configured().entries().stream().filter(entry -> entry.scope().equals(review.target())).toList();
                require(evidence.size() == 2 && evidence.get(0).outcome().equals("APPROVED")
                        && evidence.get(1).outcome().equals("INDETERMINATE")
                        && evidence.get(0).fingerprint().equals(evidence.get(1).fingerprint()), "Missing correlated uncertainty audit");
            }
        }
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException error) { throw error.getCause(); }
    }

    private static ConnectionProfile profile(DatabaseType type, int port, String database, String user, String url, String driver) {
        return new ConnectionProfile("qa-create-db", "Database creation fixture", type, "localhost", port, database,
                user, url, type.driverClass(), driver, false);
    }

    private static boolean exists(JdbcSession session, String catalog, String column, String name) throws SQLException {
        try (var query = session.connection().prepareStatement("SELECT " + column + " FROM " + catalog + " WHERE " + column + "=?")) {
            query.setString(1, name);
            try (var rows = query.executeQuery()) { return rows.next() && name.equals(rows.getString(1)); }
        }
    }

    private static String scalar(JdbcSession session, String sql) throws SQLException { return StoredObjectService.scalar(session.connection(), sql); }
    private static void exec(JdbcSession session, String sql) throws SQLException { StoredObjectService.exec(session.connection(), sql); }

    @FunctionalInterface private interface Operation { void run() throws SQLException; }
    private static SQLException expectFailure(Operation operate) throws SQLException {
        try { operate.run(); }
        catch (SQLException error) { return error; }
        throw new AssertionError("Expected an operation to fail");
    }

    private static void require(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }
}
