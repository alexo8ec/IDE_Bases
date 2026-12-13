package com.nexodb.db;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.SSLContext;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Native RESP2 client. Redis enforces the permissions of the authenticated account. */
public final class RedisNativeClient implements AutoCloseable {
    public record Key(String name, String type, long ttl, String preview) {}
    public record TextReview(String key, String account, String value, long expiresAtMillis,
                             SocketAddress remote, boolean tls, int database) {}

    private static final int MAX_EDIT_BYTES = 64 * 1024;

    public record ScanPage(List<String> names, String nextCursor, int deniedKeys, int binaryKeys) {
        public ScanPage { names = List.copyOf(names); }
    }
    private static class CommandRejected extends IOException {
        private CommandRejected(String message) { super(message); }
    }
    public static final class PermissionDenied extends CommandRejected {
        private PermissionDenied(String message) { super(message); }
    }

    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;
    private int selectedDatabase;

    public RedisNativeClient(String host, int port, boolean tls, String user, char[] password) throws Exception {
        this(host, port, tls, user, password, null);
    }

    public RedisNativeClient(String host, int port, boolean tls, String user, char[] password, SSLContext authority) throws Exception {
        this(host, port, tls, user, password, authority, new Socket());
    }

    /** Takes ownership of an unconnected socket, allowing cancellation during TLS or authentication. */
    public RedisNativeClient(String host, int port, boolean tls, String user, char[] password,
                             SSLContext authority, Socket transport) throws Exception {
        try {
            if (host == null || host.isBlank()) throw new IllegalArgumentException("Indica el host de Redis.");
            if (authority != null && !tls) throw new IllegalArgumentException("Activa TLS para usar una autoridad de certificados.");
            SSLSocketFactory factory = tls ? (authority == null ? (SSLSocketFactory) SSLSocketFactory.getDefault()
                    : authority.getSocketFactory()) : null;
            transport.connect(new InetSocketAddress(host, port), 7000);
            transport.setSoTimeout(10000);
            socket = factory == null ? transport : factory.createSocket(transport, host, port, true);
            if (socket instanceof SSLSocket encrypted) {
                var parameters = encrypted.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                encrypted.setSSLParameters(parameters);
                encrypted.startHandshake();
            }
            input = new BufferedInputStream(socket.getInputStream());
            output = socket.getOutputStream();
            if (password != null && password.length > 0 || user != null && !user.isBlank()) {
                String secret = password == null ? "" : new String(password);
                Object reply = user == null || user.isBlank() ? call("AUTH", secret) : call("AUTH", user, secret);
                if (!"OK".equals(reply)) throw new IOException("Redis rechazó la autenticación.");
            }
        } catch (Exception error) {
            try { transport.close(); } catch (IOException suppressed) { error.addSuppressed(suppressed); }
            throw error;
        }
    }

    public String ping() throws Exception { return Objects.toString(call("PING"), ""); }

    public String identity() throws Exception {
        try {
            return display(call("ACL", "WHOAMI"));
        } catch (PermissionDenied denied) {
            throw denied;
        } catch (CommandRejected rejected) {
            if (rejected.getMessage().startsWith("Redis: ERR unknown command")) return "";
            throw rejected;
        }
    }

    public synchronized void selectDatabase(int index) throws Exception {
        if (index < 0) throw new IllegalArgumentException("La base de Redis debe ser un número no negativo.");
        if (index != selectedDatabase && !"OK".equals(call("SELECT", Integer.toString(index)))) {
            throw new IOException("Redis no confirmó el cambio de base lógica.");
        }
        selectedDatabase = index;
    }

    public ScanPage scanPage(String cursor, String pattern, int count, BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        if (!cursor.matches("[0-9]{1,20}")) throw new IllegalArgumentException("Cursor SCAN inválido.");
        Object result = call("SCAN", cursor, "MATCH", pattern.isEmpty() ? "*" : pattern,
                "COUNT", Integer.toString(Math.max(1, Math.min(1000, count))));
        checkCancelled(cancelled);
        if (!(result instanceof List<?> response) || response.size() != 2
                || !(response.get(1) instanceof List<?> rawKeys)) {
            throw new IOException("Respuesta SCAN no válida.");
        }
        var keys = new LinkedHashSet<String>();
        int binaryKeys = 0;
        for (Object key : rawKeys) {
            if (key instanceof String name) keys.add(name);
            else binaryKeys++;
        }
        var visible = new ArrayList<String>();
        int denied = 0;
        for (String key : keys) {
            checkCancelled(cancelled);
            try {
                if (!"none".equals(type(key))) visible.add(key);
            } catch (PermissionDenied error) {
                denied++;
            }
        }
        return new ScanPage(visible, display(response.get(0)), denied, binaryKeys);
    }

    public List<Key> scan(int maximum) throws Exception {
        var keys = new LinkedHashMap<String, Key>();
        String cursor = "0";
        do {
            ScanPage page = scanPage(cursor, "*", maximum, () -> false);
            cursor = page.nextCursor();
            for (String name : page.names()) {
                if (keys.size() >= maximum) break;
                if (!keys.containsKey(name)) keys.put(name, inspect(name));
            }
        } while (!cursor.equals("0") && keys.size() < maximum);
        return List.copyOf(keys.values());
    }

    public Key inspect(String name) throws Exception {
        String type = type(name);
        long ttl = (Long) call("TTL", name);
        if (ttl == -2 || "none".equals(type)) return new Key(name, "none", -2, "");
        String preview;
        try {
            preview = sampleKey(name, type);
        } catch (PermissionDenied denied) {
            preview = permittedFallback(name, type);
        }
        return new Key(name, type, ttl, preview);
    }

    private String sampleKey(String name, String type) throws Exception {
        return switch (type) {
            case "string" -> display(call("GETRANGE", name, "0", "511"));
            case "hash" -> sample("HSCAN", name, "0", "COUNT", "10");
            case "list" -> sample("LRANGE", name, "0", "9");
            case "set" -> sample("SSCAN", name, "0", "COUNT", "10");
            case "zset" -> sample("ZRANGE", name, "0", "9", "WITHSCORES");
            case "stream" -> sample("XRANGE", name, "-", "+", "COUNT", "10");
            default -> "";
        };
    }

    private String permittedFallback(String name, String type) throws Exception {
        return switch (type) {
            case "string" -> display(call("GET", name));
            case "hash" -> display(call("HLEN", name)) + " elemento(s)";
            case "list" -> display(call("LLEN", name)) + " elemento(s)";
            case "set" -> display(call("SCARD", name)) + " elemento(s)";
            case "zset" -> display(call("ZCARD", name)) + " elemento(s)";
            case "stream" -> display(call("XLEN", name)) + " elemento(s)";
            default -> "";
        };
    }

    public synchronized TextReview reviewText(String key) throws Exception {
        try {
            call("WATCH", key);
            TextReview review = watchedText(key);
            call("MULTI");
            if (!(call("EXEC") instanceof List<?> verified) || !verified.isEmpty()) {
                throw new IOException("La clave de Redis cambió durante la revisión.");
            }
            return review;
        } catch (Exception failure) {
            // Closing the dedicated connection discards any watch or queued transaction.
            close();
            throw failure;
        }
    }

    public synchronized void replaceText(TextReview approved, String replacement,
                                         BooleanSupplier cancelled) throws Exception {
        if (replacement.length() > MAX_EDIT_BYTES || !StandardCharsets.UTF_8.newEncoder().canEncode(replacement)
                || replacement.getBytes(StandardCharsets.UTF_8).length > MAX_EDIT_BYTES) {
            throw new IllegalArgumentException("El valor de Redis debe ser texto UTF-8 de hasta 64 KiB.");
        }
        try {
            checkCancelled(cancelled);
            call("WATCH", approved.key());
            if (!approved.equals(watchedText(approved.key()))) {
                throw new IOException("La clave, su vencimiento o el usuario ACL cambió. Revisa el valor otra vez.");
            }
            call("MULTI");
            if (!"QUEUED".equals(call("SET", approved.key(), replacement, "XX", "KEEPTTL"))) {
                throw new IOException("Redis no confirmó que recibió el cambio para su ejecución.");
            }
            checkCancelled(cancelled);
            Object reply;
            try {
                reply = call("EXEC");
            } catch (CommandRejected rejected) {
                throw rejected;
            } catch (IOException interrupted) {
                throw new IOException("Redis no confirmó el resultado. Vuelve a leer la clave antes de intentar otro cambio.",
                        interrupted);
            }
            if (reply == null) throw new IOException("La clave de Redis cambió antes de guardar.");
            if (!(reply instanceof List<?> results) || results.size() != 1 || !"OK".equals(results.get(0))) {
                throw new IOException("Redis no confirmó el reemplazo de la clave.");
            }
        } catch (Exception failure) {
            close();
            throw failure;
        }
    }

    private TextReview watchedText(String key) throws Exception {
        String account = identity();
        if (account.isBlank()) throw new IOException("La edición requiere una identidad ACL verificable.");
        if (!"string".equals(type(key))) throw new IOException("Selecciona una clave existente de tipo string.");
        Object expiration = call("PEXPIRETIME", key);
        if (!(expiration instanceof Long expiresAt) || expiresAt < -1) {
            throw new IOException("La clave de Redis no existe o ya expiró.");
        }
        Object sample = call("GETRANGE", key, "0", Integer.toString(MAX_EDIT_BYTES));
        if (!(sample instanceof String value) || value.getBytes(StandardCharsets.UTF_8).length > MAX_EDIT_BYTES) {
            throw new IOException("La edición admite valores de texto UTF-8 de hasta 64 KiB.");
        }
        return new TextReview(key, account, value, expiresAt, socket.getRemoteSocketAddress(),
                socket instanceof SSLSocket, selectedDatabase);
    }

    public String type(String name) throws Exception { return display(call("TYPE", name)); }

    private String sample(String... command) throws Exception {
        Object result = call(command);
        if (!(result instanceof List<?> values)) return display(result);
        if (Set.of("HSCAN", "SSCAN").contains(command[0]) && values.size() == 2
                && values.get(1) instanceof List<?> members) {
            values = members;
        }
        int limit = Set.of("HSCAN", "ZRANGE").contains(command[0]) ? 20 : 10;
        return String.join("\n", values.stream().limit(limit).map(RedisNativeClient::display).toList());
    }

    private static String display(Object value) {
        if (value instanceof byte[] binary) return "0x" + HexFormat.of().formatHex(binary, 0, Math.min(256, binary.length));
        if (value instanceof List<?> values) {
            return String.join(" · ", values.stream().limit(20).map(RedisNativeClient::display).toList());
        }
        String text = Objects.toString(value, "");
        return text.length() > 512 ? text.substring(0, 512) + "…" : text;
    }

    public synchronized Object call(String... parts) throws Exception {
        output.write(command(parts));
        output.flush();
        try {
            return read(0, new int[]{8 * 1024 * 1024});
        } catch (CommandRejected error) {
            throw error;
        } catch (IOException error) {
            close();
            throw error;
        }
    }

    public static byte[] command(String... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("*" + parts.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
        for (String part : parts) {
            byte[] value = part.getBytes(StandardCharsets.UTF_8);
            out.write(("$" + value.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(value);
            out.write('\r');
            out.write('\n');
        }
        return out.toByteArray();
    }

    private Object read(int depth, int[] remaining) throws IOException {
        if (depth > 8) throw new IOException("Respuesta Redis demasiado anidada.");
        int marker = input.read();
        if (marker < 0) throw new EOFException("Redis cerró la conexión.");
        String line = readLine();
        return switch (marker) {
            case '+' -> line;
            case '-' -> throw serverError(line);
            case ':' -> Long.parseLong(line);
            case '$' -> readBulk(Integer.parseInt(line), remaining);
            case '*' -> {
                int count = Integer.parseInt(line);
                if (count < 0) yield null;
                if (count > 20_000) throw new IOException("La respuesta Redis supera el límite de elementos.");
                List<Object> values = new ArrayList<>(count);
                for (int i = 0; i < count; i++) values.add(read(depth + 1, remaining));
                yield values;
            }
            default -> throw new IOException("Respuesta RESP desconocida: " + (char) marker);
        };
    }

    private static IOException serverError(String line) {
        if (line.startsWith("NOPERM ") || line.startsWith("NOAUTH ")) return new PermissionDenied("Redis: " + line);
        return new CommandRejected("Redis: " + line);
    }

    private Object readBulk(int length, int[] remaining) throws IOException {
        if (length < 0) return null;
        if (length > 1024 * 1024) throw new IOException("Un valor de Redis supera 1 MiB y quedó fuera de la vista previa.");
        remaining[0] -= length;
        if (remaining[0] < 0) throw new IOException("La respuesta Redis supera el límite de memoria de la vista previa.");
        byte[] value = input.readNBytes(length);
        if (value.length != length || input.read() != '\r' || input.read() != '\n') throw new EOFException("Respuesta RESP incompleta.");
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(value)).toString();
        } catch (CharacterCodingException binary) {
            return value;
        }
    }

    private String readLine() throws IOException {
        var out = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != '\r') {
            if (value < 0 || out.size() > 16_384) throw new IOException("Respuesta RESP incompleta o demasiado extensa.");
            out.write(value);
        }
        if (input.read() != '\n') throw new IOException("Respuesta RESP incompleta.");
        return out.toString(StandardCharsets.UTF_8);
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
            throw new InterruptedException("Lectura de Redis cancelada.");
        }
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignored) {}
    }
}
