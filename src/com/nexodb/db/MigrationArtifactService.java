package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Writes the complete reviewable artifact produced by a visual schema change. */
public final class MigrationArtifactService {
    public record Artifact(Path up, Path down, Path verify, Path metadata) {}

    private MigrationArtifactService() {}

    public static Artifact write(Path folder, String version, String description,
                                  String upSql, String downSql, DatabaseType engine,
                                  String source) throws Exception {
        Objects.requireNonNull(folder, "folder");
        String safeVersion = requireToken(version, "version");
        String safeDescription = slug(description);
        if (safeDescription.isBlank()) throw new IllegalArgumentException("La descripción de la migración está vacía.");
        String prefix = "V" + safeVersion + "__" + safeDescription;
        Path artifactFolder = folder.resolve(prefix);
        Files.createDirectories(artifactFolder);
        Path up = artifactFolder.resolve("up.sql");
        Path down = artifactFolder.resolve("down.sql");
        Path verify = artifactFolder.resolve("verify.sql");
        Path metadata = artifactFolder.resolve("metadata.json");
        String upText = normalize(upSql);
        String downText = normalize(downSql);
        String verifyText = verificationScript(engine, upText);
        Files.writeString(up, upText, StandardCharsets.UTF_8);
        Files.writeString(down, downText, StandardCharsets.UTF_8);
        Files.writeString(verify, verifyText, StandardCharsets.UTF_8);
        String json = "{\n" +
                "  \"format\": \"adisdb-migration-v1\",\n" +
                "  \"version\": \"" + json(safeVersion) + "\",\n" +
                "  \"description\": \"" + json(description == null ? "" : description.trim()) + "\",\n" +
                "  \"engine\": \"" + json(engine == null ? "UNKNOWN" : engine.name()) + "\",\n" +
                "  \"source\": \"" + json(source == null ? "visual-schema-comparison" : source) + "\",\n" +
                "  \"createdAt\": \"" + Instant.now() + "\",\n" +
                "  \"up\": \"up.sql\",\n" +
                "  \"down\": \"down.sql\",\n" +
                "  \"verify\": \"verify.sql\",\n" +
                "  \"sha256\": {\n" +
                "    \"up\": \"" + sha256(upText) + "\",\n" +
                "    \"down\": \"" + sha256(downText) + "\",\n" +
                "    \"verify\": \"" + sha256(verifyText) + "\"\n" +
                "  }\n" +
                "}\n";
        Files.writeString(metadata, json, StandardCharsets.UTF_8);
        return new Artifact(up, down, verify, metadata);
    }

    private static String verificationScript(DatabaseType engine, String upSql) {
        List<String> tables = createdTables(upSql);
        StringBuilder checks = new StringBuilder();
        for (String table : tables) checks.append(tableCheck(engine, table)).append('\n');
        if (checks.isEmpty()) checks.append(engine == DatabaseType.ORACLE ? "SELECT 1 FROM dual;" : "SELECT 1;").append('\n');
        return "-- AdisDB · verificación generada automáticamente\n" +
                "-- Ejecuta este archivo en un entorno de prueba y revisa los resultados antes de promover.\n" +
                "-- Cada SELECT debe devolver al menos una fila; una consulta sin filas se considera fallo.\n" +
                "-- No modifica datos.\n\n" + checks;
    }

    private static List<String> createdTables(String sql) {
        Pattern pattern = Pattern.compile("(?is)\\bCREATE\\s+(?:TEMP(?:ORARY)?\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([A-Za-z0-9_\\\"`\\[\\].]+)");
        Matcher matcher = pattern.matcher(sql);
        List<String> result = new ArrayList<>();
        while (matcher.find()) {
            String value = matcher.group(1).trim();
            int dot = value.lastIndexOf('.');
            if (dot >= 0) value = value.substring(dot + 1);
            value = value.replace("`", "").replace("\"", "").replace("[", "").replace("]", "");
            String candidate = value;
            if (!candidate.isBlank() && result.stream().noneMatch(item -> item.equalsIgnoreCase(candidate))) result.add(candidate);
        }
        return result;
    }

    private static String tableCheck(DatabaseType engine, String table) {
        String literal = table.replace("'", "''");
        return switch (engine == null ? DatabaseType.GENERIC : engine) {
            case MYSQL, MARIADB -> "SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '" + literal + "';";
            case POSTGRESQL -> "SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = '" + literal + "';";
            case SQLSERVER -> "SELECT 1 FROM sys.tables WHERE name = '" + literal + "';";
            case ORACLE -> "SELECT 1 FROM user_tables WHERE table_name = UPPER('" + literal + "');";
            case SQLITE -> "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '" + literal + "';";
            case H2 -> "SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = CURRENT_SCHEMA() AND TABLE_NAME = UPPER('" + literal + "');";
            default -> "SELECT 1;";
        };
    }

    private static String normalize(String value) {
        String text = value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n').trim();
        return text.isBlank() ? "-- Sin sentencias generadas; revisar la comparación.\n" : text + "\n";
    }

    private static String requireToken(String value, String field) {
        String text = value == null ? "" : value.trim();
        if (!text.matches("[0-9][0-9A-Za-z._-]*")) throw new IllegalArgumentException("Versión inválida en " + field + ".");
        return text;
    }

    private static String slug(String value) {
        return (value == null ? "" : value.trim().toLowerCase(Locale.ROOT))
                .replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    private static String json(String value) {
        return (value == null ? "" : value).replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n");
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
