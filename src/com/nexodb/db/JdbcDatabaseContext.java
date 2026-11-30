package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/** Keeps the database selected in the UI and the catalog used by JDBC in sync. */
public final class JdbcDatabaseContext {
    private JdbcDatabaseContext() {}

    public static void ensure(Connection connection, DatabaseType type, String database) throws SQLException {
        if (connection == null || database == null || database.isBlank()) return;
        // SQLite exposes one logical catalog (main) backed by the selected
        // file.  setCatalog("main") is unsupported/no-op in Xerial and must
        // never turn a valid file connection into a false context error.
        if (type == DatabaseType.SQLITE) return;
        String selected = database.trim();
        synchronized (connection) {
            String current = Objects.toString(connection.getCatalog(), "");
            if (selected.equalsIgnoreCase(current)) return;
            SQLException catalogError = null;
            try {
                connection.setCatalog(selected);
            } catch (SQLException error) {
                catalogError = error;
            }
            current = Objects.toString(connection.getCatalog(), "");
            // Some MySQL-compatible drivers accept setCatalog but keep the old
            // server-side schema. USE is the portable fallback for those drivers.
            if ((catalogError != null || !selected.equalsIgnoreCase(current))
                    && (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB)) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("USE " + quote(selected, type));
                }
                current = Objects.toString(connection.getCatalog(), "");
            }
            if (catalogError != null && type != DatabaseType.MYSQL && type != DatabaseType.MARIADB) {
                throw catalogError;
            }
            if (!selected.equalsIgnoreCase(current)) {
                throw new SQLException("La conexión no pudo cambiar a la base seleccionada '"
                        + selected + "' (base actual: '" + (current.isBlank() ? "sin seleccionar" : current) + "').");
            }
        }
    }

    public static String quote(String identifier, DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB -> "`" + identifier.replace("`", "``") + "`";
            case SQLSERVER -> "[" + identifier.replace("]", "]]" ) + "]";
            default -> "\"" + identifier.replace("\"", "\"\"") + "\"";
        };
    }
}
