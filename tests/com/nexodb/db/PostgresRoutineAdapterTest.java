package com.nexodb.db;

/** Verifies the PostgreSQL-native routine adapter avoids JDBC routine gaps. */
public final class PostgresRoutineAdapterTest {
    public static void main(String[] args) {
        if (!SchemaObjectLister.postgresRoutineSql(null, false).contains("p.prokind='f'"))
            throw new AssertionError("La consulta de funciones PostgreSQL no filtra prokind=f");
        if (!SchemaObjectLister.postgresRoutineSql("public", true).contains("p.prokind='p'"))
            throw new AssertionError("La consulta de procedimientos PostgreSQL no filtra prokind=p");
        String sql = SchemaObjectLister.postgresRoutineSql("public", false);
        for (String required : new String[]{"pg_catalog.pg_proc", "pg_catalog.pg_namespace",
                "pg_get_function_identity_arguments", "n.nspname=?"}) {
            if (!sql.contains(required)) throw new AssertionError("Falta " + required + " en el adaptador: " + sql);
        }
        if (SchemaObjectLister.postgresRoutineSql(null, false).contains("n.nspname=?"))
            throw new AssertionError("La consulta sin esquema no debe tener parámetro");
        System.out.println("PostgresRoutineAdapterTest: OK (funciones y procedimientos desde pg_proc con firma estable)");
    }
}
