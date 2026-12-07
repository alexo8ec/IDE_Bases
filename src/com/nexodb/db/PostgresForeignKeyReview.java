package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** Binds creation or removal of a PostgreSQL foreign key to the reviewed objects. */
public final class PostgresForeignKeyReview {
    private record Column(long relation, int number, long type, int modifier, long collation) {}
    private record Targets(List<Column> child, List<Column> parent) {}
    private record Constraint(long id, String catalogState, String comment) {}

    private final JdbcSession session;
    private final ForeignKeyDefinition key;
    private final ForeignKeyDefinition.PostgresWriteContext context;
    private final Targets targets;
    private final Constraint constraint;
    private final String sql;
    private final String child;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private PostgresForeignKeyReview(JdbcSession session, ForeignKeyDefinition key, String quote, boolean create)
            throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL || session.profile().readOnly()) {
            throw new SQLException(tr("La conexión de esta revisión debe permitir escritura en PostgreSQL."));
        }
        this.session = session;
        this.key = key;
        var connection = session.connection();
        child = VisualQuery.qualified(key.database(), key.table(), quote);
        sql = create ? key.createSql(DatabaseType.POSTGRESQL, quote) : key.dropSql(DatabaseType.POSTGRESQL, quote);
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                context = ForeignKeyDefinition.PostgresWriteContext.read(session);
                if (context.jdbc().inTransaction()) {
                    throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
                }
                targets = create ? readTargets(connection, key) : null;
                constraint = create ? null : readConstraint(connection, key);
            }
        }
    }

    public static PostgresForeignKeyReview prepareCreation(JdbcSession session, ForeignKeyDefinition key, String quote)
            throws SQLException {
        return new PostgresForeignKeyReview(session, key, quote, true);
    }

    public static PostgresForeignKeyReview prepareRemoval(JdbcSession session, ForeignKeyDefinition key, String quote)
            throws SQLException {
        return new PostgresForeignKeyReview(session, key, quote, false);
    }

    public String sql() { return sql; }
    public String account() { return context.role(); }

    public void execute() throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            boolean approved = false;
            try (var pin = ManagedConnection.pin(connection)) {
                if (consumed) throw ForeignKeyDefinition.staleReview();
                consumed = true;
                if (!context.equals(ForeignKeyDefinition.PostgresWriteContext.read(session))) {
                    throw ForeignKeyDefinition.staleReview();
                }
                audit("APPROVED");
                approved = true;
                String lockMessage = tr(targets == null
                        ? "Otra sesión está usando la tabla. La relación anterior se conservó."
                        : "Otra sesión está usando la tabla. No se creó la relación.");
                ForeignKeyDefinition.applyPostgresChange(connection, lockMessage, statement -> {
                    if (targets == null) {
                        statement.execute("LOCK TABLE " + child + " IN ACCESS EXCLUSIVE MODE");
                        if (!constraint.equals(readConstraint(connection, key))) throw ForeignKeyDefinition.staleReview();
                        statement.execute(sql);
                    } else {
                        if (!targets.equals(readTargets(connection, key))) throw tablesChanged();
                        statement.execute(sql);
                        // ALTER TABLE now holds locks on both endpoints until commit.
                        if (!targets.equals(readTargets(connection, key))) throw tablesChanged();
                    }
                });
                audit("EXECUTED");
            } catch (SQLException error) {
                audit("08007".equals(error.getSQLState()) ? "CONTEXT_LOST" : approved ? "FAILED" : "BLOCKED");
                throw error;
            }
        }
    }

    private void audit(String outcome) {
        String scope = context.jdbc().namespace().catalog() + " / " + key.database() + " / " + key.table();
        AuditLog.configured().record(targets == null ? "DIAGRAM_FOREIGN_KEY_DROP" : "DIAGRAM_FOREIGN_KEY_CREATE",
                session.profile().name(), scope, outcome, auditId);
    }

    private static Targets readTargets(Connection connection, ForeignKeyDefinition key) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT t.oid, a.attnum, a.atttypid, a.atttypmod, a.attcollation
                FROM pg_catalog.pg_class t JOIN pg_catalog.pg_namespace ns ON ns.oid = t.relnamespace
                JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid
                WHERE ns.nspname = ? AND t.relname = ? AND a.attname = ?
                    AND a.attnum > 0 AND NOT a.attisdropped
                """)) {
            var child = new ArrayList<Column>();
            var parent = new ArrayList<Column>();
            for (var pair : key.columns()) {
                child.add(readColumn(query, key.database(), key.table(), pair.local()));
                parent.add(readColumn(query, key.parentDatabase(), key.parentTable(), pair.referenced()));
            }
            return new Targets(List.copyOf(child), List.copyOf(parent));
        }
    }

    private static Column readColumn(java.sql.PreparedStatement query, String schema, String table, String column)
            throws SQLException {
        query.setString(1, schema);
        query.setString(2, table);
        query.setString(3, column);
        try (var rows = query.executeQuery()) {
            if (!rows.next()) throw tablesChanged();
            return new Column(rows.getLong(1), rows.getInt(2), rows.getLong(3), rows.getInt(4), rows.getLong(5));
        }
    }

    private static Constraint readConstraint(Connection connection, ForeignKeyDefinition key) throws SQLException {
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, key.database(), key.table()).contains(key)) {
            throw ForeignKeyDefinition.staleReview();
        }
        try (var query = connection.prepareStatement("""
                SELECT fk.oid, pg_catalog.to_jsonb(fk)::text, pg_catalog.obj_description(fk.oid, 'pg_constraint')
                FROM pg_catalog.pg_constraint fk JOIN pg_catalog.pg_class t ON t.oid = fk.conrelid
                JOIN pg_catalog.pg_namespace ns ON ns.oid = t.relnamespace
                WHERE fk.contype = 'f' AND ns.nspname = ? AND t.relname = ? AND fk.conname = ?
                """)) {
            query.setString(1, key.database());
            query.setString(2, key.table());
            query.setString(3, key.name());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw ForeignKeyDefinition.staleReview();
                return new Constraint(rows.getLong(1), rows.getString(2), rows.getString(3));
            }
        }
    }

    private static SQLException tablesChanged() {
        return new SQLException(tr("Las tablas de la relación cambiaron o ya no son visibles. Actualiza el diagrama y vuelve a revisar."));
    }
}
