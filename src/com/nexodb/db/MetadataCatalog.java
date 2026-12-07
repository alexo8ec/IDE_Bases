package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Normalized, read-only view of a database schema.
 *
 * <p>The catalog deliberately wraps {@link SchemaMetadataReader} instead of
 * replacing it. Existing screens keep their current behavior while future
 * DevOps, CLI and MCP services can consume one stable representation of the
 * engine, capabilities and structural fingerprint.</p>
 */
public final class MetadataCatalog {
    private static final int DEFAULT_RELATION_TABLE_LIMIT = 200;
    private static final long DEFAULT_CACHE_TTL_MILLIS = 15_000L;
    private static final Map<JdbcSession, Map<CacheKey, CachedSnapshot>> CACHE = new java.util.WeakHashMap<>();

    private record CacheKey(String database, ReadOptions options, String selected) {}
    private record CachedSnapshot(long capturedNanos, Snapshot snapshot) {}

    public enum Capability {
        TABLES, VIEWS, COLUMNS, PRIMARY_KEYS, FOREIGN_KEYS, INDEXES, DEPENDENCIES,
        PROCEDURES, FUNCTIONS, TRIGGERS, EVENTS, SEQUENCES, PARTITIONS, MATERIALIZED_VIEWS,
        TYPES, DOMAINS, EXTENSIONS, FOREIGN_TABLES, PACKAGES, SYNONYMS, JOBS,
        SCHEMAS, USERS, ROLES
    }

    /** Result of a non-destructive permission observation for one connection. */
    public enum PermissionState { GRANTED, DENIED, UNKNOWN }

    /** Estado verificable de una zona del catálogo durante una lectura. */
    public enum CatalogState { COMPLETE, INCOMPLETE, NOT_INSPECTED, PERMISSION_DENIED, UNSUPPORTED }

    /** Estado de un objeto solicitado o encontrado en un snapshot. */
    public enum ObjectState { PRESENT, NONEXISTENT, UNSUPPORTED, PERMISSION_DENIED, NOT_INSPECTED, UNKNOWN }

    /**
     * Permission facts deliberately distinguish an observed grant from a value
     * that would require a write probe.  AdisDB never performs a write just to
     * discover whether the current user can write.
     */
    public record PermissionSnapshot(PermissionState catalogRead, PermissionState objectRead,
                                     PermissionState write, Map<String, String> evidence) {
        public PermissionSnapshot {
            catalogRead = catalogRead == null ? PermissionState.UNKNOWN : catalogRead;
            objectRead = objectRead == null ? PermissionState.UNKNOWN : objectRead;
            write = write == null ? PermissionState.UNKNOWN : write;
            evidence = Collections.unmodifiableMap(new LinkedHashMap<>(evidence == null ? Map.of() : evidence));
        }

        public static PermissionSnapshot unknown() {
            return new PermissionSnapshot(PermissionState.UNKNOWN, PermissionState.UNKNOWN,
                    PermissionState.UNKNOWN, Map.of());
        }
    }

    /**
     * Declares the intent of a catalog read.  The mode is part of the cache
     * key so a fast comparison can never be returned for an explicit full
     * snapshot request.
     */
    public enum ReadMode { FAST, ADAPTIVE, FULL, INCREMENTAL, ON_DEMAND, SNAPSHOT }

    /** Controls how much metadata is read for a snapshot. */
    public record ReadOptions(int relationTableLimit, boolean includeIndexes, ReadMode mode) {
        /** Source-compatible constructor used by existing integrations. */
        public ReadOptions(int relationTableLimit, boolean includeIndexes) {
            this(relationTableLimit, includeIndexes, ReadMode.ADAPTIVE);
        }

        public ReadOptions {
            relationTableLimit = Math.max(0, relationTableLimit);
            mode = mode == null ? ReadMode.ADAPTIVE : mode;
        }

        public static ReadOptions fast() { return new ReadOptions(0, false, ReadMode.FAST); }
        public static ReadOptions adaptive() { return new ReadOptions(DEFAULT_RELATION_TABLE_LIMIT, true, ReadMode.ADAPTIVE); }

        /** Reads relationships and indexes for every table, without the adaptive cutoff. */
        public static ReadOptions full() { return new ReadOptions(Integer.MAX_VALUE, true, ReadMode.FULL); }

        /** Reads only the selected object keys supplied to {@link MetadataCatalog#read}. */
        public static ReadOptions incremental() { return new ReadOptions(DEFAULT_RELATION_TABLE_LIMIT, true, ReadMode.INCREMENTAL); }

        /** Intended for a focused object read; callers should pass a selected key set. */
        public static ReadOptions onDemand() { return new ReadOptions(0, false, ReadMode.ON_DEMAND); }

        /** Marks a complete capture intended to be retained by the caller as a snapshot. */
        public static ReadOptions snapshot() { return new ReadOptions(Integer.MAX_VALUE, true, ReadMode.SNAPSHOT); }

        public boolean readsAllRelations() { return mode == ReadMode.FULL || mode == ReadMode.SNAPSHOT; }
    }

    public record EngineIdentity(DatabaseType type, String product, String productVersion,
                                 String edition, String driver, String driverVersion,
                                 String user, boolean readOnly, PermissionSnapshot permissions) {
        /** Source-compatible constructor for integrations created before 0.19.83. */
        public EngineIdentity(DatabaseType type, String product, String productVersion,
                              String driver, String driverVersion, boolean readOnly) {
            this(type, product, productVersion, "", driver, driverVersion, "", readOnly,
                    PermissionSnapshot.unknown());
        }

        public EngineIdentity {
            type = Objects.requireNonNull(type, "type");
            product = clean(product);
            productVersion = clean(productVersion);
            edition = clean(edition);
            driver = clean(driver);
            driverVersion = clean(driverVersion);
            user = clean(user);
            permissions = permissions == null ? PermissionSnapshot.unknown() : permissions;
        }

        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }

    public record PrimaryKey(String table, String name, String column, int sequence) {}

    public record ForeignKey(String name, String table, String column, String referencedTable,
                             String referencedColumn, int sequence, short updateRule, short deleteRule) {}

    public record Index(String name, String table, String column, int sequence,
                        boolean unique, boolean primary) {}

    /** Normalized dependency edge, including views/routines when exposed by the engine. */
    public record Dependency(String sourceType, String source, String targetType,
                             String target, String kind, String detail) {
        public Dependency {
            sourceType = clean(sourceType); source = clean(source); targetType = clean(targetType);
            target = clean(target); kind = clean(kind); detail = clean(detail);
        }
        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }

    /** Engine-native object observed during a catalog read. */
    public record NativeObject(String type, String catalog, String schema, String name, String detail) {
        public NativeObject {
            type = clean(type); catalog = clean(catalog); schema = clean(schema);
            name = clean(name); detail = clean(detail);
        }
        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }

    /**
     * Resultado normalizado de la inspección de un área del catálogo. El
     * nombre del área usa claves estables como {@code relations} o
     * {@code native:FUNCTIONS}; no se infiere completitud a partir de una
     * lista vacía.
     */
    public record Coverage(CatalogState state, String detail) {
        public Coverage {
            state = state == null ? CatalogState.NOT_INSPECTED : state;
            detail = detail == null ? "" : detail.trim();
        }
    }

    public record Relations(Map<String, List<PrimaryKey>> primaryKeys,
                            Map<String, List<ForeignKey>> foreignKeys,
                            Map<String, List<Index>> indexes) {
        public Relations {
            primaryKeys = freeze(primaryKeys);
            foreignKeys = freeze(foreignKeys);
            indexes = freeze(indexes);
        }

        public static Relations empty() { return new Relations(Map.of(), Map.of(), Map.of()); }

        private static <T> Map<String, List<T>> freeze(Map<String, List<T>> values) {
            Map<String, List<T>> copy = new LinkedHashMap<>();
            if (values != null) values.forEach((key, value) -> copy.put(key, List.copyOf(value == null ? List.of() : value)));
            return Collections.unmodifiableMap(copy);
        }
    }

    public record Snapshot(String database, EngineIdentity engine, Instant capturedAt,
                           SchemaMetadataReader.SchemaDef schema,
                           Relations relations, List<NativeObject> nativeObjects,
                           List<Dependency> dependencies, boolean relationsComplete,
                           Map<String, Coverage> coverage,
                           Set<Capability> capabilities, List<String> warnings,
                           String fingerprint) {
        /** Source-compatible constructor for integrations created before the dependency catalog. */
        public Snapshot(String database, EngineIdentity engine, Instant capturedAt,
                        SchemaMetadataReader.SchemaDef schema, Relations relations,
                        boolean relationsComplete, Set<Capability> capabilities,
                        List<String> warnings, String fingerprint) {
            this(database, engine, capturedAt, schema, relations, List.of(), List.of(), relationsComplete,
                    Map.of(), capabilities, warnings, fingerprint);
        }

        /** Source-compatible constructor used by integrations with dependencies. */
        public Snapshot(String database, EngineIdentity engine, Instant capturedAt,
                        SchemaMetadataReader.SchemaDef schema, Relations relations,
                        List<Dependency> dependencies, boolean relationsComplete,
                        Set<Capability> capabilities, List<String> warnings, String fingerprint) {
            this(database, engine, capturedAt, schema, relations, List.of(), dependencies, relationsComplete,
                    Map.of(), capabilities, warnings, fingerprint);
        }

        /** Source-compatible constructor for callers that provide native objects. */
        public Snapshot(String database, EngineIdentity engine, Instant capturedAt,
                        SchemaMetadataReader.SchemaDef schema, Relations relations,
                        List<NativeObject> nativeObjects, List<Dependency> dependencies,
                        boolean relationsComplete, Set<Capability> capabilities,
                        List<String> warnings, String fingerprint) {
            this(database, engine, capturedAt, schema, relations, nativeObjects, dependencies,
                    relationsComplete, Map.of(), capabilities, warnings, fingerprint);
        }

        public Snapshot {
            database = database == null ? "" : database;
            engine = Objects.requireNonNull(engine, "engine");
            capturedAt = Objects.requireNonNull(capturedAt, "capturedAt");
            schema = Objects.requireNonNull(schema, "schema");
            relations = relations == null ? Relations.empty() : relations;
            nativeObjects = List.copyOf(nativeObjects == null ? List.of() : nativeObjects);
            dependencies = List.copyOf(dependencies == null ? List.of() : dependencies);
            Map<String, Coverage> coverageCopy = new LinkedHashMap<>();
            if (coverage != null) coverage.forEach((key, value) -> {
                if (key != null && !key.isBlank()) coverageCopy.put(key, value == null ? new Coverage(CatalogState.NOT_INSPECTED, "") : value);
            });
            coverage = Collections.unmodifiableMap(coverageCopy);
            capabilities = Collections.unmodifiableSet(EnumSet.copyOf(
                    capabilities == null || capabilities.isEmpty()
                            ? EnumSet.noneOf(Capability.class) : capabilities));
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
            fingerprint = fingerprint == null ? "" : fingerprint;
        }

        public int objectCount() { return schema.objects().size(); }

        public int nativeObjectCount() { return nativeObjects.size(); }

        /** Devuelve el estado de una zona; una clave ausente no se interpreta como completa. */
        public Coverage coverage(String area) {
            return coverage.getOrDefault(area == null ? "" : area.trim(),
                    new Coverage(CatalogState.NOT_INSPECTED, "No se inspeccionó esta zona."));
        }

        /**
         * Clasifica un objeto sin convertir una lista vacía en una afirmación
         * de inexistencia. Solo devuelve NONEXISTENT cuando el área quedó
         * completa y el nombre fue buscado en ella.
         */
        public ObjectState objectState(String type, String name) {
            String normalizedType = type == null ? "" : type.trim();
            String normalizedName = name == null ? "" : name.trim();
            if (normalizedType.isBlank() || normalizedName.isBlank()) return ObjectState.UNKNOWN;
            if (schema.objects().values().stream().anyMatch(object -> normalizedType.equalsIgnoreCase(object.type())
                    && normalizedName.equalsIgnoreCase(object.name()))) return ObjectState.PRESENT;
            if (nativeObjects.stream().anyMatch(object -> normalizedType.equalsIgnoreCase(object.type())
                    && normalizedName.equalsIgnoreCase(object.name()))) return ObjectState.PRESENT;
            String area = nativeArea(normalizedType);
            if (area != null) {
                Coverage areaCoverage = coverage(area);
                return switch (areaCoverage.state()) {
                    case COMPLETE -> ObjectState.NONEXISTENT;
                    case UNSUPPORTED -> ObjectState.UNSUPPORTED;
                    case PERMISSION_DENIED -> ObjectState.PERMISSION_DENIED;
                    default -> ObjectState.NOT_INSPECTED;
                };
            }
            if (normalizedType.equalsIgnoreCase("TABLE") || normalizedType.equalsIgnoreCase("VIEW")) {
                Coverage base = coverage("schema");
                return switch (base.state()) {
                    case COMPLETE -> ObjectState.NONEXISTENT;
                    case UNSUPPORTED -> ObjectState.UNSUPPORTED;
                    case PERMISSION_DENIED -> ObjectState.PERMISSION_DENIED;
                    default -> ObjectState.NOT_INSPECTED;
                };
            }
            return ObjectState.UNKNOWN;
        }

        private static String nativeArea(String type) {
            return switch (type.toUpperCase(Locale.ROOT)) {
                case "PROCEDURE" -> "native:PROCEDURES";
                case "FUNCTION" -> "native:FUNCTIONS";
                case "TRIGGER" -> "native:TRIGGERS";
                case "EVENT" -> "native:EVENTS";
                case "MATERIALIZED_VIEW" -> "native:MATERIALIZED_VIEWS";
                case "SEQUENCE" -> "native:SEQUENCES";
                case "TYPE" -> "native:TYPES";
                case "DOMAIN" -> "native:DOMAINS";
                case "EXTENSION" -> "native:EXTENSIONS";
                case "FOREIGN_TABLE" -> "native:FOREIGN_TABLES";
                case "PACKAGE" -> "native:PACKAGES";
                case "SYNONYM" -> "native:SYNONYMS";
                case "JOB" -> "native:JOBS";
                default -> null;
            };
        }

        public int columnCount() {
            return schema.objects().values().stream().mapToInt(object -> object.columns().size()).sum();
        }

        /**
         * Engine features that may exist in principle.  This set is advisory
         * only; callers must use {@link #capabilities()} to decide whether a
         * feature was actually observed for this user and snapshot.
         */
        public Set<Capability> supportedCapabilities() {
            return MetadataCatalog.supportedCapabilities(engine.type());
        }

        /** Stable per-object fingerprints used by three-way comparisons. */
        public Map<String, String> objectFingerprints() {
            Map<String, String> result = new LinkedHashMap<>();
            schema.objects().forEach((key, object) -> {
                if (!"TABLE".equals(object.type())) return;
                result.put(key, objectFingerprint(object, relations));
            });
            return Collections.unmodifiableMap(result);
        }
    }

    public record Pair(Snapshot source, Snapshot target) {}

    private MetadataCatalog() {}

    /** Reads one consistent schema snapshot without changing the connection state. */
    public static Snapshot read(JdbcSession session, String database) throws SQLException {
        return read(session, database, ReadOptions.adaptive());
    }

    /** Reads two independent catalogs concurrently while preserving connection isolation. */
    public static Pair readPair(JdbcSession source, String sourceDatabase, JdbcSession target,
                                String targetDatabase, ReadOptions options) throws Exception {
        return readPair(source, sourceDatabase, target, targetDatabase, null, options);
    }

    /** Reads two selected catalogs concurrently while preserving connection isolation. */
    public static Pair readPair(JdbcSession source, String sourceDatabase, JdbcSession target,
                                String targetDatabase, Set<String> selected, ReadOptions options) throws Exception {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        if (source == target) return new Pair(read(source, sourceDatabase, selected, options), read(target, targetDatabase, selected, options));
        ExecutorService readers = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "nexodb-metadata-catalog");
            thread.setDaemon(true);
            return thread;
        });
        var left = readers.submit(() -> read(source, sourceDatabase, selected, options));
        var right = readers.submit(() -> read(target, targetDatabase, selected, options));
        try { return new Pair(left.get(), right.get()); }
        catch (ExecutionException error) {
            if (error.getCause() instanceof Exception cause) throw cause;
            throw error;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw error;
        } finally {
            left.cancel(true); right.cancel(true); readers.shutdownNow();
        }
    }

    /** Reads a snapshot using an explicit performance/relationship policy. */
    public static Snapshot read(JdbcSession session, String database, ReadOptions options) throws SQLException {
        return read(session, database, null, options);
    }

    /** Reads only the requested normalized object keys when a selection is supplied. */
    public static Snapshot read(JdbcSession session, String database, Set<String> selected,
                                ReadOptions options) throws SQLException {
        return read(session, database, null, selected, options);
    }

    /** Reads a SQL Server schema without changing the session's current database. */
    public static Snapshot readSqlServerSchema(JdbcSession session, String database, String schema,
                                                ReadOptions options) throws SQLException {
        if (session.profile().type() != DatabaseType.SQLSERVER || schema == null || schema.isBlank()
                || database == null || database.isBlank()) {
            throw new SQLException("Selecciona la base y el esquema de SQL Server.");
        }
        return read(session, database, schema, null, options);
    }

    private static Snapshot read(JdbcSession session, String database, String sqlServerSchema, Set<String> selected,
                                 ReadOptions options) throws SQLException {
        Objects.requireNonNull(session, "session");
        options = options == null ? ReadOptions.adaptive() : options;
        String selectedDatabase = database == null ? "" : database.trim();
        SchemaMetadataReader.SchemaDef schema = sqlServerSchema == null
                ? SchemaMetadataReader.read(session, selectedDatabase, selected)
                : SchemaMetadataReader.readSqlServerSchema(session, selectedDatabase, sqlServerSchema);
        List<String> warnings = new ArrayList<>();
        EngineIdentity engine = identity(session, session.profile().type(), warnings);
        List<String> tables = schema.objects().values().stream().filter(object -> "TABLE".equals(object.type()))
                .map(SchemaMetadataReader.DbObject::name).toList();
        boolean relationsComplete = options.readsAllRelations()
                || (options.relationTableLimit() > 0 && tables.size() <= options.relationTableLimit());
        Relations relations = Relations.empty();
        if (relationsComplete) relations = readRelations(session, selectedDatabase, sqlServerSchema,
                tables, options.includeIndexes(), warnings);
        else if (options.relationTableLimit() > 0 && !tables.isEmpty())
            warnings.add("Relaciones e índices omitidos en modo rápido: " + tables.size()
                    + " tablas superan el límite de " + options.relationTableLimit() + ".");
        List<Dependency> dependencies = readDependencies(session, selectedDatabase, sqlServerSchema, selected, relations, warnings);
        NativeRead nativeRead = readNativeObjects(session, selectedDatabase, sqlServerSchema, selected, options, warnings);
        List<NativeObject> nativeObjects = nativeRead.objects();
        Map<String, Coverage> coverage = new LinkedHashMap<>();
        coverage.put("schema", new Coverage(schemaCoverage(options, selected, warnings),
                options.mode() == ReadMode.FAST ? "Lectura rápida; no se afirma que el catálogo esté completo." : "Objetos relacionales inspeccionados."));
        coverage.put("relations", new Coverage(relationsComplete ? CatalogState.COMPLETE
                : (options.mode() == ReadMode.FAST ? CatalogState.NOT_INSPECTED : CatalogState.INCOMPLETE),
                relationsComplete ? "Claves e índices inspeccionados." : "Claves e índices no inspeccionados para todas las tablas."));
        coverage.putAll(nativeRead.coverage());
        EnumSet<Capability> capabilities = capabilities(schema, relations, nativeObjects, dependencies);
        if (!dependencies.isEmpty()) capabilities.add(Capability.DEPENDENCIES);
        String scope = sqlServerSchema == null ? selectedDatabase : selectedDatabase + "\u0000" + sqlServerSchema;
        String fingerprint = fingerprint(scope, engine.type(), schema, relations, nativeObjects, dependencies, relationsComplete);
        return new Snapshot(selectedDatabase, engine, Instant.now(), schema, relations, nativeObjects, dependencies, relationsComplete,
                coverage, capabilities, warnings, fingerprint);
    }

    private record NativeRead(List<NativeObject> objects, Map<String, Coverage> coverage) {}

    private static NativeRead readNativeObjects(JdbcSession session, String database, String sqlServerSchema, Set<String> selected,
                                                ReadOptions options, List<String> warnings) {
        if (options == null || options.mode() == ReadMode.FAST) return new NativeRead(List.of(), Map.of());
        DatabaseType type = session.profile().type();
        List<NativeObject> result = new ArrayList<>();
        Map<String, Coverage> coverage = new LinkedHashMap<>();
        List<DatabaseAdapter.ObjectGroup> groups = switch (type) {
            case MYSQL, MARIADB -> List.of(DatabaseAdapter.ObjectGroup.PROCEDURES,
                    DatabaseAdapter.ObjectGroup.FUNCTIONS, DatabaseAdapter.ObjectGroup.TRIGGERS,
                    DatabaseAdapter.ObjectGroup.EVENTS, DatabaseAdapter.ObjectGroup.PARTITIONS,
                    DatabaseAdapter.ObjectGroup.SCHEMAS);
            case SQLITE -> List.of(DatabaseAdapter.ObjectGroup.TRIGGERS);
            case POSTGRESQL -> List.of(DatabaseAdapter.ObjectGroup.PROCEDURES, DatabaseAdapter.ObjectGroup.FUNCTIONS,
                    DatabaseAdapter.ObjectGroup.TRIGGERS, DatabaseAdapter.ObjectGroup.MATERIALIZED_VIEWS,
                    DatabaseAdapter.ObjectGroup.SEQUENCES, DatabaseAdapter.ObjectGroup.PARTITIONS,
                    DatabaseAdapter.ObjectGroup.TYPES,
                    DatabaseAdapter.ObjectGroup.DOMAINS, DatabaseAdapter.ObjectGroup.EXTENSIONS,
                    DatabaseAdapter.ObjectGroup.FOREIGN_TABLES, DatabaseAdapter.ObjectGroup.SCHEMAS);
            case ORACLE -> List.of(DatabaseAdapter.ObjectGroup.PROCEDURES, DatabaseAdapter.ObjectGroup.FUNCTIONS,
                    DatabaseAdapter.ObjectGroup.TRIGGERS, DatabaseAdapter.ObjectGroup.MATERIALIZED_VIEWS,
                    DatabaseAdapter.ObjectGroup.SEQUENCES, DatabaseAdapter.ObjectGroup.PARTITIONS,
                    DatabaseAdapter.ObjectGroup.TYPES,
                    DatabaseAdapter.ObjectGroup.PACKAGES, DatabaseAdapter.ObjectGroup.SYNONYMS,
                    DatabaseAdapter.ObjectGroup.JOBS, DatabaseAdapter.ObjectGroup.SCHEMAS);
            case SQLSERVER -> List.of(DatabaseAdapter.ObjectGroup.PROCEDURES, DatabaseAdapter.ObjectGroup.FUNCTIONS,
                    DatabaseAdapter.ObjectGroup.TRIGGERS, DatabaseAdapter.ObjectGroup.EVENTS,
                    DatabaseAdapter.ObjectGroup.SCHEMAS);
            default -> List.of();
        };
        if (groups.isEmpty()) return new NativeRead(List.of(), Map.of());
        // PostgreSQL and Oracle expose their native catalogs across every
        // namespace visible to the connected user. Restricting the read to
        // getSchema() made a full snapshot silently omit routines, sequences,
        // types and packages from other accessible schemas. The adapter
        // queries already exclude system namespaces where appropriate and
        // ALL_* views apply Oracle's permission boundary, so an empty
        // namespace is the correct broad, read-only scope for these engines.
        String schema = type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE
                ? "" : currentSchema(session, type);
        DatabaseAdapter adapter = DatabaseAdapters.forSession(session);
        for (DatabaseAdapter.ObjectGroup group : groups) {
            String area = "native:" + group.name();
            if (Thread.currentThread().isInterrupted()) {
                warnings.add("Lectura de objetos nativos cancelada.");
                coverage.put(area, new Coverage(CatalogState.NOT_INSPECTED, "Lectura cancelada."));
                break;
            }
            try {
                String catalog = type == DatabaseType.SQLSERVER ? database : "";
                String namespace = group == DatabaseAdapter.ObjectGroup.SCHEMAS ? ""
                        : type == DatabaseType.SQLSERVER ? Objects.toString(sqlServerSchema, "") : schema;
                for (SchemaObjectLister.Item item : adapter.listObjects(catalog, namespace, group)) {
                    if (sqlServerSchema != null && group == DatabaseAdapter.ObjectGroup.SCHEMAS
                            && !sqlServerSchema.equals(item.name())) continue;
                    String nativeType = nativeType(group);
                    String key = SchemaMetadataReader.key(nativeType, item.name());
                    if (selected != null && !selected.isEmpty() && !selected.contains(key)) continue;
                    result.add(new NativeObject(nativeType, item.catalog(), item.schema(), item.name(), item.remarks()));
                }
                coverage.put(area, new Coverage(CatalogState.COMPLETE, "Grupo nativo inspeccionado."));
            } catch (java.sql.SQLFeatureNotSupportedException ignored) {
                // A missing engine-specific group is an explicit capability boundary.
                coverage.put(area, new Coverage(CatalogState.UNSUPPORTED, "El adaptador no expone este grupo."));
            } catch (SQLException error) {
                CatalogState state = permissionFailure(error) ? CatalogState.PERMISSION_DENIED : CatalogState.INCOMPLETE;
                coverage.put(area, new Coverage(state, error.getMessage()));
                warnings.add("No se pudieron leer objetos nativos " + group + ": " + error.getMessage());
            } catch (RuntimeException | AssertionError error) {
                coverage.put(area, new Coverage(CatalogState.INCOMPLETE, "El controlador no expone una lectura estable."));
                warnings.add("El controlador no expone objetos nativos " + group + ".");
            }
        }
        return new NativeRead(result.stream().distinct().sorted(java.util.Comparator.comparing(NativeObject::type)
                .thenComparing(NativeObject::schema, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(NativeObject::name, String.CASE_INSENSITIVE_ORDER)).toList(), coverage);
    }

    private static CatalogState schemaCoverage(ReadOptions options, Set<String> selected, List<String> warnings) {
        if (options == null || options.mode() == ReadMode.FAST) return CatalogState.NOT_INSPECTED;
        if (selected != null && !selected.isEmpty()) return CatalogState.INCOMPLETE;
        return warnings.stream().anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("no se pudieron leer"))
                ? CatalogState.INCOMPLETE : CatalogState.COMPLETE;
    }

    private static boolean permissionFailure(SQLException error) {
        String state = error.getSQLState();
        String message = String.valueOf(error.getMessage()).toLowerCase(Locale.ROOT);
        return (state != null && (state.startsWith("28") || state.equals("42501") || state.equals("42000")))
                || message.contains("permission") || message.contains("privilege") || message.contains("permiso")
                || message.contains("privileg") || message.contains("access denied");
    }

    private static String currentSchema(JdbcSession session, DatabaseType type) {
        try {
            String schema = session.connection().getSchema();
            if (schema != null && !schema.isBlank()) return schema.trim();
        } catch (SQLException | RuntimeException | AssertionError ignored) { }
        return type == DatabaseType.ORACLE ? session.profile().username() : "";
    }

    private static String nativeType(DatabaseAdapter.ObjectGroup group) {
        return switch (group) {
            case TABLES -> "TABLE"; case VIEWS -> "VIEW"; case PROCEDURES -> "PROCEDURE";
            case FUNCTIONS -> "FUNCTION"; case TRIGGERS -> "TRIGGER"; case EVENTS -> "EVENT";
            case MATERIALIZED_VIEWS -> "MATERIALIZED_VIEW"; case SEQUENCES -> "SEQUENCE";
            case PARTITIONS -> "PARTITION";
            case TYPES -> "TYPE"; case DOMAINS -> "DOMAIN"; case EXTENSIONS -> "EXTENSION";
            case FOREIGN_TABLES -> "FOREIGN_TABLE"; case PACKAGES -> "PACKAGE";
            case SYNONYMS -> "SYNONYM"; case JOBS -> "JOB"; case SCHEMAS -> "SCHEMA";
        };
    }

    private static List<Dependency> readDependencies(JdbcSession session, String database, String sqlServerSchema, Set<String> selected,
                                                      Relations relations, List<String> warnings) {
        List<Dependency> result = new ArrayList<>();
        try {
            var nativeDependencies = sqlServerSchema == null
                    ? MetadataDependencyReader.read(session, database, selected)
                    : MetadataDependencyReader.readSqlServerSchema(session, database, sqlServerSchema, selected);
            for (MetadataDependencyReader.Dependency dependency : nativeDependencies)
                result.add(new Dependency(dependency.sourceType(), dependency.source(), dependency.targetType(),
                        dependency.target(), dependency.kind(), dependency.detail()));
        } catch (SQLException error) {
            warnings.add("Dependencias programables no disponibles para este usuario: " + error.getMessage());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            warnings.add("Lectura de dependencias cancelada.");
        } catch (RuntimeException | AssertionError error) {
            // Metadata is optional. An older driver/proxy that does not
            // implement the native query must not break the base snapshot.
            warnings.add("El controlador no expone dependencias programables.");
        }
        relations.foreignKeys().values().stream().flatMap(List::stream).forEach(foreign ->
                result.add(new Dependency("TABLE", foreign.table(), "TABLE", foreign.referencedTable(),
                        "FOREIGN_KEY", foreign.name() + ": " + foreign.column() + " → " + foreign.referencedColumn())));
        return result.stream().distinct()
                .sorted(java.util.Comparator.comparing(Dependency::source, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Dependency::target, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Dependency::kind, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Returns a short-lived immutable snapshot for repeated comparison reads. */
    public static Snapshot readCached(JdbcSession session, String database, ReadOptions options) throws SQLException {
        return readCached(session, database, null, options, DEFAULT_CACHE_TTL_MILLIS);
    }

    /** Reads from the cache with an explicit expiry and no object filter. */
    public static Snapshot readCached(JdbcSession session, String database, ReadOptions options,
                                      long ttlMillis) throws SQLException {
        return readCached(session, database, null, options, ttlMillis);
    }

    /** Reads from the session cache with an explicit expiry in milliseconds. */
    public static Snapshot readCached(JdbcSession session, String database, Set<String> selected,
                                      ReadOptions options, long ttlMillis) throws SQLException {
        Objects.requireNonNull(session, "session");
        if (ttlMillis < 0) throw new IllegalArgumentException("El TTL del catálogo no puede ser negativo.");
        ReadOptions effective = options == null ? ReadOptions.adaptive() : options;
        String selectedKey = selected == null ? "*" : selected.stream()
                .map(value -> Objects.toString(value, "").toLowerCase(Locale.ROOT)).sorted()
                .reduce((left, right) -> left + "\u0000" + right).orElse("");
        CacheKey key = new CacheKey(Objects.toString(database, "").trim(), effective, selectedKey);
        long now = System.nanoTime();
        synchronized (CACHE) {
            Map<CacheKey, CachedSnapshot> entries = CACHE.get(session);
            CachedSnapshot cached = entries == null ? null : entries.get(key);
            if (cached != null && TimeUnit.NANOSECONDS.toMillis(now - cached.capturedNanos()) <= ttlMillis)
                return cached.snapshot();
        }
        Snapshot snapshot = read(session, database, selected, effective);
        synchronized (CACHE) {
            CACHE.computeIfAbsent(session, ignored -> new LinkedHashMap<>())
                    .put(key, new CachedSnapshot(System.nanoTime(), snapshot));
        }
        return snapshot;
    }

    /** Invalidates all cached selections for one database in a live session. */
    public static void invalidate(JdbcSession session, String database) {
        if (session == null) return;
        String target = Objects.toString(database, "").trim();
        synchronized (CACHE) {
            Map<CacheKey, CachedSnapshot> entries = CACHE.get(session);
            if (entries != null) entries.keySet().removeIf(key -> key.database().equalsIgnoreCase(target));
            if (entries != null && entries.isEmpty()) CACHE.remove(session);
        }
    }

    /** Clears all in-memory catalog snapshots. */
    public static void clearCache() {
        synchronized (CACHE) { CACHE.clear(); }
    }

    private static Relations readRelations(JdbcSession session, String database, String sqlServerSchema, List<String> tables,
                                           boolean includeIndexes, List<String> warnings) throws SQLException {
        Map<String, List<PrimaryKey>> primary = new LinkedHashMap<>();
        Map<String, List<ForeignKey>> foreign = new LinkedHashMap<>();
        Map<String, List<Index>> indexes = new LinkedHashMap<>();
        DatabaseType type = session.profile().type();
        try {
            synchronized (session.connection()) {
                DatabaseMetaData metadata = session.connection().getMetaData();
                boolean catalogMode = SchemaMetadataReader.catalogNamespace(type);
                String catalog = catalogMode ? database : null;
                String schema = catalogMode ? sqlServerSchema : database;
                for (String table : tables) {
                    if (Thread.currentThread().isInterrupted()) throw new SQLException("Lectura de catálogo cancelada.");
                    String key = SchemaMetadataReader.key("TABLE", table);
                    readPrimaryKeys(metadata, catalog, schema, table, key, primary, warnings);
                    readForeignKeys(metadata, catalog, schema, table, key, foreign, warnings, sqlServerSchema != null);
                    if (includeIndexes) readIndexes(metadata, catalog, schema, table, key, indexes, warnings);
                }
            }
        } catch (SQLException error) {
            if (Thread.currentThread().isInterrupted()) throw error;
            warnings.add("No se pudieron leer las relaciones del catálogo: " + error.getMessage());
        }
        return new Relations(primary, foreign, indexes);
    }

    private static void readPrimaryKeys(DatabaseMetaData metadata, String catalog, String schema, String table,
                                        String key, Map<String, List<PrimaryKey>> target, List<String> warnings) {
        try (ResultSet rows = metadata.getPrimaryKeys(catalog, schema, table)) {
            List<PrimaryKey> values = new ArrayList<>();
            while (rows.next()) values.add(new PrimaryKey(table, optional(rows, "PK_NAME"), optional(rows, "COLUMN_NAME"),
                    number(rows, "KEY_SEQ")));
            values.sort(java.util.Comparator.comparingInt(PrimaryKey::sequence).thenComparing(PrimaryKey::column, String.CASE_INSENSITIVE_ORDER));
            if (!values.isEmpty()) target.put(key, values);
        } catch (SQLException error) { warnings.add("No se pudo leer la clave primaria de " + table + ": " + error.getMessage()); }
    }

    private static void readForeignKeys(DatabaseMetaData metadata, String catalog, String schema, String table,
                                        String key, Map<String, List<ForeignKey>> target, List<String> warnings,
                                        boolean qualifyForeignSchema) {
        try (ResultSet rows = metadata.getImportedKeys(catalog, schema, table)) {
            List<ForeignKey> values = new ArrayList<>();
            while (rows.next()) {
                String parent = optional(rows, "PKTABLE_NAME");
                if (qualifyForeignSchema) {
                    String parentSchema = optional(rows, "PKTABLE_SCHEM");
                    if (!parentSchema.isBlank() && !parentSchema.equals(schema)) parent = parentSchema + "." + parent;
                }
                values.add(new ForeignKey(optional(rows, "FK_NAME"), table,
                        optional(rows, "FKCOLUMN_NAME"), parent, optional(rows, "PKCOLUMN_NAME"),
                        number(rows, "KEY_SEQ"), shortNumber(rows, "UPDATE_RULE"), shortNumber(rows, "DELETE_RULE")));
            }
            values.sort(java.util.Comparator.comparing(ForeignKey::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparingInt(ForeignKey::sequence));
            if (!values.isEmpty()) target.put(key, values);
        } catch (SQLException error) { warnings.add("No se pudieron leer las claves foráneas de " + table + ": " + error.getMessage()); }
    }

    private static void readIndexes(DatabaseMetaData metadata, String catalog, String schema, String table,
                                    String key, Map<String, List<Index>> target, List<String> warnings) {
        try (ResultSet rows = metadata.getIndexInfo(catalog, schema, table, false, false)) {
            List<Index> values = new ArrayList<>();
            while (rows.next()) {
                String column = optional(rows, "COLUMN_NAME");
                String name = optional(rows, "INDEX_NAME");
                if (column.isBlank() || name.isBlank()) continue;
                values.add(new Index(name, table, column, number(rows, "ORDINAL_POSITION"),
                        !booleanNumber(rows, "NON_UNIQUE"), "PRIMARY".equalsIgnoreCase(name)));
            }
            values.sort(java.util.Comparator.comparing(Index::name, String.CASE_INSENSITIVE_ORDER).thenComparingInt(Index::sequence));
            if (!values.isEmpty()) target.put(key, values);
        } catch (SQLException error) { warnings.add("No se pudieron leer los índices de " + table + ": " + error.getMessage()); }
    }

    private static EngineIdentity identity(JdbcSession session, DatabaseType type,
                                           List<String> warnings) {
        Connection connection = session.connection();
        try {
            DatabaseMetaData metadata = connection.getMetaData();
            String product = optional(metadata.getDatabaseProductName());
            String productVersion = optional(metadata.getDatabaseProductVersion());
            boolean readOnly = safeReadOnly(connection, warnings);
            Map<String, String> evidence = new LinkedHashMap<>();
            evidence.put("jdbc.catalog", "GRANTED");
            evidence.put("jdbc.columns", "GRANTED");
            evidence.put("session.readOnly", Boolean.toString(readOnly));
            evidence.put("write.probe", "NOT_EXECUTED");
            PermissionState write = readOnly ? PermissionState.DENIED : PermissionState.UNKNOWN;
            PermissionSnapshot permissions = new PermissionSnapshot(PermissionState.GRANTED,
                    PermissionState.GRANTED, write, evidence);
            String edition = detectEdition(type, productVersion);
            if (type == DatabaseType.SQLSERVER) edition = sqlServerEdition(connection, edition, warnings);
            return new EngineIdentity(type, product, productVersion, edition,
                    optional(metadata.getDriverName()), optional(metadata.getDriverVersion()),
                    optional(metadata.getUserName()), readOnly, permissions);
        } catch (SQLException error) {
            warnings.add("No se pudo leer la identidad completa del motor: " + error.getMessage());
            return new EngineIdentity(type, "", "", "", "", "", "", safeReadOnly(connection, warnings),
                    PermissionSnapshot.unknown());
        }
    }

    private static String detectEdition(DatabaseType type, String version) {
        if (version == null || version.isBlank()) return "";
        String lower = version.toLowerCase(Locale.ROOT);
        if (type == DatabaseType.SQLSERVER) {
            for (String candidate : List.of("enterprise", "standard", "developer", "express", "web", "evaluation", "azure"))
                if (lower.contains(candidate)) return candidate.substring(0, 1).toUpperCase(Locale.ROOT) + candidate.substring(1);
        }
        return "";
    }

    /** SQL Server's JDBC product version normally omits the edition. */
    static String sqlServerEditionQuery() {
        return "SELECT CAST(SERVERPROPERTY('Edition') AS nvarchar(128))";
    }

    static String sqlServerEdition(Connection connection, String fallback, List<String> warnings) {
        try {
            synchronized (connection) {
                try (java.sql.PreparedStatement statement = connection.prepareStatement(sqlServerEditionQuery());
                     ResultSet rows = statement.executeQuery()) {
                    if (rows.next()) {
                        String edition = optional(rows.getString(1));
                        if (!edition.isBlank()) return edition;
                    }
                }
            }
        } catch (SQLException error) {
            warnings.add("No se pudo determinar la edición de SQL Server: " + error.getMessage());
        } catch (RuntimeException | AssertionError ignored) {
            // Some proxies and restricted drivers expose only JDBC metadata.
        }
        return fallback;
    }

    private static boolean safeReadOnly(Connection connection, List<String> warnings) {
        try { return connection.isReadOnly(); }
        catch (SQLException error) { warnings.add("No se pudo determinar si la conexión es de solo lectura."); return false; }
    }

    private static EnumSet<Capability> capabilities(SchemaMetadataReader.SchemaDef schema, Relations relations,
                                                    List<NativeObject> nativeObjects, List<Dependency> dependencies) {
        EnumSet<Capability> result = EnumSet.noneOf(Capability.class);
        boolean hasTables = schema.objects().values().stream().anyMatch(object -> "TABLE".equals(object.type()));
        boolean hasViews = schema.objects().values().stream().anyMatch(object -> "VIEW".equals(object.type()));
        if (hasTables) result.add(Capability.TABLES);
        if (hasViews) result.add(Capability.VIEWS);
        if (schema.objects().values().stream().anyMatch(object -> !object.columns().isEmpty())) result.add(Capability.COLUMNS);
        if (!relations.primaryKeys().isEmpty()) result.add(Capability.PRIMARY_KEYS);
        if (!relations.foreignKeys().isEmpty()) result.add(Capability.FOREIGN_KEYS);
        if (!relations.indexes().isEmpty()) result.add(Capability.INDEXES);
        for (NativeObject object : nativeObjects) {
            switch (object.type().toUpperCase(Locale.ROOT)) {
                case "PROCEDURE" -> result.add(Capability.PROCEDURES);
                case "FUNCTION" -> result.add(Capability.FUNCTIONS);
                case "TRIGGER" -> result.add(Capability.TRIGGERS);
                case "EVENT" -> result.add(Capability.EVENTS);
                case "SEQUENCE" -> result.add(Capability.SEQUENCES);
                case "PARTITION" -> result.add(Capability.PARTITIONS);
                case "MATERIALIZED_VIEW" -> result.add(Capability.MATERIALIZED_VIEWS);
                case "TYPE" -> result.add(Capability.TYPES);
                case "DOMAIN" -> result.add(Capability.DOMAINS);
                case "EXTENSION" -> result.add(Capability.EXTENSIONS);
                case "FOREIGN_TABLE" -> result.add(Capability.FOREIGN_TABLES);
                case "PACKAGE" -> result.add(Capability.PACKAGES);
                case "SYNONYM" -> result.add(Capability.SYNONYMS);
                case "JOB" -> result.add(Capability.JOBS);
                case "SCHEMA" -> result.add(Capability.SCHEMAS);
                default -> { }
            }
        }
        // Programmatic capabilities are observed only when the catalog reader
        // returned evidence for that object type. The engine support matrix is
        // exposed separately through Snapshot.supportedCapabilities().
        for (Dependency dependency : dependencies) {
            switch (dependency.sourceType().toUpperCase(Locale.ROOT)) {
                case "PROCEDURE", "PROCEDURE_OR_FUNCTION" -> result.add(Capability.PROCEDURES);
                case "FUNCTION" -> result.add(Capability.FUNCTIONS);
                case "TRIGGER" -> result.add(Capability.TRIGGERS);
                case "EVENT" -> result.add(Capability.EVENTS);
                case "SEQUENCE" -> result.add(Capability.SEQUENCES);
                default -> { }
            }
        }
        return result;
    }

    /** Returns engine-level possibilities without claiming that this snapshot inspected them. */
    public static Set<Capability> supportedCapabilities(DatabaseType type) {
        EnumSet<Capability> result = EnumSet.noneOf(Capability.class);
        if (type == null) return Collections.unmodifiableSet(result);
        switch (type) {
            case MYSQL, MARIADB -> result.addAll(EnumSet.of(Capability.PROCEDURES, Capability.FUNCTIONS,
                    Capability.TRIGGERS, Capability.EVENTS, Capability.PARTITIONS));
            case SQLSERVER -> result.addAll(EnumSet.of(Capability.PROCEDURES, Capability.FUNCTIONS,
                    Capability.TRIGGERS, Capability.EVENTS, Capability.SCHEMAS));
            case POSTGRESQL -> result.addAll(EnumSet.of(Capability.PROCEDURES, Capability.FUNCTIONS,
                    Capability.TRIGGERS, Capability.SEQUENCES, Capability.MATERIALIZED_VIEWS,
                    Capability.PARTITIONS, Capability.TYPES, Capability.DOMAINS, Capability.EXTENSIONS, Capability.FOREIGN_TABLES,
                    Capability.SCHEMAS));
            case ORACLE -> result.addAll(EnumSet.of(Capability.PROCEDURES, Capability.FUNCTIONS,
                    Capability.TRIGGERS, Capability.SEQUENCES, Capability.MATERIALIZED_VIEWS,
                    Capability.PARTITIONS, Capability.TYPES, Capability.PACKAGES, Capability.SYNONYMS, Capability.JOBS, Capability.SCHEMAS));
            case SQLITE -> result.add(Capability.TRIGGERS);
            default -> { }
        }
        return Collections.unmodifiableSet(result);
    }

    private static String fingerprint(String database, DatabaseType type, SchemaMetadataReader.SchemaDef schema,
                                      Relations relations, List<NativeObject> nativeObjects, List<Dependency> dependencies,
                                      boolean relationsComplete) {
        StringBuilder normalized = new StringBuilder(type.name()).append('|').append(database.toLowerCase(Locale.ROOT))
                .append("|relations=").append(relationsComplete ? "complete" : "partial");
        schema.objects().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            SchemaMetadataReader.DbObject object = entry.getValue();
            normalized.append('|').append(entry.getKey()).append(':').append(object.type());
            object.columns().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(column ->
                    normalized.append('|').append(column.getKey()).append('=').append(column.getValue().normalized()));
        });
        relations.primaryKeys().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                entry.getValue().forEach(value -> normalized.append("|pk:").append(entry.getKey()).append(':')
                        .append(value.name()).append(':').append(value.sequence()).append(':').append(value.column())));
        relations.foreignKeys().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                entry.getValue().forEach(value -> normalized.append("|fk:").append(entry.getKey()).append(':')
                        .append(value.name()).append(':').append(value.sequence()).append(':').append(value.column())
                        .append("->").append(value.referencedTable()).append('.').append(value.referencedColumn())));
        relations.indexes().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                entry.getValue().forEach(value -> normalized.append("|idx:").append(entry.getKey()).append(':')
                        .append(value.name()).append(':').append(value.sequence()).append(':').append(value.column())
                        .append(':').append(value.unique())));
        nativeObjects.stream().sorted(java.util.Comparator.comparing(NativeObject::type)
                .thenComparing(NativeObject::schema, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(NativeObject::name, String.CASE_INSENSITIVE_ORDER)).forEach(value ->
                normalized.append("|native:").append(value.type()).append(':').append(value.catalog())
                        .append(':').append(value.schema()).append(':').append(value.name()).append(':').append(value.detail()));
        dependencies.stream().sorted(java.util.Comparator.comparing(Dependency::source, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Dependency::target, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Dependency::kind, String.CASE_INSENSITIVE_ORDER)).forEach(value ->
                normalized.append("|dep:").append(value.sourceType()).append(':').append(value.source())
                        .append("->").append(value.targetType()).append(':').append(value.target())
                        .append(':').append(value.kind()).append(':').append(value.detail()));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format(Locale.ROOT, "%02x", value));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 no está disponible", impossible);
        }
    }

    private static String objectFingerprint(SchemaMetadataReader.DbObject object, Relations relations) {
        String key = SchemaMetadataReader.key(object.type(), object.name());
        StringBuilder normalized = new StringBuilder(object.type()).append('|').append(object.name().toLowerCase(Locale.ROOT));
        object.columns().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                normalized.append('|').append(entry.getKey()).append('=').append(entry.getValue().normalized()));
        relations.primaryKeys().getOrDefault(key, List.of()).stream()
                .sorted(java.util.Comparator.comparingInt(PrimaryKey::sequence).thenComparing(PrimaryKey::column, String.CASE_INSENSITIVE_ORDER))
                .forEach(value -> normalized.append("|pk:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column()));
        relations.foreignKeys().getOrDefault(key, List.of()).stream()
                .sorted(java.util.Comparator.comparing(ForeignKey::name, String.CASE_INSENSITIVE_ORDER).thenComparingInt(ForeignKey::sequence))
                .forEach(value -> normalized.append("|fk:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column())
                        .append("->").append(value.referencedTable()).append('.').append(value.referencedColumn()));
        relations.indexes().getOrDefault(key, List.of()).stream()
                .sorted(java.util.Comparator.comparing(Index::name, String.CASE_INSENSITIVE_ORDER).thenComparingInt(Index::sequence))
                .forEach(value -> normalized.append("|idx:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column()).append(':').append(value.unique()));
        return sha256(normalized.toString());
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte item : digest) hex.append(String.format(Locale.ROOT, "%02x", item));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 no está disponible", impossible);
        }
    }

    private static String optional(String value) { return value == null ? "" : value.trim(); }

    private static String optional(ResultSet rows, String column) {
        try { return optional(rows.getString(column)); } catch (SQLException ignored) { return ""; }
    }

    private static int number(ResultSet rows, String column) {
        try { return rows.getInt(column); } catch (SQLException ignored) { return 0; }
    }

    private static short shortNumber(ResultSet rows, String column) {
        try { return rows.getShort(column); } catch (SQLException ignored) { return 0; }
    }

    private static boolean booleanNumber(ResultSet rows, String column) {
        try { return rows.getBoolean(column); } catch (SQLException ignored) { return false; }
    }
}
