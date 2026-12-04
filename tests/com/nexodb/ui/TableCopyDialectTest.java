package com.nexodb.ui;

import com.nexodb.db.TableCopyService;

import com.nexodb.model.DatabaseType;

import java.sql.Types;

/** Verifies that table-copy DDL does not blindly reuse vendor-specific definitions. */
public final class TableCopyDialectTest {
    public static void main(String[] args) {
        TableCopyService.ColumnDef date = new TableCopyService.ColumnDef(
                "created_at", Types.DATE, "datetime", 0, 0, true, "CURRENT_TIMESTAMP", false);
        check("CURRENT_DATE".equals(TableCopyService.portableDefault(date, DatabaseType.MYSQL)),
                "DATE + CURRENT_TIMESTAMP debe usar CURRENT_DATE");

        TableCopyService.ColumnDef zeroDate = new TableCopyService.ColumnDef(
                "created_at", Types.TIMESTAMP, "datetime", 0, 0, true, "'0000-00-00 00:00:00'", false);
        check(TableCopyService.portableDefault(zeroDate, DatabaseType.POSTGRESQL) == null,
                "las fechas cero no deben copiarse como DEFAULT");
        check("updated_at".equals(TableCopyService.invalidDefaultColumn("Invalid default value for 'updated_at'")),
                "debe identificar la columna exacta del default rechazado");
        check("updated_at".equals(TableCopyService.invalidDefaultColumn("Invalid default value for column `updated_at` is invalid")),
                "debe identificar defaults reportados con formato alternativo");

        TableCopyService.ColumnDef text = new TableCopyService.ColumnDef(
                "description", Types.VARCHAR, "varchar", 180, 0, true, null, false);
        check("VARCHAR(180)".equals(TableCopyService.typeFor(text, DatabaseType.POSTGRESQL)),
                "VARCHAR debe conservar su longitud");

        TableCopyService.ColumnDef binary = new TableCopyService.ColumnDef(
                "payload", Types.LONGVARBINARY, "longblob", 0, 0, true, null, false);
        check("BYTEA".equals(TableCopyService.typeFor(binary, DatabaseType.POSTGRESQL)),
                "binario debe mapearse a BYTEA en PostgreSQL");

        System.out.println("TableCopyDialectTest: OK (tipos portables y defaults incompatibles omitidos)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
