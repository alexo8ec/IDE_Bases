package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** A reviewed SQL Server foreign-key replacement performed in one transaction. */
public final class SqlServerForeignKeyReview {
    private final JdbcSession session;
    private final String catalog;
    private final ForeignKeyDefinition previous;
    private final ForeignKeyDefinition replacement;
    private record Context(JdbcWriteContext jdbc, String login, int userId) {
        static Context read(JdbcSession session) throws SQLException {
            var jdbc = JdbcWriteContext.read(session);
            try (var statement = session.connection().createStatement();
                 var rows = statement.executeQuery("SELECT SUSER_SNAME(), USER_ID()")) {
                if (!rows.next()) throw new SQLException(tr("No se pudo identificar el usuario de la sesión."));
                return new Context(jdbc, rows.getString(1), rows.getInt(2));
            }
        }
    }

    private final Context scope;
    private final int objectId;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private SqlServerForeignKeyReview(JdbcSession session, String catalog, ForeignKeyDefinition previous,
                                      ForeignKeyDefinition replacement, Context scope, int objectId) {
        this.session = session;
        this.catalog = catalog;
        this.previous = previous;
        this.replacement = replacement;
        this.scope = scope;
        this.objectId = objectId;
    }

    public static SqlServerForeignKeyReview prepare(JdbcSession session, String catalog, ForeignKeyDefinition previous,
                                                   ForeignKeyDefinition replacement) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER || session.profile().readOnly()
                || catalog == null || catalog.isBlank()) {
            throw new SQLException(tr("La edición de la relación requiere una conexión de escritura de SQL Server."));
        }
        if (!Objects.equals(previous.database(), replacement.database()) || !previous.table().equals(replacement.table())) {
            throw new SQLException(tr("No se puede cambiar la tabla hija al modificar una relación."));
        }
        replacement.createSql(DatabaseType.SQLSERVER, "[");
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                SqlServerDiagramCatalog.requireIdle(connection);
                var scope = Context.read(session);
                return new SqlServerForeignKeyReview(session, catalog, previous, replacement, scope,
                        verifyDefinition(previous, connection, catalog));
            }
        }
    }

    public String changeSql() {
        return changeSql(previous, replacement);
    }

    public static String changeSql(ForeignKeyDefinition previous, ForeignKeyDefinition replacement) {
        return previous.dropSql(DatabaseType.SQLSERVER, "[") + replacement.createSql(DatabaseType.SQLSERVER, "[");
    }

    public static String script(ForeignKeyDefinition previous, ForeignKeyDefinition replacement, String catalog) {
        return script(previous, replacement, catalog, null);
    }

    private static String script(ForeignKeyDefinition previous, ForeignKeyDefinition replacement, String catalog,
                                 Integer reviewedId) {
        String temporary = "adisdb_fk_" + UUID.randomUUID().toString().replace("-", "");
        String original = VisualQuery.qualified(previous.database(), previous.name(), "[");
        var locked = new ForeignKeyDefinition(previous.database(), previous.table(), temporary,
                previous.parentDatabase(), previous.parentTable(), previous.columns(), previous.onDelete(), previous.onUpdate());
        String condition = definitionCondition(previous);
        String body = """
                IF ISNULL(DB_ID(%s), -1) <> DB_ID()
                    THROW 51002, N'This script belongs to a different database.', 1;
                IF @@TRANCOUNT <> 0 OR (@@OPTIONS & 2) <> 0
                    THROW 51000, N'End the transaction and turn off IMPLICIT_TRANSACTIONS.', 1;
                SET NOCOUNT ON;
                IF @@LOCK_TIMEOUT < 0 OR @@LOCK_TIMEOUT > 5000 SET LOCK_TIMEOUT 5000;
                BEGIN TRY
                    BEGIN TRANSACTION;
                    DECLARE @key_id int = OBJECT_ID(%s, N'F');
                    IF @key_id IS NULL%s
                        THROW 51001, N'The foreign key differs from the reviewed definition.', 1;
                    %s
                    EXEC sys.sp_rename @objname=%s, @newname=%s, @objtype=N'OBJECT';
                    %s
                %s%s    COMMIT TRANSACTION;
                END TRY
                BEGIN CATCH
                    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
                    THROW;
                END CATCH
                """.formatted(literal(catalog), literal(original),
                reviewedId == null ? "" : " OR @key_id <> " + reviewedId,
                condition, literal(original), literal(temporary), condition,
                locked.dropSql(DatabaseType.SQLSERVER, "[").indent(4),
                replacement.createSql(DatabaseType.SQLSERVER, "[").indent(4));
        // A single SQL Server batch keeps the lock and the TRY/CATCH together.
        return "EXEC sys.sp_executesql " + literal(body) + ";";
    }

    private static String definitionCondition(ForeignKeyDefinition expected) {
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
                        AND fk.is_disabled = 0 AND fk.is_not_trusted = 0 AND fk.is_not_for_replication = 0
                        AND NOT EXISTS (
                            SELECT 1 FROM sys.extended_properties ep WHERE ep.class = 1 AND ep.major_id = @key_id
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
                        pairs.size(), String.join(", ", pairs)).stripTrailing();
    }

    private static String literal(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    public void execute() throws Exception {
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                if (consumed || !scope.equals(Context.read(session))) {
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
        try {
            // SQL Server can report a DDL error after an intermediate JDBC result.
            session.executeAll(script(previous, replacement, catalog, objectId), 1);
        } catch (SQLException error) {
            String sqlState = Objects.toString(error.getSQLState(), "");
            if (sqlState.startsWith("08") || sqlState.startsWith("HYT") || "HY008".equals(sqlState)) {
                ManagedConnection.requireReconnect(session.connection());
                throw new SQLException(tr("No se pudo confirmar el estado de la relación. Reconecta y revisa la tabla."), "08007", error);
            }
            if (error.getErrorCode() == 51001) throw changed();
            if (error.getErrorCode() == 1222) {
                throw new SQLException(tr("Otra sesión está usando la tabla. La relación anterior se conservó."),
                        error.getSQLState(), error.getErrorCode(), error);
            }
            if (error.getErrorCode() == 229 || error.getErrorCode() == 297) {
                throw new SQLException(tr("El usuario no tiene permisos suficientes para reemplazar y validar esta relación."),
                        error.getSQLState(), error.getErrorCode(), error);
            }
            throw error;
        }
    }

    private void audit(String outcome) {
        var target = catalog + " / " + previous.database() + " / " + previous.table();
        AuditLog.configured().record("DIAGRAM_FOREIGN_KEY_REPLACE", session.profile().name(), target, outcome, auditId);
    }

    private static int verifyDefinition(ForeignKeyDefinition expected, Connection connection, String catalog) throws SQLException {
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
            int id;
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw changed();
                if (rows.getBoolean("is_disabled") || rows.getBoolean("is_not_trusted")
                        || rows.getBoolean("is_not_for_replication") || rows.getInt("properties") > 0) {
                    throw new SQLException(tr("La relación usa opciones avanzadas. Edítala con SQL para conservarlas."));
                }
                id = rows.getInt("object_id");
            }
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, catalog, expected.database(), List.of(expected.table())).contains(expected)) {
                throw changed();
            }
            return id;
        }
    }

    private static SQLException changed() {
        return new SQLException(tr("La relación cambió en el servidor. Actualiza el diagrama y revisa el cambio."));
    }
}
