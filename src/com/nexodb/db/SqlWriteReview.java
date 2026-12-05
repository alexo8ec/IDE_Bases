package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;

import static com.nexodb.util.I18n.tr;

/** The editor's approval is bound to one batch and one physical session. */
public final class SqlWriteReview {
    @FunctionalInterface
    public interface Execution<T> { Result<T> run() throws SQLException; }

    public record Result<T>(T value, int completed, boolean failed, boolean cancelled) {}

    private final JdbcSession owner;
    private final DatabaseType dialect;
    private final JdbcWriteContext initial;
    private final List<String> statements;
    private final String target;
    private final String auditId = UUID.randomUUID().toString();
    private boolean used;
    private boolean running;
    private int previousIndex = -1;

    private SqlWriteReview(JdbcSession owner, DatabaseType dialect, JdbcWriteContext initial,
                           String selectedCatalog, List<String> statements) {
        this.owner = owner;
        this.dialect = dialect;
        this.initial = initial;
        this.statements = List.copyOf(statements);
        String catalog = selectedCatalog.isBlank() ? initial.namespace().catalog() : selectedCatalog;
        String schema = initial.namespace().schema();
        target = !catalog.isBlank() && !schema.isBlank() && !catalog.equals(schema) ? catalog + " / " + schema
                : !catalog.isBlank() ? catalog : !schema.isBlank() ? schema : owner.profile().database();
    }

    public static SqlWriteReview prepare(JdbcSession session, DatabaseType dialect, String selectedCatalog,
                                         List<String> statements) throws SQLException {
        synchronized (session.connection()) {
            requireWritableProfile(session);
            return new SqlWriteReview(session, dialect, JdbcWriteContext.read(session, dialect), selectedCatalog, statements);
        }
    }

    public String target() { return target; }
    public String preview() { return String.join(";\n\n", statements); }

    public <T> T execute(JdbcSession session, Execution<T> work) throws SQLException {
        if (session != owner) throw changed();
        synchronized (session.connection()) {
            try {
                requireWritableProfile(session);
                if (used || !initial.equals(JdbcWriteContext.read(session, dialect))) throw changed();
            } catch (SQLException error) {
                audit("BLOCKED");
                throw error;
            }
            used = true;
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            running = true;
            try (var pin = ManagedConnection.pin(session.connection())) {
                audit("APPROVED");
                Result<T> result = work.run();
                audit(result.cancelled() ? "CANCELLED" : !result.failed() ? "EXECUTED"
                        : result.completed() > 0 ? "PARTIAL" : "FAILED");
                return result.value();
            } catch (CancellationException error) {
                audit("CANCELLED");
                throw error;
            } catch (SQLException error) {
                if ("08007".equals(error.getSQLState())) audit("CONTEXT_LOST");
                else audit("FAILED");
                throw error;
            } catch (RuntimeException error) {
                audit("FAILED");
                throw error;
            } finally {
                running = false;
            }
        }
    }

    void beforeStatement(JdbcSession session, int index, String sql) throws SQLException {
        if (session != owner || !running || index <= previousIndex || index >= statements.size()
                || !statements.get(index).equals(sql) || session.getReadOnly()
                || ManagedConnection.generation(session.connection()) != initial.generation()) throw changed();
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        previousIndex = index;
    }

    private void audit(String status) {
        AuditLog.configured().record("EDITOR_SQL_WRITE", owner.profile().name(), target, status, auditId);
    }

    private static void requireWritableProfile(JdbcSession session) throws SQLException {
        if (!session.isOpen() || session.profile().readOnly()) {
            throw new SQLException(tr("La conexión está cerrada o es de solo lectura."));
        }
    }

    private static SQLException changed() {
        return new SQLException(tr("Cambió la sesión, la transacción o el destino. Vuelve a revisar el script SQL."), "08007");
    }
}
