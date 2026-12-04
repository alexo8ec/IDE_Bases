package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.nexodb.util.I18n.tr;

/** Plans and executes maintenance of the user tables in one selected namespace. */
public final class DatabaseTableMaintenance {
    private static final Set<String> SYSTEM_CATALOGS = Set.of("mysql", "information_schema",
            "performance_schema", "sys", "master", "model", "msdb", "tempdb", "template0", "template1",
            "snowflake", "snowflake_sample_data");
    private static final Set<String> SYSTEM_SCHEMAS = Set.of("information_schema", "sys", "system", "xdb",
            "outln", "mdsys", "ctsys", "ctxsys", "dbsnmp", "ordsys", "audsys", "wmsys", "sysaux");

    private DatabaseTableMaintenance() {}

    public record Plan(SchemaItem scope, TableMaintenance action, List<TableMaintenance.Command> commands,
                       List<String> tables, boolean transactional) {
        public Plan {
            commands = List.copyOf(commands);
            tables = List.copyOf(tables);
        }
    }

    public static boolean supported(DatabaseType type, SchemaItem scope) {
        if (type == DatabaseType.MONGODB || scope.kind() != SchemaItem.Kind.SCHEMA) return false;
        return userCatalog(scope.catalog()) && userSchema(scope.schema()) && !scope.name().isBlank();
    }

    public static Plan prepare(JdbcSession session, SchemaItem scope, TableMaintenance action) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            assertWritable(session);
            return plan(connection, session.profile().type(), scope, action);
        }
    }

    static Plan plan(Connection connection, DatabaseType type, SchemaItem scope, TableMaintenance action) throws SQLException {
        if (!supported(type, scope) || action == TableMaintenance.TRUNCATE) {
            throw new SQLException(tr("Selecciona una base o un esquema de usuario."));
        }
        var jdbc = connection.getMetaData();
        if (type == DatabaseType.GENERIC) type = QueryPlan.effectiveType(type, jdbc.getDatabaseProductName());
        String catalog = scope.catalog();
        String schema = scope.schema();
        if (type == DatabaseType.POSTGRESQL && !Objects.equals(catalog, connection.getCatalog())) {
            throw new SQLException(tr("Usa «Usar esta base en una consulta» para abrir la base PostgreSQL antes de continuar."));
        }
        if (type == DatabaseType.ORACLE && (schema == null || schema.isBlank())) {
            throw new SQLException(tr("Selecciona el esquema Oracle que quieres modificar."));
        }
        String schemaPattern = schema == null ? null : metadataPattern(schema, jdbc.getSearchStringEscape());
        Map<TableName, SchemaItem> tables = new LinkedHashMap<>();
        try (var rows = jdbc.getTables(catalog, schemaPattern, "%", new String[]{"TABLE", "BASE TABLE", "PARTITIONED TABLE"})) {
            while (rows.next()) {
                String actualCatalog = rows.getString("TABLE_CAT");
                String actualSchema = rows.getString("TABLE_SCHEM");
                String name = rows.getString("TABLE_NAME");
                if (name == null || !userCatalog(actualCatalog) || !userSchema(actualSchema)
                        || (type == DatabaseType.SQLITE && name.toLowerCase(Locale.ROOT).startsWith("sqlite_"))) continue;
                if (type == DatabaseType.POSTGRESQL && actualCatalog == null) actualCatalog = catalog;
                if (catalog != null && !catalog.equals(actualCatalog)) continue;
                if (schema != null && !schema.equals(actualSchema)) continue;
                var key = new TableName(actualCatalog, actualSchema, name);
                tables.put(key, new SchemaItem(SchemaItem.Kind.TABLE, actualCatalog, actualSchema, name, ""));
            }
        }

        boolean groupedDrop = type == DatabaseType.POSTGRESQL && action == TableMaintenance.DROP;
        Map<TableName, Set<TableName>> children = new LinkedHashMap<>();
        for (TableName parent : tables.keySet()) {
            var references = new LinkedHashSet<TableName>();
            try (var rows = jdbc.getExportedKeys(parent.catalog, parent.schema, parent.name)) {
                while (rows.next()) {
                    var child = referencingTable(rows, type, catalog);
                    if (child.equals(parent)) continue;
                    if (!tables.containsKey(child)) {
                        throw new SQLException(tr("Una tabla fuera del alcance tiene una clave foránea hacia la selección.")
                                + " " + child.name + " → " + parent.name);
                    }
                    references.add(child);
                }
            }
            children.put(parent, references);
        }

        List<TableName> order = groupedDrop ? List.copyOf(tables.keySet()) : dependencyOrder(children);
        List<TableMaintenance.Command> commands = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (TableName key : order) {
            var table = tables.get(key);
            commands.add(action.prepare(connection, type, table));
            names.add(table.qualifiedName());
        }
        if (groupedDrop && !commands.isEmpty()) {
            var qualified = commands.stream().map(command -> command.sql().substring("DROP TABLE ".length(),
                    command.sql().length() - " RESTRICT".length())).toList();
            commands = List.of(new TableMaintenance.Command("DROP TABLE " + String.join(", ", qualified) + " RESTRICT",
                    catalog, null));
        }
        boolean transactional = jdbc.supportsTransactions() && (action == TableMaintenance.EMPTY
                || type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER || type == DatabaseType.SQLITE);
        return new Plan(scope, action, commands, names, transactional);
    }

    public static void execute(JdbcSession session, Plan reviewed) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            assertWritable(session);
            Plan actual = plan(connection, session.profile().type(), reviewed.scope(), reviewed.action());
            if (!actual.equals(reviewed)) throw new SQLException(tr("Cambió la lista de tablas. Vuelve a revisar la operación."));
            try {
                executeCommands(connection, actual);
            } finally {
                if (actual.action() == TableMaintenance.DROP) MetadataCatalog.invalidate(session, actual.scope().catalog());
            }
        }
    }

    static void executeCommands(Connection connection, Plan plan) throws SQLException {
        if (plan.commands().isEmpty()) return;
        if (!plan.transactional()) {
            executeStatements(connection, plan);
            return;
        }
        connection.setAutoCommit(false);
        SQLException failure = null;
        boolean finished = false;
        try {
            executeStatements(connection, plan);
            connection.commit();
            finished = true;
        } catch (SQLException error) {
            failure = error;
            try {
                connection.rollback();
                finished = true;
            } catch (SQLException rollbackError) {
                error.addSuppressed(rollbackError);
            }
            throw error;
        } finally {
            if (finished) {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException resetError) {
                    if (failure == null) throw resetError;
                    failure.addSuppressed(resetError);
                }
            }
        }
    }

    private static void executeStatements(Connection connection, Plan plan) throws SQLException {
        int complete = 0;
        try (var statement = connection.createStatement()) {
            for (var command : plan.commands()) {
                statement.executeUpdate(command.sql());
                complete++;
            }
        } catch (SQLException error) {
            if (!plan.transactional() && complete > 0) {
                throw new SQLException(tr("La operación se detuvo tras aplicar parte de los cambios.")
                        + " " + complete + "/" + plan.commands().size() + " · " + error.getMessage(), error);
            }
            throw error;
        }
    }

    private static List<TableName> dependencyOrder(Map<TableName, Set<TableName>> children) throws SQLException {
        List<TableName> ordered = new ArrayList<>();
        Set<TableName> done = new LinkedHashSet<>();
        while (!children.isEmpty()) {
            var ready = children.entrySet().stream().filter(item -> done.containsAll(item.getValue()))
                    .map(Map.Entry::getKey).toList();
            if (ready.isEmpty()) throw new SQLException(tr("Hay claves foráneas cíclicas. Revisa las dependencias antes de continuar."));
            ready.forEach(children::remove);
            done.addAll(ready);
            ordered.addAll(ready);
        }
        return ordered;
    }

    private static TableName referencingTable(ResultSet rows, DatabaseType type, String catalog) throws SQLException {
        String actualCatalog = rows.getString("FKTABLE_CAT");
        if (type == DatabaseType.POSTGRESQL && actualCatalog == null) actualCatalog = catalog;
        return new TableName(actualCatalog, rows.getString("FKTABLE_SCHEM"), rows.getString("FKTABLE_NAME"));
    }

    private static boolean userCatalog(String name) {
        return name == null || !SYSTEM_CATALOGS.contains(name.toLowerCase(Locale.ROOT));
    }

    private static boolean userSchema(String name) {
        return name == null || (!name.toLowerCase(Locale.ROOT).startsWith("pg_")
                && !SYSTEM_SCHEMAS.contains(name.toLowerCase(Locale.ROOT)));
    }

    private static String metadataPattern(String value, String escape) {
        if (escape == null || escape.isEmpty()) return value;
        return value.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
    }

    private static void assertWritable(JdbcSession session) throws SQLException {
        if (!session.isOpen()) throw new SQLException(tr("La conexión está cerrada."));
        if (session.profile().readOnly() || session.getReadOnly()) throw new SQLException(tr("La conexión es de solo lectura."));
        if (ManagedConnection.hasActiveTransaction(session.connection()) || !session.connection().getAutoCommit()) {
            throw new SQLException(tr("Finaliza la transacción con Commit o Rollback y activa Auto-commit antes de continuar."));
        }
    }

    private record TableName(String catalog, String schema, String name) {}
}

