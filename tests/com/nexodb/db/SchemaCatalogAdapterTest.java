package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

/** Verifies schema enumeration at the adapter boundary without assuming one engine catalog. */
public final class SchemaCatalogAdapterTest {
    public static void main(String[] args) throws Exception {
        var session = MetadataFixture.session("schemas", DatabaseType.POSTGRESQL,
                (proxy, method, values) -> "getSchemas".equals(method.getName())
                        ? MetadataFixture.rows(new String[]{"TABLE_SCHEM", "TABLE_CATALOG"},
                        new Object[]{"z_reporting", "db1"}, new Object[]{"app", "db1"})
                        : defaultValue(method.getReturnType()));
        try {
            var schemas = DatabaseAdapters.forSession(session).listObjects("db1", "", DatabaseAdapter.ObjectGroup.SCHEMAS);
            if (schemas.size() != 2 || !"app".equals(schemas.get(0).name())
                    || !"Esquema".equals(schemas.get(0).remarks()))
                throw new AssertionError("El adaptador no normalizó los esquemas JDBC");
        } finally {
            session.close();
        }
        System.out.println("SchemaCatalogAdapterTest: OK (enumeración JDBC de esquemas normalizada)");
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
