package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Session facts used when a human review and the write run at different times. */
record JdbcWriteContext(JdbcDatabaseContext.Namespace namespace, long generation, long transactionVersion,
                        boolean autoCommit, boolean inTransaction) {
    private static final Pattern H2_REMOTE = Pattern.compile("(?i)^jdbc:h2:(tcp|ssl):(?://)?([^/;]+)(?=/)");

    static JdbcWriteContext read(JdbcSession session) throws SQLException {
        return capture(session, JdbcDatabaseContext.Namespace.capture(session.connection()));
    }

    static JdbcWriteContext read(JdbcSession session, DatabaseType dialect) throws SQLException {
        if (dialect != DatabaseType.ORACLE) return read(session);
        var connection = session.connection();
        return capture(session, new JdbcDatabaseContext.Namespace(
                JdbcDatabaseContext.Namespace.capture(connection).catalog(), JdbcDatabaseContext.oracleSchema(connection)));
    }

    private static JdbcWriteContext capture(JdbcSession session, JdbcDatabaseContext.Namespace namespace) throws SQLException {
        var connection = session.connection();
        return new JdbcWriteContext(namespace, ManagedConnection.generation(connection),
                ManagedConnection.transactionVersion(connection), connection.getAutoCommit(),
                ManagedConnection.hasActiveTransaction(connection));
    }

    /** Stable across reconnects, with no JDBC URL, secret or session identifier in the approval. */
    static String approvalIdentity(JdbcSession session) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            var dialect = session.profile().type();
            String identity = switch (dialect) {
                case POSTGRESQL -> """
                        SELECT current_database(), current_user, session_user, pg_catalog.current_setting('search_path'),
                               pg_catalog.current_setting('row_security'), pg_catalog.inet_server_addr(),
                               pg_catalog.inet_server_port(), oid
                        FROM pg_catalog.pg_database WHERE datname = current_database()
                        """;
                case SQLSERVER -> """
                        SELECT DB_NAME(), DB_ID(), USER_NAME(), SUSER_SNAME(), ORIGINAL_LOGIN(), SCHEMA_NAME(),
                               CONVERT(nvarchar(128), SERVERPROPERTY('ServerName'))
                        """;
                case MYSQL, MARIADB -> "SELECT CURRENT_USER(), USER(), DATABASE(), @@hostname, @@port, @@server_id";
                case ORACLE -> """
                        SELECT SYS_CONTEXT('USERENV', 'SESSION_USER'), SYS_CONTEXT('USERENV', 'CURRENT_USER'),
                               SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'), SYS_CONTEXT('USERENV', 'DB_UNIQUE_NAME'),
                               SYS_CONTEXT('USERENV', 'CON_NAME'), SYS_CONTEXT('USERENV', 'SERVICE_NAME')
                        FROM DUAL
                        """;
                case H2 -> "SELECT CURRENT_CATALOG, CURRENT_SCHEMA, CURRENT_USER, DATABASE_PATH()";
                case SQLITE -> "SELECT file FROM pragma_database_list WHERE name = 'main'";
                default -> throw new SQLException("No se pudo verificar el contexto de la migración.");
            };
            var facts = rows(connection, identity);
            if (facts.size() != 1 || facts.get(0).get(0) == null)
                throw new SQLException("No se pudo verificar la cuenta o la base de la migración.");
            if (dialect == DatabaseType.SQLITE)
                facts.set(0, SQLiteSupport.fileIdentity(facts.get(0).get(0)));
            if (dialect == DatabaseType.H2) {
                // Database paths are local to each H2 server and can match on different hosts.
                var server = H2_REMOTE.matcher(session.endpointProfile().jdbcUrl());
                if (server.find()) {
                    String authority = server.group(2);
                    facts.get(0).add(server.group(1) + "://" + authority.substring(authority.lastIndexOf('@') + 1));
                }
            }
            String roles = switch (dialect) {
                case POSTGRESQL -> """
                        SELECT oid, rolname FROM pg_catalog.pg_roles
                        WHERE pg_catalog.pg_has_role(current_user, oid, 'USAGE') ORDER BY oid
                        """;
                case SQLSERVER -> "SELECT principal_id, name, type, [usage] FROM sys.user_token ORDER BY principal_id, type, [usage], name";
                case MYSQL -> connection.getMetaData().getDatabaseMajorVersion() < 8 ? null
                        : "SELECT ROLE_NAME, ROLE_HOST FROM information_schema.ENABLED_ROLES ORDER BY BINARY ROLE_NAME, BINARY ROLE_HOST";
                case MARIADB -> "SELECT ROLE_NAME FROM information_schema.ENABLED_ROLES ORDER BY BINARY ROLE_NAME";
                case ORACLE -> "SELECT ROLE FROM SESSION_ROLES ORDER BY ROLE";
                default -> null;
            };
            return SqlFiles.hash(Json.stringify(List.of(dialect.name(), facts,
                    roles == null ? List.of() : rows(connection, roles))));
        }
    }

    private static List<List<String>> rows(Connection connection, String sql) throws SQLException {
        try (var query = connection.createStatement()) {
            query.setQueryTimeout(5);
            try (var result = query.executeQuery(sql)) {
                var rows = new ArrayList<List<String>>();
                int columns = result.getMetaData().getColumnCount();
                while (result.next()) {
                    var row = new ArrayList<String>(columns);
                    for (int i = 1; i <= columns; i++) row.add(result.getString(i));
                    rows.add(row);
                }
                return rows;
            }
        }
    }
}

