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
    private record NativeSignature(Signature display, List<NativeParameter> parameters, int defaults,
                                   long variadic, long resultOid, boolean returnsSet) {}
    private record Argument(String name, String type, long oid, boolean explicitVariadic) {
        Argument(String name, String type, long oid) { this(name, type, oid, false); }
        static Argument unknown() { return new Argument(null, "?", 0); }
    }

    static Resolution resolve(JdbcSession session, String sql, int caret, Call call, List<Token> tokens) throws SQLException {
        var blocks = SqlCompletionScope.visibleBlocks(tokens, caret, DatabaseType.POSTGRESQL);
        var expressions = new Expressions(session, sql, blocks);
        var inferred = expressions.arguments(call, 0);
        var candidates = postgresSignatures(session, call);
        var exact = call.complete() ? candidates.stream().filter(candidate -> matching(candidate, inferred, java.util.Objects::equals)).toList()
                : List.<NativeSignature>of();
        Signature chosen = exact.size() == 1 ? exact.get(0).display() : null;
        Signature compatible = null;
        if (call.complete() && exact.isEmpty() && !inferred.isEmpty()
                && inferred.stream().allMatch(argument -> NUMERIC_TYPES.contains(argument.oid()))) {
            var casts = implicitNumericCasts(session);
            var matches = candidates.stream().filter(candidate -> matching(candidate, inferred,
                    (from, to) -> from.equals(to) || casts.contains(new TypePair(from, to)))).toList();
            if (matches.size() == 1) compatible = matches.get(0).display();
        }
        return new Resolution(call.function(), inferred.stream().map(Argument::type).toList(),
                candidates.stream().map(NativeSignature::display).toList(), chosen, compatible);
    }

    private static final java.util.Set<Long> NUMERIC_TYPES = java.util.Set.of(20L, 21L, 23L, 700L, 701L, 1700L);
    private record TypePair(long source, long target) {}

    private static java.util.Set<TypePair> implicitNumericCasts(JdbcSession session) throws SQLException {
        var result = new java.util.HashSet<TypePair>();
        try (var query = session.connection().prepareStatement("""
                SELECT castsource::bigint, casttarget::bigint
                FROM pg_catalog.pg_cast
                WHERE castcontext = 'i'
                  AND castsource IN (20,21,23,700,701,1700) AND casttarget IN (20,21,23,700,701,1700)
                """)) {
            query.setQueryTimeout(5);
            try (var rows = query.executeQuery()) {
                while (rows.next()) result.add(new TypePair(rows.getLong(1), rows.getLong(2)));
            }
        }
        return result;
    }

    private static final class Expressions {
        private final JdbcSession session;
        private final String sql;
        private final List<SqlCompletionScope.Block> blocks;
        private int budget = 48;

        Expressions(JdbcSession session, String sql, List<SqlCompletionScope.Block> blocks) {
            this.session = session;
            this.sql = sql;
            this.blocks = blocks;
        }

        List<Argument> arguments(Call call, int depth) throws SQLException {
            var result = new ArrayList<Argument>();
            for (List<Token> raw : call.arguments()) {
                String name = null;
                var expression = raw;
                if (raw.size() > 3 && raw.get(0).name()
                        && (raw.get(1).keyword("=") && raw.get(2).keyword(">")
                        || raw.get(1).keyword(":") && raw.get(2).keyword("="))) {
                    name = spelling(raw.get(0), DatabaseType.POSTGRESQL);
                    expression = raw.subList(3, raw.size());
                }
                boolean variadic = !expression.isEmpty() && expression.get(0).keyword("VARIADIC");
                if (variadic) expression = expression.subList(1, expression.size());
                var inferred = type(expression, depth);
                result.add(new Argument(name, inferred.type(), inferred.oid(), variadic));
            }
            return result;
        }

        private Argument type(List<Token> tokens, int depth) throws SQLException {
            if (tokens.isEmpty() || depth > 8 || budget-- <= 0 || Thread.currentThread().isInterrupted())
                return Argument.unknown();
            int size = tokens.size();
            if (tokens.get(0).keyword("(") && SqlCompletionScope.closing(tokens, 0, size) == size - 1)
                return type(tokens.subList(1, size - 1), depth + 1);
            String declared = postgresCast(tokens, sql);
            if (declared == null) declared = postgresLiteralType(tokens, sql);
            if (declared != null) return catalogType(declared);
            if (size >= 3 && tokens.get(0).keyword("ARRAY") && tokens.get(1).keyword("[")
                    && tokens.get(size - 1).keyword("]")) return arrayType(tokens, depth);

            int operator = numericOperator(tokens);
            if (operator >= 0) {
                var left = type(tokens.subList(0, operator), depth + 1);
                var right = type(tokens.subList(operator + 1, size), depth + 1);
                if (NUMERIC_TYPES.contains(left.oid()) && NUMERIC_TYPES.contains(right.oid()))
                    return numericResult(tokens.get(operator).value(), left.oid(), right.oid());
                return Argument.unknown();
            }
            int subscript = firstSubscript(tokens);
            if (subscript > 0) return subscriptType(tokens, subscript, depth);

            if (tokens.get(0).keyword("(")) return memberType(tokens, depth);

            int open = 0;
            while (open < size && !tokens.get(open).keyword("(")) open++;
            if (open > 0 && open < size - 1 && !identifierParts(tokens.subList(0, open)).isEmpty()
                    && SqlCompletionScope.closing(tokens, open, size) == size - 1) {
                var call = SqlRoutineSignatures.call(tokens, tokens.get(size - 1).end(), DatabaseType.POSTGRESQL);
                if (call != null) {
                    var arguments = arguments(call, depth + 1);
                    var matches = postgresSignatures(session, call).stream()
                            .filter(candidate -> matching(candidate, arguments, java.util.Objects::equals)).toList();
                    if (matches.size() == 1 && !matches.get(0).returnsSet()) {
                        var signature = matches.get(0);
                        return new Argument(null, signature.display().result(), signature.resultOid());
                    }
                }
            }
            return postgresColumn(session, tokens, blocks, false);
        }

        private Argument memberType(List<Token> tokens, int depth) throws SQLException {
            int close = SqlCompletionScope.closing(tokens, 0, tokens.size());
            if (close <= 1 || close + 2 >= tokens.size() || !tokens.get(close + 1).keyword("."))
                return Argument.unknown();
            var fields = identifierParts(tokens.subList(close + 2, tokens.size()));
            if (fields.isEmpty() || fields.size() > 8 - depth) return Argument.unknown();
            var member = type(tokens.subList(1, close), depth + 1);
            try (var query = session.connection().prepareStatement(BASE_TYPE + """
                    SELECT a.atttypid::bigint, pg_catalog.format_type(a.atttypid, NULL)
                    FROM base_type b JOIN pg_catalog.pg_attribute a ON a.attrelid = b.typrelid
                    WHERE a.attname = ? AND a.attnum > 0 AND NOT a.attisdropped
                    """)) {
                query.setQueryTimeout(5);
                for (var field : fields) {
                    if (member.oid() == 0 || budget-- <= 0 || Thread.currentThread().isInterrupted())
                        return Argument.unknown();
                    query.setLong(1, member.oid());
                    query.setString(2, spelling(field, DatabaseType.POSTGRESQL));
                    try (var rows = query.executeQuery()) {
                        if (!rows.next()) return Argument.unknown();
                        member = new Argument(null, rows.getString(2), rows.getLong(1));
                    }
                }
            }
            return member;
        }

        private Argument subscriptType(List<Token> tokens, int start, int depth) throws SQLException {
            boolean slice = false;
            for (int open = start; open < tokens.size();) {
                if (!tokens.get(open).keyword("[")) return Argument.unknown();
                int close = closingBracket(tokens, open);
                if (close >= tokens.size() || close == open + 1) return Argument.unknown();
                int colon = -1;
                for (int i = open + 1; i < close; i++) {
                    if (tokens.get(i).keyword("(")) i = SqlCompletionScope.closing(tokens, i, close);
                    else if (tokens.get(i).keyword("[")) i = closingBracket(tokens, i);
                    else if (tokens.get(i).keyword(":")) {
                        if (colon != -1) return Argument.unknown();
                        colon = i;
                    }
                    if (i >= close) return Argument.unknown();
                }
                if (colon == -1) {
                    if (!integralIndex(tokens.subList(open + 1, close), depth)) return Argument.unknown();
                } else {
                    if (!integralIndex(tokens.subList(open + 1, colon), depth)
                            || !integralIndex(tokens.subList(colon + 1, close), depth)) return Argument.unknown();
                    slice = true;
                }
                open = close + 1;
            }
            var array = type(tokens.subList(0, start), depth + 1);
            if (array.oid() == 0) return Argument.unknown();
            try (var query = session.connection().prepareStatement(BASE_TYPE + """
                    SELECT element.oid::bigint, pg_catalog.format_type(element.oid, NULL),
                           array_type.oid::bigint, pg_catalog.format_type(array_type.oid, NULL)
                    FROM base_type array_type
                    JOIN pg_catalog.pg_type element ON element.oid = array_type.typelem
                      AND element.typarray = array_type.oid
                    """)) {
                query.setQueryTimeout(5);
                query.setLong(1, array.oid());
                try (var result = query.executeQuery()) {
                    if (result.next()) {
                        int oidColumn = slice ? 3 : 1;
                        return new Argument(null, result.getString(oidColumn + 1), result.getLong(oidColumn));
                    }
                }
            }
            return Argument.unknown();
        }

        private boolean integralIndex(List<Token> expression, int depth) throws SQLException {
            if (expression.isEmpty()) return true; // PostgreSQL permits an omitted slice bound.
            long oid = type(expression, depth + 1).oid();
            return oid == 21L || oid == 23L; // smallint or integer
        }

        private Argument arrayType(List<Token> tokens, int depth) throws SQLException {
            var groups = SqlRoutineSignatures.argumentGroups(tokens, 2, tokens.size() - 1, true);
            if (!groups.balanced() || groups.arguments().isEmpty()) return Argument.unknown();
            long elementOid = 0;
            for (var argument : groups.arguments()) {
                var element = type(argument, depth + 1);
                if (element.oid() == 0 || elementOid != 0 && elementOid != element.oid()) return Argument.unknown();
                elementOid = element.oid();
            }
            try (var query = session.connection().prepareStatement("""
                    SELECT t.typarray::bigint, pg_catalog.format_type(t.typarray, NULL)
                    FROM pg_catalog.pg_type t
                    WHERE t.oid = ?::oid AND t.typarray <> 0 AND t.typelem = 0
                    """)) {
                query.setQueryTimeout(5);
                query.setLong(1, elementOid);
                try (var rows = query.executeQuery()) {
                    if (rows.next()) return new Argument(null, rows.getString(2), rows.getLong(1));
                }
            }
            return Argument.unknown();
        }

        private Argument catalogType(String name) throws SQLException {
            try (var query = session.connection().prepareStatement("""
                    SELECT t.oid::bigint, pg_catalog.format_type(t.oid, NULL)
                    FROM pg_catalog.pg_type t
                    WHERE t.oid = pg_catalog.to_regtype(?)
                    """)) {
                query.setQueryTimeout(5);
                query.setString(1, name);
                try (var rows = query.executeQuery()) {
                    if (rows.next()) return new Argument(null, rows.getString(2), rows.getLong(1));
                }
            } catch (SQLException invalidType) {
                if (!"22P02".equals(invalidType.getSQLState()) && !"42601".equals(invalidType.getSQLState())) throw invalidType;
            }
            return Argument.unknown();
        }

        private Argument numericResult(String operator, long left, long right) throws SQLException {
            try (var query = session.connection().prepareStatement("""
                    SELECT o.oprresult::bigint, pg_catalog.format_type(o.oprresult, NULL)
                    FROM pg_catalog.pg_operator o
                    JOIN pg_catalog.pg_namespace n ON o.oprnamespace = n.oid
                    WHERE o.oprname = ? AND o.oprleft = ?::oid AND o.oprright = ?::oid
                      AND n.nspname = 'pg_catalog' AND pg_catalog.pg_operator_is_visible(o.oid)
                    """)) {
                query.setQueryTimeout(5);
                query.setString(1, operator);
                query.setLong(2, left);
                query.setLong(3, right);
                try (var rows = query.executeQuery()) {
                    if (rows.next()) return new Argument(null, rows.getString(2), rows.getLong(1));
                }
            }
            return Argument.unknown();
        }
    }

    private static final String BASE_TYPE = """
            WITH RECURSIVE base_type(oid, typrelid, typelem, typbasetype, hops) AS (
                SELECT t.oid, t.typrelid, t.typelem, t.typbasetype, 0
                FROM pg_catalog.pg_type t WHERE t.oid = ?::oid
                UNION ALL
                SELECT t.oid, t.typrelid, t.typelem, t.typbasetype, b.hops + 1
                FROM base_type b JOIN pg_catalog.pg_type t ON t.oid = b.typbasetype
                WHERE b.hops < 8
            )
            """;

    private static int numericOperator(List<Token> tokens) {
        int sum = -1, product = -1;
        var permitted = java.util.Set.of("+", "-", "*", "/", "%");
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.keyword("(")) {
                i = SqlCompletionScope.closing(tokens, i, tokens.size());
                continue;
            }
            if (token.keyword("[")) {
                i = closingBracket(tokens, i);
                continue;
            }
            if (token.identifier() || !TOP_LEVEL_OPERATORS.contains(token.value().toUpperCase(Locale.ROOT))) continue;
            String op = token.value();
            if (!permitted.contains(op)) return -1;
            if (i + 1 == tokens.size()) return -1;
            if (i > 0 && permitted.contains(tokens.get(i - 1).value())) {
                if (tokens.get(i - 1).end() == token.start()) return -1;
                continue;
            }
            if (i == 0) continue;
            if (op.equals("+") || op.equals("-")) sum = i;
            else product = i;
        }
        return sum >= 0 ? sum : product;
    }

    private static int firstSubscript(List<Token> tokens) {
        if (!tokens.get(tokens.size() - 1).keyword("]")) return -1;
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).keyword("(")) i = SqlCompletionScope.closing(tokens, i, tokens.size());
            else if (tokens.get(i).keyword("[")) return i;
        }
        return -1;
    }

    private static int closingBracket(List<Token> tokens, int open) {
        int depth = 1;
        for (int i = open + 1; i < tokens.size(); i++) {
            if (tokens.get(i).keyword("[")) depth++;
            else if (tokens.get(i).keyword("]") && --depth == 0) return i;
        }
        return tokens.size();
    }

    static String projectColumnType(JdbcSession session, List<Token> argument, List<Token> statement, int caret)
            throws SQLException {
        var column = postgresColumn(session, argument,
                SqlCompletionScope.visibleBlocks(statement, caret, DatabaseType.POSTGRESQL), true);
        return column.oid() == 0 ? null : column.type();
    }

    private static Argument postgresColumn(JdbcSession session, List<Token> argument,
                                          List<SqlCompletionScope.Block> blocks, boolean requireQualifiedSource) throws SQLException {
        var parts = identifierParts(argument);
        var unknown = Argument.unknown();
        if (parts.isEmpty() || requireQualifiedSource && parts.size() < 2) return unknown;
        String leaf = spelling(parts.get(parts.size() - 1), DatabaseType.POSTGRESQL);
        var qualifier = parts.subList(0, parts.size() - 1);
        try (var query = session.connection().prepareStatement("""
                SELECT a.atttypid::bigint, pg_catalog.format_type(a.atttypid, NULL),
                       pg_catalog.has_column_privilege(a.attrelid, a.attnum, 'SELECT')
                FROM pg_catalog.pg_attribute a
                WHERE a.attrelid = pg_catalog.to_regclass(?) AND a.attname = ?
                  AND a.attnum > 0 AND NOT a.attisdropped
                """)) {
            query.setQueryTimeout(5);
            query.setString(2, leaf);
            for (var block : blocks) {
                boolean matching = false;
                Argument result = null;
                for (var source : block.sources()) {
                    if (!qualifier.isEmpty() && !SqlCompletionScope.matches(source, qualifier, DatabaseType.POSTGRESQL)) continue;
                    matching = true;
                    if (source.parts().isEmpty() || source.parts().size() > 2 || source.projection() != null
                            || requireQualifiedSource && source.parts().size() != 2) return unknown;
                    String table = String.join(".", source.parts().stream()
                            .map(part -> VisualQuery.quote(spelling(part, DatabaseType.POSTGRESQL), "\"")).toList());
                    query.setString(1, table);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next()) continue;
                        if (result != null || !rows.getBoolean(3)) return unknown;
                        result = new Argument(null, rows.getString(2), rows.getLong(1));
                    }
                }
                if (result != null) return result;
                if (matching && !qualifier.isEmpty()) return unknown;
            }
        }
        return unknown;
    }

    private record Candidate(String schema, String name, long oid, String result, int defaults, long variadic, long resultOid, boolean returnsSet) {}

    private static List<NativeSignature> postgresSignatures(JdbcSession session, Call call) throws SQLException {
        var group = new LinkedHashMap<Candidate, List<NativeParameter>>();
        try (var query = session.connection().prepareStatement("""
                SELECT n.nspname, p.proname, p.oid::bigint AS identity, p.pronargdefaults,
                       p.provariadic::bigint AS variadic, p.prorettype::bigint AS result_oid, p.proretset,
                       pg_catalog.pg_get_function_result(p.oid) AS result,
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
                            rows.getInt("pronargdefaults"), rows.getLong("variadic"), rows.getLong("result_oid"), rows.getBoolean("proretset"));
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
                            key.variadic() != 0 && parameter.position() == params.size())).toList());
            return new NativeSignature(display, params, key.defaults(), key.variadic(), key.resultOid(), key.returnsSet());
        }).toList();
    }

    private static boolean matching(NativeSignature candidate, List<Argument> arguments,
                                    java.util.function.BiPredicate<Long, Long> matches) {
        var parameters = candidate.parameters();
        int count = parameters.size();
        int variadic = candidate.variadic() == 0 ? -1 : count - 1;
        boolean explicit = !arguments.isEmpty() && arguments.get(arguments.size() - 1).explicitVariadic();
        if (explicit && variadic < 0) return false;
        if ((variadic < 0 || explicit) && arguments.size() > count) return false;
        boolean[] used = new boolean[count];
        int next = 0;
        boolean named = false;
        for (var argument : arguments) {
            if (argument.oid() == 0) return false;
            int index;
            if (argument.name() == null) {
                if (named) return false;
                index = variadic >= 0 && !explicit ? Math.min(next++, variadic) : next++;
            } else {
                named = true;
                index = 0;
                while (index < count && !argument.name().equals(parameters.get(index).display().name())) index++;
                if (index == variadic && !explicit) return false;
            }
            if (index >= count || (argument.explicitVariadic() && (!explicit || index != variadic))) return false;
            if (index == variadic && !explicit) {
                if (!matches.test(argument.oid(), candidate.variadic())) return false;
                used[index] = true;
            } else {
                if (used[index] || !matches.test(argument.oid(), parameters.get(index).oid())) return false;
                used[index] = true;
            }
        }
        if (variadic >= 0 && !used[variadic]) return false;
        for (int index = 0; index < count - candidate.defaults(); index++) {
            if (!used[index]) return false;
        }
        return true;
    }

    static String postgresLiteralType(List<Token> argument, String sql) {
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

    static String postgresCast(List<Token> tokens, String sql) {
        int size = tokens.size();
        int depth = 0;
        int brackets = 0;
        int start = -1;
        int end = size;
        boolean standard = size >= 5 && tokens.get(0).keyword("CAST") && tokens.get(1).keyword("(")
                && tokens.get(size - 1).keyword(")");
        for (int i = 0; i < size; i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            if (token.keyword(")")) depth--;
            if (token.keyword("[")) brackets++;
            if (token.keyword("]")) brackets--;
            if (!standard && depth == 0 && brackets == 0 && !token.identifier() && i != 0
                    && TOP_LEVEL_OPERATORS.contains(token.value().toUpperCase(Locale.ROOT))) return null;
            if (standard && depth == 1 && brackets == 0 && token.keyword("AS")) {
                start = i + 1;
                end = size - 1;
            } else if (!standard && depth == 0 && brackets == 0 && token.keyword(":")
                    && i + 1 < size && tokens.get(i + 1).keyword(":")) {
                start = i + 2;
            }
        }
        if (start < 0 || start >= end) return null;
        for (int i = start; i < end; i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) {
                int close = SqlCompletionScope.closing(tokens, i, end);
                if (close >= end || close == i + 1) return null;
                for (var modifier : tokens.subList(i + 1, close))
                    if (!modifier.value().matches("[0-9]+") && !modifier.keyword(",") && !modifier.keyword("-"))
                        return null;
                i = close;
                continue;
            }
            if (!token.name() && !token.keyword(".") && !token.keyword("[") && !token.keyword("]")) return null;
        }
        return sql.substring(tokens.get(start).start(), tokens.get(end - 1).end());
    }

}
