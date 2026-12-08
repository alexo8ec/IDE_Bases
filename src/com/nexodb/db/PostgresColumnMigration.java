package com.nexodb.db;

import com.nexodb.db.SchemaMetadataReader.ColumnDef;
import com.nexodb.model.DatabaseType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Produces reviewable PostgreSQL statements for ordinary built-in columns. */
public final class PostgresColumnMigration {
    private static final Set<String> BUILTIN = Set.of("smallint", "integer", "bigint", "boolean", "text",
            "real", "double precision", "date", "bytea", "uuid", "json", "jsonb");
    private static final Pattern PORTABLE_DEFAULT = Pattern.compile(
            "(?i)(?:null|true|false|[-+]?[0-9]+(?:\\.[0-9]+)?|current_timestamp(?:\\([0-6]\\))?|"
            + "'(?:''|[^'\\\\\\r\\n])*')(?:\\s*::(?:character varying|character|text|smallint|integer|bigint|numeric|boolean|date))?");

    private PostgresColumnMigration() {}

    public record ColumnKey(String table, String column) {}

    public static Set<ColumnKey> ordinaryColumns(JdbcSession session, String schema) throws SQLException {
        var sql = """
                SELECT c.relname, a.attname, tn.nspname
                FROM pg_catalog.pg_attribute a
                JOIN pg_catalog.pg_class c ON a.attrelid = c.oid
                JOIN pg_catalog.pg_namespace n ON c.relnamespace = n.oid
                JOIN pg_catalog.pg_type t ON a.atttypid = t.oid
                JOIN pg_catalog.pg_namespace tn ON t.typnamespace = tn.oid
                WHERE n.nspname = ? AND c.relkind IN ('r', 'p')
                  AND a.attnum > 0 AND NOT a.attisdropped
                """;
        var columns = new HashSet<ColumnKey>();
        var names = new HashSet<ColumnKey>();
        var tables = new java.util.HashMap<String, String>();
        synchronized (session.connection()) {
            try (var query = session.connection().prepareStatement(sql)) {
                query.setString(1, schema);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        if (Thread.currentThread().isInterrupted()) throw new SQLException("Lectura de catálogo cancelada.");
                        String table = rows.getString(1), column = rows.getString(2);
                        String foldedTable = table.toLowerCase(Locale.ROOT);
                        String previous = tables.putIfAbsent(foldedTable, table);
                        if (previous != null && !previous.equals(table)
                                || !names.add(new ColumnKey(foldedTable, column.toLowerCase(Locale.ROOT)))) {
                            throw new SQLException("Hay nombres de tablas o columnas que difieren solo en mayúsculas.");
                        }
                        if ("pg_catalog".equals(rows.getString(3))) columns.add(new ColumnKey(table, column));
                    }
                }
            }
        }
        return Set.copyOf(columns);
    }

    public static List<String> draft(String schema, String table, ColumnDef source, ColumnDef target) {
        String desiredType = ordinaryType(source);
        if (desiredType == null || source.defaultValue() != null && !portableDefault(source.defaultValue())) return List.of();
        String alter = "ALTER TABLE " + identifier(schema) + "." + identifier(table);
        String column = identifier(source.name());
        if (target == null) {
            return List.of(alter + " ADD COLUMN " + column + " " + desiredType
                    + (source.defaultValue() == null ? "" : " DEFAULT " + source.defaultValue())
                    + (source.nullable() ? "" : " NOT NULL") + ";");
        }
        String existingType = ordinaryType(target);
        if (existingType == null || !source.name().equals(target.name())) return List.of();
        String modify = alter + " ALTER COLUMN " + column + " ";
        List<String> steps = new ArrayList<>();
        boolean typeChanged = !desiredType.equals(existingType);
        boolean defaultChanged = !Objects.equals(source.defaultValue(), target.defaultValue());
        if (typeChanged && target.defaultValue() != null) steps.add(modify + "DROP DEFAULT;");
        if (typeChanged) steps.add(modify + "TYPE " + desiredType + ";");
        if (source.defaultValue() != null && (typeChanged || defaultChanged)) {
            steps.add(modify + "SET DEFAULT " + source.defaultValue() + ";");
        } else if (!typeChanged && defaultChanged) {
            steps.add(modify + "DROP DEFAULT;");
        }
        if (source.nullable() != target.nullable()) {
            steps.add(modify + (source.nullable() ? "DROP" : "SET") + " NOT NULL;");
        }
        return List.copyOf(steps);
    }

    private static boolean portableDefault(String sql) {
        return sql.length() <= 2048 && PORTABLE_DEFAULT.matcher(sql.strip()).matches();
    }

    private static String ordinaryType(ColumnDef column) {
        if (column.generated() || column.hidden() || "YES".equalsIgnoreCase(column.autoIncrement())) return null;
        String type = Objects.toString(column.type(), "").toLowerCase(Locale.ROOT);
        if (type.equals("int2")) type = "smallint";
        if (type.equals("int4")) type = "integer";
        if (type.equals("int8")) type = "bigint";
        if (type.equals("bool")) type = "boolean";
        if (type.equals("float4")) type = "real";
        if (type.equals("float8")) type = "double precision";
        if (BUILTIN.contains(type)) return "pg_catalog." + switch (type) {
            case "smallint" -> "int2";
            case "integer" -> "int4";
            case "bigint" -> "int8";
            case "boolean" -> "bool";
            case "real" -> "float4";
            case "double precision" -> "float8";
            default -> type;
        };
        if (type.equals("numeric") || type.equals("decimal")) {
            if (column.size() == 0) return "pg_catalog.numeric";
            if (column.size() > 0 && column.size() <= 1000 && column.decimals() >= -1000
                    && column.decimals() <= 1000) return "pg_catalog.numeric(" + column.size() + "," + column.decimals() + ")";
        }
        if (type.equals("varchar") || type.equals("bpchar")) {
            if (type.equals("varchar") && column.size() == Integer.MAX_VALUE) return "pg_catalog.varchar";
            if (column.size() > 0 && column.size() <= 10_485_760) return "pg_catalog." + type + "(" + column.size() + ")";
        }
        return null;
    }

    private static String identifier(String value) {
        return ExplorerSql.identifier(DatabaseType.POSTGRESQL, value);
    }
}
