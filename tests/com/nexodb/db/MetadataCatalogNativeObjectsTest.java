package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.lang.reflect.*;
import java.net.URLClassLoader;
import java.sql.*;
import java.util.*;

/** Verifies that native PostgreSQL objects become observed catalog evidence. */
public final class MetadataCatalogNativeObjectsTest {
    private static final List<String> SQL_LOG = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
                MetadataCatalogNativeObjectsTest.class.getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getTables" -> MetadataFixture.rows(new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS"});
                    case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME", "COLUMN_SIZE", "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"});
                    case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[0]);
                    case "getDatabaseProductName" -> "PostgreSQL";
                    case "getDatabaseProductVersion" -> "16.3";
                    case "getDriverName" -> "PostgreSQL JDBC";
                    case "getDriverVersion" -> "42.7.8";
                    case "getUserName" -> "app_user";
                    case "getIdentifierQuoteString", "getSearchStringEscape" -> "\"";
                    default -> defaultValue(method.getReturnType());
                });
        Connection connection = (Connection) Proxy.newProxyInstance(
                MetadataCatalogNativeObjectsTest.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getMetaData" -> metadata;
                    case "getSchema" -> "public";
                    case "getCatalog" -> "db1";
                    case "isReadOnly" -> false;
                    case "getAutoCommit" -> true;
                    case "prepareStatement" -> statement(Objects.toString(values[0], ""));
                    case "close" -> null;
                    default -> defaultValue(method.getReturnType());
                });
        ConnectionProfile profile = new ConnectionProfile("native", "native", DatabaseType.POSTGRESQL,
                "localhost", 5432, "db1", "app_user", "jdbc:postgresql://localhost/db1", "", "", true);
        Constructor<JdbcSession> constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, URLClassLoader.class);
        constructor.setAccessible(true);
        JdbcSession session = constructor.newInstance(profile, connection, null);
        try {
            MetadataCatalog.Snapshot snapshot = MetadataCatalog.read(session, "db1", null, MetadataCatalog.ReadOptions.full());
            if (snapshot.nativeObjectCount() < 4) throw new AssertionError("No se observaron suficientes objetos PostgreSQL nativos");
            if (!snapshot.capabilities().contains(MetadataCatalog.Capability.FUNCTIONS)
                    || !snapshot.capabilities().contains(MetadataCatalog.Capability.MATERIALIZED_VIEWS)
                    || !snapshot.capabilities().contains(MetadataCatalog.Capability.SEQUENCES)) {
                throw new AssertionError("Las capacidades nativas observadas no llegaron al snapshot");
            }
            if (snapshot.nativeObjects().stream().noneMatch(object -> "reporting".equalsIgnoreCase(object.schema()))) {
                throw new AssertionError("El catálogo nativo no conservó objetos de un segundo esquema visible");
            }
            if (SQL_LOG.stream().filter(sql -> sql.contains("pg_catalog")).anyMatch(sql -> sql.contains("?"))) {
                throw new AssertionError("PostgreSQL restringió el catálogo nativo al esquema actual");
            }
        } finally {
            session.close();
        }
        System.out.println("MetadataCatalogNativeObjectsTest: OK (objetos nativos y capacidades observadas)");
    }

    private static PreparedStatement statement(String sql) throws Exception {
        SQL_LOG.add(sql);
        ResultSet rows = MetadataFixture.rows(new String[]{"OWNER", "NAME", "DETAIL", "OVERLOAD"},
                new Object[]{"public", "native_object", "argument", "1"},
                new Object[]{"reporting", "reporting_object", "argument", "2"});
        if (sql.contains("pg_depend")) rows = MetadataFixture.rows(new String[]{"A", "B", "C", "D", "E", "F", "G", "H"});
        ResultSet result = rows;
        return (PreparedStatement) Proxy.newProxyInstance(MetadataCatalogNativeObjectsTest.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, (proxy, method, values) -> switch (method.getName()) {
                    case "executeQuery" -> result;
                    case "setString", "close" -> null;
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return '\0';
        return null;
    }
}
