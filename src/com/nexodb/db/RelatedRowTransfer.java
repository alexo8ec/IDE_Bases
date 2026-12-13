package com.nexodb.db;

import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static com.nexodb.db.TableCopyService.*;
import static com.nexodb.util.I18n.tr;

/** Compares full mapped rows and optionally inserts missing keys in one destination transaction. */
public final class RelatedRowTransfer {
    private static final int WRITE_BATCH_SIZE = 250;
    private static final int LOOKUP_BATCH_SIZE = 50;

    private enum Match { MISSING, EQUAL, DIFFERENT }
    public record ColumnMapping(Table table, String source, String target) {}
    public record RowDifference(String type, List<String> key) {}
    public record Comparison(Table table, long matching, long missing, long different, long extra, long inserted,
                      List<RowDifference> examples) {
        public Comparison { examples = List.copyOf(examples); }
    }
    public record CheckpointReport(Path file, List<Comparison> tables) {
        public CheckpointReport { tables = List.copyOf(tables); }

        public boolean incomplete() {
            return tables.stream().anyMatch(table -> table.missing() > 0);
        }
    }

    @FunctionalInterface
    private interface BatchCommit { void commit(int rows) throws SQLException; }

    private record Pair(ColumnDef source, ColumnDef target) {}
    private record Mapping(Table table, List<Pair> columns, List<Integer> keyColumns, List<ColumnDef> destinationColumns) {}
    private record ColumnReview(Table table, SchemaItem destination, List<ColumnDef> sourceColumns,
                                List<ColumnDef> targetColumns, List<ColumnMapping> pairs) {}

    static List<Object> reviewedColumns(JdbcSession source, JdbcSession target, String namespace,
                                        RelatedTablePlan plan, List<ColumnMapping> requested,
                                        RelatedMigrationRecipe.Mode mode) throws SQLException {
        if (target.profile().type() == DatabaseType.ORACLE) {
            for (Table table : plan.tables()) OracleMigrationAccess.requireRead(target, targetTable(target, namespace, table));
        }
        var reviewed = mappings(source, target, namespace, plan, requested);
        if (mode == RelatedMigrationRecipe.Mode.CHECKPOINTED) verifyCheckpointIdentities(target, namespace, reviewed);
        for (var mapping : reviewed) {
            var destination = targetTable(target, namespace, mapping.table());
            ScheduledMigrationAccess.requireColumns(target, destination,
                    mapping.columns().stream().map(pair -> pair.target().name()).toList(),
                    mode != RelatedMigrationRecipe.Mode.COMPARE);
            if (mode == RelatedMigrationRecipe.Mode.CHECKPOINTED && target.effectiveType() == DatabaseType.MARIADB)
                ScheduledMigrationAccess.requireRelationVisibility(target, destination);
        }
        return mappingFacts(reviewed);
    }

    private static List<Object> mappingFacts(List<Mapping> mappings) {
        var result = new ArrayList<Object>();
        for (var mapping : mappings) {
            var pairs = mapping.columns().stream()
                    .map(pair -> List.of(columnFacts(pair.source()), columnFacts(pair.target()))).toList();
            var destination = mapping.destinationColumns().stream().map(RelatedRowTransfer::columnFacts).toList();
            result.add(List.of(mapping.table().label(), pairs, mapping.keyColumns(), destination));
        }
        return result;
    }

    static List<Object> columnFacts(ColumnDef column) {
        return List.of(column.name(), column.jdbcType(), Objects.toString(column.typeName(), ""), column.size(),
                column.scale(), column.nullable(), Objects.toString(column.defaultValue(), ""), column.autoIncrement());
    }

    private RelatedRowTransfer() {}

    public static boolean supportsCheckpoints(DatabaseType type) {
        return RelatedTableMigration.supports(type);
    }

    public static List<ColumnMapping> columnsToReview(JdbcSession source, JdbcSession target, String namespace,
                                                     RelatedTablePlan plan, List<ColumnMapping> saved) throws SQLException {
        return prepareColumnReview(source, target, namespace, plan, saved).stream()
                .flatMap(review -> review.pairs().stream()).toList();
    }

    private static List<ColumnReview> prepareColumnReview(JdbcSession source, JdbcSession target, String namespace,
                                                          RelatedTablePlan plan, List<ColumnMapping> saved) throws SQLException {
        var result = new ArrayList<ColumnReview>();
        var remaining = new LinkedHashMap<Table, Map<String, String>>();
        for (ColumnMapping mapping : saved) {
            String old = remaining.computeIfAbsent(mapping.table(), table -> new LinkedHashMap<>())
                    .putIfAbsent(mapping.source(), mapping.target());
            if (old != null) throw error("Una columna de origen tiene más de una asignación", mapping.table());
        }
        for (Table table : plan.tables()) {
            if (!tableExists(target, namespace, table.name())) throw error("Falta la tabla en el destino", table);
            Map<String, String> previous = remaining.remove(table);
            var destination = targetTable(target, namespace, table);
            var sourceColumns = columns(source, table.item());
            var targetColumns = columns(target, destination);
            var targetNames = targetColumns.stream().map(ColumnDef::name).toList();
            var byFoldedName = targetNames.stream().collect(java.util.stream.Collectors.groupingBy(
                    name -> name.toLowerCase(Locale.ROOT)));
            var exactNames = new HashSet<>(targetNames);
            var pairs = new ArrayList<ColumnMapping>();
            for (ColumnDef column : sourceColumns) {
                String targetName = previous == null ? null : previous.remove(column.name());
                if (targetName == null) {
                    String sourceName = column.name();
                    var candidates = byFoldedName.getOrDefault(sourceName.toLowerCase(Locale.ROOT), List.of());
                    targetName = !exactNames.contains(sourceName) && candidates.size() == 1 ? candidates.get(0) : sourceName;
                }
                pairs.add(new ColumnMapping(table, column.name(), targetName));
            }
            if (previous != null && !previous.isEmpty()) throw error("Cambió el catálogo de columnas de origen", table);
            result.add(new ColumnReview(table, destination, sourceColumns, targetColumns, List.copyOf(pairs)));
        }
        if (!remaining.isEmpty()) throw new SQLException(tr("Las tablas de la tarea guardada cambiaron. Revisa el plan."));
        return result;
    }

    public static List<Comparison> run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                                List<ColumnMapping> requested, boolean insertMissing,
                                BooleanSupplier cancelled, Consumer<String> progress) throws SQLException {
        return run(source, target, namespace, plan, requested, insertMissing, cancelled, progress, null);
    }

    public static List<Comparison> run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                                       List<ColumnMapping> requested, boolean insertMissing,
                                       SqlTransferControl control, Consumer<String> progress) throws SQLException {
        return run(source, target, namespace, plan, requested, insertMissing, control::cancelled, progress, control);
    }

    static List<Comparison> run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                                List<ColumnMapping> requested, boolean insertMissing,
                                BooleanSupplier cancelled, Consumer<String> progress, SqlTransferControl control) throws SQLException {
        return run(source, target, namespace, plan, requested, insertMissing, cancelled, progress, control, () -> {});
    }

    static List<Comparison> run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                                List<ColumnMapping> requested, boolean insertMissing, BooleanSupplier cancelled,
                                Consumer<String> progress, SqlTransferControl control, SqlTransferControl.BeforeWrite beforeWrite)
            throws SQLException {
        var destination = target.connection();
        if (ManagedConnection.hasActiveTransaction(destination))
            throw new SQLException(tr("Se necesita una conexión de destino independiente."));
        List<Mapping> mappings = mappings(source, target, namespace, plan, requested);
        if (insertMissing && (target.profile().readOnly() || target.getReadOnly()))
            throw new SQLException(tr("La conexión de destino es de solo lectura."));
        DatabaseType engine = target.profile().type();
        if (engine == DatabaseType.SQLSERVER) destination.setCatalog(namespace);
        if (insertMissing) beforeWrite.check();
        if (insertMissing && engine == DatabaseType.SQLITE) execute(destination, "PRAGMA foreign_keys = ON");
        if (insertMissing && (engine == DatabaseType.MYSQL || engine == DatabaseType.MARIADB))
            execute(destination, "SET SESSION foreign_key_checks = 1");
        destination.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        destination.setAutoCommit(false);
        List<Comparison> results = new ArrayList<>();
        try {
            if (insertMissing && engine == DatabaseType.SQLITE) execute(destination, "PRAGMA defer_foreign_keys = ON");
            for (Mapping mapping : mappings) {
                check(cancelled);
                progress.accept(tr("Comparando filas de ") + mapping.table().label());
                results.add(transfer(source, target, namespace, mapping, insertMissing, cancelled, control, 1, null));
            }
            check(cancelled);
            if (insertMissing) destination.commit();
            else destination.rollback();
            return List.copyOf(results);
        } catch (SQLException | RuntimeException failure) {
            try { destination.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }

    /** Opt-in partial commits. A new attempt rechecks live keys, including an unacknowledged batch. */
    public static CheckpointReport runCheckpointed(JdbcSession source, JdbcSession target, String namespace,
                                                  RelatedTablePlan plan, List<ColumnMapping> requested, Path folder,
                                                  BooleanSupplier cancelled, Consumer<String> progress) throws SQLException {
        return runCheckpointed(source, target, namespace, plan, requested, folder, cancelled, progress, null, report -> {});
    }

    public static CheckpointReport runCheckpointed(JdbcSession source, JdbcSession target, String namespace,
                                                   RelatedTablePlan plan, List<ColumnMapping> requested, Path folder,
                                                   SqlTransferControl control, Consumer<String> progress) throws SQLException {
        return runCheckpointed(source, target, namespace, plan, requested, folder, control::cancelled, progress, control, report -> {});
    }

    @FunctionalInterface
    interface CheckpointStart {
        void ready(Path report) throws java.io.IOException, SQLException;
    }

    static CheckpointReport runCheckpointed(JdbcSession source, JdbcSession target, String namespace,
                                             RelatedTablePlan plan, List<ColumnMapping> requested, Path folder,
                                             BooleanSupplier cancelled, Consumer<String> progress, SqlTransferControl control,
                                             CheckpointStart beforeWrite) throws SQLException {
        Connection destination = target.connection();
        if (target.profile().readOnly() || target.getReadOnly())
            throw new SQLException(tr("La conexión de destino es de solo lectura."));
        if (ManagedConnection.hasActiveTransaction(destination))
            throw new SQLException(tr("Se necesita una conexión de destino independiente."));
        try (var sourcePin = ManagedConnection.pin(source.connection()); var targetPin = ManagedConnection.pin(destination)) {
            if (target.profile().type() == DatabaseType.SQLSERVER) JdbcDatabaseContext.selectTaskTarget(target, namespace);
            if (!ManagedConnection.hasActiveTransaction(source.connection())) RelatedTableMigration.startSourceSnapshot(source);
            List<Object> dependencies = batchDependencies(source, target, namespace, plan);
            List<Mapping> mappings = mappings(source, target, namespace, plan, requested);
            verifyCheckpointIdentities(target, namespace, mappings);
            String route = SqlFiles.hash(Json.stringify(List.of(target.profile().id(), namespace)));
            var scopeFacts = new ArrayList<>(List.of(route, ScheduledTasks.signature(source.endpointProfile()),
                    ScheduledTasks.signature(target.endpointProfile()), source.profile().type().name(), target.profile().type().name(),
                    Objects.toString(source.connection().getCatalog(), ""),
                    Objects.toString(destination.getCatalog(), ""), mappingFacts(mappings), dependencies));
            if (source.profile().type() == DatabaseType.SQLITE) scopeFacts.add(JdbcWriteContext.approvalIdentity(source));
            if (target.profile().type() == DatabaseType.SQLITE) {
                SQLiteSupport.requireWritableFile(target);
                scopeFacts.add(JdbcWriteContext.approvalIdentity(target));
            }
            String scope = SqlFiles.hash(Json.stringify(scopeFacts));
            try (var journal = RelatedTransferJournal.open(folder, route, scope,
                    mappings.stream().map(mapping -> mapping.table().label()).toList())) {
                try {
                    check(cancelled);
                    if (target.profile().type() == DatabaseType.SQLITE) {
                        execute(destination, "PRAGMA foreign_keys = ON");
                        if (!"1".equals(StoredObjectService.scalar(destination, "PRAGMA foreign_keys")))
                            throw new SQLException(tr("SQLite no confirmó la activación de las claves foráneas."));
                    }
                    beforeWrite.ready(journal.report());
                    if (SqlBackupService.supported(target.profile().type())) execute(destination, "SET SESSION foreign_key_checks = 1");
                    boolean oracle = target.profile().type() == DatabaseType.ORACLE;
                    // Oracle can raise ORA-08177 for a freshly initialized data block under SERIALIZABLE.
                    // Keep key checks stable with transaction-scoped write exclusion on the target table.
                    destination.setTransactionIsolation(oracle ? Connection.TRANSACTION_READ_COMMITTED
                            : Connection.TRANSACTION_SERIALIZABLE);
                    destination.setAutoCommit(false);
                    var copies = new ArrayList<Comparison>();
                    for (int i = 0; i < mappings.size(); i++) {
                        int table = i;
                        Mapping mapping = mappings.get(i);
                        check(cancelled);
                        journal.processing(i, "COPY");
                        progress.accept(tr("Comprobando claves de ") + mapping.table().label());
                        copies.add(transfer(source, target, namespace, mapping, true, cancelled, control, lookupBatchSize(target, mapping), rows -> {
                            check(cancelled);
                            journal.pending(table, rows);
                            destination.commit();
                            journal.confirmed(table, rows);
                            progress.accept(tr("Lote confirmado") + " · " + mapping.table().label() + " · " + rows);
                        }));
                    }
                    if (oracle) {
                        var tables = mappings.stream().map(mapping -> mapping.table().name()).distinct().sorted().toList();
                        for (String table : tables) {
                            check(cancelled);
                            lockOracleTable(destination, qualified(target, namespace, table), control);
                        }
                    }
                    var verified = new ArrayList<Comparison>();
                    for (int i = 0; i < mappings.size(); i++) {
                        check(cancelled);
                        Mapping mapping = mappings.get(i);
                        journal.processing(i, "VERIFY");
                        var actual = transfer(source, target, namespace, mapping, false, cancelled, control, lookupBatchSize(target, mapping), null);
                        journal.reconciled(i, actual);
                        verified.add(new Comparison(actual.table(), actual.matching(), actual.missing(), actual.different(),
                                actual.extra(), copies.get(i).inserted(), actual.examples()));
                    }
                    destination.rollback(); // Final verification is read-only.
                    var report = new CheckpointReport(journal.report(), verified);
                    journal.finish(report.incomplete());
                    return report;
                } catch (SQLException | java.io.IOException | RuntimeException problem) {
                    SQLException failure = new SQLException(tr("La migración por lotes se detuvo. Puedes volver a abrir la receta.")
                            + "\n" + tr("Registro de avance") + " · " + journal.report()
                            + "\n" + Objects.toString(problem.getMessage(), ""), problem instanceof SQLException sql ? sql.getSQLState() : null,
                            problem instanceof SQLException sql ? sql.getErrorCode() : 0, problem);
                    try { destination.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                    journal.stopped(cancelled.getAsBoolean() ? "CANCELLED" : "FAILED", failure);
                    throw failure;
                }
            }
        }
    }

    public static void validateCheckpoints(JdbcSession source, JdbcSession target, String namespace,
                                           RelatedTablePlan plan) throws SQLException {
        batchDependencies(source, target, namespace, plan);
    }

    static List<Object> batchDependencies(JdbcSession source, JdbcSession target, String namespace,
                                          RelatedTablePlan plan) throws SQLException {
        DatabaseType engine = target.profile().type();
        if (!supportsCheckpoints(source.profile().type()) || !supportsCheckpoints(engine))
            throw new SQLException(tr("Uno de los motores no admite la copia por lotes."));
        verifySqliteFiles(source, target, namespace);
        var order = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < plan.tables().size(); i++) {
            Table table = plan.tables().get(i);
            if (order.put(batchName(engine, table.name()), i) != null)
                throw error("Dos tablas de origen tienen el mismo nombre en el destino", table);
            requireTransactionalTable(source, table.catalog(), table.name());
            requireTransactionalTable(target, namespace, table.name());
        }
        for (var key : plan.keys()) {
            if (order.get(batchName(engine, key.parent().name())) >= order.get(batchName(engine, key.child().name())))
                throw error("La copia por lotes requiere relaciones sin ciclos", key.child());
        }
        var facts = new ArrayList<Object>();
        for (Table table : plan.tables()) {
            var keys = reviewedTargetKeys(target, namespace, table, order);
            facts.add(List.of(table.label(), plan.keys().stream().filter(key -> key.child().equals(table)).map(Object::toString).sorted().toList(),
                    keys));
        }
        return facts;
    }

    private static void verifySqliteFiles(JdbcSession source, JdbcSession target, String namespace) throws SQLException {
        Path origin = source.profile().type() == DatabaseType.SQLITE ? SQLiteSupport.checkpointFile(source.connection()) : null;
        if (target.profile().type() != DatabaseType.SQLITE) return;
        if (!"main".equalsIgnoreCase(namespace))
            throw new SQLException(tr("Selecciona la base principal de SQLite como destino."));
        Path destination = SQLiteSupport.checkpointFile(target.connection());
        try {
            if (origin != null && Files.isSameFile(origin, destination))
                throw new SQLException(tr("Selecciona archivos SQLite distintos para copiar por lotes."));
        } catch (java.io.IOException error) {
            throw new SQLException(tr("No se pudo comprobar que los archivos SQLite sean distintos."), error);
        }
    }

    private static String batchName(DatabaseType engine, String name) {
        return engine == DatabaseType.SQLITE || engine == DatabaseType.SQLSERVER ? name.toLowerCase(Locale.ROOT) : name;
    }

    private static List<String> reviewedTargetKeys(JdbcSession target, String namespace, Table table,
                                                    Map<String, Integer> order) throws SQLException {
        DatabaseType type = target.profile().type();
        verifyTargetConstraints(target, namespace, table);
        int child = order.get(batchName(type, table.name()));
        if (type == DatabaseType.SQLITE || type == DatabaseType.SQLSERVER || type == DatabaseType.ORACLE) {
            var keys = RelatedTablePlan.checkpointTargetKeys(target, namespace, table.name());
            for (var key : keys) {
                var parent = key.parent();
                boolean sameScope = switch (type) {
                    case SQLITE -> true;
                    case ORACLE -> namespace.equals(parent.schema());
                    default -> namespace.equalsIgnoreCase(parent.catalog()) && "dbo".equalsIgnoreCase(parent.schema());
                };
                if (sameScope) verifyBatchOrder(order.get(batchName(type, parent.name())), child, table);
            }
            return keys.stream().map(Object::toString).sorted().toList();
        }
        var keys = ForeignKeyDefinition.read(target.connection(), type, namespace, table.name());
        for (var key : keys) {
            if (namespace.equals(key.parentDatabase())) verifyBatchOrder(order.get(key.parentTable()), child, table);
        }
        return keys.stream().map(Object::toString).sorted().toList();
    }

    private static void verifyBatchOrder(Integer parent, int child, Table table) throws SQLException {
        if (parent != null && parent >= child)
            throw error("El destino tiene una relación que impide confirmar los lotes en este orden", table);
    }

    private static void verifyTargetConstraints(JdbcSession target, String namespace, Table table) throws SQLException {
        var connection = target.connection();
        if (target.profile().type() == DatabaseType.SQLSERVER) {
            String catalog = quote(namespace, "[") + ".sys.";
            try (var query = connection.prepareStatement("SELECT 1 FROM " + catalog + "foreign_keys fk JOIN "
                    + catalog + "tables t ON t.object_id=fk.parent_object_id JOIN " + catalog
                    + "schemas s ON s.schema_id=t.schema_id WHERE s.name='dbo' AND t.name=? AND fk.is_disabled=1")) {
                query.setString(1, table.name());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) throw error("El destino tiene claves foráneas deshabilitadas", table);
                }
            }
        } else if (target.profile().type() == DatabaseType.ORACLE) {
            try (var query = connection.prepareStatement("SELECT constraint_type FROM all_constraints "
                    + "WHERE owner=? AND table_name=? AND constraint_type IN ('P','R') AND status='DISABLED'")) {
                query.setString(1, namespace);
                query.setString(2, table.name());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) throw error("El destino tiene claves deshabilitadas", table);
                }
            }
        }
    }

    private static void verifyCheckpointIdentities(JdbcSession target, String namespace, List<Mapping> mappings)
            throws SQLException {
        if (target.profile().type() != DatabaseType.ORACLE) return;
        try (var query = target.connection().prepareStatement("SELECT column_name FROM all_tab_identity_cols "
                + "WHERE owner=? AND table_name=? AND generation_type='ALWAYS'")) {
            for (Mapping mapping : mappings) {
                query.setString(1, namespace);
                query.setString(2, mapping.table().name());
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        String identity = rows.getString(1);
                        if (mapping.columns().stream().anyMatch(pair -> pair.target().name().equals(identity)))
                            throw error("La identidad de destino debe admitir valores explícitos en Oracle", mapping.table());
                    }
                }
            }
        }
    }

    private static void requireTransactionalTable(JdbcSession session, String catalog, String table) throws SQLException {
        if (!SqlBackupService.supported(session.profile().type())) return;
        try (var query = session.connection().prepareStatement(
                "SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")) {
            query.setString(1, catalog);
            query.setString(2, table);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || !"InnoDB".equalsIgnoreCase(rows.getString(1)))
                    throw new SQLException(tr("La copia por lotes requiere tablas InnoDB en MySQL o MariaDB.") + " · " + table);
            }
        }
    }

    private static List<Mapping> mappings(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                                           List<ColumnMapping> requested) throws SQLException {
        var result = new ArrayList<Mapping>();
        for (var review : prepareColumnReview(source, target, namespace, plan, requested))
            result.add(validate(source, target, review));
        return result;
    }

    private static Mapping validate(JdbcSession source, JdbcSession target, ColumnReview review) throws SQLException {
        Table table = review.table();
        Map<String, ColumnDef> left = byName(review.sourceColumns());
        Map<String, ColumnDef> right = byName(review.targetColumns());
        List<String> sourceKeys = primaryKeys(source, table.item());
        List<String> targetKeys = primaryKeys(target, review.destination());
        if (sourceKeys.isEmpty() || targetKeys.isEmpty())
            throw error("La comparación requiere clave primaria en origen y destino", table);
        var used = new HashSet<String>();
        var pairs = new ArrayList<Pair>();
        for (ColumnMapping column : review.pairs()) {
            ColumnDef targetColumn = right.get(column.target());
            if (targetColumn == null && right.keySet().stream()
                    .filter(name -> name.toLowerCase(Locale.ROOT).equals(column.target().toLowerCase(Locale.ROOT))).count() > 1)
                throw error(tr("Selecciona una columna de destino con su nombre exacto") + " · " + column.target(), table);
            if (targetColumn == null || !used.add(column.target()))
                throw error("Columna de destino inexistente o repetida: " + column.target(), table);
            pairs.add(new Pair(left.get(column.source()), targetColumn));
        }
        var keyColumns = new ArrayList<Integer>();
        var mappedKeys = new HashSet<String>();
        for (String key : sourceKeys) {
            for (int i = 0; i < pairs.size(); i++) {
                if (pairs.get(i).source().name().equals(key)) {
                    keyColumns.add(i);
                    mappedKeys.add(pairs.get(i).target().name());
                    break;
                }
            }
        }
        if (keyColumns.size() != sourceKeys.size() || !mappedKeys.equals(new HashSet<>(targetKeys)))
            throw error("El mapeo debe conservar todas las columnas de la clave primaria", table);
        return new Mapping(table, pairs, keyColumns, List.copyOf(right.values()));
    }

    private static SchemaItem targetTable(JdbcSession target, String namespace, Table table) throws SQLException {
        return switch (target.profile().type()) {
            case MYSQL, MARIADB -> new SchemaItem(SchemaItem.Kind.TABLE, namespace, null, table.name(), "");
            case SQLSERVER -> new SchemaItem(SchemaItem.Kind.TABLE, namespace, "dbo", table.name(), "");
            case SQLITE -> new SchemaItem(SchemaItem.Kind.TABLE, null, null, table.name(), "");
            default -> new SchemaItem(SchemaItem.Kind.TABLE, target.connection().getCatalog(), namespace, table.name(), "");
        };
    }

    private static Comparison transfer(JdbcSession source, JdbcSession target, String namespace, Mapping map,
                                       boolean insertMissing, BooleanSupplier cancelled, SqlTransferControl control,
                                       int lookupBatchSize, BatchCommit batchCommit) throws SQLException {
        String destination = qualified(target, namespace, map.table().name());
        String sourceQuote = identifierQuote(source);
        String targetQuote = identifierQuote(target);
        String from = String.join(", ", map.columns().stream().map(pair -> quote(pair.source().name(), sourceQuote)).toList());
        String to = String.join(", ", map.columns().stream().map(pair -> quote(pair.target().name(), targetQuote)).toList());
        String predicate = String.join(" AND ", map.keyColumns().stream()
                .map(index -> quote(map.columns().get(index).target().name(), targetQuote) + "=?").toList());
        String lookupFrom = " FROM " + destination + " WHERE " + predicate;
        String insert = "INSERT INTO " + destination + " (" + to + ") VALUES ";
        String tuple = "(" + String.join(",", java.util.Collections.nCopies(map.columns().size(), "?")) + ")";
        var compact = insertMissing && batchCommit != null && compactInsertFits(target, map, insert, control)
                ? new CompactInsert(target, map, insert, tuple) : null;
        boolean lockBatches = batchCommit != null && target.profile().type() == DatabaseType.ORACLE;
        if (lockBatches) lockOracleTable(target.connection(), destination, control);
        long originalCount;
        try (var statement = target.connection().createStatement()) {
            active(control, statement);
            try (var result = statement.executeQuery("SELECT COUNT(*) FROM " + destination)) {
                result.next();
                originalCount = result.getLong(1);
            }
        } finally {
            active(control, null);
        }
        long matching = 0, missing = 0, different = 0;
        int pending = 0;
        List<RowDifference> examples = new ArrayList<>();
        boolean hasMappedIdentity = map.columns().stream().anyMatch(pair -> pair.target().autoIncrement());
        try (IdentityInsert identity = insertMissing && hasMappedIdentity
                    ? identityInsert(target, namespace, map.table().name(), destination) : () -> {};
             var lookup = target.connection().prepareStatement("SELECT " + to + lookupFrom);
             var groupedLookup = lookupBatchSize > 1
                    ? target.connection().prepareStatement(groupedLookupSql(lookupBatchSize, to, lookupFrom)) : null;
             var write = insertMissing && compact == null
                    ? target.connection().prepareStatement(insert + tuple)
                    : null;
             var scan = rowReader(source);
             var rows = scan(control, scan, "SELECT " + from + " FROM " + sourceQualified(source, map.table().item()))) {
            boolean hasRow = scanNext(control, scan, rows);
            while (hasRow) {
                // Keep lookup observations in the same transaction until this entire group is processed.
                int limit = insertMissing ? Math.min(lookupBatchSize, WRITE_BATCH_SIZE - pending) : lookupBatchSize;
                var window = new ArrayList<Object[]>(limit);
                do {
                    check(cancelled);
                    var values = new Object[map.columns().size()];
                    for (int i = 0; i < values.length; i++)
                        values[i] = transferValue(rows, i + 1, map.columns().get(i).source());
                    window.add(values);
                } while (window.size() < limit && scanNext(control, scan, rows));

                Match[] matches = lookupMatches(lookup, groupedLookup, lookupBatchSize, target, map, window, control, cancelled);
                boolean committedBatch = false;
                for (int slot = 0; slot < window.size(); slot++) {
                    check(cancelled);
                    Object[] values = window.get(slot);
                    Match match = matches[slot];
                    if (match == Match.MISSING) {
                        missing++;
                        if (insertMissing) {
                            if (compact == null) {
                                bindRow(write, 0, values, map, target);
                                write.addBatch();
                            } else {
                                compact.rows.add(values);
                            }
                            if (++pending == WRITE_BATCH_SIZE) {
                                flush(write, compact, pending, cancelled, batchCommit, control);
                                pending = 0;
                                committedBatch = true;
                            }
                        }
                    } else if (match == Match.EQUAL) matching++;
                    else different++;
                    if (match != Match.EQUAL && examples.size() < 25) {
                        List<String> key = map.keyColumns().stream().map(i -> display(values[i])).toList();
                        examples.add(new RowDifference(match == Match.MISSING ? tr("Faltante") : tr("Distinta"), key));
                    }
                }
                hasRow = window.size() == limit && scanNext(control, scan, rows);
                if (hasRow && lockBatches && committedBatch) {
                    check(cancelled);
                    lockOracleTable(target.connection(), destination, control);
                }
            }
            if (pending > 0) {
                flush(write, compact, pending, cancelled, batchCommit, control);
            }
        } finally {
            active(control, null);
        }
        long extra = originalCount - matching - different;
        if (extra < 0) throw error("Las claves de origen colisionan con la comparación del destino", map.table());
        return new Comparison(map.table(), matching, missing, different, extra, insertMissing ? missing : 0, examples);
    }

    private static void lockOracleTable(Connection connection, String qualifiedTable, SqlTransferControl control)
            throws SQLException {
        try (var guard = connection.createStatement()) {
            active(control, guard);
            guard.execute("LOCK TABLE " + qualifiedTable + " IN SHARE ROW EXCLUSIVE MODE NOWAIT");
        } catch (SQLException failure) {
            if (failure.getErrorCode() != 54) throw failure;
            throw new SQLException(tr("Otra transacción mantiene un bloqueo sobre %s. Cuando se libere, vuelve a abrir la receta para continuar.",
                    qualifiedTable), failure.getSQLState(), failure.getErrorCode(), failure);
        } finally {
            active(control, null);
        }
    }

    private static int lookupBatchSize(JdbcSession target, Mapping mapping) {
        DatabaseType engine = target.profile().type();
        switch (engine) {
            case MYSQL, MARIADB, POSTGRESQL, H2, SQLSERVER, ORACLE -> { }
            default -> { return 1; }
        }
        int width = 0;
        for (Pair pair : mapping.columns()) {
            int sourceWidth = lookupWidth(pair.source());
            int targetWidth = lookupWidth(pair.target());
            if (sourceWidth == 0 || targetWidth == 0) return 1;
            width += Math.max(sourceWidth, targetWidth);
            if (width > 2048) return 1;
        }
        return Math.max(1, Math.min(LOOKUP_BATCH_SIZE, 1000 / mapping.keyColumns().size()));
    }

    private static int lookupWidth(ColumnDef column) {
        return switch (column.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.BOOLEAN,
                 Types.REAL, Types.FLOAT, Types.DOUBLE, Types.DATE, Types.TIME, Types.TIMESTAMP,
                 Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP_WITH_TIMEZONE -> 32;
            case Types.NUMERIC, Types.DECIMAL, Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR ->
                    column.size() > 0 && column.size() <= 512 ? column.size() : 0;
            default -> 0;
        };
    }

    private static String groupedLookupSql(int size, String columns, String from) {
        var sql = new ArrayList<String>(size);
        for (int slot = 0; slot < size; slot++) sql.add("SELECT " + slot + ", " + columns + from);
        return String.join(" UNION ALL ", sql);
    }

    private static Match[] lookupMatches(PreparedStatement single, PreparedStatement grouped, int batchSize,
                                         JdbcSession target, Mapping map, List<Object[]> window,
                                         SqlTransferControl control, BooleanSupplier cancelled) throws SQLException {
        boolean batch = window.size() > 1;
        var lookup = batch ? grouped : single;
        int parameter = 1;
        for (int slot = 0; slot < (batch ? batchSize : 1); slot++) {
            // Pad the last group with NULLs, which cannot match a primary key using equality.
            Object[] values = slot < window.size() ? window.get(slot) : null;
            for (int key : map.keyColumns()) {
                bind(lookup, parameter++, values == null ? null : values[key], map.columns().get(key), target);
            }
        }
        check(cancelled);
        var matches = new Match[window.size()];
        Arrays.fill(matches, Match.MISSING);
        active(control, lookup);
        try (var present = lookup.executeQuery()) {
            while (present.next()) {
                check(cancelled);
                int slot = batch ? present.getInt(1) : 0;
                if (slot < 0 || slot >= matches.length || matches[slot] != Match.MISSING)
                    throw error("El destino devolvió varias filas o una clave inesperada", map.table());
                matches[slot] = compareValues(present, batch ? 2 : 1, window.get(slot), map);
            }
        }
        return matches;
    }

    private static Match compareValues(ResultSet present, int firstColumn, Object[] values, Mapping map)
            throws SQLException {
        Match match = Match.EQUAL;
        for (int i = 0; i < values.length; i++) {
            Pair pair = map.columns().get(i);
            var definition = TransferColumnDialect.needsTypedBinding(pair.source()) ? pair.source() : pair.target();
            Object actual = transferValue(present, i + firstColumn, definition);
            if (sameValue(values[i], actual)
                    || TransferColumnDialect.json(definition) && TransferColumnDialect.sameJson(values[i], actual)) continue;
            if (map.keyColumns().contains(i))
                throw error("El destino iguala dos valores de clave distintos. Revisa los tipos y la intercalación", map.table());
            match = Match.DIFFERENT;
        }
        return match;
    }

    private static boolean compactInsertFits(JdbcSession target, Mapping map, String insert, SqlTransferControl control)
            throws SQLException {
        if (!SqlBackupService.supported(target.profile().type()) || lookupBatchSize(target, map) <= 1
                || target.profile().jdbcUrl().toLowerCase(Locale.ROOT).contains("maxallowedpacket=")
                || (long) map.columns().size() * WRITE_BATCH_SIZE > 60_000) return false;
        // Count UTF-8 and escaping at their worst case. Leave room for the statement and protocol framing.
        long bytesPerRow = 8;
        for (Pair column : map.columns()) bytesPerRow += Math.max(lookupWidth(column.source()), lookupWidth(column.target())) * 8L + 12;
        long required = insert.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + bytesPerRow * WRITE_BATCH_SIZE + 4096;
        try (var statement = target.connection().createStatement()) {
            active(control, statement);
            try (var result = statement.executeQuery("SELECT @@session.max_allowed_packet")) {
                return result.next() && required <= result.getLong(1);
            }
        } finally {
            active(control, null);
        }
    }

    private static final class CompactInsert {
        private final JdbcSession target;
        private final Mapping map;
        private final String prefix;
        private final String tuple;
        private final List<Object[]> rows = new ArrayList<>(WRITE_BATCH_SIZE);

        private CompactInsert(JdbcSession target, Mapping map, String prefix, String tuple) {
            this.target = target;
            this.map = map;
            this.prefix = prefix;
            this.tuple = tuple;
        }

        private void write(SqlTransferControl control) throws SQLException {
            String values = String.join(", ", java.util.Collections.nCopies(rows.size(), tuple));
            try (var statement = target.connection().prepareStatement(prefix + values)) {
                for (int row = 0; row < rows.size(); row++)
                    bindRow(statement, row * map.columns().size(), rows.get(row), map, target);
                active(control, statement);
                if (statement.executeUpdate() != rows.size())
                    throw new SQLException(tr("El destino no confirmó todas las filas del lote."));
            } finally {
                active(control, null);
            }
            rows.clear();
        }
    }

    private static void bindRow(PreparedStatement statement, int offset, Object[] row, Mapping map, JdbcSession target)
            throws SQLException {
        for (int column = 0; column < row.length; column++)
            bind(statement, offset + column + 1, row[column], map.columns().get(column), target);
    }

    private static void flush(PreparedStatement write, CompactInsert compact, int pending, BooleanSupplier cancelled,
                              BatchCommit batchCommit, SqlTransferControl control) throws SQLException {
        if (batchCommit == null) {
            active(control, write);
            write.executeBatch();
            return;
        }
        check(cancelled);
        if (compact != null) {
            compact.write(control);
        } else {
            active(control, write);
            int[] counts = write.executeBatch();
            if (counts.length != pending || Arrays.stream(counts).anyMatch(count -> count != 1 && count != java.sql.Statement.SUCCESS_NO_INFO))
                throw new SQLException(tr("El destino no confirmó todas las filas del lote."));
        }
        batchCommit.commit(pending);
    }

    private static java.sql.ResultSet scan(SqlTransferControl control, java.sql.Statement statement, String sql)
            throws SQLException {
        active(control, statement);
        return statement.executeQuery(sql);
    }

    private static boolean scanNext(SqlTransferControl control, java.sql.Statement statement, java.sql.ResultSet rows)
            throws SQLException {
        active(control, statement);
        return rows.next();
    }

    private static void active(SqlTransferControl control, java.sql.Statement statement) {
        if (control != null) control.active(statement);
    }

    private static void bind(PreparedStatement statement, int index, Object value, Pair pair, JdbcSession target) throws SQLException {
        bindMappedValue(statement, index, value, pair.source(), pair.target(), target.profile().type());
    }

    private static boolean sameValue(Object left, Object right) {
        if (left instanceof byte[] a && right instanceof byte[] b) return Arrays.equals(a, b);
        if (left instanceof Number a && right instanceof Number b) {
            try { return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0; }
            catch (NumberFormatException ignored) { /* NaN and infinity are compared by their JDBC values. */ }
        }
        return Objects.equals(left, right);
    }

    private static String display(Object value) {
        String text = value instanceof byte[] bytes ? java.util.HexFormat.of().formatHex(bytes) : Objects.toString(value, "");
        return text.length() <= 120 ? text : text.substring(0, 120) + "…";
    }

    private static void check(BooleanSupplier cancelled) throws SQLException {
        if (cancelled.getAsBoolean()) throw new SQLException(tr("Migración cancelada."));
    }

    private static Map<String, ColumnDef> byName(List<ColumnDef> columns) {
        var map = new LinkedHashMap<String, ColumnDef>();
        for (ColumnDef column : columns) map.put(column.name(), column);
        return map;
    }

    private static SQLException error(String text, Table table) {
        return new SQLException(tr(text) + " · " + table.label());
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute(sql); }
    }
}
