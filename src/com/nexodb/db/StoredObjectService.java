package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import static com.nexodb.util.I18n.tr;

/** DDL seguro para objetos programables de MySQL/MariaDB y SQL Server. */
public final class StoredObjectService {
    public record Definition(String sql,String sqlMode,String charset,String collation) {
        public String hash(){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((sql+"\0"+sqlMode+"\0"+charset+"\0"+collation).getBytes(StandardCharsets.UTF_8)));}catch(Exception error){throw new IllegalStateException(error);}}
    }
    public record Header(int start,int end,String name) {}
    private StoredObjectService(){}
    public static boolean supported(DatabaseType type){return type==DatabaseType.MYSQL||type==DatabaseType.MARIADB||type==DatabaseType.SQLSERVER;}
    public static SchemaItem.Kind objectKind(SchemaItem.Kind kind){return switch(kind){case VIEWS,VIEW->SchemaItem.Kind.VIEW;case PROCEDURES,PROCEDURE->SchemaItem.Kind.PROCEDURE;case FUNCTIONS,FUNCTION->SchemaItem.Kind.FUNCTION;case TRIGGERS,TRIGGER->SchemaItem.Kind.TRIGGER;case EVENTS,EVENT->SchemaItem.Kind.EVENT;default->null;};}
    public static String quote(String name){if(name==null||name.isBlank()||name.length()>64||name.indexOf('\0')>=0)throw new IllegalArgumentException("Nombre de objeto no válido (1 a 64 caracteres).");return "`"+name.replace("`","``")+"`";}
    public static String quoteSqlServer(String name){if(name==null||name.isBlank()||name.length()>128||name.indexOf('\0')>=0)throw new IllegalArgumentException("Nombre de objeto no válido (1 a 128 caracteres).");return "["+name.replace("]","]]" )+"]";}
    private static boolean sqlServer(SchemaItem item){return item!=null&&item.schema()!=null&&!item.schema().isBlank();}
    private static String sqlServerSchema(SchemaItem item){return item.schema()==null||item.schema().isBlank()?"dbo":item.schema();}
    public static String namespace(SchemaItem item){if(item.catalog()!=null&&!item.catalog().isBlank())return item.catalog();if(item.schema()!=null&&!item.schema().isBlank())return item.schema();if(item.kind()==SchemaItem.Kind.SCHEMA)return item.name();throw new IllegalArgumentException("Selecciona una base de datos.");}
    public static String qualified(SchemaItem item){return sqlServer(item)?quoteSqlServer(sqlServerSchema(item))+"."+quoteSqlServer(item.name()):quote(namespace(item))+"."+quote(item.name());}

    public static Definition read(JdbcSession session, SchemaItem item) throws SQLException {
        requireEngine(session);
        var connection = session.connection();
        synchronized (connection) {
            if(session.profile().type()==DatabaseType.SQLSERVER){
                String ddl = "";
                String query = "SELECT OBJECT_DEFINITION(OBJECT_ID(@object_name))";
                String scoped = catalogExecutor(item) + " N'" + query + "', N'@object_name nvarchar(517)', ?";
                try(PreparedStatement statement=session.connection().prepareStatement(scoped)){
                    statement.setString(1,qualified(item));try(ResultSet rows=statement.executeQuery()){if(rows.next())ddl=Objects.toString(rows.getString(1),"");}
                }
                if(ddl.isBlank())throw new SQLException("SQL Server no devolvió la definición. Revisa VIEW DEFINITION y los permisos del esquema.");
                return new Definition(ddl, "", "", "");
            }
            String catalog = namespace(item);
            String previous = connection.getCatalog();
            if (catalog.equals(previous)) return readMysql(connection, item);
            // SHOW CREATE can qualify names differently depending on the default database.
            if (previous == null || previous.isBlank()) {
                try (var reader = session.openAuxiliary(true)) {
                    reader.connection().setCatalog(catalog);
                    return readMysql(reader.connection(), item);
                } catch (SQLException error) {
                    throw error;
                } catch (Exception error) {
                    throw new SQLException(tr("No se pudo cerrar la sesión de lectura de la definición."), error);
                }
            }
            try (var pin = ManagedConnection.pin(connection)) {
                SQLException failure = null;
                try {
                    connection.setCatalog(catalog);
                    return readMysql(connection, item);
                } catch (SQLException error) {
                    failure = error;
                    throw error;
                } finally {
                    try {
                        connection.setCatalog(previous);
                    } catch (SQLException reset) {
                        ManagedConnection.requireReconnect(connection);
                        if (failure == null) throw reset;
                        failure.addSuppressed(reset);
                    }
                }
            }
        }
    }

    private static Definition readMysql(Connection connection, SchemaItem item) throws SQLException {
        String ddl = "", mode = "", charset = "", collation = "";
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SHOW CREATE " + item.kind().name() + " " + qualified(item))) {
            if (!rows.next()) throw new SQLException(tr("El objeto no existe o no tienes acceso a su definición."));
            var meta = rows.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String name = meta.getColumnLabel(i).toLowerCase(Locale.ROOT);
                String value = Objects.toString(rows.getString(i), "");
                if (name.startsWith("create ") || name.equals("sql original statement")) ddl = value;
                else if (name.equals("sql_mode")) mode = value;
                else if (name.equals("character_set_client")) charset = value;
                else if (name.equals("collation_connection")) collation = value;
            }
        }
        if (ddl.isBlank()) throw new SQLException(tr("El servidor no devolvió la definición completa. Revisa los permisos SHOW CREATE."));
        return new Definition(ddl, mode, charset, collation);
    }

    public static Header header(String sql,SchemaItem.Kind kind){
        var tokens=SqlScriptTools.tokens(sql);
        if(tokens.isEmpty()||!tokens.get(0).is("CREATE"))throw new IllegalArgumentException("El editor requiere una única definición CREATE "+kind+".");
        for(int i=1;i+1<tokens.size();i++)if(tokens.get(i).is(kind.name())&&Character.isLetter(sql.charAt(tokens.get(i).start()))){
            var token=tokens.get(i+1);int end=token.end();String name=token.text();
            if(i+3<tokens.size()&&tokens.get(i+2).is(".")){end=tokens.get(i+3).end();name=tokens.get(i+3).text();}
            return new Header(token.start(),end,name);
        }
        throw new IllegalArgumentException("No se encontró el nombre CREATE "+kind+".");
    }
    public static String withName(String sql,SchemaItem.Kind kind,String qualified){Header h=header(sql,kind);return sql.substring(0,h.start())+qualified+sql.substring(h.end());}

    /** Returns the identifier parts of an object declaration in a schema file. */
    public static List<String> declaredName(String sql, DatabaseType dialect, String kind) {
        List<QueryEditSupport.Token> tokens = QueryEditSupport.tokenize(Objects.toString(sql, ""), dialect);
        for (int index = 0; index + 2 < tokens.size(); index++) {
            var first = tokens.get(index);
            if (!first.keyword("CREATE") && !first.keyword("ALTER")) continue;
            int type = index + 1;
            if (tokens.get(type).keyword("OR")) type += 2;
            if (type < tokens.size() && kind.equals("VIEW") && tokens.get(type).keyword("MATERIALIZED")) type++;
            if (type + 1 >= tokens.size()) continue;
            var objectType = tokens.get(type);
            if (!objectType.keyword(kind) && !(kind.equals("PROCEDURE") && objectType.keyword("PROC"))) continue;
            int name = type + 1;
            if (tokens.get(name).keyword("IF")) name += 3;
            List<String> parts = new ArrayList<>();
            while (name < tokens.size() && tokens.get(name).name()) {
                var part = tokens.get(name);
                parts.add(dialect == DatabaseType.POSTGRESQL && !part.identifier()
                        ? part.value().toLowerCase(Locale.ROOT) : part.value());
                if (name + 1 >= tokens.size() || !tokens.get(name + 1).keyword(".")) return List.copyOf(parts);
                name += 2;
            }
        }
        return List.of();
    }

    public static String template(SchemaItem item){
        String name=qualified(item);if(sqlServer(item))return sqlServerTemplate(item,name);
        return switch(item.kind()){
            case VIEW->"CREATE VIEW "+name+" AS\nSELECT 1 AS id;\n";
            case PROCEDURE->"CREATE PROCEDURE "+name+"(IN p_id INT)\nBEGIN\n    DECLARE v_resultado INT DEFAULT 0;\n    SET v_resultado = p_id;\n    SELECT v_resultado AS resultado;\nEND";
            case FUNCTION->"CREATE FUNCTION "+name+"(p_valor INT)\nRETURNS INT\nDETERMINISTIC\nNO SQL\nBEGIN\n    RETURN p_valor;\nEND";
            case TRIGGER->"CREATE TRIGGER "+name+"\nBEFORE INSERT ON "+quote(namespace(item))+".`tabla_destino`\nFOR EACH ROW\nBEGIN\n    -- Sustituye tabla_destino y escribe la acción del trigger.\n    SET @nexodb_ejemplo_trigger = 1;\nEND";
            case EVENT->"CREATE EVENT "+name+"\nON SCHEDULE EVERY 1 DAY\nDISABLE\nDO\nBEGIN\n    -- El evento se crea deshabilitado. Completa la acción antes de habilitarlo.\n    DO 1;\nEND";
            default->throw new IllegalArgumentException("Tipo de objeto no soportado.");};
    }
    public static String triggerTemplate(SchemaItem trigger, SchemaItem table) {
        if (sqlServer(trigger)) {
            return "CREATE TRIGGER " + qualified(trigger) + "\nON " + quoteSqlServer(sqlServerSchema(table))
                    + "." + quoteSqlServer(table.name()) + "\nAFTER INSERT, UPDATE\nAS\nBEGIN\n    SET NOCOUNT ON;\nEND\n";
        }
        return "CREATE TRIGGER " + qualified(trigger) + "\nBEFORE INSERT ON " + quote(namespace(table))
                + "." + quote(table.name()) + "\nFOR EACH ROW\nBEGIN\n    -- Escribe la acción del trigger.\n    DO 1;\nEND";
    }
    public static String exportSql(Definition definition){String delimiter="__NEXO_"+UUID.randomUUID().toString().replace("-","")+"__";return "-- SQL_MODE original: "+definition.sqlMode().replace('\n',' ')+'\n'+"DELIMITER "+delimiter+"\n"+definition.sql().stripTrailing()+"\n"+delimiter+"\nDELIMITER ;\n";}
    public static String exportSql(Definition definition,DatabaseType type){return type==DatabaseType.SQLSERVER?definition.sql().stripTrailing()+"\nGO\n":exportSql(definition);}

    public static String replacementNote(SchemaItem.Kind kind){return replacementNote(DatabaseType.MYSQL,kind);}
    public static String replacementNote(DatabaseType type,SchemaItem.Kind kind){
        if(kind==SchemaItem.Kind.EVENT&&type!=DatabaseType.MYSQL&&type!=DatabaseType.MARIADB)return "SQL Server administra eventos como notificaciones DDL/Service Broker; prepara ese script desde Consultas.";
        if(type==DatabaseType.SQLSERVER)return "SQL Server admite CREATE OR ALTER para procedimientos, funciones, vistas y triggers; se conserva el esquema sin eliminar el objeto antes de aplicar el cambio.";
        if(kind==SchemaItem.Kind.VIEW)return switch(type){
            case MYSQL,MARIADB->"Se aplicará ALTER VIEW conservando ALGORITHM, DEFINER, SQL SECURITY y el nombre del objeto.";
            case POSTGRESQL,ORACLE,H2->"Se aplicará CREATE OR REPLACE VIEW conservando el nombre del objeto.";
            case SQLSERVER->"Se aplicará CREATE OR ALTER VIEW conservando el nombre del objeto.";
            case SQLITE->"SQLite requiere recrear la vista dentro de una transacción; este editor no eliminará la vista automáticamente.";
            default->"Este motor no permite reemplazar vistas de forma segura mediante este editor.";};
        if(kind==SchemaItem.Kind.EVENT)return "Se aplicará ALTER EVENT conservando el nombre del objeto.";
        return "MySQL requiere recrear este objeto para cambiar su cuerpo: DROP y CREATE no son atómicos. Revisa y exporta los permisos de rutina antes de continuar; pueden requerir reaplicación.";
    }
    public static String replacementDdl(DatabaseType type,SchemaItem.Kind kind,String proposed){
        Objects.requireNonNull(type,"type");Objects.requireNonNull(kind,"kind");Objects.requireNonNull(proposed,"proposed");
        if(type==DatabaseType.SQLSERVER){if(kind==SchemaItem.Kind.EVENT)throw new IllegalArgumentException("Las notificaciones de eventos se administran con Service Broker y no se reemplazan como una rutina.");return replaceCreatePrefix(proposed,"CREATE OR ALTER");}
        if(kind==SchemaItem.Kind.EVENT){if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB)return replaceCreatePrefix(proposed,"ALTER");throw new IllegalArgumentException("El motor "+type+" no admite ALTER EVENT mediante este editor.");}
        if(kind!=SchemaItem.Kind.VIEW)throw new IllegalArgumentException("Solo las vistas y eventos admiten reemplazo directo.");
        return switch(type){case MYSQL,MARIADB->replaceCreatePrefix(proposed,"ALTER");case POSTGRESQL,ORACLE,H2->replaceCreatePrefix(proposed,"CREATE OR REPLACE");case SQLSERVER->replaceCreatePrefix(proposed,"CREATE OR ALTER");case SQLITE->throw new IllegalArgumentException("SQLite no admite ALTER VIEW ni CREATE OR REPLACE VIEW; la vista debe recrearse dentro de una transacción explícita.");case MONGODB,SNOWFLAKE,GENERIC->throw new IllegalArgumentException("El motor "+type+" no ofrece una sentencia segura para reemplazar vistas mediante este editor.");};
    }
    private static String replaceCreatePrefix(String sql,String replacement){String changed=sql.replaceFirst("(?is)^\\s*CREATE(?:\\s+OR\\s+(?:REPLACE|ALTER))?\\s+",replacement+" ");if(changed.equals(sql))throw new IllegalArgumentException("La definición debe comenzar con CREATE.");return changed;}

    public static void save(JdbcSession session, SchemaItem item, String edited, Definition original) throws SQLException {
        Header header = header(edited, item.kind());
        if (!header.name().equals(item.name())) throw new IllegalArgumentException(tr("Usa Renombrar para cambiar el nombre del objeto."));
        String proposed = withName(edited, item.kind(), qualified(item));
        DatabaseType type = session.profile().type();
        String mode = original != null && type != DatabaseType.SQLSERVER && item.kind() != SchemaItem.Kind.VIEW
                ? original.sqlMode() : null;
        withWriteSession(session, item.catalog(), mode, () -> {
            if (original != null && !read(session, item).hash().equals(original.hash())) {
                throw new SQLException(tr("El objeto cambió en el servidor. Vuelve a abrirlo para evitar sobrescribir cambios ajenos."));
            }
            var connection = session.connection();
            if (original == null) {
                exec(connection, proposed);
            } else if (type == DatabaseType.SQLSERVER || item.kind() == SchemaItem.Kind.VIEW || item.kind() == SchemaItem.Kind.EVENT) {
                exec(connection, replacementDdl(type, item.kind(), proposed));
            } else {
                replaceProgram(session, item, proposed, original);
            }
        });
    }

    private static void replaceProgram(JdbcSession session, SchemaItem item, String proposed, Definition original)
            throws SQLException {
        var connection = session.connection();
        preflight(connection, item, proposed);
        if (!read(session, item).hash().equals(original.hash())) {
            throw new SQLException(tr("El objeto cambió durante la validación. Vuelve a abrirlo."));
        }
        String replacement = item.kind() == SchemaItem.Kind.TRIGGER ? preserveTriggerOrder(connection, item, proposed) : proposed;
        exec(connection, dropSql(item));
        try {
            exec(connection, replacement);
        } catch (SQLException error) {
            try {
                exec(connection, original.sql());
            } catch (SQLException restore) {
                error.addSuppressed(restore);
                throw new RecoveryFailure("RESTORE_FAILED",
                        tr("Falló CREATE y no se pudo restaurar la definición original. Usa la copia del editor para recuperarla.") + " "
                                + error.getMessage(), error);
            }
            throw new SQLException(tr("Falló CREATE y se restauró la definición original. Revisa los permisos de rutina.") + " "
                    + error.getMessage(), error.getSQLState(), error.getErrorCode(), error);
        }
    }
    private static void preflight(Connection connection,SchemaItem item,String proposed)throws SQLException {
        String stem="__nxddl_"+UUID.randomUUID().toString().replace("-",""),ns=quote(namespace(item))+".",probe=ns+quote(stem+"_r");boolean created=false,tableCreated=false;String table=ns+quote(stem+"_t");
        try{String test=withName(proposed,item.kind(),probe);if(item.kind()==SchemaItem.Kind.TRIGGER){var tokens=SqlScriptTools.tokens(test);Header h=header(test,item.kind());int at=-1;for(int i=0;i+1<tokens.size();i++)if(tokens.get(i).start()>=h.end()&&tokens.get(i).is("ON")){at=i+1;break;}if(at<0)throw new SQLException("Falta la tabla del trigger.");int end=tokens.get(at).end();if(at+2<tokens.size()&&tokens.get(at+1).is("."))end=tokens.get(at+2).end();String source=test.substring(tokens.get(at).start(),end);exec(connection,"CREATE TABLE "+table+" LIKE "+source);tableCreated=true;test=test.substring(0,tokens.get(at).start())+table+test.substring(end);tokens=SqlScriptTools.tokens(test);for(int i=0;i+4<tokens.size();i++)if(tokens.get(i).is("FOR")&&tokens.get(i+1).is("EACH")&&tokens.get(i+2).is("ROW")&&(tokens.get(i+3).is("FOLLOWS")||tokens.get(i+3).is("PRECEDES"))){test=test.substring(0,tokens.get(i+3).start())+test.substring(tokens.get(i+4).end());break;}}exec(connection,test);created=true;}finally{try{if(created)exec(connection,"DROP "+item.kind()+" "+probe);}finally{if(tableCreated)exec(connection,"DROP TABLE "+table);}}
    }
    private static String preserveTriggerOrder(Connection connection,SchemaItem item,String sql)throws SQLException {var tokens=SqlScriptTools.tokens(sql);int insertion=-1;for(int i=0;i+2<tokens.size();i++)if(tokens.get(i).is("FOR")&&tokens.get(i+1).is("EACH")&&tokens.get(i+2).is("ROW")){insertion=tokens.get(i+2).end();if(i+3<tokens.size()&&(tokens.get(i+3).is("FOLLOWS")||tokens.get(i+3).is("PRECEDES")))return sql;break;}if(insertion<0)return sql;String table,timing,event;int order;try(PreparedStatement s=connection.prepareStatement("SELECT EVENT_OBJECT_TABLE,ACTION_TIMING,EVENT_MANIPULATION,ACTION_ORDER FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=? AND TRIGGER_NAME=?")){s.setString(1,namespace(item));s.setString(2,item.name());try(ResultSet r=s.executeQuery()){if(!r.next())throw new SQLException("El trigger ya no existe.");table=r.getString(1);timing=r.getString(2);event=r.getString(3);order=r.getInt(4);}}Header header=header(sql,item.kind());String targetTable="",targetTiming="",targetEvent="";for(int i=0;i<tokens.size();i++)if(tokens.get(i).start()>=header.end()&&tokens.get(i).end()<insertion){if(tokens.get(i).is("BEFORE")||tokens.get(i).is("AFTER")){targetTiming=tokens.get(i).text();if(i+1<tokens.size())targetEvent=tokens.get(i+1).text();}if(tokens.get(i).is("ON")&&i+1<tokens.size()){targetTable=tokens.get(i+1).text();if(i+3<tokens.size()&&tokens.get(i+2).is("."))targetTable=tokens.get(i+3).text();}}if(!table.equals(targetTable)||!timing.equalsIgnoreCase(targetTiming)||!event.equalsIgnoreCase(targetEvent))return sql;String before=null,after=null;try(PreparedStatement s=connection.prepareStatement("SELECT TRIGGER_NAME,ACTION_ORDER FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=? AND EVENT_OBJECT_TABLE=? AND ACTION_TIMING=? AND EVENT_MANIPULATION=? AND TRIGGER_NAME<>? ORDER BY ACTION_ORDER")){s.setString(1,namespace(item));s.setString(2,table);s.setString(3,timing);s.setString(4,event);s.setString(5,item.name());try(ResultSet r=s.executeQuery()){while(r.next()){if(r.getInt(2)<order)before=r.getString(1);else if(after==null)after=r.getString(1);}}}String clause=before!=null?" FOLLOWS "+quote(before):after!=null?" PRECEDES "+quote(after):"";return sql.substring(0,insertion)+clause+sql.substring(insertion);}
    public static String dropSql(SchemaItem item){return "DROP "+item.kind()+" "+qualified(item);}
    public static String renameSql(SchemaItem item,String name){if(sqlServer(item)){quoteSqlServer(name);return "EXEC sys.sp_rename N'"+qualified(item).replace("'","''")+"', N'"+name.replace("'","''")+"', N'OBJECT';";}String target=quote(namespace(item))+"."+quote(name);return switch(item.kind()){case VIEW->"RENAME TABLE "+qualified(item)+" TO "+target;case EVENT->"ALTER EVENT "+qualified(item)+" RENAME TO "+target;default->throw new IllegalArgumentException("El motor no permite renombrar este tipo de objeto directamente.");};}

    private static String catalogExecutor(SchemaItem item) {
        return "EXEC " + quoteSqlServer(item.catalog()) + ".sys.sp_executesql";
    }

    static String inCatalog(DatabaseType type, SchemaItem item, String sql) {
        return type == DatabaseType.SQLSERVER
                ? catalogExecutor(item) + " N'" + sql.replace("'", "''") + "';" : sql;
    }

    public static void apply(JdbcSession session, String sql) throws SQLException {
        withWriteSession(session, null, null, () -> exec(session.connection(), sql));
    }

    @FunctionalInterface
    private interface WriteWork { void run() throws SQLException; }

    static final class RecoveryFailure extends SQLException {
        private final String outcome;

        RecoveryFailure(String outcome, String message, SQLException cause) {
            super(message, cause.getSQLState(), cause.getErrorCode(), cause);
            this.outcome = outcome;
        }

        String outcome() { return outcome; }
    }

    private static void withWriteSession(JdbcSession session, String requestedCatalog, String requestedMode, WriteWork work)
            throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            requireEngine(session);
            requireWritable(session);
            try (var pin = ManagedConnection.pin(connection)) {
                String catalog = connection.getCatalog();
                boolean changeCatalog = requestedCatalog != null && !requestedCatalog.isBlank() && !requestedCatalog.equals(catalog);
                String mode = requestedMode == null ? null : scalar(connection, "SELECT @@SESSION.sql_mode");
                boolean readOnly = session.getReadOnly();
                SQLException failure = null;
                boolean applied = false;
                try {
                    if (readOnly) session.setReadOnly(false);
                    if (changeCatalog) {
                        connection.setCatalog(requestedCatalog);
                        if (!requestedCatalog.equals(connection.getCatalog())) {
                            throw new SQLException(tr("No se pudo seleccionar la base de datos del objeto."));
                        }
                    }
                    if (mode != null) setMode(connection, requestedMode);
                    work.run();
                    applied = true;
                } catch (SQLException error) {
                    failure = error;
                    throw error;
                } finally {
                    SQLException reset = null;
                    if (mode != null) reset = restore(reset, () -> setMode(connection, mode));
                    if (changeCatalog && catalog != null && !catalog.isBlank()) {
                        reset = restore(reset, () -> connection.setCatalog(catalog));
                    }
                    if (readOnly) reset = restore(reset, () -> session.setReadOnly(true));
                    if (reset != null) {
                        ManagedConnection.requireReconnect(connection);
                        if (failure != null) failure.addSuppressed(reset);
                        if (failure == null) failure = reset;
                        if (!(failure instanceof RecoveryFailure)) {
                            boolean indeterminate = !applied && failure.getSQLState() != null && failure.getSQLState().startsWith("08");
                            throw new RecoveryFailure(applied ? "APPLIED_SESSION_RESET_FAILED" : indeterminate
                                    ? "INDETERMINATE" : "SESSION_RESET_FAILED",
                                    applied ? tr("El objeto se guardó. Reconecta para restablecer la sesión.")
                                    : tr("No se pudo restablecer la sesión. Reconecta y revisa la definición del objeto."), failure);
                        }
                    }
                }
            }
        }
    }

    private static SQLException restore(SQLException previous, WriteWork step) {
        try {
            step.run();
        } catch (SQLException error) {
            if (previous == null) return error;
            previous.addSuppressed(error);
        }
        return previous;
    }

    public static void requireWritable(JdbcSession session) throws SQLException {
        if (!session.isOpen() || session.profile().readOnly()) throw new SQLException(tr("La conexión está cerrada o es de solo lectura."));
        if (ManagedConnection.hasActiveTransaction(session.connection())) {
            throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar objetos."));
        }
    }
    private static void requireEngine(JdbcSession session){if(!supported(session.profile().type()))throw new IllegalArgumentException("Este editor admite MySQL, MariaDB y SQL Server.");}
    public static String scalar(Connection connection,String sql)throws SQLException{try(Statement s=connection.createStatement();ResultSet r=s.executeQuery(sql)){return r.next()?r.getString(1):"";}}
    public static void exec(Connection connection,String sql)throws SQLException{try(Statement s=connection.createStatement()){s.execute(sql);}}
    public static void setMode(Connection connection,String mode)throws SQLException{try(PreparedStatement s=connection.prepareStatement("SET SESSION sql_mode=?")){s.setString(1,mode);s.execute();}}
    private static String sqlServerTemplate(SchemaItem item,String name){return switch(item.kind()){
        case PROCEDURE->"CREATE PROCEDURE "+name+"\n    @p_id INT = NULL\nAS\nBEGIN\n    SET NOCOUNT ON;\n\n    SELECT @p_id AS id, N'ejemplo SQL Server' AS mensaje;\nEND\n";
        case FUNCTION->"CREATE FUNCTION "+name+"(@p_valor INT)\nRETURNS INT\nAS\nBEGIN\n    RETURN ISNULL(@p_valor, 0);\nEND\n";
        case VIEW->"CREATE VIEW "+name+"\nAS\nSELECT TOP (100) PERCENT *\nFROM dbo.usuarios;\n";
        case TRIGGER->"CREATE TRIGGER "+name+"\nON dbo.usuarios\nAFTER INSERT, UPDATE\nAS\nBEGIN\n    SET NOCOUNT ON;\n    -- Usa inserted y deleted para validar o auditar cambios.\nEND\n";
        default->throw new IllegalArgumentException("Tipo de objeto no soportado por SQL Server.");};}
}
