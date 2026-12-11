package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import com.nexodb.util.DataExporter;
import java.awt.EventQueue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Measures export and paging using only disposable databases checked against their launcher. */
public final class NativeQueryStreamingTest {
    private static final String TABLE = "adisdb_paging";
    private static final String PAGE = "SELECT id,label FROM " + TABLE + " ORDER BY id";
    private static final String DATA = "a".repeat(2048);
    private static final int ROWS = 100_003;
    private static final int SIZE = 251;
    private static final int DEEP = 95_000;
    private static final int SAMPLES = 20;

    public static void main(String[] args) throws Exception {
        if (args[0].equals("embedded")) {
            Path fixture = Files.createTempDirectory("adisdb-paging-");
            try {
                verifyEmbedded(fixture, Path.of(args[1]).toRealPath(), Path.of(args[2]).toRealPath());
            } finally {
                try (var files = Files.walk(fixture)) {
                    for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
            return;
        }
        int port = Integer.parseInt(args[0]);
        if (port <= 1024 || List.of(1433, 1521, 3306, 3307, 5432).contains(port))
            throw new IllegalArgumentException("Expected a disposable database port");
        Path driver = Path.of(args[2]).toRealPath();
        if (args.length == 3) verifyPostgres(port, driver, Path.of(args[1]).toRealPath());
        else if (args[3].equals("sqlserver")) verifySqlServer(port, driver, args[1], Path.of(args[4]).toRealPath());
        else if (args[3].equals("oracle")) verifyOracle(port, driver, args[1], Path.of(args[4]).toRealPath());
        else verifyMysqlFamily(port, driver, Path.of(args[1]).toRealPath(), args[3]);
    }

    private static void verifyPostgres(int port, Path driver, Path fixture) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-pg"), "Incorrect PostgreSQL fixture folder");
        var engine = DatabaseType.POSTGRESQL;
        String url = engine.buildUrl("127.0.0.1", port, "postgres") + "?sslmode=require";
        String secret = java.util.UUID.randomUUID().toString();
        try (var owner = connect(engine, port, "postgres", "qa", url, driver, secret("ADISDB_NATIVE_QA_PASSWORD"), false)) {
            require(Files.isSameFile(fixture.resolve("data"), Path.of(scalar(owner, "SHOW data_directory"))),
                    "Incorrect PostgreSQL data directory");
            seed(owner);
            sql(owner, "CREATE ROLE adisdb_page_reader LOGIN PASSWORD '" + secret + "'",
                    "GRANT SELECT ON " + TABLE + " TO adisdb_page_reader");
            try (var reader = connect(engine, port, "postgres", "adisdb_page_reader", url, driver, secret, true)) {
                verify(owner, reader, fixture, TABLE, "REPEAT(label, 2048)");
                reader.setAutoCommit(false);
                checkStream(reader, TABLE, "REPEAT(label, 2048)", 9);
                require(!reader.getAutoCommit(), "Export closed the caller's PostgreSQL transaction");
                reader.rollback();
                reader.setAutoCommit(true);
                sql(owner, "BEGIN", "INSERT INTO " + TABLE + " VALUES (" + (ROWS + 1) + ", 'a')");
                try {
                    checkStream(owner, TABLE, "REPEAT(label, 2048)", 9);
                    require(ManagedConnection.hasActiveTransaction(owner.connection())
                            && owner.countRows(PAGE, List.of(), 10) == ROWS + 1L
                            && reader.countRows(PAGE, List.of(), 10) == ROWS,
                            "Export closed an explicit SQL transaction or exposed its pending row");
                } finally {
                    sql(owner, "ROLLBACK");
                }
                require(reader.countRows(PAGE, List.of(), 10) == ROWS, "Rollback failed to undo the pending row");
                System.out.println("PostgreSQL export preserved JDBC and explicit SQL transactions");
            }
        }
    }

    private static void verifyMysqlFamily(int port, Path driver, Path fixture, String product) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-maria-editor-"), "Incorrect MySQL fixture folder");
        var engine = switch (product) {
            case "mysql" -> DatabaseType.MYSQL;
            case "mariadb" -> DatabaseType.MARIADB;
            default -> throw new IllegalArgumentException("Unknown fixture engine");
        };
        String ownerUser = engine == DatabaseType.MYSQL ? "adisdb_fixture" : "root";
        String url = engine.buildUrl("127.0.0.1", port, "adisdb_sync");
        if (engine == DatabaseType.MYSQL) url += "?sslMode=REQUIRED";
        try (var owner = connect(engine, port, "", ownerUser, url.replace("/adisdb_sync", "/"), driver,
                secret("ADISDB_MARIA_EDITOR_PASSWORD"), false)) {
            require(Files.isSameFile(fixture.resolve("data"), Path.of(scalar(owner, "SELECT @@datadir"))),
                    "Incorrect MySQL data directory");
            sql(owner, "CREATE DATABASE adisdb_sync");
            owner.connection().setCatalog("adisdb_sync");
            seed(owner);
            try (var reader = connect(engine, port, "adisdb_sync", "adisdb_backup_reader", url, driver,
                    secret("ADISDB_NATIVE_BACKUP_READER_PASSWORD"), true)) {
                verify(owner, reader, fixture, TABLE, "REPEAT(label, 2048)");
            }
            if (engine == DatabaseType.MYSQL) {
                // A custom JDBC URL can disable Connector/J's server-side cursor.
                try (var reader = connect(engine, port, "adisdb_sync", "adisdb_backup_reader",
                        url + "&useCursorFetch=false", driver, secret("ADISDB_NATIVE_BACKUP_READER_PASSWORD"), true)) {
                    checkStream(reader, TABLE, "REPEAT(label, 2048)", ROWS);
                    System.out.println("Connector/J custom URL with useCursorFetch=false: all rows verified");
                }
            }
        }
    }

    private static void verifySqlServer(int port, Path driver, String token, Path fixture) throws Exception {
        require(token.matches("[0-9a-f]{32}") && fixture.getFileName().toString().matches("AdisDBDiagram[0-9a-f]{12}"),
                "Incorrect LocalDB fixture");
        var engine = DatabaseType.SQLSERVER;
        String db = "adisdb_diagram";
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + db + ";encrypt=false;loginTimeout=8";
        try (var owner = connect(engine, port, db, "", url, driver, "", false);
             var reader = connect(engine, port, db, "", url, driver, "", true)) {
            require(token.equals(scalar(owner, "SELECT token FROM master.dbo.adisdb_checkpoint_marker"))
                    && "4".equals(scalar(owner, "SELECT SERVERPROPERTY('EngineEdition')")), "Wrong LocalDB instance");
            seed(owner);
            sql(owner, "CREATE USER adisdb_page_reader WITHOUT LOGIN", "GRANT SELECT ON " + TABLE + " TO adisdb_page_reader");
            sql(reader, "EXECUTE AS USER = 'adisdb_page_reader'");
            try {
                require("adisdb_page_reader".equals(scalar(reader, "SELECT USER_NAME()")), "Reader impersonation failed");
                verify(owner, reader, fixture, TABLE, "REPLICATE(label, 2048)");
            } finally {
                sql(reader, "REVERT");
            }
        }
    }

    private static void verifyOracle(int port, Path driver, String token, Path fixture) throws Exception {
        require(token.matches("[0-9a-f]{32}") && fixture.getFileName().toString().startsWith("adisdb-paging-"),
                "Incorrect Oracle fixture");
        var engine = DatabaseType.ORACLE;
        String url = engine.buildUrl("127.0.0.1", port, "FREEPDB1");
        try (var owner = connect(engine, port, "FREEPDB1", "ADISDB_PAGING", url, driver,
                secret("ADISDB_PAGING_OWNER"), false);
             var reader = connect(engine, port, "FREEPDB1", "ADISDB_PAGE_READER", url, driver,
                     secret("ADISDB_PAGING_READER"), true)) {
            require(token.equals(scalar(owner, "SELECT token FROM fixture_marker")), "Wrong Oracle fixture");
            seed(owner);
            sql(owner, "GRANT SELECT ON " + TABLE + " TO ADISDB_PAGE_READER");
            verify(owner, reader, fixture, "ADISDB_PAGING." + TABLE, "RPAD(label, 2048, label)");
        }
    }

    private static void verifyEmbedded(Path fixture, Path h2, Path sqlite) throws Exception {
        System.setProperty("h2.bindAddress", "127.0.0.1");
        // JdbcSession loads driver classes separately, so both accounts use a shared loopback H2 server.
        var serverType = Class.forName("org.h2.tools.Server");
        Object server = serverType.getMethod("createTcpServer", String[].class).invoke(null,
                (Object) new String[]{"-tcpPort", "0", "-baseDir", fixture.toString(), "-ifNotExists"});
        serverType.getMethod("start").invoke(server);
        try {
            int port = (int) serverType.getMethod("getPort").invoke(server);
            String h2Url = "jdbc:h2:tcp://127.0.0.1:" + port + "/./paging";
            try (var owner = connect(DatabaseType.H2, port, "", "sa", h2Url, h2, "", false)) {
                sql(owner, "SET MAX_MEMORY_ROWS 500");
                seed(owner);
                sql(owner, "CREATE USER adisdb_page_reader PASSWORD 'local-reader'",
                        "GRANT SELECT ON " + TABLE + " TO adisdb_page_reader");
                try (var reader = connect(DatabaseType.H2, port, "", "adisdb_page_reader", h2Url, h2, "local-reader", true)) {
                    verify(owner, reader, fixture, TABLE, "REPEAT(label, 2048)");
                }
            }
        } finally {
            serverType.getMethod("stop").invoke(server);
        }
        Path file = Files.createFile(fixture.resolve("paging.sqlite"));
        try (var owner = connect(DatabaseType.SQLITE, 0, file.toString(), "", "jdbc:sqlite:" + file, sqlite, "", false);
             var reader = connect(DatabaseType.SQLITE, 0, file.toString(), "", "jdbc:sqlite:" + file, sqlite, "", true)) {
            seed(owner);
            verify(owner, reader, fixture, TABLE, "printf('%.*c', 2048, label)");
        }
    }

    private static void seed(JdbcSession owner) throws Exception {
        sql(owner, "CREATE TABLE " + TABLE + "(id INTEGER PRIMARY KEY, label VARCHAR(12) NOT NULL)");
        owner.setAutoCommit(false);
        try (var insert = owner.connection().prepareStatement("INSERT INTO " + TABLE + " VALUES (?, 'a')")) {
            for (int id = 1; id <= ROWS; id++) {
                insert.setInt(1, id);
                insert.addBatch();
                if (id % 500 == 0) insert.executeBatch();
            }
            insert.executeBatch();
            owner.commit();
        } finally {
            owner.rollback();
            owner.setAutoCommit(true);
        }
    }

    private static void verify(JdbcSession owner, JdbcSession reader, Path fixture, String table, String payload)
            throws Exception {
        String query = PAGE.replace(TABLE, table);
        var order = List.of(new QueryPaging.Order(0, false));
        var metadata = reader.connection().getMetaData();
        var first = reader.executePage(query, SIZE, 0);
        checkPage(first, 1, SIZE, true);
        require(reader.profile().readOnly(), "Fixture reader profile is writable");
        double[] firstMs = new double[SAMPLES], offsetMs = new double[SAMPLES], seekMs = new double[SAMPLES];
        var firstHeap = new AtomicLong();
        var offsetHeap = new AtomicLong();
        var seekHeap = new AtomicLong();
        var peak = new AtomicLong();
        var activePageHeap = new AtomicReference<AtomicLong>();
        var sampler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        sampler.scheduleAtFixedRate(() -> {
            var pageHeap = activePageHeap.get();
            long used = usedHeap();
            peak.accumulateAndGet(used, Math::max);
            if (pageHeap != null) pageHeap.accumulateAndGet(used, Math::max);
        }, 0, 5, TimeUnit.MILLISECONDS);
        try {
            for (int i = -3; i < SAMPLES; i++) {
                double a = timedPage(() -> reader.executePage(query, SIZE, 0), 1, activePageHeap, firstHeap);
                double b = timedPage(() -> reader.executePage(query, SIZE, DEEP), DEEP + 1, activePageHeap, offsetHeap);
                double c = timedPage(() -> reader.executeSeekPage(query, List.of(), SIZE, first.columns(), order, List.of(DEEP)),
                        DEEP + 1, activePageHeap, seekHeap);
                if (i >= 0) { firstMs[i] = a; offsetMs[i] = b; seekMs[i] = c; }
            }
            sql(owner, "INSERT INTO " + TABLE + " VALUES (0, 'a')");
            try {
                checkPage(reader.executeSeekPage(query, List.of(), SIZE, first.columns(), order, List.of(SIZE)), SIZE + 1, SIZE, true);
                checkPage(reader.executeSeekPage(query, List.of(), SIZE, first.columns(), order, List.of(100_000)), 100_001, 3, false);
                require(reader.countRows(query, List.of(), 10) == ROWS + 1L, "Incorrect count after concurrent insert");
            } finally {
                sql(owner, "DELETE FROM " + TABLE + " WHERE id=0");
            }
            long start = System.nanoTime();
            checkStream(reader, table, payload, ROWS);
            double streamMs = elapsed(start);
            double cancelMs = verifyCancellation(reader, fixture, table, payload);
            require(reader.getAutoCommit() && reader.countRows(query, List.of(), 10) == ROWS,
                    "Export failed to restore the reader or changed its rows");
            System.out.printf(Locale.ROOT, "%s / JDBC %s / %s / %d vCPU / Java %s / %d MiB%n",
                    metadata.getDatabaseProductVersion(), metadata.getDriverVersion(), System.getProperty("os.name"),
                    Runtime.getRuntime().availableProcessors(), System.getProperty("java.version"),
                    Runtime.getRuntime().maxMemory() / (1 << 20));
            System.out.printf(Locale.ROOT, "rows=%d bytes=%d p95_first_ms=%.2f p95_offset_ms=%.2f p95_seek_ms=%.2f "
                            + "stream_ms=%.2f peak_heap_mib=%.2f cancel_ms=%.2f%n", ROWS, (long) ROWS * DATA.length(),
                    percentile(firstMs), percentile(offsetMs), percentile(seekMs), streamMs, peak.get() / 1048576.0, cancelMs);
            System.out.printf(Locale.ROOT, "peak_first_mib=%.2f peak_offset_mib=%.2f peak_seek_mib=%.2f%n",
                    firstHeap.get() / 1048576.0, offsetHeap.get() / 1048576.0, seekHeap.get() / 1048576.0);
        } finally {
            sampler.shutdownNow();
        }
    }

    private static void checkStream(JdbcSession reader, String table, String payload, int limit) throws Exception {
        String query = "SELECT id, " + payload + " AS payload FROM " + table + " ORDER BY id";
        var progress = new AtomicLong();
        var consumed = new AtomicLong();
        long exported = reader.streamResult(query, List.of(), limit == ROWS ? Long.MAX_VALUE : limit, new JdbcSession.ResultStream() {
            @Override public void start(List<String> columns, List<Integer> types) {
                require(columns.size() == 2, "Export lost metadata");
            }
            @Override public void row(List<Object> row) {
                require(((Number) row.get(0)).longValue() == consumed.incrementAndGet() && DATA.equals(row.get(1)),
                        "Export changed a key or payload");
            }
        }, progress::set);
        require(exported == limit && consumed.get() == limit && progress.get() == limit, "Export row count changed");
    }

    private static double verifyCancellation(JdbcSession reader, Path fixture, String table, String payload) throws Exception {
        Path existing = fixture.resolve("cancelled-export.csv");
        Files.writeString(existing, "original");
        var entered = new CountDownLatch(1);
        var waitForCancel = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        var worker = new Thread(() -> {
            try {
                DataExporter.writeStreaming(existing, DataExporter.Format.CSV, "", writer ->
                        reader.streamResult("SELECT id, " + payload + " FROM " + table + " ORDER BY id", List.of(), 500,
                                new JdbcSession.ResultStream() {
                                    @Override public void start(List<String> columns, List<Integer> types) throws Exception {
                                        writer.start(columns);
                                    }
                                    @Override public void row(List<Object> row) throws Exception {
                                        writer.row(row);
                                        entered.countDown();
                                        waitForCancel.await();
                                    }
                                }, null));
            } catch (Throwable error) {
                failure.set(error);
            }
        }, "native-streaming-cancel");
        worker.setDaemon(true);
        worker.start();
        try {
            require(entered.await(15, TimeUnit.SECONDS), "Export did not reach the consumer: " + failure.get());
            var heartbeat = new CountDownLatch(1);
            EventQueue.invokeLater(heartbeat::countDown);
            require(heartbeat.await(2, TimeUnit.SECONDS), "Export blocked the desktop event queue");
            long start = System.nanoTime();
            worker.interrupt();
            worker.join(10_000);
            require(!worker.isAlive() && failure.get() instanceof InterruptedException,
                    "Cancellation did not finish cleanly: " + failure.get());
            require("original".equals(Files.readString(existing)), "Cancelled export replaced the previous file");
            try (var entries = Files.list(fixture)) {
                require(entries.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")), "Export left a temporary file");
            }
            return elapsed(start);
        } finally {
            waitForCancel.countDown();
            Files.deleteIfExists(existing);
        }
    }

    @FunctionalInterface private interface Page { QueryResult read() throws Exception; }

    private static double timedPage(Page page, int first, AtomicReference<AtomicLong> scope, AtomicLong heap) throws Exception {
        scope.set(heap);
        heap.accumulateAndGet(usedHeap(), Math::max);
        QueryResult rows;
        double time;
        try {
            long start = System.nanoTime();
            rows = page.read();
            time = elapsed(start);
        } finally {
            heap.accumulateAndGet(usedHeap(), Math::max);
            scope.set(null);
        }
        checkPage(rows, first, SIZE, true);
        return time;
    }

    private static void checkPage(QueryResult result, int first, int size, boolean truncated) {
        require(result.rows().size() == size && result.truncated() == truncated, "Incorrect page size or continuation flag");
        for (int i = 0; i < size; i++)
            require(((Number) result.rows().get(i).get(0)).intValue() == first + i
                    && "a".equals(result.rows().get(i).get(1)), "Page lost or reordered a row");
    }

    private static JdbcSession connect(DatabaseType engine, int port, String db, String user, String url, Path driver,
                                       String password, boolean readOnly) throws Exception {
        var profile = new ConnectionProfile("", "Paging fixture", engine, "127.0.0.1", port, db, user, url,
                engine.driverClass(), driver.toRealPath().toString(),
                engine == DatabaseType.SQLSERVER ? AuthenticationMode.WINDOWS : AuthenticationMode.DATABASE,
                SshConfig.disabled(), readOnly);
        return JdbcSession.open(profile, password.toCharArray());
    }

    private static void sql(JdbcSession session, String... commands) throws Exception {
        try (var statement = session.connection().createStatement()) {
            for (String command : commands) statement.execute(command);
        }
    }

    private static String scalar(JdbcSession session, String query) throws Exception {
        return StoredObjectService.scalar(session.connection(), query);
    }

    private static double elapsed(long start) { return (System.nanoTime() - start) / 1_000_000.0; }

    private static long usedHeap() {
        var runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static double percentile(double[] measures) {
        Arrays.sort(measures);
        return measures[(int) Math.ceil(measures.length * 0.95) - 1];
    }

    private static String secret(String name) {
        String value = System.getenv(name);
        require(value != null && !value.isBlank(), "Missing fixture credential " + name);
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
