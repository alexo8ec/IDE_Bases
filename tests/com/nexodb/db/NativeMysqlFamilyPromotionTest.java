package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import com.nexodb.util.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Exercises service and CLI promotion against a disposable MySQL or MariaDB fixture. */
public final class NativeMysqlFamilyPromotionTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        require(port > 1024 && port <= 65535 && port != 3306 && port != 3307
                && fixture.getFileName().toString().startsWith("adisdb-maria-editor-")
                && (args[3].equals("mysql") || args[3].equals("mariadb")), "Expected a disposable promotion server");
        var engine = args[3].equals("mysql") ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        Path driver = Path.of(args[2]).toRealPath();
        String secret = System.getenv("ADISDB_NATIVE_PROMOTION_PASSWORD");
        require(secret != null && !secret.isBlank(), "Missing isolated staging credential");
        char[] password = secret.toCharArray();
        try {
            verify(engine, port, fixture, driver, password, "denied");
            verify(engine, port, fixture, driver, password, "partial");
            verify(engine, port, fixture, driver, password, "approved");
            verifyCli(engine, port, fixture, driver, password);
        } finally {
            Arrays.fill(password, '\0');
        }
        System.out.println(engine + " promotion: OK (restricted writer, denial, partial changes, blocked retry and approved replay)");
    }

    private static void verifyCli(DatabaseType engine, int port, Path fixture, Path driver, char[] password) throws Exception {
        Path folder = Files.createDirectory(fixture.resolve("cli-migrations"));
        Path artifact = Files.createDirectory(folder.resolve("V1__staging"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"" + engine.name() + "\",\"requiresApproval\":true}");
        Files.writeString(artifact.resolve("up.sql"),
                "CREATE TABLE stage_probe(id INTEGER PRIMARY KEY);\nINSERT INTO stage_probe VALUES (12);");
        Files.writeString(artifact.resolve("verify.sql"),
                "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        String authority = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        require(authority != null && !authority.isBlank(), "Missing sandbox fixture credential");
        var sandboxPassword = authority.toCharArray();
        try {
            var evidence = MigrationSandboxService.run(engine, () -> {
                var sandbox = open(engine, port, fixture, driver, sandboxPassword, "adisdb_stage_approval",
                        engine == DatabaseType.MYSQL ? "adisdb_fixture" : "root");
                var identity = sandbox.profile().id();
                return new MigrationSandboxService.SandboxTarget(engine, "TESTING", identity, true, sandbox.connection(),
                        new MigrationSandboxService.IsolationEvidence(engine + " local desechable", "promotion-qa", identity,
                                true, true), sandbox);
            }, artifact, () -> false);
            require(evidence.success(), "Sandbox approval failed: " + evidence.errors());
            MigrationApprovalService.write(artifact, evidence);
        } finally {
            Arrays.fill(sandboxPassword, '\0');
        }

        String database = "adisdb_stage_cli";
        try (var target = open(engine, port, fixture, driver, password, database, "adisdb_stage_writer")) {
            var connection = target.connection();
            String denied = promoteCli(engine, port, fixture, folder, database, password, false, 1);
            require(denied.contains("conexión y bloqueo de promoción")
                            && "0".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM information_schema.tables "
                            + "WHERE table_schema=DATABASE() AND table_name='stage_probe'")),
                    "The untrusted certificate did not block the promotion: " + denied);
            String partial = promoteCli(engine, port, fixture, folder, database, password, true, 1);
            require(partial.contains("SQLSTATE 22000") && partial.contains("pueden seguir aplicadas"),
                    "CLI did not describe the partial application: " + partial);
            require("1".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM stage_probe WHERE id=12"))
                            && MigrationService.history(connection, engine).stream().noneMatch(MigrationService.History::success),
                    "The partial promotion or failed history was not visible");
        }
        var audit = com.nexodb.util.AtomicProperties.read(fixture.resolve("audit-log.properties"));
        require(audit.values().contains("RESULTADO_PARCIAL")
                        && audit.values().contains(AuditLog.fingerprint("127.0.0.1:" + port + "/" + database))
                        && audit.values().stream().noneMatch(value -> value.toString().contains("INSERT INTO")
                                || value.toString().contains("stage_probe") || value.toString().contains(new String(password))),
                "Audit did not record the partial result safely");
        database = "adisdb_stage_cli_approved";
        String fingerprint = AuditLog.fingerprint("127.0.0.1:" + port + "/" + database);
        String digest = "1=" + MigrationApprovalService.artifactHash(artifact);
        for (int expectedApplied : new int[]{1, 0}) {
            var report = Json.object(promoteCli(engine, port, fixture, folder, database, password, true, 0));
            require(Boolean.TRUE.equals(report.get("success")) && report.get("applied") instanceof Number applied
                            && applied.intValue() == expectedApplied && fingerprint.equals(report.get("targetFingerprint"))
                            && java.util.List.of(digest).equals(report.get("artifacts")),
                    "CLI promotion did not report the approved artifact, destination and replay count");
        }
        try (var target = open(engine, port, fixture, driver, password, database, "adisdb_stage_writer")) {
            require("1".equals(StoredObjectService.scalar(target.connection(), "SELECT COUNT(*) FROM stage_probe WHERE id=12"))
                            && MigrationService.history(target.connection(), engine).stream().filter(MigrationService.History::success).count() == 1,
                    "CLI replay changed the approved target or its history");
        }
        var successfulAudit = com.nexodb.util.AtomicProperties.read(fixture.resolve("audit-log.properties"));
        require(successfulAudit.values().contains("CORRECTA") && successfulAudit.values().contains(fingerprint),
                "CLI audit did not include the approved destination and successful result");
        System.out.println(engine + " CLI staging: TLS denial, partial result, approved digest, audit and idempotent replay");
    }

    private static String promoteCli(DatabaseType engine, int port, Path fixture, Path folder, String database,
                                     char[] password, boolean trust, int expectedStatus)
            throws Exception {
        String review = null;
        if (trust) {
            var preview = invokePromotion(engine, port, fixture, folder, database, password, true, true, null, 0);
            review = (String) Json.object(preview).get("review");
        }
        return invokePromotion(engine, port, fixture, folder, database, password, trust, false, review, expectedStatus);
    }

    private static String invokePromotion(DatabaseType engine, int port, Path fixture, Path folder, String database,
                                          char[] password, boolean trust, boolean reviewOnly, String review, int expectedStatus)
            throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-Dfile.encoding=UTF-8");
        command.add("-Dnexodb.settingsFile=" + fixture.resolve("settings.properties"));
        if (engine == DatabaseType.MYSQL && trust) {
            command.add("-Djavax.net.ssl.trustStore=" + fixture.resolve("staging-trust.p12"));
            command.add("-Djavax.net.ssl.trustStoreType=PKCS12");
            command.add("-Djavax.net.ssl.trustStorePassword=fixture-truststore");
        }
        command.addAll(java.util.List.of("-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli",
                "migration", reviewOnly ? "review-target" : "promote", engine.name(), folder.toString(), "staging",
                "127.0.0.1:" + port + "/" + database));
        if (!reviewOnly) command.add("APLICAR");
        if (review != null) command.add(review);
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        var env = builder.environment();
        env.remove("ADISDB_MARIA_EDITOR_PASSWORD");
        env.remove("ADISDB_NATIVE_PROMOTION_PASSWORD");
        env.remove("ADISDB_PROMOTION_TLS_CA");
        if (engine == DatabaseType.MARIADB) {
            env.put("ADISDB_PROMOTION_TLS_CA", fixture.resolve(trust ? "staging-cert.pem" : "other-cert.pem").toString());
        }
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
        require(process.exitValue() == expectedStatus, "Unexpected CLI result: " + output);
        return output.lines().filter(line -> line.startsWith("{")).findFirst().orElseThrow(
                () -> new AssertionError("Missing promotion JSON: " + output));
    }

    private static void verify(DatabaseType engine, int port, Path fixture, Path driver, char[] password, String scenario) throws Exception {
        String database = "adisdb_stage_" + scenario;
        try (var session = open(engine, port, fixture, driver, password, database, "adisdb_stage_writer")) {
            var folder = Files.createDirectory(fixture.resolve(scenario));
            var artifact = Files.createDirectory(folder.resolve("V1__fixture"));
            String create = "CREATE TABLE stage_probe(id INTEGER PRIMARY KEY);\nINSERT INTO stage_probe VALUES (12);";
            Files.writeString(artifact.resolve("up.sql"), scenario.equals("denied") ? "DROP TABLE stage_probe;\n" + create : create);
            Files.writeString(artifact.resolve("verify.sql"),
                    "SELECT id FROM stage_probe WHERE id=" + (scenario.equals("partial") ? "99;" : "12;"));
            verifyResult(engine, session.connection(), scenario, folder);
        }
    }

    private static JdbcSession open(DatabaseType engine, int port, Path fixture, Path driver, char[] password, String database, String user)
            throws Exception {
        String url = engine.buildUrl("127.0.0.1", port, database).split("[?]", 2)[0]
                + (engine == DatabaseType.MYSQL ? "?sslMode=REQUIRED"
                        : "?sslMode=verify-full&serverSslCert=" + fixture.resolve("staging-cert.pem").toUri().toASCIIString());
        var profile = new ConnectionProfile(database, database, engine, "127.0.0.1", port, database,
                user, url, engine.driverClass(), driver.toString(), false);
        var session = JdbcSession.open(profile, password);
        boolean verified = false;
        try {
            var connection = session.connection();
            verified = Files.isSameFile(fixture.resolve("data"), Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir")))
                    && database.equals(connection.getCatalog());
            require(verified, "Staging identity differs from the fixture");
            return session;
        } finally {
            if (!verified) session.close();
        }
    }

    private static MigrationService.Result promoteReviewed(java.sql.Connection connection, DatabaseType engine, Path folder)
            throws Exception {
        var review = MigrationService.reviewTarget(connection, engine, folder, "staging");
        return MigrationService.promote(connection, engine, folder, () -> false, "staging", review.fingerprint());
    }

    private static void verifyResult(DatabaseType engine, java.sql.Connection connection, String scenario, Path folder) throws Exception {
        if (scenario.equals("approved")) {
            require(promoteReviewed(connection, engine, folder).applied() == 1, "Approval did not apply");
            require(promoteReviewed(connection, engine, folder).applied() == 0, "Approval reapplied");
        } else {
            try {
                promoteReviewed(connection, engine, folder);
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
                promoteReviewed(connection, engine, folder);
                throw new AssertionError("A failed artifact was silently replayed");
            } catch (SQLException expected) {
                require(!(expected instanceof MigrationService.PartialPromotionException), "The retry attempted writes");
            }
        }
        var history = MigrationService.history(connection, engine);
        require(history.size() == 1 && history.get(0).success() == scenario.equals("approved"), "Unexpected history outcome");
        if (scenario.equals("denied")) {
            require("0".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND table_name='stage_probe'")), "SQL ran after the permission failure");
        } else {
            require("1".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM stage_probe WHERE id=12")),
                    "The committed row did not survive");
        }
        System.out.println(engine + " " + connection.getMetaData().getDatabaseProductVersion() + " · JDBC "
                + connection.getMetaData().getDriverVersion() + " · scenario " + scenario);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
