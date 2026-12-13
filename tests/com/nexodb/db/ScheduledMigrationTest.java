package com.nexodb.db;

import com.nexodb.db.RelatedMigrationRecipe.Mode;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class ScheduledMigrationTest {
    private static final long WAIT_SECONDS = Long.getLong("adisdb.test.schedulerWaitSeconds", 15L);
    private static final Duration RUN_WAIT = Duration.ofSeconds(WAIT_SECONDS);
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-scheduled-migration-");
        try {
            if (List.of(args).contains("--h2-grants")) {
                verifyH2Permissions(root);
                verifyH2FileIdentity(Files.createDirectory(root.resolve("identity")));
                return;
            }
            run(root);
            verifyCheckpointRecovery(Files.createDirectory(root.resolve("batch")));
            verifyH2Permissions(Files.createDirectory(root.resolve("grants")));
            verifyH2FileIdentity(Files.createDirectory(root.resolve("identity")));
            verifyExecutorFailure(root);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("ScheduledMigrationTest: OK (persisted runner, scheduled compare/create/resume, drift and checkpoint recovery after restart)");
    }

    private static void verifyH2FileIdentity(Path root) throws Exception {
        var source = profile(root, "origin");
        var approvedTarget = profile(Files.createDirectory(root.resolve("approved")), "same-name");
        var otherTarget = profile(Files.createDirectory(root.resolve("other")), "same-name");
        var recipe = new RelatedMigrationRecipe(source.id(), new Table(null, "PUBLIC", "INVOICE"), approvedTarget.id(),
                "PUBLIC", false, Mode.RESUME, List.of());
        char[] password = "fixture-only".toCharArray();
        try (var reader = JdbcSession.open(source, password.clone());
             var approved = JdbcSession.open(approvedTarget, password.clone());
             var other = JdbcSession.open(otherTarget, password.clone())) {
            for (JdbcSession session : List.of(reader, approved, other))
                execute(session, "CREATE TABLE INVOICE(ID INT PRIMARY KEY)");
            execute(reader, "INSERT INTO INVOICE VALUES(1)");
            String scope = ScheduledMigration.inspect(recipe, reader, approved).scope();
            var starts = new AtomicInteger();
            try {
                ScheduledMigration.run(recipe, reader, other, scope, root, new SqlTransferControl(),
                        path -> starts.incrementAndGet());
                throw new AssertionError("H2 reused an approval for a different file with the same name");
            } catch (ScheduledMigration.ReviewChanged denied) {
                require(starts.get() == 0 && scalar(other, "SELECT COUNT(*) FROM INVOICE") == 0, denied.getMessage());
            }
            var newScope = ScheduledMigration.inspect(recipe, reader, other).scope();
            var result = ScheduledMigration.run(recipe, reader, other, newScope, root, new SqlTransferControl(),
                    path -> starts.incrementAndGet());
            require(Long.valueOf(1).equals(result.report().get("inserted")) && starts.get() == 1, result.report().toString());
            require(scalar(approved, "SELECT COUNT(*) FROM INVOICE") == 0, "The approved original file changed");
            System.out.println("H2_TARGET_IDENTITY: two identically named files, stale approval refused, fresh approval wrote one row");
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    private static void verifyH2Permissions(Path root) throws Exception {
        var originAdmin = profile(root, "h2-origin");
        var targetAdmin = profile(root, "h2-target");
        var readerProfile = account(originAdmin, "COPY_READER");
        var writerProfile = account(targetAdmin, "COPY_WRITER");
        char[] adminPassword = "fixture-admin".toCharArray();
        char[] password = "fixture-limited".toCharArray();
        var seed = new Table(null, "PUBLIC", "INVOICE");
        var batch = new RelatedMigrationRecipe(readerProfile.id(), seed, writerProfile.id(), "PUBLIC",
                false, Mode.CHECKPOINTED, List.of());
        try {
            try (var origin = JdbcSession.open(originAdmin, adminPassword.clone());
                 var target = JdbcSession.open(targetAdmin, adminPassword.clone())) {
                System.out.println("H2_GRANTS_VERSION: " + origin.connection().getMetaData().getDatabaseProductVersion()
                        + " JDBC " + origin.connection().getMetaData().getDriverVersion());
                execute(origin, "CREATE USER COPY_READER PASSWORD 'fixture-limited'",
                        "CREATE TABLE CUSTOMER(ID INT PRIMARY KEY)",
                        "CREATE TABLE INVOICE(ID INT PRIMARY KEY, CUSTOMER_ID INT REFERENCES CUSTOMER(ID))",
                        "GRANT SELECT ON SCHEMA PUBLIC TO COPY_READER",
                        "INSERT INTO CUSTOMER VALUES (1), (2)", "INSERT INTO INVOICE VALUES (1, 1), (2, 2)");
                execute(target, "CREATE USER COPY_WRITER PASSWORD 'fixture-limited'",
                        "CREATE TABLE CUSTOMER(ID INT PRIMARY KEY)",
                        "CREATE TABLE INVOICE(ID INT PRIMARY KEY, CUSTOMER_ID INT REFERENCES CUSTOMER(ID))",
                        "CREATE ROLE COPY_ROLE", "CREATE ROLE NESTED_ROLE",
                        "GRANT NESTED_ROLE TO COPY_ROLE", "GRANT COPY_ROLE TO COPY_WRITER",
                        "GRANT SELECT ON SCHEMA PUBLIC TO COPY_WRITER",
                        "GRANT INSERT ON CUSTOMER TO COPY_WRITER",
                        "GRANT INSERT ON INVOICE TO NESTED_ROLE",
                        "CREATE SCHEMA \"Create Space\" AUTHORIZATION SA",
                        "CREATE SCHEMA \"Own Space\" AUTHORIZATION COPY_WRITER");
            }
            String scope;
            try (var reader = JdbcSession.open(readerProfile, password.clone());
                 var writer = JdbcSession.open(writerProfile, password.clone())) {
                ScheduledMigration.startSourceSnapshot(batch, reader);
                scope = ScheduledMigration.inspect(batch, reader, writer).scope();
            }
            try (var target = JdbcSession.open(targetAdmin, adminPassword.clone())) {
                execute(target, "REVOKE INSERT ON INVOICE FROM NESTED_ROLE");
            }
            var starts = new AtomicInteger();
            Path checkpoint = root.resolve("checkpoints");
            SQLException rejected;
            try (var reader = JdbcSession.open(readerProfile, password.clone());
                 var writer = JdbcSession.open(writerProfile, password.clone())) {
                var compare = new RelatedMigrationRecipe(readerProfile.id(), seed, writerProfile.id(), "PUBLIC",
                        false, Mode.COMPARE, List.of());
                String compareScope = ScheduledMigration.inspect(compare, reader, writer).scope();
                var comparison = ScheduledMigration.run(compare, reader, writer, compareScope, null,
                        new SqlTransferControl(), path -> { throw new AssertionError("Comparison initialized a write"); });
                require(Long.valueOf(4).equals(comparison.report().get("missing")), comparison.report().toString());
                try {
                    ScheduledMigration.run(batch, reader, writer, scope, checkpoint, new SqlTransferControl(),
                            path -> starts.incrementAndGet());
                    throw new AssertionError("H2 accepted revoked INSERT");
                } catch (SQLException stopped) { rejected = stopped; }
            }
            try (var target = JdbcSession.open(targetAdmin, adminPassword.clone())) {
                long parents = scalar(target, "SELECT COUNT(*) FROM CUSTOMER");
                long children = scalar(target, "SELECT COUNT(*) FROM INVOICE");
                System.out.println("H2_GRANTS_REVOKED: starts=" + starts.get() + " parents=" + parents
                        + " children=" + children + " state=" + rejected.getSQLState());
                require(starts.get() == 0 && parents == 0 && children == 0 && !Files.exists(checkpoint),
                        "H2 began a batch after the required grant was revoked");
                require(rejected instanceof ScheduledMigration.ReviewChanged && rejected.getMessage().contains("INSERT"),
                        rejected.getMessage());
                execute(target, "GRANT INSERT ON INVOICE TO NESTED_ROLE");
            }
            try (var reader = JdbcSession.open(readerProfile, password.clone());
                 var writer = JdbcSession.open(writerProfile, password.clone())) {
                var result = ScheduledMigration.run(batch, reader, writer, scope, checkpoint, new SqlTransferControl(), path -> {});
                require(Long.valueOf(4).equals(result.report().get("inserted")), result.report().toString());
                require(scalar(writer, "SELECT COUNT(*) FROM INVOICE i JOIN CUSTOMER c ON i.CUSTOMER_ID=c.ID") == 2,
                        "H2 lost a foreign key target");
            }
            try (var reader = JdbcSession.open(readerProfile, password.clone());
                 var writer = JdbcSession.open(writerProfile, password.clone())) {
                var replay = ScheduledMigration.run(batch, reader, writer, scope, checkpoint, new SqlTransferControl(), path -> {});
                require(Long.valueOf(0).equals(replay.report().get("inserted")), replay.report().toString());
                System.out.println("H2_GRANTS_RECOVERED: nested role, four rows, two relations, zero duplicate inserts");
            }
            verifyH2Create(root, readerProfile, writerProfile, targetAdmin, seed, password, adminPassword);
            if (Boolean.getBoolean("adisdb.test.h2Tcp")) verifyH2Tcp(root, readerProfile, writerProfile, targetAdmin,
                    seed, password, adminPassword);
        } finally {
            java.util.Arrays.fill(adminPassword, '\0');
            java.util.Arrays.fill(password, '\0');
        }
    }

    private static void verifyH2Create(Path root, ConnectionProfile readerProfile, ConnectionProfile writerProfile,
                                       ConnectionProfile adminProfile, Table seed, char[] password, char[] adminPassword)
            throws Exception {
        var create = new RelatedMigrationRecipe(readerProfile.id(), seed, writerProfile.id(), "Create Space",
                false, Mode.CREATE, List.of());
        String scope;
        try (var admin = JdbcSession.open(adminProfile, adminPassword.clone())) {
            execute(admin, "GRANT ALTER ANY SCHEMA TO COPY_WRITER");
        }
        try (var reader = JdbcSession.open(readerProfile, password.clone());
             var writer = JdbcSession.open(writerProfile, password.clone())) {
            scope = ScheduledMigration.inspect(create, reader, writer).scope();
        }
        try (var admin = JdbcSession.open(adminProfile, adminPassword.clone())) {
            execute(admin, "REVOKE ALTER ANY SCHEMA FROM COPY_WRITER");
        }
        try (var reader = JdbcSession.open(readerProfile, password.clone());
             var writer = JdbcSession.open(writerProfile, password.clone())) {
            var started = new AtomicInteger();
            try {
                ScheduledMigration.run(create, reader, writer, scope, root, new SqlTransferControl(),
                        path -> started.incrementAndGet());
                throw new AssertionError("H2 accepted revoked schema privilege");
            } catch (ScheduledMigration.ReviewChanged denied) {
                require(denied.getMessage().contains("CREATE TABLE") && started.get() == 0, denied.getMessage());
            }
            require(scalar(writer, """
                    SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='Create Space'
                    """) == 0, "H2 created a table after the effective schema permission changed");
            var own = new RelatedMigrationRecipe(readerProfile.id(), seed, writerProfile.id(), "Own Space",
                    false, Mode.CREATE, List.of());
            var result = ScheduledMigration.run(own, reader, writer, ScheduledMigration.inspect(own, reader, writer).scope(),
                    root, new SqlTransferControl(), path -> {});
            require(Long.valueOf(4).equals(result.report().get("inserted")), result.report().toString());
            require(scalar(writer, """
                    SELECT COUNT(*) FROM "Own Space".INVOICE i JOIN "Own Space".CUSTOMER c ON i.CUSTOMER_ID=c.ID
                    """) == 2, "H2 lost the foreign key when creating in the account's schema");
            System.out.println("H2_GRANTS_CREATE: revoked schema permission blocked, owner created two related tables");
        }
    }

    private static void verifyH2Tcp(Path root, ConnectionProfile reader, ConnectionProfile writer,
                                    ConnectionProfile admin, Table seed, char[] password, char[] adminPassword)
            throws Exception {
        var driverUrl = Path.of(admin.driverJar()).toUri().toURL();
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{driverUrl})) {
            var type = loader.loadClass("org.h2.tools.Server");
            var args = new String[]{"-tcpPort", "0", "-ifExists", "-baseDir", root.toString()};
            Object server = type.getMethod("createTcpServer", String[].class).invoke(null, (Object) args);
            try {
                type.getMethod("start").invoke(server);
                int port = (Integer) type.getMethod("getPort").invoke(server);
                String url = "jdbc:h2:tcp://127.0.0.1:" + port + "/h2-target";
                var remoteAdmin = h2TcpProfile(admin, url, port);
                var remoteWriter = h2TcpProfile(writer, url, port);
                var recipe = new RelatedMigrationRecipe(reader.id(), seed, remoteWriter.id(), "PUBLIC",
                        false, Mode.RESUME, List.of());
                try (var control = JdbcSession.open(remoteAdmin, adminPassword.clone());
                     var source = JdbcSession.open(reader, password.clone());
                     var destination = JdbcSession.open(remoteWriter, password.clone())) {
                    try {
                        ScheduledMigration.inspect(recipe, source, destination);
                        throw new AssertionError("TCP accepted an INSERT grant without proof of role membership");
                    } catch (ScheduledMigrationAccess.Denied denied) {
                        require(denied.getMessage().contains("INSERT"), denied.getMessage());
                    }
                    execute(control, "GRANT INSERT ON INVOICE TO COPY_WRITER");
                    String approved = ScheduledMigration.inspect(recipe, source, destination).scope();
                    var result = ScheduledMigration.run(recipe, source, destination, approved, root, new SqlTransferControl(), path -> {});
                    require(Long.valueOf(0).equals(result.report().get("inserted")), result.report().toString());
                    H2MigrationAccess.requireCreate(destination, "Own Space");
                    execute(control, "REVOKE SELECT ON SCHEMA PUBLIC FROM COPY_WRITER");
                    try {
                        ScheduledMigration.inspect(recipe, source, destination);
                        throw new AssertionError("TCP accepted revoked SELECT");
                    } catch (ScheduledMigrationAccess.Denied denied) {
                        require(denied.getMessage().contains("SELECT"), denied.getMessage());
                    }
                    System.out.println("H2_GRANTS_TCP: direct grants and ownership accepted, hidden role and revoked SELECT refused");
                }
            } finally {
                type.getMethod("stop").invoke(server);
            }
        }
    }

    private static ConnectionProfile h2TcpProfile(ConnectionProfile base, String url, int port) {
        return new ConnectionProfile(base.id() + "-tcp", base.name(), DatabaseType.H2, "127.0.0.1", port,
                base.database(), base.username(), url, base.driverClass(), base.driverJar(), false);
    }

    private static void execute(JdbcSession session, String... statements) throws SQLException {
        try (var sql = session.connection().createStatement()) {
            for (String statement : statements) sql.execute(statement);
        }
    }

    private static long scalar(JdbcSession session, String query) throws SQLException {
        try (var sql = session.connection().createStatement(); var rows = sql.executeQuery(query)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static ConnectionProfile account(ConnectionProfile base, String user) {
        return new ConnectionProfile(base.id() + "-" + user, base.name(), base.type(), base.host(), base.port(),
                base.database(), user, base.jdbcUrl(), base.driverClass(), base.driverJar(), false);
    }

    private static void verifyExecutorFailure(Path root) throws Exception {
        ConnectionProfile source = profile(root, "executor-failure");
        var task = new ScheduledTasks.Task("executor-failure", "Executor failure fixture", source.id(), "PUBLIC",
                ScheduledTasks.Kind.BACKUP, "", "", root.toString(), 0, Instant.now(), true);
        try (var scheduler = new ScheduledTasks(null, id -> source, id -> null, value -> {}, false)) {
            scheduler.put(task);
            var failure = new NoClassDefFoundError("synthetic scheduler dependency");
            scheduler.setLicenseCheck(() -> { throw failure; });
            try {
                scheduler.runWithResult(task.id()).get(WAIT_SECONDS, TimeUnit.SECONDS);
                throw new AssertionError("The worker failure was not reported");
            } catch (ExecutionException reported) {
                require(reported.getCause() == failure, "The scheduler lost the worker failure");
            }
            require(scheduler.awaitIdle(RUN_WAIT), "The failed task remained queued");
            scheduler.setLicenseCheck(() -> false);
            require(scheduler.runWithResult(task.id()).get(WAIT_SECONDS, TimeUnit.SECONDS).outcome()
                    == ScheduledTasks.RunOutcome.FAILED, "The scheduler stopped after the worker failure");
            System.out.println("Scheduled task failure delivered to the caller; subsequent request completed");
        }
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
                    require(notifying.await(WAIT_SECONDS, TimeUnit.SECONDS), "Scheduled CREATE did not report completion");
                    require(!first.awaitIdle(Duration.ofMillis(250)), "Scheduler reported idle while holding the store lock");
                } finally {
                    finishNotification.countDown();
                }
                require(first.awaitIdle(RUN_WAIT), "Scheduled CREATE did not finish");
                require(first.state("create").status().contains("2 filas"), first.state("create").status());
                require(!first.list().get(0).enabled(), "CREATE should complete once");
                require(stale.runNow("create") && stale.awaitIdle(RUN_WAIT), "Stale runner timeout");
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
                require(scheduler.runNow(compare.id()) && scheduler.awaitIdle(RUN_WAIT), "COMPARE timeout");
                require(scheduler.state(compare.id()).status().contains("2 filas faltantes"), scheduler.state(compare.id()).status());
                require(count(target, destinationSecret) == 1, "COMPARE wrote to destination");
                approve(scheduler, resume, secrets, sourceSecret, destinationSecret);
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(RUN_WAIT), "RESUME timeout");
                require(scheduler.state(resume.id()).status().contains("2 filas insertadas"), scheduler.state(resume.id()).status());
                require(count(target, destinationSecret) == 2, "RESUME did not restore the child row");
                String report = Files.readString(Path.of(scheduler.state(resume.id()).output()));
                require(report.contains("\"inserted\":1") && !report.contains("origin-only")
                        && !report.contains("destination-only"), report);
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(RUN_WAIT), "Retry timeout");
                require(scheduler.state(resume.id()).status().contains("0 filas insertadas"), scheduler.state(resume.id()).status());

                Files.writeString(compareFile, Files.readString(compareFile) + "\n");
                require(scheduler.runNow(compare.id()) && scheduler.awaitIdle(RUN_WAIT), "Changed file timeout");
                require(scheduler.state(compare.id()).status().contains("archivo de migración cambió"), scheduler.state(compare.id()).status());

                try (JdbcSession origin = JdbcSession.open(source, sourceSecret.clone());
                     var sql = origin.connection().createStatement()) {
                    sql.execute("ALTER TABLE INVOICE ADD COLUMN COMMENT_TEXT VARCHAR(30)");
                }
                require(scheduler.runNow(resume.id()) && scheduler.awaitIdle(RUN_WAIT), "Changed schema timeout");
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
                require(scheduler.runDue() == 1 && scheduler.awaitIdle(RUN_WAIT), "Batch task did not stop");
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
                require(scheduler.runDue() == 1 && scheduler.awaitIdle(RUN_WAIT), "Batch resume timed out");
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
