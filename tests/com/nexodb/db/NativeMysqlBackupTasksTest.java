package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class NativeMysqlBackupTasksTest {
    private static final String SOURCE = "adisdb_sync";
    private static final String TARGET = "adisdb_sync_restore";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path folder = Path.of(args[1]);
        require(port >= 1024 && port != 3306 && port != 3307
                && folder.getFileName().toString().startsWith("adisdb-maria-editor-"), "An isolated fixture is required");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        boolean mysql = args[3].equals("mysql");
        var type = mysql ? DatabaseType.MYSQL : DatabaseType.MARIADB;
        var admin = profile(type, port, args[2], "fixture", mysql ? "adisdb_fixture" : "root", false);
        var reader = profile(type, port, args[2], "reader", "adisdb_backup_reader", true);
        var writer = profile(type, port, args[2], "writer", "adisdb_backup_writer", false);
        String readSecret = System.getenv("ADISDB_NATIVE_BACKUP_READER_PASSWORD");
        String writeSecret = System.getenv("ADISDB_NATIVE_BACKUP_WRITER_PASSWORD");
        try (var session = JdbcSession.open(admin, System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray());
             var sql = session.connection().createStatement()) {
            try (var row = sql.executeQuery("SELECT @@datadir")) {
                require(row.next() && Files.isSameFile(folder.resolve("data"), Path.of(row.getString(1))),
                        "Refusing a database outside the test fixture");
            }
            sql.execute("CREATE DATABASE " + SOURCE + " CHARACTER SET utf8mb4");
            sql.execute("CREATE DATABASE " + TARGET + " CHARACTER SET utf8mb4");
            sql.execute("CREATE TABLE " + SOURCE + ".parent_items (id INT PRIMARY KEY, label VARCHAR(80), payload VARBINARY(8)) ENGINE=InnoDB");
            sql.execute("CREATE TABLE " + SOURCE + ".child_items (id INT PRIMARY KEY, parent_id INT NOT NULL,"
                    + " CONSTRAINT child_parent FOREIGN KEY(parent_id) REFERENCES " + SOURCE + ".parent_items(id)) ENGINE=InnoDB");
            sql.execute("INSERT INTO " + SOURCE + ".parent_items VALUES (1,'valor privado ñ',X'00FEFF'), (2,'segundo',NULL)");
            sql.execute("INSERT INTO " + SOURCE + ".child_items VALUES (10,1),(20,2)");
            sql.execute("CREATE SQL SECURITY INVOKER VIEW " + SOURCE + ".summary AS SELECT id,label FROM " + SOURCE + ".parent_items");
            verifyRoles(reader, writer, readSecret, writeSecret);

            var profiles = Map.of(reader.id(), reader, writer.id(), writer);
            var secrets = Map.of(reader.id(), readSecret, writer.id(), writeSecret);
            Path store = folder.resolve("scheduled-tasks.properties");
            Path backups = folder.resolve("backups");
            Path reports = folder.resolve("reports");
            var backup = new ScheduledTasks.Task("native-backup", "Scheduled backup", reader.id(), SOURCE,
                    ScheduledTasks.Kind.BACKUP, "", "", backups.toString(), 1, Instant.now(), true, 2);
            Path artifact;
            try (var scheduler = scheduler(store, profiles, secrets)) {
                for (int attempt = 0; attempt < 3; attempt++) {
                    scheduler.put(backup);
                    runDue(scheduler, backup.id());
                    artifact = Path.of(scheduler.state(backup.id()).output());
                    require(BackupCatalog.verify(artifact).valid(), "A scheduled backup failed integrity verification");
                    require(scheduler.list().get(0).next().isAfter(Instant.now()), "The schedule did not advance");
                }
                artifact = Path.of(scheduler.state(backup.id()).output());
                try (var files = Files.list(backups)) {
                    require(files.count() == 4, "Retention did not keep exactly two dumps and their manifests");
                }
                var checked = BackupCatalog.verify(artifact);
                scheduler.put(new ScheduledTasks.Task("native-restore", "Approved restore", writer.id(), TARGET,
                        ScheduledTasks.Kind.SQL, artifact.toString(), checked.sha256(), reports.toString(), 0, Instant.now(), true));
            }
            try (var scheduler = scheduler(store, profiles, secrets)) {
                runDue(scheduler, "native-restore");
                Path receipt = Path.of(scheduler.state("native-restore").output());
                require(receipt.startsWith(reports) && Files.isRegularFile(receipt), "Missing restoration report");
                String text = Files.readString(receipt);
                var report = Json.object(text);
                require("RESTORED".equals(report.get("outcome")) && TARGET.equals(report.get("database"))
                        && BackupCatalog.verify(artifact).sha256().equals(report.get("backupSha256")), "Incorrect restoration report");
                require(!text.contains("valor privado") && !text.contains(readSecret) && !text.contains(writeSecret),
                        "The restoration report exposed private data");
                verifyRestored(sql);

                sql.execute("UPDATE " + TARGET + ".parent_items SET label='edición local' WHERE id=1");
                recordManifestDrift(scheduler, artifact);
                require(query(sql, "SELECT label FROM " + TARGET + ".parent_items WHERE id=1").equals("edición local"),
                        "A mismatched manifest allowed writes");
                Files.writeString(artifact, "\nDELETE FROM parent_items;\n", StandardOpenOption.APPEND);
                require(!BackupCatalog.verify(artifact).valid(), "A changed backup passed integrity verification");
                require(scheduler.runWithResult("native-restore").get(30, TimeUnit.SECONDS).outcome()
                        == ScheduledTasks.RunOutcome.FAILED, "A changed dump was executed");
                require(query(sql, "SELECT label FROM " + TARGET + ".parent_items WHERE id=1").equals("edición local"),
                        "A changed dump overwrote the destination");
                require(query(sql, "SELECT label FROM " + SOURCE + ".parent_items WHERE id=1").equals("valor privado ñ"),
                        "The original database was changed");
            }
            String h2 = System.getProperty("adisdb.test.h2.driver", "");
            if (!h2.isBlank()) {
                var target = new ConnectionProfile("h2-unsigned", "H2 temporary transfer", DatabaseType.H2, "", 0,
                        "PUBLIC", "sa", "jdbc:h2:mem:navicat_unsigned", DatabaseType.H2.driverClass(), h2, false);
                verifyUnsignedTransfer(session, sql, target, "PUBLIC");
            }
            String sqlite = System.getProperty("adisdb.test.sqlite.driver", "");
            if (!sqlite.isBlank()) {
                Path file = Files.createFile(folder.resolve("unsigned.sqlite"));
                var target = new ConnectionProfile("sqlite-unsigned", "SQLite temporary transfer", DatabaseType.SQLITE, "", 0,
                        file.toString(), "", "jdbc:sqlite:" + file, DatabaseType.SQLITE.driverClass(), sqlite, false);
                verifyUnsignedTransfer(session, sql, target, "main");
            }
            verifyLargeBackup(session, sql, folder, reader, writer, readSecret, writeSecret);
            System.out.println(type + " " + session.connection().getMetaData().getDatabaseProductVersion()
                    + " scheduled backups and restore: OK (restricted roles, retention, view, FK, checksum, receipt and drift)");
        }
    }

    private static void verifyLargeBackup(JdbcSession admin, Statement sql, Path folder, ConnectionProfile reader,
                                          ConnectionProfile writer, String readSecret, String writeSecret) throws Exception {
        int rowCount = 270;
        String payload = "x".repeat(65536) + "Canción 😀";
        sql.execute("CREATE TABLE " + SOURCE + ".large_sample (id INT PRIMARY KEY, payload LONGTEXT NOT NULL)");
        try (var insert = admin.connection().prepareStatement("INSERT INTO " + SOURCE + ".large_sample VALUES (?, ?)")) {
            for (int id = 1; id <= rowCount; id++) {
                insert.setInt(1, id);
                insert.setString(2, payload);
                insert.executeUpdate();
            }
        }
        Path file = folder.resolve("large-backup.sql");
        try (var origin = JdbcSession.open(reader, readSecret.toCharArray());
             var target = JdbcSession.open(writer, writeSecret.toCharArray())) {
            var type = origin.profile().type();
            var objects = SqlBackupService.objects(origin.connection(), SOURCE).stream()
                    .filter(item -> item.name().equals("large_sample")).toList();
            var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, true, true, true);
            var backup = SqlBackupService.write(origin.connection(), type, SOURCE, objects, options, file,
                    new SqlTransferControl(), item -> {});
            require(backup.rows() == rowCount && Files.size(file) > SqlFiles.MAX_BYTES, "Expected a large SQL backup");
            if (!(SqlFiles.open(file) instanceof SqlFiles.Large large)) throw new AssertionError("Large backup did not open for paging");
            require(large.readPage(0).text().startsWith("-- AdisDB SQL backup")
                    && large.readPage(large.pages() - 1).text().endsWith("-- Backup complete\n"),
                    "Could not read both ends of the SQL backup");
            var analysis = SqlImportService.analyze(file, type, new SqlTransferControl());
            var restore = SqlImportService.restore(target.connection(), analysis,
                    new SqlImportService.Options(TARGET, false, false, true), new SqlTransferControl(), item -> {});
            require(restore.executed() + restore.skipped() == analysis.statements(), "Incomplete large SQL restore");
            try (var rows = sql.executeQuery("SELECT id, payload FROM " + TARGET + ".large_sample ORDER BY id")) {
                for (int id = 1; id <= rowCount; id++) {
                    require(rows.next() && rows.getInt(1) == id && payload.equals(rows.getString(2)),
                            "Changed or missing row in the large SQL restore");
                }
                require(!rows.next(), "Unexpected rows in the large SQL restore");
            }
            System.out.printf("Large SQL backup and restore: %,d bytes, %d verified rows%n", Files.size(file), rowCount);
        }
    }

    private static void verifyUnsignedTransfer(JdbcSession source, Statement sql, ConnectionProfile profile,
                                               String namespace) throws Exception {
        sql.execute("DROP TABLE IF EXISTS " + SOURCE + ".unsigned_sample");
        sql.execute("CREATE TABLE " + SOURCE + ".unsigned_sample (id BIGINT UNSIGNED PRIMARY KEY,"
                + " medium_value INT UNSIGNED, small_value SMALLINT UNSIGNED)");
        sql.execute("INSERT INTO " + SOURCE + ".unsigned_sample VALUES (18446744073709551615,4294967295,65535)");
        var table = new SchemaItem(SchemaItem.Kind.TABLE, SOURCE, "", "unsigned_sample", "");
        try (var target = JdbcSession.open(profile, new char[0]); var targetSql = target.connection().createStatement()) {
            var copy = TableCopyService.copyTable(source, table, target, namespace, "copied", true, true, false, true);
            require(copy.inserted() == 1, "The unsigned sample was not copied");
            try (var rows = targetSql.executeQuery("SELECT * FROM \"copied\"")) {
                require(rows.next() && "18446744073709551615".equals(rows.getBigDecimal(1).toPlainString())
                        && rows.getLong(2) == 4294967295L && rows.getInt(3) == 65535,
                        "The transfer narrowed an unsigned value");
            }
            var resume = TableCopyService.copyTable(source, table, target, namespace, "copied", false, true, false, true);
            require(resume.inserted() == 0 && resume.skipped() == 1, "The converted key was not recognized");
        }
        System.out.println("Unsigned integer transfer to " + profile.type() + ": OK (exact maxima and zero duplicate inserts)");
    }

    private static void verifyRoles(ConnectionProfile reader, ConnectionProfile writer, String readSecret, String writeSecret)
            throws Exception {
        var readerProbe = profile(reader.type(), reader.port(), reader.driverJar(), reader.id(), reader.username(), false);
        try (var source = JdbcSession.open(readerProbe, readSecret.toCharArray());
             var destination = JdbcSession.open(writer, writeSecret.toCharArray());
             var left = source.connection().createStatement(); var right = destination.connection().createStatement()) {
            require(query(left, "SELECT CURRENT_ROLE()").contains("adisdb_backup_reader_role"), "The reader role was not active");
            require(query(right, "SELECT CURRENT_ROLE()").contains("adisdb_backup_writer_role"), "The writer role was not active");
            denied(left, "INSERT INTO " + SOURCE + ".parent_items VALUES (99,'forbidden',NULL)");
            denied(right, "SELECT id FROM " + SOURCE + ".parent_items");
        }
    }

    private static void denied(Statement sql, String statement) throws Exception {
        try {
            sql.execute(statement);
            throw new AssertionError("The fixture role exceeded its scoped grants");
        } catch (SQLException expected) {
            require(expected.getErrorCode() == 1142, "Expected a table grant denial");
        }
    }

    private static void verifyRestored(Statement sql) throws Exception {
        require(query(sql, "SELECT COUNT(*) FROM " + TARGET + ".child_items").equals("2"), "The restore lost related rows");
        require(query(sql, "SELECT CONCAT(label, ':', HEX(payload)) FROM " + TARGET + ".parent_items WHERE id=1")
                .equals("valor privado ñ:00FEFF"), "The restore lost Unicode or binary bytes");
        require(query(sql, "SELECT label FROM " + TARGET + ".summary WHERE id=1").equals("valor privado ñ"),
                "The view did not resolve in the destination");
        try {
            sql.execute("INSERT INTO " + TARGET + ".child_items VALUES (30,99)");
            throw new AssertionError("The restored foreign key was not enforced");
        } catch (SQLException expected) {
            require(expected.getErrorCode() == 1452, "Expected a foreign key violation");
        }
    }

    private static void recordManifestDrift(ScheduledTasks scheduler, Path artifact) throws Exception {
        Path manifest = BackupCatalog.manifest(artifact);
        var approved = AtomicProperties.read(manifest);
        var changed = AtomicProperties.read(manifest);
        changed.setProperty("sha256", "0".repeat(64));
        try {
            AtomicProperties.write(manifest, changed);
            require(scheduler.runWithResult("native-restore").get(30, TimeUnit.SECONDS).outcome()
                    == ScheduledTasks.RunOutcome.FAILED, "The scheduler accepted a mismatched manifest");
        } finally {
            AtomicProperties.write(manifest, approved);
        }
    }

    private static String query(Statement sql, String command) throws Exception {
        try (var rows = sql.executeQuery(command)) {
            require(rows.next(), "Expected a row from the fixture");
            return rows.getString(1);
        }
    }

    private static void runDue(ScheduledTasks scheduler, String id) throws Exception {
        require(scheduler.runDue() == 1 && scheduler.awaitIdle(Duration.ofSeconds(35)), "The due task did not complete: " + id);
        var state = scheduler.state(id);
        require(!state.output().isBlank() && !scheduler.requiresReview(id), state.status());
    }

    private static ScheduledTasks scheduler(Path store, Map<String, ConnectionProfile> profiles, Map<String, String> secrets) {
        return new ScheduledTasks(store, profiles::get, key -> secrets.containsKey(key) ? secrets.get(key).toCharArray() : null,
                ignored -> {}, false);
    }

    private static ConnectionProfile profile(DatabaseType type, int port, String driver, String id, String user,
                                             boolean readOnly) {
        String url = type.buildUrl("127.0.0.1", port, "") + (type == DatabaseType.MYSQL ? "?sslMode=REQUIRED" : "");
        return new ConnectionProfile(id, id, type, "127.0.0.1", port, "", user, url, type.driverClass(), driver, readOnly);
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
}
