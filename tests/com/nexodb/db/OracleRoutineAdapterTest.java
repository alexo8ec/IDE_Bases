package com.nexodb.db;

/** Verifies that Oracle routine discovery uses the native ALL_PROCEDURES catalog. */
public final class OracleRoutineAdapterTest {
    public static void main(String[] args) {
        String functions = SchemaObjectLister.oracleRoutineSql("APP", true);
        String procedures = SchemaObjectLister.oracleRoutineSql(null, false);
        for (String required : new String[]{"all_procedures", "all_arguments", "object_name", "procedure_name", "overload", "object_type='FUNCTION'", "owner=?"}) {
            if (!functions.contains(required)) throw new AssertionError("Falta " + required + " en el adaptador Oracle: " + functions);
        }
        if (!procedures.contains("object_type='PROCEDURE'")) throw new AssertionError("No filtra procedimientos Oracle");
        if (!procedures.contains("NOT EXISTS")) throw new AssertionError("No clasifica procedimientos dentro de packages");
        if (procedures.contains("owner=?")) throw new AssertionError("La consulta Oracle sin propietario no debe tener parámetro");
        System.out.println("OracleRoutineAdapterTest: OK (ALL_PROCEDURES, propietario y sobrecarga)");
    }
}
