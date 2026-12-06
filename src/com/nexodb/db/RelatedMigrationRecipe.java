package com.nexodb.db;

import com.nexodb.db.RelatedTablePlan.Table;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.nexodb.util.I18n.tr;

/** Portable task definition. Connection identifiers are resolved inside the IDE. */
public record RelatedMigrationRecipe(String origin, Table seed, String destination, String namespace,
                              boolean includeDependents, Mode mode, List<RelatedRowTransfer.ColumnMapping> mappings) {
    public enum Mode {
        CREATE("Crear tablas y copiar"),
        COMPARE("Comparar filas"),
        RESUME("Copiar filas faltantes"),
        CHECKPOINTED("Copiar por lotes y reanudar");

        private final String label;
        Mode(String label) { this.label = label; }
        @Override public String toString() { return tr(label); }
    }

    public RelatedMigrationRecipe {
        mappings = List.copyOf(mappings);
    }

    public static Table asTable(SchemaItem item) { return new Table(item.catalog(), item.schema(), item.name()); }

    public void save(Path file) throws IOException {
        var columns = mappings.stream().map(mapping -> Map.of("table", encode(mapping.table()),
                "source", mapping.source(), "target", mapping.target())).toList();
        var data = Map.of("format", "adisdb-related-migration-1", "origin", origin, "seed", encode(seed),
                "destination", destination, "namespace", namespace, "dependents", includeDependents,
                "mode", mode.name(), "mappings", columns);
        Path destinationFile = file.toAbsolutePath();
        Path temporary = Files.createTempFile(destinationFile.getParent(), ".adisdb-task-", ".part");
        try {
            Files.writeString(temporary, Json.stringify(data) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(temporary, destinationFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, destinationFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static RelatedMigrationRecipe load(Path file) throws IOException {
        return read(file).recipe();
    }

    record ReviewedFile(RelatedMigrationRecipe recipe, String sha256) {}

    static ReviewedFile read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(2_000_001);
            if (bytes.length > 2_000_000) throw new IOException(tr("El archivo de tarea supera el tamaño admitido."));
            var data = Json.object(new String(bytes, StandardCharsets.UTF_8));
            if (!"adisdb-related-migration-1".equals(data.get("format"))
                    || !(data.get("dependents") instanceof Boolean dependents)
                    || !(data.get("mappings") instanceof List<?> mappings)) throw invalid();
            var decoded = new ArrayList<RelatedRowTransfer.ColumnMapping>();
            for (Object mapping : mappings) {
                Map<?, ?> entry = object(mapping);
                decoded.add(new RelatedRowTransfer.ColumnMapping(decode(entry.get("table")),
                        required(entry, "source"), required(entry, "target")));
            }
            var recipe = new RelatedMigrationRecipe(required(data, "origin"), decode(data.get("seed")),
                    required(data, "destination"), required(data, "namespace"), dependents,
                    Mode.valueOf(required(data, "mode")), decoded);
            return new ReviewedFile(recipe, SqlFiles.hash(bytes));
        } catch (IllegalArgumentException invalid) {
            throw new IOException(tr("El archivo de tarea de migración no es válido."), invalid);
        }
    }

    private static Map<String, String> encode(Table table) {
        return Map.of("catalog", Objects.toString(table.catalog(), ""), "schema", Objects.toString(table.schema(), ""),
                "name", table.name());
    }

    private static Table decode(Object value) {
        var data = object(value);
        return new Table(field(data, "catalog"), field(data, "schema"), required(data, "name"));
    }

    private static Map<?, ?> object(Object value) {
        if (value instanceof Map<?, ?> map) return map;
        throw invalid();
    }

    private static String field(Map<?, ?> data, String name) {
        if (data.get(name) instanceof String text) return text;
        throw invalid();
    }

    private static String required(Map<?, ?> data, String name) {
        String value = field(data, name);
        if (value.isBlank()) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException(tr("Formato de tarea no válido.")); }
}
