package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Path;
import java.util.List;

public final class FederatedQueryTest {
    public static void main(String[] args) throws Exception {
        try (var first = open("Sucursales", "federated_sucursales"); var second = open("Humanlabs", "federated_humanlabs")) {
            first.execute("CREATE TABLE users(id int, nombre varchar(30))", 1);
            second.execute("CREATE TABLE users(id int, nombre varchar(30), telefono3 varchar(30))", 1);
            first.execute("INSERT INTO users VALUES (1, 'Ana'), (2, 'Ana')", 1);
            second.execute("INSERT INTO users VALUES (1, 'Bea', '555'), (3, 'Ciro', NULL)", 1);
            var sessions = List.of(first, second);
            String sql = """
                    SELECT u.id, u.nombre, NULL AS telefono3, 'Sucursales' AS fuente
                    FROM @`Sucursales`.PUBLIC.USERS AS u
                    UNION ALL
                    SELECT u.id, u.nombre, u.telefono3, 'Humanlabs' AS fuente
                    FROM @`Humanlabs`.PUBLIC.USERS AS u
                    """;
            var plan = FederatedQuery.plan(sql, first, "PUBLIC", sessions).orElseThrow();
            require(plan.branches().size() == 2, "Two branches");
            var result = run(plan, 10);
            require(result.rows().size() == 4 && !result.truncated() && result.editing() == null, "Read-only result");
            require(result.rows().get(0).get(2) == null && "555".equals(result.rows().get(2).get(2))
                    && "Humanlabs".equals(result.rows().get(3).get(3)), "Nulls, duplicate ids, origin and column order");
            require(run(plan, 3).truncated() && run(plan, 3).rows().size() == 3, "Global cap");
            require(FederatedQuery.plan("SELECT 'FROM @Humanlabs.PUBLIC.USERS'", first, "PUBLIC", sessions).isEmpty(),
                    "String literals must not change routing");
            require(FederatedQuery.plan("SELECT * FROM PUBLIC.USERS", first, "PUBLIC", sessions).isEmpty(), "Normal SQL");
            require(FederatedQuery.plan("SELECT * FROM @table_variable", first, "PUBLIC", sessions).isEmpty(),
                    "A native SQL Server table variable is not a connection prefix");
            rejected(() -> FederatedQuery.plan(sql.replace("UNION ALL", "UNION"), first, "PUBLIC", sessions));
            rejected(() -> FederatedQuery.plan(sql.replace("@`Humanlabs`", "@Missing"), first, "PUBLIC", sessions));
            rejected(() -> FederatedQuery.plan(sql, first, "PUBLIC", List.of(first, second, second)));
            rejected(() -> FederatedQuery.plan(sql + " ORDER BY id", first, "PUBLIC", sessions));
            rejected(() -> FederatedQuery.plan("SELECT * FROM @Sucursales.PUBLIC.USERS a JOIN @Humanlabs.PUBLIC.USERS b ON a.id=b.id",
                    first, "PUBLIC", sessions));
            rejected(() -> FederatedQuery.plan("DELETE FROM @Sucursales.PUBLIC.USERS", first, "PUBLIC", sessions));
            var mismatched = FederatedQuery.plan("SELECT id FROM @Sucursales.PUBLIC.USERS UNION ALL SELECT id,nombre FROM @Humanlabs.PUBLIC.USERS",
                    first, "PUBLIC", sessions).orElseThrow();
            try { run(mismatched, 10); throw new AssertionError("Mismatched columns accepted"); }
            catch (java.sql.SQLException expected) {}
            var cancellation = new JdbcSession.QueryCancellation();
            cancellation.request();
            try {
                FederatedQuery.execute(plan, 10, cancellation, branch -> {});
                throw new AssertionError("Cancelled query executed");
            } catch (java.util.concurrent.CancellationException expected) {}
            require(first.execute("SELECT COUNT(*) FROM users", 1).rows().get(0).get(0).toString().equals("2")
                    && second.execute("SELECT COUNT(*) FROM users", 1).rows().get(0).get(0).toString().equals("2"),
                    "Both source connections unchanged");
        }
        Path sqliteDriver = Path.of("build/sqlite-test.jar").toAbsolutePath();
        if (java.nio.file.Files.isRegularFile(sqliteDriver)) verifyMixedEngines(sqliteDriver);
        if (args.length == 2) verifyMariaDb(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
        System.out.println("FederatedQueryTest: OK");
    }
    private static void verifyMixedEngines(Path driver) throws Exception {
        Path file = java.nio.file.Files.createTempFile("adisdb-federated-", ".sqlite");
        try {
            try (var loader = new java.net.URLClassLoader(new java.net.URL[]{driver.toUri().toURL()})) {
                var sqlite = (java.sql.Driver) Class.forName("org.sqlite.JDBC", true, loader).getDeclaredConstructor().newInstance();
                try (var connection = sqlite.connect("jdbc:sqlite:" + file, new java.util.Properties());
                     var statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE users(id INTEGER, nombre TEXT)");
                    statement.execute("INSERT INTO users VALUES(22,'SQLite')");
                }
            }
            var profile = new ConnectionProfile("mixed-sqlite", "Local", DatabaseType.SQLITE, "", 0, file.toString(),
                    "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), true);
            try (var first = open("H2", "federated_mixed"); var second = JdbcSession.open(profile, new char[0])) {
                first.execute("CREATE TABLE users(id INT,nombre VARCHAR(30))", 1);
                first.execute("INSERT INTO users VALUES(11,'H2')", 1);
                var plan = FederatedQuery.plan("SELECT id,nombre FROM @H2.PUBLIC.USERS UNION ALL SELECT id,nombre FROM @Local.main.users",
                        first, "PUBLIC", List.of(first, second)).orElseThrow();
                var rows = run(plan, 10).rows();
                require(rows.size() == 2 && "H2".equals(rows.get(0).get(1)) && "SQLite".equals(rows.get(1).get(1)), "Mixed H2/SQLite UNION");
                System.out.println("Federated H2/SQLite: OK");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }
    private static void verifyMariaDb(int firstPort, int secondPort) throws Exception {
        char[] password = System.getenv("ADISDB_FEDERATED_TEST_PASSWORD").toCharArray();
        try (var first = openMaria("Sucursales", firstPort, "sis_medico", password);
             var second = openMaria("Humanlabs", secondPort, "humanlabs", password)) {
            String sql = """
                    SELECT u.id, u.nombre, NULL AS telefono3, 'Sucursales' AS fuente
                    FROM `Sucursales`.`sis_medico`.`users` u
                    UNION ALL
                    SELECT u.id, u.nombre, u.telefono3, 'Humanlabs' AS fuente
                    FROM `Humanlabs`.`humanlabs`.`users` u
                    """;
            var plan = FederatedQuery.plan(sql, first, "sis_medico", List.of(first,second)).orElseThrow();
            var result = run(plan, 10);
            require(result.rows().size() == 4 && "555".equals(result.rows().get(2).get(2))
                    && result.rows().get(0).get(2) == null, "Native two-server UNION ALL");
            require(run(plan, 2).truncated(), "Native global limit");
            require(first.connection().getCatalog().equals("sis_medico")
                    && second.connection().getCatalog().equals("humanlabs"), "Native catalogs preserved");
            System.out.println("Native two-server MariaDB: OK (four rows, restricted SQL accounts, catalog unchanged)");
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }
    private static JdbcSession openMaria(String name, int port, String database, char[] password) throws Exception {
        var profile = new ConnectionProfile(name, name, DatabaseType.MARIADB, "127.0.0.1", port, database,
                "adisdb_reader", DatabaseType.MARIADB.buildUrl("127.0.0.1", port, database), DatabaseType.MARIADB.driverClass(),
                Path.of("third-party/mariadb-java-client-3.5.11/mariadb-java-client-3.5.11.jar").toAbsolutePath().toString(), true);
        return JdbcSession.open(profile, password);
    }
    private static JdbcSession open(String name, String database) throws Exception {
        String url = "jdbc:h2:mem:" + database;
        var profile = new ConnectionProfile(database, name, DatabaseType.H2, "", 0, "mem:" + database,
                "sa", url, "org.h2.Driver", Path.of("build/h2-test.jar").toAbsolutePath().toString(), false);
        return JdbcSession.open(profile, new char[0]);
    }
    private static QueryResult run(FederatedQuery.Plan plan, int limit) throws Exception {
        return FederatedQuery.execute(plan, limit, new JdbcSession.QueryCancellation(), branch -> {});
    }
    private interface Attempt { void run() throws Exception; }
    private static void rejected(Attempt attempt) throws Exception {
        try { attempt.run(); throw new AssertionError("Unsafe or unsupported query accepted"); }
        catch (IllegalArgumentException expected) {}
    }
    private static void require(boolean value, String description) {
        if (!value) throw new AssertionError(description);
    }
}
