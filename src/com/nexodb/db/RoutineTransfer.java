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

    public record Replacement(SchemaItem item, StoredObjectService.Definition original, String sql) {}

    public record Difference(String name, SchemaItem.Kind kind, boolean inSource, boolean inTarget,
                             String sourceSql, String targetSql, String detail, String draft, Replacement replacement) {}
    public record Comparison(List<Difference> differences, boolean partial) {}

    public static Comparison compareMysql(JdbcSession source, String sourceDatabase,
                                          JdbcSession target, String targetDatabase) throws SQLException {
        return compareMysql(source, sourceDatabase, target, targetDatabase,
                List.of(SchemaItem.Kind.PROCEDURE, SchemaItem.Kind.FUNCTION));
    }

    public static Comparison compareMysqlObjects(JdbcSession source, String sourceDatabase,
                                                  JdbcSession target, String targetDatabase) throws SQLException {
        return compareMysql(source, sourceDatabase, target, targetDatabase,
                List.of(SchemaItem.Kind.VIEW, SchemaItem.Kind.TRIGGER, SchemaItem.Kind.EVENT,
                        SchemaItem.Kind.PROCEDURE, SchemaItem.Kind.FUNCTION));
    }

    private static Comparison compareMysql(JdbcSession source, String sourceDatabase,
                                           JdbcSession target, String targetDatabase, List<SchemaItem.Kind> kinds)
            throws SQLException {
        if (source == target || !source.profile().readOnly() || !target.profile().readOnly()
                || !mysql(source.profile().type()) || !mysql(target.profile().type()))
            throw new SQLException("Usa dos sesiones MySQL o MariaDB dedicadas a la lectura de definiciones.");
        var output = new ArrayList<Difference>();
        boolean partial = false;
        var executionContext = currentContext(target);
        try (var sourcePin = ManagedConnection.pin(source.connection()); var targetPin = ManagedConnection.pin(target.connection())) {
            JdbcDatabaseContext.selectTaskTarget(source, sourceDatabase);
            JdbcDatabaseContext.selectTaskTarget(target, targetDatabase);
            for (var kind : kinds) {
                LinkedHashMap<String, String> left, right;
                java.util.Map<String, String> leftAttributes, rightAttributes;
                try {
                    left = objectNames(source, sourceDatabase, kind);
                    right = objectNames(target, targetDatabase, kind);
                    leftAttributes = attributes(source, sourceDatabase, kind);
                    rightAttributes = attributes(target, targetDatabase, kind);
                } catch (SQLException error) {
                    partial = true;
                    output.add(new Difference("", kind, false, false, "", "", error.getMessage(), "", null));
                    continue;
                }
                var names = new LinkedHashSet<>(left.keySet());
                names.addAll(right.keySet());
                partial |= names.size() > 500;
                for (String key : names.stream().limit(500).toList()) {
                    if (Thread.currentThread().isInterrupted()) throw new SQLException("Comparación cancelada.");
                    String origin = left.get(key), destination = right.get(key);
                    String name = Objects.toString(origin, destination);
                    try {
                        var before = readRoutine(source, sourceDatabase, kind, origin);
                        var after = readRoutine(target, targetDatabase, kind, destination);
                        String originAttributes = leftAttributes.get(origin == null ? "" : origin);
                        String targetAttributes = rightAttributes.get(destination == null ? "" : destination);
                        if (Objects.equals(comparable(before, kind, sourceDatabase), comparable(after, kind, targetDatabase))
                                && Objects.equals(originAttributes, targetAttributes)) continue;
                        String draft = "";
                        Replacement replacement = null;
                        if (before != null && (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.FUNCTION)) {
                            String proposed = routineForReview(sourceDatabase, targetDatabase, kind,
                                    after == null ? origin : destination, before, executionContext);
                            if (!proposed.isBlank() && after == null) {
                                draft = draft(source.profile().type(), target.profile().type(), kind,
                                        before.sql(), sourceDatabase, targetDatabase, origin);
                            } else if (!proposed.isBlank() && sameContext(before, after)) {
                                replacement = new Replacement(new SchemaItem(kind, targetDatabase, "", destination, ""),
                                        after, proposed);
                            }
                        }
                        output.add(new Difference(name, kind, origin != null, destination != null,
                                objectText(before, originAttributes), objectText(after, targetAttributes), "", draft, replacement));
                    } catch (SQLException | IllegalArgumentException error) {
                        partial = true;
                        output.add(new Difference(name, kind, origin != null, destination != null,
                                "", "", error.getMessage(), "", null));
                    }
                }
            }
        }
        return new Comparison(List.copyOf(output), partial);
    }

    private static StoredObjectService.Definition comparable(StoredObjectService.Definition definition,
                                                             SchemaItem.Kind kind, String namespace) {
        if (definition == null) return null;
        String sql = StoredObjectService.withName(definition.sql(), kind, StoredObjectService.quote("adisdb_compare"));
        int end = StoredObjectService.header(sql, kind).end();
        String tail = SqlScriptTools.mysqlRoutineDependencies(sql.substring(end), namespace, "adisdb_compare").sql();
        return new StoredObjectService.Definition(sql.substring(0, end) + tail, definition.sqlMode(),
                definition.charset(), definition.collation());
    }

    private static java.util.Map<String, String> attributes(JdbcSession session, String database, SchemaItem.Kind kind)
            throws SQLException {
        String sql = switch (kind) {
            case TRIGGER -> "SELECT TRIGGER_NAME, CONCAT('ACTION_ORDER=', ACTION_ORDER) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=?";
            case EVENT -> "SELECT EVENT_NAME, CONCAT('TIME_ZONE=', TIME_ZONE, ' / STATUS=', STATUS) FROM information_schema.EVENTS WHERE EVENT_SCHEMA=?";
            default -> "";
        };
        if (sql.isEmpty()) return java.util.Map.of();
        var values = new LinkedHashMap<String, String>();
        try (var statement = session.connection().prepareStatement(sql)) {
            statement.setQueryTimeout(15);
            statement.setString(1, database);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) values.put(rows.getString(1), rows.getString(2));
            }
        }
        return values;
    }

    private static boolean sameContext(StoredObjectService.Definition a, StoredObjectService.Definition b) {
        return b != null && modes(a.sqlMode()).equals(modes(b.sqlMode()))
                && a.charset().equals(b.charset()) && a.collation().equals(b.collation());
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

    private static String routineForReview(String sourceDatabase, String targetDatabase, SchemaItem.Kind kind,
                                           String name, StoredObjectService.Definition definition, ExecutionContext context) {
        if (!context.modes().equals(modes(definition.sqlMode())) || !context.charset().equals(definition.charset())
                || !context.collation().equals(definition.collation())) return "";
        String ddl = definition.sql();
        int end = StoredObjectService.header(ddl, kind).end();
        String body = ddl.substring(end);
        if (!securityInvoker(body)) return "";
        var dependencies = SqlScriptTools.mysqlRoutineDependencies(body, sourceDatabase, targetDatabase);
        if (!dependencies.external().isEmpty() || dependencies.unresolvedDynamic() > 0) return "";
        return StoredObjectService.withName(SqlScriptTools.withoutDefiner(ddl.substring(0, end)),
                kind, StoredObjectService.quote(targetDatabase) + "." + StoredObjectService.quote(name)) + dependencies.sql();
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

    private static LinkedHashMap<String, String> objectNames(JdbcSession session, String database, SchemaItem.Kind kind)
            throws SQLException {
        var objects = switch (kind) {
            case VIEW -> SchemaObjectLister.list(session, database, "", true);
            case TRIGGER -> SchemaObjectLister.listMysqlTriggers(session, database, "");
            case EVENT -> SchemaObjectLister.listMysqlEvents(session, database, "");
            case PROCEDURE, FUNCTION -> SchemaObjectLister.listMysqlRoutines(session, database, "",
                    kind == SchemaItem.Kind.PROCEDURE);
            default -> throw new IllegalArgumentException("Tipo de objeto no admitido.");
        };
        var names = new LinkedHashMap<String, String>();
        for (var object : objects) {
            String name = object.name();
            names.put(kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.FUNCTION
                    || kind == SchemaItem.Kind.EVENT ? name.toLowerCase(Locale.ROOT) : name, name);
        }
        return names;
    }

    private static StoredObjectService.Definition readRoutine(JdbcSession session, String database,
                                                               SchemaItem.Kind kind, String name) throws SQLException {
        return name == null ? null : StoredObjectService.read(session, new SchemaItem(kind, database, "", name, ""));
    }

    private static String objectText(StoredObjectService.Definition definition, String attributes) {
        return definition == null ? "" : "-- SQL_MODE: " + definition.sqlMode() + "\n"
                + "-- " + definition.charset() + " / " + definition.collation() + "\n"
                + (attributes == null ? "" : "-- " + attributes + "\n") + definition.sql();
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
