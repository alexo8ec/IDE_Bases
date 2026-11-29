package com.nexodb.db;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.*;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class CloudBackupServiceTest {
    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("adisdb-cloud-backup-");
        Path source = folder.resolve("ventas.sql");
        Files.writeString(source, "-- backup\n-- NEXODB-DATABASE: dmVudGFz\nCREATE TABLE IF NOT EXISTS ventas(id INT);\n");
        BackupCatalog.record(source, "cloud", "Cloud", com.nexodb.model.DatabaseType.MYSQL, "ventas", 0);
        String sourceSha = CloudBackupService.sha256(source);
        AtomicReference<byte[]> received = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/backup.sql", exchange -> {
            if ("PUT".equals(exchange.getRequestMethod())) {
                received.set(exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(201, -1);
            } else if ("GET".equals(exchange.getRequestMethod())) {
                byte[] body = received.get();
                exchange.getResponseHeaders().add("X-AdisDB-SHA256", sourceSha);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            } else {
                exchange.sendResponseHeaders(405, -1);
            }
            exchange.close();
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/backup.sql");
            System.err.println("uploading");
            var uploaded = CloudBackupService.upload(source, endpoint, "token".toCharArray());
            equal(CloudBackupService.sha256(source), uploaded.sha256());
            Path downloaded = folder.resolve("restored.sql");
            System.err.println("downloading");
            var result = CloudBackupService.download(endpoint, downloaded, new char[0], uploaded.sha256());
            equal(uploaded.sha256(), result.sha256());
            equal(Files.readString(source), Files.readString(downloaded));
            System.err.println("testing");
            var check = CloudBackupService.restoreTest(downloaded);
            require(check.valid(), check.detail());
            equal(1L, check.statements());
            System.err.println("CloudBackupServiceTest: OK (HTTPS-compatible PUT/GET, SHA-256 and restore preflight)");
            System.exit(0);
        } finally {
            server.stop(0);
        }
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError("Expected [" + expected + "] got [" + actual + "]"); }
}
