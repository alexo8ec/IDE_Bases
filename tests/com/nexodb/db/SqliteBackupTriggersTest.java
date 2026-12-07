package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Statement;
import java.util.List;

public final class SqliteBackupTriggersTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-sqlite-trigger-");
        Path sourcePath = Files.createFile(root.resolve("source.sqlite"));
        Path targetPath = Files.createFile(root.resolve("target.sqlite"));
        Path archive = root.resolve("backup.sql");
        Path driver = Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar")).toAbsolutePath();
        try (var source = open(sourcePath, driver); var target = open(targetPath, driver)) {
            try (var sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE ITEMS(ID INTEGER PRIMARY KEY, VAL TEXT)");
                sql.execute("CREATE TABLE AUDIT_LOG(ITEM_ID INTEGER, MESSAGE TEXT)");
                sql.execute("""
                        CREATE TRIGGER ITEMS_INSERT AFTER INSERT ON ITEMS
                        BEGIN
                            INSERT INTO AUDIT_LOG SELECT NEW.ID, CASE WHEN NEW.VAL='uno' THEN 'uno;END' ELSE 'otro' END;
                            INSERT INTO AUDIT_LOG VALUES(NEW.ID, 'termina\\');
                            -- This comment contains ; END;
                        END
                        """);
                sql.execute("CREATE VIEW ITEM_VIEW AS SELECT ID,VAL FROM ITEMS");
                sql.execute("""
                        CREATE TRIGGER VIEW_INSERT INSTEAD OF INSERT ON ITEM_VIEW
                        BEGIN
                            INSERT INTO ITEMS VALUES(NEW.ID, NEW.VAL);
                        END
                        """);
                sql.execute("INSERT INTO ITEMS VALUES(1, 'uno')");
            }
            var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA,
                    false, false, false, true, true);
            var backup = PortableBackupService.write(source.connection(), DatabaseType.SQLITE, "main",
                    PortableBackupService.objects(source.connection(), "main"), options, archive,
                    new SqlTransferControl(), progress -> {});
            if (backup.rows() != 3) throw new AssertionError("Expected one source row and two historical audit rows");
            BackupCatalog.record(archive, "fixture", "fixture", DatabaseType.SQLITE, "main", backup.rows());
            var rehearsal = BackupRehearsal.run(archive, new SqlTransferControl());
            if (!rehearsal.passed() || rehearsal.tables() != 2 || rehearsal.views() != 1) {
                throw new AssertionError("Unexpected rehearsal result: " + rehearsal);
            }
            var script = SqlImportService.analyze(archive, DatabaseType.SQLITE, new SqlTransferControl());
            PortableBackupService.restore(target.connection(), DatabaseType.SQLITE, script,
                    new SqlTransferControl(), progress -> {});
            try (var sql = target.connection().createStatement()) {
                expectAudit(sql, 1, List.of("uno;END", "termina\\"));
                try (var triggers = sql.executeQuery("SELECT COUNT(*) FROM sqlite_schema WHERE type='trigger'")) {
                    if (!triggers.next() || triggers.getInt(1) != 2) throw new AssertionError("Expected both restored triggers");
                }
                sql.execute("INSERT INTO ITEM_VIEW VALUES(2, 'dos')");
                expectAudit(sql, 2, List.of("otro", "termina\\"));
            }
            System.out.println("SqliteBackupTriggersTest: OK (table and view triggers, CASE and semicolons, no replay on data load)");
        } finally {
            try (var files = Files.list(root)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(root);
        }
    }

    private static JdbcSession open(Path file, Path driver) throws Exception {
        var profile = new ConnectionProfile(file.getFileName().toString(), "Backup test", DatabaseType.SQLITE,
                "", 0, file.toString(), "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), false);
        return JdbcSession.open(profile, new char[0]);
    }

    private static void expectAudit(Statement sql, int id, List<String> expected) throws Exception {
        try (var rows = sql.executeQuery("SELECT MESSAGE FROM AUDIT_LOG WHERE ITEM_ID=" + id + " ORDER BY ROWID")) {
            for (String value : expected) {
                if (!rows.next() || !value.equals(rows.getString(1))) throw new AssertionError("Restored trigger output changed");
            }
            if (rows.next()) throw new AssertionError("Trigger executed while historical rows were being restored");
        }
    }
}
