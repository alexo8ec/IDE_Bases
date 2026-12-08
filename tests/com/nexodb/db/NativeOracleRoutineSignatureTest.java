package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Path;

public final class NativeOracleRoutineSignatureTest {
    private static final String OWNER = "ADISDB_CHECKPOINT_OWNER";
    private static final String READER = "ADISDB_CHECKPOINT_WRITER";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (port <= 1024 || port == 1521 || !args[1].matches("[0-9a-f]{32}"))
            throw new AssertionError("Expected a disposable Oracle PDB");
        String driver = Path.of(args[2]).toRealPath().toString();
        try (var owner = open(port, driver, OWNER, "ADISDB_CHECKPOINT_OWNER_PASSWORD");
             var reader = open(port, driver, READER, "ADISDB_CHECKPOINT_WRITER_PASSWORD")) {
            var connection = owner.connection();
            String version = connection.getMetaData().getDatabaseProductVersion();
            require(version.contains("23.26.4") && "FREEPDB1".equals(StoredObjectService.scalar(connection,
                    "SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM dual"))
                    && args[1].equals(StoredObjectService.scalar(connection, "SELECT token FROM CHECKPOINT_FIXTURE_MARKER")),
                    "Unexpected Oracle fixture");
            System.out.println(version.replace('\n', ' '));
            try (var sql = connection.createStatement()) {
                sql.execute("""
                        CREATE PACKAGE QA_SIG AS
                          FUNCTION pick(p NUMBER, bump NUMBER DEFAULT 1) RETURN NUMBER;
                          FUNCTION pick(p VARCHAR2) RETURN VARCHAR2;
                          FUNCTION wrap(p NUMBER) RETURN NUMBER;
                        END QA_SIG;
                        """);
                sql.execute("""
                        CREATE PACKAGE BODY QA_SIG AS
                          FUNCTION pick(p NUMBER, bump NUMBER DEFAULT 1) RETURN NUMBER IS BEGIN RETURN p + bump; END;
                          FUNCTION pick(p VARCHAR2) RETURN VARCHAR2 IS BEGIN RETURN p; END;
                          FUNCTION wrap(p NUMBER) RETURN NUMBER IS BEGIN RETURN p * 2; END;
                        END QA_SIG;
                        """);
                sql.execute("GRANT EXECUTE ON QA_SIG TO " + READER);
                sql.execute("CREATE FUNCTION QA_HIDDEN(p NUMBER) RETURN NUMBER IS BEGIN RETURN p; END;");
            }
            var numeric = resolve(reader, "SELECT " + OWNER + ".qa_sig.pick(CAST(7 AS NUMBER)) FROM dual", "pick");
            require(numeric.exact() != null && "NUMBER".equals(numeric.exact().result())
                    && numeric.exact().parameters().get(1).optional() && numeric.signatures().size() == 2, numeric);
            require("8".equals(StoredObjectService.scalar(reader.connection(),
                    "SELECT " + OWNER + ".qa_sig.pick(CAST(7 AS NUMBER)) FROM dual")), "Oracle returned an unexpected value");
            var nested = resolve(reader, "SELECT " + OWNER + ".qa_sig.wrap(" + OWNER
                    + ".qa_sig.pick(p => CAST(7 AS NUMBER))) FROM dual", "wrap");
            require(nested.exact() != null, nested);
            var text = resolve(reader, "SELECT " + OWNER + ".qa_sig.pick(CAST('hi' AS VARCHAR2(10))) FROM dual", "pick");
            require(text.exact() != null && "VARCHAR2".equals(text.exact().result()), text);
            var unknown = resolve(reader, "SELECT " + OWNER + ".qa_sig.pick(NULL) FROM dual", "pick");
            require(unknown.exact() == null && unknown.signatures().size() == 2, unknown);
            require(resolve(reader, "SELECT " + OWNER + ".qa_hidden(7) FROM dual", "qa_hidden").signatures().isEmpty(),
                    "A restricted account saw a function without EXECUTE");
            try {
                SqlRoutineSignatures.resolve(reader, owner, "SELECT " + OWNER + ".qa_sig.pick(7) FROM dual", 34);
                throw new AssertionError("A mismatched auxiliary identity was accepted");
            } catch (java.sql.SQLException expected) {
                require(expected.getMessage().contains("auxiliar"), expected);
            }
            try (var other = reader.openAuxiliary(true)) {
                JdbcDatabaseContext.selectTaskTarget(other, OWNER);
                var answer = SqlRoutineSignatures.resolve(reader, other, "SELECT qa_sig.pick(CAST(7 AS NUMBER)) FROM dual", 16);
                require(answer.exact() != null, answer);
            }
            require(READER.equals(JdbcDatabaseContext.oracleSchema(reader.connection())), "Changed editor schema");
        }
        System.out.println("NativeOracleRoutineSignatureTest: OK (package overloads, defaults, named and nested arguments, restricted catalog)");
    }

    private static JdbcSession open(int port, String driver, String user, String variable) throws Exception {
        var engine = DatabaseType.ORACLE;
        var url = "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1";
        var profile = new ConnectionProfile(user, user, engine, "127.0.0.1", port, "FREEPDB1", user,
                url, engine.driverClass(), driver, false);
        return JdbcSession.open(profile, System.getenv(variable).toCharArray());
    }

    private static SqlRoutineSignatures.Resolution resolve(JdbcSession session, String sql, String function)
            throws Exception {
        return SqlRoutineSignatures.resolve(session, sql, sql.indexOf(function) + 1);
    }

    private static void require(boolean passed, Object detail) {
        if (!passed) throw new AssertionError(detail);
    }
}
