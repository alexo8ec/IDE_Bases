package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.sun.nio.file.ExtendedOpenOption;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URLClassLoader;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
            verifyConcurrentDelete(Files.createDirectory(root.resolve("concurrent")), false);
            verifyConcurrentDelete(Files.createDirectory(root.resolve("legacy")), true);
            if (File.separatorChar == '\\') verifyWindowsJournalReplacement(root.resolve("locked"));
            System.out.println("RelatedTransferCheckpointTest: OK (lost commit, concurrent deletion, durable counts and Windows sharing locks)");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void verifyConcurrentDelete(Path root, boolean legacyReport) throws Exception {
        var origin = profile(root, "origin-concurrent");
        var destination = profile(root, "target-concurrent");
        prepare(origin, true);
        prepare(destination, false);
        Path journal = root.resolve("concurrent");
        Path checkpoint;
        try (var source = JdbcSession.open(origin, new char[0]);
             var target = JdbcSession.open(destination, new char[0]);
             var concurrent = target.openAuxiliary(false)) {
            var plan = parentPlan(source);
            var result = RelatedRowTransfer.runCheckpointed(source, target, "PUBLIC", plan, List.of(), journal,
                    () -> false, message -> {
                        if (!message.startsWith("Lote confirmado") || !message.endsWith(" · 51")) return;
                        try {
                            StoredObjectService.exec(concurrent.connection(), "DELETE FROM PARENT WHERE ID=301");
                        } catch (SQLException failure) {
                            throw new IllegalStateException(failure);
                        }
                    });
            equal(true, result.incomplete());
            equal(1L, result.tables().get(0).missing());
            checkpoint = result.file();
        }
        var incomplete = AtomicProperties.read(checkpoint);
        equal("INCOMPLETE", incomplete.getProperty("result"));
        equal("301", incomplete.getProperty("0.confirmed"));
        if (legacyReport) {
            incomplete.setProperty("result", "COMPLETE");
            AtomicProperties.write(checkpoint, incomplete);
        }
        try (var source = JdbcSession.open(origin, new char[0]); var target = JdbcSession.open(destination, new char[0])) {
            var result = RelatedRowTransfer.runCheckpointed(source, target, "PUBLIC", parentPlan(source), List.of(),
                    journal, () -> false, message -> {});
            equal(checkpoint, result.file());
            equal(false, result.incomplete());
            equal(1L, result.tables().get(0).inserted());
            equal("301", scalar(target, "SELECT COUNT(*) FROM PARENT"));
        }
        var completed = AtomicProperties.read(checkpoint);
        equal("COMPLETE", completed.getProperty("result"));
        equal("302", completed.getProperty("0.confirmed"));
    }

    private static void verifyWindowsJournalReplacement(Path folder) throws Exception {
        var executor = Executors.newSingleThreadScheduledExecutor();
        try (var journal = RelatedTransferJournal.open(folder, "route", "scope", List.of("PARENT"))) {
            Path report = journal.report();
            journal.processing(0, "COPY");
            try (var blocker = Files.newByteChannel(report, Set.of(StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE))) {
                try {
                    AtomicProperties.write(report, new java.util.Properties());
                    throw new AssertionError("The journal replacement did not encounter the sharing lock");
                } catch (FileSystemException denied) {
                    equal(report.toAbsolutePath().toString(), denied.getOtherFile());
                }
                try {
                    journal.processing(0, "VERIFY");
                    throw new AssertionError("The persistent sharing lock was accepted");
                } catch (SQLException locked) {
                    if (!(locked.getCause() instanceof FileSystemException)) throw locked;
                }
                equal("COPY", AtomicProperties.read(report).getProperty("phase"));
                var release = executor.schedule(() -> {
                    blocker.close();
                    return null;
                }, 125, TimeUnit.MILLISECONDS);
                journal.processing(0, "VERIFY");
                release.get(2, TimeUnit.SECONDS);
                equal("VERIFY", AtomicProperties.read(report).getProperty("phase"));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static RelatedTablePlan parentPlan(JdbcSession source) throws SQLException {
        var table = new SchemaItem(SchemaItem.Kind.TABLE, source.connection().getCatalog(), "PUBLIC", "PARENT", "");
        return RelatedTablePlan.read(source, table, false);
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
