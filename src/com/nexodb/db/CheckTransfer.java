package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Discovers enforced checks and renders them inside a new table definition. */
public final class CheckTransfer {
    private record Check(String name, String expression, boolean validated) {}
    public record Definition(List<String> clauses, List<String> warnings) {}
    private static final Set<String> PREDICATE_WORDS = Set.of("AND", "OR", "NOT", "IS", "NULL", "BETWEEN", "IN");
    private static final Set<String> OPERATORS = Set.of("(", ")", "<", ">", "=", "!", "-", "+", ",");
    private CheckTransfer() {}

    public static Definition read(JdbcSession source, SchemaItem table, JdbcSession target,
                                  String quote, Map<String, Boolean> numericColumns,
                                  TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return read(source.connection(), source.profile().type(), table, target.connection(), target.profile().type(),
                quote, numericColumns, mode);
    }

    static Definition read(Connection source, DatabaseType origin, SchemaItem table, Connection destination, DatabaseType target,
                           String quote, Map<String, Boolean> numericColumns,
                           TransferCompatibilityPolicy.Mode mode) throws SQLException {
        List<String> clauses = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<Check> checks = catalogChecks(source, table, origin);
        boolean canEnforce = checks.isEmpty() || honorsChecks(destination, target);
        for (Check check : checks) {
            String expression = check.expression();
            if (expression != null && origin != target) expression = portable(expression, quote, numericColumns);
            if (!canEnforce || !check.validated() || expression == null) {
                String warning = "CHECK " + check.name() + " requiere adaptación para conservar su validación.";
                if (mode != TransferCompatibilityPolicy.Mode.BEST_EFFORT) throw new SQLException(warning);
                warnings.add(warning);
                continue;
            }
            clauses.add("CHECK (" + expression + ")");
        }
        return new Definition(List.copyOf(clauses), List.copyOf(warnings));
    }

    private static String portable(String expression, String quote, Map<String, Boolean> numericColumns) {
        List<QueryEditSupport.Token> tokens = QueryEditSupport.tokenize(expression);
        StringBuilder result = new StringBuilder(expression);
        boolean hasColumn = false;
        for (int i = tokens.size() - 1; i >= 0; i--) {
            var token = tokens.get(i);
            if (token.name() && Boolean.TRUE.equals(numericColumns.get(token.value()))) {
                result.replace(token.start(), token.end(), IndexTransfer.quoted(token.value(), quote));
                hasColumn = true;
            } else if (!token.identifier() && (token.value().matches("[0-9]{1,9}")
                    || OPERATORS.contains(token.value())
                    || PREDICATE_WORDS.contains(token.value().toUpperCase(Locale.ROOT)))) {
                continue;
            } else return null;
        }
        return hasColumn ? result.toString() : null;
    }

    private static List<Check> catalogChecks(Connection source, SchemaItem table, DatabaseType type) throws SQLException {
        String namespace = table.schema();
        String catalog = table.catalog();
        if (type == DatabaseType.MYSQL && source.getMetaData().getDatabaseProductVersion()
                .toLowerCase(Locale.ROOT).contains("mariadb")) type = DatabaseType.MARIADB;
        String query = switch (type) {
            case SQLITE -> null;
            case POSTGRESQL -> """
                    SELECT c.conname, pg_catalog.pg_get_expr(c.conbin, c.conrelid),
                           c.convalidated AND COALESCE((to_jsonb(c)->>'conenforced')::boolean, true)
                    FROM pg_catalog.pg_constraint c JOIN pg_catalog.pg_class t ON t.oid=c.conrelid
                    JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
                    WHERE c.contype='c' AND n.nspname=COALESCE(?, current_schema()) AND t.relname=?
                    """;
            case SQLSERVER -> """
                    SELECT c.name, c.definition,
                           CASE WHEN c.is_disabled=0 AND c.is_not_trusted=0 AND c.is_not_for_replication=0 THEN 1 ELSE 0 END
                    FROM %1$ssys.check_constraints c JOIN %1$ssys.tables t ON t.object_id=c.parent_object_id
                    JOIN %1$ssys.schemas s ON s.schema_id=t.schema_id
                    WHERE s.name=COALESCE(?, 'dbo') AND t.name=?
                    """.formatted(catalog == null || catalog.isBlank() ? "" : IndexTransfer.quoted(catalog, "[") + ".");
            case MARIADB -> """
                    SELECT CONSTRAINT_NAME, CHECK_CLAUSE, 1 FROM information_schema.CHECK_CONSTRAINTS
                    WHERE CONSTRAINT_SCHEMA=COALESCE(?, DATABASE()) AND TABLE_NAME=?
                    """;
            case MYSQL -> """
                    SELECT t.CONSTRAINT_NAME, c.CHECK_CLAUSE, CASE WHEN t.ENFORCED='YES' THEN 1 ELSE 0 END
                    FROM information_schema.TABLE_CONSTRAINTS t JOIN information_schema.CHECK_CONSTRAINTS c
                    ON c.CONSTRAINT_SCHEMA=t.CONSTRAINT_SCHEMA AND c.CONSTRAINT_NAME=t.CONSTRAINT_NAME
                    WHERE t.CONSTRAINT_TYPE='CHECK' AND t.TABLE_SCHEMA=COALESCE(?, DATABASE()) AND t.TABLE_NAME=?
                    """;
            case H2 -> """
                    SELECT t.CONSTRAINT_NAME, c.CHECK_CLAUSE, 1
                    FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS t JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS c
                    ON c.CONSTRAINT_CATALOG=t.CONSTRAINT_CATALOG AND c.CONSTRAINT_SCHEMA=t.CONSTRAINT_SCHEMA
                       AND c.CONSTRAINT_NAME=t.CONSTRAINT_NAME
                    WHERE t.CONSTRAINT_TYPE='CHECK' AND t.TABLE_SCHEMA=COALESCE(?, CURRENT_SCHEMA) AND t.TABLE_NAME=?
                    """;
            default -> null;
        };
        if (type == DatabaseType.SQLITE) return sqliteChecks(source, table);
        if (query == null) return List.of();
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
            if (catalog != null && !catalog.isBlank()) namespace = catalog;
            if (type == DatabaseType.MYSQL && !mysqlEnforcesChecks(source)) return List.of();
        }
        List<Check> result = new ArrayList<>();
        try (var statement = source.prepareStatement(query)) {
            statement.setString(1, namespace == null || namespace.isBlank() ? null : namespace);
            statement.setString(2, table.name());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) result.add(new Check(rows.getString(1), rows.getString(2), rows.getBoolean(3)));
            }
        }
        return result;
    }

    private static boolean honorsChecks(Connection destination, DatabaseType target) throws SQLException {
        if (target == DatabaseType.MYSQL && destination.getMetaData().getDatabaseProductVersion()
                .toLowerCase(Locale.ROOT).contains("mariadb")) target = DatabaseType.MARIADB;
        return switch (target) {
            case POSTGRESQL, SQLSERVER, ORACLE, H2 -> true;
            case MYSQL -> mysqlEnforcesChecks(destination);
            case SQLITE, MARIADB -> {
                try (var statement = destination.createStatement();
                     var rows = statement.executeQuery(target == DatabaseType.SQLITE
                             ? "PRAGMA ignore_check_constraints" : "SELECT @@check_constraint_checks")) {
                    yield rows.next() && rows.getBoolean(1) == (target == DatabaseType.MARIADB);
                }
            }
            default -> false;
        };
    }

    private static boolean mysqlEnforcesChecks(Connection connection) throws SQLException {
        var metadata = connection.getMetaData();
        int major = metadata.getDatabaseMajorVersion();
        if (major != 8 || metadata.getDatabaseMinorVersion() != 0) return major >= 8;
        var version = java.util.regex.Pattern.compile("^8[.]0[.]([0-9]+)").matcher(metadata.getDatabaseProductVersion());
        return version.find() && Integer.parseInt(version.group(1)) >= 16;
    }

    private static List<Check> sqliteChecks(Connection source, SchemaItem table) throws SQLException {
        String namespace = table.schema();
        if (namespace == null || namespace.isBlank()) namespace = table.catalog();
        if (namespace == null || namespace.isBlank()) namespace = "main";
        try (var statement = source.prepareStatement("SELECT sql FROM "
                + IndexTransfer.quoted(namespace, "\"") + ".sqlite_schema WHERE type='table' AND name=?")) {
            statement.setString(1, table.name());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? sqliteChecks(rows.getString(1)) : List.of();
            }
        }
    }

    private static List<Check> sqliteChecks(String sql) throws SQLException {
        if (sql == null) return List.of();
        var tokens = QueryEditSupport.tokenize(sql);
        List<Check> checks = new ArrayList<>();
        int depth = 0;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            if (token.keyword(")")) depth--;
            if (depth != 1 || !token.keyword("CHECK") || !tokens.get(i + 1).keyword("(")) continue;
            int start = tokens.get(++i).end();
            int expressionDepth = 1;
            while (++i < tokens.size() && expressionDepth > 0) {
                if (tokens.get(i).keyword("(")) expressionDepth++;
                if (tokens.get(i).keyword(")")) expressionDepth--;
                if (expressionDepth == 0) break;
            }
            if (expressionDepth != 0) throw new SQLException("No se pudo leer una restricción CHECK de SQLite.");
            checks.add(new Check(Integer.toString(checks.size() + 1), sql.substring(start, tokens.get(i).start()), true));
        }
        return checks;
    }
}
