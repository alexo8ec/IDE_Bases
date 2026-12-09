package com.nexodb.util;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Imports basic TCP settings from an explicitly selected export. */
public final class ConnectionProfileImport {
    public record Preview(List<ConnectionProfile> profiles, int skipped) {
        public Preview { profiles = List.copyOf(profiles); }
    }

    private ConnectionProfileImport() {}

    public static Preview read(Path file) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) > 4 * 1024 * 1024) {
            throw new IOException("Selecciona un archivo JSON de hasta 4 MB.");
        }
        Map<String, Object> root;
        try {
            root = Json.object(Files.readString(file));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("El archivo no contiene JSON válido.");
        }
        boolean pgAdmin = root.get("Servers") instanceof Map<?, ?>;
        Object entries = root.get(pgAdmin ? "Servers" : "connections");
        if (!(entries instanceof Map<?, ?> list)) throw new IOException("Elige un JSON de pgAdmin o data-sources.json de DBeaver.");
        var profiles = new ArrayList<ConnectionProfile>();
        int skipped = 0;
        for (Object entry : list.values()) {
            ConnectionProfile profile = entry instanceof Map<?, ?> item
                    ? (pgAdmin ? pgAdmin(item) : dbeaver(item)) : null;
            if (profile == null) skipped++;
            else profiles.add(profile);
        }
        return new Preview(profiles, skipped);
    }

    private static ConnectionProfile pgAdmin(Map<?, ?> item) {
        var options = item.get("ConnectionParameters") instanceof Map<?, ?> values ? values : Map.of();
        if (enabled(item.get("UseSSHTunnel")) || enabled(item.get("KerberosAuthentication"))
                || !text(item, "Service").isBlank() || !text(item, "PostConnectionSQL").isBlank()
                || !text(item, "Role").isBlank() || !text(item, "PasswordExecCommand").isBlank()
                || options.keySet().stream().anyMatch(key -> !List.of("sslmode", "connect_timeout").contains(key))) return null;
        String ssl = text(options, "sslmode");
        if (ssl.isBlank()) ssl = text(item, "SSLMode");
        if (!List.of("", "prefer", "require", "verify-ca", "verify-full", "disable", "allow").contains(ssl)) return null;
        return basic(DatabaseType.POSTGRESQL, text(item, "Name"), text(item, "Host"),
                item.get("Port"), text(item, "MaintenanceDB"), text(item, "Username"), ssl);
    }

    private static ConnectionProfile dbeaver(Map<?, ?> item) {
        DatabaseType type = switch (text(item, "provider")) {
            case "mysql" -> text(item, "driver").startsWith("maria") ? DatabaseType.MARIADB : DatabaseType.MYSQL;
            case "mariadb" -> DatabaseType.MARIADB;
            case "postgresql" -> DatabaseType.POSTGRESQL;
            default -> null;
        };
        if (type == null || !(item.get("configuration") instanceof Map<?, ?> config)) return null;
        if (config.get("handlers") instanceof Map<?, ?> handlers && !handlers.isEmpty()
                || config.get("auth-model") instanceof String auth && !List.of("", "native", "database").contains(auth)
                || enabled(config.get("use-url")) || !text(config, "configurationType").isBlank()
                && !"MANUAL".equalsIgnoreCase(text(config, "configurationType"))) return null;
        String host = text(config, "host");
        String database = text(config, "database");
        String url = text(config, "url");
        String ssl = type == DatabaseType.MYSQL ? "VERIFY_IDENTITY" : "verify-full";
        if (!url.isBlank() && (url.contains("?") || url.contains(";") || url.contains("@"))) return null;
        return basic(type, text(item, "name"), host, config.get("port"), database, text(config, "user"), ssl);
    }

    private static ConnectionProfile basic(DatabaseType type, String name, String host, Object portValue,
                                           String database, String user, String ssl) {
        if (!host.matches("[A-Za-z0-9._-]+|\\[[0-9A-Fa-f:]+\\]")) return null;
        int port;
        try { port = portValue == null || portValue.toString().isBlank() ? type.defaultPort() : Integer.parseInt(portValue.toString()); }
        catch (NumberFormatException invalid) { return null; }
        if (port < 1 || port > 65535) return null;
        if (type == DatabaseType.POSTGRESQL && database.isBlank()) database = "postgres";
        String url;
        if (type == DatabaseType.POSTGRESQL) url = type.buildUrl(host, port, database);
        else {
            String encoded = java.net.URLEncoder.encode(database, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
            url = (type == DatabaseType.MYSQL ? "jdbc:mysql://" : "jdbc:mariadb://") + host + ":" + port + "/" + encoded;
        }
        if (!ssl.isBlank()) url += (type == DatabaseType.POSTGRESQL ? "?sslmode=" : "?sslMode=") + ssl;
        return new ConnectionProfile("", name.isBlank() ? host : name, type, host, port, database, user, url,
                type.driverClass(), "", true);
    }

    private static boolean enabled(Object value) {
        return value != null && ("true".equalsIgnoreCase(value.toString()) || "1".equals(value.toString()));
    }

    private static String text(Map<?, ?> map, String key) {
        return map.get(key) instanceof String value ? value.trim() : "";
    }
}
