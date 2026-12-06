package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** Keeps account changes on the connection and database shown for review. */
public final class UserAdministrationWriteReview {
    public static final class Scope {
        private final JdbcSession session;
        private final DatabaseType dialect;
        private final JdbcWriteContext context;

        private Scope(JdbcSession session, DatabaseType dialect, JdbcWriteContext context) {
            this.session = session;
            this.dialect = dialect;
            this.context = context;
        }

        public String database() {
            String catalog = context.namespace().catalog();
            String schema = context.namespace().schema();
            if (catalog.isBlank()) return schema;
            return schema.isBlank() ? catalog : catalog + " / " + schema;
        }

        public UserAdministrationWriteReview review(String target, boolean sensitive, StatementPlan plan) {
            return new UserAdministrationWriteReview(this, target, sensitive, plan);
        }
    }

    @FunctionalInterface
    public interface StatementPlan {
        List<String> prepare() throws SQLException;
    }

    private final Scope scope;
    private final String target;
    private final boolean sensitive;
    private final StatementPlan plan;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private UserAdministrationWriteReview(Scope scope, String target, boolean sensitive, StatementPlan plan) {
        this.scope = scope;
        this.target = target;
        this.sensitive = sensitive;
        this.plan = plan;
    }

    public static Scope capture(JdbcSession session, UserAdministration admin) throws SQLException {
        synchronized (session.connection()) {
            return new Scope(session, admin.type(), JdbcWriteContext.read(session, admin.type()));
        }
    }

    public void execute(String confirmedTarget) throws SQLException {
        var session = scope.session;
        var connection = session.connection();
        synchronized (connection) {
            int applied = 0;
            boolean accepted = false;
            boolean executing = false;
            try (var pin = ManagedConnection.pin(connection)) {
                if (consumed || !target.equals(confirmedTarget)
                        || !scope.context.equals(JdbcWriteContext.read(session, scope.dialect))) {
                    throw new SQLException(tr("Cambió la conexión o el contexto de administración. Actualiza los usuarios y vuelve a revisar el cambio."));
                }
                if (session.profile().readOnly() || session.getReadOnly()) {
                    throw new SQLException(tr("La conexión está cerrada o es de solo lectura."));
                }
                if (scope.context.inTransaction() || !scope.context.autoCommit()) {
                    throw new SQLException(tr("Finaliza la transacción con Commit o Rollback y activa Auto-commit antes de administrar usuarios."));
                }
                consumed = true;
                accepted = true;
                List<String> statements = List.copyOf(plan.prepare());
                audit("APPROVED");
                for (String sql : statements) {
                    try (var statement = connection.createStatement()) {
                        executing = true;
                        statement.execute(sql);
                        applied++;
                        executing = false;
                    }
                }
                audit("APPLIED");
            } catch (SQLException error) {
                String sqlState = error.getSQLState();
                boolean uncertain = executing && sqlState != null && sqlState.startsWith("08");
                if (uncertain) ManagedConnection.requireReconnect(connection);
                audit(uncertain ? "INDETERMINATE" : applied > 0 ? "PARTIAL" : executing ? "FAILED" : "BLOCKED");
                if (uncertain || applied > 0 || (sensitive && accepted)) {
                    String message = uncertain ? tr("Se perdió la conexión durante el cambio de cuenta. Reconecta y revisa los permisos antes de reintentar.")
                            : tr("El servidor rechazó el cambio. Comprueba permisos, nombre de cuenta y política de contraseñas.");
                    if (applied > 0) message += "\n" + tr("Sentencias aplicadas: ") + applied;
                    throw new SQLException(message, sqlState, error.getErrorCode());
                }
                throw error;
            } catch (RuntimeException error) {
                audit(applied > 0 ? "PARTIAL" : "FAILED");
                if (!sensitive) throw error;
                throw new SQLException(tr("El servidor rechazó el cambio. Comprueba permisos, nombre de cuenta y política de contraseñas."));
            }
        }
    }

    private void audit(String outcome) {
        AuditLog.configured().record("USER_ADMIN", scope.session.profile().name(), target, outcome, auditId);
    }
}
