package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Executes the packaged CI command on an authenticated, disposable SQL Server Developer fixture. */
public final class NativeSqlServerPromotionTlsTest {
    private static final DatabaseType ENGINE = DatabaseType.SQLSERVER;
    private static final String SANDBOX = "adisdb_tls_sandbox";
    private static final String TARGET = "adisdb_tls_staging";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String marker = args[1];
        Path fixture = Path.of(args[2]).toRealPath();
        Path driver = Path.of(args[3]).toRealPath();
        Path jar = Path.of(args[4]).toRealPath();
        Path runner = Path.of(args[5]).toRealPath();
        String revision = args[6];
        if (port <= 1024 || port > 65535 || port == 1433 || !marker.matches("[0-9a-f]{32}")
                || !fixture.getFileName().toString().startsWith("adisdb-sqlserver-promotion-")) {
            throw new IllegalArgumentException("A disposable SQL Server fixture is required.");
        }
        try (var admin = open(port, driver, "master")) {
            var connection = admin.connection();
            equal(marker, StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"));
            String edition = StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('Edition')");
            if (!edition.startsWith("Developer")) throw new AssertionError(edition);
            System.out.println("SQL Server " + edition + " / "
                    + StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('ProductVersion')")
                    + " / JDBC " + connection.getMetaData().getDriverVersion());

            var artifact = approve(port, fixture, driver, marker);
            var artifacts = artifact.getParent();
            var approval = MigrationApprovalService.read(artifact);
            connection.setCatalog(TARGET);
            requireNoDeployment(connection);
            run(fixture, jar, runner, revision, port, artifacts, "untrusted-ca", "localhost", "wrong.pem", null, "ERROR");
            run(fixture, jar, runner, revision, port, artifacts, "wrong-name", "127.0.0.1", "ca.pem", null, "ERROR");
            requireNoDeployment(connection);

            var reviewed = run(fixture, jar, runner, revision, port, artifacts,
                    "review", "localhost", "ca.pem", null, "REVISADA");
            String review = (String) reviewed.get("targetReview");
            equal(1, number(reviewed, "pending"));
            requireNoDeployment(connection);

            var altered = artifact.resolve("up.sql");
            String approvedSql = Files.readString(altered);
            Files.writeString(altered, approvedSql + "\nINSERT INTO stage_probe VALUES(13);");
            try {
                run(fixture, jar, runner, revision, port, artifacts, "artifact-changed", "localhost", "ca.pem", review, "ARTEFACTO_RECHAZADO");
                requireNoDeployment(connection);
            } finally {
                Files.writeString(altered, approvedSql);
            }

            StoredObjectService.exec(connection, "ALTER TABLE sales.environment_marker ADD extra_value INT NULL");
            var stale = run(fixture, jar, runner, revision, port, artifacts, "target-changed", "localhost", "ca.pem", review, "REVISION_DESTINO");
            verifyApproval(stale, approval);
            requireNoDeployment(connection);
            String current = (String) run(fixture, jar, runner, revision, port, artifacts,
                    "fresh-review", "localhost", "ca.pem", null, "REVISADA").get("targetReview");
            if (review.equals(current)) throw new AssertionError("The target review did not change.");

            var applied = run(fixture, jar, runner, revision, port, artifacts, "applied", "localhost", "ca.pem", current, "CORRECTA");
            verifyApproval(applied, approval);
            equal(1, number(applied, "applied"));
            equal(List.of("1"), applied.get("versions"));
            var replay = run(fixture, jar, runner, revision, port, artifacts, "replay", "localhost", "ca.pem", current, "CORRECTA");
            equal(0, number(replay, "applied"));
            equal("1", StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM sales.stage_probe WHERE id=12"));
            equal("1", StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM sales.adisdb_schema_history WHERE success=1"));
            equal("writer_tls", StoredObjectService.scalar(connection, "SELECT installed_by FROM sales.adisdb_schema_history"));
        }
        System.out.println("SQLSERVER_TLS_STAGING_PASSED");
    }

    private static Path approve(int port, Path fixture, Path driver, String marker) throws Exception {
        Path artifact = Files.createDirectories(fixture.resolve("migrations/V1__tls_promotion"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"SQLSERVER\",\"requiresApproval\":true}");
        Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE stage_probe (id INT PRIMARY KEY); INSERT INTO stage_probe VALUES (12);");
        Files.writeString(artifact.resolve("verify.sql"), "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed=1);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        var evidence = MigrationSandboxService.run(ENGINE, () -> {
            var sandbox = open(port, driver, SANDBOX);
            var proof = new MigrationSandboxService.IsolationEvidence("SQL Server Developer local", marker, SANDBOX, true, true);
            return new MigrationSandboxService.SandboxTarget(ENGINE, "TESTING", SANDBOX, true, sandbox.connection(), proof, sandbox);
        }, artifact, () -> false);
        if (!evidence.success()) throw new AssertionError(evidence.errors());
        MigrationApprovalService.write(artifact, evidence);
        return artifact;
    }

    private static JdbcSession open(int port, Path driver, String database) throws Exception {
        // Administrative verification is restricted to this marked loopback container.
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + database
                + ";encrypt=true;trustServerCertificate=true;loginTimeout=8";
        var profile = new ConnectionProfile(database, database, ENGINE, "127.0.0.1", port, database, "sa", url,
                ENGINE.driverClass(), driver.toString(), false);
        return JdbcSession.open(profile, Objects.requireNonNull(System.getenv("MSSQL_SA_PASSWORD")).toCharArray());
    }

    private static Map<String, Object> run(Path fixture, Path jar, Path runner, String revision, int port,
                                            Path artifacts, String label, String host, String certificateFile,
                                            String review, String outcome) throws Exception {
        Path report = fixture.resolve(label);
        String launcher = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var options = new java.util.ArrayList<>(List.of("python3", runner.toString(), "--jar", jar.toString(),
                "--migrations", artifacts.toString(), "--output", report.toString(), "--revision", revision, "--java", launcher));
        if (review == null) options.add("--review-only");
        var builder = new ProcessBuilder(options).redirectErrorStream(true);
        var env = builder.environment();
        String password = Objects.requireNonNull(System.getenv("ADISDB_PROMOTION_PASSWORD"));
        env.put("ENGINE", ENGINE.name());
        env.put("SELECTED_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_HOST", host);
        env.put("ADISDB_PROMOTION_PORT", Integer.toString(port));
        env.put("ADISDB_PROMOTION_DATABASE", TARGET);
        env.put("ADISDB_PROMOTION_USER", "writer_tls");
        env.put("EXPECTED_TARGET", host + ":" + port + "/" + TARGET);
        env.put("CONFIRMATION", "APLICAR");
        if (review != null) env.put("TARGET_REVIEW", review);
        env.put("PROMOTION_CA_PEM", Files.readString(fixture.resolve(certificateFile)));
        var process = builder.start();
        if (!process.waitFor(40, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("The promotion test exceeded its deadline.");
        }
        String receipt = Files.readString(report.resolve("promotion-result.json"));
        String audit = Files.readString(report.resolve("audit-log.properties"));
        for (String secret : List.of(password, "writer_tls", "localhost:", "127.0.0.1:", "BEGIN CERTIFICATE", "CREATE TABLE stage_probe")) {
            if (receipt.contains(secret) || audit.contains(secret)) throw new AssertionError("A sensitive field entered the receipt.");
        }
        var data = Json.object(receipt);
        equal(outcome, data.get("outcome"));
        equal(revision, data.get("revision"));
        boolean success = outcome.equals("CORRECTA") || outcome.equals("REVISADA");
        equal(success ? 0 : 1, process.exitValue());
        equal(success, data.get("success"));
        System.out.println("CI_SQLSERVER " + label + " "
                + receipt.lines().map(String::strip).collect(java.util.stream.Collectors.joining(" ")));
        return data;
    }

    private static void verifyApproval(Map<String, Object> data, MigrationApprovalService.Approval approval) {
        equal(List.of(Map.of("version", "1", "artifactHash", approval.artifactHash(), "approvalHash", approval.approvalHash())),
                data.get("approvals"));
    }

    private static void requireNoDeployment(Connection connection) throws Exception {
        equal("0", StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM sys.tables "
                + "WHERE schema_id=SCHEMA_ID('sales') AND name IN ('stage_probe','adisdb_schema_history')"));
    }

    private static int number(Map<String, Object> data, String key) {
        return ((Number) data.get(key)).intValue();
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
