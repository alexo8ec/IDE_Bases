package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/** Uses the scheduler's reviewed migration path with separate SQL Server sessions and limited users. */
public final class NativeSqlServerScheduledGrantsTest {
    private static final DatabaseType ENGINE = DatabaseType.SQLSERVER;
    private static final String DATA = "adisdb_diagram";
    private static final String DDL = "adisdb_approval";
    private static final String READER = "grant_reader_qa";
    private static final String WRITER = "grant_writer_qa";

    public static void main(String[] args) throws Exception {
        boolean local = args.length == 4;
        int shift = local ? 0 : 1;
        require(local || args.length == 5 && args[0].equals("--developer"), "Disposable fixture arguments required");
        int port = Integer.parseInt(args[shift]);
        String marker = args[shift + 1];
        require(port > 1024 && port <= 65535 && port != 1433 && marker.matches("[0-9a-f]{32}"), "Invalid fixture");
        String driver = Path.of(args[shift + 2]).toRealPath().toString();
        Path report = Path.of(args[shift + 3]).toRealPath();
        var server = new Server(port, driver, local);
        try (var owner = server.open("master", local ? "" : "sa", "admin")) {
            var connection = owner.connection();
            equal(marker, scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"));
            equal(local ? "4" : "3", scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')"));
            System.out.println("SQL Server " + scalar(connection, "SELECT SERVERPROPERTY('ProductVersion')"));
            if (!local) prepareLogins(connection);
            connection.setCatalog(DATA);
            prepareData(connection, local);
            verifyCheckpointed(server, connection, report);
            verifySourceAndComparison(server, connection, report);
            verifyWideCatalog(server, connection);
            connection.setCatalog(DDL);
            verifyCreate(server, connection, local, report);
            if (!local) {
                connection.setCatalog(DATA);
                verifyScheduledStore(server, connection, report);
            }
        }
    }

    private static void prepareLogins(Connection connection) throws SQLException {
        for (String login : List.of(READER, WRITER)) {
            String password = System.getenv(login.equals(READER) ? "ADISDB_QA_SQL_READ_PASSWORD" : "ADISDB_QA_SQL_WRITE_PASSWORD");
            require(password != null && password.matches("QA1[a-f0-9]{32}"), "Missing disposable account password");
            execute(connection, "CREATE LOGIN " + login + " WITH PASSWORD='" + password + "', CHECK_POLICY=OFF");
        }
    }

    private static String user(String name, boolean local) {
        return "CREATE USER " + name + (local ? " WITHOUT LOGIN" : " FOR LOGIN " + name);
    }

    private static void prepareData(Connection connection, boolean local) throws SQLException {
        execute(connection, user(READER, local), user(WRITER, local),
                "CREATE TABLE sales.parents(id int NOT NULL PRIMARY KEY)",
                "CREATE TABLE sales.children(id int NOT NULL PRIMARY KEY, parent_id int NOT NULL REFERENCES sales.parents(id), [Payload Value] nvarchar(40) NOT NULL)",
                "CREATE TABLE sales.separate_table(id int NOT NULL PRIMARY KEY)",
                "CREATE TABLE dbo.parents(id int NOT NULL PRIMARY KEY)",
                "CREATE TABLE dbo.children(id int IDENTITY NOT NULL PRIMARY KEY, parent_id int NOT NULL REFERENCES dbo.parents(id), [Payload Value] nvarchar(40) NOT NULL)",
                "INSERT INTO sales.parents VALUES(1)",
                "INSERT INTO sales.children VALUES(1,1,N'prueba')",
                "INSERT INTO sales.separate_table VALUES(1)",
                "GRANT SELECT ON sales.separate_table TO " + READER,
                "GRANT SELECT ON SCHEMA::sales TO " + READER,
                "GRANT SELECT, INSERT ON dbo.parents TO " + WRITER,
                "GRANT SELECT, INSERT, ALTER ON dbo.children TO " + WRITER);
    }

    private static void verifyCheckpointed(Server server, Connection owner, Path report) throws Exception {
        var recipe = recipe(DATA, RelatedMigrationRecipe.Mode.CHECKPOINTED);
        String approved = review(server, recipe);
        execute(owner, "REVOKE INSERT ON dbo.children FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "INSERT · [" + DATA + "].[dbo].[children]", owner);
        requireDeniedReview(server, recipe, "INSERT");
        execute(owner, "GRANT INSERT ON dbo.children TO " + WRITER, "REVOKE ALTER ON dbo.children FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "ALTER · [" + DATA + "].[dbo].[children]", owner);
        requireDeniedReview(server, recipe, "ALTER");
        execute(owner, "GRANT ALTER ON dbo.children TO " + WRITER);
        String restored = review(server, recipe);
        equal(2L, inserted(run(server, recipe, restored, report, ignored -> {})));
        equal("1", scalar(owner, "SELECT COUNT(*) FROM dbo.children c JOIN dbo.parents p ON p.id=c.parent_id"));
        equal(0L, inserted(run(server, recipe, restored, report, ignored -> {})));
        System.out.println("SQLSERVER_CHECKPOINT: INSERT and identity ALTER blocked before any write, 2 inserted after review, 0 on repeat");
    }

    private static void verifySourceAndComparison(Server server, Connection owner, Path report) throws Exception {
        var recipe = recipe(DATA, RelatedMigrationRecipe.Mode.RESUME);
        String approved = review(server, recipe);
        execute(owner, "INSERT INTO sales.parents VALUES(2)", "INSERT INTO sales.children VALUES(2,2,N'mixto')",
                "DENY SELECT ON OBJECT::sales.children ([Payload Value]) TO " + READER);
        requireBlocked(server, recipe, approved, report,
                "SELECT · [" + DATA + "].[sales].[children].[Payload Value]", owner, 1);
        execute(owner, "REVOKE SELECT ON OBJECT::sales.children ([Payload Value]) FROM " + READER,
                "REVOKE SELECT ON SCHEMA::sales FROM " + READER,
                "DENY SELECT ON OBJECT::sales.children TO " + READER,
                "GRANT SELECT ON OBJECT::sales.children (id, parent_id, [Payload Value]) TO " + READER,
                "GRANT SELECT ON OBJECT::sales.parents (id) TO " + READER);
        equal(2L, inserted(run(server, recipe, review(server, recipe), report, ignored -> {})));
        equal("mixto", scalar(owner, "SELECT [Payload Value] FROM dbo.children WHERE id=2"));
        execute(owner, "REVOKE INSERT ON dbo.parents FROM " + WRITER,
                "REVOKE INSERT, ALTER ON dbo.children FROM " + WRITER);
        var compare = recipe(DATA, RelatedMigrationRecipe.Mode.COMPARE);
        equal(0L, inserted(run(server, compare, review(server, compare), report, ignored -> {})));
        System.out.println("SQLSERVER_RESUME: SELECT on a mixed-case source column blocked before any write; comparison used read-only privileges");
    }

    private static void verifyWideCatalog(Server server, Connection owner) throws Exception {
        var columns = IntStream.rangeClosed(1, 130).mapToObj(index -> "field_" + index).toList();
        String reference = "sales.[wide]]fixture]";
        execute(owner, "CREATE TABLE " + reference + " (" + String.join(", ", columns.stream()
                        .map(name -> name + " int").toList()) + ")",
                "GRANT SELECT ON OBJECT::" + reference + " TO " + READER);
        var table = new SchemaItem(SchemaItem.Kind.TABLE, DATA, "sales", "wide]fixture", "");
        try (var reader = server.open(DATA, READER, "reader")) {
            ScheduledMigrationAccess.requireColumns(reader, table, columns, false);
            execute(owner, "DENY SELECT ON OBJECT::" + reference + " (field_130) TO " + READER);
            try {
                ScheduledMigrationAccess.requireColumns(reader, table, columns, false);
                throw new AssertionError("The scheduled check ignored a denial beyond the first column batch");
            } catch (SQLException denied) {
                equal("42501", denied.getSQLState());
                require(denied.getMessage().contains("[wide]]fixture].[field_130]"), denied.getMessage());
            }
        }
        System.out.println("SQLSERVER_WIDE_TABLE: 130 columns and a quoted bracket verified; column 130 revocation was detected");
    }

    private static void verifyCreate(Server server, Connection owner, boolean local, Path report) throws Exception {
        execute(owner, user(WRITER, local), "GRANT CREATE TABLE TO " + WRITER,
                "GRANT ALTER, INSERT, REFERENCES, SELECT ON SCHEMA::dbo TO " + WRITER);
        var recipe = recipe(DDL, RelatedMigrationRecipe.Mode.CREATE);
        String approved = review(server, recipe);
        execute(owner, "REVOKE ALTER ON SCHEMA::dbo FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "ALTER · [" + DDL + "].[dbo]", owner);
        execute(owner, "GRANT ALTER ON SCHEMA::dbo TO " + WRITER, "REVOKE CREATE TABLE FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "CREATE TABLE · [" + DDL + "]", owner);
        execute(owner, "GRANT CREATE TABLE TO " + WRITER, "REVOKE INSERT ON SCHEMA::dbo FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "INSERT · [" + DDL + "].[dbo]", owner);
        execute(owner, "GRANT INSERT ON SCHEMA::dbo TO " + WRITER, "REVOKE REFERENCES ON SCHEMA::dbo FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "REFERENCES · [" + DDL + "].[dbo]", owner);
        execute(owner, "GRANT REFERENCES ON SCHEMA::dbo TO " + WRITER, "REVOKE SELECT ON SCHEMA::dbo FROM " + WRITER);
        requireBlocked(server, recipe, approved, report, "SELECT · [" + DDL + "].[dbo]", owner);
        execute(owner, "GRANT SELECT ON SCHEMA::dbo TO " + WRITER);
        var result = run(server, recipe, review(server, recipe), report, ignored -> {});
        equal(4L, inserted(result));
        equal("2", scalar(owner, "SELECT COUNT(*) FROM dbo.children c JOIN dbo.parents p ON p.id=c.parent_id"));
        execute(owner, "REVOKE SELECT, REFERENCES ON SCHEMA::dbo FROM " + WRITER);
        var separate = new RelatedMigrationRecipe("reader", new RelatedTablePlan.Table(DATA, "sales", "separate_table"),
                "writer", DDL, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        equal(1L, inserted(run(server, separate, review(server, separate), report, ignored -> {})));
        equal("1", scalar(owner, "SELECT COUNT(*) FROM dbo.separate_table"));
        System.out.println("SQLSERVER_CREATE: CREATE TABLE, ALTER, INSERT, REFERENCES and SELECT blocked before DDL; reapproval created both related tables");
        System.out.println("SQLSERVER_CREATE: an unrelated table copied with CREATE TABLE, ALTER and INSERT only");
    }

    private static RelatedMigrationRecipe recipe(String database, RelatedMigrationRecipe.Mode mode) {
        return new RelatedMigrationRecipe("reader", new RelatedTablePlan.Table(DATA, "sales", "children"),
                "writer", database, false, mode, List.of());
    }

    private static void verifyScheduledStore(Server server, Connection owner, Path report) throws Exception {
        Path settings = report.resolve("settings.properties");
        System.setProperty("nexodb.settingsFile", settings.toString());
        System.clearProperty("nexodb.disableDraftPersistence");
        execute(owner, "INSERT INTO sales.parents VALUES(3)", "INSERT INTO sales.children VALUES(3,3,N'guardado')",
                "GRANT INSERT ON dbo.parents TO " + WRITER, "GRANT INSERT, ALTER ON dbo.children TO " + WRITER);
        Path recipeFile = report.resolve("migration.json");
        recipe(DATA, RelatedMigrationRecipe.Mode.CHECKPOINTED).save(recipeFile);
        var task = new ScheduledTasks.Task("sqlserver-grants", "Migration fixture", "reader", DATA, ScheduledTasks.Kind.MIGRATION,
                recipeFile.toString(), SqlFiles.diskHash(recipeFile), report.resolve("reports").toString(),
                60, Instant.now().plusSeconds(60), true);
        Path store = report.resolve("scheduled-tasks.properties");
        var profiles = Map.of("reader", server.profile("master", READER, "reader"), "writer", server.profile(DATA, WRITER, "writer"));
        try (var tasks = newTasks(server, store, profiles)) {
            approve(tasks, server, task);
            execute(owner, "REVOKE INSERT ON dbo.children FROM " + WRITER);
            var blocked = tasks.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            equal(ScheduledTasks.RunOutcome.REVIEW_REQUIRED, blocked.outcome());
            equal("", blocked.artifact());
            equal("2", scalar(owner, "SELECT COUNT(*) FROM dbo.parents"));
            equal("2", scalar(owner, "SELECT COUNT(*) FROM dbo.children"));
        }
        var output = new ByteArrayOutputStream();
        try (var console = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            equal(1, AdisDbCli.run(new String[]{"task", "run", task.id()}, console, console));
        }
        var cli = Json.object(output.toString(StandardCharsets.UTF_8));
        equal("REVIEW_REQUIRED", cli.get("outcome"));
        require(String.valueOf(cli.get("review")).contains("INSERT · [" + DATA + "].[dbo].[children]"), "CLI lost the review cause");
        require(AuditLog.configured().entries().stream().anyMatch(entry -> entry.action().equals("SCHEDULED_MIGRATION")
                && entry.outcome().equals("REVIEW_INVALIDATED") && entry.scope().equals(DATA)
                && entry.fingerprint().equals(AuditLog.fingerprint(task.hash()))), "The invalidated review was not audited");
        String audit = Files.readString(report.resolve("audit-log.properties"));
        require(!audit.contains(System.getenv("ADISDB_QA_SQL_READ_PASSWORD"))
                && !audit.contains(System.getenv("ADISDB_QA_SQL_WRITE_PASSWORD")) && !audit.contains("guardado"),
                "The audit exposed credentials or data");
        try (var restarted = newTasks(server, store, profiles)) {
            require(restarted.requiresReview(task.id()) && !restarted.runNow(task.id()), "Restart lost the review gate");
            execute(owner, "GRANT INSERT ON dbo.children TO " + WRITER);
            approve(restarted, server, task);
            var copied = restarted.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            equal(ScheduledTasks.RunOutcome.SUCCEEDED, copied.outcome());
            equal(2L, ((Number) Json.object(Files.readString(Path.of(copied.artifact()))).get("inserted")).longValue());
            var repeat = restarted.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            equal(ScheduledTasks.RunOutcome.SUCCEEDED, repeat.outcome());
            equal(0L, ((Number) Json.object(Files.readString(Path.of(repeat.artifact()))).get("inserted")).longValue());
            equal("3", scalar(owner, "SELECT COUNT(*) FROM dbo.children c JOIN dbo.parents p ON p.id=c.parent_id"));
        }
        System.out.println("SQLSERVER_RUNNER: native logins, catalog selection, persistent pause, audit and CLI verified; repeat inserted 0");
    }

    private static ScheduledTasks newTasks(Server server, Path store, Map<String, ConnectionProfile> profiles) {
        return new ScheduledTasks(store, profiles::get,
                id -> server.password(id.endsWith(":destination") ? WRITER : READER), message -> {}, false);
    }

    private static void approve(ScheduledTasks tasks, Server server, ScheduledTasks.Task task) throws Exception {
        char[] read = server.password(READER);
        char[] write = server.password(WRITER);
        try {
            tasks.putMigration(task, tasks.reviewMigration(task, read, write));
        } finally {
            java.util.Arrays.fill(read, '\0');
            java.util.Arrays.fill(write, '\0');
        }
    }

    private static String review(Server server, RelatedMigrationRecipe recipe) throws Exception {
        try (var reader = server.open(DATA, READER, "reader"); var writer = server.open(recipe.namespace(), WRITER, "writer")) {
            RelatedTableMigration.startSourceSnapshot(reader);
            return ScheduledMigration.inspect(recipe, reader, writer).scope();
        }
    }

    private static void requireDeniedReview(Server server, RelatedMigrationRecipe recipe, String permission) throws Exception {
        try {
            review(server, recipe);
            throw new AssertionError("Review approved a missing " + permission);
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
            require(denied.getMessage().contains(permission), denied.getMessage());
        }
    }

    private static ScheduledMigration.Result run(Server server, RelatedMigrationRecipe recipe, String scope, Path report,
                                                  ScheduledMigration.WriteStart start) throws Exception {
        try (var reader = server.open(DATA, READER, "reader"); var writer = server.open(recipe.namespace(), WRITER, "writer")) {
            return ScheduledMigration.run(recipe, reader, writer, scope, report.resolve("checkpoints"), new SqlTransferControl(), start);
        }
    }

    private static void requireBlocked(Server server, RelatedMigrationRecipe recipe, String scope, Path report, String permission,
                                       Connection owner) throws Exception {
        requireBlocked(server, recipe, scope, report, permission, owner, 0);
    }

    private static void requireBlocked(Server server, RelatedMigrationRecipe recipe, String scope, Path report, String permission,
                                       Connection owner, int expectedRows) throws Exception {
        var starts = new AtomicInteger();
        SQLException failure = null;
        try {
            run(server, recipe, scope, report, ignored -> starts.incrementAndGet());
        } catch (SQLException e) {
            failure = e;
        }
        if (recipe.mode() == RelatedMigrationRecipe.Mode.CREATE) {
            equal("0", scalar(owner, "SELECT COUNT(*) FROM sys.tables WHERE name IN ('parents','children')"));
        } else {
            String parentRows = scalar(owner, "SELECT COUNT(*) FROM dbo.parents");
            String childRows = scalar(owner, "SELECT COUNT(*) FROM dbo.children");
            require(Integer.toString(expectedRows).equals(parentRows) && Integer.toString(expectedRows).equals(childRows),
                    "Expected " + expectedRows + " parents and children, found " + parentRows + " parents and " + childRows + " children");
        }
        equal(0, starts.get());
        require(failure instanceof ScheduledMigration.ReviewChanged && failure.getMessage().contains(permission),
                "Wrong review reason for " + permission + ": " + failure);
    }

    private static long inserted(ScheduledMigration.Result result) {
        return ((Number) result.report().get("inserted")).longValue();
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        return StoredObjectService.scalar(connection, sql);
    }

    private static void execute(Connection connection, String... steps) throws SQLException {
        try (var sql = connection.createStatement()) {
            for (String step : steps) sql.execute(step);
        }
    }

    private static void equal(Object expected, Object actual) {
        require(expected.equals(actual), "Expected [" + expected + "] got [" + actual + "]");
    }

    private static void require(boolean accepted, String message) {
        if (!accepted) throw new AssertionError(message);
    }

    private record Server(int port, String driver, boolean local) {
        ConnectionProfile profile(String database, String user, String id) {
            String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + database
                    + ";encrypt=false;loginTimeout=8";
            return new ConnectionProfile(id, id, ENGINE, "127.0.0.1", port, database, local ? "" : user, url,
                    ENGINE.driverClass(), driver, local ? AuthenticationMode.WINDOWS : AuthenticationMode.DATABASE,
                    SshConfig.disabled(), false);
        }

        char[] password(String user) {
            if (local) return new char[0];
            String variable = user.equals(READER) ? "ADISDB_QA_SQL_READ_PASSWORD"
                    : user.equals(WRITER) ? "ADISDB_QA_SQL_WRITE_PASSWORD" : "MSSQL_SA_PASSWORD";
            return System.getenv(variable).toCharArray();
        }

        JdbcSession open(String database, String user, String id) throws Exception {
            var session = JdbcSession.open(profile(database, user, id), password(user));
            if (local && !user.isEmpty()) {
                try {
                    execute(session.connection(), "EXECUTE AS USER = '" + user + "'");
                } catch (SQLException failure) {
                    try { session.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                    throw failure;
                }
            }
            return session;
        }
    }
}
