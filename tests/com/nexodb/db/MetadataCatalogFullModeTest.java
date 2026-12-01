package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

import java.lang.reflect.InvocationHandler;

/** Ensures an explicit full read never drops relationships at the adaptive cutoff. */
public final class MetadataCatalogFullModeTest {
    private static final class Database implements InvocationHandler {
        int relationCalls;

        @Override public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Exception {
            return switch (method.getName()) {
                case "getTables" -> {
                    Object[][] rows = new Object[201][2];
                    for (int i = 0; i < rows.length; i++) rows[i] = new Object[]{"table_" + i, "TABLE"};
                    yield MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"}, rows);
                }
                case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME",
                        "COLUMN_SIZE", "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"});
                case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> {
                    relationCalls++;
                    String[] columns = method.getName().equals("getPrimaryKeys")
                            ? new String[]{"PK_NAME", "COLUMN_NAME", "KEY_SEQ"}
                            : method.getName().equals("getImportedKeys")
                            ? new String[]{"FK_NAME", "FKCOLUMN_NAME", "PKTABLE_NAME", "PKCOLUMN_NAME", "KEY_SEQ", "UPDATE_RULE", "DELETE_RULE"}
                            : new String[]{"INDEX_NAME", "COLUMN_NAME", "ORDINAL_POSITION", "NON_UNIQUE"};
                    yield MetadataFixture.rows(columns);
                }
                default -> throw new AssertionError("Unexpected metadata operation: " + method.getName());
            };
        }
    }

    public static void main(String[] args) throws Exception {
        Database database = new Database();
        JdbcSession session = MetadataFixture.session("full", DatabaseType.MYSQL, database);

        MetadataCatalog.Snapshot adaptive = MetadataCatalog.read(session, "db1", MetadataCatalog.ReadOptions.adaptive());
        if (adaptive.relationsComplete()) throw new AssertionError("ADAPTIVE no debe declarar relaciones completas sobre 200 tablas");
        if (database.relationCalls != 0) throw new AssertionError("ADAPTIVE consultó relaciones después de superar el límite");

        MetadataCatalog.Snapshot full = MetadataCatalog.read(session, "db1", MetadataCatalog.ReadOptions.full());
        if (!full.relationsComplete()) throw new AssertionError("FULL debe recuperar relaciones para todo el catálogo");
        if (full.objectCount() != 201) throw new AssertionError("FULL perdió objetos del catálogo");
        if (database.relationCalls != 603) throw new AssertionError("FULL no recorrió todas las relaciones e índices");
        if (full.fingerprint().length() != 64) throw new AssertionError("FULL no generó huella SHA-256");
        System.out.println("MetadataCatalogFullModeTest: OK (FULL supera el límite adaptativo sin omitir relaciones)");
    }
}
