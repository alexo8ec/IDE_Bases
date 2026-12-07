package com.nexodb.tools;

import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationSandboxService;
import com.nexodb.db.MigrationService;
import com.nexodb.db.SandboxProviders;
import com.nexodb.db.SqlScriptReader;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AppVersion;
import com.nexodb.util.Json;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Headless commands for database automation. */
public final class AdisDbCli {
    private AdisDbCli() {}

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && args[0].equals("version")) {
            out.println(Json.stringify(Map.of("version", AppVersion.current())));
            return 0;
        }
        if (args.length == 0 || (args.length == 1 && args[0].equals("help"))) {
            out.println("""
                    AdisDB CLI
                      version
                      compare <recipe.json>
                      backup create <profile> <database-or-schema> <new-directory>
                      backup verify <backup.sql>
                      backup rehearse <backup.sql> [--pg-bin <directory>]
                      task list
                      task run <task-id>
                      mcp migration-review <ENGINE> <artifact>
                      migration <validate|sandbox> <ENGINE> <artifact> [--require-approval]
                      migration plan <ENGINE> <directory> [--require-approval]
                      migration promote <ENGINE> <directory> <environment> <expected-target> <confirmation>""");
            return 0;
        }
        if (args[0].equals("compare")) return compare(args, out, err);
        if (args[0].equals("backup")) return BackupCli.run(args, out, err);
        if (args[0].equals("task")) return TaskCli.run(args, out, err);
        if (args[0].equals("mcp")) return McpMigrationReview.run(args, System.in, out, err);
        if (args.length >= 2 && args[0].equals("migration") && args[1].equals("promote")) {
            if (args.length != 7) {
                err.println("Uso: --cli migration promote <ENGINE> <directorio> <ambiente> <destino> <confirmación>");
                return 2;
            }
            try {
                DatabaseType type = DatabaseType.valueOf(args[2].toUpperCase(Locale.ROOT));
                out.println(Json.stringify(MigrationPromotion.apply(type, Path.of(args[3]).toRealPath(),
                        args[4], args[5], args[6], System.getenv())));
                return 0;
            } catch (Exception error) {
                err.println(Json.stringify(Map.of("success", false, "error",
                        java.util.Objects.toString(error.getMessage(), error.getClass().getSimpleName()))));
                return 1;
            }
        }
        if (args.length < 4 || args.length > 5 || !args[0].equals("migration")
                || !java.util.Set.of("validate", "sandbox", "plan").contains(args[1])
                || (args.length == 5 && (args[1].equals("sandbox") || !args[4].equals("--require-approval")))) {
            err.println("Uso: --cli migration <validate|sandbox|plan> <ENGINE> <ruta> [--require-approval]");
            return 2;
        }
        DatabaseType engine;
        try {
            engine = DatabaseType.valueOf(args[2].toUpperCase(Locale.ROOT));
            if (engine == DatabaseType.MONGODB || engine == DatabaseType.GENERIC) throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            err.println("Motor SQL inválido: " + args[2]);
            return 2;
        }
        try {
            Path artifact = Path.of(args[3]).toRealPath();
            if (!Files.isDirectory(artifact)) throw new IllegalArgumentException("Se requiere la carpeta de un artefacto.");
            if (args[1].equals("plan")) return plan(out, engine, artifact, args.length == 5);
            Map<String, Object> result = reviewArtifact(artifact, engine);
            if (args.length == 5) {
                String problem = approvalProblem(artifact, engine);
                if (problem != null) throw new IllegalArgumentException(problem);
                result.put("approvalVerified", true);
            }
            if (args[1].equals("sandbox")) {
                var factory = switch (engine) {
                    case H2 -> SandboxProviders.h2InMemory("cli-h2");
                    case SQLITE -> SandboxProviders.sqliteFile("cli-sqlite");
                    default -> SandboxProviders.dockerCompose(engine);
                };
                if (factory == null) throw new IllegalArgumentException("Este motor no tiene proveedor de sandbox.");
                var evidence = MigrationSandboxService.run(engine, factory, artifact, Thread.currentThread()::isInterrupted);
                result.put("product", evidence.product());
                result.put("productVersion", evidence.productVersion());
                result.put("verificationPassed", evidence.verifyPassed());
                result.put("recovered", evidence.recovered());
                result.put("success", evidence.success());
                out.println(Json.stringify(result));
                return evidence.success() ? 0 : 1;
            }
            result.put("success", true);
            out.println(Json.stringify(result));
            return 0;
        } catch (Exception error) {
            err.println(Json.stringify(Map.of("success", false, "error",
                    java.util.Objects.toString(error.getMessage(), error.getClass().getSimpleName()))));
            return 1;
        }
    }

    static Map<String, Object> reviewArtifact(Path artifact, DatabaseType engine) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("engine", engine.name());
        result.put("upStatements", count(artifact.resolve("up.sql"), engine, true));
        result.put("verifyStatements", count(artifact.resolve("verify.sql"), engine, true));
        result.put("downStatements", count(artifact.resolve("down.sql"), engine, false));
        Path metadata = artifact.resolve("metadata.json");
        if (Files.exists(metadata, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS) || Files.size(metadata) > 1024 * 1024) {
                throw new IllegalArgumentException("metadata.json debe ser un archivo local de hasta 1 MB.");
            }
            var values = Json.object(Files.readString(metadata, StandardCharsets.UTF_8));
            if (values.get("engine") instanceof String declared && !engine.name().equalsIgnoreCase(declared)) {
                throw new IllegalArgumentException("El motor del artefacto es " + declared + ".");
            }
        }
        result.put("artifactHash", MigrationApprovalService.artifactHash(artifact));
        return result;
    }

    private static int compare(String[] args, PrintStream out, PrintStream err) {
        boolean html = args.length == 4 && args[2].equals("--html");
        if (args.length != 2 && !html) {
            err.println("Uso: --cli compare <receta.json> [--html <informe.html>]");
            return 2;
        }
        try {
            Path recipeFile = Path.of(args[1]);
            Path htmlFile = html ? Path.of(args[3]) : null;
            if (htmlFile != null && Files.exists(htmlFile) && Files.isSameFile(recipeFile, htmlFile)) {
                err.println("El informe requiere una ruta distinta a la receta de comparación.");
                return 2;
            }
            var recipe = com.nexodb.db.DataComparison.load(recipeFile);
            var profiles = new com.nexodb.util.ProfileStore().load();
            var source = profiles.stream().filter(profile -> profile.id().equals(recipe.source().profile())).findFirst().orElseThrow();
            var target = profiles.stream().filter(profile -> profile.id().equals(recipe.target().profile())).findFirst().orElseThrow();
            try (var left = openComparison(source, "SOURCE"); var right = openComparison(target, "TARGET")) {
                var result = com.nexodb.db.DataComparison.compare(recipe, left, right, new com.nexodb.db.SqlTransferControl());
                if (htmlFile != null) result.writeHtml(recipe, htmlFile);
                out.print(result.report(recipe.includeValues()));
                return result.partial() ? 4 : 0;
            }
        } catch (Exception failure) {
            err.println("No se pudo comparar: " + java.util.Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()));
            return 1;
        }
    }

    private static com.nexodb.db.JdbcSession openComparison(com.nexodb.model.ConnectionProfile profile, String side) throws Exception {
        char[] password = System.getenv().getOrDefault("ADISDB_COMPARE_" + side + "_PASSWORD", "").toCharArray();
        char[] sshSecret = System.getenv().getOrDefault("ADISDB_COMPARE_" + side + "_SSH_SECRET", "").toCharArray();
        try {
            return com.nexodb.db.JdbcSession.open(com.nexodb.db.DataComparison.readOnly(profile), password, sshSecret, ignored -> {});
        } finally {
            java.util.Arrays.fill(password, (char) 0);
            java.util.Arrays.fill(sshSecret, (char) 0);
        }
    }

    private static int plan(PrintStream out, DatabaseType engine, Path folder, boolean requireApproval) throws Exception {
        var migrations = MigrationService.discover(folder);
        var versions = new java.util.ArrayList<MigrationService.Plan>();
        for (var migration : migrations) {
            Path directory = migration.file().getParent();
            String problem = requireApproval ? approvalProblem(directory, engine) : null;
            // Plain plan checks dependencies before approval. The strict option is the deployment gate.
            boolean allowed = problem == null;
            versions.add(new MigrationService.Plan(migration, allowed ? MigrationService.Status.PENDING
                    : MigrationService.Status.FAILED, null, allowed ? "Pendiente" : problem));
        }
        var validation = MigrationService.validate(versions);
        var issues = validation.issues().stream().map(issue -> Map.of("severity", issue.severity().name(),
                "version", issue.version(), "message", issue.message())).toList();
        out.println(Json.stringify(Map.of("engine", engine.name(), "success", validation.executable(),
                "versions", migrations.stream().map(MigrationService.Migration::version).toList(), "issues", issues)));
        return validation.executable() ? 0 : 1;
    }

    static String approvalProblem(Path artifact, DatabaseType engine) {
        if (!MigrationApprovalService.isProtectedArtifact(artifact)) {
            return "El artefacto debe exigir aprobación en sus metadatos.";
        }
        return MigrationApprovalService.validateForDeployment(artifact, engine);
    }

    private static int count(Path file, DatabaseType engine, boolean required) throws Exception {
        if (!required && !Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return 0;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 32 * 1024 * 1024) {
            throw new IllegalArgumentException(file.getFileName() + " debe ser un archivo local de hasta 32 MB.");
        }
        int count = 0;
        try (var reader = new SqlScriptReader(Files.newBufferedReader(file, StandardCharsets.UTF_8), engine)) {
            while (reader.next() != null) count++;
        }
        if (count == 0 && required) throw new IllegalArgumentException(file.getFileName() + " no contiene sentencias SQL.");
        return count;
    }
}
