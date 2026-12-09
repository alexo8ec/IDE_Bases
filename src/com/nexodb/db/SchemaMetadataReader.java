package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

/** Fresh schema snapshots in two metadata reads, rather than one column read per table. */
public final class SchemaMetadataReader {
    public record SchemaDef(Map<String, DbObject> objects) {
        public SchemaDef { objects = Collections.unmodifiableMap(new LinkedHashMap<>(objects)); }
    }
    public record DbObject(String type, String name, Map<String, ColumnDef> columns) {
        public DbObject { columns = Collections.unmodifiableMap(new LinkedHashMap<>(columns)); }
    }
    public record Pair(SchemaDef source, SchemaDef target) {}
    private record Positioned(int position, ColumnDef column) {}
    private SchemaMetadataReader() {}

    public static boolean catalogNamespace(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB || type == DatabaseType.SQLSERVER;
    }
    public static Pair readPair(JdbcSession source, String sourceName, JdbcSession target, String targetName) throws Exception {
        return readPair(source, sourceName, target, targetName, null);
    }
    public static Pair readPair(JdbcSession source, String sourceName, JdbcSession target, String targetName, Set<String> selected) throws Exception {
        if (source == target) return new Pair(read(source, sourceName, selected), read(target, targetName, selected));
        ExecutorService readers = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "nexodb-schema-reader"); thread.setDaemon(true); return thread;
        });
        Future<SchemaDef> left = readers.submit(() -> read(source, sourceName, selected));
        Future<SchemaDef> right = readers.submit(() -> read(target, targetName, selected));
        try { return new Pair(left.get(), right.get()); }
        catch (ExecutionException error) {
            if (error.getCause() instanceof Exception cause) throw cause;
            throw error;
        } catch (InterruptedException error) { Thread.currentThread().interrupt(); throw error; }
        finally { left.cancel(true); right.cancel(true); readers.shutdownNow(); }
    }

    public static SchemaDef read(JdbcSession session, String database) throws SQLException {
        return read(session, database, null);
    }
    public static List<DbObject> listObjects(JdbcSession session, String database) throws SQLException {
        return listObjects(session, database, null);
    }
    public static List<DbObject> listObjects(JdbcSession session, String database, String schema) throws SQLException {
        synchronized (session.connection()) {
            var metadata = session.connection().getMetaData();
            boolean catalog = catalogNamespace(session.profile().type());
            String namespace = catalog ? schema : database;
            String pattern = namespace == null ? null : escapePattern(namespace, safeEscape(metadata));
            List<DbObject> names = new ArrayList<>();
            try (ResultSet rows = metadata.getTables(catalog ? database : null, pattern, "%", new String[]{"TABLE","VIEW"})) {
                while (rows.next()) {
                    checkInterrupted();
                    if (schema != null && !schema.equals(rows.getString("TABLE_SCHEM"))) continue;
                    names.add(new DbObject("VIEW".equalsIgnoreCase(rows.getString("TABLE_TYPE")) ? "VIEW" : "TABLE",
                            rows.getString("TABLE_NAME"), Map.of()));
                }
            }
            return List.copyOf(names);
        }
    }

    /** Read search columns by exact table name, including quoted identifiers that differ only by case. */
    public static Map<String, List<String>> searchColumns(JdbcSession session, String database, String schema,
                                                          List<String> tables, SqlTransferControl control) throws SQLException {
        synchronized (session.connection()) {
            var metadata = session.connection().getMetaData();
            boolean catalog = catalogNamespace(session.profile().type());
            String namespace = catalog ? schema : database;
            String escape = safeEscape(metadata);
            String schemaPattern = namespace == null ? null : escapePattern(namespace, escape);
            Map<String, List<String>> columns = new LinkedHashMap<>();
            tables.forEach(table -> columns.put(table, new ArrayList<>()));
            List<String> patterns = tables.size() <= 2 ? tables.stream().map(table -> escapePattern(table, escape)).toList() : List.of("%");
            for (String pattern : patterns) {
                control.check();
                try (ResultSet rows = metadata.getColumns(catalog ? database : null, schemaPattern, pattern, "%")) {
                    while (rows.next()) {
                        control.check();
                        List<String> table = columns.get(rows.getString("TABLE_NAME"));
                        if (table == null || schema != null && !schema.equals(rows.getString("TABLE_SCHEM"))) continue;
                        String type = Objects.toString(rows.getString("TYPE_NAME"), "").toUpperCase(Locale.ROOT);
                        if (!type.matches(".*(BLOB|BINARY|GEOMETRY|POINT|IMAGE|BYTEA).*")) table.add(rows.getString("COLUMN_NAME"));
                    }
                }
            }
            return columns;
        }
    }
    public static SchemaDef read(JdbcSession session, String database, Set<String> selected) throws SQLException {
        boolean catalogMode = catalogNamespace(session.profile().type());
        return readNamespace(session, catalogMode ? database : null, catalogMode ? null : database, selected);
    }

    public static SchemaDef readSqlServerSchema(JdbcSession session, String catalog, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER || catalog == null || catalog.isBlank()
                || schema == null || schema.isBlank()) {
            throw new SQLException("El diagrama de SQL Server requiere una base y un esquema identificados.");
        }
        return readNamespace(session, catalog, schema, null);
    }

    private static SchemaDef readNamespace(JdbcSession session, String catalog, String schemaName,
                                           Set<String> selected) throws SQLException {
        synchronized (session.connection()) {
            DatabaseMetaData metadata = session.connection().getMetaData();
            String schema = schemaName == null ? null : escapePattern(schemaName, metadata.getSearchStringEscape());
            boolean explicitSqlServerSchema = schemaName != null && session.profile().type() == DatabaseType.SQLSERVER;
            Map<String, String> types = new LinkedHashMap<>();
            Map<String, String> names = new LinkedHashMap<>();
            Map<String, List<Positioned>> columns = new HashMap<>();
            try (ResultSet rows = metadata.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
                while (rows.next()) {
                    checkInterrupted();
                    String name = rows.getString("TABLE_NAME");
                    if (explicitSqlServerSchema && !schemaName.equals(rows.getString("TABLE_SCHEM"))) continue;
                    String type = "VIEW".equalsIgnoreCase(rows.getString("TABLE_TYPE")) ? "VIEW" : "TABLE";
                    String key = key(type, name);
                    if (selected != null && !selected.contains(key)) continue;
                    types.put(key, type); names.put(key, name);
                    if (type.equals("TABLE")) columns.put(name.toLowerCase(Locale.ROOT), new ArrayList<>());
                }
            }
            // Close the table result set before issuing another request on this connection.
            List<String> patterns = selected != null && columns.size() <= 2
                    ? names.entrySet().stream().filter(e -> types.get(e.getKey()).equals("TABLE"))
                        .map(e -> escapePattern(e.getValue(), safeEscape(metadata))).toList() : List.of("%");
            if (session.profile().type() == DatabaseType.SQLITE && !columns.isEmpty()) {
                // The SQLite JDBC metadata contract does not expose the hidden
                // flag used by generated and virtual columns consistently.
                // table_xinfo is the native, read-only source of truth.
                for (String table : columns.keySet()) {
                    checkInterrupted();
                    try {
                        readSqliteColumns(session.connection(), table, columns.get(table));
                    } catch (SQLException nativeError) {
                        // Older SQLite libraries may not implement table_xinfo.
                        // Preserve compatibility through the JDBC fallback;
                        // the generated/hidden distinction is then unknown.
                        columns.get(table).clear();
                        try (ResultSet rows = metadata.getColumns(catalog, schema, table, "%")) {
                            while (rows.next()) {
                                checkInterrupted();
                                columns.get(table).add(readColumn(rows));
                            }
                        }
                    }
                }
            } else if (!columns.isEmpty()) for (String pattern : patterns) try (ResultSet rows = metadata.getColumns(catalog, schema, pattern, "%")) {
                while (rows.next()) {
                    checkInterrupted();
                    String table = rows.getString("TABLE_NAME");
                    if (explicitSqlServerSchema && !schemaName.equals(rows.getString("TABLE_SCHEM"))) continue;
                    List<Positioned> tableColumns = columns.get(table.toLowerCase(Locale.ROOT));
                    if (tableColumns == null) continue;
                    tableColumns.add(readColumn(rows));
                }
            }
            Map<String, DbObject> objects = new LinkedHashMap<>();
            for (String key : types.keySet()) {
                String name = names.get(key);
                Map<String, ColumnDef> definitions = new LinkedHashMap<>();
                List<Positioned> ordered = columns.getOrDefault(name.toLowerCase(Locale.ROOT), List.of());
                if (types.get(key).equals("TABLE")) ordered.stream().sorted(Comparator.comparingInt(Positioned::position))
                        .forEach(column -> definitions.put(column.column().name().toLowerCase(Locale.ROOT), column.column()));
                objects.put(key, new DbObject(types.get(key), name, definitions));
            }
            return new SchemaDef(objects);
        }
    }
    public static DbObject readPostgresModelTable(JdbcSession session, String catalog, String schema, String table)
            throws SQLException {
        synchronized (session.connection()) {
            if (session.profile().type() != DatabaseType.POSTGRESQL
                    || !Objects.equals(catalog, session.connection().getCatalog())) {
                throw new SQLException(com.nexodb.util.I18n.tr("La base de PostgreSQL cambió mientras se leía la tabla."));
            }
            var metadata = session.connection().getMetaData();
            String escape = metadata.getSearchStringEscape();
            var positions = new ArrayList<Positioned>();
            try (var rows = metadata.getColumns(catalog, escapePattern(schema, escape), escapePattern(table, escape), "%")) {
                while (rows.next()) {
                    checkInterrupted();
                    if (table.equals(rows.getString("TABLE_NAME")) && schema.equals(rows.getString("TABLE_SCHEM"))) {
                        positions.add(readColumn(rows));
                    }
                }
            }
            var columns = new LinkedHashMap<String, ColumnDef>();
            positions.stream().sorted(Comparator.comparingInt(Positioned::position))
                    .forEach(position -> columns.put(position.column().name(), position.column()));
            return new DbObject("TABLE", table, columns);
        }
    }

    public static DbObject readCatalogModelTable(JdbcSession session, String catalog, String table) throws SQLException {
        DatabaseType type = session.profile().type();
        if (type != DatabaseType.MARIADB && type != DatabaseType.MYSQL) {
            throw new IllegalArgumentException("Catalog relationship metadata requires MySQL or MariaDB");
        }
        synchronized (session.connection()) {
            var metadata = session.connection().getMetaData();
            String escape = safeEscape(metadata);
            var positions = new ArrayList<Positioned>();
            try (var rows = metadata.getColumns(catalog, null, escapePattern(table, escape), "%")) {
                while (rows.next()) {
                    checkInterrupted();
                    if (catalog.equals(rows.getString("TABLE_CAT")) && table.equals(rows.getString("TABLE_NAME"))) {
                        positions.add(readColumn(rows));
                    }
                }
            }
            var columns = new LinkedHashMap<String, ColumnDef>();
            positions.stream().sorted(Comparator.comparingInt(Positioned::position))
                    .forEach(position -> columns.put(position.column().name(), position.column()));
            return new DbObject("TABLE", table, columns);
        }
    }

    public static String key(String type, String name) { return type.toLowerCase(Locale.ROOT) + ":" + name.toLowerCase(Locale.ROOT); }
    private static String safeEscape(DatabaseMetaData metadata) { try { return metadata.getSearchStringEscape(); } catch (SQLException ignored) { return ""; } }
    public static String escapePattern(String value, String escape) {
        if (value == null) return null;
        if (escape == null || escape.isEmpty()) return value;
        return value.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
    }
    private static Positioned readColumn(ResultSet rows) throws SQLException {
        String name = rows.getString("COLUMN_NAME");
        String type = rows.getString("TYPE_NAME");
        int size = rows.getInt("COLUMN_SIZE");
        int decimals = rows.getInt("DECIMAL_DIGITS");
        boolean nullable = rows.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
        // Read the Oracle LONG before accessing later metadata fields.
        String defaultValue = rows.getString("COLUMN_DEF");
        int position = rows.getInt("ORDINAL_POSITION");
        String identity = optional(rows, "IS_AUTOINCREMENT");
        boolean generated = "YES".equalsIgnoreCase(optional(rows, "IS_GENERATEDCOLUMN"));
        return new Positioned(position, new ColumnDef(name, type, size, decimals, nullable, defaultValue,
                identity, generated, false));
    }

    private static String optional(ResultSet rows, String name) { try { return rows.getString(name); } catch (SQLException ignored) { return ""; } }
    private static void checkInterrupted() throws SQLException { if (Thread.currentThread().isInterrupted()) throw new SQLException("Lectura de catálogo cancelada."); }

    public record ColumnDef(String name, String type, int size, int decimals, boolean nullable,
                            String defaultValue, String autoIncrement, boolean generated, boolean hidden) {
        /** Compatibility constructor for repository parsers and integrations. */
        public ColumnDef(String name, String type, int size, int decimals, boolean nullable,
                         String defaultValue, String autoIncrement) {
            this(name, type, size, decimals, nullable, defaultValue, autoIncrement, false, false);
        }

        public String sqlDefinition() {
            String upper = type == null ? "" : type.toUpperCase(Locale.ROOT);
            boolean sized = upper.contains("CHAR") || upper.contains("BINARY") || upper.equals("DECIMAL") || upper.equals("NUMERIC");
            StringBuilder value = new StringBuilder(type == null ? "" : type);
            if (sized && size > 0) value.append('(').append(size).append(decimals > 0 ? "," + decimals : "").append(')');
            value.append(nullable ? " NULL" : " NOT NULL");
            if (defaultValue != null) value.append(" DEFAULT ").append(defaultValue);
            if ("YES".equalsIgnoreCase(autoIncrement)) value.append(" AUTO_INCREMENT");
            return value.toString();
        }
        public String normalized() {
            return (sqlDefinition() + (generated ? " GENERATED" : "") + (hidden ? " HIDDEN" : ""))
                    .replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        }
    }

    private static void readSqliteColumns(Connection connection, String table, List<Positioned> target) throws SQLException {
        String escaped = table.replace("'", "''");
        String sql = "PRAGMA table_xinfo('" + escaped + "')";
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                int hiddenCode = rows.getInt("hidden");
                boolean generated = hiddenCode == 2 || hiddenCode == 3;
                // SQLite codes 2/3 identify generated columns but they remain
                // visible to SELECT; only code 1 is a genuinely hidden column.
                boolean hidden = hiddenCode == 1;
                String type = Objects.toString(rows.getString("type"), "");
                int size = sqliteTypeSize(type), decimals = sqliteTypeDecimals(type);
                String autoIncrement = "";
                ColumnDef definition = new ColumnDef(rows.getString("name"), type, size, decimals,
                        rows.getInt("notnull") == 0, rows.getString("dflt_value"), autoIncrement,
                        generated, hidden);
                target.add(new Positioned(rows.getInt("cid") + 1, definition));
            }
        }
    }

    private static int sqliteTypeSize(String type) {
        if (type == null) return 0;
        int open = type.indexOf('('), close = type.indexOf(')', open + 1);
        if (open < 0 || close < 0) return 0;
        try { return Integer.parseInt(type.substring(open + 1, close).split(",", 2)[0].trim()); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static int sqliteTypeDecimals(String type) {
        if (type == null) return 0;
        int open = type.indexOf('('), close = type.indexOf(')', open + 1);
        if (open < 0 || close < 0) return 0;
        String[] parts = type.substring(open + 1, close).split(",", 2);
        if (parts.length < 2) return 0;
        try { return Integer.parseInt(parts[1].trim()); }
        catch (NumberFormatException ignored) { return 0; }
    }
}
