package com.nexodb.ui;

import com.nexodb.model.DatabaseType;

import java.sql.Types;

/** Verifies that table-copy DDL does not blindly reuse vendor-specific definitions. */
public final class TableCopyDialectTest {
    public static void main(String[] args) {
        TableCopyDialog.ColumnDef date = new TableCopyDialog.ColumnDef(
                "created_at", Types.DATE, "datetime", 0, 0, true, "CURRENT_TIMESTAMP", false);
        check("CURRENT_DATE".equals(TableCopyDialog.portableDefault(date, DatabaseType.MYSQL)),
                "DATE + CURRENT_TIMESTAMP debe usar CURRENT_DATE");

        TableCopyDialog.ColumnDef zeroDate = new TableCopyDialog.ColumnDef(
                "created_at", Types.TIMESTAMP, "datetime", 0, 0, true, "'0000-00-00 00:00:00'", false);
        check(TableCopyDialog.portableDefault(zeroDate, DatabaseType.POSTGRESQL) == null,
                "las fechas cero no deben copiarse como DEFAULT");
        check("updated_at".equals(TableCopyDialog.invalidDefaultColumn("Invalid default value for 'updated_at'")),
                "debe identificar la columna exacta del default rechazado");
        check("updated_at".equals(TableCopyDialog.invalidDefaultColumn("Invalid default value for column `updated_at` is invalid")),
                "debe identificar defaults reportados con formato alternativo");

        TableCopyDialog.ColumnDef text = new TableCopyDialog.ColumnDef(
                "description", Types.VARCHAR, "varchar", 180, 0, true, null, false);
        check("VARCHAR(180)".equals(TableCopyDialog.typeFor(text, DatabaseType.POSTGRESQL)),
                "VARCHAR debe conservar su longitud");

        TableCopyDialog.ColumnDef binary = new TableCopyDialog.ColumnDef(
                "payload", Types.LONGVARBINARY, "longblob", 0, 0, true, null, false);
        check("BYTEA".equals(TableCopyDialog.typeFor(binary, DatabaseType.POSTGRESQL)),
                "binario debe mapearse a BYTEA en PostgreSQL");

        System.out.println("TableCopyDialectTest: OK (tipos portables y defaults incompatibles omitidos)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
