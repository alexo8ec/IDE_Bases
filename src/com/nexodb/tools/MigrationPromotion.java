package com.nexodb.tools;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.ManagedConnection;
import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationEnvironmentPolicy;
import com.nexodb.db.MigrationService;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class MigrationPromotion {
    private static final String PREFIX = "ADISDB_PROMOTION_";
    private static final List<String> ARTIFACT_FILES = List.of("up.sql", "verify.sql", "down.sql", "metadata.json", "approval.json");

    private MigrationPromotion() {}

    static Map<String, Object> apply(DatabaseType engine, Path folder, String environment,
                                     String expectedTarget, String confirmation, Map<String, String> variables) throws Exception {
        var rule = MigrationEnvironmentPolicy.rule(environment);
        if (!MigrationEnvironmentPolicy.isEnvironment(environment)
                || !rule.environment().equals(variables.get(PREFIX + "ENVIRONMENT"))) {
            throw new IllegalArgumentException("El ambiente solicitado debe coincidir con ADISDB_PROMOTION_ENVIRONMENT.");
        }
        String requiredConfirmation = rule.requiresTypedConfirmation() ? rule.confirmationPhrase() : "APLICAR";
        if (!requiredConfirmation.equals(confirmation)) throw new IllegalArgumentException("Confirma con " + requiredConfirmation + ".");
        ConnectionProfile profile = target(engine, rule.environment(), expectedTarget, variables);
        Path snapshot = Files.createTempDirectory("adisdb-promotion-");
        var audit = AuditLog.configured();
        String fingerprint = AuditLog.fingerprint(expectedTarget);
        String attempt = java.util.UUID.randomUUID().toString();
        String phase = "validación de artefactos";
        try {
            List<String> digests = snapshotApproved(folder, snapshot, engine);
            attempt += ":" + AuditLog.fingerprint(String.join(",", digests));
            audit.record("MIGRATION_PROMOTION", fingerprint, rule.environment(), "INICIADA", attempt);
            phase = "conexión y bloqueo de promoción";
            char[] password = Objects.toString(variables.get(PREFIX + "PASSWORD"), "").toCharArray();
            try (var session = JdbcSession.open(profile, password, new char[0], null);
                 var pin = ManagedConnection.pin(session.connection())) {
                if (engine != session.effectiveType()) {
                    throw new IllegalArgumentException("El motor de la sesión difiere del motor aprobado.");
                }
                if (engine != DatabaseType.SQLITE && !profile.database().equals(session.connection().getCatalog())) {
                    throw new IllegalArgumentException("El catálogo de la sesión difiere del destino confirmado.");
                }
                if (profile.readOnly() || session.getReadOnly()) throw new IllegalArgumentException("El destino está en modo solo lectura.");
                try (var lock = lock(session)) {
                    phase = "aplicación";
                    var result = MigrationService.promote(session.connection(), engine, snapshot, Thread.currentThread()::isInterrupted);
                    audit.record("MIGRATION_PROMOTION", fingerprint, rule.environment(), "CORRECTA", attempt);
                    return Map.of("success", true, "environment", rule.environment(), "engine", engine.name(),
                            "targetFingerprint", fingerprint, "applied", result.applied(), "versions", result.versions(),
                            "artifacts", digests, "completedAt", Instant.now().toString());
                }
            } finally {
                Arrays.fill(password, '\0');
            }
        } catch (SQLException error) {
            String state = Objects.toString(error.getSQLState(), "");
            boolean uncertain = phase.equals("aplicación") && (state.startsWith("08") || error.getSuppressed().length > 0);
            boolean partial = error instanceof MigrationService.PartialPromotionException;
            audit.record("MIGRATION_PROMOTION", fingerprint, rule.environment(),
                    partial ? "RESULTADO_PARCIAL" : uncertain ? "RESULTADO_INCIERTO" : "ERROR", attempt);
            throw new IllegalStateException("Promoción interrumpida durante " + phase + " (SQLSTATE "
                    + Objects.toString(error.getSQLState(), "sin código") + ", código " + error.getErrorCode() + ")."
                    + (partial ? " La promoción ejecutó sentencias que pueden seguir aplicadas." : "")
                    + (partial || uncertain ? " Verifica la base y el historial antes de reintentar." : ""));
        } catch (Exception error) {
            audit.record("MIGRATION_PROMOTION", fingerprint, rule.environment(), "ERROR", attempt);
            if (phase.equals("validación de artefactos")) throw error;
            throw new IllegalStateException("Promoción interrumpida durante " + phase + ".");
        } finally {
            try (var paths = Files.walk(snapshot)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            } catch (IOException cleanup) {
                audit.record("MIGRATION_PROMOTION", fingerprint, rule.environment(), "LIMPIEZA_PENDIENTE", attempt);
            }
        }
    }

    private static List<String> snapshotApproved(Path folder, Path snapshot, DatabaseType engine) throws Exception {
        var versions = Files.list(folder);
        try (versions) {
            for (Path item : versions.toList()) {
                if (Files.isSymbolicLink(item)) throw new IOException("La carpeta de promoción contiene un enlace simbólico.");
                if (!Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS)) {
                    if (item.getFileName().toString().matches("(?i)^V[0-9].*__.*[.]sql$"))
                        throw new IOException("La promoción exige artefactos aprobados en carpetas versionadas.");
                    continue;
                }
                if (!Files.exists(item.resolve("up.sql"), LinkOption.NOFOLLOW_LINKS)) continue;
                Path copy = Files.createDirectory(snapshot.resolve(item.getFileName()));
                for (String name : ARTIFACT_FILES) {
                    Path file = item.resolve(name);
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 32 * 1024 * 1024)
                        throw new IOException(item.getFileName() + " requiere un archivo local válido " + name + ".");
                    Files.copy(file, copy.resolve(name));
                }
            }
        }
        var migrations = MigrationService.discover(snapshot);
        try (var directories = Files.list(snapshot)) {
            if (migrations.isEmpty() || migrations.size() != directories.count())
                throw new IllegalArgumentException("La carpeta debe contener artefactos de migración versionados.");
        }
        Map<String, String> digests = new LinkedHashMap<>();
        var plan = new java.util.ArrayList<MigrationService.Plan>();
        for (var migration : migrations) {
            Path artifact = migration.file().getParent();
            if (!MigrationApprovalService.isProtectedArtifact(artifact))
                throw new IllegalArgumentException("La migración " + migration.version() + " requiere metadatos de aprobación.");
            String problem = MigrationApprovalService.validateForDeployment(artifact, engine);
            if (problem != null) throw new IllegalArgumentException("Migración " + migration.version() + " · " + problem);
            plan.add(new MigrationService.Plan(migration, MigrationService.Status.PENDING, null, "Pendiente"));
            digests.put(migration.version(), MigrationApprovalService.artifactHash(artifact));
        }
        var validation = MigrationService.validate(plan);
        if (!validation.executable()) throw new IllegalArgumentException(validation.issues().toString());
        return digests.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).toList();
    }

    private static ConnectionProfile target(DatabaseType engine, String environment, String expectedTarget,
                                             Map<String, String> variables) throws IOException {
        String database = variables.getOrDefault(PREFIX + "DATABASE", "");
        String username = variables.getOrDefault(PREFIX + "USER", "");
        if (engine == DatabaseType.SQLITE && environment.equals(MigrationEnvironmentPolicy.LABORATORIO)) {
            if (database.isBlank()) throw new IllegalArgumentException("Selecciona un archivo SQLite existente dedicado al laboratorio.");
            Path file = Path.of(database).toRealPath();
            if (!Files.isRegularFile(file) || !file.toString().equals(expectedTarget))
                throw new IllegalArgumentException("El archivo SQLite no coincide con el destino confirmado.");
            return new ConnectionProfile("", environment, engine, "", 0, file.toString(), "", engine.buildUrl("", 0, file.toString()),
                    engine.driverClass(), System.getProperty("adisdb.sqlite.driver", ""), false);
        }
        String host = variables.getOrDefault(PREFIX + "HOST", "");
        String portText = variables.getOrDefault(PREFIX + "PORT", "");
        if (portText.isBlank()) portText = Integer.toString(engine.defaultPort());
        if (!host.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")
                || !portText.matches("[0-9]{1,5}") || !database.matches("[A-Za-z0-9_-]{1,128}")
                || username.isBlank() || variables.getOrDefault(PREFIX + "PASSWORD", "").isEmpty())
            throw new IllegalArgumentException("Completa host, puerto, base, usuario y contraseña del ambiente.");
        int port = Integer.parseInt(portText);
        if (port < 1 || port > 65535 || !expectedTarget.equals(host + ":" + port + "/" + database))
            throw new IllegalArgumentException("El destino configurado debe coincidir con host:puerto/base confirmado.");
        String url = engine.buildUrl(host, port, database);
        url = switch (engine) {
            case POSTGRESQL -> url + "?sslmode=verify-full&connectTimeout=15";
            case MYSQL -> url + "?sslMode=VERIFY_IDENTITY&connectTimeout=15000";
            case MARIADB -> url.split("[?]", 2)[0] + "?sslMode=verify-full&connectTimeout=15000";
            case SQLSERVER -> url.replace("trustServerCertificate=true", "trustServerCertificate=false") + ";loginTimeout=15";
            default -> throw new IllegalArgumentException("Motor de promoción no disponible para este ambiente.");
        };
        String ca = variables.getOrDefault(PREFIX + "TLS_CA", "");
        if ((engine == DatabaseType.POSTGRESQL || engine == DatabaseType.MARIADB) && !ca.isBlank()) {
            Path certificate = Path.of(ca).toRealPath();
            if (!Files.isRegularFile(certificate)) throw new IllegalArgumentException("Selecciona un certificado CA válido.");
            if (engine == DatabaseType.POSTGRESQL) {
                url += "&sslrootcert=" + java.net.URLEncoder.encode(certificate.toString(), java.nio.charset.StandardCharsets.UTF_8);
            } else {
                // Connector/J interprets this value as a path or URI without decoding JDBC query values.
                url += "&serverSslCert=" + certificate.toUri().toASCIIString().replace("&", "%26").replace("=", "%3D");
            }
        }
        return new ConnectionProfile("", environment, engine, host, port, database, username, url, engine.driverClass(), "", false);
    }

    private static AutoCloseable lock(JdbcSession session) throws Exception {
        if (session.profile().type() == DatabaseType.SQLITE) {
            Path file = Path.of(session.profile().database());
            var channel = FileChannel.open(file.resolveSibling(file.getFileName() + ".adisdb-promotion.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                if (channel.tryLock() == null) throw new SQLException("Hay otra promoción SQLite en curso.");
                return channel;
            } catch (Exception error) {
                channel.close();
                throw error;
            }
        }
        String key = "adisdb-promotion-" + AuditLog.fingerprint(session.profile().database().toLowerCase(java.util.Locale.ROOT));
        String sql = switch (session.profile().type()) {
            case POSTGRESQL -> "SELECT CASE WHEN pg_try_advisory_lock(1972536486, 790134) THEN 1 ELSE 0 END";
            case MYSQL, MARIADB -> "SELECT GET_LOCK('" + key + "', 0)";
            case SQLSERVER -> "DECLARE @r int; EXEC @r = sp_getapplock @Resource='adisdb-promotion', "
                    + "@LockMode='Exclusive', @LockOwner='Session', @LockTimeout=0; SELECT CASE WHEN @r>=0 THEN 1 ELSE 0 END";
            default -> throw new IllegalArgumentException("Motor de promoción no disponible.");
        };
        try (var statement = session.connection().createStatement(); var rows = statement.executeQuery(sql)) {
            if (!rows.next() || rows.getInt(1) != 1) throw new SQLException("Hay otra promoción en curso para este destino.");
        }
        // Session-scoped database locks are released when the dedicated session closes.
        return () -> {};
    }
}
