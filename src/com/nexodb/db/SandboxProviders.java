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
        return SandboxProviders.class.getResource("/labs/docker-compose.yml") != null && dockerAvailable();
    }

    /** Creates a real-engine provider backed by a fresh Docker Compose project.
     * Configuration and daemon checks happen only when the user runs it, so
     * opening the dialog never blocks the Swing event thread.
     */
    public static MigrationSandboxService.SandboxFactory dockerCompose(DatabaseType type) {
        DockerSpec spec = DockerSpec.forType(type);
        if (spec == null) return null;
        return () -> {
            if (!dockerAvailable()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                throw new IOException("El laboratorio requiere un Docker local activo en modo de contenedores Linux y Docker Compose.");
            }
            Path labs = prepareLabs();
            Path envFile = labs.resolve(".env");
            Map<String, String> env = readEnv(envFile);
            String password = env.getOrDefault(spec.passwordVariable(), "").trim();
            if (password.isBlank()) throw new IOException("Falta " + spec.passwordVariable() + " en labs/.env; usa una credencial exclusiva de laboratorio.");
            File driver = DriverDownloadService.supports(type) ? DriverDownloadService.ensureDownloaded(type, null) : null;
            return openDocker(spec, labs, envFile, env, password, driver);
        };
    }

    private static MigrationSandboxService.SandboxTarget openDocker(DockerSpec spec, Path labs, Path envFile,
                                                                       Map<String, String> environment, String password,
                                                                       File driver) throws Exception {
        String runId = "run-" + Instant.now().toEpochMilli() + "-" + UUID.randomUUID().toString().replace('-', '_');
        String project = "adisdb-sandbox-" + runId.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        // Use the current bundled template even when a previous install cached a copy.
        Path compose = Files.createTempFile(labs, "compose-", ".yml");
        DockerResources resources = new DockerResources(project, labs, envFile, compose, spec.composeProfile(), environment);
        JdbcSession session = null;
        try {
            copyBundledCompose(compose);
            resources.started = true;
            resources.command(900, "up", "-d", "--wait");
            int port = parsePublishedPort(resources.command(20, "port", spec.composeProfile(),
                    Integer.toString(spec.type().defaultPort())));
            ConnectionProfile profile = new ConnectionProfile(
                    "sandbox-" + runId, "AdisDB " + spec.label() + " sandbox " + runId,
                    spec.type(), "127.0.0.1", port, spec.database(), spec.user(), spec.jdbcTemplate().formatted(port),
                    spec.type().driverClass(), driver == null ? "" : driver.getAbsolutePath(),
                    AuthenticationMode.DATABASE, SshConfig.disabled(), false);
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
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw error;
        }
    }

    private record DockerSpec(DatabaseType type, String label, String composeProfile, String passwordVariable,
                              String user, String database, String jdbcTemplate) {
        static DockerSpec forType(DatabaseType type) {
            if (type == null) return null;
            return switch (type) {
                case MYSQL -> new DockerSpec(type, "MySQL", "mysql", "MYSQL_PASSWORD", "adisdb_lab", "adisdb_lab",
                        "jdbc:mysql://127.0.0.1:%d/adisdb_lab?useSSL=false&allowPublicKeyRetrieval=true");
                case MARIADB -> new DockerSpec(type, "MariaDB", "mariadb", "MARIADB_PASSWORD", "adisdb_lab", "adisdb_lab",
                        "jdbc:mariadb://127.0.0.1:%d/adisdb_lab?sslMode=disable");
                case POSTGRESQL -> new DockerSpec(type, "PostgreSQL", "postgres", "POSTGRES_PASSWORD", "adisdb_lab", "adisdb_lab",
                        "jdbc:postgresql://127.0.0.1:%d/adisdb_lab");
                case SQLSERVER -> new DockerSpec(type, "SQL Server", "sqlserver", "MSSQL_SA_PASSWORD", "sa", "master",
                        "jdbc:sqlserver://127.0.0.1:%d;databaseName=master;encrypt=false;trustServerCertificate=true");
                case ORACLE -> new DockerSpec(type, "Oracle Free", "oracle", "ORACLE_APP_PASSWORD", "adisdb_lab", "FREEPDB1",
                        "jdbc:oracle:thin:@//127.0.0.1:%d/FREEPDB1");
                default -> null;
            };
        }
    }

    static int parsePublishedPort(String output) throws IOException {
        var endpoint = java.util.regex.Pattern.compile("^127\\.0\\.0\\.1:([0-9]{1,5})$", java.util.regex.Pattern.MULTILINE)
                .matcher(output);
        if (endpoint.find()) {
            int port = Integer.parseInt(endpoint.group(1));
            if (port > 0 && port <= 65535 && !endpoint.find()) return port;
        }
        throw new IOException("Docker no devolvió un puerto local válido para el laboratorio.");
    }

    private static final class DockerResources implements AutoCloseable {
        private final String project;
        private final Path labs, envFile, compose;
        private final String profile;
        private final Map<String, String> environment;
        private boolean started;
        private boolean closed;

        private DockerResources(String project, Path labs, Path envFile, Path compose, String profile,
                                Map<String, String> environment) {
            this.project = project;
            this.labs = labs;
            this.envFile = envFile;
            this.compose = compose;
            this.profile = profile;
            this.environment = environment;
        }

        String command(int timeout, String... args) throws Exception {
            List<String> command = new ArrayList<>(List.of("docker", "compose", "--project-name", project,
                    "--env-file", envFile.toString(), "--file", compose.toString(), "--profile", profile));
            command.addAll(List.of(args));
            return run(command, labs, timeout, environment);
        }

        @Override public synchronized void close() throws Exception {
            if (closed) return;
            boolean interrupted = Thread.interrupted();
            try {
                if (started) command(90, "down", "-v", "--remove-orphans");
                Files.deleteIfExists(compose);
                closed = true;
            } catch (Exception error) {
                throw new IOException("No se pudo limpiar el laboratorio Docker " + project + ".", error);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static String run(List<String> command, Path workingDirectory, int timeoutSeconds,
                              Map<String, String> environment) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDirectory.toFile()).redirectErrorStream(true);
        environment.forEach((key, value) -> {
            if (key.endsWith("_PASSWORD") || key.equals("MONGO_ROOT_USERNAME")) {
                builder.environment().put(key, value);
            }
        });
        builder.environment().remove("COMPOSE_PROFILES");
        Process process = builder.start();
        var output = new java.io.ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (var input = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > 64 * 1024) output.reset();
                    output.write(buffer, 0, count);
                }
            } catch (IOException ignored) { }
        }, "adisdb-docker-output");
        reader.setDaemon(true);
        reader.start();
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("Docker no respondió dentro del tiempo límite del laboratorio.");
            }
            reader.join(2000);
            if (reader.isAlive()) throw new IOException("No se pudo leer la respuesta del laboratorio Docker.");
            String result = output.toString(java.nio.charset.StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) {
                String detail = result.replaceAll("(?i)(password|secret|token)[^\r\n]*", "$1=<redacted>");
                for (var entry : environment.entrySet()) {
                    if (entry.getKey().contains("PASSWORD") && !entry.getValue().isBlank()) {
                        detail = detail.replace(entry.getValue(), "<redacted>");
                    }
                }
                if (detail.length() > 1200) detail = detail.substring(detail.length() - 1200);
                throw new IOException("Docker no pudo completar la operación (código " + process.exitValue() + ").\n" + detail);
            }
            return result;
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }
        }
    }

    private static boolean dockerAvailable() {
        try {
            Path workingDirectory = Path.of(System.getProperty("java.io.tmpdir"));
            run(List.of("docker", "compose", "version"), workingDirectory, 12, Map.of());
            String endpoint = System.getenv("DOCKER_HOST");
            if (endpoint == null || endpoint.isBlank() || System.getenv("DOCKER_CONTEXT") != null) {
                endpoint = run(List.of("docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}"),
                        workingDirectory, 12, Map.of());
            }
            if (!endpoint.startsWith("unix://") && !endpoint.startsWith("npipe://")) return false;
            return run(List.of("docker", "info", "--format", "{{.OSType}}"), workingDirectory, 12, Map.of()).equals("linux");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ignored) {
            return false;
        }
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
    private static synchronized Path prepareLabs() throws IOException {
        Path configured = labsRoot();
        if (configured != null && Files.isRegularFile(configured.resolve(".env"))) return configured;

        Path target = explicitLabsDirectory();
        if (target == null) target = userLabsDirectory();
        Files.createDirectories(target);
        Path compose = target.resolve("docker-compose.yml");
        if (!Files.isRegularFile(compose)) copyBundledCompose(compose);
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

    private static void copyBundledCompose(Path destination) throws IOException {
        try (var source = SandboxProviders.class.getResourceAsStream("/labs/docker-compose.yml")) {
            if (source == null) throw new IOException("La instalación de AdisDB no incluye la plantilla del laboratorio.");
            Files.copy(source, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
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
