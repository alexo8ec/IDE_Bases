package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Generates reviewable routine DDL for explicitly supported signatures and bodies. */
public final class RoutineTransfer {
    private static final String IDENTIFIER = "[A-Za-z_][A-Za-z_0-9]*";
    private static final Pattern MYSQL_RETURN = Pattern.compile(
            "(?is)^\\s*CREATE\\s+FUNCTION\\s+" + IDENTIFIER + "\\s*\\(([^()]*)\\)\\s*RETURNS\\s+(?:INT|INTEGER)\\s+"
            + "(?:(?:DETERMINISTIC|NO\\s+SQL|SQL\\s+SECURITY\\s+INVOKER)\\s+)*"
            + "(?:BEGIN\\s+RETURN\\s+([^;]+);\\s*END|RETURN\\s+([^;]+))\\s*;?\\s*$");
    private static final Pattern PARAMETER = Pattern.compile("(?i)^\\s*(" + IDENTIFIER + ")\\s+(?:INT|INTEGER)\\s*$");
    private static final Pattern EXPRESSION_TOKEN = Pattern.compile(IDENTIFIER + "|[0-9]{1,10}|[+*() -]+");

    private RoutineTransfer() {}

    public static boolean supported(DatabaseType source, DatabaseType target, SchemaItem.Kind kind) {
        if (kind != SchemaItem.Kind.FUNCTION && kind != SchemaItem.Kind.PROCEDURE) return false;
        return mysql(source) && (mysql(target) || (kind == SchemaItem.Kind.FUNCTION
                && (target == DatabaseType.POSTGRESQL || target == DatabaseType.SQLSERVER)))
                || source == DatabaseType.SQLSERVER && target == DatabaseType.SQLSERVER;
    }

    public static String draft(DatabaseType source, DatabaseType target, SchemaItem.Kind kind,
                               String ddl, String namespace, String name) {
        return draft(source, target, kind, ddl, "", namespace, name);
    }

    public static String draft(DatabaseType source, DatabaseType target, SchemaItem.Kind kind,
                               String ddl, String sourceNamespace, String namespace, String name) {
        if (!supported(source, target, kind)) throw new IllegalArgumentException("La ruta de transferencia de rutinas no está disponible.");
        String quote = mysql(target) ? "`" : target == DatabaseType.SQLSERVER ? "[" : "\"";
        String qualified = IndexTransfer.quoted(namespace, quote) + "." + IndexTransfer.quoted(name, quote);
        String header = "-- Revisa la firma, permisos, dependencias y resultados en el motor de destino.\n";
        if (mysql(target)) {
            String renamed = StoredObjectService.withName(SqlScriptTools.withoutDefiner(ddl), kind, qualified);
            int start = StoredObjectService.header(renamed, kind).end();
            var dependencies = SqlScriptTools.mysqlRoutineDependencies(renamed.substring(start), sourceNamespace, namespace);
            renamed = renamed.substring(0, start) + dependencies.sql();
            if (dependencies.remapped() > 0) header += "-- Referencias explícitas a la base de origen remapeadas: "
                    + dependencies.remapped() + ".\n";
            if (!dependencies.external().isEmpty()) {
                header += "-- Dependencias externas que debes comprobar: "
                        + dependencies.external().stream().map(value -> value.replaceAll("[\\r\\n]", " ")).collect(java.util.stream.Collectors.joining(", "))
                        + ".\n";
            }
            if (dependencies.unresolvedDynamic() > 0) {
                header += "-- SQL dinámico pendiente de revisión manual: " + dependencies.unresolvedDynamic()
                        + " instrucciones PREPARE o EXECUTE IMMEDIATE.\n";
            }
            return header + StoredObjectService.exportSql(new StoredObjectService.Definition(renamed, "", "", ""), target);
        }
        if (source == DatabaseType.SQLSERVER) {
            return header + StoredObjectService.withName(ddl, kind, qualified).stripTrailing() + "\nGO\n";
        }
        // Replace the source name before matching so quoted or qualified names never
        // become part of the target expression or parameter list.
        String definition = StoredObjectService.withName(SqlScriptTools.withoutDefiner(ddl), kind, "adisdb_source");
        var signature = MYSQL_RETURN.matcher(definition);
        if (!signature.matches()) throw unsupported();
        var parameters = new LinkedHashMap<String, String>();
        if (!signature.group(1).isBlank()) {
            for (String value : signature.group(1).split(",", -1)) {
                var parameter = PARAMETER.matcher(value);
                if (!parameter.matches()) throw unsupported();
                String original = parameter.group(1).toLowerCase(Locale.ROOT);
                if (parameters.putIfAbsent(original, "adisdb_p" + (parameters.size() + 1)) != null) throw unsupported();
            }
        }
        String body = signature.group(2) != null ? signature.group(2) : signature.group(3);
        var tokens = EXPRESSION_TOKEN.matcher(body);
        StringBuilder translated = new StringBuilder();
        int cursor = 0;
        while (tokens.find()) {
            if (tokens.start() != cursor) throw unsupported();
            String token = tokens.group();
            if (token.matches(IDENTIFIER)) {
                String parameter = parameters.get(token.toLowerCase(Locale.ROOT));
                if (parameter == null) throw unsupported();
                translated.append(target == DatabaseType.SQLSERVER ? "@" : "").append(parameter);
            } else {
                // Whitespace between operators prevents a comment token such as --.
                if (token.contains("--")) throw unsupported();
                translated.append(token);
            }
            cursor = tokens.end();
        }
        if (cursor != body.length() || translated.toString().isBlank()) throw unsupported();
        List<String> declarations = new ArrayList<>();
        for (String parameter : parameters.values()) {
            declarations.add((target == DatabaseType.SQLSERVER ? "@" : "") + parameter + " INTEGER");
        }
        String head = "CREATE FUNCTION " + qualified + "(" + String.join(", ", declarations) + ") RETURNS INTEGER";
        return header + (target == DatabaseType.SQLSERVER
                ? head + "\nAS\nBEGIN\n    RETURN " + translated.toString().strip() + ";\nEND\nGO\n"
                : head + "\nLANGUAGE SQL IMMUTABLE SECURITY INVOKER\nAS $$ SELECT " + translated.toString().strip() + " $$;\n");
    }

    private static boolean mysql(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("La traducción entre dialectos requiere parámetros y retorno INTEGER, con una expresión aritmética sin acceso a datos. Revisa la definición de origen para una adaptación manual.");
    }
}
