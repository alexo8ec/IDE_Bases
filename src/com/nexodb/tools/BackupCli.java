package com.nexodb.tools;

import com.nexodb.db.BackupCatalog;
import com.nexodb.db.BackupRehearsal;
import com.nexodb.db.DataComparison;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.SqlBackupService;
import com.nexodb.db.SqlTransferControl;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.util.Json;
import com.nexodb.util.ProfileStore;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

final class BackupCli {
    private static final String FILENAME = "backup.sql";

    private BackupCli() {}

    static int run(String[] args, PrintStream out, PrintStream err) {
        boolean create = args.length == 5 && args[1].equals("create");
        boolean verify = args.length == 3 && args[1].equals("verify");
        boolean localPostgres = args.length == 5 && args[1].equals("rehearse") && args[3].equals("--pg-bin");
        boolean rehearse = localPostgres || args.length == 3 && args[1].equals("rehearse");
        if (!create && !verify && !rehearse) {
            err.println("Uso: --cli backup create <perfil> <base-o-esquema> <directorio-nuevo> | backup verify <respaldo.sql>"
                    + " | backup rehearse <respaldo.sql> [--pg-bin <directorio>]");
            return 2;
        }
        try {
            if (verify) {
                var check = BackupCatalog.verify(Path.of(args[2]));
                out.println(Json.stringify(Map.of("valid", check.valid(), "detail", check.detail(),
                        "bytes", check.size(), "sha256", check.sha256())));
                return check.valid() ? 0 : 1;
            }
            if (rehearse) {
                Path backup = Path.of(args[2]).toAbsolutePath().normalize();
                var control = new SqlTransferControl();
                var check = localPostgres ? BackupRehearsal.runWithPostgresBinaries(backup, control, Path.of(args[4]))
                        : BackupRehearsal.run(backup, control);
                out.println(Json.stringify(Map.of("success", check.passed(), "engine", check.engine().name(),
                        "sha256", check.sha256(), "tables", check.tables(), "views", check.views(),
                        "expectedRows", check.expectedRows(), "restoredRows", check.restoredRows(),
                        "executedStatements", check.executedStatements())));
                return check.passed() ? 0 : 1;
            }
            var profile = profile(args[2]);
            Path target = Path.of(args[4]).toAbsolutePath().normalize();
            if (target.getParent() == null || Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                err.println("Selecciona un directorio nuevo. Se conservaron los archivos existentes.");
                return 1;
            }
            out.println(Json.stringify(create(profile, args[3], target)));
            return 0;
        } catch (BackupRehearsal.ReviewFailure error) {
            err.println(Json.stringify(Map.of("success", false, "error", error.getMessage())));
            return 1;
        } catch (Exception error) {
            // JDBC and filesystem messages can contain URLs, user names or SQL values.
            String state = error instanceof java.sql.SQLException sql ? sql.getSQLState() : null;
            String message = switch (args[1]) {
                case "verify" -> "No se pudo verificar el respaldo.";
                case "rehearse" -> "No se pudo completar el ensayo. Comprueba el controlador y el contenido del respaldo.";
                default -> "No se pudo crear el respaldo. Comprueba el perfil, el contexto, los permisos y la carpeta.";
            };
            err.println(Json.stringify(Map.of("success", false, "error", message,
                    "sqlState", state == null ? "" : state)));
            return 1;
        }
    }

    private static ConnectionProfile profile(String name) {
        var profiles = new ProfileStore().load();
        for (var profile : profiles) if (profile.id().equals(name)) return profile;
        var matches = profiles.stream().filter(profile -> profile.name().equals(name)).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("El perfil no existe o su nombre es ambiguo.");
        return matches.get(0);
    }

    private static Map<String, Object> create(ConnectionProfile profile, String database, Path target) throws Exception {
        Path staging = Files.createTempDirectory(target.getParent(), ".adisdb-backup-");
        Path sql = staging.resolve(FILENAME);
        try {
            var report = write(profile, database, sql);
            Path manifest = BackupCatalog.record(sql, profile.id(), "CLI", profile.type(), database, report.rows());
            var check = BackupCatalog.verify(sql);
            if (!check.valid()) throw new IOException("El respaldo no coincide con su manifiesto.");
            Files.move(staging, target);
            return Map.of("success", true, "engine", profile.type().name(), "objects", report.objects(),
                    "rows", report.rows(), "bytes", check.size(), "sha256", check.sha256(),
                    "file", target.resolve(FILENAME).toString(), "manifest", target.resolve(manifest.getFileName()).toString());
        } catch (Exception failure) {
            try {
                Files.deleteIfExists(BackupCatalog.manifest(sql));
                Files.deleteIfExists(sql);
                Files.deleteIfExists(staging);
            } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static SqlBackupService.Report write(ConnectionProfile profile, String database, Path sql) throws Exception {
        char[] password = System.getenv().getOrDefault("ADISDB_BACKUP_PASSWORD", "").toCharArray();
        char[] sshSecret = System.getenv().getOrDefault("ADISDB_BACKUP_SSH_SECRET", "").toCharArray();
        try (var session = JdbcSession.open(DataComparison.readOnly(profile), password, sshSecret, ignored -> {})) {
            boolean mysql = SqlBackupService.supported(profile.type());
            var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA,
                    false, false, mysql, true, true, true);
            return SqlBackupService.writeDatabase(session, database, options, sql, new SqlTransferControl());
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(sshSecret, '\0');
        }
    }
}
