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
        BACKUP, REPORT, SQL, MIGRATION, COMPARISON, SYNCHRONIZATION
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

    public enum RunOutcome { SUCCEEDED, FAILED, INCOMPLETE, REVIEW_REQUIRED, BUSY, NOT_FOUND, STALE, UNKNOWN }

    public record RunResult(RunOutcome outcome, String artifact) {
        public RunResult { artifact = Objects.toString(artifact, ""); }
    }

    private record Submission(boolean accepted, CompletableFuture<RunResult> completion) {}

    private record MigrationApproval(String destination, String destinationHash, String scope) {}
    private record StoredTask(Task task, State state, String connectionHash, MigrationApproval migration,
                              boolean reviewRequired) {}

    public static final String WRITE_REVIEW_REQUIRED =
            "Resultado de escritura pendiente de revisión. Comprueba qué se aplicó en la base y vuelve a revisar la tarea.";
    public static final String MIGRATION_REVIEW_REQUIRED =
            "La migración se pausó antes de escribir. Cambió la cuenta, los permisos, el destino o la estructura. Vuelve a revisar la tarea.";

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

    public static final class SynchronizationReview {
        private final Task task;
        private final String originHash;
        private final MigrationApproval approval;

        private SynchronizationReview(Task task, String originHash, MigrationApproval approval) {
            this.task = task;
            this.originHash = originHash;
            this.approval = approval;
        }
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
    private final Set<String> reviewRequired = new HashSet<>();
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
    private volatile boolean closed;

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
            int count = taskCount(p);
            for (int i = 0; i < count; i++) {
                remember(readStoredTask(p, i + "."));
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

    private static int taskCount(Properties properties) throws IOException {
        try {
            int count = Integer.parseInt(properties.getProperty("count", "0"));
            if (count >= 0 && count <= 200) return count;
        } catch (NumberFormatException ignored) {
            // Invalid storage must be fixed before overwriting it.
        }
        throw new IOException("El número de tareas guardadas no es válido.");
    }

    private static StoredTask readStoredTask(Properties p, String key) {
        Task task = readTask(p, key);
        var state = new State(false, p.getProperty(key + "status", ""), p.getProperty(key + "lastOutput", ""),
                p.containsKey(key + "lastRun") ? Instant.parse(p.getProperty(key + "lastRun")) : null);
        return new StoredTask(task, state, p.getProperty(key + "connectionHash", ""),
                usesDestination(task.kind()) ? readMigration(p, key) : null,
                Boolean.parseBoolean(p.getProperty(key + "reviewRequired", "false")));
    }

    private void remember(StoredTask stored) {
        String id = stored.task().id();
        tasks.put(id, stored.task());
        states.put(id, stored.state());
        signatures.put(id, stored.connectionHash());
        if (stored.migration() == null) migrations.remove(id);
        else migrations.put(id, stored.migration());
        if (stored.reviewRequired()) reviewRequired.add(id);
        else reviewRequired.remove(id);
    }

    /** Merge only this task under the store lease, preserving other processes' results. */
    private void persist(String id, StoredTask replacement) throws IOException {
        if (file != null) {
            Properties previous = AtomicProperties.read(file);
            Properties updated = new Properties();
            int count = taskCount(previous);
            var properties = previous.stringPropertyNames();
            int index = 0;
            boolean found = false;
            for (int i = 0; i < count; i++) {
                String key = i + ".";
                if (id.equals(previous.getProperty(key + "id"))) {
                    found = true;
                    if (replacement != null) writeStoredTask(updated, index++ + ".", replacement);
                } else {
                    String moved = index++ + ".";
                    for (String property : properties) {
                        if (property.startsWith(key))
                            updated.setProperty(moved + property.substring(key.length()), previous.getProperty(property));
                    }
                }
            }
            if (!found && replacement != null) writeStoredTask(updated, index++ + ".", replacement);
            if (index > 200) throw new IOException("Máximo de 200 tareas.");
            updated.setProperty("count", Integer.toString(index));
            AtomicProperties.write(file, updated);
        }
        if (replacement != null) remember(replacement);
        else {
            tasks.remove(id);
            states.remove(id);
            signatures.remove(id);
            migrations.remove(id);
            reviewRequired.remove(id);
        }
    }

    private static void writeStoredTask(Properties p, String k, StoredTask stored) {
        Task t = stored.task();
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
        p.setProperty(k + "connectionHash", stored.connectionHash());
        if (stored.reviewRequired()) p.setProperty(k + "reviewRequired", "true");
        MigrationApproval migration = stored.migration();
        if (migration != null) {
            p.setProperty(k + "destination", migration.destination());
            p.setProperty(k + "destinationHash", migration.destinationHash());
            p.setProperty(k + "migrationScope", migration.scope());
        }
        State state = stored.state();
        p.setProperty(k + "status", state.status());
        p.setProperty(k + "lastOutput", state.output());
        if (state.lastRun() != null)
            p.setProperty(k + "lastRun", state.lastRun().toString());
    }

    public synchronized List<Task> list() {
        return List.copyOf(tasks.values());
    }

    public synchronized State state(String id) {
        return states.getOrDefault(id, new State(false, "", "", null));
    }

    public synchronized boolean requiresReview(String id) {
        return reviewRequired.contains(id);
    }

    public synchronized String reviewNotice(String id) {
        String status = state(id).status();
        return status.startsWith(MIGRATION_REVIEW_REQUIRED) ? status : WRITE_REVIEW_REQUIRED;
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
        put(task, null, null);
    }

    public synchronized void putComparison(Task task) throws IOException {
        if (task.kind() != Kind.COMPARISON) throw new IllegalArgumentException("La tarea no es una comparación.");
        var recipe = comparisonRecipe(task);
        var source = requireProfile(recipe.source().profile());
        var target = requireProfile(recipe.target().profile());
        put(task, signature(source), new MigrationApproval(target.id(), signature(target), task.hash()));
    }

    public SynchronizationReview reviewSynchronization(Task task, char[] sourcePassword, char[] targetPassword)
            throws Exception {
        if (task.kind() != Kind.SYNCHRONIZATION) throw new IllegalArgumentException("La tarea no es una sincronización.");
        var recipe = comparisonRecipe(task);
        var source = requireProfile(recipe.source().profile());
        var target = requireProfile(recipe.target().profile());
        try (var reader = open(DataComparison.readOnly(source), sourcePassword.clone());
             var writer = open(target, targetPassword.clone());
             var reverseWriter = bothWays(recipe) ? open(source, sourcePassword.clone()) : null) {
            var scope = synchronizationScope(recipe, reader, writer, reverseWriter);
            return new SynchronizationReview(task, signature(source),
                    new MigrationApproval(target.id(), signature(target), scope));
        }
    }

    public synchronized void putSynchronization(Task task, SynchronizationReview review) throws IOException {
        if (task.kind() != Kind.SYNCHRONIZATION || review == null || !review.task.equals(task))
            throw new IllegalArgumentException("Revisa la sincronización antes de guardarla.");
        put(task, review.originHash, review.approval);
    }

    public MigrationReview reviewMigration(Task task, char[] sourcePassword, char[] destinationPassword) throws Exception {
        if (task.kind() != Kind.MIGRATION) throw new IllegalArgumentException("La tarea no es una migración.");
        var recipe = ScheduledMigration.recipe(task);
        ConnectionProfile origin = requireProfile(recipe.origin());
        ConnectionProfile destination = requireProfile(recipe.destination());
        try (JdbcSession reader = open(ScheduledMigration.access(origin, true), sourcePassword.clone());
             JdbcSession writer = open(ScheduledMigration.access(destination,
                     recipe.mode() == RelatedMigrationRecipe.Mode.COMPARE), destinationPassword.clone());
             var sourcePin = ManagedConnection.pin(reader.connection());
             var targetPin = ManagedConnection.pin(writer.connection())) {
            ScheduledMigration.startSourceSnapshot(recipe, reader);
            var inspection = ScheduledMigration.inspect(recipe, reader, writer);
            return new MigrationReview(task, signature(origin),
                    new MigrationApproval(destination.id(), signature(destination), inspection.scope()),
                    inspection.plan().tables().stream().map(RelatedTablePlan.Table::label).toList(), recipe.mode());
        }
    }

    public synchronized void putMigration(Task task, MigrationReview review) throws IOException {
        if (task.kind() != Kind.MIGRATION || review == null || !review.task.equals(task))
            throw new IllegalArgumentException("Revisa la migración antes de guardarla.");
        put(task, review.originHash, review.approval);
    }

    private static boolean usesDestination(Kind kind) {
        return kind == Kind.MIGRATION || kind == Kind.COMPARISON || kind == Kind.SYNCHRONIZATION;
    }

    private static DataComparison.Recipe comparisonRecipe(Task task) throws IOException {
        var recipe = DataComparison.load(Path.of(task.script()), task.hash());
        if (!task.profile().equals(recipe.source().profile()) || !task.database().equals(recipe.source().database()))
            throw new IOException("El origen de la receta no coincide con la tarea.");
        return recipe;
    }

    private void put(Task task, String originHash, MigrationApproval approval) throws IOException {
        if (closed)
            throw new IllegalStateException("Scheduler closed");
        if (usesDestination(task.kind()) && approval == null)
            throw new IllegalArgumentException("Revisa la receta antes de guardarla.");
        if (queued.contains(task.id()) || running.containsKey(task.id()))
            throw new IllegalStateException("La tarea está en ejecución.");
        if (task.name().isBlank() || task.database().isBlank() || task.minutes() < 0 || task.minutes() > 525600
                || task.retention() < 0 || task.retention() > 1000)
            throw new IllegalArgumentException("Revisa nombre, base, frecuencia y retención de la tarea.");
        if (tasks.size() >= 200 && !tasks.containsKey(task.id()))
            throw new IllegalArgumentException("Máximo de 200 tareas.");
        try (StoreLease lease = requireStoreLease()) {
            requireCurrent(task.id());
            ConnectionProfile profile = requireProfile(task.profile());
            if (approval != null) {
                ConnectionProfile destination = requireProfile(approval.destination());
                Task existing = tasks.get(task.id());
                if (existing != null && (existing.kind() != task.kind() || !existing.profile().equals(task.profile())
                        || !destination.id().equals(migrationDestination(task.id()))))
                    throw new IOException("Crea una nueva tarea para cambiar las conexiones de origen o destino.");
                if (!signature(profile).equals(originHash)
                        || !signature(destination).equals(approval.destinationHash()))
                    throw new IOException("Una conexión cambió. Vuelve a revisar la migración.");
                if (task.kind() == Kind.MIGRATION) ScheduledMigration.recipe(task);
                else comparisonRecipe(task);
            }
            State previous = states.get(task.id());
            var configured = new State(false, "Configuración y credencial verificadas; pendiente de ejecución.",
                    previous == null ? "" : previous.output(), previous == null ? null : previous.lastRun());
            persist(task.id(), new StoredTask(task, configured, signature(profile),
                    approval, false));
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
                requireCurrent(id);
                if (enabled && requiresReview(id)) throw new IOException(reviewNotice(id));
                var updated = new Task(t.id(), t.name(), t.profile(), t.database(), t.kind(), t.script(), t.hash(),
                        t.output(), t.minutes(), t.next().isBefore(Instant.now()) ? Instant.now() : t.next(),
                        enabled, t.retention());
                persist(id, new StoredTask(updated, state(id), signatures.get(id), migrations.get(id),
                        requiresReview(id)));
            }
        }
    }

    public synchronized void delete(String id) throws IOException {
        if (queued.contains(id) || running.containsKey(id))
            throw new IllegalStateException("Cancela o espera a que termine la tarea.");
        try (StoreLease lease = requireStoreLease()) {
            requireCurrent(id);
            persist(id, null);
            clearSecret(id);
            clearSecret(ScheduledTaskSecrets.destinationKey(id));
        }
    }

    public synchronized boolean runNow(String id) {
        return submit(id).accepted();
    }

    public synchronized CompletableFuture<RunResult> runWithResult(String id) {
        return submit(id).completion();
    }

    private Submission submit(String id) {
        Task task = tasks.get(id);
        if (task == null) return rejected(RunOutcome.NOT_FOUND);
        if (closed || queued.contains(id)) return rejected(RunOutcome.BUSY);
        if (requiresReview(id)) return rejected(RunOutcome.REVIEW_REQUIRED);
        queued.add(id);
        states.put(id, new State(true, "En espera…", state(id).output(), state(id).lastRun()));
        return new Submission(true, CompletableFuture.supplyAsync(() -> execute(task), executor));
    }

    private static Submission rejected(RunOutcome outcome) {
        return new Submission(false, CompletableFuture.completedFuture(new RunResult(outcome, "")));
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
            reviewRequired.clear();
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

    private void requireCurrent(String id) throws IOException {
        if (!stillScheduled(id, tasks.get(id)))
            throw new IOException("La planificación cambió. Actualiza la lista de tareas.");
    }

    private boolean stillScheduled(String id, Task task) throws IOException {
        if (file == null) return true;
        var properties = AtomicProperties.read(file);
        int count = taskCount(properties);
        for (int i = 0; i < count; i++) {
            String key = i + ".";
            if (!id.equals(properties.getProperty(key + "id"))) continue;
            return task != null && task.equals(readTask(properties, key))
                    && Objects.equals(signatures.get(id), properties.getProperty(key + "connectionHash", ""))
                    && requiresReview(id) == Boolean.parseBoolean(properties.getProperty(key + "reviewRequired", "false"))
                    && (!usesDestination(task.kind())
                        || Objects.equals(migrations.get(id), readMigration(properties, key)));
        }
        return task == null;
    }

    private RunResult execute(Task task) {
        StoreLease lease;
        try {
            lease = tryStoreLease();
        } catch (IOException error) {
            synchronized (this) {
                queued.remove(task.id());
                states.put(task.id(), new State(false, error.getMessage(), "", Instant.now()));
            }
            return new RunResult(RunOutcome.FAILED, "");
        }
        if (lease == null) {
            synchronized (this) {
                queued.remove(task.id());
                states.put(task.id(),
                        new State(false, "Otra instancia de AdisDB está ejecutando las tareas.", "", Instant.now()));
            }
            return new RunResult(RunOutcome.BUSY, "");
        }
        try {
            SqlTransferControl control = new SqlTransferControl();
            synchronized (this) {
                if (closed) {
                    return new RunResult(RunOutcome.BUSY, "");
                }
                try {
                    if (!stillScheduled(task.id(), task)) {
                        states.put(task.id(), new State(false, "La planificación cambió. Actualiza la lista de tareas.",
                                "", state(task.id()).lastRun()));
                        return new RunResult(RunOutcome.STALE, "");
                    }
                } catch (IOException | IllegalArgumentException error) {
                    states.put(task.id(), new State(false, "No se pudo comprobar la planificación.", "", state(task.id()).lastRun()));
                    return new RunResult(RunOutcome.FAILED, "");
                }
                running.put(task.id(), control);
                states.put(task.id(), new State(true, "Ejecutando…", "", Instant.now()));
            }
            String status = "", output = "";
            String auditConnection = task.profile();
            boolean success = false;
            boolean incomplete = false;
            boolean partialComparison = false;
            boolean migrationReviewChanged = false;
            boolean recorded = true;
            boolean reportSaved = true;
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
                    switch (task.kind()) {
                        case BACKUP -> {
                            Path path = folder.resolve(prefix + ".sql");
                            long rows = SqlBackupService.writeDatabase(session, task.database(), backupOptions(),
                                    path, control).rows();
                            BackupCatalog.record(path, task.id(), task.name(), isolated.type(), task.database(), rows);
                            List<Path> removed = BackupCatalog.prune(folder, artifactPrefix, task.retention(), path);
                            output = path.toString();
                            status = "Respaldo completo y verificado: " + rows
                                    + " filas · incluye DROP IF EXISTS para restauración"
                                    + (removed.isEmpty() ? "" : " · " + removed.size() + " anterior(es) retirado(s)");
                        }
                        case SQL -> {
                            var analyzed = SqlImportService.analyze(Path.of(task.script()), original.type(), control);
                            if (!analyzed.sha256().equals(task.hash()))
                                throw new IOException("El archivo SQL cambió. Revisa de nuevo la tarea.");
                            Path manifest = BackupCatalog.manifest(analyzed.file());
                            boolean backup = Files.exists(manifest, LinkOption.NOFOLLOW_LINKS);
                            if (backup) {
                                var metadata = AtomicProperties.read(manifest);
                                if (!BackupCatalog.matches(analyzed.file(), analyzed.bytes(), analyzed.sha256(), metadata))
                                    throw new IOException("El respaldo cambió o está incompleto. Revisa su manifiesto.");
                                String engine = metadata.getProperty("engine", "");
                                boolean mysqlFamily = SqlBackupService.supported(original.type())
                                        && (engine.equals("MYSQL") || engine.equals("MARIADB"));
                                if (!engine.equals(original.type().name()) && !mysqlFamily)
                                    throw new IOException("El respaldo corresponde a otro motor. Revisa el respaldo y la conexión de destino.");
                            }
                            try (var pin = ManagedConnection.pin(session.connection())) {
                                var result = SqlImportService.restoreScheduled(session, analyzed, task.database(), control, backup, () -> {
                                    control.check();
                                    beginWrite(task, null);
                                    auditScript(task, original.name(), "APPROVED");
                                });
                                status = "Script completado: " + result.executed() + " sentencias";
                                auditScript(task, auditConnection, "EXECUTED");
                                if (backup) {
                                    Path receipt = folder.resolve(prefix + "-restauracion.json");
                                    try {
                                        SqlFiles.write(receipt, Json.stringify(Map.of(
                                                "outcome", "RESTORED", "taskId", task.id(), "engine", original.type().name(),
                                                "database", task.database(), "backupSha256", analyzed.sha256(),
                                                "executedStatements", result.executed(), "skippedStatements", result.skipped(),
                                                "completedAt", Instant.now().toString())) + "\n");
                                        output = receipt.toString();
                                    } catch (IOException error) {
                                        reportSaved = false;
                                        status += ". La restauración terminó y el informe quedó sin guardar.";
                                    }
                                }
                            }
                        }
                        case REPORT -> {
                            try (var pin = ManagedConnection.pin(session.connection())) {
                                JdbcDatabaseContext.selectTaskTarget(session, task.database());
                                long rows = report(session.connection(), original.type(), Path.of(task.script()),
                                        task.hash(), folder, prefix, control);
                                output = folder.toString();
                                status = "Reporte completo: " + rows + " filas";
                            }
                        }
                        case COMPARISON -> {
                            var recipe = comparisonRecipe(task);
                            var destination = reviewedDestination(task, recipe.target().profile());
                            var destinationSecret = password(ScheduledTaskSecrets.destinationKey(task.id()), destination.id());
                            try (var target = open(DataComparison.readOnly(destination), destinationSecret)) {
                                var result = DataComparison.compare(recipe, session, target, control);
                                control.check();
                                Path path = folder.resolve(prefix + "-comparacion.json");
                                SqlFiles.write(path, result.report(recipe.includeValues()));
                                output = path.toString();
                                result.writeHtml(recipe, DataComparison.htmlCompanion(path));
                                partialComparison = result.partial();
                                status = result.summary();
                            }
                        }
                        case MIGRATION -> {
                            var result = executeMigration(task, session, control);
                            auditMigration(task, result.incomplete() ? "INCOMPLETE" : "EXECUTED");
                            Path path = folder.resolve(prefix + "-migracion.json");
                            status = result.status();
                            incomplete = result.incomplete();
                            output = state(task.id()).output();
                            try {
                                SqlFiles.write(path, Json.stringify(result.report()) + "\n");
                                output = path.toString();
                            } catch (IOException error) {
                                reportSaved = false;
                                status += " No se pudo guardar el informe de ejecución.";
                            }
                        }
                        case SYNCHRONIZATION -> {
                            var result = executeSynchronization(task, session, control);
                            incomplete = result.incomplete();
                            status = result.status();
                            Path path = folder.resolve(prefix + "-sincronizacion.json");
                            try {
                                SqlFiles.write(path, Json.stringify(result.report()) + "\n");
                                output = path.toString();
                            } catch (IOException error) {
                                reportSaved = false;
                                status += " No se pudo guardar el informe de ejecución.";
                            }
                        }
                    }
                }
                success = !incomplete;
            } catch (Exception error) {
                if (task.kind() == Kind.SQL) {
                    auditScript(task, auditConnection, requiresReview(task.id()) ? "REVIEW_REQUIRED" : "BLOCKED");
                }
                Throwable cause = error;
                while (cause.getCause() != null)
                    cause = cause.getCause();
                if (task.kind() == Kind.MIGRATION) {
                    migrationReviewChanged = cause instanceof ScheduledMigration.ReviewChanged;
                    auditMigration(task, requiresReview(task.id()) ? "REVIEW_REQUIRED"
                            : migrationReviewChanged ? "REVIEW_INVALIDATED" : "BLOCKED");
                }
                if (requiresReview(task.id())) {
                    status = WRITE_REVIEW_REQUIRED;
                    output = state(task.id()).output();
                    if (error instanceof SqlImportService.ImportFailure failure)
                        status += " Sentencias completadas antes del error: " + failure.completed()
                                + " · línea " + failure.line() + ".";
                } else if (closed && !migrationReviewChanged)
                    status = "Interrumpida al cerrar AdisDB. Queda pendiente para que el ejecutor externo la reintente.";
                else if (task.kind() == Kind.SYNCHRONIZATION && cause instanceof SQLException sql)
                    status = "La sincronización se detuvo. SQLSTATE " + Objects.toString(sql.getSQLState(), "—")
                            + ", código " + sql.getErrorCode() + ". Revisa el destino y vuelve a comparar.";
                else if (task.kind() == Kind.MIGRATION && control.cancelled())
                    status = "Cancelada por el usuario. " + Objects.toString(error.getMessage(), "");
                else
                    status = cause instanceof CancellationException
                            ? "Cancelada por el usuario. Los cambios DDL ya aplicados pueden permanecer."
                            : Objects.toString(cause.getMessage(), cause.toString());
            } finally {
                synchronized (this) {
                    running.remove(task.id());
                    boolean writing = requiresReview(task.id());
                    if (writing && !success && status.isEmpty()) status = WRITE_REVIEW_REQUIRED;
                    Instant finished = Instant.now();
                    var finalState = new State(false, status, output, finished);
                    try {
                        persist(task.id(), new StoredTask(afterRun(task, success, closed && !writing && !migrationReviewChanged, finished),
                                finalState, signatures.get(task.id()), migrations.get(task.id()),
                                migrationReviewChanged || writing && !success));
                    } catch (IOException error) {
                        recorded = false;
                        if (writing) status = WRITE_REVIEW_REQUIRED;
                        states.put(task.id(), new State(false, status, output, finished));
                        notify.accept("No se pudo guardar el estado de tareas: " + error.getMessage());
                    }
                }
                notify.accept(task.name() + ": " + status);
            }
            if (!recorded) return new RunResult(RunOutcome.UNKNOWN, output);
            if (requiresReview(task.id())) return new RunResult(RunOutcome.REVIEW_REQUIRED, output);
            if (incomplete || partialComparison) return new RunResult(RunOutcome.INCOMPLETE, output);
            if (!reportSaved) return new RunResult(RunOutcome.UNKNOWN, output);
            return new RunResult(success ? RunOutcome.SUCCEEDED : RunOutcome.FAILED, output);
        } finally {
            lease.close();
            synchronized (this) {
                queued.remove(task.id());
            }
        }
    }

    private synchronized void beginWrite(Task task, Path checkpoint) throws IOException {
        String id = task.id();
        if (!signature(requireProfile(task.profile())).equals(signatures.get(id))) {
            throw new IOException("La conexión de origen cambió antes de escribir. Vuelve a revisar la tarea.");
        }
        if (usesDestination(task.kind())) {
            MigrationApproval approval = migrations.get(id);
            if (approval == null || !signature(requireProfile(approval.destination())).equals(approval.destinationHash())) {
                throw new IOException("La conexión de destino cambió antes de escribir. Vuelve a revisar la tarea.");
            }
        }
        var paused = new Task(id, task.name(), task.profile(), task.database(), task.kind(), task.script(),
                task.hash(), task.output(), task.minutes(), task.next(), false, task.retention());
        State active = state(id);
        String output = checkpoint == null ? "" : checkpoint.toString();
        persist(id, new StoredTask(paused, new State(false, WRITE_REVIEW_REQUIRED, output, active.lastRun()),
                signatures.get(id), migrations.get(id), true));
        states.put(id, new State(true, active.status(), output, active.lastRun()));
    }

    private static void auditScript(Task task, String connection, String outcome) {
        AuditLog.configured().record("SCHEDULED_SQL_WRITE", connection, task.database(), outcome, task.hash());
    }

    private synchronized void auditMigration(Task task, String outcome) {
        var approval = migrations.get(task.id());
        String destination = approval == null ? "" : approval.destination();
        AuditLog.configured().record("SCHEDULED_MIGRATION", destination, task.database(), outcome, task.hash());
    }

    private ScheduledMigration.Result executeMigration(Task task, JdbcSession reader, SqlTransferControl control)
            throws Exception {
        var recipe = ScheduledMigration.recipe(task);
        MigrationApproval approval;
        synchronized (this) { approval = migrations.get(task.id()); }
        ConnectionProfile destination = reviewedDestination(task, recipe.destination());
        control.check();
        char[] secret = password(ScheduledTaskSecrets.destinationKey(task.id()), destination.id());
        try (JdbcSession writer = open(ScheduledMigration.access(destination,
                recipe.mode() == RelatedMigrationRecipe.Mode.COMPARE), secret);
             var sourcePin = ManagedConnection.pin(reader.connection());
             var targetPin = ManagedConnection.pin(writer.connection())) {
            Path checkpointFolder = (file == null ? AppSettings.file() : file).toAbsolutePath().resolveSibling("migration-checkpoints");
            return ScheduledMigration.run(recipe, reader, writer, approval.scope(), checkpointFolder, control,
                    checkpoint -> {
                        ScheduledMigration.recipe(task);
                        beginWrite(task, checkpoint);
                        auditMigration(task, "APPROVED");
                    });
        }
    }

    private record SynchronizationResult(long inserted, long updated, long reverseInserted, long scanned,
                                         int attempts, boolean incomplete, String status) {
        SynchronizationResult(long inserted, long updated, int attempts, boolean incomplete, String status) {
            this(inserted, updated, 0, 0, attempts, incomplete, status);
        }

        Map<String, Object> report() {
            return Map.of("inserted", inserted, "updated", updated, "reverseInserted", reverseInserted, "scanned", scanned,
                    "attempts", attempts, "incomplete", incomplete);
        }
    }

    private SynchronizationResult executeSynchronization(Task task, JdbcSession reader, SqlTransferControl control)
            throws Exception {
        var recipe = comparisonRecipe(task);
        var destination = reviewedDestination(task, recipe.target().profile());
        String approvedScope;
        synchronized (this) { approvedScope = migrations.get(task.id()).scope(); }
        if (recipe.synchronization() != DataComparison.SynchronizationMode.REVIEWED_BATCH)
            return executePagedSynchronization(task, recipe, reader, destination, approvedScope, control);
        try (var sourcePin = ManagedConnection.pin(reader.connection())) {
            for (int attempt = 1; ; attempt++) {
                control.check();
                boolean committed = false;
                char[] secret = password(ScheduledTaskSecrets.destinationKey(task.id()), destination.id());
                try (var writer = open(destination, secret);
                     var targetPin = ManagedConnection.pin(writer.connection());
                     var targetReader = writer.openAuxiliary(true)) {
                    checkSynchronizationScope(recipe, reader, writer, null, approvedScope);
                    synchronizationLockTimeout(writer);
                    var comparison = DataComparison.review(recipe, reader, targetReader, control);
                    if (comparison.result().partial())
                        return new SynchronizationResult(0, 0, attempt, true,
                                "Lectura incompleta. Revisa el límite de la receta antes de sincronizar.");
                    if (comparison.result().missing() + comparison.result().changed() == 0)
                        return new SynchronizationResult(0, 0, attempt, false, "Las filas de origen ya coinciden.");
                    var plan = comparison.synchronization();
                    if (plan == null || plan.total() != plan.changes().size())
                        return new SynchronizationResult(0, 0, attempt, true,
                                comparison.synchronizationBlock().isBlank()
                                        ? "El lote supera las 200 filas o cambió la tabla. Revisa la comparación."
                                        : comparison.synchronizationBlock());
                    var rows = java.util.stream.IntStream.range(0, plan.changes().size()).boxed().toList();
                    var write = MysqlRowSynchronization.apply(plan, rows, reader, writer, control, () -> {
                        checkSynchronizationScope(recipe, reader, writer, null, approvedScope);
                        comparisonRecipe(task);
                        beginWrite(task, null);
                    });
                    committed = true;
                    return new SynchronizationResult(write.inserted(), write.updated(), attempt, false,
                            "Sincronización verificada. Insertadas " + write.inserted()
                                    + ", actualizadas " + write.updated() + " · intentos " + attempt + ".");
                } catch (SQLException failure) {
                    if (committed || attempt >= 3 || !retryableSynchronizationLock(failure, destination.type())) throw failure;
                    control.check();
                    Thread.sleep(200L * attempt);
                }
            }
        }
    }

    private SynchronizationResult executePagedSynchronization(Task task, DataComparison.Recipe recipe,
            JdbcSession reader, ConnectionProfile destination, String scope, SqlTransferControl control) throws Exception {
        var source = requireProfile(task.profile());
        try (var sourcePin = ManagedConnection.pin(reader.connection())) {
            for (int attempt = 1; ; attempt++) {
                control.check();
                var committed = new java.util.concurrent.atomic.AtomicBoolean();
                try (var writer = open(destination, password(ScheduledTaskSecrets.destinationKey(task.id()), destination.id()));
                     var targetPin = ManagedConnection.pin(writer.connection());
                     var targetReader = writer.openAuxiliary(true);
                     var reverseWriter = bothWays(recipe) ? open(source, password(task)) : null;
                     var reversePin = reverseWriter == null ? null : ManagedConnection.pin(reverseWriter.connection())) {
                    checkSynchronizationScope(recipe, reader, writer, reverseWriter, scope);
                    synchronizationLockTimeout(writer);
                    if (reverseWriter != null) synchronizationLockTimeout(reverseWriter);
                    MysqlRowSynchronization.WriteApproval approval = () -> {
                        checkSynchronizationScope(recipe, reader, writer, reverseWriter, scope);
                        comparisonRecipe(task);
                        beginWrite(task, null);
                    };
                    var forward = MysqlPagedSynchronization.run(recipe, reader, targetReader, writer,
                            false, control, approval, () -> committed.set(true));
                    var reverse = reverseWriter == null ? new MysqlPagedSynchronization.Count(0, 0, 0)
                            : MysqlPagedSynchronization.run(recipe.reversed(), targetReader, reader, reverseWriter,
                                    true, control, approval, () -> committed.set(true));
                    checkSynchronizationScope(recipe, reader, writer, reverseWriter, scope);
                    return new SynchronizationResult(forward.inserted(), forward.updated(), reverse.inserted(),
                            forward.scanned() + reverse.scanned(), attempt, false,
                            "Sincronización por lotes verificada. Insertadas en destino " + forward.inserted()
                                    + ", actualizadas " + forward.updated() + ", añadidas al origen " + reverse.inserted() + ".");
                } catch (SQLException failure) {
                    if (committed.get() || attempt >= 3 || !retryableSynchronizationLock(failure, destination.type())) throw failure;
                    control.check();
                    Thread.sleep(200L * attempt);
                }
            }
        }
    }

    private static boolean bothWays(DataComparison.Recipe recipe) {
        return recipe.synchronization() == DataComparison.SynchronizationMode.PAGED_BOTH_WAYS;
    }

    private static void synchronizationLockTimeout(JdbcSession writer) throws SQLException {
        try (var statement = writer.connection().createStatement()) {
            statement.setQueryTimeout(5);
            statement.execute(switch (writer.profile().type()) {
                case POSTGRESQL -> "SET lock_timeout = '5s'";
                case SQLSERVER -> "SET LOCK_TIMEOUT 5000";
                default -> "SET SESSION innodb_lock_wait_timeout = 5";
            });
        }
    }

    private static String synchronizationScope(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target,
                                               JdbcSession reverseWriter) throws SQLException {
        return recipe.synchronization() == DataComparison.SynchronizationMode.REVIEWED_BATCH
                ? MysqlRowSynchronization.scope(recipe, source, target)
                : MysqlPagedSynchronization.scope(recipe, source, target, reverseWriter);
    }

    private static void checkSynchronizationScope(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target,
                                                  JdbcSession reverseWriter, String expected) throws SQLException, IOException {
        if (!expected.equals(synchronizationScope(recipe, source, target, reverseWriter)))
            throw new IOException("Cambió la cuenta o la definición de una tabla. Vuelve a revisar la tarea.");
    }

    private static boolean retryableSynchronizationLock(SQLException failure, DatabaseType engine) {
        String state = failure.getSQLState();
        if (engine == DatabaseType.POSTGRESQL)
            return "55P03".equals(state) || "40P01".equals(state) || "40001".equals(state);
        if (engine == DatabaseType.SQLSERVER)
            return failure.getErrorCode() == 1222 || failure.getErrorCode() == 1205;
        return ("40001".equals(state) || "HY000".equals(state))
                && (failure.getErrorCode() == 1213 || failure.getErrorCode() == 1205);
    }

    private ConnectionProfile reviewedDestination(Task task, String expected) {
        MigrationApproval approval;
        synchronized (this) { approval = migrations.get(task.id()); }
        if (approval == null || approval.scope().isBlank() || !expected.equals(approval.destination()))
            throw new IllegalStateException("La tarea requiere una revisión guardada.");
        ConnectionProfile destination = requireProfile(expected);
        if (!signature(destination).equals(approval.destinationHash()))
            throw new IllegalStateException("La conexión de destino cambió. Revisa de nuevo la tarea.");
        return destination;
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

    static String signature(ConnectionProfile p) {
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

    private static long report(Connection connection, DatabaseType type, Path file, String expected, Path output, String prefix,
            SqlTransferControl control) throws Exception {
        SqlFiles.Loaded loaded = SqlFiles.read(file);
        if (!loaded.diskHash().equals(expected))
            throw new IOException("El archivo SQL cambió. Revisa de nuevo la tarea.");
        long rows = 0;
        int index = 0;
        try (SqlScriptReader reader = new SqlScriptReader(new StringReader(loaded.text()), type)) {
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
