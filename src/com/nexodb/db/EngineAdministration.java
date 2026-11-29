package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.*;

/**
 * Safe, dialect-aware administration facts. Every probe is read-only and a
 * missing privilege is returned as an informational capability instead of
 * stopping the complete report.
 */
public final class EngineAdministration {
    public record Capability(String name, boolean available, String detail) {}
    public record Report(DatabaseType engine, String version, List<Capability> capabilities,
                         List<String> notices, long elapsedMillis) {
        public Report { capabilities=List.copyOf(capabilities); notices=List.copyOf(notices); }
    }
    static record Probe(String name, String sql) {}
    private EngineAdministration() {}

    public static Report inspect(JdbcSession session) throws SQLException {
        Objects.requireNonNull(session, "session");
        DatabaseType engine=session.profile().type();
        long started=System.nanoTime(); List<Capability> capabilities=new ArrayList<>(); List<String> notices=new ArrayList<>();
        String version=probeText(session, versionSql(engine), "Versión", notices);
        for(Probe probe: probes(engine)) {
            try { QueryResult result=session.execute(probe.sql(), 20); String detail=first(result); capabilities.add(new Capability(probe.name(),true,detail.isBlank()?"Disponible":detail)); }
            catch(Exception error) { capabilities.add(new Capability(probe.name(),false,"Sin permiso o no disponible: "+safe(error))); }
        }
        if(engine==DatabaseType.SQLITE || engine==DatabaseType.H2) notices.add("Este motor es local/embebido: no expone sesiones remotas ni replicación de servidor.");
        notices.add("Las acciones de cancelar o cerrar sesión requieren permisos del servidor y se confirman antes de ejecutarse.");
        return new Report(engine,version.isBlank()?"No disponible":version,capabilities,notices,(System.nanoTime()-started)/1_000_000L);
    }

    private static String probeText(JdbcSession session,String sql,String label,List<String> notices) {
        try { return first(session.execute(sql,1)); }
        catch(Exception error) { notices.add(label+": no se pudo consultar ("+safe(error)+")."); return ""; }
    }

    static String versionSql(DatabaseType type) { return switch(type) {
        case MYSQL,MARIADB -> "SELECT VERSION()";
        case POSTGRESQL -> "SHOW server_version";
        case SQLSERVER -> "SELECT @@VERSION";
        case ORACLE -> "SELECT banner FROM v$version WHERE ROWNUM=1";
        case SQLITE -> "SELECT sqlite_version()";
        case H2 -> "SELECT H2VERSION()";
        default -> "SELECT 1";
    }; }

    static List<Probe> probes(DatabaseType type) { return switch(type) {
        case MYSQL,MARIADB -> List.of(
            new Probe("Sesiones y consultas", "SHOW STATUS LIKE 'Threads_connected'"),
            new Probe("Variables del servidor", "SHOW VARIABLES LIKE 'max_connections'"),
            new Probe("Modo solo lectura", "SHOW VARIABLES LIKE 'read_only'"),
            new Probe("Replicación", "SHOW REPLICA STATUS"),
            new Probe("Transacciones InnoDB abiertas", "SELECT COUNT(*) FROM information_schema.innodb_trx"),
            new Probe("Bloqueos InnoDB", "SELECT COUNT(*) FROM performance_schema.data_locks"),
            new Probe("Control de sesiones", "SELECT CONNECTION_ID()"));
        case POSTGRESQL -> List.of(
            new Probe("Sesiones y consultas", "SELECT count(*) FROM pg_stat_activity"),
            new Probe("Conexiones máximas", "SHOW max_connections"),
            new Probe("Modo solo lectura", "SHOW default_transaction_read_only"),
            new Probe("Replicación", "SELECT count(*) FROM pg_stat_replication"),
            new Probe("Bloqueos en espera", "SELECT count(*) FROM pg_locks WHERE NOT granted"),
            new Probe("Transacciones abiertas", "SELECT count(*) FROM pg_stat_activity WHERE xact_start IS NOT NULL"),
            new Probe("Control de sesiones", "SELECT pg_backend_pid()"));
        case SQLSERVER -> List.of(
            new Probe("Sesiones y consultas", "SELECT COUNT(*) FROM sys.dm_exec_sessions WHERE is_user_process=1"),
            new Probe("Conexiones máximas", "SELECT CAST(value_in_use AS varchar(40)) FROM sys.configurations WHERE name='user connections'"),
            new Probe("Modo solo lectura", "SELECT CAST(CASE WHEN DATABASEPROPERTYEX(DB_NAME(),'Updateability')='READ_ONLY' THEN 1 ELSE 0 END AS varchar(5))"),
            new Probe("Replicación / HA", "SELECT COUNT(*) FROM sys.dm_hadr_database_replica_states"),
            new Probe("Solicitudes bloqueadas", "SELECT COUNT(*) FROM sys.dm_exec_requests WHERE blocking_session_id<>0"),
            new Probe("Bloqueos activos", "SELECT COUNT(*) FROM sys.dm_tran_locks"),
            new Probe("Control de sesiones", "SELECT @@SPID"));
        case ORACLE -> List.of(
            new Probe("Sesiones y consultas", "SELECT COUNT(*) FROM v$session WHERE type='USER'"),
            new Probe("Instancia abierta", "SELECT status FROM v$instance"),
            new Probe("Modo solo lectura", "SELECT open_mode FROM v$database"),
            new Probe("Replicación / Data Guard", "SELECT COUNT(*) FROM v$archive_dest_status WHERE status<>'INACTIVE'"),
            new Probe("Objetos bloqueados", "SELECT COUNT(*) FROM v$locked_object"),
            new Probe("Tablespaces", "SELECT COUNT(*) FROM dba_tablespaces"),
            new Probe("Control de sesiones", "SELECT SYS_CONTEXT('USERENV','SID') FROM dual"));
        case SQLITE -> List.of(
            new Probe("Modo journal", "PRAGMA journal_mode"),
            new Probe("Claves foráneas", "PRAGMA foreign_keys"),
            new Probe("Busy timeout", "PRAGMA busy_timeout"),
            new Probe("Integridad del archivo", "PRAGMA integrity_check"),
            new Probe("Sincronización", "PRAGMA synchronous"));
        case H2 -> List.of(
            new Probe("Sesiones y consultas", "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS"),
            new Probe("Modo solo lectura", "CALL READONLY()"),
            new Probe("Claves foráneas", "SELECT COUNT(*) FROM INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS"),
            new Probe("Bloqueos activos", "SELECT COUNT(*) FROM INFORMATION_SCHEMA.LOCKS"));
        default -> List.of(new Probe("Metadatos JDBC", "SELECT 1"));
    }; }

    private static String first(QueryResult result) { return result.rows().isEmpty()||result.rows().get(0).isEmpty()?"":Objects.toString(result.rows().get(0).get(0),""); }
    private static String safe(Throwable error) { Throwable root=error; while(root.getCause()!=null) root=root.getCause(); String text=Objects.toString(root.getMessage(),root.getClass().getSimpleName()).replaceAll("(?i)(password|token|secret)[^ ]*","[oculto]"); return text.length()>180?text.substring(0,180)+"…":text; }
}
