package com.nexodb.tools;

import com.nexodb.db.SchemaMetadataReader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class SchemaRepositoryReaderTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-schema-repo-");
        SqlProjectService project = SqlProjectService.create(root.resolve("database"), "Database");
        project.writeProjectFile(Path.of("schema", "tables", "clientes.sql"), """
                CREATE TABLE `clientes` (
                  `id` BIGINT NOT NULL AUTO_INCREMENT,
                  nombre VARCHAR(100) DEFAULT 'n/a',
                  CONSTRAINT pk_clientes PRIMARY KEY (id)
                );
                """);
        project.writeProjectFile(Path.of("schema", "procedures", "sp_clientes.sql"), "CREATE PROCEDURE sp_clientes AS SELECT 1;");
        List<SchemaRepositoryReader.Entry> entries = SchemaRepositoryReader.read(project);
        if (entries.size() != 2) throw new AssertionError("Expected two repository objects");
        SchemaRepositoryReader.Entry table = entries.stream().filter(item -> item.type().equals("TABLE")).findFirst().orElseThrow();
        if (!table.columns().containsKey("id") || !table.columns().containsKey("nombre")) throw new AssertionError("Table columns were not parsed");
        if (table.primaryKeys().size() != 1 || !table.primaryKeys().get(0).column().equals("id")) throw new AssertionError("Primary key was not parsed");
        if (table.indexes().isEmpty()) throw new AssertionError("Primary/index definition was not parsed");
        SchemaMetadataReader.ColumnDef id = table.columns().get("id");
        if (!"BIGINT NOT NULL AUTO_INCREMENT".equals(id.sqlDefinition())) throw new AssertionError("Generated column normalization failed: " + id.sqlDefinition());
        SchemaMetadataReader.ColumnDef name = table.columns().get("nombre");
        if (!"'n/a'".equals(name.defaultValue())) throw new AssertionError("Column default was not parsed: " + name.defaultValue());
        if (table.fingerprint().length() != 64) throw new AssertionError("Repository fingerprint is not SHA-256");
        System.out.println("SchemaRepositoryReaderTest: OK (objetos SQL y columnas normalizadas)");
    }
}
