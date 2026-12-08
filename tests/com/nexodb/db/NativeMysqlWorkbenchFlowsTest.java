package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

public final class NativeMysqlWorkbenchFlowsTest {
    private static final String SOURCE = "adisdb_sync";
    private static final String TARGET = "adisdb_sync_restore";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path folder = Path.of(args[1]);
        require(port > 1024 && port != 3306 && port != 3307
                && folder.getFileName().toString().startsWith("adisdb-maria-editor-"), "An isolated fixture is required");
        boolean mysql = args[3].equals("mysql");
        var engine = mysql ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        var profile = new ConnectionProfile("native-workbench", "Disposable MySQL", engine, "127.0.0.1",
                port, "", mysql ? "adisdb_fixture" : "root",
                (mysql ? "jdbc:mysql" : "jdbc:mariadb") + "://127.0.0.1:" + port + (mysql ? "/?sslMode=REQUIRED" : "/"),
                engine.driverClass(), args[2], false);
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        try (var db = JdbcSession.open(profile, System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray());
             var sql = db.connection().createStatement()) {
            try (var row = sql.executeQuery("SELECT @@datadir")) {
                require(row.next() && Files.isSameFile(folder.resolve("data"), Path.of(row.getString(1))),
                        "Refusing a database outside the test fixture");
            }
            sql.execute("CREATE DATABASE " + SOURCE);
            sql.execute("CREATE DATABASE " + TARGET);
            db.connection().setCatalog(SOURCE);
            sql.execute("CREATE TABLE workbench_sample (id INT PRIMARY KEY, description VARCHAR(48) NOT NULL,"
                    + " updated_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)");
            sql.execute("INSERT INTO workbench_sample (id, description) VALUES (1,'private-qa-value')");
            verifyStructure(db, sql);
            verifyPerformance(db);
            verifyCrossEnginePreview(db, sql);
            System.out.println(engine.displayName() + " " + db.connection().getMetaData().getDatabaseProductVersion()
                    + ": reviewed design, object preview, table copy and scoped native statement report OK");
        }
    }

    private static void verifyCrossEnginePreview(JdbcSession target, Statement sql) throws Exception {
        String driver = System.getProperty("adisdb.test.h2.driver", "");
        require(!driver.isBlank(), "Missing the H2 driver for the cross-engine test");
        var profile = new ConnectionProfile("h2-workbench", "Disposable H2", DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:mem:workbench_source", DatabaseType.H2.driverClass(), driver, false);
        try (var source = JdbcSession.open(profile, new char[0]); var ddl = source.connection().createStatement()) {
            ddl.execute("CREATE TABLE PRICE_SAMPLE (ID INT PRIMARY KEY, AMOUNT DECIMAL(18,4) DEFAULT 1.2500, LABEL VARCHAR(40))");
            ddl.execute("INSERT INTO PRICE_SAMPLE(ID,LABEL) VALUES (1,'área')");
            var item = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "PRICE_SAMPLE", "");
            var request = new TableCopyService.Request(TARGET, "price_sample", true, true, false, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            var reviewed = TableCopyService.review(source, item, target, request, false);
            var preview = reviewed.previewStructure();
            require(preview.sql().contains("DECIMAL(18,4)") && preview.sql().contains("DEFAULT 1.2500"),
                    "The converted preview changed decimal precision or the default");
            require(!TableCopyService.tableExists(target, TARGET, "price_sample"),
                    "Generating a preview created the destination table");
            require(reviewed.execute(reviewed.target()).inserted() == 1, "The approved conversion did not copy the source row");
            try (var rows = sql.executeQuery("SELECT AMOUNT,LABEL FROM " + TARGET + ".price_sample")) {
                require(rows.next() && rows.getBigDecimal(1).equals(new java.math.BigDecimal("1.2500"))
                        && "área".equals(rows.getString(2)), "The converted table changed the value");
            }
        }
    }

    private static void verifyStructure(JdbcSession db, Statement sql) throws Exception {
        var base = MysqlTableDesign.read(db, SOURCE, "workbench_sample");
        var columns = List.of(base.columns().get(1), base.columns().get(0), base.columns().get(2));
        var plan = MysqlTableDesign.plan(base, columns.stream().map(col -> new MysqlTableDesign.ColumnChange(col.name(), col)).toList(),
                base.indexes().stream().map(index -> new MysqlTableDesign.IndexChange(index.name(), index)).toList(),
                List.of(), base.options());
        require(plan.contains("CHANGE COLUMN") && plan.contains("FIRST"), "Missing structural edit preview");
        MysqlTableDesign.apply(db, base, plan);
        require(MysqlTableDesign.read(db, SOURCE, "workbench_sample").columns().get(0).name().equals("description"),
                "The column order changed only in the preview");
        var item = new SchemaItem(SchemaItem.Kind.TABLE, SOURCE, "", "workbench_sample", "");
        var request = new TableCopyService.Request(TARGET, "conversion", true, true, false, false,
                TransferCompatibilityPolicy.Mode.STRICT);
        var stale = TableCopyService.review(db, item, db, request, false);
        require(stale.previewStructure().sql().toUpperCase(java.util.Locale.ROOT).contains("ON UPDATE CURRENT_TIMESTAMP"),
                "The converted SQL dropped the temporal rule");
        sql.execute("ALTER TABLE workbench_sample ADD COLUMN extra INT");
        try {
            stale.execute(stale.target());
            throw new AssertionError("A stale object preview was accepted");
        } catch (SQLException expected) {
            require(expected.getMessage().contains("estructura"), expected.toString());
        }
        require(!TableCopyService.tableExists(db, TARGET, "conversion"), "A stale preview created a destination");
        var reviewed = TableCopyService.review(db, item, db, request, false);
        require(reviewed.previewStructure().sql().contains("extra"), "Updated object preview did not show the extra field");
        require(reviewed.execute(reviewed.target()).inserted() == 1, "The reviewed table was not copied");
    }

    private static void verifyPerformance(JdbcSession db) throws Exception {
        db.connection().setCatalog(TARGET);
        try (var sql = db.connection().createStatement();
             var rows = sql.executeQuery("SELECT id AS isolated_report_marker FROM conversion")) {
            require(rows.next(), "Missing target data");
        }
        var report = MysqlStatementPerformance.inspect(db, SOURCE);
        require(report.database().equals(SOURCE) && report.statements().stream().noneMatch(digest ->
                digest.query().contains("private-qa-") || digest.query().contains("isolated_report_marker")),
                "The report included literals or another schema");
        require(report.statements().stream().anyMatch(digest -> digest.query().startsWith("SELECT ")
                        && digest.query().contains("workbench_sample") && digest.executions() >= 1
                        && digest.noIndex() >= 1 && digest.rowsExamined() >= 1 && digest.totalMillis() > 0),
                "The report did not include the scan used to copy the synthetic table");
        require(report.statements().stream().anyMatch(digest -> digest.query().startsWith("CREATE TABLE ")
                        && digest.query().contains("workbench_sample") && digest.query().contains("?")),
                "The report did not return the normalized digest for the schema DDL");
        var target = MysqlStatementPerformance.inspect(db, TARGET);
        require(target.statements().stream().noneMatch(digest -> digest.query().startsWith("SELECT ")
                        && digest.query().contains("workbench_sample")), "The source table scan leaked into the target report");
        require(MysqlStatementPerformance.inspect(db, SOURCE + "_missing").statements().isEmpty(),
                "A different schema matched the report");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
