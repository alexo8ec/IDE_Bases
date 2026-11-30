package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.*;

/** Reliable browser listing, including system schemas and drivers using BASE/SYSTEM TABLE names. */
public final class SchemaObjectLister {
    public record Item(String catalog,String schema,String name,String remarks) {}
    private SchemaObjectLister(){}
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
