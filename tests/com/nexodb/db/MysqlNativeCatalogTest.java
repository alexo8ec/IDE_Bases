package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

/** Verifies the MySQL/MariaDB native catalog contract without claiming a live server. */
public final class MysqlNativeCatalogTest {
    public static void main(String[] args) throws Exception {
        String routines = SchemaObjectLister.mysqlRoutineSql("ventas", true);
        if (!routines.contains("information_schema.ROUTINES")
                || !routines.contains("ROUTINE_TYPE='PROCEDURE'")
                || !routines.contains("ROUTINE_SCHEMA=?")) {
            throw new AssertionError("El adaptador no filtra procedimientos MySQL por esquema");
        }
        String functions = SchemaObjectLister.mysqlRoutineSql("ventas", false);
        if (!functions.contains("ROUTINE_TYPE='FUNCTION'"))
            throw new AssertionError("El adaptador no filtra funciones MySQL");
        if (SchemaObjectLister.mysqlTriggersSql("").contains("?"))
            throw new AssertionError("Los triggers sin esquema no deben recibir parámetro");
        if (!SchemaObjectLister.mysqlEventsSql("ventas").contains("EVENT_SCHEMA=?"))
            throw new AssertionError("Los eventos MySQL deben filtrar el esquema");

        var session = MetadataFixture.session("mysql-native", DatabaseType.MYSQL,
                (proxy, method, values) -> MetadataFixture.rows(new String[0]));
        try {
            DatabaseAdapter adapter = DatabaseAdapters.forSession(session);
            if (!adapter.supports(MetadataCatalog.Capability.EVENTS))
                throw new AssertionError("MySQL no expone EVENTS en la matriz de capacidades");
        } finally {
            session.close();
        }
        System.out.println("MysqlNativeCatalogTest: OK (routines, triggers y eventos via information_schema)");
    }
}
