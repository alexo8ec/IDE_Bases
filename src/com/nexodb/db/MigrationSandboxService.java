package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.concurrent.CancellationException;

/**
 * Executes a generated migration artifact only against an explicitly isolated target.
 *
 * <p>This service never opens a production connection by itself. The caller must provide a
 * factory that returns a target marked as isolated. The optional down script is a compensating
 * cleanup, not a claim that every database engine supports transactional DDL.</p>
 */
public final class MigrationSandboxService {
    public enum RollbackClass { TRANSACTIONAL, COMPENSATING, STRUCTURAL_ONLY, REQUIRES_DATA_BACKUP, MANUAL, IRREVERSIBLE }

    @FunctionalInterface
    public interface SandboxFactory { SandboxTarget open() throws Exception; }

    /** Provider-generated proof that the target is separate from a user connection. */
    public record IsolationEvidence(String provider, String runId, String targetId,
                                    boolean networkIsolated, boolean credentialsIsolated) {
        public IsolationEvidence {
            provider = provider == null ? "" : provider.trim();
            runId = runId == null ? "" : runId.trim();
            targetId = targetId == null ? "" : targetId.trim();
        }

        public boolean validFor(String identity) {
            return !provider.isBlank() && !runId.isBlank() && !targetId.isBlank()
                    && targetId.equals(identity) && networkIsolated && credentialsIsolated;
        }
    }

    public record SandboxTarget(DatabaseType type, String environment, String identity,
                                boolean isolated, Connection connection, IsolationEvidence isolationEvidence,
                                AutoCloseable resources) implements AutoCloseable {
        public SandboxTarget(DatabaseType type, String environment, String identity,
                             boolean isolated, Connection connection, IsolationEvidence isolationEvidence) {
            this(type, environment, identity, isolated, connection, isolationEvidence, () -> {});
        }

        public SandboxTarget {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(connection, "connection");
            Objects.requireNonNull(isolationEvidence, "isolationEvidence");
            Objects.requireNonNull(resources, "resources");
            environment = environment == null ? "" : environment.trim();
            identity = identity == null ? "" : identity.trim();
        }

        @Override public void close() throws Exception {
            Exception failure = null;
            try { connection.close(); } catch (Exception error) { failure = error; }
            try { resources.close(); } catch (Exception error) {
                if (failure == null) failure = error;
                else if (failure != error) failure.addSuppressed(error);
            }
            if (failure != null) throw failure;
        }
    }

    public record Progress(String stage, int completed, int total) {
        public Progress { stage = stage == null ? "" : stage; }
    }

    /** One verify.sql statement, kept deliberately free of SQL text and values. */
    public record AssertionResult(int sequence, int resultRows, boolean passed) {}

    public record Evidence(boolean success, boolean cancelled, DatabaseType type, String environment,
                           String identity, String product, String productVersion, String driver,
                           String jdbcUrl, String artifact, int appliedStatements,
                           int verifyStatements, int cleanupStatements, boolean verifyPassed,
                           boolean cleanupAttempted, boolean cleanupSucceeded, boolean recovered,
                           RollbackClass rollbackClass, String initialFingerprint,
                           String finalFingerprint, List<String> warnings, List<String> errors,
                           List<AssertionResult> assertions, String isolationProvider,
                           String isolationRunId, Instant started, Instant finished, long elapsedMs) {
        public Evidence {
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
            errors = List.copyOf(errors == null ? List.of() : errors);
            assertions = List.copyOf(assertions == null ? List.of() : assertions);
        }
    }

    private static final class ScriptRun {
        int statements;
        final List<Integer> statementRows = new ArrayList<>();
    }
    private record StructureObject(String catalog, String schema, String name, String type) {}
    private record ArtifactFiles(Path root, Path up, Path verify, Path down, boolean hasDown) {}

    private MigrationSandboxService() {}

    public static Evidence run(DatabaseType expectedType, SandboxFactory factory, Path artifactFolder,
                               BooleanSupplier cancelled) throws Exception {
        return run(expectedType, factory, artifactFolder, cancelled, progress -> {});
    }

    public static Evidence run(DatabaseType expectedType, SandboxFactory factory, Path artifactFolder,
                               BooleanSupplier cancelled, Consumer<Progress> progress) throws Exception {
        Objects.requireNonNull(artifactFolder, "artifactFolder");
        Path root = resolveArtifact(artifactFolder);
        return runPrepared(expectedType, factory, root, root, cancelled, progress);
    }

    static Evidence runPrepared(DatabaseType type, SandboxFactory factory, Path root, Path scripts,
                                BooleanSupplier cancelled, Consumer<Progress> progress) throws Exception {
        Objects.requireNonNull(factory, "factory");
        BooleanSupplier stop = cancelled == null ? () -> false : cancelled;
        Consumer<Progress> report = progress == null ? ignored -> {} : progress;
        Path up = required(scripts, "up.sql");
        Path verify = required(scripts, "verify.sql");
        Path down = scripts.resolve("down.sql");
        boolean hasDown = Files.isRegularFile(down);
        Instant started = Instant.now();
        SandboxTarget target = factory.open();
        if (target == null) throw new IllegalStateException("El sandbox no devolvió un destino.");
        try (target) {
            return runOnTarget(type, target, new ArtifactFiles(root, up, verify, down, hasDown), started, stop, report);
        }
    }

    private static Evidence runOnTarget(DatabaseType expectedType, SandboxTarget target, ArtifactFiles artifact,
                                        Instant started, BooleanSupplier stop, Consumer<Progress> report) throws Exception {
        if (!target.isolated()) {
            throw new IllegalArgumentException("El destino no está marcado como aislado; se rechazó la ejecución para proteger la base real.");
        }
        if (!target.isolationEvidence().validFor(target.identity())) {
            throw new IllegalArgumentException("El proveedor no presentó evidencia verificable de aislamiento para el destino.");
        }
        if (isProductionEnvironment(target.environment())) {
            throw new IllegalArgumentException("El sandbox no puede apuntar a un entorno de producción.");
        }
        if (expectedType != null && target.type() != expectedType) {
            throw new IllegalArgumentException("El sandbox es " + target.type() + " y el artefacto requiere " + expectedType + ".");
        }
        Connection connection = target.connection();
        if (connection.isClosed()) {
            throw new SQLException("El destino del sandbox está cerrado.");
        }
        DatabaseMetaData metadata = connection.getMetaData();
        String product = safe(metadata::getDatabaseProductName);
        String productVersion = safe(metadata::getDatabaseProductVersion);
        String driver = safe(metadata::getDriverName) + " " + safe(metadata::getDriverVersion);
        String jdbcUrl = redactJdbcUrl(safe(metadata::getURL));
        DatabaseType type = target.type();
        boolean hasDown = artifact.hasDown();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (!hasDown) warnings.add("El artefacto no tiene down.sql; la limpieza será manual.");
        String schema = type == DatabaseType.ORACLE ? JdbcDatabaseContext.oracleSchema(connection) : null;
        String initialFingerprint = fingerprint(connection, schema, warnings, "No se pudo calcular la huella inicial");
        String finalFingerprint = null;
        ScriptRun application = new ScriptRun(), checks = new ScriptRun(), cleanup = new ScriptRun();
        boolean verifyPassed = false, cleanupAttempted = false, cleanupSucceeded = false;
        boolean cancelledResult = false;
        List<AssertionResult> assertions = new ArrayList<>();
        boolean originalAutoCommit = connection.getAutoCommit();
        if (!originalAutoCommit) {
            throw new SQLException("El sandbox debe recibir una conexión sin una transacción abierta.");
        }
        try {
            connection.setAutoCommit(false);
            report.accept(new Progress("Aplicando up.sql", 0, 3));
            if (stop.getAsBoolean()) throw new CancellationException("Sandbox cancelado antes de aplicar up.sql.");
            execute(connection, type, artifact.up(), stop, application);
            commit(connection, originalAutoCommit);

            report.accept(new Progress("Ejecutando verify.sql", 1, 3));
            execute(connection, type, artifact.verify(), stop, checks);
            for (int index = 0; index < checks.statementRows.size(); index++) {
                int rows = checks.statementRows.get(index);
                assertions.add(new AssertionResult(index + 1, rows, rows > 0));
            }
            if (assertions.isEmpty() || assertions.stream().anyMatch(assertion -> !assertion.passed()))
                throw new SQLException("verify.sql contiene una o más aserciones sin evidencia; cada comprobación debe devolver al menos una fila.");
            verifyPassed = true;
            commit(connection, originalAutoCommit);

            report.accept(new Progress(hasDown ? "Ejecutando down.sql" : "Capturando estado final", 2, 3));
            if (hasDown) {
                cleanupAttempted = true;
                execute(connection, type, artifact.down(), () -> false, cleanup);
                commit(connection, originalAutoCommit);
                cleanupSucceeded = true;
            }
        } catch (CancellationException cancelledException) {
            cancelledResult = true;
            errors.add(cancelledException.getMessage() == null ? "Sandbox cancelado." : cancelledException.getMessage());
            rollbackQuietly(connection, errors);
        } catch (Exception error) {
            errors.add(message(error));
            rollbackQuietly(connection, errors);
        } finally {
            // MySQL/MariaDB and other engines may commit DDL even when a later
            // statement fails or the user cancels before up.sql finishes.
            if (application.statements > 0 && hasDown && !cleanupAttempted) {
                cleanupAttempted = true;
                try {
                    execute(connection, type, artifact.down(), () -> false, cleanup);
                    commit(connection, originalAutoCommit);
                    cleanupSucceeded = true;
                } catch (Exception cleanupError) {
                    errors.add("La limpieza compensatoria falló: " + message(cleanupError));
                    rollbackQuietly(connection, errors);
                }
            }
            finalFingerprint = fingerprint(connection, schema, warnings, "No se pudo calcular la huella final");
            restoreAutoCommit(connection, originalAutoCommit, errors);
            report.accept(new Progress("Sandbox finalizado", 3, 3));
        }
        boolean recovered = hasDown && cleanupSucceeded && initialFingerprint != null
                && initialFingerprint.equals(finalFingerprint);
        if (hasDown && cleanupSucceeded && !recovered)
            errors.add("down.sql terminó, pero no se pudo confirmar que la estructura volviera a su estado inicial.");
        RollbackClass rollbackClass = hasDown ? RollbackClass.COMPENSATING : RollbackClass.MANUAL;
        boolean success = !cancelledResult && errors.isEmpty() && verifyPassed && (!hasDown || recovered);
        Instant finished = Instant.now();
        return new Evidence(success, cancelledResult, type, target.environment(), target.identity(),
                product, productVersion, driver, jdbcUrl, artifact.root().toString(), application.statements, checks.statements,
                cleanup.statements, verifyPassed, cleanupAttempted, cleanupSucceeded, recovered,
                rollbackClass, initialFingerprint, finalFingerprint, warnings, errors,
                assertions, target.isolationEvidence().provider(), target.isolationEvidence().runId(),
                started, finished, Math.max(0, Duration.between(started, finished).toMillis()));
    }

    static Path resolveArtifact(Path supplied) throws Exception {
        Path root = supplied.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new java.io.IOException("La carpeta del artefacto no existe: " + root);
        if (Files.isRegularFile(root.resolve("up.sql"))) return root;
        try (var children = Files.list(root)) {
            List<Path> candidates = children.filter(Files::isDirectory)
                    .filter(child -> Files.isRegularFile(child.resolve("up.sql")) && Files.isRegularFile(child.resolve("verify.sql")))
                    .sorted(Comparator.comparing(Path::toString)).toList();
            if (candidates.size() == 1) return candidates.get(0);
        }
        throw new java.io.IOException("El artefacto debe contener up.sql y verify.sql, o una única carpeta de migración con esos archivos.");
    }

    private static Path required(Path root, String name) throws Exception {
        Path file = root.resolve(name);
        if (!Files.isRegularFile(file)) throw new java.io.IOException("Falta " + name + " en " + root);
        if (Files.size(file) > 32L * 1024 * 1024) throw new java.io.IOException(name + " supera 32 MB.");
        return file;
    }

    static void verifyAssertions(Connection connection, DatabaseType type, Path file,
                                 BooleanSupplier cancelled) throws Exception {
        var run = new ScriptRun();
        execute(connection, type, file, cancelled, run);
        if (run.statementRows.isEmpty() || run.statementRows.stream().anyMatch(rows -> rows == 0))
            throw new SQLException("verify.sql debe devolver evidencia para cada comprobación.", "22000");
    }

    private static void execute(Connection connection, DatabaseType type, Path script,
                                BooleanSupplier cancelled, ScriptRun run) throws Exception {
        try (Reader input = Files.newBufferedReader(script, StandardCharsets.UTF_8);
             SqlScriptReader reader = new SqlScriptReader(input, type)) {
            SqlScriptReader.Statement item;
            while ((item = reader.next()) != null) {
                if (cancelled.getAsBoolean()) throw new CancellationException("Sandbox cancelado en " + script.getFileName() + ".");
                try (Statement statement = connection.createStatement()) {
                    boolean hasResult = statement.execute(item.sql());
                    run.statements++;
                    run.statementRows.add(consume(statement, hasResult, cancelled));
                }
            }
        }
    }

    private static int consume(Statement statement, boolean rows, BooleanSupplier cancelled) throws SQLException {
        int resultRows = 0;
        while (true) {
            if (cancelled.getAsBoolean()) throw new CancellationException("Sandbox cancelado durante la lectura del resultado.");
            if (rows) try (ResultSet result = statement.getResultSet()) {
                while (result.next()) { resultRows++; if (cancelled.getAsBoolean()) throw new CancellationException("Sandbox cancelado durante la lectura del resultado."); }
            } else if (statement.getUpdateCount() == -1) break;
            rows = statement.getMoreResults();
        }
        return resultRows;
    }

    static String fingerprint(Connection connection, String schema, List<String> warnings, String warning) {
        try {
            DatabaseMetaData metadata = connection.getMetaData();
            List<StructureObject> objects = new ArrayList<>();
            List<String> rows = new ArrayList<>();
            String escape = metadata.getSearchStringEscape();
            // Oracle can expose internal tables from other owners whose columns are not readable.
            try (ResultSet tables = metadata.getTables(connection.getCatalog(), escapePattern(schema, escape),
                    "%", new String[]{"TABLE", "VIEW"})) {
                while (tables.next()) {
                    String owner = tables.getString("TABLE_SCHEM");
                    if (schema != null && !schema.equals(owner)) continue;
                    objects.add(new StructureObject(tables.getString("TABLE_CAT"), owner,
                            tables.getString("TABLE_NAME"), tables.getString("TABLE_TYPE")));
                }
            }
            for (StructureObject object : objects) {
                String key = signature(object.type(), object.catalog(), object.schema(), object.name());
                rows.add("object" + key);
                boolean hasColumns = false;
                try (ResultSet columns = metadata.getColumns(object.catalog(), escapePattern(object.schema(), escape),
                        escapePattern(object.name(), escape), "%")) {
                    while (columns.next()) {
                        // Some drivers omit or ignore search-pattern escaping.
                        if (!Objects.equals(object.name(), columns.getString("TABLE_NAME"))
                                || !Objects.equals(object.schema(), columns.getString("TABLE_SCHEM"))
                                || !Objects.equals(object.catalog(), columns.getString("TABLE_CAT"))) continue;
                        hasColumns = true;
                        rows.add("column" + key + columnSignature(columns));
                    }
                }
                if (!hasColumns) throw new SQLException("El controlador no informó las columnas de " + object.name() + ".");
            }
            rows.sort(String::compareTo);
            return hex(String.join("\n", rows).getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) {
            warnings.add(warning + ": " + message(error));
            return null;
        }
    }

    static String columnSignature(ResultSet columns) throws SQLException {
        String name = columns.getString("COLUMN_NAME");
        String dataType = columns.getString("DATA_TYPE");
        String typeName = columns.getString("TYPE_NAME");
        String size = columns.getString("COLUMN_SIZE");
        String digits = columns.getString("DECIMAL_DIGITS");
        String nullable = columns.getString("NULLABLE");
        // Oracle streams COLUMN_DEF as LONG, ahead of ORDINAL_POSITION.
        String defaultValue = columns.getString("COLUMN_DEF");
        String position = columns.getString("ORDINAL_POSITION");
        return signature(position, name, dataType, typeName, size, digits, nullable, defaultValue);
    }

    private static String escapePattern(String value, String escape) {
        if (value == null || escape == null || escape.isEmpty()) return value;
        return value.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
    }

    private static String signature(String... fields) {
        StringBuilder value = new StringBuilder();
        for (String field : fields) {
            if (field == null) value.append("-1:");
            else value.append(field.length()).append(':').append(field);
        }
        return value.toString();
    }

    private static void commit(Connection connection, boolean originalAutoCommit) throws SQLException {
        if (originalAutoCommit) {
            connection.commit();
        }
    }

    private static void rollbackQuietly(Connection connection, List<String> errors) {
        try { if (!connection.getAutoCommit()) connection.rollback(); }
        catch (Exception rollback) { errors.add("No se pudo deshacer la transacción del sandbox: " + message(rollback)); }
    }

    private static void restoreAutoCommit(Connection connection, boolean original, List<String> errors) {
        try { if (connection.getAutoCommit() != original) connection.setAutoCommit(original); }
        catch (Exception error) { errors.add("No se pudo restaurar el modo transaccional: " + message(error)); }
    }

    private static String message(Throwable error) { String value = error.getMessage(); return value == null || value.isBlank() ? error.getClass().getSimpleName() : value; }
    private static String safe(SqlSupplier supplier) { try { return Objects.toString(supplier.get(), ""); } catch (Exception ignored) { return ""; } }
    private static boolean isProductionEnvironment(String environment) {
        String normalized = Objects.toString(environment, "").trim().toUpperCase(Locale.ROOT);
        return normalized.equals("PRODUCTION") || normalized.equals("PROD") || normalized.equals("PRODUCCION");
    }
    /** Keeps evidence useful while ensuring credentials and token-like URL parameters never leave the process. */
    static String redactJdbcUrl(String value) {
        if (value == null || value.isBlank()) return "";
        String redacted = value.replaceAll("(?i)([?&](?:password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)=)[^&]*", "$1<redacted>");
        redacted = redacted.replaceAll("(?i)(://[^/@:]+:)[^@/]+(@)", "$1<redacted>$2");
        return redacted;
    }
    @FunctionalInterface private interface SqlSupplier { String get() throws Exception; }
    private static String hex(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch (Exception error) { throw new IllegalStateException(error); } }
}
