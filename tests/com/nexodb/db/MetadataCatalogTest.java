package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.nexodb.MetadataFixture.equal;

/** Verifies the normalized catalog remains deterministic and read-only. */
public final class MetadataCatalogTest {
    private static final class Database implements InvocationHandler {
        int tables;

        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Exception {
            if (method.getName().equals("getTables")) {
                tables++;
                return MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"},
                        new Object[]{"clientes", "TABLE"}, new Object[]{"vw_clientes", "VIEW"});
            }
            if (method.getName().equals("getColumns")) {
                return MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME", "COLUMN_SIZE",
                                "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"},
                        new Object[]{"clientes", "id", "BIGINT", "19", "0", "0", null, "YES", "1"},
                        new Object[]{"clientes", "nombre", "VARCHAR", "100", "0", "1", "'n/a'", "NO", "2"});
            }
            if (method.getName().equals("getPrimaryKeys")) {
                return MetadataFixture.rows(new String[]{"PK_NAME", "COLUMN_NAME", "KEY_SEQ"},
                        new Object[]{"PRIMARY", "id", "1"});
            }
            if (method.getName().equals("getImportedKeys")) {
                return MetadataFixture.rows(new String[]{"FK_NAME", "FKCOLUMN_NAME", "PKTABLE_NAME", "PKCOLUMN_NAME",
                                "KEY_SEQ", "UPDATE_RULE", "DELETE_RULE"});
            }
            if (method.getName().equals("getIndexInfo")) {
                return MetadataFixture.rows(new String[]{"INDEX_NAME", "COLUMN_NAME", "ORDINAL_POSITION", "NON_UNIQUE"},
                        new Object[]{"PRIMARY", "id", "1", "false"});
            }
            throw new AssertionError("Unexpected metadata operation: " + method.getName());
        }
    }

    public static void main(String[] args) throws Exception {
        if (!MetadataCatalog.sqlServerEditionQuery().contains("SERVERPROPERTY('Edition')"))
            throw new AssertionError("SQL Server edition query must use SERVERPROPERTY");
        List<String> warnings = new ArrayList<>();
        if (!"Developer".equals(MetadataCatalog.sqlServerEdition(sqlServerEditionConnection("Developer"), "JDBC", warnings)))
            throw new AssertionError("La edición nativa de SQL Server no fue observada");
        if (!"JDBC".equals(MetadataCatalog.sqlServerEdition(sqlServerEditionConnection(null), "JDBC", warnings)))
            throw new AssertionError("El fallback JDBC de edición no fue respetado");
        Database database = new Database();
        JdbcSession session = MetadataFixture.session("catalog", DatabaseType.MYSQL, database);
        MetadataCatalog.Snapshot first = MetadataCatalog.read(session, "adisdb_test");
        MetadataCatalog.Snapshot second = MetadataCatalog.read(session, "adisdb_test");

        equal(2, database.tables);
        equal(2, first.objectCount());
        equal(2, first.columnCount());
        equal(DatabaseType.MYSQL, first.engine().type());
        equal("MySQL", first.engine().product());
        equal("tester", first.engine().user());
        equal(MetadataCatalog.PermissionState.GRANTED, first.engine().permissions().catalogRead());
        equal(MetadataCatalog.PermissionState.UNKNOWN, first.engine().permissions().write());
        equal("NOT_EXECUTED", first.engine().permissions().evidence().get("write.probe"));
        equal(true, first.relationsComplete());
        equal(1, first.relations().primaryKeys().get("table:clientes").size());
        equal(1, first.relations().indexes().get("table:clientes").size());
        equal(first.fingerprint(), second.fingerprint());
        MetadataCatalog.Snapshot selected = MetadataCatalog.read(session, "adisdb_test", Set.of("table:clientes"), MetadataCatalog.ReadOptions.fast());
        equal(1, selected.objectCount());
        equal(2, selected.columnCount());
        if (first.fingerprint().length() != 64) throw new AssertionError("Huella SHA-256 inválida");
        if (!first.capabilities().contains(MetadataCatalog.Capability.TABLES)
                || !first.capabilities().contains(MetadataCatalog.Capability.COLUMNS)
                || !first.capabilities().contains(MetadataCatalog.Capability.PRIMARY_KEYS)
                || !first.capabilities().contains(MetadataCatalog.Capability.INDEXES)) {
            throw new AssertionError("El catálogo no informó las capacidades esperadas");
        }
        if (first.capabilities().contains(MetadataCatalog.Capability.PROCEDURES))
            throw new AssertionError("No debe anunciar procedimientos sin evidencia del catálogo");
        if (!first.supportedCapabilities().contains(MetadataCatalog.Capability.PROCEDURES))
            throw new AssertionError("La matriz teórica del motor debe conservar procedimientos MySQL");
        try { first.schema().objects().put("table:otro", first.schema().objects().values().iterator().next()); throw new AssertionError("El catálogo debe ser inmutable"); }
        catch (UnsupportedOperationException expected) { }
        System.out.println("MetadataCatalogTest: OK (identidad, capacidades, huella e inmutabilidad verificadas)");
    }

    private static Connection sqlServerEditionConnection(String edition) {
        final boolean[] consumed = {false};
        ResultSet rows = (ResultSet) Proxy.newProxyInstance(MetadataCatalogTest.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "next" -> !consumed[0] && ((consumed[0] = true) || true);
                    case "getString" -> edition;
                    case "close" -> null;
                    default -> defaultValue(method.getReturnType());
                });
        PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(MetadataCatalogTest.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "executeQuery" -> rows;
                    case "close" -> null;
                    default -> defaultValue(method.getReturnType());
                });
        return (Connection) Proxy.newProxyInstance(MetadataCatalogTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "prepareStatement" -> statement;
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
