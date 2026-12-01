package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.sql.ResultSet;
import java.sql.SQLFeatureNotSupportedException;

/** Contract test for the real JDBC adapter facade; no capability is mocked. */
public final class DatabaseAdapterTest {
    private static final class Metadata implements InvocationHandler {
        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Exception {
            return switch (method.getName()) {
                case "getTables" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"},
                        new Object[]{"clientes", "TABLE"});
                case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME",
                        "COLUMN_SIZE", "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"},
                        new Object[]{"clientes", "id", "INTEGER", "10", "0", "0", null, "YES", "1"});
                case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[0]);
                default -> throw new AssertionError("Unexpected metadata operation: " + method.getName());
            };
        }
    }

    public static void main(String[] args) throws Exception {
        JdbcSession session = MetadataFixture.session("adapter", DatabaseType.MYSQL, new Metadata());
        DatabaseAdapter adapter = DatabaseAdapters.forSession(session);
        if (!(adapter instanceof JdbcDatabaseAdapter)) throw new AssertionError("La fábrica no creó el adaptador JDBC");
        if (!"jdbc/mysql".equals(adapter.id()) || adapter.type() != DatabaseType.MYSQL)
            throw new AssertionError("Identidad del adaptador incorrecta");
        var snapshot = adapter.readCatalog("adisdb_test", null, MetadataCatalog.ReadOptions.fast());
        if (snapshot.objectCount() != 1 || !snapshot.capabilities().contains(MetadataCatalog.Capability.TABLES))
            throw new AssertionError("El adaptador no delegó el catálogo normalizado");
        if (adapter.listObjects("adisdb_test", "", DatabaseAdapter.ObjectGroup.TABLES).size() != 1)
            throw new AssertionError("El adaptador no delegó el listado nativo de tablas");
        try {
            adapter.listObjects("adisdb_test", "", DatabaseAdapter.ObjectGroup.PACKAGES);
            throw new AssertionError("Un grupo no soportado no debe aparentar estar vacío");
        } catch (SQLFeatureNotSupportedException expected) { }
        if (!adapter.supports(MetadataCatalog.Capability.PROCEDURES))
            throw new AssertionError("La matriz MySQL no llegó al adaptador");
        session.close();
        System.out.println("DatabaseAdapterTest: OK (fachada JDBC, identidad y catálogo normalizado)");
        System.exit(0);
    }
}
