package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.AdisDbCli;
import com.nexodb.util.Json;
import com.nexodb.util.ProfileStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;

public final class BackupCliTest {
    private record Result(int exit, String out, String err) {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        System.setProperty("adisdb.h2.driver", Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString());
        Path root = Files.createTempDirectory("adisdb-backup-cli-");
        try {
            verify(DatabaseType.H2, Files.createDirectory(root.resolve("h2")), "PUBLIC");
            if (!System.getProperty("adisdb.sqlite.driver", "").isBlank()) {
                verify(DatabaseType.SQLITE, Files.createDirectory(root.resolve("sqlite")), "main");
            }
            System.out.println("BackupCliTest: OK (scoped backup, portable restore, overwrite guard, checksum and private output)");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void verify(DatabaseType engine, Path root, String context) throws Exception {
        var source = profile(engine, root, "source");
        new ProfileStore().save(source);
        try (var session = JdbcSession.open(source, new char[0]); var sql = session.connection().createStatement()) {
            sql.execute("CREATE TABLE ITEMS(ID INT PRIMARY KEY, LABEL VARCHAR(40), PAYLOAD VARBINARY(16), QTY INT CHECK(QTY >= 0))");
            sql.execute("INSERT INTO ITEMS VALUES (1, 'Café de prueba', X'00FF', 3)");
        }
        Path folder = root.resolve("copia íntegra");
        var created = cli("backup", "create", source.name(), context, folder.toString());
        if (created.exit() != 0) throw new AssertionError(created.err());
        var createdJson = Json.object(created.out());
        equal(true, createdJson.get("success"));
        equal(engine.name(), createdJson.get("engine"));
        equal("1", createdJson.get("rows").toString());
        if (created.out().contains("Café de prueba") || created.out().contains(source.jdbcUrl()))
            throw new AssertionError("CLI output disclosed backup data or the JDBC URL");

        Path backup = folder.resolve("backup.sql");
        String originalHash = BackupCatalog.sha256(backup);
        equal(originalHash, createdJson.get("sha256"));
        equal(1, cli("backup", "create", source.id(), context, folder.toString()).exit());
        equal(originalHash, BackupCatalog.sha256(backup));
        var check = cli("backup", "verify", backup.toString());
        equal(0, check.exit());
        equal(true, Json.object(check.out()).get("valid"));
        var rehearsal = cli("backup", "rehearse", backup.toString());
        if (rehearsal.exit() != 0) throw new AssertionError(rehearsal.err() + rehearsal.out());
        var evidence = Json.object(rehearsal.out());
        equal(true, evidence.get("success"));
        equal("1", evidence.get("restoredRows").toString());
        equal(engine.name(), evidence.get("engine"));
        if (rehearsal.out().contains("Café de prueba") || rehearsal.out().contains(source.jdbcUrl())) {
            throw new AssertionError("Rehearsal output disclosed backed-up data or connection details");
        }
        Path manifest = BackupCatalog.manifest(backup);
        var originalManifest = Files.readAllBytes(manifest);
        var alteredDescription = com.nexodb.util.AtomicProperties.read(manifest);
        alteredDescription.setProperty("rows", "99");
        com.nexodb.util.AtomicProperties.write(manifest, alteredDescription);
        var mismatch = cli("backup", "rehearse", backup.toString());
        equal(1, mismatch.exit());
        equal(false, Json.object(mismatch.out()).get("success"));
        Files.write(manifest, originalManifest);

        var destination = profile(engine, root, "restored");
        try (var session = JdbcSession.open(destination, new char[0])) {
            var analysis = SqlImportService.analyze(backup, engine, new SqlTransferControl());
            PortableBackupService.restore(session.connection(), engine, analysis, new SqlTransferControl(), progress -> {});
            try (var statement = session.connection().createStatement();
                 var rows = statement.executeQuery("SELECT LABEL, PAYLOAD, QTY FROM ITEMS")) {
                equal(true, rows.next());
                equal("Café de prueba", rows.getString(1));
                equal("00ff", java.util.HexFormat.of().formatHex(rows.getBytes(2)));
                equal(3, rows.getInt(3));
                equal(false, rows.next());
            }
            try (var statement = session.connection().createStatement()) {
                statement.execute("INSERT INTO ITEMS(ID,QTY) VALUES (2,-1)");
                throw new AssertionError("Se perdió la restricción CHECK");
            } catch (java.sql.SQLException expected) {
                equal(engine == DatabaseType.H2 ? 23513 : 19, expected.getErrorCode());
            }
        }
        Files.writeString(backup, "\n-- cambio", java.nio.file.StandardOpenOption.APPEND);
        var altered = cli("backup", "verify", backup.toString());
        equal(1, altered.exit());
        equal(false, Json.object(altered.out()).get("valid"));
        equal(1, cli("backup", "rehearse", backup.toString()).exit());
        Path nonportable = root.resolve("nonportable.sql");
        Files.writeString(nonportable, "-- Format: portable-v2\n-- Engine: " + engine + "\n"
                + (engine == DatabaseType.SQLITE ? "ATTACH DATABASE ':memory:' AS extra;" : "CALL 1;"));
        BackupCatalog.record(nonportable, "fixture", "fixture", engine, context, 0);
        var unexpected = cli("backup", "rehearse", nonportable.toString());
        equal(1, unexpected.exit());
        if (!unexpected.err().contains("sentencia ajena al respaldo portátil")) throw new AssertionError(unexpected.err());
        if (engine == DatabaseType.SQLITE) {
            Path orphan = root.resolve("orphan.sql");
            Files.writeString(orphan, """
                    -- Format: portable-v2
                    -- Engine: SQLite
                    CREATE TABLE PARENT (ID INTEGER PRIMARY KEY);
                    CREATE TABLE CHILD (ID INTEGER PRIMARY KEY, PARENT_ID INTEGER REFERENCES PARENT(ID));
                    INSERT INTO CHILD VALUES (1, 99);
                    """);
            BackupCatalog.record(orphan, "fixture", "fixture", engine, context, 1);
            var violation = cli("backup", "rehearse", orphan.toString());
            equal(1, violation.exit());
            if (!violation.err().contains("referencias sin padre")) throw new AssertionError(violation.err());
        }
        Path badScope = root.resolve("bad-scope");
        equal(1, cli("backup", "create", source.id(), "NO_SUCH_CONTEXT", badScope.toString()).exit());
        equal(false, Files.exists(badScope));
        try (var files = Files.list(root)) {
            equal(false, files.anyMatch(path -> path.getFileName().toString().startsWith(".adisdb-backup-")));
        }
    }

    private static ConnectionProfile profile(DatabaseType type, Path root, String name) throws Exception {
        String id = type.name() + "-" + name;
        if (type == DatabaseType.SQLITE) {
            Path sqlite = Files.createFile(root.resolve(name + ".sqlite"));
            return new ConnectionProfile(id, id, type, "", 0, sqlite.toString(), "", "jdbc:sqlite:" + sqlite,
                    type.driverClass(), System.getProperty("adisdb.sqlite.driver"), false);
        }
        Path h2 = root.resolve(name + "-db");
        String jar = System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar");
        return new ConnectionProfile(id, id, type, "", 0, "PUBLIC", "sa", "jdbc:h2:file:" + h2,
                type.driverClass(), Path.of(jar).toAbsolutePath().toString(), false);
    }

    private static Result cli(String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int exit = AdisDbCli.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Result(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
