package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.util.Objects;

public final class StoredObjectServiceTest {
    public static void main(String[] args) throws Exception {
        String mysql = "CREATE OR REPLACE ALGORITHM = UNDEFINED DEFINER = `user`@`host` SQL SECURITY DEFINER VIEW `db`.`ventas` AS SELECT 1 AS id";
        equal("ALTER ALGORITHM = UNDEFINED DEFINER = `user`@`host` SQL SECURITY DEFINER VIEW `db`.`ventas` AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.MYSQL, SchemaItem.Kind.VIEW, mysql));
        equal("ALTER ALGORITHM = UNDEFINED DEFINER = `user`@`host` SQL SECURITY DEFINER VIEW `db`.`ventas` AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.MARIADB, SchemaItem.Kind.VIEW, mysql));

        String portable = "CREATE VIEW ventas AS SELECT 1 AS id";
        equal("CREATE OR REPLACE VIEW ventas AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.POSTGRESQL, SchemaItem.Kind.VIEW, portable));
        equal("CREATE OR REPLACE VIEW ventas AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.ORACLE, SchemaItem.Kind.VIEW, portable));
        equal("CREATE OR REPLACE VIEW ventas AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.H2, SchemaItem.Kind.VIEW, portable));
        equal("CREATE OR ALTER VIEW ventas AS SELECT 1 AS id",
                StoredObjectService.replacementDdl(DatabaseType.SQLSERVER, SchemaItem.Kind.VIEW, portable));

        String event = "CREATE DEFINER = `user`@`host` EVENT `db`.`daily` ON SCHEDULE EVERY 1 DAY DO SELECT 1";
        equal("ALTER DEFINER = `user`@`host` EVENT `db`.`daily` ON SCHEDULE EVERY 1 DAY DO SELECT 1",
                StoredObjectService.replacementDdl(DatabaseType.MARIADB, SchemaItem.Kind.EVENT, event));

        rejected(DatabaseType.SQLITE, portable, "SQLite");
        rejected(DatabaseType.GENERIC, portable, "no ofrece");
        String routine = "CREATE DEFINER=`user`@`host` FUNCTION `scale`(value INT, rate INT) RETURNS INT "
                + "DETERMINISTIC NO SQL BEGIN RETURN value * rate + 1; END";
        String pg = RoutineTransfer.draft(DatabaseType.MYSQL, DatabaseType.POSTGRESQL, SchemaItem.Kind.FUNCTION,
                routine, "public", "scale");
        if (!pg.contains("CREATE FUNCTION \"public\".\"scale\"(adisdb_p1 INTEGER, adisdb_p2 INTEGER)")
                || !pg.contains("SELECT adisdb_p1 * adisdb_p2 + 1") || pg.contains("`user`")) throw new AssertionError(pg);
        String tsql = RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.SQLSERVER, SchemaItem.Kind.FUNCTION,
                routine, "dbo", "scale");
        if (!tsql.contains("[dbo].[scale]") || !tsql.contains("RETURN @adisdb_p1 * @adisdb_p2 + 1;")) throw new AssertionError(tsql);
        var tsqlBatches = com.nexodb.util.SqlText.executionStatements(tsql + "\nSELECT 1; SELECT 2;", DatabaseType.SQLSERVER);
        equal(3, tsqlBatches.size());
        if (!tsqlBatches.get(0).endsWith("END")) throw new AssertionError(tsqlBatches);
        String procedure = "CREATE PROCEDURE old.exportar() BEGIN SELECT 'old.items' FROM old.items "
                + "JOIN compras.precios p ON p.id=1; CALL old.actualizar(); END";
        String draft = RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MYSQL, SchemaItem.Kind.PROCEDURE,
                procedure, "old", "new", "exportar");
        if (!draft.contains("FROM `new`.items") || !draft.contains("CALL `new`.actualizar()")
                || !draft.contains("'old.items'") || !draft.contains("JOIN compras.precios")
                || !draft.contains("Dependencias externas que debes comprobar: compras.")) throw new AssertionError(draft);
        equal(1, com.nexodb.util.SqlText.executionStatements(draft, DatabaseType.MARIADB).size());
        String dynamicSql = "PREPARE prep FROM 'SELECT ''old.items'' FROM old.items JOIN other.logs l ON 1=1'; "
                + "EXECUTE IMMEDIATE 'SELECT * FROM old.items WHERE id=?' USING 7; "
                + "PREPARE unknown FROM @sql; DEALLOCATE PREPARE prep;";
        var dynamic = SqlScriptTools.mysqlRoutineDependencies(dynamicSql, "old", "new");
        equal(2, dynamic.remapped());
        equal(1, dynamic.unresolvedDynamic());
        equal(java.util.List.of("other"), dynamic.external());
        if (!dynamic.sql().contains("SELECT ''old.items'' FROM "+StoredObjectService.quote("new")+".items")
                || !dynamic.sql().contains("FROM "+StoredObjectService.quote("new")+".items WHERE id=?")
                || !dynamic.sql().contains("FROM @sql")) throw new AssertionError(dynamic.sql());
        String pgDdl = "CREATE UNIQUE INDEX origin ON public.items USING btree (lower(label)) INCLUDE (qty) WHERE (qty > 0)";
        equal("USING btree (lower(label)) INCLUDE (qty) WHERE (qty > 0)", IndexTransfer.indexBody(pgDdl, "items", true));
        try {
            RoutineTransfer.draft(DatabaseType.MYSQL, DatabaseType.POSTGRESQL, SchemaItem.Kind.FUNCTION,
                    routine.replace("value * rate + 1", "value / rate"), "public", "scale");
            throw new AssertionError("Se aceptó una división con semántica distinta entre motores");
        } catch (IllegalArgumentException expected) { }
        System.out.println("StoredObjectServiceTest: OK (DDL de reemplazo específico por motor)");
    }

    private static void rejected(DatabaseType type, String sql, String message) {
        try {
            StoredObjectService.replacementDdl(type, SchemaItem.Kind.VIEW, sql);
            throw new AssertionError("Se aceptó un reemplazo inseguro para " + type);
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains(message)) throw new AssertionError(expected.getMessage());
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
