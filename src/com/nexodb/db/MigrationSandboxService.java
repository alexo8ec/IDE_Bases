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
        String initialFingerprint = fingerprint(connection, type, schema, warnings, "No se pudo calcular la huella inicial");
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
            finalFingerprint = fingerprint(connection, type, schema, warnings, "No se pudo calcular la huella final");
            restoreAutoCommit(connection, originalAutoCommit, errors);
            report.accept(new Progress("Sandbox finalizado", 3, 3));
        }
        boolean recovered = hasDown && cleanupSucceeded && initialFingerprint != null
                && initialFingerprint.equals(finalFingerprint);
        if (hasDown && cleanupSucceeded && !recovered)
            errors.add("down.sql terminó, pero la huella de tablas, columnas, claves, índices o vistas difiere o no pudo verificarse.");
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

    static String fingerprint(Connection connection, DatabaseType type, String schema, List<String> warnings, String warning) {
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
                    if (systemSchema(type, owner)) continue;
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
                if ("VIEW".equals(object.type())) {
                    rows.add("view" + key + signature(viewDefinition(connection, type, object)));
                } else {
                    addTableStructure(connection, metadata, type, object, key, rows);
                }
            }
            addProgrammableStructure(connection, type, schema, rows);
            rows.sort(String::compareTo);
            return hex(String.join("\n", rows).getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) {
            warnings.add(warning + ": " + message(error));
            return null;
        }
    }

    private static boolean systemSchema(DatabaseType type, String schema) {
        if (schema == null) return false;
        return switch (type) {
            case H2 -> schema.equals("INFORMATION_SCHEMA");
            case POSTGRESQL -> schema.equals("pg_catalog") || schema.equals("information_schema") || schema.startsWith("pg_toast");
            case SQLSERVER -> schema.equals("sys") || schema.equals("INFORMATION_SCHEMA");
            default -> false;
        };
    }

    private static void addProgrammableStructure(Connection connection, DatabaseType type, String schema,
                                                 List<String> structure) throws SQLException {
        switch (type) {
            case POSTGRESQL -> {
                addDefinitions(connection, structure, "routine", """
                        SELECT n.nspname, p.proname, pg_catalog.pg_get_functiondef(p.oid)
                        FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace
                        WHERE p.prokind IN ('f','p','w') AND n.nspname NOT IN ('pg_catalog','information_schema')
                          AND n.nspname NOT LIKE 'pg!_%' ESCAPE '!'
                        """, null, 3);
                addDefinitions(connection, structure, "trigger", """
                        SELECT n.nspname, c.relname, t.tgname, t.tgenabled, pg_catalog.pg_get_triggerdef(t.oid),
                               pg_catalog.pg_get_functiondef(t.tgfoid)
                        FROM pg_catalog.pg_trigger t JOIN pg_catalog.pg_class c ON c.oid=t.tgrelid
                        JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                        WHERE NOT t.tgisinternal AND n.nspname NOT LIKE 'pg!_%' ESCAPE '!'
                          AND n.nspname <> 'information_schema'
                        """, null, 6);
                addDefinitions(connection, structure, "event-trigger", """
                        SELECT evtname, evtevent, evtenabled, evttags::text, pg_catalog.pg_get_functiondef(evtfoid)
                        FROM pg_catalog.pg_event_trigger
                        """, null, 5);
            }
            case MYSQL, MARIADB -> {
                String catalog = connection.getCatalog();
                if (catalog == null || catalog.isBlank()) catalog = connection.getSchema();
                if (catalog == null || catalog.isBlank()) throw new SQLException("Selecciona una base para revisar sus objetos programables.");
                addDefinitions(connection, structure, "routine", """
                        SELECT ROUTINE_SCHEMA, ROUTINE_NAME, ROUTINE_TYPE, ROUTINE_DEFINITION, DTD_IDENTIFIER,
                               IS_DETERMINISTIC, SQL_DATA_ACCESS, SECURITY_TYPE, SQL_MODE, DEFINER,
                               CHARACTER_SET_CLIENT, COLLATION_CONNECTION, DATABASE_COLLATION
                        FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=?
                        """, catalog, 4);
                addDefinitions(connection, structure, "parameter", """
                        SELECT SPECIFIC_SCHEMA, SPECIFIC_NAME, ROUTINE_TYPE, ORDINAL_POSITION, PARAMETER_MODE,
                               PARAMETER_NAME, DTD_IDENTIFIER, CHARACTER_SET_NAME, COLLATION_NAME
                        FROM information_schema.PARAMETERS WHERE SPECIFIC_SCHEMA=?
                        """, catalog, 0);
                addDefinitions(connection, structure, "trigger", """
                        SELECT TRIGGER_SCHEMA, TRIGGER_NAME, EVENT_OBJECT_SCHEMA, EVENT_OBJECT_TABLE, EVENT_MANIPULATION,
                               ACTION_TIMING, ACTION_ORDER, ACTION_STATEMENT, SQL_MODE, DEFINER,
                               CHARACTER_SET_CLIENT, COLLATION_CONNECTION, DATABASE_COLLATION
                        FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=?
                        """, catalog, 8);
                addDefinitions(connection, structure, "event", """
                        SELECT EVENT_SCHEMA, EVENT_NAME, EVENT_DEFINITION, STATUS, DEFINER, TIME_ZONE, EVENT_TYPE,
                               EXECUTE_AT, INTERVAL_VALUE, INTERVAL_FIELD, STARTS, ENDS, ON_COMPLETION, SQL_MODE,
                               CHARACTER_SET_CLIENT, COLLATION_CONNECTION, DATABASE_COLLATION
                        FROM information_schema.EVENTS WHERE EVENT_SCHEMA=?
                        """, catalog, 3);
            }
            case SQLSERVER -> {
                addDefinitions(connection, structure, "routine", """
                        SELECT s.name, o.name, o.type, m.definition, m.uses_ansi_nulls, m.uses_quoted_identifier,
                               m.is_schema_bound, USER_NAME(m.execute_as_principal_id), m.execute_as_principal_id
                        FROM sys.objects o JOIN sys.schemas s ON s.schema_id=o.schema_id
                        LEFT JOIN sys.sql_modules m ON m.object_id=o.object_id
                        WHERE o.type IN ('P','FN','IF','TF','RF') AND o.is_ms_shipped=0
                        """, null, 4);
                addDefinitions(connection, structure, "trigger", """
                        SELECT t.name, t.parent_class, s.name, o.name, m.definition, t.is_disabled,
                               t.is_instead_of_trigger, t.is_not_for_replication, m.uses_ansi_nulls,
                               m.uses_quoted_identifier, m.execute_as_principal_id
                        FROM sys.triggers t LEFT JOIN sys.objects o ON o.object_id=t.parent_id AND t.parent_class=1
                        LEFT JOIN sys.schemas s ON s.schema_id=o.schema_id
                        LEFT JOIN sys.sql_modules m ON m.object_id=t.object_id
                        WHERE t.type='TR' AND t.is_ms_shipped=0
                        """, null, 5);
            }
            case ORACLE -> {
                addDefinitions(connection, structure, "source", """
                        SELECT owner, name, type, line, text
                        FROM all_source WHERE owner=?
                          AND type IN ('FUNCTION','PROCEDURE','TRIGGER','PACKAGE','PACKAGE BODY','TYPE','TYPE BODY')
                        """, schema, 0);
                addDefinitions(connection, structure, "trigger", """
                        SELECT owner, trigger_name, table_owner, table_name, trigger_type, triggering_event, status
                        FROM all_triggers WHERE owner=?
                        """, schema, 0);
            }
            case SQLITE -> addDefinitions(connection, structure, "trigger", """
                    SELECT name, tbl_name, sql FROM main.sqlite_schema WHERE type='trigger'
                    """, null, 3);
            case H2 -> {
                addDefinitions(connection, structure, "routine", """
                        SELECT SPECIFIC_SCHEMA, SPECIFIC_NAME, ROUTINE_NAME, ROUTINE_TYPE, DECLARED_DATA_TYPE,
                               IS_DETERMINISTIC, COALESCE(ROUTINE_DEFINITION, EXTERNAL_NAME)
                        FROM INFORMATION_SCHEMA.ROUTINES WHERE SPECIFIC_SCHEMA <> 'INFORMATION_SCHEMA'
                        """, null, 7);
                addDefinitions(connection, structure, "parameter", """
                        SELECT SPECIFIC_SCHEMA, SPECIFIC_NAME, ORDINAL_POSITION, PARAMETER_MODE, DECLARED_DATA_TYPE,
                               DECLARED_NUMERIC_PRECISION, DECLARED_NUMERIC_SCALE, PARAMETER_DEFAULT
                        FROM INFORMATION_SCHEMA.PARAMETERS WHERE SPECIFIC_SCHEMA <> 'INFORMATION_SCHEMA'
                        """, null, 0);
                addDefinitions(connection, structure, "trigger", """
                        SELECT TRIGGER_SCHEMA, TRIGGER_NAME, EVENT_OBJECT_SCHEMA, EVENT_OBJECT_TABLE, EVENT_MANIPULATION,
                               ACTION_ORIENTATION, ACTION_TIMING, IS_ROLLBACK, JAVA_CLASS, QUEUE_SIZE, NO_WAIT
                        FROM INFORMATION_SCHEMA.TRIGGERS
                        """, null, 0);
                addH2InlineTriggerDefinitions(connection, structure);
            }
            default -> { }
        }
    }

    private static void addH2InlineTriggerDefinitions(Connection connection, List<String> structure) throws SQLException {
        try (var statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT 1 FROM INFORMATION_SCHEMA.TRIGGERS WHERE JAVA_CLASS IS NULL FETCH FIRST ROW ONLY")) {
            if (!result.next()) return;
        }
        boolean found = false;
        try (var statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SCRIPT NODATA NOPASSWORDS NOSETTINGS")) {
            while (result.next()) {
                String ddl = result.getString(1);
                if (ddl.startsWith("CREATE FORCE TRIGGER ") || ddl.startsWith("CREATE TRIGGER ")) {
                    structure.add("trigger-ddl" + signature(ddl));
                    found = true;
                }
            }
        }
        if (!found) throw new SQLException("H2 no informó el código de los triggers declarados en el esquema.");
    }

    private static void addDefinitions(Connection connection, List<String> structure, String kind, String query,
                                       String owner, int requiredDefinition) throws SQLException {
        try (var statement = connection.prepareStatement(query)) {
            if (owner != null) statement.setString(1, owner);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return;
                int columns = rows.getMetaData().getColumnCount();
                do {
                    String[] fields = new String[columns];
                    for (int column = 1; column <= columns; column++) fields[column - 1] = rows.getString(column);
                    if (requiredDefinition > 0 && (fields[requiredDefinition - 1] == null
                            || fields[requiredDefinition - 1].isBlank())) {
                        throw new SQLException("El catálogo no permite verificar la definición de un objeto de tipo " + kind + ".");
                    }
                    structure.add(kind + signature(fields));
                } while (rows.next());
            }
        }
    }

    private static void addTableStructure(Connection connection, DatabaseMetaData metadata, DatabaseType type,
                                          StructureObject table, String key, List<String> structure) throws SQLException {
        try (ResultSet keys = metadata.getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            while (keys.next()) {
                structure.add("primary" + key + signature(keys.getString("PK_NAME"), keys.getString("KEY_SEQ"),
                        keys.getString("COLUMN_NAME")));
            }
        }
        try (ResultSet keys = metadata.getImportedKeys(table.catalog(), table.schema(), table.name())) {
            while (keys.next()) {
                structure.add("foreign" + key + signature(keys.getString("FK_NAME"), keys.getString("KEY_SEQ"),
                        keys.getString("FKCOLUMN_NAME"), keys.getString("PKTABLE_CAT"), keys.getString("PKTABLE_SCHEM"),
                        keys.getString("PKTABLE_NAME"), keys.getString("PKCOLUMN_NAME"), keys.getString("UPDATE_RULE"),
                        keys.getString("DELETE_RULE"), keys.getString("DEFERRABILITY")));
            }
        }
        if (type == DatabaseType.SQLSERVER) {
            addSqlServerIndexStructure(connection, table, key, structure);
            return;
        }
        try (ResultSet indexes = metadata.getIndexInfo(table.catalog(), table.schema(), table.name(), false, true)) {
            while (indexes.next()) {
                if (indexes.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) continue;
                structure.add("index" + key + signature(indexes.getString("INDEX_NAME"), indexes.getString("TYPE"),
                        indexes.getString("NON_UNIQUE"), indexes.getString("ORDINAL_POSITION"), indexes.getString("COLUMN_NAME"),
                        indexes.getString("ASC_OR_DESC"), indexes.getString("FILTER_CONDITION")));
            }
        }
    }

    private static void addSqlServerIndexStructure(Connection connection, StructureObject table, String key,
                                                   List<String> structure) throws SQLException {
        // The JDBC index metadata can require statistics privileges. The structural catalog needs no performance DMV.
        String query = """
                SELECT i.name, i.type, i.is_unique, i.is_disabled, i.ignore_dup_key, i.has_filter, i.filter_definition,
                       ic.index_column_id, ic.key_ordinal, ic.is_descending_key, ic.is_included_column,
                       ic.partition_ordinal, c.name
                FROM sys.indexes i
                JOIN sys.tables t ON t.object_id=i.object_id
                JOIN sys.schemas s ON s.schema_id=t.schema_id
                LEFT JOIN sys.index_columns ic ON ic.object_id=i.object_id AND ic.index_id=i.index_id
                LEFT JOIN sys.columns c ON c.object_id=ic.object_id AND c.column_id=ic.column_id
                WHERE s.name=? AND t.name=? AND i.index_id>0 AND i.is_hypothetical=0
                """;
        try (var statement = connection.prepareStatement(query)) {
            statement.setString(1, table.schema());
            statement.setString(2, table.name());
            try (ResultSet rows = statement.executeQuery()) {
                int columns = rows.getMetaData().getColumnCount();
                while (rows.next()) {
                    String[] fields = new String[columns];
                    for (int column = 1; column <= columns; column++) fields[column - 1] = rows.getString(column);
                    if (rows.getBoolean(6) && fields[6] == null)
                        throw new SQLException("El catálogo no informó el filtro del índice " + fields[0] + ".");
                    structure.add("index" + key + signature(fields));
                }
            }
        }
    }

    private static String viewDefinition(Connection connection, DatabaseType type, StructureObject view) throws SQLException {
        String query = switch (type) {
            case POSTGRESQL -> "SELECT definition FROM pg_catalog.pg_views WHERE schemaname=? AND viewname=?";
            case MYSQL, MARIADB -> "SELECT VIEW_DEFINITION FROM information_schema.VIEWS WHERE TABLE_SCHEMA=? AND TABLE_NAME=?";
            case SQLSERVER -> """
                    SELECT m.definition FROM sys.views v JOIN sys.schemas s ON v.schema_id=s.schema_id
                    JOIN sys.sql_modules m ON v.object_id=m.object_id WHERE s.name=? AND v.name=?
                    """;
            case ORACLE -> "SELECT text FROM all_views WHERE owner=? AND view_name=?";
            case SQLITE -> "SELECT sql FROM main.sqlite_schema WHERE type='view' AND name=?";
            case H2 -> "SELECT VIEW_DEFINITION FROM INFORMATION_SCHEMA.VIEWS WHERE TABLE_SCHEMA=? AND TABLE_NAME=?";
            default -> throw new SQLException("El motor no ofrece la definición verificable de " + view.name() + ".");
        };
        try (var statement = connection.prepareStatement(query)) {
            if (type == DatabaseType.SQLITE) {
                statement.setString(1, view.name());
            } else {
                String owner = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB
                        ? Objects.toString(view.catalog(), view.schema()) : view.schema();
                statement.setString(1, owner);
                statement.setString(2, view.name());
            }
            try (ResultSet result = statement.executeQuery()) {
                String definition = result.next() ? result.getString(1) : null;
                if (definition == null || definition.isBlank()) {
                    throw new SQLException("El catálogo no informó la definición de la vista " + view.name() + ".");
                }
                return definition;
            }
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
