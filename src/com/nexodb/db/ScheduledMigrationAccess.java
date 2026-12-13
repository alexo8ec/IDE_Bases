package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.nexodb.db.MysqlCreationGrants.Privilege.ALTER;
import static com.nexodb.db.MysqlCreationGrants.Privilege.CREATE;
import static com.nexodb.db.MysqlCreationGrants.Privilege.INDEX;
import static com.nexodb.db.MysqlCreationGrants.Privilege.INSERT;
import static com.nexodb.db.MysqlCreationGrants.Privilege.REFERENCES;

/** Checks effective privileges needed by a scheduled migration, using only catalog reads. */
final class ScheduledMigrationAccess {
    private static final int SQLSERVER_COLUMN_BATCH = 128;
    private static final String POSTGRES_COLUMN_PRIVILEGES = """
            WITH relation AS (SELECT pg_catalog.to_regclass(?) AS oid),
            privileges AS (
                SELECT requested.name, requested.position,
                       COALESCE(pg_catalog.has_column_privilege(relation.oid, a.attnum, 'SELECT'), false) AS readable,
                       COALESCE(pg_catalog.has_column_privilege(relation.oid, a.attnum, 'INSERT'), false) AS insertable
                FROM pg_catalog.unnest(?::pg_catalog.text[]) WITH ORDINALITY AS requested(name, position)
                CROSS JOIN relation
                LEFT JOIN pg_catalog.pg_attribute a ON a.attrelid OPERATOR(pg_catalog.=) relation.oid
                    AND a.attname OPERATOR(pg_catalog.=) requested.name
                    AND a.attnum OPERATOR(pg_catalog.>) 0 AND NOT a.attisdropped
            )
            SELECT name, CASE WHEN NOT readable THEN 'SELECT' ELSE 'INSERT' END
            FROM privileges
            WHERE NOT readable OR (? AND NOT insertable)
            ORDER BY position
            LIMIT 1
            """;
    private static final String SQLSERVER_COLUMN_PRIVILEGES = """
            SELECT TOP (1) denied.privilege, requested.column_name
            FROM (VALUES %s) requested(position, column_name)
            CROSS APPLY (VALUES (CASE
                WHEN ISNULL(HAS_PERMS_BY_NAME(@relation, N'OBJECT', N'SELECT', QUOTENAME(requested.column_name), N'COLUMN'), 0) = 0
                    THEN N'SELECT'
                WHEN @insert = 1 AND ISNULL(HAS_PERMS_BY_NAME(@relation, N'OBJECT', N'INSERT'), 0) = 0
                    THEN N'INSERT'
                WHEN @insert = 1 AND COLUMNPROPERTY(OBJECT_ID(@relation), requested.column_name, 'IsIdentity') = 1
                    AND ISNULL(HAS_PERMS_BY_NAME(@relation, N'OBJECT', N'ALTER'), 0) = 0
                    THEN N'ALTER'
                END)) denied(privilege)
            WHERE denied.privilege IS NOT NULL
            ORDER BY requested.position
            """;

    private ScheduledMigrationAccess() {}

    static void requireSchema(JdbcSession session, String name, boolean create) throws SQLException {
        if (session.profile().type() == DatabaseType.H2 && create) {
            H2MigrationAccess.requireCreate(session, name);
            return;
        }
        if (session.profile().type() != DatabaseType.POSTGRESQL || name == null || name.isBlank()) return;
        String schema = JdbcDatabaseContext.quote(name, DatabaseType.POSTGRESQL);
        try (var sql = session.connection().prepareStatement("""
                SELECT pg_catalog.has_schema_privilege(oid, 'USAGE'), pg_catalog.has_schema_privilege(oid, 'CREATE')
                FROM (SELECT pg_catalog.to_regnamespace(?) AS oid) schema_target
                """)) {
            sql.setQueryTimeout(5);
            sql.setString(1, schema);
            try (var row = sql.executeQuery()) {
                if (!row.next() || !row.getBoolean(1)) throw new Denied("USAGE", schema);
                if (create && !row.getBoolean(2)) throw new Denied("CREATE", schema);
            }
        }
    }

    static void requireColumns(JdbcSession session, SchemaItem table, List<String> names, boolean insert)
            throws SQLException {
        switch (session.profile().type()) {
            case MYSQL, MARIADB -> requireMysqlColumns(session, table, names, insert);
            case POSTGRESQL -> requirePostgresColumns(session, table, names, insert);
            case SQLSERVER -> requireSqlServerColumns(session, table, names, insert);
            case ORACLE -> { if (insert) OracleMigrationAccess.requireInsert(session, table, names); }
            case H2 -> H2MigrationAccess.requireTable(session, table, insert);
            default -> {}
        }
    }

    private static void requireMysqlColumns(JdbcSession session, SchemaItem table, List<String> names, boolean insert)
            throws SQLException {
        String relation = mysqlRelation(session, table);
        var fields = new HashMap<String, MysqlColumnCatalog.Field>();
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(5);
            for (var field : MysqlColumnCatalog.readFields(statement, relation)) fields.put(field.name(), field);
        } catch (SQLException failure) {
            // SHOW FULL COLUMNS needs some effective access to the table.
            if (isMysqlAccessDenied(failure)) throw new Denied("SELECT", relation);
            throw failure;
        }
        for (String name : names) {
            String column = relation + "." + MysqlTableDesign.quote(name);
            var field = fields.get(name);
            if (field == null || !field.hasPrivilege(SqlColumnCatalog.Access.SELECT)) throw new Denied("SELECT", column);
            if (insert && !field.hasPrivilege(SqlColumnCatalog.Access.INSERT)) throw new Denied("INSERT", column);
        }
    }

    static void requireRelationVisibility(JdbcSession session, SchemaItem table) throws SQLException {
        if (session.profile().type() == DatabaseType.ORACLE) {
            OracleMigrationAccess.requireRead(session, table);
            return;
        }
        if (session.effectiveType() != DatabaseType.MARIADB) return;
        String relation = mysqlRelation(session, table);
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(5);
            // MariaDB can hide all foreign keys from both JDBC and INFORMATION_SCHEMA with column-only grants.
            try (var rows = statement.executeQuery("SHOW CREATE TABLE " + relation)) {
                if (!rows.next()) throw new SQLException("No se pudo leer la definición de " + relation);
            }
        } catch (SQLException failure) {
            if (isMysqlAccessDenied(failure))
                throw new Denied("SELECT de tabla para comprobar las claves foráneas", relation);
            throw failure;
        }
    }

    private static String mysqlRelation(JdbcSession session, SchemaItem table) {
        String database = TableCopyService.copyNamespace(session.profile().type(), table);
        String name = MysqlTableDesign.quote(table.name());
        return database.isBlank() ? name : MysqlTableDesign.quote(database) + "." + name;
    }

    private static boolean isMysqlAccessDenied(SQLException failure) {
        return failure.getErrorCode() == 1044 || failure.getErrorCode() == 1142 || failure.getErrorCode() == 1143;
    }

    private static void requirePostgresColumns(JdbcSession session, SchemaItem table, List<String> names, boolean insert)
            throws SQLException {
        requireSchema(session, table.schema(), false);
        String relation = TableCopyService.sourceQualified(session, table);
        var array = session.connection().createArrayOf("text", names.toArray(String[]::new));
        try (var sql = session.connection().prepareStatement(POSTGRES_COLUMN_PRIVILEGES)) {
            sql.setQueryTimeout(5);
            sql.setString(1, relation);
            sql.setArray(2, array);
            sql.setBoolean(3, insert);
            try (var row = sql.executeQuery()) {
                if (row.next()) throw new Denied(row.getString(2),
                        relation + "." + JdbcDatabaseContext.quote(row.getString(1), DatabaseType.POSTGRESQL));
            }
        } finally {
            array.free();
        }
    }

    static void requireCreateTarget(JdbcSession source, JdbcSession target, String database, RelatedTablePlan plan,
                                    Map<RelatedTablePlan.Table, List<String>> columns) throws SQLException {
        if (MysqlColumnCatalog.supports(target.profile().type())) {
            requireMysqlCreateTarget(source, target, database, plan, columns);
        } else if (target.profile().type() == DatabaseType.SQLSERVER) {
            requireSqlServerCreateTarget(target, database, !plan.keys().isEmpty());
        } else if (target.profile().type() == DatabaseType.ORACLE) {
            OracleMigrationAccess.requireCreate(source, target, database, plan, columns);
        }
    }

    private static void requireMysqlCreateTarget(JdbcSession source, JdbcSession target, String database,
                                                RelatedTablePlan plan, Map<RelatedTablePlan.Table, List<String>> columns)
            throws SQLException {
        var access = MysqlCreationGrants.read(target);
        for (var table : plan.tables()) {
            access.require(CREATE, database, table.name(), null);
            var names = columns.get(table);
            for (String column : names) access.require(INSERT, database, table.name(), column);
            if (IndexTransfer.needsIndexPrivilege(source, table.item(), target.profile().type(),
                    TableCopyService.primaryKeys(source, table.item()), Set.copyOf(names)))
                access.require(INDEX, database, table.name(), null);
        }
        boolean mysql = target.effectiveType() == DatabaseType.MYSQL;
        for (var key : plan.keys()) {
            access.require(ALTER, database, key.child().name(), null);
            if (mysql) {
                // In MySQL, ALTER TABLE requires table-level INSERT and REFERENCES on the parent table.
                access.require(INSERT, database, key.child().name(), null);
                access.require(REFERENCES, database, key.parent().name(), null);
            }
        }
    }

    private static void requireSqlServerCreateTarget(JdbcSession session, String database, boolean references) throws SQLException {
        String catalog = sqlServerQuote(database);
        String scope = catalog + ".[dbo]";
        try (var sql = SqlServerColumnCatalog.prepareCatalogQuery(session, database, List.of(), """
                SELECT HAS_PERMS_BY_NAME(DB_NAME(), N'DATABASE', N'CREATE TABLE'),
                    HAS_PERMS_BY_NAME(N'[dbo]', N'SCHEMA', N'ALTER'),
                    HAS_PERMS_BY_NAME(N'[dbo]', N'SCHEMA', N'INSERT'),
                    HAS_PERMS_BY_NAME(N'[dbo]', N'SCHEMA', N'REFERENCES'),
                    HAS_PERMS_BY_NAME(N'[dbo]', N'SCHEMA', N'SELECT')
                """);
             var row = sql.executeQuery()) {
            if (!row.next() || !row.getBoolean(1)) throw new Denied("CREATE TABLE", catalog);
            if (!row.getBoolean(2)) throw new Denied("ALTER", scope);
            if (!row.getBoolean(3)) throw new Denied("INSERT", scope);
            if (references && !row.getBoolean(4)) throw new Denied("REFERENCES", scope);
            // SQL Server reads the new tables when validating the foreign key against existing rows.
            if (references && !row.getBoolean(5)) throw new Denied("SELECT", scope);
        }
    }

    private static void requireSqlServerColumns(JdbcSession session, SchemaItem table, List<String> names, boolean insert)
            throws SQLException {
        String database = table.catalog();
        if (database == null || database.isBlank()) database = session.connection().getCatalog();
        String relation = sqlServerQuote(Objects.toString(table.schema(), "dbo")) + "." + sqlServerQuote(table.name());
        String scope = sqlServerQuote(database) + "." + relation;
        for (int offset = 0; offset < names.size(); offset += SQLSERVER_COLUMN_BATCH) {
            var batch = names.subList(offset, Math.min(offset + SQLSERVER_COLUMN_BATCH, names.size()));
            var declarations = new ArrayList<>(List.of("@relation nvarchar(520)", "@insert bit"));
            var values = new ArrayList<String>(batch.size());
            for (int index = 0; index < batch.size(); index++) {
                String parameter = "@column" + index;
                declarations.add(parameter + " nvarchar(128)");
                values.add("(" + index + ", " + parameter + ")");
            }
            try (var sql = SqlServerColumnCatalog.prepareCatalogQuery(session, database, declarations,
                    SQLSERVER_COLUMN_PRIVILEGES.formatted(String.join(", ", values)))) {
                sql.setNString(3, relation);
                sql.setBoolean(4, insert);
                for (int index = 0; index < batch.size(); index++) sql.setNString(5 + index, batch.get(index));
                try (var row = sql.executeQuery()) {
                    if (!row.next()) continue;
                    String permission = row.getString(1);
                    throw new Denied(permission, permission.equals("SELECT") ? scope + "." + sqlServerQuote(row.getString(2)) : scope);
                }
            }
        }
    }

    private static String sqlServerQuote(String name) {
        return JdbcDatabaseContext.quote(name, DatabaseType.SQLSERVER);
    }

    static final class Denied extends SQLException {
        Denied(String permission, String scope) {
            super("Permiso requerido: " + permission + " · " + scope, "42501");
        }
    }
}
