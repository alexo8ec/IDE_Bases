package com.nexodb.db;

import java.net.*;
import javax.net.ssl.SSLContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Reflection bridge to the official MongoDB Sync Driver jars selected by the user. */
public final class MongoNativeClient implements AutoCloseable {
    public record CatalogEntry(String database, List<String> collections) {
        public CatalogEntry {
            database = Objects.requireNonNullElse(database, "");
            collections = List.copyOf(Objects.requireNonNullElse(collections, List.of()));
        }
    }

    public record Explanation(String json, List<String> stages, Long returned, Long documentsExamined, Long keysExamined) {
        public Explanation { stages = List.copyOf(stages); }
    }

    private static final int MAX_DATABASES = 500;
    private static final int MAX_COLLECTIONS = 5_000;
    private static final int MAX_DOCUMENTS = 1_000;
    private static final int MAX_PREVIEW_CHARS = 2_000_000;
    private static final int QUERY_TIMEOUT_SECONDS = 8;
    private static final ClassValue<List<Method>> API_METHODS = new ClassValue<>() {
        @Override protected List<Method> computeValue(Class<?> type) { return publicMethods(type); }
    };
    private final URLClassLoader loader;
    private final Object client;
    private final AtomicBoolean closed = new AtomicBoolean();

    public MongoNativeClient(Path driverFolder, String uri) throws Exception {
        this(driverFolder, uri, null);
    }

    public MongoNativeClient(Path driverFolder, String uri, SSLContext authority) throws Exception {
        if (driverFolder == null || !Files.isDirectory(driverFolder)) {
            throw new IllegalArgumentException("Selecciona la carpeta que contiene mongodb-driver-sync, mongodb-driver-core y bson.");
        }
        if (uri == null || uri.isBlank()) throw new IllegalArgumentException("Indica una URI de MongoDB.");
        List<URL> urls;
        try (var files = Files.list(driverFolder)) {
            urls = files.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted().map(MongoNativeClient::toUrl).toList();
        }
        if (urls.isEmpty()) throw new IllegalArgumentException("La carpeta del controlador MongoDB no contiene archivos JAR.");
        loader = new URLClassLoader(urls.toArray(URL[]::new), MongoNativeClient.class.getClassLoader());
        try {
            Class<?> clients = mongoClass("com.mongodb.client.MongoClients");
            if (authority == null) {
                client = clients.getMethod("create", String.class).invoke(null, uri);
            } else {
                Class<?> settings = mongoClass("com.mongodb.MongoClientSettings");
                client = clients.getMethod("create", settings).invoke(null, tlsSettings(settings, uri, authority));
            }
        } catch (Exception | LinkageError error) {
            try { loader.close(); } catch (java.io.IOException closeFailure) { error.addSuppressed(closeFailure); }
            throw error;
        }
    }

    private Class<?> mongoClass(String name) throws ClassNotFoundException {
        return Class.forName(name, true, loader);
    }

    private Object tlsSettings(Class<?> settings, String uri, SSLContext context) throws Exception {
        Class<?> connectionString = mongoClass("com.mongodb.ConnectionString");
        Class<?> sslBuilder = mongoClass("com.mongodb.connection.SslSettings$Builder");
        Class<?> block = mongoClass("com.mongodb.Block");
        Method enable = sslBuilder.getMethod("enabled", boolean.class);
        Method validateName = sslBuilder.getMethod("invalidHostNameAllowed", boolean.class);
        Method configureContext = sslBuilder.getMethod("context", SSLContext.class);
        Object setTls = Proxy.newProxyInstance(loader, new Class<?>[]{block}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "apply" -> {
                    enable.invoke(args[0], true);
                    validateName.invoke(args[0], false);
                    configureContext.invoke(args[0], context);
                    return null;
                }
                case "toString" -> { return "AdisDB TLS settings"; }
                case "equals" -> { return proxy == args[0]; }
                case "hashCode" -> { return System.identityHashCode(proxy); }
                default -> throw new UnsupportedOperationException(method.getName());
            }
        });
        Object builder = settings.getMethod("builder").invoke(null);
        invoke(builder, "applyConnectionString", connectionString, connectionString.getConstructor(String.class).newInstance(uri));
        invoke(builder, "applyToSslSettings", block, setTls);
        return invoke(builder, "build");
    }

    public List<String> databases() throws Exception { return databases(MAX_DATABASES, () -> false); }

    public List<String> databases(int maximum, BooleanSupplier cancelled) throws Exception {
        return strings(invoke(client, "listDatabaseNames"), maximum, cancelled);
    }

    public List<String> collections(String database) throws Exception { return collections(database, MAX_COLLECTIONS, () -> false); }

    public List<String> collections(String database, int maximum, BooleanSupplier cancelled) throws Exception {
        String name = requireName(database, "base");
        Object db = invoke(client, "getDatabase", String.class, name);
        return strings(invoke(db, "listCollectionNames"), maximum, cancelled);
    }

    /** Deletes every document while retaining the collection and its indexes. */
    public long emptyCollection(String database, String collection) throws Exception {
        Object writable = writableCollection(database, collection);
        Class<?> collectionType = Class.forName("com.mongodb.client.MongoCollection", true, loader);
        Class<?> bson = Class.forName("org.bson.conversions.Bson", true, loader);
        Object result = collectionType.getMethod("deleteMany", bson).invoke(writable, parseDocument("{}", "filtro"));
        Class<?> resultType = Class.forName("com.mongodb.client.result.DeleteResult", true, loader);
        return (Long) resultType.getMethod("getDeletedCount").invoke(result);
    }

    public void dropCollection(String database, String collection) throws Exception {
        Object writable = writableCollection(database, collection);
        Class.forName("com.mongodb.client.MongoCollection", true, loader).getMethod("drop").invoke(writable);
    }

    private Object writableCollection(String database, String collection) throws Exception {
        if (database == null || database.isBlank() || collection == null || collection.isBlank()) {
            throw new IllegalArgumentException("Indica la base y la colección de MongoDB.");
        }
        Class<?> clientType = Class.forName("com.mongodb.client.MongoClient", true, loader);
        Class<?> databaseType = Class.forName("com.mongodb.client.MongoDatabase", true, loader);
        Object db = clientType.getMethod("getDatabase", String.class).invoke(client, database);
        Object selected = databaseType.getMethod("getCollection", String.class).invoke(db, collection);
        Class<?> concern = Class.forName("com.mongodb.WriteConcern", true, loader);
        Class<?> collectionType = Class.forName("com.mongodb.client.MongoCollection", true, loader);
        return collectionType.getMethod("withWriteConcern", concern).invoke(selected, concern.getField("ACKNOWLEDGED").get(null));
    }

    public String documentForReview(String database, String collection, String idJson,
                                    BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        var arrayType = Class.forName("org.bson.BsonArray", true, loader);
        Object array = arrayType.getMethod("parse", String.class).invoke(null, "[" + idJson + "]");
        List<?> ids = (List<?>) invoke(array, "getValues");
        if (ids.size() != 1) throw new IllegalArgumentException("Indica un único valor JSON para _id.");
        Object selected = reviewCollection(database, collection);
        String document = currentReview(selected, bsonValueJson(ids.get(0)));
        checkCancelled(cancelled);
        if (document == null) throw new IllegalArgumentException("No se encontró el documento con ese _id.");
        return document;
    }

    private String currentReview(Object collection, String idJson) throws Exception {
        Object filter = parseBsonDocument("{\"_id\":{\"$eq\":" + idJson + "}}");
        Object cursor = invokeCompatible(collection, "find", filter);
        cursor = invokeCompatible(cursor, "collation", binaryCollation());
        cursor = invokeCompatible(cursor, "maxTime", (long) QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Object document = invoke(cursor, "first");
        return document == null ? null : reviewJson(document);
    }

    /** Replaces a single reviewed document if the server still matches the snapshot. */
    public boolean replaceReviewed(String database, String collection, String original, String edited) throws Exception {
        Object before = parseBsonDocument(original);
        Object after = parseBsonDocument(edited);
        Object id = asMap(before).get("_id");
        if (id == null || !id.equals(asMap(after).get("_id"))) {
            throw new IllegalArgumentException("Conserva el valor y el tipo BSON de _id.");
        }
        String idJson = bsonValueJson(id);
        Object selected = reviewCollection(database, collection);
        if (!original.equals(currentReview(selected, idJson))) return false;
        Object filter = parseBsonDocument("{\"_id\":{\"$eq\":" + idJson
                + "},\"$expr\":{\"$eq\":[\"$$ROOT\",{\"$literal\":" + original + "}]}}");
        Class<?> optionsType = Class.forName("com.mongodb.client.model.ReplaceOptions", true, loader);
        Object options = optionsType.getConstructor().newInstance();
        invokeCompatible(options, "collation", binaryCollation());
        Object result = invokeCompatible(selected, "replaceOne", filter, after, options);
        Class<?> resultType = Class.forName("com.mongodb.client.result.UpdateResult", true, loader);
        return (Long) resultType.getMethod("getMatchedCount").invoke(result) == 1;
    }

    private Object reviewCollection(String database, String collection) throws Exception {
        Class<?> document = Class.forName("org.bson.BsonDocument", true, loader);
        return invoke(writableCollection(database, collection), "withDocumentClass", Class.class, document);
    }

    private Object binaryCollation() throws Exception {
        Class<?> type = Class.forName("com.mongodb.client.model.Collation", true, loader);
        Object builder = type.getMethod("builder").invoke(null);
        return invoke(invokeCompatible(builder, "locale", "simple"), "build");
    }

    private Object parseBsonDocument(String json) throws Exception {
        if (json == null || json.length() > MAX_PREVIEW_CHARS || !json.strip().endsWith("}")) {
            throw new IllegalArgumentException("El documento JSON excede el tamaño de revisión o está incompleto.");
        }
        return Class.forName("org.bson.BsonDocument", true, loader).getMethod("parse", String.class).invoke(null, json);
    }

    private String bsonValueJson(Object value) throws Exception {
        Class<?> type = Class.forName("org.bson.BsonDocument", true, loader);
        Class<?> bsonValue = Class.forName("org.bson.BsonValue", true, loader);
        Object wrapper = type.getConstructor(String.class, bsonValue).newInstance("value", value);
        String json = reviewJson(wrapper);
        return json.substring(json.indexOf(':') + 1, json.lastIndexOf('}')).strip();
    }

    private String reviewJson(Object document) throws Exception {
        Class<?> settingsType = Class.forName("org.bson.json.JsonWriterSettings", true, loader);
        Class<?> mode = Class.forName("org.bson.json.JsonMode", true, loader);
        Object builder = settingsType.getMethod("builder").invoke(null);
        invokeCompatible(builder, "outputMode", mode.getField("EXTENDED").get(null));
        var settings = invoke(invokeCompatible(builder, "indent", true), "build");
        String json = Objects.toString(invoke(document, "toJson", settingsType, settings), "{}");
        if (json.length() > MAX_PREVIEW_CHARS) throw new IllegalArgumentException("El documento supera el límite de revisión.");
        return json;
    }

    public List<String> find(String database, String collection, int limit) throws Exception {
        return find(database, collection, "{}", "{}", "{}", 0, limit, () -> false);
    }

    public List<String> find(String database, String collection, int limit, BooleanSupplier cancelled) throws Exception {
        return find(database, collection, "{}", "{}", "{}", 0, limit, cancelled);
    }

    /**
     * Reads documents through the native driver using MQL filter, projection
     * and sort documents. JSON is parsed by BSON itself, so Extended JSON
     * values such as ObjectId and dates are preserved by the driver.
     */
    public List<String> find(String database, String collection, String filterJson,
                             String projectionJson, String sortJson, int skip, int limit,
                             BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        return documents(findIterable(database, collection, filterJson, projectionJson, sortJson, skip, limit), cancelled);
    }

    public Explanation explainFind(String database, String collection, String filterJson,
                                   String projectionJson, String sortJson, int skip, int limit,
                                   boolean executionStats, BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        Object operation = findIterable(database, collection, filterJson, projectionJson, sortJson, skip, limit);
        Class<?> verbosity = Class.forName("com.mongodb.ExplainVerbosity", true, loader);
        Object mode = verbosity.getField(executionStats ? "EXECUTION_STATS" : "QUERY_PLANNER").get(null);
        Object plan = invokeCompatible(operation, "explain", mode);
        checkCancelled(cancelled);
        Class<?> settingsType = Class.forName("org.bson.json.JsonWriterSettings", true, loader);
        Object builder = settingsType.getMethod("builder").invoke(null);
        var settings = invoke(invokeCompatible(builder, "indent", true), "build");
        String json = Objects.toString(invoke(plan, "toJson", settingsType, settings), "{}");
        if (json.length() > MAX_PREVIEW_CHARS) throw new IllegalArgumentException("El plan supera el límite de la vista previa.");
        Map<?, ?> report = asMap(plan);
        var stages = new LinkedHashSet<String>();
        collectStages(asMap(report.get("queryPlanner")).get("winningPlan"), stages, 0);
        Map<?, ?> counters = asMap(report.get("executionStats"));
        return new Explanation(json, List.copyOf(stages), metric(counters, "nReturned"), metric(counters, "totalDocsExamined"),
                metric(counters, "totalKeysExamined"));
    }

    private static Map<?, ?> asMap(Object object) {
        return object instanceof Map<?, ?> values ? values : Map.of();
    }

    private static Long metric(Map<?, ?> statistics, String name) {
        return statistics.get(name) instanceof Number value ? value.longValue() : null;
    }

    private static void collectStages(Object node, Set<String> stages, int depth) {
        if (depth >= 16 || stages.size() >= 10) return;
        if (node instanceof Map<?, ?> values) {
            if (values.get("stage") instanceof String name) stages.add(name);
            for (var key : List.of("queryPlan", "inputStage", "inputStages", "outerStage", "innerStage", "shards", "winningPlan")) {
                collectStages(values.get(key), stages, depth + 1);
            }
        } else if (node instanceof List<?> values) {
            for (Object item : values) collectStages(item, stages, depth + 1);
        }
    }

    private Object findIterable(String database, String collection, String filterJson,
                                String projectionJson, String sortJson, int skip, int limit) throws Exception {
        String dbName = requireName(database, "base");
        String collectionName = requireName(collection, "colección");
        if (skip < 0) throw new IllegalArgumentException("El desplazamiento no puede ser negativo.");
        Object db = invoke(client, "getDatabase", String.class, dbName);
        Object coll = invoke(db, "getCollection", String.class, collectionName);
        Object filter = parseDocument(filterJson, "filtro");
        Object projection = parseOptionalDocument(projectionJson, "proyección");
        Object sort = parseOptionalDocument(sortJson, "ordenamiento");
        Object iterable = invokeCompatible(coll, "find", filter);
        if (projection != null) iterable = invokeCompatible(iterable, "projection", projection);
        if (sort != null) iterable = invokeCompatible(iterable, "sort", sort);
        if (skip > 0) iterable = invokeCompatible(iterable, "skip", skip);
        Object limited = invokeCompatible(iterable, "limit", clampLimit(limit, MAX_DOCUMENTS));
        return invokeCompatible(limited, "maxTime", (long) QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Executes a bounded aggregation pipeline supplied as a BSON JSON array. */
    public List<String> aggregate(String database, String collection, String pipelineJson,
                                  int limit, BooleanSupplier cancelled) throws Exception {
        String dbName = requireName(database, "base");
        String collectionName = requireName(collection, "colección");
        checkCancelled(cancelled);
        List<Object> pipeline = new ArrayList<>(parsePipeline(pipelineJson));
        for (Object stage : pipeline) {
            if (!(stage instanceof Map<?, ?> document) || document.size() != 1) {
                throw new IllegalArgumentException("Cada etapa de agregación debe contener un operador.");
            }
            if (document.containsKey("$out") || document.containsKey("$merge")) {
                throw new IllegalArgumentException("Las etapas $out y $merge escriben en otra colección.");
            }
        }
        pipeline.add(parseDocument("{\"$limit\":" + clampLimit(limit, MAX_DOCUMENTS) + "}", "límite"));
        Object db = invoke(client, "getDatabase", String.class, dbName);
        Object coll = invoke(db, "getCollection", String.class, collectionName);
        Object iterable = invokeCompatible(coll, "aggregate", pipeline);
        return documents(invokeCompatible(iterable, "maxTime", (long) QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS), cancelled);
    }

    private static List<String> documents(Object operation, BooleanSupplier cancelled) throws Exception {
        List<String> rows = new ArrayList<>();
        int length = 0;
        checkCancelled(cancelled);
        Object cursor = invoke(operation, "iterator");
        if (!(cursor instanceof Iterator<?> files) || !(cursor instanceof AutoCloseable handle)) {
            throw new IllegalStateException("El controlador MongoDB no devolvió un cursor de documentos.");
        }
        try (handle) {
            while (files.hasNext()) {
                checkCancelled(cancelled);
                String json = Objects.toString(invoke(files.next(), "toJson"), "{}");
                length += json.length();
                if (length > MAX_PREVIEW_CHARS) {
                    throw new IllegalArgumentException("La vista previa de documentos supera el límite. Reduce las filas o los campos.");
                }
                rows.add(json);
            }
        }
        return List.copyOf(rows);
    }

    /** Returns index definitions as Extended JSON without downloading documents. */
    public List<String> indexes(String database, String collection, int maximum,
                                BooleanSupplier cancelled) throws Exception {
        String dbName = requireName(database, "base");
        String collectionName = requireName(collection, "colección");
        Object db = invoke(client, "getDatabase", String.class, dbName);
        Object coll = invoke(db, "getCollection", String.class, collectionName);
        List<String> result = new ArrayList<>();
        for (Object document : iterable(invoke(coll, "listIndexes"))) {
            checkCancelled(cancelled);
            if (result.size() >= clampLimit(maximum, MAX_COLLECTIONS)) break;
            result.add(Objects.toString(invoke(document, "toJson"), "{}"));
        }
        return List.copyOf(result);
    }

    /** Reads a bounded structural snapshot without downloading document data. */
    public List<CatalogEntry> catalog(int maximumDatabases, int maximumCollections,
                                      BooleanSupplier cancelled) throws Exception {
        List<CatalogEntry> result = new ArrayList<>();
        for (String database : databases(maximumDatabases, cancelled)) {
            checkCancelled(cancelled);
            result.add(new CatalogEntry(database, collections(database, maximumCollections, cancelled)));
        }
        return List.copyOf(result);
    }

    public static int clampLimit(int requested, int maximum) {
        if (maximum < 1) throw new IllegalArgumentException("El límite máximo debe ser positivo.");
        return Math.max(1, Math.min(maximum, requested));
    }

    /** Builds a MongoDB URI without retaining credentials in the adapter. */
    public static String buildUri(String host, int port, String username, char[] password,
                                  String authDatabase, boolean tls) {
        String rawHost = Objects.requireNonNullElse(host, "").trim();
        if (rawHost.isBlank()) throw new IllegalArgumentException("Indica el host de MongoDB.");
        if (rawHost.matches("(?s).*[/\\\\@?#,\\s].*")) {
            throw new IllegalArgumentException("Indica un host MongoDB sin URI, credenciales ni opciones.");
        }
        String normalizedHost = rawHost.contains(":") && !rawHost.startsWith("[") ? "[" + rawHost + "]" : rawHost;
        int normalizedPort = port > 0 ? port : 27017;
        String user = Objects.requireNonNullElse(username, "").trim();
        String credentials = "";
        if (!user.isBlank()) credentials = encode(user) + ":" + encode(password == null ? "" : new String(password)) + "@";
        String auth = Objects.requireNonNullElse(authDatabase, "").trim();
        StringBuilder options = new StringBuilder();
        if (!auth.isBlank()) options.append("authSource=").append(encode(auth));
        if (tls) { if (!options.isEmpty()) options.append('&'); options.append("tls=true"); }
        if (!options.isEmpty()) options.append('&');
        options.append("serverSelectionTimeoutMS=8000&connectTimeoutMS=7000&socketTimeoutMS=12000");
        return "mongodb://" + credentials + normalizedHost + ":" + normalizedPort + "/?" + options;
    }

    private static List<String> strings(Object value, int maximum, BooleanSupplier cancelled) throws Exception {
        int limit = clampLimit(maximum, Math.max(1, maximum));
        List<String> result = new ArrayList<>();
        for (Object item : iterable(value)) {
            checkCancelled(cancelled);
            if (result.size() >= limit) break;
            String text = Objects.toString(item, "").trim();
            if (!text.isBlank()) result.add(text);
        }
        return List.copyOf(result);
    }

    private static String requireName(String value, String label) {
        String result = Objects.requireNonNullElse(value, "").trim();
        if (result.isBlank()) throw new IllegalArgumentException("Indica " + label + ".");
        return result;
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }

    private Object parseOptionalDocument(String json, String label) throws Exception {
        String value = Objects.toString(json, "").trim();
        return value.isBlank() || "{}".equals(value) ? null : parseDocument(value, label);
    }

    private Object parseDocument(String json, String label) throws Exception {
        String value = Objects.toString(json, "").trim();
        if (value.isBlank()) value = "{}";
        if (!value.startsWith("{") || !value.endsWith("}"))
            throw new IllegalArgumentException("El " + label + " debe ser un objeto JSON BSON.");
        Class<?> document = Class.forName("org.bson.Document", true, loader);
        try {
            return document.getMethod("parse", String.class).invoke(null, value);
        } catch (java.lang.reflect.InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof IllegalArgumentException invalid) throw invalid;
            throw error;
        }
    }

    private List<Object> parsePipeline(String json) throws Exception {
        String value = Objects.toString(json, "").trim();
        if (!value.startsWith("[") || !value.endsWith("]"))
            throw new IllegalArgumentException("La agregación debe ser un arreglo JSON BSON.");
        Class<?> arrayType = Class.forName("org.bson.BsonArray", true, loader);
        Object array;
        try {
            array = arrayType.getMethod("parse", String.class).invoke(null, value);
        } catch (java.lang.reflect.InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof IllegalArgumentException invalid) throw invalid;
            throw error;
        }
        List<Object> stages = new ArrayList<>();
        for (Object stage : iterable(array)) stages.add(invokeCompatible(stage, "asDocument"));
        if (stages.size() > MAX_DOCUMENTS) throw new IllegalArgumentException("La agregación supera el límite de etapas permitido.");
        return List.copyOf(stages);
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || cancelled != null && cancelled.getAsBoolean()) {
            throw new InterruptedException("Lectura de MongoDB cancelada.");
        }
    }

    private static URL toUrl(Path path) {
        try { return path.toUri().toURL(); }
        catch (MalformedURLException error) { throw new IllegalArgumentException("Controlador MongoDB inválido: " + path, error); }
    }

    private static Iterable<?> iterable(Object value) throws Exception {
        if (value instanceof Iterable<?> items) return items;
        Object iterator = invoke(value, "iterator");
        return () -> new Iterator<Object>() {
            public boolean hasNext() { try { return (Boolean) invoke(iterator, "hasNext"); } catch (Exception error) { throw new RuntimeException(error); } }
            public Object next() { try { return invoke(iterator, "next"); } catch (Exception error) { throw new RuntimeException(error); } }
        };
    }

    private static Object invoke(Object target, String name, Object... signatureAndValues) throws Exception {
        int half = signatureAndValues.length / 2;
        Class<?>[] signature = new Class<?>[half];
        Object[] values = new Object[half];
        for (int i = 0; i < half; i++) { signature[i] = (Class<?>) signatureAndValues[i * 2]; values[i] = signatureAndValues[i * 2 + 1]; }
        for (Method method : API_METHODS.get(target.getClass())) {
            if (method.getName().equals(name) && Arrays.equals(method.getParameterTypes(), signature)) {
                return call(target, method, values);
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }

    private static Object invokeCompatible(Object target, String name, Object... values) throws Exception {
        for (Method method : API_METHODS.get(target.getClass())) {
            if (!method.getName().equals(name) || method.getParameterCount() != values.length) continue;
            Class<?>[] parameters = method.getParameterTypes();
            boolean compatible = true;
            for (int i = 0; i < values.length; i++) {
                Object value = values[i];
                if (value == null) continue;
                Class<?> parameter = wrap(parameters[i]);
                if (!parameter.isAssignableFrom(value.getClass())) { compatible = false; break; }
            }
            if (!compatible) continue;
            return call(target, method, values);
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }

    private static Object call(Object target, Method method, Object[] values) throws Exception {
        try {
            return method.invoke(target, values);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception failure) throw failure;
            throw error;
        }
    }

    private static List<Method> publicMethods(Class<?> implementation) {
        // FindIterable and AggregateIterable have non-public implementation classes in the driver.
        var methods = new LinkedHashSet<Method>();
        var examined = new HashSet<Class<?>>();
        var types = new ArrayDeque<Class<?>>();
        types.add(implementation);
        while (!types.isEmpty()) {
            Class<?> type = types.removeFirst();
            if (!examined.add(type)) continue;
            if (Modifier.isPublic(type.getModifiers())) {
                for (Method method : type.getMethods()) {
                    if (Modifier.isPublic(method.getDeclaringClass().getModifiers())) methods.add(method);
                }
            }
            Collections.addAll(types, type.getInterfaces());
            if (type.getSuperclass() != null) types.add(type.getSuperclass());
        }
        return List.copyOf(methods);
    }

    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == boolean.class) return Boolean.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        if (type == char.class) return Character.class;
        return type;
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            invoke(client, "close");
        } catch (Exception ignored) {
        } finally {
            // An initial hello can still be waiting for its socket timeout after client.close().
            URLClassLoader driverLoader = loader;
            CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS).execute(() -> {
                try { driverLoader.close(); } catch (java.io.IOException ignored) { }
            });
        }
    }
}
