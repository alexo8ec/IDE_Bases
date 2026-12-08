package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class NativeMysqlRoutineSignatureTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        if (port <= 1024 || port == 3306 || port == 3307 || !fixture.getFileName().toString().startsWith("adisdb-maria-editor-"))
            throw new AssertionError("Expected a disposable fixture");
        boolean mysql = "mysql".equals(args[3]);
        var engine = mysql ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        String url = mysql ? "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=REQUIRED"
                : "jdbc:mariadb://127.0.0.1:" + port + "/mysql";
        var profile = new ConnectionProfile("routine-fixture", "Disposable routine fixture", engine, "127.0.0.1", port,
                "", mysql ? "adisdb_fixture" : "root", url, engine.driverClass(), args[2], false);
        try (JdbcSession session = JdbcSession.open(profile, System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray())) {
            var connection = session.connection();
            require(Files.isSameFile(fixture.resolve("data"), Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir"))),
                    "Refusing a server outside the fixture");
            System.out.println(engine + " " + connection.getMetaData().getDatabaseProductVersion());
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE adisdb_sync");
                statement.execute("CREATE DATABASE adisdb_sync_restore");
                statement.execute("CREATE FUNCTION adisdb_sync.qa_amount(p DECIMAL(10,2)) RETURNS DECIMAL(12,2) DETERMINISTIC RETURN p");
                statement.execute("CREATE FUNCTION adisdb_sync_restore.qa_amount(p INT) RETURNS INT DETERMINISTIC RETURN p");
                statement.execute("CREATE FUNCTION adisdb_sync.qa_total(p DECIMAL(12,2)) RETURNS DECIMAL(12,2) DETERMINISTIC RETURN p");
                statement.execute("CREATE FUNCTION adisdb_sync.qa_big(p BIGINT) RETURNS BIGINT DETERMINISTIC RETURN p");
                statement.execute("CREATE FUNCTION adisdb_sync.qa_zero() RETURNS INT DETERMINISTIC RETURN 42");
                statement.execute("CREATE TABLE adisdb_sync.qa_data(Amount DECIMAL(12,2))");
            }
            connection.setCatalog("adisdb_sync");
            var nested = resolve(session, "SELECT qa_total(qa_amount(CAST(1 AS DECIMAL(10,2))))", "qa_total");
            require(nested.exact() != null && nested.arguments().equals(List.of("DECIMAL")) && nested.exact().result().startsWith("decimal"), nested);
            var qualified = resolve(session, "SELECT adisdb_sync_restore.qa_amount(42)", "qa_amount");
            require(qualified.exact() != null && qualified.exact().schema().equals("adisdb_sync_restore")
                    && qualified.signatures().size() == 1, qualified);
            var column = resolve(session, "SELECT qa_total(d.amount) FROM qa_data d", "qa_total");
            require(column.exact() != null, column);
            var widening = resolve(session, "SELECT qa_big(1)", "qa_big");
            require(widening.compatible() != null && widening.exact() == null, widening);
            require(resolve(session, "SELECT qa_big(CAST(1 AS SIGNED INTEGER))", "qa_big").exact() != null, "Signed cast");
            var incomplete = resolve(session, "SELECT qa_zero(", "qa_zero");
            require(incomplete.exact() == null && incomplete.signatures().size() == 1, incomplete);
            require(resolve(session, "SELECT qa_zero()", "qa_zero").exact() != null, "Zero-argument function");
            var trailingComma = resolve(session, "SELECT qa_amount(CAST(1 AS DECIMAL(10,2)),)", "qa_amount");
            require(trailingComma.exact() == null && trailingComma.signatures().size() == 1, trailingComma);
            var invalidCast = resolve(session, "SELECT qa_amount(CAST(1 AS DECIMAL(10,x)))", "qa_amount");
            require(invalidCast.exact() == null && invalidCast.signatures().size() == 1, invalidCast);
            try (var reader = session.openAuxiliary(true)) {
                JdbcDatabaseContext.selectTaskTarget(reader, "adisdb_sync_restore");
                var result = SqlRoutineSignatures.resolve(session, reader, "SELECT qa_amount(42)", 9);
                require(result.exact() != null && result.exact().schema().equals("adisdb_sync_restore"), result);
            }
            require("adisdb_sync".equals(connection.getCatalog()), "Changed editor catalog");
        }
        System.out.println("NativeMysqlRoutineSignatureTest: OK (nested functions, precision, scoped names, column types, aperture and auxiliary catalog)");
    }

    private static SqlRoutineSignatures.Resolution resolve(JdbcSession session, String sql, String function)
            throws Exception {
        return SqlRoutineSignatures.resolve(session, sql, sql.indexOf(function) + 1);
    }

    private static void require(boolean result, Object detail) {
        if (!result) throw new AssertionError(detail);
    }
}
