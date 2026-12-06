package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** Binds a stored-object write to the reviewed definition and one physical JDBC session. */
public final class StoredObjectWriteReview {
    private static final Set<SchemaItem.Kind> KINDS = Set.of(SchemaItem.Kind.VIEW, SchemaItem.Kind.PROCEDURE,
            SchemaItem.Kind.FUNCTION, SchemaItem.Kind.TRIGGER, SchemaItem.Kind.EVENT);

    private enum Operation { DROP, RENAME, SAVE }

    private final JdbcSession session;
    private final SchemaItem item;
    private final Operation operation;
    private final String sql;
    private final String target;
    private final StoredObjectService.Definition original;
    private final JdbcWriteContext context;
    private final boolean readOnly;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private StoredObjectWriteReview(JdbcSession session, SchemaItem item, Operation operation, String sql,
                                    StoredObjectService.Definition original) throws SQLException {
        this.session = session;
        this.item = item;
        this.operation = operation;
        this.sql = sql;
        this.original = original;
        this.context = JdbcWriteContext.read(session);
        this.readOnly = session.getReadOnly();
        this.target = item.schema() == null || item.schema().isBlank()
                ? StoredObjectService.namespace(item) + "." + item.name()
                : StoredObjectService.namespace(item) + "." + item.schema() + "." + item.name();
    }

    public static StoredObjectWriteReview drop(JdbcSession session, SchemaItem item) throws SQLException {
        return prepareCommand(session, item, Operation.DROP, StoredObjectService.dropSql(item));
    }

    public static StoredObjectWriteReview rename(JdbcSession session, SchemaItem item, String name) throws SQLException {
        return prepareCommand(session, item, Operation.RENAME, StoredObjectService.renameSql(item, name));
    }

    private static StoredObjectWriteReview prepareCommand(JdbcSession session, SchemaItem item, Operation operation,
                                                           String sql) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            validateTarget(session, item);
            try (var pin = ManagedConnection.pin(connection)) {
                return new StoredObjectWriteReview(session, item, operation, sql, StoredObjectService.read(session, item));
            }
        }
    }

    public static StoredObjectWriteReview save(JdbcSession session, SchemaItem item, String sql,
                                                StoredObjectService.Definition original) throws SQLException {
        synchronized (session.connection()) {
            validateTarget(session, item);
            if (!StoredObjectService.header(sql, item.kind()).name().equals(item.name())) {
                throw new SQLException(tr("Usa Renombrar para cambiar el nombre del objeto."));
            }
            return new StoredObjectWriteReview(session, item, Operation.SAVE, sql, original);
        }
    }

    public String target() { return target; }

    public String preview() { return sql; }

    public void execute(JdbcSession targetSession, String confirmation) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            try {
                if (targetSession != session || consumed || !context.equals(JdbcWriteContext.read(session))
                        || readOnly != session.getReadOnly()) throw stale();
                if (!target.equals(confirmation)) {
                    throw new SQLException(tr("El nombre escrito debe coincidir con el objeto de la revisión."));
                }
                validateTarget(session, item);
            } catch (SQLException error) {
                audit("BLOCKED");
                throw error;
            }
            try (var pin = ManagedConnection.pin(connection)) {
                if (original != null) {
                    try {
                        if (!original.hash().equals(StoredObjectService.read(session, item).hash())) {
                            throw new SQLException(tr("La definición del objeto cambió. Vuelve a revisar la operación."));
                        }
                    } catch (SQLException error) {
                        audit("BLOCKED");
                        throw error;
                    }
                }
                consumed = true;
                audit("APPROVED");
                try {
                    if (operation == Operation.SAVE) StoredObjectService.save(session, item, sql, original);
                    else StoredObjectService.apply(session, StoredObjectService.inCatalog(session.profile().type(), item, sql));
                    audit("APPLIED");
                } catch (SQLException error) {
                    if (error instanceof StoredObjectService.RecoveryFailure recovery) {
                        ManagedConnection.requireReconnect(connection);
                        audit(recovery.outcome());
                    } else if (error.getSQLState() != null && error.getSQLState().startsWith("08")) {
                        ManagedConnection.requireReconnect(connection);
                        audit("INDETERMINATE");
                        throw new SQLException(tr("No se pudo confirmar el cambio del objeto. Reconecta y revisa su definición."),
                                error.getSQLState(), error.getErrorCode(), error);
                    } else {
                        audit("FAILED");
                    }
                    throw error;
                }
            }
        }
    }

    private static void validateTarget(JdbcSession session, SchemaItem item) throws SQLException {
        if (!StoredObjectService.supported(session.profile().type()) || !KINDS.contains(item.kind())) {
            throw new SQLException(tr("Selecciona un objeto almacenado compatible."));
        }
        StoredObjectService.requireWritable(session);
        if (session.profile().type() == DatabaseType.SQLSERVER
                && (item.catalog() == null || item.catalog().isBlank() || item.schema() == null || item.schema().isBlank())) {
            throw new SQLException(tr("Selecciona el objeto con su base de datos y esquema."));
        }
    }

    private void audit(String outcome) {
        AuditLog.configured().record("STORED_OBJECT_" + operation.name(), session.profile().name(), target, outcome, auditId);
    }

    private static SQLException stale() {
        return new SQLException(tr("Cambió la sesión o el contexto del objeto. Vuelve a revisar la operación."), "08007");
    }
}
