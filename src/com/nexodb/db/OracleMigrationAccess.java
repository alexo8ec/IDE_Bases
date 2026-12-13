package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.nexodb.db.ScheduledMigrationAccess.Denied;

/** Effective access needed by Oracle copies, without issuing DDL or DML. */
final class OracleMigrationAccess {
    private static final String INSERT_GRANTS = """
            WITH destination AS (SELECT ? owner_name, ? table_name FROM SYS.DUAL),
                 principals AS (
                     SELECT SYS_CONTEXT('USERENV','CURRENT_USER') grantee FROM SYS.DUAL
                     UNION ALL SELECT 'PUBLIC' FROM SYS.DUAL
                     UNION ALL SELECT ROLE FROM SYS.SESSION_ROLES
                 )
            SELECT CAST(NULL AS VARCHAR2(128)) FROM destination
            WHERE owner_name = SYS_CONTEXT('USERENV','CURRENT_USER')
                OR (owner_name <> 'SYS' AND EXISTS (
                    SELECT 1 FROM SYS.SESSION_PRIVS WHERE PRIVILEGE = 'INSERT ANY TABLE'))
            UNION ALL
            SELECT CAST(NULL AS VARCHAR2(128))
            FROM SYS.ALL_TAB_PRIVS p JOIN destination d ON p.TABLE_SCHEMA = d.owner_name AND p.TABLE_NAME = d.table_name
            WHERE p.PRIVILEGE = 'INSERT' AND p.GRANTEE IN (SELECT grantee FROM principals)
            UNION ALL
            SELECT p.COLUMN_NAME
            FROM SYS.ALL_COL_PRIVS p JOIN destination d ON p.TABLE_SCHEMA = d.owner_name AND p.TABLE_NAME = d.table_name
            WHERE p.PRIVILEGE = 'INSERT' AND p.GRANTEE IN (SELECT grantee FROM principals)
            """;

    private static final String CREATE_PRIVILEGES = """
            SELECT u.USERNAME, u.DEFAULT_TABLESPACE,
                CASE WHEN EXISTS(SELECT 1 FROM SYS.SESSION_PRIVS WHERE PRIVILEGE = 'CREATE TABLE') THEN 1 ELSE 0 END,
                CASE WHEN EXISTS(SELECT 1 FROM SYS.SESSION_PRIVS WHERE PRIVILEGE = 'CREATE ANY TABLE') THEN 1 ELSE 0 END,
                CASE WHEN q.MAX_BYTES = -1 OR q.MAX_BYTES > q.BYTES OR EXISTS(
                    SELECT 1 FROM SYS.SESSION_PRIVS WHERE PRIVILEGE = 'UNLIMITED TABLESPACE') THEN 1 ELSE 0 END
            FROM SYS.USER_USERS u
            LEFT JOIN SYS.USER_TS_QUOTAS q ON q.TABLESPACE_NAME = u.DEFAULT_TABLESPACE
            WHERE u.USERNAME = SYS_CONTEXT('USERENV','CURRENT_USER')
            """;

    private static final String TARGET_QUOTA = """
            SELECT u.DEFAULT_TABLESPACE,
                CASE WHEN q.MAX_BYTES = -1 OR q.MAX_BYTES > q.BYTES OR EXISTS(
                    SELECT 1 FROM SYS.DBA_SYS_PRIVS p WHERE p.GRANTEE IN (u.USERNAME, 'PUBLIC')
                        AND p.PRIVILEGE = 'UNLIMITED TABLESPACE') THEN 1 ELSE 0 END
            FROM SYS.DBA_USERS u
            LEFT JOIN SYS.DBA_TS_QUOTAS q ON q.USERNAME = u.USERNAME AND q.TABLESPACE_NAME = u.DEFAULT_TABLESPACE
            WHERE u.USERNAME = ?
            """;

    private OracleMigrationAccess() {}

    static void requireRead(JdbcSession session, SchemaItem table) throws SQLException {
        String relation = TableCopyService.sourceQualified(session, table);
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(5);
            try (var rows = statement.executeQuery("SELECT 1 FROM " + relation + " WHERE 1 = 0")) {
                rows.next();
            }
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 942 || failure.getErrorCode() == 1031 || failure.getErrorCode() == 41900) {
                var denied = new Denied("SELECT/READ", relation);
                denied.initCause(failure);
                throw denied;
            }
            throw failure;
        }
    }

    static void requireInsert(JdbcSession session, SchemaItem table, List<String> columns) throws SQLException {
        String owner = table.schema();
        if (owner == null || owner.isBlank()) owner = JdbcDatabaseContext.oracleSchema(session.connection());
        var granted = new HashSet<String>();
        try (var sql = session.connection().prepareStatement(INSERT_GRANTS)) {
            sql.setQueryTimeout(5);
            sql.setString(1, owner);
            sql.setString(2, table.name());
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    String column = rows.getString(1);
                    if (column == null) return;
                    granted.add(column);
                }
            }
        }
        String missing = columns.stream().filter(column -> !granted.contains(column)).findFirst().orElse(null);
        if (missing != null && !hasSchemaPrivilege(session, owner, "INSERT ANY TABLE"))
            throw new Denied("INSERT", quote(owner) + "." + quote(table.name()) + "." + quote(missing));
    }

    static void requireCreate(JdbcSession source, JdbcSession target, String schema, RelatedTablePlan plan,
                              Map<RelatedTablePlan.Table, List<String>> columns) throws SQLException {
        requireCreate(source, target, schema, columns, true, !plan.keys().isEmpty());
    }

    static void requireCreate(JdbcSession source, JdbcSession target, String schema,
                              Map<RelatedTablePlan.Table, List<String>> columns,
                              boolean withData, boolean addsForeignKeys) throws SQLException {
        if (requireCreatePrivilege(target, schema)) return;
        Set<String> access = effectivePrivileges(target, schema);
        if (withData) require(access, "INSERT ANY TABLE", schema);
        if (addsForeignKeys) require(access, "ALTER ANY TABLE", schema);
        // Oracle commits DDL immediately. A failed copy must be able to remove the tables it created.
        require(access, "DROP ANY TABLE", schema);
        if (!access.contains("CREATE ANY INDEX") && needsIndexes(source, target, columns))
            throw new Denied("CREATE ANY INDEX", quote(schema));
        requireTargetQuota(target, schema);
    }

    static void requireAlterForForeignKeys(JdbcSession session, String schema, Set<String> children) throws SQLException {
        if (children.isEmpty() || effectivePrivileges(session, schema).contains("ALTER ANY TABLE")) return;
        try (var sql = session.connection().prepareStatement("""
                SELECT 1 FROM SYS.DUAL WHERE ? = SYS_CONTEXT('USERENV','CURRENT_USER')
                UNION ALL
                SELECT 1 FROM SYS.ALL_TAB_PRIVS
                WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND PRIVILEGE = 'ALTER'
                    AND GRANTEE IN (SYS_CONTEXT('USERENV','CURRENT_USER'), 'PUBLIC')
                """)) {
            sql.setQueryTimeout(5);
            sql.setString(1, schema);
            sql.setString(2, schema);
            for (String child : children) {
                sql.setString(3, child);
                try (var rows = sql.executeQuery()) {
                    if (!rows.next()) throw new Denied("ALTER", quote(schema) + "." + quote(child));
                }
            }
        }
    }

    private static boolean requireCreatePrivilege(JdbcSession session, String schema) throws SQLException {
        try (var sql = session.connection().prepareStatement(CREATE_PRIVILEGES)) {
            sql.setQueryTimeout(5);
            try (var row = sql.executeQuery()) {
                if (!row.next()) throw new SQLException("No se pudo comprobar el usuario Oracle activo.");
                boolean ownSchema = schema.equals(row.getString(1));
                if (!ownSchema && ("SYS".equals(schema) || "AUDSYS".equals(schema)))
                    throw new Denied("CREATE ANY TABLE", quote(schema));
                boolean mayCreate = row.getBoolean(4) || (ownSchema && row.getBoolean(3))
                        || hasSchemaPrivilege(session, schema, "CREATE ANY TABLE");
                if (!mayCreate) throw new Denied(ownSchema ? "CREATE TABLE" : "CREATE ANY TABLE", quote(schema));
                if (ownSchema && !row.getBoolean(5))
                    throw new Denied("cuota en " + quote(row.getString(2)), quote(schema));
                return ownSchema;
            }
        }
    }

    private static boolean needsIndexes(JdbcSession source, JdbcSession target,
                                        Map<RelatedTablePlan.Table, List<String>> columns) throws SQLException {
        for (var entry : columns.entrySet()) {
            var table = entry.getKey();
            var primary = TableCopyService.primaryKeys(source, table.item());
            if (!primary.isEmpty() || !RelatedTableMigration.oracleUniqueKeys(source, target, table).isEmpty()
                    || IndexTransfer.needsIndexPrivilege(source, table.item(), DatabaseType.ORACLE, primary,
                            Set.copyOf(entry.getValue()))) return true;
        }
        return false;
    }

    private static Set<String> effectivePrivileges(JdbcSession session, String schema) throws SQLException {
        var privileges = new HashSet<String>();
        try (var sql = session.connection().prepareStatement("SELECT PRIVILEGE FROM SYS.SESSION_PRIVS")) {
            sql.setQueryTimeout(5);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) privileges.add(rows.getString(1));
            }
        }
        if (session.connection().getMetaData().getDatabaseMajorVersion() >= 23) {
            try (var sql = session.connection().prepareStatement(
                    "SELECT PRIVILEGE FROM SYS.SESSION_SCHEMA_PRIVS WHERE \"SCHEMA\" = ?")) {
                sql.setQueryTimeout(5);
                sql.setString(1, schema);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) privileges.add(rows.getString(1));
                }
            } catch (SQLException failure) {
                if (failure.getErrorCode() != 942) throw failure;
            }
        }
        return privileges;
    }

    private static void requireTargetQuota(JdbcSession session, String schema) throws SQLException {
        try (var sql = session.connection().prepareStatement(TARGET_QUOTA)) {
            sql.setQueryTimeout(15);
            sql.setString(1, schema);
            try (var row = sql.executeQuery()) {
                if (!row.next()) throw new Denied("esquema de destino existente", quote(schema));
                if (!row.getBoolean(2)) throw new Denied("cuota del propietario en " + quote(row.getString(1)), quote(schema));
            }
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 942 || failure.getErrorCode() == 1031 || failure.getErrorCode() == 41900) {
                var denied = new Denied("verificar la cuota del propietario (DBA_USERS, DBA_TS_QUOTAS y DBA_SYS_PRIVS)", quote(schema));
                denied.initCause(failure);
                throw denied;
            }
            throw failure;
        }
    }

    private static void require(Set<String> privileges, String privilege, String schema) throws SQLException {
        if (!privileges.contains(privilege)) throw new Denied(privilege, quote(schema));
    }

    private static boolean hasSchemaPrivilege(JdbcSession session, String schema, String privilege) throws SQLException {
        if (session.connection().getMetaData().getDatabaseMajorVersion() < 23) return false;
        try (var sql = session.connection().prepareStatement("""
                SELECT 1 FROM SYS.SESSION_SCHEMA_PRIVS WHERE "SCHEMA" = ? AND PRIVILEGE = ?
                """)) {
            sql.setQueryTimeout(5);
            sql.setString(1, schema);
            sql.setString(2, privilege);
            try (var rows = sql.executeQuery()) { return rows.next(); }
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 942) return false;
            throw failure;
        }
    }

    private static String quote(String identifier) {
        return JdbcDatabaseContext.quote(identifier, DatabaseType.ORACLE);
    }
}
