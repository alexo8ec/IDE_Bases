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

    static Inspection inspect(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer)
            throws SQLException {
        if (!RelatedTableMigration.supports(reader.profile().type()) || !RelatedTableMigration.supports(writer.profile().type()))
            throw new SQLException("El motor de una de las conexiones todavía no admite esta migración.");
        if (recipe.mode() != Mode.COMPARE && (writer.profile().readOnly() || writer.getReadOnly()))
            throw new SQLException("La conexión de destino es de solo lectura.");
        if (writer.profile().type() == DatabaseType.SQLITE && !"main".equalsIgnoreCase(recipe.namespace()))
            throw new SQLException("Selecciona la base principal de SQLite como destino programado.");
        if (reader.profile().type() == DatabaseType.POSTGRESQL && recipe.seed().catalog() != null
                && !recipe.seed().catalog().equals(reader.connection().getCatalog()))
            throw new SQLException("El perfil PostgreSQL no abre la base que se guardó como origen.");
        RelatedTablePlan plan = RelatedTablePlan.read(reader, recipe.seed().item(), recipe.includeDependents());
        var facts = new ArrayList<Object>();
        var ordered = plan.tables().stream().sorted(Comparator.comparing(table -> Json.stringify(tableFacts(table)))).toList();
        for (Table table : ordered) {
            var columns = TableCopyService.columns(reader, table.item()).stream()
                    .map(RelatedRowTransfer::columnFacts).toList();
            if (columns.isEmpty()) throw new SQLException("No se encontraron columnas visibles en " + table.label());
            facts.add(List.of(tableFacts(table), columns, TableCopyService.primaryKeys(reader, table.item())));
        }
        facts.add(plan.keys().stream().map(key -> Json.stringify(List.of(tableFacts(key.child()),
                tableFacts(key.parent()), Objects.toString(key.name(), ""), key.onDelete(), key.onUpdate(),
                key.deferrability(), key.columns().stream().map(pair -> List.of(pair.local(), pair.referenced())).toList())))
                .sorted().toList());
        if (recipe.mode() == Mode.CREATE)
            RelatedTableMigration.verifyDestination(writer, recipe.namespace(), plan);
        else
            facts.add(RelatedRowTransfer.reviewedColumns(reader, writer, recipe.namespace(),
                    new RelatedTablePlan(ordered, plan.keys()), recipe.mappings(), recipe.mode() == Mode.CHECKPOINTED));
        if (recipe.mode() == Mode.CHECKPOINTED)
            facts.add(RelatedRowTransfer.batchDependencies(reader, writer, recipe.namespace(), plan));
        return new Inspection(plan, SqlFiles.hash(Json.stringify(facts)));
    }

    static Result run(RelatedMigrationRecipe recipe, JdbcSession reader, JdbcSession writer,
                      String approvedScope, Path checkpointFolder, SqlTransferControl control, WriteStart writeStart)
            throws SQLException, IOException {
        control.check();
        RelatedTableMigration.startSourceSnapshot(reader);
        var inspection = inspect(recipe, reader, writer);
        if (!inspection.scope().equals(approvedScope))
            throw new SQLException("Las tablas, columnas o relaciones cambiaron. Revisa la tarea antes de ejecutarla.");
        control.check();
        if (recipe.mode() != Mode.COMPARE && recipe.mode() != Mode.CHECKPOINTED) writeStart.persist(null);
        var report = new LinkedHashMap<String, Object>();
        report.put("operation", recipe.mode().name());
        report.put("namespace", recipe.namespace());
        if (recipe.mode() == Mode.CREATE) {
            var result = RelatedTableMigration.run(reader, writer, recipe.namespace(), inspection.plan(),
                    control::cancelled, message -> {});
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
                    recipe.mappings(), checkpointFolder, control::cancelled, message -> {}, control, writeStart::persist);
            result = checkpoint.tables();
            incomplete = checkpoint.incomplete();
            report.put("checkpoint", checkpoint.file().toString());
            report.put("outcome", incomplete ? "INCOMPLETE" : "COMPLETE");
        } else {
            result = RelatedRowTransfer.run(reader, writer, recipe.namespace(), inspection.plan(), recipe.mappings(),
                    resume, control::cancelled, message -> {}, control);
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
