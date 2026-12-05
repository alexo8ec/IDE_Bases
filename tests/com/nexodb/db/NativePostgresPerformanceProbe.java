package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Opt-in baseline for an isolated PostgreSQL instance created by the native test launcher. */
public final class NativePostgresPerformanceProbe {
    private static final DatabaseType ENGINE = DatabaseType.POSTGRESQL;
    private static final int WARMUPS = 3;
    private static final int SAMPLES = 20;
    private static final int ROWS = 10_000;

    private NativePostgresPerformanceProbe() {}

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).resolve("data").toRealPath();
        Path driver = Path.of(args[2]).toRealPath();
        if (port <= 1024 || port == 5432 || !fixture.getParent().getFileName().toString().startsWith("adisdb-pg")) {
            throw new IllegalArgumentException("Se requiere el laboratorio PostgreSQL temporal.");
        }
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var source = open(port, driver, password); var target = open(port, driver, password)) {
            var connection = source.connection();
            if (!Path.of(scalar(connection, "SHOW data_directory")).toRealPath().equals(fixture)) {
                throw new IllegalStateException("El servidor no pertenece al laboratorio PostgreSQL.");
            }
            var meta = connection.getMetaData();
            System.out.printf("engine=%s driver=%s java=%s os=%s logical_cpus=%d heap_limit_bytes=%d%n",
                    scalar(connection, "SHOW server_version"), meta.getDriverVersion(), System.getProperty("java.version"),
                    System.getProperty("os.name"), Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory());
            for (int size : new int[]{100, 500}) measureCatalog(source, size);
            measureTransfer(source, target);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static JdbcSession open(int port, Path driver, char[] password) throws Exception {
        var profile = new ConnectionProfile("", "PostgreSQL rendimiento QA", ENGINE, "127.0.0.1", port, "postgres", "qa",
                ENGINE.buildUrl("127.0.0.1", port, "postgres") + "?sslmode=require", ENGINE.driverClass(), driver.toString(), false);
        return JdbcSession.open(profile, password);
    }

    private static void measureCatalog(JdbcSession source, int size) throws Exception {
        String schema = "qa_catalog_" + size;
        execute(source.connection(), "CREATE SCHEMA " + schema);
        try (var sql = source.connection().createStatement()) {
            for (int i = 0; i < size; i++) {
                sql.addBatch("CREATE TABLE " + schema + ".item_" + i
                        + "(id bigint PRIMARY KEY, label text, qty numeric(12,2))");
            }
            sql.executeBatch();
        }
        measure("catalog_fast_" + size, () -> {
            long start = System.nanoTime();
            var snapshot = MetadataCatalog.read(source, schema, MetadataCatalog.ReadOptions.fast());
            long elapsed = System.nanoTime() - start;
            if (snapshot.schema().objects().size() != size
                    || snapshot.schema().objects().values().stream().anyMatch(object -> object.columns().size() != 3)) {
                throw new AssertionError("Se perdió cobertura de tablas o columnas en " + schema);
            }
            return elapsed;
        });
    }

    private static void measureTransfer(JdbcSession source, JdbcSession target) throws Exception {
        execute(source.connection(), "CREATE SCHEMA qa_from", "CREATE SCHEMA qa_to",
                "CREATE TABLE qa_from.items(id bigint PRIMARY KEY, label text, qty numeric(12,2))",
                "INSERT INTO qa_from.items SELECT i, 'valor-' || i, i * 0.25 FROM generate_series(1," + ROWS + ") i",
                "CREATE TABLE qa_to.items(LIKE qa_from.items INCLUDING ALL)");
        var item = new SchemaItem(SchemaItem.Kind.TABLE, "postgres", "qa_from", "items", "");
        measure("transfer_" + ROWS, () -> {
            execute(target.connection(), "TRUNCATE TABLE qa_to.items");
            long start = System.nanoTime();
            var result = TableCopyService.copyTable(source, item, target, "qa_to", "items", false, true,
                    false, false, TransferCompatibilityPolicy.Mode.STRICT);
            long elapsed = System.nanoTime() - start;
            if (result.inserted() != ROWS || !Integer.toString(ROWS).equals(scalar(target.connection(),
                    "SELECT count(*) FROM qa_to.items"))
                    || !"0".equals(scalar(target.connection(),
                    "SELECT count(*) FROM (SELECT * FROM qa_from.items EXCEPT SELECT * FROM qa_to.items) diff"))) {
                throw new AssertionError("Los datos copiados no coinciden.");
            }
            return elapsed;
        });
    }

    private static void measure(String scenario, Trial operation) throws Exception {
        for (int i = 0; i < WARMUPS; i++) operation.measure();
        var memory = ManagementFactory.getMemoryMXBean();
        var peak = new AtomicLong(memory.getHeapMemoryUsage().getUsed());
        var sampler = Executors.newSingleThreadScheduledExecutor();
        var times = new long[SAMPLES];
        try {
            sampler.scheduleWithFixedDelay(() -> peak.accumulateAndGet(memory.getHeapMemoryUsage().getUsed(), Math::max),
                    0, 25, TimeUnit.MILLISECONDS);
            for (int i = 0; i < times.length; i++) times[i] = operation.measure();
        } finally {
            sampler.shutdownNow();
            sampler.awaitTermination(5, TimeUnit.SECONDS);
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s n=%d p50_ms=%.2f p95_ms=%.2f sampled_heap_mib=%.1f samples_ms=%s%n",
                scenario, SAMPLES, times[9] / 1e6, times[18] / 1e6, peak.get() / 1048576.0,
                Arrays.toString(Arrays.stream(times).map(nanos -> TimeUnit.NANOSECONDS.toMillis(nanos)).toArray()));
    }

    private static String scalar(Connection connection, String query) throws Exception {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery(query)) {
            if (!rows.next()) throw new AssertionError(query);
            return rows.getString(1);
        }
    }

    private static void execute(Connection connection, String... statements) throws Exception {
        try (var sql = connection.createStatement()) {
            for (String statement : statements) sql.execute(statement);
        }
    }

    @FunctionalInterface
    private interface Trial { long measure() throws Exception; }
}
