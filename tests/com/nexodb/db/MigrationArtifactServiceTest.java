package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;

/** Verifies that visual migration output is complete and discoverable without auxiliary files becoming migrations. */
public final class MigrationArtifactServiceTest {
    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("adisdb-artifacts-");
        try {
            var artifact = MigrationArtifactService.write(folder, "202611300001", "Agregar clientes", "CREATE TABLE clientes(id INT);", "DROP TABLE clientes;", DatabaseType.POSTGRESQL, "visual-schema-comparison");
            if (!Files.isRegularFile(artifact.up()) || !Files.isRegularFile(artifact.down()) || !Files.isRegularFile(artifact.verify()) || !Files.isRegularFile(artifact.metadata())) throw new AssertionError("Paquete incompleto");
            if (!Files.readString(artifact.metadata()).contains("adisdb-migration-v1")) throw new AssertionError("Faltan metadatos");
            String verification = Files.readString(artifact.verify());
            if (!verification.contains("SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'clientes';"))
                throw new AssertionError("verify.sql debe comprobar que clientes existe en el esquema de PostgreSQL");
            var discovered = MigrationService.discover(folder);
            if (discovered.size() != 1 || !discovered.get(0).file().toString().endsWith("up.sql")) throw new AssertionError("El paquete no se descubrió como migración de carpeta");
        } finally { try (var files = Files.walk(folder)) { for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file); } }
        System.out.println("MigrationArtifactServiceTest: OK (up, down, verify, metadata y descubrimiento seguro)");
    }
}
