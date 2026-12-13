package com.nexodb.db;

import com.nexodb.db.RelatedMigrationRecipe.Mode;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reviews a saved migration against the live catalog before the scheduler can execute it. */
final class ScheduledMigration {
    record Inspection(RelatedTablePlan plan, String scope) {}
    record Result(String status, Map<String, Object> report, boolean incomplete) {}

    static final class ReviewChanged extends SQLException {
        ReviewChanged() {
            this("");
        }

        ReviewChanged(String detail) {
            super(ScheduledTasks.MIGRATION_REVIEW_REQUIRED + (detail.isBlank() ? "" : "\n" + detail), "55000");
        }
    }

    @FunctionalInterface
    interface WriteStart { void persist(Path checkpoint) throws IOException; }

    private ScheduledMigration() {}

    static RelatedMigrationRecipe recipe(ScheduledTasks.Task task) throws IOException {
        var file = RelatedMigrationRecipe.read(Path.of(task.script()));
        var recipe = file.recipe();
        if (!file.sha256().equals(task.hash()))
            throw new IOException("El archivo de migración cambió. Vuelve a revisar la tarea.");
        if (!recipe.origin().equals(task.profile()) || !recipe.namespace().equals(task.database()))
            throw new IOException("El archivo de migración no coincide con el origen o el destino programado.");
        if (recipe.mode() == Mode.CREATE && task.minutes() != 0)
            throw new IOException("Crear tablas se programa una sola vez. Para repetir, usa una tarea de filas faltantes.");
        return recipe;
    }

    static ConnectionProfile access(ConnectionProfile profile, boolean readOnly) {
        return new ConnectionProfile(profile.id(), profile.name(), profile.type(), profile.host(), profile.port(),
                profile.database(), profile.username(), profile.jdbcUrl(), profile.driverClass(), profile.driverJar(),
                profile.authenticationMode(), profile.ssh(), readOnly || profile.readOnly());
    }

    static void startSourceSnapshot(RelatedMigrationRecipe recipe, JdbcSession reader) throws SQLException {
        if (reader.profile().type() == DatabaseType.SQLSERVER && recipe.seed().catalog() != null)
            JdbcDatabaseContext.selectTaskTarget(reader, recipe.seed().catalog());
        RelatedTableMigration.startSourceSnapshot(reader);
    }

    static Inspection inspect(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer)
            throws SQLException {
        return inspect(recipe, reader, writer, null);
    }

    private static Inspection inspect(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer,
                                      String approvedScope)
            throws SQLException {
        try {
            return inspectCurrent(recipe, reader, writer, approvedScope);
        } catch (ScheduledMigrationAccess.Denied | OracleKeyCatalog.Unverified denied) {
            if (approvedScope == null) throw denied;
            throw new ReviewChanged(denied.getMessage());
        }
    }

    private static Inspection inspectCurrent(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer,
                                             String approvedScope)
            throws SQLException {
        if (!RelatedTableMigration.supports(reader.profile().type()) || !RelatedTableMigration.supports(writer.profile().type()))
            throw new SQLException("El motor de una de las conexiones todavía no admite esta migración.");
        if (recipe.mode() != Mode.COMPARE) {
            if (writer.profile().type() == DatabaseType.SQLITE) SQLiteSupport.requireWritableFile(writer);
            else if (writer.profile().readOnly() || writer.getReadOnly())
                throw new SQLException("La conexión de destino es de solo lectura.");
        }
        if (writer.profile().type() == DatabaseType.SQLITE && !"main".equalsIgnoreCase(recipe.namespace()))
            throw new SQLException("Selecciona la base principal de SQLite como destino programado.");
        if (reader.profile().type() == DatabaseType.POSTGRESQL && recipe.seed().catalog() != null
                && !recipe.seed().catalog().equals(reader.connection().getCatalog()))
            throw new SQLException("El perfil PostgreSQL no abre la base que se guardó como origen.");
        if (writer.profile().type() == DatabaseType.SQLSERVER)
            JdbcDatabaseContext.selectTaskTarget(writer, recipe.namespace());
        String identity = identity(reader, writer);
        String scopePrefix = "v2:" + identity + ":";
        // A role can lose access to the catalog needed to recalculate the structural fingerprint.
        if (approvedScope != null && !approvedScope.startsWith(scopePrefix)) throw new ReviewChanged();
        ScheduledMigrationAccess.requireSchema(writer, recipe.namespace(), recipe.mode() == Mode.CREATE);
        ScheduledMigrationAccess.requireSchema(reader, recipe.seed().schema(), false);
        RelatedTablePlan plan = RelatedTablePlan.readScheduled(reader, recipe.seed().item(), recipe.includeDependents());
        var facts = new ArrayList<Object>();
        var createColumns = new LinkedHashMap<Table, List<String>>();
        facts.add(recipe.namespace());
        var ordered = plan.tables().stream().sorted(Comparator.comparing(table -> Json.stringify(tableFacts(table)))).toList();
        for (Table table : ordered) {
            var columns = TableCopyService.columns(reader, table.item());
            if (columns.isEmpty()) throw new SQLException("No se encontraron columnas visibles en " + table.label());
            var names = columns.stream().map(TableCopyService.ColumnDef::name).toList();
            ScheduledMigrationAccess.requireColumns(reader, table.item(), names, false);
            if (recipe.mode() == Mode.CREATE) {
                createColumns.put(table, names);
                var keys = RelatedTableMigration.oracleUniqueKeys(reader, writer, table);
                if (!keys.isEmpty()) facts.add(List.of(tableFacts(table), keys.stream().map(OracleKeyCatalog.UniqueKey::facts).toList()));
            }
            facts.add(List.of(tableFacts(table), columns.stream().map(RelatedRowTransfer::columnFacts).toList(),
                    TableCopyService.primaryKeys(reader, table.item())));
        }
        facts.add(plan.keys().stream().map(key -> Json.stringify(List.of(tableFacts(key.child()),
                tableFacts(key.parent()), Objects.toString(key.name(), ""), key.onDelete(), key.onUpdate(),
                key.deferrability(), key.columns().stream().map(pair -> List.of(pair.local(), pair.referenced())).toList())))
                .sorted().toList());
        if (recipe.mode() == Mode.CREATE) {
            ScheduledMigrationAccess.requireCreateTarget(reader, writer, recipe.namespace(), plan, createColumns);
            RelatedTableMigration.verifyDestination(writer, recipe.namespace(), plan);
        } else
            facts.add(RelatedRowTransfer.reviewedColumns(reader, writer, recipe.namespace(),
                    new RelatedTablePlan(ordered, plan.keys()), recipe.mappings(), recipe.mode()));
        if (recipe.mode() == Mode.CHECKPOINTED)
            facts.add(RelatedRowTransfer.batchDependencies(reader, writer, recipe.namespace(), plan));
        if (!identity.equals(identity(reader, writer))) throw new ReviewChanged();
        String scope = scopePrefix + SqlFiles.hash(Json.stringify(facts));
        if (approvedScope != null && !scope.equals(approvedScope)) throw new ReviewChanged();
        return new Inspection(plan, scope);
    }

    private static String identity(JdbcSession reader, JdbcSession writer) throws SQLException {
        return SqlFiles.hash(Json.stringify(List.of(
                JdbcWriteContext.approvalIdentity(reader), JdbcWriteContext.approvalIdentity(writer))));
    }

    static Result run(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer,
                      String approvedScope, Path checkpointFolder, SqlTransferControl control, WriteStart writeStart)
            throws SQLException, IOException {
        control.check();
        startSourceSnapshot(recipe, reader);
        var inspection = inspect(recipe, reader, writer, approvedScope);
        control.check();
        RelatedRowTransfer.CheckpointStart confirmWrite = checkpoint -> {
            control.check();
            inspect(recipe, reader, writer, approvedScope);
            control.check();
            writeStart.persist(checkpoint);
        };
        SqlTransferControl.BeforeWrite beforeWrite = () -> {
            try {
                confirmWrite.ready(null);
            } catch (IOException e) {
                throw new SQLException(e.getMessage(), e);
            }
        };
        var report = new LinkedHashMap<String, Object>();
        report.put("operation", recipe.mode().name());
        report.put("namespace", recipe.namespace());
        if (recipe.mode() == Mode.CREATE) {
            var result = RelatedTableMigration.run(reader, writer, recipe.namespace(), inspection.plan(),
                    control::cancelled, message -> {}, beforeWrite);
            report.put("tables", result.tables());
            report.put("foreignKeys", result.keys());
            report.put("inserted", result.rows());
            report.put("warnings", result.warnings());
            return new Result("Migración completada: " + result.rows() + " filas en " + result.tables() + " tablas.", report, false);
        }
        boolean resume = recipe.mode() != Mode.COMPARE;
        boolean incomplete = false;
        List<RelatedRowTransfer.Comparison> result;
        if (recipe.mode() == Mode.CHECKPOINTED) {
            var checkpoint = RelatedRowTransfer.runCheckpointed(reader, writer, recipe.namespace(), inspection.plan(),
                    recipe.mappings(), checkpointFolder, control::cancelled, message -> {}, control, confirmWrite);
            result = checkpoint.tables();
            incomplete = checkpoint.incomplete();
            report.put("checkpoint", checkpoint.file().toString());
            report.put("outcome", incomplete ? "INCOMPLETE" : "COMPLETE");
        } else {
            result = RelatedRowTransfer.run(reader, writer, recipe.namespace(), inspection.plan(), recipe.mappings(),
                    resume, control::cancelled, message -> {}, control, beforeWrite);
        }
        var tables = new ArrayList<Map<String, Object>>();
        for (var comparison : result) {
            tables.add(Map.of("table", comparison.table().label(), "matching", comparison.matching(),
                    "missing", comparison.missing(), "different", comparison.different(),
                    "extra", comparison.extra(), "inserted", comparison.inserted()));
        }
        report.put("tables", tables);
        long inserted = result.stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum();
        long missing = result.stream().mapToLong(RelatedRowTransfer.Comparison::missing).sum();
        long different = result.stream().mapToLong(RelatedRowTransfer.Comparison::different).sum();
        report.put("inserted", inserted);
        report.put("missing", missing);
        report.put("different", different);
        if (incomplete) {
            return new Result("Migración por lotes incompleta: " + missing
                    + " filas faltantes tras verificar el destino. Revisa la tarea para reanudarla.", report, true);
        }
        String status = recipe.mode() == Mode.CHECKPOINTED && different > 0
                ? "Migración por lotes con diferencias: " + inserted + " filas insertadas"
                : resume ? "Migración completada: " + inserted + " filas insertadas"
                : "Comparación completada: " + missing + " filas faltantes";
        return new Result(status + " · " + different + " distintas en " + result.size() + " tablas.", report, false);
    }

    private static List<String> tableFacts(Table table) {
        return List.of(Objects.toString(table.catalog(), ""), Objects.toString(table.schema(), ""), table.name());
    }
}
