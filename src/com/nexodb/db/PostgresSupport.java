package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.nexodb.util.I18n.tr;

/** PostgreSQL needs an initial database even when browsing a server. */
public final class PostgresSupport {
    private static final Pattern URL = Pattern.compile("^(jdbc:postgresql://[^/?]+)(/[^?]*)?(\\?.*)?$");

    private PostgresSupport() {}

    public static boolean needsDatabaseSelection(ConnectionProfile profile) {
        if (profile.type() != DatabaseType.POSTGRESQL || !profile.database().isBlank()) return false;
        Matcher match = URL.matcher(profile.jdbcUrl());
        if (!match.matches()) return false;
        String path = match.group(2);
        return path == null || path.equals("/") || path.equals("/postgres") || path.equals("/template1");
    }

    public static ConnectionProfile withDatabase(ConnectionProfile profile, String database) {
        return replaceDatabase(profile, database, database);
    }

    /** AdisDB editor directive. PostgreSQL itself does not accept USE. */
    public static String editorUseTarget(String statement) {
        if (!EDITOR_USE_START.matcher(statement).lookingAt()) return null;
        var match = EDITOR_USE.matcher(statement);
        if (!match.matches()) throw new IllegalArgumentException(tr("Escribe USE seguido de un nombre de base PostgreSQL."));
        String name = match.group(1);
        if (name.charAt(0) == '"') return name.substring(1, name.length()-1).replace("\"\"", "\"");
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    private static final String EDITOR_TRIVIA = "(?:\\s++|--[^\\r\\n]*(?:\\r?\\n|$)|/\\*[\\s\\S]*?\\*/)*+";
    private static final Pattern EDITOR_USE_START = Pattern.compile(EDITOR_TRIVIA + "USE(?=\\s|/\\*|--|;|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EDITOR_USE = Pattern.compile(EDITOR_TRIVIA + "USE(?=\\s|/\\*|--)"
            + EDITOR_TRIVIA + "(\"(?:[^\"]|\"\")+\"|[\\p{L}_][\\p{L}\\p{N}_$]*)"
            + EDITOR_TRIVIA + ";?" + EDITOR_TRIVIA, Pattern.CASE_INSENSITIVE);

    static ConnectionProfile initialProfile(ConnectionProfile profile) {
        Matcher match = URL.matcher(profile.jdbcUrl());
        if (profile.type() == DatabaseType.POSTGRESQL && match.matches()
                && (match.group(2) == null || match.group(2).equals("/"))) {
            String database = profile.database().isBlank() ? "postgres" : profile.database();
            return replaceDatabase(profile, database, profile.database());
        }
        return profile;
    }

    static ConnectionProfile alternateInitialProfile(ConnectionProfile profile) {
        return replaceDatabase(profile, "template1", "");
    }

    private static ConnectionProfile replaceDatabase(ConnectionProfile profile, String database, String savedDatabase) {
        Matcher match = URL.matcher(profile.jdbcUrl());
        if (!match.matches()) throw new IllegalArgumentException("La URL PostgreSQL debe indicar el servidor y el puerto.");
        String encoded = URLEncoder.encode(database, StandardCharsets.UTF_8).replace("+", "%20");
        String url = match.group(1) + "/" + encoded + (match.group(3) == null ? "" : match.group(3));
        return new ConnectionProfile(profile.id(), profile.name(), profile.type(), profile.host(), profile.port(),
                savedDatabase, profile.username(), url, profile.driverClass(), profile.driverJar(),
                profile.authenticationMode(), profile.ssh(), profile.readOnly());
    }

    public static List<String> databases(Connection connection) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT datname FROM pg_catalog.pg_database "
                     + "WHERE datallowconn AND NOT datistemplate "
                     + "AND pg_catalog.has_database_privilege(current_user, oid, 'CONNECT') ORDER BY datname")) {
            while (rows.next()) names.add(rows.getString(1));
        }
        if (names.isEmpty()) throw new SQLException("El usuario no tiene bases de datos disponibles con permiso CONNECT.");
        return List.copyOf(names);
    }

    /** Resolves the schema for a visual tool within the database of the current session. */
    public static String visualSchema(Connection connection, String database, String selectedSchema) throws SQLException {
        synchronized (connection) {
            String catalog = connection.getCatalog();
            if (database != null && !database.isBlank() && !database.equals(catalog)) {
                throw new SQLException(tr("Usa esta base antes de abrir sus herramientas visuales."));
            }
            if (selectedSchema != null && !selectedSchema.isBlank()) return selectedSchema;
            String schema = connection.getSchema();
            if (schema == null || schema.isBlank()) {
                throw new SQLException(tr("La sesión de PostgreSQL no tiene un esquema activo."));
            }
            return schema;
        }
    }
}
