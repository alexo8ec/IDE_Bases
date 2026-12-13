package com.nexodb.db;

import java.util.HashSet;
import java.nio.file.Path;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;

/** Runs only against the loopback Redis process started for this test. */
public final class NativeRedisExplorerTest {
    private static final String TLS_DIRECTORY = System.getenv("ADISDB_REDIS_QA_TLS");

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String secret = System.getenv("ADISDB_REDIS_QA_SECRET");
        if (secret == null || !secret.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("Missing fixture secret");
        Path authority = TLS_DIRECTORY == null ? null : Path.of(TLS_DIRECTORY, "trusted.pem");
        SSLContext trust = authority == null ? null : TlsCertificateAuthority.from(authority);
        try (var owner = connect(port, "default", secret, trust)) {
            String configuredDir = owner.call("CONFIG", "GET", "dir").toString();
            check(configuredDir.contains("/adisdb-redis-qa."), "Not a disposable Redis process");
            owner.call("SET", "qa:text-ñ", "texto á", "EX", "600");
            owner.call("HSET", "qa:hash", "color", "azul");
            owner.call("RPUSH", "qa:list", "primero", "segundo");
            owner.call("SADD", "qa:set", "único");
            owner.call("ZADD", "qa:zset", "2", "puntuado");
            owner.call("XADD", "qa:stream", "*", "mensaje", "evento");
            owner.call("SET", "hidden:secret", "oculto");
            owner.call("SET", "gone", "old", "PX", "1");
            owner.call("ACL", "SETUSER", "browser", "on", ">" + secret, "~qa:*",
                    "+acl|whoami", "+scan", "+type", "+ttl", "+getrange", "+hscan", "+lrange", "+sscan", "+zrange", "+xrange");
            owner.call("ACL", "SETUSER", "keyonly", "on", ">" + secret, "~qa:*", "+type", "+ttl");
            owner.call("ACL", "SETUSER", "legacy_reader", "on", ">" + secret, "~qa:*", "+type", "+ttl", "+get", "+hlen");
            try (var browser = connect(port, "browser", secret, trust);
                 var limited = connect(port, "keyonly", secret, trust);
                 var legacy = connect(port, "legacy_reader", secret, trust)) {
                check("browser".equals(browser.identity()), "Wrong ACL identity");
                var names = new HashSet<String>();
                var cursor = "0";
                int denied = 0, pages = 0;
                do {
                    check(++pages < 50, "SCAN cursor did not terminate");
                    var page = browser.scanPage(cursor, "*", 1, () -> false);
                    names.addAll(page.names());
                    denied += page.deniedKeys();
                    cursor = page.nextCursor();
                } while (!cursor.equals("0"));
                check(pages > 1 && names.size() == 6 && denied >= 1 && !names.contains("hidden:secret"),
                        "ACL-aware cursor exposed a key or omitted an allowed key");
                var narrow = browser.scanPage("0", "qa:text-*", 100, () -> false);
                check(narrow.names().equals(java.util.List.of("qa:text-ñ")), "Pattern did not filter keys");
                var text = browser.inspect("qa:text-ñ");
                check(text.ttl() > 0 && text.preview().contains("texto á"), "UTF-8 or expiration lost");
                check(browser.inspect("qa:hash").preview().contains("azul"), "Hash missing");
                check(browser.inspect("qa:list").preview().contains("segundo"), "List missing");
                check(browser.inspect("qa:set").preview().contains("único"), "Set missing");
                check(browser.inspect("qa:zset").preview().contains("puntuado"), "Sorted set missing");
                check(browser.inspect("qa:stream").preview().contains("evento"), "Stream missing");
                check(browser.inspect("qa:absent").ttl() == -2, "Missing key was not recognized");
                rejects(() -> browser.inspect("hidden:secret"));
                rejects(() -> browser.call("SET", "qa:text-ñ", "rejected"));
                rejects(limited::identity);
                rejects(() -> limited.scanPage("0", "*", 100, () -> false));
                rejects(() -> limited.inspect("qa:text-ñ"));
                check(limited.type("qa:hash").equals("hash"), "A denied command broke the connection");
                check(legacy.inspect("qa:text-ñ").preview().equals("texto á"), "GET-only role lost the string preview");
                check(legacy.inspect("qa:hash").preview().startsWith("1 "), "HLEN-only role lost the hash count");
                try {
                    browser.scanPage("0", "*", 100, () -> true);
                    throw new AssertionError("A cancelled scan returned");
                } catch (InterruptedException expected) {
                    // The query was refused before issuing SCAN.
                }
            }
            System.out.println("NativeRedisExplorerTest: OK (ACL identity, filtered pagination, six data types, TTL, read/write denials and cancellation)");
            if (trust != null) {
                rejectsTls("localhost", port, secret, null, "PKIX");
                rejectsTls("localhost", port, secret, TlsCertificateAuthority.from(Path.of(TLS_DIRECTORY, "unrelated.pem")), "PKIX");
                rejectsTls("127.0.0.1", port, secret, trust, "subject alternative");
                try {
                    TlsCertificateAuthority.from(Path.of(TLS_DIRECTORY, "server.crt"));
                    throw new AssertionError("The server leaf was treated as a certificate authority");
                } catch (java.security.cert.CertificateException expected) {
                    // Only an authority can be selected as a trust anchor.
                }
                check(owner.ping().equals("PONG"), "Another TLS connection changed this connection's trust");
                System.out.println("Redis TLS: accepted explicit CA, rejected default/unrelated CAs, wrong name and server leaf as trust");
            }
            verifyTextEditing(owner, port, secret, trust);
            if ("1".equals(System.getenv("ADISDB_REDIS_GRAPHICAL"))) {
                com.nexodb.ui.NativeRedisExplorerWindowTest.verify(port, secret, authority);
            }
        }
    }

    private static void verifyTextEditing(RedisNativeClient owner, int port, String secret, SSLContext trust) throws Exception {
        String key = "qa:editable-ñ";
        owner.call("SET", key, "antes 😀", "EX", "600");
        owner.call("SET", "qa:permanent", "original");
        owner.call("SET", "qa:large", "x".repeat(65537));
        owner.call("ACL", "SETUSER", "editor", "on", ">" + secret, "~qa:*",
                "+acl|whoami", "+watch", "+multi", "+exec", "+type", "+pexpiretime", "+getrange", "+set", "+select", "+ttl");
        owner.call("ACL", "SETUSER", "reviewer", "on", ">" + secret, "~qa:*",
                "+acl|whoami", "+watch", "+multi", "+exec", "+type", "+pexpiretime", "+getrange");

        try (var editor = connect(port, "editor", secret, trust)) {
            var review = editor.reviewText(key);
            check(review.value().equals("antes 😀"), "Review did not contain the complete value");
            editor.replaceText(review, "después 😀\nsegunda línea", () -> false);
            check("después 😀\nsegunda línea".equals(owner.call("GET", key))
                    && Long.valueOf(review.expiresAtMillis()).equals(owner.call("PEXPIRETIME", key)),
                    "Replacement changed the text encoding or expiration");
            var permanent = editor.reviewText("qa:permanent");
            editor.replaceText(permanent, "", () -> false);
            check("".equals(owner.call("GET", "qa:permanent")) && owner.call("TTL", "qa:permanent").equals(-1L),
                    "Empty text or persistent TTL was lost");
        }

        try (var editor = connect(port, "editor", secret, trust)) {
            var review = editor.reviewText(key);
            owner.call("PEXPIRE", key, "90000");
            fails(() -> editor.replaceText(review, "stale", () -> false), "vencimiento");
            check(owner.call("GET", key).equals(review.value()), "Stale review overwrote text");
        }
        try (var editor = connect(port, "editor", secret, trust)) {
            var review = editor.reviewText(key);
            int[] checks = {0};
            fails(() -> editor.replaceText(review, "race", () -> {
                if (++checks[0] == 2) {
                    try {
                        owner.call("SET", key, "concurrente", "KEEPTTL");
                    } catch (Exception e) { throw new AssertionError(e); }
                }
                return false;
            }), "antes de guardar");
            check(owner.call("GET", key).equals("concurrente"), "An EXEC race overwrote another writer");
        }
        try (var reviewer = connect(port, "reviewer", secret, trust)) {
            var review = reviewer.reviewText(key);
            rejects(() -> { reviewer.replaceText(review, "denegado", () -> false); return null; });
            check(owner.call("GET", key).equals("concurrente"), "A read-only account modified the key");
        }
        try (var editor = connect(port, "editor", secret, trust)) {
            var review = editor.reviewText(key);
            try (var other = connect(port, "reviewer", secret, trust)) {
                fails(() -> other.replaceText(review, "otra cuenta", () -> false), "usuario ACL");
            }
            editor.selectDatabase(1);
            owner.selectDatabase(1);
            owner.call("SET", key, review.value(), "PXAT", Long.toString(review.expiresAtMillis()));
            fails(() -> editor.replaceText(review, "otra base", () -> false), "usuario ACL");
            check(owner.call("GET", key).equals(review.value()), "A review crossed database boundaries");
            owner.selectDatabase(0);
        }
        try (var editor = connect(port, "editor", secret, trust)) {
            var review = editor.reviewText(key);
            owner.call("DEL", key);
            fails(() -> editor.replaceText(review, "resurrected", () -> false), "existente");
            check(owner.call("EXISTS", key).equals(0L), "An obsolete review recreated a key");
        }
        try (var editor = connect(port, "editor", secret, trust)) {
            fails(() -> editor.reviewText("qa:large"), "64 KiB");
        }
        System.out.println("Redis text editing: OK (UTF-8, exact TTL, empty text, ACL, database drift, concurrent writes and missing key)");
    }

    private static void fails(CheckedAction action, String message) throws Exception {
        try {
            action.run();
            throw new AssertionError("Expected the operation to be rejected");
        } catch (java.io.IOException expected) {
            check(expected.getMessage().contains(message), "Unexpected rejection: " + expected.getMessage());
        }
    }

    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }

    private static RedisNativeClient connect(int port, String user, String secret, SSLContext trust) throws Exception {
        return new RedisNativeClient(trust == null ? "127.0.0.1" : "localhost", port, trust != null, user, secret.toCharArray(), trust);
    }

    private static void rejectsTls(String host, int port, String secret, SSLContext trust, String cause) throws Exception {
        try (var ignored = new RedisNativeClient(host, port, true, "browser", secret.toCharArray(), trust)) {
            throw new AssertionError("An invalid Redis TLS connection was accepted");
        } catch (SSLHandshakeException expected) {
            check(expected.getMessage().toLowerCase(java.util.Locale.ROOT).contains(cause.toLowerCase(java.util.Locale.ROOT)),
                    "The connection failed for a different reason: " + expected.getMessage());
        }
    }

    private static void rejects(Operation action) throws Exception {
        try {
            action.execute();
            throw new AssertionError("Expected an ACL rejection");
        } catch (RedisNativeClient.PermissionDenied expected) {
            // Redis, rather than the UI, enforced the permission.
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }

    @FunctionalInterface private interface Operation { Object execute() throws Exception; }
}
