package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashSet;

/** Catalog checks for a reviewed write to a regular PostgreSQL table. */
final class PostgresRowSynchronization {
    private PostgresRowSynchronization() {}

    static String qualified(DataComparison.Source table) {
        return JdbcDatabaseContext.quote(table.schema(), DatabaseType.POSTGRESQL) + "."
                + JdbcDatabaseContext.quote(table.table(), DatabaseType.POSTGRESQL);
    }

    static boolean hasMappedKey(Connection connection, DataComparison.Recipe recipe) throws SQLException {
        var keys = new HashSet<String>();
        try (var query = statement(connection, recipe.target(), """
                SELECT a.attname FROM pg_catalog.pg_class c
                JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                JOIN pg_catalog.pg_index i ON i.indrelid = c.oid
                CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY AS k(number, position)
                JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = k.number
                WHERE n.nspname = ? AND c.relname = ? AND c.relkind = 'r'
                  AND NOT c.relrowsecurity AND NOT c.relispartition AND NOT c.relhasrules
                  AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_inherits WHERE inhparent = c.oid OR inhrelid = c.oid)
                  AND i.indisprimary AND i.indisvalid AND i.indimmediate AND k.position <= i.indnkeyatts
                """)) {
            try (var rows = query.executeQuery()) { while (rows.next()) keys.add(rows.getString(1)); }
        }
        return keys.equals(new HashSet<>(recipe.columns().stream().filter(DataComparison.Column::key)
                .map(DataComparison.Column::target).toList()));
    }

    static String definition(Connection connection, DataComparison.Source table) throws SQLException {
        try (var query = statement(connection, table, """
                SELECT pg_catalog.jsonb_build_array(c.oid, c.relowner, c.relkind, c.relrowsecurity,
                    c.relacl, c.relhasrules, c.relispartition,
                    ARRAY(SELECT pg_catalog.jsonb_build_array(a.attname, a.atttypid, a.atttypmod, a.attnotnull,
                        a.attidentity, a.attgenerated, a.attcollation, a.attacl, pg_catalog.pg_get_expr(d.adbin, d.adrelid))
                        FROM pg_catalog.pg_attribute a
                        LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
                        WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum),
                    ARRAY(SELECT pg_catalog.jsonb_build_array(k.conname, k.convalidated, pg_catalog.pg_get_constraintdef(k.oid))
                        FROM pg_catalog.pg_constraint k WHERE k.conrelid = c.oid ORDER BY k.conname),
                    ARRAY(SELECT pg_catalog.jsonb_build_array(t.tgenabled, pg_catalog.pg_get_triggerdef(t.oid),
                        CASE WHEN t.tgisinternal THEN NULL ELSE pg_catalog.pg_get_functiondef(t.tgfoid) END)
                        FROM pg_catalog.pg_trigger t WHERE t.tgrelid = c.oid ORDER BY t.tgname),
                    ARRAY(SELECT pg_catalog.pg_get_indexdef(i.indexrelid) FROM pg_catalog.pg_index i
                        WHERE i.indrelid = c.oid ORDER BY i.indexrelid))
                FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND c.relname = ? AND c.relkind = 'r' AND NOT c.relrowsecurity
                  AND NOT c.relispartition AND NOT c.relhasrules
                  AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_inherits WHERE inhparent = c.oid OR inhrelid = c.oid)
                """)) {
            try (var row = query.executeQuery()) {
                if (!row.next()) throw new SQLException("Selecciona una tabla PostgreSQL simple sin reglas ni políticas de fila.");
                return row.getString(1);
            }
        }
    }

    private static PreparedStatement statement(Connection connection, DataComparison.Source table, String sql) throws SQLException {
        var query = connection.prepareStatement(sql);
        try {
            query.setQueryTimeout(15);
            query.setString(1, table.schema());
            query.setString(2, table.table());
            return query;
        } catch (SQLException error) {
            try { query.close(); } catch (SQLException closing) { error.addSuppressed(closing); }
            throw error;
        }
    }
}
