package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** PostgreSQL administration with an explicit catalog review before a write. */
public final class PostgresAdministration {
    public enum Action { GRANT_ROLE, REVOKE_ROLE, CREATE_POLICY, ENABLE_RLS, DISABLE_RLS, CREATE_PUBLICATION, VACUUM_ANALYZE }
    public record Scope(String database, String login, String role, String server, int port) {}
    public record Table(long oid, String schema, String name, String owner, boolean rowSecurity) {
        @Override public String toString() { return schema + "." + name; }
    }
    public record Membership(String member, String role, boolean admin) {}
    public record Policy(String schema, String table, String name, String roles, String command, String predicate) {}
    public record Publication(String name, String owner, boolean allTables, String actions, String table) {}
    public record Inventory(Scope scope, List<String> roles, List<Membership> memberships, List<Table> tables,
                            List<Policy> policies, List<Publication> publications) {
        public Inventory {
            roles = List.copyOf(roles);
            memberships = List.copyOf(memberships);
            tables = List.copyOf(tables);
            policies = List.copyOf(policies);
            publications = List.copyOf(publications);
        }
    }
    public record Request(Action action, Table table, String name, String role, String member, String predicate) {}
    public static final class Review {
        private final Inventory inventory;
        private final Request request;
        private final String sql;

        private Review(Inventory inventory, Request request, String sql) {
            this.inventory = inventory;
            this.request = request;
            this.sql = sql;
        }

        public Scope scope() { return inventory.scope(); }
        public String sql() { return sql; }
    }

    private PostgresAdministration() {}

    public static Inventory inspect(JdbcSession origin) throws Exception {
        requirePostgres(origin);
        try (var reader = origin.openAuxiliary(true)) {
            var inventory = inspect(reader.connection());
            requireScope(origin.connection(), inventory.scope());
            return inventory;
        }
    }

    private static Inventory inspect(Connection connection) throws SQLException {
        var scope = scope(connection);
        var roles = read(connection, "SELECT rolname FROM pg_catalog.pg_roles ORDER BY rolname", row -> row.getString(1));
        var memberships = read(connection, """
                SELECT member.rolname, parent.rolname, bool_or(m.admin_option)
                FROM pg_catalog.pg_auth_members m
                JOIN pg_catalog.pg_roles member ON member.oid=m.member
                JOIN pg_catalog.pg_roles parent ON parent.oid=m.roleid
                GROUP BY member.rolname, parent.rolname ORDER BY member.rolname, parent.rolname
                """, row -> new Membership(row.getString(1), row.getString(2), row.getBoolean(3)));
        var tables = read(connection, """
                SELECT c.oid::bigint, n.nspname, c.relname, pg_catalog.pg_get_userbyid(c.relowner), c.relrowsecurity
                FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                WHERE c.relkind IN ('r','p') AND n.nspname <> 'information_schema' AND n.nspname NOT LIKE 'pg\\_%'
                  AND pg_catalog.has_schema_privilege(n.oid,'USAGE') ORDER BY n.nspname,c.relname
                """, row -> new Table(row.getLong(1), row.getString(2), row.getString(3), row.getString(4), row.getBoolean(5)));
        var policies = read(connection, """
                SELECT schemaname, tablename, policyname, roles::text, cmd, COALESCE(qual,'')
                FROM pg_catalog.pg_policies ORDER BY schemaname, tablename, policyname
                """, row -> new Policy(row.getString(1), row.getString(2), row.getString(3),
                        row.getString(4), row.getString(5), row.getString(6)));
        var publications = read(connection, """
                SELECT p.pubname, pg_catalog.pg_get_userbyid(p.pubowner), p.puballtables,
                       concat_ws(', ', CASE WHEN p.pubinsert THEN 'INSERT' END, CASE WHEN p.pubupdate THEN 'UPDATE' END,
                           CASE WHEN p.pubdelete THEN 'DELETE' END, CASE WHEN p.pubtruncate THEN 'TRUNCATE' END),
                       COALESCE(quote_ident(t.schemaname)||'.'||quote_ident(t.tablename),'')
                FROM pg_catalog.pg_publication p
                LEFT JOIN pg_catalog.pg_publication_tables t ON t.pubname=p.pubname
                ORDER BY p.pubname, t.schemaname, t.tablename
                """, row -> new Publication(row.getString(1), row.getString(2), row.getBoolean(3),
                        row.getString(4), row.getString(5)));
        return new Inventory(scope, roles, memberships, tables, policies, publications);
    }

    public static Review review(Inventory inventory, Request request) {
        String sql = switch (request.action()) {
            case GRANT_ROLE, REVOKE_ROLE -> membership(inventory, request);
            case CREATE_POLICY -> {
                var table = selectedTable(inventory, request.table());
                String role = inventory.roles().contains(request.role()) ? identifier(request.role())
                        : "PUBLIC".equals(request.role()) ? "PUBLIC" : null;
                if (role == null) throw new IllegalArgumentException("Selecciona un rol válido para la política.");
                yield "CREATE POLICY " + identifier(request.name()) + " ON " + table + " FOR SELECT TO " + role
                        + " USING (\n" + predicate(request.predicate()) + "\n)";
            }
            case ENABLE_RLS, DISABLE_RLS -> "ALTER TABLE " + selectedTable(inventory, request.table())
                    + (request.action() == Action.ENABLE_RLS ? " ENABLE" : " DISABLE") + " ROW LEVEL SECURITY";
            case CREATE_PUBLICATION -> "CREATE PUBLICATION " + identifier(request.name()) + " FOR TABLE "
                    + selectedTable(inventory, request.table());
            case VACUUM_ANALYZE -> "VACUUM (ANALYZE) " + selectedTable(inventory, request.table());
        };
        if (request.action() == Action.CREATE_POLICY) validateStatement(sql);
        return new Review(inventory, request, sql);
    }

    private static String membership(Inventory inventory, Request request) {
        if (!inventory.roles().contains(request.role()) || !inventory.roles().contains(request.member()))
            throw new IllegalArgumentException("Selecciona los dos roles del catálogo.");
        String role = identifier(request.role()), member = identifier(request.member());
        return request.action() == Action.GRANT_ROLE ? "GRANT " + role + " TO " + member : "REVOKE " + role + " FROM " + member;
    }

    private static String selectedTable(Inventory inventory, Table table) {
        if (table == null || !inventory.tables().contains(table)) throw new IllegalArgumentException("Selecciona una tabla visible.");
        return identifier(table.schema()) + "." + identifier(table.name());
    }

    private static String identifier(String name) {
        if (name == null || name.isBlank() || name.indexOf(0) >= 0
                || name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 63)
            throw new IllegalArgumentException("Usa un identificador PostgreSQL de hasta 63 bytes.");
        return JdbcDatabaseContext.quote(name, DatabaseType.POSTGRESQL);
    }

    private static String predicate(String expression) {
        if (expression == null || expression.isBlank() || expression.length() > 10_000)
            throw new IllegalArgumentException("Escribe una expresión de filtro de hasta 10.000 caracteres.");
        int nesting = 0;
        for (var token : QueryEditSupport.tokenize(expression)) {
            if (token.keyword("(")) nesting++;
            if (token.keyword(")") && --nesting < 0) throw new IllegalArgumentException("Revisa los paréntesis de la expresión.");
        }
        if (nesting != 0) throw new IllegalArgumentException("Revisa los paréntesis de la expresión.");
        return expression.strip();
    }

    private static void validateStatement(String sql) {
        try (var reader = new SqlScriptReader(new java.io.StringReader(sql), DatabaseType.POSTGRESQL)) {
            var statement = reader.next();
            if (statement == null || reader.next() != null || !statement.sql().strip().equals(sql.strip()))
                throw new IllegalArgumentException("La política requiere una sola expresión SQL.");
        } catch (java.io.IOException invalid) {
            throw new IllegalArgumentException("Revisa la expresión de la política.", invalid);
        }
    }

    public static void apply(JdbcSession origin, Review approval) throws Exception {
        requirePostgres(origin);
        if (origin.profile().readOnly() || origin.getReadOnly()) throw new SQLException("La conexión es de solo lectura.");
        requireScope(origin.connection(), approval.scope());
        try (var writer = origin.openAuxiliary(false); var pin = ManagedConnection.pin(writer.connection())) {
            var connection = writer.connection();
            if (!connection.getAutoCommit()) throw new SQLException("Se requiere una sesión independiente sin transacción.");
            var live = inspect(connection);
            if (!live.equals(approval.inventory) || !review(live, approval.request).sql().equals(approval.sql()))
                throw new SQLException("Cambió el catálogo revisado. Actualiza y confirma de nuevo.");
            var audit = AuditLog.configured();
            String action = "POSTGRES_" + approval.request.action();
            String digest = com.nexodb.util.SqlFiles.hash(approval.sql());
            audit.record(action, origin.profile().name(), live.scope().database(), "APPROVED", digest);
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(90);
                statement.execute(approval.sql());
                audit.record(action, origin.profile().name(), live.scope().database(), "EXECUTED", digest);
            } catch (SQLException failure) {
                audit.record(action, origin.profile().name(), live.scope().database(), "UNCONFIRMED", digest);
                throw failure;
            }
        }
    }

    private static Scope scope(Connection connection) throws SQLException {
        var result = read(connection, "SELECT current_database(), session_user, current_user,"
                + " COALESCE(pg_catalog.inet_server_addr()::text,''), COALESCE(pg_catalog.inet_server_port(),0)",
                row -> new Scope(row.getString(1), row.getString(2), row.getString(3), row.getString(4), row.getInt(5)));
        if (result.isEmpty()) throw new SQLException("PostgreSQL no devolvió el contexto activo.");
        return result.get(0);
    }

    private static void requireScope(Connection connection, Scope expected) throws SQLException {
        if (!Objects.equals(scope(connection), expected)) throw new SQLException("Cambió la base o la cuenta de PostgreSQL.");
    }

    private static void requirePostgres(JdbcSession session) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) throw new SQLException("Activa una conexión PostgreSQL.");
    }

    @FunctionalInterface private interface Mapping<T> { T map(java.sql.ResultSet row) throws SQLException; }

    private static <T> List<T> read(Connection connection, String sql, Mapping<T> mapper) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setMaxRows(2000);
            statement.setQueryTimeout(15);
            try (var rows = statement.executeQuery(sql)) {
                var data = new ArrayList<T>();
                while (rows.next()) data.add(mapper.map(rows));
                return data;
            }
        }
    }
}
