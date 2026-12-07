package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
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

    public record Difference(String name, SchemaItem.Kind kind, boolean inSource, boolean inTarget,
                             String sourceSql, String targetSql, String detail, String draft) {}
    public record Comparison(List<Difference> differences, boolean partial) {}

    public static Comparison compareMysql(JdbcSession source, String sourceDatabase,
                                          JdbcSession target, String targetDatabase) throws SQLException {
        var output = new ArrayList<Difference>();
        boolean partial = false;
        var executionContext = currentContext(target);
        for (boolean procedures : List.of(true, false)) {
            var kind = procedures ? SchemaItem.Kind.PROCEDURE : SchemaItem.Kind.FUNCTION;
            var left = routineNames(source, sourceDatabase, procedures);
            var right = routineNames(target, targetDatabase, procedures);
            var names = new LinkedHashSet<>(left.keySet());
            names.addAll(right.keySet());
            partial |= names.size() > 100;
            for (String key : names.stream().limit(100).toList()) {
                if (Thread.currentThread().isInterrupted()) throw new SQLException("Comparación cancelada.");
                String origin = left.get(key), destination = right.get(key);
                String name = Objects.toString(origin, destination);
                try {
                    var before = readRoutine(source, sourceDatabase, kind, origin);
                    var after = readRoutine(target, targetDatabase, kind, destination);
                    if (!Objects.equals(before, after)) {
                        String draft = before != null && after == null
                                ? missingRoutineDraft(source, sourceDatabase, target, targetDatabase, kind,
                                        origin, before, executionContext) : "";
                        output.add(new Difference(name, kind, origin != null, destination != null,
                                routineText(before), routineText(after), "", draft));
                    }
                } catch (SQLException error) {
                    output.add(new Difference(name, kind, origin != null, destination != null, "", "", error.getMessage(), ""));
                }
            }
        }
        return new Comparison(List.copyOf(output), partial);
    }

    private record ExecutionContext(Set<String> modes, String charset, String collation) {}

    private static ExecutionContext currentContext(JdbcSession session) throws SQLException {
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(15);
            try (var row = statement.executeQuery(
                    "SELECT @@SESSION.sql_mode, @@SESSION.character_set_client, @@SESSION.collation_connection")) {
                if (!row.next()) throw new SQLException("No se pudo comprobar el contexto SQL de las rutinas.");
                return new ExecutionContext(modes(row.getString(1)), row.getString(2), row.getString(3));
            }
        }
    }

    private static Set<String> modes(String value) {
        return new LinkedHashSet<>(List.of(value.split(",")));
    }

    private static String missingRoutineDraft(JdbcSession source, String sourceDatabase, JdbcSession target,
                                              String targetDatabase, SchemaItem.Kind kind, String name,
                                              StoredObjectService.Definition definition, ExecutionContext context) {
        if (!context.modes().equals(modes(definition.sqlMode())) || !context.charset().equals(definition.charset())
                || !context.collation().equals(definition.collation())) return "";
        try {
            String ddl = definition.sql();
            int end = StoredObjectService.header(ddl, kind).end();
            String body = ddl.substring(end);
            if (!securityInvoker(body)) return "";
            var dependencies = SqlScriptTools.mysqlRoutineDependencies(body, sourceDatabase, targetDatabase);
            if (!dependencies.external().isEmpty() || dependencies.unresolvedDynamic() > 0) return "";
            return draft(source.profile().type(), target.profile().type(), kind, ddl, sourceDatabase, targetDatabase, name);
        } catch (IllegalArgumentException unsupported) {
            return "";
        }
    }

    private static boolean securityInvoker(String definition) {
        var words = SqlScriptTools.tokens(definition);
        Set<String> bodyStart = Set.of("BEGIN", "RETURN", "SELECT", "SET", "INSERT", "UPDATE", "DELETE",
                "CREATE", "CALL", "IF", "CASE", "LOOP", "WHILE", "REPEAT", "DO");
        int depth = 0;
        for (int i = 0; i + 2 < words.size(); i++) {
            var current = words.get(i);
            if (definition.charAt(current.start()) == '(') depth++;
            else if (definition.charAt(current.start()) == ')') depth--;
            if (depth != 0 || !Character.isLetter(definition.charAt(current.start()))) continue;
            if (bodyStart.contains(current.text().toUpperCase(Locale.ROOT))) return false;
            if (current.is("SQL") && words.get(i + 1).is("SECURITY") && words.get(i + 2).is("INVOKER")) return true;
        }
        return false;
    }

    private static LinkedHashMap<String, String> routineNames(JdbcSession session, String database, boolean procedures)
            throws SQLException {
        var names = new LinkedHashMap<String, String>();
        for (var routine : SchemaObjectLister.listMysqlRoutines(session, database, "", procedures)) {
            names.put(routine.name().toLowerCase(Locale.ROOT), routine.name());
        }
        return names;
    }

    private static StoredObjectService.Definition readRoutine(JdbcSession session, String database,
                                                               SchemaItem.Kind kind, String name) throws SQLException {
        return name == null ? null : StoredObjectService.read(session, new SchemaItem(kind, database, "", name, ""));
    }

    private static String routineText(StoredObjectService.Definition definition) {
        return definition == null ? "" : "-- SQL_MODE: " + definition.sqlMode() + "\n"
                + "-- " + definition.charset() + " / " + definition.collation() + "\n" + definition.sql();
    }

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
