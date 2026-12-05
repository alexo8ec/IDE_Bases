package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.regex.Pattern;

/** Keeps the database selected in the UI and the catalog used by JDBC in sync. */
public final class JdbcDatabaseContext {
    private static final String COMMENT = "/\\*(?![!+]|[mM]!).*?\\*/";
    private static final String MYSQL_TRIVIA = "(?:[\\s\\uFEFF]++|" + COMMENT
            + "|#[^\\r\\n]*+|--(?=\\s|$)[^\\r\\n]*+)*";
    private static final String SQL_SERVER_TRIVIA = "(?:[\\s\\uFEFF]++|" + COMMENT + "|--[^\\r\\n]*+)*";
    private static final String USE_KEYWORD = "USE(?![\\p{L}\\p{N}_$#])";
    private static final Pattern USE_START = Pattern.compile(SQL_SERVER_TRIVIA + USE_KEYWORD,
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern MYSQL_USE = usePattern(MYSQL_TRIVIA, "`(?:``|[^`])+`|[\\p{L}\\p{N}_$]+");
    private static final Pattern SQL_SERVER_USE = usePattern(SQL_SERVER_TRIVIA, "\\[(?:]]|[^\\]])+\\]|[\\p{L}\\p{N}_#$]+");

    private JdbcDatabaseContext() {}

    public record Namespace(String catalog, String schema) {
        public static Namespace capture(Connection connection) {
            return new Namespace(readName(connection, true), readName(connection, false));
        }

        private static String readName(Connection connection, boolean catalog) {
            try {
                return Objects.toString(catalog ? connection.getCatalog() : connection.getSchema(), "");
            } catch (SQLException | UnsupportedOperationException | AbstractMethodError unavailable) {
                return "";
            }
        }
    }

    static String oracleSchema(Connection connection) throws SQLException {
        try (var query = connection.createStatement()) {
            query.setQueryTimeout(5);
            try (var rows = query.executeQuery("SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL")) {
                String schema = rows.next() ? rows.getString(1) : null;
                if (schema != null && !schema.isBlank()) return schema;
            }
        }
        throw new SQLException("No se pudo identificar el esquema activo de Oracle.");
    }

    public static boolean supportsUse(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB || type == DatabaseType.SQLSERVER;
    }

    public static boolean isUseStatement(String sql) {
        if (USE_START.matcher(sql).lookingAt()) return true;
        if (sql.indexOf('#') < 0 && !sql.contains("/*!") && !sql.contains("/*M!")) return false;
        var tokens = SqlScriptTools.tokens(sql);
        return !tokens.isEmpty() && tokens.get(0).is("USE") && sql.regionMatches(true, tokens.get(0).start(), "USE", 0, 3);
    }

    private static Pattern usePattern(String trivia, String identifier) {
        return Pattern.compile(trivia + USE_KEYWORD + trivia + "(" + identifier + ")" + trivia + ";?" + trivia,
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /** Use JDBC for explicit switches so the driver and the managed connection track the same catalog. */
    public static boolean applyUse(Connection connection, DatabaseType type, String sql) throws SQLException {
        if (!supportsUse(type)) return false;
        var directive = (type == DatabaseType.SQLSERVER ? SQL_SERVER_USE : MYSQL_USE).matcher(sql);
        if (!directive.matches()) return false;
        String name = directive.group(1);
        char opening = name.charAt(0);
        if (opening == '[' || opening == '`') {
            char closing = name.charAt(name.length() - 1);
            name = name.substring(1, name.length() - 1).replace(String.valueOf(closing).repeat(2), String.valueOf(closing));
        }
        ensure(connection, type, name);
        return true;
    }

    public static void ensure(Connection connection, DatabaseType type, String database) throws SQLException {
        if (connection == null || database == null || database.isBlank()) return;
        // SQLite exposes one logical catalog (main) backed by the selected
        // file.  setCatalog("main") is unsupported/no-op in Xerial and must
        // never turn a valid file connection into a false context error.
        if (type == DatabaseType.SQLITE) return;
        String selected = database;
        synchronized (connection) {
            String current = Objects.toString(connection.getCatalog(), "");
            if (matches(selected, current, type)) return;
            SQLException catalogError = null;
            try {
                connection.setCatalog(selected);
            } catch (SQLException error) {
                catalogError = error;
            }
            current = Objects.toString(connection.getCatalog(), "");
            // Some MySQL-compatible drivers accept setCatalog but keep the old
            // server-side schema. USE is the portable fallback for those drivers.
            if ((catalogError != null || !matches(selected, current, type))
                    && (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("USE " + quote(selected, type));
                }
                current = Objects.toString(connection.getCatalog(), "");
            }
            if (catalogError != null && type != DatabaseType.MYSQL && type != DatabaseType.MARIADB) {
                throw catalogError;
            }
            if (!matches(selected, current, type)) {
                throw new SQLException("La conexión no pudo cambiar a la base seleccionada '"
                        + selected + "' (base actual: '" + (current.isBlank() ? "sin seleccionar" : current) + "').");
            }
        }
    }

    private static boolean matches(String requested, String current, DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB
                ? requested.equals(current) : requested.equalsIgnoreCase(current);
    }

    public static String quote(String identifier, DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB -> "`" + identifier.replace("`", "``") + "`";
            case SQLSERVER -> "[" + identifier.replace("]", "]]" ) + "]";
            default -> "\"" + identifier.replace("\"", "\"\"") + "\"";
        };
    }
}
