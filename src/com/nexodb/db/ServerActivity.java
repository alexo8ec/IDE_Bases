package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;

import static com.nexodb.util.I18n.tr;

/** Live server activity and administrative actions bound to an observed session. */
public final class ServerActivity {
    public record Session(String id, String user, String database, String state, long seconds, String query,
                          String blockedBy, String object, String transaction, boolean ownSession,
                          String sessionKey, String queryKey) {
        public Session(String id, String user, String database, String state, long seconds, String query,
                       String blockedBy, String object, String transaction, boolean ownSession) {
            this(id, user, database, state, seconds, query, blockedBy, object, transaction, ownSession, "", "");
        }

        Session withWait(String blocker, String resource) {
            return new Session(id, user, database, state, seconds, query, blocker, resource, transaction, ownSession,
                    sessionKey, queryKey);
        }
    }

    public record Snapshot(List<Session> sessions, String notice, long elapsedMillis) {
        public Snapshot { sessions = List.copyOf(sessions); notice = Objects.toString(notice, ""); }
    }

    public static final class ControlScope {
        private final JdbcSession session;
        private final JdbcWriteContext context;
        private final Authority authority;

        private ControlScope(JdbcSession session, JdbcWriteContext context, Authority authority) {
            this.session = session;
            this.context = context;
            this.authority = authority;
        }

        public boolean canControl(Session observed, boolean terminate) {
            DatabaseType type = session.profile().type();
            if (!ServerActivity.canControl(type, observed, terminate)) return false;
            return type == DatabaseType.ORACLE ? !observed.id().startsWith(authority.id() + ",")
                    : !authority.id().equals(observed.id());
        }

        public ControlReview review(Session observed, boolean terminate) {
            return new ControlReview(this, observed, terminate);
        }
    }

    public static final class ControlReview {
        private final ControlScope scope;
        private final Session observed;
        private final boolean terminate;
        private final String auditId = UUID.randomUUID().toString();
        private boolean used;

        private ControlReview(ControlScope scope, Session observed, boolean terminate) {
            this.scope = scope;
            this.observed = Objects.requireNonNull(observed);
            this.terminate = terminate;
        }

        public void execute() throws SQLException {
            var session = scope.session;
            var connection = session.connection();
            var type = session.profile().type();
            boolean approved = false;
            synchronized (connection) {
                try (var pin = ManagedConnection.pin(connection)) {
                    if (used || !scope.context.equals(JdbcWriteContext.read(session, type))
                            || !scope.authority.equals(authority(connection, type))) throw outdated();
                    if (session.profile().readOnly() || session.getReadOnly()) {
                        throw new SQLException(tr("La conexión está cerrada o es de solo lectura."));
                    }
                    if (!connection.getAutoCommit() || ManagedConnection.hasActiveTransaction(connection)) {
                        throw new SQLException(tr("Finaliza la transacción antes de controlar otra sesión."));
                    }
                    if (!scope.canControl(observed, terminate)) throw outdated();
                    used = true;
                    verifyTarget(connection, type, observed, terminate);
                    audit("APPROVED");
                    approved = true;
                    executeControl(connection, type, observed, terminate);
                    audit("APPLIED");
                } catch (SQLException failure) {
                    String state = failure.getSQLState();
                    if (approved && state != null && state.startsWith("08")) {
                        ManagedConnection.requireReconnect(connection);
                        audit("INDETERMINATE");
                        throw new SQLException(tr("Se perdió la conexión. Reconecta y actualiza el monitor para comprobar el resultado."),
                                state, failure.getErrorCode(), failure);
                    }
                    audit(approved && !"02000".equals(state) ? "FAILED" : "BLOCKED");
                    throw failure;
                }
            }
        }

        private void audit(String outcome) {
            AuditLog.configured().record(terminate ? "SESSION_TERMINATE" : "QUERY_CANCEL",
                    scope.session.profile().name(), observed.database(), outcome, auditId + "/" + observed.id());
        }
    }

    private ServerActivity() {}

    public static boolean supported(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, SQLSERVER, ORACLE, H2 -> true;
            default -> false;
        };
    }

    public static ControlScope controlScope(JdbcSession session) throws SQLException {
        // Reading activity on the auxiliary connection can continue while the editor is busy.
        if (session.queryInProgress()) return null;
        synchronized (session.connection()) {
            try (var pin = ManagedConnection.pin(session.connection())) {
                var type = session.profile().type();
                return new ControlScope(session, JdbcWriteContext.read(session, type), authority(session.connection(), type));
            }
        }
    }

    private record Authority(String actor, String id) {}

    private static Authority authority(Connection connection, DatabaseType type) throws SQLException {
        String query = switch (type) {
            case MYSQL, MARIADB -> "SELECT CURRENT_USER(), CONNECTION_ID()";
            case POSTGRESQL -> "SELECT CURRENT_USER, pg_backend_pid()";
            case H2 -> "SELECT CURRENT_USER, SESSION_ID()";
            case ORACLE -> "SELECT SYS_CONTEXT('USERENV','CURRENT_USER'),SYS_CONTEXT('USERENV','SID') FROM dual";
            case SQLSERVER -> "SELECT CONCAT(SUSER_SNAME(),' / ',USER_NAME()),@@SPID";
            default -> throw new SQLException(tr("Este motor no admite control de sesiones desde AdisDB."));
        };
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(query)) {
            if (!rows.next()) throw outdated();
            return new Authority(rows.getString(1), rows.getString(2));
        }
    }

    public static boolean canControl(DatabaseType type, Session target, boolean terminate) {
        return supported(type) && target != null && !target.ownSession() && !target.sessionKey().isBlank()
                && (terminate || type != DatabaseType.SQLSERVER && !target.queryKey().isBlank());
    }

    public static Snapshot read(JdbcSession session, int limit) throws SQLException {
        DatabaseType type = session.profile().type();
        if (!supported(type)) return new Snapshot(List.of(), tr("El monitor no está disponible para este motor."), 0);
        long started = System.nanoTime();
        int maximum = Math.max(1, Math.min(5_000, limit));
        QueryResult result;
        if (type == DatabaseType.MYSQL || type == DatabaseType.SQLSERVER) {
            try {
                result = session.execute(ordered(activitySql(type, true)), maximum);
            } catch (SQLException unavailable) {
                String state = Objects.toString(unavailable.getSQLState(), "");
                if (!state.startsWith("42") && !state.startsWith("28")
                        && (type != DatabaseType.SQLSERVER || !Set.of(229, 297, 300).contains(unavailable.getErrorCode()))) {
                    throw unavailable;
                }
                result = session.execute(ordered(activitySql(type)), maximum);
            }
        } else {
            result = session.execute(ordered(activitySql(type)), maximum);
        }
        Map<String, Integer> columns = index(result.columns());
        List<Session> rows = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            String own = text(row, columns, "own_session");
            rows.add(new Session(text(row, columns, "session_id"), text(row, columns, "user_name"),
                    text(row, columns, "database_name"), text(row, columns, "state_name"),
                    number(text(row, columns, "elapsed_seconds")), text(row, columns, "query_text"),
                    text(row, columns, "blocked_by"), text(row, columns, "object_name"),
                    text(row, columns, "transaction_state"), "1".equals(own) || "true".equalsIgnoreCase(own),
                    text(row, columns, "session_key"), text(row, columns, "query_key")));
        }
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
            rows = ServerHealth.enrichMysqlWaits(session, rows);
        }
        return new Snapshot(rows, result.truncated()
                ? tr("Se alcanzó el límite configurado; aumenta el máximo para ver más sesiones.") : "",
                (System.nanoTime() - started) / 1_000_000L);
    }

    private static String ordered(String sql) { return sql + " ORDER BY elapsed_seconds DESC"; }

    private static void verifyTarget(Connection connection, DatabaseType type, Session target, boolean terminate)
            throws SQLException {
        boolean extended = type == DatabaseType.MYSQL && !terminate
                || type == DatabaseType.SQLSERVER && target.sessionKey().startsWith("connection:");
        String view = activitySql(type, extended);
        String sql = """
                SELECT user_name, database_name, session_key, query_key, own_session
                FROM (%s) activity WHERE session_id=?
                """.formatted(view);
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, target.id());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw outdated();
                if (rows.getBoolean("own_session")) {
                    throw new SQLException(tr("El monitor no puede cancelar ni cerrar su propia conexión."));
                }
                if (!target.user().equals(rows.getString("user_name"))
                        || !target.database().equals(Objects.toString(rows.getString("database_name"), ""))
                        || !target.sessionKey().equals(rows.getString("session_key"))
                        || !terminate && !target.queryKey().equals(rows.getString("query_key"))
                        || rows.next()) throw outdated();
            }
        }
    }

    private static void executeControl(Connection connection, DatabaseType type, Session target, boolean terminate)
            throws SQLException {
        if (type == DatabaseType.POSTGRESQL || type == DatabaseType.H2) {
            String function = type == DatabaseType.POSTGRESQL
                    ? terminate ? "pg_terminate_backend" : "pg_cancel_backend"
                    : terminate ? "ABORT_SESSION" : "CANCEL_SESSION";
            String sql = "SELECT " + function + "(CAST(session_id AS INTEGER)) FROM (" + activitySql(type)
                    + ") activity WHERE session_id=? AND session_key=? AND own_session=0"
                    + (terminate ? "" : " AND query_key=?");
            try (var statement = connection.prepareStatement(sql)) {
                statement.setString(1, target.id());
                statement.setString(2, target.sessionKey());
                if (!terminate) statement.setString(3, target.queryKey());
                try (var result = statement.executeQuery()) {
                    if (!result.next() || !result.getBoolean(1)) throw outdated();
                }
            }
            return;
        }
        try (var statement = connection.createStatement()) {
            statement.execute(controlSql(type, target, terminate));
        }
    }

    static String controlSql(DatabaseType type, Session target, boolean terminate) throws SQLException {
        String id = target.id();
        return switch (type) {
            case MYSQL -> "KILL " + (terminate ? "CONNECTION " : "QUERY ") + numeric(id);
            case MARIADB -> terminate ? "KILL CONNECTION " + numeric(id) : "KILL QUERY ID " + numeric(target.queryKey());
            case SQLSERVER -> {
                if (!terminate) throw new SQLException(tr("El monitor de SQL Server solo puede cerrar la sesión seleccionada."));
                yield "KILL " + numeric(id);
            }
            case ORACLE -> {
                if (!id.matches("[0-9]+,[0-9]+")) throw outdated();
                if (terminate) yield "ALTER SYSTEM KILL SESSION '" + id + "' IMMEDIATE";
                String sqlId = target.queryKey().split(":", 2)[0];
                if (!sqlId.matches("[a-z0-9]{13}")) throw outdated();
                yield "ALTER SYSTEM CANCEL SQL '" + id + "," + sqlId + "'";
            }
            default -> throw new SQLException(tr("Este motor no admite control de sesiones desde AdisDB."));
        };
    }

    static String activitySql(DatabaseType type) { return activitySql(type, false); }

    private static String activitySql(DatabaseType type, boolean extended) {
        return switch (type) {
            case MYSQL, MARIADB -> mysqlActivitySql(type, extended);
            case POSTGRESQL -> """
                    SELECT pid::text session_id, usename user_name, COALESCE(datname,'') database_name,
                        COALESCE(state,'') state_name,
                        GREATEST(0,EXTRACT(EPOCH FROM (clock_timestamp()-COALESCE(query_start,state_change))))::bigint elapsed_seconds,
                        COALESCE(query,'') query_text, COALESCE(array_to_string(pg_blocking_pids(pid),','),'') blocked_by,
                        COALESCE(wait_event,'') object_name,
                        CASE WHEN xact_start IS NULL THEN '' ELSE 'Transacción abierta' END transaction_state,
                        CASE WHEN pid=pg_backend_pid() THEN 1 ELSE 0 END own_session,
                        EXTRACT(EPOCH FROM backend_start)::text session_key,
                        CASE WHEN state='active' THEN EXTRACT(EPOCH FROM query_start)::text ELSE '' END query_key
                    FROM pg_stat_activity WHERE backend_type='client backend'
                    """;
            case SQLSERVER -> """
                    SELECT CAST(s.session_id AS varchar(20)) session_id, s.login_name user_name,
                        COALESCE(DB_NAME(COALESCE(r.database_id,s.database_id)),'') database_name,
                        COALESCE(r.status,s.status,'') state_name, COALESCE(DATEDIFF(second,r.start_time,SYSDATETIME()),0) elapsed_seconds,
                        COALESCE(t.text,'') query_text, COALESCE(CAST(NULLIF(r.blocking_session_id,0) AS varchar(20)),'') blocked_by,
                        COALESCE(r.wait_resource,'') object_name,
                        CASE WHEN s.open_transaction_count>0 THEN CONCAT(s.open_transaction_count,' transacción(es)') ELSE '' END transaction_state,
                        CASE WHEN s.session_id=@@SPID THEN 1 ELSE 0 END own_session,
                        %s session_key, '' query_key
                    FROM sys.dm_exec_sessions s LEFT JOIN sys.dm_exec_requests r ON r.session_id=s.session_id
                        %s
                        OUTER APPLY sys.dm_exec_sql_text(r.sql_handle) t WHERE s.is_user_process=1
                    """.formatted(extended
                            ? "COALESCE('connection:'+CONVERT(varchar(36),c.connection_id),CONVERT(varchar(33),s.login_time,126))"
                            : "CONVERT(varchar(33),s.login_time,126)",
                            extended ? "LEFT JOIN sys.dm_exec_connections c ON c.session_id=s.session_id AND c.parent_connection_id IS NULL" : "");
            case ORACLE -> """
                    SELECT TO_CHAR(s.sid)||','||TO_CHAR(s.serial#) session_id, s.username user_name,
                        COALESCE(s.service_name,'') database_name, s.status state_name, s.last_call_et elapsed_seconds,
                        COALESCE(q.sql_text,'') query_text, COALESCE(TO_CHAR(s.blocking_session),'') blocked_by,
                        COALESCE(s.event,'') object_name, CASE WHEN t.addr IS NULL THEN '' ELSE 'Transacción abierta' END transaction_state,
                        CASE WHEN s.sid=TO_NUMBER(SYS_CONTEXT('USERENV','SID')) THEN 1 ELSE 0 END own_session,
                        TO_CHAR(s.logon_time,'YYYYMMDDHH24MISS') session_key,
                        CASE WHEN s.status='ACTIVE' AND s.sql_id IS NOT NULL AND s.sql_exec_id IS NOT NULL AND s.sql_exec_start IS NOT NULL
                            THEN s.sql_id||':'||TO_CHAR(s.sql_exec_start,'YYYYMMDDHH24MISS')||':'||TO_CHAR(s.sql_exec_id)
                        END query_key
                    FROM v$session s LEFT JOIN v$sql q ON q.sql_id=s.sql_id AND q.child_number=s.sql_child_number
                        LEFT JOIN v$transaction t ON t.addr=s.taddr WHERE s.type='USER'
                    """;
            case H2 -> """
                    SELECT CAST(SESSION_ID AS varchar) session_id, USER_NAME user_name, '' database_name,
                        CASE WHEN EXECUTING_STATEMENT IS NULL THEN 'IDLE' ELSE 'RUNNING' END state_name,
                        CASE WHEN EXECUTING_STATEMENT_START IS NULL THEN 0 ELSE DATEDIFF('SECOND',EXECUTING_STATEMENT_START,CURRENT_TIMESTAMP) END elapsed_seconds,
                        COALESCE(EXECUTING_STATEMENT,'') query_text, '' blocked_by, '' object_name,
                        CASE WHEN CONTAINS_UNCOMMITTED THEN 'Transacción abierta' ELSE '' END transaction_state,
                        CASE WHEN SESSION_ID=SESSION_ID() THEN 1 ELSE 0 END own_session,
                        CAST(SESSION_START AS varchar) session_key, CAST(EXECUTING_STATEMENT_START AS varchar) query_key
                    FROM INFORMATION_SCHEMA.SESSIONS
                    """;
            default -> throw new IllegalArgumentException("Unsupported activity dialect: " + type);
        };
    }

    private static String mysqlActivitySql(DatabaseType type, boolean events) {
        String queryId = type == DatabaseType.MARIADB
                ? "CASE WHEN p.INFO IS NOT NULL THEN CAST(p.QUERY_ID AS CHAR) ELSE '' END"
                : events ? "CONCAT(t.THREAD_ID,':',e.EVENT_ID)" : "''";
        String source = events ? """
                information_schema.PROCESSLIST p LEFT JOIN performance_schema.threads t ON t.PROCESSLIST_ID=p.ID
                  LEFT JOIN performance_schema.events_statements_current e ON e.THREAD_ID=t.THREAD_ID AND e.END_EVENT_ID IS NULL
                """ : "information_schema.PROCESSLIST p";
        return """
                SELECT CAST(p.ID AS CHAR) session_id, p.USER user_name, COALESCE(p.DB,'') database_name,
                    p.COMMAND state_name, p.TIME elapsed_seconds, COALESCE(p.INFO,'') query_text,
                    '' blocked_by, '' object_name, '' transaction_state, IF(p.ID=CONNECTION_ID(),1,0) own_session,
                    p.HOST session_key, %s query_key FROM %s
                """.formatted(queryId, source);
    }

    private static SQLException outdated() {
        return new SQLException(tr("La sesión o la consulta cambió. Actualiza el monitor y vuelve a seleccionarla."), "02000");
    }

    private static String numeric(String id) throws SQLException {
        if (!id.matches("[0-9]+")) throw outdated();
        return id;
    }

    private static Map<String, Integer> index(List<String> names) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < names.size(); i++) columns.put(names.get(i).toLowerCase(Locale.ROOT), i);
        return columns;
    }

    private static String text(List<Object> row, Map<String, Integer> columns, String name) {
        Integer at = columns.get(name);
        return at == null || at >= row.size() ? "" : Objects.toString(row.get(at), "");
    }

    private static long number(String value) {
        try { return Long.parseLong(value.split("\\.")[0]); }
        catch (NumberFormatException error) { return 0; }
    }
}
