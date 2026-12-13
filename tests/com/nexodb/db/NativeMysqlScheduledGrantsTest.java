package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.AdisDbCli;
import com.nexodb.util.AuditLog;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Uses a disposable MySQL-family server with independent, limited source and destination accounts. */
public final class NativeMysqlScheduledGrantsTest {
    private static final String SOURCE = "adisdb_grant_source";
    private static final String DESTINATION = "adisdb_grant_target";
    private static final String CREATE_DESTINATION = "adisdb_grant_create";
    private static final String READER = "adisdb_grant_reader";
    private static final String WRITER = "adisdb_grant_writer";
    private static final String RUNNER = "adisdb_grant_runner";
    private static final String CREATOR = "adisdb_grant_creator";
    private static final String CHILD = "`child``detail`";
    private static final String PAYLOAD = "`payload value`";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path home = Path.of(args[1]).toRealPath();
        var type = DatabaseType.valueOf(args[3].toUpperCase(Locale.ROOT));
        check(port > 1024 && port <= 65535 && port != 3306 && port != 3307
                && home.getFileName().toString().startsWith("adisdb-maria-editor-"), "Disposable server arguments required");
        String password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        check(password != null && password.matches("[a-f0-9]{48}"), "Fixture credentials required");
        var fixture = new Fixture(type, port, args[2], home, password);
        try (var owner = fixture.open(type == DatabaseType.MYSQL ? "adisdb_fixture" : "root", "")) {
            Connection connection = owner.connection();
            check(Files.isSameFile(home.resolve("data"), Path.of(scalar(connection, "SELECT @@datadir"))),
                    "Refusing to initialize a server outside the fixture");
            System.out.println(type + " " + scalar(connection, "SELECT VERSION()")
                    + " JDBC " + connection.getMetaData().getDriverVersion());
            prepare(connection);
            verifySourceVisibility(fixture, connection);
            verifyCheckpoint(fixture, connection);
            verifyPersistedTask(fixture, connection);
            verifyReadRevoked(fixture, connection);
            verifyCreate(fixture, connection);
        }
    }

    private static void verifyCreate(Fixture fixture, Connection owner) throws Exception {
        String scope = " ON " + CREATE_DESTINATION + ".*";
        boolean mysql = fixture.type() == DatabaseType.MYSQL;
        execute(owner, "GRANT CREATE, INSERT, ALTER" + (mysql ? ", REFERENCES" : "") + scope + " TO " + account(CREATOR),
                "GRANT INDEX" + scope + " TO adisdb_grant_ddl_index",
                "GRANT ALTER" + scope + " TO adisdb_grant_ddl_inactive");
        var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(SOURCE, null, "child`detail"),
                CREATOR, CREATE_DESTINATION, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        String approved = fixture.review(recipe);
        var permissions = mysql ? List.of("INSERT", "ALTER", "CREATE", "INDEX", "REFERENCES") : List.of("INSERT", "ALTER", "CREATE", "INDEX");
        for (String permission : permissions) {
            String grantee = permission.equals("INDEX") ? "adisdb_grant_ddl_index" : account(CREATOR);
            execute(owner, "REVOKE " + permission + scope + " FROM " + grantee);
            verifyCreateBlocked(fixture, owner, recipe, approved, permission);
            execute(owner, "GRANT " + permission + scope + " TO " + grantee);
        }
        if (mysql) {
            String parent = CREATE_DESTINATION + ".parent";
            execute(owner, "CREATE TABLE " + parent + " (id int PRIMARY KEY) ENGINE=InnoDB",
                    "GRANT REFERENCES (id) ON " + parent + " TO " + account(CREATOR),
                    "DROP TABLE " + parent,
                    "REVOKE REFERENCES" + scope + " FROM " + account(CREATOR));
            verifyCreateBlocked(fixture, owner, recipe, approved, "REFERENCES");
            execute(owner, "CREATE TABLE " + parent + " (id int PRIMARY KEY) ENGINE=InnoDB",
                    "GRANT REFERENCES ON " + parent + " TO " + account(CREATOR),
                    "DROP TABLE " + parent);
        }
        equal(4L, fixture.run(recipe, fixture.review(recipe), new AtomicInteger()).report().get("inserted"));
        String child = CREATE_DESTINATION + "." + CHILD;
        equal("2", scalar(owner, "SELECT COUNT(*) FROM " + child + " c JOIN " + CREATE_DESTINATION + ".parent p ON c.parent_id=p.id"));
        equal("1", scalar(owner, "SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA='"
                + CREATE_DESTINATION + "' AND REFERENCED_TABLE_NAME='parent'"));
        System.out.println("CREATE_RESUME: 4 inserted after review, 2 relations and the foreign key verified");
        verifyObjectGrants(fixture, owner);
        if (mysql) verifyMysqlGrantScopes(fixture, owner);
    }

    private static void verifyCreateBlocked(Fixture fixture, Connection owner, RelatedMigrationRecipe recipe,
                                            String approved, String permission) throws Exception {
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, approved, starts);
            throw new AssertionError("CREATE accepted a destination without " + permission);
        } catch (SQLException blocked) {
            check(blocked instanceof ScheduledMigration.ReviewChanged, blocked.getMessage());
            check(blocked.getMessage().contains(permission + " · `" + CREATE_DESTINATION + "`."), blocked.getMessage());
        }
        equal(0, starts.get());
        equal("0", scalar(owner, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + CREATE_DESTINATION + "'"));
        try {
            fixture.review(recipe);
            throw new AssertionError("A fresh review accepted a destination without " + permission);
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
        }
        System.out.println("CREATE_GATE: " + permission + " blocked before DDL, 0 tables, review refused");
    }

    private static void verifyObjectGrants(Fixture fixture, Connection owner) throws Exception {
        String database = "adisdb_grant_objects";
        String table = "`solo on to``tabla`";
        execute(owner, "CREATE TABLE " + SOURCE + "." + table + " (`v, 1` int PRIMARY KEY) ENGINE=InnoDB",
                "INSERT INTO " + SOURCE + "." + table + " VALUES (1)",
                "GRANT SELECT ON " + SOURCE + "." + table + " TO " + account(READER),
                "CREATE TABLE " + database + "." + table + " (`v, 1` int PRIMARY KEY) ENGINE=InnoDB",
                "GRANT CREATE, INSERT (`v, 1`) ON " + database + "." + table + " TO " + account(CREATOR),
                "DROP TABLE " + database + "." + table);
        var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(SOURCE, null, "solo on to`tabla"),
                CREATOR, database, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        equal(1L, fixture.run(recipe, fixture.review(recipe), new AtomicInteger()).report().get("inserted"));
        equal("1", scalar(owner, "SELECT COUNT(*) FROM " + database + "." + table));
        System.out.println("CREATE_OBJECT_GRANTS: quoted identifiers, table CREATE and column INSERT were sufficient for a standalone table");
    }

    private static void verifyMysqlGrantScopes(Fixture fixture, Connection owner) throws Exception {
        String database = "adisdb_grant_pattern";
        boolean partial = "1".equals(scalar(owner, "SELECT @@partial_revokes"));
        String expected = partial ? "CREATE" : "verificar CREATE con concesiones de base superpuestas";
        var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(SOURCE, null, "solo on to`tabla"),
                "adisdb_grant_restricted", database, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        try {
            fixture.review(recipe);
            throw new AssertionError("Review accepted a missing " + expected + " privilege under database grant rules");
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
            check(denied.getMessage().contains(expected + " · `" + database + "`"), denied.getMessage());
        }
        equal("0", scalar(owner, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + database + "'"));
        System.out.println("CREATE_GRANT_SCOPE: " + (partial ? "partial global revocation" : "overlapping wildcard grants") + " blocked before DDL");
    }

    private static void prepare(Connection owner) throws SQLException {
        for (String database : List.of(SOURCE, DESTINATION)) {
            execute(owner, "CREATE TABLE " + database + ".parent(id int PRIMARY KEY) ENGINE=InnoDB",
                    "CREATE TABLE " + database + "." + CHILD + "(id int PRIMARY KEY, parent_id int NOT NULL, "
                            + PAYLOAD + " varchar(40) NOT NULL, CONSTRAINT fk_grant FOREIGN KEY(parent_id) REFERENCES "
                            + database + ".parent(id)) ENGINE=InnoDB");
        }
        seed(owner, 1);
        execute(owner,
                "GRANT SELECT ON " + SOURCE + ".parent TO " + account(READER),
                "GRANT SELECT (id, parent_id, " + PAYLOAD + ") ON " + SOURCE + "." + CHILD + " TO " + account(READER),
                "GRANT SELECT ON " + DESTINATION + ".parent TO " + account(WRITER),
                "GRANT INSERT ON " + DESTINATION + ".parent TO adisdb_grant_key_writer",
                "GRANT SELECT ON " + DESTINATION + "." + CHILD + " TO " + account(WRITER),
                "GRANT INSERT (id, parent_id, " + PAYLOAD + ") ON " + DESTINATION + "." + CHILD + " TO " + account(WRITER),
                "GRANT SELECT, INSERT ON " + DESTINATION + ".parent TO " + account(RUNNER),
                "GRANT SELECT, INSERT ON " + DESTINATION + "." + CHILD + " TO " + account(RUNNER));
    }

    private static void verifySourceVisibility(Fixture fixture, Connection owner) throws Exception {
        var recipe = recipe(RelatedMigrationRecipe.Mode.CHECKPOINTED);
        String scope = " ON " + SOURCE + "." + CHILD;
        if (fixture.type() != DatabaseType.MARIADB) {
            String reviewed = fixture.review(recipe);
            String select = "SELECT (" + PAYLOAD + ")" + scope;
            execute(owner, "GRANT REFERENCES (" + PAYLOAD + ")" + scope + " TO " + account(READER),
                    "REVOKE " + select + " FROM " + account(READER));
            requireSourceRejected(fixture, recipe, reviewed, "SELECT · `" + SOURCE + "`." + CHILD + "." + PAYLOAD, owner);
            execute(owner, "GRANT " + select + " TO " + account(READER));
            System.out.println("SOURCE_SELECT: column SELECT revoked while metadata stayed visible");
            return;
        }
        try {
            fixture.review(recipe);
            throw new AssertionError("Review accepted a MariaDB source with incomplete foreign-key metadata");
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
            check(denied.getMessage().contains("claves foráneas · `" + SOURCE + "`." + CHILD), denied.getMessage());
        }
        execute(owner, "GRANT SELECT" + scope + " TO " + account(READER));
        String reviewed = fixture.review(recipe);
        execute(owner, "REVOKE SELECT" + scope + " FROM " + account(READER));
        requireSourceRejected(fixture, recipe, reviewed, "claves foráneas · `" + SOURCE + "`." + CHILD, owner);
        execute(owner, "GRANT SELECT" + scope + " TO " + account(READER));
        System.out.println("SOURCE_CATALOG: blocked a MariaDB account whose column grants hide the foreign key");
    }

    private static void requireSourceRejected(Fixture fixture, RelatedMigrationRecipe recipe, String reviewed,
                                              String reason, Connection owner) throws Exception {
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, reviewed, starts);
            throw new AssertionError("Approved recipe used a source whose required privileges were revoked");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            check(blocked.getMessage().contains(reason), blocked.getMessage());
        }
        equal(0, starts.get());
        equal(0, count(owner, "parent"));
        equal(0, count(owner, CHILD));
    }

    private static void verifyCheckpoint(Fixture fixture, Connection owner) throws Exception {
        var recipe = recipe(RelatedMigrationRecipe.Mode.CHECKPOINTED);
        String reviewed = fixture.review(recipe);
        insertPermission(owner, false);
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, reviewed, starts);
            throw new AssertionError("The recipe continued after losing a required column privilege");
        } catch (SQLException blocked) {
            System.out.println("CHECKPOINT_GATE: state=" + blocked.getSQLState() + " starts=" + starts.get()
                    + " parents=" + count(owner, "parent") + " children=" + count(owner, CHILD));
            check(blocked instanceof ScheduledMigration.ReviewChanged, blocked.getMessage());
            check(blocked.getMessage().contains("INSERT · `" + DESTINATION + "`." + CHILD + "." + PAYLOAD), blocked.getMessage());
        }
        equal(0, starts.get());
        equal(0, count(owner, "parent"));
        equal(0, count(owner, CHILD));
        try {
            fixture.review(recipe);
            throw new AssertionError("Review accepted a missing INSERT privilege on a mapped column");
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
        }
        var compare = recipe(RelatedMigrationRecipe.Mode.COMPARE);
        var result = fixture.run(compare, fixture.review(compare), starts);
        equal(2L, result.report().get("missing"));
        equal(0, starts.get());
        insertPermission(owner, true);
        String renewed = fixture.review(recipe);
        if (fixture.type() == DatabaseType.MARIADB) verifyTargetVisibility(fixture, recipe, renewed, owner, starts);
        equal(2L, fixture.run(recipe, renewed, starts).report().get("inserted"));
        equal(1, relations(owner));
        equal(0L, fixture.run(recipe, renewed, starts).report().get("inserted"));
        System.out.println("CHECKPOINT_RESUME: 2 inserted with column grants, 1 relation, 0 inserted on repeat");
    }

    private static void verifyTargetVisibility(Fixture fixture, RelatedMigrationRecipe recipe, String approval,
                                               Connection owner, AtomicInteger starts) throws Exception {
        String scope = " ON " + DESTINATION + "." + CHILD;
        execute(owner, "REVOKE SELECT" + scope + " FROM " + account(WRITER),
                "GRANT SELECT (id, parent_id, " + PAYLOAD + ")" + scope + " TO " + account(WRITER));
        try {
            fixture.run(recipe, approval, starts);
            throw new AssertionError("Checkpoint accepted a MariaDB target whose dependencies could not be checked");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            check(blocked.getMessage().contains("claves foráneas · `" + DESTINATION + "`." + CHILD), blocked.getMessage());
        }
        equal(0, starts.get());
        equal(0, count(owner, "parent"));
        equal(0, count(owner, CHILD));
        execute(owner, "REVOKE SELECT (id, parent_id, " + PAYLOAD + ")" + scope + " FROM " + account(WRITER),
                "GRANT SELECT" + scope + " TO " + account(WRITER));
        System.out.println("TARGET_CATALOG: revoked table SELECT blocked the checkpoint before any write");
    }

    private static void verifyReadRevoked(Fixture fixture, Connection owner) throws Exception {
        var recipe = recipe(RelatedMigrationRecipe.Mode.COMPARE);
        String reviewed = fixture.review(recipe);
        int originalRelations = relations(owner);
        String scope = " ON " + DESTINATION + "." + CHILD;
        execute(owner, "REVOKE SELECT" + scope + " FROM " + account(WRITER),
                "GRANT SELECT (id,parent_id)" + scope + " TO " + account(WRITER));
        try {
            fixture.run(recipe, reviewed, new AtomicInteger());
            throw new AssertionError("The comparison accepted a missing SELECT privilege");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            check(blocked.getMessage().contains("SELECT · `" + DESTINATION + "`." + CHILD + "." + PAYLOAD), blocked.getMessage());
        }
        execute(owner, "GRANT SELECT" + scope + " TO " + account(WRITER));
        equal(originalRelations, relations(owner));
        System.out.println("COMPARE_GATE: target SELECT revoked on a column still visible through INSERT");
    }

    private static void verifyPersistedTask(Fixture fixture, Connection owner) throws Exception {
        seed(owner, 2);
        Path settings = fixture.home().resolve("settings.properties");
        System.setProperty("nexodb.settingsFile", settings.toString());
        System.clearProperty("nexodb.disableDraftPersistence");
        Path recipeFile = fixture.home().resolve("migration.json");
        new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(SOURCE, null, "child`detail"),
                RUNNER, DESTINATION, false, RelatedMigrationRecipe.Mode.RESUME, List.of()).save(recipeFile);
        var task = new ScheduledTasks.Task("mysql-grants", "Fixture migration", READER, DESTINATION,
                ScheduledTasks.Kind.MIGRATION, recipeFile.toString(), SqlFiles.diskHash(recipeFile),
                fixture.home().resolve("reports").toString(), 60, Instant.now().plusSeconds(60), true);
        try (var store = fixture.tasks()) {
            fixture.approve(store, task);
            execute(owner, "REVOKE INSERT ON " + DESTINATION + "." + CHILD + " FROM " + account(RUNNER));
            try (var writer = fixture.open(RUNNER, DESTINATION); var statement = writer.connection().createStatement()) {
                var field = MysqlColumnCatalog.readFields(statement, CHILD).stream()
                        .filter(column -> column.name().equals("payload value")).findFirst().orElseThrow();
                check(!field.hasPrivilege(SqlColumnCatalog.Access.INSERT), "The fixture writer still has INSERT on the revoked column");
            }
            var blocked = store.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            if (blocked.outcome() != ScheduledTasks.RunOutcome.REVIEW_REQUIRED) {
                System.out.println("SCHEDULED_UNEXPECTED: " + store.state(task.id()).status()
                        + " parents=" + count(owner, "parent") + " children=" + count(owner, CHILD));
            }
            equal(ScheduledTasks.RunOutcome.REVIEW_REQUIRED, blocked.outcome());
            equal("", blocked.artifact());
            equal(1, count(owner, "parent"));
            equal(1, count(owner, CHILD));
        }
        var output = new ByteArrayOutputStream();
        try (var console = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            equal(1, AdisDbCli.run(new String[]{"task", "run", task.id()}, console, console));
        }
        var status = Json.object(output.toString(StandardCharsets.UTF_8));
        equal("REVIEW_REQUIRED", status.get("outcome"));
        check(String.valueOf(status.get("review")).contains("INSERT · `" + DESTINATION + "`." + CHILD + ".`id`"),
                "CLI lost the persisted reason");
        check(AuditLog.configured().entries().stream().anyMatch(entry -> entry.action().equals("SCHEDULED_MIGRATION")
                && entry.outcome().equals("REVIEW_INVALIDATED") && entry.scope().equals(DESTINATION)
                && entry.fingerprint().equals(AuditLog.fingerprint(task.hash()))), "Review invalidation was not audited");
        String audit = Files.readString(fixture.home().resolve("audit-log.properties"));
        check(!audit.contains(fixture.password()) && !audit.contains("synthetic-grant-payload"), "Audit included secret or row data");
        try (var restarted = fixture.tasks()) {
            check(restarted.requiresReview(task.id()) && !restarted.runNow(task.id()), "Restart removed the review gate");
            execute(owner, "GRANT INSERT ON " + DESTINATION + "." + CHILD + " TO " + account(RUNNER));
            fixture.approve(restarted, task);
            equal(2L, runStored(restarted, task));
            equal(0L, runStored(restarted, task));
        }
        equal(2, relations(owner));
        System.out.println("SCHEDULED_RESUME: pause persisted, CLI reason and audit verified, 2 inserted after review, 2 relations, 0 on repeat");
    }

    private static long runStored(ScheduledTasks tasks, ScheduledTasks.Task task) throws Exception {
        var result = tasks.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
        equal(ScheduledTasks.RunOutcome.SUCCEEDED, result.outcome());
        return ((Number) Json.object(Files.readString(Path.of(result.artifact()))).get("inserted")).longValue();
    }

    private static void insertPermission(Connection owner, boolean allow) throws SQLException {
        execute(owner, (allow ? "GRANT" : "REVOKE") + " INSERT (" + PAYLOAD + ") ON " + DESTINATION + "." + CHILD
                + (allow ? " TO " : " FROM ") + account(WRITER));
    }

    private static RelatedMigrationRecipe recipe(RelatedMigrationRecipe.Mode mode) {
        return new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(SOURCE, null, "child`detail"),
                WRITER, DESTINATION, false, mode, List.of());
    }

    private static String account(String user) { return "'" + user + "'@'127.0.0.1'"; }

    private static void seed(Connection owner, int id) throws SQLException {
        execute(owner, "INSERT INTO " + SOURCE + ".parent VALUES(" + id + ")",
                "INSERT INTO " + SOURCE + "." + CHILD + " VALUES(" + id + "," + id + ",'synthetic-grant-payload')");
    }

    private static int count(Connection owner, String table) throws SQLException {
        return Integer.parseInt(scalar(owner, "SELECT COUNT(*) FROM " + DESTINATION + "." + table));
    }

    private static int relations(Connection owner) throws SQLException {
        return Integer.parseInt(scalar(owner, "SELECT COUNT(*) FROM " + DESTINATION + "." + CHILD
                + " c JOIN " + DESTINATION + ".parent p ON c.parent_id=p.id"));
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        return StoredObjectService.scalar(connection, sql);
    }

    private static void execute(Connection connection, String... commands) throws SQLException {
        try (var query = connection.createStatement()) {
            for (String sql : commands) query.execute(sql);
        }
    }

    private static void equal(Object expected, Object actual) {
        check(Objects.equals(expected, actual), "Expected " + expected + ", got " + actual);
    }

    private static void check(boolean approved, String message) {
        if (!approved) throw new AssertionError(message);
    }

    private record Fixture(DatabaseType type, int port, String driver, Path home, String password) {
        ConnectionProfile profile(String user, String database) {
            String url = (type == DatabaseType.MYSQL ? "jdbc:mysql" : "jdbc:mariadb") + "://127.0.0.1:" + port + "/" + database
                    + (type == DatabaseType.MYSQL ? "?sslMode=REQUIRED" : "?sslMode=disable");
            return new ConnectionProfile(user, "Scheduled privilege fixture", type, "127.0.0.1", port, database,
                    user, url, type.driverClass(), driver, user.equals(READER));
        }

        JdbcSession open(String user, String database) throws Exception {
            char[] key = password.toCharArray();
            try { return JdbcSession.open(profile(user, database), key); }
            finally { Arrays.fill(key, '\0'); }
        }

        String review(RelatedMigrationRecipe recipe) throws Exception {
            try (var source = open(READER, SOURCE); var target = open(recipe.destination(), recipe.namespace())) {
                ScheduledMigration.startSourceSnapshot(recipe, source);
                var review = ScheduledMigration.inspect(recipe, source, target);
                if (recipe.seed().name().equals("child`detail") && review.plan().keys().size() != 1) {
                    int catalogKeys = ForeignKeyDefinition.readAll(source.connection(), type, SOURCE, List.of("child`detail")).size();
                    throw new AssertionError("The reviewed migration missed the foreign key (native catalog entries: " + catalogKeys + ")");
                }
                equal(recipe.seed().name().equals("child`detail") ? 2 : 1, review.plan().tables().size());
                return review.scope();
            }
        }

        ScheduledMigration.Result run(RelatedMigrationRecipe recipe, String scope, AtomicInteger starts) throws Exception {
            try (var source = open(READER, SOURCE); var target = open(recipe.destination(), recipe.namespace())) {
                return ScheduledMigration.run(recipe, source, target, scope, home.resolve("checkpoints"),
                        new SqlTransferControl(), path -> starts.incrementAndGet());
            }
        }

        ScheduledTasks tasks() {
            return new ScheduledTasks(home.resolve("scheduled-tasks.properties"), id -> switch (id) {
                case READER -> profile(READER, SOURCE);
                case WRITER, RUNNER -> profile(id, DESTINATION);
                default -> null;
            }, id -> password.toCharArray(), message -> {}, false);
        }

        void approve(ScheduledTasks tasks, ScheduledTasks.Task task) throws Exception {
            char[] key = password.toCharArray();
            try { tasks.putMigration(task, tasks.reviewMigration(task, key, key)); }
            finally { Arrays.fill(key, '\0'); }
        }
    }
}
