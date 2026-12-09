package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.Channels;
import com.nexodb.util.SqlFiles;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Streamed logical backup/restore for relational engines other than MySQL/MariaDB. */
public final class PortableBackupService {
    public record Report(int objects,long rows,Path file) {}
    private record Column(String name,int jdbcType,String typeName,int size,int scale,boolean nullable,String defaultValue,boolean autoIncrement) {}
    private PortableBackupService() {}

    public static boolean supported(DatabaseType type){return type==DatabaseType.POSTGRESQL||type==DatabaseType.SQLSERVER||type==DatabaseType.ORACLE||type==DatabaseType.SQLITE||type==DatabaseType.H2;}

    public static List<SqlBackupService.ObjectInfo> objects(Connection connection, String database) throws SQLException {
        List<SqlBackupService.ObjectInfo> result = new ArrayList<>();
        var meta = connection.getMetaData();
        String scope = schema(connection, database);
        try (var rows = meta.getTables(catalog(connection, database), metadataPattern(meta, scope),
                "%", new String[]{"TABLE", "VIEW"})) {
            while (rows.next()) {
                if (!matchesSchema(rows, scope)) continue;
                String name = rows.getString("TABLE_NAME");
                if (name == null || name.startsWith("sqlite_") || name.equalsIgnoreCase(MigrationService.HISTORY_TABLE)) continue;
                var kind = "VIEW".equalsIgnoreCase(rows.getString("TABLE_TYPE")) ? SqlBackupService.Kind.VIEW : SqlBackupService.Kind.TABLE;
                result.add(new SqlBackupService.ObjectInfo(kind, name, "", ""));
            }
        }
        result.sort(Comparator.comparing(SqlBackupService.ObjectInfo::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    public static Report write(Connection connection, DatabaseType type, String database,
                               List<SqlBackupService.ObjectInfo> objects, SqlBackupService.Options options, Path file,
                               SqlTransferControl control, Consumer<SqlBackupService.Progress> progress) throws Exception {
        if (!supported(type)) throw new IllegalArgumentException("Este motor no admite el respaldo SQL portátil.");
        if (!connection.getAutoCommit()) throw new SQLException("El respaldo requiere una conexión sin transacciones pendientes.");
        requireCatalog(connection, type, database);
        String oracleOwner = type == DatabaseType.ORACLE ? JdbcDatabaseContext.oracleSchema(connection) : null;
        var tables = objects.stream().filter(o -> o.kind() == SqlBackupService.Kind.TABLE).toList();
        var views = options.mode() == SqlBackupService.Mode.DATA ? List.<SqlBackupService.ObjectInfo>of()
                : objects.stream().filter(o -> o.kind() == SqlBackupService.Kind.VIEW).toList();
        boolean structure = options.mode() != SqlBackupService.Mode.DATA;
        boolean data = options.mode() != SqlBackupService.Mode.STRUCTURE;
        boolean disableH2ForeignKeys = type == DatabaseType.H2 && !structure && options.disableForeignKeys();
        int total = tables.size() + views.size();
        if (total == 0) throw new IllegalArgumentException("Selecciona al menos una tabla o vista.");

        Path target = file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "adisdb-portable-backup-", ".part");
        int isolation = connection.getTransactionIsolation();
        boolean snapshot = false;
        long rows = 0;
        int completed = 0;
        try {
            if (options.consistent() && data) {
                if (type == DatabaseType.POSTGRESQL || type == DatabaseType.H2)
                    connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                if (type == DatabaseType.SQLSERVER) connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
                connection.setAutoCommit(false);
                snapshot = true;
            }
            try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                out.write("-- AdisDB portable SQL backup · " + Instant.now() + "\n-- Format: portable-v2\n-- Engine: " + type + "\n\n");
                if (type == DatabaseType.SQLSERVER) out.write(IndexTransfer.SQL_SERVER_INDEX_OPTIONS + "\n");
                if (disableH2ForeignKeys) out.write("SET REFERENTIAL_INTEGRITY FALSE;\n");
                if (type == DatabaseType.POSTGRESQL) {
                    String scope = schema(connection, database);
                    if (scope != null) {
                        if (structure && !"public".equals(scope)) out.write("CREATE SCHEMA IF NOT EXISTS " + quote(type, scope) + ";\n");
                        out.write("SET LOCAL search_path = " + quote(type, scope) + ", pg_catalog;\n");
                    }
                }
                if (structure) {
                    if (options.drop()) {
                        writeDrops(connection, type, database, orderedViews(connection, type, views), "VIEW", out);
                        if (type == DatabaseType.H2 || type == DatabaseType.POSTGRESQL) {
                            writeTableGroupDrop(connection, type, database, tables, out);
                        } else {
                            var dropOrder = type == DatabaseType.SQLSERVER
                                    ? sqlServerTableCreationOrder(connection, database, tables) : tables;
                            writeDrops(connection, type, database, dropOrder, "TABLE", out);
                        }
                    }
                    Map<String, List<String>> uniqueConstraints = type == DatabaseType.H2
                            ? h2UniqueConstraints(connection, schema(connection, database)) : Map.of();
                    for (var table : tables) {
                        control.check();
                        out.write(createTable(connection, type, database, table.name(), oracleOwner,
                                uniqueConstraints.getOrDefault(table.name(), List.of())) + ";\n\n");
                        if (!data) progress.accept(new SqlBackupService.Progress(table.name(), rows, ++completed, total));
                    }
                }
                if (data) for (var table : tables) {
                    control.check();
                    rows += writeData(connection, type, database, table.name(), oracleOwner, out, control);
                    progress.accept(new SqlBackupService.Progress(table.name(), rows, ++completed, total));
                }
                if (structure) {
                    if (type == DatabaseType.POSTGRESQL) writePostgresRelations(connection, database, tables, out, control);
                    if (type == DatabaseType.SQLSERVER) writeSqlServerRelations(connection, database, tables, out, control);
                    if (type == DatabaseType.H2) writeH2ForeignKeys(connection, database, tables, out, control);
                    if (type == DatabaseType.SQLITE) writeSqliteAuxiliary(connection, tables, "index", out);
                    for (var view : orderedViews(connection, type, views)) {
                        control.check();
                        String ddl = viewDefinition(connection, type, database, view.name(), oracleOwner);
                        if (ddl.isBlank()) throw new SQLException("No se pudo respaldar la definición de la vista " + view.name() + ".");
                        out.write(ddl.stripTrailing().replaceFirst(";$", "") + ";\n\n");
                        progress.accept(new SqlBackupService.Progress(view.name(), rows, ++completed, total));
                    }
                    if (type == DatabaseType.SQLITE) {
                        writeSqliteAuxiliary(connection, tables, "trigger", out);
                        writeSqliteAuxiliary(connection, views, "trigger", out);
                    }
                }
                if (disableH2ForeignKeys) out.write("SET REFERENTIAL_INTEGRITY TRUE;\n");
                out.write("\n-- Backup complete\n");
            }
            control.check();
            if (snapshot) { connection.rollback(); snapshot = false; }
            try { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ignored) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
            return new Report(total, rows, target);
        } finally {
            try {
                if (snapshot) connection.rollback();
                if (!connection.getAutoCommit()) connection.setAutoCommit(true);
                if (connection.getTransactionIsolation() != isolation) connection.setTransactionIsolation(isolation);
            } finally { Files.deleteIfExists(temp); }
        }
    }

    public static SqlImportService.Report restore(Connection connection, DatabaseType type, SqlImportService.Analysis analysis,
                                                   SqlTransferControl control, Consumer<SqlImportService.Progress> progress) throws Exception {
        return restore(connection, type, analysis, control, progress, item -> {});
    }

    @FunctionalInterface
    interface StatementReview {
        void check(SqlScriptReader.Statement item) throws IOException;
    }

    static SqlImportService.Report restore(Connection connection, DatabaseType type, SqlImportService.Analysis analysis,
                                           SqlTransferControl control, Consumer<SqlImportService.Progress> progress,
                                           StatementReview review) throws Exception {
        return restore(connection, type, analysis, control, progress, review, () -> {});
    }

    static SqlImportService.Report restore(Connection connection, DatabaseType type, SqlImportService.Analysis analysis,
                                           SqlTransferControl control, Consumer<SqlImportService.Progress> progress,
                                           StatementReview review, SqlImportService.Preparation beforeWrite) throws Exception {
        if (!supported(type)) throw new IllegalArgumentException("Este motor no admite la restauración SQL portátil.");
        if (!connection.getAutoCommit()) throw new SQLException("La importación requiere una conexión sin transacciones pendientes.");
        if (type == DatabaseType.SQLSERVER && analysis.preview().contains("-- AdisDB portable SQL backup")
                && !analysis.preview().contains("-- Format: portable-v2")) {
            throw new IOException("Este respaldo SQL Server antiguo incluye la base de origen en sus sentencias. Genera un respaldo nuevo antes de importarlo.");
        }
        String declaredEngine = analysis.preview().lines().filter(line -> line.startsWith("-- Engine: ")).findFirst().orElse("");
        if (analysis.preview().contains("-- Format: portable-v2") && !declaredEngine.equals("-- Engine: " + type))
            throw new IOException("El respaldo se generó para otro motor. Usa una conexión del motor de origen.");
        boolean transactional = type != DatabaseType.ORACLE;
        long completed = 0;
        int line = 1;
        try (var channel = SqlImportService.openReviewedFile(analysis, control)) {
            boolean identityInsertOpen = false;
            String identityTarget = "";
            try {
                if (transactional) connection.setAutoCommit(false);
                if (type == DatabaseType.SQLITE) {
                    try (var statement = connection.createStatement()) { statement.execute("PRAGMA defer_foreign_keys=ON"); }
                }
                try (var reader = new SqlScriptReader(SqlFiles.decodedReader(Channels.newInputStream(channel)), type)) {
                    for (var item = reader.next(); item != null; item = reader.next()) {
                        control.check();
                        line = item.line();
                        validateScope(item.sql(), type, connection.getCatalog());
                        review.check(item);
                        if (completed == 0) beforeWrite.run();
                        try (Statement statement = connection.createStatement()) {
                            control.active(statement);
                            statement.execute(item.sql());
                        } finally { control.active(null); }
                        if (type == DatabaseType.SQLSERVER) {
                            var tokens = QueryEditSupport.tokenize(item.sql());
                            if (tokens.size() >= 4 && tokens.get(0).keyword("SET") && tokens.get(1).keyword("IDENTITY_INSERT")) {
                                var last = tokens.get(tokens.size() - 1);
                                identityInsertOpen = last.keyword("ON");
                                if (identityInsertOpen) identityTarget = item.sql().substring(tokens.get(2).start(), last.start()).strip();
                            }
                        }
                        progress.accept(new SqlImportService.Progress(++completed, analysis.statements(), line));
                    }
                }
                control.check();
                if (transactional) connection.commit();
                return new SqlImportService.Report(completed, 0);
            } catch (Exception error) {
                if (transactional) try { connection.rollback(); } catch (SQLException rollback) { error.addSuppressed(rollback); }
                if (error instanceof java.util.concurrent.CancellationException) throw error;
                throw new SqlImportService.ImportFailure(completed, line, error);
            } finally {
                try {
                    if (identityInsertOpen) try (var statement = connection.createStatement()) {
                        statement.execute("SET IDENTITY_INSERT " + identityTarget + " OFF");
                    } catch (SQLException ignored) { /* A rollback may already have removed the table. */ }
                } finally { if (transactional) connection.setAutoCommit(true); }
            }
        }
    }

    private static void validateScope(String sql, DatabaseType type, String catalog) throws SQLException {
        if (type != DatabaseType.POSTGRESQL && type != DatabaseType.SQLSERVER) return;
        var tokens = QueryEditSupport.tokenize(sql);
        if (tokens.isEmpty()) return;
        var first = tokens.get(0);
        if (first.keyword("USE") || tokens.size() > 1 && tokens.get(1).keyword("DATABASE")
                && (first.keyword("CREATE") || first.keyword("DROP") || first.keyword("ALTER") || first.keyword("BACKUP")
                || first.keyword("RESTORE"))) throw new SQLException("El archivo intenta cambiar o administrar la base seleccionada.");
        if (type != DatabaseType.SQLSERVER) return;
        Set<String> contexts = Set.of("FROM", "JOIN", "INTO", "UPDATE", "REFERENCES", "TABLE", "VIEW", "IDENTITY_INSERT");
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var keyword = tokens.get(i);
            if (keyword.identifier() || !contexts.contains(keyword.value().toUpperCase(Locale.ROOT))) continue;
            int start = i + 1;
            if (start + 1 < tokens.size() && tokens.get(start).keyword("IF") && tokens.get(start + 1).keyword("EXISTS")) start += 2;
            if (start + 3 >= tokens.size() || !tokens.get(start).name() || !tokens.get(start + 1).keyword(".")) continue;
            boolean qualified = tokens.get(start + 2).keyword(".")
                    || tokens.get(start + 2).name() && tokens.get(start + 3).keyword(".");
            if (qualified && (!tokens.get(start).value().equalsIgnoreCase(catalog)
                    || start + 5 < tokens.size() && tokens.get(start + 5).keyword(".")))
                throw new SQLException("El archivo incluye un nombre calificado fuera de la base seleccionada.");
        }
    }

    private static void requireCatalog(Connection connection, DatabaseType type, String database) throws SQLException {
        if ((type == DatabaseType.POSTGRESQL && !Objects.toString(database, "").equals(connection.getCatalog()))
                || (type == DatabaseType.SQLSERVER && !Objects.toString(database, "").equalsIgnoreCase(connection.getCatalog())))
            throw new SQLException("La conexión del respaldo debe estar abierta en la base seleccionada.");
    }

    private static void writeDrops(Connection connection, DatabaseType type, String database, List<SqlBackupService.ObjectInfo> objects,
                                   String kind, Writer writer) throws SQLException, IOException {
        for (int i = objects.size() - 1; i >= 0; i--) {
            writer.write("DROP " + kind + " IF EXISTS " + qualified(connection, type, database, objects.get(i).name()) + ";\n");
        }
    }

    private static void writeTableGroupDrop(Connection connection, DatabaseType type, String database,
                                            List<SqlBackupService.ObjectInfo> tables, Writer writer) throws SQLException, IOException {
        List<String> names = new ArrayList<>();
        for (var table : tables) names.add(qualified(connection, type, database, table.name()));
        // RESTRICT permits dependencies within the group while protecting objects outside it.
        if (!names.isEmpty()) writer.write("DROP TABLE IF EXISTS " + String.join(", ", names) + " RESTRICT;\n");
    }

    private static List<SqlBackupService.ObjectInfo> sqlServerTableCreationOrder(Connection connection, String database,
                                                                                List<SqlBackupService.ObjectInfo> tables)
            throws SQLException {
        String scope = schema(connection, database);
        var pending = new LinkedHashMap<String, SqlBackupService.ObjectInfo>();
        var dependencies = new HashMap<String, Set<String>>();
        var metadata = connection.getMetaData();
        for (var table : tables) {
            pending.put(table.name(), table);
            Set<String> parents = new HashSet<>();
            try (var keys = metadata.getImportedKeys(catalog(connection, database), scope, table.name())) {
                while (keys.next()) {
                    String parent = keys.getString("PKTABLE_NAME");
                    if (!table.name().equals(parent) && Objects.equals(scope, keys.getString("PKTABLE_SCHEM"))) {
                        parents.add(parent);
                    }
                }
            }
            dependencies.put(table.name(), parents);
        }
        var ordered = new ArrayList<SqlBackupService.ObjectInfo>();
        while (!pending.isEmpty()) {
            var ready = pending.keySet().stream()
                    .filter(name -> Collections.disjoint(dependencies.get(name), pending.keySet())).toList();
            if (ready.isEmpty()) {
                // The dump can still be restored to an empty database. Existing cycles require separate review.
                ordered.addAll(pending.values());
                break;
            }
            for (String name : ready) ordered.add(pending.remove(name));
        }
        return ordered;
    }

    private static String createTable(Connection connection, DatabaseType type, String database,
                                      String table, String oracleOwner, List<String> uniqueConstraints) throws SQLException {
        if (type == DatabaseType.SQLITE) {
            try (var statement = connection.prepareStatement("SELECT sql FROM main.sqlite_schema WHERE type='table' AND name=?")) {
                statement.setString(1, table);
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) {
                        String ddl = rows.getString(1);
                        if (ddl != null && !ddl.stripLeading().toUpperCase(Locale.ROOT).startsWith("CREATE VIRTUAL TABLE")) return ddl;
                        throw new SQLException("El respaldo de tablas virtuales SQLite requiere las herramientas nativas.");
                    }
                }
            }
            throw new SQLException("No se encontró la tabla SQLite " + table + ".");
        }
        if (type == DatabaseType.POSTGRESQL) return postgresTable(connection, database, table);
        var metadata = connection.getMetaData();
        String catalog = catalog(connection, database);
        String scope = oracleOwner == null ? schema(connection, database) : oracleOwner;
        List<String> definitions = new ArrayList<>();
        try (var rows = metadata.getColumns(catalog, metadataPattern(metadata, scope), metadataPattern(metadata, table), "%")) {
            while (rows.next()) {
                if (!matchesSchema(rows, scope) || !table.equals(rows.getString("TABLE_NAME"))) continue;
                var column = new Column(rows.getString("COLUMN_NAME"), rows.getInt("DATA_TYPE"), rows.getString("TYPE_NAME"),
                        rows.getInt("COLUMN_SIZE"), rows.getInt("DECIMAL_DIGITS"),
                        rows.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls, rows.getString("COLUMN_DEF"),
                        "YES".equalsIgnoreCase(safe(rows, "IS_AUTOINCREMENT")));
                if ("YES".equalsIgnoreCase(safe(rows, "IS_GENERATEDCOLUMN")))
                    throw new SQLException("La columna calculada " + table + "." + column.name() + " requiere un respaldo nativo.");
                var definition = new StringBuilder(quote(type, column.name())).append(' ').append(renderType(type, column));
                if (column.autoIncrement()) definition.append(identity(type));
                else if (column.defaultValue() != null && !column.defaultValue().isBlank())
                    definition.append(" DEFAULT ").append(column.defaultValue());
                if (!column.nullable()) definition.append(" NOT NULL");
                definitions.add(definition.toString());
            }
        }
        if (definitions.isEmpty()) throw new SQLException("No se pudieron leer las columnas de " + table);
        var ordered = new TreeMap<Short, String>();
        try (var rows = metadata.getPrimaryKeys(catalog, scope, table)) {
            while (rows.next()) ordered.put(rows.getShort("KEY_SEQ"), quote(type, rows.getString("COLUMN_NAME")));
        }
        if (!ordered.isEmpty()) definitions.add("PRIMARY KEY" + (type == DatabaseType.SQLSERVER
                && sqlServerPrimaryNonClustered(connection, qualified(connection, type, database, table)) ? " NONCLUSTERED" : "")
                + " (" + String.join(",", ordered.values()) + ")");
        if (type == DatabaseType.SQLSERVER || type == DatabaseType.H2) {
            var item = new SchemaItem(SchemaItem.Kind.TABLE, catalog, scope, table, "");
            definitions.addAll(CheckTransfer.read(connection, type, item, connection, type,
                    type == DatabaseType.SQLSERVER ? "[" : "\"", Map.of(), TransferCompatibilityPolicy.Mode.STRICT).clauses());
        }
        definitions.addAll(uniqueConstraints);
        return tableDdl(connection, type, database, table, definitions);
    }

    private static Map<String, List<String>> h2UniqueConstraints(Connection connection, String scope) throws SQLException {
        record Constraint(String table, String name, String nullsDistinct) {}
        Map<Constraint, List<String>> columns = new LinkedHashMap<>();
        try (var statement = connection.prepareStatement("""
                SELECT c.*, k.COLUMN_NAME AS KEY_COLUMN
                FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS c
                JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE k
                  ON k.CONSTRAINT_CATALOG=c.CONSTRAINT_CATALOG
                 AND k.CONSTRAINT_SCHEMA=c.CONSTRAINT_SCHEMA AND k.CONSTRAINT_NAME=c.CONSTRAINT_NAME
                WHERE c.TABLE_SCHEMA=? AND c.CONSTRAINT_TYPE='UNIQUE'
                ORDER BY c.TABLE_NAME, c.CONSTRAINT_NAME, k.ORDINAL_POSITION
                """)) {
            statement.setString(1, scope);
            try (var rows = statement.executeQuery()) {
                int nullsColumn = 0;
                var metadata = rows.getMetaData();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    if ("NULLS_DISTINCT".equalsIgnoreCase(metadata.getColumnLabel(i))) nullsColumn = i;
                }
                while (rows.next()) {
                    var key = new Constraint(rows.getString("TABLE_NAME"), rows.getString("CONSTRAINT_NAME"),
                            nullsColumn == 0 ? null : rows.getString(nullsColumn));
                    columns.computeIfAbsent(key, ignored -> new ArrayList<>())
                            .add(quote(DatabaseType.H2, rows.getString("KEY_COLUMN")));
                }
            }
        }
        Map<String, List<String>> definitions = new HashMap<>();
        for (var entry : columns.entrySet()) {
            var key = entry.getKey();
            String nullMode = switch (Objects.toString(key.nullsDistinct(), "")) {
                case "" -> "";
                case "YES" -> " NULLS DISTINCT";
                case "NO" -> " NULLS NOT DISTINCT";
                case "ALL" -> " NULLS ALL DISTINCT";
                default -> throw new SQLException("No se reconoce el tratamiento de NULL de la restricción " + key.name());
            };
            definitions.computeIfAbsent(key.table(), ignored -> new ArrayList<>())
                    .add("CONSTRAINT " + quote(DatabaseType.H2, key.name()) + " UNIQUE" + nullMode
                            + " (" + String.join(", ", entry.getValue()) + ")");
        }
        return definitions;
    }

    private static void writeH2ForeignKeys(Connection connection, String database,
                                           List<SqlBackupService.ObjectInfo> tables, Writer out,
                                           SqlTransferControl control) throws SQLException, IOException {
        var type = DatabaseType.H2;
        String scope = schema(connection, database);
        for (var table : tables) {
            control.check();
            for (var key : ForeignKeyDefinition.read(connection, type, scope, table.name())) {
                String child = quote(type, table.name());
                String parent = quote(type, key.parentTable());
                if (key.parentDatabase() != null && !key.parentDatabase().equals(scope)) {
                    parent = quote(type, key.parentDatabase()) + "." + parent;
                }
                String localColumns = String.join(", ", key.columns().stream().map(pair -> quote(type, pair.local())).toList());
                String parentColumns = String.join(", ", key.columns().stream().map(pair -> quote(type, pair.referenced())).toList());
                out.write("ALTER TABLE " + child + " ADD CONSTRAINT " + quote(type, key.name())
                        + " FOREIGN KEY (" + localColumns + ") REFERENCES " + parent + " (" + parentColumns + ")"
                        + " ON DELETE " + key.onDelete() + " ON UPDATE " + key.onUpdate() + ";\n");
            }
        }
    }

    private static String postgresTable(Connection connection, String database, String table) throws SQLException {
        List<String> definitions = new ArrayList<>();
        try (var statement = connection.prepareStatement("""
                SELECT a.attname, pg_catalog.format_type(a.atttypid, a.atttypmod), a.attnotnull,
                       a.attidentity, a.attgenerated, pg_catalog.pg_get_expr(d.adbin, d.adrelid)
                FROM pg_catalog.pg_attribute a
                LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
                WHERE a.attrelid=pg_catalog.to_regclass(?) AND a.attnum>0 AND NOT a.attisdropped
                ORDER BY a.attnum
                """)) {
            statement.setString(1, qualified(connection, DatabaseType.POSTGRESQL, database, table));
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = rows.getString(1);
                    String defaultSql = rows.getString(6);
                    StringBuilder column = new StringBuilder(quote(DatabaseType.POSTGRESQL, name)).append(' ').append(rows.getString(2));
                    if (!rows.getString(5).isEmpty()) column.append(" GENERATED ALWAYS AS (").append(defaultSql).append(") STORED");
                    else if (!rows.getString(4).isEmpty() || ownsSequence(connection, database, table, name))
                        column.append(" GENERATED ").append("a".equals(rows.getString(4)) ? "ALWAYS" : "BY DEFAULT").append(" AS IDENTITY");
                    else if (defaultSql != null) column.append(" DEFAULT ").append(defaultSql);
                    if (rows.getBoolean(3)) column.append(" NOT NULL");
                    definitions.add(column.toString());
                }
            }
        }
        if (definitions.isEmpty()) throw new SQLException("No se pudieron leer las columnas de " + table);
        try (var statement = connection.prepareStatement("""
                SELECT conname, pg_catalog.pg_get_constraintdef(oid)
                FROM pg_catalog.pg_constraint
                WHERE conrelid=pg_catalog.to_regclass(?) AND contype IN ('p','u','c','x') AND convalidated ORDER BY conname
                """)) {
            statement.setString(1, qualified(connection, DatabaseType.POSTGRESQL, database, table));
            try (var rows = statement.executeQuery()) {
                while (rows.next()) definitions.add("CONSTRAINT " + quote(DatabaseType.POSTGRESQL, rows.getString(1)) + " " + rows.getString(2));
            }
        }
        return tableDdl(connection, DatabaseType.POSTGRESQL, database, table, definitions);
    }

    private static boolean ownsSequence(Connection connection, String database, String table, String column) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_catalog.pg_get_serial_sequence(?,?) IS NOT NULL")) {
            statement.setString(1, qualified(connection, DatabaseType.POSTGRESQL, database, table));
            statement.setString(2, column);
            try (var rows = statement.executeQuery()) { return rows.next() && rows.getBoolean(1); }
        }
    }

    private static void writePostgresRelations(Connection connection, String database, List<SqlBackupService.ObjectInfo> tables,
                                               Writer writer, SqlTransferControl control) throws SQLException, IOException {
        var type = DatabaseType.POSTGRESQL;
        try (var indexes = connection.prepareStatement("""
                SELECT pg_catalog.pg_get_indexdef(i.indexrelid) FROM pg_catalog.pg_index i
                WHERE i.indrelid=pg_catalog.to_regclass(?) AND i.indisvalid
                  AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_constraint c
                                  WHERE c.conindid=i.indexrelid AND c.conrelid=i.indrelid AND c.contype IN ('p','u','x'))
                ORDER BY i.indexrelid
                """);
             var constraints = connection.prepareStatement("""
                SELECT conname, pg_catalog.pg_get_constraintdef(oid)
                FROM pg_catalog.pg_constraint WHERE conrelid=pg_catalog.to_regclass(?)
                  AND (contype='f' OR contype='c' AND NOT convalidated)
                ORDER BY conname
                """)) {
            for (var table : tables) {
                control.check();
                indexes.setString(1, qualified(connection, type, database, table.name()));
                try (var rows = indexes.executeQuery()) { while (rows.next()) writer.write(rows.getString(1) + ";\n"); }
            }
            for (var table : tables) {
                control.check();
                String reference = qualified(connection, type, database, table.name());
                constraints.setString(1, reference);
                try (var rows = constraints.executeQuery()) {
                    while (rows.next()) writer.write("ALTER TABLE " + reference + " ADD CONSTRAINT "
                            + quote(type, rows.getString(1)) + " " + rows.getString(2) + ";\n");
                }
            }
        }
    }

    private static boolean sqlServerPrimaryNonClustered(Connection connection, String target) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT type FROM sys.indexes WHERE object_id=OBJECT_ID(?) AND is_primary_key=1")) {
            statement.setString(1, target);
            try (var rows = statement.executeQuery()) { return rows.next() && rows.getInt(1) == 2; }
        }
    }

    private static void writeSqlServerRelations(Connection connection, String database, List<SqlBackupService.ObjectInfo> tables,
                                                 Writer writer, SqlTransferControl control) throws SQLException, IOException {
        var type = DatabaseType.SQLSERVER;
        for (var table : tables) {
            control.check();
            String reference = qualified(connection, type, database, table.name());
            var item = new SchemaItem(SchemaItem.Kind.TABLE, catalog(connection, database), schema(connection, database), table.name(), "");
            Set<String> columns = new HashSet<>();
            for (var column : dataColumns(connection, type, database, table.name(), reference, null)) columns.add(column.name());
            for (String ddl : IndexTransfer.sqlServerBackupStatements(connection, item, columns, reference)) writer.write(ddl + ";\n");
        }
        try (var statement = connection.prepareStatement("""
                SELECT fk.name, SCHEMA_NAME(parent.schema_id), parent.name, childColumn.name, parentColumn.name,
                       REPLACE(fk.delete_referential_action_desc,'_',' '), REPLACE(fk.update_referential_action_desc,'_',' '),
                       fk.is_not_trusted, fk.is_disabled, fk.is_not_for_replication
                FROM sys.foreign_keys fk
                JOIN sys.foreign_key_columns fkc ON fkc.constraint_object_id=fk.object_id
                JOIN sys.tables parent ON parent.object_id=fk.referenced_object_id
                JOIN sys.columns childColumn ON childColumn.object_id=fkc.parent_object_id AND childColumn.column_id=fkc.parent_column_id
                JOIN sys.columns parentColumn ON parentColumn.object_id=fkc.referenced_object_id AND parentColumn.column_id=fkc.referenced_column_id
                WHERE fk.parent_object_id=OBJECT_ID(?)
                ORDER BY fk.object_id, fkc.constraint_column_id
                """)) {
            for (var table : tables) {
                control.check();
                String reference = qualified(connection, type, database, table.name());
                statement.setString(1, reference);
                record Constraint(String name, String parent, String delete, String update, boolean untrusted, boolean disabled, boolean replication) {}
                var constraints = new LinkedHashMap<Constraint, List<ForeignKeyDefinition.ColumnPair>>();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        var constraint = new Constraint(rows.getString(1), quote(type, rows.getString(2)) + "." + quote(type, rows.getString(3)),
                                rows.getString(6), rows.getString(7), rows.getBoolean(8), rows.getBoolean(9), rows.getBoolean(10));
                        constraints.computeIfAbsent(constraint, ignored -> new ArrayList<>())
                                .add(new ForeignKeyDefinition.ColumnPair(rows.getString(4), rows.getString(5)));
                    }
                }
                for (var entry : constraints.entrySet()) {
                    var constraint = entry.getKey();
                    var pairs = entry.getValue();
                    var local = pairs.stream().map(pair -> quote(type, pair.local())).toList();
                    var referenced = pairs.stream().map(pair -> quote(type, pair.referenced())).toList();
                    String name = quote(type, constraint.name());
                    writer.write("ALTER TABLE " + reference + (constraint.untrusted() ? " WITH NOCHECK" : " WITH CHECK")
                            + " ADD CONSTRAINT " + name + " FOREIGN KEY (" + String.join(", ", local) + ") REFERENCES "
                            + constraint.parent() + " (" + String.join(", ", referenced) + ") ON DELETE " + constraint.delete()
                            + " ON UPDATE " + constraint.update() + (constraint.replication() ? " NOT FOR REPLICATION" : "") + ";\n");
                    if (constraint.disabled()) writer.write("ALTER TABLE " + reference + " NOCHECK CONSTRAINT " + name + ";\n");
                }
            }
        }
    }

    private static void writeSqliteAuxiliary(Connection connection, List<SqlBackupService.ObjectInfo> objects,
                                             String objectType, Writer writer) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                SELECT sql FROM main.sqlite_schema
                WHERE tbl_name=? AND type=? AND sql IS NOT NULL ORDER BY name
                """)) {
            statement.setString(2, objectType);
            for (var object : objects) {
                statement.setString(1, object.name());
                try (var rows = statement.executeQuery()) { while (rows.next()) writer.write(rows.getString(1) + ";\n"); }
            }
        }
    }

    private static List<SqlBackupService.ObjectInfo> orderedViews(Connection connection, DatabaseType type,
                                                                  List<SqlBackupService.ObjectInfo> views) throws SQLException {
        if (type != DatabaseType.POSTGRESQL || views.size() < 2) return views;
        var pending = new LinkedHashMap<String, SqlBackupService.ObjectInfo>();
        for (var view : views) pending.put(view.name(), view);
        Map<String, Set<String>> dependencies = new HashMap<>();
        try (var statement = connection.prepareStatement("""
                SELECT DISTINCT rel.relname FROM pg_catalog.pg_rewrite r
                JOIN pg_catalog.pg_depend d ON d.classid='pg_rewrite'::regclass AND d.objid=r.oid
                JOIN pg_catalog.pg_class rel ON d.refclassid='pg_class'::regclass AND d.refobjid=rel.oid
                JOIN pg_catalog.pg_namespace n ON n.oid=rel.relnamespace
                WHERE r.ev_class=pg_catalog.to_regclass(?) AND rel.relkind='v' AND rel.oid<>r.ev_class
                  AND n.nspname=current_schema()
                """)) {
            for (var view : views) {
                var names = new HashSet<String>();
                statement.setString(1, qualified(connection, type, "", view.name()));
                try (var rows = statement.executeQuery()) { while (rows.next()) names.add(rows.getString(1)); }
                dependencies.put(view.name(), names);
            }
        }
        List<SqlBackupService.ObjectInfo> ordered = new ArrayList<>();
        while (!pending.isEmpty()) {
            var ready = pending.keySet().stream().filter(name -> Collections.disjoint(dependencies.get(name), pending.keySet())).toList();
            if (ready.isEmpty()) throw new SQLException("No se pudo ordenar las dependencias entre vistas.");
            for (String name : ready) ordered.add(pending.remove(name));
        }
        return ordered;
    }

    private static String tableDdl(Connection connection, DatabaseType type, String database, String table,
                                   List<String> definitions) throws SQLException {
        return "CREATE TABLE " + qualified(connection, type, database, table) + " (\n  " + String.join(",\n  ", definitions) + "\n)";
    }

    private static String renderType(DatabaseType type, Column column) {
        String name = column.typeName() == null ? "VARCHAR" : column.typeName().replaceFirst("(?i) identity$", "");
        String upper = name.toUpperCase(Locale.ROOT);
        if (type == DatabaseType.ORACLE && upper.equals("RAW") && column.size() > 0)
            return name + "(" + column.size() + ")";
        if (upper.contains("CHAR") || upper.contains("BINARY")) {
            if (type == DatabaseType.SQLSERVER && column.size() > 8000
                    && (upper.equals("VARCHAR") || upper.equals("NVARCHAR") || upper.equals("VARBINARY"))) return name + "(max)";
            return name + (column.size() > 0 ? "(" + column.size() + ")" : "");
        }
        if (Set.of(Types.NUMERIC, Types.DECIMAL).contains(column.jdbcType()) && column.size() > 0)
            return name + "(" + column.size() + "," + Math.max(0, column.scale()) + ")";
        return name;
    }

    private static String identity(DatabaseType type) {
        return type == DatabaseType.SQLSERVER ? " IDENTITY(1,1)" : " GENERATED BY DEFAULT AS IDENTITY";
    }

    private record DataColumn(String name, boolean identity) {}

    private static List<DataColumn> dataColumns(Connection connection, DatabaseType type, String database,
                                                String table, String target, String oracleOwner) throws SQLException {
        var columns = new ArrayList<DataColumn>();
        if (type == DatabaseType.SQLITE) {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("PRAGMA main.table_xinfo(" + quote(type, table) + ")")) {
                while (rows.next()) if (rows.getInt("hidden") == 0) columns.add(new DataColumn(rows.getString("name"), false));
            }
        } else if (type == DatabaseType.POSTGRESQL) {
            try (var statement = connection.prepareStatement("""
                    SELECT attname, pg_catalog.pg_get_serial_sequence(?,attname) IS NOT NULL
                    FROM pg_catalog.pg_attribute WHERE attrelid=pg_catalog.to_regclass(?)
                      AND attnum>0 AND NOT attisdropped AND attgenerated='' ORDER BY attnum
                    """)) {
                statement.setString(1, target); statement.setString(2, target);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) columns.add(new DataColumn(rows.getString(1), rows.getBoolean(2)));
                }
            }
        } else {
            var metadata = connection.getMetaData();
            String scope = oracleOwner == null ? schema(connection, database) : oracleOwner;
            try (var rows = metadata.getColumns(catalog(connection, database), metadataPattern(metadata, scope),
                    metadataPattern(metadata, table), "%")) {
                while (rows.next()) {
                    if (!matchesSchema(rows, scope) || !table.equals(rows.getString("TABLE_NAME"))) continue;
                    String name = rows.getString("COLUMN_NAME");
                    boolean identity = "YES".equalsIgnoreCase(safe(rows, "IS_AUTOINCREMENT"));
                    if (!"YES".equalsIgnoreCase(safe(rows, "IS_GENERATEDCOLUMN")))
                        columns.add(new DataColumn(name, identity));
                }
            }
        }
        if (columns.isEmpty()) throw new SQLException("No se encontraron columnas exportables en " + table + ".");
        return List.copyOf(columns);
    }

    private static long writeData(Connection connection, DatabaseType type, String database, String table,
                                  String oracleOwner, Writer out, SqlTransferControl control) throws Exception {
        String target = qualified(connection, type, database, table);
        String source = oracleOwner == null ? target : quote(type, oracleOwner) + "." + target;
        var columns = dataColumns(connection, type, database, table, target, oracleOwner);
        boolean identity = columns.stream().anyMatch(DataColumn::identity);
        String columnList = String.join(", ", columns.stream().map(column -> quote(type, column.name())).toList());
        if (identity && type == DatabaseType.SQLSERVER) out.write("SET IDENTITY_INSERT " + target + " ON;\n");
        String insert = "INSERT INTO " + target + " (" + columnList + ")"
                + (identity && type == DatabaseType.POSTGRESQL ? " OVERRIDING SYSTEM VALUE" : "") + " VALUES (";
        long count = 0;
        try (var statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            statement.setFetchSize(256); control.active(statement);
            try (var rows = statement.executeQuery("SELECT " + columnList + " FROM " + source)) {
                var metadata = rows.getMetaData();
                while (rows.next()) {
                    control.check(); out.write(insert);
                    for (int i = 1; i <= columns.size(); i++) {
                        if (i > 1) out.write(',');
                        writeValue(rows, i, metadata.getColumnType(i), type, out);
                    }
                    out.write(");\n"); count++;
                }
            } finally { control.active(null); }
        }
        if (identity && type == DatabaseType.SQLSERVER) out.write("SET IDENTITY_INSERT " + target + " OFF;\n");
        if (type == DatabaseType.POSTGRESQL && count > 0) for (var column : columns) {
            if (!column.identity()) continue;
            String expression = quote(type, column.name());
            out.write("SELECT pg_catalog.setval(pg_catalog.pg_get_serial_sequence(" + literal(type, target)
                    + ", " + literal(type, column.name()) + "), MAX(" + expression + "), TRUE) FROM " + target + ";\n");
        }
        return count;
    }

    private static void writeValue(ResultSet result, int index, int jdbcType, DatabaseType type, Writer out) throws SQLException, IOException {
        if (Set.of(Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB).contains(jdbcType)) {
            byte[] value = result.getBytes(index);
            if (value == null) { out.write("NULL"); return; }
            String hex = HexFormat.of().formatHex(value);
            out.write(switch (type) {
                case POSTGRESQL -> "decode('" + hex + "','hex')";
                case SQLSERVER -> "0x" + hex;
                case ORACLE -> "hextoraw('" + hex + "')";
                default -> "X'" + hex + "'";
            });
            return;
        }
        Object sqlite = type == DatabaseType.SQLITE ? result.getObject(index) : null;
        if (sqlite instanceof byte[] bytes) {
            out.write("X'" + HexFormat.of().formatHex(bytes) + "'");
            return;
        }
        String value = result.getString(index);
        if (value == null) { out.write("NULL"); return; }
        if (sqlite instanceof Number || Set.of(Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC,
                Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE).contains(jdbcType)
                && value.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")) {
            out.write(value); return;
        }
        if (jdbcType == Types.BOOLEAN || jdbcType == Types.BIT && type != DatabaseType.POSTGRESQL) {
            out.write(type == DatabaseType.POSTGRESQL ? (result.getBoolean(index) ? "TRUE" : "FALSE") : (result.getBoolean(index) ? "1" : "0"));
            return;
        }
        out.write(literal(type, value));
    }

    private static String literal(DatabaseType type, String value) {
        if (type == DatabaseType.SQLITE && value.indexOf(0) >= 0) return "CAST(X'" + HexFormat.of().formatHex(value.getBytes(StandardCharsets.UTF_8)) + "' AS TEXT)";
        return (type == DatabaseType.SQLSERVER ? "N'" : "'") + value.replace("'", "''") + "'";
    }

    private static String viewDefinition(Connection connection, DatabaseType type, String database,
                                         String view, String oracleOwner) throws SQLException {
        String sql = switch (type) {
            case POSTGRESQL -> "SELECT definition FROM pg_catalog.pg_views WHERE schemaname=current_schema() AND viewname=?";
            case SQLSERVER -> "SELECT OBJECT_DEFINITION(OBJECT_ID(?))";
            case ORACLE -> "SELECT text FROM all_views WHERE view_name=? AND owner=?";
            case SQLITE -> "SELECT sql FROM main.sqlite_schema WHERE type='view' AND name=?";
            case H2 -> "SELECT VIEW_DEFINITION FROM INFORMATION_SCHEMA.VIEWS WHERE TABLE_SCHEMA=CURRENT_SCHEMA AND TABLE_NAME=?";
            default -> throw new IllegalArgumentException();
        };
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, type == DatabaseType.SQLSERVER ? qualified(connection, type, database, view) : view);
            if (type == DatabaseType.ORACLE) statement.setString(2, oracleOwner);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return "";
                String definition = rows.getString(1);
                if (definition == null) return "";
                return definition.stripLeading().toUpperCase(Locale.ROOT).startsWith("CREATE") ? definition
                        : "CREATE VIEW " + qualified(connection, type, database, view) + " AS " + definition;
            }
        }
    }

    private static String qualified(Connection connection, DatabaseType type, String database, String object) throws SQLException {
        if (type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER) {
            String scope = schema(connection, database);
            return quote(type, scope == null || scope.isBlank() ? (type == DatabaseType.SQLSERVER ? "dbo" : "public") : scope)
                    + "." + quote(type, object);
        }
        return quote(type, object);
    }

    private static String quote(DatabaseType type, String name) {
        return IndexTransfer.quoted(name, type == DatabaseType.SQLSERVER ? "[" : "\"");
    }

    private static String catalog(Connection connection, String database) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        if (product.contains("sqlite") || product.contains("oracle")) return null;
        return connection.getCatalog();
    }

    private static String schema(Connection connection, String database) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        if (product.contains("sqlite")) return null;
        if (product.contains("oracle")) return JdbcDatabaseContext.oracleSchema(connection);
        String scope = connection.getSchema();
        return product.contains("sql server") && (scope == null || scope.isBlank()) ? "dbo" : scope;
    }

    private static boolean matchesSchema(ResultSet rows, String schema) throws SQLException {
        return schema == null || schema.equals(rows.getString("TABLE_SCHEM"));
    }

    private static String metadataPattern(DatabaseMetaData metadata, String identifier) throws SQLException {
        if (identifier == null) return null;
        String escape = metadata.getSearchStringEscape();
        if (escape == null || escape.isEmpty()) return identifier;
        return identifier.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
    }

    private static String safe(ResultSet row, String column) {
        try { return row.getString(column); } catch (SQLException ignored) { return ""; }
    }
}
