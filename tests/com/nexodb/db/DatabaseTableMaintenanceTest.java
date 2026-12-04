package com.nexodb.db;

import com.nexodb.model.DatabaseType;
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
        }
        try (var sqlite = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            sql(sqlite, "PRAGMA foreign_keys=ON");
            verify(sqlite, DatabaseType.SQLITE, new SchemaItem(SchemaItem.Kind.SCHEMA, null, null, "main", ""));
        }
        System.out.println("DatabaseTableMaintenanceTest: OK (H2, SQLite, foreign keys and views)");
    }

    private static void verify(Connection connection, DatabaseType type, SchemaItem scope) throws Exception {
        sql(connection, "CREATE TABLE PARENT(ID INT PRIMARY KEY)",
                "CREATE TABLE CHILD(ID INT PRIMARY KEY, PARENT_ID INT REFERENCES PARENT(ID))",
                "INSERT INTO PARENT VALUES(1)", "INSERT INTO CHILD VALUES(1, 1)",
                "CREATE VIEW KEEP_VIEW AS SELECT 7 AS N");
        var empty = DatabaseTableMaintenance.plan(connection, type, scope, TableMaintenance.EMPTY);
        var order = empty.tables().stream().map(name -> name.substring(name.lastIndexOf('.') + 1)).toList();
        check(order.equals(List.of("CHILD", "PARENT")), empty.tables().toString());
        check(count(connection, "PARENT") == 1, "Preview changed rows");
        DatabaseTableMaintenance.executeCommands(connection, empty);
        check(count(connection, "PARENT") == 0 && count(connection, "CHILD") == 0, "Tables not emptied");
        check(count(connection, "KEEP_VIEW") == 1, "View lost");
        var drop = DatabaseTableMaintenance.plan(connection, type, scope, TableMaintenance.DROP);
        DatabaseTableMaintenance.executeCommands(connection, drop);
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

