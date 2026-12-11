package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** A common catalog and transfer workload for the disposable PostgreSQL and MySQL-family launchers. */
public final class NativePerformanceBaseline {
    private static final String NAMESPACE = "adisdb_sync";
    private static final String ACCOUNT = "adisdb_bench";
    private static final String LABEL = "AdisDB · Ñ";
    private static final int ROWS = 5_001;
    private static final int COLUMNS = 12;
    private static final int[] SIZES = {100, 500, 1_000, 5_000};
    private static final String FIELDS = IntStream.range(0, COLUMNS)
            .mapToObj(index -> "field_" + index + " VARCHAR(32)").collect(Collectors.joining(", "));

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        Path driver = Path.of(args[2]).toRealPath();
        DatabaseType engine = DatabaseType.valueOf(args[3].toUpperCase(Locale.ROOT));
        String mode = args.length == 6 ? args[5] : "full";
        boolean cancelOnly = mode.equals("cancel");
        boolean catalogOnly = mode.startsWith("catalog-");
        boolean pg = engine == DatabaseType.POSTGRESQL;
        String prefix = pg ? "adisdb-pg128-" : "adisdb-maria-editor-";
        require(port > 1024 && !List.of(3306, 3307, 5432).contains(port)
                && List.of(DatabaseType.POSTGRESQL, DatabaseType.MYSQL, DatabaseType.MARIADB).contains(engine)
                && fixture.getFileName().toString().startsWith(prefix), "Expected a disposable loopback fixture");
        String ownerUrl = engine.buildUrl("127.0.0.1", port, pg ? "postgres" : "");
        String owner = switch (engine) {
            case POSTGRESQL -> "qa";
            case MYSQL -> "adisdb_fixture";
            default -> "root";
        };
        String secret = pg ? UUID.randomUUID().toString() : secret("ADISDB_NATIVE_BENCH_PASSWORD");
        String db = pg ? "postgres" : NAMESPACE;
        try (var setup = connect(engine, port, pg ? db : "", owner, secured(engine, ownerUrl), driver,
                secret(pg ? "ADISDB_NATIVE_QA_PASSWORD" : "ADISDB_MARIA_EDITOR_PASSWORD"), false)) {
            String data = scalar(setup, pg ? "SHOW data_directory" : "SELECT @@datadir");
            require(Files.isSameFile(Path.of(data), fixture.resolve("data")), "Wrong data directory");
            if (!mode.equals("catalog-read")) {
                if (pg) {
                    sql(setup, "CREATE SCHEMA " + NAMESPACE, "CREATE ROLE " + ACCOUNT + " LOGIN PASSWORD '" + secret + "'",
                            "GRANT USAGE ON SCHEMA " + NAMESPACE + " TO " + ACCOUNT,
                            "ALTER DEFAULT PRIVILEGES IN SCHEMA " + NAMESPACE + " GRANT SELECT, INSERT ON TABLES TO " + ACCOUNT);
                } else {
                    sql(setup, "CREATE DATABASE " + NAMESPACE);
                }
                createTables(setup, NAMESPACE + ".");
            }
            var metadata = setup.connection().getMetaData();
            System.out.printf(Locale.ROOT, "engine=%s server=%s driver=%s java=%s arch=%s heapMiB=%d network=loopback concurrency=1%n",
                    engine, metadata.getDatabaseProductVersion(), metadata.getDriverVersion(),
                    System.getProperty("java.version"), System.getProperty("os.arch"), Runtime.getRuntime().maxMemory() >> 20);
            String url = secured(engine, engine.buildUrl("127.0.0.1", port, db));
            try (var reader = connect(engine, port, db, ACCOUNT, url, driver, secret, true)) {
                if (catalogOnly) {
                    if (mode.equals("catalog-seed")) addCatalogTables(setup, 2, SIZES[3]);
                    catalogSize(reader, SIZES[3], 1, 2);
                    return;
                }
                if (!cancelOnly) catalog(setup, reader);
                transfer(setup, reader, fixture, Path.of(args[4]).toRealPath(), engine, port, db, url, driver, secret, cancelOnly);
            }
        }
    }

    private static String secured(DatabaseType engine, String url) {
        return switch (engine) {
            case POSTGRESQL -> url + "?sslmode=require";
            case MYSQL -> url + "?sslMode=REQUIRED";
            default -> url;
        };
    }

    private static void catalog(JdbcSession setup, JdbcSession reader) throws Exception {
        int created = 2;
        for (int tables : SIZES) {
            addCatalogTables(setup, created, tables);
            catalogSize(reader, tables, 3, 20);
            created = tables;
        }
    }

    private static void addCatalogTables(JdbcSession setup, int start, int tables) throws Exception {
        try (var ddl = setup.connection().createStatement()) {
            for (int table = start; table < tables; table++) {
                ddl.execute("CREATE TABLE " + NAMESPACE + ".bench_" + table + "(" + FIELDS + ")");
            }
        }
    }

    private static void catalogSize(JdbcSession reader, int tables, int warmups, int samples) throws Exception {
        boolean pg = reader.profile().type() == DatabaseType.POSTGRESQL;
        String sample = "bench_" + (tables - 1);
        measure("catalog-list-detail/" + tables, warmups, samples, () -> {}, () -> {
            var list = SchemaMetadataReader.listObjects(reader, NAMESPACE);
            require(list.size() == tables && list.stream().anyMatch(table -> table.name().equals(sample)),
                    "Incomplete catalog list at " + tables);
            var detail = pg ? SchemaMetadataReader.readPostgresModelTable(reader, "postgres", NAMESPACE, sample)
                    : SchemaMetadataReader.readCatalogModelTable(reader, NAMESPACE, sample);
            require(detail.columns().size() == COLUMNS && detail.columns().containsKey("field_11"),
                    "Incomplete catalog detail at " + tables);
        });
        measure("catalog-snapshot/" + tables, warmups, samples, () -> {}, () -> {
            var objects = SchemaMetadataReader.read(reader, NAMESPACE).objects();
            var detail = objects.get("table:" + sample);
            require(objects.size() == tables && detail != null && detail.columns().containsKey("field_11"),
                    "Incomplete catalog snapshot at " + tables);
        });
    }

    private static void createTables(JdbcSession session, String prefix) throws Exception {
        sql(session, "CREATE TABLE " + prefix + "bench_parent(id INT NOT NULL PRIMARY KEY, label VARCHAR(32) NOT NULL)",
                "CREATE TABLE " + prefix + "bench_child(id INT NOT NULL PRIMARY KEY, parent_id INT NOT NULL, "
                        + "label VARCHAR(32) NOT NULL, FOREIGN KEY(parent_id) REFERENCES " + prefix + "bench_parent(id))");
    }

    private static void transfer(JdbcSession setup, JdbcSession reader, Path fixture, Path sqlite, DatabaseType engine,
                                 int port, String db, String url, Path driver, String secret, boolean cancelOnly) throws Exception {
        String originFile = Files.createFile(fixture.resolve("origin.sqlite")).toString();
        String originUrl = "jdbc:sqlite:" + originFile;
        try (var origin = connect(DatabaseType.SQLITE, 0, originFile, "", originUrl, sqlite, "", false)) {
            createTables(origin, "");
            origin.connection().setAutoCommit(false);
            try (var parent = origin.connection().prepareStatement("INSERT INTO bench_parent VALUES(?,?)");
                 var child = origin.connection().prepareStatement("INSERT INTO bench_child VALUES(?,?,?)")) {
                for (int id = 1; id <= ROWS; id++) {
                    parent.setInt(1, id);
                    parent.setString(2, LABEL);
                    parent.addBatch();
                    child.setInt(1, id);
                    child.setInt(2, id);
                    child.setString(3, LABEL);
                    child.addBatch();
                }
                parent.executeBatch();
                child.executeBatch();
            }
            origin.connection().commit();
        }
        String child = NAMESPACE + ".bench_child";
        String parent = NAMESPACE + ".bench_parent";
        String page = "SELECT id,label FROM " + child + " ORDER BY id";
        int[] runs = {0};
        measure("checkpoint-copy/" + ROWS * 2, cancelOnly ? 0 : 2, cancelOnly ? 1 : 5,
                () -> sql(setup, "DELETE FROM " + child, "DELETE FROM " + parent), () -> {
            Path journal = Files.createDirectory(fixture.resolve("journal-" + runs[0]++));
            try (var origin = connect(DatabaseType.SQLITE, 0, originFile, "", originUrl, sqlite, "", true);
                 var writer = connect(engine, port, db, ACCOUNT, url, driver, secret, false)) {
                var seed = new RelatedTablePlan.Table("main", null, "bench_child").item();
                var plan = RelatedTablePlan.read(origin, seed, false);
                require(plan.tables().size() == 2 && plan.keys().size() == 1, "Expected parent and child");
                var report = RelatedRowTransfer.runCheckpointed(origin, writer, NAMESPACE, plan, List.of(), journal,
                        () -> false, ignored -> {});
                require(report.tables().size() == 2 && report.tables().stream().allMatch(table ->
                        table.matching() == ROWS && table.inserted() == ROWS && table.missing() == 0
                                && table.different() == 0 && table.extra() == 0), "Incomplete checkpointed copy");
            }
            require(Long.parseLong(scalar(reader, "SELECT COUNT(*) FROM " + child + " c JOIN " + parent
                    + " p ON p.id=c.parent_id WHERE p.label=c.label")) == ROWS, "Copied relationships differ");
        });
        if (!cancelOnly) {
            measure("query-page/251", 3, 20, () -> {}, () -> {
                var rows = reader.executePage(page, 251, 4_000).rows();
                require(rows.size() == 251 && ((Number) rows.get(0).get(0)).intValue() == 4_001
                        && ((Number) rows.get(250).get(0)).intValue() == 4_251
                        && LABEL.equals(rows.get(250).get(1)), "Invalid results page");
            });
        }
        for (int i = 0; i < (cancelOnly ? 3 : 0); i++) cancelExport(reader, page);
        double[] cancel = new double[cancelOnly ? 30 : 5];
        try (var heap = new HeapPeak()) {
            for (int i = 0; i < cancel.length; i++) {
                heap.active = true;
                cancel[i] = cancelExport(reader, page);
                heap.active = false;
                require("1".equals(scalar(reader, "SELECT 1")), "Cannot reuse the cancelled connection");
            }
            printStats("export-cancel", cancel, heap.bytes.get());
        }
        System.out.printf(Locale.ROOT, "verified rows=%d relationships=%d tables=%d%n", ROWS * 2, ROWS, cancelOnly ? 2 : SIZES[3]);
    }

    private static double cancelExport(JdbcSession reader, String page) throws Exception {
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var failure = new AtomicReference<Exception>();
        var worker = new Thread(() -> {
            try {
                reader.streamResult(page, List.of(), 0, new JdbcSession.ResultStream() {
                    @Override public void start(List<String> columns, List<Integer> types) {}
                    @Override public void row(List<Object> row) throws Exception {
                        entered.countDown();
                        finish.await();
                    }
                }, null);
            } catch (Exception error) {
                failure.set(error);
            }
        }, "baseline-export");
        worker.setDaemon(true);
        worker.start();
        try {
            require(entered.await(15, TimeUnit.SECONDS), "Export did not reach the first row: " + failure.get());
            long start = System.nanoTime();
            worker.interrupt();
            worker.join(10_000);
            double elapsed = (System.nanoTime() - start) / 1e6;
            require(!worker.isAlive() && failure.get() instanceof InterruptedException, "Export cancellation failed");
            return elapsed;
        } finally {
            finish.countDown();
        }
    }

    @FunctionalInterface private interface Operation { void run() throws Exception; }

    private static void measure(String name, int warmups, int samples, Operation setup, Operation operation) throws Exception {
        for (int i = 0; i < warmups; i++) {
            setup.run();
            operation.run();
        }
        double[] times = new double[samples];
        try (var heap = new HeapPeak()) {
            for (int i = 0; i < samples; i++) {
                setup.run();
                heap.active = true;
                heap.sample();
                long start = System.nanoTime();
                operation.run();
                times[i] = (System.nanoTime() - start) / 1e6;
                heap.sample();
                heap.active = false;
            }
            printStats(name, times, heap.bytes.get());
        }
    }

    private static void printStats(String name, double[] times, long peak) {
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s samples=%d p50_ms=%.2f p95_ms=%.2f peak_heap_mib=%.2f%n", name, times.length,
                times[(times.length - 1) / 2], times[(int) Math.ceil(times.length * .95) - 1], peak / 1_048_576.0);
    }

    private static final class HeapPeak implements AutoCloseable {
        private final AtomicLong bytes = new AtomicLong();
        private final Thread sampler;
        private volatile boolean active;

        private HeapPeak() {
            sampler = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    if (active) sample();
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                }
            }, "baseline-heap-sampler");
            sampler.setDaemon(true);
            sampler.start();
        }

        private void sample() {
            var runtime = Runtime.getRuntime();
            bytes.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory(), Math::max);
        }

        @Override public void close() throws InterruptedException {
            sampler.interrupt();
            sampler.join();
        }
    }

    private static JdbcSession connect(DatabaseType engine, int port, String database, String user, String url, Path driver,
                                       String password, boolean readOnly) throws Exception {
        var profile = new ConnectionProfile(user, "Performance fixture", engine, "127.0.0.1", port, database, user, url,
                engine.driverClass(), driver.toString(), readOnly);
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

    private static String secret(String name) {
        return Objects.requireNonNull(System.getenv(name), name);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
