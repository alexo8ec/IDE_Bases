package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Reads dependencies between programmable/catalog objects in one set-based
 * query per engine.  The reader is deliberately best-effort: a restricted
 * account or an older driver must not prevent tables and columns from loading.
 */
public final class MetadataDependencyReader {
    public record Dependency(String sourceType, String source, String targetType,
                             String target, String kind, String detail) {
        public Dependency {
            sourceType = clean(sourceType);
            source = clean(source);
            targetType = clean(targetType);
            target = clean(target);
            kind = clean(kind);
            detail = clean(detail);
        }

        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }

    private MetadataDependencyReader() {}

    public static List<Dependency> read(JdbcSession session, String database,
                                        java.util.Set<String> selected) throws SQLException, InterruptedException {
        Objects.requireNonNull(session, "session");
        return read(session, query(session.profile().type(), database), selected);
    }

    static List<Dependency> readSqlServerSchema(JdbcSession session, String database, String schema,
                                                java.util.Set<String> selected) throws SQLException, InterruptedException {
        String system = JdbcDatabaseContext.quote(database, DatabaseType.SQLSERVER) + ".sys.";
        Query scoped = new Query("""
                SELECT s.name, o.name, COALESCE(d.referenced_schema_name, rs.name), d.referenced_entity_name,
                       CASE WHEN o.type = 'V' THEN 'VIEW' WHEN o.type IN ('P','PC') THEN 'PROCEDURE'
                            WHEN o.type IN ('FN','IF','TF','FS','FT') THEN 'FUNCTION' ELSE o.type_desc END,
                       CASE ro.type WHEN 'V' THEN 'VIEW' WHEN 'U' THEN 'TABLE' ELSE COALESCE(ro.type_desc,'OBJECT') END,
                       'SQL_EXPRESSION_DEPENDENCY', COALESCE(d.referenced_entity_name,'')
                FROM %1$ssql_expression_dependencies d
                JOIN %1$sobjects o ON o.object_id = d.referencing_id
                JOIN %1$sschemas s ON s.schema_id = o.schema_id
                LEFT JOIN %1$sobjects ro ON ro.object_id = d.referenced_id
                LEFT JOIN %1$sschemas rs ON rs.schema_id = ro.schema_id
                WHERE s.name = ? AND d.referenced_entity_name IS NOT NULL
                ORDER BY 1,2,3,4
                """.formatted(system), true, schema);
        return read(session, scoped, selected);
    }

    private static List<Dependency> read(JdbcSession session, Query query, java.util.Set<String> selected)
            throws SQLException, InterruptedException {
        if (query == null) return List.of();
        List<Dependency> result = new ArrayList<>();
        synchronized (session.connection()) {
            check();
            try (PreparedStatement statement = session.connection().prepareStatement(query.sql())) {
                if (query.parameter()) statement.setString(1, query.parameterValue());
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        check();
                        String sourceSchema = text(rows, 1);
                        String source = qualify(sourceSchema, text(rows, 2));
                        String targetSchema = text(rows, 3);
                        String target = qualify(targetSchema, text(rows, 4));
                        if (source.isBlank() || target.isBlank()) continue;
                        String sourceType = text(rows, 5);
                        String targetType = text(rows, 6);
                        String kind = text(rows, 7);
                        String detail = text(rows, 8);
                        if (selected != null && !selected.isEmpty()
                                && !selected.contains(SchemaMetadataReader.key(sourceType, text(rows, 2)))) continue;
                        result.add(new Dependency(sourceType, source, targetType, target, kind, detail));
                    }
                }
            }
        }
        result.sort(java.util.Comparator.comparing(Dependency::source, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Dependency::target, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Dependency::kind, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    /** SQL is intentionally package-visible for adapter tests and diagnostics. */
    static Query query(DatabaseType type, String database) {
        String owner = database == null ? "" : database.trim();
        return switch (type) {
            case MYSQL, MARIADB -> new Query("SELECT VIEW_SCHEMA,VIEW_NAME,TABLE_SCHEMA,TABLE_NAME,"
                    + "'VIEW','TABLE','VIEW_TABLE_USAGE','' FROM information_schema.VIEW_TABLE_USAGE"
                    + " WHERE VIEW_SCHEMA=? AND TABLE_NAME IS NOT NULL"
                    + " ORDER BY VIEW_SCHEMA,VIEW_NAME,TABLE_SCHEMA,TABLE_NAME", true, owner);
            case SQLSERVER -> new Query("SELECT OBJECT_SCHEMA_NAME(d.referencing_id),OBJECT_NAME(d.referencing_id),"
                    + "d.referenced_schema_name,d.referenced_entity_name,"
                    + "CASE WHEN o.type IN ('V') THEN 'VIEW' WHEN o.type IN ('P','PC') THEN 'PROCEDURE' "
                    + "WHEN o.type IN ('FN','IF','TF','FS','FT') THEN 'FUNCTION' ELSE o.type_desc END,"
                    + "CASE WHEN ro.type IN ('U','V') THEN CASE WHEN ro.type='V' THEN 'VIEW' ELSE 'TABLE' END "
                    + "ELSE COALESCE(ro.type_desc,'OBJECT') END,'SQL_EXPRESSION_DEPENDENCY',"
                    + "COALESCE(d.referenced_entity_name,'') FROM sys.sql_expression_dependencies d "
                    + "JOIN sys.objects o ON o.object_id=d.referencing_id LEFT JOIN sys.objects ro ON ro.object_id=d.referenced_id "
                    + "WHERE d.referenced_entity_name IS NOT NULL ORDER BY 1,2,3,4", false, "");
            case POSTGRESQL -> new Query("SELECT ns.nspname,c.relname,rn.nspname,rc.relname,'VIEW','TABLE',"
                    + "'PG_DEPENDENCY','' FROM pg_catalog.pg_depend d JOIN pg_catalog.pg_rewrite r ON r.oid=d.objid "
                    + "JOIN pg_catalog.pg_class c ON c.oid=r.ev_class JOIN pg_catalog.pg_namespace ns ON ns.oid=c.relnamespace "
                    + "JOIN pg_catalog.pg_class rc ON rc.oid=d.refobjid JOIN pg_catalog.pg_namespace rn ON rn.oid=rc.relnamespace "
                    + "WHERE c.relkind IN ('v','m') AND rc.relkind IN ('r','p','v','m','f') "
                    + "AND ns.nspname NOT IN ('pg_catalog','information_schema') ORDER BY 1,2,3,4", false, "");
            case ORACLE -> new Query("SELECT OWNER,NAME,REFERENCED_OWNER,REFERENCED_NAME,"
                    + "CASE WHEN TYPE LIKE '%PROCEDURE%' THEN 'PROCEDURE' WHEN TYPE LIKE '%FUNCTION%' THEN 'FUNCTION' "
                    + "WHEN TYPE LIKE '%VIEW%' THEN 'VIEW' ELSE TYPE END,'OBJECT','ALL_DEPENDENCIES',TYPE "
                    + "FROM ALL_DEPENDENCIES WHERE REFERENCED_NAME IS NOT NULL"
                    + (owner.isBlank() ? "" : " AND OWNER=?") + " ORDER BY OWNER,NAME,REFERENCED_OWNER,REFERENCED_NAME",
                    !owner.isBlank(), owner);
            default -> null;
        };
    }

    record Query(String sql, boolean parameter, String parameterValue) {}

    private static String text(ResultSet rows, int index) { try { return Objects.toString(rows.getString(index), ""); } catch (SQLException ignored) { return ""; } }
    private static String qualify(String schema, String name) { return schema.isBlank() ? name : schema + "." + name; }
    private static void check() throws InterruptedException { if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Lectura de dependencias cancelada."); }
}
