package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Markdown evidence from the exact SQL copied into the isolated rehearsal. */
public final class MigrationReviewReport {
    private static final List<String> FILES = List.of("up.sql", "verify.sql", "down.sql", "metadata.json");
    private static final Pattern BACKTICKS = Pattern.compile("`+");

    public record Run(MigrationSandboxService.Evidence evidence, String hash, String markdown) {}

    private MigrationReviewReport() {}

    public static Run run(DatabaseType type, MigrationSandboxService.SandboxFactory factory, Path artifact,
                          BooleanSupplier cancelled, Consumer<MigrationSandboxService.Progress> progress) throws Exception {
        Path root = MigrationSandboxService.resolveArtifact(artifact);
        Path snapshot = Files.createTempDirectory("adisdb-migration-review-");
        try {
            Map<String, String> scripts = new LinkedHashMap<>();
            for (String name : FILES) {
                Path file = root.resolve(name);
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("Los archivos de migración deben ser archivos locales regulares.");
                }
                Files.copy(file, snapshot.resolve(name));
                if (name.endsWith(".sql") && Files.size(snapshot.resolve(name)) <= 2 * 1024 * 1024) {
                    scripts.put(name, Files.readString(snapshot.resolve(name)));
                }
            }
            String hash = MigrationApprovalService.artifactHash(snapshot);
            if (!hash.equals(MigrationApprovalService.artifactHash(root))) {
                throw new IllegalArgumentException("El artefacto cambió durante la lectura. Vuelve a ensayarlo.");
            }
            var evidence = MigrationSandboxService.runPrepared(type, factory, root, snapshot, cancelled, progress);
            return new Run(evidence, hash, markdown(evidence, hash, scripts, Files.exists(snapshot.resolve("down.sql"))));
        } finally {
            for (String name : FILES) Files.deleteIfExists(snapshot.resolve(name));
            Files.deleteIfExists(snapshot);
        }
    }

    private static String markdown(MigrationSandboxService.Evidence evidence, String hash,
                                   Map<String, String> scripts, boolean hasDown) {
        var out = new StringBuilder("# Revisión de migración en AdisDB\n\n");
        out.append("- Resultado **").append(evidence.success() ? "Ensayo correcto" : evidence.cancelled()
                ? "Cancelado" : "Ensayo fallido").append("**\n")
                .append("- Motor `").append(evidence.type().name()).append("`\n")
                .append("- SHA-256 del artefacto `").append(hash).append("`\n")
                .append("- Sentencias aplicadas ").append(evidence.appliedStatements()).append("\n")
                .append("- Verificación ").append(evidence.verifyPassed() ? "correcta" : "sin confirmar").append("\n")
                .append("- Compensación ").append(evidence.cleanupAttempted()
                        ? evidence.recovered() ? "ejecutada y huella recuperada" : "sin confirmar"
                        : "sin ejecutar").append("\n\n")
                .append("## Verificaciones\n\n");
        if (evidence.assertions().isEmpty()) out.append("Sin aserciones ejecutadas.\n\n");
        else {
            out.append("| Aserción | Filas de evidencia | Resultado |\n|---:|---:|---|\n");
            for (var check : evidence.assertions()) {
                out.append("| ").append(check.sequence()).append(" | ").append(check.resultRows()).append(" | ")
                        .append(check.passed() ? "Correcta" : "Fallida").append(" |\n");
            }
            out.append('\n');
        }
        out.append("## Repetir el ensayo\n\n")
                .append("Abre una terminal en la carpeta del artefacto y usa la ruta a tu JAR de AdisDB.\n\n")
                .append("```text\njava -jar \"RUTA_A_ADISDB_JAR\" --cli migration sandbox ")
                .append(evidence.type().name()).append(" .\n```\n\n");
        if (evidence.type() != DatabaseType.SQLITE && evidence.type() != DatabaseType.H2) {
            out.append("Este motor requiere el laboratorio Docker de AdisDB.\n\n");
        }
        var included = new ArrayList<>(List.of("up.sql", "verify.sql"));
        if (hasDown) included.add("down.sql");
        for (String name : included) {
            out.append("## ").append(name).append("\n\n");
            String sql = scripts.get(name);
            if (sql == null) {
                out.append("El SQL supera 2 MB. Revisa el archivo junto al artefacto.\n\n");
                continue;
            }
            int longest = 2;
            var match = BACKTICKS.matcher(sql);
            while (match.find()) longest = Math.max(longest, match.group().length());
            String fence = "`".repeat(longest + 1);
            out.append(fence).append("sql\n").append(sql);
            if (!sql.endsWith("\n")) out.append('\n');
            out.append(fence).append("\n\n");
        }
        return out.toString();
    }
}
