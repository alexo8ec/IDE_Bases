package com.nexodb.db;

import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Reads visible columns from the effective schema path, without running the editor's SQL. */
final class PostgresColumnCatalog implements SqlColumnCatalog {
    private static final int MAX_COMPLETION_RELATIONS = 64;
    private static final String COLUMN_QUERY = """
            WITH scope AS (SELECT ?::pg_catalog.text[] AS captured_path),
            requested AS (
                SELECT * FROM pg_catalog.jsonb_to_recordset(?::pg_catalog.jsonb)
                    AS input(position pg_catalog.int4, database_name pg_catalog.text,
                             namespace_name pg_catalog.text, relation_name pg_catalog.text)
            ), relations AS (
                SELECT q.position, found.oid, found.namespace_id
                FROM requested q CROSS JOIN scope
                CROSS JOIN LATERAL (
                    SELECT c.oid, n.oid AS namespace_id
                    FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n
                        ON n.oid OPERATOR(pg_catalog.=) c.relnamespace
                    WHERE c.relname OPERATOR(pg_catalog.=) q.relation_name::pg_catalog.name
                      AND CASE WHEN q.namespace_name IS NULL THEN
                          CASE WHEN scope.captured_path IS NULL THEN pg_catalog.pg_table_is_visible(c.oid)
                            ELSE n.nspname::pg_catalog.text OPERATOR(pg_catalog.=) ANY(scope.captured_path) END
                        WHEN q.namespace_name OPERATOR(pg_catalog.=) 'pg_temp' THEN
                          scope.captured_path IS NULL AND n.oid OPERATOR(pg_catalog.=) pg_catalog.pg_my_temp_schema()
                        ELSE n.nspname OPERATOR(pg_catalog.=) q.namespace_name::pg_catalog.name END
                    ORDER BY pg_catalog.array_position(scope.captured_path, n.nspname::pg_catalog.text)
                    LIMIT 1
                ) found
                WHERE q.database_name IS NULL OR q.database_name::pg_catalog.name
                    OPERATOR(pg_catalog.=) pg_catalog.current_database()
            ), candidates AS (
                SELECT r.position, a.attnum, a.attname, a.atttypid,
                    pg_catalog.has_schema_privilege(r.namespace_id, 'USAGE')
                      AND pg_catalog.has_column_privilege(r.oid, a.attnum, ?::pg_catalog.text) AS visible
                FROM relations r JOIN pg_catalog.pg_attribute a ON a.attrelid OPERATOR(pg_catalog.=) r.oid
                CROSS JOIN scope
                WHERE a.attnum OPERATOR(pg_catalog.>) 0 AND NOT a.attisdropped
                  AND NOT pg_catalog.pg_is_other_temp_schema(r.namespace_id)
                  AND (scope.captured_path IS NULL OR r.namespace_id
                       OPERATOR(pg_catalog.<>) pg_catalog.pg_my_temp_schema())
            )
            SELECT position, CASE WHEN visible THEN attname END,
                CASE WHEN visible THEN atttypid::pg_catalog.int8 END
            FROM candidates ORDER BY position, attnum
            """;


    private final JdbcSession session;
    private final PostgresRoutineSignatures.ReadContext context;

    PostgresColumnCatalog(JdbcSession session, PostgresRoutineSignatures.ReadContext context) {
        this.session = session;
        this.context = context;
    }

    @Override public Columns columns(Source source, Access access, String database) throws SQLException {
        return read(List.of(source), access).getOrDefault(source, Columns.UNKNOWN);
    }

    static Map<Source, Columns> forCompletion(JdbcSession session, List<Source> sources, Access access) throws SQLException {
        if (session.queryInProgress() || Thread.currentThread().isInterrupted()) return Map.of();
        var relations = sources.stream().filter(source -> source.projection() == null)
                .distinct().limit(MAX_COMPLETION_RELATIONS).toList();
        if (relations.isEmpty()) return Map.of();
        synchronized (session.connection()) {
            if (Thread.currentThread().isInterrupted() || !session.getAutoCommit()) return Map.of();
            return new PostgresColumnCatalog(session, null).read(relations, access);
        }
    }

    private Map<Source, Columns> read(List<Source> sources, Access access) throws SQLException {
        var requests = new ArrayList<Map<String, Object>>();
        for (int position = 0; position < sources.size(); position++) {
            var parts = sources.get(position).parts().stream()
                    .map(token -> SqlCompletionScope.identifierKey(token, DatabaseType.POSTGRESQL)).toList();
            if (parts.isEmpty() || parts.size() > 3) continue;
            var request = new HashMap<String, Object>();
            request.put("position", position);
            request.put("relation_name", parts.get(parts.size() - 1));
            if (parts.size() > 1) request.put("namespace_name", parts.get(parts.size() - 2));
            if (parts.size() == 3) request.put("database_name", parts.get(0));
            requests.add(request);
        }
        if (requests.isEmpty()) return Map.of();
        var connection = session.connection();
        synchronized (connection) {
            var schemas = context == null ? null : connection.createArrayOf("text", context.searchPath().toArray(String[]::new));
            try (var statement = connection.prepareStatement(COLUMN_QUERY)) {
                statement.setQueryTimeout(5);
                if (schemas == null) statement.setNull(1, Types.ARRAY);
                else statement.setArray(1, schemas);
                statement.setString(2, Json.stringify(requests));
                statement.setString(3, access.name());
                try (var result = statement.executeQuery()) {
                    var visible = new HashMap<Source, List<SqlColumnCompletion.CatalogColumn>>();
                    var restricted = new HashSet<Source>();
                    while (result.next()) {
                        var source = sources.get(result.getInt(1));
                        String name = result.getString(2);
                        if (name != null) {
                            visible.computeIfAbsent(source, ignored -> new ArrayList<>())
                                    .add(new SqlColumnCompletion.CatalogColumn(name, jdbcType(result.getLong(3))));
                        } else {
                            restricted.add(source);
                        }
                    }
                    var catalogs = new HashMap<Source, Columns>();
                    visible.forEach((source, columns) -> catalogs.put(source, new Columns(List.copyOf(columns), !restricted.contains(source))));
                    return catalogs;
                }
            } finally {
                if (schemas != null) schemas.free();
            }
        }
    }

    private static int jdbcType(long oid) {
        // Only infer types used in the inspector's conservative comparison checks.
        return switch ((int) oid) {
            case 16 -> Types.BOOLEAN;
            case 20 -> Types.BIGINT;
            case 21 -> Types.SMALLINT;
            case 23 -> Types.INTEGER;
            case 700 -> Types.REAL;
            case 701 -> Types.DOUBLE;
            case 1700 -> Types.NUMERIC;
            default -> Types.OTHER;
        };
    }
}
