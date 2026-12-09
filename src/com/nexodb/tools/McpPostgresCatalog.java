package com.nexodb.tools;

import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A single encrypted, read-only snapshot of an operator-selected database and schemas. */
final class McpPostgresCatalog {
    private static final Set<String> PROFILE_KEYS = Set.of("host", "port", "database", "role", "schemas", "tlsRootCertificate");
    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Map<String, Object> RELATION_FIELDS = Map.of("schema", STRING, "name", STRING, "kind", STRING,
            "columns", Map.of("type", "array", "items", STRING));
    private static final Map<String, Object> RESULT_FIELDS = Map.of("engine", STRING, "relations",
            Map.of("type", "array", "items", objectSchema(RELATION_FIELDS)));
    static final Map<String, Object> TOOL_DESCRIPTION = Map.of(
            "name", "list_catalog_relations",
            "description", "List readable relations and column names from the PostgreSQL schemas selected at startup.",
            "inputSchema", objectSchema(Map.of()), "outputSchema", objectSchema(RESULT_FIELDS),
            "annotations", Map.of("readOnlyHint", true, "destructiveHint", false, "idempotentHint", true, "openWorldHint", false));

    private McpPostgresCatalog() {}

    static final class Rejected extends IOException {
        final String reason;
        Rejected(String reason) { super(reason); this.reason = reason; }
    }

    private record Target(ConnectionProfile profile, List<String> schemas) {}
    private record Relation(String schema, String name, String kind) {}

    static Map<String, Object> snapshot(Path file, Map<String, String> env) throws Exception {
        var target = target(file, env);
        var password = env.getOrDefault("ADISDB_MCP_POSTGRES_PASSWORD", "").toCharArray();
        try {
            if (password.length == 0) throw new Rejected("PASSWORD_REQUIRED");
            try (var session = JdbcSession.open(target.profile(), password)) {
                var connection = session.connection();
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                connection.setAutoCommit(false);
                Array schemas = connection.createArrayOf("text", target.schemas().toArray());
                try {
                    verifyScope(connection, target, schemas);
                    return relations(connection, schemas);
                } finally {
                    try { schemas.free(); } finally { connection.rollback(); }
                }
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static Target target(Path file, Map<String, String> env) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new Rejected("INVALID_PROFILE");
        Map<String, Object> json;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(16_385);
            if (bytes.length > 16_384) throw new Rejected("INVALID_PROFILE");
            json = Json.object(new String(bytes, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException malformed) { throw new Rejected("INVALID_PROFILE"); }
        if (!json.keySet().equals(PROFILE_KEYS) || !(json.get("port") instanceof Number port)
                || port.doubleValue() != port.intValue() || port.intValue() < 1 || port.intValue() > 65_535
                || !(json.get("schemas") instanceof List<?> schemas) || schemas.isEmpty() || schemas.size() > 16)
            throw new Rejected("INVALID_PROFILE");
        var allowed = new LinkedHashSet<String>();
        for (Object item : schemas) {
            String schema = identifier(item);
            if (schema.startsWith("pg_") || schema.equals("information_schema") || !allowed.add(schema))
                throw new Rejected("INVALID_PROFILE");
        }
        Object hostname = json.get("host");
        if (!(hostname instanceof String host) || !host.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}"))
            throw new Rejected("INVALID_PROFILE");
        String database = identifier(json.get("database"));
        String role = identifier(json.get("role"));
        Path ca = operatorFile(json.get("tlsRootCertificate"), "INVALID_PROFILE");
        Path driver = operatorFile(env.get("ADISDB_MCP_POSTGRES_DRIVER"), "DRIVER_REQUIRED");
        String url = "jdbc:postgresql://" + host + ":" + port.intValue() + "/" + urlPart(database)
                + "?sslmode=verify-full&sslrootcert=" + urlPart(ca.toString()) + "&connectTimeout=5&socketTimeout=8"
                + "&options=" + urlPart("-c search_path=pg_catalog");
        var profile = new ConnectionProfile("mcp-catalog", "MCP catalog", DatabaseType.POSTGRESQL, host, port.intValue(),
                database, role, url, DatabaseType.POSTGRESQL.driverClass(), driver.toString(), true);
        return new Target(profile, List.copyOf(allowed));
    }

    private static String identifier(Object value) throws Rejected {
        if (!(value instanceof String text) || text.isBlank() || text.contains("\0")
                || text.getBytes(StandardCharsets.UTF_8).length > 63) throw new Rejected("INVALID_PROFILE");
        return text;
    }

    private static Path operatorFile(Object value, String reason) throws IOException {
        if (!(value instanceof String filename) || filename.isBlank()) throw new Rejected(reason);
        Path path = Path.of(filename);
        if (!path.isAbsolute() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new Rejected(reason);
        return path.toRealPath();
    }

    private static void verifyScope(Connection connection, Target target, Array schemas) throws SQLException, Rejected {
        try (var query = connection.prepareStatement("""
                SELECT current_user = ? AND session_user = current_user
                       AND pg_catalog.current_database() = ?
                       AND pg_catalog.current_setting('transaction_read_only') = 'on'
                       AND pg_catalog.current_setting('search_path') = 'pg_catalog',
                       EXISTS (SELECT 1 FROM pg_catalog.pg_roles r
                               WHERE pg_catalog.pg_has_role(current_user, r.oid, 'MEMBER')
                                 AND (r.rolsuper OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication OR r.rolbypassrls))
                       OR pg_catalog.has_database_privilege(pg_catalog.current_database(), 'CREATE')
                """)) {
            query.setQueryTimeout(5);
            query.setString(1, target.profile().username());
            query.setString(2, target.profile().database());
            try (var rows = query.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1)) throw new Rejected("CONTEXT_REJECTED");
                if (rows.getBoolean(2)) throw new Rejected("WRITE_PRIVILEGES");
            }
        }
        try (var query = connection.prepareStatement("""
                SELECT count(*) FILTER (WHERE pg_catalog.has_schema_privilege(n.oid, 'USAGE')),
                       EXISTS (
                         SELECT 1 FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace own ON own.oid = c.relnamespace
                         WHERE own.nspname = ANY (?) AND CASE
                           WHEN c.relkind = 'S' THEN pg_catalog.has_sequence_privilege(c.oid, 'USAGE,UPDATE')
                           WHEN c.relkind IN ('r', 'p', 'v', 'm', 'f') THEN
                             pg_catalog.has_table_privilege(c.oid, 'INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER')
                             OR pg_catalog.has_any_column_privilege(c.oid, 'INSERT,UPDATE')
                           ELSE false END
                       ) OR coalesce(bool_or(pg_catalog.has_schema_privilege(n.oid, 'CREATE')), false)
                FROM pg_catalog.pg_namespace n WHERE n.nspname = ANY (?)
                """)) {
            query.setQueryTimeout(5);
            query.setArray(1, schemas);
            query.setArray(2, schemas);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getInt(1) != target.schemas().size()) throw new Rejected("SCOPE_REJECTED");
                if (rows.getBoolean(2)) throw new Rejected("WRITE_PRIVILEGES");
            }
        }
    }

    private static Map<String, Object> relations(Connection connection, Array schemas) throws SQLException, Rejected {
        var grouped = new LinkedHashMap<Relation, List<String>>();
        try (var query = connection.prepareStatement("""
                SELECT n.nspname, c.relname,
                       CASE c.relkind WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED_VIEW'
                         WHEN 'p' THEN 'PARTITIONED_TABLE' WHEN 'f' THEN 'FOREIGN_TABLE' ELSE 'TABLE' END,
                       a.attname
                FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid
                WHERE n.nspname = ANY (?) AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
                  AND a.attnum > 0 AND NOT a.attisdropped
                  AND pg_catalog.has_column_privilege(c.oid, a.attnum, 'SELECT')
                ORDER BY n.nspname, c.relname, a.attnum LIMIT 1001
                """)) {
            query.setQueryTimeout(5);
            query.setArray(1, schemas);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    if (count == 1000) throw new Rejected("RESULT_LIMIT");
                    var relation = new Relation(rows.getString(1), rows.getString(2), rows.getString(3));
                    grouped.computeIfAbsent(relation, ignored -> new ArrayList<>()).add(rows.getString(4));
                }
            }
        }
        List<Map<String, Object>> relations = grouped.entrySet().stream().map(entry ->
                Map.<String, Object>of("schema", entry.getKey().schema(), "name", entry.getKey().name(),
                        "kind", entry.getKey().kind(), "columns", List.copyOf(entry.getValue()))).toList();
        Map<String, Object> snapshot = Map.of("engine", "POSTGRESQL", "relations", relations);
        if (Json.stringify(snapshot).getBytes(StandardCharsets.UTF_8).length > 16_384) throw new Rejected("RESULT_LIMIT");
        return snapshot;
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties,
                "required", properties.keySet().stream().sorted().toList(), "additionalProperties", false);
    }

    private static String urlPart(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
