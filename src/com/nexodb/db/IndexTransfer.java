package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.DatabaseMetaData;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Transfers portable column indexes and supported native definitions while a copied table is still unpublished. */
public final class IndexTransfer {
    private record Key(String column, String direction, int prefixLength) {}
    private record OracleIndexColumn(String index, boolean unique, String column, int position, String order,
                                     String type, String status, String visibility) {}
    private static final class Index {
        final boolean unique;
        final Map<Integer, Key> keys = new TreeMap<>();
        boolean portable = true;
        String nativeDefinition;
        String indexType = "";
        String filter;
        final List<String> included = new ArrayList<>();
        Index(boolean unique) { this.unique = unique; }
    }

    record Prepared(List<String> statements, List<String> warnings) {
        Prepared {
            statements = List.copyOf(statements);
            warnings = List.copyOf(warnings);
        }

        List<String> apply(Connection target) throws SQLException {
            if (!statements.isEmpty()) {
                try (var statement = target.createStatement()) {
                    for (String sql : statements) statement.executeUpdate(sql);
                }
            }
            return warnings;
        }
    }

    static final String SQL_SERVER_INDEX_OPTIONS =
            "SET ANSI_NULLS ON; SET ANSI_PADDING ON; SET ANSI_WARNINGS ON; SET ARITHABORT ON; "
            + "SET CONCAT_NULL_YIELDS_NULL ON; SET QUOTED_IDENTIFIER ON; SET NUMERIC_ROUNDABORT OFF;";

    private IndexTransfer() {}

    public static List<String> create(JdbcSession source, SchemaItem table, JdbcSession target, String namespace,
                                      String targetName, List<String> primary, Set<String> columns,
                                      TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return create(source.connection(), source.profile().type(), table, target.connection(), target.profile().type(),
                namespace, targetName, primary, columns, mode);
    }

    static List<String> create(Connection source, DatabaseType sourceType, SchemaItem table, Connection target,
                               DatabaseType type, String namespace, String targetName, List<String> primary,
                               Set<String> columns, TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return prepare(source, sourceType, table, target, type, namespace, targetName, primary, columns, mode).apply(target);
    }

    static Prepared prepare(Connection source, DatabaseType sourceType, SchemaItem table, Connection target,
                            DatabaseType type, String namespace, String targetName, List<String> primary,
                            Set<String> columns, TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return prepare(source, sourceType, table, target, type, namespace, targetName, primary, columns, mode, Set.of());
    }

    static Prepared prepare(Connection source, DatabaseType sourceType, SchemaItem table, Connection target,
                            DatabaseType type, String namespace, String targetName, List<String> primary,
                            Set<String> columns, TransferCompatibilityPolicy.Mode mode, Set<String> covered) throws SQLException {
        List<String> statements = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (var entry : read(source, sourceType, table, columns, type).entrySet()) {
            String name = entry.getKey();
            Index index = entry.getValue();
            if (covered.contains(name) || duplicatesPrimary(index, primary, type)) continue;
            if (type == DatabaseType.SNOWFLAKE || type == DatabaseType.GENERIC) index.portable = false;
            if (index.nativeDefinition == null && (!index.portable || index.keys.isEmpty())) {
                String warning = "Índice " + name + " omitido. Usa opciones o expresiones específicas del motor de origen.";
                if (mode == TransferCompatibilityPolicy.Mode.STRICT
                        || (index.unique && mode != TransferCompatibilityPolicy.Mode.BEST_EFFORT)) throw new SQLException(warning);
                warnings.add(warning);
                continue;
            }
            String indexName = "ix_adis_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            String quote = type == DatabaseType.SQLSERVER ? "[" : target.getMetaData().getIdentifierQuoteString();
            String indexRef = quoted(indexName, quote);
            String tableRef = type == DatabaseType.SQLSERVER ? "[dbo]." + quoted(targetName, quote) : quoted(targetName, quote);
            if (namespace != null && !namespace.isBlank()) {
                if (type == DatabaseType.SQLITE || type == DatabaseType.ORACLE)
                    indexRef = quoted(namespace, quote) + "." + indexRef;
                if (type != DatabaseType.SQLITE) tableRef = quoted(namespace, quote) + "." + tableRef;
            }
            String definition = switch (type) {
                case SQLITE -> index.nativeDefinition == null ? orderedBody(index, quote)
                        : indexBody(index.nativeDefinition, table.name(), false);
                case POSTGRESQL -> index.nativeDefinition == null ? orderedBody(index, quote)
                        : indexBody(index.nativeDefinition, table.name(), true);
                default -> orderedBody(index, quote);
            };
            statements.add("CREATE " + (index.unique ? "UNIQUE " : "") + index.indexType + "INDEX " + indexRef
                    + " ON " + tableRef + " " + definition);
        }
        return new Prepared(statements, warnings);
    }

    static boolean needsIndexPrivilege(JdbcSession source, SchemaItem table, DatabaseType target,
                                       List<String> primary, Set<String> columns) throws SQLException {
        return read(source.connection(), source.profile().type(), table, columns, target).values().stream()
                .anyMatch(index -> !duplicatesPrimary(index, primary, target)
                        && (index.nativeDefinition != null || index.portable && !index.keys.isEmpty()));
    }

    private static boolean duplicatesPrimary(Index index, List<String> primary, DatabaseType target) {
        return index.nativeDefinition == null && index.portable && index.filter == null && index.included.isEmpty()
                && target != DatabaseType.SQLSERVER && !index.keys.isEmpty() && index.unique
                && index.keys.values().stream().noneMatch(key -> key.prefixLength() > 0)
                && primary.equals(index.keys.values().stream().map(Key::column).toList());
    }

    static List<String> sqlServerBackupStatements(Connection source, SchemaItem table, Set<String> columns,
                                                  String qualifiedTable) throws SQLException {
        List<String> statements = new ArrayList<>();
        for (var entry : sqlServerIndexes(source, table, columns, DatabaseType.SQLSERVER).entrySet()) {
            var index = entry.getValue();
            if (!index.portable || index.keys.isEmpty())
                throw new SQLException("El índice " + entry.getKey() + " requiere un respaldo nativo de SQL Server.");
            statements.add("CREATE " + (index.unique ? "UNIQUE " : "") + index.indexType + "INDEX "
                    + quoted(entry.getKey(), "[") + " ON " + qualifiedTable + " " + orderedBody(index, "["));
        }
        return statements;
    }

    private static String orderedBody(Index index, String quote) {
        List<String> keys = new ArrayList<>();
        for (Key key : index.keys.values()) {
            String prefix = key.prefixLength() == 0 ? "" : "(" + key.prefixLength() + ")";
            keys.add(quoted(key.column(), quote) + prefix + key.direction());
        }
        String definition = "(" + String.join(", ", keys) + ")";
        if (!index.included.isEmpty()) definition += " INCLUDE ("
                + String.join(", ", index.included.stream().map(column -> quoted(column, quote)).toList()) + ")";
        if (index.filter != null) definition += " WHERE " + index.filter;
        return definition;
    }

    private static Map<String, Index> read(Connection source, DatabaseType type, SchemaItem table, Set<String> columns,
                                            DatabaseType target) throws SQLException {
        Map<String, Index> indexes = new LinkedHashMap<>();
        if (type == DatabaseType.SQLITE) return sqliteIndexes(source, table, columns, target);
        if (type == DatabaseType.POSTGRESQL && target == type) return postgresIndexes(source, table);
        if (type == DatabaseType.SQLSERVER) return sqlServerIndexes(source, table, columns, target);
        if (type == DatabaseType.ORACLE) return oracleIndexes(source, table, columns);
        if (mysqlFamily(type)) {
            String namespace = table.catalog() == null ? table.schema() : table.catalog();
            try (var statement = source.createStatement();
                 var rows = statement.executeQuery("SHOW INDEX FROM " + StoredObjectService.quote(namespace)
                         + "." + StoredObjectService.quote(table.name()))) {
                while (rows.next()) {
                    String name = rows.getString("Key_name");
                    if ("PRIMARY".equalsIgnoreCase(name)) continue;
                    boolean unique = !rows.getBoolean("Non_unique");
                    Index index = indexes.computeIfAbsent(name, ignored -> new Index(unique));
                    int prefix = rows.getInt("Sub_part");
                    boolean ordinary = "BTREE".equalsIgnoreCase(rows.getString("Index_type"))
                            && (prefix == 0 || mysqlFamily(target)) && !"NO".equalsIgnoreCase(optional(rows, "Visible"))
                            && !"YES".equalsIgnoreCase(optional(rows, "Ignored"));
                    add(index, columns, rows.getString("Column_name"), rows.getInt("Seq_in_index"),
                            rows.getString("Collation"), ordinary, prefix);
                }
            }
        } else {
            var metadata = source.getMetaData();
            try (var rows = metadata.getIndexInfo(table.catalog(), table.schema(), table.name(), false, true)) {
                while (rows.next()) {
                    String name = rows.getString("INDEX_NAME");
                    int kind = rows.getShort("TYPE");
                    if (name == null || kind == DatabaseMetaData.tableIndexStatistic) continue;
                    boolean unique = !rows.getBoolean("NON_UNIQUE");
                    Index index = indexes.computeIfAbsent(name, ignored -> new Index(unique));
                    boolean ordinary = kind != DatabaseMetaData.tableIndexHashed
                            && optional(rows, "FILTER_CONDITION").isBlank();
                    add(index, columns, rows.getString("COLUMN_NAME"), rows.getInt("ORDINAL_POSITION"),
                            rows.getString("ASC_OR_DESC"), ordinary, 0);
                }
            }
            if (type == DatabaseType.POSTGRESQL) {
                try (var statement = source.prepareStatement("""
                        SELECT x.relname
                        FROM pg_catalog.pg_index i
                        JOIN pg_catalog.pg_class t ON t.oid = i.indrelid
                        JOIN pg_catalog.pg_class x ON x.oid = i.indexrelid
                        JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
                        JOIN pg_catalog.pg_am a ON a.oid = x.relam
                        WHERE n.nspname = COALESCE(?, current_schema()) AND t.relname = ?
                          AND (i.indpred IS NOT NULL OR i.indexprs IS NOT NULL
                               OR i.indnatts <> i.indnkeyatts OR a.amname <> 'btree'
                               OR NOT i.indisvalid OR pg_catalog.pg_get_indexdef(x.oid) LIKE '%NULLS NOT DISTINCT%'
                               OR pg_catalog.pg_get_indexdef(x.oid) LIKE '% COLLATE %'
                               OR EXISTS (SELECT 1 FROM pg_catalog.pg_opclass op
                                          WHERE op.oid = ANY(i.indclass::oid[]) AND NOT op.opcdefault))
                        """)) {
                    statement.setString(1, table.schema());
                    statement.setString(2, table.name());
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) {
                            Index index = indexes.get(rows.getString(1));
                            if (index != null) index.portable = false;
                        }
                    }
                }
            }
        }
        return indexes;
    }

    private static Map<String, Index> oracleIndexes(Connection source, SchemaItem table, Set<String> columns) throws SQLException {
        var indexes = new LinkedHashMap<String, Index>();
        for (var row : oracleIndexColumns(source, table)) {
            var index = indexes.computeIfAbsent(row.index(), ignored -> new Index(row.unique()));
            add(index, columns, row.column(), row.position(), row.order(), true, 0);
        }
        return indexes;
    }

    static List<String> oracleIndexFacts(Connection source, SchemaItem table) throws SQLException {
        return oracleIndexColumns(source, table).stream().map(OracleIndexColumn::toString).toList();
    }

    private static List<OracleIndexColumn> oracleIndexColumns(Connection source, SchemaItem table) throws SQLException {
        var indexes = new ArrayList<OracleIndexColumn>();
        // Oracle JDBC getIndexInfo also fetches optimizer statistics, which can fail in a serializable snapshot.
        try (var statement = source.prepareStatement("""
                SELECT i.OWNER, i.INDEX_NAME, i.UNIQUENESS, c.COLUMN_NAME, c.COLUMN_POSITION,
                    CASE c.DESCEND WHEN 'DESC' THEN 'D' WHEN 'ASC' THEN 'A' END,
                    i.INDEX_TYPE, i.STATUS, i.VISIBILITY
                FROM SYS.ALL_INDEXES i
                LEFT JOIN SYS.ALL_IND_COLUMNS c ON c.INDEX_OWNER = i.OWNER AND c.INDEX_NAME = i.INDEX_NAME
                    AND c.TABLE_OWNER = i.TABLE_OWNER AND c.TABLE_NAME = i.TABLE_NAME
                WHERE i.TABLE_OWNER = COALESCE(?, SYS_CONTEXT('USERENV','CURRENT_SCHEMA')) AND i.TABLE_NAME = ?
                ORDER BY i.OWNER, i.INDEX_NAME, c.COLUMN_POSITION
                """)) {
            statement.setQueryTimeout(5);
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = quoted(rows.getString(1), "\"") + "." + quoted(rows.getString(2), "\"");
                    boolean unique = "UNIQUE".equals(rows.getString(3));
                    indexes.add(new OracleIndexColumn(name, unique, rows.getString(4), rows.getInt(5),
                            rows.getString(6), rows.getString(7), rows.getString(8), rows.getString(9)));
                }
            }
        }
        return indexes;
    }

    private static Map<String, Index> postgresIndexes(Connection source, SchemaItem table) throws SQLException {
        Map<String, Index> indexes = new LinkedHashMap<>();
        try (var statement = source.prepareStatement("""
                SELECT x.relname, i.indisunique, i.indisvalid, i.indisexclusion, pg_catalog.pg_get_indexdef(x.oid)
                FROM pg_catalog.pg_index i
                JOIN pg_catalog.pg_class t ON t.oid = i.indrelid
                JOIN pg_catalog.pg_class x ON x.oid = i.indexrelid
                JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
                WHERE n.nspname = COALESCE(?, current_schema()) AND t.relname = ? AND NOT i.indisprimary
                ORDER BY x.relname
                """)) {
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    Index index = new Index(rows.getBoolean(2) || rows.getBoolean(4));
                    index.portable = false;
                    if (rows.getBoolean(3) && !rows.getBoolean(4)) index.nativeDefinition = rows.getString(5);
                    indexes.put(rows.getString(1), index);
                }
            }
        }
        return indexes;
    }

    private static Map<String, Index> sqlServerIndexes(Connection source, SchemaItem table, Set<String> columns,
                                                       DatabaseType target) throws SQLException {
        Map<String, Index> indexes = new LinkedHashMap<>();
        String catalog = table.catalog() == null || table.catalog().isBlank() ? "" : quoted(table.catalog(), "[") + ".";
        String query = """
                SELECT i.name, i.is_unique, i.type, i.has_filter, i.filter_definition, i.is_disabled, i.ignore_dup_key,
                       ic.key_ordinal, ic.is_descending_key, ic.is_included_column, c.name, ic.partition_ordinal
                FROM %1$ssys.indexes i
                JOIN %1$ssys.tables t ON t.object_id = i.object_id
                JOIN %1$ssys.schemas s ON s.schema_id = t.schema_id
                LEFT JOIN %1$ssys.index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id
                LEFT JOIN %1$ssys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
                WHERE s.name = COALESCE(?, 'dbo') AND t.name = ? AND i.index_id > 0
                  AND i.is_primary_key = 0 AND i.is_hypothetical = 0
                ORDER BY i.index_id, ic.index_column_id
                """.formatted(catalog);
        try (var statement = source.prepareStatement(query)) {
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    boolean unique = rows.getBoolean(2);
                    Index index = indexes.computeIfAbsent(rows.getString(1), ignored -> new Index(unique));
                    int kind = rows.getInt(3);
                    boolean filtered = rows.getBoolean(4);
                    String filter = rows.getString(5);
                    boolean included = rows.getBoolean(10);
                    String column = rows.getString(11);
                    boolean nativeTarget = target == DatabaseType.SQLSERVER;
                    boolean ordinary = (kind == 1 || kind == 2) && !rows.getBoolean(6) && !rows.getBoolean(7)
                            && rows.getInt(12) == 0 && (!filtered || nativeTarget && filter != null)
                            && (!included || nativeTarget);
                    if (!ordinary) {
                        index.portable = false;
                        continue;
                    }
                    if (nativeTarget) {
                        index.indexType = kind == 1 ? "CLUSTERED " : "NONCLUSTERED ";
                        index.filter = filter;
                    }
                    if (included) {
                        if (column != null && columns.contains(column)) index.included.add(column);
                        else index.portable = false;
                    } else {
                        add(index, columns, column, rows.getInt(8), rows.getBoolean(9) ? "D" : "A", true, 0);
                    }
                }
            }
        }
        return indexes;
    }

    private static Map<String, Index> sqliteIndexes(Connection source, SchemaItem table, Set<String> columns,
                                                    DatabaseType target) throws SQLException {
        Map<String, Index> indexes = new LinkedHashMap<>();
        String schema = Objects.toString(table.schema(), "");
        if (schema.isBlank()) schema = Objects.toString(table.catalog(), "");
        String scope = quoted(schema.isBlank() ? "main" : schema, "\"") + ".";
        try (var statement = source.createStatement();
             var rows = statement.executeQuery("PRAGMA " + scope + "index_list(" + quoted(table.name(), "\"") + ")")) {
            while (rows.next()) {
                if ("pk".equals(rows.getString("origin"))) continue;
                Index index = new Index(rows.getBoolean("unique"));
                index.portable = !rows.getBoolean("partial");
                indexes.put(rows.getString("name"), index);
            }
        }
        try (var definition = source.prepareStatement("SELECT sql FROM " + scope
                     + "sqlite_schema WHERE type='index' AND tbl_name=? AND name=?");
             var statement = source.createStatement()) {
            definition.setString(1, table.name());
            for (var entry : indexes.entrySet()) {
                String name = entry.getKey();
                Index index = entry.getValue();
                if (target == DatabaseType.SQLITE) {
                    definition.setString(2, name);
                    try (var rows = definition.executeQuery()) {
                        if (rows.next()) index.nativeDefinition = rows.getString(1);
                    }
                }
                try (var rows = statement.executeQuery("PRAGMA " + scope + "index_xinfo(" + quoted(name, "\"") + ")")) {
                    while (rows.next()) {
                        if (!rows.getBoolean("key")) continue;
                        String collation = rows.getString("coll");
                        boolean ordinary = target == DatabaseType.SQLITE || "BINARY".equalsIgnoreCase(collation);
                        add(index, columns, rows.getString("name"), rows.getInt("seqno") + 1,
                                rows.getBoolean("desc") ? "D" : "A", ordinary, 0);
                    }
                }
            }
        }
        return indexes;
    }

    static String indexBody(String sql, String originalTable, boolean postgres) throws SQLException {
        var tokens = QueryEditSupport.tokenize(sql);
        int i = 0;
        if (tokens.size() >= 7 && tokens.get(i++).keyword("CREATE")) {
            if (tokens.get(i).keyword("UNIQUE")) i++;
            if (tokens.get(i++).keyword("INDEX")) {
                if (tokens.get(i).keyword("IF") && tokens.get(i + 1).keyword("NOT")
                        && tokens.get(i + 2).keyword("EXISTS")) i += 3;
                if (i + 4 < tokens.size() && tokens.get(i++).name()) {
                    if (tokens.get(i).keyword(".") && tokens.get(i + 1).name()) i += 2;
                    if (i + 2 < tokens.size() && tokens.get(i++).keyword("ON") ) {
                        if (postgres && tokens.get(i).keyword("ONLY")) i++;
                        if (!tokens.get(i).name()) throw new SQLException("Identificador de tabla inválido en el índice.");
                        var table = tokens.get(i++);
                        if (i + 2 < tokens.size() && tokens.get(i).keyword(".") && tokens.get(i + 1).name()) {
                            table = tokens.get(i + 1);
                            i += 2;
                        }
                        if (i < tokens.size() && (postgres ? table.value().equals(originalTable) : table.value().equalsIgnoreCase(originalTable))
                                && tokens.get(i).keyword(postgres ? "USING" : "(")) {
                            int end = tokens.size() - 1;
                            if (tokens.get(end).keyword(";")) end--;
                            boolean embeddedDelimiter = tokens.subList(i, end + 1).stream().anyMatch(token -> token.keyword(";"));
                            if (!embeddedDelimiter) return postgres ? sql.substring(tokens.get(i).start())
                                    : sql.substring(tokens.get(i).start(), tokens.get(end).end());
                        }
                    }
                }
            }
        }
        throw new SQLException("No se pudo identificar de forma segura la definición del índice de origen.");
    }

    private static boolean mysqlFamily(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    private static void add(Index index, Set<String> columns, String column, int ordinal,
                            String direction, boolean ordinary, int prefix) {
        if (!ordinary || column == null || !columns.contains(column) || ordinal <= 0) {
            index.portable = false;
            return;
        }
        String order = switch (Objects.toString(direction, "").toUpperCase(Locale.ROOT)) {
            case "D" -> " DESC";
            case "A" -> " ASC";
            default -> "";
        };
        if (index.keys.putIfAbsent(ordinal, new Key(column, order, prefix)) != null) index.portable = false;
    }

    static String quoted(String name, String quote) {
        String opening = Objects.toString(quote, "").strip();
        if (opening.isEmpty()) opening = "\"";
        String closing = "[".equals(opening) ? "]" : opening;
        return opening + name.replace(closing, closing + closing) + closing;
    }

    private static String optional(java.sql.ResultSet row, String name) {
        try { return Objects.toString(row.getString(name), ""); }
        catch (SQLException ignored) { return ""; }
    }
}
