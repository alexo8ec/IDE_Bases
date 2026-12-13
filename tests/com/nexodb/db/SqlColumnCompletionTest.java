package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.nexodb.MetadataFixture.equal;

public final class SqlColumnCompletionTest {
    public static void main(String[] args)throws Exception {
        AtomicInteger reads=new AtomicInteger();
        JdbcSession session=MetadataFixture.session("columns",DatabaseType.MYSQL,(proxy,method,values)->switch(method.getName()){
            case "storesUpperCaseIdentifiers","storesLowerCaseIdentifiers" -> false;
            case "getColumns" -> {
                reads.incrementAndGet();String table=values[2].toString();
                if(table.equals("odd\\_\\%"))yield MetadataFixture.rows(new String[]{"COLUMN_NAME","ORDINAL_POSITION","DATA_TYPE"},new Object[]{"strange",1,java.sql.Types.VARCHAR});
                if(table.equals("items")){equal("db2",values[0]);yield MetadataFixture.rows(new String[]{"COLUMN_NAME","ORDINAL_POSITION","DATA_TYPE"},new Object[]{"item_id",1,java.sql.Types.INTEGER});}
                equal("people",table);
                yield MetadataFixture.rows(new String[]{"COLUMN_NAME","ORDINAL_POSITION","DATA_TYPE"},new Object[]{"full name",2,java.sql.Types.VARCHAR},new Object[]{"id",1,java.sql.Types.INTEGER});
            }
            default -> throw new AssertionError(method.getName());
        });
        SqlColumnCompletion provider=new SqlColumnCompletion(session);
        equal(List.of("id","full name"),provider.columns("SELECT p. FROM people p","p","db1",List.of()));equal(1,reads.get());
        equal(List.of("id","full name"),provider.columns("UPDATE people SET na","","db1",List.of()));equal(1,reads.get());
        equal(List.of("id","full name"),provider.columns("people.","people","db1",List.of("people")));equal(1,reads.get());
        equal(List.of(),provider.columns("SELECT p. FROM people p","other","db1",List.of()));equal(1,reads.get());
        equal(List.of("item_id"),provider.columns("SELECT b. FROM db1.people a JOIN db2.items b ON a.id=b.item_id","b","db1",List.of()));equal(2,reads.get());
        var automatic=provider.suggestions("SELECT * FROM people p WHERE fu","","db1",List.of());
        equal(new SqlColumnCompletion.Suggestion("full name  ·  people (p)","p.full name","full name","people","p"),automatic.get(1));
        var multiple=provider.suggestions("SELECT * FROM people p JOIN db2.items i ON p.id=i.item_id WHERE id","","db1",List.of());
        equal(true,multiple.stream().anyMatch(value->value.label().equals("id  ·  people (p)")&&value.insertion().equals("p.id")));
        equal(true,multiple.stream().anyMatch(value->value.label().equals("item_id  ·  items (i)")&&value.insertion().equals("i.item_id")));
        equal(List.of("strange"),provider.columns("SELECT t. FROM db1.`odd_%` t","t","db1",List.of()));equal(3,reads.get());
        equal("`full name`",provider.identifier("full name"));equal("`a``b`",provider.identifier("a`b"));
        provider.columns("SELECT * FROM people WHERE id=1","","db2",List.of());equal(4,reads.get());
        provider.clear();provider.columns("SELECT * FROM people","","db1",List.of());equal(5,reads.get());
        String cte = "WITH customers(customer_id, display_name) AS (SELECT id, name FROM people) SELECT c. FROM customers c";
        int point = cte.indexOf("c.") + 2;
        equal(List.of("customers"), SqlColumnCompletion.cteNames(cte, point));
        equal(List.of("customer_id", "display_name"), provider.suggestions(cte, point, "c", "db1", List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList());
        String derived = "SELECT d. FROM (SELECT p.id, UPPER(p.name) AS display_name FROM people p) d";
        equal(List.of("id", "display_name"), provider.suggestions(derived, 9, "d", "db1", List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList());
        equal(List.of(), provider.suggestions(derived, 9, "p", "db1", List.of()));
        String nested = "SELECT p.id FROM people p WHERE EXISTS (SELECT i. FROM db2.items i)";
        equal(List.of("item_id"), provider.suggestions(nested, nested.indexOf("i.") + 2, "i", "db1", List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList());
        String union = "SELECT p. FROM people p UNION ALL SELECT i.* FROM db2.items i";
        equal(List.of(), provider.suggestions(union, union.indexOf("p.") + 2, "i", "db1", List.of()));
        equal(false,SqlColumnCompletion.inCode("SELECT 'FROM people"));equal(false,SqlColumnCompletion.inCode("SELECT /* unfinished"));
        var issues = SqlSemanticInspection.inspect("WITH first AS (SELECT 1), FIRST AS (SELECT 2) "
                + "SELECT p.id FROM people p JOIN people P ON p.id = 2;", DatabaseType.POSTGRESQL, 4);
        equal(List.of(new SqlSemanticInspection.Issue(4, "CTE", "FIRST"),
                new SqlSemanticInspection.Issue(4, "ALIAS", "P")), issues);
        equal(List.of(), SqlSemanticInspection.inspect("SELECT p.id FROM people p WHERE EXISTS "
                + "(SELECT p.id FROM people p) UNION ALL SELECT p.id FROM people p;", DatabaseType.POSTGRESQL, 1));
        equal(List.of(), SqlSemanticInspection.inspect("SELECT a.id FROM people a JOIN people \"A\" ON a.id = 1;",
                DatabaseType.POSTGRESQL, 1));
        verifyInspection(session);
        verifyScopes(provider);
        verifyFunctionArguments();
        verifySetOrdering(provider);
        verifyInspectionCoverage(session);
        verifyWriteInspection();
        System.out.println("SqlColumnCompletionTest: OK (scopes, arguments, aliases, catalog cache, partial inspection and bounded CTE lineage)");
    }

    private static void verifyWriteInspection() throws Exception {
        String rows = "-- precarga 🧪\r\nINSERT INTO inventory.item (id, label) VALUES (1, 'uno, dos'), (2);";
        for (var engine : List.of(DatabaseType.POSTGRESQL, DatabaseType.MYSQL, DatabaseType.MARIADB,
                DatabaseType.SQLSERVER, DatabaseType.ORACLE, DatabaseType.H2, DatabaseType.SQLITE)) {
            var report = SqlSemanticInspection.report(rows, engine, 5, null, "");
            equal(List.of(new SqlSemanticInspection.Issue(6, "WRITE_WIDTH", "2 / 1")),
                    report.findings().stream().map(SqlSemanticInspection.Finding::issue).toList());
            equal(rows.lastIndexOf("(2)"), report.findings().get(0).start());
            var width = SqlSemanticInspection.inspect("INSERT INTO inventory.item (id,label) SELECT id FROM source_item", engine, 1);
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_WIDTH", "2 / 1")), width);
            equal(List.of(), SqlSemanticInspection.inspect("INSERT INTO inventory.item (id,label) SELECT t.* FROM temp_items t",
                    engine, 1));
            equal(engine == DatabaseType.SQLITE ? List.of() : List.of(new SqlSemanticInspection.Issue(1, "WRITE_DUPLICATE", "id")),
                    SqlSemanticInspection.inspect("INSERT INTO inventory.item (id,id) VALUES (1,2)", engine, 1));
        }
        var type = DatabaseType.POSTGRESQL;
        equal(List.of(), SqlSemanticInspection.inspect("INSERT INTO inventory.item (tags,id) VALUES (ARRAY[1,2], 3)", type, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_DUPLICATE", "id")),
                SqlSemanticInspection.inspect("UPDATE inventory.item AS target SET id=1, id=2", type, 1));
        equal(List.of(), SqlSemanticInspection.inspect("UPDATE inventory.item SET id=1, id=2", DatabaseType.MYSQL, 1));
        equal(List.of(), SqlSemanticInspection.inspect("UPDATE i SET id=1 FROM inventory.item i", DatabaseType.SQLSERVER, 1));
        var server = DatabaseType.SQLSERVER;
        String joined = "WITH j AS (SELECT a.amount AS [valor original], b.amount AS [valor destino] "
                + "FROM source_a a JOIN source_b b ON a.id=b.id)";
        String mixed = "-- 🧪\r\n" + joined + "\r\nUPDATE j SET [valor original]+=1,\r\n [valor destino]=2;";
        var findings = SqlSemanticInspection.findings(mixed, server, 7, null, "");
        equal(1, findings.size());
        var wrongDestination = findings.get(0);
        equal(new SqlSemanticInspection.Issue(10, "WRITE_RELATION", "valor destino"), wrongDestination.issue());
        equal(mixed.lastIndexOf("[valor destino]"), wrongDestination.start());
        equal("[valor destino]", mixed.substring(wrongDestination.start(), wrongDestination.end()));
        String unresolved = "WITH j AS (SELECT amount AS left_value, b.amount AS right_value "
                + "FROM source_a a JOIN source_b b ON a.id=b.id) UPDATE j SET left_value=1, right_value=2;";
        equal(List.of(), SqlSemanticInspection.inspect(unresolved, server, 1));
        String derived = "WITH j AS (SELECT amount AS left_value, b.amount AS right_value "
                + "FROM (SELECT id, amount FROM source_a) a JOIN source_b b ON a.id=b.id) "
                + "UPDATE j SET left_value=1, right_value=2;";
        var partial = SqlSemanticInspection.report(derived, server, 1, null, "");
        equal(List.of(), partial.findings());
        equal(true, partial.gaps().contains(SqlSemanticInspection.CoverageGap.CATALOG));
        String deeplyNested = "SELECT amount FROM source_a";
        for (int depth = 0; depth < 256; depth++) deeplyNested = "SELECT amount FROM (" + deeplyNested + ") AS n";
        String deepWrite = "WITH j AS (" + deeplyNested + ") UPDATE j SET amount=1;";
        var limited = SqlSemanticInspection.report(deepWrite, server, 1, null, "");
        equal(List.of(), limited.findings());
        equal(true, limited.gaps().contains(SqlSemanticInspection.CoverageGap.STATEMENT));
    }

    private static void verifyInspectionCoverage(JdbcSession session) throws Exception {
        var mysql = DatabaseType.MYSQL;
        var clean = SqlSemanticInspection.report("SELECT p.id FROM people p;", mysql, 1, session, "db1");
        equal(List.of(), clean.findings());
        equal(List.of(), clean.gaps());

        JdbcSession denied = MetadataFixture.session("denied", mysql, (proxy, method, arguments) -> switch (method.getName()) {
            case "storesUpperCaseIdentifiers", "storesLowerCaseIdentifiers" -> false;
            case "getColumns" -> throw new java.sql.SQLException("fixture denied", "42501");
            default -> throw new AssertionError(method.getName());
        });
        String source = "SELECT p.id FROM people p;";
        var catalog = SqlSemanticInspection.CoverageGap.CATALOG;
        equal(List.of(catalog), SqlSemanticInspection.report(source, mysql, 1, denied, "db1").gaps());
        equal(List.of(catalog), SqlSemanticInspection.report(source, mysql, 1, null, "").gaps());

        String mixed = "WITH seed AS (SELECT 1) UPDATE people SET id = 1;\n"
                + "SELECT 1 /*" + "x".repeat(128_000) + "*/;\n"
                + "SELECT '🧪', d.absent FROM (SELECT 1 AS id) d;";
        var partial = SqlSemanticInspection.report(mixed, mysql, 1, session, "db1");
        equal(List.of(SqlSemanticInspection.CoverageGap.LIMIT, SqlSemanticInspection.CoverageGap.STATEMENT), partial.gaps());
        equal(List.of(new SqlSemanticInspection.Issue(3, "PROJECTION", "d.absent")),
                partial.findings().stream().map(SqlSemanticInspection.Finding::issue).toList());
        var finding = partial.findings().get(0);
        equal("absent", mixed.substring(finding.start(), finding.end()));
        equal(partial.findings(), SqlSemanticInspection.findings(mixed, mysql, 1, session, "db1"));

        String manyReferences = "SELECT " + "d.id, ".repeat(2_048) + "d.absent FROM (SELECT 1 AS id) d;";
        equal(List.of(SqlSemanticInspection.CoverageGap.LIMIT),
                SqlSemanticInspection.report(manyReferences, mysql, 1, null, "").gaps());
    }

    private static void verifySetOrdering(SqlColumnCompletion provider) throws Exception {
        String choices = "WITH c AS (SELECT 1 AS x) SELECT x AS first_name FROM c UNION ALL SELECT 2 AS second_name "
                + "UNION ALL SELECT 3 AS third_name ORDER BY ";
        for (var dialect : List.of(DatabaseType.POSTGRESQL, DatabaseType.SQLSERVER, DatabaseType.MYSQL, DatabaseType.MARIADB)) {
            var issues = SqlSemanticInspection.findings(choices + "third_name, first_name;", dialect, 1, null, "");
            equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "third_name")),
                    issues.stream().map(SqlSemanticInspection.Finding::issue).toList());
            equal(List.of(), SqlSemanticInspection.inspect(choices + "first_name DESC, 1;", dialect, 1));
        }
        equal(List.of(), SqlSemanticInspection.inspect(choices + "third_name;", DatabaseType.SQLITE, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT * FROM d UNION ALL SELECT 3 AS z ORDER BY unknown_name;", DatabaseType.POSTGRESQL, 1));
        equal(List.of("first_name"), provider.suggestions(choices, choices.length(), "", "db1", List.of()).stream()
                .map(SqlColumnCompletion.Suggestion::insertion).toList());
        equal(List.of(), provider.suggestions(choices, choices.length(), "people", "db1", List.of("people")));
        String quoted = "SELECT 1 AS `sort value` UNION ALL SELECT 2 AS ignored ORDER BY ";
        equal("`sort value`", provider.suggestions(quoted, quoted.length(), "", "db1", List.of()).get(0).insertion());
    }

    private static void verifyFunctionArguments() throws Exception {
        var calls = Map.of(DatabaseType.POSTGRESQL, "CHAR_LENGTH(unlisted)", DatabaseType.SQLSERVER, "LEN(unlisted)",
                DatabaseType.ORACLE, "NVL(unlisted, 0)", DatabaseType.MYSQL, "IFNULL(unlisted, 0)",
                DatabaseType.MARIADB, "IFNULL(unlisted, 0)", DatabaseType.SQLITE, "IFNULL(unlisted, 0)",
                DatabaseType.H2, "LENGTH(unlisted)");
        for (var entry : calls.entrySet()) {
            var dialect = entry.getKey();
            String sql = "WITH d AS (SELECT 1 AS id)\nSELECT COALESCE(ABS(missing), 0), COUNT(DISTINCT id), "
                    + entry.getValue() + " FROM d;";
            var findings = SqlSemanticInspection.findings(sql, dialect, 3, null, "");
            equal(List.of(new SqlSemanticInspection.Issue(4, "UNRESOLVED", "missing"),
                    new SqlSemanticInspection.Issue(4, "UNRESOLVED", "unlisted")),
                    findings.stream().map(SqlSemanticInspection.Finding::issue).toList());
            equal(List.of("missing", "unlisted"), findings.stream().map(f -> sql.substring(f.start(), f.end())).toList());
        }
        equal(List.of(new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "id")), SqlSemanticInspection.inspect(
                "WITH a AS (SELECT 1 id), b AS (SELECT 2 id) SELECT SUM(id) FROM a CROSS JOIN b;",
                DatabaseType.POSTGRESQL, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH a AS (SELECT 1 id), b AS (SELECT 2 id) SELECT COUNT(DISTINCT id) FROM a JOIN b USING(id);",
                DatabaseType.POSTGRESQL, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH d AS (SELECT 1 AS id) SELECT COALESCE(id::int, 0), CAST(id AS INTEGER), "
                        + "EXTRACT(YEAR FROM CURRENT_DATE), vendor(named => id), COALESCE(:arg, 0) FROM d",
                DatabaseType.POSTGRESQL, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT COALESCE(hidden, 0) FROM v JOIN (SELECT 1 AS id) AS d ON v.id = d.id;",
                DatabaseType.POSTGRESQL, 1));
    }

    private static void verifyScopes(SqlColumnCompletion provider) throws Exception {
        var pg = DatabaseType.POSTGRESQL;
        String join = "WITH l AS (SELECT 1 AS id), r AS (SELECT 2 AS id) ";
        String ambiguous = join + "SELECT id, missing FROM l JOIN r ON l.id=r.id WHERE unknown_value=1;";
        var problems = SqlSemanticInspection.findings(ambiguous, pg, 4, null, "");
        equal(List.of(new SqlSemanticInspection.Issue(4, "AMBIGUOUS", "id"),
                new SqlSemanticInspection.Issue(4, "UNRESOLVED", "missing"),
                new SqlSemanticInspection.Issue(4, "UNRESOLVED", "unknown_value")),
                problems.stream().map(SqlSemanticInspection.Finding::issue).toList());
        equal(List.of("id", "missing", "unknown_value"),
                problems.stream().map(result -> ambiguous.substring(result.start(), result.end())).toList());
        equal(List.of(), SqlSemanticInspection.inspect(join + "SELECT id FROM l JOIN r USING (id);", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(join + "SELECT id FROM l NATURAL JOIN r;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "id")), SqlSemanticInspection.inspect(
                join + "SELECT id FROM l NATURAL JOIN r JOIN (SELECT 3 AS id) z ON z.id=l.id;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "one.typo")), SqlSemanticInspection.inspect(
                "WITH one(known) AS (SELECT 1) SELECT one.typo FROM one;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT d.num, d.id FROM (SELECT 1, id FROM things) d(num);", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(join + "SELECT id FROM l UNION ALL SELECT id FROM r ORDER BY id;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "SET_WIDTH", "UNION · 1 / 2")), SqlSemanticInspection.inspect(
                "SELECT 1 UNION ALL SELECT 2, 3;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect("SELECT * FROM items UNION SELECT 2, 3;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "id")), SqlSemanticInspection.inspect(
                join + "SELECT id FROM l id JOIN r ON id.id=r.id;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT l.id AS sort_key FROM (SELECT 1 id) l ORDER BY sort_key;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT l.id FROM (SELECT DISTINCT ON (id) id FROM things) l;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "d.id")), SqlSemanticInspection.inspect(
                "SELECT d.id FROM (SELECT 1 AS id, 2 AS id) d;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT (SELECT id FROM (SELECT 2 AS local_id) y) FROM (SELECT 1 AS id) x;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "x.missing")), SqlSemanticInspection.inspect(
                "SELECT (SELECT x.missing FROM (SELECT 2 AS local_id) y) FROM (SELECT 1 AS id) x;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT (SELECT x.local_id FROM (SELECT 2 local_id) x) FROM (SELECT 1 id) x;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "x.missing")), SqlSemanticInspection.inspect(
                "SELECT d.id FROM (SELECT 1 AS id) x CROSS JOIN LATERAL (SELECT x.missing AS id) d;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT x.id FROM (SELECT 1 AS id) x CROSS JOIN (SELECT x.missing AS id) d;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH a AS (SELECT t.*, 1 AS n FROM t) SELECT undocumented FROM a WHERE n = :parameter;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT id FROM (SELECT 1 AS id) d WHERE id = $1 OR id = :value ORDER BY id;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "d.missing")), SqlSemanticInspection.inspect(
                "SELECT d.missing FROM (SELECT TOP (1) id FROM things) d;", DatabaseType.SQLSERVER, 1));

        String correlated = "SELECT p.id FROM people p WHERE EXISTS (SELECT p. FROM db2.items i)";
        equal(List.of("id", "full name"),
                provider.columns(correlated, "p", "db1", List.of())); // Without a caret only the outer block is returned.
        equal(List.of("id", "full name"), provider.suggestions(correlated, correlated.lastIndexOf("p.") + 2, "p", "db1", List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList());
        equal(List.of(), provider.suggestions("SELECT people. FROM people p", 14, "people", "db1", List.of("people")));
        String order = "SELECT id AS sort_key FROM people ORDER BY ";
        equal("sort_key", provider.suggestions(order, order.length(), "", "db1", List.of()).get(0).insertion());
    }

    private static void verifyInspection(JdbcSession session) throws Exception {
        var pg = DatabaseType.POSTGRESQL;
        String script = "\uFEFF-- Cabecera\r\n   SELECT 1; WITH \"c\"(\"Shown\") AS (SELECT id, description FROM people) "
                + "SELECT c.\"Missing\", c.\"Shown\", c.description FROM c;";
        var findings = SqlSemanticInspection.findings(script, pg, 7, null, "");
        equal(1, findings.size());
        var finding = findings.get(0);
        equal(new SqlSemanticInspection.Issue(8, "PROJECTION", "c.Missing"), finding.issue());
        equal(script.indexOf("\"Missing\""), finding.start());
        equal("\"Missing\"", script.substring(finding.start(), finding.end()));

        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "d.a")),
                SqlSemanticInspection.inspect("SELECT d.a, d.x, d.b FROM (SELECT 1 AS a, 2 AS b) AS d(x);", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH c AS (SELECT people.*, 1 AS rank FROM people) SELECT c.missing FROM c;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH c AS (SELECT TRUE, 1 AS n) SELECT c.missing FROM c;", pg, 1));
        equal(List.of(), SqlSemanticInspection.inspect(
                "WITH c AS (SELECT 1 AS n) SELECT $literal$c.missing; FROM ignored$literal$, c.n FROM c;", pg, 1));
        equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "people.missing")),
                SqlSemanticInspection.inspect("SELECT people.id, people.missing FROM people;",
                        DatabaseType.MYSQL, 1, session, "db1"));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT id FROM people p WHERE EXISTS (SELECT p.id FROM messages p);", pg, 1));
        String batches = "SELECT 1;\r\nGO\r\nSELECT d.missing FROM (SELECT 1 AS id) d;\r\n";
        var batchFinding = SqlSemanticInspection.findings(batches, DatabaseType.SQLSERVER, 1, null, "").get(0);
        equal(3, batchFinding.issue().line());
        equal(batches.indexOf("missing"), batchFinding.start());
    }
}
