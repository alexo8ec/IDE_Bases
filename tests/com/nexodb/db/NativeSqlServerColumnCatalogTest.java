package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

public final class NativeSqlServerColumnCatalogTest {
    private static final DatabaseType ENGINE = DatabaseType.SQLSERVER;
    private static final String DB = "adisdb_diagram";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (port <= 1024 || port == 1433 || !args[1].matches("[0-9a-f]{32}")) {
            throw new AssertionError("A disposable LocalDB fixture is required");
        }
        var profile = new ConnectionProfile("sqlserver-columns-qa", "LocalDB column fixture", ENGINE,
                "127.0.0.1", port, "master", "", "jdbc:sqlserver://127.0.0.1:" + port
                + ";databaseName=master;encrypt=false;loginTimeout=8", ENGINE.driverClass(), args[2],
                AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            var conn = session.connection();
            equal(args[1], StoredObjectService.scalar(conn, "SELECT token FROM dbo.adisdb_checkpoint_marker"));
            equal("4", StoredObjectService.scalar(conn, "SELECT SERVERPROPERTY('EngineEdition')"));
            System.out.println(StoredObjectService.scalar(conn, "SELECT SERVERPROPERTY('ProductVersion')"));
            conn.setCatalog(DB);
            execute(conn, "CREATE TABLE dbo.qa_fallback (available int)",
                    "CREATE TABLE dbo.qa_shadow (dbo_only int)",
                    "CREATE TABLE sales.qa_shadow (visible int, private_col int, write_only int, seq int IDENTITY, computed AS visible+1)",
                    "INSERT INTO sales.qa_shadow(visible, private_col, write_only) VALUES (-1, 11, 0)",
                    "CREATE TABLE dbo.qa_unreadable (dbo_fallback int)",
                    "CREATE TABLE sales.qa_unreadable (sales_private int)",
                    "CREATE TABLE dbo.[qa]]quoted] ([a.b] int)",
                    "CREATE TABLE sales.qa_cte_left (id int IDENTITY PRIMARY KEY, amount int, note int, memo int)",
                    "CREATE TABLE sales.qa_cte_right (id int PRIMARY KEY, cost int, memo int)",
                    "INSERT INTO sales.qa_cte_left(amount,note) VALUES (10, 2)",
                    "INSERT INTO sales.qa_cte_right VALUES (1, 20, 4)",
                    "INSERT INTO dbo.qa_fallback VALUES (7)",
                    "CREATE USER qa_column_reader WITHOUT LOGIN WITH DEFAULT_SCHEMA=sales",
                    "CREATE ROLE qa_migration_extra",
                    "GRANT DELETE ON sales.qa_cte_right TO qa_migration_extra",
                    "GRANT SELECT ON dbo.qa_fallback TO qa_column_reader",
                    "GRANT SELECT ON dbo.qa_shadow TO qa_column_reader",
                    "GRANT SELECT ON dbo.qa_unreadable TO qa_column_reader",
                    "GRANT SELECT, INSERT, UPDATE ON sales.qa_cte_left TO qa_column_reader",
                    "GRANT SELECT ON sales.qa_cte_right TO qa_column_reader",
                    "DENY SELECT ON sales.qa_shadow TO qa_column_reader",
                    "GRANT SELECT ON sales.qa_shadow(visible) TO qa_column_reader",
                    "GRANT UPDATE ON sales.qa_shadow(write_only) TO qa_column_reader",
                    "GRANT INSERT ON sales.qa_shadow TO qa_column_reader");
            var completion = new SqlColumnCompletion(session);
            try (var peer = session.openAuxiliary(false)) {
                peer.connection().setCatalog(DB);
                verifyMigrationIdentity(session, peer);
                execute(conn, "EXECUTE AS USER = 'qa_column_reader'");
                try {
                    equal("7", StoredObjectService.scalar(conn, "SELECT available FROM qa_fallback"));
                    equal(List.of("available"), completion.columns("SELECT f. FROM qa_fallback f", "f", DB, List.of()));
                    String shadow = "SELECT s. FROM qa_shadow s";
                    equal(List.of("visible"), completion.columns(shadow, "s", DB, List.of()));
                    verifyJoinedCte(session, peer, completion);
                    verifyUnqualifiedCte(session, peer, completion);
                    verifyDerivedCte(session, completion);
                    String insert = "INSERT INTO qa_shadow ( ) VALUES (1)";
                    equal(List.of("visible", "private_col", "write_only"), completion.suggestions(insert, insert.indexOf(')'),
                            "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                    String update = "UPDATE qa_shadow SET  WHERE visible=1";
                    equal(List.of("write_only"), completion.suggestions(update, update.indexOf(" WHERE"),
                            "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                    String aliasUpdate = "WITH cfg AS (SELECT 1 AS v)\n"
                            + "UPDATE dst SET  FROM sales.qa_shadow AS dst CROSS JOIN cfg WHERE dst.visible=-1";
                    int aliasCaret = aliasUpdate.indexOf(" FROM");
                    equal(List.of("write_only"), completion.suggestions(aliasUpdate, aliasCaret,
                            "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                    execute(conn, aliasUpdate.substring(0, aliasCaret) + " write_only=cfg.v" + aliasUpdate.substring(aliasCaret));
                    String nested = "UPDATE dst SET write_only=(SELECT dst.) FROM sales.qa_shadow dst";
                    equal(List.of("visible"), completion.suggestions(nested, nested.indexOf("dst.") + 4,
                            "dst", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                    String top = "UPDATE TOP (0) dst SET  FROM sales.qa_shadow dst";
                    equal(List.of("write_only"), completion.suggestions(top, top.indexOf(" FROM"),
                            "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                    execute(conn, "UPDATE TOP (0) dst SET write_only=1 FROM sales.qa_shadow dst");
                    String cte = "WITH input AS (SELECT s.visible, s.write_only AS amount, s.computed FROM sales.qa_shadow AS s), "
                            + "target (readable, [write.amount], calculated) AS (SELECT visible, amount, computed FROM input) ";
                    String write = cte + "UPDATE target SET  WHERE readable=-1";
                    String alias = cte + "UPDATE d SET  FROM target AS d WHERE d.readable=-1";
                    String star = "WITH target AS (SELECT s.* FROM sales.qa_shadow s) UPDATE target SET ";
                    equal(List.of(), completion.suggestions(write, write.indexOf(" WHERE"), "", DB, List.of()));
                    equal(List.of(), completion.suggestions(star, star.length(), "", DB, List.of()));
                    String single = "WITH target AS (SELECT write_only AS amount FROM sales.qa_shadow) ";
                    try {
                        execute(conn, single + "UPDATE TOP (0) target SET amount=5");
                        throw new AssertionError("SQL Server allowed an update of a CTE with a column-only grant");
                    } catch (SQLException denied) {
                        equal(230, denied.getErrorCode());
                    }
                    execute(conn, single + "INSERT INTO target (amount) SELECT 5 WHERE 1=0");
                    execute(peer.connection(), "GRANT SELECT ON sales.qa_shadow(write_only,computed) TO qa_column_reader");
                    execute(peer.connection(), "GRANT UPDATE ON sales.qa_shadow TO qa_column_reader");
                    try {
                        equal(List.of("readable", "write.amount"), completion.suggestions(write, write.indexOf(" WHERE"),
                                "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
                        equal(List.of("readable", "write.amount"), completion.suggestions(alias, alias.lastIndexOf(" FROM"),
                                "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
                        equal(List.of("visible", "private_col", "write_only"), completion.suggestions(star, star.length(),
                                "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
                        String distinct = "WITH target AS (SELECT DISTINCT write_only FROM sales.qa_shadow) UPDATE target SET ";
                        equal(List.of(), completion.suggestions(distinct, distinct.length(), "", DB, List.of()));
                        String expression = "WITH target AS (SELECT write_only+1 AS derived FROM sales.qa_shadow) UPDATE target SET ";
                        equal(List.of(), completion.suggestions(expression, expression.length(), "", DB, List.of()));
                        execute(conn, cte + "UPDATE target SET [write.amount]=1 WHERE readable=-1",
                                cte + "UPDATE d SET [write.amount]=2 FROM target d WHERE d.readable=-1");
                    } finally {
                        execute(peer.connection(), "REVOKE UPDATE ON sales.qa_shadow TO qa_column_reader");
                        execute(peer.connection(), "REVOKE SELECT ON sales.qa_shadow(write_only,computed) FROM qa_column_reader");
                    }
                    equal(List.of(), completion.suggestions(write, write.indexOf(" WHERE"), "", DB, List.of()));
                    execute(peer.connection(), "GRANT UPDATE ON sales.qa_shadow(write_only) TO qa_column_reader");
                    equal(List.of("dbo_only"), completion.columns("SELECT s. FROM dbo.qa_shadow s", "s", DB, List.of()));
                    String insertCte = "WITH target AS (SELECT write_only AS amount, visible+1 AS derived, seq FROM sales.qa_shadow) "
                            + "INSERT INTO target ( ) VALUES (5)";
                    equal(List.of("amount"), completion.suggestions(insertCte, insertCte.indexOf(" )") + 1, "", DB, List.of())
                            .stream().map(SqlColumnCompletion.Suggestion::column).toList());
                    execute(conn, insertCte.replace("( )", "(amount)"));
                    String insertWithoutInto = insertCte.replace("INSERT INTO", "INSERT TOP (1)");
                    equal(List.of("amount"), completion.suggestions(insertWithoutInto, insertWithoutInto.indexOf(" )") + 1,
                            "", DB, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
                    equal(List.of(), completion.columns("SELECT u. FROM qa_unreadable u", "u", DB, List.of()));
                    requireDenied(conn, "SELECT private_col FROM qa_shadow");
                    requireDenied(conn, "SELECT * FROM qa_unreadable");
                    var partial = SqlSemanticInspection.reportInEditorContext(
                            "SELECT s.private_col FROM qa_shadow s", ENGINE, 1, session, peer, DB);
                    equal(List.of(), partial.findings());
                    equal(List.of(SqlSemanticInspection.CoverageGap.CATALOG), partial.gaps());
                    var restricted = SqlSemanticInspection.report("SELECT s.private_col FROM qa_shadow s", ENGINE, 1, session, DB);
                    equal(List.of(), restricted.findings());
                    equal(List.of(SqlSemanticInspection.CoverageGap.CATALOG), restricted.gaps());
                    execute(peer.connection(), "GRANT SELECT ON sales.qa_shadow(private_col) TO qa_column_reader");
                    equal(List.of("visible", "private_col"), completion.columns(shadow, "s", DB, List.of()));
                    execute(peer.connection(), "REVOKE SELECT ON sales.qa_shadow(private_col) FROM qa_column_reader");
                    equal(List.of("visible"), completion.columns(shadow, "s", DB, List.of()));
                } finally {
                    execute(conn, "REVERT");
                }
            }
            equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_shadow WHERE write_only=5"));
            equal("1", StoredObjectService.scalar(conn,
                    "SELECT COUNT(*) FROM sales.qa_shadow WHERE visible=-1 AND private_col=11 AND write_only=2"));
            equal(List.of("dbo_only"), completion.columns("SELECT s. FROM qa_shadow s", "s", DB, List.of()));
            equal(List.of("a.b"), completion.columns("SELECT q. FROM dbo.[qa]]quoted] q", "q", DB, List.of()));
            equal(List.of("token"), completion.columns("SELECT m. FROM master.dbo.adisdb_checkpoint_marker m", "m", DB, List.of()));
            execute(conn, "CREATE TABLE #qa_local(col_local int)");
            equal(List.of("col_local"), completion.columns("SELECT t. FROM #qa_local t", "t", DB, List.of()));
            execute(conn, "INSERT INTO #qa_local VALUES (1)");
            String temporary = "WITH target AS (SELECT col_local AS temp_value, available FROM #qa_local t "
                    + "CROSS JOIN dbo.qa_fallback f) ";
            equal(List.of("temp_value", "available"), cteCandidates(completion, temporary + "UPDATE target SET |"));
            execute(conn, temporary + "UPDATE target SET temp_value=2");
            equal("2", StoredObjectService.scalar(conn, "SELECT col_local FROM #qa_local"));
            System.out.println("CTE binding: temporary column resolved and written in its own session");
            var findings = SqlSemanticInspection.inspect("SELECT s.missing FROM dbo.qa_shadow s WHERE s.dbo_only='texto'",
                    ENGINE, 1, session, DB);
            equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "s.missing"),
                    new SqlSemanticInspection.Issue(1, "TYPE", "s.dbo_only")), findings);
            equal(List.of(new SqlSemanticInspection.Issue(2, "COLUMN", "m.no_existe")), SqlSemanticInspection.inspect(
                    "USE master;\nSELECT m.no_existe FROM dbo.adisdb_checkpoint_marker m", ENGINE, 1, session, DB));
            var changed = SqlSemanticInspection.report("EXECUTE AS USER = 'qa_column_reader';\nSELECT s.missing FROM qa_shadow s",
                    ENGINE, 1, session, DB);
            equal(List.of(), changed.findings());
            equal(true, changed.gaps().contains(SqlSemanticInspection.CoverageGap.CATALOG));
            equal(DB, conn.getCatalog());
            verifyCaseSensitiveCte(session, completion);
        }
        System.out.println("SQL Server editor catalog: OK (scope, column grants, CTE insert, CTE update scope, aliases and computed columns)");
    }

    private static void verifyMigrationIdentity(JdbcSession session, JdbcSession peer) throws SQLException {
        var connection = session.connection();
        String owner = JdbcWriteContext.approvalIdentity(session);
        equal(owner, JdbcWriteContext.approvalIdentity(peer));
        execute(connection, "EXECUTE AS USER = 'qa_column_reader'");
        try {
            String limited = JdbcWriteContext.approvalIdentity(session);
            equal(false, owner.equals(limited));
            equal("0", StoredObjectService.scalar(connection, "SELECT HAS_PERMS_BY_NAME('sales.qa_cte_right','OBJECT','DELETE')"));
            execute(peer.connection(), "ALTER ROLE qa_migration_extra ADD MEMBER qa_column_reader");
            try {
                // Rebuild the token as a fresh scheduler connection would.
                execute(connection, "REVERT", "EXECUTE AS USER = 'qa_column_reader'");
                equal("1", StoredObjectService.scalar(connection, "SELECT HAS_PERMS_BY_NAME('sales.qa_cte_right','OBJECT','DELETE')"));
                equal(false, limited.equals(JdbcWriteContext.approvalIdentity(session)));
            } finally {
                execute(peer.connection(), "ALTER ROLE qa_migration_extra DROP MEMBER qa_column_reader");
            }
        } finally {
            execute(connection, "REVERT");
        }
        equal(owner, JdbcWriteContext.approvalIdentity(session));
        System.out.println("Migration identity: LocalDB catalog and principal are stable on a new connection and distinguish inherited roles.");
    }

    private static void verifyJoinedCte(JdbcSession session, JdbcSession owner, SqlColumnCompletion completion) throws Exception {
        String cte = "WITH target AS (SELECT l.amount AS price, l.note, r.cost AS expense, r.memo, l.amount+1 AS derived "
                + "FROM sales.qa_cte_left l INNER JOIN sales.qa_cte_right r ON l.id=r.id) ";
        var conn = session.connection();
        execute(conn, cte + "UPDATE target SET price=11, note=3", cte + "INSERT INTO target (price, note) VALUES (7, 2)");
        System.out.println("LocalDB accepted a write to one joined source with the other source readable");
        var oneGranted = cteCandidates(completion, cte + "UPDATE target SET |");
        execute(owner.connection(), "GRANT UPDATE, INSERT ON sales.qa_cte_right TO qa_column_reader");
        try {
            execute(conn, cte + "UPDATE target SET expense=21");
            try {
                execute(conn, cte + "UPDATE target SET price=100, expense=101");
                throw new AssertionError("SQL Server accepted an update across two joined sources");
            } catch (SQLException error) {
                equal(4405, error.getErrorCode());
            }
            String self = "WITH target AS (SELECT l.note AS left_note, r.amount AS right_amount FROM sales.qa_cte_left l "
                    + "INNER JOIN sales.qa_cte_left r ON l.id=r.id) ";
            try {
                execute(conn, self + "UPDATE TOP (0) target SET left_note=1, right_amount=2");
                throw new AssertionError("SQL Server accepted a write to both aliases of a self-join");
            } catch (SQLException error) {
                equal(4405, error.getErrorCode());
                System.out.println("LocalDB rejected a mixed self-join update with " + error.getErrorCode());
            }
            equal(List.of("price", "note"), oneGranted);
            equal(List.of("price", "note", "expense", "memo"), cteCandidates(completion, cte + "UPDATE target SET |"));
            equal(List.of("note"), cteCandidates(completion, cte + "UPDATE target SET price+=1, |"));
            equal(List.of("memo"), cteCandidates(completion, cte + "UPDATE target SET |, expense=21"));
            equal(List.of("note"), cteCandidates(completion, cte + "INSERT INTO target (price, |) VALUES (1, 2)"));
            equal(List.of(), cteCandidates(completion, cte + "UPDATE target SET price=11, expense=21, |"));
            equal(List.of(), cteCandidates(completion, self + "UPDATE target SET left_note=3, |"));
            String repeated = "WITH base AS (SELECT id, note, amount FROM sales.qa_cte_left), target AS "
                    + "(SELECT a.note AS left_note, b.amount AS right_amount FROM base a JOIN base b ON a.id=b.id) ";
            equal(List.of("left_note", "right_amount"), cteCandidates(completion, repeated + "UPDATE target SET |"));
            equal(List.of(), cteCandidates(completion, repeated + "UPDATE target SET left_note=3, |"));
            String pivot = "WITH target AS (SELECT note FROM sales.qa_cte_left "
                    + "PIVOT (MAX(amount) FOR id IN ([1])) p) UPDATE target SET |";
            equal(List.of(), cteCandidates(completion, pivot));
            equal(List.of(new SqlSemanticInspection.Issue(2, "WRITE_RELATION", "expense")), SqlSemanticInspection.inspect(
                    cte + "UPDATE target SET price+=1,\n expense=21", ENGINE, 1));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_RELATION", "expense")), SqlSemanticInspection.inspect(
                    cte + "INSERT INTO target (price, expense) VALUES (1, 2)", ENGINE, 1));
            equal(List.of(), SqlSemanticInspection.inspect(cte + "UPDATE target SET price=11, note=3", ENGINE, 1));
        } finally {
            execute(owner.connection(), "REVOKE UPDATE, INSERT ON sales.qa_cte_right FROM qa_column_reader");
        }
        equal(oneGranted, cteCandidates(completion, cte + "UPDATE target SET |"));
        equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_cte_left WHERE id=1 AND amount=11 AND note=3"));
        equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_cte_right WHERE id=1 AND cost=21"));
        equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_cte_left WHERE id=2 AND amount=7 AND note=2"));
    }

    private static List<String> cteCandidates(SqlColumnCompletion completion, String sql) throws SQLException {
        int caret = sql.indexOf('|');
        return completion.suggestions(sql.replace("|", ""), caret, "", DB, List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList();
    }

    private static void verifyUnqualifiedCte(JdbcSession session, JdbcSession owner, SqlColumnCompletion completion) throws Exception {
        var conn = session.connection();
        var admin = owner.connection();
        String from = " FROM sales.qa_cte_left l JOIN sales.qa_cte_right r ON l.id=r.id) ";
        String unique = "WITH target AS (SELECT AmOuNt AS price, note, cost AS expense" + from;
        String ambiguous = "WITH target AS (SELECT MeMo AS mixed" + from;
        execute(admin, "REVOKE SELECT ON sales.qa_cte_right FROM qa_column_reader",
                "GRANT SELECT ON sales.qa_cte_right(id,cost) TO qa_column_reader");
        try {
            requireDenied(conn, "SELECT memo FROM sales.qa_cte_right");
            execute(conn, unique + "UPDATE target SET price=12, note=4");
            try {
                execute(conn, ambiguous + "UPDATE target SET mixed=7");
                throw new AssertionError("SQL Server accepted an ambiguous unqualified column");
            } catch (SQLException error) {
                equal(209, error.getErrorCode());
                System.out.println("LocalDB reported 209 even though one of the two columns could not be selected");
            }
            equal(List.of("price", "note"), cteCandidates(completion, unique + "UPDATE target SET |"));
            equal(List.of("note"), cteCandidates(completion, unique + "UPDATE target SET price=12, |"));
            equal(List.of(), cteCandidates(completion, ambiguous + "UPDATE target SET |"));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_AMBIGUOUS", "mixed")), SqlSemanticInspection.inspect(
                    ambiguous + "UPDATE target SET mixed=7", ENGINE, 1, session, DB));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_RELATION", "expense")), SqlSemanticInspection.inspect(
                    unique + "UPDATE target SET price=12, expense=6", ENGINE, 1, session, DB));
            String chain = unique.replace("target AS", "seed AS")
                    + ", target AS (SELECT s.price AS renamed, s.note FROM seed s) ";
            equal(List.of("renamed", "note"), cteCandidates(completion, chain + "UPDATE target SET |"));
            execute(admin, "REVOKE SELECT ON sales.qa_cte_right(id,cost) FROM qa_column_reader");
            equal(List.of(), cteCandidates(completion, unique + "UPDATE target SET |"));
            var incomplete = SqlSemanticInspection.report(ambiguous + "UPDATE target SET mixed=7", ENGINE, 1, session, DB);
            equal(List.of(), incomplete.findings());
            equal(true, incomplete.gaps().contains(SqlSemanticInspection.CoverageGap.CATALOG));
        } finally {
            execute(admin, "REVOKE SELECT ON sales.qa_cte_right(id,cost) FROM qa_column_reader",
                    "GRANT SELECT ON sales.qa_cte_right TO qa_column_reader");
        }
        equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_cte_left WHERE id=1 AND amount=12 AND note=4"));
        System.out.println("CTE binding: unique names, hidden ambiguity, chained aliases and unknown source verified");
    }

    private static void verifyCaseSensitiveCte(JdbcSession session, SqlColumnCompletion completion) throws Exception {
        String database = "adisdb_cte_cs";
        var conn = session.connection();
        var dataFile = Path.of(StoredObjectService.scalar(conn, "SELECT physical_name FROM sys.database_files WHERE file_id=1"));
        var fixture = dataFile.getParent();
        String data = fixture.resolve("cte-sensitive.mdf").toString().replace("'", "''");
        String log = fixture.resolve("cte-sensitive.ldf").toString().replace("'", "''");
        execute(conn, "CREATE DATABASE " + database + " ON (NAME='cte_sensitive', FILENAME='" + data
                + "') LOG ON (NAME='cte_sensitive_log', FILENAME='" + log + "') COLLATE Latin1_General_100_CS_AS");
        conn.setCatalog(database);
        try {
            execute(conn, "CREATE TABLE dbo.qa_left (id int, Amount int)",
                    "CREATE TABLE dbo.qa_right (id int, amount int)",
                    "INSERT INTO dbo.qa_left VALUES (1,10)",
                    "INSERT INTO dbo.qa_right VALUES (1,20)");
            String cte = "WITH target AS (SELECT Amount AS upper_price, amount AS lower_price "
                    + "FROM dbo.qa_left l JOIN dbo.qa_right r ON l.id=r.id) ";
            String update = cte + "UPDATE target SET ";
            equal(List.of("upper_price", "lower_price"), completion.suggestions(update, update.length(), "", database, List.of())
                    .stream().map(SqlColumnCompletion.Suggestion::column).toList());
            execute(conn, update + "lower_price=21");
            equal("10", StoredObjectService.scalar(conn, "SELECT Amount FROM dbo.qa_left"));
            equal("21", StoredObjectService.scalar(conn, "SELECT amount FROM dbo.qa_right"));
            String derived = cte.replace("FROM dbo.qa_left l", "FROM (SELECT id, Amount FROM dbo.qa_left) l");
            String derivedUpdate = derived + "UPDATE target SET ";
            equal(List.of("upper_price", "lower_price"), completion.suggestions(derivedUpdate, derivedUpdate.length(),
                    "", database, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
            execute(conn, derivedUpdate + "upper_price=11");
            equal("11", StoredObjectService.scalar(conn, "SELECT Amount FROM dbo.qa_left"));
            equal("21", StoredObjectService.scalar(conn, "SELECT amount FROM dbo.qa_right"));
            System.out.println("CTE binding: Latin1_General_100_CS_AS distinguishes Amount and amount through a derived source");
        } finally {
            conn.setCatalog(DB);
        }
    }

    private static void verifyDerivedCte(JdbcSession session, SqlColumnCompletion completion) throws Exception {
        var conn = session.connection();
        String derived = "WITH target AS (SELECT AmOuNt AS price, l.note, r.cost AS expense, r.calculated "
                + "FROM (SELECT id, amount, note FROM sales.qa_cte_left) l "
                + "JOIN (SELECT id, cost, cost+1 AS calculated FROM sales.qa_cte_right) r ON l.id=r.id) ";
        String ambiguous = "WITH target AS (SELECT NoTe AS collision FROM sales.qa_cte_left l "
                + "JOIN (SELECT id, cost+1 AS note FROM sales.qa_cte_right) r ON l.id=r.id) ";
        execute(conn, derived + "UPDATE target SET price=13, note=5");
        try {
            execute(conn, ambiguous + "UPDATE target SET collision=11");
            throw new AssertionError("SQL Server accepted a base column that collides with a computed projection");
        } catch (SQLException error) {
            equal(209, error.getErrorCode());
            System.out.println("LocalDB reported 209 for the name shared with a computed projection");
        }
        equal(List.of("price", "note"), cteCandidates(completion, derived + "UPDATE target SET |"));
        equal(List.of("note"), cteCandidates(completion, derived + "UPDATE target SET price=13, |"));
        equal(List.of(), cteCandidates(completion, ambiguous + "UPDATE target SET |"));
        equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_AMBIGUOUS", "collision")), SqlSemanticInspection.inspect(
                ambiguous + "UPDATE target SET collision=11", ENGINE, 1, session, DB));
        String renamed = "WITH target AS (SELECT q.NEw_AmOuNt AS price, q.new_note AS note FROM "
                + "(SELECT id, amount, note FROM (SELECT id, amount, note FROM sales.qa_cte_left) nested) "
                + "AS q(join_id, new_amount, new_note) JOIN sales.qa_cte_right r ON q.join_id=r.id) ";
        equal(List.of("price", "note"), cteCandidates(completion, renamed + "UPDATE target SET |"));
        execute(conn, renamed + "UPDATE target SET price=14");
        String wildcard = "WITH target AS (SELECT amount AS price, note FROM (SELECT * FROM sales.qa_cte_left) l "
                + "JOIN sales.qa_cte_right r ON l.id=r.id) ";
        equal(List.of("price", "note"), cteCandidates(completion, wildcard + "UPDATE target SET |"));
        String chained = "WITH left_rows AS (SELECT id, note AS left_note, amount FROM sales.qa_cte_left), "
                + "right_rows AS (SELECT id, cost AS right_cost FROM sales.qa_cte_right), "
                + "target AS (SELECT left_note, amount AS price, right_cost FROM left_rows l JOIN right_rows r ON l.id=r.id) ";
        equal(List.of("left_note", "price"), cteCandidates(completion, chained + "UPDATE target SET |"));
        equal("1", StoredObjectService.scalar(conn, "SELECT COUNT(*) FROM sales.qa_cte_left WHERE id=1 AND amount=14 AND note=5"));
        System.out.println("CTE binding: nested derived sources, positional aliases and computed ambiguity verified");
    }

    private static void execute(Connection connection, String... commands) throws SQLException {
        try (var statement = connection.createStatement()) {
            for (String command : commands) statement.execute(command);
        }
    }

    private static void requireDenied(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var ignored = statement.executeQuery(sql)) {
            throw new AssertionError("The fixture allowed a SELECT it should deny: " + sql);
        } catch (SQLException denied) {
            if (denied.getErrorCode() != 229 && denied.getErrorCode() != 230) throw denied;
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
