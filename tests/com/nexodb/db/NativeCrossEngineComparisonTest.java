package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.AuditLog;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class NativeCrossEngineComparisonTest {
    private static final String MYSQL_DB = "adisdb_sync";
    private static final String PG_DB = "adisdb_cross";
    private static final String PG_SCHEMA = "delivery";

    public static void main(String[] args) throws Exception {
        if (args[0].equals("scheduled-run")) {
            runInChild(args);
            return;
        }
        int mysqlPort = Integer.parseInt(args[0]);
        int pgPort = Integer.parseInt(System.getenv("ADISDB_QA_PG_PORT"));
        Path folder = Path.of(args[1]);
        Path pgFolder = Path.of(System.getenv("ADISDB_QA_PG_FOLDER"));
        require(mysqlPort > 1024 && mysqlPort != 3306 && mysqlPort != 3307 && pgPort > 1024 && pgPort != 5432
                && folder.getFileName().toString().startsWith("adisdb-maria-editor-")
                && pgFolder.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(pgFolder.resolve("data/PG_VERSION")), "Refusing a server outside disposable fixtures");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        System.clearProperty("nexodb.disableDraftPersistence"); // Audit only inside the verified temporary settings folder.
        var mysqlRoot = mysql(mysqlPort, args[2], "fixture", "adisdb_fixture", false);
        var reader = mysql(mysqlPort, args[2], "origin", "adisdb_backup_reader", true);
        var pgRoot = pg(pgPort, pgFolder, "postgres", "qa", "fixture-pg");
        var pgAdmin = pg(pgPort, pgFolder, PG_DB, "qa", "target-admin");
        var writer = pg(pgPort, pgFolder, PG_DB, "delivery_writer", "destination");
        String mysqlSecret = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        String pgSecret = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        String readSecret = System.getenv("ADISDB_NATIVE_BACKUP_READER_PASSWORD");
        String writeSecret = UUID.randomUUID().toString();
        try (var mysql = JdbcSession.open(mysqlRoot, mysqlSecret.toCharArray());
             var sql = mysql.connection().createStatement();
             var pg = JdbcSession.open(pgRoot, pgSecret.toCharArray()); var setup = pg.connection().createStatement()) {
            require(Files.isSameFile(folder.resolve("data"), Path.of(scalar(sql, "SELECT @@datadir")))
                    && Files.isSameFile(pgFolder.resolve("data"), Path.of(scalar(setup, "SHOW data_directory"))),
                    "Connected server does not belong to the fixture");
            setup.execute("CREATE ROLE delivery_writer LOGIN PASSWORD '" + writeSecret + "'");
            setup.execute("CREATE ROLE delivery_access NOLOGIN");
            setup.execute("GRANT delivery_access TO delivery_writer");
            setup.execute("CREATE DATABASE " + PG_DB);
            sql.execute("CREATE DATABASE " + MYSQL_DB + " CHARACTER SET utf8mb4");
            sql.execute("USE " + MYSQL_DB);
            sql.execute("CREATE TABLE parents(id INT PRIMARY KEY) ENGINE=InnoDB");
            sql.execute("CREATE TABLE children(id INT PRIMARY KEY, parent_id INT NOT NULL, payload VARCHAR(40),"
                    + " FOREIGN KEY(parent_id) REFERENCES parents(id)) ENGINE=InnoDB");
            sql.execute("INSERT INTO parents VALUES " + IntStream.rangeClosed(1, 301).mapToObj(i -> "(" + i + ")")
                    .collect(Collectors.joining(",")));
            sql.execute("INSERT INTO children SELECT id,id,IF(id=251,'blocked','área') FROM parents");
            sql.execute("CREATE TABLE choices(id INT PRIMARY KEY, label VARCHAR(40)) ENGINE=InnoDB");
            sql.execute("INSERT INTO choices VALUES (1,'nuevo ñ'), (2,'insertar'), (3,'sin seleccionar'), (4,'rechazar')");
            sql.execute("CREATE TABLE queued(id INT PRIMARY KEY, label VARCHAR(40)) ENGINE=InnoDB");
            sql.execute("INSERT INTO queued VALUES (1,'reintento')");
            try (var database = JdbcSession.open(pgAdmin, pgSecret.toCharArray()); var pgSql = database.connection().createStatement()) {
                pgSql.execute("CREATE SCHEMA " + PG_SCHEMA);
                pgSql.execute("CREATE TABLE delivery.parents(id INT PRIMARY KEY)");
                pgSql.execute("CREATE TABLE delivery.children(id INT PRIMARY KEY, parent_id INT NOT NULL REFERENCES delivery.parents(id),"
                        + " payload VARCHAR(40) CHECK(payload <> 'blocked'))");
                pgSql.execute("CREATE TABLE delivery.choices(id INT PRIMARY KEY, label VARCHAR(40) CHECK(label <> 'rechazar'))");
                pgSql.execute("INSERT INTO delivery.choices VALUES (1,'anterior'),(5,'local')");
                pgSql.execute("CREATE TABLE delivery.queued(id INT PRIMARY KEY, label VARCHAR(40))");
                pgSql.execute("INSERT INTO delivery.queued VALUES (1,'antes')");
                pgSql.execute("GRANT USAGE ON SCHEMA delivery TO delivery_access");
                pgSql.execute("GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA delivery TO delivery_access");
                pgSql.execute("REVOKE INSERT ON delivery.children FROM delivery_access");
                pgSql.execute("GRANT INSERT ON delivery.children TO delivery_writer");
                verifySelectedWrite(reader, writer, readSecret, writeSecret, pgSql);
                verifyReverseWrite(writer, mysqlRoot, writeSecret, mysqlSecret, sql);
                verifyLockRetry(folder, reader, writer, readSecret, writeSecret, pgSql);
                verifyRecurringTransfer(folder, reader, writer, readSecret, writeSecret, sql, pgSql);
                verifyScheduledCreateGrant(folder, reader, writer, readSecret, writeSecret, pgSql);
                var pgReader = pg(pgPort, pgFolder, PG_DB, "delivery_writer", "origin");
                verifyScheduledReadGrant(folder, pgReader, writer, writeSecret, pgSql);
                System.out.println("MySQL " + mysql.connection().getMetaData().getDatabaseProductVersion()
                        + " -> PostgreSQL " + database.connection().getMetaData().getDatabaseProductVersion()
                        + ": selected INSERT/UPDATE in both directions, drift rejection, rollback, scheduled retry and recurrence OK");
            }
        }
    }

    private static void verifySelectedWrite(ConnectionProfile reader, ConnectionProfile writer, String readSecret,
                                            String writeSecret, Statement pg) throws Exception {
        var recipe = new DataComparison.Recipe(new DataComparison.Source(reader.id(), MYSQL_DB, "", "choices", ""),
                new DataComparison.Source(writer.id(), PG_DB, PG_SCHEMA, "choices", ""), List.of(
                        new DataComparison.Column("id", "id", true), new DataComparison.Column("label", "label", false)), 12, false);
        try (var from = JdbcSession.open(reader, readSecret.toCharArray());
             var target = JdbcSession.open(DataComparison.readOnly(writer), writeSecret.toCharArray())) {
            var control = new SqlTransferControl();
            var review = DataComparison.review(recipe, from, target, control, true);
            require(review.synchronization() != null && review.synchronization().changes().size() == 4
                    && review.synchronization().changes().stream().noneMatch(c -> c.operation() == MysqlRowSynchronization.Operation.DELETE),
                    "No cross-engine review: " + review.synchronizationBlock());
            var plan = review.synchronization();
            try (var to = JdbcSession.open(writer, writeSecret.toCharArray())) {
                var result = MysqlRowSynchronization.apply(plan, selected(plan, "1", "2"), from, to, control);
                require(result.updated() == 1 && result.inserted() == 1 && result.deleted() == 0, "Wrong rows were applied");
            }
            require("nuevo ñ".equals(scalar(pg, "SELECT label FROM delivery.choices WHERE id=1"))
                    && "3".equals(scalar(pg, "SELECT COUNT(*) FROM delivery.choices")), "Selection changed other rows");
            var rollback = DataComparison.review(recipe, from, target, control).synchronization();
            try (var to = JdbcSession.open(writer, writeSecret.toCharArray())) {
                try {
                    MysqlRowSynchronization.apply(rollback, selected(rollback, "3", "4"), from, to, control);
                    throw new AssertionError("Expected a CHECK violation");
                } catch (SQLException rejected) { require("23514".equals(rejected.getSQLState()), rejected.toString()); }
            }
            require("3".equals(scalar(pg, "SELECT COUNT(*) FROM delivery.choices")), "Failed batch left a partial write");
            var stale = DataComparison.review(recipe, from, target, control).synchronization();
            pg.execute("INSERT INTO delivery.choices VALUES(3,'cambio concurrente')");
            try (var to = JdbcSession.open(writer, writeSecret.toCharArray())) {
                try {
                    MysqlRowSynchronization.apply(stale, selected(stale, "3"), from, to, control);
                    throw new AssertionError("Expected a stale review");
                } catch (MysqlRowSynchronization.ReviewChangedException expected) { /* Expected. */ }
            }
            require("cambio concurrente".equals(scalar(pg, "SELECT label FROM delivery.choices WHERE id=3")),
                    "Stale review overwrote another write");
            var partial = new DataComparison.Recipe(recipe.source(), recipe.target(), recipe.columns(), 1, false);
            require(DataComparison.review(partial, from, target, control).synchronization() == null, "Partial data authorized writing");
        }
    }

    private static List<Integer> selected(MysqlRowSynchronization.Plan plan, String... keys) {
        var wanted = List.of(keys);
        return IntStream.range(0, plan.changes().size())
                .filter(i -> wanted.contains(plan.changes().get(i).key().get(0))).boxed().toList();
    }

    private static void verifyReverseWrite(ConnectionProfile postgres, ConnectionProfile mysql, String pgSecret,
                                           String mysqlSecret, Statement verify) throws Exception {
        var recipe = new DataComparison.Recipe(new DataComparison.Source(postgres.id(), PG_DB, PG_SCHEMA, "choices", ""),
                new DataComparison.Source(mysql.id(), MYSQL_DB, "", "choices", ""), List.of(
                        new DataComparison.Column("id", "id", true), new DataComparison.Column("label", "label", false)), 12, false);
        var control = new SqlTransferControl();
        try (var reader = JdbcSession.open(DataComparison.readOnly(postgres), pgSecret.toCharArray());
             var target = JdbcSession.open(DataComparison.readOnly(mysql), mysqlSecret.toCharArray());
             var writer = JdbcSession.open(mysql, mysqlSecret.toCharArray())) {
            var plan = DataComparison.review(recipe, reader, target, control).synchronization();
            require(plan != null, "Could not review the reverse write");
            var result = MysqlRowSynchronization.apply(plan, selected(plan, "3", "5"), reader, writer, control);
            require(result.inserted() == 1 && result.updated() == 1, "Wrong reverse changes applied");
            require("cambio concurrente".equals(scalar(verify, "SELECT label FROM choices WHERE id=3"))
                    && "local".equals(scalar(verify, "SELECT label FROM choices WHERE id=5")), "Reverse values differ");
        }
    }

    private static void verifyLockRetry(Path folder, ConnectionProfile reader, ConnectionProfile writer,
                                        String readSecret, String writeSecret, Statement pg) throws Exception {
        Path recipe = folder.resolve("retry.json");
        new DataComparison.Recipe(new DataComparison.Source(reader.id(), MYSQL_DB, "", "queued", ""),
                new DataComparison.Source(writer.id(), PG_DB, PG_SCHEMA, "queued", ""), List.of(
                        new DataComparison.Column("id", "id", true), new DataComparison.Column("label", "label", false)), 12, false)
                .save(recipe);
        var task = new ScheduledTasks.Task("retry", "Reviewed synchronization", reader.id(), MYSQL_DB, ScheduledTasks.Kind.SYNCHRONIZATION,
                recipe.toString(), SqlFiles.diskHash(recipe), folder.resolve("sync-reports").toString(), 0,
                Instant.now().minusSeconds(1), true);
        var profiles = Map.of(reader.id(), reader, writer.id(), writer);
        var passwords = Map.of(reader.id(), readSecret, writer.id(), writeSecret);
        try (var scheduler = scheduler(folder.resolve("retry-tasks.properties"), profiles, passwords)) {
            scheduler.putSynchronization(task, scheduler.reviewSynchronization(task, readSecret.toCharArray(), writeSecret.toCharArray()));
            var connection = pg.getConnection();
            connection.setAutoCommit(false);
            try {
                require("1".equals(scalar(pg, "SELECT id FROM delivery.queued WHERE id=1 FOR UPDATE")), "Could not lock fixture row");
                require(scheduler.runDue() == 1, "The synchronization task did not start");
                Instant deadline = Instant.now().plusSeconds(18);
                boolean waiting = false;
                while (!waiting && Instant.now().isBefore(deadline)) {
                    waiting = "1".equals(scalar(pg, "SELECT CASE WHEN EXISTS(SELECT 1 FROM pg_catalog.pg_locks"
                            + " WHERE NOT granted AND pg_catalog.pg_backend_pid() = ANY(pg_catalog.pg_blocking_pids(pid))) THEN 1 ELSE 0 END"));
                    if (!waiting) Thread.sleep(100);
                }
                require(waiting, "The destination never waited on the held row: " + scheduler.state(task.id()).status());
                Thread.sleep(5_600);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
            require(scheduler.awaitIdle(Duration.ofSeconds(24)), "Lock retry did not finish");
            var result = Json.object(Files.readString(Path.of(scheduler.state(task.id()).output())));
            require(((Number) result.get("attempts")).intValue() >= 2
                    && "reintento".equals(scalar(pg, "SELECT label FROM delivery.queued WHERE id=1")), "A lock was not retried");
            System.out.println("Reviewed synchronization retried a PostgreSQL lock: " + result.get("attempts") + " attempts");
        }
    }

    private static void verifyRecurringTransfer(Path folder, ConnectionProfile reader, ConnectionProfile writer,
                                                String readSecret, String writeSecret, Statement mysql, Statement pg) throws Exception {
        var profiles = Map.of(reader.id(), reader, writer.id(), writer);
        var passwords = Map.of(reader.id(), readSecret, writer.id(), writeSecret);
        Path schedule = folder.resolve("tasks.properties");
        Path recipe = folder.resolve("delivery.json");
        new RelatedMigrationRecipe(reader.id(), new RelatedTablePlan.Table(MYSQL_DB, null, "children"),
                writer.id(), PG_SCHEMA, false, RelatedMigrationRecipe.Mode.CHECKPOINTED, List.of()).save(recipe);
        var task = new ScheduledTasks.Task("delivery", "Transfer", reader.id(), PG_SCHEMA, ScheduledTasks.Kind.MIGRATION,
                recipe.toString(), SqlFiles.diskHash(recipe), folder.resolve("reports").toString(), 1, Instant.now().minusSeconds(1), true);
        Path checkpoint;
        try (var scheduler = scheduler(schedule, profiles, passwords)) {
            approve(scheduler, task, readSecret, writeSecret);
        }
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "-Dfile.encoding=UTF-8", "-cp", System.getProperty("java.class.path"),
                NativeCrossEngineComparisonTest.class.getName(), "scheduled-run", Integer.toString(reader.port()),
                folder.toString(), reader.driverJar()).inheritIO();
        child.environment().put("ADISDB_QA_PG_WRITER_PASSWORD", writeSecret);
        var process = child.start();
        if (!process.waitFor(35, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            throw new AssertionError("The separate scheduler did not exit");
        }
        require(process.exitValue() == 0, "The separate scheduler did not persist the partial run");
        counts(pg, 301, 250);
        try (var restarted = scheduler(schedule, profiles, passwords)) {
            checkpoint = Path.of(restarted.state(task.id()).output());
            require("FAILED".equals(AtomicProperties.read(checkpoint).getProperty("result")), "Failure was not persisted");
            require(!restarted.runNow(task.id()) && restarted.runDue() == 0
                    && checkpoint.toString().equals(restarted.state(task.id()).output()), "Restart did not preserve the review gate");
            mysql.execute("UPDATE children SET payload='corregido' WHERE id=251");
            approve(restarted, task, readSecret, writeSecret);
            runDue(restarted);
            require(inserted(restarted, task.id()) == 51, restarted.state(task.id()).status());
            counts(pg, 301, 301);
            require(restarted.list().get(0).enabled() && restarted.list().get(0).next().isAfter(Instant.now()), "The next time was not preserved");
        }
        mysql.execute("INSERT INTO parents VALUES(302)");
        mysql.execute("INSERT INTO children VALUES(302,302,'recurrencia')");
        try (var next = scheduler(schedule, profiles, passwords)) {
            Instant deadline = Instant.now().plusSeconds(65);
            int due;
            while ((due = next.runDue()) == 0 && Instant.now().isBefore(deadline)) Thread.sleep(250);
            require(due == 1 && next.awaitIdle(Duration.ofSeconds(20)), "The next occurrence did not execute");
            require(inserted(next, task.id()) == 2, "The recurring task recopied old rows");
            var repeat = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(repeat.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(next, task.id()) == 0,
                    "Repeating duplicated committed rows");
            counts(pg, 302, 302);
            require("302".equals(scalar(pg, "SELECT COUNT(*) FROM delivery.children c JOIN delivery.parents p ON p.id=c.parent_id")),
                    "The destination lost a parent relationship");
            System.out.println("Checkpointed migration: 250 child rows retained, 51 recovered, 2 recurring inserts, 0 on repeat, 302 valid relationships");
        }
        mysql.execute("INSERT INTO parents VALUES(303)");
        mysql.execute("INSERT INTO children VALUES(303,303,'nuevo rol')");
        pg.execute("CREATE ROLE delivery_extra NOLOGIN");
        pg.execute("GRANT DELETE ON delivery.queued TO delivery_extra");
        pg.execute("GRANT delivery_extra TO delivery_writer");
        try (var probe = JdbcSession.open(writer, writeSecret.toCharArray()); var query = probe.connection().createStatement()) {
            require("1".equals(scalar(query, "SELECT CASE WHEN pg_catalog.has_table_privilege('delivery.queued','DELETE')"
                    + " THEN 1 ELSE 0 END")), "Role did not add a privilege");
        }
        try (var next = scheduler(schedule, profiles, passwords)) {
            var blocked = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(blocked.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && blocked.artifact().isBlank(),
                    "The changed role reached the migration runner: " + blocked.outcome());
            counts(pg, 302, 302);
        }
        try (var next = scheduler(schedule, profiles, passwords)) {
            require(next.requiresReview(task.id()) && next.runDue() == 0
                    && !next.runNow(task.id()), "The scope change did not pause the saved task");
            require(AuditLog.configured().entries().stream().anyMatch(entry -> entry.action().equals("SCHEDULED_MIGRATION")
                    && entry.connection().equals(writer.id()) && entry.scope().equals(PG_SCHEMA)
                    && entry.outcome().equals("REVIEW_INVALIDATED") && entry.fingerprint().equals(AuditLog.fingerprint(task.hash()))),
                    "The audit did not identify the blocked migration");
            approve(next, task, readSecret, writeSecret);
            var confirmed = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(confirmed.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(next, task.id()) == 2,
                    "Reapproval did not recover the pending rows");
            counts(pg, 303, 303);
            require("303".equals(scalar(pg, "SELECT COUNT(*) FROM delivery.children c JOIN delivery.parents p ON p.id=c.parent_id")),
                    "Reapproval broke a relationship");
            var repeat = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(repeat.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(next, task.id()) == 0,
                    "Repeating after reapproval copied old rows");
            String auditLog = Files.readString(folder.resolve("audit-log.properties"));
            require(!auditLog.contains(writeSecret) && !auditLog.contains(readSecret) && !auditLog.contains("nuevo rol"),
                    "The audit exposed credentials or row data");
            System.out.println("Checkpointed migration: changed PostgreSQL role paused writes across restart, reapproval inserted 2, repeat inserted 0, 303 relationships verified");
        }
        mysql.execute("INSERT INTO parents VALUES(304)");
        mysql.execute("INSERT INTO children VALUES(304,304,'permiso directo revocado')");
        pg.execute("REVOKE INSERT ON delivery.children FROM delivery_writer");
        pg.execute("GRANT INSERT(id, parent_id) ON delivery.children TO delivery_writer");
        try (var probe = JdbcSession.open(writer, writeSecret.toCharArray()); var query = probe.connection().createStatement()) {
            require("1".equals(scalar(query, "SELECT CASE WHEN pg_catalog.has_column_privilege('delivery.children','id','INSERT')"
                    + " AND NOT pg_catalog.has_column_privilege('delivery.children','payload','INSERT') THEN 1 ELSE 0 END")),
                    "The fixture did not retain the restricted column-level grant");
        }
        try (var next = scheduler(schedule, profiles, passwords)) {
            var blocked = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            counts(pg, 303, 303);
            require(blocked.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && blocked.artifact().isBlank(),
                    "Direct INSERT revocation reached the checkpoint: " + blocked.outcome());
        }
        try (var next = scheduler(schedule, profiles, passwords)) {
            String reason = next.state(task.id()).status();
            require(reason.contains("INSERT") && reason.contains("payload") && reason.contains("children"),
                    "Review notice did not retain the missing privilege: " + reason);
            require(!next.runNow(task.id()), "Restart did not preserve the blocked review");
            try {
                approve(next, task, readSecret, writeSecret);
                throw new AssertionError("An account without a mapped column's INSERT privilege was approved");
            } catch (SQLException denied) {
                require("42501".equals(denied.getSQLState()), denied.getMessage());
            }
            pg.execute("GRANT INSERT(payload) ON delivery.children TO delivery_writer");
            approve(next, task, readSecret, writeSecret);
            var confirmed = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(confirmed.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(next, task.id()) == 2,
                    "A complete set of column-level grants could not resume the transfer");
            counts(pg, 304, 304);
            require("304".equals(scalar(pg, "SELECT COUNT(*) FROM delivery.children c JOIN delivery.parents p ON p.id=c.parent_id")),
                    "Review with column-level grants lost a relationship");
            var repeat = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(repeat.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(next, task.id()) == 0,
                    "Repeating after restoring a column grant inserted duplicates");
        }
        System.out.println("Checkpointed migration: direct column grant blocked both tables, restored grants inserted 2, repeat inserted 0");
        mysql.execute("INSERT INTO parents VALUES(305)");
        mysql.execute("INSERT INTO children VALUES(305,305,'acceso revocado')");
        pg.execute("REVOKE delivery_access FROM delivery_writer");
        try (var probe = JdbcSession.open(writer, writeSecret.toCharArray()); var query = probe.connection().createStatement()) {
            require("0".equals(scalar(query, "SELECT CASE WHEN pg_catalog.has_schema_privilege('delivery','USAGE')"
                    + " THEN 1 ELSE 0 END")), "The writer still has access after revocation");
        }
        try (var next = scheduler(schedule, profiles, passwords)) {
            var blocked = next.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(blocked.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && blocked.artifact().isBlank(),
                    "A revoked role did not enter the review gate: " + blocked.outcome());
            counts(pg, 304, 304);
            require(AuditLog.configured().entries().stream().filter(entry -> entry.action().equals("SCHEDULED_MIGRATION")
                    && entry.outcome().equals("REVIEW_INVALIDATED") && entry.fingerprint().equals(AuditLog.fingerprint(task.hash())))
                    .count() == 3, "The audit did not record all three scope changes");
        }
        System.out.println("Checkpointed migration: revoking all access to the target schema also paused the task before the first write");
    }

    private static void verifyScheduledCreateGrant(Path folder, ConnectionProfile reader, ConnectionProfile writer,
                                                   String readSecret, String writeSecret, Statement pg) throws Exception {
        pg.execute("CREATE SCHEMA \"Reviewed DDL\"");
        pg.execute("GRANT USAGE, CREATE ON SCHEMA \"Reviewed DDL\" TO delivery_writer");
        var profiles = Map.of(reader.id(), reader, writer.id(), writer);
        var passwords = Map.of(reader.id(), readSecret, writer.id(), writeSecret);
        var seed = new RelatedTablePlan.Table(MYSQL_DB, null, "children");
        var task = migrationTask(folder, "create-grant", reader, writer, seed, "Reviewed DDL", RelatedMigrationRecipe.Mode.CREATE);
        try (var tasks = scheduler(folder.resolve("create.properties"), profiles, passwords)) {
            approve(tasks, task, readSecret, writeSecret);
            pg.execute("REVOKE CREATE ON SCHEMA \"Reviewed DDL\" FROM delivery_writer");
            var refused = tasks.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(refused.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && refused.artifact().isBlank()
                    && tasks.state(task.id()).status().contains("CREATE · \"Reviewed DDL\""),
                    "Revoking schema CREATE did not pause before DDL");
            require("0".equals(scalar(pg, "SELECT COUNT(*) FROM pg_catalog.pg_tables WHERE schemaname='Reviewed DDL'")),
                    "Revoking CREATE left tables behind");
            pg.execute("GRANT CREATE ON SCHEMA \"Reviewed DDL\" TO delivery_writer");
            approve(tasks, task, readSecret, writeSecret);
            var confirmed = tasks.runWithResult(task.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(confirmed.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(tasks, task.id()) == 610,
                    tasks.state(task.id()).status());
            require("305".equals(scalar(pg, """
                    SELECT COUNT(*) FROM "Reviewed DDL".children c JOIN "Reviewed DDL".parents p ON p.id=c.parent_id
                    """)), "Reapproved CREATE lost a relationship");
        }
        System.out.println("One-time migration: direct schema CREATE revocation left no tables, restored grant copied 305 related pairs");
    }

    private static void verifyScheduledReadGrant(Path folder, ConnectionProfile reader, ConnectionProfile writer,
                                                 String secret, Statement pg) throws Exception {
        for (String schema : List.of("\"Source Scope\"", "\"Target Scope\"")) {
            pg.execute("CREATE SCHEMA " + schema);
            pg.execute("CREATE TABLE " + schema + ".parents(id INT PRIMARY KEY)");
            pg.execute("CREATE TABLE " + schema + ".children(id INT PRIMARY KEY, parent_id INT REFERENCES "
                    + schema + ".parents(id), \"Payload Mixed\" VARCHAR(40))");
            pg.execute("GRANT USAGE ON SCHEMA " + schema + " TO delivery_writer");
            pg.execute("GRANT SELECT ON ALL TABLES IN SCHEMA " + schema + " TO delivery_writer");
        }
        pg.execute("INSERT INTO \"Source Scope\".parents VALUES(1)");
        pg.execute("INSERT INTO \"Source Scope\".children VALUES(1,1,'prueba')");
        pg.execute("GRANT INSERT ON ALL TABLES IN SCHEMA \"Target Scope\" TO delivery_writer");
        var profiles = Map.of(reader.id(), reader, writer.id(), writer);
        var passwords = Map.of(reader.id(), secret, writer.id(), secret);
        var seed = new RelatedTablePlan.Table(PG_DB, "Source Scope", "children");
        var resume = migrationTask(folder, "read-grant", reader, writer, seed, "Target Scope", RelatedMigrationRecipe.Mode.RESUME);
        try (var tasks = scheduler(folder.resolve("read.properties"), profiles, passwords)) {
            approve(tasks, resume, secret, secret);
            pg.execute("REVOKE SELECT ON \"Source Scope\".children FROM delivery_writer");
            pg.execute("GRANT SELECT(id, parent_id) ON \"Source Scope\".children TO delivery_writer");
            var refused = tasks.runWithResult(resume.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(refused.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && refused.artifact().isBlank()
                    && tasks.state(resume.id()).status().contains("SELECT · \"Source Scope\".\"children\".\"Payload Mixed\""),
                    "Revoking a source column did not pause the transactional migration");
            require("0".equals(scalar(pg, "SELECT COUNT(*) FROM \"Target Scope\".parents")), "Source denial reached the destination");
            pg.execute("GRANT SELECT(\"Payload Mixed\") ON \"Source Scope\".children TO delivery_writer");
            approve(tasks, resume, secret, secret);
            var completed = tasks.runWithResult(resume.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(completed.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(tasks, resume.id()) == 2,
                    tasks.state(resume.id()).status());
            require("prueba".equals(scalar(pg, "SELECT \"Payload Mixed\" FROM \"Target Scope\".children WHERE id=1")),
                    "Restored source grant did not copy the mixed case column");
            pg.execute("REVOKE INSERT ON ALL TABLES IN SCHEMA \"Target Scope\" FROM delivery_writer");
            var compare = migrationTask(folder, "compare-grant", reader, writer, seed, "Target Scope", RelatedMigrationRecipe.Mode.COMPARE);
            approve(tasks, compare, secret, secret);
            var checked = tasks.runWithResult(compare.id()).get(20, java.util.concurrent.TimeUnit.SECONDS);
            require(checked.outcome() == ScheduledTasks.RunOutcome.SUCCEEDED && inserted(tasks, compare.id()) == 0,
                    tasks.state(compare.id()).status());
        }
        System.out.println("Transactional migration: source SELECT blocked before writing, restored column grant copied 2, comparison used read-only access");
    }

    private static ScheduledTasks.Task migrationTask(Path folder, String id, ConnectionProfile reader, ConnectionProfile writer,
                                                    RelatedTablePlan.Table seed, String schema, RelatedMigrationRecipe.Mode mode)
            throws Exception {
        Path recipe = folder.resolve(id + ".json");
        new RelatedMigrationRecipe(reader.id(), seed, writer.id(), schema, false, mode, List.of()).save(recipe);
        return new ScheduledTasks.Task(id, id, reader.id(), schema, ScheduledTasks.Kind.MIGRATION,
                recipe.toString(), SqlFiles.diskHash(recipe), folder.resolve("reports").toString(),
                0, Instant.now().minusSeconds(1), true);
    }

    private static void runInChild(String[] args) throws Exception {
        Path folder = Path.of(args[2]);
        int mysqlPort = Integer.parseInt(args[1]);
        int pgPort = Integer.parseInt(System.getenv("ADISDB_QA_PG_PORT"));
        Path pgFolder = Path.of(System.getenv("ADISDB_QA_PG_FOLDER"));
        require(folder.getFileName().toString().startsWith("adisdb-maria-editor-")
                && pgFolder.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(folder.resolve("tasks.properties")), "Missing scheduled child fixture");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        var reader = mysql(mysqlPort, args[3], "origin", "adisdb_backup_reader", true);
        var writer = pg(pgPort, pgFolder, PG_DB, "delivery_writer", "destination");
        var profiles = Map.of(reader.id(), reader, writer.id(), writer);
        var secrets = Map.of(reader.id(), System.getenv("ADISDB_NATIVE_BACKUP_READER_PASSWORD"),
                writer.id(), System.getenv("ADISDB_QA_PG_WRITER_PASSWORD"));
        try (var scheduler = scheduler(folder.resolve("tasks.properties"), profiles, secrets)) {
            runDue(scheduler);
            require(scheduler.requiresReview("delivery"), scheduler.state("delivery").status());
        }
    }

    private static ScheduledTasks scheduler(Path path, Map<String, ConnectionProfile> profiles, Map<String, String> secrets) {
        return new ScheduledTasks(path, profiles::get, key -> {
            String profile = key.endsWith(":destination") ? "destination" : "origin";
            return secrets.get(profile).toCharArray();
        }, ignored -> {}, false);
    }

    private static void approve(ScheduledTasks scheduler, ScheduledTasks.Task task, String reader, String writer) throws Exception {
        var review = scheduler.reviewMigration(task, reader.toCharArray(), writer.toCharArray());
        require(review.tables().size() == 2, "The migration did not include the parent table");
        scheduler.putMigration(task, review);
    }

    private static void runDue(ScheduledTasks scheduler) throws Exception {
        require(scheduler.runDue() == 1 && scheduler.awaitIdle(Duration.ofSeconds(24)), "Due transfer did not finish");
    }

    private static int inserted(ScheduledTasks scheduler, String id) throws Exception {
        var data = Json.object(Files.readString(Path.of(scheduler.state(id).output())));
        return ((Number) data.get("inserted")).intValue();
    }

    private static void counts(Statement sql, int parents, int children) throws Exception {
        String actualParents = scalar(sql, "SELECT COUNT(*) FROM delivery.parents");
        String actualChildren = scalar(sql, "SELECT COUNT(*) FROM delivery.children");
        require(Integer.toString(parents).equals(actualParents) && Integer.toString(children).equals(actualChildren),
                "Expected " + parents + " parents and " + children + " children; found "
                        + actualParents + " parents and " + actualChildren + " children");
    }

    private static String scalar(Statement sql, String query) throws SQLException {
        try (var row = sql.executeQuery(query)) {
            require(row.next(), "Fixture returned no row");
            return row.getString(1);
        }
    }

    private static ConnectionProfile mysql(int port, String driver, String id, String user, boolean readOnly) {
        return new ConnectionProfile(id, id, DatabaseType.MYSQL, "127.0.0.1", port, "", user,
                "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=REQUIRED", DatabaseType.MYSQL.driverClass(), driver, readOnly);
    }

    private static ConnectionProfile pg(int port, Path folder, String db, String user, String id) {
        String url = "jdbc:postgresql://localhost:" + port + "/" + db + "?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(folder.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        return new ConnectionProfile(id, id, DatabaseType.POSTGRESQL, "localhost", port, db, user, url,
                DatabaseType.POSTGRESQL.driverClass(), System.getenv("ADISDB_QA_PG_DRIVER"), false);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
