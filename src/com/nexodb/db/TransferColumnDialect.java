package com.nexodb.db;

import com.nexodb.db.TableCopyService.ColumnDef;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import java.sql.Types;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Logical types that JDBC type numbers alone cannot distinguish during a transfer. */
final class TransferColumnDialect {
    private static final Pattern LITERAL = Pattern.compile(
            "(?is)^('(?:[^']|'')*')(?:\\s*::\\s*(?:pg_catalog\\.)?(uuid|jsonb?|text|varchar|character varying))?$");
    private static final Pattern PARENTHESIZED_UUID = Pattern.compile(
            "(?i)^\\(+\\s*N?('[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}')\\s*\\)+$");

    private TransferColumnDialect() {}

    static boolean uuid(ColumnDef column) {
        return switch (name(column)) { case "UUID", "UNIQUEIDENTIFIER" -> true; default -> false; };
    }

    static boolean json(ColumnDef column) {
        return switch (name(column)) { case "JSON", "JSONB" -> true; default -> false; };
    }

    static boolean unsignedBigInt(ColumnDef column) {
        return name(column).startsWith("BIGINT") && name(column).endsWith(" UNSIGNED");
    }

    static boolean needsTypedBinding(ColumnDef column) {
        return uuid(column) || json(column) || unsignedBigInt(column);
    }

    static String type(ColumnDef column, DatabaseType target) {
        if (uuid(column)) return switch (target) {
            case POSTGRESQL, H2 -> "UUID";
            case SQLSERVER -> "UNIQUEIDENTIFIER";
            case SQLITE -> "TEXT";
            case ORACLE -> "VARCHAR2(36)";
            default -> "CHAR(36)";
        };
        if (json(column)) return switch (target) {
            case POSTGRESQL -> name(column);
            case MYSQL, MARIADB -> "JSON";
            case SQLSERVER -> "NVARCHAR(MAX)";
            case SQLITE -> "TEXT";
            default -> "CLOB";
        };
        if (text(column) && (name(column).equals("TEXT") || column.size() == Integer.MAX_VALUE)) {
            return switch (target) {
                case SQLSERVER -> "NVARCHAR(MAX)";
                case MYSQL, MARIADB -> "LONGTEXT";
                case ORACLE -> "CLOB";
                default -> "TEXT";
            };
        }
        if (!name(column).endsWith(" UNSIGNED")) return null;
        if ((target == DatabaseType.MYSQL || target == DatabaseType.MARIADB)
                && name(column).matches("(TINYINT|SMALLINT|MEDIUMINT|INT|INTEGER|BIGINT) UNSIGNED")) {
            return name(column);
        }
        if (unsignedBigInt(column)) return target == DatabaseType.SQLITE ? "TEXT" : "DECIMAL(20,0)";
        var name = name(column);
        if (name.startsWith("MEDIUMINT") || name.startsWith("SMALLINT"))
            return target == DatabaseType.ORACLE ? "NUMBER(10)" : "INTEGER";
        if (name.startsWith("INT")) return target == DatabaseType.ORACLE ? "NUMBER(19)" : "BIGINT";
        if (name.startsWith("TINYINT")) return target == DatabaseType.ORACLE ? "NUMBER(5)" : "SMALLINT";
        return null;
    }

    static boolean hasSpecialDefault(ColumnDef column) {
        return uuid(column) || json(column) || (text(column) && column.defaultValue() != null
                && column.defaultValue().contains("::"));
    }

    static String defaultLiteral(ColumnDef column, String original, DatabaseType source, DatabaseType target) {
        if (source == DatabaseType.SQLSERVER && uuid(column)) {
            var wrapped = PARENTHESIZED_UUID.matcher(original);
            if (wrapped.matches()) original = wrapped.group(1);
        }
        var match = LITERAL.matcher(original);
        if (!match.matches()) return null;
        String literal = match.group(1);
        String cast = match.group(2) == null ? "" : match.group(2).toLowerCase(Locale.ROOT);
        if (uuid(column)) {
            if (!cast.isEmpty() && !cast.equals("uuid")) return null;
            String value = literal.substring(1, literal.length() - 1);
            try { return "'" + UUID.fromString(value) + "'"; }
            catch (IllegalArgumentException error) { return null; }
        }
        if (json(column)) {
            if (!cast.isEmpty() && !cast.equals("json") && !cast.equals("jsonb")) return null;
            if ((target == DatabaseType.MYSQL || target == DatabaseType.MARIADB) && literal.contains("\\")) return null;
            if (target == DatabaseType.MYSQL) return "(" + literal + ")";
        } else if (!cast.equals("text") && !cast.equals("varchar") && !cast.equals("character varying")) {
            return null;
        }
        if ((target == DatabaseType.MYSQL || target == DatabaseType.MARIADB) && literal.contains("\\")) return null;
        return target == DatabaseType.SQLSERVER ? "N" + literal : literal;
    }

    static boolean sameJson(Object left, Object right) {
        if (!(left instanceof String a) || !(right instanceof String b)) return false;
        try {
            return java.util.Objects.equals(Json.object("{\"data\":" + a + "}").get("data"),
                    Json.object("{\"data\":" + b + "}").get("data"));
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }

    private static boolean text(ColumnDef column) {
        return switch (column.jdbcType()) {
            case Types.CHAR, Types.NCHAR, Types.VARCHAR, Types.NVARCHAR, Types.LONGVARCHAR,
                    Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB -> true;
            default -> false;
        };
    }

    private static String name(ColumnDef column) {
        return column.typeName() == null ? "" : column.typeName().strip().toUpperCase(Locale.ROOT);
    }
}
