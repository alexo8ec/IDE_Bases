package com.nexodb.db;

import com.nexodb.db.ForeignKeyDefinition.ColumnPair;
import com.nexodb.db.RelatedTablePlan.ForeignKey;
import com.nexodb.db.RelatedTablePlan.Table;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.nexodb.util.I18n.tr;

/** Oracle's JDBC metadata misses references to unique constraints and their initial timing. */
final class OracleKeyCatalog {
    static final String RELATIONS = """
            SELECT fk.owner AS fk_owner, fk.table_name AS fk_table, fk.constraint_name AS fk_name,
                   pk.owner AS pk_db, pk.table_name AS pk_table, fc.column_name AS fk_column,
                   pc.column_name AS pk_column, fc.position AS seq, fk.delete_rule AS on_delete,
                   'NO ACTION' AS on_update, fk.deferrable, fk.deferred, fk.status, fk.validated
            FROM SYS.ALL_CONSTRAINTS fk
            JOIN SYS.ALL_CONS_COLUMNS fc
                ON fc.owner = fk.owner AND fc.constraint_name = fk.constraint_name
            JOIN SYS.ALL_CONSTRAINTS pk
                ON pk.owner = fk.r_owner AND pk.constraint_name = fk.r_constraint_name
                AND pk.constraint_type IN ('P', 'U')
            JOIN SYS.ALL_CONS_COLUMNS pc
                ON pc.owner = pk.owner AND pc.constraint_name = pk.constraint_name AND pc.position = fc.position
            WHERE fk.constraint_type = 'R'
            """;

    record UniqueKey(String name, int timing, String indexName, List<String> columns) {
        UniqueKey { columns = List.copyOf(columns); }

        List<Object> facts() {
            return List.of(name, timing, indexName, columns);
        }
    }

    private record ForeignHeader(String name, String owner, String referenced, int delete, int timing) {}
    private record ReferencedKey(Table table, List<String> columns) {}
    private record UniqueHeader(String name, int timing, String indexName) {}

    static final class Unverified extends SQLException {
        Unverified(String message) { super(message); }
    }

    private OracleKeyCatalog() {}

    static List<ForeignKey> imported(Connection connection, Table child) throws SQLException {
        var headers = new ArrayList<ForeignHeader>();
        try (var sql = connection.prepareStatement("""
                SELECT constraint_name, r_owner, r_constraint_name, delete_rule, deferrable, deferred, status, validated
                FROM SYS.ALL_CONSTRAINTS WHERE owner = ? AND table_name = ? AND constraint_type = 'R'
                ORDER BY constraint_name
                """)) {
            bind(sql, child);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    String name = rows.getString(1);
                    requireValidated(rows, child, name);
                    headers.add(new ForeignHeader(name, rows.getString(2), rows.getString(3),
                            deleteRule(rows.getString(4)), timing(rows)));
                }
            }
        }
        if (headers.isEmpty()) return List.of();
        var local = columnsByConstraint(connection, child);
        var result = new ArrayList<ForeignKey>();
        var parents = new LinkedHashMap<List<String>, ReferencedKey>();
        // Bound each side of the relationship before combining metadata. Joining the dictionary views can be slow.
        try (var parent = connection.prepareStatement("""
                SELECT table_name FROM SYS.ALL_CONSTRAINTS
                WHERE owner = ? AND constraint_name = ? AND constraint_type IN ('P', 'U')
                """);
             var columns = connection.prepareStatement("""
                SELECT column_name FROM SYS.ALL_CONS_COLUMNS
                WHERE owner = ? AND constraint_name = ? ORDER BY position
                """)) {
            for (var key : headers) {
                if (key.owner() == null || key.referenced() == null)
                    throw problem(child, key.name(), tr("No se pudo leer la clave referenciada en Oracle."));
                var identity = List.of(key.owner(), key.referenced());
                ReferencedKey target = parents.get(identity);
                if (target == null) {
                    target = referenced(parent, columns, child, key);
                    parents.put(identity, target);
                }
                List<String> fields = local.getOrDefault(key.name(), List.of());
                if (fields.isEmpty() || fields.size() != target.columns().size()
                        || fields.contains(null) || target.columns().contains(null))
                    throw problem(child, key.name(), tr("No se pudieron leer las columnas de la restricción."));
                var pairs = new ArrayList<ColumnPair>(fields.size());
                for (int index = 0; index < fields.size(); index++) {
                    pairs.add(new ColumnPair(fields.get(index), target.columns().get(index)));
                }
                result.add(new ForeignKey(child, target.table(), key.name(), key.delete(),
                        DatabaseMetaData.importedKeyNoAction, key.timing(), pairs));
            }
        }
        return result;
    }

    private static ReferencedKey referenced(PreparedStatement parent, PreparedStatement columns, Table child,
                                            ForeignHeader key) throws SQLException {
        String table;
        bind(parent, key.owner(), key.referenced());
        try (var rows = parent.executeQuery()) {
            if (!rows.next()) throw problem(child, key.name(), tr("No se pudo leer la clave referenciada en Oracle."));
            table = rows.getString(1);
        }
        var fields = new ArrayList<String>();
        bind(columns, key.owner(), key.referenced());
        try (var rows = columns.executeQuery()) {
            while (rows.next()) fields.add(rows.getString(1));
        }
        return new ReferencedKey(new Table(null, key.owner(), table), fields);
    }

    static List<Table> exported(Connection connection, Table parent) throws SQLException {
        var constraints = new ArrayList<String>();
        try (var sql = connection.prepareStatement("""
                SELECT constraint_name FROM SYS.ALL_CONSTRAINTS
                WHERE owner = ? AND table_name = ? AND constraint_type IN ('P', 'U')
                """)) {
            bind(sql, parent);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) constraints.add(rows.getString(1));
            }
        }
        if (constraints.isEmpty()) return List.of();
        var children = new HashSet<Table>();
        try (var sql = connection.prepareStatement("""
                SELECT owner, table_name FROM SYS.ALL_CONSTRAINTS
                WHERE r_owner = ? AND r_constraint_name = ? AND constraint_type = 'R'
                """)) {
            for (String name : constraints) {
                bind(sql, parent.schema(), name);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) children.add(new Table(null, rows.getString(1), rows.getString(2)));
                }
            }
        }
        return children.stream().sorted(Comparator.comparing(Table::schema).thenComparing(Table::name)).toList();
    }

    static List<UniqueKey> unique(Connection connection, Table table) throws SQLException {
        var headers = new ArrayList<UniqueHeader>();
        try (var sql = connection.prepareStatement("""
                SELECT u.constraint_name, u.deferrable, u.deferred, u.status, u.validated,
                       u.index_owner, u.index_name
                FROM SYS.ALL_CONSTRAINTS u
                WHERE u.owner = ? AND u.table_name = ? AND u.constraint_type = 'U'
                ORDER BY u.constraint_name
                """)) {
            bind(sql, table);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    String name = rows.getString("constraint_name");
                    requireValidated(rows, table, name);
                    String indexOwner = rows.getString("index_owner"), index = rows.getString("index_name");
                    String qualified = indexOwner == null || index == null ? "" :
                            IndexTransfer.quoted(indexOwner, "\"") + "." + IndexTransfer.quoted(index, "\"");
                    headers.add(new UniqueHeader(name, timing(rows), qualified));
                }
            }
        }
        if (headers.isEmpty()) return List.of();
        var columns = columnsByConstraint(connection, table);
        var result = new ArrayList<UniqueKey>();
        for (var key : headers) {
            var fields = columns.getOrDefault(key.name(), List.of());
            if (fields.isEmpty() || fields.contains(null))
                throw problem(table, key.name(), tr("No se pudieron leer las columnas de la restricción."));
            result.add(new UniqueKey(key.name(), key.timing(), key.indexName(), fields));
        }
        return result;
    }

    static List<String> tableFacts(Connection connection, Table table) throws SQLException {
        var facts = new ArrayList<String>();
        try (var sql = connection.prepareStatement("""
                SELECT object_id FROM SYS.ALL_OBJECTS
                WHERE owner = ? AND object_name = ? AND object_type = 'TABLE' AND subobject_name IS NULL
                """)) {
            bind(sql, table);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new Unverified(tr("No se pudo identificar la tabla Oracle.") + " " + table.label());
                facts.add("object_id=" + rows.getString(1));
            }
        }
        var fields = columnsByConstraint(connection, table);
        try (var sql = connection.prepareStatement("""
                SELECT constraint_name, constraint_type, status, validated, deferrable, deferred,
                       r_owner, r_constraint_name, delete_rule
                FROM SYS.ALL_CONSTRAINTS WHERE owner = ? AND table_name = ? AND constraint_type IN ('P', 'U', 'R')
                ORDER BY constraint_name
                """)) {
            bind(sql, table);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    var attributes = new ArrayList<String>(9);
                    for (int index = 1; index <= 9; index++) attributes.add(rows.getString(index));
                    facts.add(com.nexodb.util.Json.stringify(List.of(attributes, fields.getOrDefault(rows.getString(1), List.of()))));
                }
            }
        }
        return facts;
    }

    private static Map<String, List<String>> columnsByConstraint(Connection connection, Table table) throws SQLException {
        var columns = new LinkedHashMap<String, List<String>>();
        try (var sql = connection.prepareStatement("""
                SELECT constraint_name, column_name FROM SYS.ALL_CONS_COLUMNS
                WHERE owner = ? AND table_name = ? ORDER BY constraint_name, position
                """)) {
            bind(sql, table);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) columns.computeIfAbsent(rows.getString(1), ignored -> new ArrayList<>()).add(rows.getString(2));
            }
        }
        return columns;
    }

    private static void bind(PreparedStatement sql, Table table) throws SQLException {
        bind(sql, table.schema(), table.name());
    }

    private static void bind(PreparedStatement sql, String owner, String name) throws SQLException {
        sql.setQueryTimeout(15);
        sql.setString(1, owner);
        sql.setString(2, name);
    }

    private static int timing(ResultSet rows) throws SQLException {
        if (!"DEFERRABLE".equals(rows.getString("deferrable"))) return DatabaseMetaData.importedKeyNotDeferrable;
        return "DEFERRED".equals(rows.getString("deferred"))
                ? DatabaseMetaData.importedKeyInitiallyDeferred : DatabaseMetaData.importedKeyInitiallyImmediate;
    }

    private static int deleteRule(String action) throws SQLException {
        return switch (action) {
            case "NO ACTION" -> DatabaseMetaData.importedKeyNoAction;
            case "CASCADE" -> DatabaseMetaData.importedKeyCascade;
            case "SET NULL" -> DatabaseMetaData.importedKeySetNull;
            default -> throw new SQLException(tr("Regla de borrado Oracle no reconocida: ") + action);
        };
    }

    private static void requireValidated(ResultSet rows, Table table, String key) throws SQLException {
        if (!"ENABLED".equals(rows.getString("status")) || !"VALIDATED".equals(rows.getString("validated")))
            throw problem(table, key, tr("La migración requiere restricciones de Oracle habilitadas y validadas."));
    }

    private static Unverified problem(Table table, String key, String message) {
        return new Unverified(message + " " + table.label() + " · " + key);
    }
}
