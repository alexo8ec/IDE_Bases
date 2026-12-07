package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Per-database Query Store diagnostics using a dedicated read-only connection. */
public final class SqlServerQueryStore {
    public record Scope(String database, String login, String user) {}
    public record Options(String actualState, String desiredState, long usedMegabytes, long limitMegabytes,
                          int readOnlyReason) {}
    public record Metric(long queryId, long executions, int plans, double totalDurationMillis,
                         double meanDurationMillis, double totalCpuMillis, OffsetDateTime lastExecution) {}
    public record Snapshot(Scope scope, Options options, List<Metric> metrics) {
        public Snapshot { metrics = List.copyOf(metrics); }
    }
    public record CapturedPlan(long planId, String statement, String xml) {}
    public record PlanActivity(long planId, long executions, double meanDurationMillis, double meanCpuMillis,
                               double meanLogicalReads, OffsetDateTime lastExecution, boolean forced, boolean readable) {}
    public record PlanPair(CapturedPlan baseline, CapturedPlan comparison) {}

    private static final String OPTIONS_SQL = """
            SELECT actual_state_desc, desired_state_desc, current_storage_size_mb,
                   max_storage_size_mb, readonly_reason
            FROM sys.database_query_store_options
            """;
    private static final String RUNTIME_SQL = """
            SELECT TOP (?) plans.query_id,
                   SUM(CONVERT(bigint, runtime.count_executions)) AS executions,
                   COUNT(DISTINCT plans.plan_id) AS plans,
                   SUM(runtime.avg_duration * CONVERT(float, runtime.count_executions)) / 1000.0 AS duration_ms,
                   SUM(runtime.avg_cpu_time * CONVERT(float, runtime.count_executions)) / 1000.0 AS cpu_ms,
                   MAX(runtime.last_execution_time) AS last_execution
            FROM sys.query_store_runtime_stats AS runtime
            JOIN sys.query_store_plan AS plans ON plans.plan_id = runtime.plan_id
            WHERE runtime.last_execution_time >= DATEADD(hour, ?, SYSDATETIMEOFFSET())
              AND runtime.execution_type = 0
            GROUP BY plans.query_id
            ORDER BY duration_ms DESC, plans.query_id
            """;
    private static final String TEXT_SQL = """
            SELECT CASE WHEN query_text.is_part_of_encrypted_module = 0 AND query_text.has_restricted_text = 0
                        THEN LEFT(query_text.query_sql_text, 20000) END
            FROM sys.query_store_query AS query
            JOIN sys.query_store_query_text AS query_text ON query_text.query_text_id = query.query_text_id
            WHERE query.query_id = ?
            """;
    private static final String PLAN_SQL = """
            SELECT TOP (1) history_plan.plan_id, LEFT(query_text.query_sql_text, 20000),
                   CASE WHEN DATALENGTH(history_plan.query_plan) <= 4194304 THEN history_plan.query_plan END
            FROM sys.query_store_plan AS history_plan
            JOIN sys.query_store_query AS query ON query.query_id = history_plan.query_id
            JOIN sys.query_store_query_text AS query_text ON query_text.query_text_id = query.query_text_id
            WHERE history_plan.query_id = ?
              AND query_text.is_part_of_encrypted_module = 0 AND query_text.has_restricted_text = 0
              AND history_plan.query_plan IS NOT NULL
            ORDER BY history_plan.last_execution_time DESC, history_plan.plan_id DESC
            """;
    private static final String PLAN_ACTIVITY_SQL = """
            WITH activity AS (
                SELECT runtime.plan_id, SUM(CONVERT(bigint, runtime.count_executions)) AS executions,
                       SUM(runtime.avg_duration * CONVERT(float, runtime.count_executions)) AS duration,
                       SUM(runtime.avg_cpu_time * CONVERT(float, runtime.count_executions)) AS cpu,
                       SUM(runtime.avg_logical_io_reads * CONVERT(float, runtime.count_executions)) AS reads,
                       MAX(runtime.last_execution_time) AS last_execution
                FROM sys.query_store_runtime_stats AS runtime
                JOIN sys.query_store_plan AS archived ON archived.plan_id = runtime.plan_id
                WHERE archived.query_id = ? AND runtime.execution_type = 0
                  AND runtime.last_execution_time >= DATEADD(hour, ?, SYSDATETIMEOFFSET())
                GROUP BY runtime.plan_id
            )
            SELECT TOP (100) archived.plan_id, activity.executions,
                   activity.duration / NULLIF(activity.executions, 0) / 1000.0,
                   activity.cpu / NULLIF(activity.executions, 0) / 1000.0,
                   activity.reads / NULLIF(activity.executions, 0),
                   activity.last_execution, archived.is_forced_plan,
                   CONVERT(bit, CASE WHEN DATALENGTH(archived.query_plan) BETWEEN 2 AND 4194304 THEN 1 ELSE 0 END)
            FROM activity
            JOIN sys.query_store_plan AS archived ON archived.plan_id = activity.plan_id
            JOIN sys.query_store_query AS query ON archived.query_id = query.query_id
            JOIN sys.query_store_query_text AS query_text ON query.query_text_id = query_text.query_text_id
            WHERE query_text.is_part_of_encrypted_module = 0 AND query_text.has_restricted_text = 0
            ORDER BY activity.last_execution DESC, archived.plan_id DESC
            """;
    private static final String PLAN_PAIR_SQL = """
            SELECT archived.plan_id, LEFT(query_text.query_sql_text, 20000), archived.query_plan
            FROM sys.query_store_plan AS archived
            JOIN sys.query_store_query AS query ON archived.query_id = query.query_id
            JOIN sys.query_store_query_text AS query_text ON query.query_text_id = query_text.query_text_id
            WHERE archived.query_id = ? AND archived.plan_id IN (?, ?)
              AND query_text.is_part_of_encrypted_module = 0 AND query_text.has_restricted_text = 0
              AND DATALENGTH(archived.query_plan) BETWEEN 2 AND 4194304
            """;

    private SqlServerQueryStore() {}

    public static Snapshot inspect(JdbcSession origin, int hours, int limit) throws Exception {
        if (hours < 1 || hours > 168 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid Query Store window or limit");
        }
        return read(origin, null, (connection, scope) -> {
            Options options;
            try (var statement = connection.prepareStatement(OPTIONS_SQL)) {
                statement.setQueryTimeout(8);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new SQLException(tr("La base no expone opciones de Query Store."));
                    options = new Options(rows.getString(1), rows.getString(2), rows.getLong(3), rows.getLong(4),
                            rows.getInt(5));
                }
            }
            var metrics = new ArrayList<Metric>();
            if ("READ_WRITE".equals(options.actualState()) || "READ_ONLY".equals(options.actualState())) {
                try (var statement = connection.prepareStatement(RUNTIME_SQL)) {
                    statement.setQueryTimeout(12);
                    statement.setInt(1, limit);
                    statement.setInt(2, -hours);
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) {
                            long executions = rows.getLong(2);
                            double duration = rows.getDouble(4);
                            metrics.add(new Metric(rows.getLong(1), executions, rows.getInt(3), duration,
                                    executions == 0 ? 0 : duration / executions, rows.getDouble(5),
                                    rows.getObject(6, OffsetDateTime.class)));
                        }
                    }
                }
            }
            return new Snapshot(scope, options, metrics);
        });
    }

    public static String capturedSql(JdbcSession origin, Scope required, long queryId) throws Exception {
        if (required == null || queryId < 1) throw new IllegalArgumentException("Invalid Query Store selection");
        return read(origin, required, (connection, scope) -> {
            try (var statement = connection.prepareStatement(TEXT_SQL)) {
                statement.setQueryTimeout(8);
                statement.setLong(1, queryId);
                try (var rows = statement.executeQuery()) {
                    return rows.next() ? rows.getString(1) : null;
                }
            }
        });
    }

    public static CapturedPlan latestPlan(JdbcSession origin, Scope required, long queryId) throws Exception {
        if (required == null || queryId < 1) throw new IllegalArgumentException("Invalid Query Store selection");
        return read(origin, required, (connection, scope) -> {
            try (var statement = connection.prepareStatement(PLAN_SQL)) {
                statement.setQueryTimeout(10);
                statement.setLong(1, queryId);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) return null;
                    String xml = rows.getString(3);
                    return xml == null || xml.isBlank() ? null : new CapturedPlan(rows.getLong(1), rows.getString(2), xml);
                }
            }
        });
    }

    public static List<PlanActivity> planActivity(JdbcSession origin, Scope required, long queryId, int hours) throws Exception {
        if (required == null || queryId < 1 || hours < 1 || hours > 168) {
            throw new IllegalArgumentException("Invalid Query Store selection or window");
        }
        return read(origin, required, (connection, scope) -> {
            var plans = new ArrayList<PlanActivity>();
            try (var statement = connection.prepareStatement(PLAN_ACTIVITY_SQL)) {
                statement.setQueryTimeout(12);
                statement.setLong(1, queryId);
                statement.setInt(2, -hours);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        plans.add(new PlanActivity(rows.getLong(1), rows.getLong(2), rows.getDouble(3), rows.getDouble(4),
                                rows.getDouble(5), rows.getObject(6, OffsetDateTime.class), rows.getBoolean(7), rows.getBoolean(8)));
                    }
                }
            }
            return List.copyOf(plans);
        });
    }

    public static PlanPair archivedPlans(JdbcSession origin, Scope required, long queryId, long baseline, long comparison)
            throws Exception {
        if (required == null || queryId < 1 || baseline < 1 || comparison < 1 || baseline == comparison) {
            throw new IllegalArgumentException("Invalid Query Store plan pair");
        }
        return read(origin, required, (connection, scope) -> {
            CapturedPlan first = null;
            CapturedPlan second = null;
            try (var statement = connection.prepareStatement(PLAN_PAIR_SQL)) {
                statement.setQueryTimeout(12);
                statement.setLong(1, queryId);
                statement.setLong(2, baseline);
                statement.setLong(3, comparison);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        var plan = new CapturedPlan(rows.getLong(1), rows.getString(2), rows.getString(3));
                        if (plan.planId() == baseline) first = plan;
                        else if (plan.planId() == comparison) second = plan;
                    }
                }
            }
            if (first == null || second == null) {
                throw new SQLException(tr("Uno de los planes ya no está disponible para esta consulta."));
            }
            return new PlanPair(first, second);
        });
    }

    private interface Reader<T> {
        T run(Connection connection, Scope scope) throws SQLException;
    }

    private static <T> T read(JdbcSession origin, Scope required, Reader<T> reader) throws Exception {
        if (origin.profile().type() != DatabaseType.SQLSERVER) {
            throw new SQLException(tr("Query Store requiere SQL Server."));
        }
        Scope scope = currentScope(origin.connection());
        if (required != null && !required.equals(scope)) throw scopeChanged();
        try (var auxiliary = origin.openAuxiliary(true)) {
            JdbcDatabaseContext.selectTaskTarget(auxiliary, scope.database());
            var connection = auxiliary.connection();
            if (!scope.equals(currentScope(connection))) {
                throw new SQLException(tr("La conexión auxiliar de Query Store tiene otro usuario efectivo."));
            }
            T result = reader.run(connection, scope);
            if (!scope.equals(currentScope(origin.connection()))) throw scopeChanged();
            return result;
        }
    }

    private static Scope currentScope(Connection connection) throws SQLException {
        synchronized (connection) {
            try (var statement = connection.prepareStatement("SELECT DB_NAME(), SUSER_SNAME(), USER_NAME()")) {
                statement.setQueryTimeout(5);
                try (var rows = statement.executeQuery()) {
                    if (rows.next() && rows.getString(1) != null && rows.getString(2) != null && rows.getString(3) != null) {
                        return new Scope(rows.getString(1), rows.getString(2), rows.getString(3));
                    }
                    throw new SQLException(tr("No se pudo identificar la base y el usuario efectivos para Query Store."));
                }
            }
        }
    }

    private static SQLException scopeChanged() {
        return new SQLException(tr("Cambió la base o el usuario. Actualiza Query Store antes de continuar."));
    }
}
