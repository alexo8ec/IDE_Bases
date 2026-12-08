package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

public final class NativePostgresAdministrationTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path folder = Path.of(args[1]);
        require(port > 1024 && port != 5432 && folder.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(folder.resolve("data/PG_VERSION")), "A disposable PostgreSQL instance is required");
        System.setProperty("nexodb.settingsFile", folder.resolve("adis-test.properties").toString());
        String admin = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        String secret = UUID.randomUUID().toString();
        var ownerProfile = profile(folder, port, args[2], "qa", false);
        var readerProfile = profile(folder, port, args[2], "limited_reader", true);
        try (var owner = JdbcSession.open(ownerProfile, admin.toCharArray()); var sql = owner.connection().createStatement()) {
            require(Files.isSameFile(folder.resolve("data"), Path.of(scalar(sql, "SHOW data_directory"))), "Wrong PostgreSQL instance");
            sql.execute("CREATE ROLE \"tenant reader\"");
            sql.execute("CREATE ROLE limited_reader LOGIN PASSWORD '" + secret + "'");
            sql.execute("CREATE SCHEMA delivery");
            sql.execute("CREATE TABLE delivery.items (id int PRIMARY KEY, tenant int)");
            sql.execute("INSERT INTO delivery.items VALUES (1,10),(2,20)");
            sql.execute("GRANT USAGE ON SCHEMA delivery TO limited_reader");
            sql.execute("GRANT SELECT ON delivery.items TO limited_reader");
            var before = PostgresAdministration.inspect(owner);
            var table = before.tables().stream().filter(t -> t.schema().equals("delivery") && t.name().equals("items")).findFirst().orElseThrow();
            var policy = request(PostgresAdministration.Action.CREATE_POLICY, table, "tenant filter", "tenant reader", "tenant = 10");
            try {
                PostgresAdministration.review(before, request(PostgresAdministration.Action.CREATE_POLICY, table, "invalid", "tenant reader", "true); SELECT 1; --"));
                throw new AssertionError("An expression escaped the policy");
            } catch (IllegalArgumentException expected) { /* Integrity guard. */ }
            var review = PostgresAdministration.review(before, policy);
            PostgresAdministration.apply(owner, review);
            try {
                PostgresAdministration.apply(owner, review);
                throw new AssertionError("A stale review ran a second time");
            } catch (SQLException expected) { require(expected.getMessage().contains("catálogo"), expected.toString()); }
            apply(owner, new PostgresAdministration.Request(PostgresAdministration.Action.GRANT_ROLE, null, "", "tenant reader", "limited_reader", ""));
            apply(owner, request(PostgresAdministration.Action.ENABLE_RLS, table, "", "", ""));
            try (var reader = JdbcSession.open(readerProfile, secret.toCharArray()); var rows = reader.connection().createStatement()) {
                require("1".equals(scalar(rows, "SELECT COUNT(*) FROM delivery.items"))
                        && "10".equals(scalar(rows, "SELECT tenant FROM delivery.items")), "RLS did not isolate rows");
                try {
                    PostgresAdministration.apply(reader, review);
                    throw new AssertionError("A read-only session accepted a write");
                } catch (SQLException expected) { require(expected.getMessage().contains("solo lectura"), expected.toString()); }
            }
            apply(owner, request(PostgresAdministration.Action.CREATE_PUBLICATION, table, "qa_publication", "", ""));
            apply(owner, request(PostgresAdministration.Action.VACUUM_ANALYZE, table, "", "", ""));
            var after = PostgresAdministration.inspect(owner);
            require(after.publications().stream().anyMatch(item -> item.name().equals("qa_publication")
                    && item.table().equals("delivery.items") && !item.allTables()), "Publication did not include the selected table");
            require(after.policies().stream().anyMatch(item -> item.name().equals("tenant filter") && item.command().equals("SELECT")),
                    "The policy did not appear in the catalog");
            apply(owner, new PostgresAdministration.Request(PostgresAdministration.Action.REVOKE_ROLE, null, "", "tenant reader", "limited_reader", ""));
            try (var reader = JdbcSession.open(readerProfile, secret.toCharArray()); var rows = reader.connection().createStatement()) {
                require("0".equals(scalar(rows, "SELECT COUNT(*) FROM delivery.items")), "Revocation did not remove row access");
            }
            apply(owner, request(PostgresAdministration.Action.DISABLE_RLS, table, "", "", ""));
            var finalTable = PostgresAdministration.inspect(owner).tables().stream().filter(t -> t.oid() == table.oid()).findFirst().orElseThrow();
            require(!finalTable.rowSecurity(), "RLS remains enabled");
            System.out.println("PostgreSQL " + owner.connection().getMetaData().getDatabaseProductVersion()
                    + ": role grant/revoke, row isolation, publication, VACUUM ANALYZE and stale review OK");
        }
    }

    private static PostgresAdministration.Request request(PostgresAdministration.Action action, PostgresAdministration.Table table,
                                                         String name, String role, String predicate) {
        return new PostgresAdministration.Request(action, table, name, role, "", predicate);
    }

    private static void apply(JdbcSession owner, PostgresAdministration.Request request) throws Exception {
        var inventory = PostgresAdministration.inspect(owner);
        var table = request.table() == null ? null : inventory.tables().stream()
                .filter(t -> t.oid() == request.table().oid()).findFirst().orElseThrow();
        var current = new PostgresAdministration.Request(request.action(), table, request.name(), request.role(), request.member(), request.predicate());
        PostgresAdministration.apply(owner, PostgresAdministration.review(inventory, current));
    }

    private static String scalar(Statement sql, String query) throws SQLException {
        try (var row = sql.executeQuery(query)) {
            require(row.next(), "Expected a fixture row");
            return row.getString(1);
        }
    }

    private static ConnectionProfile profile(Path folder, int port, String driver, String user, boolean readOnly) {
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(folder.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        return new ConnectionProfile(user, user, DatabaseType.POSTGRESQL, "localhost", port, "postgres",
                user, url, DatabaseType.POSTGRESQL.driverClass(), driver, readOnly);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
