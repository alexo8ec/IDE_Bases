package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import static com.nexodb.util.I18n.tr;

/** Binds the reviewed CREATE DATABASE to its physical session and effective identity. */
public final class DatabaseCreationReview {
    private record Server(String account, String endpoint, String sessionId, String role,
                          int nameLimit, boolean lowerCaseName) {}

    private final JdbcSession session;
    private final JdbcWriteContext context;
    private final Server server;
    private final String database;
    private final String sql;
    private final String auditId = UUID.randomUUID().toString();
    private boolean consumed;

    private DatabaseCreationReview(JdbcSession session, JdbcWriteContext context, Server server, String requested) {
        this.session = session;
        this.context = context;
        this.server = server;
        database = server.lowerCaseName() ? requested.toLowerCase(Locale.ROOT) : requested;
        sql = "CREATE DATABASE " + JdbcDatabaseContext.quote(database, session.profile().type());
    }

    public String target() { return database; }
    public String sql() { return sql; }
    public String account() { return server.account() + (server.role().isBlank() ? "" : " · " + server.role()); }
    public String endpoint() { return server.endpoint(); }

    public static DatabaseCreationReview prepare(JdbcSession session, String requested) throws SQLException {
        if (requested == null || !requested.matches("[A-Za-z0-9_$.-]{1,128}")) {
            throw new SQLException(tr("Usa entre 1 y 128 caracteres: letras, números, punto, guion, guion bajo o signo de dólar."));
        }
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                requireWritable(session);
                var server = inspect(session);
                if (requested.length() > server.nameLimit()) {
                    throw new SQLException(tr("Para crear la base, este servidor admite un nombre de hasta %s caracteres.", server.nameLimit()));
                }
                return new DatabaseCreationReview(session, JdbcWriteContext.read(session), server, requested);
            }
        }
    }

    public void execute(String confirmation) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            boolean dispatched = false;
            boolean applied = false;
            try (var pin = ManagedConnection.pin(connection)) {
                if (consumed || !database.equals(confirmation)) throw reviewRequired();
                consumed = true;
                requireWritable(session);
                if (!context.equals(JdbcWriteContext.read(session)) || !server.equals(inspect(session))) throw reviewRequired();
                try (var statement = connection.createStatement()) {
                    audit("APPROVED");
                    dispatched = true;
                    statement.execute(sql);
                    applied = true;
                    audit("APPLIED");
                }
            } catch (SQLException error) {
                if (applied) {
                    throw new SQLException(tr("El servidor confirmó la creación de la base, pero falló el cierre de la sentencia. Actualiza los objetos."), error);
                }
                String state = Objects.toString(error.getSQLState(), "");
                boolean uncertain = dispatched && (state.startsWith("08") || state.startsWith("HYT")
                        || state.equals("57P01") || state.equals("57P02")
                        || error instanceof SQLTimeoutException || error instanceof SQLRecoverableException);
                audit(uncertain ? "INDETERMINATE" : dispatched ? "FAILED" : "BLOCKED");
                if (!uncertain) throw error;
                ManagedConnection.requireReconnect(connection);
                throw new SQLException(tr("La creación pudo haberse aplicado. Reconecta y comprueba si la base existe antes de volver a intentarlo."), "08007", error);
            }
        }
    }

    private static void requireWritable(JdbcSession session) throws SQLException {
        StoredObjectService.requireWritable(session);
        if (session.getReadOnly()) throw new SQLException(tr("La conexión está cerrada o es de solo lectura."));
    }

    private static Server inspect(JdbcSession session) throws SQLException {
        DatabaseType type = session.profile().type();
        var connection = session.connection();
        String query = switch (type) {
            case MYSQL, MARIADB -> {
                String role = type == DatabaseType.MARIADB || connection.getMetaData().getDatabaseMajorVersion() >= 8
                        ? "CURRENT_ROLE()" : "''";
                yield "SELECT CURRENT_USER(), CONCAT(@@hostname, ':', @@port), CONNECTION_ID(), " + role
                        + ", 64, @@lower_case_table_names = 1, @@autocommit";
            }
            case POSTGRESQL -> "SELECT current_user, coalesce(host(inet_server_addr()) || ':' || inet_server_port(), ''), "
                    + "pg_backend_pid(), '', current_setting('max_identifier_length')::int, false, true";
            case SQLSERVER -> "SELECT SUSER_SNAME(), CAST(SERVERPROPERTY('ServerName') AS nvarchar(128)), "
                    + "@@SPID, USER_NAME(), 123, 0, CASE WHEN @@TRANCOUNT = 0 AND (@@OPTIONS & 2) = 0 THEN 1 ELSE 0 END";
            case SNOWFLAKE -> "SELECT CURRENT_USER(), CONCAT(CURRENT_ACCOUNT(), ' / ', CURRENT_REGION()), "
                    + "CURRENT_SESSION(), CONCAT(COALESCE(CURRENT_ROLE(), ''), ' ', COALESCE(CURRENT_SECONDARY_ROLES(), '')), "
                    + "128, FALSE, CURRENT_TRANSACTION() IS NULL";
            default -> throw new SQLException(tr("El motor no admite creación de bases desde este diálogo."));
        };
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(8);
            try (var rows = statement.executeQuery(query)) {
                if (!rows.next() || rows.getString(1) == null || rows.getString(3) == null) {
                    throw new SQLException(tr("No se pudo identificar el servidor y la sesión de trabajo."));
                }
                if (!rows.getBoolean(7)) {
                    throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar objetos."));
                }
                String endpoint = Objects.toString(rows.getString(2), "");
                if (endpoint.isBlank()) endpoint = session.endpointProfile().host();
                return new Server(rows.getString(1), endpoint, rows.getString(3), Objects.toString(rows.getString(4), ""),
                        rows.getInt(5), rows.getBoolean(6));
            }
        }
    }

    private static SQLException reviewRequired() {
        return new SQLException(tr("Cambió la sesión o el contexto, o la revisión ya se usó. Vuelve a revisar la creación de la base."));
    }

    private void audit(String outcome) {
        AuditLog.configured().record("DATABASE_CREATE", session.profile().name(), database, outcome, auditId);
    }
}
