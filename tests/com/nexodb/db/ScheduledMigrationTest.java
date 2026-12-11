package com.nexodb.db;

import com.nexodb.db.RelatedMigrationRecipe.Mode;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class ScheduledMigrationTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-scheduled-migration-");
        try {
            run(root);
            verifyCheckpointRecovery(Files.createDirectory(root.resolve("batch")));
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("ScheduledMigrationTest: OK (persisted runner, scheduled compare/create/resume, drift and checkpoint recovery after restart)");
    }

    private static void run(Path root) throws Exception {
        ConnectionProfile source = profile(root, "source");
        ConnectionProfile target = profile(root, "target");
        char[] sourceSecret = "origin-only".toCharArray();
        char[] destinationSecret = "destination-only".toCharArray();
        var byId = Map.of(source.id(), source, target.id(), target);
        Map<String, char[]> secrets = new java.util.HashMap<>();
        Path schedule = root.resolve("tasks.properties");
        Path recipeFile = root.resolve("migration.json");
        var seed = new Table(null, "PUBLIC", "INVOICE");
        try {
            try (JdbcSession empty = JdbcSession.open(target, destinationSecret.clone())) { /* Initialize the database file. */ }
            try (JdbcSession origin = JdbcSession.open(source, sourceSecret.clone());
                 var sql = origin.connection().createStatement()) {
                sql.execute("CREATE TABLE CUSTOMER(ID INT PRIMARY KEY)");
                sql.execute("CREATE TABLE INVOICE(ID INT PRIMARY KEY, CUSTOMER_ID INT REFERENCES CUSTOMER(ID))");
                sql.execute("INSERT INTO CUSTOMER VALUES(1)");
                sql.execute("INSERT INTO INVOICE VALUES(1,1)");
            }
            new RelatedMigrationRecipe(source.id(), seed, target.id(), "PUBLIC", false, Mode.CREATE, java.util.List.of())
                    .save(recipeFile);
            try (var scheduler = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {}, false)) {
                var create = task(root, recipeFile, "create", source, 0);
                approve(scheduler, create, secrets, sourceSecret, destinationSecret);
                var recurrent = task(root, recipeFile, "invalid-repeat", source, 60);
                try {
                    scheduler.reviewMigration(recurrent, sourceSecret, destinationSecret);
                    throw new AssertionError("Recurring CREATE accepted");
                } catch (java.io.IOException expected) {
                    require(expected.getMessage().contains("una sola vez"), expected.getMessage());
                }
            }
            var notifying = new CountDownLatch(1);
            var finishNotification = new CountDownLatch(1);
            try (var first = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {
                     notifying.countDown();
                     try {
                         finishNotification.await();
                     } catch (InterruptedException error) {
                         Thread.currentThread().interrupt();
                     }
                 }, false);
                 var stale = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {}, false)) {
                require(first.runDue() == 1, "Scheduled CREATE did not start");
                try {
                    require(notifying.await(15, TimeUnit.SECONDS), "Scheduled CREATE did not report completion");
                    require(!first.awaitIdle(Duration.ofMillis(250)), "Scheduler reported idle while holding the store lock");
                } finally {
                    finishNotification.countDown();
                }
                require(first.awaitIdle(Duration.ofSeconds(15)), "Scheduled CREATE did not finish");
                require(first.state("create").status().contains("2 filas"), first.state("create").status());
                require(!first.list().get(0).enabled(), "CREATE should complete once");
                require(stale.runNow("create") && stale.awaitIdle(Duration.ofSeconds(15)), "Stale runner timeout");
                require(stale.state("create").status().contains("planificación cambió"), stale.state("create").status());
            }

            try (JdbcSession origin = JdbcSession.open(source, sourceSecret.clone());
                 var sql = origin.connection().createStatement()) {
                sql.execute("INSERT INTO CUSTOMER VALUES(2)");
                sql.execute("INSERT INTO INVOICE VALUES(2,2)");
            }
            Path compareFile = root.resolve("compare.json");
            var compareRecipe = new RelatedMigrationRecipe(source.id(), seed, target.id(), "PUBLIC", false,
                    Mode.COMPARE, java.util.List.of());
            compareRecipe.save(compareFile);
            var compare = task(root, compareFile, "compare", source, 60);
            Path resumeFile = root.resolve("resume.json");
            new RelatedMigrationRecipe(source.id(), seed, target.id(), "PUBLIC", false,
                    Mode.RESUME, java.util.List.of()).save(resumeFile);
            var resume = task(root, resumeFile, "resume", source, 60);
            try (var scheduler = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {}, false)) {
                approve(scheduler, compare, secrets, sourceSecret, destinationSecret);
                require(scheduler.runNow(compare.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "COMPARE timeout");
                require(scheduler.state(compare.id()).status().contains("2 filas faltantes"), scheduler.state(compare.id()).status());
                require(count(target, destinationSecret) == 1, "COMPARE wrote to destination");
                approve(scheduler, resume, secrets, sourceSecret, destinationSecret);
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "RESUME timeout");
                require(scheduler.state(resume.id()).status().contains("2 filas insertadas"), scheduler.state(resume.id()).status());
                require(count(target, destinationSecret) == 2, "RESUME did not restore the child row");
                String report = Files.readString(Path.of(scheduler.state(resume.id()).output()));
                require(report.contains("\"inserted\":1") && !report.contains("origin-only")
                        && !report.contains("destination-only"), report);
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "Retry timeout");
                require(scheduler.state(resume.id()).status().contains("0 filas insertadas"), scheduler.state(resume.id()).status());

                Files.writeString(compareFile, Files.readString(compareFile) + "\n");
                require(scheduler.runNow(compare.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "Changed file timeout");
                require(scheduler.state(compare.id()).status().contains("archivo de migración cambió"), scheduler.state(compare.id()).status());

                try (JdbcSession origin = JdbcSession.open(source, sourceSecret.clone());
                     var sql = origin.connection().createStatement()) {
                    sql.execute("ALTER TABLE INVOICE ADD COLUMN COMMENT_TEXT VARCHAR(30)");
                }
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(Duration.ofSeconds(15)), "Changed schema timeout");
                require(!scheduler.state(resume.id()).status().contains("completada"), scheduler.state(resume.id()).status());
                require(count(target, destinationSecret) == 2, "Schema drift changed destination");
            }
        } finally {
            java.util.Arrays.fill(sourceSecret, '\0');
            java.util.Arrays.fill(destinationSecret, '\0');
            for (char[] value : secrets.values()) java.util.Arrays.fill(value, '\0');
        }
    }

    private static void verifyCheckpointRecovery(Path root) throws Exception {
        ConnectionProfile source = profile(root, "source-batch");
        ConnectionProfile target = profile(root, "target-batch");
        char[] secret = "batch-fixture".toCharArray();
        var byId = Map.of(source.id(), source, target.id(), target);
        Map<String, char[]> secrets = new java.util.HashMap<>();
        Path schedule = root.resolve("tasks.properties");
        Path file = root.resolve("batch.json");
        new RelatedMigrationRecipe(source.id(), new Table(null, "PUBLIC", "INVOICE"), target.id(), "PUBLIC",
                false, Mode.CHECKPOINTED, java.util.List.of()).save(file);
        var task = task(root, file, "batch", source, 60);
        try {
            try (var origin = JdbcSession.open(source, secret.clone());
                 var destination = JdbcSession.open(target, secret.clone());
                 var left = origin.connection().createStatement();
                 var right = destination.connection().createStatement()) {
                for (var sql : java.util.List.of(left, right)) {
                    sql.execute("CREATE TABLE CUSTOMER(ID INT PRIMARY KEY)");
                    sql.execute("CREATE TABLE INVOICE(ID INT PRIMARY KEY, CUSTOMER_ID INT REFERENCES CUSTOMER(ID))");
                }
                left.execute("INSERT INTO CUSTOMER SELECT X FROM SYSTEM_RANGE(1,301)");
                left.execute("INSERT INTO INVOICE SELECT X, X FROM SYSTEM_RANGE(1,301)");
                right.execute("ALTER TABLE INVOICE ADD CONSTRAINT REJECT_BATCH CHECK (ID < 0)");
            }
            Path checkpoint;
            try (var scheduler = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), ignored -> {}, false)) {
                approve(scheduler, task, secrets, secret, secret);
                require(scheduler.runDue() == 1 && scheduler.awaitIdle(Duration.ofSeconds(15)), "Batch task did not stop");
                require(scheduler.requiresReview(task.id()), scheduler.state(task.id()).status());
                checkpoint = Path.of(scheduler.state(task.id()).output());
                var pending = AtomicProperties.read(checkpoint);
                require("FAILED".equals(pending.getProperty("result")) && "301".equals(pending.getProperty("0.confirmed"))
                        && "0".equals(pending.getProperty("1.confirmed")), "Unexpected batch checkpoint: " + pending);
                require(count(target, secret) == 0, "Failed child batch wrote data");
            }
            try (var scheduler = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), ignored -> {}, false)) {
                require(scheduler.requiresReview(task.id()) && !scheduler.runNow(task.id()) && scheduler.runDue() == 0,
                        "Restart retried an interrupted write without approval");
                require(checkpoint.toString().equals(scheduler.state(task.id()).output()), "Restart lost the checkpoint");
                try (var destination = JdbcSession.open(target, secret.clone());
                     var sql = destination.connection().createStatement()) {
                    sql.execute("ALTER TABLE INVOICE DROP CONSTRAINT REJECT_BATCH");
                }
                approve(scheduler, task, secrets, secret, secret);
                require(scheduler.runDue() == 1 && scheduler.awaitIdle(Duration.ofSeconds(15)), "Batch resume timed out");
                var state = scheduler.state(task.id());
                require(state.status().contains("301 filas insertadas") && !scheduler.requiresReview(task.id()), state.status());
                require(count(target, secret) == 301, "Reconciliation lost child rows");
                require(Files.readString(Path.of(state.output())).contains("\"checkpoint\""), "Checkpoint missing from report");
                var completed = AtomicProperties.read(checkpoint);
                require("COMPLETE".equals(completed.getProperty("result")) && "301".equals(completed.getProperty("0.confirmed"))
                        && "301".equals(completed.getProperty("1.confirmed")), "Recovery replaced or duplicated committed batches");
            }
        } finally {
            java.util.Arrays.fill(secret, '\0');
            for (var value : secrets.values()) java.util.Arrays.fill(value, '\0');
        }
    }

    private static void approve(ScheduledTasks scheduler, ScheduledTasks.Task task, Map<String, char[]> secrets,
                                char[] origin, char[] destination) throws Exception {
        var review = scheduler.reviewMigration(task, origin, destination);
        require(review.tables().size() == 2, review.tables().toString());
        scheduler.putMigration(task, review);
        secrets.put(task.id(), origin.clone());
        secrets.put(ScheduledTaskSecrets.destinationKey(task.id()), destination.clone());
    }

    private static ScheduledTasks.Task task(Path root, Path file, String id, ConnectionProfile source, int minutes)
            throws Exception {
        return new ScheduledTasks.Task(id, id, source.id(), "PUBLIC", ScheduledTasks.Kind.MIGRATION,
                file.toString(), SqlFiles.diskHash(file), root.toString(), minutes, Instant.now().minusSeconds(1), true, 0);
    }

    private static int count(ConnectionProfile profile, char[] secret) throws Exception {
        try (JdbcSession session = JdbcSession.open(profile, secret.clone());
             var statement = session.connection().createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM INVOICE")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static ConnectionProfile profile(Path root, String id) {
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:file:" + root.resolve(id).toAbsolutePath(), "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
    }

    private static char[] cloned(char[] value) { return value == null ? null : value.clone(); }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
