package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.AuthenticationMode;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.Properties;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;

public final class JdbcSessionTest {
    public static void main(String[] args) throws Exception {
        ConnectionProfile blank = profile(DatabaseType.MARIADB, "root");
        Properties blankProperties = JdbcSession.connectionProperties(blank, new char[0]);
        assertProperty(blankProperties, "user", "root");
        assertProperty(blankProperties, "password", "");
        if (!blankProperties.containsKey("restrictedAuth")) {
            throw new AssertionError("MariaDB password authentication restriction is missing");
        }

        ConnectionProfile exact = profile(DatabaseType.MYSQL, "  usuario con espacios  ");
        Properties exactProperties = JdbcSession.connectionProperties(exact, " clave ".toCharArray());
        assertProperty(exactProperties, "user", "  usuario con espacios  ");
        assertProperty(exactProperties, "password", " clave ");
        assertProperty(exactProperties, "connectTimeout", "7000");
        assertProperty(exactProperties, "defaultFetchSize", "500");
        assertProperty(exactProperties, "useCursorFetch", "true");
        assertProperty(exactProperties, "cacheResultSetMetadata", "false");
        assertProperty(exactProperties, "maintainTimeStats", "false");

        ConnectionProfile postgres = profile(DatabaseType.POSTGRESQL, "postgres");
        assertProperty(JdbcSession.connectionProperties(postgres, new char[0]), "connectTimeout", "7");
        if (!JdbcSession.isConnectTimeout(new SQLTransientConnectionException("Connect timed out", "08001"))) throw new AssertionError("Connect timeout was not detected");
        if (JdbcSession.isConnectTimeout(new SQLException("Access denied", "28000"))) throw new AssertionError("Authentication error mistaken for timeout");

        ConnectionProfile windows = new ConnectionProfile("", "Windows", DatabaseType.MARIADB,
                "localhost", 3306, "", "root", DatabaseType.MARIADB.buildUrl("localhost", 3306, ""),
                DatabaseType.MARIADB.driverClass(), "", AuthenticationMode.WINDOWS, true);
        Properties windowsProperties = JdbcSession.connectionProperties(windows, "no debe enviarse".toCharArray());
        assertProperty(windowsProperties, "user", "root");
        if (windowsProperties.containsKey("password")) throw new AssertionError("Windows mode must not send a password");
        if (windowsProperties.containsKey("restrictedAuth")) throw new AssertionError("Windows mode must allow GSSAPI");
        assertSql("jdbc:mongodb://demo.a.query.mongodb.net:27017/VirtualDatabase?ssl=true&authSource=admin",
                DatabaseType.MONGODB.buildUrl("demo.a.query.mongodb.net", 27017, "VirtualDatabase"));
        assertSql("jdbc:mongodb://localhost:27017/local",
                DatabaseType.MONGODB.buildUrl("localhost", 27017, "local"));
        verifyTableMaintenanceSql();
        verifyGenericTableMaintenance();
        if (args.length == 2 && args[0].equals("--mysql-fixture")) verifyMysqlCatalogSwitch(Integer.parseInt(args[1]));
        System.out.println("JdbcSessionTest: OK");
    }

    private static void verifyTableMaintenanceSql() {
        var table = new SchemaItem(SchemaItem.Kind.TABLE, "sales.archive", "daily", "orders", "");
        assertSql("DELETE FROM `sales.archive`.`orders`", TableMaintenance.EMPTY.sql(DatabaseType.MYSQL, table));
        assertSql("DROP TABLE [sales.archive].[daily].[orders]", TableMaintenance.DROP.sql(DatabaseType.SQLSERVER, table));
        assertSql("DROP TABLE \"daily\".\"orders\" RESTRICT", TableMaintenance.DROP.sql(DatabaseType.POSTGRESQL, table));
        assertSql("DROP TABLE \"sales.archive\".\"daily\".\"orders\" RESTRICT",
                TableMaintenance.DROP.sql(DatabaseType.SNOWFLAKE, table));
        assertSql("DROP TABLE \"daily\".\"orders\"", TableMaintenance.DROP.sql(DatabaseType.ORACLE, table));
        assertSql("DROP TABLE \"daily\".\"orders\" RESTRICT", TableMaintenance.DROP.sql(DatabaseType.H2, table));
        var escaped = new SchemaItem(SchemaItem.Kind.TABLE, null, "db`", "table`", "");
        assertSql("DELETE FROM `db```.`table```", TableMaintenance.EMPTY.sql(DatabaseType.MARIADB, escaped));
        try {
            TableMaintenance.DROP.sql(DatabaseType.MYSQL,
                    new SchemaItem(SchemaItem.Kind.TABLE, null, null, "orders", ""));
            throw new AssertionError("DROP must not use an unqualified table name");
        } catch (IllegalArgumentException expected) { }
        try {
            TableMaintenance.EMPTY.sql(DatabaseType.SQLITE,
                    new SchemaItem(SchemaItem.Kind.VIEW, null, null, "orders", ""));
            throw new AssertionError("A view cannot be emptied from table maintenance");
        } catch (IllegalArgumentException expected) { }
    }

    private static void assertSql(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void verifyGenericTableMaintenance() throws Exception {
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
                JdbcSessionTest.class.getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getDatabaseProductName" -> "Unknown SQL driver";
                    case "getIdentifierQuoteString" -> "\"";
                    case "getCatalogSeparator" -> ":";
                    case "supportsSchemasInTableDefinitions", "supportsSchemasInDataManipulation",
                            "supportsCatalogsInDataManipulation" -> true;
                    case "isCatalogAtStart", "supportsCatalogsInTableDefinitions" -> false;
                    default -> throw new AssertionError("Unexpected metadata call: " + method.getName());
                });
        Connection connection = (Connection) Proxy.newProxyInstance(
                JdbcSessionTest.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMetaData" -> metadata;
                    case "getCatalog" -> "warehouse";
                    case "getSchema" -> "sales";
                    default -> throw new AssertionError("Unexpected connection call: " + method.getName());
                });
        var table = new SchemaItem(SchemaItem.Kind.TABLE, "warehouse", "sales", "order\"items", "");
        assertSql("DELETE FROM \"sales\".\"order\"\"items\":\"warehouse\"",
                TableMaintenance.EMPTY.prepare(connection, DatabaseType.GENERIC, table).sql());
        assertSql("DROP TABLE \"sales\".\"order\"\"items\"",
                TableMaintenance.DROP.prepare(connection, DatabaseType.GENERIC, table).sql());
        try {
            TableMaintenance.DROP.prepare(connection, DatabaseType.GENERIC,
                    new SchemaItem(SchemaItem.Kind.TABLE, "other_warehouse", "sales", "items", ""));
            throw new AssertionError("Generic DROP must not fall back to the active catalog");
        } catch (SQLException expected) { }

        Path driver = Path.of("build/h2-test.jar").toAbsolutePath();
        if (!Files.isRegularFile(driver)) return;
        String url = "jdbc:h2:mem:table_maintenance_generic";
        var h2 = new ConnectionProfile("table-test", "Test", DatabaseType.GENERIC, "", 0, "", "sa",
                url, "org.h2.Driver", driver.toString(), false);
        try (JdbcSession session = JdbcSession.open(h2, new char[0])) {
            session.execute("CREATE TABLE PUBLIC.SAMPLE(id INT PRIMARY KEY)", 1);
            session.execute("INSERT INTO PUBLIC.SAMPLE VALUES(1)", 1);
            var sample = new SchemaItem(SchemaItem.Kind.TABLE, session.connection().getCatalog(), "PUBLIC", "SAMPLE", "");
            var empty = TableMaintenance.EMPTY.prepare(session, sample);
            assertSql("DELETE FROM \"PUBLIC\".\"SAMPLE\"", empty.sql());
            TableMaintenance.EMPTY.execute(session, sample, empty);
            if (!session.execute("SELECT id FROM PUBLIC.SAMPLE", 1).rows().isEmpty()) {
                throw new AssertionError("H2 through generic JDBC did not empty the selected table");
            }
            var drop = TableMaintenance.DROP.prepare(session, sample);
            assertSql("DROP TABLE \"PUBLIC\".\"SAMPLE\" RESTRICT", drop.sql());
            TableMaintenance.DROP.execute(session, sample, drop);
            if (!session.execute("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME='SAMPLE'", 1).rows().isEmpty()) {
                throw new AssertionError("H2 through generic JDBC did not drop the selected table");
            }
        }
    }

    private static void verifyMysqlCatalogSwitch(int port) throws Exception {
        var jar = java.nio.file.Path.of("third-party/mysql-connector-j-26.10.0/mysql-connector-j-26.10.0.jar").toAbsolutePath();
        var profile = new ConnectionProfile("", "Fixture MySQL", DatabaseType.MYSQL, "127.0.0.1", port, "", "root",
                "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=DISABLED", "com.mysql.cj.jdbc.Driver", jar.toString(), false);
        String wide = "adisdb_test_wide";
        String narrow = "adisdb_test_narrow";
        try (JdbcSession session = JdbcSession.open(profile, new char[0])) {
            if (session.profile().type() != DatabaseType.MYSQL) throw new AssertionError("Connector/J was not used");
            session.execute("CREATE DATABASE " + wide, 1);
            session.execute("CREATE DATABASE " + narrow, 1);
            for (String database : java.util.List.of(wide, narrow)) {
                int extra = (database.equals(wide) ? 58 : 57) - 1;
                String columns = java.util.stream.IntStream.rangeClosed(1, extra).mapToObj(i -> "c" + i + " INT DEFAULT 0")
                        .collect(java.util.stream.Collectors.joining(","));
                session.execute("CREATE TABLE " + database + ".users (id INT PRIMARY KEY," + columns + ")", 1);
                session.execute("INSERT INTO " + database + ".users (id) VALUES (" + (extra + 1) + ")", 1);
            }
            for (String database : java.util.List.of(wide, narrow, wide)) {
                JdbcDatabaseContext.applyUse(session.connection(), DatabaseType.MYSQL, "USE " + database);
                QueryResult result = session.executeEditable("SELECT * FROM users LIMIT 10", 10);
                int expected = database.equals(wide) ? 58 : 57;
                if (result.columns().size() != expected || !result.rows().get(0).get(0).equals(expected)) {
                    throw new AssertionError("Incorrect result for " + database);
                }
            }
            var selected = new SchemaItem(SchemaItem.Kind.TABLE, narrow, null, "users", "");
            TableMaintenance.EMPTY.execute(session, selected);
            if (!session.execute("SELECT id FROM " + narrow + ".users", 2).rows().isEmpty()
                    || session.execute("SELECT id FROM users", 2).rows().size() != 1) {
                throw new AssertionError("Empty table must only affect the selected database");
            }
            TableMaintenance.DROP.execute(session, selected);
            if (!session.execute("SHOW TABLES FROM " + narrow + " LIKE 'users'", 2).rows().isEmpty()
                    || session.execute("SELECT id FROM users", 2).rows().size() != 1) {
                throw new AssertionError("Drop table must only remove the selected table");
            }
            System.out.println("Connector/J: same SELECT across 58-, 57- and 58-column catalogs OK");
        }
    }

    private static ConnectionProfile profile(DatabaseType type, String username) {
        return new ConnectionProfile("", "Prueba", type, "localhost", type.defaultPort(), "", username,
                type.buildUrl("localhost", type.defaultPort(), ""), type.driverClass(), "", true);
    }

    private static void assertProperty(Properties properties, String key, String expected) {
        if (!properties.containsKey(key)) throw new AssertionError("Missing property: " + key);
        String actual = properties.getProperty(key);
        if (!expected.equals(actual)) throw new AssertionError(key + " expected [" + expected + "] but got [" + actual + "]");
    }
}
