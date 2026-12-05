package com.nexodb.db;

import com.nexodb.model.*;
import com.nexodb.util.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * Local application scheduler. Jobs are persisted; credentials are retained
 * only in session memory.
 */
public final class ScheduledTasks implements AutoCloseable {
    public enum Kind {
        BACKUP, REPORT, SQL, MIGRATION
    }

    public record Task(String id, String name, String profile, String database, Kind kind, String script, String hash,
            String output, int minutes, Instant next, boolean enabled, int retention) {
        public Task(String id, String name, String profile, String database, Kind kind, String script, String hash,
                String output, int minutes, Instant next, boolean enabled) {
            this(id, name, profile, database, kind, script, hash, output, minutes, next, enabled, 7);
        }
    }

    public record State(boolean running, String status, String output, Instant lastRun) {
    }

    private record MigrationApproval(String destination, String destinationHash, String scope) {}

    public static final class MigrationReview {
        private final Task task;
        private final String originHash;
        private final MigrationApproval approval;
        private final List<String> tables;
        private final RelatedMigrationRecipe.Mode mode;

        private MigrationReview(Task task, String originHash, MigrationApproval approval,
                                List<String> tables, RelatedMigrationRecipe.Mode mode) {
            this.task = task;
            this.originHash = originHash;
            this.approval = approval;
            this.tables = List.copyOf(tables);
            this.mode = mode;
        }

        public List<String> tables() { return tables; }
        public RelatedMigrationRecipe.Mode mode() { return mode; }
    }

    @FunctionalInterface
    public interface Passwords {
        char[] load(String profile) throws Exception;
    }

    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final Map<String, State> states = new HashMap<>();
    private final Map<String, char[]> passwords = new HashMap<>(), taskPasswords = new HashMap<>();
    private final Map<String, SqlTransferControl> running = new HashMap<>();
    private final Set<String> queued = new HashSet<>();
    private final Path file;
    private final Function<String, ConnectionProfile> profiles;
    private final Passwords stored;
    private final Consumer<String> notify;
    private final Map<String, String> signatures = new HashMap<>();
    private final Map<String, MigrationApproval> migrations = new HashMap<>();
    private volatile BooleanSupplier licenseCheck = () -> true;

    public void setLicenseCheck(BooleanSupplier check) {
        licenseCheck = check;
    }

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "nexodb-scheduled-jobs");
        thread.setDaemon(true);
        return thread;
    });
    private boolean closed;

    public ScheduledTasks(Path file, Function<String, ConnectionProfile> profiles, Passwords stored,
            Consumer<String> notify, boolean start) {
        this.file = file;
        this.profiles = profiles;
        this.stored = stored;
        this.notify = notify;
        load();
        if (start)
            executor.scheduleWithFixedDelay(this::tick, 10, 10, TimeUnit.SECONDS);
    }

    private synchronized void load() {
        if (file == null)
            return;
        try {
            Properties p = AtomicProperties.read(file);
            int count = Math.min(200, Integer.parseInt(p.getProperty("count", "0")));
            for (int i = 0; i < count; i++) {
                String k = i + ".";
                Task task = readTask(p, k);
                tasks.put(task.id(), task);
                signatures.put(task.id(), p.getProperty(k + "connectionHash", ""));
                if (task.kind() == Kind.MIGRATION)
                    migrations.put(task.id(), readMigration(p, k));
                states.put(task.id(),
                        new State(false, p.getProperty(k + "status", ""), p.getProperty(k + "lastOutput", ""),
                                p.containsKey(k + "lastRun") ? Instant.parse(p.getProperty(k + "lastRun")) : null));
            }
        } catch (Exception error) {
            notify.accept("No se pudieron cargar las tareas: " + error.getMessage());
        }
    }

    private static Task readTask(Properties p, String key) {
        return new Task(p.getProperty(key + "id"), p.getProperty(key + "name"), p.getProperty(key + "profile"),
                p.getProperty(key + "database"), Kind.valueOf(p.getProperty(key + "kind")),
                p.getProperty(key + "script", ""), p.getProperty(key + "hash", ""), p.getProperty(key + "output"),
                Integer.parseInt(p.getProperty(key + "minutes", "0")), Instant.parse(p.getProperty(key + "next")),
                Boolean.parseBoolean(p.getProperty(key + "enabled", "false")),
                Integer.parseInt(p.getProperty(key + "retention", "7")));
    }

    private static MigrationApproval readMigration(Properties p, String key) {
        return new MigrationApproval(p.getProperty(key + "destination", ""),
                p.getProperty(key + "destinationHash", ""), p.getProperty(key + "migrationScope", ""));
    }

    private synchronized void save() throws IOException {
        if (file == null)
            return;
        Properties p = new Properties();
        p.setProperty("count", "" + tasks.size());
        int i = 0;
        for (Task t : tasks.values()) {
            String k = (i++) + ".";
            p.setProperty(k + "id", t.id());
            p.setProperty(k + "name", t.name());
            p.setProperty(k + "profile", t.profile());
            p.setProperty(k + "database", t.database());
            p.setProperty(k + "kind", t.kind().name());
            p.setProperty(k + "script", t.script());
            p.setProperty(k + "hash", t.hash());
            p.setProperty(k + "output", t.output());
            p.setProperty(k + "minutes", "" + t.minutes());
            p.setProperty(k + "next", t.next().toString());
            p.setProperty(k + "enabled", "" + t.enabled());
            p.setProperty(k + "retention", "" + t.retention());
            p.setProperty(k + "connectionHash", signatures.getOrDefault(t.id(), ""));
            MigrationApproval migration = migrations.get(t.id());
            if (migration != null) {
                p.setProperty(k + "destination", migration.destination());
                p.setProperty(k + "destinationHash", migration.destinationHash());
                p.setProperty(k + "migrationScope", migration.scope());
            }
            State state = states.get(t.id());
            if (state != null) {
                p.setProperty(k + "status", state.status());
                p.setProperty(k + "lastOutput", state.output());
                if (state.lastRun() != null)
                    p.setProperty(k + "lastRun", state.lastRun().toString());
            }
        }
        AtomicProperties.write(file, p);
    }

    public synchronized List<Task> list() {
        return List.copyOf(tasks.values());
    }

    public synchronized State state(String id) {
        return states.getOrDefault(id, new State(false, "", "", null));
    }

    public synchronized String migrationDestination(String id) {
        MigrationApproval approval = migrations.get(id);
        return approval == null ? "" : approval.destination();
    }

    public synchronized List<Task> runningTasks() {
        return tasks.values().stream().filter(task -> state(task.id()).running()).toList();
    }

    public synchronized void credentials(String profile, char[] value) {
        char[] previous = passwords.put(profile, value.clone());
        if (previous != null)
            Arrays.fill(previous, '\0');
    }

    public synchronized void taskCredentials(String task, char[] value) {
        char[] previous = taskPasswords.put(task, value.clone());
        if (previous != null)
            Arrays.fill(previous, '\0');
    }

    /**
     * Returns a disposable copy for a short-lived connection such as catalog
     * discovery.
     */
    public synchronized char[] credentials(String profile) throws Exception {
        if (passwords.containsKey(profile))
            return passwords.get(profile).clone();
        throw new IllegalStateException("La contraseña de la conexión no está disponible en esta sesión.");
    }

    public synchronized void put(Task task) throws IOException {
        put(task, null);
    }

    public MigrationReview reviewMigration(Task task, char[] sourcePassword, char[] destinationPassword) throws Exception {
        if (task.kind() != Kind.MIGRATION) throw new IllegalArgumentException("La tarea no es una migración.");
        var recipe = ScheduledMigration.recipe(task);
        ConnectionProfile origin = requireProfile(recipe.origin());
        ConnectionProfile destination = requireProfile(recipe.destination());
        try (JdbcSession reader = open(ScheduledMigration.access(origin, true), sourcePassword.clone());
             JdbcSession writer = open(ScheduledMigration.access(destination,
                     recipe.mode() == RelatedMigrationRecipe.Mode.COMPARE), destinationPassword.clone())) {
            RelatedTableMigration.startSourceSnapshot(reader);
            var inspection = ScheduledMigration.inspect(recipe, reader, writer);
            return new MigrationReview(task, signature(origin),
                    new MigrationApproval(destination.id(), signature(destination), inspection.scope()),
                    inspection.plan().tables().stream().map(RelatedTablePlan.Table::label).toList(), recipe.mode());
        }
    }

    public synchronized void putMigration(Task task, MigrationReview review) throws IOException {
        if (task.kind() != Kind.MIGRATION || review == null || !review.task.equals(task))
            throw new IllegalArgumentException("Revisa la migración antes de guardarla.");
        put(task, review);
    }

    private void put(Task task, MigrationReview review) throws IOException {
        if (closed)
            throw new IllegalStateException("Scheduler closed");
        if (task.kind() == Kind.MIGRATION && review == null)
            throw new IllegalArgumentException("Revisa la migración antes de guardarla.");
        if (queued.contains(task.id()) || running.containsKey(task.id()))
            throw new IllegalStateException("La tarea está en ejecución.");
        if (task.name().isBlank() || task.database().isBlank() || task.minutes() < 0 || task.minutes() > 525600
                || task.retention() < 0 || task.retention() > 1000)
            throw new IllegalArgumentException("Revisa nombre, base, frecuencia y retención de la tarea.");
        if (tasks.size() >= 200 && !tasks.containsKey(task.id()))
            throw new IllegalArgumentException("Máximo de 200 tareas.");
        try (StoreLease lease = requireStoreLease()) {
            ConnectionProfile profile = requireProfile(task.profile());
            if (review != null) {
                ConnectionProfile destination = requireProfile(review.approval.destination());
                Task existing = tasks.get(task.id());
                if (existing != null && (existing.kind() != Kind.MIGRATION || !existing.profile().equals(task.profile())
                        || !destination.id().equals(migrationDestination(task.id()))))
                    throw new IOException("Crea una nueva tarea para cambiar las conexiones de origen o destino.");
                if (!signature(profile).equals(review.originHash)
                        || !signature(destination).equals(review.approval.destinationHash()))
                    throw new IOException("Una conexión cambió. Vuelve a revisar la migración.");
                ScheduledMigration.recipe(task);
                migrations.put(task.id(), review.approval);
            } else migrations.remove(task.id());
            signatures.put(task.id(), signature(profile));
            tasks.put(task.id(), task);
            State previous = states.get(task.id());
            states.put(task.id(), new State(false, "Configuración y credencial verificadas; pendiente de ejecución.",
                    previous == null ? "" : previous.output(), previous == null ? null : previous.lastRun()));
            save();
        }
    }

    private ConnectionProfile requireProfile(String id) {
        ConnectionProfile profile = profiles.apply(id);
        if (profile == null) throw new IllegalArgumentException("La conexión de la tarea ya no existe.");
        return profile;
    }

    public synchronized void enable(String id, boolean enabled) throws IOException {
        Task t = tasks.get(id);
        if (t != null) {
            if (queued.contains(id))
                throw new IllegalStateException("La tarea está en ejecución.");
            try (StoreLease lease = requireStoreLease()) {
                tasks.put(id,
                        new Task(t.id(), t.name(), t.profile(), t.database(), t.kind(), t.script(), t.hash(),
                                t.output(), t.minutes(), t.next().isBefore(Instant.now()) ? Instant.now() : t.next(),
                                enabled, t.retention()));
                save();
            }
        }
    }

    public synchronized void delete(String id) throws IOException {
        if (queued.contains(id) || running.containsKey(id))
            throw new IllegalStateException("Cancela o espera a que termine la tarea.");
        try (StoreLease lease = requireStoreLease()) {
            tasks.remove(id);
            states.remove(id);
            signatures.remove(id);
            migrations.remove(id);
            clearSecret(id);
            clearSecret(ScheduledTaskSecrets.destinationKey(id));
            save();
        }
    }

    public synchronized boolean runNow(String id) {
        Task task = tasks.get(id);
        if (closed || task == null || !queued.add(id))
            return false;
        states.put(id, new State(true, "En espera…", state(id).output(), state(id).lastRun()));
        executor.execute(() -> execute(task));
        return true;
    }

    public void tick() {
        runDue();
    }

    public int runDue() {
        if (file != null && !reload())
            return 0;
        int count = 0;
        for (Task task : list())
            if (task.enabled() && !task.next().isAfter(Instant.now()) && runNow(task.id()))
                count++;
        return count;
    }

    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < end) {
            synchronized (this) {
                if (queued.isEmpty() && running.isEmpty())
                    return true;
            }
            Thread.sleep(100);
        }
        return false;
    }

    public synchronized boolean reload() {
        if (!queued.isEmpty() || !running.isEmpty() || file == null)
            return false;
        try (StoreLease lease = tryStoreLease()) {
            if (lease == null)
                return false;
            tasks.clear();
            states.clear();
            signatures.clear();
            migrations.clear();
            load();
            return true;
        } catch (IOException error) {
            return false;
        }
    }

    public void cancel(String id) {
        SqlTransferControl control;
        synchronized (this) {
            control = running.get(id);
        }
        if (control != null) {
            Thread thread = new Thread(control::cancel, "nexodb-job-cancel");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private char[] password(Task task) throws Exception {
        return password(task.id(), task.profile());
    }

    private char[] password(String key, String profile) throws Exception {
        synchronized (this) {
            if (taskPasswords.containsKey(key))
                return taskPasswords.get(key).clone();
            if (passwords.containsKey(profile))
                return passwords.get(profile).clone();
        }
        char[] value = stored.load(key);
        if (value == null)
            value = stored.load(profile);
        if (value == null && requireProfile(profile).type() == DatabaseType.SQLITE)
            return new char[0];
        if (value == null)
            throw new IllegalStateException(
                    "Falta la contraseña cifrada de esta tarea. Edítala una vez para verificarla y guardarla de forma segura.");
        return value;
    }

    private void clearSecret(String key) {
        char[] previous = taskPasswords.remove(key);
        if (previous != null) Arrays.fill(previous, '\0');
    }

    private boolean stillScheduled(Task task) throws IOException {
        if (file == null) return true;
        var properties = AtomicProperties.read(file);
        int count = Math.min(200, Integer.parseInt(properties.getProperty("count", "0")));
        for (int i = 0; i < count; i++) {
            String key = i + ".";
            if (!task.id().equals(properties.getProperty(key + "id"))) continue;
            return task.equals(readTask(properties, key))
                    && Objects.equals(signatures.get(task.id()), properties.getProperty(key + "connectionHash", ""))
                    && (task.kind() != Kind.MIGRATION
                        || Objects.equals(migrations.get(task.id()), readMigration(properties, key)));
        }
        return false;
    }

    private void execute(Task task) {
        StoreLease lease;
        try {
            lease = tryStoreLease();
        } catch (IOException error) {
            synchronized (this) {
                queued.remove(task.id());
                states.put(task.id(), new State(false, error.getMessage(), "", Instant.now()));
            }
            return;
        }
        if (lease == null) {
            synchronized (this) {
                queued.remove(task.id());
                states.put(task.id(),
                        new State(false, "Otra instancia de AdisDB está ejecutando las tareas.", "", Instant.now()));
            }
            return;
        }
        try {
            SqlTransferControl control = new SqlTransferControl();
            synchronized (this) {
                if (closed) {
                    queued.remove(task.id());
                    return;
                }
                try {
                    if (!stillScheduled(task)) {
                        queued.remove(task.id());
                        states.put(task.id(), new State(false, "La planificación cambió. Actualiza la lista de tareas.",
                                "", state(task.id()).lastRun()));
                        return;
                    }
                } catch (IOException | IllegalArgumentException error) {
                    queued.remove(task.id());
                    states.put(task.id(), new State(false, "No se pudo comprobar la planificación.", "", state(task.id()).lastRun()));
                    return;
                }
                running.put(task.id(), control);
                states.put(task.id(), new State(true, "Ejecutando…", "", Instant.now()));
            }
            String status = "", output = "";
            String auditConnection = task.profile();
            boolean sqlApproved = false;
            boolean success = false;
            try {
                if (!licenseCheck.getAsBoolean())
                    throw new IllegalStateException("Activa una licencia vigente antes de ejecutar tareas.");
                ConnectionProfile original = profiles.apply(task.profile());
                if (original == null)
                    throw new IllegalStateException("La conexión de la tarea ya no existe.");
                auditConnection = original.name();
                synchronized (this) {
                    if (!signature(original).equals(signatures.get(task.id())))
                        throw new IllegalStateException(
                                "La conexión cambió. Edita y revisa de nuevo la tarea antes de ejecutarla.");
                }
                if (task.kind() == Kind.SQL && original.readOnly())
                    throw new IllegalStateException("La conexión es de solo lectura. No se ejecutó el script.");
                if ((task.kind() == Kind.SQL || task.kind() == Kind.REPORT)
                        && !SqlFiles.diskHash(Path.of(task.script())).equals(task.hash()))
                    throw new IllegalStateException(
                            "El archivo SQL cambió. Edita la tarea y vuelve a revisar el archivo antes de ejecutarlo.");
                Path folder = Path.of(task.output()).toAbsolutePath();
                Files.createDirectories(folder);
                String artifactPrefix = BackupCatalog.artifactPrefix(task.id(), task.name()),
                        prefix = artifactPrefix + "-"
                                + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                                        .withZone(ZoneId.systemDefault()).format(Instant.now())
                                + "-" + UUID.randomUUID().toString().substring(0, 8);
                ConnectionProfile isolated = new ConnectionProfile(original.id(), original.name(), original.type(),
                        original.host(), original.port(), original.database(), original.username(), original.jdbcUrl(),
                        original.driverClass(), original.driverJar(), original.authenticationMode(), original.ssh(),
                        task.kind() != Kind.SQL);
                char[] secret = password(task);
                try (JdbcSession session = open(isolated, secret)) {
                    if (task.kind() != Kind.MIGRATION) session.connection().setCatalog(task.database());
                    if (task.kind() != Kind.MIGRATION && original.type() == DatabaseType.POSTGRESQL
                            && !task.database().equals(session.connection().getCatalog()))
                        throw new IllegalStateException(
                                "La base PostgreSQL debe coincidir con la base del perfil de conexión.");
                    switch (task.kind()) {
                        case BACKUP -> {
                            Path path = folder.resolve(prefix + ".sql");
                            long rows;
                            if (SqlBackupService.supported(isolated.type())) {
                                var result = SqlBackupService.write(session.connection(), isolated.type(),
                                        task.database(),
                                        SqlBackupService.objects(session.connection(), task.database()),
                                        backupOptions(), path, control, p -> {
                                        });
                                rows = result.rows();
                            } else if (PortableBackupService.supported(isolated.type())) {
                                var result = PortableBackupService.write(session.connection(), isolated.type(),
                                        task.database(),
                                        PortableBackupService.objects(session.connection(), task.database()),
                                        backupOptions(), path, control, p -> {
                                        });
                                rows = result.rows();
                            } else
                                throw new IllegalArgumentException(
                                        "Este motor todavía no admite respaldos SQL programados.");
                            BackupCatalog.record(path, task.id(), task.name(), isolated.type(), task.database(), rows);
                            List<Path> removed = BackupCatalog.prune(folder, artifactPrefix, task.retention(), path);
                            output = path.toString();
                            status = "Respaldo completo y verificado: " + rows
                                    + " filas · incluye DROP IF EXISTS para restauración"
                                    + (removed.isEmpty() ? "" : " · " + removed.size() + " anterior(es) retirado(s)");
                        }
                        case SQL -> {
                            var analyzed = SqlImportService.analyze(Path.of(task.script()), control);
                            if (!analyzed.sha256().equals(task.hash()))
                                throw new IOException("El archivo SQL cambió. Revisa de nuevo la tarea.");
                            sqlApproved = true;
                            auditScript(task, auditConnection, "APPROVED");
                            var result = SqlImportService.restore(session.connection(), analyzed,
                                    new SqlImportService.Options(task.database(), false, false, false), control, p -> {
                                    });
                            status = "Script completado: " + result.executed() + " sentencias";
                            auditScript(task, auditConnection, "EXECUTED");
                        }
                        case REPORT -> {
                            long rows = report(session.connection(), Path.of(task.script()), task.hash(), folder,
                                    prefix, control);
                            output = folder.toString();
                            status = "Reporte completo: " + rows + " filas";
                        }
                        case MIGRATION -> {
                            var result = executeMigration(task, session, control);
                            Path path = folder.resolve(prefix + "-migracion.json");
                            status = result.status();
                            try {
                                SqlFiles.write(path, Json.stringify(result.report()) + "\n");
                                output = path.toString();
                            } catch (IOException error) {
                                status += " No se pudo guardar el informe de ejecución.";
                            }
                        }
                    }
                }
                success = true;
            } catch (Exception error) {
                if (task.kind() == Kind.SQL) {
                    String outcome = !sqlApproved ? "BLOCKED" : control.cancelled() ? "CANCELLED"
                            : error instanceof SqlImportService.ImportFailure failure && failure.completed() > 0
                            ? "FAILED_AFTER_STATEMENTS" : "FAILED";
                    auditScript(task, auditConnection, outcome);
                }
                Throwable cause = error;
                while (cause.getCause() != null)
                    cause = cause.getCause();
                if (closed)
                    status = "Interrumpida al cerrar AdisDB. Queda pendiente para que el ejecutor externo la reintente.";
                else if (task.kind() == Kind.MIGRATION && control.cancelled())
                    status = "Cancelada por el usuario. " + Objects.toString(error.getMessage(), "");
                else
                    status = cause instanceof CancellationException
                            ? "Cancelada por el usuario. Los cambios DDL ya aplicados pueden permanecer."
                            : Objects.toString(cause.getMessage(), cause.toString());
            } finally {
                synchronized (this) {
                    running.remove(task.id());
                    queued.remove(task.id());
                    states.put(task.id(), new State(false, status, output, Instant.now()));
                    Task current = tasks.get(task.id());
                    if (current != null)
                        tasks.put(task.id(), afterRun(task, success, closed, Instant.now()));
                    try {
                        save();
                    } catch (IOException error) {
                        notify.accept("No se pudo guardar el estado de tareas: " + error.getMessage());
                    }
                }
                notify.accept(task.name() + ": " + status);
            }
        } finally {
            lease.close();
        }
    }

    private static void auditScript(Task task, String connection, String outcome) {
        AuditLog.configured().record("SCHEDULED_SQL_WRITE", connection, task.database(), outcome, task.hash());
    }

    private ScheduledMigration.Result executeMigration(Task task, JdbcSession reader, SqlTransferControl control)
            throws Exception {
        var recipe = ScheduledMigration.recipe(task);
        MigrationApproval approval;
        synchronized (this) { approval = migrations.get(task.id()); }
        if (approval == null || approval.scope().isBlank() || !recipe.destination().equals(approval.destination()))
            throw new IllegalStateException("La migración requiere una revisión guardada.");
        ConnectionProfile destination = requireProfile(approval.destination());
        if (!signature(destination).equals(approval.destinationHash()))
            throw new IllegalStateException("La conexión de destino cambió. Revisa de nuevo la tarea.");
        control.check();
        char[] secret = password(ScheduledTaskSecrets.destinationKey(task.id()), destination.id());
        try (JdbcSession writer = open(ScheduledMigration.access(destination,
                recipe.mode() == RelatedMigrationRecipe.Mode.COMPARE), secret)) {
            return ScheduledMigration.run(recipe, reader, writer, approval.scope(), control);
        }
    }

    private static JdbcSession open(ConnectionProfile profile, char[] password) throws Exception {
        try {
            return JdbcSession.open(profile, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static SqlBackupService.Options backupOptions() {
        return new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, true, true, true, true);
    }

    static Task afterRun(Task task, boolean success, boolean closing, Instant now) {
        if (closing && !success)
            return new Task(task.id(), task.name(), task.profile(), task.database(), task.kind(), task.script(),
                    task.hash(), task.output(), task.minutes(), now.plusSeconds(60), task.enabled(), task.retention());
        Instant next = task.minutes() > 0 ? nextScheduled(task, now) : task.next();
        return new Task(task.id(), task.name(), task.profile(), task.database(), task.kind(), task.script(),
                task.hash(), task.output(), task.minutes(), next, success && task.enabled() && task.minutes() > 0,
                task.retention());
    }

    static Instant nextScheduled(Task task, Instant now) {
        if (task.minutes() <= 0)
            return task.next();
        long step = task.minutes() * 60L;
        if (task.next().isAfter(now))
            return task.next();
        long elapsed = Math.max(0, Duration.between(task.next(), now).getSeconds());
        return task.next().plusSeconds((elapsed / step + 1) * step);
    }

    private static String signature(ConnectionProfile p) {
        var s = p.ssh();
        return SqlFiles.hash(String.join("\n", p.id(), p.type().name(), p.host(), "" + p.port(), p.database(),
                p.username(), p.jdbcUrl(), p.driverClass(), p.driverJar(), p.authenticationMode().name(),
                "" + p.readOnly(), "" + s.enabled(), s.host(), "" + s.port(), s.username(), s.authentication().name(),
                s.privateKey(), s.knownHosts(), "" + s.strictHostKeyChecking(), "" + s.localPort(),
                "" + s.connectTimeoutSeconds(), "" + s.keepAliveSeconds()));
    }

    private StoreLease requireStoreLease() throws IOException {
        StoreLease lease = tryStoreLease();
        if (lease == null)
            throw new IOException(
                    "Otra instancia está ejecutando o actualizando las tareas. Intenta de nuevo cuando termine.");
        return lease;
    }

    private StoreLease tryStoreLease() throws IOException {
        if (file == null)
            return StoreLease.noop();
        Path lock = file.resolveSibling(file.getFileName() + ".runner.lock").toAbsolutePath();
        Files.createDirectories(lock.getParent());
        FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock value;
            try {
                value = channel.tryLock();
            } catch (OverlappingFileLockException error) {
                value = null;
            }
            if (value == null) {
                channel.close();
                return null;
            }
            return new StoreLease(channel, value);
        } catch (IOException | RuntimeException error) {
            try {
                channel.close();
            } catch (IOException ignored) {
            }
            throw error;
        }
    }

    private static final class StoreLease implements AutoCloseable {
        private final FileChannel channel;
        private final FileLock lock;

        private StoreLease(FileChannel channel, FileLock lock) {
            this.channel = channel;
            this.lock = lock;
        }

        static StoreLease noop() {
            return new StoreLease(null, null);
        }

        public void close() {
            try {
                if (lock != null && lock.isValid())
                    lock.release();
            } catch (IOException ignored) {
            }
            try {
                if (channel != null)
                    channel.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static long report(Connection connection, Path file, String expected, Path output, String prefix,
            SqlTransferControl control) throws Exception {
        SqlFiles.Loaded loaded = SqlFiles.read(file);
        if (!loaded.diskHash().equals(expected))
            throw new IOException("El archivo SQL cambió. Revisa de nuevo la tarea.");
        long rows = 0;
        int index = 0;
        try (SqlScriptReader reader = new SqlScriptReader(new StringReader(loaded.text()))) {
            SqlScriptReader.Statement sql;
            while ((sql = reader.next()) != null) {
                control.check();
                var tokens = SqlScriptTools.tokens(sql.sql());
                if (tokens.isEmpty() || !tokens.get(0).is("SELECT") || !SqlExecutionPolicy.readOnly(sql.sql()))
                    throw new IllegalArgumentException(
                            "Los reportes admiten sentencias SELECT de solo lectura. Para mantenimiento usa una tarea de script SQL.");
                try (Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY,
                        ResultSet.CONCUR_READ_ONLY)) {
                    control.active(statement);
                    statement.setFetchSize(
                            connection.getMetaData().getDriverName().toLowerCase(Locale.ROOT).contains("mysql")
                                    ? Integer.MIN_VALUE
                                    : 128);
                    try (ResultSet result = statement.executeQuery(sql.sql())) {
                        index++;
                        Path html = output.resolve(prefix + "-" + index + ".html"),
                                csv = output.resolve(prefix + "-" + index + ".csv");
                        rows += writeReport(result, html, csv, control);
                    }
                } finally {
                    control.active(null);
                }
            }
        }
        if (index == 0)
            throw new IllegalArgumentException("El archivo no contiene consultas SELECT.");
        return rows;
    }

    private static long writeReport(ResultSet result, Path html, Path csv, SqlTransferControl control)
            throws Exception {
        Path h = Files.createTempFile(html.getParent(), ".report-", ".html"),
                c = Files.createTempFile(csv.getParent(), ".report-", ".csv");
        long rows = 0;
        try {
            try (Writer web = Files.newBufferedWriter(h); Writer text = Files.newBufferedWriter(c)) {
                web.write(
                        "<!doctype html><meta charset=\"utf-8\"><title>AdisDB SQL report</title><style>body{font:14px system-ui}table{border-collapse:collapse}th,td{padding:6px;border:1px solid #ccc}</style><table><thead><tr>");
                var metadata = result.getMetaData();
                int count = metadata.getColumnCount();
                for (int i = 1; i <= count; i++) {
                    String label = metadata.getColumnLabel(i);
                    web.write("<th>" + html(label) + "</th>");
                    if (i > 1)
                        text.write(',');
                    text.write(csv(label));
                }
                web.write("</tr></thead><tbody>");
                text.write('\n');
                while (result.next()) {
                    control.check();
                    web.write("<tr>");
                    for (int i = 1; i <= count; i++) {
                        String value = result.getString(i);
                        web.write("<td>" + html(value == null ? "(NULL)" : value) + "</td>");
                        if (i > 1)
                            text.write(',');
                        text.write(csv(value == null ? "" : value));
                    }
                    web.write("</tr>\n");
                    text.write('\n');
                    rows++;
                }
                web.write("</tbody></table>");
            }
            control.check();
            Files.move(h, html);
            Files.move(c, csv);
            return rows;
        } finally {
            Files.deleteIfExists(h);
            Files.deleteIfExists(c);
        }
    }

    private static String html(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String csv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    public void close() {
        List<SqlTransferControl> controls;
        synchronized (this) {
            if (closed)
                return;
            closed = true;
            controls = List.copyOf(running.values());
        }
        for (SqlTransferControl control : controls) {
            Thread thread = new Thread(control::cancel, "nexodb-job-close");
            thread.setDaemon(true);
            thread.start();
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(3, TimeUnit.SECONDS))
                executor.shutdownNow();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        synchronized (this) {
            for (char[] value : passwords.values())
                Arrays.fill(value, '\0');
            for (char[] value : taskPasswords.values())
                Arrays.fill(value, '\0');
            passwords.clear();
            taskPasswords.clear();
        }
    }
}
