package com.nexodb.db;

import com.nexodb.model.*;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.SqlFiles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.channels.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class ScheduledTaskProcessLockTest {
    public static void main(String[] args)throws Exception{
        if (args.length == 2 && args[0].equals("--migration")) {
            try (var scheduler = migrationScheduler(Path.of(args[1]))) {
                require(scheduler.runNow("migration"), "No migration was queued");
                scheduler.awaitIdle(Duration.ofSeconds(15));
                throw new AssertionError(scheduler.state("migration").status());
            }
        }
        if (args.length == 1) {
            runInterruptedProcess(Path.of(args[0]));
            return;
        }
        Path folder=Files.createTempDirectory("adisdb-task-lock-"),store=folder.resolve("scheduled-tasks.properties");ConnectionProfile profile=new ConnectionProfile("h2","H2",DatabaseType.H2,"",0,"PUBLIC","sa","jdbc:h2:mem:lock","org.h2.Driver","",false);ScheduledTasks.Task task=new ScheduledTasks.Task("one","Respaldo",profile.id(),"PUBLIC",ScheduledTasks.Kind.BACKUP,"","",folder.toString(),5,Instant.now().minusSeconds(1),true,3);
        try(ScheduledTasks tasks=new ScheduledTasks(store,id->profile,id->new char[0],message->{},false)){tasks.put(task);require(tasks.state(task.id()).status().contains("credencial verificadas"),tasks.state(task.id()).status());Path lock=store.resolveSibling(store.getFileName()+".runner.lock");try(FileChannel channel=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE);FileLock held=channel.lock()){equal(0,tasks.runDue());equal(true,tasks.runNow(task.id()));require(tasks.awaitIdle(Duration.ofSeconds(5)),"Locked task did not finish");require(tasks.state(task.id()).status().contains("Otra instancia"),tasks.state(task.id()).status());try{tasks.enable(task.id(),false);throw new AssertionError("Store mutation accepted while external runner holds lock");}catch(java.io.IOException expected){}}}
        try(ScheduledTasks reopened=new ScheduledTasks(store,id->profile,id->new char[0],message->{},false)){equal(3,reopened.list().get(0).retention());}
        equal(SqlBackupService.Mode.STRUCTURE_AND_DATA,ScheduledTasks.backupOptions().mode());equal(true,ScheduledTasks.backupOptions().drop());equal(true,ScheduledTasks.backupOptions().disableForeignKeys());
        Instant now=Instant.parse("2026-11-19T20:00:00Z");ScheduledTasks.Task anchored=new ScheduledTasks.Task(task.id(),task.name(),task.profile(),task.database(),task.kind(),task.script(),task.hash(),task.output(),5,now,true,task.retention());ScheduledTasks.Task handoff=ScheduledTasks.afterRun(anchored,false,true,now);equal(true,handoff.enabled());equal(now.plusSeconds(60),handoff.next());ScheduledTasks.Task cancelled=ScheduledTasks.afterRun(anchored,false,false,now);equal(false,cancelled.enabled());ScheduledTasks.Task completed=ScheduledTasks.afterRun(anchored,true,false,now);equal(true,completed.enabled());equal(now.plusSeconds(300),completed.next());ScheduledTasks.Task daily=new ScheduledTasks.Task(task.id(),task.name(),task.profile(),task.database(),task.kind(),task.script(),task.hash(),task.output(),1440,Instant.parse("2026-11-19T15:30:00Z"),true,task.retention());equal(Instant.parse("2026-11-20T15:30:00Z"),ScheduledTasks.nextScheduled(daily,Instant.parse("2026-11-19T16:45:00Z")));
        if (Files.isRegularFile(Path.of("build/h2-test.jar"))) {
            verifyProfileChangeBeforeWrite(Files.createDirectory(folder.resolve("profile-drift")));
            verifyInterruptedWrite(folder);
            verifyInterruptedMigration(Files.createDirectory(folder.resolve("migration")));
            System.out.println("ScheduledTaskProcessLockTest: real commit before process exit, review persisted, stale runner isolation and migration recovery OK");
        } else {
            System.out.println("ScheduledTaskProcessLockTest: interrupted SQL fixture skipped (H2 test driver unavailable)");
        }
        System.out.println("ScheduledTaskProcessLockTest: OK (cross-process exclusion, read-only handoff and retention)");
    }

    private static void verifyProfileChangeBeforeWrite(Path directory) throws Exception {
        var original = writeProfile(directory);
        var replacement = writeProfile(Files.createDirectory(directory.resolve("replacement")));
        for (var profile : List.of(original, replacement)) {
            try (var connection = JdbcSession.open(profile, new char[0])) {
                connection.execute("CREATE TABLE EVENTS(ID INT)", 1);
            }
        }
        var active = new AtomicReference<>(original);
        var changeWhenOpening = new AtomicBoolean();
        Path script = directory.resolve("write.sql");
        Files.writeString(script, "INSERT INTO EVENTS VALUES(1);");
        var task = writeTask(directory, original, script);
        var store = directory.resolve("write-tasks.properties");
        try (var tasks = new ScheduledTasks(store, id -> active.get(), id -> {
            if (changeWhenOpening.getAndSet(false)) active.set(replacement);
            return new char[0];
        }, message -> {}, false)) {
            tasks.put(task);
            changeWhenOpening.set(true);
            require(tasks.runNow(task.id()) && tasks.awaitIdle(Duration.ofSeconds(10)), "The reviewed SQL task did not finish");
            require(tasks.state(task.id()).status().contains("cambió antes de escribir"), tasks.state(task.id()).status());
            equal(false, tasks.requiresReview(task.id()));
            equal(0, countWrites(original));
            equal(0, countWrites(replacement));
        }
    }

    private static void verifyInterruptedWrite(Path directory) throws Exception {
        var profile = writeProfile(directory);
        Path store = directory.resolve("write-tasks.properties");
        Path script = directory.resolve("write.sql");
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE EVENTS(ID INT)", 1);
        }
        Files.writeString(script, "INSERT INTO EVENTS VALUES (1);");
        var writing = writeTask(directory, profile, script);
        try (var writer = scheduler(store, profile)) {
            writer.put(writing);
        }
        try (var stale = scheduler(store, profile)) {
            interruptChild(directory.toString());
            require(stale.runNow(writing.id()) && stale.awaitIdle(Duration.ofSeconds(5)), "Stale scheduler timeout");
            require(stale.state(writing.id()).status().contains("planificación cambió"), stale.state(writing.id()).status());
            var backup = new ScheduledTasks.Task("other", "Other task", profile.id(), "PUBLIC",
                    ScheduledTasks.Kind.BACKUP, "", "", directory.toString(), 0, Instant.now(), false);
            stale.put(backup);
        }
        try (var reopened = scheduler(store, profile)) {
            require(reopened.requiresReview(writing.id()), "The committed write requires review after restart");
            require(reopened.state(writing.id()).status().startsWith(ScheduledTasks.WRITE_REVIEW_REQUIRED),
                    reopened.state(writing.id()).status());
            equal(false, reopened.runNow(writing.id()));
            equal(0, reopened.runDue());
            require(!reopened.list().stream().filter(task -> task.id().equals(writing.id())).findFirst().orElseThrow().enabled(),
                    "The pending task was left enabled");
            try {
                reopened.enable(writing.id(), true);
                throw new AssertionError("Activation ignored the pending write");
            } catch (java.io.IOException expected) {
                require(expected.getMessage().startsWith(ScheduledTasks.WRITE_REVIEW_REQUIRED), expected.getMessage());
            }
            equal(1, countWrites(profile));

            Files.writeString(script, "INSERT INTO EVENTS VALUES (2);");
            reopened.put(writeTask(directory, profile, script));
            equal(false, reopened.requiresReview(writing.id()));
            require(reopened.runNow(writing.id()) && reopened.awaitIdle(Duration.ofSeconds(10)), "Reviewed task timed out");
            equal(false, reopened.requiresReview(writing.id()));
            equal(2, countWrites(profile));
        }
    }

    private static void verifyInterruptedMigration(Path directory) throws Exception {
        var source = migrationProfile(directory, "source");
        var destination = migrationProfile(directory, "destination");
        try (var origin = JdbcSession.open(source, new char[0]);
             var target = JdbcSession.open(destination, new char[0])) {
            for (var session : List.of(origin, target)) {
                session.execute("CREATE TABLE PARENT (TENANT INT, ID INT, PRIMARY KEY (TENANT, ID))", 1);
                session.execute("CREATE TABLE CHILD (TENANT INT, ID INT, PARENT_ID INT, PRIMARY KEY (TENANT, ID), "
                        + "FOREIGN KEY (TENANT, PARENT_ID) REFERENCES PARENT(TENANT, ID))", 1);
            }
            origin.execute("INSERT INTO PARENT SELECT MOD(X, 3), X FROM SYSTEM_RANGE(1, 301)", 1);
            origin.execute("INSERT INTO CHILD SELECT MOD(X, 3), X, X FROM SYSTEM_RANGE(1, 301)", 1);
        }
        Path recipe = directory.resolve("migration.json");
        new RelatedMigrationRecipe(source.id(), new RelatedTablePlan.Table(null, "PUBLIC", "CHILD"), destination.id(),
                "PUBLIC", false, RelatedMigrationRecipe.Mode.CHECKPOINTED, List.of()).save(recipe);
        var task = new ScheduledTasks.Task("migration", "Related tables", source.id(), "PUBLIC",
                ScheduledTasks.Kind.MIGRATION, recipe.toString(), SqlFiles.diskHash(recipe),
                directory.toString(), 5, Instant.now().minusSeconds(1), true);
        try (var scheduler = migrationScheduler(directory)) {
            scheduler.putMigration(task, scheduler.reviewMigration(task, new char[0], new char[0]));
        }
        Path changedDirectory = Files.createDirectory(directory.resolve("changed"));
        var changed = migrationProfile(changedDirectory, "destination");
        var activeDestination = new AtomicReference<>(destination);
        Path store = directory.resolve("tasks.properties");
        try (var scheduler = new ScheduledTasks(store, id -> id.equals(source.id()) ? source : activeDestination.get(), key -> {
            if (key.equals(ScheduledTaskSecrets.destinationKey(task.id()))) activeDestination.set(changed);
            return new char[0];
        }, message -> {}, false)) {
            require(scheduler.runNow(task.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "Destination review timed out");
            require(scheduler.state(task.id()).status().contains("destino cambió antes de escribir"), scheduler.state(task.id()).status());
            equal(false, scheduler.requiresReview(task.id()));
            try (var target = JdbcSession.open(destination, new char[0])) {
                equal("0", StoredObjectService.scalar(target.connection(), "SELECT COUNT(*) FROM PARENT"));
            }
        }
        try (var scheduler = migrationScheduler(directory)) {
            scheduler.putMigration(task, scheduler.reviewMigration(task, new char[0], new char[0]));
        }
        interruptChild("--migration", directory.toString());

        try (var reopened = migrationScheduler(directory)) {
            require(reopened.requiresReview(task.id()), reopened.state(task.id()).status());
            equal(false, reopened.runNow(task.id()));
            equal(0, reopened.runDue());
            Path checkpoint = Path.of(reopened.state(task.id()).output());
            var interrupted = AtomicProperties.read(checkpoint);
            equal("RUNNING", interrupted.getProperty("result"));
            equal("250", interrupted.getProperty("0.pendingCommit"));
            try (var target = JdbcSession.open(destination, new char[0])) {
                equal("250", StoredObjectService.scalar(target.connection(), "SELECT COUNT(*) FROM PARENT"));
                equal("0", StoredObjectService.scalar(target.connection(), "SELECT COUNT(*) FROM CHILD"));
            }

            reopened.putMigration(task, reopened.reviewMigration(task, new char[0], new char[0]));
            require(reopened.runNow(task.id()) && reopened.awaitIdle(Duration.ofSeconds(15)),
                    "Checkpointed migration timed out");
            require(!reopened.requiresReview(task.id()), reopened.state(task.id()).status());
            require(reopened.state(task.id()).status().contains("352 filas insertadas"), reopened.state(task.id()).status());
            var recovered = AtomicProperties.read(checkpoint);
            equal("COMPLETE", recovered.getProperty("result"));
            equal("250", recovered.getProperty("0.unacknowledged"));
            equal("51", recovered.getProperty("0.confirmed"));
            equal("301", recovered.getProperty("1.confirmed"));
            equal(null, recovered.getProperty("0.pendingCommit"));
            try (var target = JdbcSession.open(destination, new char[0])) {
                equal("301", StoredObjectService.scalar(target.connection(), "SELECT COUNT(*) FROM PARENT"));
                equal("301", StoredObjectService.scalar(target.connection(),
                        "SELECT COUNT(*) FROM CHILD C JOIN PARENT P ON C.TENANT=P.TENANT AND C.PARENT_ID=P.ID"));
            }
        }
    }

    private static ScheduledTasks migrationScheduler(Path directory) {
        var source = migrationProfile(directory, "source");
        var destination = migrationProfile(directory, "destination");
        var profiles = Map.of(source.id(), source, destination.id(), destination);
        return new ScheduledTasks(directory.resolve("tasks.properties"), profiles::get, id -> new char[0], message -> {}, false);
    }

    private static ConnectionProfile migrationProfile(Path directory, String id) {
        String driver = id.equals("source") ? "org.h2.Driver" : CrashAfterCommitDriver.class.getName();
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:file:" + directory.resolve(id).toAbsolutePath() + ";WRITE_DELAY=0",
                driver, Path.of("build/h2-test.jar").toAbsolutePath().toString(), false);
    }

    private static void interruptChild(String... arguments) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new ArrayList<>(List.of(java, "-Dnexodb.disableDraftPersistence=true",
                "-Dadisdb.test.interruptWrite=true", "-cp", System.getProperty("java.class.path"),
                ScheduledTaskProcessLockTest.class.getName()));
        command.addAll(List.of(arguments));
        Process child = new ProcessBuilder(command).inheritIO().start();
        try {
            require(child.waitFor(25, TimeUnit.SECONDS), "The interrupted scheduler did not exit");
            equal(73, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static ScheduledTasks scheduler(Path store, ConnectionProfile profile) {
        return new ScheduledTasks(store, id -> profile, id -> new char[0], message -> {}, false);
    }

    private static ConnectionProfile writeProfile(Path directory) {
        return new ConnectionProfile("writes", "Disposable H2", DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:file:" + directory.resolve("scheduled-qa").toAbsolutePath() + ";WRITE_DELAY=0",
                CrashAfterCommitDriver.class.getName(), Path.of("build/h2-test.jar").toAbsolutePath().toString(), false);
    }

    private static ScheduledTasks.Task writeTask(Path directory, ConnectionProfile profile, Path script) throws Exception {
        return new ScheduledTasks.Task("write", "SQL write", profile.id(), "PUBLIC", ScheduledTasks.Kind.SQL,
                script.toString(), SqlFiles.diskHash(script), directory.toString(), 1, Instant.now().minusSeconds(1), true);
    }

    private static int countWrites(ConnectionProfile profile) throws Exception {
        try (var session = JdbcSession.open(profile, new char[0])) {
            return session.execute("SELECT ID FROM EVENTS", 10).rows().size();
        }
    }

    private static void runInterruptedProcess(Path directory) throws Exception {
        try (var scheduler = scheduler(directory.resolve("write-tasks.properties"), writeProfile(directory))) {
            require(scheduler.runDue() == 1, "No write was queued");
            scheduler.awaitIdle(Duration.ofSeconds(15));
            throw new AssertionError(scheduler.state("write").status());
        }
    }

    public static final class CrashAfterCommitDriver implements Driver {
        private final Driver delegate = new CsvJobsIntegrationTest.SharedH2Driver();

        @Override public Connection connect(String url, Properties properties) throws SQLException {
            Connection actual = delegate.connect(url, properties);
            if (!Boolean.getBoolean("adisdb.test.interruptWrite")) return actual;
            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        try {
                            Object result = method.invoke(actual, args);
                            if (method.getName().equals("commit")) Runtime.getRuntime().halt(73);
                            return result;
                        } catch (InvocationTargetException error) {
                            throw error.getCause();
                        }
                    });
        }

        @Override public boolean acceptsURL(String url) throws SQLException { return delegate.acceptsURL(url); }
        @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties properties) throws SQLException {
            return delegate.getPropertyInfo(url, properties);
        }
        @Override public int getMajorVersion() { return delegate.getMajorVersion(); }
        @Override public int getMinorVersion() { return delegate.getMinorVersion(); }
        @Override public boolean jdbcCompliant() { return delegate.jdbcCompliant(); }
        @Override public java.util.logging.Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return delegate.getParentLogger();
        }
    }
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
}
