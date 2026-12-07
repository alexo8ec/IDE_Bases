package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlRoutineSignatures.Call;
import com.nexodb.db.SqlRoutineSignatures.Parameter;
import com.nexodb.db.SqlRoutineSignatures.Resolution;
import com.nexodb.db.SqlRoutineSignatures.Signature;
import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import static com.nexodb.db.SqlRoutineSignatures.identifierParts;
import static com.nexodb.db.SqlRoutineSignatures.spelling;
import static com.nexodb.db.SqlRoutineSignatures.text;
import static com.nexodb.util.I18n.tr;

/** Reads PostgreSQL overloads by type OID without executing the SQL under inspection. */
final class PostgresRoutineSignatures {
    private PostgresRoutineSignatures() {}

    record ReadContext(String role, String database, List<String> searchPath) {}

    static ReadContext readContext(JdbcSession session) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery(
                         "SELECT current_user, pg_catalog.current_database(), pg_catalog.current_schemas(true)")) {
                if (!rows.next()) throw new SQLException(tr("No se pudo identificar el contexto de la consulta."));
                var settings = rows.getArray(3);
                try {
                    return new ReadContext(rows.getString(1), rows.getString(2), List.copyOf(Arrays.asList((String[]) settings.getArray())));
                } finally {
                    settings.free();
                }
            }
        }
    }

    static void useContext(JdbcSession reader, ReadContext context) throws SQLException {
        var actual = readContext(reader);
        if (!context.role().equals(actual.role()) || !context.database().equals(actual.database())) {
            throw new SQLException(tr("La lectura auxiliar no comparte la base o el rol activo de PostgreSQL."));
        }
        String searchPath = String.join(",", context.searchPath().stream()
                .map(schema -> VisualQuery.quote(schema, "\"")).toList());
        try (var statement = reader.connection().prepareStatement("SELECT pg_catalog.set_config('search_path', ?, false)")) {
            statement.setString(1, searchPath);
            statement.execute();
        }
    }

    private record NativeParameter(Parameter display, long oid) {}
    private record NativeSignature(Signature display, List<NativeParameter> parameters, int defaults, boolean variadic) {}
    private record Argument(String name, String type, long oid) {}

    static Resolution resolve(JdbcSession session, String sql, int caret, Call call, List<Token> tokens) throws SQLException {
        var blocks = SqlCompletionScope.visibleBlocks(tokens, caret, DatabaseType.POSTGRESQL);
        var inferred = new ArrayList<Argument>();
        for (List<Token> raw : call.arguments()) {
            String name = null;
            List<Token> argument = raw;
            if (raw.size() > 3 && raw.get(0).name()
                    && (raw.get(1).keyword("=") && raw.get(2).keyword(">")
                    || raw.get(1).keyword(":") && raw.get(2).keyword("="))) {
                name = spelling(raw.get(0), DatabaseType.POSTGRESQL);
                argument = raw.subList(3, raw.size());
            }
            String typeName = postgresCast(argument, sql);
            if (typeName == null) {
                typeName = postgresLiteralType(argument, sql);
            }
            if (typeName != null) {
                try (var query = session.connection().prepareStatement("""
                        SELECT t.oid::bigint, pg_catalog.format_type(t.oid, NULL)
                        FROM pg_catalog.pg_type t
                        WHERE t.oid = pg_catalog.to_regtype(?)
                        """)) {
                    query.setString(1, typeName);
                    try (var rows = query.executeQuery()) {
                        if (rows.next()) {
                            inferred.add(new Argument(name, rows.getString(2), rows.getLong(1)));
                            continue;
                        }
                    }
                } catch (SQLException invalidType) {
                    if (!"22P02".equals(invalidType.getSQLState()) && !"42601".equals(invalidType.getSQLState())) throw invalidType;
                }
            }
            inferred.add(postgresColumn(session, name, argument, blocks));
        }
        var candidates = postgresSignatures(session, call);
        var matches = candidates.stream().filter(candidate -> postgresMatches(candidate, inferred)).toList();
        boolean possibleVariadic = candidates.stream().anyMatch(candidate -> candidate.variadic()
                && inferred.size() >= candidate.parameters().size() - candidate.defaults() - 1);
        return new Resolution(call.function(), inferred.stream().map(Argument::type).toList(),
                candidates.stream().map(NativeSignature::display).toList(),
                matches.size() == 1 && !possibleVariadic ? matches.get(0).display() : null);
    }

    private static Argument postgresColumn(JdbcSession session, String name, List<Token> argument,
                                                    List<SqlCompletionScope.Block> blocks) throws SQLException {
        var parts = identifierParts(argument);
        var unknown = new Argument(name, "?", 0);
        if (parts.isEmpty()) return unknown;
        String leaf = spelling(parts.get(parts.size() - 1), DatabaseType.POSTGRESQL);
        var qualifier = parts.subList(0, parts.size() - 1);
        try (var query = session.connection().prepareStatement("""
                SELECT a.atttypid::bigint, pg_catalog.format_type(a.atttypid, NULL)
                FROM pg_catalog.pg_attribute a
                WHERE a.attrelid = pg_catalog.to_regclass(?) AND a.attname = ?
                  AND a.attnum > 0 AND NOT a.attisdropped
                """)) {
            query.setString(2, leaf);
            for (var block : blocks) {
                boolean matching = false;
                Argument result = null;
                for (var source : block.sources()) {
                    if (!qualifier.isEmpty() && !SqlCompletionScope.matches(source, qualifier, DatabaseType.POSTGRESQL)) continue;
                    matching = true;
                    if (source.parts().isEmpty() || source.parts().size() > 2 || source.projection() != null) return unknown;
                    String table = String.join(".", source.parts().stream()
                            .map(part -> VisualQuery.quote(spelling(part, DatabaseType.POSTGRESQL), "\"")).toList());
                    query.setString(1, table);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next()) continue;
                        if (result != null) return unknown;
                        result = new Argument(name, rows.getString(2), rows.getLong(1));
                    }
                }
                if (result != null) return result;
                if (matching && !qualifier.isEmpty()) return unknown;
            }
        }
        return unknown;
    }

    private record Candidate(String schema, String name, long oid, String result, int defaults, boolean variadic) {}

    private static List<NativeSignature> postgresSignatures(JdbcSession session, Call call) throws SQLException {
        var group = new LinkedHashMap<Candidate, List<NativeParameter>>();
        try (var query = session.connection().prepareStatement("""
                SELECT n.nspname, p.proname, p.oid::bigint AS identity, p.pronargdefaults,
                       p.provariadic <> 0 AS variadic, pg_catalog.pg_get_function_result(p.oid) AS result,
                       args.ordinal, p.proargnames[args.ordinal] AS parameter, args.type_oid::bigint,
                       pg_catalog.format_type(args.type_oid, NULL) AS type_name
                FROM pg_catalog.pg_proc p
                JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
                LEFT JOIN LATERAL pg_catalog.unnest(COALESCE(p.proallargtypes, p.proargtypes::oid[]))
                     WITH ORDINALITY AS args(type_oid, ordinal)
                     ON p.proargmodes IS NULL OR p.proargmodes[args.ordinal] IN ('i', 'b', 'v')
                WHERE p.proname = ? AND p.prokind <> 'p'
                  AND (n.nspname = ? OR (? = '' AND pg_catalog.pg_function_is_visible(p.oid)))
                ORDER BY n.nspname, p.oid, args.ordinal
                """)) {
            query.setString(1, call.function());
            query.setString(2, call.schema());
            query.setString(3, call.schema());
            query.setMaxRows(2001);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    if (count == 2000) throw new SQLException(tr("Acota la búsqueda al esquema de la función."));
                    var key = new Candidate(rows.getString("nspname"), rows.getString("proname"),
                            rows.getLong("identity"), text(rows.getString("result")),
                            rows.getInt("pronargdefaults"), rows.getBoolean("variadic"));
                    var params = group.computeIfAbsent(key, ignored -> new ArrayList<>());
                    long oid = rows.getLong("type_oid");
                    if (!rows.wasNull()) {
                        params.add(new NativeParameter(new Parameter(params.size() + 1, text(rows.getString("parameter")),
                                rows.getString("type_name"), Types.OTHER), oid));
                    }
                }
            }
        }
        return group.entrySet().stream().map(entry -> {
            var key = entry.getKey();
            var params = entry.getValue();
            var display = new Signature(key.schema(), key.name(), Long.toUnsignedString(key.oid()), key.result(),
                    params.stream().map(NativeParameter::display).map(parameter -> new Parameter(
                            parameter.position(), parameter.name(), parameter.type(), parameter.jdbcType(),
                            parameter.position() > params.size() - key.defaults(),
                            key.variadic() && parameter.position() == params.size())).toList());
            return new NativeSignature(display, params, key.defaults(), key.variadic());
        }).toList();
    }

    private static boolean postgresMatches(NativeSignature candidate, List<Argument> arguments) {
        var parameters = candidate.parameters();
        if (candidate.variadic() || arguments.size() > parameters.size()) return false;
        boolean[] used = new boolean[parameters.size()];
        int next = 0;
        boolean named = false;
        for (var argument : arguments) {
            int index;
            if (argument.name() == null) {
                if (named) return false;
                index = next++;
            } else {
                named = true;
                index = 0;
                while (index < parameters.size() && !argument.name().equals(parameters.get(index).display().name())) index++;
                if (index == parameters.size()) return false;
            }
            if (used[index] || argument.oid() == 0 || argument.oid() != parameters.get(index).oid()) return false;
            used[index] = true;
        }
        for (int index = 0; index < parameters.size() - candidate.defaults(); index++) {
            if (!used[index]) return false;
        }
        return true;
    }

    private static String postgresLiteralType(List<Token> argument, String sql) {
        if (argument.isEmpty()) return null;
        String source = sql.substring(argument.get(0).start(), argument.get(argument.size() - 1).end());
        if (source.matches("(?i:true|false)")) return "boolean";
        if (source.matches("[+-]?\\s*[0-9]+")) {
            String number = source.replaceAll("\\s", "");
            try {
                Integer.parseInt(number);
                return "integer";
            } catch (NumberFormatException tooLarge) {
                try {
                    Long.parseLong(number);
                    return "bigint";
                } catch (NumberFormatException beyondLong) {
                    return "numeric";
                }
            }
        }
        if (source.matches("(?i)[+-]?\\s*(?:[0-9]+\\.[0-9]*|\\.[0-9]+)(?:e[+-]?[0-9]+)?")
                || source.matches("(?i)[+-]?\\s*[0-9]+e[+-]?[0-9]+")) return "numeric";
        return null;
    }

    private static final java.util.Set<String> TOP_LEVEL_OPERATORS = java.util.Set.of(
            "+", "-", "*", "/", "%", "^", "=", "<", ">", "!", "|", "&", "#", "~",
            "?", "@", "IS", "AT", "LIKE", "ILIKE", "AND", "OR", "BETWEEN", "COLLATE");

    private static String postgresCast(List<Token> tokens, String sql) {
        int size = tokens.size();
        int depth = 0;
        int start = -1;
        int end = size;
        boolean standard = size >= 5 && tokens.get(0).keyword("CAST") && tokens.get(1).keyword("(")
                && tokens.get(size - 1).keyword(")");
        for (int i = 0; i < size; i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            if (token.keyword(")")) depth--;
            if (!standard && depth == 0 && !token.identifier() && i != 0
                    && TOP_LEVEL_OPERATORS.contains(token.value().toUpperCase(Locale.ROOT))) return null;
            if (standard && depth == 1 && token.keyword("AS")) {
                start = i + 1;
                end = size - 1;
            } else if (!standard && depth == 0 && token.keyword(":") && i + 1 < size && tokens.get(i + 1).keyword(":")) {
                start = i + 2;
            }
        }
        if (start < 0 || start >= end) return null;
        for (int i = start; i < end; i++) {
            var token = tokens.get(i);
            if (!token.name() && !token.keyword(".") && !token.keyword("[") && !token.keyword("]")) return null;
        }
        return sql.substring(tokens.get(start).start(), tokens.get(end - 1).end());
    }

}
