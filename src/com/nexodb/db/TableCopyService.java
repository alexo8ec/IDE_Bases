package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static com.nexodb.util.I18n.tr;

/** JDBC table transfer shared by the desktop and the headless scheduler. */
public final class TableCopyService {
    private TableCopyService() {}

    public static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly) throws Exception {
        return copyTable(source, table, target, targetDatabase, targetName, structure, data, replace, missingOnly,
                TransferCompatibilityPolicy.Mode.COMPATIBLE);
    }

    public static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly,
                                TransferCompatibilityPolicy.Mode compatibilityMode) throws Exception {
        if (structure && !target.connection().getAutoCommit()) {
            throw new SQLException(tr("Finaliza la transacción del destino antes de copiar la estructura."));
        }
        List<ColumnDef> columns = columns(source, table);
        if (columns.isEmpty()) throw new SQLException(tr("La tabla de origen no tiene columnas visibles."));
        Map<String, MysqlCopyTemporal> temporal = MysqlCopyTemporal.read(source, table, target, columns);
        if (temporal.values().stream().anyMatch(MysqlCopyTemporal::legacyDate)) {
            if (!target.connection().getAutoCommit() || ManagedConnection.hasActiveTransaction(target.connection())) {
                throw new SQLException(tr("Finaliza la transacción del destino antes de copiar fechas cero de MySQL."));
            }
            try (JdbcSession writer = target.openAuxiliary(false)) {
                MysqlCopyTemporal.matchTimeZone(target.connection(), writer.connection());
                MysqlCopyTemporal.allowLegacyDates(target.connection(), writer.connection());
                CopyReport result = copyTo(source, table, writer, targetDatabase, targetName, structure, data, replace,
                        missingOnly, compatibilityMode, columns, temporal);
                List<String> warnings = new ArrayList<>(result.warnings());
                warnings.add(tr("La copia admitió las fechas cero de MySQL en una sesión aislada. Las nuevas escrituras se rigen por el modo SQL de cada sesión."));
                return new CopyReport(result.destination(), result.inserted(), result.skipped(), warnings);
            }
        }
        return copyTo(source, table, target, targetDatabase, targetName, structure, data, replace,
                missingOnly, compatibilityMode, columns, temporal);
    }

    private static CopyReport copyTo(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                     String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly,
                                     TransferCompatibilityPolicy.Mode compatibilityMode, List<ColumnDef> columns,
                                     Map<String, MysqlCopyTemporal> temporal) throws Exception {
        String destination = qualified(target, targetDatabase, targetName);
        boolean exists = tableExists(target, targetDatabase, targetName);
        List<String> resultWarnings = new ArrayList<>();
        if (structure) {
            if (exists && !replace && !missingOnly) throw new SQLException(tr("La tabla de destino ya existe. Activa “Reemplazar” o usa “Solo filas faltantes”."));
            if (exists && replace) {
                return copyReplacingWithStaging(source, table, target, targetDatabase, targetName, columns, data, compatibilityMode, temporal);
            }
            if (!exists) {
                CreatedTable created = createTableWithFallback(source, table, target, targetDatabase, targetName, columns, compatibilityMode, temporal);
                resultWarnings.addAll(created.warnings());
                try {
                    resultWarnings.addAll(copyIndexes(source, table, target, targetDatabase, targetName, columns, compatibilityMode));
                    CopyData result = data ? copyRows(source, table, target, destination, targetDatabase, targetName, columns, missingOnly,
                            () -> false, temporal) : new CopyData(0, 0);
                    resultWarnings.addAll(com.nexodb.db.TableReferenceTransfer.create(source, table, target,
                            targetDatabase, targetName, compatibilityMode));
                    return new CopyReport(destination, result.inserted(), result.skipped(), resultWarnings);
                } catch (Exception error) {
                    dropQuietly(target, destination);
                    throw error;
                }
            }
        } else if (!exists) {
            throw new SQLException(tr("La tabla de destino no existe. Activa “Copiar estructura”."));
        }
        CopyData result = data ? copyRows(source, table, target, destination, targetDatabase, targetName, columns, missingOnly,
                () -> false, temporal) : new CopyData(0, 0);
        return new CopyReport(destination, result.inserted(), result.skipped(), resultWarnings);
    }

    /**
     * Replaces an existing table only after the new structure and data have been prepared in a
     * temporary table. Engines without a reliable rename primitive fail closed instead of
     * dropping the existing destination.
     */
    private static CopyReport copyReplacingWithStaging(JdbcSession source, SchemaItem table, JdbcSession target,
                                                       String database, String targetName, List<ColumnDef> columns,
                                                       boolean data, TransferCompatibilityPolicy.Mode compatibilityMode,
                                                       Map<String, MysqlCopyTemporal> temporal) throws Exception {
        if (!supportsStagingSwap(target.profile().type())) {
            throw new SQLException("El motor " + target.profile().type().displayName()
                    + " no ofrece un intercambio seguro de tablas en esta versión; no se reemplazó el destino.");
        }
        com.nexodb.db.TableReferenceTransfer.requireNoIncomingReferences(target, database, targetName);
        String stageName = stagingName(target, database, targetName);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        List<String> warnings = new ArrayList<>();
        try {
            CreatedTable created = createTableWithFallback(source, table, target, database, stageName, columns, compatibilityMode, temporal);
            warnings.addAll(created.warnings());
            warnings.addAll(copyIndexes(source, table, target, database, stageName, columns, compatibilityMode));
            CopyData copied = data ? copyRows(source, table, target, staging, database, stageName, columns, false,
                    () -> false, temporal) : new CopyData(0, 0);
            warnings.addAll(com.nexodb.db.TableReferenceTransfer.create(source, table, target,
                    database, stageName, compatibilityMode));
            swapTables(target, database, targetName, stageName);
            warnings.add("La tabla existente se conservó hasta validar la estructura y los datos en staging.");
            return new CopyReport(destination, copied.inserted(), copied.skipped(), warnings);
        } catch (Exception error) {
            dropQuietly(target, staging);
            throw error;
        }
    }

    static List<String> copyIndexes(JdbcSession source, SchemaItem table, JdbcSession target,
                                            String database, String name, List<ColumnDef> columns,
                                            TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return com.nexodb.db.IndexTransfer.create(source, table, target, database, name, primaryKeys(source, table),
                columns.stream().map(ColumnDef::name).collect(java.util.stream.Collectors.toSet()), mode);
    }

    private static CreatedTable createTableWithFallback(JdbcSession source, SchemaItem table, JdbcSession target,
                                                        String database, String name, List<ColumnDef> columns,
                                                        TransferCompatibilityPolicy.Mode compatibilityMode,
                                                        Map<String, MysqlCopyTemporal> temporal) throws SQLException {
        String destination = qualified(target, database, name);
        List<String> warnings = new ArrayList<>();
        try (Statement statement = target.connection().createStatement()) {
            CreatePlan plan = createSql(source, table, target, database, name, columns, Set.of(), compatibilityMode, List.of(), temporal);
            try {
                statement.executeUpdate(plan.sql());
                warnings.addAll(plan.warnings());
                return new CreatedTable(destination, warnings);
            } catch (SQLException error) {
                if (!isDefaultDefinitionError(error)) throw error;
                String invalidColumn = invalidDefaultColumn(error.getMessage());
                if (compatibilityMode == TransferCompatibilityPolicy.Mode.STRICT) {
                    throw new SQLException(tr("El destino rechazó un valor predeterminado al crear la tabla %s. %s",
                            destination, error.getMessage()), error.getSQLState(), error.getErrorCode(), error);
                }
                Set<String> omitted = invalidColumn == null ? allDefaultColumns(columns) : Set.of(invalidColumn);
                CreatePlan fallback = createSql(source, table, target, database, name, columns, omitted,
                        compatibilityMode, List.of(), temporal);
                try {
                    statement.executeUpdate(fallback.sql());
                    warnings.addAll(fallback.warnings());
                    warnings.add(invalidColumn == null
                            ? "Se omitieron los valores predeterminados no portables porque el destino rechazó la definición: " + error.getMessage()
                            : "Se omitió únicamente el valor predeterminado de " + invalidColumn + " porque el destino lo rechazó: " + error.getMessage());
                    return new CreatedTable(destination, warnings);
                } catch (SQLException retryError) {
                    if (invalidColumn == null || !isDefaultDefinitionError(retryError)) throw retryError;
                    CreatePlan safe = createSql(source, table, target, database, name, columns,
                            allDefaultColumns(columns), TransferCompatibilityPolicy.Mode.BEST_EFFORT, List.of(), temporal);
                    statement.executeUpdate(safe.sql());
                    warnings.addAll(safe.warnings());
                    warnings.add("Se omitieron los valores predeterminados no portables después de dos rechazos del destino: " + retryError.getMessage());
                    return new CreatedTable(destination, warnings);
                }
            }
        }
    }

    static List<String> createMigrationTable(JdbcSession source, SchemaItem table, JdbcSession target,
                                              String database, List<ColumnDef> columns, List<String> references) throws SQLException {
        CreatePlan plan = createSql(source, table, target, database, table.name(), columns, Set.of(),
                TransferCompatibilityPolicy.Mode.COMPATIBLE, references, Map.of());
        DatabaseType type = target.profile().type();
        String engine = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB ? " ENGINE=InnoDB" : "";
        try (Statement statement = target.connection().createStatement()) {
            statement.executeUpdate(plan.sql() + engine);
        }
        return plan.warnings();
    }

    private static String stagingName(JdbcSession target, String database, String targetName) throws SQLException {
        String base = targetName + "__adisdb_stage_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String candidate = base;
        for (int index = 0; index < 5 && tableExists(target, database, candidate); index++)
            candidate = targetName + "__adisdb_stage_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        if (tableExists(target, database, candidate)) throw new SQLException("No se pudo reservar una tabla temporal de staging.");
        return candidate;
    }

    private static boolean supportsStagingSwap(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, ORACLE, SQLITE, H2 -> true;
            default -> false;
        };
    }

    private static void swapTables(JdbcSession target, String database, String targetName, String stageName) throws SQLException {
        String quote = identifierQuote(target);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        String backupName = targetName + "__adisdb_backup_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String backup = qualified(target, database, backupName);
        try (Statement statement = target.connection().createStatement()) {
            if (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB) {
                statement.executeUpdate("RENAME TABLE " + destination + " TO " + backup + ", " + staging + " TO " + destination);
                try { statement.executeUpdate("DROP TABLE " + backup); } catch (SQLException cleanup) {
                    // The replacement is already complete; report that the recoverable backup remains.
                    throw new SQLException("La tabla fue reemplazada, pero no se pudo limpiar el respaldo " + backupName + ".", cleanup);
                }
                return;
            }
            String renamed = renameTableSql(target.profile().type(), destination, backupName, quote);
            String promote = renameTableSql(target.profile().type(), staging, targetName, quote);
            statement.executeUpdate(renamed);
            try {
                statement.executeUpdate(promote);
            } catch (SQLException promoteError) {
                try { statement.executeUpdate(renameTableSql(target.profile().type(), backup, targetName, quote)); }
                catch (SQLException restoreError) { promoteError.addSuppressed(restoreError); }
                throw promoteError;
            }
            statement.executeUpdate("DROP TABLE " + backup);
        }
    }

    private static String renameTableSql(DatabaseType type, String qualifiedName, String newName, String quote) {
        if (type == DatabaseType.ORACLE) return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
        return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
    }

    private static void dropQuietly(JdbcSession target, String table) {
        try (Statement statement = target.connection().createStatement()) { statement.executeUpdate("DROP TABLE " + table); }
        catch (SQLException ignored) { }
    }

    private static CopyData copyRows(JdbcSession source, SchemaItem table, JdbcSession target, String destination,
                                     String catalog, String targetName, List<ColumnDef> columns, boolean missingOnly) throws SQLException {
        return copyRows(source, table, target, destination, catalog, targetName, columns, missingOnly, () -> false);
    }

    static CopyData copyRows(JdbcSession source, SchemaItem table, JdbcSession target, String destination,
                             String catalog, String targetName, List<ColumnDef> columns, boolean missingOnly,
                             java.util.function.BooleanSupplier cancelled) throws SQLException {
        return copyRows(source, table, target, destination, catalog, targetName, columns, missingOnly, cancelled, Map.of());
    }

    private static CopyData copyRows(JdbcSession source, SchemaItem table, JdbcSession target, String destination,
                                     String catalog, String targetName, List<ColumnDef> columns, boolean missingOnly,
                                     java.util.function.BooleanSupplier cancelled, Map<String, MysqlCopyTemporal> temporal) throws SQLException {
        boolean sharedMysqlSession = source.connection() == target.connection()
                && MysqlCopyTemporal.supports(source.profile().type());
        if (sharedMysqlSession && source.connection().getAutoCommit()
                && !ManagedConnection.hasActiveTransaction(source.connection())) {
            try (JdbcSession reader = source.openAuxiliary(true)) {
                MysqlCopyTemporal.matchTimeZone(source.connection(), reader.connection());
                return copyRows(reader, table, target, destination, catalog, targetName, columns, missingOnly, cancelled, temporal);
            } catch (SQLException error) {
                throw error;
            } catch (Exception error) {
                throw new SQLException(tr("Falló la sesión auxiliar de la copia de MySQL."), error);
            }
        }
        StringBuilder insert = new StringBuilder("INSERT INTO ").append(destination).append(" (");
        String quote = identifierQuote(target);
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) insert.append(", "); insert.append(quote(columns.get(i).name(), quote));
        }
        insert.append(") VALUES (").append("?,".repeat(columns.size()));
        insert.setLength(insert.length() - 1); insert.append(')');
        List<String> primaryKeys = missingOnly ? primaryKeys(source, table) : List.of();
        if (missingOnly && primaryKeys.isEmpty()) throw new SQLException(
                tr("La tabla no tiene clave primaria. No es posible identificar de forma segura cuáles filas faltan; usa “Insertar todas” o crea una clave primaria."));
        Set<RowKey> existing = missingOnly ? readKeys(target, destination, primaryKeys) : Set.of();
        boolean originalAutoCommit = target.connection().getAutoCommit();
        Savepoint savepoint = null;
        int inserted = 0, skipped = 0, pending = 0;
        try {
            if (originalAutoCommit) target.connection().setAutoCommit(false);
            else savepoint = target.connection().setSavepoint("nexodb_copy_table");
            String sourceQuote = identifierQuote(source);
            String projections = String.join(", ", columns.stream().map(column -> {
                String name = quote(column.name(), sourceQuote);
                MysqlCopyTemporal definition = temporal.get(column.name());
                return definition != null && definition.legacyDate() ? "CAST(" + name + " AS CHAR)" : name;
            }).toList());
            try (IdentityInsert identity = identityInsert(target, catalog, targetName, destination);
                 Statement select = sharedMysqlSession
                         ? source.connection().createStatement() : rowReader(source);
                 ResultSet rows = select.executeQuery("SELECT " + projections + " FROM " + sourceQualified(source, table));
                 PreparedStatement write = target.connection().prepareStatement(insert.toString())) {
                while (rows.next()) {
                    if (cancelled.getAsBoolean()) throw new SQLException(tr("Migración cancelada."));
                    if (missingOnly && existing.contains(sourceKey(rows, columns, primaryKeys))) { skipped++; continue; }
                    for (int col = 1; col <= columns.size(); col++) {
                        int jdbcType = columns.get(col - 1).jdbcType();
                        Object value = transferValue(rows, col, jdbcType);
                        bindValue(write, col, value, jdbcType, target.profile().type());
                    }
                    write.addBatch(); inserted++; pending++;
                    if (pending == 250) { write.executeBatch(); pending = 0; }
                }
                if (pending > 0) write.executeBatch();
            }
            if (originalAutoCommit) target.connection().commit();
            return new CopyData(inserted, skipped);
        } catch (SQLException error) {
            if (originalAutoCommit) target.connection().rollback();
            else if (savepoint != null) target.connection().rollback(savepoint);
            throw error;
        } finally {
            if (originalAutoCommit) target.connection().setAutoCommit(true);
            else if (savepoint != null) try { target.connection().releaseSavepoint(savepoint); } catch (SQLException ignored) {}
        }
    }

    static Statement rowReader(JdbcSession source) throws SQLException {
        Statement statement = source.connection().createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
        try {
            switch (source.profile().type()) {
                case MYSQL -> statement.setFetchSize(Integer.MIN_VALUE);
                case POSTGRESQL, MARIADB, ORACLE, SQLSERVER -> statement.setFetchSize(250);
                default -> { }
            }
            return statement;
        } catch (SQLException error) {
            try { statement.close(); } catch (SQLException close) { error.addSuppressed(close); }
            throw error;
        }
    }

    interface IdentityInsert extends AutoCloseable {
        @Override void close() throws SQLException;
    }

    static IdentityInsert identityInsert(JdbcSession target, String catalog, String name, String destination) throws SQLException {
        if (target.profile().type() != DatabaseType.SQLSERVER) return () -> {};
        var connection = target.connection();
        try (var columns = connection.getMetaData().getColumns(catalog, "dbo", name, null)) {
            while (columns.next()) {
                if (!name.equalsIgnoreCase(columns.getString("TABLE_NAME"))
                        || !"YES".equalsIgnoreCase(columns.getString("IS_AUTOINCREMENT"))) continue;
                try (var statement = connection.createStatement()) {
                    statement.execute("SET IDENTITY_INSERT " + destination + " ON");
                }
                return () -> {
                    try (var statement = connection.createStatement()) {
                        statement.execute("SET IDENTITY_INSERT " + destination + " OFF");
                    }
                };
            }
        }
        return () -> {};
    }

    private static CreatePlan createSql(JdbcSession source, SchemaItem table, JdbcSession target, String database,
                                         String name, List<ColumnDef> columns, Set<String> omittedDefaults,
                                         TransferCompatibilityPolicy.Mode compatibilityMode, List<String> references,
                                         Map<String, MysqlCopyTemporal> temporal) throws SQLException {
        String quote = identifierQuote(target);
        List<String> primary = primaryKeys(source, table);
        List<String> warnings = new ArrayList<>();
        StringBuilder sql = new StringBuilder("CREATE TABLE ").append(qualified(target, database, name)).append(" (\n");
        for (int i = 0; i < columns.size(); i++) {
            ColumnDef col = columns.get(i);
            MysqlCopyTemporal nativeTemporal = temporal.get(col.name());
            if (i > 0) sql.append(",\n");
            boolean sqliteIdentity = target.profile().type() == DatabaseType.SQLITE && col.autoIncrement();
            if (sqliteIdentity && !primary.equals(List.of(col.name()))) {
                throw new SQLException(tr("SQLite requiere una clave primaria entera de una columna para conservar la identidad de ") + col.name());
            }
            sql.append("  ").append(quote(col.name(), quote)).append(' ')
                    .append(sqliteIdentity ? "INTEGER" :
                            nativeTemporal == null ? typeFor(col, target.profile().type()) : nativeTemporal.type());
            if (!col.nullable()) sql.append(" NOT NULL");
            else if (nativeTemporal != null) sql.append(" NULL");
            boolean forcedOmit = omittedDefaults.stream().anyMatch(omittedName -> omittedName.equalsIgnoreCase(col.name()));
            String original = nativeTemporal == null ? col.defaultValue() : nativeTemporal.defaultSql();
            String translated = forcedOmit ? null : nativeTemporal == null
                    ? portableDefault(col, target.profile().type()) : nativeTemporal.portableDefault();
            TransferCompatibilityPolicy.Decision decision = TransferCompatibilityPolicy.defaultDecision(
                    compatibilityMode, col.name(), original, translated);
            if (!decision.safe()) throw new SQLException("El modo estricto rechazó el DEFAULT de " + col.name() + ": " + decision.detail());
            if (!col.autoIncrement() && decision.action() != TransferCompatibilityPolicy.Action.OMIT && !decision.translated().isBlank()) {
                sql.append(" DEFAULT ").append(decision.translated());
            } else if (!col.autoIncrement() && !decision.original().isBlank()) {
                warnings.add(col.name() + ": valor predeterminado omitido (" + decision.original() + ") — " + decision.detail());
            }
            if (nativeTemporal != null && !nativeTemporal.onUpdate().isBlank()) {
                sql.append(" ON UPDATE ").append(nativeTemporal.onUpdate());
            }
            if (col.autoIncrement()) {
                if (sqliteIdentity) sql.append(" PRIMARY KEY AUTOINCREMENT");
                else if (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB) sql.append(" AUTO_INCREMENT");
                else if (target.profile().type() == DatabaseType.SQLSERVER) sql.append(" IDENTITY(1,1)");
                else sql.append(" GENERATED BY DEFAULT AS IDENTITY");
            }
        }
        if (!primary.isEmpty() && !(target.profile().type() == DatabaseType.SQLITE
                && columns.stream().anyMatch(ColumnDef::autoIncrement))) {
            sql.append(",\n  PRIMARY KEY");
            if (source.profile().type() == DatabaseType.SQLSERVER && target.profile().type() == DatabaseType.SQLSERVER) {
                sql.append(" NONCLUSTERED");
            }
            sql.append(" (");
            for (int i = 0; i < primary.size(); i++) { if (i > 0) sql.append(", "); sql.append(quote(primary.get(i), quote)); }
            sql.append(')');
        }
        Map<String, Boolean> numeric = new HashMap<>();
        for (ColumnDef column : columns) {
            numeric.put(column.name(), switch (column.jdbcType()) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL -> true;
                default -> false;
            });
        }
        var checks = com.nexodb.db.CheckTransfer.read(source, table, target, quote, numeric, compatibilityMode);
        for (String check : checks.clauses()) sql.append(",\n  ").append(check);
        for (String reference : references) sql.append(",\n  ").append(reference);
        warnings.addAll(checks.warnings());
        return new CreatePlan(sql.append("\n)").toString(), warnings);
    }

    private static Set<String> allDefaultColumns(List<ColumnDef> columns) {
        Set<String> names = new HashSet<>();
        for (ColumnDef column : columns) if (column.defaultValue() != null && !column.defaultValue().isBlank()) names.add(column.name());
        return names;
    }

    private static boolean isDefaultDefinitionError(SQLException error) {
        String message = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("default") || message.contains("created_at") || message.contains("invalid column definition");
    }

    public static String invalidDefaultColumn(String message) {
        if (message == null || message.isBlank()) return null;
        String[] patterns = {
                "(?i)invalid\\s+default\\s+value\\s+for\\s+['\\\"`]([^'\\\"`]+)['\\\"`]",
                "(?i)default\\s+value\\s+for\\s+(?:column\\s+)?['\\\"`]([^'\\\"`]+)['\\\"`]\\s+is\\s+invalid",
                "(?i)column\\s+['\\\"`]([^'\\\"`]+)['\\\"`].*default"
        };
        for (String expression : patterns) {
            Matcher matcher = Pattern.compile(expression).matcher(message);
            if (matcher.find()) return matcher.group(1).trim();
        }
        return null;
    }

    public static Verification verifyTable(JdbcSession source, SchemaItem table, JdbcSession target,
                                            String targetDatabase, String targetName) throws SQLException {
        String sourceQualified = sourceQualified(source, table);
        String targetQualified = qualified(target, targetDatabase, targetName);
        long sourceRows = countRows(source, sourceQualified);
        long targetRows = countRows(target, targetQualified);
        List<String> keys = primaryKeys(source, table);
        if (keys.isEmpty()) return new Verification(sourceRows, targetRows, Math.max(0, sourceRows - targetRows),
                Math.max(0, targetRows - sourceRows), false);
        Set<RowKey> sourceKeys = readKeys(source, sourceQualified, keys);
        Set<RowKey> targetKeys = readKeys(target, targetQualified, keys);
        long missing = sourceKeys.stream().filter(key -> !targetKeys.contains(key)).count();
        long extra = targetKeys.stream().filter(key -> !sourceKeys.contains(key)).count();
        return new Verification(sourceRows, targetRows, missing, extra, true);
    }

    private static long countRows(JdbcSession session, String table) throws SQLException {
        try (Statement statement = session.connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    private static Set<RowKey> readKeys(JdbcSession session, String table, List<String> keys) throws SQLException {
        String quote = identifierQuote(session);
        String selected = keys.stream().map(key -> quote(key, quote)).collect(java.util.stream.Collectors.joining(", "));
        Set<RowKey> values = new HashSet<>();
        try (Statement statement = session.connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT " + selected + " FROM " + table)) {
            ResultSetMetaData metadata = rs.getMetaData();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= keys.size(); i++) row.add(keyPart(transferValue(rs, i, metadata.getColumnType(i))));
                values.add(new RowKey(List.copyOf(row)));
            }
        }
        return values;
    }

    private static RowKey sourceKey(ResultSet row, List<ColumnDef> columns, List<String> keys) throws SQLException {
        List<String> values = new ArrayList<>();
        for (String key : keys) {
            int index = -1;
            for (int i = 0; i < columns.size(); i++) if (columns.get(i).name().equalsIgnoreCase(key)) { index = i + 1; break; }
            if (index < 0) throw new SQLException(tr("No se encontró la clave primaria ") + key + tr(" entre las columnas de origen."));
            values.add(keyPart(transferValue(row, index, columns.get(index - 1).jdbcType())));
        }
        return new RowKey(List.copyOf(values));
    }

    static Object transferValue(ResultSet rows, int column, int type) throws SQLException {
        return switch (type) {
            case Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> rows.getString(column);
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> rows.getBytes(column);
            case Types.CLOB, Types.NCLOB -> rows.getString(column);
            default -> rows.getObject(column);
        };
    }

    static void bindValue(PreparedStatement statement, int index, Object value, int type, DatabaseType engine) throws SQLException {
        if (value == null) statement.setNull(index, engine == DatabaseType.POSTGRESQL ? Types.NULL : type);
        else if (engine == DatabaseType.POSTGRESQL && temporal(type))
            statement.setObject(index, value, type == Types.TIME_WITH_TIMEZONE ? Types.TIME
                    : type == Types.TIMESTAMP_WITH_TIMEZONE ? Types.TIMESTAMP : type);
        else statement.setObject(index, value);
    }

    private static boolean temporal(int type) {
        return switch (type) {
            case Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> true;
            default -> false;
        };
    }

    private static String keyPart(Object value) {
        if (value == null) return "<NULL>";
        if (value instanceof byte[] bytes) return java.util.Base64.getEncoder().encodeToString(bytes);
        if (value instanceof java.math.BigDecimal decimal) return decimal.stripTrailingZeros().toPlainString();
        return value.toString();
    }

    public static String typeFor(ColumnDef column, DatabaseType target) {
        int type = column.jdbcType();
        int size = Math.max(column.size(), 1);
        return switch (type) {
            case Types.BIT, Types.BOOLEAN -> target == DatabaseType.SQLSERVER || target == DatabaseType.MYSQL || target == DatabaseType.MARIADB ? "BIT" : "BOOLEAN";
            case Types.TINYINT, Types.SMALLINT -> target == DatabaseType.ORACLE ? "NUMBER(5)" : "SMALLINT";
            case Types.INTEGER -> target == DatabaseType.ORACLE ? "NUMBER(10)" : "INTEGER";
            case Types.BIGINT -> target == DatabaseType.ORACLE ? "NUMBER(19)" : "BIGINT";
            case Types.REAL -> "REAL";
            case Types.FLOAT, Types.DOUBLE -> target == DatabaseType.ORACLE ? "BINARY_DOUBLE" : "DOUBLE PRECISION";
            case Types.DECIMAL, Types.NUMERIC -> column.scale() >= 0 ? "DECIMAL(" + size + "," + column.scale() + ")" : "DECIMAL(" + size + ")";
            case Types.CHAR, Types.NCHAR -> target == DatabaseType.SQLSERVER ? "NCHAR(" + size + ")" : "CHAR(" + size + ")";
            case Types.VARCHAR, Types.NVARCHAR -> target == DatabaseType.SQLSERVER ? (size > 4000 ? "NVARCHAR(MAX)" : "NVARCHAR(" + size + ")") : (size > 0 ? "VARCHAR(" + size + ")" : "TEXT");
            case Types.LONGVARCHAR, Types.CLOB, Types.NCLOB, Types.LONGNVARCHAR -> target == DatabaseType.SQLSERVER ? "NVARCHAR(MAX)" : target == DatabaseType.ORACLE ? "CLOB" : "TEXT";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> target == DatabaseType.POSTGRESQL ? "BYTEA" : target == DatabaseType.SQLSERVER ? "VARBINARY(MAX)" : "BLOB";
            case Types.DATE -> "DATE";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> target == DatabaseType.SQLSERVER ? "TIME" : "TIME";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> target == DatabaseType.SQLSERVER ? "DATETIME2" : target == DatabaseType.ORACLE ? "TIMESTAMP" : "TIMESTAMP";
            case Types.SQLXML -> target == DatabaseType.SQLSERVER || target == DatabaseType.POSTGRESQL ? "XML" : "CLOB";
            case Types.OTHER, Types.JAVA_OBJECT -> target == DatabaseType.POSTGRESQL ? "JSONB" : target == DatabaseType.MYSQL || target == DatabaseType.MARIADB ? "JSON" : "TEXT";
            default -> portableTypeName(column.typeName(), target);
        };
    }

    public static String portableDefault(ColumnDef column, DatabaseType target) {
        String value = column.defaultValue();
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        String lower = normalized.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("on update") || lower.contains("nextval(") || lower.contains("0000-00-00") || lower.contains("::")) return null;
        if (lower.equals("current_timestamp") || lower.startsWith("current_timestamp(") || lower.equals("now()")) {
            if (column.jdbcType() == Types.DATE) {
                return target == DatabaseType.SQLSERVER ? "CAST(GETDATE() AS DATE)" : target == DatabaseType.ORACLE ? "CURRENT_DATE" : "CURRENT_DATE";
            }
            return target == DatabaseType.SQLSERVER ? "SYSDATETIME()" : target == DatabaseType.ORACLE ? "CURRENT_TIMESTAMP" : "CURRENT_TIMESTAMP";
        }
        return normalized;
    }

    private static String portableTypeName(String typeName, DatabaseType target) {
        String name = typeName == null || typeName.isBlank() ? "TEXT" : typeName.trim();
        String upper = name.toUpperCase(java.util.Locale.ROOT).replace(" UNSIGNED", "").replace(" ZEROFILL", "");
        if (upper.equals("DATETIME") || upper.startsWith("DATETIME(")) return target == DatabaseType.SQLSERVER ? "DATETIME2" : "TIMESTAMP";
        if (upper.equals("TINYINT(1)")) return target == DatabaseType.SQLSERVER ? "BIT" : "BOOLEAN";
        if (upper.startsWith("ENUM") || upper.startsWith("SET")) return target == DatabaseType.POSTGRESQL ? "TEXT" : "VARCHAR(255)";
        return upper;
    }

    static List<ColumnDef> columns(JdbcSession session, SchemaItem table) throws SQLException {
        List<ColumnDef> values = new ArrayList<>();
        try (ResultSet rs = session.connection().getMetaData().getColumns(table.catalog(), table.schema(), table.name(), "%")) {
            while (rs.next()) {
                if (!table.name().equals(rs.getString("TABLE_NAME"))) continue;
                values.add(new ColumnDef(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE"), rs.getString("TYPE_NAME"),
                    rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"), rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                    rs.getString("COLUMN_DEF"), "YES".equalsIgnoreCase(safe(rs, "IS_AUTOINCREMENT"))));
            }
        }
        return values;
    }

    static List<String> primaryKeys(JdbcSession session, SchemaItem table) throws SQLException {
        record Key(int order, String name) {}
        List<Key> keys = new ArrayList<>();
        try (ResultSet rs = session.connection().getMetaData().getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            while (rs.next()) keys.add(new Key(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME")));
        }
        keys.sort(Comparator.comparingInt(Key::order));
        return keys.stream().map(Key::name).toList();
    }

    public static boolean tableExists(JdbcSession target, String database, String name) throws SQLException {
        if (target.profile().type() == DatabaseType.SQLITE) {
            String scope = database == null || database.isBlank() ? "main" : database;
            try (var statement = target.connection().prepareStatement(
                    "SELECT 1 FROM " + quote(scope, identifierQuote(target))
                            + ".sqlite_schema WHERE type='table' AND name=? COLLATE NOCASE")) {
                statement.setString(1, name);
                try (var rows = statement.executeQuery()) { return rows.next(); }
            }
        }
        String catalog = catalogNamespace(target.profile().type()) ? database : null;
        String schema = target.profile().type() == DatabaseType.SQLSERVER ? "dbo"
                : catalogNamespace(target.profile().type()) ? null : database;
        if (target.profile().type() == DatabaseType.POSTGRESQL) catalog = target.connection().getCatalog();
        try (ResultSet rs = target.connection().getMetaData().getTables(catalog, schema, name, new String[]{"TABLE"})) {
            while (rs.next()) {
                String table = rs.getString("TABLE_NAME");
                boolean exact = target.profile().type() == DatabaseType.POSTGRESQL || target.profile().type() == DatabaseType.H2;
                boolean matches = exact ? name.equals(table) : name.equalsIgnoreCase(table);
                if (matches && (schema == null || schema.equalsIgnoreCase(rs.getString("TABLE_SCHEM")))) return true;
            }
            return false;
        }
    }

    static String qualified(JdbcSession session, String database, String name) throws SQLException {
        String quote = identifierQuote(session);
        String prefix = database == null || database.isBlank() ? "" : quote(database, quote) + ".";
        if (session.profile().type() == DatabaseType.SQLSERVER) prefix += "[dbo].";
        return prefix + quote(name, quote);
    }
    static String sourceQualified(JdbcSession source, SchemaItem table) throws SQLException {
        return switch (source.profile().type()) {
            case SQLSERVER -> {
                String schema = table.schema() == null || table.schema().isBlank() ? "dbo" : table.schema();
                String catalog = table.catalog() == null || table.catalog().isBlank() ? "" : quote(table.catalog(), "[") + ".";
                yield catalog + quote(schema, "[") + "." + quote(table.name(), "[");
            }
            case POSTGRESQL, H2, ORACLE -> qualified(source, table.schema(), table.name());
            default -> qualified(source, namespace(table), table.name());
        };
    }

    static String identifierQuote(JdbcSession session) throws SQLException {
        String quote = session.connection().getMetaData().getIdentifierQuoteString();
        return session.profile().type() == DatabaseType.SQLSERVER ? "[" : quote == null ? "" : quote.trim();
    }
    static String quote(String value, String quote) {
        if (quote.isBlank()) return value;
        String closing = "[".equals(quote) ? "]" : quote;
        return quote + value.replace(closing, closing + closing) + closing;
    }
    public static String copyNamespace(DatabaseType type, SchemaItem item) {
        if (catalogNamespace(type) || type == DatabaseType.SQLITE) return namespace(item);
        return item.schema() == null ? "" : item.schema();
    }
    private static String namespace(SchemaItem item) { return item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.schema() == null ? "" : item.schema(); }
    public static boolean catalogNamespace(DatabaseType type) { return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB || type == DatabaseType.SQLSERVER; }
    private static String safe(ResultSet rs, String column) { try { return rs.getString(column); } catch (SQLException ignored) { return ""; } }

    public record ColumnDef(String name, int jdbcType, String typeName, int size, int scale, boolean nullable,
                             String defaultValue, boolean autoIncrement) {}
    private record CreatePlan(String sql, List<String> warnings) {}
    private record CreatedTable(String destination, List<String> warnings) {}
    private record RowKey(List<String> values) {}
    record CopyData(int inserted, int skipped) {}
    public record Verification(long sourceRows, long targetRows, long missing, long extra, boolean hasKeys) {}
    public record CopyReport(String destination, int inserted, int skipped, List<String> warnings) {
        public CopyReport {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
        public CopyReport(String destination, int inserted, int skipped) {
            this(destination, inserted, skipped, List.of());
        }
    }

}
