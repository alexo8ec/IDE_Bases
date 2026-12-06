package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.util.AuditLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Objects;

public final class StoredObjectServiceTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && (args[0].equals("--mariadb") || args[0].equals("--mysql"))) {
            var engine = args[0].equals("--mysql") ? DatabaseType.MYSQL : DatabaseType.MARIADB;
            verifyNative(engine, Integer.parseInt(args[1]), Path.of(args[2]).toRealPath());
            return;
        }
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
        var sqlView = new SchemaItem(SchemaItem.Kind.VIEW, "database]one", "dbo", "v", "");
        equal("EXEC [database]]one].sys.sp_executesql N'DROP VIEW [dbo].[v]';",
                StoredObjectService.inCatalog(DatabaseType.SQLSERVER, sqlView, StoredObjectService.dropSql(sqlView)));
        equal("EXEC [database]]one].sys.sp_executesql N'EXEC sys.sp_rename N''[dbo].[v]'', N''it''''s'', N''OBJECT'';';",
                StoredObjectService.inCatalog(DatabaseType.SQLSERVER, sqlView, StoredObjectService.renameSql(sqlView, "it's")));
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

    private static void verifyNative(DatabaseType engine, int port, Path expectedData) throws Exception {
        if (port <= 1024 || port == 3306) throw new IllegalArgumentException("Se requiere el laboratorio temporal.");
        boolean mysql = engine == DatabaseType.MYSQL;
        String password = mysql ? System.getenv("ADISDB_QA_MYSQL_PASSWORD") : "";
        if (password == null || (mysql && password.isBlank())) throw new IllegalArgumentException("Falta la contraseña temporal.");
        var profile = nativeProfile(engine, port, "", mysql ? "adisdb_fixture" : "root");
        Path audit = Files.createTempDirectory("adisdb-objects-audit-");
        String settings = System.setProperty("nexodb.settingsFile", audit.resolve("settings.properties").toString());
        String persistence = System.clearProperty("nexodb.disableDraftPersistence");
        try (var session = JdbcSession.open(profile, password.toCharArray()); var peer = JdbcSession.open(profile, password.toCharArray())) {
            var connection = session.connection();
            String version = StoredObjectService.scalar(connection, "SELECT VERSION()");
            if (!Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir")).toRealPath().equals(expectedData)
                    || mysql == version.contains("MariaDB")) {
                throw new IllegalStateException("El servidor no pertenece al laboratorio temporal.");
            }
            exec(session, "CREATE DATABASE qa_left", "CREATE DATABASE qa_right",
                    "CREATE VIEW qa_left.reviewed AS SELECT 10 AS value",
                    "CREATE VIEW qa_right.reviewed AS SELECT 90 AS value");
            connection.setCatalog("qa_right");
            var view = new SchemaItem(SchemaItem.Kind.VIEW, "qa_left", null, "reviewed", "");
            String peerCatalog = peer.connection().getCatalog();
            equal(StoredObjectService.read(session, view).hash(), StoredObjectService.read(peer, view).hash());
            equal(peerCatalog, peer.connection().getCatalog());
            var stale = StoredObjectWriteReview.rename(session, view, "renamed");
            reject(() -> stale.execute(session, "reviewed"), "nombre escrito");
            reject(() -> stale.execute(peer, stale.target()), "Cambió la sesión");
            exec(peer, "ALTER VIEW qa_left.reviewed AS SELECT 20 AS value");
            reject(() -> stale.execute(session, stale.target()), "definición del objeto cambió");
            equal("20", StoredObjectService.scalar(connection, "SELECT value FROM qa_left.reviewed"));

            var beforeTransaction = StoredObjectWriteReview.drop(session, view);
            exec(session, "START TRANSACTION");
            reject(() -> StoredObjectWriteReview.drop(session, view), "Finaliza la transacción");
            exec(session, "ROLLBACK");
            reject(() -> beforeTransaction.execute(session, beforeTransaction.target()), "Cambió la sesión");

            var original = StoredObjectService.read(session, view);
            var save = StoredObjectWriteReview.save(session, view, "CREATE VIEW qa_left.reviewed AS SELECT 30 AS value", original);
            save.execute(session, save.target());
            equal("qa_right", connection.getCatalog());
            equal("30", StoredObjectService.scalar(connection, "SELECT value FROM qa_left.reviewed"));
            equal("90", StoredObjectService.scalar(connection, "SELECT value FROM qa_right.reviewed"));
            reject(() -> save.execute(session, save.target()), "Cambió la sesión");

            var routine = new SchemaItem(SchemaItem.Kind.PROCEDURE, "qa_left", null, "qa_proc", "");
            String procedure = "CREATE PROCEDURE qa_left.qa_proc() SELECT 37 AS value";
            var create = StoredObjectWriteReview.save(session, routine, procedure, null);
            create.execute(session, create.target());
            var edit = StoredObjectWriteReview.save(session, routine, procedure.replace("37", "38"),
                    StoredObjectService.read(session, routine));
            edit.execute(session, edit.target());
            equal("38", StoredObjectService.scalar(connection, "CALL qa_left.qa_proc()"));

            var rename = StoredObjectWriteReview.rename(session, view, "renamed");
            rename.execute(session, rename.target());
            equal("30", StoredObjectService.scalar(connection, "SELECT value FROM qa_left.renamed"));
            var renamed = new SchemaItem(SchemaItem.Kind.VIEW, "qa_left", null, "renamed", "");
            var drop = StoredObjectWriteReview.drop(session, renamed);
            drop.execute(session, drop.target());
            equal("0", StoredObjectService.scalar(connection,
                    "SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA='qa_left' AND TABLE_NAME='renamed'"));
            equal("90", StoredObjectService.scalar(connection, "SELECT value FROM qa_right.reviewed"));
            verifyEffectivePermissions(engine, port, session);

            var entries = AuditLog.configured().entries().stream().filter(entry -> entry.scope().equals(drop.target())).toList();
            var approved = entries.get(entries.size() - 2);
            var applied = entries.get(entries.size() - 1);
            equal("STORED_OBJECT_DROP", approved.action());
            equal("APPROVED", approved.outcome());
            equal("APPLIED", applied.outcome());
            equal(approved.fingerprint(), applied.fingerprint());
            if (Files.readString(audit.resolve("audit-log.properties")).contains("SELECT")) {
                throw new AssertionError("Audit contains stored-program SQL");
            }
            System.out.println("StoredObjectServiceTest: " + engine + " " + version
                    + " OK (target confirmation, definition drift, transactional context, save, rename, drop, privileges and audit)");
        } finally {
            restore("nexodb.settingsFile", settings);
            restore("nexodb.disableDraftPersistence", persistence);
            Files.deleteIfExists(audit.resolve("audit-log.properties"));
            Files.deleteIfExists(audit);
        }
    }

    private static ConnectionProfile nativeProfile(DatabaseType engine, int port, String database, String user) {
        boolean mysql = engine == DatabaseType.MYSQL;
        String driver = mysql ? "mysql-connector-j-26.10.0.jar" : "mariadb-java-client-4.0.0.jar";
        return new ConnectionProfile("objects-qa-" + user, "Objetos QA", engine, "127.0.0.1", port, database, user,
                engine.buildUrl("127.0.0.1", port, database) + (mysql ? "?sslMode=REQUIRED" : ""),
                engine.driverClass(), Path.of("build/drivers", driver).toAbsolutePath().toString(), false);
    }

    private static void verifyEffectivePermissions(DatabaseType engine, int port, JdbcSession owner) throws Exception {
        String secret = java.util.UUID.randomUUID().toString();
        exec(owner, "CREATE USER 'qa_reader'@'127.0.0.1' IDENTIFIED BY '" + secret + "'",
                "GRANT SELECT, SHOW VIEW ON qa_right.* TO 'qa_reader'@'127.0.0.1'");
        try (var reader = JdbcSession.open(nativeProfile(engine, port, "qa_right", "qa_reader"), secret.toCharArray())) {
            var view = new SchemaItem(SchemaItem.Kind.VIEW, "qa_right", null, "reviewed", "");
            var drop = StoredObjectWriteReview.drop(reader, view);
            try {
                drop.execute(reader, drop.target());
                throw new AssertionError("A reading account dropped the object");
            } catch (SQLException denied) {
                equal(1142, denied.getErrorCode());
            }
            equal("90", StoredObjectService.scalar(reader.connection(), "SELECT value FROM reviewed"));
        }
    }

    private static void restore(String property, String previous) {
        if (previous == null) System.clearProperty(property);
        else System.setProperty(property, previous);
    }

    private static void exec(JdbcSession session, String... statements) throws Exception {
        for (String statement : statements) StoredObjectService.exec(session.connection(), statement);
    }

    private static void reject(SqlAction action, String message) throws Exception {
        try {
            action.run();
            throw new AssertionError("Expected rejection: " + message);
        } catch (SQLException expected) {
            if (!expected.getMessage().contains(message)) throw expected;
        }
    }

    @FunctionalInterface
    private interface SqlAction { void run() throws Exception; }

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
