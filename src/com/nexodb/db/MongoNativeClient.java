package com.nexodb.db;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Reflection bridge to the official MongoDB Sync Driver jars selected by the user. */
public final class MongoNativeClient implements AutoCloseable {
    public record CatalogEntry(String database, List<String> collections) {
        public CatalogEntry {
            database = Objects.requireNonNullElse(database, "");
            collections = List.copyOf(Objects.requireNonNullElse(collections, List.of()));
        }
    }

    private static final int MAX_DATABASES = 500;
    private static final int MAX_COLLECTIONS = 5_000;
    private static final int MAX_DOCUMENTS = 1_000;
    private final URLClassLoader loader;
    private final Object client;

    public MongoNativeClient(Path driverFolder, String uri) throws Exception {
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
        Class<?> clients = Class.forName("com.mongodb.client.MongoClients", true, loader);
        client = clients.getMethod("create", String.class).invoke(null, uri);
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
        List<String> rows = new ArrayList<>();
        for (Object document : iterable(limited)) {
            checkCancelled(cancelled);
            rows.add(Objects.toString(invoke(document, "toJson"), "{}"));
        }
        return List.copyOf(rows);
    }

    /** Executes a bounded aggregation pipeline supplied as a BSON JSON array. */
    public List<String> aggregate(String database, String collection, String pipelineJson,
                                  int limit, BooleanSupplier cancelled) throws Exception {
        String dbName = requireName(database, "base");
        String collectionName = requireName(collection, "colección");
        List<Object> pipeline = parsePipeline(pipelineJson);
        Object db = invoke(client, "getDatabase", String.class, dbName);
        Object coll = invoke(db, "getCollection", String.class, collectionName);
        Object iterable = invokeCompatible(coll, "aggregate", pipeline);
        Object limited = invokeCompatible(iterable, "limit", clampLimit(limit, MAX_DOCUMENTS));
        List<String> rows = new ArrayList<>();
        for (Object document : iterable(limited)) {
            checkCancelled(cancelled);
            rows.add(Objects.toString(invoke(document, "toJson"), "{}"));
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
        String normalizedHost = rawHost.contains(":") && !rawHost.startsWith("[") ? "[" + rawHost + "]" : rawHost;
        int normalizedPort = port > 0 ? port : 27017;
        String user = Objects.requireNonNullElse(username, "").trim();
        String credentials = "";
        if (!user.isBlank()) credentials = encode(user) + ":" + encode(password == null ? "" : new String(password)) + "@";
        String auth = Objects.requireNonNullElse(authDatabase, "").trim();
        StringBuilder options = new StringBuilder();
        if (!auth.isBlank()) options.append("authSource=").append(encode(auth));
        if (tls) { if (!options.isEmpty()) options.append('&'); options.append("tls=true"); }
        return "mongodb://" + credentials + normalizedHost + ":" + normalizedPort + "/"
                + (options.isEmpty() ? "" : "?" + options);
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
        try { return target.getClass().getMethod(name, signature).invoke(target, values); }
        catch (java.lang.reflect.InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception ex) throw ex;
            throw error;
        }
    }

    private static Object invokeCompatible(Object target, String name, Object... values) throws Exception {
        for (java.lang.reflect.Method method : target.getClass().getMethods()) {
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
            try { return method.invoke(target, values); }
            catch (java.lang.reflect.InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (cause instanceof Exception ex) throw ex;
                throw error;
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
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
        try { invoke(client, "close"); } catch (Exception ignored) { }
        try { loader.close(); } catch (Exception ignored) { }
    }
}
