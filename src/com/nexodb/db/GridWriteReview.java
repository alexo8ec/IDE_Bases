package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** Authorizes one result target, then consumes a separate review for each batch. */
public final class GridWriteReview {
    public static final class StaleApproval extends SQLException {
        private StaleApproval() {
            super(tr("Cambió la sesión o la transacción de la cuadrícula. Vuelve a habilitar la edición para revisar los cambios."), "08007");
        }
    }

    private final JdbcSession session;
    private final QueryEditSupport.Target target;
    private final JdbcDatabaseContext.Namespace resultNamespace;
    private JdbcWriteContext context;
    private boolean enabled;

    private GridWriteReview(JdbcSession session, QueryEditSupport.Target target,
                            JdbcDatabaseContext.Namespace resultNamespace, JdbcWriteContext context) {
        this.session = session;
        this.target = target;
        this.resultNamespace = resultNamespace;
        this.context = context;
    }

    public static GridWriteReview prepare(JdbcSession session, QueryEditSupport.Target target,
                                          JdbcDatabaseContext.Namespace resultNamespace) throws SQLException {
        synchronized (session.connection()) {
            var review = new GridWriteReview(session, target, resultNamespace, JdbcWriteContext.read(session));
            review.checkProfile();
            review.checkResultNamespace();
            return review;
        }
    }

    public void enable() throws SQLException {
        synchronized (session.connection()) {
            checkProfile();
            checkContext(context);
            try (var pin = ManagedConnection.pin(session.connection())) {
                session.setReadOnly(false);
                enabled = true;
            }
        }
    }

    public boolean targets(QueryEditSupport.Target selected) { return target.equals(selected); }

    public boolean isCurrent() {
        synchronized (session.connection()) {
            try {
                requireEnabledContext(context);
                return true;
            } catch (SQLException unavailable) {
                return false;
            }
        }
    }

    public Batch batch(QueryEditSupport.Target selected, List<QueryEditSupport.RowChange> changes, boolean automatic)
            throws SQLException {
        synchronized (session.connection()) {
            if (!enabled || !targets(selected)) throw new StaleApproval();
            if (automatic && (changes.size() != 1 || changes.get(0).kind() != QueryEditSupport.ChangeKind.UPDATE)) {
                throw new IllegalArgumentException("El guardado automático aplica una sola fila modificada.");
            }
            return new Batch(List.copyOf(changes), context, automatic);
        }
    }

    public final class Batch {
        private final List<QueryEditSupport.RowChange> changes;
        private final JdbcWriteContext reviewed;
        private final boolean automatic;
        private final String fingerprint = UUID.randomUUID().toString();
        private boolean used;

        private Batch(List<QueryEditSupport.RowChange> changes, JdbcWriteContext reviewed, boolean automatic) {
            this.changes = changes;
            this.reviewed = reviewed;
            this.automatic = automatic;
        }

        public QueryEditSupport.BatchSaved execute() throws SQLException {
            var connection = session.connection();
            synchronized (connection) {
                try {
                    if (used) throw new StaleApproval();
                    requireEnabledContext(reviewed);
                } catch (SQLException blocked) {
                    audit("BLOCKED");
                    throw blocked;
                }
                used = true;
                try (var pin = ManagedConnection.pin(connection)) {
                    audit("APPROVED");
                    var saved = QueryEditSupport.saveChanges(connection, target, changes);
                    context = JdbcWriteContext.read(session);
                    audit(saved.pendingCommit() ? "PENDING_COMMIT" : "APPLIED");
                    return saved;
                } catch (QueryEditSupport.WriteFailure failure) {
                    ManagedConnection.requireReconnect(connection);
                    enabled = false;
                    audit(failure.outcome().name());
                    throw failure;
                } catch (SQLException failure) {
                    var state = failure.getSQLState();
                    if (state != null && state.startsWith("08")) enabled = false;
                    else context = JdbcWriteContext.read(session);
                    audit("FAILED");
                    throw failure;
                }
            }
        }

        private void audit(String outcome) {
            AuditLog.configured().record(automatic ? "GRID_AUTO_UPDATE" : "GRID_SAVE",
                    session.profile().name(), target.qualifiedTable(), outcome, fingerprint);
        }
    }

    private void checkProfile() throws SQLException {
        if (!session.isOpen() || session.profile().readOnly()) {
            throw new SQLException(tr("La conexión está cerrada o en modo de solo lectura."));
        }
    }

    private void requireEnabledContext(JdbcWriteContext approved) throws SQLException {
        checkProfile();
        if (!enabled || session.getReadOnly()) throw new StaleApproval();
        checkContext(approved);
        checkResultNamespace();
    }

    private void checkContext(JdbcWriteContext approved) throws SQLException {
        if (!approved.equals(JdbcWriteContext.read(session))) throw new StaleApproval();
    }

    private void checkResultNamespace() throws SQLException {
        var table = target.table();
        boolean qualified = JdbcDatabaseContext.supportsUse(target.type()) && table.catalog() != null
                && !table.catalog().isBlank() && (target.type() != DatabaseType.SQLSERVER
                || table.schema() != null && !table.schema().isBlank());
        if (!qualified && !resultNamespace.equals(JdbcDatabaseContext.Namespace.capture(session.connection()))) {
            throw new StaleApproval();
        }
    }
}

