package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

public final class H2BackupRelationshipsTest {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("adisdb-foreign-keys-", ".sql");
        try (var source = open("backup_fk_source"); var target = open("backup_fk_target")) {
            try (var statement = source.connection().createStatement()) {
                statement.execute("CREATE SCHEMA BACKUP_ORIGIN");
                statement.execute("SET SCHEMA BACKUP_ORIGIN");
                statement.execute("CREATE TABLE Z_PARENT(TENANT INT, ID INT, CODE INT, FAVORITE_CHILD INT, PRIMARY KEY(TENANT, ID), "
                        + "CONSTRAINT UN_PARENT_CODE UNIQUE NULLS NOT DISTINCT(CODE))");
                statement.execute("CREATE TABLE A_CHILD(ID INT PRIMARY KEY, PARENT_TENANT INT, PARENT_ID INT, PARENT_CODE INT, "
                        + "CONSTRAINT F_COMPOSITE FOREIGN KEY(PARENT_TENANT, PARENT_ID) REFERENCES Z_PARENT(TENANT, ID) "
                        + "ON DELETE CASCADE ON UPDATE CASCADE, "
                        + "CONSTRAINT F_BY_CODE FOREIGN KEY(PARENT_CODE) REFERENCES Z_PARENT(CODE))");
                statement.execute("ALTER TABLE Z_PARENT ADD CONSTRAINT F_FAVORITE FOREIGN KEY(FAVORITE_CHILD) REFERENCES A_CHILD(ID)");
                statement.execute("INSERT INTO Z_PARENT VALUES(4, 10, 17, NULL)");
                statement.execute("INSERT INTO A_CHILD VALUES(1, 4, 10, 17)");
                statement.execute("UPDATE Z_PARENT SET FAVORITE_CHILD=1 WHERE TENANT=4 AND ID=10");
            }
            try (var statement = target.connection().createStatement()) {
                statement.execute("CREATE SCHEMA RESTORE_TARGET");
                statement.execute("SET SCHEMA RESTORE_TARGET");
            }
            var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA,
                    false, true, true, true, true);
            var backup = PortableBackupService.write(source.connection(), DatabaseType.H2, "BACKUP_ORIGIN",
                    PortableBackupService.objects(source.connection(), "BACKUP_ORIGIN"), options, file,
                    new SqlTransferControl(), progress -> {});
            if (backup.rows() != 2) throw new AssertionError("Expected one parent and one dependent");
            if (Files.readString(file).contains("SET REFERENTIAL_INTEGRITY")) {
                throw new AssertionError("The structural backup changes the global integrity setting");
            }
            var analysis = SqlImportService.analyze(file, DatabaseType.H2, new SqlTransferControl());
            PortableBackupService.restore(target.connection(), DatabaseType.H2, analysis,
                    new SqlTransferControl(), progress -> {});
            try (var statement = target.connection().createStatement()) {
                statement.execute("CREATE SCHEMA OUTSIDE_SCOPE");
                statement.execute("CREATE TABLE OUTSIDE_SCOPE.EXTERNAL_REF(ID INT, PARENT_TENANT INT, PARENT_ID INT,"
                        + " FOREIGN KEY(PARENT_TENANT, PARENT_ID) REFERENCES RESTORE_TARGET.Z_PARENT(TENANT, ID))");
                statement.execute("INSERT INTO OUTSIDE_SCOPE.EXTERNAL_REF VALUES(1, 4, 10)");
                statement.execute("UPDATE Z_PARENT SET FAVORITE_CHILD=NULL WHERE TENANT=4 AND ID=10");
                try {
                    PortableBackupService.restore(target.connection(), DatabaseType.H2, analysis,
                            new SqlTransferControl(), progress -> {});
                    throw new AssertionError("Restore replaced a table with an external dependency");
                } catch (SqlImportService.ImportFailure expected) {
                    if (!(expected.getCause() instanceof SQLException sql) || sql.getErrorCode() != 90107) throw expected;
                }
                requireCount(statement, "SELECT COUNT(*) FROM Z_PARENT WHERE FAVORITE_CHILD IS NULL", 1);
                requireCount(statement, "SELECT COUNT(*) FROM A_CHILD", 1);
                requireCount(statement, "SELECT COUNT(*) FROM OUTSIDE_SCOPE.EXTERNAL_REF", 1);
                statement.execute("DROP TABLE OUTSIDE_SCOPE.EXTERNAL_REF");
            }
            PortableBackupService.restore(target.connection(), DatabaseType.H2, analysis,
                    new SqlTransferControl(), progress -> {});
            var keys = ForeignKeyDefinition.read(target.connection(), DatabaseType.H2, "RESTORE_TARGET", "A_CHILD");
            if (keys.size() != 2) throw new AssertionError("Backup omitted foreign keys");
            var key = keys.stream().filter(item -> "F_COMPOSITE".equals(item.name())).findFirst().orElseThrow();
            if (!"RESTORE_TARGET".equals(key.parentDatabase()) || !"Z_PARENT".equals(key.parentTable())
                    || !key.columns().equals(List.of(new ForeignKeyDefinition.ColumnPair("PARENT_TENANT", "TENANT"),
                    new ForeignKeyDefinition.ColumnPair("PARENT_ID", "ID")))
                    || !"CASCADE".equals(key.onDelete()) || !"CASCADE".equals(key.onUpdate())) {
                throw new AssertionError("Restored foreign-key definition changed");
            }
            try (var statement = target.connection().createStatement()) {
                requireCount(statement, "SELECT COUNT(*) FROM Z_PARENT WHERE FAVORITE_CHILD=1", 1);
                if (ForeignKeyDefinition.read(target.connection(), DatabaseType.H2, "RESTORE_TARGET", "Z_PARENT").size() != 1) {
                    throw new AssertionError("Restore lost the return edge in the cycle");
                }
                try {
                    statement.execute("INSERT INTO A_CHILD VALUES(2, 3, 10, 17)");
                    throw new AssertionError("Restore allowed an orphan");
                } catch (SQLException expected) {
                    if (!"23506".equals(expected.getSQLState())) throw expected;
                }
                statement.execute("INSERT INTO Z_PARENT VALUES(5, 10, NULL, NULL)");
                try {
                    statement.execute("INSERT INTO Z_PARENT VALUES(6, 10, NULL, NULL)");
                    throw new AssertionError("Restore lost the UNIQUE NULLS NOT DISTINCT constraint");
                } catch (SQLException expected) {
                    if (!"23505".equals(expected.getSQLState())) throw expected;
                }
                statement.execute("UPDATE Z_PARENT SET ID=20 WHERE TENANT=4 AND ID=10");
                requireCount(statement, "SELECT COUNT(*) FROM A_CHILD WHERE PARENT_ID=20", 1);
                statement.execute("UPDATE Z_PARENT SET FAVORITE_CHILD=NULL WHERE TENANT=4 AND ID=20");
                statement.execute("UPDATE A_CHILD SET PARENT_CODE=NULL WHERE ID=1");
                statement.execute("DELETE FROM Z_PARENT WHERE TENANT=4 AND ID=20");
                requireCount(statement, "SELECT COUNT(*) FROM A_CHILD", 0);
            }
            System.out.println("H2BackupRelationshipsTest: OK (composite and unique keys, cyclic replacement, external dependency guard and cascades)");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static JdbcSession open(String id) throws Exception {
        Path driver = Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath();
        var profile = new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:mem:" + id, "org.h2.Driver", driver.toString(), false);
        return JdbcSession.open(profile, new char[0]);
    }

    private static void requireCount(Statement statement, String sql, int expected) throws SQLException {
        try (var rows = statement.executeQuery(sql)) {
            if (!rows.next() || rows.getInt(1) != expected) throw new AssertionError("Unexpected restored row count");
        }
    }
}
