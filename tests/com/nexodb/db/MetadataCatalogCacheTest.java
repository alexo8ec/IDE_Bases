package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;

/** Verifies short-lived catalog reuse and explicit invalidation. */
public final class MetadataCatalogCacheTest {
    private static final class Database implements InvocationHandler {
        int tables;

        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Exception {
            return switch (method.getName()) {
                case "getTables" -> { tables++; yield MetadataFixture.rows(
                        new String[]{"TABLE_NAME", "TABLE_TYPE"}, new Object[]{"clientes", "TABLE"}); }
                case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME",
                        "COLUMN_SIZE", "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"},
                        new Object[]{"clientes", "id", "INTEGER", "10", "0", "0", null, "NO", "1"});
                case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[]{
                        method.getName().equals("getPrimaryKeys") ? "PK_NAME" : method.getName().equals("getImportedKeys") ? "FK_NAME" : "INDEX_NAME"});
                default -> throw new AssertionError("Unexpected metadata operation: " + method.getName());
            };
        }
    }

    public static void main(String[] args) throws Exception {
        Database database = new Database();
        JdbcSession session = MetadataFixture.session("cache", DatabaseType.MYSQL, database);
        MetadataCatalog.clearCache();
        MetadataCatalog.Snapshot first = MetadataCatalog.readCached(session, "db1", MetadataCatalog.ReadOptions.fast(), 30_000);
        MetadataCatalog.Snapshot second = MetadataCatalog.readCached(session, "db1", MetadataCatalog.ReadOptions.fast(), 30_000);
        if (first != second || database.tables != 1) throw new AssertionError("El catálogo no se reutilizó dentro del TTL");
        MetadataCatalog.invalidate(session, "db1");
        MetadataCatalog.Snapshot third = MetadataCatalog.readCached(session, "db1", MetadataCatalog.ReadOptions.fast(), 30_000);
        if (third == second || database.tables != 2) throw new AssertionError("La invalidación no forzó una lectura nueva");
        try { MetadataCatalog.readCached(session, "db1", MetadataCatalog.ReadOptions.fast(), -1); throw new AssertionError("TTL negativo aceptado"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("MetadataCatalogCacheTest: OK (TTL, identidad de snapshot e invalidación explícita)");
    }
}
