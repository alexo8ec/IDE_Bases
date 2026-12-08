package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** SQL Server catalog checks and naming for reviewed row synchronization. */
final class SqlServerRowSynchronization {
    private SqlServerRowSynchronization() {}

    static String qualified(DataComparison.Source table) {
        return JdbcDatabaseContext.quote(table.schema(), DatabaseType.SQLSERVER) + "."
                + JdbcDatabaseContext.quote(table.table(), DatabaseType.SQLSERVER);
    }

    static boolean hasMappedKey(Connection connection, DataComparison.Recipe recipe) throws SQLException {
        var keys = new HashSet<String>();
        try (var query = statement(connection, recipe.target(), """
                SELECT c.name FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
                JOIN sys.indexes i ON i.object_id=t.object_id AND i.is_primary_key=1 AND i.is_disabled=0
                JOIN sys.index_columns k ON k.object_id=t.object_id AND k.index_id=i.index_id AND k.key_ordinal>0
                JOIN sys.columns c ON c.object_id=t.object_id AND c.column_id=k.column_id
                WHERE s.name=? AND t.name=? AND t.temporal_type=0 AND t.is_memory_optimized=0 AND t.is_filetable=0
                  AND NOT EXISTS (SELECT 1 FROM sys.security_predicates p WHERE p.target_object_id=t.object_id)
                """)) {
            try (var rows = query.executeQuery()) { while (rows.next()) keys.add(rows.getString(1)); }
        }
        return keys.equals(new HashSet<>(recipe.columns().stream().filter(DataComparison.Column::key)
                .map(DataComparison.Column::target).toList()));
    }

    static String definition(Connection connection, DataComparison.Source table) throws SQLException {
        var facts = new ArrayList<List<String>>();
        try (var query = statement(connection, table, """
                SELECT t.object_id, CONVERT(nvarchar(40),t.modify_date,126), t.temporal_type,
                       t.is_memory_optimized, t.is_filetable, t.schema_id, o.object_id, o.type,
                       CONVERT(nvarchar(40),o.modify_date,126), OBJECT_DEFINITION(o.object_id),
                       CASE WHEN EXISTS (SELECT 1 FROM sys.security_predicates p WHERE p.target_object_id=t.object_id) THEN 1 ELSE 0 END
                FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
                LEFT JOIN sys.objects o ON o.parent_object_id=t.object_id
                WHERE s.name=? AND t.name=? ORDER BY o.object_id
                """)) {
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    if (rows.getInt(3) != 0 || rows.getBoolean(4) || rows.getBoolean(5) || rows.getBoolean(11))
                        throw new SQLException("La sincronización revisada requiere una tabla SQL Server sin historial ni políticas por fila.");
                    var definition = new ArrayList<String>();
                    for (int i = 1; i <= 11; i++) definition.add(rows.getString(i));
                    facts.add(definition);
                }
            }
        }
        if (facts.isEmpty()) throw new SQLException("La tabla SQL Server no aparece en el catálogo de la conexión.");
        return Json.stringify(facts);
    }

    static boolean constraintsEnabled(Connection connection, DataComparison.Source table) throws SQLException {
        try (var query = statement(connection, table, """
                SELECT CASE WHEN EXISTS(SELECT 1 FROM sys.foreign_keys f WHERE f.parent_object_id=t.object_id AND f.is_disabled=1)
                  OR EXISTS(SELECT 1 FROM sys.check_constraints c WHERE c.parent_object_id=t.object_id AND c.is_disabled=1)
                  THEN 0 ELSE 1 END
                FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id WHERE s.name=? AND t.name=?
                """)) {
            try (var rows = query.executeQuery()) { return rows.next() && rows.getBoolean(1); }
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
