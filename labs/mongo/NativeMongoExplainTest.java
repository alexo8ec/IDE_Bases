package com.nexodb.db;

import com.mongodb.MongoCommandException;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoSocketReadException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.nexodb.ui.NativeMongoExplainWindowTest;
import org.bson.Document;
import javax.net.ssl.SSLContext;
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
    private static final String EDITS = "reviewed_edits";
    private static final String WRITER = "qa_doc_writer";
    private static final String TLS_DIRECTORY = System.getenv("ADISDB_MONGO_QA_TLS");
    private static SSLContext trust;

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args[2]).toRealPath();
        if (!data.getParent().getFileName().toString().startsWith("adisdb-mongo-native-")) {
            throw new IllegalArgumentException("An isolated MongoDB fixture is required");
        }
        int port = Integer.parseInt(args[1]);
        var drivers = Path.of(args[3]).toRealPath();
        String secret = System.getenv("ADISDB_MONGO_QA_SECRET");
        if (secret == null || !secret.matches("[0-9a-f]{32}")) throw new AssertionError("Missing fixture credentials");
        if (TLS_DIRECTORY != null) trust = TlsCertificateAuthority.from(tlsPath("trusted.pem"));
        String host = trust == null ? "127.0.0.1" : "localhost";
        String local = "mongodb://" + host + ":" + port + "/?serverSelectionTimeoutMS=3500";
        switch (args[0]) {
            case "seed" -> seed(local, data, secret);
            case "baseline", "verify" -> verify(drivers, port, data, secret, args[0].equals("baseline"));
            default -> throw new IllegalArgumentException("Unknown fixture phase");
        }
    }

    private static void seed(String uri, Path data, String secret) throws Exception {
        try (var client = rawClient(uri)) {
            var admin = client.getDatabase("admin");
            assertFixture(admin, data);
            var store = client.getDatabase(DATABASE);
            store.getCollection(COLLECTION).insertMany(IntStream.rangeClosed(1, 1000)
                    .mapToObj(value -> new Document("reference", value).append("restricted", "fixture-only")).toList());
            admin.runCommand(new Document("createUser", ADMIN).append("pwd", secret).append("roles", List.of("root")));
            store.runCommand(new Document("createUser", READER).append("pwd", secret).append("roles", List.of("read")));
            store.getCollection(EDITS).insertOne(new Document("_id", "$item-ñ")
                    .append("counter", 1L).append("status", "original")
                    .append("nested", new Document("date", new java.util.Date(1000))));
            var scope = new Document("db", DATABASE).append("collection", EDITS);
            var privilege = new Document("resource", scope).append("actions", List.of("find", "update"));
            store.runCommand(new Document("createRole", "one_collection_editor")
                    .append("privileges", List.of(privilege)).append("roles", List.of()));
            store.runCommand(new Document("createUser", WRITER).append("pwd", secret)
                    .append("roles", List.of("one_collection_editor")));
            stop(admin);
        }
    }

    private static void verify(Path drivers, int port, Path data, String secret, boolean baseline) throws Exception {
        String adminUrl = uri(port, ADMIN, secret, "admin");
        String readUrl = uri(port, READER, secret, DATABASE);
        try (var rawAdmin = rawClient(adminUrl);
             var read = new MongoNativeClient(drivers, readUrl, trust)) {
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
            try (var rawReader = rawClient(readUrl)) {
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
            try (var writable = new MongoNativeClient(drivers, adminUrl, trust)) {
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
            verifyReviewedEdit(drivers, port, secret, fixture, read);
            if (trust != null) verifyTls(drivers, readUrl, read);
            if (!java.awt.GraphicsEnvironment.isHeadless()) {
                NativeMongoExplainWindowTest.verify(port, drivers, DATABASE, COLLECTION, READER, secret,
                        trust == null ? null : tlsPath("trusted.pem"));
            }
            System.out.println("NativeMongoExplainTest: OK (read role, filter, projection, sorting, aggregation limit, write guard and real index)");
            stop(admin);
        }
    }

    private static void verifyReviewedEdit(Path drivers, int port, String secret, MongoDatabase fixture,
                                           MongoNativeClient read) throws Exception {
        String id = "\"$item-ñ\"";
        try (var writer = new MongoNativeClient(drivers, uri(port, WRITER, secret, DATABASE), trust)) {
            var source = fixture.getCollection(EDITS);
            String original = writer.documentForReview(DATABASE, EDITS, id, () -> false);
            String proposal = original.replace("\"original\"", "\"guardado\"");
            require(original.contains("\"$numberLong\"") && original.contains("\"$date\""), "Lost BSON review types");
            try {
                read.replaceReviewed(DATABASE, EDITS, original, proposal);
                throw new AssertionError("The read-only role accepted a replacement");
            } catch (MongoCommandException denied) {
                require(denied.getErrorCode() == 13, "Unexpected command rejection");
            } catch (com.mongodb.MongoWriteException denied) {
                require(denied.getError().getCode() == 13, "Unexpected write rejection");
            }
            try {
                writer.replaceReviewed(DATABASE, EDITS, original, proposal.replace("$item-ñ", "different"));
                throw new AssertionError("Accepted an identifier change");
            } catch (IllegalArgumentException expected) {
                require(expected.getMessage().contains("_id"), "Unexpected validation failure");
            }
            source.updateOne(new Document("_id", "$item-ñ"), new Document("$set", new Document("counter", 1)));
            require(!writer.replaceReviewed(DATABASE, EDITS, original, proposal), "Accepted stale BSON numeric type");
            String refreshed = writer.documentForReview(DATABASE, EDITS, id, () -> false);
            String edited = refreshed.replace("\"original\"", "\"guardado\"");
            require(writer.replaceReviewed(DATABASE, EDITS, refreshed, edited), "The restricted writer could not save");
            require(!writer.replaceReviewed(DATABASE, EDITS, refreshed, edited), "Replayed a stale approval");
            Document saved = source.find().first();
            require(saved != null && saved.getString("status").equals("guardado")
                    && saved.getEmbedded(List.of("nested", "date"), java.util.Date.class).getTime() == 1000
                    && source.countDocuments() == 1, "Replacement changed other data or created a new document");
            var pipeline = "[{\"$match\":{\"status\":\"guardado\"}},{\"$group\":{\"_id\":\"$status\",\"total\":{\"$sum\":1}}}]";
            require(read.aggregate(DATABASE, EDITS, pipeline, 1, () -> false).get(0).contains("\"total\": 1"),
                    "The preview did not execute the ordered aggregation");
            try {
                read.documentForReview(DATABASE, EDITS, id, () -> true);
                throw new AssertionError("A cancelled review was returned");
            } catch (InterruptedException expected) {
                // Cancellation must win over the document lookup.
            }
        }
        System.out.println("NativeMongoExplainTest: reviewed replacement, exact BSON, stale review, ACL and ordered aggregation OK");
    }

    private static MongoClient rawClient(String uri) {
        if (trust == null) return MongoClients.create(uri);
        return MongoClients.create(MongoClientSettings.builder().applyConnectionString(new ConnectionString(uri))
                .applyToSslSettings(ssl -> ssl.enabled(true).context(trust)).build());
    }

    private static Path tlsPath(String file) { return Path.of(TLS_DIRECTORY, file); }

    private static void verifyTls(Path drivers, String uri, MongoNativeClient read) throws Exception {
        String quick = uri.replace("serverSelectionTimeoutMS=8000", "serverSelectionTimeoutMS=1500");
        rejectsTls(drivers, quick, TlsCertificateAuthority.from(tlsPath("unrelated.pem")), "PKIX");
        rejectsTls(drivers, quick, null, "PKIX");
        rejectsTls(drivers, quick.replace("@localhost:", "@127.0.0.1:"), trust, "subject alternative");
        require(read.collections(DATABASE).contains(COLLECTION), "TLS rejection disturbed the approved connection");
        System.out.println("MongoDB TLS: accepted explicit CA, rejected unrelated and default trust, rejected wrong endpoint name");
    }

    private static void rejectsTls(Path drivers, String uri, SSLContext authority, String cause) throws Exception {
        try (var client = new MongoNativeClient(drivers, uri, authority)) {
            client.collections(DATABASE);
            throw new AssertionError("An invalid MongoDB TLS connection was accepted");
        } catch (MongoTimeoutException expected) {
            require(expected.getMessage().toLowerCase(java.util.Locale.ROOT).contains(cause.toLowerCase(java.util.Locale.ROOT)),
                    "The connection failed for a different reason: " + expected.getMessage());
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
        return MongoNativeClient.buildUri(trust == null ? "127.0.0.1" : "localhost",
                port, user, password.toCharArray(), auth, trust != null);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
