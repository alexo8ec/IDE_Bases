package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class NativeMappedComparisonTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        require(fixture.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(fixture.resolve("data/PG_VERSION")), "Expected a temporary PostgreSQL cluster");
        String password = Objects.requireNonNull(System.getenv("ADISDB_NATIVE_QA_PASSWORD"));
        require(password.matches("[0-9a-f]{32}"), "Expected the temporary cluster credential");
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("mapped-pg", "Temporary PostgreSQL", DatabaseType.POSTGRESQL, "localhost",
                port, "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        char[] secret = password.toCharArray();
        I18n.initialize("es");
        try (var fixtureSession = JdbcSession.open(profile, secret)) {
            require(Files.isSameFile(fixture.resolve("data"),
                    Path.of(StoredObjectService.scalar(fixtureSession.connection(), "SHOW data_directory"))),
                    "Refusing a PostgreSQL server outside the temporary cluster");
            try (var sql = fixtureSession.connection().createStatement()) {
                sql.execute("CREATE SCHEMA compare_fixture");
                sql.execute("CREATE TABLE compare_fixture.original(id integer PRIMARY KEY, name text)");
                sql.execute("CREATE TABLE compare_fixture.candidate(id integer PRIMARY KEY, title text)");
                sql.execute("INSERT INTO compare_fixture.original SELECT id, 'source-' || id FROM generate_series(1,205) id");
                sql.execute("INSERT INTO compare_fixture.candidate SELECT id, 'target-' || id FROM generate_series(1,205) id");
                sql.execute("CREATE TABLE compare_fixture.binary_values AS SELECT id, decode(repeat('ff',50000),'hex') payload FROM generate_series(1,65) id");
            }
            try (var left = fixtureSession.openAuxiliary(true); var right = fixtureSession.openAuxiliary(true)) {
                compare(fixture, profile.id(), left, right);
            }
        } finally { Arrays.fill(secret, '\0'); }
        System.out.println("PostgreSQL TLS: opposite order, exact row limit, independent partial coverage, all column counts, private HTML, escaped alias and bounded binary memory passed");
    }

    private static void compare(Path fixture, String profile, JdbcSession left, JdbcSession right) throws Exception {
        var source = new DataComparison.Source(profile, "postgres", "compare_fixture", "original", "");
        var target = new DataComparison.Source(profile, "postgres", "", "",
                "SELECT id AS code, title AS \"value<dst>\" FROM compare_fixture.candidate ORDER BY id DESC");
        var columns = List.of(new DataComparison.Column("id", "code", true),
                new DataComparison.Column("name", "value<dst>", false));
        var recipe = new DataComparison.Recipe(source, target, columns, 205, true);
        var result = DataComparison.compare(recipe, left, right, new SqlTransferControl());
        require(!result.partial() && result.changed() == 205 && result.differences().size() == 200
                && result.changedColumns().equals(List.of(new DataComparison.ColumnDifference("name", "value<dst>", 205))),
                "The complete column summary depended on the sample or row order");
        Path report = fixture.resolve("compare-private.html");
        result.writeHtml(recipe, report);
        String html = Files.readString(report);
        require(html.contains("value&lt;dst&gt;") && html.contains("205") && !html.contains("source-1")
                && !html.contains("target-1") && !html.contains("ORDER BY"), "The HTML did not escape or redact the data");

        var filtered = new DataComparison.Source(profile, "postgres", "", "",
                "SELECT id AS code, title AS \"value<dst>\" FROM compare_fixture.candidate WHERE id=205");
        var partial = DataComparison.compare(new DataComparison.Recipe(source, filtered, columns, 1, false),
                left, right, new SqlTransferControl());
        require(partial.sourcePartial() && !partial.targetPartial() && partial.additional() == 0
                && partial.summary().contains("Adicionales sin determinar"), "A partial side was labeled complete");

        var binary = new DataComparison.Source(profile, "postgres", "compare_fixture", "binary_values", "");
        try {
            DataComparison.compare(new DataComparison.Recipe(binary, binary, List.of(
                    new DataComparison.Column("id", "id", true), new DataComparison.Column("payload", "payload", false)),
                    65, false), left, right, new SqlTransferControl());
            throw new AssertionError("Binary snapshots exceeded the retention budget");
        } catch (SQLException expected) {
            require(expected.getMessage().contains("presupuesto de memoria"), "Unexpected binary comparison error: " + expected);
        }
    }

    private static void require(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }
}
