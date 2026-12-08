package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Aggregated statement metrics for one MySQL or MariaDB database. */
public final class MysqlStatementPerformance {
    public record Digest(String query, long executions, double totalMillis, double averageMillis,
                         long rowsExamined, long noIndex, long noGoodIndex, long errors) {}
    public record Report(String database, List<Digest> statements, boolean capped) {}
    private static final int MAX_ROWS = 100;

    private MysqlStatementPerformance() {}

    public static Report inspect(JdbcSession origin, String database) throws Exception {
        var engine = origin.profile().type();
        if (engine != DatabaseType.MYSQL && engine != DatabaseType.MARIADB)
            throw new SQLException("El informe requiere MySQL o MariaDB.");
        if (database == null || database.isBlank()) throw new SQLException("Selecciona una base en el explorador.");
        try (var lease = origin.borrowReadOnly(10_000)) {
            var connection = lease.session().connection();
            try (var status = connection.createStatement()) {
                status.setQueryTimeout(8);
                try (var rows = status.executeQuery("SELECT @@performance_schema")) {
                    if (!rows.next() || !rows.getBoolean(1))
                        throw new SQLException("Performance Schema está desactivado en este servidor.");
                }
            }
            try (var sql = connection.prepareStatement("""
                    SELECT DIGEST_TEXT, COUNT_STAR, SUM_TIMER_WAIT / 1000000000.0, AVG_TIMER_WAIT / 1000000000.0,
                           SUM_ROWS_EXAMINED, SUM_NO_INDEX_USED, SUM_NO_GOOD_INDEX_USED, SUM_ERRORS
                    FROM performance_schema.events_statements_summary_by_digest
                    WHERE SCHEMA_NAME = ? AND DIGEST IS NOT NULL AND COUNT_STAR > 0
                    ORDER BY SUM_TIMER_WAIT DESC, DIGEST LIMIT 101
                    """)) {
                sql.setQueryTimeout(10);
                sql.setString(1, database);
                var result = new ArrayList<Digest>();
                boolean capped;
                try (var rows = sql.executeQuery()) {
                    while (result.size() < MAX_ROWS && rows.next()) {
                        result.add(new Digest(rows.getString(1), rows.getLong(2), rows.getDouble(3), rows.getDouble(4),
                                rows.getLong(5), rows.getLong(6), rows.getLong(7), rows.getLong(8)));
                    }
                    capped = result.size() == MAX_ROWS && rows.next();
                }
                return new Report(database, List.copyOf(result), capped);
            }
        }
    }
}
