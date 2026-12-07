package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Reads the lock wait graph PostgreSQL exposes for the connected database. */
public final class PostgresLockMonitor {
    public record Edge(int waitingPid, int blockingPid, String waitingRole, String blockingRole,
                       String waitEvent, Long queryAgeMillis) {}

    public record Snapshot(String database, String role, Instant sampledAt, boolean allSessionsVisible,
                           boolean capped, List<Edge> edges) {
        public Snapshot { edges = List.copyOf(edges); }
    }

    private static final int MAX_WAITERS = 100;
    private static final int MAX_EDGES = 250;
    private static final String LOCKS = """
            WITH waiting AS (
                SELECT pid, usename, wait_event, query_start, count(*) OVER () AS visible_waits
                FROM pg_catalog.pg_stat_activity
                WHERE datname = pg_catalog.current_database() AND wait_event_type = 'Lock'
                ORDER BY query_start NULLS LAST, pid
                LIMIT ?
            )
            SELECT waiting.pid, blockers.pid, waiting.usename, blocking.usename, waiting.wait_event,
                   CASE WHEN waiting.query_start IS NOT NULL
                        THEN greatest(0, extract(epoch FROM (pg_catalog.statement_timestamp() - waiting.query_start)) * 1000)::bigint
                   END,
                   waiting.visible_waits
            FROM waiting
            CROSS JOIN LATERAL (
                SELECT DISTINCT pid FROM pg_catalog.unnest(pg_catalog.pg_blocking_pids(waiting.pid)) AS ids(pid)
            ) blockers
            LEFT JOIN pg_catalog.pg_stat_activity blocking
              ON blocking.pid = blockers.pid AND blocking.datname = pg_catalog.current_database()
            ORDER BY waiting.query_start NULLS LAST, waiting.pid, blockers.pid
            LIMIT ?
            """;

    private PostgresLockMonitor() {}

    public static Snapshot inspect(JdbcSession origin, SqlTransferControl control) throws Exception {
        if (origin.profile().type() != DatabaseType.POSTGRESQL) {
            throw new IllegalArgumentException("PostgreSQL is required");
        }
        if (origin.queryInProgress()) throw new SQLException("The selected PostgreSQL session is busy", "HY010");
        control.check();
        var context = PostgresRoutineSignatures.readContext(origin);
        try (var session = origin.openAuxiliary(true)) {
            control.check();
            var active = PostgresRoutineSignatures.readContext(session);
            if (!active.database().equals(context.database()) || !active.role().equals(context.role())) {
                throw new SQLException(tr("La lectura auxiliar no comparte la base o el rol activo de PostgreSQL."), "42501");
            }
            var connection = session.connection();
            try (var pin = ManagedConnection.pin(connection);
                 var identity = connection.prepareStatement("""
                         SELECT pg_catalog.statement_timestamp(), pg_catalog.pg_has_role(current_user, 'pg_read_all_stats', 'USAGE')
                         """);
                 var statement = connection.prepareStatement(LOCKS)) {
                identity.setQueryTimeout(5);
                statement.setQueryTimeout(5);
                Instant sampled;
                boolean full;
                control.active(identity);
                try (var rows = identity.executeQuery()) {
                    if (!rows.next()) throw new SQLException("Missing lock report context");
                    sampled = rows.getObject(1, OffsetDateTime.class).toInstant();
                    full = rows.getBoolean(2);
                }
                statement.setInt(1, MAX_WAITERS);
                statement.setInt(2, MAX_EDGES + 1);
                var edges = new ArrayList<Edge>();
                boolean capped = false;
                control.active(statement);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        if (edges.size() == MAX_EDGES) {
                            capped = true;
                            break;
                        }
                        capped |= rows.getLong(7) > MAX_WAITERS;
                        edges.add(new Edge(rows.getInt(1), rows.getInt(2), rows.getString(3), rows.getString(4),
                                rows.getString(5), rows.getObject(6, Long.class)));
                    }
                }
                return new Snapshot(active.database(), active.role(), sampled, full, capped, edges);
            } finally {
                control.active(null);
            }
        }
    }
}
