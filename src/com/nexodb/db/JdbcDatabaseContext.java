package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.regex.Pattern;

import static com.nexodb.util.I18n.tr;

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

    public static String oracleSchema(Connection connection) throws SQLException {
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
            if (type == DatabaseType.H2) {
                if (selected.equals(connection.getCatalog())) return;
                selectH2Schema(connection, selected);
                return;
            }
            if (type == DatabaseType.ORACLE) {
                selectOracleSchema(connection, selected);
                return;
            }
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

    /** Confirms the starting namespace of a scheduled operation on its dedicated session. */
    public static void selectTaskTarget(JdbcSession session, String selected) throws SQLException {
        if (selected == null || selected.isBlank() || selected.indexOf('\0') >= 0)
            throw new SQLException(tr("Indica una base o esquema para la tarea."));
        Connection connection = session.connection();
        DatabaseType type = session.profile().type();
        switch (type) {
            case MYSQL, MARIADB -> {
                selectMysqlTaskCatalog(connection, selected, type);
            }
            case SQLSERVER -> {
                if (!selected.equals(queryName(connection, "SELECT DB_NAME()"))) {
                    connection.setCatalog(selected);
                }
                verifyTaskTarget(selected, queryName(connection, "SELECT DB_NAME()"));
            }
            case POSTGRESQL -> verifyTaskTarget(selected, queryName(connection, "SELECT current_database()"));
            case ORACLE -> selectOracleSchema(connection, selected);
            case H2 -> selectH2Schema(connection, selected);
            case SQLITE -> verifySqliteTaskFile(connection, selected);
            default -> ensure(connection, type, selected);
        }
    }

    private static void selectMysqlTaskCatalog(Connection connection, String selected, DatabaseType type)
            throws SQLException {
        String current = queryName(connection, "SELECT DATABASE()");
        if (selected.equals(current)) return;
        SQLException catalogFailure = null;
        try {
            // Connector/J tracks the catalog independently of a raw USE executed on a Statement.
            connection.setCatalog(selected);
        } catch (SQLException failure) {
            if (failure.getSQLState() != null && failure.getSQLState().startsWith("08")) throw failure;
            catalogFailure = failure;
        }
        try {
            current = queryName(connection, "SELECT DATABASE()");
            if (!selected.equals(current)) {
                changeContext(connection, "USE " + quote(selected, type));
                current = queryName(connection, "SELECT DATABASE()");
            }
            verifyTaskTarget(selected, current);
        } catch (SQLException failure) {
            if (catalogFailure != null) failure.addSuppressed(catalogFailure);
            throw failure;
        }
    }

    private static void selectOracleSchema(Connection connection, String selected) throws SQLException {
        synchronized (connection) {
            String actual = oracleSchema(connection);
            if (!selected.equals(actual)) {
                changeContext(connection, "ALTER SESSION SET CURRENT_SCHEMA = " + quote(selected, DatabaseType.ORACLE));
                actual = oracleSchema(connection);
            }
            verifyTaskTarget(selected, actual);
            ManagedConnection.verifiedSchema(connection, actual);
        }
    }

    private static void selectH2Schema(Connection connection, String selected) throws SQLException {
        String requested = selected;
        if (selected.length() >= 2 && selected.startsWith("\"") && selected.endsWith("\"")) {
            requested = selected.substring(1, selected.length() - 1).replace("\"\"", "\"");
            if (requested.isBlank() || !selected.equals(quote(requested, DatabaseType.H2)))
                throw new SQLException(tr("Indica una base o esquema para la tarea."));
        }
        String current = queryName(connection, "SELECT CURRENT_SCHEMA");
        if (requested.equals(current)) return;
        if (selected.equals(connection.getCatalog()) && !current.isBlank()) {
            // Older callers passed the H2 catalog name for work in the current schema.
            try (var schemas = connection.getMetaData().getSchemas()) {
                while (schemas.next()) {
                    if (selected.equals(schemas.getString("TABLE_SCHEM"))) {
                        throw new SQLException(tr("El catálogo y un esquema de H2 tienen el mismo nombre. Selecciona el esquema entre comillas."));
                    }
                }
            }
            return;
        }
        connection.setSchema(requested);
        verifyTaskTarget(requested, queryName(connection, "SELECT CURRENT_SCHEMA"));
    }

    private static void verifySqliteTaskFile(Connection connection, String selected) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA database_list")) {
            while (rows.next()) {
                if (!"main".equals(rows.getString("name"))) continue;
                if ("main".equalsIgnoreCase(selected) || sameLocalFile(selected, rows.getString("file"))) return;
                break;
            }
        }
        throw new SQLException(tr("El destino de SQLite no coincide con la base principal del archivo abierto."));
    }

    private static boolean sameLocalFile(String requested, String actual) {
        if (actual == null || actual.isBlank()) return false;
        try {
            return Path.of(requested).toAbsolutePath().normalize().equals(Path.of(actual).toAbsolutePath().normalize());
        } catch (InvalidPathException ignored) {
            return false;
        }
    }

    private static void changeContext(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(5);
            statement.execute(sql);
        }
    }

    private static String queryName(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(5);
            try (var rows = statement.executeQuery(sql)) {
                return rows.next() ? Objects.toString(rows.getString(1), "") : "";
            }
        }
    }

    private static void verifyTaskTarget(String expected, String actual) throws SQLException {
        if (!expected.equals(actual))
            throw new SQLException(String.format(tr("El destino de la tarea no coincide con el de la sesión. Esperado: %s. Activo: %s."),
                    expected, actual.isBlank() ? tr("sin seleccionar") : actual));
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
