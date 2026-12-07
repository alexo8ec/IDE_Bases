package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** A reviewed SQL Server foreign-key change performed in one transaction. */
public final class SqlServerForeignKeyReview {
    private final JdbcSession session;
    private final String catalog;
    private final ForeignKeyDefinition previous;
    private final ForeignKeyDefinition replacement;
    private record Principal(String login, int userId, String user, int databaseId) {
        static Principal read(Connection connection, String catalog) throws SQLException {
            String query = "SELECT SUSER_SNAME(), USER_ID(), USER_NAME(), DB_ID()";
            if (catalog != null) {
                query = "EXEC " + JdbcDatabaseContext.quote(catalog, DatabaseType.SQLSERVER)
                        + ".sys.sp_executesql " + literal(query);
            }
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery(query)) {
                if (!rows.next()) throw new SQLException(tr("No se pudo identificar el usuario de la sesión."));
                return new Principal(rows.getString(1), rows.getInt(2), rows.getString(3), rows.getInt(4));
            }
        }
    }

    private final JdbcWriteContext scope;
    private final Principal principal;
    private record Constraint(int id, boolean disabled, boolean untrusted, boolean replication, int properties) {
        boolean plain() { return !disabled && !untrusted && !replication && properties == 0; }
    }
    private record TableStamp(int id, String created, String modified, Map<String, Integer> columns) {}
    private record CreationTargets(TableStamp child, TableStamp parent) {}

    private final Constraint constraint;
    private final CreationTargets targets;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private SqlServerForeignKeyReview(JdbcSession session, String catalog, ForeignKeyDefinition previous,
                                      ForeignKeyDefinition replacement, JdbcWriteContext scope, Principal principal, Constraint constraint,
                                      CreationTargets targets) {
        this.session = session;
        this.catalog = catalog;
        this.previous = previous;
        this.replacement = replacement;
        this.scope = scope;
        this.principal = principal;
        this.constraint = constraint;
        this.targets = targets;
    }

    public static SqlServerForeignKeyReview prepare(JdbcSession session, String catalog, ForeignKeyDefinition previous,
                                                   ForeignKeyDefinition replacement) throws SQLException {
        Objects.requireNonNull(previous);
        Objects.requireNonNull(replacement);
        if (!Objects.equals(previous.database(), replacement.database()) || !previous.table().equals(replacement.table())) {
            throw new SQLException(tr("No se puede cambiar la tabla hija al modificar una relación."));
        }
        return prepareChange(session, catalog, previous, replacement);
    }

    public static SqlServerForeignKeyReview prepareCreation(JdbcSession session, String catalog,
                                                           ForeignKeyDefinition definition) throws SQLException {
        return prepareChange(session, catalog, null, Objects.requireNonNull(definition));
    }

    public static SqlServerForeignKeyReview prepareRemoval(JdbcSession session, String catalog,
                                                          ForeignKeyDefinition definition) throws SQLException {
        return prepareChange(session, catalog, Objects.requireNonNull(definition), null);
    }

    private static SqlServerForeignKeyReview prepareChange(JdbcSession session, String catalog, ForeignKeyDefinition previous,
                                                          ForeignKeyDefinition replacement) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER || session.profile().readOnly()
                || catalog == null || catalog.isBlank()) {
            throw new SQLException(tr("La edición de la relación requiere una conexión de escritura de SQL Server."));
        }
        if (replacement != null) replacement.createSql(DatabaseType.SQLSERVER, "[");
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                SqlServerDiagramCatalog.requireIdle(connection);
                if (session.getReadOnly()) throw new SQLException(tr("La conexión es de solo lectura."));
                var scope = JdbcWriteContext.read(session);
                var principal = Principal.read(connection, catalog);
                Constraint constraint = previous == null ? null : verifyDefinition(previous, connection, catalog);
                if (constraint != null && replacement != null && !constraint.plain()) {
                    throw new SQLException(tr("La relación usa opciones avanzadas. Edítala con SQL para conservarlas."));
                }
                CreationTargets targets = previous == null ? readTargets(connection, catalog, replacement) : null;
                return new SqlServerForeignKeyReview(session, catalog, previous, replacement, scope, principal, constraint, targets);
            }
        }
    }

    public String changeSql() {
        if (previous == null) return replacement.createSql(DatabaseType.SQLSERVER, "[");
        if (replacement == null) return previous.dropSql(DatabaseType.SQLSERVER, "[");
        return changeSql(previous, replacement);
    }

    public String account() { return principal.login() + " / " + principal.user(); }

    public static String changeSql(ForeignKeyDefinition previous, ForeignKeyDefinition replacement) {
        return previous.dropSql(DatabaseType.SQLSERVER, "[") + replacement.createSql(DatabaseType.SQLSERVER, "[");
    }

    public static String script(ForeignKeyDefinition previous, ForeignKeyDefinition replacement, String catalog) {
        return script(previous, replacement, catalog, null);
    }

    private static String script(ForeignKeyDefinition previous, ForeignKeyDefinition replacement, String catalog,
                                 Constraint reviewed) {
        String temporary = "adisdb_fk_" + UUID.randomUUID().toString().replace("-", "");
        String original = VisualQuery.qualified(previous.database(), previous.name(), "[");
        var locked = new ForeignKeyDefinition(previous.database(), previous.table(), temporary,
                previous.parentDatabase(), previous.parentTable(), previous.columns(), previous.onDelete(), previous.onUpdate());
        String condition = definitionCondition(previous, reviewed);
        String operation = """
                    DECLARE @key_id int = OBJECT_ID(%s, N'F');
                    IF @key_id IS NULL%s
                        THROW 51001, N'The foreign key differs from the reviewed definition.', 1;
                    %s
                    EXEC sys.sp_rename @objname=%s, @newname=%s, @objtype=N'OBJECT';
                    %s
                %s%s
                """.formatted(literal(original), reviewed == null ? "" : " OR @key_id <> " + reviewed.id(),
                condition, literal(original), literal(temporary), condition,
                locked.dropSql(DatabaseType.SQLSERVER, "[").indent(4),
                replacement == null ? "" : replacement.createSql(DatabaseType.SQLSERVER, "[").indent(4));
        return transactionScript(catalog, operation);
    }

    private static String transactionScript(String catalog, String operation) {
        String body = """
                IF ISNULL(DB_ID(%s), -1) <> DB_ID()
                    THROW 51002, N'This script belongs to a different database.', 1;
                IF @@TRANCOUNT <> 0 OR (@@OPTIONS & 2) <> 0
                    THROW 51000, N'End the transaction and turn off IMPLICIT_TRANSACTIONS.', 1;
                SET NOCOUNT ON;
                IF @@LOCK_TIMEOUT < 0 OR @@LOCK_TIMEOUT > 5000 SET LOCK_TIMEOUT 5000;
                BEGIN TRY
                    BEGIN TRANSACTION;
                %s    COMMIT TRANSACTION;
                END TRY
                BEGIN CATCH
                    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
                    THROW;
                END CATCH
                """.formatted(literal(catalog), operation);
        // A single SQL Server batch keeps the lock and the TRY/CATCH together.
        return "EXEC sys.sp_executesql " + literal(body) + ";";
    }

    private String creationScript() {
        String child = VisualQuery.qualified(replacement.database(), replacement.table(), "[");
        String parent = VisualQuery.qualified(replacement.parentDatabase(), replacement.parentTable(), "[");
        String key = VisualQuery.qualified(replacement.database(), replacement.name(), "[");
        // Validate again after ALTER TABLE has taken its locks. An identically named
        // replacement installed by another connection during the wait must roll back.
        String operation = """
                    IF NOT (%s AND %s)
                        THROW 51003, N'The tables differ from the reviewed objects.', 1;
                %s
                    DECLARE @key_id int = OBJECT_ID(%s, N'F');
                    IF NOT (%s AND %s)
                        THROW 51003, N'The tables differ from the reviewed objects.', 1;
                    %s
                """.formatted(tableMatches(child, targets.child(), true), tableMatches(parent, targets.parent(), true),
                replacement.createSql(DatabaseType.SQLSERVER, "[").indent(4), literal(key),
                tableMatches(child, targets.child(), false), tableMatches(parent, targets.parent(), false),
                definitionCondition(replacement, null));
        return transactionScript(catalog, operation);
    }

    private static String tableMatches(String name, TableStamp stamp, boolean checkModification) {
        var columns = new StringBuilder();
        stamp.columns().forEach((column, id) -> columns.append(" AND ISNULL(COLUMNPROPERTY(object_id, ")
                .append(literal(column)).append(", 'ColumnId'), 0) = ").append(id));
        return """
                EXISTS (SELECT 1 FROM sys.tables
                    WHERE object_id = OBJECT_ID(%s, N'U') AND object_id = %d
                    AND CONVERT(varchar(23), create_date, 121) = %s%s%s)
                """.formatted(literal(name), stamp.id(), literal(stamp.created()),
                checkModification ? " AND CONVERT(varchar(23), modify_date, 121) = " + literal(stamp.modified()) : "",
                columns).strip();
    }

    private static CreationTargets readTargets(Connection connection, String catalog, ForeignKeyDefinition key) throws SQLException {
        String system = JdbcDatabaseContext.quote(catalog, DatabaseType.SQLSERVER) + ".sys.";
        try (var query = connection.prepareStatement("""
                SELECT t.object_id, CONVERT(varchar(23), t.create_date, 121), CONVERT(varchar(23), t.modify_date, 121),
                       c.name, c.column_id
                FROM %1$stables t JOIN %1$sschemas s ON t.schema_id = s.schema_id
                JOIN %1$scolumns c ON c.object_id = t.object_id
                WHERE s.name = ? AND t.name = ? AND t.is_ms_shipped = 0
                """.formatted(system))) {
            return new CreationTargets(tableStamp(query, key.database(), key.table(),
                    key.columns().stream().map(ForeignKeyDefinition.ColumnPair::local).toList()),
                    tableStamp(query, key.parentDatabase(), key.parentTable(),
                            key.columns().stream().map(ForeignKeyDefinition.ColumnPair::referenced).toList()));
        }
    }

    private static TableStamp tableStamp(PreparedStatement query, String schema, String table,
                                         List<String> selectedColumns) throws SQLException {
        query.setString(1, schema);
        query.setString(2, table);
        try (var rows = query.executeQuery()) {
            if (!rows.next()) throw tablesChanged();
            int id = rows.getInt(1);
            String created = rows.getString(2), modified = rows.getString(3);
            var columns = new LinkedHashMap<String, Integer>();
            do {
                String column = rows.getString(4);
                if (selectedColumns.contains(column)) columns.put(column, rows.getInt(5));
            } while (rows.next());
            if (columns.size() != selectedColumns.size()) throw tablesChanged();
            return new TableStamp(id, created, modified, columns);
        }
    }

    private static String definitionCondition(ForeignKeyDefinition expected, Constraint reviewed) {
        var pairs = new ArrayList<String>();
        for (int index = 0; index < expected.columns().size(); index++) {
            var pair = expected.columns().get(index);
            pairs.add("(" + (index + 1) + ", " + literal(pair.local()) + ", " + literal(pair.referenced()) + ")");
        }
        return """
                IF NOT EXISTS (
                    SELECT 1 FROM sys.foreign_keys fk
                    WHERE fk.object_id = @key_id
                        AND fk.parent_object_id = OBJECT_ID(%s, N'U')
                        AND fk.referenced_object_id = OBJECT_ID(%s, N'U')
                        AND fk.delete_referential_action_desc = %s
                        AND fk.update_referential_action_desc = %s
                        AND fk.is_disabled = %d AND fk.is_not_trusted = %d AND fk.is_not_for_replication = %d
                        AND %d = (
                            SELECT COUNT(*) FROM sys.extended_properties ep WHERE ep.class = 1 AND ep.major_id = @key_id
                        )
                        AND %d = (
                            SELECT COUNT(*) FROM sys.foreign_key_columns c WHERE c.constraint_object_id = @key_id
                        )
                        AND NOT EXISTS (
                            SELECT 1 FROM (VALUES %s) pairs(ordinal, child_column, parent_column)
                            WHERE NOT EXISTS (
                                SELECT 1 FROM sys.foreign_key_columns c
                                WHERE c.constraint_object_id = @key_id AND c.constraint_column_id = pairs.ordinal
                                    AND c.parent_column_id = COLUMNPROPERTY(fk.parent_object_id, pairs.child_column, 'ColumnId')
                                    AND c.referenced_column_id = COLUMNPROPERTY(fk.referenced_object_id, pairs.parent_column, 'ColumnId')
                            )
                        )
                )
                    THROW 51001, N'The foreign key differs from the reviewed definition.', 1;
                """.formatted(literal(VisualQuery.qualified(expected.database(), expected.table(), "[")),
                        literal(VisualQuery.qualified(expected.parentDatabase(), expected.parentTable(), "[")),
                        literal(expected.onDelete().replace(' ', '_')), literal(expected.onUpdate().replace(' ', '_')),
                        reviewed != null && reviewed.disabled() ? 1 : 0,
                        reviewed != null && reviewed.untrusted() ? 1 : 0,
                        reviewed != null && reviewed.replication() ? 1 : 0,
                        reviewed == null ? 0 : reviewed.properties(), pairs.size(), String.join(", ", pairs)).stripTrailing();
    }

    private static String literal(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    public void execute() throws Exception {
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                if (consumed || session.getReadOnly() || !scope.equals(JdbcWriteContext.read(session))
                        || !principal.equals(Principal.read(connection, catalog))) {
                    throw new SQLException(tr("Cambió la sesión o el contexto del objeto. Vuelve a revisar la operación."));
                }
                consumed = true;
                audit("APPROVED");
                SqlServerDiagramCatalog.inCatalog(session, catalog, this::executeBatch);
                audit("EXECUTED");
            } catch (SQLException error) {
                audit("08007".equals(error.getSQLState()) ? "CONTEXT_LOST"
                        : consumed ? "FAILED" : "BLOCKED");
                throw error;
            }
        }
    }

    private void executeBatch() throws SQLException {
        if (!principal.equals(Principal.read(session.connection(), null))) {
            throw new SQLException(tr("Cambió la sesión o el contexto del objeto. Vuelve a revisar la operación."));
        }
        try {
            // SQL Server can report a DDL error after an intermediate JDBC result.
            session.executeAll(previous == null ? creationScript() : script(previous, replacement, catalog, constraint), 1);
        } catch (SQLException error) {
            String sqlState = Objects.toString(error.getSQLState(), "");
            if (sqlState.startsWith("08") || sqlState.startsWith("HYT") || "HY008".equals(sqlState)) {
                ManagedConnection.requireReconnect(session.connection());
                throw new SQLException(tr("No se pudo confirmar el estado de la relación. Reconecta y revisa la tabla."), "08007", error);
            }
            if (error.getErrorCode() == 51001) throw changed();
            if (error.getErrorCode() == 51003) throw tablesChanged();
            if (error.getErrorCode() == 1222) {
                throw new SQLException(tr(previous == null ? "Otra sesión está usando la tabla. No se creó la relación."
                                : "Otra sesión está usando la tabla. La relación anterior se conservó."),
                        error.getSQLState(), error.getErrorCode(), error);
            }
            if (error.getErrorCode() == 229 || error.getErrorCode() == 297) {
                throw new SQLException(tr("El usuario no tiene permisos suficientes para aplicar este cambio en la relación."),
                        error.getSQLState(), error.getErrorCode(), error);
            }
            throw error;
        }
    }

    private void audit(String outcome) {
        var key = previous == null ? replacement : previous;
        var target = catalog + " / " + key.database() + " / " + key.table();
        String action = previous == null ? "DIAGRAM_FOREIGN_KEY_CREATE"
                : replacement == null ? "DIAGRAM_FOREIGN_KEY_DROP" : "DIAGRAM_FOREIGN_KEY_REPLACE";
        AuditLog.configured().record(action, session.profile().name(), target, outcome, auditId);
    }

    private static Constraint verifyDefinition(ForeignKeyDefinition expected, Connection connection, String catalog) throws SQLException {
        String system = JdbcDatabaseContext.quote(catalog, DatabaseType.SQLSERVER) + ".sys.";
        try (var query = connection.prepareStatement("""
                SELECT fk.object_id, fk.is_disabled, fk.is_not_trusted, fk.is_not_for_replication,
                       (SELECT COUNT(*) FROM %1$sextended_properties ep
                        WHERE ep.class = 1 AND ep.major_id = fk.object_id) AS properties
                FROM %1$sforeign_keys fk
                JOIN %1$stables child ON child.object_id = fk.parent_object_id
                JOIN %1$sschemas child_schema ON child_schema.schema_id = child.schema_id
                WHERE child_schema.name = ? AND child.name = ? AND fk.name = ?
                """.formatted(system))) {
            query.setString(1, expected.database());
            query.setString(2, expected.table());
            query.setString(3, expected.name());
            Constraint state;
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw changed();
                state = new Constraint(rows.getInt("object_id"), rows.getBoolean("is_disabled"),
                        rows.getBoolean("is_not_trusted"), rows.getBoolean("is_not_for_replication"), rows.getInt("properties"));
            }
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, catalog, expected.database(), List.of(expected.table())).contains(expected)) {
                throw changed();
            }
            return state;
        }
    }

    private static SQLException changed() {
        return new SQLException(tr("La relación cambió en el servidor. Actualiza el diagrama y revisa el cambio."));
    }

    private static SQLException tablesChanged() {
        return new SQLException(tr("Las tablas de la relación cambiaron o ya no son visibles. Actualiza el diagrama y vuelve a revisar."));
    }
}
