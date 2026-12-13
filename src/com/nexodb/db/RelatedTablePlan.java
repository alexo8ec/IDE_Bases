package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import static com.nexodb.util.I18n.tr;

/** Discovers all parents and, optionally, descendants of the selected table. */
public record RelatedTablePlan(List<Table> tables, List<ForeignKey> keys) {
    public RelatedTablePlan {
        tables = List.copyOf(tables);
        keys = List.copyOf(keys);
    }

    public record Table(String catalog, String schema, String name) {
        public Table {
            catalog = blankToNull(catalog);
            schema = blankToNull(schema);
            Objects.requireNonNull(name);
        }

        public SchemaItem item() { return new SchemaItem(SchemaItem.Kind.TABLE, catalog, schema, name, ""); }
        public String label() { return item().qualifiedName(); }
    }

    public record ForeignKey(Table child, Table parent, String name, int onDelete, int onUpdate,
                             int deferrability, List<ForeignKeyDefinition.ColumnPair> columns) {
        public ForeignKey { columns = List.copyOf(columns); }
    }

    private record KeyHead(Table parent, String name, int onDelete, int onUpdate, int deferrability) {}
    private record KeyPart(int group, KeyHead head) {}

    public static RelatedTablePlan read(JdbcSession source, SchemaItem seed, boolean includeDependents) throws SQLException {
        return read(source, List.of(seed), includeDependents);
    }

    public static RelatedTablePlan read(JdbcSession source, List<SchemaItem> seeds, boolean includeDependents) throws SQLException {
        return read(source, seeds, includeDependents, false);
    }

    static RelatedTablePlan readScheduled(JdbcSession source, SchemaItem seed, boolean includeDependents) throws SQLException {
        return read(source, List.of(seed), includeDependents,
                source.effectiveType() == DatabaseType.MARIADB || source.profile().type() == DatabaseType.ORACLE);
    }

    private static RelatedTablePlan read(JdbcSession source, List<SchemaItem> seeds, boolean includeDependents,
                                         boolean verifyVisibility) throws SQLException {
        if (seeds.isEmpty()) throw new SQLException(tr("Selecciona al menos una tabla."));
        Connection connection = source.connection();
        DatabaseType type = source.profile().type();
        DatabaseMetaData metadata = connection.getMetaData();
        Map<String, String> sqliteNames = type == DatabaseType.SQLITE ? sqliteTables(connection) : Map.of();
        var discovered = new HashSet<Table>();
        var checked = new HashSet<Table>();
        var work = new ArrayDeque<Table>();
        for (SchemaItem seed : seeds) {
            String catalog = seed.catalog();
            String schema = seed.schema();
            if (type == DatabaseType.SQLITE) {
                String scope = Objects.toString(blankToNull(catalog), Objects.toString(blankToNull(schema), "main"));
                if (!"main".equalsIgnoreCase(scope)) throw new SQLException(tr("Selecciona una tabla de la base principal de SQLite."));
                catalog = null;
                schema = null;
            } else if (type == DatabaseType.ORACLE) {
                catalog = null;
                if (blankToNull(schema) == null) schema = JdbcDatabaseContext.oracleSchema(connection);
            } else if ((type == DatabaseType.POSTGRESQL || type == DatabaseType.H2 || type == DatabaseType.SQLSERVER)
                    && catalog == null) catalog = connection.getCatalog();
            Table root = new Table(catalog, schema, sqliteNames.getOrDefault(seed.name().toLowerCase(Locale.ROOT), seed.name()));
            if (discovered.add(root)) work.add(root);
        }
        // Descend from the seed first, so including a lookup table does not pull in its unrelated consumers.
        if (includeDependents) {
            List<Table> children = new ArrayList<>();
            var queue = new ArrayDeque<>(work);
            Map<Table, List<Table>> sqliteChildren = type == DatabaseType.SQLITE ? sqliteChildren(connection, sqliteNames) : Map.of();
            while (!queue.isEmpty()) {
                Table parent = queue.remove();
                if (verifyVisibility && checked.add(parent)) ScheduledMigrationAccess.requireRelationVisibility(source, parent.item());
                List<Table> dependents = switch (type) {
                    case SQLITE -> sqliteChildren.getOrDefault(parent, List.of());
                    case ORACLE -> OracleKeyCatalog.exported(connection, parent);
                    default -> exported(metadata, parent);
                };
                for (Table child : dependents) {
                    if (discovered.add(child)) {
                        children.add(child);
                        queue.add(child);
                    }
                }
            }
            work.addAll(children);
        }
        var imported = new LinkedHashMap<Table, List<ForeignKey>>();
        while (!work.isEmpty()) {
            Table child = work.remove();
            if (verifyVisibility && checked.add(child)) ScheduledMigrationAccess.requireRelationVisibility(source, child.item());
            List<ForeignKey> outgoing = switch (type) {
                case SQLITE -> sqliteImported(connection, child, sqliteNames, true);
                case ORACLE -> OracleKeyCatalog.imported(connection, child);
                default -> imported(metadata, child);
            };
            imported.put(child, outgoing);
            for (ForeignKey key : outgoing) if (discovered.add(key.parent())) work.add(key.parent());
        }
        // Visit prerequisites before their consumers. Cycles are legal because keys are enforced after the load.
        List<Table> ordered = new ArrayList<>();
        var visited = new HashSet<Table>();
        for (Table table : imported.keySet()) order(table, imported, visited, ordered);
        return new RelatedTablePlan(ordered, ordered.stream().flatMap(table -> imported.get(table).stream()).toList());
    }

    private static void order(Table table, Map<Table, List<ForeignKey>> imported, HashSet<Table> visited,
                              List<Table> ordered) {
        if (!visited.add(table)) return;
        for (ForeignKey key : imported.get(table)) order(key.parent(), imported, visited, ordered);
        ordered.add(table);
    }

    private static List<Table> exported(DatabaseMetaData metadata, Table parent) throws SQLException {
        var tables = new ArrayList<Table>();
        try (var rows = metadata.getExportedKeys(parent.catalog(), parent.schema(), parent.name())) {
            while (rows.next()) tables.add(table(rows, "FK", parent));
        }
        tables.sort(Comparator.comparing(Table::label));
        return tables;
    }

    static List<ForeignKey> checkpointTargetKeys(JdbcSession target, String namespace, String name) throws SQLException {
        Connection connection = target.connection();
        if (target.profile().type() == DatabaseType.ORACLE)
            return OracleKeyCatalog.imported(connection, new Table(null, namespace, name));
        if (target.profile().type() == DatabaseType.SQLSERVER) {
            return imported(connection.getMetaData(), new Table(namespace, "dbo", name));
        }
        var names = sqliteTables(connection);
        String actual = names.getOrDefault(name.toLowerCase(Locale.ROOT), name);
        return sqliteImported(connection, new Table(null, null, actual), names, true);
    }

    static List<ForeignKey> copyTargetKeys(JdbcSession target, SchemaItem item) throws SQLException {
        var connection = target.connection();
        if (target.profile().type() == DatabaseType.ORACLE) {
            String schema = blankToNull(item.schema());
            if (schema == null) schema = JdbcDatabaseContext.oracleSchema(connection);
            return OracleKeyCatalog.imported(connection, new Table(null, schema, item.name()));
        }
        if (target.profile().type() == DatabaseType.SQLITE) {
            var names = sqliteTables(connection);
            String name = names.getOrDefault(item.name().toLowerCase(Locale.ROOT), item.name());
            return sqliteImported(connection, new Table(null, null, name), names, true);
        }
        return imported(connection.getMetaData(), new Table(item.catalog(), item.schema(), item.name()));
    }

    private static Map<String, String> sqliteTables(Connection connection) throws SQLException {
        var tables = new LinkedHashMap<String, String>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT name FROM main.sqlite_schema WHERE type='table' ORDER BY name")) {
            while (rows.next()) {
                String name = rows.getString(1);
                if (!name.startsWith("sqlite_")) tables.put(name.toLowerCase(Locale.ROOT), name);
            }
        }
        return tables;
    }

    private static Map<Table, List<Table>> sqliteChildren(Connection connection, Map<String, String> names) throws SQLException {
        var children = new LinkedHashMap<Table, List<Table>>();
        for (String name : names.values()) {
            var table = new Table(null, null, name);
            for (ForeignKey key : sqliteImported(connection, table, names, false)) {
                children.computeIfAbsent(key.parent(), ignored -> new ArrayList<>()).add(table);
            }
        }
        return children;
    }

    // SQLite's JDBC driver does not report deferrability from the actual table definition.
    private static List<ForeignKey> sqliteImported(Connection connection, Table child, Map<String, String> names,
                                                   boolean validate) throws SQLException {
        if (validate) {
            try (var sql = connection.prepareStatement("SELECT sql FROM main.sqlite_schema WHERE type='table' AND name=?")) {
                sql.setString(1, child.name());
                try (var rows = sql.executeQuery()) {
                    if (rows.next() && rows.getString(1) != null) {
                        var tokens = QueryEditSupport.tokenize(rows.getString(1));
                        for (int i = 0; i < tokens.size(); i++) {
                            if (tokens.get(i).keyword("DEFERRABLE") && (i == 0 || !tokens.get(i - 1).keyword("NOT"))) {
                                throw new SQLException(tr("La migración aún no puede conservar claves foráneas diferibles de SQLite: ")
                                        + child.label());
                            }
                        }
                    }
                }
            }
        }
        var headers = new TreeMap<Integer, KeyHead>();
        var columns = new TreeMap<Integer, TreeMap<Integer, ForeignKeyDefinition.ColumnPair>>();
        try (var query = connection.createStatement();
             var rows = query.executeQuery("PRAGMA main.foreign_key_list(" + IndexTransfer.quoted(child.name(), "\"") + ")")) {
            while (rows.next()) {
                int id = rows.getInt("id");
                String parentName = rows.getString("table");
                var parent = new Table(null, null, names.getOrDefault(parentName.toLowerCase(Locale.ROOT), parentName));
                headers.put(id, new KeyHead(parent, null, sqliteAction(rows.getString("on_delete")),
                        sqliteAction(rows.getString("on_update")), DatabaseMetaData.importedKeyNotDeferrable));
                columns.computeIfAbsent(id, ignored -> new TreeMap<>()).put(rows.getInt("seq"),
                        new ForeignKeyDefinition.ColumnPair(rows.getString("from"), rows.getString("to")));
            }
        }
        var keys = new ArrayList<ForeignKey>();
        for (var entry : headers.entrySet()) {
            KeyHead head = entry.getValue();
            var parts = new ArrayList<ForeignKeyDefinition.ColumnPair>();
            for (var column : columns.get(entry.getKey()).entrySet()) {
                var pair = column.getValue();
                if (validate && blankToNull(pair.referenced()) == null) {
                    var primary = primaryKeys(connection.getMetaData(), head.parent());
                    if (column.getKey() >= primary.size()) throw new SQLException(tr("No se pudo resolver la clave primaria de ") + head.parent().label());
                    pair = new ForeignKeyDefinition.ColumnPair(pair.local(), primary.get(column.getKey()));
                }
                parts.add(pair);
            }
            keys.add(new ForeignKey(child, head.parent(), null, head.onDelete(), head.onUpdate(), head.deferrability(), parts));
        }
        return keys;
    }

    private static int sqliteAction(String action) throws SQLException {
        return switch (action) {
            case "NO ACTION" -> DatabaseMetaData.importedKeyNoAction;
            case "RESTRICT" -> DatabaseMetaData.importedKeyRestrict;
            case "CASCADE" -> DatabaseMetaData.importedKeyCascade;
            case "SET NULL" -> DatabaseMetaData.importedKeySetNull;
            case "SET DEFAULT" -> DatabaseMetaData.importedKeySetDefault;
            default -> throw new SQLException(tr("Acción referencial no reconocida: ") + action);
        };
    }

    private static List<ForeignKey> imported(DatabaseMetaData metadata, Table child) throws SQLException {
        var grouped = new LinkedHashMap<KeyPart, TreeMap<Integer, ForeignKeyDefinition.ColumnPair>>();
        var unnamed = new LinkedHashMap<KeyHead, Integer>();
        var parentKeys = new LinkedHashMap<Table, List<String>>();
        try (var rows = metadata.getImportedKeys(child.catalog(), child.schema(), child.name())) {
            while (rows.next()) {
                Table parent = table(rows, "PK", child);
                var head = new KeyHead(parent, blankToNull(rows.getString("FK_NAME")),
                        rows.getInt("DELETE_RULE"), rows.getInt("UPDATE_RULE"), rows.getInt("DEFERRABILITY"));
                int sequence = rows.getInt("KEY_SEQ");
                int group = head.name() == null
                        ? unnamed.merge(head, 1, (count, one) -> sequence <= 1 ? count + 1 : count) : 0;
                var parts = grouped.computeIfAbsent(new KeyPart(group, head), ignored -> new TreeMap<>());
                var pair = new ForeignKeyDefinition.ColumnPair(rows.getString("FKCOLUMN_NAME"), rows.getString("PKCOLUMN_NAME"));
                if (parts.putIfAbsent(sequence, pair) != null)
                    throw new SQLException(tr("El controlador no distingue las claves foráneas de ") + child.label());
            }
        }
        var keys = new ArrayList<ForeignKey>();
        for (var entry : grouped.entrySet()) {
            KeyHead head = entry.getKey().head();
            var pairs = new ArrayList<ForeignKeyDefinition.ColumnPair>();
            for (var column : entry.getValue().entrySet()) {
                var pair = column.getValue();
                if (blankToNull(pair.referenced()) == null) {
                    List<String> primary = parentKeys.get(head.parent());
                    if (primary == null) {
                        primary = primaryKeys(metadata, head.parent());
                        parentKeys.put(head.parent(), primary);
                    }
                    int offset = column.getKey() - entry.getValue().firstKey();
                    if (offset < primary.size()) pair = new ForeignKeyDefinition.ColumnPair(pair.local(), primary.get(offset));
                }
                if (blankToNull(pair.local()) == null || blankToNull(pair.referenced()) == null)
                    throw new SQLException(tr("No se pudieron leer las columnas de la clave foránea de ") + child.label());
                pairs.add(pair);
            }
            keys.add(new ForeignKey(child, head.parent(), head.name(), head.onDelete(), head.onUpdate(),
                    head.deferrability(), pairs));
        }
        return keys;
    }

    private static List<String> primaryKeys(DatabaseMetaData metadata, Table table) throws SQLException {
        var columns = new TreeMap<Integer, String>();
        try (var rows = metadata.getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            while (rows.next()) columns.put(rows.getInt("KEY_SEQ"), rows.getString("COLUMN_NAME"));
        }
        return List.copyOf(columns.values());
    }

    private static Table table(ResultSet rows, String side, Table fallback) throws SQLException {
        return new Table(Objects.toString(blankToNull(rows.getString(side + "TABLE_CAT")), fallback.catalog()),
                Objects.toString(blankToNull(rows.getString(side + "TABLE_SCHEM")), fallback.schema()),
                rows.getString(side + "TABLE_NAME"));
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
}
