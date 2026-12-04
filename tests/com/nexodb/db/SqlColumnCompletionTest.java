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
        System.out.println("SqlColumnCompletionTest: OK (automatic aliases, multi-table labels, schemas, escaping, cache and database isolation)");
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
