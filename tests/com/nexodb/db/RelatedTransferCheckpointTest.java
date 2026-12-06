package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public final class RelatedTransferCheckpointTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-related-checkpoint-");
        Path journal = root.resolve("journals");
        var left = profile(root, "source");
        var right = profile(root, "destination");
        try {
            prepare(left, true);
            prepare(right, false);
            try (var source = JdbcSession.open(left, new char[0]); var destination = JdbcSession.open(right, new char[0]);
                 var intercepted = loseCommitReply(destination)) {
                var plan = plan(source);
                try {
                    RelatedRowTransfer.runCheckpointed(source, intercepted, "PUBLIC", plan, List.of(), journal, () -> false, message -> {});
                    throw new AssertionError("The commit reply must be lost");
                } catch (SQLException expected) {
                    equal("08006", expected.getSQLState());
                }
            }

            Path file;
            try (var paths = Files.list(journal)) {
                file = paths.filter(path -> path.toString().endsWith(".properties")).findFirst().orElseThrow();
            }
            var interrupted = AtomicProperties.read(file);
            equal("FAILED", interrupted.getProperty("result"));
            equal("COPY", interrupted.getProperty("phase"));
            equal("250", interrupted.getProperty("0.pendingCommit"));
            equal("0", interrupted.getProperty("0.confirmed"));

            try (var target = JdbcSession.open(right, new char[0])) {
                equal("250", scalar(target, "SELECT COUNT(*) FROM PARENT"));
                equal("0", scalar(target, "SELECT COUNT(*) FROM CHILD"));
                // Reconciliation needs to see changes behind the interrupted batch.
                target.execute("DELETE FROM PARENT WHERE ID=(SELECT MIN(ID) FROM PARENT)", 1);
            }
            try (var source = JdbcSession.open(left, new char[0]); var target = JdbcSession.open(right, new char[0])) {
                var report = RelatedRowTransfer.runCheckpointed(source, target, "PUBLIC", plan(source),
                        List.of(), journal, () -> false, message -> {});
                equal(file, report.file());
                equal(2, report.tables().size());
                equal(0L, report.tables().stream().mapToLong(RelatedRowTransfer.Comparison::missing).sum());
                equal(353L, report.tables().stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum());
            }
            var completed = AtomicProperties.read(file);
            equal("COMPLETE", completed.getProperty("result"));
            equal("250", completed.getProperty("0.unacknowledged"));
            equal("52", completed.getProperty("0.confirmed"));
            equal("301", completed.getProperty("1.confirmed"));
            equal(null, completed.getProperty("0.pendingCommit"));
            try (var target = JdbcSession.open(right, new char[0])) {
                equal("301", scalar(target, "SELECT COUNT(*) FROM PARENT"));
                equal("301", scalar(target, "SELECT COUNT(*) FROM CHILD JOIN PARENT ON CHILD.PARENT_ID=PARENT.ID"));
                equal("0", scalar(target, "SELECT COUNT(*) FROM CHILD WHERE ID <> PARENT_ID"));
            }
            System.out.println("RelatedTransferCheckpointTest: OK (real H2 commit lost, restart reconciliation, no duplicates, foreign keys and durable counts)");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static ConnectionProfile profile(Path root, String id) {
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:file:" + root.resolve(id), "org.h2.Driver", Path.of("build/h2-test.jar").toAbsolutePath().toString(), false);
    }

    private static void prepare(ConnectionProfile profile, boolean withRows) throws Exception {
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE PARENT(ID INT PRIMARY KEY)", 1);
            session.execute("CREATE TABLE CHILD(ID INT PRIMARY KEY, PARENT_ID INT REFERENCES PARENT(ID))", 1);
            if (withRows) {
                session.execute("INSERT INTO PARENT SELECT X FROM SYSTEM_RANGE(1,301)", 1);
                session.execute("INSERT INTO CHILD SELECT X,X FROM SYSTEM_RANGE(1,301)", 1);
            }
        }
    }

    private static RelatedTablePlan plan(JdbcSession source) throws SQLException {
        var table = new SchemaItem(SchemaItem.Kind.TABLE, source.connection().getCatalog(), "PUBLIC", "CHILD", "");
        return RelatedTablePlan.read(source, table, false);
    }

    private static JdbcSession loseCommitReply(JdbcSession destination) throws Exception {
        Connection actual = destination.connection();
        var proxy = (Connection) Proxy.newProxyInstance(RelatedTransferCheckpointTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (object, method, args) -> {
                    try {
                        Object result = method.invoke(actual, args);
                        if ("commit".equals(method.getName())) throw new SQLException("Simulated lost commit reply", "08006");
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, URLClassLoader.class);
        constructor.setAccessible(true);
        return constructor.newInstance(destination.profile(), proxy, null);
    }

    private static String scalar(JdbcSession session, String sql) throws SQLException {
        return StoredObjectService.scalar(session.connection(), sql);
    }

    private static void equal(Object expected, Object observed) {
        if (!java.util.Objects.equals(expected, observed)) throw new AssertionError(expected + " != " + observed);
    }
}
