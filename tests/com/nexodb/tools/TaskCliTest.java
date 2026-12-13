package com.nexodb.tools;

import com.nexodb.db.ComparisonAndSymbolsTest;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.RelatedMigrationRecipe;
import com.nexodb.db.RelatedTablePlan;
import com.nexodb.db.ScheduledTasks;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.Json;
import com.nexodb.util.ProfileStore;
import com.nexodb.util.SqlFiles;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class TaskCliTest {
    private record Reply(int code, Map<String, Object> json, String error) {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        Path folder = Files.createTempDirectory("adisdb-task-cli-");
        String old = System.getProperty("nexodb.settingsFile");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        try {
            verify(folder);
        } finally {
            if (old == null) System.clearProperty("nexodb.settingsFile");
            else System.setProperty("nexodb.settingsFile", old);
            try (var files = Files.walk(folder)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("TaskCliTest: OK (related SQLite transfer, idempotence, approved backup restore, exclusive lease, drift and review guard)");
    }

    private static void verify(Path folder) throws Exception {
        var source = profile(folder, "source");
        var target = profile(folder, "target");
        var profiles = new ProfileStore();
        profiles.save(source);
        profiles.save(target);
        createTables(source);
        createTables(target);
        try (var rows = JdbcSession.open(source, new char[0]); var sql = rows.connection().createStatement()) {
            sql.execute("INSERT INTO parent VALUES(1,'private-source-value')");
            sql.execute("INSERT INTO child VALUES(2,1)");
        }

        Path recipePath = folder.resolve("related.json");
        var seed = new RelatedTablePlan.Table("main", null, "child");
        new RelatedMigrationRecipe(source.id(), seed, target.id(), "main", false, RelatedMigrationRecipe.Mode.RESUME,
                List.of()).save(recipePath);
        Path schedule = folder.resolve("scheduled-tasks.properties");
        String taskId = "copy-fixture";
        var copy = new ScheduledTasks.Task(taskId, "Copy fixture", source.id(), "main", ScheduledTasks.Kind.MIGRATION,
                recipePath.toString(), SqlFiles.diskHash(recipePath), folder.resolve("reports").toString(),
                60, Instant.now().plusSeconds(3600), true);
        Map<String, ConnectionProfile> lookup = Map.of(source.id(), source, target.id(), target);
        try (var scheduler = new ScheduledTasks(schedule, lookup::get, id -> new char[0], message -> {}, false)) {
            scheduler.putMigration(copy, scheduler.reviewMigration(copy, new char[0], new char[0]));
        }

        var list = invoke("task", "list");
        require(list.code() == 0 && list.json().toString().contains(taskId)
                && !list.json().toString().contains("jdbc:") && !list.json().toString().contains("private-source-value"),
                "Task discovery exposed connection data or lost the saved task");
        result(invoke("task", "run", "absent"), 1, "NOT_FOUND");

        Path lock = schedule.resolveSibling(schedule.getFileName() + ".runner.lock");
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var held = channel.lock()) {
            result(invoke("task", "run", taskId), 1, "BUSY");
        }
        require(count(target) == 0, "The externally leased task was executed");

        var first = invoke("task", "run", taskId);
        require(first.code() == 0 && "SUCCEEDED".equals(first.json().get("outcome")),
                "Saved migration failed: " + first + " " + AtomicProperties.read(schedule).getProperty("0.status"));
        var report = receipt(folder, first);
        require(((Number) report.get("inserted")).longValue() == 2 && count(target) == 1,
                "The command did not copy both tables in the correct order");
        var repeated = invoke("task", "run", taskId);
        result(repeated, 0, "SUCCEEDED");
        require(((Number) receipt(folder, repeated).get("inserted")).longValue() == 0 && count(target) == 1,
                "The follow-up command duplicated already transferred rows");

        try (var rows = JdbcSession.open(source, new char[0]); var sql = rows.connection().createStatement()) {
            sql.execute("INSERT INTO parent VALUES(3,'private-source-value')");
            sql.execute("INSERT INTO child VALUES(4,3)");
        }
        Files.writeString(recipePath, "\n", StandardOpenOption.APPEND);
        result(invoke("task", "run", taskId), 1, "FAILED");
        require(count(target) == 1, "A changed recipe was allowed to write");

        var settings = AtomicProperties.read(schedule);
        settings.setProperty("0.reviewRequired", "true");
        AtomicProperties.write(schedule, settings);
        var uncertain = invoke("task", "run", taskId);
        result(uncertain, 1, "REVIEW_REQUIRED");
        require(ScheduledTasks.WRITE_REVIEW_REQUIRED.equals(uncertain.json().get("review")), "Missing uncertain-write notice");
        require(count(target) == 1, "The written-but-unverified task bypassed its review");
        String reason = ScheduledTasks.MIGRATION_REVIEW_REQUIRED + "\nPermiso requerido: INSERT · fixture.child.value";
        settings.setProperty("0.status", reason);
        AtomicProperties.write(schedule, settings);
        var invalidated = invoke("task", "run", taskId);
        result(invalidated, 1, "REVIEW_REQUIRED");
        require(reason.equals(invalidated.json().get("review")) && "".equals(invalidated.json().get("artifact")),
                "CLI lost the reason for the pre-write block");
        restoreApprovedBackup(folder, source, schedule, profiles);
    }

    private static void restoreApprovedBackup(Path folder, ConnectionProfile source, Path schedule, ProfileStore profiles)
            throws Exception {
        var export = invoke("backup", "create", source.id(), "main", folder.resolve("backup").toString());
        require(export.code() == 0 && Boolean.TRUE.equals(export.json().get("success")), "The portable backup failed");
        Path sqlFile = Path.of((String) export.json().get("file"));
        var recovered = profile(folder, "recovered");
        profiles.save(recovered);
        String id = "restore-fixture";
        var restore = new ScheduledTasks.Task(id, "Restore approved backup", recovered.id(), "main", ScheduledTasks.Kind.SQL,
                sqlFile.toString(), SqlFiles.diskHash(sqlFile), folder.resolve("restore-log").toString(), 0,
                Instant.now().plusSeconds(7200), false);
        try (var scheduler = new ScheduledTasks(schedule, profile -> recovered.id().equals(profile) ? recovered : null,
                key -> new char[0], message -> {}, false)) {
            scheduler.put(restore);
        }
        var reply = invoke("task", "run", id);
        result(reply, 0, "SUCCEEDED");
        Path restoreReceipt = Path.of((String) reply.json().get("artifact")).toRealPath();
        require(restoreReceipt.startsWith(folder.resolve("restore-log").toRealPath()), "The restore report escaped its folder");
        String receipt = Files.readString(restoreReceipt);
        var audit = Json.object(receipt);
        require("RESTORED".equals(audit.get("outcome")) && "main".equals(audit.get("database"))
                && export.json().get("sha256").equals(audit.get("backupSha256"))
                && !receipt.contains("private-source-value"), "The restore report exposed values or lost its backup identity");
        require(count(recovered) == 2, "The approved restore did not recover the copied child rows");
        try (var restored = JdbcSession.open(recovered, new char[0]); var sql = restored.connection().createStatement()) {
            try (var rows = sql.executeQuery("PRAGMA foreign_key_check")) {
                require(!rows.next(), "The approved restore left an invalid foreign key");
            }
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM parent WHERE notes='private-source-value'")) {
                require(rows.next() && rows.getInt(1) == 2, "The backup restore did not preserve the stored values");
            }
        }
    }

    private static ConnectionProfile profile(Path folder, String id) throws Exception {
        Path database = Files.createFile(folder.resolve(id + ".sqlite"));
        String driver = Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar")).toAbsolutePath().toString();
        return new ConnectionProfile(id, id, DatabaseType.SQLITE, "", 0, database.toString(), "",
                "jdbc:sqlite:" + database, DatabaseType.SQLITE.driverClass(), driver, false);
    }

    private static void createTables(ConnectionProfile profile) throws Exception {
        try (var session = JdbcSession.open(profile, new char[0]); var sql = session.connection().createStatement()) {
            sql.execute("CREATE TABLE parent(id INT PRIMARY KEY, notes VARCHAR(60))");
            sql.execute("CREATE TABLE child(id INT PRIMARY KEY, parent_id INT NOT NULL REFERENCES parent(id))");
        }
    }

    private static int count(ConnectionProfile profile) throws Exception {
        try (var session = JdbcSession.open(profile, new char[0]); var sql = session.connection().createStatement();
             var rows = sql.executeQuery("SELECT COUNT(*) FROM child")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static Map<String, Object> receipt(Path folder, Reply reply) throws Exception {
        Path file = Path.of((String) reply.json().get("artifact")).toRealPath();
        require(file.startsWith(folder.toRealPath().resolve("reports")), "The report escaped the fixture");
        String report = Files.readString(file);
        require(!report.contains("private-source-value"), "The report contains source records");
        return Json.object(report);
    }

    private static Reply invoke(String... args) {
        var output = new ByteArrayOutputStream();
        var errors = new ByteArrayOutputStream();
        try (var out = new PrintStream(output, true, StandardCharsets.UTF_8);
             var err = new PrintStream(errors, true, StandardCharsets.UTF_8)) {
            int code = AdisDbCli.run(args, out, err);
            String json = output.toString(StandardCharsets.UTF_8);
            return new Reply(code, json.isBlank() ? Map.of() : Json.object(json), errors.toString(StandardCharsets.UTF_8));
        }
    }

    private static void result(Reply reply, int code, String expected) {
        require(reply.code() == code && expected.equals(reply.json().get("outcome")),
                "Expected " + expected + ", received " + reply);
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
}
