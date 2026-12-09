package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.*;

/** Reliable browser listing, including system schemas and drivers using BASE/SYSTEM TABLE names. */
public final class SchemaObjectLister {
    public record Item(String catalog,String schema,String name,String remarks) {}
    private SchemaObjectLister(){}

    /** Looks up a relation in the current database by identifier, without querying its rows. */
    public static List<SchemaItem> findRelation(JdbcSession reader, List<String> names) throws SQLException {
        var connection = reader.connection();
        String catalog = blankToNull(connection.getCatalog());
        DatabaseType type = reader.profile().type();
        if (names.isEmpty() || names.size() > 3) return List.of();
        String table = names.get(names.size() - 1);
        String owner = names.size() >= 2 ? names.get(names.size() - 2) : null;
        if (names.size() == 3 && (type != DatabaseType.SQLSERVER || !Objects.equals(catalog, names.get(0))))
            return List.of();
        if (type == DatabaseType.POSTGRESQL)
            return owner == null ? List.of() : findPostgresRelation(connection, catalog, owner, table);
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
            String database = owner == null ? catalog : owner;
            if (database == null) database = blankToNull(connection.getSchema());
            if (database == null || !database.equals(catalog == null ? connection.getSchema() : catalog))
                return List.of();
            var matches = findJdbcRelation(connection, database, null, table, false);
            return matches.isEmpty() ? findJdbcRelation(connection, null, database, table, false) : matches;
        }
        if (type == DatabaseType.SQLITE) {
            if (owner != null && !"main".equalsIgnoreCase(owner)) return List.of();
            return findJdbcRelation(connection, null, null, table, true);
        }
        if (owner == null || (type != DatabaseType.H2 && type != DatabaseType.ORACLE && type != DatabaseType.SQLSERVER))
            return List.of();
        return findJdbcRelation(connection, catalog, owner, table, false);
    }

    private static List<SchemaItem> findPostgresRelation(Connection connection, String catalog, String owner,
                                                         String table) throws SQLException {
        String sql = """
                SELECT c.relkind FROM pg_catalog.pg_class c
                JOIN pg_catalog.pg_namespace n ON c.relnamespace=n.oid
                WHERE n.nspname=? AND c.relname=? AND c.relkind IN ('r','p','v','m','f')
                  AND pg_catalog.has_schema_privilege(n.oid,'USAGE')
                  AND (pg_catalog.has_table_privilege(c.oid,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                       OR pg_catalog.has_any_column_privilege(c.oid,'SELECT,INSERT,UPDATE,REFERENCES'))
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(10);
            statement.setString(1, owner);
            statement.setString(2, table);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return List.of();
                String kind = rows.getString(1);
                return List.of(new SchemaItem(kind.equals("v") || kind.equals("m") ? SchemaItem.Kind.VIEW
                        : SchemaItem.Kind.TABLE, catalog, owner, table, ""));
            }
        }
    }

    private static List<SchemaItem> findJdbcRelation(Connection connection, String catalog, String owner, String table,
                                                     boolean sqlite) throws SQLException {
        var metadata = connection.getMetaData();
        String escape = metadata.getSearchStringEscape();
        var matches = new LinkedHashSet<SchemaItem>();
        try (var rows = metadata.getTables(catalog, SchemaMetadataReader.escapePattern(owner, escape),
                SchemaMetadataReader.escapePattern(table, escape), null)) {
            while (rows.next() && matches.size() < 2) {
                String name = rows.getString("TABLE_NAME"), kind = rows.getString("TABLE_TYPE");
                String rowCatalog = blankToNull(rows.getString("TABLE_CAT"));
                String rowOwner = blankToNull(rows.getString("TABLE_SCHEM"));
                if (sqlite ? !table.equalsIgnoreCase(name) : !table.equals(name)) continue;
                if (catalog != null && rowCatalog != null && !catalog.equals(rowCatalog)) continue;
                if (owner != null && !owner.equals(rowOwner)) continue;
                if (sqlite && rowCatalog != null && !"main".equalsIgnoreCase(rowCatalog)) continue;
                if (sqlite && rowOwner != null && !"main".equalsIgnoreCase(rowOwner)) continue;
                if (!wanted(kind, true) && !wanted(kind, false)) continue;
                matches.add(new SchemaItem(wanted(kind, true) ? SchemaItem.Kind.VIEW : SchemaItem.Kind.TABLE,
                        rowCatalog, rowOwner, name, ""));
            }
        }
        return List.copyOf(matches);
    }

    public static List<Item> list(JdbcSession session,String catalog,String schema,boolean views)throws SQLException{
        LinkedHashMap<String,Item> found=new LinkedHashMap<>();DatabaseMetaData metadata=session.connection().getMetaData();
        // SQL Server's JDBC metadata may expose trace_xe_* and other
        // Microsoft-shipped objects as ordinary TABLE rows. Query the engine
        // catalog directly so the explorer shows only objects created by the
        // user (the same behavior as SSMS' default object filter).
        if(session.profile().type()==DatabaseType.SQLSERVER && catalog!=null && !catalog.isBlank()
                && readSqlServerUserObjects(session,catalog,schema,views,found)) {
            // A database can be created after the connection was opened or the
            // login may see INFORMATION_SCHEMA but not every sys.* row. Merge
            // both catalogs so a table such as dbo.usuarios is never hidden.
            readSqlServerInformationSchema(session,catalog,schema,views,found);
            return found.values().stream().sorted(Comparator.comparing(Item::name,String.CASE_INSENSITIVE_ORDER)).toList();
        }
        String[] preferred=views?new String[]{"VIEW","SYSTEM VIEW"}:new String[]{"TABLE","BASE TABLE","SYSTEM TABLE","GLOBAL TEMPORARY","LOCAL TEMPORARY"};
        read(metadata,catalog,schema,preferred,views,found);
        // Several MySQL/MariaDB and generic JDBC drivers ignore system tables when a type filter is supplied.
        if(found.isEmpty())read(metadata,catalog,schema,null,views,found);
        if(found.isEmpty()&&(session.profile().type()==DatabaseType.MYSQL||session.profile().type()==DatabaseType.MARIADB))readMysqlInformationSchema(session,catalog!=null&&!catalog.isBlank()?catalog:schema,views,found);
        List<Item> result=new ArrayList<>(found.values());result.sort(Comparator.comparing(Item::name,String.CASE_INSENSITIVE_ORDER));return List.copyOf(result);
    }

    /** Enumerates schemas through JDBC metadata without assuming an engine-specific catalog view. */
    public static List<Item> listSchemas(JdbcSession session, String catalog, String schema) throws SQLException {
        DatabaseMetaData metadata = session.connection().getMetaData();
        ResultSet rows;
        try {
            rows = metadata.getSchemas(blankToNull(catalog), blankToNull(schema));
        } catch (AbstractMethodError | SQLFeatureNotSupportedException unsupported) {
            rows = metadata.getSchemas();
        }
        if (rows == null) return List.of();
        ResultSet resultSet = rows;
        List<Item> result = new ArrayList<>();
        try (resultSet) {
            while (resultSet.next()) {
                String name = Objects.toString(resultSet.getString(1), "").trim();
                if (name.isBlank()) continue;
                String rowCatalog = "";
                try { rowCatalog = Objects.toString(resultSet.getString(2), "").trim(); }
                catch (SQLException ignored) { }
                result.add(new Item(rowCatalog.isBlank() ? Objects.toString(catalog, "") : rowCatalog,
                        "", name, "Esquema"));
            }
        }
        result.sort(Comparator.comparing(Item::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }

    /** Lists SQL Server stored procedures while keeping Microsoft-shipped code
     * separate from user procedures, as SSMS does. */
    public static List<Item> listSqlServerProcedures(JdbcSession session, String catalog, String schema,
                                                       boolean system) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER || catalog == null || catalog.isBlank()) return List.of();
        String database = quoteSqlServer(catalog);
        String sql = "SELECT s.name AS schema_name, o.name "
                + "FROM " + database + ".sys.all_objects o JOIN " + database + ".sys.schemas s ON s.schema_id=o.schema_id "
                + "WHERE o.type = 'P' AND o.is_ms_shipped = " + (system ? "1" : "0")
                + (schema == null || schema.isBlank() ? "" : " AND s.name=?")
                + " ORDER BY schema_name,o.name";
        List<Item> result = new ArrayList<>();
        synchronized (session.connection()) {
            try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                if (schema != null && !schema.isBlank()) statement.setString(1, schema);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String name = Objects.toString(rows.getString(2), "");
                        if (!name.isBlank()) result.add(new Item(catalog, Objects.toString(rows.getString(1), ""), name,
                                system ? "Procedimiento almacenado del sistema" : ""));
                    }
                }
            }
        }
        return List.copyOf(result);
    }
    /** SQL Server scalar, inline-table and multi-statement table-valued functions. */
    public static List<Item> listSqlServerFunctions(JdbcSession session,String catalog,String schema,boolean system)throws SQLException{
        if(session.profile().type()!=DatabaseType.SQLSERVER||catalog==null||catalog.isBlank())return List.of();
        String database=quoteSqlServer(catalog),sql="SELECT s.name,o.name FROM "+database+".sys.objects o JOIN "+database+".sys.schemas s ON s.schema_id=o.schema_id WHERE o.type IN ('FN','IF','TF','FS','FT') AND o.is_ms_shipped="+(system?"1":"0")+(schema==null||schema.isBlank()?"":" AND s.name=?")+" ORDER BY s.name,o.name";List<Item> result=new ArrayList<>();
        try(PreparedStatement statement=session.connection().prepareStatement(sql)){if(schema!=null&&!schema.isBlank())statement.setString(1,schema);try(ResultSet rows=statement.executeQuery()){while(rows.next())result.add(new Item(catalog,rows.getString(1),rows.getString(2),system?"Función del sistema":""));}}return List.copyOf(result);
    }
    /** Database DML triggers and event notifications; server-scoped DDL triggers live under server objects. */
    public static List<Item> listSqlServerTriggers(JdbcSession session,String catalog,String schema)throws SQLException{
        if(session.profile().type()!=DatabaseType.SQLSERVER||catalog==null||catalog.isBlank())return List.of();String database=quoteSqlServer(catalog),sql="SELECT s.name,t.name,'Tabla' FROM "+database+".sys.triggers t JOIN "+database+".sys.objects o ON o.object_id=t.parent_id JOIN "+database+".sys.schemas s ON s.schema_id=o.schema_id WHERE t.parent_class=1 AND t.is_ms_shipped=0"+(schema==null||schema.isBlank()?"":" AND s.name=?")+" ORDER BY s.name,t.name";List<Item> result=new ArrayList<>();
        try(PreparedStatement statement=session.connection().prepareStatement(sql)){if(schema!=null&&!schema.isBlank())statement.setString(1,schema);try(ResultSet rows=statement.executeQuery()){while(rows.next())result.add(new Item(catalog,rows.getString(1),rows.getString(2),"Tabla: "+Objects.toString(rows.getString(3),"")));}}return List.copyOf(result);
    }
    public static List<Item> listSqlServerEvents(JdbcSession session,String catalog)throws SQLException{
        if(session.profile().type()!=DatabaseType.SQLSERVER||catalog==null||catalog.isBlank())return List.of();String database=quoteSqlServer(catalog),sql="SELECT name,parent_class_desc FROM "+database+".sys.event_notifications ORDER BY name";List<Item> result=new ArrayList<>();
        try(PreparedStatement statement=session.connection().prepareStatement(sql);ResultSet rows=statement.executeQuery()){while(rows.next())result.add(new Item(catalog,"",rows.getString(1),"Notificación "+Objects.toString(rows.getString(2),"")));}catch(SQLException ignored){}return List.copyOf(result);
    }

    /** MySQL/MariaDB routines are exposed through INFORMATION_SCHEMA rather than JDBC metadata. */
    public static List<Item> listMysqlRoutines(JdbcSession session, String database, String schema,
                                               boolean procedures) throws SQLException {
        if (session.profile().type() != DatabaseType.MYSQL && session.profile().type() != DatabaseType.MARIADB)
            return List.of();
        String owner = effectiveMysqlSchema(database, schema);
        return queryItems(session, mysqlRoutineSql(owner, procedures), owner,
                procedures ? "Procedimiento" : "Función", 3);
    }

    static String mysqlRoutineSql(String schema, boolean procedures) {
        String filter = schema == null || schema.isBlank() ? "" : " WHERE ROUTINE_SCHEMA=?";
        return "SELECT ROUTINE_SCHEMA, ROUTINE_NAME, DATA_TYPE FROM information_schema.ROUTINES"
                + filter + (filter.isBlank() ? " WHERE" : " AND")
                + " ROUTINE_TYPE='" + (procedures ? "PROCEDURE" : "FUNCTION") + "'"
                + " ORDER BY ROUTINE_SCHEMA, ROUTINE_NAME";
    }

    /** DML triggers and scheduled events share the same portable catalog boundary in both engines. */
    public static List<Item> listMysqlTriggers(JdbcSession session, String database, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.MYSQL && session.profile().type() != DatabaseType.MARIADB)
            return List.of();
        String owner = effectiveMysqlSchema(database, schema);
        return queryItems(session, mysqlTriggersSql(owner), owner, "Trigger", 3);
    }

    static String mysqlTriggersSql(String schema) {
        return "SELECT TRIGGER_SCHEMA, TRIGGER_NAME, EVENT_OBJECT_TABLE FROM information_schema.TRIGGERS"
                + (schema == null || schema.isBlank() ? "" : " WHERE TRIGGER_SCHEMA=?")
                + " ORDER BY TRIGGER_SCHEMA, TRIGGER_NAME";
    }

    public static List<Item> listMysqlEvents(JdbcSession session, String database, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.MYSQL && session.profile().type() != DatabaseType.MARIADB)
            return List.of();
        String owner = effectiveMysqlSchema(database, schema);
        return queryItems(session, mysqlEventsSql(owner), owner, "Evento", 3);
    }

    static String mysqlEventsSql(String schema) {
        return "SELECT EVENT_SCHEMA, EVENT_NAME, EVENT_TYPE FROM information_schema.EVENTS"
                + (schema == null || schema.isBlank() ? "" : " WHERE EVENT_SCHEMA=?")
                + " ORDER BY EVENT_SCHEMA, EVENT_NAME";
    }

    /** MySQL/MariaDB table partitions, excluding the summary row for unpartitioned tables. */
    public static List<Item> listMysqlPartitions(JdbcSession session, String database, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.MYSQL && session.profile().type() != DatabaseType.MARIADB)
            return List.of();
        return readMysqlPartitions(session, mysqlPartitionsSql(effectiveMysqlSchema(database, schema)),
                effectiveMysqlSchema(database, schema));
    }

    static String mysqlPartitionsSql(String schema) {
        String filter = schema == null || schema.isBlank() ? "" : " WHERE TABLE_SCHEMA=?";
        return "SELECT TABLE_SCHEMA, TABLE_NAME, PARTITION_NAME, PARTITION_METHOD, PARTITION_EXPRESSION, PARTITION_ORDINAL_POSITION"
                + " FROM information_schema.PARTITIONS" + filter
                + (filter.isBlank() ? " WHERE" : " AND") + " PARTITION_NAME IS NOT NULL"
                + " ORDER BY TABLE_SCHEMA, TABLE_NAME, PARTITION_ORDINAL_POSITION, PARTITION_NAME";
    }

    private static List<Item> readMysqlPartitions(JdbcSession session, String sql, String schema) throws SQLException {
        List<Item> result = new ArrayList<>();
        synchronized (session.connection()) {
            try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                if (sql.contains("?") && schema != null && !schema.isBlank()) statement.setString(1, schema);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String owner = Objects.toString(rows.getString(1), "");
                        String table = Objects.toString(rows.getString(2), "");
                        String partition = Objects.toString(rows.getString(3), "");
                        if (table.isBlank() || partition.isBlank()) continue;
                        String method = Objects.toString(rows.getString(4), "");
                        String expression = Objects.toString(rows.getString(5), "");
                        String detail = "Partición" + (method.isBlank() ? "" : " · " + method)
                                + (expression.isBlank() ? "" : " · " + expression);
                        result.add(new Item(null, owner, table + "." + partition, detail));
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    private static String effectiveMysqlSchema(String database, String schema) {
        return schema == null || schema.isBlank() ? Objects.toString(database, "") : schema;
    }

    /** SQLite keeps triggers in the schema catalog; JDBC does not expose them through getTables(). */
    public static List<Item> listSqliteTriggers(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLITE) return List.of();
        return queryItems(session, sqliteTriggersSql(), null, "Trigger", 3);
    }

    static String sqliteTriggersSql() {
        return "SELECT 'main', name, tbl_name FROM sqlite_master"
                + " WHERE type='trigger' AND name NOT LIKE 'sqlite_%' ORDER BY name";
    }

    /** PostgreSQL native catalog objects that JDBC does not expose consistently. */
    public static List<Item> listPostgresMaterializedViews(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT schemaname, matviewname FROM pg_catalog.pg_matviews"
                + (schema == null || schema.isBlank() ? "" : " WHERE schemaname=?")
                + " ORDER BY schemaname, matviewname";
        return queryItems(session, sql, schema, "Vista materializada");
    }

    public static List<Item> listPostgresSequences(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT schemaname, sequencename FROM pg_catalog.pg_sequences"
                + (schema == null || schema.isBlank() ? "" : " WHERE schemaname=?")
                + " ORDER BY schemaname, sequencename";
        return queryItems(session, sql, schema, "Secuencia");
    }

    public static List<Item> listPostgresDomains(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT n.nspname, t.typname FROM pg_catalog.pg_type t "
                + "JOIN pg_catalog.pg_namespace n ON n.oid=t.typnamespace "
                + "WHERE t.typtype='d'" + (schema == null || schema.isBlank() ? "" : " AND n.nspname=?")
                + " ORDER BY n.nspname, t.typname";
        return queryItems(session, sql, schema, "Dominio");
    }

    public static List<Item> listPostgresTypes(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT n.nspname, t.typname FROM pg_catalog.pg_type t "
                + "JOIN pg_catalog.pg_namespace n ON n.oid=t.typnamespace "
                + "WHERE t.typtype IN ('c','e','r') AND NOT EXISTS "
                + "(SELECT 1 FROM pg_catalog.pg_class c WHERE c.reltype=t.oid)"
                + (schema == null || schema.isBlank() ? "" : " AND n.nspname=?")
                + " ORDER BY n.nspname, t.typname";
        return queryItems(session, sql, schema, "Tipo");
    }

    public static List<Item> listPostgresExtensions(JdbcSession session) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        return queryItems(session, "SELECT '', extname FROM pg_catalog.pg_extension ORDER BY extname", null, "Extensión");
    }

    public static List<Item> listPostgresForeignTables(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT n.nspname, c.relname FROM pg_catalog.pg_foreign_table f "
                + "JOIN pg_catalog.pg_class c ON c.oid=f.ftrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace"
                + (schema == null || schema.isBlank() ? "" : " WHERE n.nspname=?")
                + " ORDER BY n.nspname, c.relname";
        return queryItems(session, sql, schema, "Tabla externa");
    }

    public static List<Item> listPostgresTriggers(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        String sql = "SELECT n.nspname, t.tgname, c.relname FROM pg_catalog.pg_trigger t "
                + "JOIN pg_catalog.pg_class c ON c.oid=t.tgrelid JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace "
                + "WHERE NOT t.tgisinternal" + (schema == null || schema.isBlank() ? "" : " AND n.nspname=?")
                + " ORDER BY n.nspname, t.tgname";
        return queryItems(session, sql, schema, "Trigger", 3);
    }

    /** PostgreSQL declarative partitions are represented by pg_inherits. */
    public static List<Item> listPostgresPartitions(JdbcSession session, String schema) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        return queryItems(session, postgresPartitionsSql(schema), schema, "Partición", 3);
    }

    static String postgresPartitionsSql(String schema) {
        String filter = schema == null || schema.isBlank()
                ? "child_ns.nspname NOT IN ('pg_catalog','information_schema')"
                : "child_ns.nspname=?";
        return "SELECT child_ns.nspname, child.relname, parent_ns.nspname || '.' || parent.relname "
                + "FROM pg_catalog.pg_inherits inheritance "
                + "JOIN pg_catalog.pg_class child ON child.oid=inheritance.inhrelid "
                + "JOIN pg_catalog.pg_namespace child_ns ON child_ns.oid=child.relnamespace "
                + "JOIN pg_catalog.pg_class parent ON parent.oid=inheritance.inhparent "
                + "JOIN pg_catalog.pg_namespace parent_ns ON parent_ns.oid=parent.relnamespace "
                + "WHERE child.relkind IN ('r','p') AND " + filter
                + " ORDER BY child_ns.nspname, child.relname";
    }

    /** Lists PostgreSQL routines from pg_proc with their identity arguments.
     * JDBC drivers do not expose procedures consistently, and functions can
     * be overloaded, so the native catalog is the authoritative adapter path. */
    public static List<Item> listPostgresRoutines(JdbcSession session, String schema, boolean procedures) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return List.of();
        return queryItems(session, postgresRoutineSql(schema, procedures), schema,
                procedures ? "Procedimiento" : "Función", 3);
    }

    static String postgresRoutineSql(String schema, boolean procedures) {
        String kind = procedures ? "p" : "f";
        String filter = schema == null || schema.isBlank()
                ? "n.nspname NOT IN ('pg_catalog','information_schema')"
                : "n.nspname=?";
        return "SELECT n.nspname, p.proname, pg_get_function_identity_arguments(p.oid) "
                + "FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace "
                + "WHERE p.prokind='" + kind + "' AND " + filter
                + " ORDER BY n.nspname, p.proname, pg_get_function_identity_arguments(p.oid)";
    }

    /** Oracle ALL_* views are available to ordinary users; DBA_* is intentionally not required. */
    public static List<Item> listOracleMaterializedViews(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, mview_name FROM all_mviews" + ownerClause(owner) + " ORDER BY owner, mview_name", owner, "Vista materializada");
    }

    public static List<Item> listOracleSequences(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT sequence_owner, sequence_name FROM all_sequences" + ownerClause(owner) + " ORDER BY sequence_owner, sequence_name", owner, "Secuencia");
    }

    public static List<Item> listOraclePackages(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, object_name FROM all_objects WHERE object_type='PACKAGE'" + ownerClause(owner) + " ORDER BY owner, object_name", owner, "Package");
    }

    public static List<Item> listOracleTypes(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, type_name FROM all_types" + ownerClause(owner) + " ORDER BY owner, type_name", owner, "Tipo");
    }

    public static List<Item> listOracleSynonyms(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, synonym_name FROM all_synonyms" + ownerClause(owner) + " ORDER BY owner, synonym_name", owner, "Sinónimo");
    }

    public static List<Item> listOracleJobs(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, job_name FROM all_scheduler_jobs" + ownerClause(owner) + " ORDER BY owner, job_name", owner, "Job");
    }

    public static List<Item> listOracleTriggers(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return queryItems(session, "SELECT owner, trigger_name, table_name FROM all_triggers" + ownerClause(owner) + " ORDER BY owner, trigger_name", owner, "Trigger", 3);
    }

    /** Oracle table partitions available through the ordinary ALL_* catalog views. */
    public static List<Item> listOraclePartitions(JdbcSession session, String owner) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        return readOraclePartitions(session, oraclePartitionsSql(owner), owner);
    }

    static String oraclePartitionsSql(String owner) {
        return "SELECT table_owner, table_name, partition_name, partition_position FROM all_tab_partitions"
                + " WHERE partition_name IS NOT NULL"
                + (owner == null || owner.isBlank() ? "" : " AND table_owner=?")
                + " ORDER BY table_owner, table_name, partition_position, partition_name";
    }

    private static List<Item> readOraclePartitions(JdbcSession session, String sql, String owner) throws SQLException {
        List<Item> result = new ArrayList<>();
        synchronized (session.connection()) {
            try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                if (sql.contains("?") && owner != null && !owner.isBlank()) statement.setString(1, owner);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String tableOwner = Objects.toString(rows.getString(1), "");
                        String table = Objects.toString(rows.getString(2), "");
                        String partition = Objects.toString(rows.getString(3), "");
                        if (table.isBlank() || partition.isBlank()) continue;
                        String position = Objects.toString(rows.getString(4), "");
                        result.add(new Item(null, tableOwner, table + "." + partition,
                                "Partición" + (position.isBlank() ? "" : " · posición " + position)));
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    /** Lists Oracle functions/procedures from ALL_PROCEDURES.
     * Package members are classified through ALL_ARGUMENTS because Oracle
     * reports them with OBJECT_TYPE=PACKAGE rather than FUNCTION/PROCEDURE. */
    public static List<Item> listOracleRoutines(JdbcSession session, String owner, boolean functions) throws SQLException {
        if (session.profile().type() != DatabaseType.ORACLE) return List.of();
        List<Item> result = new ArrayList<>();
        String sql = oracleRoutineSql(owner, functions);
        synchronized (session.connection()) {
            try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                int parameter = 1;
                if (owner != null && !owner.isBlank()) statement.setString(parameter++, owner);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String routineOwner = Objects.toString(rows.getString(1), "");
                        String objectName = Objects.toString(rows.getString(2), "");
                        String subprogram = Objects.toString(rows.getString(3), "");
                        String overload = Objects.toString(rows.getString(4), "");
                        if (objectName.isBlank()) continue;
                        String name = subprogram.isBlank() ? objectName : objectName + "." + subprogram;
                        String detail = (functions ? "Función" : "Procedimiento")
                                + (overload.isBlank() ? "" : " · Sobrecarga " + overload);
                        result.add(new Item(null, routineOwner, name, detail));
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    static String oracleRoutineSql(String owner, boolean functions) {
        String packageRoutine = "(object_type='PACKAGE' AND procedure_name IS NOT NULL AND "
                + (functions ? "EXISTS" : "NOT EXISTS")
                + " (SELECT 1 FROM all_arguments a WHERE a.owner=all_procedures.owner"
                + " AND a.object_id=all_procedures.object_id"
                + " AND a.subprogram_id=all_procedures.subprogram_id AND a.position=0))";
        return "SELECT owner, object_name, procedure_name, overload FROM all_procedures WHERE (object_type='"
                + (functions ? "FUNCTION" : "PROCEDURE") + "' OR " + packageRoutine + ")"
                + (owner == null || owner.isBlank() ? "" : " AND owner=?")
                + " ORDER BY owner, object_name, procedure_name, overload";
    }

    private static String ownerClause(String owner) { return owner == null || owner.isBlank() ? "" : " WHERE owner=?"; }

    private static List<Item> queryItems(JdbcSession session, String sql, String parameter, String remarks) throws SQLException {
        return queryItems(session, sql, parameter, remarks, 0);
    }

    private static List<Item> queryItems(JdbcSession session, String sql, String parameter, String remarks, int detailColumn) throws SQLException {
        List<Item> result = new ArrayList<>();
        synchronized (session.connection()) {
            try (PreparedStatement statement = session.connection().prepareStatement(sql)) {
                if (sql.contains("?") && parameter != null) statement.setString(1, parameter);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String owner = Objects.toString(rows.getString(1), "");
                        String name = Objects.toString(rows.getString(2), "");
                        if (!name.isBlank()) {
                            String detail = detailColumn > 0 ? remarks + " · " + Objects.toString(rows.getString(detailColumn), "") : remarks;
                            result.add(new Item(null, owner, name, detail));
                        }
                    }
                }
            }
        }
        return List.copyOf(result);
    }
    private static boolean readSqlServerUserObjects(JdbcSession session,String catalog,String schema,boolean views,Map<String,Item> found){
        String database=quoteSqlServer(catalog);
        String sql="SELECT s.name AS TABLE_SCHEM, o.name AS TABLE_NAME FROM "+database+".sys."+(views?"views":"tables")+
                " o JOIN "+database+".sys.schemas s ON s.schema_id=o.schema_id WHERE "+(views?"o.is_ms_shipped=0":"o.is_ms_shipped=0")+
                (schema==null||schema.isBlank()?"":" AND s.name=?")+" ORDER BY s.name,o.name";
        try{
            synchronized(session.connection()){
                try(PreparedStatement statement=session.connection().prepareStatement(sql)){
                    if(schema!=null&&!schema.isBlank())statement.setString(1,schema);
                    try(ResultSet rows=statement.executeQuery()){
                        while(rows.next()){
                            String sch=Objects.toString(rows.getString("TABLE_SCHEM"),""),name=Objects.toString(rows.getString("TABLE_NAME"),"");
                            if(!name.isBlank())found.putIfAbsent((catalog+"\0"+sch+"\0"+name).toLowerCase(Locale.ROOT),new Item(catalog,sch,name,""));
                        }
                    }
                }
            }
            return true;
        }catch(SQLException error){ return false; }
    }
    private static void readSqlServerInformationSchema(JdbcSession session,String catalog,String schema,boolean views,Map<String,Item> found){
        String sql="SELECT TABLE_SCHEMA,TABLE_NAME,TABLE_TYPE FROM "+quoteSqlServer(catalog)+".INFORMATION_SCHEMA.TABLES WHERE "+
                (views?"TABLE_TYPE='VIEW'":"TABLE_TYPE='BASE TABLE'")+
                (schema==null||schema.isBlank()?"":" AND TABLE_SCHEMA=?")+" ORDER BY TABLE_SCHEMA,TABLE_NAME";
        try(PreparedStatement statement=session.connection().prepareStatement(sql)){
            if(schema!=null&&!schema.isBlank())statement.setString(1,schema);
            try(ResultSet rows=statement.executeQuery()){
                while(rows.next()){
                    String sch=Objects.toString(rows.getString(1),""),name=Objects.toString(rows.getString(2),"");
                    if(!name.isBlank())found.putIfAbsent((catalog+"\0"+sch+"\0"+name).toLowerCase(Locale.ROOT),new Item(catalog,sch,name,""));
                }
            }
        }catch(SQLException ignored){ }
    }
    private static String quoteSqlServer(String value){return "["+value.replace("]", "]]" )+"]";}
    private static void read(DatabaseMetaData metadata,String catalog,String schema,String[] types,boolean views,Map<String,Item> found)throws SQLException{
        try(ResultSet rows=metadata.getTables(catalog,schema,"%",types)){while(rows.next()){String type=optional(rows,"TABLE_TYPE"),name=optional(rows,"TABLE_NAME");if(name.isBlank()||!wanted(type,views))continue;String cat=optional(rows,"TABLE_CAT"),sch=optional(rows,"TABLE_SCHEM");found.putIfAbsent((cat+"\0"+sch+"\0"+name).toLowerCase(Locale.ROOT),new Item(cat,sch,name,optional(rows,"REMARKS")));}}
    }
    private static void readMysqlInformationSchema(JdbcSession session,String database,boolean views,Map<String,Item> found)throws SQLException{
        if(database==null||database.isBlank())return;String sql="SELECT TABLE_CATALOG,TABLE_SCHEMA,TABLE_NAME,TABLE_TYPE,TABLE_COMMENT FROM information_schema.TABLES WHERE TABLE_SCHEMA=? ORDER BY TABLE_NAME";
        synchronized(session.connection()){try(PreparedStatement statement=session.connection().prepareStatement(sql)){statement.setString(1,database);try(ResultSet rows=statement.executeQuery()){while(rows.next()){String type=rows.getString("TABLE_TYPE");if(!wanted(type,views))continue;String cat=Objects.toString(rows.getString("TABLE_CATALOG"),""),sch=Objects.toString(rows.getString("TABLE_SCHEMA"),""),name=rows.getString("TABLE_NAME");found.putIfAbsent((cat+"\0"+sch+"\0"+name).toLowerCase(Locale.ROOT),new Item(cat,sch,name,Objects.toString(rows.getString("TABLE_COMMENT"),"")));}}}}
    }
    static boolean wanted(String type,boolean views){String value=Objects.toString(type,"").toUpperCase(Locale.ROOT);boolean view=value.contains("VIEW");return views?view:!view&&(value.contains("TABLE")||value.contains("TEMPORARY"));}
    private static String optional(ResultSet rows,String name){try{return Objects.toString(rows.getString(name),"");}catch(SQLException error){return "";}}
}
