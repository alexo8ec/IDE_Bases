package com.nexodb.db;

import static com.nexodb.util.I18n.tr;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Objects;

/** Executes one confirmed table operation against its explicit catalog and schema. */
public enum TableMaintenance {
    EMPTY, DROP, TRUNCATE;

    public static boolean supportsTruncate(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, SQLSERVER, ORACLE, H2, SNOWFLAKE -> true;
            default -> false;
        };
    }

    public record Command(String sql, String database, JdbcDatabaseContext.Namespace scope) {}

    public static boolean supported(DatabaseType type) {
        return type != DatabaseType.MONGODB;
    }

    public String sql(DatabaseType type, SchemaItem table) {
        if (!supported(type) || type == DatabaseType.GENERIC || table.kind() != SchemaItem.Kind.TABLE) {
            throw new IllegalArgumentException(tr("Esta operación requiere una tabla SQL."));
        }
        String name = identifier(type, table.name());
        String namespace = switch (type) {
            case MYSQL, MARIADB -> identifier(type, database(type, table));
            case SQLSERVER, SNOWFLAKE -> identifier(type, table.catalog()) + "." + identifier(type, table.schema());
            case SQLITE -> identifier(type, "main");
            default -> identifier(type, table.schema());
        };
        String qualified = namespace + "." + name;
        if (this == EMPTY) return "DELETE FROM " + qualified;
        if (this == TRUNCATE) {
            if (!supportsTruncate(type)) throw new IllegalArgumentException(tr("Este motor no admite TRUNCATE TABLE."));
            return "TRUNCATE TABLE " + qualified + (type == DatabaseType.POSTGRESQL ? " RESTRICT" : "");
        }
        return "DROP TABLE " + qualified + switch (type) {
            case POSTGRESQL, H2, SNOWFLAKE -> " RESTRICT";
            default -> "";
        };
    }

    public Command prepare(JdbcSession session, SchemaItem table) throws SQLException {
        synchronized (session.connection()) {
            return prepare(session.connection(), session.profile().type(), table);
        }
    }

    Command prepare(Connection connection, DatabaseType type, SchemaItem table) throws SQLException {
        if (table.kind() != SchemaItem.Kind.TABLE) throw new IllegalArgumentException(tr("Esta operación requiere una tabla SQL."));
        if (type == DatabaseType.GENERIC) {
            DatabaseMetaData metadata = connection.getMetaData();
            type = QueryPlan.effectiveType(type, metadata.getDatabaseProductName());
            if (type == DatabaseType.GENERIC) return genericCommand(connection, metadata, table);
        }
        if (type == DatabaseType.POSTGRESQL && (blank(table.catalog()) || !table.catalog().equals(connection.getCatalog()))) {
            throw new SQLException(tr("Abre la base PostgreSQL de la tabla antes de continuar."));
        }
        return new Command(sql(type, table), database(type, table), null);
    }

    private Command genericCommand(Connection connection, DatabaseMetaData metadata, SchemaItem table) throws SQLException {
        if (this == TRUNCATE) throw new SQLException(tr("Este motor no admite TRUNCATE TABLE."));
        var scope = JdbcDatabaseContext.Namespace.capture(connection);
        boolean catalogInSql = this == DROP ? metadata.supportsCatalogsInTableDefinitions() : metadata.supportsCatalogsInDataManipulation();
        boolean schemaInSql = this == DROP ? metadata.supportsSchemasInTableDefinitions() : metadata.supportsSchemasInDataManipulation();
        String catalog = Objects.toString(table.catalog(), "");
        String schema = Objects.toString(table.schema(), "");
        if ((!catalogInSql && !catalog.isBlank() && !catalog.equals(scope.catalog()))
                || (!schemaInSql && !schema.isBlank() && !schema.equals(scope.schema()))
                || (catalogInSql && catalog.isBlank() && !scope.catalog().isBlank())
                || (schemaInSql && schema.isBlank() && !scope.schema().isBlank())) {
            throw new SQLException(tr("No se pudo identificar la tabla con su base y esquema."));
        }
        String quote = Objects.toString(metadata.getIdentifierQuoteString(), "").trim();
        if (quote.length() > 1) throw new SQLException(tr("El controlador no ofrece delimitadores de identificadores compatibles."));
        String qualified = jdbcIdentifier(table.name(), quote);
        if (schemaInSql && !schema.isBlank()) qualified = jdbcIdentifier(schema, quote) + "." + qualified;
        if (catalogInSql && !catalog.isBlank()) {
            String separator = metadata.getCatalogSeparator();
            if (separator == null || separator.isBlank()) {
                throw new SQLException(tr("El controlador no ofrece delimitadores de identificadores compatibles."));
            }
            String quotedCatalog = jdbcIdentifier(catalog, quote);
            qualified = metadata.isCatalogAtStart() ? quotedCatalog + separator + qualified : qualified + separator + quotedCatalog;
        }
        return new Command((this == DROP ? "DROP TABLE " : "DELETE FROM ") + qualified,
                catalog.isBlank() ? (schema.isBlank() ? scope.catalog() : schema) : catalog, scope);
    }

    private static String jdbcIdentifier(String value, String quote) throws SQLException {
        if (blank(value) || value.indexOf('\0') >= 0 || (quote.isEmpty() && !value.matches("[A-Za-z_][A-Za-z0-9_]*"))) {
            throw new SQLException(tr("El controlador no ofrece delimitadores de identificadores compatibles."));
        }
        if (quote.isEmpty()) return value;
        String end = quote.equals("[") ? "]" : quote;
        return quote + value.replace(end, end + end) + end;
    }

    public void execute(JdbcSession session, SchemaItem table, Command confirmed) throws SQLException {
        var connection = session.connection();
        Command actual;
        synchronized (connection) {
            if (!session.isOpen()) throw new SQLException(tr("La conexión está cerrada."));
            if (session.profile().readOnly() || session.getReadOnly()) {
                throw new SQLException(tr("La conexión es de solo lectura."));
            }
            if (ManagedConnection.hasActiveTransaction(connection)) {
                throw new SQLException(tr("Finaliza la transacción con Commit o Rollback y activa Auto-commit antes de continuar."));
            }
            actual = prepare(connection, session.profile().type(), table);
            if (confirmed != null && !actual.equals(confirmed)) {
                throw new SQLException(tr("Cambió el contexto de la conexión. Vuelve a seleccionar la tabla."));
            }
            session.execute(actual.sql(), Integer.MAX_VALUE);
        }
        if (this == DROP) MetadataCatalog.invalidate(session, actual.database());
    }

    void execute(JdbcSession session, SchemaItem table) throws SQLException {
        execute(session, table, null);
    }

    private static String database(DatabaseType type, SchemaItem table) {
        if (type == DatabaseType.SQLITE) return "main";
        return blank(table.catalog()) ? table.schema() : table.catalog();
    }

    private static String identifier(DatabaseType type, String value) {
        if (blank(value) || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(tr("No se pudo identificar la tabla con su base y esquema."));
        }
        return switch (type) {
            case SQLSERVER -> StoredObjectService.quoteSqlServer(value);
            case MYSQL, MARIADB -> "`" + value.replace("`", "``") + "`";
            default -> "\"" + value.replace("\"", "\"\"") + "\"";
        };
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
