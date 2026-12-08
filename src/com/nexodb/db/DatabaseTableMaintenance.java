package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import com.nexodb.util.BackgroundOperations;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

/** Reviews and executes maintenance of one table or the user tables in a selected namespace. */
public final class DatabaseTableMaintenance {
    private static final Set<String> SYSTEM_CATALOGS = Set.of("mysql", "information_schema",
            "performance_schema", "sys", "master", "model", "msdb", "tempdb", "template0", "template1",
            "snowflake", "snowflake_sample_data");
    private static final Set<String> SYSTEM_SCHEMAS = Set.of("information_schema", "sys", "system", "xdb",
            "outln", "mdsys", "ctsys", "ctxsys", "dbsnmp", "ordsys", "audsys", "wmsys", "sysaux");

    private DatabaseTableMaintenance() {}

    public static final class Control {
        private final SqlTransferControl reads = new SqlTransferControl();
        private final BiConsumer<Integer, String> progress;
        private final Consumer<String> messages;
        private final int timeoutSeconds = BackgroundOperations.timeoutSeconds();
        private volatile boolean cancelled;

        public Control(BiConsumer<Integer, String> progress) { this(progress, ignored -> {}); }
        public Control(BiConsumer<Integer, String> progress, Consumer<String> messages) {
            this.progress = Objects.requireNonNull(progress);
            this.messages = Objects.requireNonNull(messages);
        }
        public void cancel() {
            cancelled = true;
            java.util.concurrent.CompletableFuture.runAsync(reads::cancel);
        }
        private void check() throws SQLException {
            if (cancelled) throw new SQLException(tr("Operación cancelada."), "57014");
        }
        private void report(int percent, String message) { progress.accept(percent, message); }
    }

    public record Plan(SchemaItem scope, TableMaintenance action, List<TableMaintenance.Command> commands,
                       List<String> tables, boolean transactional) {
        public Plan {
            commands = List.copyOf(commands);
            tables = List.copyOf(tables);
        }
    }

    public static final class Review {
        private final JdbcSession session;
        private final DatabaseType dialect;
        private final JdbcWriteContext context;
        private final Plan plan;
        private final MysqlContext identity;
        private final String target;
        private final String auditId = UUID.randomUUID().toString();
        private boolean used;

        private Review(JdbcSession session, DatabaseType dialect, JdbcWriteContext context, Plan plan, MysqlContext identity) {
            this.session = session;
            this.dialect = dialect;
            this.context = context;
            this.plan = plan;
            this.identity = identity;
            var scope = plan.scope();
            target = scope.kind() == SchemaItem.Kind.TABLE
                    ? qualifiedTable(scope, dialect)
                    : scope.schema() != null && scope.catalog() != null
                    ? scope.catalog() + "." + scope.schema() : scope.name();
        }

        private static String qualifiedTable(SchemaItem table, DatabaseType dialect) {
            if (dialect == DatabaseType.SQLITE) return "main." + table.name();
            if (table.catalog() == null || table.catalog().isBlank() || table.schema() == null || table.schema().isBlank()) {
                return table.qualifiedName();
            }
            return table.catalog() + "." + table.schema() + "." + table.name();
        }

        public Plan plan() { return plan; }
        public String target() { return target; }

        private void audit(String outcome) {
            AuditLog.configured().record("MAINTENANCE_" + plan.action().name(), session.profile().name(),
                    target, outcome, auditId);
        }
    }

    public static boolean supported(DatabaseType type, SchemaItem scope) {
        if (type == DatabaseType.MONGODB || scope.kind() != SchemaItem.Kind.SCHEMA) return false;
        boolean explicitScope = (scope.catalog() != null && !scope.catalog().isBlank())
                || (scope.schema() != null && !scope.schema().isBlank());
        if (type == DatabaseType.SQLITE) return scope.catalog() == null && scope.schema() == null && "main".equals(scope.name());
        return explicitScope && userCatalog(scope.catalog()) && userSchema(scope.schema()) && !scope.name().isBlank();
    }

    public static Review prepare(JdbcSession session, SchemaItem scope, TableMaintenance action) throws SQLException {
        return prepare(session, scope, action, new Control((percent, detail) -> {}));
    }

    public static Review prepare(JdbcSession session, SchemaItem scope, TableMaintenance action, Control control)
            throws SQLException {
        var connection = session.connection();
        control.check();
        DatabaseType dialect = session.effectiveType();
        if (mysql(dialect) && session.supportsReadOnlySibling()) {
            JdbcWriteContext context;
            synchronized (connection) {
                assertWritable(session);
                context = JdbcWriteContext.read(session, dialect);
            }
            MysqlContext identity = mysqlIdentity(connection, control);
            control.report(-1, tr("Leyendo las tablas en una conexión auxiliar…"));
            try (var reader = ManagedConnection.openSibling(connection, true); var pin = ManagedConnection.pin(reader)) {
                if (!identity.equals(mysqlIdentity(reader, control))) throw changedContext();
                var reviewed = reviewPlan(reader, dialect, scope, action, control);
                var review = new Review(session, dialect, context, reviewed, identity);
                assertSameContext(session, review);
                control.check();
                return review;
            } catch (SQLException failure) {
                control.check();
                throw failure;
            }
        }
        synchronized (connection) {
            assertWritable(session);
            var context = JdbcWriteContext.read(session, dialect);
            var reviewed = reviewPlan(connection, dialect, scope, action, control);
            var review = new Review(session, dialect, context, reviewed, null);
            assertSameContext(session, review);
            return review;
        }
    }

    private static Plan reviewPlan(Connection connection, DatabaseType type, SchemaItem scope, TableMaintenance action, Control control)
            throws SQLException {
        control.check();
        if (scope.kind() != SchemaItem.Kind.TABLE) return plan(connection, type, scope, action, control);
        var command = action.prepare(connection, type, scope);
        return new Plan(scope, action, List.of(command), List.of(scope.qualifiedName()), false);
    }

    static Plan plan(Connection connection, DatabaseType type, SchemaItem scope, TableMaintenance action) throws SQLException {
        return plan(connection, type, scope, action, new Control((percent, detail) -> {}));
    }

    private static Plan plan(Connection connection, DatabaseType type, SchemaItem scope, TableMaintenance action, Control control)
            throws SQLException {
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
        boolean batch = mysql(type) && catalog != null && schema == null;
        if (batch) {
            try (var statement = connection.prepareStatement("""
                    SELECT TABLE_NAME FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = ? AND BINARY TABLE_SCHEMA = BINARY ? AND TABLE_TYPE = 'BASE TABLE'
                    ORDER BY TABLE_NAME, BINARY TABLE_NAME
                    """)) {
                statement.setString(1, catalog);
                statement.setString(2, catalog);
                tracked(statement, control, rows -> {
                    while (rows.next()) {
                        control.check();
                        String name = rows.getString(1);
                        tables.put(new TableName(catalog, null, name), new SchemaItem(SchemaItem.Kind.TABLE, catalog, null, name, ""));
                    }
                    return null;
                });
            }
        } else try (var rows = jdbc.getTables(catalog, schemaPattern, "%", new String[]{"TABLE", "BASE TABLE", "PARTITIONED TABLE"})) {
            while (rows.next()) {
                control.check();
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
        control.report(-1, tr("Revisando las claves foráneas…"));
        if (batch && !tables.isEmpty()) {
            for (var table : tables.keySet()) children.put(table, new LinkedHashSet<>());
            try (var statement = connection.prepareStatement("""
                    SELECT REFERENCED_TABLE_NAME, TABLE_SCHEMA, TABLE_NAME
                    FROM information_schema.KEY_COLUMN_USAGE
                    WHERE REFERENCED_TABLE_SCHEMA = ? AND BINARY REFERENCED_TABLE_SCHEMA = BINARY ?
                    """)) {
                statement.setString(1, catalog);
                statement.setString(2, catalog);
                tracked(statement, control, rows -> {
                    while (rows.next()) {
                        control.check();
                        var parent = new TableName(catalog, null, rows.getString(1));
                        var child = new TableName(rows.getString(2), null, rows.getString(3));
                        if (!parent.equals(child) && tables.containsKey(parent)) {
                            requireInScope(tables, parent, child);
                            children.get(parent).add(child);
                        }
                    }
                    return null;
                });
            }
        } else for (TableName parent : tables.keySet()) {
            control.check();
            var references = new LinkedHashSet<TableName>();
            try (var rows = jdbc.getExportedKeys(parent.catalog, parent.schema, parent.name)) {
                while (rows.next()) {
                    var child = referencingTable(rows, type, catalog);
                    if (child.equals(parent)) continue;
                    requireInScope(tables, parent, child);
                    references.add(child);
                }
            }
            children.put(parent, references);
        }

        List<TableName> order = groupedDrop ? List.copyOf(tables.keySet()) : dependencyOrder(children);
        List<TableMaintenance.Command> commands = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (TableName key : order) {
            control.check();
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

    public static void execute(JdbcSession session, Review review, String confirmation) throws SQLException {
        execute(session, review, confirmation, new Control((percent, detail) -> {}));
    }

    public static void execute(JdbcSession session, Review review, String confirmation, Control control) throws SQLException {
        if (review.session != session) {
            review.audit("BLOCKED");
            throw changedContext();
        }
        synchronized (review) {
            if (review.identity != null) {
                try (var writer = openReviewedWriter(session, review, control)) {
                    executeOn(session, writer, review, confirmation, control);
                }
            } else synchronized (session.connection()) {
                executeOn(session, session.connection(), review, confirmation, control);
            }
        }
    }

    private static Connection openReviewedWriter(JdbcSession session, Review review, Control control) throws SQLException {
        try {
            control.check();
            assertWritable(session);
            assertSameContext(session, review);
            return ManagedConnection.openSibling(session.connection(), false);
        } catch (SQLException rejected) {
            review.audit("BLOCKED");
            throw rejected;
        }
    }

    private static void executeOn(JdbcSession session, Connection connection, Review review, String confirmation,
                                  Control control) throws SQLException {
        try (var pin = ManagedConnection.pin(connection)) {
            long generation = ManagedConnection.generation(connection);
            Plan actual;
            try {
                if (review.used) throw new SQLException(tr("Esta revisión ya se usó. Vuelve a preparar la operación."));
                if (!review.target().equals(confirmation)) {
                    throw new SQLException(tr(review.plan.scope().kind() == SchemaItem.Kind.TABLE
                            ? "El nombre escrito debe coincidir con la tabla de la revisión."
                            : "El nombre escrito debe coincidir con la base o esquema de la revisión."));
                }
                assertWritable(session);
                assertSameContext(session, review);
                if (review.identity != null && !review.identity.equals(mysqlIdentity(connection, control))) {
                    throw changedContext();
                }
                actual = reviewPlan(connection, review.dialect, review.plan.scope(), review.plan.action(), control);
                assertWritable(session);
                if (review.identity != null && !review.identity.equals(mysqlIdentity(session.connection(), control))) {
                    throw changedContext();
                }
                assertSameContext(session, review);
                if (!actual.equals(review.plan)) {
                    throw new SQLException(tr("Cambió la lista de tablas. Vuelve a revisar la operación."));
                }
            } catch (SQLException rejected) {
                review.audit("BLOCKED");
                throw rejected;
            }
            review.used = true;
            review.audit("APPROVED");
            try {
                executeCommands(connection, actual, generation, control);
                review.audit("APPLIED");
            } catch (PartialMaintenanceException partial) {
                review.audit("PARTIAL");
                throw partial;
            } catch (SQLException failure) {
                review.audit(failure instanceof MaintenanceRecoveryException recovery ? recovery.outcome : "FAILED");
                throw failure;
            } finally {
                if (actual.action() == TableMaintenance.DROP) {
                    String database = actual.scope().kind() == SchemaItem.Kind.TABLE
                            ? actual.commands().get(0).database() : actual.scope().catalog();
                    MetadataCatalog.invalidate(session, database);
                }
            }
        }
    }

    private static void assertSameContext(JdbcSession session, Review review) throws SQLException {
        if (!review.context.equals(JdbcWriteContext.read(session, review.dialect))) throw changedContext();
    }

    private static void requireGeneration(Connection connection, long expected) throws SQLException {
        if (ManagedConnection.generation(connection) != expected) throw changedContext();
    }

    private static SQLException changedContext() {
        return new SQLException(tr("Cambió la sesión o su contexto. Vuelve a revisar la operación."));
    }

    static void executeCommands(Connection connection, Plan plan, long expectedGeneration) throws SQLException {
        executeCommands(connection, plan, expectedGeneration, new Control((percent, detail) -> {}));
    }

    private static void executeCommands(Connection connection, Plan plan, long expectedGeneration, Control control)
            throws SQLException {
        control.check();
        if (plan.commands().isEmpty()) return;
        if (!plan.transactional()) {
            executeStatements(connection, plan, expectedGeneration, control);
            return;
        }
        try {
            connection.setAutoCommit(false);
        } catch (SQLException stateError) {
            ManagedConnection.requireReconnect(connection);
            throw new MaintenanceRecoveryException("SESSION_RESET_FAILED",
                    tr("No se pudo iniciar la transacción de mantenimiento. Reconecta la sesión."), stateError);
        }
        SQLException failure = null;
        boolean finished = false;
        boolean committing = false;
        try {
            executeStatements(connection, plan, expectedGeneration, control);
            control.check();
            committing = true;
            connection.commit();
            finished = true;
            control.messages.accept(tr("Transacción confirmada") + " · " + plan.tables().size() + " " + tr("tablas"));
        } catch (SQLException error) {
            failure = error;
            try {
                connection.rollback();
                if (!committing) control.messages.accept(tr("Transacción revertida."));
            } catch (SQLException rollbackError) {
                error.addSuppressed(rollbackError);
                if (!committing) {
                    ManagedConnection.requireReconnect(connection);
                    throw new MaintenanceRecoveryException("INDETERMINATE",
                            tr("No se pudo revertir la operación. Verifica el estado de las tablas antes de reintentar."), error);
                }
            }
            if (committing) {
                ManagedConnection.requireReconnect(connection);
                throw new MaintenanceRecoveryException("INDETERMINATE",
                        tr("Se perdió la confirmación del mantenimiento. Reconecta y verifica las tablas antes de reintentar."), error);
            }
            finished = true;
            throw error;
        } finally {
            if (finished) {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException resetError) {
                    ManagedConnection.requireReconnect(connection);
                    if (failure == null) {
                        throw new MaintenanceRecoveryException("APPLIED_SESSION_RESET_FAILED",
                                tr("La operación se aplicó. Reconecta la sesión antes de continuar."), resetError);
                    }
                    failure.addSuppressed(resetError);
                    throw new MaintenanceRecoveryException("ROLLED_BACK_SESSION_RESET_FAILED",
                            tr("La operación se revirtió. Reconecta la sesión antes de continuar."), failure);
                }
            }
        }
    }

    private static void executeStatements(Connection connection, Plan plan, long expectedGeneration, Control control)
            throws SQLException {
        int complete = 0;
        try (var statement = connection.createStatement()) {
            requireGeneration(connection, expectedGeneration);
            setTimeout(statement, control.timeoutSeconds);
            for (var command : plan.commands()) {
                control.check();
                control.report(100 * complete / plan.commands().size(),
                        tr("Sentencias completadas: ") + complete + "/" + plan.commands().size());
                control.check();
                String target = plan.commands().size() == plan.tables().size()
                        ? plan.tables().get(complete) : String.join(", ", plan.tables());
                target = target.replace('\r', ' ').replace('\n', ' ');
                control.messages.accept(tr(plan.action() == TableMaintenance.DROP ? "Eliminando" : "Vaciando") + " · " + target);
                statement.executeUpdate(command.sql());
                complete++;
                control.messages.accept(tr(plan.transactional() ? "Sentencia ejecutada, pendiente de confirmar"
                        : plan.action() == TableMaintenance.DROP ? "Eliminada" : "Vaciada") + " · " + target);
            }
        } catch (SQLException error) {
            String state = Objects.toString(error.getSQLState(), "");
            boolean timedOut = error instanceof SQLTimeoutException || "HYT00".equals(state) || "HYT01".equals(state);
            boolean lost = !plan.transactional() && (state.startsWith("08") || timedOut);
            if (lost) ManagedConnection.requireReconnect(connection);
            if (lost) {
                throw new MaintenanceRecoveryException("INDETERMINATE",
                        tr(timedOut
                                ? "Se agotó el tiempo de la sentencia. No se confirmó su resultado. Verifica las tablas antes de reintentar."
                                : "No se confirmó la última sentencia. Verifica las tablas antes de reintentar.")
                                + " " + complete + "/" + plan.commands().size(), error);
            }
            if (!plan.transactional() && complete > 0) {
                throw new PartialMaintenanceException(tr("La operación se detuvo tras aplicar parte de los cambios.")
                        + " " + complete + "/" + plan.commands().size() + " · " + error.getMessage(), error);
            }
            throw error;
        }
    }

    private static final class MaintenanceRecoveryException extends SQLException {
        private final String outcome;

        private MaintenanceRecoveryException(String outcome, String message, SQLException cause) {
            super(message, cause.getSQLState(), cause.getErrorCode(), cause);
            this.outcome = outcome;
        }
    }

    private static final class PartialMaintenanceException extends SQLException {
        private PartialMaintenanceException(String message, SQLException cause) {
            super(message, cause.getSQLState(), cause.getErrorCode(), cause);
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

    private static boolean mysql(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    private record MysqlContext(String user, String role, boolean foreignKeys, boolean safeUpdates, String sqlMode) {}

    private static MysqlContext mysqlIdentity(Connection connection, Control control) throws SQLException {
        try {
            return mysqlIdentity(connection, control, "CURRENT_ROLE()");
        } catch (SQLException unsupportedRole) {
            if (unsupportedRole.getErrorCode() != 1305) throw unsupportedRole;
            return mysqlIdentity(connection, control, "NULL");
        }
    }

    private static MysqlContext mysqlIdentity(Connection connection, Control control, String roleExpression) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT CURRENT_USER(), " + roleExpression
                + ", @@SESSION.foreign_key_checks, @@SESSION.sql_safe_updates, @@SESSION.sql_mode")) {
            return tracked(statement, control, rows -> {
                if (!rows.next()) throw changedContext();
                return new MysqlContext(rows.getString(1), rows.getString(2), rows.getBoolean(3), rows.getBoolean(4), rows.getString(5));
            });
        }
    }

    private static void requireInScope(Map<TableName, SchemaItem> tables, TableName parent, TableName child) throws SQLException {
        if (!tables.containsKey(child)) {
            throw new SQLException(tr("Una tabla fuera del alcance tiene una clave foránea hacia la selección.")
                    + " " + child.name + " → " + parent.name);
        }
    }

    @FunctionalInterface
    private interface Read<T> { T read(ResultSet rows) throws SQLException; }

    private static <T> T tracked(java.sql.PreparedStatement statement, Control control, Read<T> consume) throws SQLException {
        control.check();
        setTimeout(statement, control.timeoutSeconds);
        try {
            control.reads.active(statement);
            try (var rows = statement.executeQuery()) { return consume.read(rows); }
        } catch (CancellationException cancelled) {
            throw new SQLException(tr("Operación cancelada."), "57014", cancelled);
        } catch (SQLException failure) {
            control.check();
            throw failure;
        } finally {
            control.reads.active(null);
        }
    }

    private static void setTimeout(Statement statement, int seconds) throws SQLException {
        try { statement.setQueryTimeout(seconds); }
        catch (SQLFeatureNotSupportedException | AbstractMethodError ignored) { }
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

