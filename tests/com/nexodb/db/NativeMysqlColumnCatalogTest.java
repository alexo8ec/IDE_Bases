package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class NativeMysqlColumnCatalogTest {
    private static final String MAIN = "adisdb_column_qa";
    private static final String OTHER = "adisdb_column_alt";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path folder = Path.of(args[1]).toRealPath();
        DatabaseType type = DatabaseType.valueOf(args[3].toUpperCase(Locale.ROOT));
        if (port <= 1024 || port == 3306 || !folder.getFileName().toString().startsWith("adisdb-maria-editor-")) {
            throw new AssertionError("A disposable MySQL-family fixture is required");
        }
        char[] password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile(type, port, args[2], "adisdb_column_reader"), password)) {
            var connection = session.connection();
            requireFixture(connection, folder);
            System.out.println(StoredObjectService.scalar(connection, "SELECT VERSION()"));
            var completion = new SqlColumnCompletion(session);
            String query = "SELECT p. FROM people p";
            equal(List.of("visible"), completion.columns(query, "p", MAIN, List.of()));
            requireDenied(connection, "SELECT private_col FROM people");
            equal(List.of("item.value"), completion.columns("SELECT p. FROM `odd``table` p", "p", MAIN, List.of()));
            equal(List.of("other_value"), completion.columns("SELECT p. FROM " + OTHER + ".people p", "p", MAIN, List.of()));
            String insert = "INSERT INTO people ( ) VALUES (1)";
            equal(List.of("write_only"), completion.suggestions(insert, insert.indexOf(')'), "", MAIN, List.of())
                    .stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
            String update = "UPDATE people SET  WHERE visible=1";
            equal(List.of("write_only"), completion.suggestions(update, update.indexOf(" WHERE"), "", MAIN, List.of())
                    .stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
            String join = "UPDATE people AS dst JOIN (SELECT 1 AS v) AS seed ON true SET dst.";
            String joinedUpdate = join + " = seed.v WHERE dst.visible=-1";
            equal(List.of("write_only"), completion.suggestions(joinedUpdate, join.length(), "dst", MAIN, List.of())
                    .stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
            execute(connection, join + "write_only = seed.v WHERE dst.visible=-1");
            String twoTables = "UPDATE people AS dst JOIN " + OTHER + ".people AS other ON true SET  WHERE dst.visible=-1";
            equal(List.of("dst.write_only"), completion.suggestions(twoTables, twoTables.indexOf(" WHERE"), "", MAIN, List.of())
                    .stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
            var restricted = SqlSemanticInspection.report("SELECT p.private_col FROM people p", type, 1, session, MAIN);
            equal(List.of(), restricted.findings());
            equal(List.of(SqlSemanticInspection.CoverageGap.CATALOG), restricted.gaps());
            String limitedIdentity = JdbcWriteContext.approvalIdentity(session);
            try (var peer = session.openAuxiliary(false)) {
                equal(limitedIdentity, JdbcWriteContext.approvalIdentity(peer));
            }
            execute(connection, "SET ROLE adisdb_column_extra");
            equal(false, limitedIdentity.equals(JdbcWriteContext.approvalIdentity(session)));
            equal(List.of("visible", "private_col"), completion.columns(query, "p", MAIN, List.of()));
            execute(connection, "SET ROLE NONE");
            equal(limitedIdentity, JdbcWriteContext.approvalIdentity(session));
            System.out.println("Migration identity: a new connection preserves the fingerprint and SET ROLE changes it.");
            equal(List.of("visible"), completion.columns(query, "p", MAIN, List.of()));
            execute(connection, "CREATE TEMPORARY TABLE people (local_only int)");
            execute(connection, "INSERT INTO people VALUES (47)");
            equal("47", StoredObjectService.scalar(connection, "SELECT local_only FROM people"));
            equal(List.of("local_only"), completion.columns(query, "p", MAIN, List.of()));
            try (var peer = session.openAuxiliary(true)) {
                var local = SqlSemanticInspection.reportInEditorContext("SELECT p.local_only FROM people p", type, 1, session, peer, MAIN);
                equal(List.of(), local.findings());
                equal(List.of(), local.gaps());
            }
            execute(connection, "DROP TEMPORARY TABLE people");
            equal(List.of("visible"), completion.columns(query, "p", MAIN, List.of()));
            String admin = type == DatabaseType.MYSQL ? "adisdb_fixture" : "root";
            try (var owner = JdbcSession.open(profile(type, port, args[2], admin), password)) {
                requireFixture(owner.connection(), folder);
                equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "p.missing")), SqlSemanticInspection.inspect(
                        "SELECT p.missing FROM people p", type, 1, owner, MAIN));
                equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_COLUMN", "people.missing")), SqlSemanticInspection.inspect(
                        "INSERT INTO people (missing) VALUES (1)", type, 1, owner, MAIN));
                equal(List.of(new SqlSemanticInspection.Issue(3, "WRITE_WIDTH", "2 / 1")), SqlSemanticInspection.inspect(
                        "INSERT INTO people (visible, write_only)\nWITH seed AS (SELECT 1 AS v)\nSELECT v FROM seed", type, 1, owner, MAIN));
                execute(owner.connection(), "INSERT INTO people (visible, write_only) WITH seed AS (SELECT 1 AS v) "
                        + "SELECT v, v FROM seed WHERE v=-1");
                equal(List.of(new SqlSemanticInspection.Issue(2, "COLUMN", "p.visible")), SqlSemanticInspection.inspect(
                        "USE " + OTHER + ";\nSELECT p.visible FROM people p", type, 1, owner, MAIN));
                equal(MAIN, StoredObjectService.scalar(owner.connection(), "SELECT DATABASE()"));
            }
        } finally { Arrays.fill(password, '\0'); }
        System.out.println(type + " editor catalog: OK (column grants, role changes, write targets, quoted names and temporary shadowing)");
    }

    private static ConnectionProfile profile(DatabaseType type, int port, String driver, String user) {
        String url = type == DatabaseType.MYSQL
                ? "jdbc:mysql://127.0.0.1:" + port + "/" + MAIN + "?sslMode=REQUIRED&allowPublicKeyRetrieval=true"
                : "jdbc:mariadb://127.0.0.1:" + port + "/" + MAIN + "?sslMode=disable";
        return new ConnectionProfile(user, "Column catalog fixture", type, "127.0.0.1", port, MAIN,
                user, url, type.driverClass(), driver, false);
    }

    private static void requireFixture(Connection connection, Path folder) throws Exception {
        Path actual = Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir"));
        if (!Files.isSameFile(folder.resolve("data"), actual)) throw new AssertionError("Refusing a server outside the fixture");
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute(sql); }
    }

    private static void requireDenied(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var ignored = statement.executeQuery(sql)) {
            throw new AssertionError("The fixture unexpectedly allowed access");
        } catch (SQLException denied) {
            if (denied.getErrorCode() != 1142 && denied.getErrorCode() != 1143) throw denied;
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
