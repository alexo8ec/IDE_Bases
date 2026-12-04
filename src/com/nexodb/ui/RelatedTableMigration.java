package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.RelatedTablePlan;
import com.nexodb.db.RelatedTablePlan.ForeignKey;
import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.db.TransferCompatibilityPolicy;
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
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.nexodb.ui.TableCopyDialog.*;
import static com.nexodb.util.I18n.tr;

/** Creates tables, loads data, then validates the complete set of foreign keys. */
final class RelatedTableMigration {
    private static final TransferCompatibilityPolicy.Mode MODE = TransferCompatibilityPolicy.Mode.COMPATIBLE;
    private record Constraint(Table child, String name, String clause) {}

    record Report(int tables, int keys, long rows, List<String> warnings) {
        Report { warnings = List.copyOf(warnings); }
    }

    private RelatedTableMigration() {}

    static boolean supports(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, SQLSERVER, ORACLE, H2, SQLITE -> true;
            default -> false;
        };
    }

    static void startSourceSnapshot(JdbcSession source) throws SQLException {
        DatabaseType type = source.profile().type();
        int isolation = switch (type) {
            case SQLITE, ORACLE, SQLSERVER -> Connection.TRANSACTION_SERIALIZABLE;
            default -> Connection.TRANSACTION_REPEATABLE_READ;
        };
        source.connection().setTransactionIsolation(isolation);
        source.connection().setAutoCommit(false);
    }

    static void verifyDestination(JdbcSession target, String namespace, RelatedTablePlan plan) throws SQLException {
        DatabaseType type = target.profile().type();
        if (!supports(type)) throw new SQLException(tr("El motor de destino aún no admite la migración de relaciones."));
        if (target.profile().readOnly() || target.getReadOnly()) throw new SQLException(tr("La conexión de destino es de solo lectura."));
        if (type == DatabaseType.SQLITE && !"main".equalsIgnoreCase(namespace))
            throw new SQLException(tr("Selecciona la base principal de SQLite como destino."));
        var names = new HashSet<String>();
        for (Table table : plan.tables()) {
            String identity = type == DatabaseType.POSTGRESQL || type == DatabaseType.H2 || type == DatabaseType.ORACLE
                    ? table.name() : table.name().toLowerCase(Locale.ROOT);
            if (!names.add(identity)) throw new SQLException(tr("Dos tablas de origen tienen el mismo nombre en el destino: ") + table.name());
            if (tableExists(target, namespace, table.name()))
                throw new SQLException(tr("Ya existe una tabla en el destino: ") + table.name()
                        + ". " + tr("Selecciona otra base o esquema para migrar estas tablas."));
        }
        constraints(target, namespace, plan);
    }

    static Report run(JdbcSession source, JdbcSession target, String namespace, RelatedTablePlan plan,
                      BooleanSupplier cancelled, Consumer<String> progress) throws SQLException {
        verifyDestination(target, namespace, plan);
        DatabaseType type = target.profile().type();
        boolean sqlite = type == DatabaseType.SQLITE;
        boolean transactionalDdl = sqlite || type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER;
        if (!target.connection().getAutoCommit()) throw new SQLException(tr("La migración necesita una conexión de destino independiente."));
        if (type == DatabaseType.SQLSERVER) target.connection().setCatalog(namespace);
        List<Constraint> constraints = constraints(target, namespace, plan);
        Map<Table, List<ColumnDef>> definitions = new LinkedHashMap<>();
        for (Table table : plan.tables()) {
            checkCancelled(cancelled);
            List<ColumnDef> columns = columns(source, table.item());
            if (columns.isEmpty()) throw new SQLException(tr("No se encontraron columnas visibles en ") + table.label());
            definitions.put(table, columns);
        }

        var created = new ArrayList<Table>();
        var installed = new ArrayList<Constraint>();
        var warnings = new ArrayList<String>();
        long rows = 0;
        if (sqlite) execute(target, "PRAGMA foreign_keys = ON");
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB)
            execute(target, "SET SESSION foreign_key_checks = 1");
        if (transactionalDdl) target.connection().setAutoCommit(false);
        try {
            if (sqlite) execute(target, "PRAGMA defer_foreign_keys = ON");
            for (Table table : plan.tables()) {
                checkCancelled(cancelled);
                progress.accept(tr("Creando ") + table.label());
                List<String> inline = sqlite ? constraints.stream().filter(key -> key.child().equals(table))
                        .map(Constraint::clause).toList() : List.of();
                var tableWarnings = createMigrationTable(source, table.item(), target, namespace, definitions.get(table), inline);
                created.add(table);
                for (String warning : tableWarnings) warnings.add(table.label() + " · " + warning);
                for (String warning : copyIndexes(source, table.item(), target, namespace, table.name(), definitions.get(table), MODE))
                    warnings.add(table.label() + " · " + warning);
            }
            for (Table table : plan.tables()) {
                checkCancelled(cancelled);
                progress.accept(tr("Copiando datos de ") + table.label());
                String destination = qualified(target, namespace, table.name());
                var copied = copyRows(source, table.item(), target, destination, namespace, table.name(),
                        definitions.get(table), false, cancelled);
                rows += copied.inserted();
                if (type == DatabaseType.POSTGRESQL) synchronizeIdentities(target, destination, definitions.get(table));
                if (type == DatabaseType.ORACLE && definitions.get(table).stream().anyMatch(ColumnDef::autoIncrement))
                    warnings.add(table.label() + " · " + tr("Revisa el próximo valor de las columnas de identidad en Oracle."));
            }
            progress.accept(tr("Validando claves foráneas…"));
            for (Constraint key : constraints) {
                checkCancelled(cancelled);
                if (sqlite) continue;
                execute(target, "ALTER TABLE " + qualified(target, namespace, key.child().name()) + " ADD " + key.clause());
                installed.add(key);
            }
            if (sqlite) verifySqliteKeys(target, namespace, plan);
            checkCancelled(cancelled);
            if (transactionalDdl) target.connection().commit();
            return new Report(created.size(), constraints.size(), rows, warnings);
        } catch (SQLException | RuntimeException error) {
            try {
                if (transactionalDdl) target.connection().rollback();
                else compensate(target, namespace, created, installed);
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
                execute(target, "DROP TABLE " + qualified(target, namespace, created.get(i).name()));
            } catch (SQLException error) { failure = addFailure(failure, error); }
        }
        if (failure != null) throw failure;
    }

    private static SQLException addFailure(SQLException failure, SQLException next) {
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }

    private static List<Constraint> constraints(JdbcSession target, String namespace, RelatedTablePlan plan) throws SQLException {
        DatabaseType type = target.profile().type();
        String identifierQuote = identifierQuote(target);
        List<Constraint> constraints = new ArrayList<>();
        for (ForeignKey key : plan.keys()) {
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
            constraints.add(new Constraint(key.child(), name, sql));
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
        return key.deferrability() == DatabaseMetaData.importedKeyInitiallyDeferred
                ? " DEFERRABLE INITIALLY DEFERRED" : " DEFERRABLE INITIALLY IMMEDIATE";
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
