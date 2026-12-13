package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static com.nexodb.util.I18n.tr;

/** JDBC table transfer shared by the desktop and the headless scheduler. */
public final class TableCopyService {
    private TableCopyService() {}

    public record Request(String namespace, String name, boolean structure, boolean data, boolean replace,
                          boolean missingOnly, TransferCompatibilityPolicy.Mode compatibility) {
        public Request {
            namespace = Objects.toString(namespace, "");
            if (name == null || name.isBlank() || namespace.indexOf(0) >= 0 || name.indexOf(0) >= 0)
                throw new IllegalArgumentException(tr("Indica la base o esquema y la tabla de destino."));
            Objects.requireNonNull(compatibility);
        }
    }

    record Definition(String table, List<ColumnDef> columns, List<String> keys, List<String> details) {}
    private static final Definition ABSENT = new Definition("", List.of(), List.of(), List.of());
    public record StructurePreview(String sql, List<String> warnings) {
        public StructurePreview { warnings = List.copyOf(warnings); }
    }

    /** The copy dialog reviews the exact options, physical sessions and visible destination definition. */
    public static final class Review {
        private final JdbcSession source, target;
        private final SchemaItem table;
        private final Request request;
        private final JdbcWriteContext sourceContext, targetContext;
        private final List<ColumnDef> sourceColumns;
        private final Definition destination;
        private final boolean isolated;
        private final String confirmation;
        private final String auditId = UUID.randomUUID().toString();
        private boolean consumed;
        private StructurePreview reviewedStructure;

        private Review(JdbcSession source, SchemaItem table, JdbcSession target, Request request,
                       boolean isolated) throws Exception {
            this.source = source;
            this.table = table;
            this.target = target;
            this.request = request;
            this.isolated = isolated;
            try (var sourcePin = ManagedConnection.pin(source.connection());
                 var targetPin = ManagedConnection.pin(target.connection())) {
                requireWritable(target);
                sourceContext = JdbcWriteContext.read(source, source.profile().type());
                targetContext = JdbcWriteContext.read(target, target.profile().type());
                rejectSelfCopy(source, table, target, request, sourceContext.namespace());
                sourceColumns = List.copyOf(columns(source, table));
                if (sourceColumns.isEmpty()) throw new SQLException(tr("La tabla de origen no tiene columnas visibles."));
                destination = definition(target, request.namespace(), request.name());
                if (destination == ABSENT && !request.structure())
                    throw new SQLException(tr("La tabla de destino no existe. Activa “Copiar estructura”."));
                if (destination != ABSENT && request.replace()) {
                    if (!supportsStagingSwap(target.profile().type()))
                        throw new SQLException(tr("El motor de destino no admite el reemplazo seguro."));
                    TableReferenceTransfer.requireNoIncomingReferences(target, request.namespace(), destination.table());
                }
                verifyContexts();
                confirmation = qualified(target, request.namespace(), request.name());
            }
        }

        public String target() { return confirmation; }
        public boolean replacesTable() { return destination != ABSENT && request.replace(); }

        public synchronized StructurePreview previewStructure() throws SQLException {
            if (!request.structure() || (destination != ABSENT && !replacesTable())) return null;
            try (var sourcePin = ManagedConnection.pin(source.connection());
                 var targetPin = ManagedConnection.pin(target.connection())) {
                verifyContexts();
                reviewedStructure = currentStructure();
                return reviewedStructure;
            }
        }

        private StructurePreview currentStructure() throws SQLException {
            var temporal = MysqlCopyTemporal.read(source, table, target, sourceColumns);
            var plan = createSql(source, table, target, request.namespace(),
                    replacesTable() ? destination.table() : request.name(), sourceColumns, Set.of(),
                    request.compatibility(), List.of(), temporal);
            var warnings = new ArrayList<>(plan.warnings());
            if (temporal.values().stream().anyMatch(MysqlCopyTemporal::legacyDate)) {
                warnings.add(tr("La estructura contiene fechas cero de MySQL. La copia usará una sesión aislada."));
            }
            return new StructurePreview(plan.sql(), warnings);
        }

        public synchronized CopyReport execute(String writtenTarget) throws Exception {
            if (consumed || !confirmation.equals(writtenTarget)) {
                audit("BLOCKED");
                throw new SQLException(tr("La confirmación debe coincidir con el destino y solo se puede usar una vez."));
            }
            try (var sourcePin = ManagedConnection.pin(source.connection());
                 var targetPin = ManagedConnection.pin(target.connection())) {
                try {
                    verifyContexts();
                    requireWritable(target);
                    checkDefinition(target, request.namespace(), request.name(), destination);
                    if (!sourceColumns.equals(columns(source, table)))
                        throw new SQLException(tr("La estructura del origen cambió. Vuelve a revisar la copia."));
                    if (reviewedStructure != null && !reviewedStructure.equals(currentStructure()))
                        throw new SQLException(tr("Cambió el SQL convertido. Vuelve a revisar la copia."));
                    verifyContexts();
                } catch (SQLException failure) {
                    audit("BLOCKED");
                    throw failure;
                }
                consumed = true;
                audit("APPROVED");
                try {
                    CopyReport report;
                    if (isolated) {
                        try (var reader = source.openAuxiliary(true); var writer = target.openAuxiliary(false)) {
                            report = executeCopy(reader, table, writer, request, destination, sourceColumns);
                        }
                    } else report = executeCopy(source, table, target, request, destination, sourceColumns);
                    audit("APPLIED");
                    return report;
                } catch (Exception failure) {
                    boolean connectionLost = failure instanceof SQLException sql && isConnectionLoss(sql);
                    if (connectionLost) ManagedConnection.requireReconnect(target.connection());
                    if (failure instanceof ReplacementFailure replacement) audit(replacement.outcome);
                    else if (connectionLost) audit("INDETERMINATE");
                    else audit(failure.getSuppressed().length == 0 ? "FAILED" : "RECOVERY_REQUIRED");
                    throw failure;
                }
            }
        }

        private void verifyContexts() throws SQLException {
            if (!sourceContext.equals(JdbcWriteContext.read(source, source.profile().type()))
                    || !targetContext.equals(JdbcWriteContext.read(target, target.profile().type())))
                throw new SQLException(tr("Cambió la sesión, la transacción o el destino. Vuelve a revisar la copia."));
        }

        private void audit(String outcome) {
            AuditLog.configured().record("TABLE_COPY", target.profile().name(), confirmation, outcome, auditId);
        }
    }

    public static Review review(JdbcSession source, SchemaItem table, JdbcSession target, Request request,
                                boolean isolated) throws Exception {
        if (request.namespace().isBlank()) throw new IllegalArgumentException(tr("Indica la base o esquema de destino."));
        if (!request.structure() && !request.data())
            throw new IllegalArgumentException(tr("Selecciona estructura, datos o ambos."));
        if (request.replace() && !request.structure())
            throw new IllegalArgumentException(tr("Reemplazar requiere copiar la estructura."));
        return new Review(source, table, target, request, isolated);
    }

    private static void requireWritable(JdbcSession target) throws SQLException {
        if (target.profile().readOnly() || target.getReadOnly())
            throw new SQLException(tr("La conexión de destino es de solo lectura."));
    }

    static void rejectSelfCopy(JdbcSession source, SchemaItem table, JdbcSession target, Request request,
                                       JdbcDatabaseContext.Namespace sourceContext) throws Exception {
        var engine = target.profile().type();
        var from = source.endpointProfile();
        var to = target.endpointProfile();
        if (source.profile().type() != engine) return;
        boolean sameServer = source == target || (!from.id().isBlank() && from.id().equals(to.id()))
                || from.jdbcUrl().equals(to.jdbcUrl()) || sameServerAddress(engine, from.jdbcUrl(), to.jdbcUrl());
        if (engine == DatabaseType.POSTGRESQL && !sourceContext.catalog().equals(target.connection().getCatalog()))
            return;
        String namespace = copyNamespace(engine, table);
        if (engine == DatabaseType.SQLITE) {
            try {
                sameServer = java.nio.file.Files.isSameFile(SQLiteSupport.checkpointFile(source.connection()),
                        SQLiteSupport.checkpointFile(target.connection()));
            } catch (SQLException ignored) {
                // Temporary SQLite databases have no comparable file path.
            }
            if (namespace.isBlank()) namespace = "main";
        } else if (namespace.isBlank()) {
            namespace = catalogNamespace(engine) ? sourceContext.catalog() : sourceContext.schema();
        }
        if (sameServer && sameIdentifier(engine, namespace, request.namespace())
                && sameIdentifier(engine, table.name(), request.name()))
            throw new SQLException(tr("El origen y el destino son la misma tabla."));
    }

    private static boolean sameServerAddress(DatabaseType type, String firstUrl, String secondUrl) {
        if (type != DatabaseType.MYSQL && type != DatabaseType.MARIADB && type != DatabaseType.POSTGRESQL)
            return false;
        if (!firstUrl.startsWith("jdbc:") || !secondUrl.startsWith("jdbc:")) return false;
        try {
            var first = java.net.URI.create(firstUrl.substring("jdbc:".length()));
            var second = java.net.URI.create(secondUrl.substring("jdbc:".length()));
            int defaultPort = type == DatabaseType.POSTGRESQL ? 5432 : 3306;
            return first.getHost() != null && first.getHost().equalsIgnoreCase(second.getHost())
                    && (first.getPort() == -1 ? defaultPort : first.getPort())
                    == (second.getPort() == -1 ? defaultPort : second.getPort());
        } catch (IllegalArgumentException unsupportedUrl) {
            return false;
        }
    }

    static boolean sameIdentifier(DatabaseType type, String first, String second) {
        return type == DatabaseType.POSTGRESQL || type == DatabaseType.H2 || type == DatabaseType.ORACLE
                ? first.equals(second) : first.equalsIgnoreCase(second);
    }

    private static void checkDefinition(JdbcSession target, String namespace, String name, Definition expected) throws SQLException {
        if (expected != null && !expected.equals(definition(target, namespace, name)))
            throw new SQLException(tr("La tabla de destino cambió desde la revisión. Vuelve a revisar la copia."));
    }

    static Definition definition(JdbcSession target, String namespace, String name) throws SQLException {
        var type = target.profile().type();
        if (type == DatabaseType.SQLITE) {
            var entries = new ArrayList<String>();
            String table = "";
            String catalog = namespace == null || namespace.isBlank() ? "main" : namespace;
            String sql = "SELECT type,name,rootpage,sql FROM " + quote(catalog, identifierQuote(target))
                    + ".sqlite_schema WHERE tbl_name=? COLLATE NOCASE ORDER BY type,name";
            try (var query = target.connection().prepareStatement(sql)) {
                query.setString(1, name);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        if ("table".equals(rows.getString(1))) table = rows.getString(2);
                        entries.add(rows.getString(1) + "\n" + rows.getString(2) + "\n" + rows.getInt(3) + "\n" + rows.getString(4));
                    }
                }
            }
            return table.isBlank() ? ABSENT : new Definition(table, List.of(), List.of(), List.copyOf(entries));
        }
        SchemaItem item = findJdbcTable(target, namespace, name);
        if (item == null) return ABSENT;
        var details = new ArrayList<String>();
        if (type == DatabaseType.ORACLE) {
            var table = new RelatedTablePlan.Table(null, item.schema(), item.name());
            details.addAll(IndexTransfer.oracleIndexFacts(target.connection(), item));
            details.addAll(OracleKeyCatalog.tableFacts(target.connection(), table));
            details.sort(Comparator.naturalOrder());
            return new Definition(item.name(), List.copyOf(columns(target, item)), primaryKeys(target, item), List.copyOf(details));
        }
        try (var rows = target.connection().getMetaData().getIndexInfo(item.catalog(), item.schema(), item.name(), false, true)) {
            while (rows.next()) {
                String index = rows.getString("INDEX_NAME");
                if (index == null) continue;
                details.add(index + "\n" + rows.getBoolean("NON_UNIQUE") + "\n" + rows.getInt("ORDINAL_POSITION")
                        + "\n" + rows.getString("COLUMN_NAME") + "\n" + rows.getString("ASC_OR_DESC"));
            }
        }
        try (var rows = target.connection().getMetaData().getImportedKeys(item.catalog(), item.schema(), item.name())) {
            while (rows.next()) details.add(rows.getString("FK_NAME") + "\n" + rows.getShort("KEY_SEQ")
                    + "\n" + rows.getString("FKCOLUMN_NAME") + "\n" + rows.getString("PKTABLE_CAT")
                    + "\n" + rows.getString("PKTABLE_SCHEM") + "\n" + rows.getString("PKTABLE_NAME")
                    + "\n" + rows.getString("PKCOLUMN_NAME") + "\n" + rows.getInt("DELETE_RULE")
                    + "\n" + rows.getInt("UPDATE_RULE") + "\n" + rows.getInt("DEFERRABILITY"));
        }
        if (type == DatabaseType.POSTGRESQL) {
            String nativeDefinition = """
                    SELECT relation.oid, constraint_row.conname, pg_catalog.pg_get_constraintdef(constraint_row.oid)
                    FROM pg_catalog.pg_class relation
                    JOIN pg_catalog.pg_namespace owner ON owner.oid = relation.relnamespace
                    LEFT JOIN pg_catalog.pg_constraint constraint_row ON constraint_row.conrelid = relation.oid
                    WHERE owner.nspname = ? AND relation.relname = ?
                    """;
            try (var query = target.connection().prepareStatement(nativeDefinition)) {
                query.setString(1, item.schema());
                query.setString(2, item.name());
                try (var rows = query.executeQuery()) {
                    while (rows.next()) details.add(rows.getString(1) + "\n" + rows.getString(2) + "\n" + rows.getString(3));
                }
            }
        }
        details.sort(Comparator.naturalOrder());
        return new Definition(item.name(), List.copyOf(columns(target, item)), primaryKeys(target, item), List.copyOf(details));
    }

    public static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly) throws Exception {
        return copyTable(source, table, target, targetDatabase, targetName, structure, data, replace, missingOnly,
                TransferCompatibilityPolicy.Mode.COMPATIBLE);
    }

    public static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly,
                                TransferCompatibilityPolicy.Mode compatibilityMode) throws Exception {
        return executeCopy(source, table, target, new Request(targetDatabase, targetName, structure, data,
                structure && replace, missingOnly, compatibilityMode), null, null);
    }

    private static CopyReport executeCopy(JdbcSession source, SchemaItem table, JdbcSession target, Request request,
                                          Definition reviewed, List<ColumnDef> reviewedSource) throws Exception {
        requireWritable(target);
        String database = request.namespace(), name = request.name();
        try (var sourcePin = ManagedConnection.pin(source.connection());
             var targetPin = ManagedConnection.pin(target.connection())) {
            if (request.structure() && !target.connection().getAutoCommit())
                throw new SQLException(tr("Finaliza la transacción del destino antes de copiar la estructura."));
            List<ColumnDef> columns = columns(source, table);
            if (columns.isEmpty()) throw new SQLException(tr("La tabla de origen no tiene columnas visibles."));
            if (reviewedSource != null && !reviewedSource.equals(columns))
                throw new SQLException(tr("La estructura del origen cambió. Vuelve a revisar la copia."));
            Map<String, MysqlCopyTemporal> temporal = MysqlCopyTemporal.read(source, table, target, columns);
            if (temporal.values().stream().anyMatch(MysqlCopyTemporal::legacyDate)) {
                if (!target.connection().getAutoCommit() || ManagedConnection.hasActiveTransaction(target.connection()))
                    throw new SQLException(tr("Finaliza la transacción del destino antes de copiar fechas cero de MySQL."));
                checkDefinition(target, database, name, reviewed);
                try (JdbcSession writer = target.openAuxiliary(false); var writerPin = ManagedConnection.pin(writer.connection())) {
                    MysqlCopyTemporal.matchTimeZone(target.connection(), writer.connection());
                    MysqlCopyTemporal.allowLegacyDates(target.connection(), writer.connection());
                    CopyReport result = copyTo(source, table, writer, request, columns, temporal, reviewed);
                    List<String> warnings = new ArrayList<>(result.warnings());
                    warnings.add(tr("La copia admitió las fechas cero de MySQL en una sesión aislada. Las nuevas escrituras se rigen por el modo SQL de cada sesión."));
                    return new CopyReport(result.destination(), result.inserted(), result.skipped(), warnings);
                }
            }
            return copyTo(source, table, target, request, columns, temporal, reviewed);
        }
    }

    private static CopyReport copyTo(JdbcSession source, SchemaItem table, JdbcSession target, Request request,
                                     List<ColumnDef> columns, Map<String, MysqlCopyTemporal> temporal,
                                     Definition reviewed) throws Exception {
        String database = request.namespace(), name = request.name();
        String destination = qualified(target, database, name);
        Definition current = reviewed != null || request.replace() ? definition(target, database, name) : null;
        if (reviewed != null && !reviewed.equals(current))
            throw new SQLException(tr("La tabla de destino cambió desde la revisión. Vuelve a revisar la copia."));
        boolean exists = current == null ? tableExists(target, database, name) : current != ABSENT;
        List<String> warnings = new ArrayList<>();
        if (request.structure()) {
            if (exists && !request.replace() && !request.missingOnly())
                throw new SQLException(tr("La tabla de destino ya existe. Activa “Reemplazar” o usa “Solo filas faltantes”."));
            if (exists && request.replace()) {
                return copyReplacingWithStaging(source, table, target, database, current.table(), columns,
                        request.data(), request.compatibility(), temporal, current);
            }
            if (!exists) {
                CreatedTable created = createTableWithFallback(source, table, target, database, name, columns, request.compatibility(), temporal);
                warnings.addAll(created.warnings());
                try {
                    warnings.addAll(copyIndexes(source, table, target, database, name, columns, request.compatibility()));
                    CopyData result = request.data() ? copyRows(source, table, target, destination, database, name, columns,
                            request.missingOnly(), () -> false, temporal) : new CopyData(0, 0);
                    warnings.addAll(TableReferenceTransfer.create(source, table, target, database, name, request.compatibility()));
                    return new CopyReport(destination, result.inserted(), result.skipped(), warnings);
                } catch (Exception error) {
                    cleanOwnedTable(target, destination, error);
                    throw error;
                }
            }
        } else if (!exists) throw new SQLException(tr("La tabla de destino no existe. Activa “Copiar estructura”."));
        CopyData result = request.data() ? copyRows(source, table, target, destination, database, name, columns,
                request.missingOnly(), () -> false, temporal) : new CopyData(0, 0);
        return new CopyReport(destination, result.inserted(), result.skipped(), warnings);
    }

    /**
     * Replaces an existing table only after the new structure and data have been prepared in a
     * temporary table. Engines without a reliable rename primitive fail closed instead of
     * dropping the existing destination.
     */
    private static CopyReport copyReplacingWithStaging(JdbcSession source, SchemaItem table, JdbcSession target,
                                                       String database, String targetName, List<ColumnDef> columns,
                                                       boolean data, TransferCompatibilityPolicy.Mode compatibilityMode,
                                                       Map<String, MysqlCopyTemporal> temporal, Definition expected) throws Exception {
        if (!supportsStagingSwap(target.profile().type())) {
            throw new SQLException("El motor " + target.profile().type().displayName()
                    + " no ofrece un intercambio seguro de tablas en esta versión; no se reemplazó el destino.");
        }
        com.nexodb.db.TableReferenceTransfer.requireNoIncomingReferences(target, database, targetName);
        String stageName = stagingName(target, database);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        List<String> warnings = new ArrayList<>();
        boolean createdStage = false;
        try {
            CreatedTable created = createTableWithFallback(source, table, target, database, stageName, columns, compatibilityMode, temporal);
            createdStage = true;
            warnings.addAll(created.warnings());
            warnings.addAll(copyIndexes(source, table, target, database, stageName, columns, compatibilityMode));
            CopyData copied = data ? copyRows(source, table, target, staging, database, stageName, columns, false,
                    () -> false, temporal) : new CopyData(0, 0);
            warnings.addAll(com.nexodb.db.TableReferenceTransfer.create(source, table, target,
                    database, stageName, compatibilityMode));
            checkDefinition(target, database, targetName, expected);
            TableReferenceTransfer.requireNoIncomingReferences(target, database, targetName);
            swapTables(target, database, targetName, stageName, expected);
            warnings.add("La tabla existente se conservó hasta validar la estructura y los datos en staging.");
            return new CopyReport(destination, copied.inserted(), copied.skipped(), warnings);
        } catch (Exception error) {
            if (createdStage && !(error instanceof ReplacementFailure)) cleanOwnedTable(target, staging, error);
            throw error;
        }
    }

    static List<String> copyIndexes(JdbcSession source, SchemaItem table, JdbcSession target,
                                            String database, String name, List<ColumnDef> columns,
                                            TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return prepareIndexes(source, table, target, database, name, columns, mode, Set.of()).apply(target.connection());
    }

    static IndexTransfer.Prepared prepareIndexes(JdbcSession source, SchemaItem table, JdbcSession target,
                                                 String database, String name, List<ColumnDef> columns,
                                                 TransferCompatibilityPolicy.Mode mode, Set<String> covered) throws SQLException {
        return IndexTransfer.prepare(source.connection(), source.profile().type(), table, target.connection(),
                target.profile().type(), database, name, primaryKeys(source, table),
                columns.stream().map(ColumnDef::name).collect(java.util.stream.Collectors.toSet()), mode, covered);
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

    static CreatePlan planMigrationTable(JdbcSession source, SchemaItem table, JdbcSession target,
                                         String database, List<ColumnDef> columns, List<String> references,
                                         TransferCompatibilityPolicy.Mode compatibility,
                                         Map<String, MysqlCopyTemporal> temporal) throws SQLException {
        CreatePlan plan = createSql(source, table, target, database, table.name(), columns, Set.of(),
                compatibility, references, temporal);
        DatabaseType type = target.profile().type();
        String engine = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB ? " ENGINE=InnoDB" : "";
        return new CreatePlan(plan.sql() + engine, plan.warnings());
    }

    private static String stagingName(JdbcSession target, String database) throws SQLException {
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = temporaryName("stage");
            if (!tableExists(target, database, candidate)) return candidate;
        }
        throw new SQLException(tr("No se pudo reservar una tabla provisional de copia."));
    }

    private static boolean supportsStagingSwap(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, ORACLE, SQLITE, H2 -> true;
            default -> false;
        };
    }

    private static void swapTables(JdbcSession target, String database, String targetName, String stageName,
                                   Definition expected) throws SQLException {
        if (target.profile().type() == DatabaseType.POSTGRESQL) {
            swapPostgresTables(target, database, targetName, stageName, expected);
            return;
        }
        String quote = identifierQuote(target);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        String backupName = temporaryName("backup");
        String backup = qualified(target, database, backupName);
        try (Statement statement = target.connection().createStatement()) {
            if (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB) {
                statement.executeUpdate("RENAME TABLE " + destination + " TO " + backup + ", " + staging + " TO " + destination);
                try { statement.executeUpdate("DROP TABLE " + backup); } catch (SQLException cleanup) {
                    // The replacement is already complete; report that the recoverable backup remains.
                    throw new ReplacementFailure("APPLIED_BACKUP_RETAINED", tr("Se reemplazó la tabla y queda un respaldo pendiente de limpiar.") + " · " + backupName, cleanup);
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
                catch (SQLException restoreError) {
                    var failure = new ReplacementFailure("RECOVERY_REQUIRED",
                            tr("Revisa el estado de la tabla de destino y su respaldo antes de reintentar.") + " · " + backupName, promoteError);
                    failure.addSuppressed(restoreError);
                    throw failure;
                }
                throw promoteError;
            }
            try { statement.executeUpdate("DROP TABLE " + backup); }
            catch (SQLException cleanup) {
                throw new ReplacementFailure("APPLIED_BACKUP_RETAINED",
                        tr("Se reemplazó la tabla y queda un respaldo pendiente de limpiar.") + " · " + backupName, cleanup);
            }
        }
    }

    /** PostgreSQL can lock and exchange both table names atomically with transactional DDL. */
    private static void swapPostgresTables(JdbcSession target, String database, String table, String staged,
                                           Definition expected) throws SQLException {
        String quote = identifierQuote(target);
        String destination = qualified(target, database, table);
        String staging = qualified(target, database, staged);
        String backupName = temporaryName("backup");
        String backup = qualified(target, database, backupName);
        Connection writer = target.connection();
        writer.setAutoCommit(false);
        try {
            try (Statement sql = writer.createStatement()) {
                sql.executeUpdate("LOCK TABLE " + destination + " IN ACCESS EXCLUSIVE MODE NOWAIT");
                checkDefinition(target, database, table, expected);
                TableReferenceTransfer.requireNoIncomingReferences(target, database, table);
                sql.executeUpdate("ALTER TABLE " + destination + " RENAME TO " + quote(backupName, quote));
                sql.executeUpdate("ALTER TABLE " + staging + " RENAME TO " + quote(table, quote));
                sql.executeUpdate("DROP TABLE " + backup);
            }
            writer.commit();
        } catch (SQLException failure) {
            if (isConnectionLoss(failure))
                throw new ReplacementFailure("INDETERMINATE",
                        tr("Revisa el destino y la tabla provisional antes de reintentar.") + " · " + staged, failure);
            try {
                writer.rollback();
            } catch (SQLException recovery) {
                ManagedConnection.requireReconnect(writer);
                var uncertain = new ReplacementFailure("RECOVERY_REQUIRED",
                        tr("No se pudo revertir el intercambio. Revisa el destino y la tabla provisional.") + " · " + staged,
                        failure);
                uncertain.addSuppressed(recovery);
                throw uncertain;
            }
            try { writer.setAutoCommit(true); }
            catch (SQLException restore) {
                ManagedConnection.requireReconnect(writer);
                failure.addSuppressed(restore);
            }
            throw failure;
        }
        try { writer.setAutoCommit(true); }
        catch (SQLException restore) {
            ManagedConnection.requireReconnect(writer);
            throw new ReplacementFailure("APPLIED_RECONNECT_REQUIRED",
                    tr("Se reemplazó la tabla. Reconecta para recuperar el estado de la sesión."), restore);
        }
    }

    private static String temporaryName(String purpose) {
        return "__adisdb_" + purpose + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static boolean isConnectionLoss(SQLException failure) {
        return failure.getSQLState() != null && failure.getSQLState().startsWith("08");
    }

    private static final class ReplacementFailure extends SQLException {
        final String outcome;

        ReplacementFailure(String outcome, String message, SQLException cause) {
            super(message, cause.getSQLState(), cause.getErrorCode(), cause);
            this.outcome = outcome;
        }
    }

    private static String renameTableSql(DatabaseType type, String qualifiedName, String newName, String quote) {
        if (type == DatabaseType.ORACLE) return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
        return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
    }

    private static void cleanOwnedTable(JdbcSession target, String table, Exception failure) {
        try (Statement statement = target.connection().createStatement()) { statement.executeUpdate("DROP TABLE " + table); }
        catch (SQLException cleanup) {
            failure.addSuppressed(new SQLException(tr("Quedó una tabla de copia pendiente de revisión.") + " · " + table, cleanup));
        }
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

    static CopyData copyRows(JdbcSession source, SchemaItem table, JdbcSession target, String destination,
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
        Set<RowKey> existing = missingOnly ? readKeys(target, destination, primaryKeys, columns) : Set.of();
        Map<String, ColumnDef> targetColumns = new HashMap<>();
        if (columns.stream().anyMatch(TransferColumnDialect::needsTypedBinding)) {
            SchemaItem destinationTable = target.profile().type() == DatabaseType.SQLITE
                    ? new SchemaItem(SchemaItem.Kind.TABLE, null, null, targetName, "")
                    : findJdbcTable(target, catalog, targetName);
            if (destinationTable == null) throw new SQLException(tr("No se pudieron comprobar los tipos de la tabla de destino."));
            for (ColumnDef column : columns(target, destinationTable)) targetColumns.put(column.name(), column);
        }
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
                        var definition = columns.get(col - 1);
                        Object value = transferValue(rows, col, definition);
                        if (TransferColumnDialect.needsTypedBinding(definition)) {
                            var destinationColumn = targetColumns.get(definition.name());
                            if (destinationColumn == null) throw new SQLException(tr("Falta la columna de destino ") + definition.name());
                            bindMappedValue(write, col, value, definition, destinationColumn, target.profile().type());
                        } else {
                            bindValue(write, col, value, definition.jdbcType(), target.profile().type());
                        }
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
            String declaration = sqliteIdentity ? "INTEGER" :
                    nativeTemporal == null ? typeFor(col, target.profile().type()) : nativeTemporal.type();
            sql.append("  ").append(quote(col.name(), quote)).append(' ').append(declaration);
            if (TransferColumnDialect.json(col) && !declaration.equals("JSON") && !declaration.equals("JSONB")) {
                warnings.add(col.name() + ": el documento JSON se conserva como texto " + declaration + ".");
            }
            if (!col.nullable()) sql.append(" NOT NULL");
            else if (nativeTemporal != null) sql.append(" NULL");
            boolean forcedOmit = omittedDefaults.stream().anyMatch(omittedName -> omittedName.equalsIgnoreCase(col.name()));
            String original = nativeTemporal == null ? col.defaultValue() : nativeTemporal.defaultSql();
            String translated = forcedOmit ? null : nativeTemporal == null
                    ? portableDefault(col, source.profile().type(), target.profile().type()) : nativeTemporal.portableDefault();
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
        var definitions = columns(source, table);
        Set<RowKey> sourceKeys = readKeys(source, sourceQualified, keys, definitions);
        Set<RowKey> targetKeys = readKeys(target, targetQualified, keys, definitions);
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

    private static Set<RowKey> readKeys(JdbcSession session, String table, List<String> keys,
                                        List<ColumnDef> definitions) throws SQLException {
        String quote = identifierQuote(session);
        String selected = keys.stream().map(key -> quote(key, quote)).collect(java.util.stream.Collectors.joining(", "));
        var logicalKeys = keys.stream().map(key -> definitions.stream()
                .filter(column -> column.name().equals(key) && TransferColumnDialect.needsTypedBinding(column))
                .findFirst().orElse(null)).toList();
        Set<RowKey> values = new HashSet<>();
        try (Statement statement = session.connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT " + selected + " FROM " + table)) {
            ResultSetMetaData metadata = rs.getMetaData();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= keys.size(); i++) {
                    var definition = logicalKeys.get(i - 1);
                    Object value = definition == null ? transferValue(rs, i, metadata.getColumnType(i))
                            : transferValue(rs, i, definition);
                    row.add(keyPart(value));
                }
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
            values.add(keyPart(transferValue(row, index, columns.get(index - 1))));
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

    static Object transferValue(ResultSet rows, int index, ColumnDef column) throws SQLException {
        if (TransferColumnDialect.uuid(column)) {
            String value = rows.getString(index);
            return value == null ? null : uuidText(value);
        }
        if (TransferColumnDialect.json(column)) return rows.getString(index);
        if (TransferColumnDialect.unsignedBigInt(column)) return rows.getBigDecimal(index);
        return transferValue(rows, index, column.jdbcType());
    }

    static void bindMappedValue(PreparedStatement statement, int index, Object value, ColumnDef source,
                                ColumnDef target, DatabaseType engine) throws SQLException {
        if (value != null && TransferColumnDialect.uuid(target)) {
            String text = uuidText(value.toString());
            if (engine == DatabaseType.POSTGRESQL || engine == DatabaseType.H2)
                statement.setObject(index, java.util.UUID.fromString(text));
            else statement.setString(index, text);
        } else if (value != null && TransferColumnDialect.json(target) && engine == DatabaseType.POSTGRESQL) {
            statement.setObject(index, value.toString(), Types.OTHER);
        } else if (value != null && TransferColumnDialect.unsignedBigInt(source) && engine == DatabaseType.SQLITE) {
            if (target.jdbcType() != Types.VARCHAR && target.jdbcType() != Types.LONGVARCHAR
                    && target.jdbcType() != Types.NVARCHAR && target.jdbcType() != Types.CHAR
                    && target.jdbcType() != Types.CLOB) {
                throw new SQLException(tr("La columna de destino debe ser de texto para conservar entero sin signo de 64 bits en SQLite."));
            }
            statement.setString(index, ((java.math.BigDecimal) value).toPlainString());
        } else {
            bindValue(statement, index, value, target.jdbcType(), engine);
        }
    }

    private static String uuidText(String value) throws SQLException {
        try { return java.util.UUID.fromString(value).toString(); }
        catch (IllegalArgumentException failure) {
            throw new SQLException(tr("Un valor no tiene un formato UUID válido."), "22018", failure);
        }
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
        String logicalType = TransferColumnDialect.type(column, target);
        if (logicalType != null) return logicalType;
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
        return portableDefault(column, null, target);
    }

    private static String portableDefault(ColumnDef column, DatabaseType source, DatabaseType target) {
        String value = column.defaultValue();
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        String lower = normalized.toLowerCase(java.util.Locale.ROOT);
        if (TransferColumnDialect.hasSpecialDefault(column)) {
            String literal = TransferColumnDialect.defaultLiteral(column, normalized, source, target);
            if (literal != null || source != target) return literal;
        }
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
        return findJdbcTable(target, database, name) != null;
    }

    static SchemaItem findJdbcTable(JdbcSession target, String database, String name) throws SQLException {
        String catalog = catalogNamespace(target.profile().type()) ? database : null;
        String schema = target.profile().type() == DatabaseType.SQLSERVER ? "dbo"
                : catalogNamespace(target.profile().type()) ? null : database;
        if (target.profile().type() == DatabaseType.POSTGRESQL) catalog = target.connection().getCatalog();
        try (ResultSet rs = target.connection().getMetaData().getTables(catalog, schema, name, new String[]{"TABLE"})) {
            while (rs.next()) {
                String table = rs.getString("TABLE_NAME");
                boolean exact = target.profile().type() == DatabaseType.POSTGRESQL || target.profile().type() == DatabaseType.H2;
                boolean matches = exact ? name.equals(table) : name.equalsIgnoreCase(table);
                if (matches && (schema == null || sameIdentifier(target.profile().type(), schema, rs.getString("TABLE_SCHEM"))))
                    return new SchemaItem(SchemaItem.Kind.TABLE, rs.getString("TABLE_CAT"), rs.getString("TABLE_SCHEM"), table, "");
            }
            return null;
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
    record CreatePlan(String sql, List<String> warnings) {}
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
