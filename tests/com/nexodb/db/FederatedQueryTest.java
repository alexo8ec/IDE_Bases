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
        verifyPagedEditing();
        Path sqliteDriver = Path.of("build/sqlite-test.jar").toAbsolutePath();
        if (java.nio.file.Files.isRegularFile(sqliteDriver)) verifyMixedEngines(sqliteDriver);
        if (args.length == 2) verifyMariaDb(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
        System.out.println("FederatedQueryTest: OK");
    }
    private static void verifyPagedEditing() throws Exception {
        try (var first=open("Sucursales","paged_federated_first");var second=open("Humanlabs","paged_federated_second")) {
            first.execute("CREATE TABLE users(id INT PRIMARY KEY,nombre VARCHAR(30),note VARCHAR(30))",1);
            second.execute("CREATE TABLE users(id INT PRIMARY KEY,nombre VARCHAR(30),note VARCHAR(30))",1);
            first.execute("INSERT INTO users SELECT X, 'A', 'original' FROM SYSTEM_RANGE(1,1300)",1);
            second.execute("INSERT INTO users SELECT X, 'B', 'original' FROM SYSTEM_RANGE(1,700)",1);
            String sql="SELECT id,nombre,NULL AS note,'A' AS base FROM @Sucursales.PUBLIC.USERS "
                    +"UNION ALL SELECT id,nombre,note,'B' AS base FROM @Humanlabs.PUBLIC.USERS";
            var plan=FederatedQuery.plan(sql,first,"PUBLIC",List.of(first,second)).orElseThrow();
            var pager=new FederatedQuery.Pager(plan);
            var cancellation=new JdbcSession.QueryCancellation();
            var initial=pager.page(0,1000,cancellation,branch->{});
            require(initial.result().rows().size()==1000&&initial.result().truncated(),"First page");
            require(initial.result().rows().get(0).get(0).equals(1)&&initial.result().rows().get(999).get(0).equals(1000),"Stable primary-key order");
            var page=pager.page(1000,1000,cancellation,branch->{});
            require(page.result().rows().size()==1000&&!page.result().truncated()&&page.total()==2000,"Cross-source final page");
            require(page.result().rows().get(299).get(0).equals(1300)&&page.result().rows().get(300).get(0).equals(1),"Connection boundary");
            require(pager.count(cancellation)==2000,"Exact combined count");
            require(pager.page(1500,500,cancellation,branch->{}).result().rows().get(0).get(0).equals(201),"Direct page");
            require(pager.page(2000,1000,cancellation,branch->{}).result().rows().isEmpty(),"End of result");
            var a=initial.sources().get(0);
            var b=page.sources().get(300);
            require(a.editable()&&b.editable(),"Rows retain writable original targets");
            require(!a.target().columns().get(2).writable()&&!a.target().columns().get(3).writable()
                    &&b.target().columns().get(2).writable(),"Computed and absent projections are read-only");
            var review=GridWriteReview.prepare(b.branch().session(),b.target(),b.namespace());
            review.enable();
            review.batch(b.target(),List.of(new QueryEditSupport.RowChange(0,b.original(),java.util.Map.of(1,"editado"))),false).execute();
            require(first.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("A"),"Same key at first origin unchanged");
            require(second.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("editado"),"Selected source changed");
            pager.reset();
            require(pager.page(1000,1000,cancellation,branch->{}).result().rows().get(300).get(1).equals("editado"),"Reloaded source edit");
            System.out.println("Federated pagination: OK (2,000 rows, boundary, exact count, last page, source-bound update)");
        }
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
        String sql = """
                    SELECT u.id, u.nombre, NULL AS telefono3, 'Sucursales' AS fuente
                    FROM `Sucursales`.`sis_medico`.`users` u
                    UNION ALL
                    SELECT u.id, u.nombre, u.telefono3, 'Humanlabs' AS fuente
                    FROM `Humanlabs`.`humanlabs`.`users` u
                    """;
        try (var first = openMaria("Sucursales", firstPort, "sis_medico", password);
             var second = openMaria("Humanlabs", secondPort, "humanlabs", password)) {
            var plan = FederatedQuery.plan(sql, first, "sis_medico", List.of(first,second)).orElseThrow();
            var result = run(plan, 10);
            require(result.rows().size() == 4 && "555".equals(result.rows().get(2).get(2))
                    && result.rows().get(0).get(2) == null, "Native two-server UNION ALL");
            require(run(plan, 2).truncated(), "Native global limit");
            require(first.connection().getCatalog().equals("sis_medico")
                    && second.connection().getCatalog().equals("humanlabs"), "Native catalogs preserved");
            var pager=new FederatedQuery.Pager(plan);var cancellation=new JdbcSession.QueryCancellation();
            require(pager.page(0,2,cancellation,branch->{}).result().truncated(),"Native first page");
            require(pager.count(cancellation)==4,"Native exact count across servers");
            var last=pager.page(2,2,cancellation,branch->{});
            require(last.result().rows().size()==2&&last.total()==4&&!last.sources().get(0).editable(),"Native last page and read-only profile");
            System.out.println("Native two-server MariaDB: OK (four rows, restricted SQL accounts, catalog unchanged)");
            if ("true".equals(System.getenv("ADISDB_FEDERATED_TEST_EDITOR"))) {
                try(var writer= openMaria("Humanlabs",secondPort,"humanlabs",password,false)){
                    var writablePlan=FederatedQuery.plan(sql,first,"sis_medico",List.of(first,writer)).orElseThrow();
                    var writablePager=new FederatedQuery.Pager(writablePlan);
                    var row=writablePager.page(2,2,cancellation,branch->{}).sources().get(0);
                    require(row.editable()&&row.target().columns().get(2).writable()&&!row.target().columns().get(3).writable(),"Native verified physical source and computed alias");
                    var review=GridWriteReview.prepare(writer,row.target(),row.namespace());review.enable();
                    review.batch(row.target(),List.of(new QueryEditSupport.RowChange(0,row.original(),java.util.Map.of(1,"Bea editado"))),false).execute();
                    require(first.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("Ana"),"Native other source unchanged");
                    require(writer.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("Bea editado"),"Native selected source updated");
                    System.out.println("Native MariaDB pagination and source edit: OK");
                }
            }
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }
    private static JdbcSession openMaria(String name, int port, String database, char[] password) throws Exception {
        return openMaria(name,port,database,password,true);
    }
    private static JdbcSession openMaria(String name, int port, String database, char[] password, boolean readOnly) throws Exception {
        var profile = new ConnectionProfile(name, name, DatabaseType.MARIADB, "127.0.0.1", port, database,
                readOnly?"adisdb_reader":"adisdb_editor", DatabaseType.MARIADB.buildUrl("127.0.0.1", port, database), DatabaseType.MARIADB.driverClass(),
                Path.of("third-party/mariadb-java-client-3.5.11/mariadb-java-client-3.5.11.jar").toAbsolutePath().toString(), readOnly);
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
