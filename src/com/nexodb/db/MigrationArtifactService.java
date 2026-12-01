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
        String select = engine == DatabaseType.ORACLE ? "SELECT 1 FROM dual;" : "SELECT 1;";
        return "-- AdisDB · verificación generada automáticamente\n" +
                "-- Ejecuta este archivo en un entorno de prueba y revisa los resultados antes de promover.\n" +
                "-- No modifica datos.\n\n" + select + "\n";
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
