package com.nexodb.db;

import com.mongodb.MongoCommandException;
import com.mongodb.MongoSocketReadException;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.nexodb.ui.NativeMongoExplainWindowTest;
import org.bson.Document;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

public final class NativeMongoExplainTest {
    private static final String DATABASE = "adisdb_fixture";
    private static final String COLLECTION = "measurements";
    private static final String ADMIN = "qa_owner";
    private static final String READER = "qa_reader";

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[2]).toRealPath();
        if (!data.getParent().getFileName().toString().startsWith("adisdb-mongo-native-")) {
            throw new IllegalArgumentException("An isolated MongoDB fixture is required");
        }
        int port = Integer.parseInt(args[1]);
        var drivers = Path.of(args[3]).toRealPath();
        String secret = System.getenv("ADISDB_MONGO_QA_SECRET");
        if (secret == null || !secret.matches("[0-9a-f]{32}")) throw new AssertionError("Missing fixture credentials");
        String local = "mongodb://127.0.0.1:" + port + "/?serverSelectionTimeoutMS=3500";
        switch (args[0]) {
            case "seed" -> seed(local, data, secret);
            case "baseline", "verify" -> verify(drivers, port, data, secret, args[0].equals("baseline"));
            default -> throw new IllegalArgumentException("Unknown fixture phase");
        }
    }

    private static void seed(String uri, Path data, String secret) throws Exception {
        try (var client = MongoClients.create(uri)) {
            var admin = client.getDatabase("admin");
            assertFixture(admin, data);
            var store = client.getDatabase(DATABASE);
            store.getCollection(COLLECTION).insertMany(IntStream.rangeClosed(1, 1000)
                    .mapToObj(value -> new Document("reference", value).append("restricted", "fixture-only")).toList());
            admin.runCommand(new Document("createUser", ADMIN).append("pwd", secret).append("roles", List.of("root")));
            store.runCommand(new Document("createUser", READER).append("pwd", secret).append("roles", List.of("read")));
            stop(admin);
        }
    }

    private static void verify(Path drivers, int port, Path data, String secret, boolean baseline) throws Exception {
        String adminUrl = uri(port, ADMIN, secret, "admin");
        String readUrl = uri(port, READER, secret, DATABASE);
        try (var rawAdmin = MongoClients.create(adminUrl);
             var read = new MongoNativeClient(drivers, readUrl)) {
            var admin = rawAdmin.getDatabase("admin");
            assertFixture(admin, data);
            var fixture = rawAdmin.getDatabase(DATABASE);
            var collection = fixture.getCollection(COLLECTION);
            if (baseline) {
                try {
                    read.aggregate(DATABASE, COLLECTION, "[]", 2, () -> false);
                    throw new AssertionError("Expected the previous implementation's aggregation failure");
                } catch (NoSuchMethodException | IllegalAccessException issue) {
                    System.out.println("Previous aggregation failed in the official driver: " + issue.getClass().getSimpleName()
                            + " " + issue.getMessage());
                }
                stop(admin);
                return;
            }
            try (var rawReader = MongoClients.create(readUrl)) {
                try {
                    rawReader.getDatabase(DATABASE).getCollection(COLLECTION).insertOne(new Document("reference", -1));
                    throw new AssertionError("The fixture reader could write");
                } catch (MongoCommandException denied) {
                    if (denied.getErrorCode() != 13) throw denied;
                } catch (com.mongodb.MongoWriteException denied) {
                    if (denied.getError().getCode() != 13) throw denied;
                }
            }
            var listed = read.collections(DATABASE);
            require(listed.contains(COLLECTION), "The native catalog left out the fixture collection");
            var documents = read.find(DATABASE, COLLECTION, "{}", "{\"reference\":1,\"_id\":0}",
                    "{\"reference\":-1}", 1, 2, () -> false);
            require(documents.size() == 2 && documents.get(0).contains("999") && !documents.toString().contains("fixture-only"),
                    "Projection, sorting or paging changed");
            var grouped = read.aggregate(DATABASE, COLLECTION, "[{\"$sort\":{\"reference\":1}}]", 3, () -> false);
            require(grouped.size() == 3, "MongoDB did not enforce the aggregation limit");
            try (var writable = new MongoNativeClient(drivers, adminUrl)) {
                for (String stage : List.of("[{\"$out\":\"blocked_output\"}]", "[{\"$merge\":\"blocked_output\"}]")) {
                    try {
                        writable.aggregate(DATABASE, COLLECTION, stage, 10, () -> false);
                        throw new AssertionError("The explorer accepted a write stage");
                    } catch (IllegalArgumentException rejected) {
                        require(rejected.getMessage().contains("$out"), "Unexpected aggregation guard");
                    }
                }
                require(!writable.collections(DATABASE).contains("blocked_output"), "A write stage created its output");
            }
            String filter = "{\"reference\":701}";
            var before = read.explainFind(DATABASE, COLLECTION, filter, "{}", "{}", 0, 10, true, () -> false);
            require(before.stages().contains("COLLSCAN") && Objects.equals(before.documentsExamined(), 1000L),
                    "Missing native collection scan and document count");
            collection.createIndex(new Document("reference", 1));
            var after = read.explainFind(DATABASE, COLLECTION, filter, "{}", "{}", 0, 10, true, () -> false);
            require(after.stages().contains("IXSCAN") && after.json().contains("reference_1")
                            && Objects.equals(after.documentsExamined(), 1L) && Objects.equals(after.returned(), 1L),
                    "The plan did not include the actual index or its metrics");
            var estimate = read.explainFind(DATABASE, COLLECTION, filter, "{}", "{}", 0, 10, false, () -> false);
            require(estimate.json().contains("winningPlan") && estimate.documentsExamined() == null
                            && !estimate.json().contains("\"executionStats\""),
                    "Planning mode included execution metrics");
            require(collection.countDocuments() == 1000, "Read operations changed the document collection");
            if (!java.awt.GraphicsEnvironment.isHeadless()) {
                NativeMongoExplainWindowTest.verify(port, drivers, DATABASE, COLLECTION, READER, secret);
            }
            System.out.println("NativeMongoExplainTest: OK (read role, filter, projection, sorting, aggregation limit, write guard and real index)");
            stop(admin);
        }
    }

    private static void assertFixture(MongoDatabase admin, Path data) throws Exception {
        var options = admin.runCommand(new Document("getCmdLineOpts", 1));
        String configured = options.getEmbedded(List.of("parsed", "storage", "dbPath"), String.class);
        require(configured != null && Files.isSameFile(Path.of(configured), data), "MongoDB is outside the disposable fixture");
    }

    private static void stop(MongoDatabase admin) {
        try {
            admin.runCommand(new Document("shutdown", 1));
        } catch (MongoSocketReadException expected) {
            // MongoDB closes the connection before returning the shutdown response.
        }
    }

    private static String uri(int port, String user, String password, String auth) {
        return MongoNativeClient.buildUri("127.0.0.1", port, user, password.toCharArray(), auth, false)
                + "&serverSelectionTimeoutMS=3500";
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
