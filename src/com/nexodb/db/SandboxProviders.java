package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/** Built-in laboratory providers. Real engines use isolated Docker Compose projects. */
public final class SandboxProviders {
    private SandboxProviders() {}

    public static MigrationSandboxService.SandboxFactory h2InMemory(String targetId) {
        String identity = targetId == null || targetId.isBlank() ? "h2-lab" : targetId.trim();
        return () -> {
            String runId = "h2-" + Instant.now().toEpochMilli() + "-" + UUID.randomUUID();
            File driver = h2Driver();
            String database = "mem:adisdb_sandbox_" + UUID.randomUUID().toString().replace('-', '_');
            ConnectionProfile profile = new ConnectionProfile(
                    "sandbox-" + runId, "AdisDB H2 sandbox " + runId, DatabaseType.H2, "", 0,
                    database, "sa", "jdbc:h2:" + database, "org.h2.Driver", driver.getAbsolutePath(),
                    AuthenticationMode.DATABASE, SshConfig.disabled(), false);
            JdbcSession session = null;
            try {
                session = JdbcSession.open(profile, new char[0]);
                return new MigrationSandboxService.SandboxTarget(
                        DatabaseType.H2, "TESTING", identity, true, session.connection(),
                        new MigrationSandboxService.IsolationEvidence("H2 in-memory", runId, identity, true, true), session);
            } catch (Exception error) {
                if (session != null) try { session.close(); } catch (Exception ignored) {}
                throw error;
            }
        };
    }

    /** Creates a disposable SQLite file sandbox without touching the user's file. */
    public static MigrationSandboxService.SandboxFactory sqliteFile(String targetId) {
        String identity = targetId == null || targetId.isBlank() ? "sqlite-lab" : targetId.trim();
        return () -> {
            String runId = "sqlite-" + Instant.now().toEpochMilli() + "-" + UUID.randomUUID();
            File driver = sqliteDriver();
            Path root = Files.createTempDirectory("adisdb-sqlite-sandbox-");
            Path database = root.resolve("sandbox.sqlite");
            // JdbcSession validates SQLite paths before opening the driver. Create
            // the empty file first so a fresh sandbox is accepted by the adapter.
            Files.createFile(database);
            ConnectionProfile profile = new ConnectionProfile(
                    "sandbox-" + runId, "AdisDB SQLite sandbox " + runId, DatabaseType.SQLITE, "", 0,
                    database.toString(), "", "jdbc:sqlite:" + database.toAbsolutePath(), "org.sqlite.JDBC",
                    driver.getAbsolutePath(), AuthenticationMode.DATABASE, SshConfig.disabled(), false);
            JdbcSession session = null;
            try {
                session = JdbcSession.open(profile, new char[0]);
                JdbcSession owner = session;
                AutoCloseable cleanup = () -> {
                    try { owner.close(); } finally { deleteTree(root); }
                };
                return new MigrationSandboxService.SandboxTarget(
                        DatabaseType.SQLITE, "TESTING", identity, true, session.connection(),
                        new MigrationSandboxService.IsolationEvidence("SQLite temporary file", runId, identity, true, true), cleanup);
            } catch (Exception error) {
                if (session != null) try { session.close(); } catch (Exception ignored) {}
                deleteTree(root);
                throw error;
            }
        };
    }

    public static boolean isAvailable(DatabaseType type) {
        if (type == DatabaseType.H2) {
            try { return h2Driver(false) != null; } catch (Exception ignored) { return false; }
        }
        if (type == DatabaseType.SQLITE) {
            try { return sqliteDriver(false) != null; } catch (Exception ignored) { return false; }
        }
        DockerSpec spec = DockerSpec.forType(type);
        if (spec == null) return false;
        Path labs = labsRoot();
        if (labs == null || !Files.isRegularFile(labs.resolve("docker-compose.yml")) || !Files.isRegularFile(labs.resolve(".env"))) return false;
        return !readEnv(labs.resolve(".env")).getOrDefault(spec.passwordVariable(), "").trim().isBlank() && dockerAvailable();
    }

    /** Creates a real-engine provider backed by a fresh Docker Compose project.
     * Configuration and daemon checks happen only when the user runs it, so
     * opening the dialog never blocks the Swing event thread.
     */
    public static MigrationSandboxService.SandboxFactory dockerCompose(DatabaseType type) {
        DockerSpec spec = DockerSpec.forType(type);
        if (spec == null) return null;
        return () -> {
            Path labs = prepareLabs();
            Path compose = labs == null ? null : labs.resolve("docker-compose.yml");
            Path envFile = labs == null ? null : labs.resolve(".env");
            if (compose == null || !Files.isRegularFile(compose) || envFile == null || !Files.isRegularFile(envFile))
                throw new IOException("Configura labs/.env y conserva labs/docker-compose.yml para crear el laboratorio aislado.");
            Map<String, String> env = readEnv(envFile);
            String password = env.getOrDefault(spec.passwordVariable(), "").trim();
            if (password.isBlank()) throw new IOException("Falta " + spec.passwordVariable() + " en labs/.env; usa una credencial exclusiva de laboratorio.");
            if (!dockerAvailable()) throw new IOException("Docker Desktop no está instalado o el daemon no está activo.");
            return openDocker(spec, labs, compose, envFile, password);
        };
    }

    private static MigrationSandboxService.SandboxTarget openDocker(DockerSpec spec, Path labs, Path compose,
                                                                      Path envFile, String password) throws Exception {
        String runId = "run-" + Instant.now().toEpochMilli() + "-" + UUID.randomUUID().toString().replace('-', '_');
        String project = "adisdb-sandbox-" + runId.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        List<String> up = composeCommand(project, envFile, compose, spec.composeProfile(), "up", "-d", "--wait");
        DockerResources resources = new DockerResources(project, labs, envFile, compose, spec.composeProfile());
        JdbcSession session = null;
        try {
            run(up, labs, 180);
            ConnectionProfile profile = new ConnectionProfile(
                    "sandbox-" + runId, "AdisDB " + spec.label() + " sandbox " + runId,
                    spec.type(), "127.0.0.1", spec.port(), spec.database(), spec.user(), spec.jdbcUrl(),
                    spec.type().driverClass(), "", AuthenticationMode.DATABASE, SshConfig.disabled(), false);
            char[] secret = password.toCharArray();
            try {
                session = JdbcSession.open(profile, secret);
            } finally {
                java.util.Arrays.fill(secret, '\0');
            }
            JdbcSession owner = session;
            AutoCloseable cleanup = () -> {
                try (resources; owner) { /* Close JDBC before stopping the container. */ }
            };
            MigrationSandboxService.SandboxTarget target = new MigrationSandboxService.SandboxTarget(
                    spec.type(), "TESTING", project + "/" + spec.composeProfile(), true, session.connection(),
                    new MigrationSandboxService.IsolationEvidence("Docker Compose " + spec.label(), runId,
                            project + "/" + spec.composeProfile(), true, true), cleanup);
            return target;
        } catch (Exception error) {
            if (session != null) try { session.close(); } catch (Exception cleanup) { error.addSuppressed(cleanup); }
            try { resources.close(); } catch (Exception cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    private record DockerSpec(DatabaseType type, String label, String composeProfile, String passwordVariable,
                              String user, String database, int port, String jdbcUrl) {
        static DockerSpec forType(DatabaseType type) {
            if (type == null) return null;
            return switch (type) {
                case MYSQL -> new DockerSpec(type, "MySQL", "mysql", "MYSQL_PASSWORD", "adisdb_lab", "adisdb_lab", 13306,
                        "jdbc:mysql://127.0.0.1:13306/adisdb_lab?useSSL=false&allowPublicKeyRetrieval=true");
                case MARIADB -> new DockerSpec(type, "MariaDB", "mariadb", "MARIADB_PASSWORD", "adisdb_lab", "adisdb_lab", 13307,
                        "jdbc:mariadb://127.0.0.1:13307/adisdb_lab?sslMode=disable");
                case POSTGRESQL -> new DockerSpec(type, "PostgreSQL", "postgres", "POSTGRES_PASSWORD", "adisdb_lab", "adisdb_lab", 15432,
                        "jdbc:postgresql://127.0.0.1:15432/adisdb_lab");
                case SQLSERVER -> new DockerSpec(type, "SQL Server", "sqlserver", "MSSQL_SA_PASSWORD", "sa", "master", 11433,
                        "jdbc:sqlserver://127.0.0.1:11433;databaseName=master;encrypt=false;trustServerCertificate=true");
                case ORACLE -> new DockerSpec(type, "Oracle Free", "oracle", "ORACLE_APP_PASSWORD", "adisdb_lab", "FREEPDB1", 11521,
                        "jdbc:oracle:thin:@//127.0.0.1:11521/FREEPDB1");
                default -> null;
            };
        }
    }

    private static final class DockerResources implements AutoCloseable {
        private final String project; private final Path labs, envFile, compose; private final String profile;
        private boolean closed;
        private DockerResources(String project, Path labs, Path envFile, Path compose, String profile) {
            this.project = project; this.labs = labs; this.envFile = envFile; this.compose = compose; this.profile = profile;
        }
        @Override public synchronized void close() throws Exception {
            if (closed) return; closed = true;
            run(composeCommand(project, envFile, compose, profile, "down", "-v", "--remove-orphans"), labs, 90);
        }
    }

    private static List<String> composeCommand(String project, Path envFile, Path compose, String profile, String... args) {
        List<String> command = new ArrayList<>(List.of("docker", "compose", "--project-name", project,
                "--env-file", envFile.toAbsolutePath().toString(), "--file", compose.toAbsolutePath().toString(),
                "--profile", profile));
        command.addAll(List.of(args));
        return command;
    }

    private static void run(List<String> command, Path workingDirectory, int timeoutSeconds) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDirectory.toFile()).redirectErrorStream(true);
        Process process = builder.start();
        var output = new java.io.ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (var input = process.getInputStream()) { input.transferTo(output); }
            catch (IOException ignored) { }
        }, "adisdb-docker-output");
        reader.setDaemon(true); reader.start();
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            reader.join(2000);
            throw new IOException("Docker no respondió dentro del tiempo límite del laboratorio.");
        }
        reader.join(2000);
        if (process.exitValue() != 0) {
            String detail = output.toString(java.nio.charset.StandardCharsets.UTF_8)
                    .replaceAll("(?i)(password|secret|token)[^\\r\\n]*", "$1=<redacted>").trim();
            if (detail.length() > 1200) detail = detail.substring(Math.max(0, detail.length() - 1200));
            throw new IOException("No se pudo preparar el laboratorio Docker (código " + process.exitValue() + ").\n" + detail);
        }
    }

    private static boolean dockerAvailable() {
        try {
            Process process = new ProcessBuilder("docker", "compose", "version").redirectErrorStream(true).start();
            return process.waitFor(12, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception ignored) { return false; }
    }

    private static Path labsRoot() {
        String override = System.getProperty("adisdb.labs.dir", "").trim();
        if (!override.isBlank()) return Path.of(override).toAbsolutePath().normalize();
        String variable = System.getenv("ADISDB_LABS_DIR");
        if (variable != null && !variable.isBlank()) return Path.of(variable).toAbsolutePath().normalize();
        List<Path> candidates = new ArrayList<>();
        candidates.add(Paths.get(System.getProperty("user.dir", "."), "labs"));
        try {
            Path code = Paths.get(SandboxProviders.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(code)) candidates.add(code.getParent().resolve("labs"));
            else candidates.add(code.resolve("labs"));
        } catch (Exception ignored) {}
        for (Path candidate : candidates) if (Files.isDirectory(candidate)) return candidate.toAbsolutePath().normalize();
        return null;
    }

    /**
     * Prepares the private laboratory bundled with the application. The IDE never
     * writes credentials into the installation directory when it is read-only;
     * it uses the user's local application data folder instead.
     */
    private static Path prepareLabs() throws IOException {
        Path configured = labsRoot();
        if (configured != null && Files.isRegularFile(configured.resolve(".env"))) return configured;

        Path target = explicitLabsDirectory();
        if (target == null) target = userLabsDirectory();
        Files.createDirectories(target);
        Path bundled = configured;
        if (bundled == null || !Files.isRegularFile(bundled.resolve("docker-compose.yml"))) {
            bundled = locateBundledLabs();
        }
        Path compose = target.resolve("docker-compose.yml");
        if (!Files.isRegularFile(compose) && bundled != null && Files.isRegularFile(bundled.resolve("docker-compose.yml"))) {
            Files.copy(bundled.resolve("docker-compose.yml"), compose);
        }
        Path env = target.resolve(".env");
        if (!Files.isRegularFile(env)) writeGeneratedEnv(env);
        return target;
    }

    static Path prepareLabsForTesting() throws IOException { return prepareLabs(); }

    private static Path userLabsDirectory() {
        String localAppData = System.getenv("LOCALAPPDATA");
        Path base = localAppData == null || localAppData.isBlank()
                ? Paths.get(System.getProperty("user.home", "."), ".adisdb")
                : Paths.get(localAppData, "AdisDB");
        return base.resolve("labs").toAbsolutePath().normalize();
    }

    private static Path explicitLabsDirectory() {
        String override = System.getProperty("adisdb.labs.dir", "").trim();
        if (override.isBlank()) override = java.util.Objects.toString(System.getenv("ADISDB_LABS_DIR"), "").trim();
        return override.isBlank() ? null : Path.of(override).toAbsolutePath().normalize();
    }

    private static Path locateBundledLabs() {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Paths.get(System.getProperty("user.dir", "."), "labs"));
        try {
            Path code = Paths.get(SandboxProviders.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path root = Files.isRegularFile(code) ? code.getParent() : code;
            candidates.add(root.resolve("labs"));
            candidates.add(root.resolve("..\\labs").normalize());
        } catch (Exception ignored) { }
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate.resolve("docker-compose.yml")))
                return candidate.toAbsolutePath().normalize();
        }
        return null;
    }

    private static void writeGeneratedEnv(Path file) throws IOException {
        SecureRandom random = new SecureRandom();
        String common = randomSecret(random, 28);
        String sqlServer = randomSecret(random, 20) + "Aa1!";
        StringBuilder content = new StringBuilder()
                .append("# Generado por AdisDB para laboratorios locales. No subir a Git.\n")
                .append("MYSQL_ROOT_PASSWORD=").append(common).append('\n')
                .append("MYSQL_PASSWORD=").append(randomSecret(random, 28)).append('\n')
                .append("MARIADB_ROOT_PASSWORD=").append(common).append('\n')
                .append("MARIADB_PASSWORD=").append(randomSecret(random, 28)).append('\n')
                .append("POSTGRES_PASSWORD=").append(randomSecret(random, 28)).append('\n')
                .append("MSSQL_SA_PASSWORD=").append(sqlServer).append('\n')
                .append("ORACLE_PASSWORD=").append(randomSecret(random, 28)).append('\n')
                .append("ORACLE_APP_PASSWORD=").append(randomSecret(random, 28)).append('\n')
                .append("MONGO_ROOT_USERNAME=adisdb_lab\n")
                .append("MONGO_ROOT_PASSWORD=").append(randomSecret(random, 28)).append('\n');
        Files.writeString(file, content.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String randomSecret(SecureRandom random, int length) {
        final String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789_-";
        StringBuilder value = new StringBuilder(length);
        for (int index = 0; index < length; index++) value.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return value.toString();
    }

    private static Map<String, String> readEnv(Path file) {
        Map<String, String> values = new LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8)) {
                String value = line.trim();
                if (value.isBlank() || value.startsWith("#")) continue;
                int separator = value.indexOf('=');
                if (separator <= 0) continue;
                String key = value.substring(0, separator).trim();
                String entry = value.substring(separator + 1).trim();
                if (entry.length() >= 2 && ((entry.startsWith("\"") && entry.endsWith("\"")) || (entry.startsWith("'") && entry.endsWith("'"))))
                    entry = entry.substring(1, entry.length() - 1);
                values.put(key, entry);
            }
        } catch (Exception ignored) {}
        return values;
    }

    private static File h2Driver() throws Exception {
        File driver = h2Driver(false);
        return driver != null ? driver : DriverDownloadService.ensureDownloaded(DatabaseType.H2, null);
    }

    private static File h2Driver(boolean download) throws Exception {
        String override = System.getProperty("adisdb.h2.driver", "").trim();
        if (!override.isBlank() && Files.isRegularFile(Path.of(override))) return Path.of(override).toFile();
        Path local = Path.of("build", "h2-test.jar");
        if (Files.isRegularFile(local)) return local.toAbsolutePath().toFile();
        return DriverDownloadService.findDownloadedDriver(DatabaseType.H2);
    }

    private static File sqliteDriver() throws Exception {
        File driver = sqliteDriver(false);
        return driver != null ? driver : DriverDownloadService.ensureDownloaded(DatabaseType.SQLITE, null);
    }

    private static File sqliteDriver(boolean download) throws Exception {
        String override = System.getProperty("adisdb.sqlite.driver", "").trim();
        if (!override.isBlank() && Files.isRegularFile(Path.of(override))) return Path.of(override).toFile();
        Path local = Path.of("build", "sqlite-jdbc.jar");
        if (Files.isRegularFile(local)) return local.toAbsolutePath().toFile();
        return DriverDownloadService.findDownloadedDriver(DatabaseType.SQLITE);
    }

    private static void deleteTree(Path root) {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }
}
