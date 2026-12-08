package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Operates SQL Server Agent jobs through msdb's role-aware procedures. */
public final class SqlServerAgent {
    public record Scope(String server, String originalLogin, String login) {}
    public record Job(UUID id, String name, boolean enabled, int activity, int lastOutcome, String modified) {}
    public record Inventory(Scope scope, List<Job> jobs) {
        public Inventory { jobs = List.copyOf(jobs); }
    }
    public record History(int step, String name, int date, int time, int duration, int outcome, String message) {}
    public enum Action { START, STOP, ENABLE, DISABLE }
    public record Review(Scope scope, Job job, Action action) {}

    private SqlServerAgent() {}

    public static Inventory inspect(JdbcSession origin) throws Exception {
        requireSqlServer(origin);
        try (var reader = origin.openAuxiliary(true)) {
            Scope scope = scope(reader.connection());
            requireScope(origin.connection(), scope);
            return new Inventory(scope, jobs(reader.connection(), null));
        }
    }

    public static List<History> history(JdbcSession origin, Scope reviewedScope, UUID job) throws Exception {
        requireSqlServer(origin);
        requireScope(origin.connection(), reviewedScope);
        try (var reader = origin.openAuxiliary(true)) {
            var connection = reader.connection();
            requireScope(connection, reviewedScope);
            var result = new ArrayList<History>();
            try (var statement = connection.prepareStatement("EXEC msdb.dbo.sp_help_jobhistory @job_id = ?, @mode = 'FULL'")) {
                statement.setString(1, job.toString());
                statement.setMaxRows(200);
                statement.setQueryTimeout(15);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) result.add(new History(rows.getInt("step_id"), rows.getString("step_name"),
                            rows.getInt("run_date"), rows.getInt("run_time"), rows.getInt("run_duration"),
                            rows.getInt("run_status"), rows.getString("message")));
                }
            }
            return List.copyOf(result);
        }
    }

    public static Review review(Inventory inventory, Job job, Action action) {
        if (!inventory.jobs().contains(job) || action == null) throw new IllegalArgumentException("Selecciona un trabajo de Agent.");
        if (action == Action.START && job.activity() != 4 || action == Action.STOP && job.activity() == 4
                || action == Action.ENABLE && job.enabled() || action == Action.DISABLE && !job.enabled())
            throw new IllegalArgumentException("El estado del trabajo no admite esa acción.");
        return new Review(inventory.scope(), job, action);
    }

    public static void apply(JdbcSession origin, Review review) throws Exception {
        requireSqlServer(origin);
        if (origin.profile().readOnly() || origin.getReadOnly()) throw new SQLException("La conexión es de solo lectura.");
        requireScope(origin.connection(), review.scope());
        try (var writer = origin.openAuxiliary(false); var pin = ManagedConnection.pin(writer.connection())) {
            var connection = writer.connection();
            requireScope(connection, review.scope());
            var live = jobs(connection, review.job().id());
            if (live.size() != 1 || !live.get(0).equals(review.job()))
                throw new SQLException("Cambió el trabajo de Agent. Actualiza y revisa de nuevo.");
            review(new Inventory(review.scope(), live), live.get(0), review.action());
            String sql = switch (review.action()) {
                case START -> "EXEC msdb.dbo.sp_start_job @job_id = ?";
                case STOP -> "EXEC msdb.dbo.sp_stop_job @job_id = ?";
                case ENABLE, DISABLE -> "EXEC msdb.dbo.sp_update_job @job_id = ?, @enabled = ?";
            };
            var audit = AuditLog.configured();
            String action = "SQL_SERVER_AGENT_" + review.action();
            audit.record(action, origin.profile().name(), "msdb", "APPROVED", review.job().id().toString());
            try (var statement = connection.prepareStatement(sql)) {
                statement.setString(1, review.job().id().toString());
                if (review.action() == Action.ENABLE || review.action() == Action.DISABLE)
                    statement.setBoolean(2, review.action() == Action.ENABLE);
                statement.setQueryTimeout(20);
                statement.execute();
                audit.record(action, origin.profile().name(), "msdb", "REQUESTED", review.job().id().toString());
            } catch (SQLException failure) {
                audit.record(action, origin.profile().name(), "msdb", "UNCONFIRMED", review.job().id().toString());
                throw failure;
            }
        }
    }

    private static List<Job> jobs(Connection connection, UUID job) throws SQLException {
        var result = new ArrayList<Job>();
        String sql = "EXEC msdb.dbo.sp_help_job @job_aspect = 'JOB'" + (job == null ? "" : ", @job_id = ?");
        try (var statement = connection.prepareStatement(sql)) {
            if (job != null) statement.setString(1, job.toString());
            statement.setMaxRows(1000);
            statement.setQueryTimeout(15);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) result.add(new Job(UUID.fromString(rows.getString("job_id")), rows.getString("name"),
                        rows.getBoolean("enabled"), rows.getInt("current_execution_status"), rows.getInt("last_run_outcome"),
                        rows.getString("date_modified")));
            }
        }
        return result;
    }

    private static void requireScope(Connection connection, Scope expected) throws SQLException {
        if (!scope(connection).equals(expected)) throw new SQLException("Cambió el servidor o la cuenta de SQL Server Agent.");
    }

    private static Scope scope(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT CAST(SERVERPROPERTY('ServerName') AS nvarchar(128)), ORIGINAL_LOGIN(),"
                    + " SUSER_SNAME(), CAST(SERVERPROPERTY('EngineEdition') AS int)")) {
                if (!rows.next() || rows.getInt(4) == 4) throw new SQLException("SQL Server Agent requiere una edición de servidor compatible.");
                return new Scope(rows.getString(1), rows.getString(2), rows.getString(3));
            }
        }
    }

    private static void requireSqlServer(JdbcSession session) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER) throw new SQLException("Activa una conexión SQL Server.");
    }
}
