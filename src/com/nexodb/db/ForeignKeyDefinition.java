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
    private String addClause(DatabaseType type, String quote){
        int identifierLimit = type == DatabaseType.SQLSERVER ? 128 : 64;
        if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > identifierLimit || columns.isEmpty()) {
            throw new IllegalArgumentException(type == DatabaseType.SQLSERVER
                    ? tr("Completa el nombre y las columnas de la relación (máximo 128 caracteres).")
                    : tr("Completa el nombre y las columnas de la relación (máximo 64 caracteres)."));
        }
        if (type == DatabaseType.POSTGRESQL && name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 63) {
            throw new IllegalArgumentException(tr("El nombre de la clave foránea en PostgreSQL admite hasta 63 bytes."));
        }
        Set<String> local=new HashSet<>(),parent=new HashSet<>();
        for(ColumnPair pair:columns){
            if(pair.local()==null||pair.local().isBlank()||pair.referenced()==null||pair.referenced().isBlank()||!local.add(pair.local())||!parent.add(pair.referenced()))throw new IllegalArgumentException(tr("Selecciona columnas distintas y completas en cada fila de la relación."));
        }
        var actions = type == DatabaseType.SQLSERVER
                ? Set.of("NO ACTION", "CASCADE", "SET NULL", "SET DEFAULT")
                : Set.of("NO ACTION", "RESTRICT", "CASCADE", "SET NULL");
        if (!actions.contains(onDelete) || !actions.contains(onUpdate)) {
            throw new IllegalArgumentException(tr("Acción referencial no válida."));
        }
        return "ADD CONSTRAINT "+VisualQuery.quote(name,quote)+" FOREIGN KEY ("+String.join(", ",columns.stream().map(p->VisualQuery.quote(p.local(),quote)).toList())+")\nREFERENCES "+VisualQuery.qualified(parentDatabase,parentTable,quote)+" ("+String.join(", ",columns.stream().map(p->VisualQuery.quote(p.referenced(),quote)).toList())+")\nON DELETE "+onDelete+" ON UPDATE "+onUpdate;
    }
    public String createSql(String quote) {
        return createSql(null, quote);
    }

    public String createSql(DatabaseType type, String quote) {
        return "ALTER TABLE " + VisualQuery.qualified(database, table, quote) + "\n" + addClause(type, quote) + ";\n";
    }
    public String dropSql(DatabaseType type,String quote){return "ALTER TABLE "+VisualQuery.qualified(database,table,quote)+"\n"+dropClause(type,quote)+";\n";}
    private String dropClause(DatabaseType type,String quote){
        if(name==null||name.isBlank())throw new IllegalArgumentException(tr("La relación no tiene un nombre disponible."));
        return (type==DatabaseType.MYSQL||type==DatabaseType.MARIADB?"DROP FOREIGN KEY ":"DROP CONSTRAINT ")+VisualQuery.quote(name,quote);
    }
    public String replaceSql(ForeignKeyDefinition previous,DatabaseType type,String quote){
        if(!Objects.equals(database,previous.database)||!table.equals(previous.table))throw new IllegalArgumentException(tr("No se puede cambiar la tabla hija al modificar una relación."));
        if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB)return previous.dropSql(type,quote)+createSql(quote);
        if (type == DatabaseType.POSTGRESQL) {
            if (name != null && name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 63) {
                throw new IllegalArgumentException(tr("El nombre de la clave foránea en PostgreSQL admite hasta 63 bytes."));
            }
            return "ALTER TABLE " + VisualQuery.qualified(database, table, quote) + "\n"
                    + previous.dropClause(type, quote) + ",\n" + addClause(type, quote) + ";\n";
        }
        throw new IllegalArgumentException(tr("La modificación visual de relaciones está disponible para MySQL, MariaDB y PostgreSQL."));
    }
    /** Reads all foreign keys in one catalog query where the engine exposes a stable information schema. */
    public static List<ForeignKeyDefinition> readAll(Connection connection,DatabaseType type,String database,Collection<String> tables)throws SQLException{
        Set<String> selected = Set.copyOf(tables);
        if (selected.isEmpty()) return List.of();
        String sql=catalogQuery(type);
        if(sql==null){List<ForeignKeyDefinition> fallback=new ArrayList<>();for(String table:tables)fallback.addAll(read(connection,type,database,table));return fallback;}
        record GroupKey(String table,String name,String parentDatabase,String parentTable,String delete,String update){}
        Map<GroupKey,SortedMap<Integer,ColumnPair>> grouped=new LinkedHashMap<>();
        try(PreparedStatement statement=connection.prepareStatement(sql)){
            if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB||type==DatabaseType.POSTGRESQL||type==DatabaseType.ORACLE)statement.setString(1,database);
            try(ResultSet rows=statement.executeQuery()){while(rows.next()){
                String table = rows.getString("fk_table");
                if (!selected.contains(table)) continue;
                String delete=normalizeAction(rows.getString("on_delete")),update=normalizeAction(rows.getString("on_update"));
                GroupKey key=new GroupKey(table,rows.getString("fk_name"),rows.getString("pk_db"),rows.getString("pk_table"),delete,update);
                grouped.computeIfAbsent(key,ignored->new TreeMap<>()).put(rows.getInt("seq"),new ColumnPair(rows.getString("fk_column"),rows.getString("pk_column")));
            }}
        }
        List<ForeignKeyDefinition> result=new ArrayList<>();for(var entry:grouped.entrySet()){GroupKey key=entry.getKey();result.add(new ForeignKeyDefinition(database,key.table(),key.name(),key.parentDatabase(),key.parentTable(),new ArrayList<>(entry.getValue().values()),key.delete(),key.update()));}return result;
    }
    static String catalogQuery(DatabaseType type){return switch(type){
            case MYSQL,MARIADB->"SELECT k.TABLE_NAME fk_table,k.CONSTRAINT_NAME fk_name,k.REFERENCED_TABLE_SCHEMA pk_db,k.REFERENCED_TABLE_NAME pk_table,k.COLUMN_NAME fk_column,k.REFERENCED_COLUMN_NAME pk_column,k.ORDINAL_POSITION seq,COALESCE(r.DELETE_RULE,'NO ACTION') on_delete,COALESCE(r.UPDATE_RULE,'NO ACTION') on_update FROM information_schema.KEY_COLUMN_USAGE k LEFT JOIN information_schema.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA=k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME=k.CONSTRAINT_NAME AND r.TABLE_NAME=k.TABLE_NAME WHERE k.CONSTRAINT_SCHEMA=? AND k.REFERENCED_TABLE_NAME IS NOT NULL ORDER BY k.TABLE_NAME,k.CONSTRAINT_NAME,k.ORDINAL_POSITION";
            case SQLSERVER->"SELECT t.name fk_table,fk.name fk_name,DB_NAME() pk_db,pt.name pk_table,c.name fk_column,pc.name pk_column,fkc.constraint_column_id seq,fk.delete_referential_action_desc on_delete,fk.update_referential_action_desc on_update FROM sys.foreign_keys fk JOIN sys.foreign_key_columns fkc ON fkc.constraint_object_id=fk.object_id JOIN sys.tables t ON t.object_id=fk.parent_object_id JOIN sys.schemas s ON s.schema_id=t.schema_id JOIN sys.tables pt ON pt.object_id=fk.referenced_object_id JOIN sys.columns c ON c.object_id=fk.parent_object_id AND c.column_id=fkc.parent_column_id JOIN sys.columns pc ON pc.object_id=fk.referenced_object_id AND pc.column_id=fkc.referenced_column_id WHERE t.is_ms_shipped=0 ORDER BY t.name,fk.name,fkc.constraint_column_id";
            case POSTGRESQL -> """
                    SELECT child.relname AS fk_table, fk.conname AS fk_name, parent_ns.nspname AS pk_db,
                           parent.relname AS pk_table, local_col.attname AS fk_column,
                           parent_col.attname AS pk_column, pair.ordinality AS seq,
                           CASE fk.confdeltype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT'
                                WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' ELSE 'SET DEFAULT' END AS on_delete,
                           CASE fk.confupdtype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT'
                                WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' ELSE 'SET DEFAULT' END AS on_update
                    FROM pg_catalog.pg_constraint fk
                    JOIN pg_catalog.pg_class child ON child.oid = fk.conrelid
                    JOIN pg_catalog.pg_namespace child_ns ON child_ns.oid = child.relnamespace
                    JOIN pg_catalog.pg_class parent ON parent.oid = fk.confrelid
                    JOIN pg_catalog.pg_namespace parent_ns ON parent_ns.oid = parent.relnamespace
                    CROSS JOIN LATERAL unnest(fk.conkey, fk.confkey) WITH ORDINALITY
                         AS pair(local_number, parent_number, ordinality)
                    JOIN pg_catalog.pg_attribute local_col
                      ON local_col.attrelid = child.oid AND local_col.attnum = pair.local_number
                    JOIN pg_catalog.pg_attribute parent_col
                      ON parent_col.attrelid = parent.oid AND parent_col.attnum = pair.parent_number
                    WHERE fk.contype = 'f' AND child_ns.nspname = ?
                    ORDER BY child.relname, fk.conname, pair.ordinality
                    """;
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
        DatabaseType type = session.profile().type();
        if (session.profile().readOnly()) throw new SQLException(tr("La conexión es de solo lectura."));
        if (type == DatabaseType.POSTGRESQL) {
            replacePostgres(session.connection(), previous, replacement, quote);
            return;
        }
        if(type!=DatabaseType.MYSQL&&type!=DatabaseType.MARIADB)throw new SQLException(tr("La modificación visual de relaciones está disponible para MySQL, MariaDB y PostgreSQL."));
        String preview=replacement.replaceSql(previous,type,quote),drop=previous.dropSql(type,quote),add=replacement.createSql(quote),restore=previous.createSql(quote);if(preview.isBlank())throw new SQLException(tr("No hay cambios de relación para aplicar."));
        synchronized(session.connection()){
            if(!session.getAutoCommit()||ManagedConnection.hasActiveTransaction(session.connection()))
                throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
            if(!read(session.connection(),type,previous.database(),previous.table()).contains(previous)){
                throw new SQLException(tr("La relación cambió desde que se abrió el editor. Actualiza el diagrama y revisa la nueva definición."));
            }
            boolean readOnly=session.getReadOnly(),dropped=false;
            try{
                if(readOnly)session.setReadOnly(false);session.execute(drop,1);dropped=true;session.execute(add,1);
            }catch(Exception failure){
                if(dropped)try{session.execute(restore,1);}catch(Exception restoreFailure){failure.addSuppressed(restoreFailure);throw new SQLException(tr("No se pudo aplicar la nueva relación ni restaurar la anterior. Revisa la estructura de la tabla inmediatamente."),failure);}
                throw new SQLException(tr("No se pudo aplicar la nueva relación; la relación anterior fue restaurada y continúa activa."),failure);
            }finally{if(readOnly)session.setReadOnly(true);}
        }
    }

    private static final String POSTGRES_ADVANCED_FOREIGN_KEY = """
            fk.condeferrable OR NOT fk.convalidated OR fk.confmatchtype <> 's'
            OR fk.conparentid <> 0 OR fk.coninhcount <> 0
            OR fk.confdeltype = 'd' OR fk.confupdtype = 'd'
            OR (pg_catalog.to_jsonb(fk)->>'confdelsetcols') IS NOT NULL
            OR COALESCE(pg_catalog.to_jsonb(fk)->>'conenforced', 'true') = 'false'
            OR pg_catalog.obj_description(fk.oid, 'pg_constraint') IS NOT NULL
            """.stripTrailing();

    public static String postgresReplacementScript(ForeignKeyDefinition previous, ForeignKeyDefinition replacement,
                                                     String catalog, String quote) {
        if (catalog == null || catalog.isBlank()) throw new IllegalArgumentException(tr("Identifica la base de PostgreSQL antes de generar el cambio."));
        String ddl = replacement.replaceSql(previous, DatabaseType.POSTGRESQL, quote);
        String child = VisualQuery.qualified(previous.database(), previous.table(), quote);
        String parent = VisualQuery.qualified(previous.parentDatabase(), previous.parentTable(), quote);
        String localColumns = postgresColumns(previous.columns().stream().map(ColumnPair::local).toList());
        String parentColumns = postgresColumns(previous.columns().stream().map(ColumnPair::referenced).toList());
        String body = """
                DECLARE
                    prior_lock_timeout text := pg_catalog.current_setting('lock_timeout');
                BEGIN
                    IF pg_catalog.current_database() IS DISTINCT FROM %s THEN
                        RAISE EXCEPTION 'This script belongs to a different database.' USING ERRCODE = '3D000';
                    END IF;
                    IF EXISTS (SELECT 1 FROM pg_catalog.pg_settings WHERE name = 'lock_timeout'
                               AND (setting::bigint = 0 OR setting::bigint > 5000)) THEN
                        PERFORM pg_catalog.set_config('lock_timeout', '5s', true);
                    END IF;
                    LOCK TABLE %s IN ACCESS EXCLUSIVE MODE;
                    IF NOT EXISTS (
                        SELECT 1 FROM pg_catalog.pg_constraint fk
                        WHERE fk.contype = 'f' AND fk.conname = %s
                            AND fk.conrelid = pg_catalog.to_regclass(%s) AND fk.confrelid = pg_catalog.to_regclass(%s)
                            AND fk.confdeltype = %s AND fk.confupdtype = %s
                            AND NOT (%s)
                            AND ARRAY(
                                SELECT a.attname::text
                                FROM pg_catalog.unnest(fk.conkey) WITH ORDINALITY k(attnum, position)
                                JOIN pg_catalog.pg_attribute a ON a.attrelid = fk.conrelid AND a.attnum = k.attnum
                                ORDER BY k.position
                            ) = %s
                            AND ARRAY(
                                SELECT a.attname::text
                                FROM pg_catalog.unnest(fk.confkey) WITH ORDINALITY k(attnum, position)
                                JOIN pg_catalog.pg_attribute a ON a.attrelid = fk.confrelid AND a.attnum = k.attnum
                                ORDER BY k.position
                            ) = %s
                    ) THEN
                        RAISE EXCEPTION 'The foreign key differs from the reviewed definition.' USING ERRCODE = '55000';
                    END IF;
                %s    PERFORM pg_catalog.set_config('lock_timeout', prior_lock_timeout, true);
                END;
                """.formatted(postgresLiteral(catalog), child, postgresLiteral(previous.name()),
                postgresLiteral(child), postgresLiteral(parent), postgresAction(previous.onDelete()),
                postgresAction(previous.onUpdate()), POSTGRES_ADVANCED_FOREIGN_KEY, localColumns, parentColumns, ddl.indent(4));
        return "DO LANGUAGE plpgsql " + postgresLiteral(body) + ";";
    }

    private static String postgresLiteral(String value) {
        return "E'" + value.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    private static String postgresColumns(List<String> names) {
        return "ARRAY[" + String.join(", ", names.stream().map(ForeignKeyDefinition::postgresLiteral).toList()) + "]::text[]";
    }

    private static String postgresAction(String action) {
        return switch (action) {
            case "NO ACTION" -> "'a'";
            case "RESTRICT" -> "'r'";
            case "CASCADE" -> "'c'";
            case "SET NULL" -> "'n'";
            case "SET DEFAULT" -> "'d'";
            default -> throw new IllegalArgumentException(tr("Acción referencial no válida."));
        };
    }

    public static PostgresReplacementReview reviewPostgresReplacement(JdbcSession session,
            ForeignKeyDefinition previous, ForeignKeyDefinition replacement, String quote) throws SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) {
            throw new SQLException(tr("La conexión de esta revisión debe ser PostgreSQL."));
        }
        if (session.profile().readOnly()) throw new SQLException(tr("La conexión es de solo lectura."));
        String sql = replacement.replaceSql(previous, DatabaseType.POSTGRESQL, quote);
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                PostgresWriteContext context = PostgresWriteContext.read(session);
                if (context.jdbc().inTransaction()) {
                    throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
                }
                long constraintId = verifyPostgresConstraint(connection, previous);
                return new PostgresReplacementReview(session, previous, quote, sql, context, constraintId);
            }
        }
    }

    record PostgresWriteContext(JdbcWriteContext jdbc, String role, boolean readOnly) {
        static PostgresWriteContext read(JdbcSession session) throws SQLException {
            var jdbc = JdbcWriteContext.read(session);
            try (var statement = session.connection().createStatement();
                 var rows = statement.executeQuery("SELECT current_user")) {
                if (!rows.next()) throw new SQLException(tr("No se pudo identificar el usuario de la sesión."));
                return new PostgresWriteContext(jdbc, rows.getString(1), session.connection().isReadOnly());
            }
        }
    }

    public static final class PostgresReplacementReview {
        private final JdbcSession session;
        private final ForeignKeyDefinition previous;
        private final String quote;
        private final String sql;
        private final PostgresWriteContext context;
        private final long constraintId;
        private boolean consumed;

        private PostgresReplacementReview(JdbcSession session, ForeignKeyDefinition previous, String quote,
                                          String sql, PostgresWriteContext context, long constraintId) {
            this.session = session;
            this.previous = previous;
            this.quote = quote;
            this.sql = sql;
            this.context = context;
            this.constraintId = constraintId;
        }

        public String sql() { return sql; }
        public String account() { return context.role(); }

        public void execute() throws SQLException {
            var connection = session.connection();
            synchronized (connection) {
                try (var pin = ManagedConnection.pin(connection)) {
                    if (consumed) throw staleReview();
                    consumed = true;
                    if (!context.equals(PostgresWriteContext.read(session))) throw staleReview();
                    applyPostgresReplacement(connection, previous, quote, sql, constraintId);
                }
            }
        }
    }

    static SQLException staleReview() {
        return new SQLException(tr("Cambió la sesión o el contexto del objeto. Vuelve a revisar la operación."));
    }

    static void replacePostgres(Connection connection, ForeignKeyDefinition previous,
                                ForeignKeyDefinition replacement, String quote) throws SQLException {
        String ddl = replacement.replaceSql(previous, DatabaseType.POSTGRESQL, quote);
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                if (ManagedConnection.hasActiveTransaction(connection)) {
                    throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
                }
                applyPostgresReplacement(connection, previous, quote, ddl, null);
            }
        }
    }

    private static void applyPostgresReplacement(Connection connection, ForeignKeyDefinition previous,
                                                 String quote, String ddl, Long reviewedId) throws SQLException {
        applyPostgresChange(connection, tr("Otra sesión está usando la tabla. La relación anterior se conservó."), statement -> {
            statement.execute("LOCK TABLE " + VisualQuery.qualified(previous.database(), previous.table(), quote)
                    + " IN ACCESS EXCLUSIVE MODE");
            long constraintId = verifyPostgresConstraint(connection, previous);
            if (reviewedId != null && constraintId != reviewedId) throw staleReview();
            statement.execute(ddl);
        });
    }

    @FunctionalInterface
    interface PostgresChange { void run(Statement statement) throws SQLException; }

    static void applyPostgresChange(Connection connection, String lockMessage, PostgresChange change) throws SQLException {
        boolean readOnly = connection.isReadOnly();
        boolean started = false, committing = false;
        SQLException failure = null;
        try {
            if (readOnly) connection.setReadOnly(false);
            connection.setAutoCommit(false);
            started = true;
            limitLockWait(connection);
            try (var statement = connection.createStatement()) {
                change.run(statement);
            }
            committing = true;
            connection.commit();
        } catch (SQLException error) {
            failure = error;
            if (connectionFailure(error)) throw unknownPostgresOutcome(connection, error);
            if (started) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    error.addSuppressed(rollback);
                    throw unknownPostgresOutcome(connection, error);
                }
            }
        }
        try {
            if (started) connection.setAutoCommit(true);
            if (readOnly) connection.setReadOnly(true);
        } catch (SQLException reset) {
            ManagedConnection.requireReconnect(connection);
            if (failure != null) reset.addSuppressed(failure);
            String message = committing && failure == null
                    ? tr("La relación se actualizó. Reconecta para restablecer el estado de la sesión.")
                    : tr("El cambio fue revertido. Reconecta para restablecer el estado de la sesión.");
            throw new SQLException(message, "08007", reset);
        }
        if (failure != null && "55P03".equals(failure.getSQLState())) {
            throw new SQLException(lockMessage,
                    failure.getSQLState(), failure.getErrorCode(), failure);
        }
        if (failure != null) throw failure;
    }

    private static void limitLockWait(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            try (var result = statement.executeQuery(
                    "SELECT setting::bigint FROM pg_catalog.pg_settings WHERE name = 'lock_timeout'")) {
                if (!result.next()) throw new SQLException(tr("No se pudo comprobar el tiempo de espera de bloqueos."));
                long millis = result.getLong(1);
                if (millis > 0 && millis <= 5000) return;
            }
            statement.execute("SET LOCAL lock_timeout = '5s'");
        }
    }

    private static boolean connectionFailure(SQLException failure) {
        return failure.getSQLState() != null && failure.getSQLState().startsWith("08");
    }

    private static SQLException unknownPostgresOutcome(Connection connection, SQLException cause) {
        ManagedConnection.requireReconnect(connection);
        return new SQLException(tr("No se pudo confirmar el cambio de relación. Reconecta y verifica la clave foránea."),
                "08007", cause);
    }

    private static long verifyPostgresConstraint(Connection connection, ForeignKeyDefinition previous) throws SQLException {
        if (!read(connection, DatabaseType.POSTGRESQL, previous.database(), previous.table()).contains(previous)) {
            throw new SQLException(tr("La relación cambió en el servidor. Actualiza el diagrama y revisa el cambio."));
        }
        try (var query = connection.prepareStatement("""
                SELECT fk.oid, (%s) AS advanced
                FROM pg_catalog.pg_constraint fk
                JOIN pg_catalog.pg_class child ON child.oid = fk.conrelid
                JOIN pg_catalog.pg_namespace child_ns ON child_ns.oid = child.relnamespace
                WHERE fk.contype = 'f' AND child_ns.nspname = ? AND child.relname = ? AND fk.conname = ?
                """.formatted(POSTGRES_ADVANCED_FOREIGN_KEY))) {
            query.setString(1, previous.database());
            query.setString(2, previous.table());
            query.setString(3, previous.name());
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getBoolean("advanced")) {
                    throw new SQLException(tr("La relación usa opciones avanzadas. Edítala con SQL para conservarlas."));
                }
                return rows.getLong("oid");
            }
        }
    }
}
