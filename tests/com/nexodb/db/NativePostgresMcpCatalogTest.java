package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Seeds and verifies an isolated catalog for the subprocess MCP clients. */
public final class NativePostgresMcpCatalogTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]).toRealPath();
        if (port < 1024 || port == 5432 || !fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION")))
            throw new AssertionError("Expected disposable PostgreSQL fixture");
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("mcp-fixture", "MCP fixture", DatabaseType.POSTGRESQL,
                "localhost", port, "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        char[] admin = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, admin); var sql = session.connection().createStatement()) {
            try (var rows = sql.executeQuery("SHOW data_directory")) {
                if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")))
                    throw new AssertionError("Wrong PostgreSQL data directory");
            }
            if (args.length == 4 && args[3].equals("verify")) {
                try (var rows = sql.executeQuery("SELECT count(*), min(id), min(private_column) FROM mcp_allowed.events")) {
                    if (!rows.next() || rows.getInt(1) != 1 || rows.getInt(2) != 701
                            || !"row-secret-marker".equals(rows.getString(3)))
                        throw new AssertionError("The MCP client modified the fixture");
                }
                System.out.println("PostgreSQL fixture unchanged after both MCP clients");
                return;
            }
            String password = System.getenv("ADISDB_MCP_POSTGRES_PASSWORD");
            if (password == null || !password.matches("[a-f0-9]{32}")) throw new AssertionError("Expected synthetic password");
            for (String role : new String[]{"mcp_reader", "mcp_writer", "mcp_column_writer"}) {
                sql.execute("CREATE ROLE " + role + " LOGIN PASSWORD '" + password + "'");
            }
            sql.execute("CREATE SCHEMA mcp_allowed");
            sql.execute("CREATE SCHEMA mcp_outside");
            sql.execute("CREATE SCHEMA mcp_denied");
            sql.execute("CREATE SCHEMA mcp_bulk");
            sql.execute("CREATE TABLE mcp_allowed.events(id int, private_column text DEFAULT 'hidden-default-marker')");
            sql.execute("INSERT INTO mcp_allowed.events VALUES (701, 'row-secret-marker')");
            sql.execute("CREATE VIEW mcp_allowed.event_ids AS SELECT id FROM mcp_allowed.events");
            sql.execute("CREATE TABLE mcp_allowed.private_relation(id int)");
            sql.execute("CREATE TABLE mcp_outside.outside_relation(id int)");
            sql.execute("GRANT USAGE ON SCHEMA mcp_allowed TO mcp_reader, mcp_writer, mcp_column_writer");
            sql.execute("GRANT USAGE ON SCHEMA mcp_outside TO mcp_reader");
            sql.execute("GRANT SELECT ON mcp_outside.outside_relation TO mcp_reader");
            sql.execute("GRANT SELECT (id) ON mcp_allowed.events TO mcp_reader, mcp_writer, mcp_column_writer");
            sql.execute("GRANT SELECT ON mcp_allowed.event_ids TO mcp_reader");
            String columns = String.join(",", java.util.stream.IntStream.range(0, 1001)
                    .mapToObj(n -> "col_" + n + " int").toList());
            sql.execute("CREATE TABLE mcp_bulk.wide_table(" + columns + ")");
            sql.execute("GRANT USAGE ON SCHEMA mcp_bulk TO mcp_reader");
            sql.execute("GRANT SELECT ON mcp_bulk.wide_table TO mcp_reader");
            sql.execute("GRANT INSERT ON mcp_allowed.events TO mcp_writer");
            sql.execute("GRANT UPDATE (id) ON mcp_allowed.events TO mcp_column_writer");
        } finally {
            Arrays.fill(admin, '\0');
        }
    }
}
