package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reviewed install and retirement batches for a SQL Server user-defined function. */
final class SqlServerFunctionRenameSql {
    private static final String PERMISSIONS = """
            COALESCE((SELECT p.minor_id, RTRIM(p.state) AS state, p.permission_name, p.grantee_principal_id,
                    grantee.name AS grantee, CONVERT(varchar(172), grantee.sid, 2) AS grantee_sid,
                    p.grantor_principal_id, grantor.name AS grantor, CONVERT(varchar(172), grantor.sid, 2) AS grantor_sid
             FROM sys.database_permissions p
             LEFT JOIN sys.database_principals grantee ON grantee.principal_id = p.grantee_principal_id
             LEFT JOIN sys.database_principals grantor ON grantor.principal_id = p.grantor_principal_id
             WHERE p.class = 1 AND p.major_id = %s
             ORDER BY p.minor_id, p.permission_name, p.grantee_principal_id, p.grantor_principal_id
             FOR JSON PATH, INCLUDE_NULL_VALUES), N'[]')
            """;
    private static final Set<String> OBJECT_PERMISSIONS = Set.of(
            "ALTER", "CONTROL", "EXECUTE", "REFERENCES", "SELECT", "TAKE OWNERSHIP", "VIEW DEFINITION");
    record Scripts(String install, String retire) {
        static Scripts absent() { return new Scripts("", ""); }
    }
    private record Source(String server, String databaseId, String created, String kind, String permissions,
                          String ownerSid) {}
    private SqlServerFunctionRenameSql() {}

    static Scripts prepare(JdbcSession reader, SqlServerRoutineSignatures.Context context,
                           SqlServerProjectRoutines.Function function, String newName,
                           List<SqlServerProjectRoutines.Catalog> consumers) throws SQLException {
        try (var query = reader.connection().prepareStatement("""
                SELECT CONVERT(nvarchar(256), SERVERPROPERTY('ServerName')),
                       CONVERT(nvarchar(36), d.database_guid), CONVERT(varchar(23), o.create_date, 121),
                       RTRIM(o.type), m.definition, %s, CONVERT(varchar(172), owner.sid, 2)
                FROM sys.objects o
                JOIN sys.sql_modules m ON m.object_id = o.object_id
                JOIN sys.schemas s ON s.schema_id = o.schema_id
                JOIN sys.database_principals owner ON owner.principal_id = s.principal_id
                CROSS JOIN sys.database_recovery_status d
                WHERE o.object_id = ? AND d.database_id = DB_ID()
                  AND d.database_guid IS NOT NULL
                  AND HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'CONTROL') = 1
                  AND %s
                """.formatted(PERMISSIONS.formatted("o.object_id"), plainModule()))) {
            query.setQueryTimeout(5);
            query.setInt(1, function.objectId());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return Scripts.absent();
                String definition = rows.getString(5);
                if (definition == null || !function.definitionHash().equals(SqlFiles.hash(definition)))
                    return Scripts.absent();
                String replacement = recreatedDefinition(definition, function.schema(), function.name(), newName);
                if (replacement == null) return Scripts.absent();
                var source = new Source(rows.getString(1), rows.getString(2), rows.getString(3),
                        rows.getString(4), rows.getString(6), rows.getString(7));
                if (source.server() == null || context.login() == null || source.ownerSid() == null) return Scripts.absent();
                return scripts(context, function, source, newName, definition, replacement, consumers);
            }
        }
    }

    private static String plainModule() {
        return """
                o.principal_id IS NULL AND m.uses_ansi_nulls = 1 AND m.uses_quoted_identifier = 1
                AND m.uses_native_compilation = 0 AND m.execute_as_principal_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM sys.crypt_properties c WHERE c.class = 1 AND c.major_id = o.object_id)
                AND NOT EXISTS (SELECT 1 FROM sys.extended_properties e WHERE e.class = 1 AND e.major_id = o.object_id)
                """.strip();
    }

    private static String recreatedDefinition(String definition, String schema, String oldName, String newName) {
        if (definition.length() > 256_000) return null;
        var t = QueryEditSupport.tokenize(definition, DatabaseType.SQLSERVER);
        if (t.size() < 7 || !(t.get(0).keyword("CREATE") || t.get(0).keyword("ALTER"))) return null;
        int header = t.get(1).keyword("OR") && t.get(2).keyword("ALTER") ? 3 : 1;
        if (t.size() <= header + 4 || !t.get(header).keyword("FUNCTION")
                || !t.get(header + 1).value().equals(schema) || !t.get(header + 2).keyword(".")
                || !t.get(header + 3).value().equals(oldName) || !t.get(header + 4).keyword("(")) return null;
        for (int i = header + 5; i + 1 < t.size(); i++) {
            if (t.get(i - 1).keyword(".") && t.get(i).value().equalsIgnoreCase(oldName)
                    && t.get(i + 1).keyword("(")) return null;
        }
        // A former sp_rename can leave the old header in sys.sql_modules. Only rewrite the verified declaration.
        return "CREATE FUNCTION " + qualified(schema, newName) + definition.substring(t.get(header + 3).end());
    }

    private static Scripts scripts(SqlServerRoutineSignatures.Context context, SqlServerProjectRoutines.Function original,
                                   Source source, String newName, String definition, String replacement,
                                   List<SqlServerProjectRoutines.Catalog> consumers) {
        String old = qualified(original.schema(), original.name()), target = qualified(original.schema(), newName);
        var grants = permissions(source.permissions(), target);
        if (grants == null) return Scripts.absent();
        String verifySource = """
                DECLARE @source int = OBJECT_ID(%s, %s);
                IF @source IS NULL OR @source <> %d OR NOT EXISTS (SELECT 1 FROM sys.objects
                     WHERE object_id = @source AND CONVERT(varchar(23), create_date, 121) = %s)
                    THROW 51021, N'The reviewed function has changed.', 1;
                %s
                """.formatted(literal(old), literal(source.kind()), original.objectId(), literal(source.created()),
                verifyModule("@source", definition, source));
        String verifyTarget = """
                DECLARE @target int = OBJECT_ID(%s, %s);
                %s
                """.formatted(literal(target), literal(source.kind()), verifyModule("@target", replacement, source));
        String install = """
                %s
                IF OBJECT_ID(%s) IS NULL
                BEGIN
                    EXEC sys.sp_executesql %s;
                %sEND;
                %s
                %s
                """.formatted(verifySource, literal(target), literal(replacement),
                String.join("\n", grants).indent(4), verifyTarget, verifyModule("@source", definition, source));
        String retire = """
                %s
                %s
                IF EXISTS (SELECT 1 FROM sys.sql_expression_dependencies
                    WHERE referencing_id <> @source AND (referenced_id = @source
                        OR (referenced_entity_name = %s AND (referenced_schema_name = %s OR referenced_schema_name IS NULL)
                            AND (referenced_database_name = DB_NAME() OR referenced_database_name IS NULL))))
                    OR EXISTS (SELECT 1 FROM sys.synonyms WHERE CHARINDEX(%s, base_object_name) > 0)
                    OR EXISTS (SELECT 1 FROM sys.sql_modules m LEFT JOIN sys.objects o ON o.object_id = m.object_id
                        WHERE (o.type IN ('P', 'TR', 'RF') OR o.object_id IS NULL)
                          AND CHARINDEX(%s, m.definition) > 0)
                    THROW 51024, N'A catalog object still references the original function.', 1;
                %s
                DROP FUNCTION %s;
                """.formatted(verifySource, verifyTarget, literal(original.name()), literal(original.schema()),
                literal(original.name()), literal(original.name()), verifyConsumerCatalogs(consumers, original), old);
        return new Scripts(batch(context, source, original.objectId(), install, "ready"),
                batch(context, source, original.objectId(), retire, "retired"));
    }

    private static String verifyConsumerCatalogs(List<SqlServerProjectRoutines.Catalog> consumers,
                                                  SqlServerProjectRoutines.Function function) {
        var checks = new ArrayList<String>();
        for (var consumer : consumers) {
            String catalog = StoredObjectService.quoteSqlServer(consumer.name());
            String name = literal(consumer.name());
            var checkMetadata = literal("""
                    IF ISNULL(HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'VIEW DEFINITION'), 0) <> 1
                        THROW 51024, N'Cannot verify dependencies in a reviewed consumer database.', 1;
                    """.strip());
            checks.add("""
                    IF ISNULL(DB_ID(%1$s), -1) <> %2$d OR ISNULL(HAS_DBACCESS(%1$s), 0) <> 1
                        THROW 51024, N'A reviewed consumer database is inaccessible or has changed.', 1;
                    EXEC %3$s.sys.sp_executesql %4$s;
                    IF EXISTS (SELECT 1 FROM %3$s.sys.sql_expression_dependencies d
                        WHERE DB_ID(d.referenced_database_name) = DB_ID()
                          AND d.referenced_entity_name COLLATE DATABASE_DEFAULT = %5$s
                          AND (d.referenced_schema_name COLLATE DATABASE_DEFAULT = %6$s OR d.referenced_schema_name IS NULL))
                        OR EXISTS (SELECT 1 FROM %3$s.sys.synonyms s
                            WHERE DB_ID(PARSENAME(s.base_object_name, 3)) = DB_ID()
                              AND PARSENAME(s.base_object_name, 1) COLLATE DATABASE_DEFAULT = %5$s
                              AND (PARSENAME(s.base_object_name, 2) COLLATE DATABASE_DEFAULT = %6$s
                                   OR PARSENAME(s.base_object_name, 2) IS NULL))
                        OR EXISTS (SELECT 1 FROM %3$s.sys.sql_modules m LEFT JOIN %3$s.sys.objects o
                                ON o.object_id = m.object_id
                            WHERE (o.type IN ('P', 'TR', 'RF') OR o.object_id IS NULL)
                              AND CHARINDEX(%5$s, m.definition COLLATE DATABASE_DEFAULT) > 0)
                        THROW 51024, N'A reviewed consumer database still references the original function.', 1;
                    """.formatted(name, consumer.id(), catalog, checkMetadata, literal(function.name()),
                    literal(function.schema())).strip());
        }
        return String.join("\n", checks);
    }

    private static String verifyModule(String id, String definition, Source source) {
        return """
                IF NOT EXISTS (SELECT 1 FROM sys.objects o JOIN sys.sql_modules m ON m.object_id = o.object_id
                       JOIN sys.schemas s ON s.schema_id = o.schema_id
                       JOIN sys.database_principals owner ON owner.principal_id = s.principal_id
                       WHERE o.object_id = %s AND %s
                       AND CONVERT(varchar(172), owner.sid, 2) = %s
                       AND HASHBYTES('SHA2_256', CONVERT(varbinary(max), m.definition)) = %s)
                   OR HASHBYTES('SHA2_256', CONVERT(varbinary(max), %s)) <> %s
                    THROW 51022, N'The function definition or permissions differ from the review.', 1;
                """.formatted(id, plainModule(), literal(source.ownerSid()), hash(definition),
                PERMISSIONS.formatted(id).strip(), hash(source.permissions()));
    }

    private static List<String> permissions(String json, String target) {
        var commands = new ArrayList<String>();
        for (Object entry : (List<?>) Json.object("{\"permissions\":" + json + "}").get("permissions")) {
            var values = (Map<?, ?>) entry;
            String privilege = (String) values.get("permission_name");
            String state = (String) values.get("state");
            String user = (String) values.get("grantee");
            String grantor = (String) values.get("grantor");
            if (!"0".equals(String.valueOf(values.get("minor_id"))) || privilege == null || !OBJECT_PERMISSIONS.contains(privilege)
                    || state == null || !Set.of("G", "W", "D").contains(state) || user == null || grantor == null) return null;
            commands.add(("D".equals(state) ? "DENY " : "GRANT ") + privilege + " ON OBJECT::" + target + " TO "
                    + StoredObjectService.quoteSqlServer(user) + ("W".equals(state) ? " WITH GRANT OPTION" : "")
                    + " AS " + StoredObjectService.quoteSqlServer(grantor) + ";");
        }
        return commands;
    }

    private static String batch(SqlServerRoutineSignatures.Context context, Source source, int id, String operation,
                                String status) {
        String sql = """
                IF @@TRANCOUNT <> 0 OR (@@OPTIONS & 2) <> 0
                    THROW 51020, N'Run the reviewed script in a clean session.', 1;
                IF ISNULL(CONVERT(nvarchar(256), SERVERPROPERTY('ServerName')), N'') <> %s
                    OR NOT EXISTS (SELECT 1 FROM sys.database_recovery_status
                         WHERE database_id = DB_ID() AND CONVERT(nvarchar(36), database_guid) = %s)
                    OR DB_NAME() <> %s OR USER_NAME() <> %s OR ISNULL(SUSER_SNAME(), N'') <> %s
                    OR ISNULL(HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'CONTROL'), 0) <> 1
                    OR ISNULL(SESSIONPROPERTY('QUOTED_IDENTIFIER'), 0) <> 1
                    OR ISNULL(SESSIONPROPERTY('ANSI_NULLS'), 0) <> 1
                    THROW 51023, N'The current server, database, account, or session differs from the review.', 1;
                DECLARE @lockResult int;
                BEGIN TRY
                    SET NOCOUNT ON;
                    SET LOCK_TIMEOUT 5000;
                    SET ROWCOUNT 0;
                    SET XACT_ABORT ON;
                    BEGIN TRANSACTION;
                    EXEC @lockResult = sys.sp_getapplock @Resource = %s, @LockMode = 'Exclusive',
                         @LockOwner = 'Transaction', @LockTimeout = 5000;
                    IF @lockResult < 0 THROW 51025, N'The function migration is being reviewed by another session.', 1;
                %s    COMMIT TRANSACTION;
                    SELECT %s AS migration_status, DB_NAME() AS database_name,
                           @source AS original_object_id, @target AS replacement_object_id;
                END TRY
                BEGIN CATCH
                    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
                    THROW;
                END CATCH;
                """.formatted(literal(source.server()), literal(source.databaseId()), literal(context.catalog()),
                literal(context.principal()), literal(context.login()), literal("AdisDB.FunctionRename." + id),
                operation.indent(4), literal(status));
        return "EXEC sys.sp_executesql " + literal(sql) + ";";
    }

    private static String qualified(String schema, String name) {
        return StoredObjectService.quoteSqlServer(schema) + "." + StoredObjectService.quoteSqlServer(name);
    }

    private static String literal(String value) { return "N'" + value.replace("'", "''") + "'"; }

    private static String hash(String value) {
        return "0x" + SqlFiles.hash(value.getBytes(StandardCharsets.UTF_16LE));
    }
}
