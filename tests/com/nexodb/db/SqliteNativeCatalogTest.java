package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

/** Verifies SQLite trigger discovery through sqlite_master, outside JDBC table metadata. */
public final class SqliteNativeCatalogTest {
    public static void main(String[] args) throws Exception {
        String sql = SchemaObjectLister.sqliteTriggersSql();
        for (String required : new String[]{"sqlite_master", "type='trigger'", "tbl_name", "name NOT LIKE 'sqlite_%'"}) {
            if (!sql.contains(required)) throw new AssertionError("Falta " + required + " en el catálogo SQLite: " + sql);
        }
        if (!sql.contains("ORDER BY name")) throw new AssertionError("El catálogo SQLite debe ser determinista");
        var session = MetadataFixture.session("sqlite-native", DatabaseType.SQLITE,
                (proxy, method, values) -> MetadataFixture.rows(new String[0]));
        try {
            DatabaseAdapter adapter = DatabaseAdapters.forSession(session);
            if (!adapter.supports(MetadataCatalog.Capability.TRIGGERS))
                throw new AssertionError("SQLite no expone TRIGGERS en la matriz de capacidades");
        } finally {
            session.close();
        }
        System.out.println("SqliteNativeCatalogTest: OK (triggers via sqlite_master)");
    }
}
