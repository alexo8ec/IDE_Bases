package com.nexodb.db;

import com.nexodb.db.RelatedTablePlan.ForeignKey;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.nexodb.db.TableCopyService.*;
import static com.nexodb.util.I18n.tr;

/** Creates tables, loads data, then validates the complete set of foreign keys. */
public final class RelatedTableMigration {
    private static final TransferCompatibilityPolicy.Mode MODE = TransferCompatibilityPolicy.Mode.COMPATIBLE;
    private record Constraint(Table child, Table parent, String name, String clause) {}
    private record TableCreation(CreatePlan table, IndexTransfer.Prepared indexes) {}

    public record Report(int tables, int keys, long rows, List<String> warnings) {
        public Report { warnings = List.copyOf(warnings); }
    }

    public record CopyScope(String namespace, RelatedTablePlan source, List<Table> existing,
                            List<ForeignKey> missingKeys, boolean withData, TransferCompatibilityPolicy.Mode compatibility,
                            Structure structure) {
        public CopyScope {
            existing = List.copyOf(existing);
            missingKeys = List.copyOf(missingKeys);
        }
        public List<Table> newTables() {
            return source.tables().stream().filter(table -> !existing.contains(table)).toList();
        }
    }

    record Structure(ConnectionProfile originEndpoint, JdbcDatabaseContext.Namespace originNamespace,
                     ConnectionProfile destinationEndpoint, JdbcDatabaseContext.Namespace destinationNamespace,
                     Map<Table, List<ColumnDef>> origin, Map<Table, Definition> destination,
                     Map<Table, List<OracleKeyCatalog.UniqueKey>> uniqueKeys) {
        Structure {
            origin = Map.copyOf(origin);
            destination = Map.copyOf(destination);
            uniqueKeys = Map.copyOf(uniqueKeys);
        }
    }

    private RelatedTableMigration() {}

    public static boolean supports(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, SQLSERVER, ORACLE, H2, SQLITE -> true;
            default -> false;
        };
    }

    public static void startSourceSnapshot(JdbcSession source) throws SQLException {
        DatabaseType type = source.profile().type();
        int isolation = switch (type) {
            case SQLITE, ORACLE, SQLSERVER -> Connection.TRANSACTION_SERIALIZABLE;
            default -> Connection.TRANSACTION_REPEATABLE_READ;
        };
        source.connection().setTransactionIsolation(isolation);
        source.connection().setAutoCommit(false);
    }

    public static void verifyDestination(JdbcSession target, String namespace, RelatedTablePlan plan) throws SQLException {
        List<Table> existing = existingTables(target, namespace, plan);
        if (!existing.isEmpty())
            throw new SQLException(tr("Ya existe una tabla en el destino: ") + existing.get(0).name()
                    + ". " + tr("Selecciona otra base o esquema para migrar estas tablas."));
        constraints(target, namespace, plan.keys());
    }

    public static CopyScope reviewCopy(JdbcSession source, JdbcSession target, String namespace, List<SchemaItem> seeds,
                                       boolean withData, TransferCompatibilityPolicy.Mode compatibility) throws Exception {
        RelatedTablePlan plan = RelatedTablePlan.read(source, seeds, false);
        List<Table> existing = existingTables(target, namespace, plan);
        var sourceContext = JdbcWriteContext.read(source, source.profile().type());
        var originStructure = new LinkedHashMap<Table, List<ColumnDef>>();
        var uniqueKeys = new LinkedHashMap<Table, List<OracleKeyCatalog.UniqueKey>>();
        for (Table table : plan.tables()) {
            rejectSelfCopy(source, table.item(), target,
                    new Request(namespace, table.name(), true, withData, false, true, compatibility), sourceContext.namespace());
            originStructure.put(table, List.copyOf(columns(source, table.item())));
            if (!existing.contains(table)) {
                var declared = oracleUniqueKeys(source, target, table);
                if (!declared.isEmpty()) uniqueKeys.put(table, declared);
            }
        }

        Map<Table, List<ForeignKey>> presentKeys = new LinkedHashMap<>();
        Map<Table, Table> targetTables = new LinkedHashMap<>();
        var destinationStructure = new LinkedHashMap<Table, Definition>();
        for (Table table : existing) {
            SchemaItem found = target.profile().type() == DatabaseType.SQLITE
                    ? new Table(null, null, table.name()).item() : findJdbcTable(target, namespace, table.name());
            if (found == null) throw new SQLException(tr("El destino cambió durante la revisión."));
            if (withData) {
                List<String> key = primaryKeys(source, table.item());
                if (key.isEmpty() || !key.equals(primaryKeys(target, found)))
                    throw new SQLException(tr("Para añadir filas, la clave primaria debe coincidir en la tabla %s.", table.label()));
                requireTransactionalTable(target, namespace, found.name());
            }
            targetTables.put(table, new Table(found.catalog(), found.schema(), found.name()));
            presentKeys.put(table, RelatedTablePlan.copyTargetKeys(target, found));
            destinationStructure.put(table, definition(target, namespace, table.name()));
        }

        var missing = new ArrayList<ForeignKey>();
        for (ForeignKey key : plan.keys()) {
            Table parent = targetTables.get(key.parent());
            var matches = presentKeys.getOrDefault(key.child(), List.of()).stream()
                    .filter(found -> parent != null && parent.equals(found.parent()) && key.columns().equals(found.columns())).toList();
            if (matches.stream().anyMatch(found -> sameRules(key, found, target.profile().type()))) continue;
            if (!matches.isEmpty()) throw new SQLException(tr("La relación de %s con %s ya existe con otras reglas.",
                    key.child().label(), key.parent().label()));
            if (target.profile().type() == DatabaseType.SQLITE && existing.contains(key.child()))
                throw new SQLException(tr("SQLite requiere reconstruir %s para añadir su clave foránea. Selecciona otro destino.",
                        key.child().label()));
            missing.add(key);
        }
        var scope = new CopyScope(namespace, plan, existing, missing, withData, compatibility,
                new Structure(source.endpointProfile(), sourceContext.namespace(), target.endpointProfile(),
                        JdbcWriteContext.read(target, target.profile().type()).namespace(), originStructure,
                        destinationStructure, uniqueKeys));
        constraints(target, namespace, missing);
        verifyOracleCopyPermissions(source, target, scope);
        return scope;
    }

    private static void verifyOracleCopyPermissions(JdbcSession source, JdbcSession target, CopyScope scope)
            throws SQLException {
        if (target.profile().type() != DatabaseType.ORACLE) return;
        String schema = scope.namespace();
        var newColumns = new LinkedHashMap<Table, List<String>>();
        var existing = Set.copyOf(scope.existing());
        for (Table table : scope.source().tables()) {
            List<String> columns = scope.structure().origin().get(table).stream().map(ColumnDef::name).toList();
            if (scope.withData() && source.profile().type() == DatabaseType.ORACLE)
                OracleMigrationAccess.requireRead(source, table.item());
            if (!existing.contains(table)) newColumns.put(table, columns);
            else if (scope.withData()) {
                SchemaItem destination = new Table(null, schema, table.name()).item();
                OracleMigrationAccess.requireRead(target, destination);
                OracleMigrationAccess.requireInsert(target, destination, columns);
            }
        }
        if (!newColumns.isEmpty())
            OracleMigrationAccess.requireCreate(source, target, schema, newColumns, scope.withData(),
                    scope.missingKeys().stream().anyMatch(key -> newColumns.containsKey(key.child())));
        var existingChildren = new java.util.LinkedHashSet<String>();
        for (ForeignKey key : scope.missingKeys()) {
            if (existing.contains(key.child())) existingChildren.add(key.child().name());
        }
        OracleMigrationAccess.requireAlterForForeignKeys(target, schema, existingChildren);
    }

    private static boolean sameRules(ForeignKey source, ForeignKey target, DatabaseType type) {
        return equivalentRule(source.onDelete(), type) == equivalentRule(target.onDelete(), type)
                && equivalentRule(source.onUpdate(), type) == equivalentRule(target.onUpdate(), type)
                && source.deferrability() == target.deferrability();
    }

    private static int equivalentRule(int rule, DatabaseType type) {
        if (rule == DatabaseMetaData.importedKeyRestrict && (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB
                || type == DatabaseType.SQLSERVER || type == DatabaseType.H2)) return DatabaseMetaData.importedKeyNoAction;
        return rule;
    }

    private static void requireTransactionalTable(JdbcSession target, String namespace, String table) throws SQLException {
        if (!MysqlCopyTemporal.supports(target.profile().type())) return;
        try (var sql = target.connection().prepareStatement(
                "SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?")) {
            sql.setString(1, namespace);
            sql.setString(2, table);
            try (var rows = sql.executeQuery()) {
                if (!rows.next() || !"InnoDB".equalsIgnoreCase(rows.getString(1)))
                    throw new SQLException(tr("La tabla %s debe usar InnoDB para añadir filas en una copia con relaciones.", table));
            }
        }
    }

    private static List<Table> existingTables(JdbcSession target, String namespace, RelatedTablePlan plan) throws SQLException {
        DatabaseType type = target.profile().type();
        if (!supports(type)) throw new SQLException(tr("El motor de destino aún no admite la migración de relaciones."));
        if (target.profile().readOnly() || target.getReadOnly()) throw new SQLException(tr("La conexión de destino es de solo lectura."));
        if (type == DatabaseType.SQLITE && !"main".equalsIgnoreCase(namespace))
            throw new SQLException(tr("Selecciona la base principal de SQLite como destino."));
        var names = new HashSet<String>();
        var existing = new ArrayList<Table>();
        for (Table table : plan.tables()) {
            String identity = type == DatabaseType.POSTGRESQL || type == DatabaseType.H2 || type == DatabaseType.ORACLE
                    ? table.name() : table.name().toLowerCase(Locale.ROOT);
            if (!names.add(identity)) throw new SQLException(tr("Dos tablas de origen tienen el mismo nombre en el destino: ") + table.name());
            if (tableExists(target, namespace, table.name())) existing.add(table);
        }
        return existing;
    }

    public static Report run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                      BooleanSupplier cancelled, Consumer<String> progress) throws SQLException {
        return run(source, target, namespace, plan, cancelled, progress, () -> {});
    }

    static Report run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                      BooleanSupplier cancelled, Consumer<String> progress, SqlTransferControl.BeforeWrite beforeWrite)
            throws SQLException {
        try (var sourcePin = ManagedConnection.pin(source.connection());
             var targetPin = ManagedConnection.pin(target.connection())) {
            verifyDestination(target, namespace, plan);
            return migrate(source, target, new CopyScope(namespace, plan, List.of(), plan.keys(), true, MODE, null),
                    cancelled, progress, beforeWrite);
        }
    }

    public static Report runCopy(JdbcSession source, JdbcSession target, List<SchemaItem> seeds, CopyScope reviewed,
                                 BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
        try (var sourcePin = ManagedConnection.pin(source.connection());
             var targetPin = ManagedConnection.pin(target.connection())) {
            if (!reviewed.equals(reviewCopy(source, target, reviewed.namespace(), seeds, reviewed.withData(), reviewed.compatibility())))
                throw new SQLException(tr("Las definiciones, relaciones o tablas existentes cambiaron. Vuelve a revisar la copia."));
            return migrate(source, target, reviewed, cancelled, progress,
                    () -> verifyOracleCopyPermissions(source, target, reviewed));
        }
    }

    private static Report migrate(JdbcSession source, JdbcSession target, CopyScope scope,
                                  BooleanSupplier cancelled, Consumer<String> progress,
                                  SqlTransferControl.BeforeWrite beforeWrite) throws SQLException {
        String namespace = scope.namespace();
        RelatedTablePlan plan = scope.source();
        var compatibility = scope.compatibility();
        DatabaseType type = target.profile().type();
        boolean sqlite = type == DatabaseType.SQLITE;
        boolean transactionalDdl = sqlite || type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER;
        boolean merging = !scope.existing().isEmpty();
        if (ManagedConnection.hasActiveTransaction(target.connection()))
            throw new SQLException(tr("La migración necesita una conexión de destino independiente."));
        if (type == DatabaseType.SQLSERVER) target.connection().setCatalog(namespace);
        List<Constraint> constraints = constraints(target, namespace, scope.missingKeys());
        Map<Table, List<ColumnDef>> definitions = new LinkedHashMap<>();
        Map<Table, Map<String, MysqlCopyTemporal>> temporal = new LinkedHashMap<>();
        for (Table table : plan.tables()) {
            checkCancelled(cancelled);
            List<ColumnDef> columns = columns(source, table.item());
            if (columns.isEmpty()) throw new SQLException(tr("No se encontraron columnas visibles en ") + table.label());
            definitions.put(table, columns);
            temporal.put(table, MysqlCopyTemporal.read(source, table.item(), target, columns));
        }

        // Read all definitions before destination DDL can invalidate the source's Oracle catalog snapshot.
        var creations = new LinkedHashMap<Table, TableCreation>();
        for (Table table : scope.newTables()) {
            checkCancelled(cancelled);
            var inline = new ArrayList<String>();
            if (sqlite) constraints.stream().filter(key -> key.child().equals(table)).map(Constraint::clause).forEach(inline::add);
            List<OracleKeyCatalog.UniqueKey> keys = scope.structure() == null
                    ? oracleUniqueKeys(source, target, table) : scope.structure().uniqueKeys().getOrDefault(table, List.of());
            var covered = new HashSet<String>();
            for (var key : keys) {
                String fields = String.join(", ", key.columns().stream().map(name -> quote(name, "\"")).toList());
                inline.add("UNIQUE (" + fields + ")" + timingClause(key.timing()));
                if (!key.indexName().isEmpty()) covered.add(key.indexName());
            }
            var definition = planMigrationTable(source, table.item(), target, namespace, definitions.get(table),
                    inline, compatibility, temporal.get(table));
            var indexes = prepareIndexes(source, table.item(), target, namespace, table.name(),
                    definitions.get(table), compatibility, covered);
            creations.put(table, new TableCreation(definition, indexes));
        }

        var created = new ArrayList<Table>();
        var installed = new ArrayList<Constraint>();
        var warnings = new ArrayList<String>();
        long rows = 0, skipped = 0;
        boolean rowTransaction = false;
        beforeWrite.check();
        if (temporal.values().stream().flatMap(table -> table.values().stream()).anyMatch(MysqlCopyTemporal::legacyDate)) {
            MysqlCopyTemporal.allowLegacyDates(target.connection(), target.connection());
            warnings.add(tr("Las fechas cero de MySQL se admitieron en la conexión dedicada de la copia."));
        }
        if (sqlite) execute(target, "PRAGMA foreign_keys = ON");
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB)
            execute(target, "SET SESSION foreign_key_checks = 1");
        if (transactionalDdl) target.connection().setAutoCommit(false);
        try {
            if (sqlite) execute(target, "PRAGMA defer_foreign_keys = ON");
            for (var entry : creations.entrySet()) {
                checkCancelled(cancelled);
                Table table = entry.getKey();
                TableCreation creation = entry.getValue();
                progress.accept(tr("Creando ") + table.label());
                execute(target, creation.table().sql());
                created.add(table);
                for (String warning : creation.table().warnings()) warnings.add(table.label() + " · " + warning);
                for (String warning : creation.indexes().apply(target.connection()))
                    warnings.add(table.label() + " · " + warning);
            }
            var preload = merging && !transactionalDdl && scope.withData() ? newParentsOfExistingTables(scope) : Set.<Table>of();
            for (Table table : plan.tables()) {
                if (!preload.contains(table)) continue;
                checkCancelled(cancelled);
                progress.accept(tr("Copiando datos de ") + table.label());
                rows += copyRows(source, table.item(), target, qualified(target, namespace, table.name()), namespace,
                        table.name(), definitions.get(table), false, cancelled, temporal.get(table)).inserted();
            }
            // Finish non-transactional DDL before appending rows to existing tables.
            boolean installBeforeRows = merging && !transactionalDdl;
            if (installBeforeRows) installConstraints(target, namespace, constraints, installed, cancelled);
            if (merging && !transactionalDdl && scope.withData()) {
                target.connection().setAutoCommit(false);
                rowTransaction = true;
            }
            for (Table table : scope.withData() ? plan.tables() : List.<Table>of()) {
                if (preload.contains(table)) continue;
                checkCancelled(cancelled);
                progress.accept(tr("Copiando datos de ") + table.label());
                String destination = qualified(target, namespace, table.name());
                boolean existing = scope.existing().contains(table);
                var copied = copyRows(source, table.item(), target, destination, namespace, table.name(),
                        definitions.get(table), existing, cancelled, temporal.get(table));
                rows += copied.inserted();
                skipped += copied.skipped();
                if (!existing && type == DatabaseType.POSTGRESQL) synchronizeIdentities(target, destination, definitions.get(table));
                if (type == DatabaseType.ORACLE && definitions.get(table).stream().anyMatch(ColumnDef::autoIncrement))
                    warnings.add(table.label() + " · " + tr("Revisa el próximo valor de las columnas de identidad en Oracle."));
            }
            progress.accept(tr("Validando claves foráneas…"));
            if (!installBeforeRows && !sqlite) installConstraints(target, namespace, constraints, installed, cancelled);
            if (sqlite) verifySqliteKeys(target, namespace, plan);
            checkCancelled(cancelled);
            if (transactionalDdl || rowTransaction) target.connection().commit();
            if (skipped > 0) warnings.add(tr("Se conservaron %s filas que ya existían por clave primaria.", skipped));
            return new Report(created.size(), plan.keys().size(), rows, warnings);
        } catch (SQLException | RuntimeException error) {
            try {
                if (transactionalDdl || rowTransaction) target.connection().rollback();
                if (!transactionalDdl) {
                    if (rowTransaction) target.connection().setAutoCommit(true);
                    compensate(target, namespace, created, installed);
                }
            } catch (SQLException cleanup) {
                cleanup.addSuppressed(error);
                throw new SQLException(tr("La migración falló y la limpieza del destino quedó incompleta. "
                        + "Revisa estas tablas creadas antes de reintentar: ")
                        + String.join(", ", created.stream().map(Table::name).toList())
                        + "\n" + cleanup.getMessage(), cleanup.getSQLState(), cleanup);
            }
            throw error;
        }
        // The caller closes the dedicated writer. Avoid activating auto-commit after a failed rollback.
    }

    private static Set<Table> newParentsOfExistingTables(CopyScope scope) {
        var parents = new HashSet<Table>();
        var pending = new java.util.ArrayDeque<>(scope.existing());
        while (!pending.isEmpty()) {
            Table child = pending.remove();
            for (ForeignKey key : scope.missingKeys()) {
                if (child.equals(key.child()) && !scope.existing().contains(key.parent()) && parents.add(key.parent()))
                    pending.add(key.parent());
            }
        }
        return parents;
    }

    private static void installConstraints(JdbcSession target, String namespace, List<Constraint> constraints,
                                           List<Constraint> installed, BooleanSupplier cancelled) throws SQLException {
        for (Constraint key : constraints) {
            checkCancelled(cancelled);
            try {
                execute(target, "ALTER TABLE " + qualified(target, namespace, key.child().name()) + " ADD " + key.clause());
            } catch (SQLException failure) {
                throw new SQLException(tr("No se pudo validar la relación de %s con %s. Comprueba el índice único y las filas padre del destino.",
                        key.child().label(), key.parent().label()), failure.getSQLState(), failure.getErrorCode(), failure);
            }
            installed.add(key);
        }
    }

    private static void compensate(JdbcSession target, String namespace, List<Table> created,
                                   List<Constraint> installed) throws SQLException {
        DatabaseType type = target.profile().type();
        SQLException failure = null;
        for (int i = installed.size() - 1; i >= 0; i--) {
            Constraint key = installed.get(i);
            try {
                execute(target, "ALTER TABLE " + qualified(target, namespace, key.child().name())
                        + (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB ? " DROP FOREIGN KEY " : " DROP CONSTRAINT ")
                        + quote(key.name(), identifierQuote(target)));
            } catch (SQLException error) { failure = addFailure(failure, error); }
        }
        for (int i = created.size() - 1; i >= 0; i--) {
            try {
                execute(target, "DROP TABLE " + qualified(target, namespace, created.get(i).name())
                        + (type == DatabaseType.ORACLE ? " PURGE" : ""));
            } catch (SQLException error) { failure = addFailure(failure, error); }
        }
        if (failure != null) throw failure;
    }

    private static SQLException addFailure(SQLException failure, SQLException next) {
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }

    private static List<Constraint> constraints(JdbcSession target, String namespace, List<ForeignKey> keys) throws SQLException {
        DatabaseType type = target.profile().type();
        String identifierQuote = identifierQuote(target);
        List<Constraint> constraints = new ArrayList<>();
        for (ForeignKey key : keys) {
            String name = "fk_adis_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            String parent = switch (type) {
                case SQLITE -> quote(key.parent().name(), identifierQuote);
                case SQLSERVER -> "[dbo]." + quote(key.parent().name(), identifierQuote);
                default -> qualified(target, namespace, key.parent().name());
            };
            String local = String.join(", ", key.columns().stream().map(part -> quote(part.local(), identifierQuote)).toList());
            String referenced = String.join(", ", key.columns().stream().map(part -> quote(part.referenced(), identifierQuote)).toList());
            String sql = "CONSTRAINT " + quote(name, identifierQuote) + " FOREIGN KEY (" + local + ") REFERENCES "
                    + parent + " (" + referenced + ")" + action(type, key, key.onDelete(), false)
                    + action(type, key, key.onUpdate(), true) + deferred(type, key);
            constraints.add(new Constraint(key.child(), key.parent(), name, sql));
        }
        return constraints;
    }

    private static String action(DatabaseType type, ForeignKey key, int rule, boolean update) throws SQLException {
        if (rule == DatabaseMetaData.importedKeyNoAction) return "";
        if (rule == DatabaseMetaData.importedKeyRestrict && type == DatabaseType.SQLSERVER) return "";
        if (type == DatabaseType.ORACLE && rule == DatabaseMetaData.importedKeyRestrict && !update) return "";
        if (type == DatabaseType.ORACLE && (update || rule == DatabaseMetaData.importedKeySetDefault)
                || (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) && rule == DatabaseMetaData.importedKeySetDefault)
            throw unsupported(key);
        return (update ? " ON UPDATE " : " ON DELETE ") + switch (rule) {
            case DatabaseMetaData.importedKeyRestrict -> "RESTRICT";
            case DatabaseMetaData.importedKeyCascade -> "CASCADE";
            case DatabaseMetaData.importedKeySetNull -> "SET NULL";
            case DatabaseMetaData.importedKeySetDefault -> "SET DEFAULT";
            default -> throw unsupported(key);
        };
    }

    private static String deferred(DatabaseType type, ForeignKey key) throws SQLException {
        if (key.deferrability() != DatabaseMetaData.importedKeyInitiallyDeferred
                && key.deferrability() != DatabaseMetaData.importedKeyInitiallyImmediate) return "";
        if (type != DatabaseType.POSTGRESQL && type != DatabaseType.ORACLE && type != DatabaseType.SQLITE)
            throw unsupported(key);
        return timingClause(key.deferrability());
    }

    private static String timingClause(int timing) {
        return switch (timing) {
            case DatabaseMetaData.importedKeyInitiallyDeferred -> " DEFERRABLE INITIALLY DEFERRED";
            case DatabaseMetaData.importedKeyInitiallyImmediate -> " DEFERRABLE INITIALLY IMMEDIATE";
            default -> "";
        };
    }

    static List<OracleKeyCatalog.UniqueKey> oracleUniqueKeys(JdbcSession source, JdbcSession target, Table table)
            throws SQLException {
        if (source.profile().type() != DatabaseType.ORACLE || target.profile().type() != DatabaseType.ORACLE) return List.of();
        return OracleKeyCatalog.unique(source.connection(), table);
    }

    private static SQLException unsupported(ForeignKey key) {
        return new SQLException(tr("El motor de destino no puede conservar las reglas de la clave foránea ")
                + key.child().label() + " → " + key.parent().label());
    }

    private static void verifySqliteKeys(JdbcSession target, String namespace, RelatedTablePlan plan) throws SQLException {
        String scope = quote(namespace, identifierQuote(target));
        try (var statement = target.connection().createStatement()) {
            for (Table table : plan.tables()) {
                try (var rows = statement.executeQuery("PRAGMA " + scope + ".foreign_key_check("
                        + quote(table.name(), identifierQuote(target)) + ")")) {
                    if (rows.next()) throw new SQLException(tr("Hay filas sin referencia válida en ") + table.label());
                }
            }
        }
    }

    private static void synchronizeIdentities(JdbcSession target, String table, List<ColumnDef> columns) throws SQLException {
        for (ColumnDef column : columns) {
            if (!column.autoIncrement()) continue;
            String identifier = quote(column.name(), identifierQuote(target));
            try (var statement = target.connection().prepareStatement(
                    "SELECT setval(s.seq, x.maximum, true) FROM (SELECT pg_get_serial_sequence(?, ?)::regclass seq) s "
                            + "CROSS JOIN (SELECT MAX(" + identifier + ") maximum FROM " + table
                            + ") x WHERE s.seq IS NOT NULL AND x.maximum >= 1")) {
                statement.setString(1, table);
                statement.setString(2, column.name());
                try (var result = statement.executeQuery()) { if (result.next()) result.getLong(1); }
            }
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws SQLException {
        if (cancelled.getAsBoolean()) throw new SQLException(tr("Migración cancelada."));
    }

    private static void execute(JdbcSession target, String sql) throws SQLException {
        try (var statement = target.connection().createStatement()) { statement.execute(sql); }
    }
}
