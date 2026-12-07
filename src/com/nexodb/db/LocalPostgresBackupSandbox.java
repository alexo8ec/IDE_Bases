package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Runs a disposable, loopback-only PostgreSQL instance from explicitly selected binaries. */
final class LocalPostgresBackupSandbox {
    private static final String ADMIN = "adisdb_bootstrap";
    private static final String RESTORE_USER = "adisdb_restore";
    private static final String DATABASE = "adisdb_rehearsal";
    private static final String HOST = "127.0.0.1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private LocalPostgresBackupSandbox() {}

    static MigrationSandboxService.SandboxTarget open(Path bin, SqlTransferControl control) throws Exception {
        Path executables;
        try { executables = bin.toRealPath(); }
        catch (IOException error) {
            throw new BackupRehearsal.ReviewFailure("Elige la carpeta bin que contiene initdb, postgres y pg_ctl.");
        }
        Path initdb = executable(executables, "initdb");
        Path postgres = executable(executables, "postgres");
        Path pgCtl = executable(executables, "pg_ctl");
        Path root = Files.createTempDirectory("adisdb-backup-postgres-").toRealPath();
        Path data = root.resolve("data");
        var resources = new Resources(root, data, pgCtl);
        JdbcSession lab = null;
        char[] bootstrap = secret();
        char[] restore = secret();
        try {
            Path passwordFile = root.resolve("bootstrap-password");
            try {
                Files.writeString(passwordFile, new String(bootstrap) + "\n", StandardCharsets.US_ASCII);
                run(List.of(initdb.toString(), "-U", ADMIN, "--auth=scram-sha-256", "--no-locale",
                        "--encoding=UTF8", "--pwfile=" + passwordFile, "-D", data.toString()),
                        root, 75, "No se pudo inicializar PostgreSQL para el ensayo.", control);
            } finally {
                Files.deleteIfExists(passwordFile);
            }
            control.check();
            var loopback = InetAddress.getByName(HOST);
            int port;
            try (var portReservation = new ServerSocket(0, 1, loopback)) {
                port = portReservation.getLocalPort();
            }
            resources.server = launch(List.of(postgres.toString(), "-D", data.toString(),
                    "-h", HOST, "-p", Integer.toString(port), "-c", "unix_socket_directories="), root);
            try (var admin = awaitReady(port, bootstrap, resources.server, control)) {
                try (var statement = admin.connection().createStatement()) {
                    statement.setQueryTimeout(10);
                    try (var rows = statement.executeQuery("SHOW data_directory")) {
                        if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), data)) {
                            throw new IOException("PostgreSQL no confirmó el directorio de ensayo.");
                        }
                    }
                    // The password is generated internally from hex digits and belongs only to this instance.
                    statement.execute("CREATE ROLE " + RESTORE_USER
                            + " LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD '" + new String(restore) + "'");
                    statement.execute("CREATE DATABASE " + DATABASE + " OWNER " + RESTORE_USER);
                }
            }
            lab = connect(port, DATABASE, RESTORE_USER, restore);
            JdbcSession active = lab;
            String identity = UUID.randomUUID().toString();
            AutoCloseable cleanup = () -> {
                try (resources; active) { /* Release the client before stopping PostgreSQL. */ }
            };
            return new MigrationSandboxService.SandboxTarget(DatabaseType.POSTGRESQL, "TESTING", identity,
                    true, active.connection(), new MigrationSandboxService.IsolationEvidence(
                    "PostgreSQL local temporal", identity, identity, true, true), cleanup);
        } catch (Exception failure) {
            if (lab != null) {
                try { lab.close(); } catch (Exception close) { failure.addSuppressed(close); }
            }
            try { resources.close(); } catch (Exception close) { failure.addSuppressed(close); }
            throw failure;
        } finally {
            Arrays.fill(bootstrap, '\0');
            Arrays.fill(restore, '\0');
        }
    }

    private static JdbcSession connect(int port, String database, String user, char[] password) throws Exception {
        String url = "jdbc:postgresql://" + HOST + ":" + port + "/" + database + "?sslmode=disable&connectTimeout=3";
        var profile = new ConnectionProfile("postgres-backup-lab", "Ensayo local PostgreSQL",
                DatabaseType.POSTGRESQL, HOST, port, database, user, url,
                DatabaseType.POSTGRESQL.driverClass(), "", false);
        return JdbcSession.open(profile, password);
    }

    private static char[] secret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        try { return HexFormat.of().formatHex(bytes).toCharArray(); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }

    private static Path executable(Path bin, String name) throws IOException {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        Path file = bin.resolve(windows ? name + ".exe" : name);
        if (!Files.isRegularFile(file) || !Files.isExecutable(file)) {
            throw new BackupRehearsal.ReviewFailure("Elige la carpeta bin que contiene initdb, postgres y pg_ctl.");
        }
        return file;
    }

    private static Process launch(List<String> command, Path root) throws IOException {
        // Native child processes must not inherit an open file in the directory we will remove.
        return new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    private static void run(List<String> command, Path root, int seconds, String failure,
                            SqlTransferControl control) throws Exception {
        Process process = launch(command, root);
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                if (control != null) control.check();
                if (System.nanoTime() >= deadline) throw new BackupRehearsal.ReviewFailure(failure);
            }
            if (process.exitValue() != 0) throw new BackupRehearsal.ReviewFailure(failure);
        } finally {
            if (process.isAlive()) stopTree(process);
        }
    }

    private static void stopTree(Process process) throws InterruptedException {
        List<ProcessHandle> children = process.descendants().toList();
        children.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((process.isAlive() || children.stream().anyMatch(ProcessHandle::isAlive)) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
    }

    private static void removeTemporaryDirectory(Path root) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!Files.notExists(root)) {
            try {
                List<Path> entries;
                try (var paths = Files.walk(root)) {
                    entries = paths.sorted(Comparator.reverseOrder()).toList();
                }
                for (Path entry : entries) Files.deleteIfExists(entry);
                return;
            } catch (IOException locked) {
                if (System.nanoTime() >= deadline) throw locked;
                Thread.sleep(100);
            }
        }
    }

    private static JdbcSession awaitReady(int port, char[] password, Process server,
                                          SqlTransferControl control) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (server.isAlive() && System.nanoTime() < deadline) {
            control.check();
            try {
                return connect(port, "postgres", ADMIN, password);
            } catch (SQLException waiting) {
                String state = waiting.getSQLState();
                if (state == null || !state.startsWith("08") && !"57P03".equals(state)) throw waiting;
                Thread.sleep(125);
            }
        }
        throw new BackupRehearsal.ReviewFailure("La instancia temporal de PostgreSQL no inició.");
    }

    private static final class Resources implements AutoCloseable {
        private final Path root;
        private final Path data;
        private final Path pgCtl;
        private Process server;

        Resources(Path root, Path data, Path pgCtl) { this.root = root; this.data = data; this.pgCtl = pgCtl; }

        @Override public void close() throws Exception {
            boolean interrupted = Thread.interrupted();
            try {
                if (server != null && server.isAlive()) {
                    try {
                        run(List.of(pgCtl.toString(), "-D", data.toString(), "-w", "-t", "12", "stop", "-m", "fast"),
                                root, 15, "No se pudo detener la instancia temporal de PostgreSQL.", null);
                    } finally {
                        if (server.isAlive()) stopTree(server);
                    }
                }
            } finally {
                try {
                    removeTemporaryDirectory(root);
                } finally {
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        }
    }
}
