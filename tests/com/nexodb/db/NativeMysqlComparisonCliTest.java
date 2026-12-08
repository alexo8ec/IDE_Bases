package com.nexodb.db;

import com.nexodb.App;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.ProfileStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class NativeMysqlComparisonCliTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path folder = Path.of(args[1]);
        if (port < 1024 || port == 3306 || port == 3307
                || !folder.getFileName().toString().startsWith("adisdb-maria-editor-")) {
            throw new AssertionError("An isolated database fixture is required");
        }
        var type = "mysql".equals(args[3]) ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        var profile = new ConnectionProfile("comparison-cli-fixture", "Disposable comparison CLI", type, "127.0.0.1",
                port, "", type == DatabaseType.MYSQL ? "adisdb_fixture" : "root",
                type.buildUrl("127.0.0.1", port, "") + (type == DatabaseType.MYSQL ? "?sslMode=REQUIRED" : ""),
                type.driverClass(), args[2], false);
        if (args.length > 4) {
            System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
            new ProfileStore().save(profile);
            App.main(Arrays.copyOfRange(args, 4, args.length));
            return;
        }
        String password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        try (var session = JdbcSession.open(profile, password.toCharArray());
             var sql = session.connection().createStatement()) {
            try (var row = sql.executeQuery("SELECT @@datadir")) {
                require(row.next() && Files.isSameFile(folder.resolve("data"), Path.of(row.getString(1))),
                        "Server is outside the disposable fixture");
            }
            sql.execute("CREATE DATABASE adisdb_sync");
            sql.execute("CREATE TABLE adisdb_sync.cli_source (id INT PRIMARY KEY, label VARCHAR(40)) ENGINE=InnoDB");
            sql.execute("CREATE TABLE adisdb_sync.cli_target (id INT PRIMARY KEY, label VARCHAR(40) UNIQUE) ENGINE=InnoDB");
            sql.execute("INSERT INTO adisdb_sync.cli_source VALUES (1, 'private-new'), (2, 'private-insert')");
            sql.execute("INSERT INTO adisdb_sync.cli_target VALUES (1, 'private-old'), (9, 'private-keep')");
            var recipe = new DataComparison.Recipe(
                    new DataComparison.Source(profile.id(), "adisdb_sync", "", "cli_source", ""),
                    new DataComparison.Source(profile.id(), "adisdb_sync", "", "cli_target", ""),
                    List.of(new DataComparison.Column("id", "id", true), new DataComparison.Column("label", "label", false)),
                    20, true);
            Path file = folder.resolve("compare.json");
            recipe.save(file);
            cli(args, password, 3, "DIFFERENT", file, "--audit", folder.resolve("compare.jsonl").toString(), "--fail-on-difference");

            Path preview = folder.resolve("preview.jsonl");
            String approval = (String) cli(args, password, 0, "REVIEW_READY", file,
                    "--preview-sync", "--rows", "1", "--audit", preview.toString()).get("approval");
            require(approval != null && !Files.readString(preview).contains(approval), "Audit exposed the approval token");
            cli(args, password, 5, "REVIEW_REJECTED", file, "--approve", approval, "--rows", "2",
                    "--audit", folder.resolve("different-selection.jsonl").toString());
            sql.execute("UPDATE adisdb_sync.cli_target SET label='private-concurrent' WHERE id=1");
            cli(args, password, 5, "REVIEW_REJECTED", file, "--approve", approval, "--rows", "1",
                    "--audit", folder.resolve("drift.jsonl").toString());
            require(value(sql, 1).equals("private-concurrent"), "A stale approval overwrote a concurrent change");

            approval = (String) cli(args, password, 0, "REVIEW_READY", file, "--preview-sync", "--rows", "1").get("approval");
            cli(args, password, 7, "AUDIT_FAILED", file, "--approve", approval, "--rows", "1", "--audit", preview.toString());
            require(value(sql, 1).equals("private-concurrent"), "The CLI wrote without opening a new audit");
            Path applied = folder.resolve("apply.jsonl");
            Path html = folder.resolve("compare.html");
            var outcome = cli(args, password, 0, "APPLIED", file, "--approve", approval, "--rows", "1", "--audit",
                    applied.toString(), "--html", html.toString());
            require(value(sql, 1).equals("private-new") && value(sql, 2).isEmpty()
                    && value(sql, 9).equals("private-keep"), "The CLI wrote outside the approved selection");
            require(((Number) ((Map<?, ?>) outcome.get("written")).get("updated")).intValue() == 1,
                    "The CLI did not report the verified write");
            cli(args, password, 5, "REVIEW_REJECTED", file, "--approve", approval, "--rows", "1",
                    "--audit", folder.resolve("replay.jsonl").toString());

            sql.execute("UPDATE adisdb_sync.cli_source SET label='private-keep' WHERE id=2");
            approval = (String) cli(args, password, 0, "REVIEW_READY", file, "--preview-sync").get("approval");
            cli(args, password, 1, "ERROR", file, "--approve", approval, "--audit", folder.resolve("conflict.jsonl").toString());
            require(value(sql, 2).isEmpty(), "A rejected insert survived rollback");
            sql.execute("UPDATE adisdb_sync.cli_source SET label='private-insert' WHERE id=2");
            approval = (String) cli(args, password, 0, "REVIEW_READY", file, "--preview-sync").get("approval");
            outcome = cli(args, password, 0, "APPLIED", file, "--approve", approval,
                    "--audit", folder.resolve("insert.jsonl").toString());
            require(value(sql, 2).equals("private-insert")
                    && ((Number) ((Map<?, ?>) outcome.get("written")).get("inserted")).intValue() == 1,
                    "The CLI did not report the verified insert");
            cli(args, password, 0, "NO_CHANGES", file, "--preview-sync");

            var audit = Files.readAllLines(applied);
            require(audit.size() == 3 && Json.object(audit.get(0)).get("event").equals("STARTED")
                    && Json.object(audit.get(1)).get("event").equals("APPROVED")
                    && Json.object(audit.get(2)).get("outcome").equals("APPLIED")
                    && Json.object(audit.get(2)).get("runId").equals(Json.object(audit.get(0)).get("runId")),
                    "The audit cannot trace the write");
            for (Path report : List.of(applied, preview, html, folder.resolve("compare.jsonl"), folder.resolve("conflict.jsonl"))) {
                String text = Files.readString(report);
                require(!text.contains("private-") && !text.contains(password), "An audit or HTML report leaked fixture data");
            }
        }
        System.out.println(type + " comparison CLI: OK (process exits, selection, stale approval, rollback and redacted audit)");
    }

    private static Map<String, Object> cli(String[] fixture, String secret, int code, String outcome, Path recipe,
                                           String... options) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var command = new ArrayList<>(List.of(java.toString(), "-Dnexodb.disableDraftPersistence=true", "-cp",
                System.getProperty("java.class.path"), NativeMysqlComparisonCliTest.class.getName()));
        command.addAll(List.of(fixture));
        command.addAll(List.of("--cli", "compare", recipe.toString()));
        command.addAll(List.of(options));
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().put("ADISDB_COMPARE_SOURCE_PASSWORD", secret);
        builder.environment().put("ADISDB_COMPARE_TARGET_PASSWORD", secret);
        var child = builder.start();
        try {
            require(child.waitFor(35, TimeUnit.SECONDS), "The CLI did not complete");
            var output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            require(child.exitValue() == code, "Expected " + code + " for " + outcome + ", received " + child.exitValue() + ": " + output);
            var result = Json.object(output);
            require(outcome.equals(result.get("outcome")), "Unexpected CLI outcome: " + output);
            return result;
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String value(java.sql.Statement sql, int id) throws Exception {
        try (var row = sql.executeQuery("SELECT label FROM adisdb_sync.cli_target WHERE id=" + id)) {
            return row.next() ? row.getString(1) : "";
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
