package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Exercises service and CLI promotion against the disposable MySQL fixture. */
public final class NativeMysqlPromotionTest {
    private static final DatabaseType ENGINE = DatabaseType.MYSQL;

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        require(port > 1024 && port <= 65535 && port != 3306 && port != 3307
                && fixture.getFileName().toString().startsWith("adisdb-maria-editor-")
                && args[3].equals("mysql"), "Expected the disposable MySQL promotion server");
        Path driver = Path.of(args[2]).toRealPath();
        String secret = System.getenv("ADISDB_NATIVE_PROMOTION_PASSWORD");
        require(secret != null && !secret.isBlank(), "Missing isolated staging credential");
        char[] password = secret.toCharArray();
        try {
            verify(port, fixture, driver, password, "denied");
            verify(port, fixture, driver, password, "partial");
            verify(port, fixture, driver, password, "approved");
            verifyCli(port, fixture, driver, password);
        } finally {
            Arrays.fill(password, '\0');
        }
        System.out.println("MySQL promotion: OK (restricted writer, early denial, persisted partial changes, blocked retry and approved replay)");
    }

    private static void verifyCli(int port, Path fixture, Path driver, char[] password) throws Exception {
        Path folder = Files.createDirectory(fixture.resolve("cli-migrations"));
        Path artifact = Files.createDirectory(folder.resolve("V1__staging"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"MYSQL\",\"requiresApproval\":true}");
        Files.writeString(artifact.resolve("up.sql"),
                "CREATE TABLE stage_probe(id INTEGER PRIMARY KEY);\nINSERT INTO stage_probe VALUES (12);");
        Files.writeString(artifact.resolve("verify.sql"),
                "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        String authority = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        require(authority != null && !authority.isBlank(), "Missing sandbox fixture credential");
        var sandboxPassword = authority.toCharArray();
        try {
            var evidence = MigrationSandboxService.run(ENGINE, () -> {
                var sandbox = open(port, fixture, driver, sandboxPassword, "adisdb_stage_approval", "adisdb_fixture");
                var identity = sandbox.profile().id();
                return new MigrationSandboxService.SandboxTarget(ENGINE, "TESTING", identity, true, sandbox.connection(),
                        new MigrationSandboxService.IsolationEvidence("MySQL local desechable", "promotion-qa", identity,
                                true, true), sandbox);
            }, artifact, () -> false);
            require(evidence.success(), "MySQL approval failed: " + evidence.errors());
            MigrationApprovalService.write(artifact, evidence);
        } finally {
            Arrays.fill(sandboxPassword, '\0');
        }

        String database = "adisdb_stage_cli";
        try (var target = open(port, fixture, driver, password, database, "adisdb_stage_writer")) {
            var connection = target.connection();
            String denied = promoteCli(port, fixture, folder, database, password, false);
            require(denied.contains("conexión y bloqueo de promoción")
                            && "0".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM information_schema.tables "
                            + "WHERE table_schema=DATABASE() AND table_name='stage_probe'")),
                    "The untrusted MySQL certificate did not block the promotion");
            String partial = promoteCli(port, fixture, folder, database, password, true);
            require(partial.contains("SQLSTATE 22000") && partial.contains("pueden seguir aplicadas"),
                    "CLI did not describe the partial application: " + partial);
            require("1".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM stage_probe WHERE id=12"))
                            && MigrationService.history(connection, ENGINE).stream().noneMatch(MigrationService.History::success),
                    "The partial promotion or failed history was not visible");
        }
        var audit = com.nexodb.util.AtomicProperties.read(fixture.resolve("audit-log.properties"));
        require(audit.values().contains("RESULTADO_PARCIAL")
                        && audit.values().contains(AuditLog.fingerprint("127.0.0.1:" + port + "/" + database))
                        && audit.values().stream().noneMatch(value -> value.toString().contains("INSERT INTO")
                                || value.toString().contains("stage_probe") || value.toString().contains(new String(password))),
                "Audit did not record the partial result safely");
        System.out.println("MySQL CLI staging: untrusted TLS rejected, reviewed artifact applied partially, private outcome recorded");
    }

    private static String promoteCli(int port, Path fixture, Path folder, String database, char[] password, boolean trust)
            throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-Dfile.encoding=UTF-8");
        command.add("-Dnexodb.settingsFile=" + fixture.resolve("settings.properties"));
        if (trust) {
            command.add("-Djavax.net.ssl.trustStore=" + fixture.resolve("staging-trust.p12"));
            command.add("-Djavax.net.ssl.trustStoreType=PKCS12");
            command.add("-Djavax.net.ssl.trustStorePassword=fixture-truststore");
        }
        command.addAll(java.util.List.of("-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli",
                "migration", "promote", "MYSQL", folder.toString(), "staging", "127.0.0.1:" + port + "/" + database, "APLICAR"));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        var env = builder.environment();
        env.remove("ADISDB_MARIA_EDITOR_PASSWORD");
        env.remove("ADISDB_NATIVE_PROMOTION_PASSWORD");
        env.put("ADISDB_PROMOTION_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_HOST", "127.0.0.1");
        env.put("ADISDB_PROMOTION_PORT", Integer.toString(port));
        env.put("ADISDB_PROMOTION_DATABASE", database);
        env.put("ADISDB_PROMOTION_USER", "adisdb_stage_writer");
        env.put("ADISDB_PROMOTION_PASSWORD", new String(password));
        var process = builder.start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("MySQL promotion timed out");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        require(process.exitValue() == 1, "Unexpected CLI result: " + output);
        return output;
    }

    private static void verify(int port, Path fixture, Path driver, char[] password, String scenario) throws Exception {
        String database = "adisdb_stage_" + scenario;
        try (var session = open(port, fixture, driver, password, database, "adisdb_stage_writer")) {
            var folder = Files.createDirectory(fixture.resolve(scenario));
            var artifact = Files.createDirectory(folder.resolve("V1__fixture"));
            String create = "CREATE TABLE stage_probe(id INTEGER PRIMARY KEY);\nINSERT INTO stage_probe VALUES (12);";
            Files.writeString(artifact.resolve("up.sql"), scenario.equals("denied") ? "DROP TABLE stage_probe;\n" + create : create);
            Files.writeString(artifact.resolve("verify.sql"),
                    "SELECT id FROM stage_probe WHERE id=" + (scenario.equals("partial") ? "99;" : "12;"));
            verifyResult(session.connection(), scenario, folder);
        }
    }

    private static JdbcSession open(int port, Path fixture, Path driver, char[] password, String database, String user)
            throws Exception {
        var profile = new ConnectionProfile(database, database, ENGINE, "127.0.0.1", port, database,
                user, "jdbc:mysql://127.0.0.1:" + port + "/" + database + "?sslMode=REQUIRED",
                ENGINE.driverClass(), driver.toString(), false);
        var session = JdbcSession.open(profile, password);
        boolean verified = false;
        try {
            var connection = session.connection();
            verified = Files.isSameFile(fixture.resolve("data"), Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir")))
                    && database.equals(connection.getCatalog());
            require(verified, "MySQL staging identity differs from the fixture");
            return session;
        } finally {
            if (!verified) session.close();
        }
    }

    private static void verifyResult(java.sql.Connection connection, String scenario, Path folder) throws Exception {
        if (scenario.equals("approved")) {
            require(MigrationService.promote(connection, ENGINE, folder, () -> false).applied() == 1, "Approval did not apply");
            require(MigrationService.promote(connection, ENGINE, folder, () -> false).applied() == 0, "Approval reapplied");
        } else {
            try {
                MigrationService.promote(connection, ENGINE, folder, () -> false);
                throw new AssertionError("A failed artifact was accepted");
            } catch (SQLException error) {
                if (scenario.equals("partial")) {
                    require(error instanceof MigrationService.PartialPromotionException && "22000".equals(error.getSQLState()),
                            "Missing partial result and original SQL state");
                } else {
                    require(!(error instanceof MigrationService.PartialPromotionException) && error.getErrorCode() == 1142,
                            "Permission failure was classified as a partial application");
                }
            }
            try {
                MigrationService.promote(connection, ENGINE, folder, () -> false);
                throw new AssertionError("A failed artifact was silently replayed");
            } catch (SQLException expected) {
                require(!(expected instanceof MigrationService.PartialPromotionException), "The retry attempted writes");
            }
        }
        var history = MigrationService.history(connection, ENGINE);
        require(history.size() == 1 && history.get(0).success() == scenario.equals("approved"), "Unexpected history outcome");
        if (scenario.equals("denied")) {
            require("0".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND table_name='stage_probe'")), "SQL ran after the permission failure");
        } else {
            require("1".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM stage_probe WHERE id=12")),
                    "The committed row did not survive");
        }
        System.out.println("MySQL " + connection.getMetaData().getDatabaseProductVersion() + " · JDBC "
                + connection.getMetaData().getDriverVersion() + " · scenario " + scenario);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
