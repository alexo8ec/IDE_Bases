package com.nexodb.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Oracle's server-side Data Pump, limited to explicitly reviewed tables and directories. */
public final class OracleDataPump {
    public enum Operation { EXPORT, IMPORT }
    public record Directory(String name, String path) {}
    public record Environment(OracleContainer.Context context, List<String> roles, List<Directory> directories) {
        public Environment { roles = List.copyOf(roles); directories = List.copyOf(directories); }
    }
    public record Review(Environment environment, Directory directory, Operation operation,
                         String sourceOwner, String table, String dump) {
        public String targetOwner() { return environment.context().user(); }
    }
    public record Job(Review review, String name, String logFile) {}
    public record Status(String state, String log, boolean terminal, boolean successful) {}

    private OracleDataPump() {}

    public static Environment inspect(JdbcSession origin) throws Exception {
        OracleContainer.requireOracle(origin);
        try (var auxiliary = origin.openAuxiliary(true)) {
            var catalog = inspectSession(auxiliary);
            if (!catalog.context().equals(OracleContainer.context(origin.connection())))
                throw new SQLException("Cambió el contexto de Oracle al leer los directorios.");
            return catalog;
        }
    }

    private static Environment inspectSession(JdbcSession session) throws SQLException {
        var context = OracleContainer.context(session.connection());
        var roles = NativeScalarSignatures.readerIdentity(session);
        var directories = new ArrayList<Directory>();
        if (!context.root()) {
            try (var statement = session.connection().createStatement()) {
                statement.setQueryTimeout(10);
                statement.setMaxRows(1000);
                try (var rows = statement.executeQuery("""
                        SELECT directory_name, directory_path FROM all_directories
                        WHERE origin_con_id IN (1, TO_NUMBER(SYS_CONTEXT('USERENV','CON_ID'))) ORDER BY directory_name
                        """)) {
                    while (rows.next()) directories.add(new Directory(rows.getString(1), rows.getString(2)));
                }
            }
        }
        return new Environment(context, roles, directories);
    }

    public static Review review(Environment environment, Directory directory, Operation operation,
                                String sourceOwner, String table, String dump) {
        if (environment.context().id() <= 2 || !environment.directories().contains(directory))
            throw new IllegalArgumentException("Selecciona una PDB y un directorio Oracle visible.");
        OracleContainer.identifier(directory.name());
        OracleContainer.identifier(sourceOwner);
        OracleContainer.identifier(table);
        OracleContainer.identifier(environment.context().user());
        if (!dump.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,74}\\.dmp"))
            throw new IllegalArgumentException("Usa un nombre de archivo .dmp sin ruta.");
        if (operation == Operation.EXPORT && !environment.context().user().equals(sourceOwner))
            throw new IllegalArgumentException("La exportación se limita al esquema de la cuenta conectada.");
        return new Review(environment, directory, operation, sourceOwner, table, dump);
    }

    public static Job start(JdbcSession origin, Review approval) throws Exception {
        OracleContainer.requireOracle(origin);
        review(approval.environment(), approval.directory(), approval.operation(), approval.sourceOwner(),
                approval.table(), approval.dump());
        verifyEditor(origin, approval);
        try (var auxiliary = origin.openAuxiliary(false)) {
            verifyAuxiliary(auxiliary, approval);
            var conn = auxiliary.connection();
            verifyTable(conn, approval);
            // A predictable log locale lets the same UI distinguish success from a completed job with errors.
            try (var statement = conn.createStatement()) {
                statement.setQueryTimeout(10);
                statement.execute("ALTER SESSION SET NLS_LANGUAGE = 'AMERICAN'");
            }
            var job = "ADS_DP_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase(java.util.Locale.ROOT);
            var log = job + ".log";
            try (var call = conn.prepareCall("""
                    DECLARE
                      h NUMBER;
                      operation VARCHAR2(6) := ?;
                      source_owner VARCHAR2(128) := ?;
                      target_owner VARCHAR2(128) := ?;
                      directory_name VARCHAR2(128) := ?;
                    BEGIN
                      h := SYS.DBMS_DATAPUMP.OPEN(operation, 'TABLE', job_name => ?);
                      SYS.DBMS_DATAPUMP.ADD_FILE(h, ?, directory_name, filetype => SYS.DBMS_DATAPUMP.KU$_FILE_TYPE_DUMP_FILE);
                      SYS.DBMS_DATAPUMP.ADD_FILE(h, ?, directory_name, filetype => SYS.DBMS_DATAPUMP.KU$_FILE_TYPE_LOG_FILE);
                      SYS.DBMS_DATAPUMP.METADATA_FILTER(h, 'SCHEMA_EXPR', 'IN (' || SYS.DBMS_ASSERT.ENQUOTE_LITERAL(source_owner) || ')');
                      SYS.DBMS_DATAPUMP.METADATA_FILTER(h, 'NAME_EXPR', 'IN (' || SYS.DBMS_ASSERT.ENQUOTE_LITERAL(?) || ')');
                      SYS.DBMS_DATAPUMP.METADATA_FILTER(h, 'EXCLUDE_PATH_EXPR', '= ''GRANT''');
                      IF operation = 'IMPORT' THEN
                        IF source_owner <> target_owner THEN
                          SYS.DBMS_DATAPUMP.METADATA_REMAP(h, 'REMAP_SCHEMA', source_owner, target_owner);
                        END IF;
                        SYS.DBMS_DATAPUMP.SET_PARAMETER(h, 'TABLE_EXISTS_ACTION', 'SKIP');
                        SYS.DBMS_DATAPUMP.METADATA_TRANSFORM(h, 'SEGMENT_ATTRIBUTES', 0);
                      END IF;
                      SYS.DBMS_DATAPUMP.START_JOB(h);
                      SYS.DBMS_DATAPUMP.DETACH(h);
                    EXCEPTION WHEN OTHERS THEN
                      IF h IS NOT NULL THEN
                        BEGIN SYS.DBMS_DATAPUMP.DETACH(h); EXCEPTION WHEN OTHERS THEN NULL; END;
                      END IF;
                      RAISE;
                    END;
                    """)) {
                call.setString(1, approval.operation().name());
                call.setString(2, approval.sourceOwner());
                call.setString(3, approval.targetOwner());
                call.setString(4, approval.directory().name());
                call.setString(5, job);
                call.setString(6, approval.dump());
                call.setString(7, log);
                call.setString(8, approval.table());
                // First use in a PDB can initialize Oracle's queue infrastructure.
                call.setQueryTimeout(120);
                try { call.execute(); }
                catch (SQLException failure) {
                    throw new SQLException("Oracle Data Pump · " + job + " · " + log + "\n" + failure.getMessage(),
                            failure.getSQLState(), failure.getErrorCode(), failure);
                }
            }
            return new Job(approval, job, log);
        }
    }

    public static Status status(JdbcSession origin, Job job) throws Exception {
        verifyEditor(origin, job.review());
        if (!job.name().matches("ADS_DP_[A-F0-9]{20}") || !job.logFile().equals(job.name() + ".log"))
            throw new IllegalArgumentException("Identidad de trabajo Data Pump inválida.");
        try (var auxiliary = origin.openAuxiliary(true)) {
            verifyAuxiliary(auxiliary, job.review());
            var connection = auxiliary.connection();
            String state = "";
            try (var query = connection.prepareStatement("SELECT state FROM user_datapump_jobs WHERE job_name = ?")) {
                query.setString(1, job.name());
                query.setQueryTimeout(10);
                try (var rows = query.executeQuery()) { if (rows.next()) state = rows.getString(1); }
            }
            String log = readLog(connection, job);
            boolean complete = log.lines().anyMatch(line -> line.contains(job.name())
                    && (line.contains("successfully completed") || line.contains("completed with")));
            boolean errors = log.lines().anyMatch(line -> line.matches(".*\\b(?:ORA|UDI)-[0-9]{5}.*")
                    || line.contains("completed with"));
            boolean stopped = "STOPPED".equals(state) || ("NOT RUNNING".equals(state) && errors);
            return new Status(complete ? (errors ? "COMPLETED_WITH_ERRORS" : "COMPLETED")
                    : state.isBlank() ? "UNCONFIRMED" : state, log, complete || stopped, complete && !errors);
        }
    }

    private static void verifyEditor(JdbcSession origin, Review review) throws SQLException {
        if (!review.environment().context().equals(OracleContainer.context(origin.connection())))
            throw new SQLException("Cambió el destino de Oracle. Abre una nueva revisión.");
    }

    private static void verifyAuxiliary(JdbcSession auxiliary, Review approval) throws SQLException {
        var live = inspectSession(auxiliary);
        if (!live.context().equals(approval.environment().context())
                || !live.roles().equals(approval.environment().roles())
                || !live.directories().contains(approval.directory()))
            throw new SQLException("Cambió la PDB, el usuario, el rol o el directorio Oracle.");
    }

    private static void verifyTable(Connection connection, Review approval) throws SQLException {
        try (var query = connection.prepareStatement("SELECT 1 FROM user_tables WHERE table_name = ?")) {
            query.setString(1, approval.table());
            query.setQueryTimeout(10);
            try (var rows = query.executeQuery()) {
                if (rows.next() == (approval.operation() == Operation.IMPORT))
                    throw new SQLException(approval.operation() == Operation.IMPORT
                            ? "La tabla ya existe en el esquema de destino."
                            : "La tabla no existe en el esquema de origen.");
            }
        }
    }

    private static String readLog(Connection connection, Job job) throws SQLException {
        try (var call = connection.prepareCall("""
                DECLARE
                  file_handle SYS.UTL_FILE.FILE_TYPE;
                  line_text VARCHAR2(32767);
                  result_text VARCHAR2(32767);
                BEGIN
                  file_handle := SYS.UTL_FILE.FOPEN(?, ?, 'r', 32767);
                  LOOP
                    BEGIN SYS.UTL_FILE.GET_LINE(file_handle, line_text); EXCEPTION WHEN NO_DATA_FOUND THEN EXIT; END;
                    result_text := result_text || CHR(10) || SUBSTR(line_text, 1, 900);
                    IF LENGTH(result_text) > 5000 THEN result_text := SUBSTR(result_text, -5000); END IF;
                  END LOOP;
                  SYS.UTL_FILE.FCLOSE(file_handle);
                  ? := result_text;
                EXCEPTION WHEN OTHERS THEN
                  IF SYS.UTL_FILE.IS_OPEN(file_handle) THEN SYS.UTL_FILE.FCLOSE(file_handle); END IF;
                  RAISE;
                END;
                """)) {
            call.setString(1, job.review().directory().name());
            call.setString(2, job.logFile());
            call.registerOutParameter(3, Types.VARCHAR);
            call.setQueryTimeout(10);
            try { call.execute(); }
            catch (SQLException failure) {
                // The job can be active before its log exists. Never infer success from its disappearance.
                if (failure.getErrorCode() == 29283) return "";
                throw failure;
            }
            return Objects.toString(call.getString(3), "");
        }
    }
}
