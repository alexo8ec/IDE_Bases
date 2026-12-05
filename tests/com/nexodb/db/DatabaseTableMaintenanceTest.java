package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

public final class DatabaseTableMaintenanceTest {
    public static void main(String[] args) throws Exception {
        try (var h2 = DriverManager.getConnection("jdbc:h2:mem:db_maintenance")) {
            var scope = new SchemaItem(SchemaItem.Kind.SCHEMA, h2.getCatalog(), "PUBLIC", "PUBLIC", "");
            sql(h2, "CREATE SCHEMA OUTSIDE", "CREATE TABLE PARENT(ID INT PRIMARY KEY)",
                    "CREATE TABLE OUTSIDE.REF(ID INT REFERENCES PUBLIC.PARENT(ID) ON DELETE CASCADE)");
            try {
                DatabaseTableMaintenance.plan(h2, DatabaseType.H2, scope, TableMaintenance.EMPTY);
                throw new AssertionError("External reference accepted");
            } catch (SQLException rejected) {
                check(rejected.getMessage().contains("fuera del alcance"), rejected.getMessage());
            }
            sql(h2, "DROP TABLE OUTSIDE.REF", "DROP TABLE PARENT");
            verify(h2, DatabaseType.H2, scope);
            verifyPartialDrop(h2, scope);
            verifyRecoveryDiagnostics(h2, scope);
        }
        try (var sqlite = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            sql(sqlite, "PRAGMA foreign_keys=ON");
            verify(sqlite, DatabaseType.SQLITE, new SchemaItem(SchemaItem.Kind.SCHEMA, null, null, "main", ""));
        }
        verifyReviewAndAudit();
        System.out.println("DatabaseTableMaintenanceTest: OK (single-table and schema scope, H2, SQLite, audit and uncertain commit)");
    }

    private static void verifyPartialDrop(Connection connection, SchemaItem scope) throws SQLException {
        sql(connection, "CREATE TABLE FIRST_DROP(ID INT)");
        var first = new TableMaintenance.Command("DROP TABLE FIRST_DROP", null, null);
        var second = new TableMaintenance.Command("DROP TABLE ABSENT_TABLE", null, null);
        var plan = new DatabaseTableMaintenance.Plan(scope, TableMaintenance.DROP,
                List.of(first, second), List.of("FIRST_DROP", "ABSENT_TABLE"), false);
        reject(() -> DatabaseTableMaintenance.executeCommands(connection, plan, 0), "1/2");
        reject(() -> count(connection, "FIRST_DROP"), "FIRST_DROP");
    }

    private static void verifyRecoveryDiagnostics(Connection connection, SchemaItem scope) throws SQLException {
        sql(connection, "CREATE TABLE RECOVERY_ROWS(ID INT)", "INSERT INTO RECOVERY_ROWS VALUES(9)");
        var delete = new TableMaintenance.Command("DELETE FROM RECOVERY_ROWS", null, null);
        var invalid = new TableMaintenance.Command("DELETE FROM ABSENT_TABLE", null, null);
        var rollbackPlan = new DatabaseTableMaintenance.Plan(scope, TableMaintenance.EMPTY,
                List.of(delete, invalid), List.of("RECOVERY_ROWS", "ABSENT_TABLE"), true);
        try {
            reject(() -> DatabaseTableMaintenance.executeCommands(failOn(connection, "rollback"), rollbackPlan, 0),
                    "No se pudo revertir");
            check(!connection.getAutoCommit(), "Failed rollback should not reset auto-commit");
        } finally {
            connection.rollback();
            connection.setAutoCommit(true);
        }
        check(count(connection, "RECOVERY_ROWS") == 1, "Cleanup could not recover the test transaction");

        var committedPlan = new DatabaseTableMaintenance.Plan(scope, TableMaintenance.EMPTY,
                List.of(delete), List.of("RECOVERY_ROWS"), true);
        try {
            reject(() -> DatabaseTableMaintenance.executeCommands(failOn(connection, "setAutoCommit"), committedPlan, 0),
                    "La operación se aplicó");
        } finally {
            connection.setAutoCommit(true);
        }
        check(count(connection, "RECOVERY_ROWS") == 0, "The committed change did not survive a failed session reset");

        sql(connection, "INSERT INTO RECOVERY_ROWS VALUES(10)");
        try (var peer = DriverManager.getConnection("jdbc:h2:mem:db_maintenance")) {
            reject(() -> DatabaseTableMaintenance.executeCommands(failOn(connection, "commitReply"), committedPlan, 0),
                    "Se perdió la confirmación");
            check(!connection.getAutoCommit(), "An uncertain commit should require explicit recovery");
            check(count(peer, "RECOVERY_ROWS") == 0, "The server committed despite the lost reply");
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private static Connection failOn(Connection original, String operation) {
        return (Connection) Proxy.newProxyInstance(DatabaseTableMaintenanceTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (operation.equals(method.getName())
                            && (!operation.equals("setAutoCommit") || Boolean.TRUE.equals(args[0]))) {
                        throw new SQLException("Simulated connection state failure", "08006");
                    }
                    try {
                        Object result = method.invoke(original, args);
                        if (operation.equals("commitReply") && method.getName().equals("commit")) {
                            throw new SQLException("Simulated lost commit reply", "08006");
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    private static void verifyReviewAndAudit() throws Exception {
        var evidence = Files.createTempDirectory("adisdb-maintenance-audit-");
        String oldSettings = System.setProperty("nexodb.settingsFile", evidence.resolve("settings.properties").toString());
        String oldDisabled = System.clearProperty("nexodb.disableDraftPersistence");
        var profile = new ConnectionProfile("", "Solo laboratorio", DatabaseType.H2, "", 0, "guard_audit", "sa",
                "jdbc:h2:mem:guard_audit", "org.h2.Driver", "", false);
        try (var session = JdbcSession.open(profile, new char[0]); var peer = JdbcSession.open(profile, new char[0])) {
            var connection = session.connection();
            sql(connection, "CREATE SCHEMA OUTSIDE", "CREATE TABLE SAFE_ROWS(ID INT)", "INSERT INTO SAFE_ROWS VALUES(1)");
            var scope = new SchemaItem(SchemaItem.Kind.SCHEMA, connection.getCatalog(), "PUBLIC", "PUBLIC", "");
            var review = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
            reject(() -> DatabaseTableMaintenance.execute(session, review, "OUTSIDE"), "nombre escrito");
            reject(() -> DatabaseTableMaintenance.execute(peer, review, review.target()), "Cambió la sesión");

            connection.setSchema("OUTSIDE");
            reject(() -> DatabaseTableMaintenance.execute(session, review, review.target()), "Cambió la sesión");
            connection.setSchema("PUBLIC");
            connection.setReadOnly(true);
            try {
                reject(() -> DatabaseTableMaintenance.execute(session, review, review.target()), "solo lectura");
            } finally {
                connection.setReadOnly(false);
            }
            connection.setAutoCommit(false);
            try {
                reject(() -> DatabaseTableMaintenance.execute(session, review, review.target()), "Finaliza la transacción");
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }

            reject(() -> DatabaseTableMaintenance.execute(session, review, review.target()), "Cambió la sesión");
            var beforeNewTable = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
            sql(connection, "CREATE TABLE ADDED(ID INT)");
            reject(() -> DatabaseTableMaintenance.execute(session, beforeNewTable, beforeNewTable.target()), "Cambió la lista");
            check(count(connection, "SAFE_ROWS") == 1, "A blocked operation changed rows");
            var fresh = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
            DatabaseTableMaintenance.execute(session, fresh, fresh.target());
            check(count(connection, "SAFE_ROWS") == 0, "Confirmed review did not execute");
            sql(connection, "INSERT INTO SAFE_ROWS VALUES(2)");
            reject(() -> DatabaseTableMaintenance.execute(session, fresh, fresh.target()), "ya se usó");
            check(count(connection, "SAFE_ROWS") == 1, "Approval could be reused");

            var entries = AuditLog.configured().entries();
            var outcomes = entries.stream().map(AuditLog.Entry::outcome).toList();
            check(outcomes.equals(List.of("BLOCKED", "BLOCKED", "BLOCKED", "BLOCKED", "BLOCKED",
                            "BLOCKED", "BLOCKED", "APPROVED", "APPLIED", "BLOCKED")),
                    outcomes.toString());
            check(entries.get(7).fingerprint().equals(entries.get(8).fingerprint()), "Audit correlation was lost");
            check(entries.stream().allMatch(entry -> entry.action().equals("MAINTENANCE_EMPTY")
                    && entry.scope().equals(fresh.target()) && entry.fingerprint().matches("[0-9a-f]{16}")), entries.toString());
            check(!Files.readString(evidence.resolve("audit-log.properties")).contains("SAFE_ROWS"), "Audit exposed SQL");
            verifySingleTable(session);
        } finally {
            restoreProperty("nexodb.settingsFile", oldSettings);
            restoreProperty("nexodb.disableDraftPersistence", oldDisabled);
            Files.deleteIfExists(evidence.resolve("audit-log.properties"));
            Files.deleteIfExists(evidence);
        }
    }

    private static void verifySingleTable(JdbcSession session) throws Exception {
        var connection = session.connection();
        sql(connection, "CREATE TABLE OUTSIDE.SAFE_ROWS(ID INT)", "INSERT INTO OUTSIDE.SAFE_ROWS VALUES(71123)");
        var table = new SchemaItem(SchemaItem.Kind.TABLE, connection.getCatalog(), "PUBLIC", "SAFE_ROWS", "");
        var empty = DatabaseTableMaintenance.prepare(session, table, TableMaintenance.EMPTY);
        check(empty.target().endsWith(".PUBLIC.SAFE_ROWS"), empty.target());
        reject(() -> DatabaseTableMaintenance.execute(session, empty, "SAFE_ROWS"), "nombre escrito");
        check(count(connection, "PUBLIC.SAFE_ROWS") == 1, "Wrong confirmation emptied the table");
        DatabaseTableMaintenance.execute(session, empty, empty.target());
        check(count(connection, "PUBLIC.SAFE_ROWS") == 0 && count(connection, "OUTSIDE.SAFE_ROWS") == 1, "Wrong table emptied");
        reject(() -> DatabaseTableMaintenance.execute(session, empty, empty.target()), "ya se usó");

        sql(connection, "INSERT INTO PUBLIC.SAFE_ROWS VALUES(9001)");
        var truncate = DatabaseTableMaintenance.prepare(session, table, TableMaintenance.TRUNCATE);
        DatabaseTableMaintenance.execute(session, truncate, truncate.target());
        check(count(connection, "PUBLIC.SAFE_ROWS") == 0, "Confirmed TRUNCATE did not execute");
        var drop = DatabaseTableMaintenance.prepare(session, table, TableMaintenance.DROP);
        connection.setSchema("OUTSIDE");
        reject(() -> DatabaseTableMaintenance.execute(session, drop, drop.target()), "Cambió la sesión");
        check(count(connection, "PUBLIC.SAFE_ROWS") == 0 && count(connection, "OUTSIDE.SAFE_ROWS") == 1,
                "The rejected review affected one of the tables");
        connection.setSchema("PUBLIC");
        var refreshed = DatabaseTableMaintenance.prepare(session, table, TableMaintenance.DROP);
        DatabaseTableMaintenance.execute(session, refreshed, refreshed.target());
        reject(() -> count(connection, "PUBLIC.SAFE_ROWS"), "SAFE_ROWS");
        check(count(connection, "OUTSIDE.SAFE_ROWS") == 1, "Confirmed DROP affected another schema");
        var records = AuditLog.configured().entries();
        var approved = records.get(records.size() - 2);
        var applied = records.get(records.size() - 1);
        check(approved.action().equals("MAINTENANCE_DROP") && approved.scope().equals(refreshed.target())
                && approved.outcome().equals("APPROVED") && applied.outcome().equals("APPLIED")
                && approved.fingerprint().equals(applied.fingerprint()), "Single-table audit correlation was lost");
    }

    private static void reject(SqlOperation operation, String detail) throws SQLException {
        try {
            operation.run();
            throw new AssertionError("Expected rejection: " + detail);
        } catch (SQLException expected) {
            if (!expected.getMessage().contains(detail)) throw expected;
        }
    }

    private static void restoreProperty(String key, String original) {
        if (original == null) System.clearProperty(key);
        else System.setProperty(key, original);
    }

    @FunctionalInterface
    private interface SqlOperation { void run() throws SQLException; }

    private static void verify(Connection connection, DatabaseType type, SchemaItem scope) throws Exception {
        sql(connection, "CREATE TABLE PARENT(ID INT PRIMARY KEY)",
                "CREATE TABLE CHILD(ID INT PRIMARY KEY, PARENT_ID INT REFERENCES PARENT(ID))",
                "INSERT INTO PARENT VALUES(1)", "INSERT INTO CHILD VALUES(1, 1)",
                "CREATE VIEW KEEP_VIEW AS SELECT 7 AS N");
        var empty = DatabaseTableMaintenance.plan(connection, type, scope, TableMaintenance.EMPTY);
        var order = empty.tables().stream().map(name -> name.substring(name.lastIndexOf('.') + 1)).toList();
        check(order.equals(List.of("CHILD", "PARENT")), empty.tables().toString());
        check(count(connection, "PARENT") == 1, "Preview changed rows");
        DatabaseTableMaintenance.executeCommands(connection, empty, ManagedConnection.generation(connection));
        check(count(connection, "PARENT") == 0 && count(connection, "CHILD") == 0, "Tables not emptied");
        check(count(connection, "KEEP_VIEW") == 1, "View lost");
        var drop = DatabaseTableMaintenance.plan(connection, type, scope, TableMaintenance.DROP);
        DatabaseTableMaintenance.executeCommands(connection, drop, ManagedConnection.generation(connection));
        check(DatabaseTableMaintenance.plan(connection, type, scope, TableMaintenance.EMPTY).tables().isEmpty(), "Tables remain");
        check(count(connection, "KEEP_VIEW") == 1, "Unrelated view lost");
    }

    private static long count(Connection connection, String table) throws SQLException {
        try (var stmt = connection.createStatement(); var rows = stmt.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void sql(Connection connection, String... statements) throws SQLException {
        try (var statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

