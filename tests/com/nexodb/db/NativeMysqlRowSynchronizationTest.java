package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

public final class NativeMysqlRowSynchronizationTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path directory = Path.of(args[1]);
        if (port < 1024 || port == 3306 || port == 3307
                || !directory.getFileName().toString().startsWith("adisdb-maria-editor-"))
            throw new AssertionError("An isolated MySQL-family fixture is required");
        System.setProperty("nexodb.settingsFile", directory.resolve("settings.properties").toString());
        boolean mysql = args.length > 3 && args[3].equals("mysql");
        DatabaseType type = mysql ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        String user = mysql ? "adisdb_fixture" : "root";
        String url = mysql ? "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=REQUIRED"
                : "jdbc:mariadb://127.0.0.1:" + port + "/mysql";
        var profile = new ConnectionProfile("sync-fixture", "Disposable row synchronization", type,
                "127.0.0.1", port, mysql ? "" : "mysql", user, url, type.driverClass(), args[2], false);
        char[] password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray();
        try (var database = JdbcSession.open(profile, password)) {
            try (var statement = database.connection().createStatement();
                 var row = statement.executeQuery("SELECT @@datadir")) {
                if (!row.next() || !Files.isSameFile(directory.resolve("data"), Path.of(row.getString(1))))
                    throw new AssertionError("Refusing a database outside the test fixture");
            }
            if (args.length == 5 && "--interrupted-child".equals(args[4])) {
                try (var tasks = new ScheduledTasks(directory.resolve("interrupted-tasks.properties"),
                        id -> profile, id -> password.clone(), ignored -> {}, false)) {
                    var result = tasks.runWithResult("interrupted").get(40, TimeUnit.SECONDS);
                    throw new AssertionError("Expected interruption, got " + result.outcome()
                            + ": " + tasks.state("interrupted").status());
                }
            }
            execute(database, "CREATE DATABASE adisdb_sync DEFAULT CHARACTER SET utf8mb4",
                    "CREATE TABLE adisdb_sync.source_records (tenant int, id int, title varchar(100), payload varbinary(10),"
                            + " PRIMARY KEY(tenant,id)) ENGINE=InnoDB",
                    "CREATE TABLE adisdb_sync.target_records (tenant int, code int, description varchar(100), payload varbinary(10),"
                            + " PRIMARY KEY(tenant,code), UNIQUE (description)) ENGINE=InnoDB",
                    "INSERT INTO adisdb_sync.source_records VALUES"
                            + " (1,1,'mañana 🧪',X'007FFF'),(1,2,'undispatched',NULL),(1,3,'new',X'0001')",
                    "INSERT INTO adisdb_sync.target_records VALUES (1,1,'previous',X'01'),(1,2,'keep',NULL),(1,9,'only target',NULL)");
            var recipe = recipe(profile.id(), 20);
            require(review(database, recipe(profile.id(), 1)) == null, "Partial comparison exposed writes");
            var plan = review(database, recipe);
            require(plan != null && plan.total() == 3, "Missing review");
            var selected = List.of(index(plan, "1"), index(plan, "3"));
            var result = apply(database, plan, selected, new SqlTransferControl());
            require(result.inserted() == 1 && result.updated() == 1, "Unexpected write counts");
            require(value(database, 1).equals("mañana 🧪:007FFF") && value(database, 3).equals("new:0001"),
                    "Unicode or binary payload changed");
            require(value(database, 2).equals("keep:") && value(database, 9).equals("only target:"),
                    "An unselected or destination-only row changed");
            rejects(() -> apply(database, plan, selected, new SqlTransferControl()));

            var sourceDrift = review(database, recipe);
            execute(database, "UPDATE adisdb_sync.source_records SET title='changed after review' WHERE id=2");
            rejects(() -> apply(database, sourceDrift, List.of(0), new SqlTransferControl()));
            var targetDrift = review(database, recipe);
            execute(database, "UPDATE adisdb_sync.target_records SET description='edited concurrently' WHERE code=2");
            rejects(() -> apply(database, targetDrift, List.of(0), new SqlTransferControl()));
            require(value(database, 2).equals("edited concurrently:"), "Overwrote a concurrent edit");

            execute(database, "INSERT INTO adisdb_sync.source_records VALUES(1,4,'only target',NULL)");
            var conflict = review(database, recipe);
            int firstWrite = index(conflict, "2"), conflictingWrite = index(conflict, "4");
            require(firstWrite < conflictingWrite, "The rollback fixture requires a successful first write");
            rejects(() -> apply(database, conflict, List.of(firstWrite, conflictingWrite),
                    new SqlTransferControl()));
            require(value(database, 2).equals("edited concurrently:") && value(database, 4).isEmpty(),
                    "An earlier row was committed after a later unique conflict");
            var cancelled = new SqlTransferControl();
            cancelled.cancel();
            try {
                apply(database, review(database, recipe), List.of(0), cancelled);
                throw new AssertionError("Accepted a cancelled synchronization");
            } catch (CancellationException expected) {
                require(value(database, 2).equals("edited concurrently:"), "Cancellation changed data");
            }
            verifyReviewedScope(database, profile.id());
            verifySynchronizationJobs(database, directory, profile, password);
            verifyReviewedDeletion(database, recipe);
            verifySchemaIndexes(database);
            verifyInterruptedSynchronization(database, directory, profile, password, args);
            execute(database, "ALTER TABLE adisdb_sync.target_records ENGINE=MyISAM");
            execute(database, "UPDATE adisdb_sync.source_records SET title='new after engine change' WHERE id=2");
            require(review(database, recipe) == null, "A nontransactional table exposed writes");
            verifyBackupJobs(database, directory, profile, password);
            verifyRoutineDefinitions(database);
            System.out.println("Routine definition comparison: OK");
            verifyProgrammableObjects(database);
            verifyPagedSynchronization(database, directory, profile, password);
            if (mysql) SandboxProvidersTest.verifyMysqlFixtureAbruptExit(database, directory,
                    Files.createDirectory(directory.resolve("commit-recovery")), password);
        } finally {
            Arrays.fill(password, '\0');
        }
        System.out.println(type + " synchronization: OK (selection, composite keys, drift, conflict rollback, cancellation)");
        System.out.println(type + " jobs: OK (three backups, retention, checksum, restore to a different schema, changed dump rejected)");
        System.out.println(type + " scheduled sync: OK (approval, lock retry, no-op, schema and recipe drift, interrupted process and recovery guard)");
    }

    private static void verifyReviewedScope(JdbcSession database, String profile) throws Exception {
        execute(database, "CREATE TABLE adisdb_sync.scope_source (id INT PRIMARY KEY, value INT) ENGINE=InnoDB",
                "CREATE TABLE adisdb_sync.scope_parent (id INT PRIMARY KEY) ENGINE=InnoDB",
                "CREATE TABLE adisdb_sync.scope_target (id INT PRIMARY KEY, value INT,"
                        + " FOREIGN KEY (id) REFERENCES adisdb_sync.scope_parent(id)) ENGINE=InnoDB",
                "INSERT INTO adisdb_sync.scope_source VALUES (1,11),(2,22)",
                "INSERT INTO adisdb_sync.scope_parent VALUES (1)");
        var recipe = new DataComparison.Recipe(
                new DataComparison.Source(profile, "adisdb_sync", "", "scope_source", ""),
                new DataComparison.Source(profile, "adisdb_sync", "", "scope_target", ""),
                List.of(new DataComparison.Column("id", "id", true),
                        new DataComparison.Column("value", "value", false)), 20, false);

        var targetReview = review(database, recipe);
        execute(database, "ALTER TABLE adisdb_sync.scope_target ADD COLUMN added INT NOT NULL DEFAULT 7");
        rejects(() -> apply(database, targetReview, List.of(0), new SqlTransferControl()));
        require(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target").equals("0"),
                "An approved insert used a changed destination definition");

        var sourceReview = review(database, recipe);
        execute(database, "ALTER TABLE adisdb_sync.scope_source ADD COLUMN source_note INT");
        rejects(() -> apply(database, sourceReview, List.of(0), new SqlTransferControl()));
        require(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target").equals("0"),
                "An approved insert used a changed source definition");

        if (database.profile().type() == DatabaseType.MARIADB) {
            String account = scalar(database, "SELECT CONCAT(QUOTE(SUBSTRING_INDEX(CURRENT_USER(),'@',1)),"
                    + "'@', QUOTE(SUBSTRING_INDEX(CURRENT_USER(),'@',-1)))");
            execute(database, "CREATE ROLE adisdb_sync_review_role", "GRANT adisdb_sync_review_role TO " + account);
        }
        var roleReview = review(database, recipe);
        try (var reader = database.openAuxiliary(true); var writer = database.openAuxiliary(false)) {
            execute(writer, "SET ROLE adisdb_sync_review_role");
            rejects(() -> MysqlRowSynchronization.apply(roleReview, List.of(0), reader, writer,
                    new SqlTransferControl()));
        }
        require(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target").equals("0"),
                "A new active role reused an earlier approval");

        var integrityReview = review(database, recipe);
        try (var reader = database.openAuxiliary(true); var writer = database.openAuxiliary(false)) {
            execute(writer, "SET SESSION FOREIGN_KEY_CHECKS=0");
            rejects(() -> MysqlRowSynchronization.apply(integrityReview, List.of(1), reader, writer,
                    new SqlTransferControl()));
        }
        require(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target").equals("0"),
                "Synchronization wrote an orphan with foreign-key checks disabled");

        var fresh = review(database, recipe);
        require(apply(database, fresh, List.of(0), new SqlTransferControl()).inserted() == 1
                && scalar(database, "SELECT value FROM adisdb_sync.scope_target WHERE id=1").equals("11")
                && scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target t"
                        + " JOIN adisdb_sync.scope_parent p ON p.id=t.id").equals("1")
                && scalar(database, "SELECT COUNT(*) FROM adisdb_sync.scope_target WHERE id=2").equals("0"),
                "A new review did not insert exactly the selected valid row");
        System.out.println("Reviewed table definitions, active role and foreign-key checks: OK");
    }

    private static void verifyPagedSynchronization(JdbcSession database, Path directory,
                                                   ConnectionProfile profile, char[] password) throws Exception {
        String digits = "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4"
                + " UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
        String numbers = "(SELECT a.d+10*b.d+100*c.d+1000*d.d+10000*e.d+1 AS n FROM " + digits
                + " a CROSS JOIN " + digits + " b CROSS JOIN " + digits + " c CROSS JOIN " + digits
                + " d CROSS JOIN " + digits + " e) AS seq";
        execute(database, "CREATE TABLE adisdb_sync.bulk_left (tenant SMALLINT, id INT, label VARCHAR(40),"
                        + " PRIMARY KEY(tenant,id)) ENGINE=InnoDB",
                "CREATE TABLE adisdb_sync.bulk_right (company SMALLINT, code BIGINT, title VARCHAR(40),"
                        + " PRIMARY KEY(company,code)) ENGINE=InnoDB",
                "INSERT INTO adisdb_sync.bulk_left SELECT 1,n,CONCAT('row-',n) FROM " + numbers + " WHERE n<=20573",
                "INSERT INTO adisdb_sync.bulk_right SELECT * FROM adisdb_sync.bulk_left WHERE id NOT BETWEEN 20002 AND 20261",
                "UPDATE adisdb_sync.bulk_right SET title='conflict' WHERE code=20001",
                "INSERT INTO adisdb_sync.bulk_right VALUES(0,1,'early reverse'),(2,1,'late reverse')");
        var left = new DataComparison.Source(profile.id(), "adisdb_sync", "", "bulk_left", "");
        var right = new DataComparison.Source(profile.id(), "adisdb_sync", "", "bulk_right", "");
        var mapping = List.of(new DataComparison.Column("tenant","company",true),
                new DataComparison.Column("id","code",true), new DataComparison.Column("label","title",false));
        Path file = directory.resolve("paged.properties");
        Path recipeFile = directory.resolve("paged.json");
        try (var tasks = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false)) {
            new DataComparison.Recipe(left, right, mapping, 128, false, DataComparison.SynchronizationMode.PAGED_ONE_WAY)
                    .save(recipeFile);
            var initial = pageTask("paged", profile, recipeFile, directory);
            tasks.putSynchronization(initial, tasks.reviewSynchronization(initial, password, password));
            var run = tasks.runWithResult(initial.id()).get(60, TimeUnit.SECONDS);
            require(run.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state(initial.id()).status());
            var report = readReport(run);
            require(report.get("scanned").toString().equals("20573") && report.get("inserted").toString().equals("260")
                    && report.get("updated").toString().equals("1") && report.get("reverseInserted").toString().equals("0"),
                    "Paging missed rows beyond the previous limit: " + report);
            require("row-20001".equals(scalar(database, "SELECT title FROM adisdb_sync.bulk_right WHERE company=1 AND code=20001")),
                    "Source did not win the conflict");
            require("0".equals(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.bulk_left WHERE tenant<>1")),
                    "One-way sync wrote to the source");

            new DataComparison.Recipe(left, right, mapping, 500, false, DataComparison.SynchronizationMode.PAGED_BOTH_WAYS)
                    .save(recipeFile);
            var both = pageTask("paged", profile, recipeFile, directory);
            tasks.putSynchronization(both, tasks.reviewSynchronization(both, password, password));
            execute(database, "UPDATE adisdb_sync.bulk_right SET title='conflict twice' WHERE company=1 AND code=20001");
            var joined = tasks.runWithResult(both.id()).get(60, TimeUnit.SECONDS);
            require(joined.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state(both.id()).status());
            require(readReport(joined).get("reverseInserted").toString().equals("2")
                    && "row-20001".equals(scalar(database, "SELECT label FROM adisdb_sync.bulk_left WHERE tenant=1 AND id=20001"))
                    && "2".equals(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.bulk_left WHERE tenant<>1")),
                    "Bidirectional rules did not preserve the authoritative origin and add both exclusive rows");
            var repeated = tasks.runWithResult(both.id()).get(60, TimeUnit.SECONDS);
            require(repeated.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && readReport(repeated).get("updated").toString().equals("0")
                    && readReport(repeated).get("reverseInserted").toString().equals("0"), "Bidirectional rerun was not idempotent");
        }

        execute(database, "CREATE TABLE adisdb_sync.abort_left (id INT PRIMARY KEY, label VARCHAR(40)) ENGINE=InnoDB",
                "CREATE TABLE adisdb_sync.abort_right (id INT PRIMARY KEY, label VARCHAR(40) UNIQUE) ENGINE=InnoDB",
                "INSERT INTO adisdb_sync.abort_left SELECT n,CONCAT('value-',n) FROM " + numbers + " WHERE n<=270",
                "INSERT INTO adisdb_sync.abort_right VALUES(1000,'value-269')");
        new DataComparison.Recipe(new DataComparison.Source(profile.id(), "adisdb_sync", "", "abort_left", ""),
                new DataComparison.Source(profile.id(), "adisdb_sync", "", "abort_right", ""),
                List.of(new DataComparison.Column("id","id",true),new DataComparison.Column("label","label",false)), 128, false,
                DataComparison.SynchronizationMode.PAGED_ONE_WAY).save(recipeFile);
        var failure = pageTask("partial-paged", profile, recipeFile, directory);
        try (var tasks = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false)) {
            tasks.putSynchronization(failure, tasks.reviewSynchronization(failure, password, password));
            require(tasks.runWithResult(failure.id()).get(60, TimeUnit.SECONDS).outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED
                    && "256".equals(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.abort_right WHERE id<1000")),
                    "A later page failure did not preserve only the committed pages");
            require(tasks.runWithResult(failure.id()).get(10, TimeUnit.SECONDS).outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED,
                    "Partial synchronization replayed without review");
            execute(database, "UPDATE adisdb_sync.abort_right SET label='resolved' WHERE id=1000");
            tasks.putSynchronization(failure, tasks.reviewSynchronization(failure, password, password));
            var finished = tasks.runWithResult(failure.id()).get(60, TimeUnit.SECONDS);
            require(finished.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED
                    && readReport(finished).get("inserted").toString().equals("14")
                    && "271".equals(scalar(database, "SELECT COUNT(*) FROM adisdb_sync.abort_right")),
                    "Reviewed replay did not converge after the failed page");
        }
        System.out.println("Paged synchronization: OK (20,573 source rows, composite keys, source wins, reverse inserts, partial commit, reapproval)");
    }

    private static ScheduledTasks.Task pageTask(String id, ConnectionProfile profile, Path recipe, Path directory) throws Exception {
        return new ScheduledTasks.Task(id, id, profile.id(), "adisdb_sync", ScheduledTasks.Kind.SYNCHRONIZATION,
                recipe.toString(), SqlFiles.diskHash(recipe), directory.resolve("sync-jobs").toString(), 10, Instant.now(), true, 0);
    }

    private static String scalar(JdbcSession session, String sql) throws SQLException {
        return StoredObjectService.scalar(session.connection(), sql);
    }

    private static void verifySynchronizationJobs(JdbcSession database, Path directory, ConnectionProfile profile,
                                                  char[] password) throws Exception {
        execute(database, "DELETE FROM adisdb_sync.source_records WHERE id=4", "DROP INDEX description ON adisdb_sync.target_records");
        Path recipeFile = directory.resolve("synchronize.json");
        var recipe = recipe(profile.id(), 20);
        recipe.save(recipeFile);
        Path file = directory.resolve("sync-tasks.properties");
        var task = new ScheduledTasks.Task("sync", "sync rows", profile.id(), "adisdb_sync",
                ScheduledTasks.Kind.SYNCHRONIZATION, recipeFile.toString(), SqlFiles.diskHash(recipeFile),
                directory.resolve("sync-jobs").toString(), 10, Instant.now(), true, 0);
        try (var tasks = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false)) {
            try {
                tasks.put(task);
                throw new AssertionError("Scheduled write was accepted without approval");
            } catch (IllegalArgumentException expected) { /* approvals are mandatory */ }
            tasks.putSynchronization(task, tasks.reviewSynchronization(task, password, password));
        }
        try (var tasks = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false);
             var locker = database.openAuxiliary(false)) {
            locker.setAutoCommit(false);
            try (var statement = locker.connection().createStatement();
                 var row = statement.executeQuery("SELECT code FROM adisdb_sync.target_records WHERE tenant=1 AND code=2 FOR UPDATE")) {
                require(row.next(), "Missing row to lock");
            }
            long before = lockWaitTime(database);
            var run = tasks.runWithResult(task.id());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
            try {
                while (!run.isDone() && System.nanoTime() < deadline && lockWaitTime(database) == before)
                    Thread.sleep(100);
                require(lockWaitTime(database) > before, "The server did not report the fixture lock timeout");
            } finally {
                locker.rollback();
            }
            var result = run.get(50, TimeUnit.SECONDS);
            require(result.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state(task.id()).status());
            var attempts = (Number) readReport(result).get("attempts");
            require(attempts.intValue() >= 2, "Lock timeout did not retry: " + attempts);
            require(value(database, 2).equals("changed after review:") && value(database, 9).equals("only target:"),
                    "Scheduled sync did not apply the reviewed direction");
            require(tasks.list().get(0).enabled() && !tasks.requiresReview(task.id()), "A verified run did not rearm");
            var repeated = tasks.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            require(repeated.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED
                    && readReport(repeated).get("updated").toString().equals("0"), "Repetition wrote unchanged data");
            execute(database, "ALTER TABLE adisdb_sync.target_records ADD COLUMN later int",
                    "UPDATE adisdb_sync.source_records SET title='schema drift' WHERE id=2");
            var drift = tasks.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            require(drift.outcome() == ScheduledTasks.RunOutcome.FAILED && value(database, 2).equals("changed after review:"),
                    "Table definition drift was allowed to write");
            tasks.putSynchronization(task, tasks.reviewSynchronization(task, password, password));
            recipe(profile.id(), 19).save(recipeFile);
            var modified = tasks.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            require(modified.outcome() == ScheduledTasks.RunOutcome.FAILED && value(database, 2).equals("changed after review:"),
                    "An edited recipe was allowed to write");
        }
    }

    private static long lockWaitTime(JdbcSession database) throws SQLException {
        try (var statement = database.connection().createStatement();
             var row = statement.executeQuery("SHOW GLOBAL STATUS LIKE 'Innodb_row_lock_time'")) {
            if (!row.next()) throw new SQLException("The fixture did not expose InnoDB lock counters");
            return row.getLong(2);
        }
    }

    private static java.util.Map<?, ?> readReport(ScheduledTasks.RunResult result) throws Exception {
        return com.nexodb.util.Json.object(Files.readString(Path.of(result.artifact())));
    }

    private static void verifyInterruptedSynchronization(JdbcSession database, Path directory, ConnectionProfile profile,
                                                          char[] password, String[] args) throws Exception {
        execute(database, "UPDATE adisdb_sync.source_records SET title='interrupted change' WHERE id=2",
                "CREATE TRIGGER adisdb_sync.pause_sync BEFORE UPDATE ON adisdb_sync.target_records FOR EACH ROW "
                        + "SET @adisdb_test_pause = GET_LOCK('adisdb-sync-crash-fixture', 30)");
        String original = value(database, 2);
        Path recipeFile = directory.resolve("interrupted.json");
        recipe(profile.id(), 20).save(recipeFile);
        Path file = directory.resolve("interrupted-tasks.properties");
        var task = new ScheduledTasks.Task("interrupted", "Interrupted sync", profile.id(), "adisdb_sync",
                ScheduledTasks.Kind.SYNCHRONIZATION, recipeFile.toString(), SqlFiles.diskHash(recipeFile),
                directory.resolve("sync-jobs").toString(), 10, Instant.now(), true, 0);
        try (var tasks = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false)) {
            tasks.putSynchronization(task, tasks.reviewSynchronization(task, password, password));
        }
        require("1".equals(StoredObjectService.scalar(database.connection(), "SELECT GET_LOCK('adisdb-sync-crash-fixture', 0)")),
                "Could not hold the fixture lock");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-Dnexodb.disableDraftPersistence=true",
                "-cp", System.getProperty("java.class.path"),
                NativeMysqlRowSynchronizationTest.class.getName(), args[0], args[1], args[2], args[3], "--interrupted-child")
                .redirectErrorStream(true).redirectOutput(directory.resolve("sync-child.log").toFile()).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
            String waiting = "SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                    + "WHERE LOWER(STATE) = 'user lock' AND ID <> CONNECTION_ID()";
            while (child.isAlive() && System.nanoTime() < deadline
                    && "0".equals(StoredObjectService.scalar(database.connection(), waiting))) Thread.sleep(100);
            if (!child.isAlive() || "0".equals(StoredObjectService.scalar(database.connection(), waiting))
                    || !Boolean.parseBoolean(AtomicProperties.read(file).getProperty("0.reviewRequired"))) {
                throw new AssertionError("The child did not start a guarded write: "
                        + Files.readString(directory.resolve("sync-child.log")));
            }
        } finally {
            child.destroyForcibly();
            require(child.waitFor(10, TimeUnit.SECONDS), "The temporary task runner did not stop");
            StoredObjectService.scalar(database.connection(), "SELECT RELEASE_LOCK('adisdb-sync-crash-fixture')");
        }
        try (var reopened = new ScheduledTasks(file, id -> profile, id -> password.clone(), ignored -> {}, false)) {
            require(reopened.requiresReview(task.id()) && reopened.runDue() == 0
                    && reopened.runWithResult(task.id()).get(10, TimeUnit.SECONDS).outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED,
                    "An interrupted write was eligible to replay");
            require(value(database, 2).equals(original), "An interrupted transaction committed without confirmation");
        }
        execute(database, "DROP TRIGGER adisdb_sync.pause_sync");
    }

    private static void verifyReviewedDeletion(JdbcSession database, DataComparison.Recipe recipe) throws Exception {
        execute(database, "INSERT INTO adisdb_sync.target_records(tenant,code,description) VALUES (1,92,'remove'),(1,91,'retain')");
        var incompleteImage = review(database, recipe, true);
        require(incompleteImage == null || incompleteImage.changes().stream()
                        .noneMatch(change -> change.operation() == MysqlRowSynchronization.Operation.DELETE),
                "An unmapped column allowed a deletion");
        execute(database, "ALTER TABLE adisdb_sync.target_records DROP COLUMN later");
        var plan = review(database, recipe, true);
        int remove = index(plan, "92");
        require(plan.changes().get(remove).operation() == MysqlRowSynchronization.Operation.DELETE, "Missing reviewed deletion");
        execute(database, "UPDATE adisdb_sync.target_records SET description='edited before deletion' WHERE code=92");
        rejects(() -> apply(database, plan, List.of(remove), new SqlTransferControl()));
        var refreshed = review(database, recipe, true);
        var result = apply(database, refreshed, List.of(index(refreshed, "92")), new SqlTransferControl());
        require(result.deleted() == 1 && value(database, 92).isEmpty() && value(database, 91).equals("retain:"),
                "The selected deletion touched the wrong rows");
    }

    private static void verifySchemaIndexes(JdbcSession database) throws Exception {
        execute(database, "CREATE TABLE adisdb_sync.index_left (id INT PRIMARY KEY, code VARCHAR(40), priority INT,"
                        + " KEY idx_order(priority,code), KEY idx_prefix(code(12))) ENGINE=InnoDB",
                "CREATE TABLE adisdb_sync.index_right (id INT PRIMARY KEY, code VARCHAR(40), priority INT,"
                        + " KEY idx_order(code,priority), KEY idx_extra(priority)) ENGINE=InnoDB",
                "INSERT INTO adisdb_sync.index_right VALUES (1,'kept',3)");
        List<MysqlIndexComparison.Difference> changes = MysqlIndexComparison.compare(
                database, "adisdb_sync", "index_left", database, "adisdb_sync", "index_right");
        require(changes.size() == 3, "Index changes not reported");
        var scripts = changes.stream().filter(change -> !change.sql().isBlank()).map(MysqlIndexComparison.Difference::sql).toList();
        require(scripts.size() == 2 && scripts.stream().anyMatch(sql -> sql.contains("DROP INDEX `idx_order`, ADD")),
                "Missing index simulation or non-atomic replacement");
        execute(database, scripts.toArray(String[]::new));
        var remaining = MysqlIndexComparison.compare(database, "adisdb_sync", "index_left", database, "adisdb_sync", "index_right");
        require(remaining.size() == 1 && remaining.get(0).name().equals("idx_extra") && remaining.get(0).sql().isBlank(),
                "Index comparison did not converge or dropped an extra index");
        try (var statement = database.connection().createStatement();
             var row = statement.executeQuery("SELECT code FROM adisdb_sync.index_right WHERE id=1")) {
            require(row.next() && row.getString(1).equals("kept"), "Index synchronization changed data");
        }
    }

    private static void verifyRoutineDefinitions(JdbcSession database) throws Exception {
        execute(database, "CREATE PROCEDURE adisdb_sync.probe() SQL SECURITY INVOKER SELECT 11",
                "CREATE PROCEDURE adisdb_sync_restore.probe() SQL SECURITY INVOKER SELECT 22",
                "CREATE PROCEDURE adisdb_sync.new_probe() SQL SECURITY INVOKER SELECT 33",
                "CREATE PROCEDURE adisdb_sync.definer_probe() SQL SECURITY DEFINER SELECT 44");
        try (var source = database.openAuxiliary(true); var target = database.openAuxiliary(true)) {
            var changes = RoutineTransfer.compareMysql(source, "adisdb_sync", target, "adisdb_sync_restore");
            require(!changes.partial(), "Routine comparison unexpectedly partial");
            var probe = changes.differences().stream().filter(change -> change.name().equals("probe")).findFirst().orElseThrow();
            require(probe.sourceSql().toUpperCase(java.util.Locale.ROOT).contains("SELECT 11")
                            && probe.targetSql().toUpperCase(java.util.Locale.ROOT).contains("SELECT 22") && probe.draft().isEmpty(),
                    "Native routine body differences were not reported: " + probe.detail());
            var missing = changes.differences().stream().filter(change -> change.name().equals("new_probe")).findFirst().orElseThrow();
            var definer = changes.differences().stream().filter(change -> change.name().equals("definer_probe")).findFirst().orElseThrow();
            require(!missing.draft().isBlank() && definer.draft().isBlank(), "Only the invoker routine should be drafted");
            try (var script = new SqlScriptReader(new java.io.StringReader(missing.draft()), database.profile().type())) {
                var statement = script.next();
                require(statement != null && script.next() == null, "Draft did not preserve its routine delimiter");
                execute(database, statement.sql());
            }
            try (var query = database.connection().createStatement();
                 var result = query.executeQuery("CALL adisdb_sync_restore.new_probe()")) {
                require(result.next() && result.getInt(1) == 33, "Draft created the routine with different semantics");
            }
        }
    }

    private static void verifyProgrammableObjects(JdbcSession database) throws Exception {
        execute(database,
                "CREATE TABLE adisdb_sync.object_table (id INT PRIMARY KEY)",
                "CREATE TABLE adisdb_sync_restore.object_table (id INT PRIMARY KEY)",
                "CREATE SQL SECURITY INVOKER VIEW adisdb_sync.matching_view AS SELECT 7 AS n",
                "CREATE SQL SECURITY INVOKER VIEW adisdb_sync_restore.matching_view AS SELECT 7 AS n",
                "CREATE SQL SECURITY INVOKER VIEW adisdb_sync.changed_view AS SELECT 11 AS n",
                "CREATE SQL SECURITY INVOKER VIEW adisdb_sync_restore.changed_view AS SELECT 22 AS n",
                "CREATE TRIGGER adisdb_sync.first BEFORE INSERT ON adisdb_sync.object_table FOR EACH ROW SET @probe=1",
                "CREATE TRIGGER adisdb_sync.second BEFORE INSERT ON adisdb_sync.object_table FOR EACH ROW SET @probe=2",
                "CREATE TRIGGER adisdb_sync_restore.second BEFORE INSERT ON adisdb_sync_restore.object_table FOR EACH ROW SET @probe=2",
                "CREATE TRIGGER adisdb_sync_restore.first BEFORE INSERT ON adisdb_sync_restore.object_table FOR EACH ROW SET @probe=1",
                "CREATE EVENT adisdb_sync.compare_event ON SCHEDULE EVERY 1 DAY DISABLE DO SET @probe=31",
                "CREATE EVENT adisdb_sync_restore.compare_event ON SCHEDULE EVERY 1 DAY DISABLE DO SET @probe=32");
        RoutineTransfer.Comparison comparison;
        try (var source = database.openAuxiliary(true); var target = database.openAuxiliary(true)) {
            comparison = RoutineTransfer.compareMysqlObjects(source, "adisdb_sync", target, "adisdb_sync_restore");
        }
        require(!comparison.partial(), "Object definitions were unreadable: " + comparison.differences());
        require(comparison.differences().stream().noneMatch(diff -> diff.name().equals("matching_view")),
                "An identical view was reported as modified");
        var view = difference(comparison, "changed_view");
        require(view.kind() == SchemaItem.Kind.VIEW && view.sourceSql().contains("11") && view.targetSql().contains("22"),
                "View definitions were not compared");
        var trigger = difference(comparison, "first");
        require(trigger.kind() == SchemaItem.Kind.TRIGGER && trigger.sourceSql().contains("ACTION_ORDER=1")
                && trigger.targetSql().contains("ACTION_ORDER=2"), "Trigger order was not compared");
        var event = difference(comparison, "compare_event");
        require(event.kind() == SchemaItem.Kind.EVENT && event.sourceSql().contains("31") && event.targetSql().contains("32")
                && event.draft().isEmpty(), "Scheduled event definition or read-only review is missing");
        var replacement = difference(comparison, "probe").replacement();
        require(replacement != null && replacement.sql().contains("SELECT 11")
                && replacement.item().catalog().equals("adisdb_sync_restore"), "Unsafe or missing reviewed replacement");
        try (var writer = database.openAuxiliary(false)) {
            JdbcDatabaseContext.selectTaskTarget(writer, "adisdb_sync_restore");
            var stale = StoredObjectWriteReview.save(writer, replacement.item(), replacement.sql(), replacement.original());
            execute(database, "ALTER PROCEDURE adisdb_sync_restore.probe COMMENT 'edited after comparison'");
            rejects(() -> stale.execute(writer, stale.target()));
            require("22".equals(scalar(writer, "CALL adisdb_sync_restore.probe()")), "A stale draft replaced the routine");
            var current = StoredObjectService.read(writer, replacement.item());
            var approved = StoredObjectWriteReview.save(writer, replacement.item(), replacement.sql(), current);
            approved.execute(writer, approved.target());
            require("11".equals(scalar(writer, "CALL adisdb_sync_restore.probe()")), "Reviewed routine body was not applied");
            require("11".equals(scalar(writer, "CALL adisdb_sync.probe()")), "Replacing the destination affected the source");
        }
        System.out.println("Schema objects: OK (view definition, trigger execution order, disabled event, stale guard, reviewed routine replacement)");
    }

    private static RoutineTransfer.Difference difference(RoutineTransfer.Comparison comparison, String name) {
        return comparison.differences().stream().filter(item -> name.equals(item.name())).findFirst().orElseThrow();
    }

    private static void verifyBackupJobs(JdbcSession database, Path directory, ConnectionProfile profile, char[] password)
            throws Exception {
        execute(database, "CREATE DATABASE adisdb_sync_restore DEFAULT CHARACTER SET utf8mb4");
        Path output = directory.resolve("jobs");
        var backup = new ScheduledTasks.Task("backup", "maria-backup", profile.id(), "adisdb_sync",
                ScheduledTasks.Kind.BACKUP, "", "", output.toString(), 10, Instant.now(), true, 2);
        try (var tasks = new ScheduledTasks(directory.resolve("tasks.properties"),
                id -> id.equals(profile.id()) ? profile : null, id -> password.clone(), ignored -> {}, false)) {
            tasks.put(backup);
            Path artifact = null;
            for (int i = 0; i < 3; i++) {
                var run = tasks.runWithResult(backup.id()).get(30, TimeUnit.SECONDS);
                require(run.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state(backup.id()).status());
                artifact = Path.of(run.artifact());
                require(BackupCatalog.verify(artifact).valid(), "Backup failed integrity verification");
            }
            try (var files = Files.list(output)) {
                require(files.filter(file -> file.toString().endsWith(".sql")).count() == 2, "Backup retention failed");
            }
            require(tasks.list().get(0).next().isAfter(Instant.now()), "Recurring task did not advance");
            var restore = new ScheduledTasks.Task("restore", "maria-restore", profile.id(), "adisdb_sync_restore",
                    ScheduledTasks.Kind.SQL, artifact.toString(), SqlFiles.diskHash(artifact), output.toString(), 0,
                    Instant.now(), false);
            tasks.put(restore);
            var restored = tasks.runWithResult(restore.id()).get(30, TimeUnit.SECONDS);
            require(restored.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED, tasks.state(restore.id()).status());
            require(tableValue(database, "adisdb_sync_restore", 1).equals("mañana 🧪:007FFF"),
                    "Restore did not preserve the selected row");
            Files.writeString(artifact, "\nDELETE FROM `target_records`;\n", java.nio.file.StandardOpenOption.APPEND);
            var refused = tasks.runWithResult(restore.id()).get(30, TimeUnit.SECONDS);
            require(refused.outcome() != ScheduledTasks.RunOutcome.SUCCEEDED
                    && tableValue(database, "adisdb_sync_restore", 1).equals("mañana 🧪:007FFF"),
                    "A changed backup was allowed to write");
        }
    }

    private static DataComparison.Recipe recipe(String profile, int limit) {
        return new DataComparison.Recipe(
                new DataComparison.Source(profile, "adisdb_sync", "", "source_records", ""),
                new DataComparison.Source(profile, "adisdb_sync", "", "target_records", ""),
                List.of(new DataComparison.Column("tenant", "tenant", true), new DataComparison.Column("id", "code", true),
                        new DataComparison.Column("title", "description", false), new DataComparison.Column("payload", "payload", false)),
                limit, false);
    }

    private static MysqlRowSynchronization.Plan review(JdbcSession database, DataComparison.Recipe recipe) throws Exception {
        return review(database, recipe, false);
    }

    private static MysqlRowSynchronization.Plan review(JdbcSession database, DataComparison.Recipe recipe,
                                                      boolean deletions) throws Exception {
        try (var source = database.openAuxiliary(true); var target = database.openAuxiliary(true)) {
            return DataComparison.review(recipe, source, target, new SqlTransferControl(), deletions).synchronization();
        }
    }

    private static MysqlRowSynchronization.Result apply(JdbcSession database, MysqlRowSynchronization.Plan plan,
                                                         List<Integer> selected, SqlTransferControl control) throws Exception {
        try (var reader = database.openAuxiliary(true); var writer = database.openAuxiliary(false)) {
            return MysqlRowSynchronization.apply(plan, selected, reader, writer, control);
        }
    }

    private static int index(MysqlRowSynchronization.Plan plan, String key) {
        for (int i = 0; i < plan.changes().size(); i++) if (plan.changes().get(i).key().get(1).equals(key)) return i;
        throw new AssertionError("Missing row " + key);
    }

    private static String value(JdbcSession database, int id) throws SQLException {
        return tableValue(database, "adisdb_sync", id);
    }

    private static String tableValue(JdbcSession database, String schema, int id) throws SQLException {
        try (var statement = database.connection().prepareStatement(
                "SELECT CONCAT(description, ':', COALESCE(HEX(payload), '')) FROM "
                        + JdbcDatabaseContext.quote(schema, DatabaseType.MARIADB) + ".target_records WHERE code=?")) {
            statement.setInt(1, id);
            try (var row = statement.executeQuery()) { return row.next() ? row.getString(1) : ""; }
        }
    }

    private static void execute(JdbcSession database, String... sql) throws SQLException {
        try (var statement = database.connection().createStatement()) {
            for (String command : sql) statement.execute(command);
        }
    }

    @FunctionalInterface
    private interface Attempt { void run() throws Exception; }

    private static void rejects(Attempt operation) throws Exception {
        try {
            operation.run();
            throw new AssertionError("Expected synchronization to be rejected");
        } catch (SQLException expected) { /* verified by checking the rows after the rejection */ }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
