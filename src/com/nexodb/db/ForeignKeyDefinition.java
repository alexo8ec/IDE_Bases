package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.*;
import static com.nexodb.util.I18n.tr;

/** Ordered mappings belong to one constraint, including composite and self-referencing keys. */
public record ForeignKeyDefinition(String database,String table,String name,String parentDatabase,String parentTable,
                                   List<ColumnPair> columns,String onDelete,String onUpdate) {
    public record ColumnPair(String local,String referenced) {}
    public ForeignKeyDefinition {columns=List.copyOf(columns);}
    public String key(){return database+"\0"+table+"\0"+name;}
    private String addClause(String quote){
        if(name==null||name.isBlank()||name.codePointCount(0,name.length())>64||columns.isEmpty())throw new IllegalArgumentException(tr("Completa el nombre y las columnas de la relación (máximo 64 caracteres)."));
        Set<String> local=new HashSet<>(),parent=new HashSet<>();
        for(ColumnPair pair:columns){
            if(pair.local()==null||pair.local().isBlank()||pair.referenced()==null||pair.referenced().isBlank()||!local.add(pair.local())||!parent.add(pair.referenced()))throw new IllegalArgumentException(tr("Selecciona columnas distintas y completas en cada fila de la relación."));
        }
        for(String action:List.of(onDelete,onUpdate))if(!Set.of("NO ACTION","RESTRICT","CASCADE","SET NULL").contains(action))throw new IllegalArgumentException(tr("Acción referencial no válida."));
        return "ADD CONSTRAINT "+VisualQuery.quote(name,quote)+" FOREIGN KEY ("+String.join(", ",columns.stream().map(p->VisualQuery.quote(p.local(),quote)).toList())+")\nREFERENCES "+VisualQuery.qualified(parentDatabase,parentTable,quote)+" ("+String.join(", ",columns.stream().map(p->VisualQuery.quote(p.referenced(),quote)).toList())+")\nON DELETE "+onDelete+" ON UPDATE "+onUpdate;
    }
    public String createSql(String quote){return "ALTER TABLE "+VisualQuery.qualified(database,table,quote)+"\n"+addClause(quote)+";\n";}
    public String dropSql(DatabaseType type,String quote){return "ALTER TABLE "+VisualQuery.qualified(database,table,quote)+"\n"+dropClause(type,quote)+";\n";}
    private String dropClause(DatabaseType type,String quote){
        if(name==null||name.isBlank())throw new IllegalArgumentException(tr("La relación no tiene un nombre disponible."));
        return (type==DatabaseType.MYSQL||type==DatabaseType.MARIADB?"DROP FOREIGN KEY ":"DROP CONSTRAINT ")+VisualQuery.quote(name,quote);
    }
    public String replaceSql(ForeignKeyDefinition previous,DatabaseType type,String quote){
        if(!Objects.equals(database,previous.database)||!table.equals(previous.table))throw new IllegalArgumentException(tr("No se puede cambiar la tabla hija al modificar una relación."));
        if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB)return previous.dropSql(type,quote)+createSql(quote);
        throw new IllegalArgumentException(tr("La modificación visual de relaciones está disponible para MySQL y MariaDB."));
    }
    /** Reads all foreign keys in one catalog query where the engine exposes a stable information schema. */
    public static List<ForeignKeyDefinition> readAll(Connection connection,DatabaseType type,String database,Collection<String> tables)throws SQLException{
        String sql=catalogQuery(type);
        if(sql==null){List<ForeignKeyDefinition> fallback=new ArrayList<>();for(String table:tables)fallback.addAll(read(connection,type,database,table));return fallback;}
        record GroupKey(String table,String name,String parentDatabase,String parentTable,String delete,String update){}
        Map<GroupKey,SortedMap<Integer,ColumnPair>> grouped=new LinkedHashMap<>();
        try(PreparedStatement statement=connection.prepareStatement(sql)){
            if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB||type==DatabaseType.POSTGRESQL||type==DatabaseType.ORACLE)statement.setString(1,database);
            try(ResultSet rows=statement.executeQuery()){while(rows.next()){
                String delete=normalizeAction(rows.getString("on_delete")),update=normalizeAction(rows.getString("on_update"));
                GroupKey key=new GroupKey(rows.getString("fk_table"),rows.getString("fk_name"),rows.getString("pk_db"),rows.getString("pk_table"),delete,update);
                grouped.computeIfAbsent(key,ignored->new TreeMap<>()).put(rows.getInt("seq"),new ColumnPair(rows.getString("fk_column"),rows.getString("pk_column")));
            }}
        }
        List<ForeignKeyDefinition> result=new ArrayList<>();for(var entry:grouped.entrySet()){GroupKey key=entry.getKey();result.add(new ForeignKeyDefinition(database,key.table(),key.name(),key.parentDatabase(),key.parentTable(),new ArrayList<>(entry.getValue().values()),key.delete(),key.update()));}return result;
    }
    static String catalogQuery(DatabaseType type){return switch(type){
            case MYSQL,MARIADB->"SELECT k.TABLE_NAME fk_table,k.CONSTRAINT_NAME fk_name,k.REFERENCED_TABLE_SCHEMA pk_db,k.REFERENCED_TABLE_NAME pk_table,k.COLUMN_NAME fk_column,k.REFERENCED_COLUMN_NAME pk_column,k.ORDINAL_POSITION seq,COALESCE(r.DELETE_RULE,'NO ACTION') on_delete,COALESCE(r.UPDATE_RULE,'NO ACTION') on_update FROM information_schema.KEY_COLUMN_USAGE k LEFT JOIN information_schema.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA=k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME=k.CONSTRAINT_NAME AND r.TABLE_NAME=k.TABLE_NAME WHERE k.CONSTRAINT_SCHEMA=? AND k.REFERENCED_TABLE_NAME IS NOT NULL ORDER BY k.TABLE_NAME,k.CONSTRAINT_NAME,k.ORDINAL_POSITION";
            case SQLSERVER->"SELECT t.name fk_table,fk.name fk_name,DB_NAME() pk_db,pt.name pk_table,c.name fk_column,pc.name pk_column,fkc.constraint_column_id seq,fk.delete_referential_action_desc on_delete,fk.update_referential_action_desc on_update FROM sys.foreign_keys fk JOIN sys.foreign_key_columns fkc ON fkc.constraint_object_id=fk.object_id JOIN sys.tables t ON t.object_id=fk.parent_object_id JOIN sys.schemas s ON s.schema_id=t.schema_id JOIN sys.tables pt ON pt.object_id=fk.referenced_object_id JOIN sys.columns c ON c.object_id=fk.parent_object_id AND c.column_id=fkc.parent_column_id JOIN sys.columns pc ON pc.object_id=fk.referenced_object_id AND pc.column_id=fkc.referenced_column_id WHERE t.is_ms_shipped=0 ORDER BY t.name,fk.name,fkc.constraint_column_id";
            case POSTGRESQL->"SELECT tc.table_name fk_table,tc.constraint_name fk_name,ccu.table_schema pk_db,ccu.table_name pk_table,kcu.column_name fk_column,ccu.column_name pk_column,kcu.ordinal_position seq,COALESCE(rc.delete_rule,'NO ACTION') on_delete,COALESCE(rc.update_rule,'NO ACTION') on_update FROM information_schema.table_constraints tc JOIN information_schema.key_column_usage kcu ON kcu.constraint_schema=tc.constraint_schema AND kcu.constraint_name=tc.constraint_name AND kcu.table_schema=tc.table_schema AND kcu.table_name=tc.table_name JOIN information_schema.constraint_column_usage ccu ON ccu.constraint_schema=tc.constraint_schema AND ccu.constraint_name=tc.constraint_name LEFT JOIN information_schema.referential_constraints rc ON rc.constraint_schema=tc.constraint_schema AND rc.constraint_name=tc.constraint_name WHERE tc.constraint_type='FOREIGN KEY' AND tc.table_schema=? ORDER BY tc.table_name,tc.constraint_name,kcu.ordinal_position";
            case ORACLE->"SELECT acc.table_name fk_table,acc.constraint_name fk_name,rc.owner pk_db,rcc.table_name pk_table,acc.column_name fk_column,rcc.column_name pk_column,acc.position seq,COALESCE(ac.delete_rule,'NO ACTION') on_delete,'NO ACTION' on_update FROM all_constraints ac JOIN all_cons_columns acc ON acc.owner=ac.owner AND acc.constraint_name=ac.constraint_name JOIN all_constraints rc ON rc.owner=ac.r_owner AND rc.constraint_name=ac.r_constraint_name JOIN all_cons_columns rcc ON rcc.owner=rc.owner AND rcc.constraint_name=rc.constraint_name AND rcc.position=acc.position WHERE ac.constraint_type='R' AND ac.owner=? ORDER BY acc.table_name,acc.constraint_name,acc.position";
            default->null;
        };}
    private static String normalizeAction(String action){String value=Objects.toString(action,"NO ACTION").replace('_',' ').toUpperCase(Locale.ROOT);return switch(value){case "CASCADE","SET NULL","RESTRICT","NO ACTION"->value;default->"SET DEFAULT";};}
    public static List<ForeignKeyDefinition> read(Connection connection,DatabaseType type,String database,String table)throws SQLException{
        boolean catalogs=SchemaMetadataReader.catalogNamespace(type);
        record Header(String name,String parentDatabase,String parent,String delete,String update){}
        Map<Header,SortedMap<Integer,ColumnPair>> keys=new LinkedHashMap<>();
        try(ResultSet rows=connection.getMetaData().getImportedKeys(catalogs?database:null,catalogs?null:database,table)){
            while(rows.next()){
                String parentDatabase=rows.getString(catalogs?"PKTABLE_CAT":"PKTABLE_SCHEM");
                Header header=new Header(rows.getString("FK_NAME"),parentDatabase,rows.getString("PKTABLE_NAME"),action(rows.getInt("DELETE_RULE")),action(rows.getInt("UPDATE_RULE")));
                keys.computeIfAbsent(header,k->new TreeMap<>()).put(rows.getInt("KEY_SEQ"),new ColumnPair(rows.getString("FKCOLUMN_NAME"),rows.getString("PKCOLUMN_NAME")));
            }
        }
        return keys.entrySet().stream().map(e->new ForeignKeyDefinition(database,table,e.getKey().name(),e.getKey().parentDatabase(),e.getKey().parent(),new ArrayList<>(e.getValue().values()),e.getKey().delete(),e.getKey().update())).toList();
    }
    private static String action(int rule){return switch(rule){case DatabaseMetaData.importedKeyCascade->"CASCADE";case DatabaseMetaData.importedKeySetNull->"SET NULL";case DatabaseMetaData.importedKeyRestrict->"RESTRICT";case DatabaseMetaData.importedKeyNoAction->"NO ACTION";default->"SET DEFAULT";};}
    /** Confirmed DDL must never implicitly commit an editor transaction or leave its read-only state changed. */
    public static void apply(JdbcSession session,String sql)throws Exception{
        if(session.profile().readOnly())throw new SQLException(tr("La conexión es de solo lectura."));
        synchronized(session.connection()){
            if(!session.getAutoCommit())throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
            boolean readOnly=session.getReadOnly();
            try{if(readOnly)session.setReadOnly(false);session.execute(sql,1);}
            finally{if(readOnly)session.setReadOnly(true);}
        }
    }
    /** MySQL validates duplicate constraint names before a combined DROP/ADD. Use two DDLs and restore the old FK if ADD fails. */
    public static void replace(JdbcSession session,ForeignKeyDefinition previous,ForeignKeyDefinition replacement,String quote)throws Exception{
        DatabaseType type=session.profile().type();if(type!=DatabaseType.MYSQL&&type!=DatabaseType.MARIADB)throw new SQLException(tr("La modificación visual de relaciones está disponible para MySQL y MariaDB."));
        String preview=replacement.replaceSql(previous,type,quote),drop=previous.dropSql(type,quote),add=replacement.createSql(quote),restore=previous.createSql(quote);if(preview.isBlank())throw new SQLException(tr("No hay cambios de relación para aplicar."));
        if(session.profile().readOnly())throw new SQLException(tr("La conexión es de solo lectura."));
        synchronized(session.connection()){
            if(!session.getAutoCommit())throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
            boolean readOnly=session.getReadOnly(),dropped=false;
            try{
                if(readOnly)session.setReadOnly(false);session.execute(drop,1);dropped=true;session.execute(add,1);
            }catch(Exception failure){
                if(dropped)try{session.execute(restore,1);}catch(Exception restoreFailure){failure.addSuppressed(restoreFailure);throw new SQLException(tr("No se pudo aplicar la nueva relación ni restaurar la anterior. Revisa la estructura de la tabla inmediatamente."),failure);}
                throw new SQLException(tr("No se pudo aplicar la nueva relación; la relación anterior fue restaurada y continúa activa."),failure);
            }finally{if(readOnly)session.setReadOnly(true);}
        }
    }
}
