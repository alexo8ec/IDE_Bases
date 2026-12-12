package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

/** Exercises approved migrations with a database writer on a disposable SQL Server instance. */
public final class NativeSqlServerMigrationTest {
    private static final DatabaseType ENGINE = DatabaseType.SQLSERVER;
    private static final String TARGET = "adisdb_diagram";
    private static final String SANDBOX = "adisdb_approval";
    private static final String UP = "CREATE TABLE stage_probe (id INT PRIMARY KEY); INSERT INTO stage_probe VALUES (12);";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String token = args[1];
        Path fixture = Path.of(args[3]).toRealPath();
        if (port <= 1024 || port == 1433 || !token.matches("[0-9a-f]{32}")
                || !fixture.getFileName().toString().matches("AdisDBDiagram[0-9a-f]{12}"))
            throw new AssertionError("Missing disposable SQL Server fixture");
        Path driver = Path.of(args[2]).toRealPath();
        try (var owner = open(port, driver, "master")) {
            var connection = owner.connection();
            equal(token, scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"));
            equal("4", scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')"));
            System.out.println("SQL Server LocalDB " + scalar(connection, "SELECT SERVERPROPERTY('ProductVersion')")
                    + " / JDBC " + connection.getMetaData().getDriverVersion());
            owner.connection().setCatalog(SANDBOX);
            sql(connection, "CREATE TABLE dbo.environment_marker (allowed INT NOT NULL)",
                    "INSERT INTO dbo.environment_marker VALUES (1)");
            connection.setCatalog(TARGET);
            sql(connection, "CREATE USER adisdb_writer WITHOUT LOGIN WITH DEFAULT_SCHEMA=sales",
                    "GRANT CREATE TABLE TO adisdb_writer",
                    "GRANT ALTER, SELECT, INSERT, DELETE ON SCHEMA::sales TO adisdb_writer",
                    "CREATE TABLE archive.adisdb_schema_history (unrelated INT NOT NULL)",
                    "INSERT INTO archive.adisdb_schema_history VALUES (42)",
                    "GRANT SELECT ON archive.adisdb_schema_history TO adisdb_writer",
                    "CREATE TABLE sales.environment_marker (allowed INT NOT NULL)",
                    "INSERT INTO sales.environment_marker VALUES (1)",
                    "EXECUTE AS USER = 'adisdb_writer'");
            try {
                equal("adisdb_writer", scalar(connection, "SELECT USER_NAME()"));
                equal("0", scalar(connection, "SELECT HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'CONTROL')"));
                verify(connection, port, driver, fixture);
                equal("42", scalar(connection, "SELECT unrelated FROM archive.adisdb_schema_history"));
            } finally {
                sql(connection, "REVERT");
            }
        }
        System.out.println("SQL Server migration: OK (timestamp, schema isolation, restricted writer, approved replay, assertion rollback and blocked retry)");
    }

    private static void verify(Connection connection, int port, Path driver, Path fixture) throws Exception {
        Path migrations = Files.createDirectory(fixture.resolve("migrations"));
        Path artifact = Files.createDirectory(migrations.resolve("V1__reviewed"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"SQLSERVER\",\"requiresApproval\":true}");
        Files.writeString(artifact.resolve("up.sql"), UP);
        Files.writeString(artifact.resolve("verify.sql"),
                "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed=1);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        var evidence = MigrationSandboxService.run(ENGINE, () -> {
            var sandbox = open(port, driver, SANDBOX);
            return new MigrationSandboxService.SandboxTarget(ENGINE, "TESTING", SANDBOX, true, sandbox.connection(),
                    new MigrationSandboxService.IsolationEvidence("Instancia LocalDB desechable", fixture.getFileName().toString(),
                            SANDBOX, true, true), sandbox);
        }, artifact, () -> false);
        if (!evidence.success()) throw new AssertionError("Sandbox approval failed: " + evidence.errors());
        MigrationApprovalService.write(artifact, evidence);

        equal(1, promoteReviewed(connection, migrations).applied());
        equal(0, promoteReviewed(connection, migrations).applied());
        var installed = MigrationService.history(connection, ENGINE).get(0);
        equal(true, installed.success());
        if (installed.installedOn() == null) throw new AssertionError("Missing installation date");
        equal("datetime2", scalar(connection, "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_SCHEMA='sales' AND TABLE_NAME='adisdb_schema_history' AND COLUMN_NAME='installed_on'"));
        equal("1", scalar(connection, "SELECT COUNT(*) FROM sales.stage_probe WHERE id=12"));

        MigrationService.rollback(connection, ENGINE, migrations, "1", () -> false);
        sql(connection, "DELETE FROM sales.environment_marker");
        rejectPromotion(connection, migrations, "22000");
        equal("0", scalar(connection, "SELECT COUNT(*) FROM sys.tables WHERE name='stage_probe' AND schema_id=SCHEMA_ID('sales')"));
        var failure = MigrationService.history(connection, ENGINE);
        equal(1, failure.size());
        equal(false, failure.get(0).success());
        rejectPromotion(connection, migrations, null);
        equal(failure, MigrationService.history(connection, ENGINE));
    }

    private static JdbcSession open(int port, Path driver, String catalog) throws Exception {
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + catalog + ";encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile(catalog, catalog, ENGINE, "127.0.0.1", port, catalog, "", url,
                ENGINE.driverClass(), driver.toString(), AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        return JdbcSession.open(profile, new char[0]);
    }

    private static void rejectPromotion(Connection connection, Path migrations, String state) throws Exception {
        try {
            promoteReviewed(connection, migrations);
            throw new AssertionError("Failed promotion was accepted");
        } catch (SQLException failure) {
            equal(state, failure.getSQLState());
        }
    }

    private static MigrationService.Result promoteReviewed(Connection connection, Path migrations) throws Exception {
        MigrationService.TargetReview review;
        try {
            review = MigrationService.reviewTarget(connection, ENGINE, migrations, "staging");
        } catch (MigrationService.TargetReviewException failure) {
            var warnings = new java.util.ArrayList<String>();
            MigrationSandboxService.fingerprint(connection, ENGINE, null, warnings, "SQL Server fixture");
            throw new AssertionError(warnings.toString(), failure);
        }
        return MigrationService.promote(connection, ENGINE, migrations, () -> false, "staging", review.fingerprint());
    }

    private static void sql(Connection connection, String... commands) throws SQLException {
        try (var statement = connection.createStatement()) {
            for (String command : commands) statement.execute(command);
        }
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        return StoredObjectService.scalar(connection, sql);
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
