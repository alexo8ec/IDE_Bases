package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.I18n;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

public final class NativeCheckpointLoadTest {
    private static final int ROWS = 25_001;
    private static final int INTERRUPTED_ROWS = 750;
    private static final String DATABASE = "adisdb_checkpoint_load";
    private static final SchemaItem SEED = new SchemaItem(SchemaItem.Kind.TABLE, "main", null, "RECOVERY_CHILD", "");

    public static void main(String[] args) throws Exception {
        if (args.length == 5 && args[0].equals("--oracle")) {
            verifyLocalOracle(Integer.parseInt(args[1]), args[2], Path.of(args[3]).toRealPath(), Path.of(args[4]));
            return;
        }
        boolean localDb = args.length == 4;
        require(localDb || args.length == 5 && args[0].equals("--sqlserver"), "Invalid SQL Server fixture arguments");
        int first = localDb ? 0 : 1;
        int port = Integer.parseInt(args[first]);
        String marker = args[first + 1];
        require(port > 1024 && port <= 65535 && port != 1433 && marker.matches("[0-9a-f]{32}"), "Invalid SQL Server fixture");
        var type = DatabaseType.SQLSERVER;
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("checkpoint-load-sqlserver", "Checkpoint load fixture", type,
                "127.0.0.1", port, "master", localDb ? "" : "sa", url, type.driverClass(),
                Path.of(args[first + 2]).toRealPath().toString(),
                localDb ? AuthenticationMode.WINDOWS : AuthenticationMode.DATABASE, SshConfig.disabled(), false);
        char[] password = localDb ? new char[0] : fixturePassword("MSSQL_SA_PASSWORD");
        try (var session = JdbcSession.open(profile, password)) {
            var connection = session.connection();
            require(marker.equals(StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    && (localDb ? "4" : "3").equals(StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')")),
                    "The disposable SQL Server fixture was not verified");
            var evidence = new MigrationSandboxService.IsolationEvidence(localDb ? "LocalDB temporary" : "SQL Server Developer temporary", marker,
                    profile.id(), true, true);
            var sandbox = new MigrationSandboxService.SandboxTarget(type, "TESTING", profile.id(), true, connection, evidence);
            verify(sandbox, Path.of(args[first + 3]));
        } finally { java.util.Arrays.fill(password, '\0'); }
    }

    static void verify(MigrationSandboxService.SandboxTarget destination, Path journal) throws Exception {
        boolean oracle = destination.type() == DatabaseType.ORACLE;
        verify(destination, journal, oracle ? () -> SandboxProvidersTest.checkpointSession(destination, false)
                : () -> transferAccount(destination), !oracle);
    }

    @FunctionalInterface
    private interface WriterFactory {
        JdbcSession open() throws Exception;
    }

    private static void verifyLocalOracle(int port, String marker, Path driver, Path journal) throws Exception {
        require(port > 1024 && port <= 65535 && port != 1521 && marker.matches("[0-9a-f]{32}"), "Invalid Oracle fixture");
        try (var owner = oracleSession(port, "ADISDB_CHECKPOINT_OWNER", driver, "ADISDB_CHECKPOINT_OWNER_PASSWORD")) {
            require(marker.equals(StoredObjectService.scalar(owner.connection(), "SELECT token FROM CHECKPOINT_FIXTURE_MARKER")),
                    "The disposable Oracle fixture was not verified");
            var evidence = new MigrationSandboxService.IsolationEvidence("Oracle Free temporary", marker,
                    owner.profile().id(), true, true);
            var fixture = new MigrationSandboxService.SandboxTarget(DatabaseType.ORACLE, "TESTING", owner.profile().id(),
                    true, owner.connection(), evidence);
            verify(fixture, journal, () -> oracleSession(port, "ADISDB_CHECKPOINT_WRITER", driver,
                    "ADISDB_CHECKPOINT_WRITER_PASSWORD"), true);
        }
    }

    private static JdbcSession oracleSession(int port, String account, Path driver, String variable) throws Exception {
        var type = DatabaseType.ORACLE;
        String url = "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1";
        var profile = new ConnectionProfile(account, account, type, "127.0.0.1", port, "FREEPDB1", account,
                url, type.driverClass(), driver.toString(), false);
        var password = fixturePassword(variable);
        try { return JdbcSession.open(profile, password); }
        finally { java.util.Arrays.fill(password, '\0'); }
    }

    private static char[] fixturePassword(String variable) {
        return java.util.Objects.requireNonNull(System.getenv(variable), variable).toCharArray();
    }

    private static void verify(MigrationSandboxService.SandboxTarget destination, Path journal,
                               WriterFactory writerFactory, boolean restricted) throws Exception {
        var type = destination.type();
        boolean oracle = type == DatabaseType.ORACLE;
        require((oracle || type == DatabaseType.SQLSERVER) && destination.isolated()
                && destination.isolationEvidence().validFor(destination.identity()), "Checkpoint fixture not verified");
        var connection = destination.connection();
        String namespace = oracle ? JdbcDatabaseContext.oracleSchema(connection) : DATABASE;
        require(namespace.matches("[A-Za-z][A-Za-z0-9_]*"), "Unexpected fixture namespace");
        String prefix = namespace + (oracle ? "." : ".dbo.");
        String parentTable = prefix + "RECOVERY_PARENT";
        String childTable = prefix + "RECOVERY_CHILD";
        long start = System.nanoTime();
        try (var origin = SandboxProviders.sqliteFile("checkpoint-load-source").open()) {
            prepare(origin.connection(), connection, oracle, restricted, journal.toAbsolutePath().getParent());
            var latency = new LookupLatency();
            if (oracle && restricted) verifyOraclePermissions(writerFactory, prefix);
            interrupt(origin, writerFactory, namespace, journal, latency);
            Path checkpoint;
            try (var files = Files.list(journal)) {
                checkpoint = files.filter(path -> path.toString().endsWith(".properties")).findFirst().orElseThrow();
            }
            var paused = AtomicProperties.read(checkpoint);
            require("CANCELLED".equals(paused.getProperty("result"))
                    && Integer.toString(INTERRUPTED_ROWS).equals(paused.getProperty("0.confirmed")),
                    "The interrupted transfer did not record the committed batches");

            // A separate session changes already confirmed data before the retry.
            try (var concurrent = ManagedConnection.openSibling(connection, false)) {
                require(number(concurrent, "SELECT COUNT(*) FROM " + parentTable) == INTERRUPTED_ROWS
                        && number(concurrent, "SELECT COUNT(*) FROM " + childTable) == 0, "Unexpected state after cancellation");
                long first = number(concurrent, "SELECT MIN(ID) FROM " + parentTable);
                long last = number(concurrent, "SELECT MAX(ID) FROM " + parentTable);
                if (oracle) verifyOracleContention(origin, writerFactory, concurrent, parentTable, first, namespace, journal, checkpoint);
                try (var sql = concurrent.createStatement()) {
                    require(sql.executeUpdate("DELETE FROM " + parentTable + " WHERE ID=" + first) == 1, "Expected one deletion");
                    require(sql.executeUpdate("UPDATE " + parentTable + " SET LABEL='retained' WHERE ID=" + last) == 1,
                            "Expected one concurrent edit");
                    require(sql.executeUpdate("INSERT INTO " + parentTable + "(TENANT,LABEL) VALUES(99,'extra')") == 1,
                            "Expected a concurrent extra row");
                }
            }

            try (var reader = SandboxProvidersTest.checkpointSession(origin, true);
                 var owner = writerFactory.open();
                 var writer = latency.measured(owner)) {
                var plan = RelatedTablePlan.read(reader, SEED, false);
                var report = RelatedRowTransfer.runCheckpointed(reader, writer, namespace, plan, List.of(), journal,
                        () -> false, ignored -> {});
                require(report.file().equals(checkpoint) && !report.incomplete(), "The same transfer did not resume");
                var parent = report.tables().get(0);
                var child = report.tables().get(1);
                require(parent.table().name().equalsIgnoreCase("RECOVERY_PARENT") && parent.matching() == ROWS - 1
                        && parent.different() == 1 && parent.extra() == 1 && parent.inserted() == ROWS - INTERRUPTED_ROWS + 1,
                        "The resumed parent comparison failed to preserve concurrent changes");
                require(child.matching() == ROWS && child.inserted() == ROWS && child.extra() == 0 && child.different() == 0,
                        "The resumed child comparison was incomplete");
            }

            var completed = AtomicProperties.read(checkpoint);
            require("COMPLETE".equals(completed.getProperty("result"))
                    && Integer.toString(ROWS + 1).equals(completed.getProperty("0.confirmed"))
                    && Integer.toString(ROWS).equals(completed.getProperty("1.confirmed")), "The final checkpoint is inconsistent");
            require(number(connection, "SELECT COUNT(*) FROM " + childTable + " c JOIN " + parentTable
                    + " p ON c.TENANT=p.TENANT AND c.PARENT_ID=p.ID") == ROWS, "Composite relationships were lost");
            require(number(connection, "SELECT COUNT(*) FROM " + parentTable + " WHERE LABEL IN ('retained','extra')") == 2,
                    "The independent session's edit and insert were lost");
            require(latency.grouped > 0 && latency.lookups <= 2_150,
                    "The transfer performed too many lookups: " + latency.lookups);

            String edition = oracle ? "Free" : StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('Edition')");
            System.out.printf("%s checkpoint load: PASS · engine %s (%s) · %s · %d source rows · %d grouped lookups"
                            + " of %d · %d ms injected JDBC delay · %.1f s elapsed%n",
                    type, connection.getMetaData().getDatabaseProductVersion().replace('\n', ' '), edition,
                    restricted ? "restricted writer" : "schema owner",
                    ROWS * 2, latency.grouped, latency.lookups, latency.delayMilliseconds,
                    (System.nanoTime() - start) / 1_000_000_000.0);
        }
    }

    private static void prepare(Connection origin, Connection destination, boolean oracle, boolean restricted,
                                Path fixtureDirectory) throws SQLException {
        String parent = "(TENANT INT NOT NULL, ID %s NOT NULL, LABEL VARCHAR(32) NOT NULL, PRIMARY KEY(TENANT, ID))";
        String child = "(TENANT INT NOT NULL, ID INT NOT NULL, PARENT_ID INT NOT NULL, PRIMARY KEY(TENANT, ID),"
                + " FOREIGN KEY(TENANT, PARENT_ID) REFERENCES %s(TENANT, ID))";
        try (var sql = origin.createStatement()) {
            sql.execute("CREATE TABLE RECOVERY_PARENT" + parent.formatted("INT"));
            sql.execute("CREATE TABLE RECOVERY_CHILD" + child.formatted("RECOVERY_PARENT"));
            String values = "WITH RECURSIVE rows(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM rows WHERE n<" + ROWS + ") ";
            sql.execute(values + "INSERT INTO RECOVERY_PARENT SELECT n%3,n,'original' FROM rows");
            sql.execute(values + "INSERT INTO RECOVERY_CHILD SELECT n%3,n,n FROM rows");
        }
        if (oracle) {
            try (var sql = destination.createStatement()) {
                sql.execute("CREATE TABLE RECOVERY_PARENT" + parent.formatted("NUMBER(10) GENERATED BY DEFAULT AS IDENTITY"));
                sql.execute("CREATE TABLE RECOVERY_CHILD" + child.formatted("RECOVERY_PARENT"));
                if (restricted) {
                    sql.execute("CREATE TABLE RECOVERY_PRIVATE(ID INT NOT NULL)");
                    sql.execute("GRANT SELECT, INSERT ON RECOVERY_PARENT TO ADISDB_CHECKPOINT_WRITER");
                    sql.execute("GRANT SELECT, INSERT ON RECOVERY_CHILD TO ADISDB_CHECKPOINT_WRITER");
                }
            }
            return;
        }
        String previousCatalog = destination.getCatalog();
        boolean localDb = "4".equals(StoredObjectService.scalar(destination, "SELECT SERVERPROPERTY('EngineEdition')"));
        // LocalDB defaults to the Windows profile folder, which can be shared by different test instances.
        String files = localDb ? " ON (NAME='checkpoint_data', FILENAME="
                + fileLiteral(fixtureDirectory.resolve("checkpoint-data.mdf"))
                + ") LOG ON (NAME='checkpoint_log', FILENAME="
                + fileLiteral(fixtureDirectory.resolve("checkpoint-log.ldf")) + ")" : "";
        try (var sql = destination.createStatement()) {
            sql.execute("CREATE DATABASE " + DATABASE + files);
            destination.setCatalog(DATABASE);
            sql.execute("CREATE TABLE dbo.RECOVERY_PARENT" + parent.formatted("INT IDENTITY(1,1)"));
            sql.execute("CREATE TABLE dbo.RECOVERY_CHILD" + child.formatted("dbo.RECOVERY_PARENT"));
            sql.execute("CREATE TABLE dbo.RECOVERY_PRIVATE(ID INT NOT NULL)");
            sql.execute("CREATE USER adisdb_checkpoint_writer WITHOUT LOGIN");
            sql.execute("GRANT SELECT, INSERT ON OBJECT::dbo.RECOVERY_PARENT TO adisdb_checkpoint_writer");
            sql.execute("GRANT SELECT, INSERT ON OBJECT::dbo.RECOVERY_CHILD TO adisdb_checkpoint_writer");
            sql.execute("GRANT ALTER ON OBJECT::dbo.RECOVERY_PARENT TO adisdb_checkpoint_writer");
        } finally {
            destination.setCatalog(previousCatalog);
        }
    }

    private static String fileLiteral(Path path) {
        return "'" + path.toString().replace("'", "''") + "'";
    }

    private static void interrupt(MigrationSandboxService.SandboxTarget origin,
                                  WriterFactory writerFactory, String namespace, Path journal, LookupLatency latency) throws Exception {
        int[] committed = {0};
        try (var reader = SandboxProvidersTest.checkpointSession(origin, true);
             var owner = writerFactory.open();
             var writer = latency.measured(owner)) {
            try {
                RelatedRowTransfer.runCheckpointed(reader, writer, namespace, RelatedTablePlan.read(reader, SEED, false),
                        List.of(), journal, () -> committed[0] >= INTERRUPTED_ROWS / 250, message -> {
                            if (message.startsWith(I18n.tr("Lote confirmado") + " · ")) committed[0]++;
                        });
                throw new AssertionError("The first transfer should stop after three commits");
            } catch (SQLException cancelled) {
                require(committed[0] == INTERRUPTED_ROWS / 250
                        && cancelled.getCause() instanceof SQLException cause
                        && I18n.tr("Migración cancelada.").equals(cause.getMessage()), cancelled.toString());
            }
        }
    }

    private static void verifyOraclePermissions(WriterFactory factory, String prefix) throws Exception {
        try (var writer = factory.open()) {
            require("ADISDB_CHECKPOINT_WRITER".equals(JdbcDatabaseContext.oracleSchema(writer.connection())),
                    "The transfer did not use the restricted database user");
            try (var sql = writer.connection().createStatement(); var ignored = sql.executeQuery("SELECT ID FROM " + prefix + "RECOVERY_PRIVATE")) {
                throw new AssertionError("The restricted Oracle user could read an ungranted table");
            } catch (SQLException denied) {
                require(denied.getErrorCode() == 942 || denied.getErrorCode() == 1031, denied.toString());
            }
        }
    }

    private static void verifyOracleContention(MigrationSandboxService.SandboxTarget origin, WriterFactory writerFactory,
                                               Connection concurrent, String parent, long id, String namespace,
                                               Path journal, Path checkpoint) throws Exception {
        concurrent.setAutoCommit(false);
        try (var sql = concurrent.createStatement(); var reader = SandboxProvidersTest.checkpointSession(origin, true);
             var writer = writerFactory.open()) {
            require(sql.executeUpdate("UPDATE " + parent + " SET LABEL='locked' WHERE ID=" + id) == 1, "Expected one locked row");
            try {
                RelatedRowTransfer.runCheckpointed(reader, writer, namespace, RelatedTablePlan.read(reader, SEED, false),
                        List.of(), journal, () -> false, ignored -> {});
                throw new AssertionError("The Oracle migration accepted a competing write lock");
            } catch (SQLException busy) {
                require(busy.getErrorCode() == 54 && busy.getMessage().contains("RECOVERY_PARENT")
                                && busy.getCause() instanceof SQLException lock
                                && lock.getCause() instanceof SQLException driver && driver.getErrorCode() == 54,
                        "The original Oracle lock error was not preserved: " + busy);
            }
            var blocked = AtomicProperties.read(checkpoint);
            require("FAILED".equals(blocked.getProperty("result"))
                    && Integer.toString(INTERRUPTED_ROWS).equals(blocked.getProperty("0.confirmed")),
                    "A busy target lost its previous confirmed batches");
        } finally {
            concurrent.rollback();
            concurrent.setAutoCommit(true);
        }
        System.out.println("Oracle lock contention: PASS · ORA-00054 · 750 previously confirmed rows retained");
    }

    private static JdbcSession transferAccount(MigrationSandboxService.SandboxTarget sandbox) throws Exception {
        var session = SandboxProvidersTest.checkpointSession(sandbox, false);
        try {
            JdbcDatabaseContext.selectTaskTarget(session, DATABASE);
            try (var sql = session.connection().createStatement()) {
                sql.execute("EXECUTE AS USER = 'adisdb_checkpoint_writer'");
                require("adisdb_checkpoint_writer".equals(StoredObjectService.scalar(session.connection(), "SELECT USER_NAME()")),
                        "The transfer did not use the restricted database user");
                try (var ignored = sql.executeQuery("SELECT ID FROM dbo.RECOVERY_PRIVATE")) {
                    throw new AssertionError("The transfer user could read an ungranted table");
                } catch (SQLException denied) {
                    require(denied.getErrorCode() == 229, denied.toString());
                }
            }
            return session;
        } catch (Exception | AssertionError failure) {
            try { session.close(); } catch (Exception closing) { failure.addSuppressed(closing); }
            throw failure;
        }
    }

    private static long number(Connection connection, String sql) throws SQLException {
        return Long.parseLong(StoredObjectService.scalar(connection, sql));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class LookupLatency {
        int lookups;
        int grouped;
        int delayMilliseconds;

        JdbcSession measured(JdbcSession original) throws Exception {
            var connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        Object value = invoke(original.connection(), method, args);
                        if (!method.getName().equals("prepareStatement") || !(args[0] instanceof String sql)
                                || !sql.startsWith("SELECT ") || !sql.contains("RECOVERY_") || !sql.contains("=?")) return value;
                        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PreparedStatement.class},
                                (statement, command, values) -> {
                                    if (command.getName().equals("executeQuery")) {
                                        if (sql.contains(" UNION ALL ")) grouped++;
                                        int delay = 1 + lookups++ % 3;
                                        delayMilliseconds += delay;
                                        LockSupport.parkNanos(delay * 1_000_000L);
                                    }
                                    return invoke(value, command, values);
                                });
                    });
            var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, URLClassLoader.class);
            constructor.setAccessible(true);
            return constructor.newInstance(original.profile(), connection, null);
        }

        private static Object invoke(Object receiver, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(receiver, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }
}
