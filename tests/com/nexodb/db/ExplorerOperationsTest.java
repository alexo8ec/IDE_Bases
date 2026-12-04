package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;

public final class ExplorerOperationsTest {
    public static void main(String[] args) throws Exception {
        var table = new SchemaItem(SchemaItem.Kind.TABLE, "demo", null, "old`name", "");
        equal("RENAME TABLE `demo`.`old``name` TO `demo`.`new``name`;",
                ExplorerSql.renameTable(DatabaseType.MYSQL, table, "new`name"));
        equal("TRUNCATE TABLE `demo`.`old``name`", TableMaintenance.TRUNCATE.sql(DatabaseType.MARIADB, table));
        var entries = List.of(new SqlBackupService.ObjectInfo(SqlBackupService.Kind.TABLE, "orders", "", "InnoDB"),
                new SqlBackupService.ObjectInfo(SqlBackupService.Kind.VIEW, "orders_view", "", ""));
        equal("TRUNCATE TABLE `demo`.`orders`;", ExplorerSql.databaseOperations("demo", entries, false));
        equal("DROP VIEW `demo`.`orders_view`;\nDROP TABLE `demo`.`orders`;", ExplorerSql.databaseOperations("demo", entries, true));
        String active = "CREATE EVENT `nightly` ON SCHEDULE EVERY 1 DAY ENABLE COMMENT 'DISABLE' DO SELECT 1";
        equal(active.replace(" ENABLE ", " DISABLE "), SqlScriptTools.disableEvent(active));
        String html = DataDictionaryService.html(new DataDictionaryService.Dictionary("<m>&", Instant.EPOCH, List.of(), List.of()));
        if (!html.contains("&lt;m&gt;&amp;") || html.contains("<m>")) throw new AssertionError("HTML escaping");
        verifyXml();
        if (args.length == 2) verifyMysql(Integer.parseInt(args[0]), Path.of(args[1]));
        System.out.println("ExplorerOperationsTest: OK");
    }

    private static void verifyXml() throws Exception {
        Path file = Files.createTempFile("adisdb-explorer-", ".xml");
        try {
            Files.writeString(file, "<rowset><row><field name=\"ID\">1</field><NAME>A &amp; B</NAME></row>"
                    + "<row><NAME>Second</NAME><ID>2</ID></row></rowset>");
            var preview = CsvImportService.previewXml(file);
            equal(List.of("ID", "NAME"), preview.headers());
            equal(List.of(List.of("1", "A & B"), List.of("2", "Second")), preview.rows());
            Path h2 = Path.of("build/h2-test.jar").toAbsolutePath();
            if (Files.isRegularFile(h2)) {
                var profile = new ConnectionProfile("import-xml", "Fixture", DatabaseType.H2, "", 0, "", "sa",
                        "jdbc:h2:mem:explorer_import", "org.h2.Driver", h2.toString(), false);
                try (JdbcSession session = JdbcSession.open(profile, new char[0])) {
                    session.execute("CREATE TABLE PUBLIC.ITEM(ID INTEGER PRIMARY KEY, NAME VARCHAR(30))", 1);
                    var mappings = List.of(new CsvImportService.Mapping(0, new CsvImportService.Column("ID", Types.INTEGER)),
                            new CsvImportService.Mapping(1, new CsvImportService.Column("NAME", Types.VARCHAR)));
                    long count = CsvImportService.importRows(session.connection(), preview,
                            new CsvImportService.Options("PUBLIC.ITEM", mappings, "\\N", false), new SqlTransferControl(), n -> {});
                    equal(2L, count);
                    equal(List.of(List.of("A & B"), List.of("Second")), session.execute("SELECT NAME FROM ITEM ORDER BY ID", 5).rows());
                }
            }
            Files.writeString(file, "<!DOCTYPE rowset [<!ENTITY x SYSTEM 'file:///should-not-open'>]><rowset><row><ID>&x;</ID></row></rowset>");
            try {
                CsvImportService.previewXml(file);
                throw new AssertionError("XML DTD accepted");
            } catch (javax.xml.stream.XMLStreamException expected) { }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void verifyMysql(int port, Path fixture) throws Exception {
        Path jar = Path.of("third-party/mysql-connector-j-26.10.0/mysql-connector-j-26.10.0.jar").toAbsolutePath();
        var profile = new ConnectionProfile("mysql-explorer", "Fixture", DatabaseType.MYSQL, "127.0.0.1", port, "", "root",
                "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=DISABLED", "com.mysql.cj.jdbc.Driver", jar.toString(), false);
        try (JdbcSession session = JdbcSession.open(profile, new char[0])) {
            equal(fixture.toRealPath(), Path.of(StoredObjectService.scalar(session.connection(), "SELECT @@datadir")).toRealPath());
            session.execute("CREATE DATABASE explorer_source CHARACTER SET utf8mb4", 1);
            session.execute("CREATE TABLE explorer_source.orders(id INT PRIMARY KEY, label VARCHAR(30))", 1);
            session.execute("INSERT INTO explorer_source.orders VALUES(1,'existing')", 1);
            session.execute("CREATE VIEW explorer_source.order_view AS SELECT id FROM explorer_source.orders", 1);
            session.execute("CREATE EVENT explorer_source.daily ON SCHEDULE EVERY 1 DAY ENABLE DO SELECT 1", 1);
            var report = DatabaseCopyService.copy(session, "explorer_source", session, "explorer_copy", value -> {});
            equal(3, report.objects());
            equal(1L, report.rows());
            equal("existing", StoredObjectService.scalar(session.connection(), "SELECT label FROM explorer_copy.orders"));
            equal("DISABLED", StoredObjectService.scalar(session.connection(),
                    "SELECT STATUS FROM information_schema.EVENTS WHERE EVENT_SCHEMA='explorer_copy' AND EVENT_NAME='daily'"));
            try {
                DatabaseCopyService.copy(session, "explorer_source", session, "explorer_copy", value -> {});
                throw new AssertionError("Copy reused an existing database");
            } catch (SQLException expected) {
                equal(1007, expected.getErrorCode());
            }
            equal("existing", StoredObjectService.scalar(session.connection(), "SELECT label FROM explorer_source.orders"));
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
