package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Restores a reviewed portable backup to a new disposable database. */
public final class BackupRehearsal {
    private static final String TRIVIA = "(?:\\s++|--[^\\r\\n]*+|/\\*[^*]*+(?:\\*(?!/)[^*]*+)*+\\*/)";
    private static final Pattern PORTABLE_STATEMENT = Pattern.compile(TRIVIA + "*+(?:"
            + "CREATE" + TRIVIA + "++(?:TABLE|VIEW|TRIGGER|(?:UNIQUE" + TRIVIA + "++)?INDEX)\\b"
            + "|DROP" + TRIVIA + "++(?:TABLE|VIEW)\\s+IF\\s+EXISTS\\b"
            + "|INSERT" + TRIVIA + "++INTO\\b|ALTER" + TRIVIA + "++TABLE\\b)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEGACY_H2_SETTING = Pattern.compile(TRIVIA
            + "*+SET\\s+REFERENTIAL_INTEGRITY\\s+(?:TRUE|FALSE)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTGRES_SCOPE = Pattern.compile(
            "(?m)^SET LOCAL search_path = \"((?:[^\"\\r\\n]|\"\")+)\"\\s*,\\s*pg_catalog;$");

    public record Result(DatabaseType engine, String sha256, int tables, int views, long expectedRows,
                         long restoredRows, long executedStatements) {
        public boolean passed() { return expectedRows == restoredRows; }
    }

    public static final class ReviewFailure extends IOException {
        ReviewFailure(String message) { super(message); }
    }

    private BackupRehearsal() {}

    public static boolean supported(DatabaseType engine) {
        return engine == DatabaseType.H2 || engine == DatabaseType.SQLITE || engine == DatabaseType.POSTGRESQL;
    }

    public static Result run(Path backup, SqlTransferControl control) throws Exception {
        return run(backup, control, null);
    }

    public static Result runWithPostgresBinaries(Path backup, SqlTransferControl control, Path bin) throws Exception {
        return run(backup, control, () -> LocalPostgresBackupSandbox.open(bin, control), DatabaseType.POSTGRESQL);
    }

    static Result run(Path backup, SqlTransferControl control, MigrationSandboxService.SandboxFactory supplied)
            throws Exception {
        return run(backup, control, supplied, null);
    }

    private static Result run(Path backup, SqlTransferControl control, MigrationSandboxService.SandboxFactory supplied,
                              DatabaseType expectedEngine) throws Exception {
        Path manifest = BackupCatalog.manifest(backup);
        if (!Files.isRegularFile(manifest) || Files.size(manifest) > 65_536L) {
            throw new ReviewFailure("Selecciona un respaldo de AdisDB con el manifiesto de integridad.");
        }
        var descriptor = AtomicProperties.read(manifest);
        if (!"1".equals(descriptor.getProperty("format")) || !"AdisDB".equals(descriptor.getProperty("product"))) {
            throw new ReviewFailure("Formato de manifiesto de respaldo desconocido.");
        }
        var integrity = BackupCatalog.verify(backup);
        if (!integrity.valid() || !integrity.sha256().equals(descriptor.getProperty("sha256"))) {
            throw new ReviewFailure("El SQL no coincide con su manifiesto de integridad.");
        }
        DatabaseType engine;
        long expectedRows;
        try {
            engine = DatabaseType.valueOf(descriptor.getProperty("engine", ""));
            expectedRows = Long.parseLong(descriptor.getProperty("rows", ""));
        } catch (IllegalArgumentException error) {
            throw new ReviewFailure("El manifiesto no declara un motor y un conteo de filas válidos.");
        }
        if (expectedRows < 0) throw new ReviewFailure("El manifiesto declara un conteo negativo.");
        if (!supported(engine)) throw new ReviewFailure("El ensayo de respaldos está disponible para H2, SQLite y PostgreSQL.");
        if (expectedEngine != null && expectedEngine != engine) {
            throw new ReviewFailure("El ensayo requiere un respaldo de PostgreSQL si se indica la carpeta bin.");
        }
        var factory = supplied != null ? supplied : switch (engine) {
            case H2 -> SandboxProviders.h2InMemory("backup-rehearsal");
            case SQLITE -> SandboxProviders.sqliteFile("backup-rehearsal");
            case POSTGRESQL -> SandboxProviders.dockerCompose(DatabaseType.POSTGRESQL);
            default -> throw new ReviewFailure("El ensayo de respaldos está disponible para H2, SQLite y PostgreSQL.");
        };
        var analysis = SqlImportService.analyze(backup, engine, control);
        if (!analysis.sha256().equals(integrity.sha256()) || analysis.bytes() != integrity.size()) {
            throw new ReviewFailure("El respaldo cambió durante la revisión.");
        }
        if (analysis.statements() == 0 || !analysis.preview().contains("-- Format: portable-v2")
                || !analysis.preview().lines().anyMatch(line -> line.equals("-- Engine: " + engine))) {
            throw new ReviewFailure("Se requiere un respaldo SQL portátil del motor declarado en el manifiesto.");
        }
        String scope = engine == DatabaseType.POSTGRESQL ? postgresSchema(analysis.preview()) : null;
        Pattern setup = scope == null ? null : postgresSetup(scope);
        control.check();
        if (engine == DatabaseType.POSTGRESQL && supplied == null && !SandboxProviders.isAvailable(engine)) {
            throw new ReviewFailure("Inicia Docker local o indica el directorio de PostgreSQL con --pg-bin.");
        }
        try (var lab = factory.open()) {
            control.check();
            if (lab.type() != engine || !"TESTING".equals(lab.environment())
                    || !lab.isolated() || !lab.isolationEvidence().validFor(lab.identity())) {
                throw new ReviewFailure("El proveedor no confirmó un destino de ensayo aislado.");
            }
            var connection = lab.connection();
            SqlImportService.Report report;
            try {
                report = PortableBackupService.restore(connection, engine, analysis, control, progress -> {},
                        item -> reviewStatement(item, engine, setup));
            } catch (SqlImportService.ImportFailure error) {
                if (error.getCause() instanceof ReviewFailure invalid) throw invalid;
                throw error;
            }
            if (scope != null) {
                connection.setSchema(scope);
                if (!scope.equals(connection.getSchema())) {
                    throw new ReviewFailure("El laboratorio no pudo comprobar el esquema restaurado.");
                }
            }
            if (engine == DatabaseType.SQLITE) {
                control.check();
                try (var statement = connection.createStatement()) {
                    control.active(statement);
                    try (var rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                        if (rows.next()) throw new ReviewFailure("El ensayo detectó referencias sin padre en SQLite.");
                    } finally {
                        control.active(null);
                    }
                }
            }
            var objects = PortableBackupService.objects(connection, connection.getCatalog());
            long rows = 0;
            int tables = 0;
            int views = 0;
            for (var object : objects) {
                control.check();
                switch (object.kind()) {
                    case TABLE -> {
                        rows = Math.addExact(rows, countRows(connection, scope, object.name(), control));
                        tables++;
                    }
                    case VIEW -> views++;
                    default -> {}
                }
            }
            return new Result(engine, integrity.sha256(), tables, views, expectedRows, rows, report.executed());
        }
    }

    private static String postgresSchema(String preview) throws ReviewFailure {
        var scope = POSTGRES_SCOPE.matcher(preview);
        if (!scope.find()) throw new ReviewFailure("El respaldo PostgreSQL no declara su esquema en el encabezado.");
        String name = scope.group(1).replace("\"\"", "\"");
        if (name.isBlank() || "information_schema".equals(name) || name.toLowerCase(Locale.ROOT).startsWith("pg_")) {
            throw new ReviewFailure("El esquema declarado no es un esquema de aplicación.");
        }
        return name;
    }

    private static void reviewStatement(SqlScriptReader.Statement item, DatabaseType engine, Pattern setup) throws ReviewFailure {
        if (setup != null && setup.matcher(item.sql()).matches()) return;
        if (PORTABLE_STATEMENT.matcher(item.sql()).lookingAt()) return;
        if (engine == DatabaseType.H2 && LEGACY_H2_SETTING.matcher(item.sql()).matches()) return;
        throw new ReviewFailure("El ensayo encontró una sentencia ajena al respaldo portátil en la línea " + item.line() + ".");
    }

    private static Pattern postgresSetup(String scope) {
        String schema = VisualQuery.quote(scope, "\"");
        return Pattern.compile(TRIVIA + "*+(?:"
                + Pattern.quote("SET LOCAL search_path = " + schema + ", pg_catalog") + "|"
                + Pattern.quote("CREATE SCHEMA IF NOT EXISTS " + schema) + ")\\s*");
    }

    private static long countRows(Connection connection, String scope, String name, SqlTransferControl control) throws SQLException {
        try (var statement = connection.createStatement()) {
            control.active(statement);
            try (var result = statement.executeQuery("SELECT COUNT(*) FROM " + VisualQuery.qualified(scope, name, "\""))) {
                if (!result.next()) throw new SQLException("El motor no devolvió el conteo de filas.");
                return result.getLong(1);
            } finally {
                control.active(null);
            }
        }
    }
}
