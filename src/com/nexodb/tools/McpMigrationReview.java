package com.nexodb.tools;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AppVersion;
import com.nexodb.util.Json;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Local stdio MCP server limited to the snapshot selected by the process owner. */
final class McpMigrationReview {
    private static final String VERSION = "2025-11-25";
    private static final String TOOL = "review_migration_artifact";
    private static final int MAX_FRAME = 65_536;
    private static final List<String> ARTIFACT_FILES = List.of("up.sql", "verify.sql", "down.sql", "metadata.json", "approval.json");
    private static final Map<String, Object> STATEMENT_COUNT = Map.of("type", "integer", "minimum", 0);
    private static final Map<String, Object> REVIEW_PROPERTIES = Map.of(
            "engine", Map.of("type", "string"),
            "upStatements", STATEMENT_COUNT, "verifyStatements", STATEMENT_COUNT, "downStatements", STATEMENT_COUNT,
            "artifactHash", Map.of("type", "string", "pattern", "^[0-9a-f]{64}$"),
            "approvalVerified", Map.of("type", "boolean"));
    private static final Map<String, Object> TOOL_DESCRIPTION = Map.of(
            "name", TOOL,
            "description", "Return the engine, statement counts, SHA-256 and approval check for the migration selected at startup.",
            "inputSchema", Map.of("type", "object", "properties", Map.of(), "additionalProperties", false),
            "outputSchema", Map.of("type", "object", "properties", REVIEW_PROPERTIES,
                    "required", REVIEW_PROPERTIES.keySet().stream().sorted().toList(), "additionalProperties", false),
            "annotations", Map.of("readOnlyHint", true, "destructiveHint", false, "idempotentHint", true, "openWorldHint", false));

    private enum State { NEW, INITIALIZING, READY }

    private final Map<String, Object> snapshot;
    private final Map<String, Object> tool;
    private final String serverName;
    private final PrintStream audit;
    private State state = State.NEW;

    private McpMigrationReview(Map<String, Object> snapshot, Map<String, Object> tool, String serverName, PrintStream audit) {
        this.snapshot = snapshot;
        this.tool = tool;
        this.serverName = serverName;
        this.audit = audit;
    }

    static int run(String[] args, InputStream input, PrintStream output, PrintStream error) {
        boolean migration = args.length == 4 && "migration-review".equals(args[1]);
        boolean catalog = args.length == 3 && "catalog-review".equals(args[1]);
        if (!migration && !catalog) {
            error.println("Uso: --cli mcp migration-review <ENGINE> <artefacto> | catalog-review <perfil.json>");
            return 2;
        }
        try {
            McpMigrationReview server;
            if (catalog) {
                // PgJDBC can log endpoints and certificate details before throwing a TLS exception.
                var driverLog = Logger.getLogger("org.postgresql");
                var previousLevel = driverLog.getLevel();
                driverLog.setLevel(Level.OFF);
                try {
                    server = new McpMigrationReview(McpPostgresCatalog.snapshot(Path.of(args[2]), System.getenv()),
                            McpPostgresCatalog.TOOL_DESCRIPTION, "AdisDB Catalog Review", error);
                } finally {
                    driverLog.setLevel(previousLevel);
                }
            } else {
                var engine = DatabaseType.valueOf(args[2].toUpperCase(Locale.ROOT));
                if (engine == DatabaseType.MONGODB || engine == DatabaseType.GENERIC) {
                    throw new IllegalArgumentException("SQL engine required");
                }
                server = new McpMigrationReview(snapshot(Path.of(args[3]).toRealPath(), engine),
                        TOOL_DESCRIPTION, "AdisDB Migration Review", error);
            }
            var buffered = new BufferedInputStream(input);
            for (byte[] frame; (frame = readFrame(buffered)) != null; ) {
                var response = server.transact(frame);
                if (response != null) {
                    output.writeBytes((Json.stringify(response) + '\n').getBytes(StandardCharsets.UTF_8));
                    output.flush();
                    if (output.checkError()) return 1;
                }
            }
            return 0;
        } catch (Exception failure) {
            String outcome = failure instanceof McpPostgresCatalog.Rejected rejected ? rejected.reason : "START_OR_IO_FAILED";
            error.println(Json.stringify(Map.of("operation", catalog ? "catalog-review" : "migration-review", "outcome", outcome)));
            return 1;
        }
    }

    private static Map<String, Object> snapshot(Path source, DatabaseType engine) throws Exception {
        if (!Files.isDirectory(source)) throw new IllegalArgumentException("Migration directory required");
        Path privateCopy = Files.createTempDirectory("adisdb-mcp-review-");
        try {
            for (String name : ARTIFACT_FILES) copyLocalFile(source.resolve(name), privateCopy.resolve(name));
            var report = AdisDbCli.reviewArtifact(privateCopy, engine);
            report.put("approvalVerified", AdisDbCli.approvalProblem(privateCopy, engine) == null);
            return Map.copyOf(report);
        } finally {
            for (String name : ARTIFACT_FILES) Files.deleteIfExists(privateCopy.resolve(name));
            Files.delete(privateCopy);
        }
    }

    private static void copyLocalFile(Path source, Path target) throws IOException {
        if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) return;
        int limit = (source.getFileName().toString().endsWith(".json") ? 1 : 32) * 1024 * 1024;
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.size(source) > limit) {
            throw new IOException("Invalid migration file");
        }
        try (var input = Files.newInputStream(source, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("Migration file changed");
            Files.write(target, data, StandardOpenOption.CREATE_NEW);
        }
    }

    private static byte[] readFrame(InputStream input) throws IOException {
        var buffer = new ByteArrayOutputStream();
        boolean oversized = false;
        for (int next; (next = input.read()) != -1; ) {
            if (next == '\n') return oversized ? new byte[0] : buffer.toByteArray();
            if (buffer.size() < MAX_FRAME) buffer.write(next);
            else oversized = true;
        }
        return buffer.size() == 0 ? null : new byte[0];
    }

    private Map<String, Object> transact(byte[] frame) {
        Map<String, Object> message;
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(frame)).toString();
            message = Json.object(json);
        } catch (CharacterCodingException | IllegalArgumentException malformed) {
            return error(null, -32700, "Parse error");
        }
        Object id = message.get("id");
        boolean notification = !message.containsKey("id");
        if (!"2.0".equals(message.get("jsonrpc")) || !(message.get("method") instanceof String method)
                || !notification && !(id instanceof Number || id instanceof String)) {
            return error(null, -32600, "Invalid request");
        }
        if (notification) {
            if (state == State.INITIALIZING && "notifications/initialized".equals(method)
                    && (!message.containsKey("params") || message.get("params") instanceof Map<?, ?>)) {
                state = State.READY;
            }
            return null;
        }
        var parameters = message.containsKey("params") ? message.get("params") : Map.of();
        if (!(parameters instanceof Map<?, ?> options)) return error(id, -32602, "Invalid params");
        return switch (method) {
            case "initialize" -> initialize(id, options);
            case "ping" -> result(id, Map.of());
            case "tools/list" -> list(id, options);
            case "tools/call" -> state == State.READY ? call(id, options) : notReady(id);
            default -> error(id, -32601, "Method not found");
        };
    }

    private Map<String, Object> list(Object id, Map<?, ?> options) {
        if (state != State.READY) return notReady(id);
        if (options.containsKey("cursor")) return error(id, -32602, "Invalid cursor");
        return result(id, Map.of("tools", List.of(tool)));
    }

    private Map<String, Object> initialize(Object id, Map<?, ?> options) {
        if (state != State.NEW) return error(id, -32600, "Already initialized");
        if (!(options.get("protocolVersion") instanceof String) || !(options.get("capabilities") instanceof Map<?, ?>)
                || !(options.get("clientInfo") instanceof Map<?, ?> info) || !(info.get("name") instanceof String)
                || !(info.get("version") instanceof String)) {
            return error(id, -32602, "Invalid initialization");
        }
        state = State.INITIALIZING;
        return result(id, Map.of("protocolVersion", VERSION,
                "capabilities", Map.of("tools", Map.of("listChanged", false)),
                "serverInfo", Map.of("name", serverName, "version", AppVersion.current())));
    }

    private Map<String, Object> call(Object id, Map<?, ?> options) {
        Object operation = tool.get("name");
        if (!operation.equals(options.get("name")) || options.containsKey("arguments")
                && (!(options.get("arguments") instanceof Map<?, ?> args) || !args.isEmpty())) {
            audit.println(Json.stringify(Map.of("operation", operation, "outcome", "REJECTED")));
            return error(id, -32602, "Invalid tool or arguments");
        }
        audit.println(Json.stringify(Map.of("operation", operation, "outcome", "REVIEWED", "engine", snapshot.get("engine"))));
        return result(id, Map.of("content", List.of(Map.of("type", "text", "text", Json.stringify(snapshot))),
                "structuredContent", snapshot, "isError", false));
    }

    private static Map<String, Object> notReady(Object id) { return error(id, -32002, "Server not initialized"); }

    private static Map<String, Object> error(Object id, int code, String message) {
        var result = new LinkedHashMap<String, Object>();
        result.put("jsonrpc", "2.0");
        result.put("id", id);
        result.put("error", Map.of("code", code, "message", message));
        return result;
    }

    private static Map<String, Object> result(Object id, Object body) {
        return Map.of("jsonrpc", "2.0", "id", id, "result", body);
    }
}
