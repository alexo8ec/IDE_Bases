package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.TransferCompatibilityPolicy;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.nio.file.Path;
import java.sql.Statement;

/** Exercises replacement through an isolated H2 staging table. */
public final class TableCopyStagingTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && "--mariadb".equals(args[0])) {
            verifyMariaDb(Integer.parseInt(args[1]), Path.of(args[2]).toRealPath());
            return;
        }
        ConnectionProfile sourceProfile = profile("stage-source");
        ConnectionProfile targetProfile = profile("stage-target");
        try (JdbcSession source = JdbcSession.open(sourceProfile, new char[0]);
             JdbcSession target = JdbcSession.open(targetProfile, new char[0])) {
            try (Statement sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT CHECK(qty >= 0))");
                sql.execute("CREATE UNIQUE INDEX ux_items_label ON items(label DESC)");
                sql.execute("CREATE INDEX ix_items_qty ON items(qty DESC, id ASC)");
                sql.execute("INSERT INTO items VALUES (1, 'nuevo', 10), (2, 'otro', 20)");
            }
            try (Statement sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT)");
                sql.execute("INSERT INTO items VALUES (9, 'anterior', 99)");
            }
            var table = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "ITEMS", "");
            var report = TableCopyDialog.copyTable(source, table, target, "PUBLIC", "ITEMS", true, true, true, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            if (!report.warnings().stream().anyMatch(value -> value.contains("staging")))
                throw new AssertionError("No se informó el reemplazo protegido por staging");
            try (var indexes = target.connection().getMetaData().getIndexInfo(null, "PUBLIC", "ITEMS", false, true)) {
                boolean uniqueLabel = false, orderedQuantity = false;
                while (indexes.next()) {
                    String column = indexes.getString("COLUMN_NAME");
                    uniqueLabel |= "LABEL".equals(column) && !indexes.getBoolean("NON_UNIQUE");
                    orderedQuantity |= "QTY".equals(column) && "D".equals(indexes.getString("ASC_OR_DESC"));
                }
                if (!uniqueLabel || !orderedQuantity) throw new AssertionError("No se conservaron los índices copiados");
            }
            try (Statement sql = target.connection().createStatement(); var rows = sql.executeQuery("SELECT id,label,qty FROM PUBLIC.ITEMS ORDER BY id")) {
                if (!rows.next() || rows.getInt(1) != 1 || !"nuevo".equals(rows.getString(2)) || rows.getInt(3) != 10)
                    throw new AssertionError("La primera fila no llegó al destino");
                if (!rows.next() || rows.getInt(1) != 2 || !"otro".equals(rows.getString(2)) || rows.getInt(3) != 20)
                    throw new AssertionError("La segunda fila no llegó al destino");
                if (rows.next()) throw new AssertionError("El destino conserva filas antiguas");
            }
            try (var sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO ITEMS VALUES(8,'negativo',-1)"), "Check constraint");
            }
            source.setAutoCommit(false);
            source.execute("INSERT INTO PUBLIC.ITEMS VALUES (3, 'pendiente', 30)", 1);
            try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = source.openAuxiliary(false)) {
                var duplicate = TableCopyDialog.copyTable(reader, table, writer, "PUBLIC", "ITEMS_COPY",
                        true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                if (duplicate.inserted() != 2 || source.getAutoCommit()) {
                    throw new AssertionError("La copia debe leer solo filas confirmadas y preservar la transacción de la consulta");
                }
            }
            source.rollback();
            source.setAutoCommit(true);
            if (source.execute("SELECT * FROM PUBLIC.ITEMS", 5).rows().size() != 2
                    || source.execute("SELECT * FROM PUBLIC.ITEMS_COPY", 5).rows().size() != 2) {
                throw new AssertionError("La copia debe sobrevivir al rollback de la consulta original");
            }
            Path sqliteDriver = Path.of("build/sqlite-test.jar").toAbsolutePath();
            if (java.nio.file.Files.isRegularFile(sqliteDriver)) {
                verifyCrossEngine(source, table, sqliteDriver);
                verifySqliteIndexDefinitions(sqliteDriver);
            }
            verifyReferences(source, target);
        }
        System.out.println("TableCopyStagingTest: OK (reemplazo H2 y duplicado aislado)");
    }

    private static void verifyReferences(JdbcSession source, JdbcSession target) throws Exception {
        try (var sql = source.connection().createStatement()) {
            sql.execute("CREATE TABLE parent_pair(a INT, b INT, PRIMARY KEY(a,b))");
            sql.execute("CREATE TABLE linked(id INT PRIMARY KEY, a INT, b INT, "
                    + "CONSTRAINT linked_parent FOREIGN KEY(a,b) REFERENCES parent_pair(a,b) ON DELETE CASCADE)");
            sql.execute("INSERT INTO parent_pair VALUES(1,2)");
            sql.execute("INSERT INTO linked VALUES(9,1,2)");
        }
        try (var sql = target.connection().createStatement()) {
            sql.execute("CREATE TABLE parent_pair(a INT, b INT, PRIMARY KEY(a,b))");
            sql.execute("INSERT INTO parent_pair VALUES(1,2)");
        }
        var item = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "LINKED", "");
        TableCopyDialog.copyTable(source, item, target, "PUBLIC", "LINKED_COPY", true, true, false, false,
                TransferCompatibilityPolicy.Mode.STRICT);
        try (var sql = target.connection().createStatement()) {
            expectSqlError(() -> sql.execute("INSERT INTO linked_copy VALUES(10,2,1)"), "referential");
            sql.execute("CREATE TABLE inbound(id INT PRIMARY KEY, link INT REFERENCES linked_copy(id))");
            sql.execute("INSERT INTO inbound VALUES(1,9)");
            expectSqlError(() -> TableCopyDialog.copyTable(source, item, target, "PUBLIC", "LINKED_COPY",
                    true, true, true, false, TransferCompatibilityPolicy.Mode.STRICT), "INBOUND");
            try (var rows = sql.executeQuery("SELECT link FROM inbound")) {
                if (!rows.next() || rows.getInt(1) != 9) throw new AssertionError("Se perdió la relación entrante");
            }
            sql.execute("DROP TABLE inbound");
            sql.execute("DELETE FROM parent_pair WHERE a=1 AND b=2");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM linked_copy")) {
                if (!rows.next() || rows.getInt(1) != 0) throw new AssertionError("Se perdió la eliminación en cascada");
            }
        }
        System.out.println("TableCopyStagingTest: OK (referencia compuesta, cascada y protección de relaciones entrantes)");
    }

    private static void verifySqliteIndexDefinitions(Path driver) throws Exception {
        Path src = java.nio.file.Files.createTempFile("adisdb-index-src-", ".sqlite");
        Path dst = java.nio.file.Files.createTempFile("adisdb-index-dst-", ".sqlite");
        try (JdbcSession source = JdbcSession.open(sqlite(src, driver), new char[0]);
             JdbcSession target = JdbcSession.open(sqlite(dst, driver), new char[0])) {
            try (var sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE [old name](id INTEGER PRIMARY KEY, label TEXT CHECK(instr(label, ')')=0), "
                        + "active INTEGER, CHECK(active IN (0,1)))");
                sql.execute("CREATE UNIQUE INDEX [odd index] ON [old name](lower(label)) WHERE active = 1");
                sql.execute("INSERT INTO [old name] VALUES (1, 'X', 1), (2, 'x', 0)");
            }
            var item = new SchemaItem(SchemaItem.Kind.TABLE, null, "main", "old name", "");
            TableCopyDialog.copyTable(source, item, target, "main", "new name", true, true, false, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            try (var sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (3, 'x', 1)"), "UNIQUE");
                sql.execute("INSERT INTO [new name] VALUES (3, 'X', 0)");
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (4, 'X', 2)"), "CHECK");
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (4, ')', 0)"), "CHECK");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(src);
            java.nio.file.Files.deleteIfExists(dst);
        }
        System.out.println("TableCopyStagingTest: OK (SQLite → SQLite: índice funcional, parcial y único)");
    }

    private static ConnectionProfile sqlite(Path file, Path driver) {
        return new ConnectionProfile(file.toString(), "SQLite de prueba", DatabaseType.SQLITE, "", 0,
                file.toString(), "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), false);
    }

    private static void verifyMariaDb(int port, Path expectedDirectory) throws Exception {
        if (port <= 1024 || port == 3306) throw new IllegalArgumentException("Usa el puerto aislado de pruebas");
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String from = "adisdb_from_" + suffix, to = "adisdb_to_" + suffix;
        try (JdbcSession admin = JdbcSession.open(mariaDb(port, ""), new char[0]);
             var sql = admin.connection().createStatement()) {
            try (var rows = sql.executeQuery("SELECT @@datadir, VERSION()")) {
                if (!rows.next() || !Path.of(rows.getString(1)).toRealPath().equals(expectedDirectory)) {
                    throw new IllegalStateException("El servidor no pertenece a la instancia aislada.");
                }
                System.out.println("MariaDB aislada " + rows.getString(2));
            }
            sql.execute("CREATE DATABASE " + from);
            try {
                sql.execute("CREATE DATABASE " + to);
                try (JdbcSession source = JdbcSession.open(mariaDb(port, from), new char[0]);
                     JdbcSession target = JdbcSession.open(mariaDb(port, to), new char[0]);
                     var original = source.connection().createStatement();
                     var copied = target.connection().createStatement()) {
                    original.execute("CREATE TABLE notes(id INT PRIMARY KEY,label VARCHAR(40) NOT NULL, UNIQUE KEY ux_label(label(3))) ENGINE=InnoDB");
                    original.execute("INSERT INTO notes VALUES (1,'abc-first')");
                    TableCopyDialog.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "notes", ""),
                            target, to, "notes", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO notes VALUES(2,'abc-second')"), "Duplicate");
                    copied.execute("INSERT INTO notes VALUES(2,'xyz')");
                    original.execute("CREATE TABLE limits(id INT PRIMARY KEY, qty INT CHECK(qty>=0))");
                    TableCopyDialog.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "limits", ""),
                            target, to, "limits", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO limits VALUES(1,-1)"), "CONSTRAINT");
                    original.execute("CREATE TABLE child(id INT PRIMARY KEY, note INT, "
                            + "CONSTRAINT fk_child_note FOREIGN KEY(note) REFERENCES notes(id) ON DELETE CASCADE) ENGINE=InnoDB");
                    original.execute("INSERT INTO child VALUES (1,1)");
                    TableCopyDialog.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "child", ""),
                            target, to, "child", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO child VALUES(2,9)"), "foreign key");

                    original.execute("CREATE PROCEDURE count_notes() SELECT COUNT(*) FROM `" + from + "`.`notes`");
                    var routine = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_notes", "");
                    var definition = com.nexodb.db.StoredObjectService.read(source, routine);
                    String draft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            routine.kind(), definition.sql(), from, to, routine.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(draft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_notes()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("La rutina consultó la base de origen");
                    }
                    original.execute("CREATE PROCEDURE count_dynamic() BEGIN PREPARE s FROM 'SELECT COUNT(*) FROM "
                            + from + ".notes'; EXECUTE s; DEALLOCATE PREPARE s; END");
                    var dynamic = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_dynamic", "");
                    var dynamicDefinition = com.nexodb.db.StoredObjectService.read(source, dynamic);
                    String dynamicDraft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            dynamic.kind(), dynamicDefinition.sql(), from, to, dynamic.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(dynamicDraft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_dynamic()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("El SQL dinámico consultó la base de origen");
                    }
                    original.execute("CREATE PROCEDURE count_immediate() BEGIN EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM "
                            + from + ".notes'; END");
                    var immediate = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_immediate", "");
                    var immediateDefinition = com.nexodb.db.StoredObjectService.read(source, immediate);
                    String immediateDraft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            immediate.kind(), immediateDefinition.sql(), from, to, immediate.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(immediateDraft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_immediate()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("EXECUTE IMMEDIATE consultó el origen");
                    }
                } finally {
                    sql.execute("DROP DATABASE " + to);
                }
            } finally {
                sql.execute("DROP DATABASE " + from);
            }
        }
        System.out.println("TableCopyStagingTest: OK (MariaDB → MariaDB: prefijo único, relación y dependencia de rutina)");
    }

    private static ConnectionProfile mariaDb(int port, String database) {
        return new ConnectionProfile("lab-" + database, "MariaDB de prueba", DatabaseType.MARIADB, "127.0.0.1",
                port, database, "root", DatabaseType.MARIADB.buildUrl("127.0.0.1", port, database),
                "org.mariadb.jdbc.Driver", Path.of("build/drivers/mariadb-java-client-4.0.0.jar").toAbsolutePath().toString(), false);
    }

    private static void expectSqlError(ThrowingSql action, String message) throws Exception {
        try {
            action.run();
            throw new AssertionError("Se esperaba un error SQL: " + message);
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().toLowerCase(java.util.Locale.ROOT).contains(message.toLowerCase(java.util.Locale.ROOT))) throw expected;
        }
    }

    private interface ThrowingSql { void run() throws Exception; }

    private static void verifyCrossEngine(JdbcSession source, SchemaItem table, Path driver) throws Exception {
        Path file = java.nio.file.Files.createTempFile("adisdb-index-copy-", ".sqlite");
        var profile = new ConnectionProfile("stage-sqlite", "stage-sqlite", DatabaseType.SQLITE,
                "", 0, file.toString(), "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), false);
        try (JdbcSession target = JdbcSession.open(profile, new char[0])) {
            TableCopyDialog.copyTable(source, table, target, "main", "items", true, true, false, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            try (Statement sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO items VALUES(88,'negativo',-1)"), "CHECK");
                try {
                    sql.executeUpdate("INSERT INTO items VALUES (99, 'nuevo', 5)");
                    throw new AssertionError("SQLite aceptó un valor duplicado tras la copia");
                } catch (java.sql.SQLException expected) {
                    if (!expected.getMessage().contains("UNIQUE constraint failed")) throw expected;
                }
            }
            System.out.println("TableCopyStagingTest: OK (H2 → SQLite, unicidad conservada)");
        } finally {
            java.nio.file.Files.delete(file);
        }
    }

    private static ConnectionProfile profile(String id) {
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "mem:" + id + ";DB_CLOSE_DELAY=-1", "sa",
                "jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1", "org.h2.Driver", Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
    }
}
