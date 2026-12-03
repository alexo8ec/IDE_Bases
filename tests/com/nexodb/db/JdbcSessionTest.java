package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.AuthenticationMode;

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
        if (args.length == 2 && args[0].equals("--mysql-fixture")) verifyMysqlCatalogSwitch(Integer.parseInt(args[1]));
        System.out.println("JdbcSessionTest: OK");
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
