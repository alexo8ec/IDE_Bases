package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.model.ConnectionProfile;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class NativePostgresReferenceCatalogBench {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[1]);
        if (!root.getFileName().toString().startsWith("adisdb-pg128-") || !Files.isRegularFile(root.resolve("data/PG_VERSION"))) {
            throw new AssertionError("Missing disposable PostgreSQL fixture");
        }
        int port = Integer.parseInt(args[0]);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(root.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("pg-reference-bench", "PostgreSQL catalog fixture", DatabaseType.POSTGRESQL,
                "localhost", port, "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        try (var session = JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray())) {
            var connection = session.connection();
            try (var sql = connection.createStatement(); var data = sql.executeQuery("SHOW data_directory")) {
                if (!data.next() || !Files.isSameFile(Path.of(data.getString(1)), root.resolve("data"))) {
                    throw new AssertionError("Refusing a database outside the fixture");
                }
            }
            final int tables = 400;
            final int columns = 24;
            String fields = IntStream.range(0, columns).mapToObj(index -> "field_" + index + " varchar(32)")
                    .collect(Collectors.joining(", "));
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE SCHEMA reference_bench");
                sql.execute("DO $$ BEGIN FOR i IN 1.." + tables + " LOOP "
                        + "EXECUTE 'CREATE TABLE reference_bench.target_' || i || '(" + fields + ")'; END LOOP; END $$");
            }
            for (int warmup = 0; warmup < 4; warmup++) {
                eager(session, tables, columns);
                deferred(session, tables, columns);
            }
            long[] eager = new long[20];
            long[] deferred = new long[20];
            for (int sample = 0; sample < eager.length; sample++) {
                if (sample % 2 == 0) {
                    eager[sample] = eager(session, tables, columns);
                    deferred[sample] = deferred(session, tables, columns);
                } else {
                    deferred[sample] = deferred(session, tables, columns);
                    eager[sample] = eager(session, tables, columns);
                }
            }
            Arrays.sort(eager);
            Arrays.sort(deferred);
            System.out.printf(java.util.Locale.ROOT,
                    "PostgreSQL %s, %d warmups and %d samples, %d tables x %d columns. Eager p50 %.1f ms/p95 %.1f ms, deferred p50 %.1f ms/p95 %.1f ms.%n",
                    connection.getMetaData().getDatabaseProductVersion(), 4, eager.length, tables, columns,
                    eager[9] / 1e6, eager[18] / 1e6, deferred[9] / 1e6, deferred[18] / 1e6);
        }
    }

    private static long eager(JdbcSession session, int tables, int columns) throws Exception {
        long start = System.nanoTime();
        var snapshots = SchemaMetadataReader.read(session, "reference_bench").objects();
        if (snapshots.size() != tables || snapshots.get("table:target_256").columns().size() != columns) {
            throw new AssertionError("Incomplete eager snapshot");
        }
        return System.nanoTime() - start;
    }

    private static long deferred(JdbcSession session, int tables, int columns) throws Exception {
        long start = System.nanoTime();
        var list = SchemaMetadataReader.listObjects(session, "reference_bench");
        var table = SchemaMetadataReader.readPostgresModelTable(session, "postgres", "reference_bench", "target_256");
        if (list.size() != tables || table.columns().size() != columns || !table.columns().containsKey("field_23")) {
            throw new AssertionError("Incomplete deferred snapshot");
        }
        return System.nanoTime() - start;
    }
}
