package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class SqliteScheduledAccessTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-sqlite-scheduled-");
        try {
            if (args.length == 0 || "--permissions".equals(args[0])) verifyPermissions(Files.createDirectory(root.resolve("permissions")));
            if (args.length == 0 || "--replacement".equals(args[0])) verifyReplacement(Files.createDirectory(root.resolve("replacement")));
        } finally {
            try (var files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void verifyPermissions(Path root) throws Exception {
        var from = profile(root, "source");
        var to = profile(root, "target");
        initialize(from, true);
        initialize(to, false);
        var batch = recipe(from, to, RelatedMigrationRecipe.Mode.CHECKPOINTED);
        Path journal = root.resolve("checkpoint");
        try (var reader = open(from); var writer = open(to)) {
            System.out.println("SQLITE_NATIVE: " + writer.connection().getMetaData().getDatabaseProductVersion());
            String approved = ScheduledMigration.inspect(batch, reader, writer).scope();
            execute(writer, "PRAGMA query_only = ON");
            var starts = new AtomicInteger();
            try {
                ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(),
                        report -> starts.incrementAndGet());
                throw new AssertionError("SQLite wrote through PRAGMA query_only");
            } catch (SQLException failure) {
                System.out.println("SQLITE_QUERY_ONLY: starts=" + starts.get() + " journal=" + Files.exists(journal)
                        + " state=" + failure.getSQLState());
                require(failure instanceof ScheduledMigration.ReviewChanged && starts.get() == 0
                        && !Files.exists(journal), "SQLite opened the journal on a read-only session");
            }
            var compare = recipe(from, to, RelatedMigrationRecipe.Mode.COMPARE);
            var diff = ScheduledMigration.run(compare, reader, writer, ScheduledMigration.inspect(compare, reader, writer).scope(),
                    journal, new SqlTransferControl(), path -> { throw new AssertionError("COMPARE began writing"); });
            require(Long.valueOf(4).equals(diff.report().get("missing")), diff.report().toString());
        }
        var empty = profile(root, "empty");
        try (var reader = open(from); var writer = open(empty)) {
            var create = recipe(from, empty, RelatedMigrationRecipe.Mode.CREATE);
            String creation = ScheduledMigration.inspect(create, reader, writer).scope();
            execute(writer, "PRAGMA query_only = ON");
            try {
                ScheduledMigration.run(create, reader, writer, creation, root, new SqlTransferControl(),
                        report -> { throw new AssertionError("CREATE began writing on a restricted session"); });
                throw new AssertionError("SQLite accepted CREATE on a read-only session");
            } catch (ScheduledMigration.ReviewChanged denied) {
                require(denied.getMessage().contains("escritura"), denied.getMessage());
            }
            System.out.println("SQLITE_CREATE: query_only stopped the approved operation before the first DDL statement");
        }
        Path file = Path.of(to.database());
        String approved;
        try (var reader = open(from); var writer = open(to)) {
            approved = ScheduledMigration.inspect(batch, reader, writer).scope();
        }
        var dos = Files.getFileAttributeView(file, java.nio.file.attribute.DosFileAttributeView.class);
        var posix = Files.getFileAttributeView(file, java.nio.file.attribute.PosixFileAttributeView.class);
        boolean dosReadOnly = dos != null && posix == null;
        var previous = posix == null ? null : posix.readAttributes().permissions();
        try (var reader = open(from); var writer = open(to)) {
            if (dosReadOnly) dos.setReadOnly(true);
            else if (posix != null) posix.setPermissions(java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ));
            if (Files.isWritable(file)) {
                require(!Boolean.getBoolean("adisdb.sqlite.qa.requireFileRestrictions"),
                        "Run the file-permission fixture as a standard user");
                System.out.println("SQLITE_FILE_PERMISSIONS_SKIPPED: this account can still write the restricted file");
            } else {
                var starts = new AtomicInteger();
                try {
                    ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(),
                            report -> starts.incrementAndGet());
                    throw new AssertionError("SQLite accepted revoked file write access");
                } catch (ScheduledMigration.ReviewChanged denied) {
                    require(starts.get() == 0 && !Files.exists(journal), denied.getMessage());
                }
                System.out.println("SQLITE_FILE_PERMISSIONS: write access revoked before checkpoint; comparison still available");
            }
            var compare = recipe(from, to, RelatedMigrationRecipe.Mode.COMPARE);
            require(ScheduledMigration.inspect(compare, reader, writer).plan().tables().size() == 2, "Read-only comparison failed");
        } finally {
            if (dosReadOnly) dos.setReadOnly(false);
            else if (posix != null) posix.setPermissions(previous);
        }
        try (var reader = open(from); var writer = open(to)) {
            var result = ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(), ignored -> {});
            require(Long.valueOf(4).equals(result.report().get("inserted")), result.report().toString());
            require(relatedRows(writer) == 2, "SQLite lost referenced rows");
        }
        try (var reader = open(from); var writer = open(to)) {
            var replay = ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(), ignored -> {});
            require(Long.valueOf(0).equals(replay.report().get("inserted")), replay.report().toString());
        }
        System.out.println("SQLITE_RESUMED: four rows, two foreign-key matches, zero duplicate rows");
    }

    private static void verifyReplacement(Path root) throws Exception {
        var from = profile(root, "source");
        var to = profile(root, "target");
        initialize(from, true);
        initialize(to, false);
        var batch = recipe(from, to, RelatedMigrationRecipe.Mode.CHECKPOINTED);
        Path journal = root.resolve("checkpoint");
        Path config = root.resolve("scheduled.properties");
        Path saved = root.resolve("migration.json");
        batch.save(saved);
        Path output = Files.createDirectory(root.resolve("scheduled-output"));
        var task = new ScheduledTasks.Task("sqlite-approved-file", "SQLite approved file", from.id(), "main",
                ScheduledTasks.Kind.MIGRATION, saved.toString(), com.nexodb.util.SqlFiles.diskHash(saved),
                output.toString(), 60, Instant.now().minusSeconds(1), true);
        var profiles = Map.of(from.id(), from, to.id(), to);
        try (var scheduler = new ScheduledTasks(config, profiles::get, id -> null, ignored -> {}, false)) {
            scheduler.putMigration(task, scheduler.reviewMigration(task, new char[0], new char[0]));
        }
        String approved;
        Path previous;
        try (var reader = open(from); var writer = open(to)) {
            approved = ScheduledMigration.inspect(batch, reader, writer).scope();
            var startedReport = new java.util.concurrent.atomic.AtomicReference<Path>();
            try {
                ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(), report -> {
                    startedReport.set(report);
                    throw new java.io.IOException("Synthetic stop before copying any rows");
                });
                throw new AssertionError("The synthetic stop was ignored");
            } catch (SQLException stopped) {
                previous = startedReport.get();
                require(previous != null && Files.isRegularFile(previous), stopped.getMessage());
            }
        }
        String oldReport = Files.readString(previous);
        Path destinationFile = Path.of(to.database());
        Path replacementFile = root.resolve("replacement.sqlite");
        Path original = root.resolve("original.sqlite");
        Files.copy(destinationFile, replacementFile, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
        require(Files.mismatch(destinationFile, replacementFile) == -1, "Expected a byte-for-byte replacement");
        Files.move(destinationFile, original);
        Files.move(replacementFile, destinationFile);
        try (var scheduler = new ScheduledTasks(config, profiles::get, id -> null, ignored -> {}, false)) {
            var run = scheduler.runWithResult(task.id()).get(25, TimeUnit.SECONDS);
            require(scheduler.awaitIdle(Duration.ofSeconds(25)), "SQLite scheduler did not report completion");
            require(run.outcome() == ScheduledTasks.RunOutcome.REVIEW_REQUIRED && scheduler.requiresReview(task.id()),
                    scheduler.state(task.id()).status());
        }
        try (var scheduler = new ScheduledTasks(config, profiles::get, id -> null, ignored -> {}, false)) {
            require(scheduler.requiresReview(task.id()) && !scheduler.runNow(task.id()) && scheduler.runDue() == 0,
                    "Restart lost the review requirement for a replaced SQLite file");
        }
        System.out.println("SQLITE_PERSISTED_REVIEW: replacement stopped the saved task and the review survived restart");
        try (var reader = open(from); var writer = open(to)) {
            var starts = new AtomicInteger();
            try {
                var result = ScheduledMigration.run(batch, reader, writer, approved, journal, new SqlTransferControl(),
                        report -> starts.incrementAndGet());
                System.out.println("SQLITE_REPLACED_FILE_BASELINE: writes=" + starts.get()
                        + " rows=" + result.report().get("inserted"));
                throw new AssertionError("SQLite reused approval for another file at the same path");
            } catch (ScheduledMigration.ReviewChanged denied) {
                require(starts.get() == 0 && relatedRows(writer) == 0, denied.getMessage());
            }
            var replacementApproval = ScheduledMigration.inspect(batch, reader, writer).scope();
            var written = ScheduledMigration.run(batch, reader, writer, replacementApproval, journal,
                    new SqlTransferControl(), path -> starts.incrementAndGet());
            require(Long.valueOf(4).equals(written.report().get("inserted")) && starts.get() == 1, written.report().toString());
            require(!previous.equals(Path.of((String) written.report().get("checkpoint"))), "SQLite reused another file's checkpoint");
            require(Files.readString(previous).equals(oldReport), "SQLite changed the previous file's checkpoint");
            require(relatedRows(writer) == 2, "Replacement lost a foreign key match");
        }
        require(Files.mismatch(original, destinationFile) != -1, "The approved import did not reach the replacement");
        System.out.println("SQLITE_REPLACED_FILE: byte-identical replacement rejected; fresh approval uses its own checkpoint");
    }

    private static ConnectionProfile profile(Path root, String id) throws Exception {
        Path file = Files.createFile(root.resolve(id + ".sqlite"));
        String driver = Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar")).toAbsolutePath().toString();
        return new ConnectionProfile(id, id, DatabaseType.SQLITE, "", 0, file.toString(), "",
                "jdbc:sqlite:" + file, DatabaseType.SQLITE.driverClass(), driver, false);
    }

    private static JdbcSession open(ConnectionProfile profile) throws Exception {
        return JdbcSession.open(profile, new char[0]);
    }

    private static RelatedMigrationRecipe recipe(ConnectionProfile from, ConnectionProfile to, RelatedMigrationRecipe.Mode mode) {
        return new RelatedMigrationRecipe(from.id(), new RelatedTablePlan.Table(null, null, "INVOICE"),
                to.id(), "main", false, mode, List.of());
    }

    private static void initialize(ConnectionProfile profile, boolean withRows) throws Exception {
        try (var session = open(profile)) {
            execute(session, "CREATE TABLE CUSTOMER(ID INT PRIMARY KEY)");
            execute(session, "CREATE TABLE INVOICE(ID INT PRIMARY KEY, CUSTOMER_ID INT REFERENCES CUSTOMER(ID))");
            if (withRows) {
                execute(session, "INSERT INTO CUSTOMER VALUES (1), (2)");
                execute(session, "INSERT INTO INVOICE VALUES (10,1), (20,2)");
            }
        }
    }

    private static long relatedRows(JdbcSession session) throws SQLException {
        try (var sql = session.connection().createStatement();
             var rows = sql.executeQuery("SELECT COUNT(*) FROM INVOICE i JOIN CUSTOMER c ON i.CUSTOMER_ID=c.ID")) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void execute(JdbcSession session, String sql) throws SQLException {
        try (var statement = session.connection().createStatement()) { statement.execute(sql); }
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
