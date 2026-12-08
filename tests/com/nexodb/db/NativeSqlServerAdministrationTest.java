package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public final class NativeSqlServerAdministrationTest {
    private static final String DATABASE = "adisdb_administration";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        require(port > 1024 && port != 1433 && args[1].matches("[0-9a-f]{32}"), "A disposable SQL Server instance is required");
        String admin = System.getenv("MSSQL_SA_PASSWORD");
        String operator = System.getenv("ADISDB_AGENT_OPERATOR_PASSWORD");
        String restricted = System.getenv("ADISDB_AGENT_READER_PASSWORD");
        require(operator.matches("QA1[0-9a-f]{32}") && restricted.matches("QA1[0-9a-f]{32}"), "Missing fixture passwords");
        try (var root = open(port, "master", "sa", admin, args[2]); var bootstrap = root.connection().createStatement()) {
            require(args[1].equals(scalar(bootstrap, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    && scalar(bootstrap, "SELECT CONVERT(varchar(80),SERVERPROPERTY('Edition'))").contains("Developer"),
                    "Refusing a SQL Server outside the fixture");
            bootstrap.execute("CREATE DATABASE " + DATABASE);
            bootstrap.execute("CREATE LOGIN qa_agent_operator WITH PASSWORD = '" + operator + "'");
            bootstrap.execute("CREATE LOGIN qa_limited_reader WITH PASSWORD = '" + restricted + "'");
            bootstrap.execute("CREATE USER qa_agent_operator FOR LOGIN qa_agent_operator");
            bootstrap.execute("CREATE USER qa_limited_reader FOR LOGIN qa_limited_reader");
            root.connection().setCatalog("msdb");
            bootstrap.execute("CREATE USER qa_agent_operator FOR LOGIN qa_agent_operator");
            bootstrap.execute("ALTER ROLE SQLAgentOperatorRole ADD MEMBER qa_agent_operator");
            bootstrap.execute("CREATE USER qa_limited_reader FOR LOGIN qa_limited_reader");
            root.connection().setCatalog(DATABASE);
            bootstrap.execute("CREATE USER qa_agent_operator FOR LOGIN qa_agent_operator");
            bootstrap.execute("CREATE USER qa_limited_reader FOR LOGIN qa_limited_reader");
            bootstrap.execute("GRANT VIEW DATABASE PERFORMANCE STATE TO qa_limited_reader");
        }
        try (var owner = open(port, DATABASE, "sa", admin, args[2]);
             var worker = open(port, DATABASE, "qa_agent_operator", operator, args[2]);
             var reader = open(port, DATABASE, "qa_limited_reader", restricted, args[2]);
             var sql = owner.connection().createStatement()) {
            verifyStore(reader, sql);
            verifySynchronization(owner, worker, admin, operator, sql);
            verifyAgent(worker, reader, sql);
        }
    }

    private static void verifySynchronization(JdbcSession owner, JdbcSession writer, String admin, String operator,
                                               Statement sql) throws Exception {
        sql.execute("CREATE SCHEMA destination");
        sql.execute("CREATE TABLE dbo.source_data(id int PRIMARY KEY, message nvarchar(50))");
        sql.execute("INSERT INTO dbo.source_data VALUES (1,N'nuevo ñ'),(2,N'insertar')");
        sql.execute("CREATE TABLE destination.data(id int PRIMARY KEY, message nvarchar(50) CHECK (message <> N'inválido'))");
        sql.execute("INSERT INTO destination.data VALUES (1,N'antes'),(3,N'quedar')");
        sql.execute("GRANT SELECT, INSERT, UPDATE ON destination.data TO qa_agent_operator");
        var recipe = new DataComparison.Recipe(new DataComparison.Source(owner.profile().id(), DATABASE, "dbo", "source_data", ""),
                new DataComparison.Source(writer.profile().id(), DATABASE, "destination", "data", ""), List.of(
                        new DataComparison.Column("id", "id", true), new DataComparison.Column("message", "message", false)), 12, false);
        Path folder = Files.createTempDirectory("adisdb-sqlserver-sync-");
        Path file = folder.resolve("mapping.json");
        recipe.save(file);
        var profiles = Map.of(owner.profile().id(), owner.profile(), writer.profile().id(), writer.profile());
        var task = new ScheduledTasks.Task("qa-server-sync", "SQL Server reviewed task", owner.profile().id(), DATABASE,
                ScheduledTasks.Kind.SYNCHRONIZATION, file.toString(), SqlFiles.diskHash(file),
                folder.resolve("reports").toString(), 0, Instant.now().minusSeconds(1), true);
        try (var scheduler = new ScheduledTasks(folder.resolve("tasks.properties"), profiles::get,
                key -> (key.endsWith(":destination") ? operator : admin).toCharArray(), ignored -> {}, false)) {
            scheduler.putSynchronization(task, scheduler.reviewSynchronization(task, admin.toCharArray(), operator.toCharArray()));
            require(scheduler.runDue() == 1 && scheduler.awaitIdle(Duration.ofSeconds(24)), "SQL Server task did not finish");
            var result = scheduler.state(task.id());
            require("nuevo ñ".equals(scalar(sql, "SELECT message FROM destination.data WHERE id=1"))
                    && "insertar".equals(scalar(sql, "SELECT message FROM destination.data WHERE id=2"))
                    && "quedar".equals(scalar(sql, "SELECT message FROM destination.data WHERE id=3")), result.status());
            var report = Json.object(Files.readString(Path.of(result.output())));
            require(((Number) report.get("inserted")).intValue() == 1 && ((Number) report.get("updated")).intValue() == 1,
                    "Wrong reviewed write counts");
        }
        System.out.println("SQL Server reviewed synchronization: OK (scheduled INSERT, UPDATE and no deletion)");
    }

    private static void verifyStore(JdbcSession reader, Statement sql) throws Exception {
        sql.execute("ALTER DATABASE " + DATABASE + " SET QUERY_STORE = ON (OPERATION_MODE=READ_WRITE,QUERY_CAPTURE_MODE=ALL)");
        sql.execute("CREATE TABLE dbo.plan_sample (id int PRIMARY KEY, seek_column int NOT NULL, payload varchar(60))");
        sql.execute("""
                WITH seq AS (SELECT TOP(10000) ROW_NUMBER() OVER(ORDER BY (SELECT NULL)) AS n FROM sys.all_objects a CROSS JOIN sys.all_objects b)
                INSERT INTO dbo.plan_sample SELECT n, n, REPLICATE('QA',25) FROM seq
                """);
        String select = "SELECT payload AS adisdb_server_qs_marker FROM dbo.plan_sample WHERE seek_column=42";
        for (int i = 0; i < 3; i++) require(scalar(sql, select).startsWith("QA"), "Missing seeded data");
        sql.execute("EXEC sys.sp_query_store_flush_db");
        sql.execute("CREATE INDEX adisdb_server_lookup ON dbo.plan_sample(seek_column) INCLUDE(payload)");
        for (int i = 0; i < 3; i++) require(scalar(sql, select).startsWith("QA"), "Missing indexed data");
        sql.execute("EXEC sys.sp_query_store_flush_db");
        long id = Long.parseLong(scalar(sql, "SELECT COALESCE((SELECT TOP(1) CONVERT(varchar(20),q.query_id)"
                + " FROM sys.query_store_query q JOIN sys.query_store_query_text t ON t.query_text_id=q.query_text_id"
                + " WHERE CHARINDEX(CONCAT('adisdb_server_', 'qs_marker'),t.query_sql_text)>0 ORDER BY q.query_id DESC),"
                + " (SELECT CONCAT(actual_state_desc, '/', readonly_reason) FROM sys.database_query_store_options))"));
        var snapshot = SqlServerQueryStore.inspect(reader, 24, 100);
        require(DATABASE.equals(snapshot.scope().database()) && "qa_limited_reader".equals(snapshot.scope().user()),
                "Query Store substituted an identity");
        var plans = SqlServerQueryStore.planActivity(reader, snapshot.scope(), id, 24);
        require(plans.size() == 2 && plans.get(0).meanLogicalReads() < plans.get(1).meanLogicalReads(), "The restricted reader did not see both native plans: " + plans);
        var pair = SqlServerQueryStore.archivedPlans(reader, snapshot.scope(), id, plans.get(1).planId(), plans.get(0).planId());
        var comparison = HistoricalPlanComparison.compare(QueryPlan.parse(DatabaseType.SQLSERVER, pair.baseline().xml(), false, 0),
                QueryPlan.parse(DatabaseType.SQLSERVER, pair.comparison().xml(), false, 0));
        require(comparison.differences().stream().anyMatch(diff -> diff.comparison() != null
                && diff.comparison().object().contains("adisdb_server_lookup")), "Missing the new access path");
        try (var limited = reader.connection().createStatement()) {
            try {
                limited.executeQuery("SELECT * FROM dbo.plan_sample").close();
                throw new AssertionError("The Query Store reader unexpectedly had table access");
            } catch (SQLException expected) { require(expected.getErrorCode() == 229, expected.toString()); }
        }
        reader.connection().setCatalog("master");
        try {
            try {
                SqlServerQueryStore.capturedSql(reader, snapshot.scope(), id);
                throw new AssertionError("A query from a different catalog was accepted");
            } catch (SQLException expected) { require(expected.getMessage().contains("Cambió la base"), expected.toString()); }
        } finally { reader.connection().setCatalog(DATABASE); }
        System.out.println("SQL Server Developer Query Store: OK (two native plans, least privilege, metrics and catalog guard)");
    }

    private static void verifyAgent(JdbcSession worker, JdbcSession restricted, Statement sql) throws Exception {
        sql.execute("CREATE TABLE dbo.job_events (id int NOT NULL)");
        sql.execute("GRANT INSERT ON dbo.job_events TO qa_agent_operator");
        createJob(sql, "adisdb qa job", "INSERT INTO dbo.job_events VALUES (1)");
        createJob(sql, "adisdb qa stop", "WAITFOR DELAY '00:00:25'; INSERT INTO dbo.job_events VALUES (2)");
        var before = SqlServerAgent.inspect(worker);
        var selected = job(before, "adisdb qa job");
        SqlServerAgent.apply(worker, SqlServerAgent.review(before, selected, SqlServerAgent.Action.DISABLE));
        try {
            SqlServerAgent.apply(worker, SqlServerAgent.review(before, selected, SqlServerAgent.Action.START));
            throw new AssertionError("The removed approval remained valid");
        } catch (SQLException expected) { require(expected.getMessage().contains("Cambió el trabajo"), expected.toString()); }
        execute(worker, "adisdb qa job", SqlServerAgent.Action.ENABLE);
        execute(worker, "adisdb qa job", SqlServerAgent.Action.START);
        var end = Instant.now().plusSeconds(45);
        while (Instant.now().isBefore(end) && !"1".equals(scalar(sql, "SELECT COUNT(*) FROM dbo.job_events WHERE id=1"))) Thread.sleep(500);
        require("1".equals(scalar(sql, "SELECT COUNT(*) FROM dbo.job_events WHERE id=1")), "The Agent job did not execute");
        while (Instant.now().isBefore(end) && SqlServerAgent.history(worker, before.scope(), selected.id()).stream()
                .noneMatch(entry -> entry.step() == 0 && entry.outcome() == 1)) Thread.sleep(500);
        require(SqlServerAgent.history(worker, before.scope(), selected.id()).stream().anyMatch(entry -> entry.step() == 0 && entry.outcome() == 1),
                "The successful outcome did not appear in Agent history");
        execute(worker, "adisdb qa stop", SqlServerAgent.Action.START);
        end = Instant.now().plusSeconds(12);
        while (Instant.now().isBefore(end) && job(SqlServerAgent.inspect(worker), "adisdb qa stop").activity() == 4) Thread.sleep(500);
        execute(worker, "adisdb qa stop", SqlServerAgent.Action.STOP);
        require("0".equals(scalar(sql, "SELECT COUNT(*) FROM dbo.job_events WHERE id=2")), "The canceled job wrote a row");
        try {
            require(SqlServerAgent.inspect(restricted).jobs().isEmpty(), "A login outside the Agent roles read jobs");
        } catch (SQLException denied) { require(denied.getErrorCode() == 229 || denied.getErrorCode() == 916, denied.toString()); }
        System.out.println("SQL Server Agent: OK (restricted operator, stale approval, enable/disable, start/stop and successful history)");
    }

    private static void createJob(Statement sql, String job, String command) throws SQLException {
        sql.execute("EXEC msdb.dbo.sp_add_job @job_name=N'" + job + "', @owner_login_name=N'qa_agent_operator'");
        sql.execute("EXEC msdb.dbo.sp_add_jobstep @job_name=N'" + job + "', @step_name=N'fixture', @subsystem=N'TSQL',"
                + " @database_name=N'" + DATABASE + "', @command=N'" + command.replace("'", "''") + "'");
        sql.execute("EXEC msdb.dbo.sp_add_jobserver @job_name=N'" + job + "', @server_name=N'(LOCAL)'");
    }

    private static void execute(JdbcSession session, String name, SqlServerAgent.Action action) throws Exception {
        var current = SqlServerAgent.inspect(session);
        SqlServerAgent.apply(session, SqlServerAgent.review(current, job(current, name), action));
    }

    private static SqlServerAgent.Job job(SqlServerAgent.Inventory inventory, String name) {
        return inventory.jobs().stream().filter(item -> name.equals(item.name())).findFirst().orElseThrow();
    }

    private static JdbcSession open(int port, String database, String user, String secret, String driver) throws Exception {
        var profile = new ConnectionProfile(user + database, "SQL Server fixture", DatabaseType.SQLSERVER,
                "127.0.0.1", port, database, user, "jdbc:sqlserver://127.0.0.1:" + port
                + ";databaseName=" + database + ";encrypt=false;loginTimeout=8", DatabaseType.SQLSERVER.driverClass(), driver, false);
        return JdbcSession.open(profile, secret.toCharArray());
    }

    private static String scalar(Statement sql, String query) throws SQLException {
        try (var rows = sql.executeQuery(query)) {
            require(rows.next(), "Expected a fixture row");
            return rows.getString(1);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
