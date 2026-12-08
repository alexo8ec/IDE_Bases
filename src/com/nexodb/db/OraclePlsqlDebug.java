package com.nexodb.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Steps a reviewed, debug-compiled procedure using Oracle Probe and two private JDBC sessions. */
public final class OraclePlsqlDebug implements AutoCloseable {
    public enum Move {
        STEP_OVER("break_next_line"), STEP_INTO("break_any_call"), RESUME("0"), ABORT("abort_execution");
        private final String flag;
        Move(String flag) { this.flag = flag; }
        String expression() { return this == RESUME ? flag : "SYS.DBMS_DEBUG." + flag; }
    }
    public record Review(OracleContainer.Context context, List<String> roles, String procedure, String source) {
        public Review { roles = List.copyOf(roles); }
    }
    public record Position(String owner, String unit, int line, int depth, boolean finished) {}
    public record Value(String value, boolean isNull) {}

    private final JdbcSession observer;
    private final CompletableFuture<Void> execution = new CompletableFuture<>();
    private Position position;
    private boolean closed;

    private OraclePlsqlDebug(JdbcSession observer) { this.observer = observer; }

    public static Review review(JdbcSession origin, String name) throws Exception {
        OracleContainer.requireOracle(origin);
        OracleContainer.identifier(name);
        try (var reader = origin.openAuxiliary(true)) {
            var reviewed = read(reader, name);
            verifyOrigin(origin, reviewed);
            return reviewed;
        }
    }

    private static Review read(JdbcSession session, String name) throws SQLException {
        var context = OracleContainer.context(session.connection());
        if (context.id() <= 2 || !context.schema().equals(context.user()))
            throw new SQLException("Usa una PDB y un procedimiento del esquema de la cuenta conectada.");
        try (var check = session.connection().prepareStatement("""
                SELECT 1 FROM user_objects o JOIN user_plsql_object_settings s
                  ON s.name = o.object_name AND s.type = o.object_type
                WHERE o.object_name = ? AND o.object_type = 'PROCEDURE'
                  AND o.status = 'VALID' AND s.plsql_debug = 'TRUE'
                  AND NOT EXISTS (SELECT 1 FROM user_arguments a WHERE a.object_name = o.object_name AND a.package_name IS NULL)
                """)) {
            check.setString(1, name);
            check.setQueryTimeout(10);
            try (var rows = check.executeQuery()) {
                if (!rows.next()) throw new SQLException("Selecciona un procedimiento propio sin argumentos, válido y compilado con DEBUG.");
            }
        }
        var source = new StringBuilder();
        try (var query = session.connection().prepareStatement(
                "SELECT text FROM user_source WHERE name = ? AND type = 'PROCEDURE' ORDER BY line")) {
            query.setString(1, name);
            query.setQueryTimeout(10);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    source.append(rows.getString(1));
                    if (source.length() > 250_000) throw new SQLException("El procedimiento supera el tamaño de revisión.");
                }
            }
        }
        if (source.isEmpty()) throw new SQLException("Oracle no permite revisar este procedimiento.");
        return new Review(context, NativeScalarSignatures.readerIdentity(session), name, source.toString());
    }

    public static OraclePlsqlDebug start(JdbcSession origin, Review approval) throws Exception {
        verifyOrigin(origin, approval);
        var debugger = new OraclePlsqlDebug(origin.openAuxiliary(false));
        JdbcSession target = null;
        boolean transferred = false;
        try {
            target = origin.openAuxiliary(false);
            if (!read(target, approval.procedure()).equals(approval)
                    || !read(debugger.observer, approval.procedure()).equals(approval))
                throw new SQLException("Cambió el usuario, la PDB o el código del procedimiento. Revisa de nuevo.");
            String debugId = initialize(target.connection());
            try (var attach = debugger.observer.connection().prepareCall("""
                    DECLARE seconds NUMBER;
                    BEGIN
                      seconds := SYS.DBMS_DEBUG.SET_TIMEOUT(20);
                      SYS.DBMS_DEBUG.ATTACH_SESSION(?);
                    END;
                    """)) {
                attach.setString(1, debugId);
                attach.setQueryTimeout(25);
                attach.execute();
            }
            var working = target;
            Thread worker = new Thread(() -> debugger.execute(working, approval), "adisdb-oracle-probe-target");
            worker.setDaemon(true);
            worker.start();
            transferred = true;
            debugger.position = debugger.advance(null);
            return debugger;
        } catch (Exception failure) {
            try { debugger.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            if (!transferred && target != null) {
                try { target.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    public Position position() { return position; }

    public Position move(Move move) throws SQLException {
        if (closed || position.finished()) throw new SQLException("La sesión de depuración ya terminó.");
        position = advance(Objects.requireNonNull(move));
        if (position.finished()) awaitExecution(move == Move.ABORT);
        return position;
    }

    public Value readValue(String variable) throws SQLException {
        OracleContainer.identifier(variable);
        if (closed || position.finished() || position.line() < 1) throw new SQLException("Avanza a una línea activa.");
        try (var call = observer.connection().prepareCall("""
                DECLARE rc BINARY_INTEGER; v VARCHAR2(32767);
                BEGIN
                  rc := SYS.DBMS_DEBUG.GET_VALUE(?, 0, v);
                  IF rc <> SYS.DBMS_DEBUG.SUCCESS AND rc <> SYS.DBMS_DEBUG.ERROR_NULLVALUE THEN
                    RAISE_APPLICATION_ERROR(-20021, 'Oracle Probe GET_VALUE: ' || rc);
                  END IF;
                  ? := SUBSTR(v, 1, 4000);
                END;
                """)) {
            call.setString(1, variable);
            call.registerOutParameter(2, Types.VARCHAR);
            call.setQueryTimeout(25);
            call.execute();
            String value = call.getString(2);
            return new Value(value, value == null);
        }
    }

    private Position advance(Move move) throws SQLException {
        if (execution.isDone()) {
            awaitExecution(move == Move.ABORT);
            return new Position("", "", 0, 0, true);
        }
        String flags = "SYS.DBMS_DEBUG.INFO_GETLINEINFO + SYS.DBMS_DEBUG.INFO_GETSTACKDEPTH";
        String command = move == null ? "SYNCHRONIZE(info, " + flags + ")" : "CONTINUE(info, " + move.expression() + ", " + flags + ")";
        try (var call = observer.connection().prepareCall("""
                DECLARE info SYS.DBMS_DEBUG.RUNTIME_INFO; rc BINARY_INTEGER;
                BEGIN
                  rc := SYS.DBMS_DEBUG.""" + command + """
                ;
                  IF rc <> SYS.DBMS_DEBUG.SUCCESS THEN
                    RAISE_APPLICATION_ERROR(-20020, 'Oracle Probe: ' || rc);
                  END IF;
                  ? := info.program.owner;
                  ? := info.program.name;
                  ? := info.line#;
                  ? := info.stackdepth;
                  ? := CASE WHEN NVL(info.terminated, 0) <> 0 THEN 1 ELSE 0 END;
                END;
                """)) {
            call.registerOutParameter(1, Types.VARCHAR);
            call.registerOutParameter(2, Types.VARCHAR);
            for (int i = 3; i <= 5; i++) call.registerOutParameter(i, Types.INTEGER);
            call.setQueryTimeout(25);
            call.execute();
            return new Position(Objects.toString(call.getString(1), ""), Objects.toString(call.getString(2), ""),
                    call.getInt(3), call.getInt(4), call.getInt(5) != 0);
        }
    }

    private static void verifyOrigin(JdbcSession origin, Review approval) throws SQLException {
        if (!approval.context().equals(OracleContainer.context(origin.connection()))
                || !approval.roles().equals(NativeScalarSignatures.readerIdentity(origin)))
            throw new SQLException("Cambió el contexto de la consulta. Revisa de nuevo el procedimiento.");
    }

    private static String initialize(Connection connection) throws SQLException {
        try (var call = connection.prepareCall("""
                DECLARE seconds NUMBER;
                BEGIN
                  ? := SYS.DBMS_DEBUG.INITIALIZE();
                  seconds := SYS.DBMS_DEBUG.SET_TIMEOUT(90);
                  SYS.DBMS_DEBUG.SET_TIMEOUT_BEHAVIOUR(SYS.DBMS_DEBUG.ABORT_ON_TIMEOUT);
                  SYS.DBMS_DEBUG.DEBUG_ON();
                END;
                """)) {
            call.registerOutParameter(1, Types.VARCHAR);
            call.setQueryTimeout(10);
            call.execute();
            return call.getString(1);
        }
    }

    private void execute(JdbcSession target, Review approval) {
        try (target) {
            var connection = target.connection();
            connection.setAutoCommit(false);
            try (var invocation = connection.prepareCall("BEGIN "
                    + OracleContainer.identifier(approval.context().user()) + "."
                    + OracleContainer.identifier(approval.procedure()) + "(); END;")) {
                invocation.setQueryTimeout(120);
                invocation.execute();
            } finally {
                connection.rollback();
            }
            execution.complete(null);
        } catch (Exception error) {
            execution.completeExceptionally(error);
        }
    }

    private void awaitExecution(boolean abort) throws SQLException {
        try { execution.get(8, TimeUnit.SECONDS); }
        catch (ExecutionException error) {
            if (!abort) throw new SQLException("La ejecución PL/SQL terminó con error.", error.getCause());
        } catch (TimeoutException error) {
            throw new SQLException("Oracle no confirmó el cierre de la ejecución de depuración.", error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SQLException("Se interrumpió la espera de Oracle.", interrupted);
        }
    }

    @Override public void close() throws Exception {
        if (closed) return;
        try {
            if (position != null && !position.finished() && !execution.isDone()) move(Move.ABORT);
        } finally {
            closed = true;
            observer.close();
        }
    }
}
