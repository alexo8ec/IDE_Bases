package com.nexodb.db;

import com.nexodb.db.RelatedMigrationRecipe.Mode;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;

public final class ScheduledMigrationTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-scheduled-migration-");
        try {
            run(root);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("ScheduledMigrationTest: OK (persisted runner, separate credentials, scheduled compare/create/resume, drift and stale execution)");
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
            try (var first = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {}, false);
                 var stale = new ScheduledTasks(schedule, byId::get, id -> cloned(secrets.get(id)), value -> {}, false)) {
                require(first.runDue() == 1 && first.awaitIdle(Duration.ofSeconds(15)), "Scheduled CREATE did not finish");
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
