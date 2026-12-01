package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

/** Verifies native partition catalog contracts without claiming a live-engine lab. */
public final class PartitionCatalogAdapterTest {
    public static void main(String[] args) throws Exception {
        String mysql = SchemaObjectLister.mysqlPartitionsSql("ventas");
        require(mysql, "information_schema.PARTITIONS");
        require(mysql, "PARTITION_NAME IS NOT NULL");
        require(mysql, "TABLE_SCHEMA=?");
        require(mysql, "PARTITION_ORDINAL_POSITION");
        if (SchemaObjectLister.mysqlPartitionsSql("").contains("TABLE_SCHEMA=?"))
            throw new AssertionError("Las particiones MySQL sin esquema no deben recibir parámetro");

        String postgres = SchemaObjectLister.postgresPartitionsSql("public");
        require(postgres, "pg_catalog.pg_inherits");
        require(postgres, "pg_catalog.pg_class");
        require(postgres, "pg_catalog.pg_namespace");
        require(postgres, "child_ns.nspname=?");
        if (!SchemaObjectLister.postgresPartitionsSql("").contains("pg_catalog"))
            throw new AssertionError("PostgreSQL debe excluir namespaces del sistema en lectura amplia");

        String oracle = SchemaObjectLister.oraclePartitionsSql("APP");
        require(oracle, "all_tab_partitions");
        require(oracle, "partition_name IS NOT NULL");
        require(oracle, "table_owner=?");

        for (DatabaseType type : new DatabaseType[]{DatabaseType.MYSQL, DatabaseType.MARIADB,
                DatabaseType.POSTGRESQL, DatabaseType.ORACLE}) {
            if (!MetadataCatalog.supportedCapabilities(type).contains(MetadataCatalog.Capability.PARTITIONS))
                throw new AssertionError(type + " no expone PARTITIONS en la matriz de capacidades");
        }
        var session = MetadataFixture.session("partitions", DatabaseType.MYSQL,
                (proxy, method, values) -> MetadataFixture.rows(new String[0]));
        try {
            if (!DatabaseAdapters.forSession(session).supports(MetadataCatalog.Capability.PARTITIONS))
                throw new AssertionError("El adaptador MySQL no expone PARTITIONS");
        } finally {
            session.close();
        }
        System.out.println("PartitionCatalogAdapterTest: OK (MySQL/MariaDB, PostgreSQL y Oracle)");
    }

    private static void require(String sql, String fragment) {
        if (!sql.toLowerCase(java.util.Locale.ROOT).contains(fragment.toLowerCase(java.util.Locale.ROOT)))
            throw new AssertionError("Falta " + fragment + " en: " + sql);
    }
}
