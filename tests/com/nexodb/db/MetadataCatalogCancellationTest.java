package com.nexodb.db;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;

import java.sql.SQLException;

/** Verifies that an interrupted catalog read stops before building a large snapshot. */
public final class MetadataCatalogCancellationTest {
    public static void main(String[] args) throws Exception {
        JdbcSession session = MetadataFixture.session("cancel-catalog", DatabaseType.MYSQL,
                (proxy, method, arguments) -> MetadataFixture.rows(
                        new String[]{"TABLE_NAME", "TABLE_TYPE"},
                        new Object[]{"clientes", "TABLE"},
                        new Object[]{"pedidos", "TABLE"}));
        Thread.currentThread().interrupt();
        try {
            SchemaMetadataReader.read(session, "adisdb_test");
            throw new AssertionError("La lectura de catálogo ignoró la cancelación");
        } catch (SQLException expected) {
            if (!expected.getMessage().toLowerCase().contains("cancelada"))
                throw new AssertionError("Mensaje de cancelación inesperado: " + expected.getMessage());
        } finally {
            Thread.interrupted();
            session.close();
        }
        System.out.println("MetadataCatalogCancellationTest: OK (la lectura interrumpida se detiene sin construir el snapshot)");
    }
}
