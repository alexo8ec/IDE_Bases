package com.nexodb.db;

import com.nexodb.model.DatabaseType;

/** Verifies the set-based dependency adapters without requiring live servers. */
public final class MetadataDependencyReaderTest {
    public static void main(String[] args) {
        assertQuery(DatabaseType.MYSQL, "VIEW_TABLE_USAGE", "VIEW_SCHEMA", true);
        assertQuery(DatabaseType.MARIADB, "VIEW_TABLE_USAGE", "VIEW_SCHEMA", true);
        assertQuery(DatabaseType.SQLSERVER, "SQL_EXPRESSION_DEPENDENCIES", "REFERENCED_SCHEMA_NAME", false);
        assertQuery(DatabaseType.POSTGRESQL, "PG_DEPEND", "PG_REWRITE", false);
        assertQuery(DatabaseType.ORACLE, "ALL_DEPENDENCIES", "OWNER", true);
        if (MetadataDependencyReader.query(DatabaseType.SQLITE, "main") != null)
            throw new AssertionError("SQLite no debe anunciar un catálogo de dependencias que no posee");
        MetadataDependencyReader.Dependency edge = new MetadataDependencyReader.Dependency(
                " VIEW ", " public.vw_clientes ", " TABLE ", " public.clientes ", " VIEW_TABLE_USAGE ", null);
        if (!edge.sourceType().equals("VIEW") || !edge.source().equals("public.vw_clientes")
                || !edge.target().equals("public.clientes") || !edge.detail().isEmpty())
            throw new AssertionError("La dependencia no se normalizó de forma estable");
        System.out.println("MetadataDependencyReaderTest: OK (adaptadores set-based y normalización)");
    }

    private static void assertQuery(DatabaseType type, String table, String marker, boolean parameter) {
        MetadataDependencyReader.Query query = MetadataDependencyReader.query(type, "demo");
        if (query == null || !query.sql().toUpperCase(java.util.Locale.ROOT).contains(table)
                || !query.sql().toUpperCase(java.util.Locale.ROOT).contains(marker)
                || query.parameter() != parameter)
            throw new AssertionError("Adaptador incompleto para " + type);
    }
}
