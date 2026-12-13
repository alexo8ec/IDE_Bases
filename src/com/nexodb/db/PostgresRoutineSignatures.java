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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
                                   long variadic, long resultOid, boolean returnsSet, boolean executable) {}
    private record Argument(String name, String type, long oid, boolean explicitVariadic) {
        Argument(String name, String type, long oid) { this(name, type, oid, false); }
        static Argument unknown() { return new Argument(null, "?", 0); }
    }
    private record TypeInputs(Map<Long, Argument> known, boolean hasNull, boolean hasTextLiteral) {}
    private record BoundArgument(Argument actual, long expected, boolean expandedVariadic) {}
    private record CallShape(List<BoundArgument> arguments, boolean missingPolymorphicDefault) {}
    private record PolymorphicMatch(NativeSignature signature, Argument result) {
        Signature display() {
            var original = signature.display();
            if (PolymorphicType.from(signature.resultOid()) == null) return original;
            String resultLabel = signature.returnsSet() ? "SETOF " + result.type() : result.type();
            return new Signature(original.schema(), original.function(), original.specificName(), resultLabel, original.parameters());
        }
    }

    private enum Family { SIMPLE, COMMON }
    private enum Form { SCALAR, ARRAY, NON_ARRAY, ENUM, RANGE, MULTIRANGE }
    private record PolymorphicType(Family family, Form form) {
        // OIDs of PostgreSQL's stable built-in polymorphic pseudotypes.
        static PolymorphicType from(long oid) {
            return switch ((int) oid) {
                case 2283 -> new PolymorphicType(Family.SIMPLE, Form.SCALAR);
                case 2277 -> new PolymorphicType(Family.SIMPLE, Form.ARRAY);
                case 2776 -> new PolymorphicType(Family.SIMPLE, Form.NON_ARRAY);
                case 3500 -> new PolymorphicType(Family.SIMPLE, Form.ENUM);
                case 3831 -> new PolymorphicType(Family.SIMPLE, Form.RANGE);
                case 4537 -> new PolymorphicType(Family.SIMPLE, Form.MULTIRANGE);
                case 5077 -> new PolymorphicType(Family.COMMON, Form.SCALAR);
                case 5078 -> new PolymorphicType(Family.COMMON, Form.ARRAY);
                case 5079 -> new PolymorphicType(Family.COMMON, Form.NON_ARRAY);
                case 5080 -> new PolymorphicType(Family.COMMON, Form.RANGE);
                case 4538 -> new PolymorphicType(Family.COMMON, Form.MULTIRANGE);
                default -> null;
            };
        }
    }
    private record CatalogType(Argument type, long base, long array, long element, String kind) {}
    private record RangeTypes(long range, long multirange, long element) {}

    private static final long UNKNOWN_LITERAL_OID = 705;

    static Resolution resolve(JdbcSession session, String sql, int caret, Call call, List<Token> tokens) throws SQLException {
        var blocks = SqlCompletionScope.visibleBlocks(tokens, caret, DatabaseType.POSTGRESQL);
        var expressions = new Expressions(session, sql, blocks, false);
        var inferred = expressions.arguments(call, 0);
        var candidates = postgresSignatures(session, call);
        var exact = call.complete() ? candidates.stream().filter(candidate -> matching(candidate, inferred, java.util.Objects::equals)).toList()
                : List.<NativeSignature>of();
        Signature chosen = exact.size() == 1 ? exact.get(0).display() : null;
        var polymorphic = call.complete() && exact.isEmpty() ? expressions.polymorphic(call, inferred, candidates) : null;
        Signature compatible = null;
        if (call.complete() && exact.isEmpty() && polymorphic == null && !inferred.isEmpty()
                && candidates.stream().filter(PostgresRoutineSignatures::hasPolymorphicTypes)
                        .noneMatch(candidate -> bind(candidate, inferred) != null)
                && inferred.stream().allMatch(argument -> NUMERIC_TYPES.contains(argument.oid()))) {
            var casts = expressions.implicitTypeCasts();
            var matches = candidates.stream().filter(candidate -> matching(candidate, inferred,
                    (from, to) -> from.equals(to) || casts.contains(new TypePair(from, to)))).toList();
            if (matches.size() == 1) compatible = matches.get(0).display();
        }
        var bound = polymorphic == null ? null : polymorphic.display();
        var signatures = candidates.stream().map(candidate -> polymorphic != null && candidate == polymorphic.signature()
                ? bound : candidate.display()).toList();
        return new Resolution(call.function(), inferred.stream().map(Argument::type).toList(),
                signatures, chosen, compatible, bound);
    }

    private static boolean hasPolymorphicTypes(NativeSignature signature) {
        return PolymorphicType.from(signature.resultOid()) != null
                || signature.parameters().stream().anyMatch(input -> PolymorphicType.from(input.oid()) != null);
    }

    private static final java.util.Set<Long> NUMERIC_TYPES = java.util.Set.of(20L, 21L, 23L, 700L, 701L, 1700L);
    private static final java.util.Set<Long> TEXT_TYPES = java.util.Set.of(25L, 1042L, 1043L);
    private record TypePair(long source, long target) {}

    private static java.util.Set<TypePair> readImplicitTypeCasts(JdbcSession session) throws SQLException {
        var result = new java.util.HashSet<TypePair>();
        try (var query = session.connection().prepareStatement("""
                SELECT castsource::bigint, casttarget::bigint
                FROM pg_catalog.pg_cast
                WHERE castcontext = 'i'
                  AND castsource IN (20,21,23,25,700,701,1042,1043,1700)
                  AND casttarget IN (20,21,23,25,700,701,1042,1043,1700)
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
        private final boolean project;
        private final Map<Long, CatalogType> nativeTypes = new HashMap<>();
        private java.util.Set<TypePair> implicitCasts;
        private int budget = 48;

        Expressions(JdbcSession session, String sql, List<SqlCompletionScope.Block> blocks, boolean project) {
            this.session = session;
            this.sql = sql;
            this.blocks = blocks;
            this.project = project;
        }

        private java.util.Set<TypePair> implicitTypeCasts() throws SQLException {
            if (implicitCasts == null) implicitCasts = readImplicitTypeCasts(session);
            return implicitCasts;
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
                var inferred = expression.size() == 1 && expression.get(0).keyword("NULL")
                        ? new Argument(null, "?", UNKNOWN_LITERAL_OID) : type(expression, depth);
                result.add(new Argument(name, inferred.type(), inferred.oid(), variadic));
            }
            return result;
        }

        private PolymorphicMatch polymorphic(Call call, List<Argument> arguments,
                                             List<NativeSignature> candidates) throws SQLException {
            if (arguments.stream().anyMatch(argument -> argument.oid() == 0)) return null;
            NativeSignature selected = null;
            CallShape shape = null;
            for (var candidate : candidates) {
                var bound = bind(candidate, arguments);
                if (bound == null) continue;
                // Keep competing overloads visible until their ranking can be proved.
                if (selected != null) return null;
                selected = candidate;
                shape = bound;
            }
            if (selected == null || !hasPolymorphicTypes(selected) || !selected.executable()
                    || shape.missingPolymorphicDefault() || (arguments.size() == 1 && namesType(call))) return null;

            var simple = new FamilyBinding(Family.SIMPLE);
            var common = new FamilyBinding(Family.COMMON);
            for (var argument : shape.arguments()) {
                var formal = PolymorphicType.from(argument.expected());
                if (formal == null) {
                    long oid = argument.actual().oid();
                    if (oid != argument.expected() && oid != UNKNOWN_LITERAL_OID) return null;
                    continue;
                }
                var family = formal.family() == Family.SIMPLE ? simple : common;
                if (argument.expandedVariadic()) family.forms.add(Form.ARRAY);
                if (!family.add(formal.form(), argument.actual())) return null;
            }
            var returnType = PolymorphicType.from(selected.resultOid());
            var returnFamily = returnType != null && returnType.family() == Family.SIMPLE ? simple : common;
            if (returnType != null) returnFamily.forms.add(returnType.form());
            if (!simple.resolve() || !common.resolve()) return null;

            var result = returnType == null ? nativeType(selected.resultOid()) : returnFamily.result(returnType.form());
            return result == null ? null : new PolymorphicMatch(selected, result.type());
        }

        private final class FamilyBinding {
            private final Family family;
            private final java.util.EnumSet<Form> forms = java.util.EnumSet.noneOf(Form.class);
            private final Map<Long, Argument> elements = new LinkedHashMap<>();
            private RangeTypes ranges;
            private long arrayOid;
            private CatalogType element;

            FamilyBinding(Family family) {
                this.family = family;
            }

            boolean add(Form form, Argument actual) throws SQLException {
                forms.add(form);
                if (actual.oid() == UNKNOWN_LITERAL_OID) return true;
                var input = nativeType(actual.oid());
                if (input == null || input.kind().equals("p")) return false;
                CatalogType contribution = input;
                if (form == Form.ARRAY) {
                    var array = baseType(input);
                    if (array == null || array.element() == 0) return false;
                    if (family == Family.SIMPLE && arrayOid != 0 && arrayOid != array.type().oid()) return false;
                    arrayOid = array.type().oid();
                    contribution = nativeType(array.element());
                } else if (form == Form.RANGE || form == Form.MULTIRANGE) {
                    var concrete = baseType(input);
                    if (concrete == null) return false;
                    var found = rangeTypes(concrete.type().oid(), form);
                    if (found == null || (ranges != null && ranges.range() != found.range())) return false;
                    ranges = found;
                    contribution = nativeType(found.element());
                }
                if (contribution == null) return false;
                elements.putIfAbsent(contribution.type().oid(), contribution.type());
                return true;
            }

            boolean resolve() throws SQLException {
                if (forms.isEmpty()) return true;
                if (family == Family.SIMPLE && elements.size() != 1) return false;
                var common = family == Family.SIMPLE ? elements.values().iterator().next()
                        : commonType(new TypeInputs(elements, false, false));
                element = nativeType(common.oid());
                var base = baseType(element);
                if (base == null || element.kind().equals("p")) return false;
                if (forms.contains(Form.ENUM) && !element.kind().equals("e")) return false;
                if (forms.contains(Form.NON_ARRAY) && base.element() != 0) return false;
                if (forms.contains(Form.ARRAY) && result(Form.ARRAY) == null) return false;
                if (forms.contains(Form.RANGE) || forms.contains(Form.MULTIRANGE)) {
                    return ranges != null && ranges.element() == element.type().oid()
                            && (!forms.contains(Form.MULTIRANGE) || ranges.multirange() != 0);
                }
                return true;
            }

            CatalogType result(Form form) throws SQLException {
                return switch (form) {
                    case SCALAR, NON_ARRAY, ENUM -> element;
                    case ARRAY -> nativeType(family == Family.SIMPLE && arrayOid != 0 ? arrayOid : element.array());
                    case RANGE -> nativeType(ranges.range());
                    case MULTIRANGE -> nativeType(ranges.multirange());
                };
            }
        }

        private CatalogType baseType(CatalogType type) throws SQLException {
            for (int depth = 0; type != null && depth < 8; depth++) {
                if (type.base() == 0) return type;
                type = nativeType(type.base());
            }
            return null;
        }

        private CatalogType nativeType(long oid) throws SQLException {
            if (oid == 0 || nativeTypes.containsKey(oid)) return nativeTypes.get(oid);
            CatalogType type = null;
            try (var query = session.connection().prepareStatement("""
                    SELECT pg_catalog.format_type(t.oid, NULL), t.typbasetype::bigint,
                           t.typarray::bigint, COALESCE(e.oid, 0)::bigint, t.typtype
                    FROM pg_catalog.pg_type t
                    LEFT JOIN pg_catalog.pg_type e ON e.oid = t.typelem AND e.typarray = t.oid
                    WHERE t.oid = ?::oid
                    """)) {
                query.setQueryTimeout(5);
                query.setLong(1, oid);
                try (var rows = query.executeQuery()) {
                    if (rows.next()) type = new CatalogType(new Argument(null, rows.getString(1), oid),
                            rows.getLong(2), rows.getLong(3), rows.getLong(4), rows.getString(5));
                }
            }
            nativeTypes.put(oid, type);
            return type;
        }

        private RangeTypes rangeTypes(long oid, Form form) throws SQLException {
            // The multirange column was added in PostgreSQL 14.
            try (var query = session.connection().prepareStatement("""
                    SELECT r.rngtypid::bigint, m.oid::bigint, r.rngsubtype::bigint
                    FROM pg_catalog.pg_range r
                    CROSS JOIN LATERAL (SELECT COALESCE((pg_catalog.to_jsonb(r)->>'rngmultitypid')::oid, 0) AS oid) m
                    WHERE CASE WHEN ? THEN m.oid ELSE r.rngtypid END = ?::oid
                    """)) {
                query.setQueryTimeout(5);
                query.setBoolean(1, form == Form.MULTIRANGE);
                query.setLong(2, oid);
                try (var rows = query.executeQuery()) {
                    return rows.next() ? new RangeTypes(rows.getLong(1), rows.getLong(2), rows.getLong(3)) : null;
                }
            }
        }

        private boolean namesType(Call call) throws SQLException {
            try (var query = session.connection().prepareStatement("""
                    SELECT EXISTS(SELECT 1 FROM pg_catalog.pg_type t
                                  JOIN pg_catalog.pg_namespace n ON n.oid = t.typnamespace
                                  WHERE t.typname = ? AND t.typisdefined
                                    AND (n.nspname = ? OR (? = '' AND pg_catalog.pg_type_is_visible(t.oid))))
                    """)) {
                query.setQueryTimeout(5);
                query.setString(1, call.function());
                query.setString(2, call.schema());
                query.setString(3, call.schema());
                try (var rows = query.executeQuery()) {
                    return rows.next() && rows.getBoolean(1);
                }
            }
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
            if (tokens.get(0).keyword("CASE") && closingCase(tokens, 0) == size - 1) {
                return conditionalType(caseResults(tokens), depth);
            }
            if (size >= 3 && tokens.get(0).keyword("COALESCE") && tokens.get(1).keyword("(")
                    && SqlCompletionScope.closing(tokens, 1, size) == size - 1) {
                var groups = SqlRoutineSignatures.argumentGroups(tokens, 2, size - 1, true);
                return groups.balanced() ? conditionalType(groups.arguments(), depth) : Argument.unknown();
            }
            if (size >= 3 && tokens.get(0).keyword("ARRAY") && tokens.get(1).keyword("[")
                    && closingBracket(tokens, 1) == size - 1) return arrayType(tokens, 1, depth);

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
                if (call != null && call.complete() && (!project || "pg_catalog".equals(call.schema()))) {
                    var arguments = arguments(call, depth + 1);
                    var candidates = postgresSignatures(session, call);
                    var matches = candidates.stream()
                            .filter(candidate -> matching(candidate, arguments, java.util.Objects::equals)).toList();
                    if (!project && matches.size() == 1 && !matches.get(0).returnsSet()) {
                        var signature = matches.get(0);
                        return new Argument(null, signature.display().result(), signature.resultOid());
                    }
                    var match = matches.isEmpty() ? polymorphic(call, arguments, candidates) : null;
                    if (match != null && !match.signature().returnsSet()
                            && (!project || Long.parseLong(match.signature().display().specificName()) < 16384))
                        return match.result();
                }
            }
            return postgresColumn(session, tokens, blocks, project);
        }

        private Argument conditionalType(List<List<Token>> branches, int depth) throws SQLException {
            return commonType(typeInputs(branches, depth, false));
        }

        private TypeInputs typeInputs(List<List<Token>> branches, int depth, boolean arrayElements) throws SQLException {
            if (branches.isEmpty() || branches.size() > budget) return null;
            var inputs = new LinkedHashMap<Long, Argument>();
            boolean hasNull = false;
            boolean hasTextLiteral = false;
            for (var branch : branches) {
                if (branch.isEmpty() && arrayElements) return null;
                if (branch.isEmpty() || branch.size() == 1 && branch.get(0).keyword("NULL")) {
                    hasNull = true;
                    continue;
                }
                if (branch.size() == 1 && branch.get(0).keyword("<string>")) {
                    hasTextLiteral = true;
                    continue;
                }
                // PostgreSQL permits bare bracket lists only inside an ARRAY constructor.
                var input = arrayElements && branch.get(0).keyword("[")
                        ? arrayType(branch, 0, depth + 1) : type(branch, depth + 1);
                if (input.oid() == 0 || input.oid() == 705) return null;
                inputs.putIfAbsent(input.oid(), input);
            }
            return new TypeInputs(inputs, hasNull, hasTextLiteral);
        }

        private Argument commonType(TypeInputs inputs) throws SQLException {
            if (inputs == null) return Argument.unknown();
            if (inputs.known().isEmpty()) return catalogType("text");
            if (inputs.known().size() == 1 && !inputs.hasNull() && !inputs.hasTextLiteral())
                return inputs.known().values().iterator().next();

            // PostgreSQL preserves a domain only when all inputs have that type.
            var bases = new LinkedHashMap<Long, Argument>();
            for (var input : inputs.known().values()) {
                var base = conditionalBaseType(input);
                if (base.oid() == 0) return Argument.unknown();
                bases.putIfAbsent(base.oid(), base);
            }
            // Converting an untyped string to a non-text value can depend on its contents.
            if (inputs.hasTextLiteral() && (bases.size() != 1 || !bases.containsKey(25L))) return Argument.unknown();
            if (bases.size() == 1) return bases.values().iterator().next();
            if (NUMERIC_TYPES.containsAll(bases.keySet())) return commonNumericType(bases);
            if (TEXT_TYPES.containsAll(bases.keySet())) return commonTextType(bases, true);
            return commonArrayType(bases);
        }

        private Argument commonNumericType(Map<Long, Argument> bases) throws SQLException {
            if (bases.size() == 1) return bases.values().iterator().next();
            var casts = implicitTypeCasts();
            var candidates = bases.values().stream().filter(target -> bases.keySet().stream()
                    .allMatch(source -> source == target.oid() || casts.contains(new TypePair(source, target.oid())))).toList();
            return candidates.size() == 1 ? candidates.get(0) : Argument.unknown();
        }

        private Argument commonTextType(Map<Long, Argument> types, boolean scalar) throws SQLException {
            // PostgreSQL keeps the first type when both casts are implicit. The preferred text type ends the search.
            var casts = implicitTypeCasts();
            Argument candidate = null;
            for (var type : types.values()) {
                if (candidate == null || casts.contains(new TypePair(candidate.oid(), type.oid()))
                        && !casts.contains(new TypePair(type.oid(), candidate.oid()))) candidate = type;
                if (scalar && candidate.oid() == 25) break;
            }
            long target = candidate.oid();
            return types.keySet().stream().allMatch(source -> source == target || casts.contains(new TypePair(source, target)))
                    ? candidate : Argument.unknown();
        }

        private Argument commonArrayType(Map<Long, Argument> arrays) throws SQLException {
            var elements = new LinkedHashMap<Long, Argument>();
            var byElement = new LinkedHashMap<Long, Argument>();
            for (var array : arrays.values()) {
                var type = nativeType(array.oid());
                if (type == null || type.element() == 0) return Argument.unknown();
                var element = nativeType(type.element());
                if (element == null) return Argument.unknown();
                elements.put(element.type().oid(), element.type());
                byElement.put(element.type().oid(), array);
            }
            if (NUMERIC_TYPES.containsAll(elements.keySet()))
                return byElement.getOrDefault(commonNumericType(elements).oid(), Argument.unknown());
            if (TEXT_TYPES.containsAll(elements.keySet()))
                return byElement.getOrDefault(commonTextType(elements, false).oid(), Argument.unknown());
            return Argument.unknown();
        }

        private Argument conditionalBaseType(Argument input) throws SQLException {
            if (NUMERIC_TYPES.contains(input.oid()) || TEXT_TYPES.contains(input.oid())) return input;
            try (var query = session.connection().prepareStatement(BASE_TYPE + """
                    SELECT oid::bigint, pg_catalog.format_type(oid, NULL)
                    FROM base_type WHERE typbasetype = 0
                    """)) {
                query.setQueryTimeout(5);
                query.setLong(1, input.oid());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) return new Argument(null, rows.getString(2), rows.getLong(1));
                }
            }
            return Argument.unknown();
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

        private Argument arrayType(List<Token> tokens, int opening, int depth) throws SQLException {
            if (depth > 8 || budget-- <= 0 || closingBracket(tokens, opening) != tokens.size() - 1)
                return Argument.unknown();
            var groups = SqlRoutineSignatures.argumentGroups(tokens, opening + 1, tokens.size() - 1, true);
            if (!groups.balanced()) return Argument.unknown();
            var inputs = typeInputs(groups.arguments(), depth, true);
            var common = commonType(inputs);
            if (common.oid() == 0) return Argument.unknown();
            try (var query = session.connection().prepareStatement("""
                    SELECT result.oid::bigint, pg_catalog.format_type(result.oid, NULL)
                    FROM pg_catalog.pg_type common
                    JOIN pg_catalog.pg_type result ON result.oid = CASE WHEN EXISTS (
                        SELECT 1 FROM pg_catalog.pg_type input_element
                        WHERE input_element.typarray = ANY (?::oid[]) AND input_element.typarray <> 0
                    ) THEN (
                        SELECT element.typarray FROM pg_catalog.pg_type element
                        WHERE element.oid = common.typelem AND element.typarray = common.oid
                    ) ELSE common.typarray END
                    WHERE common.oid = ?::oid
                    """)) {
                query.setQueryTimeout(5);
                // An already-array input adds a dimension to the same native type.
                // Check the original input OIDs because a domain over an array is a scalar here.
                String inputOids = inputs.known().keySet().stream().map(String::valueOf)
                        .collect(java.util.stream.Collectors.joining(",", "{", "}"));
                query.setString(1, inputOids);
                query.setLong(2, common.oid());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) return new Argument(null, rows.getString(2), rows.getLong(1));
                }
            }
            return Argument.unknown();
        }

        private Argument catalogType(String name) throws SQLException {
            return PostgresRoutineSignatures.catalogType(session, name, project);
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

    private static int closingCase(List<Token> tokens, int start) {
        int depth = 1;
        for (int i = start + 1; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) i = SqlCompletionScope.closing(tokens, i, tokens.size());
            else if (token.keyword("[")) i = closingBracket(tokens, i);
            else if (token.keyword("CASE")) depth++;
            else if (token.keyword("END") && --depth == 0) return i;
        }
        return tokens.size();
    }

    private static List<List<Token>> caseResults(List<Token> tokens) {
        int end = tokens.size() - 1;
        int cursor = caseClause(tokens, 1, end);
        var branches = new ArrayList<List<Token>>();
        while (tokens.get(cursor).keyword("WHEN")) {
            int then = caseClause(tokens, cursor + 1, end);
            if (then == cursor + 1 || !tokens.get(then).keyword("THEN")) return List.of();
            cursor = caseClause(tokens, then + 1, end);
            if (cursor == then + 1) return List.of();
            branches.add(tokens.subList(then + 1, cursor));
        }
        if (branches.isEmpty()) return List.of();
        if (cursor == end) {
            branches.add(0, List.of()); // An omitted ELSE is an untyped NULL.
        } else if (tokens.get(cursor).keyword("ELSE") && cursor + 1 < end
                && caseClause(tokens, cursor + 1, end) == end) {
            branches.add(0, tokens.subList(cursor + 1, end));
        } else {
            return List.of();
        }
        return branches;
    }

    private static int caseClause(List<Token> tokens, int start, int end) {
        for (int i = start; i < end; i++) {
            Token token = tokens.get(i);
            if (token.keyword("CASE")) i = closingCase(tokens, i);
            else if (token.keyword("(")) i = SqlCompletionScope.closing(tokens, i, end);
            else if (token.keyword("[")) i = closingBracket(tokens, i);
            else if (token.keyword("WHEN") || token.keyword("THEN") || token.keyword("ELSE")) return i;
        }
        return end;
    }

    private static int numericOperator(List<Token> tokens) {
        int sum = -1, product = -1;
        var permitted = java.util.Set.of("+", "-", "*", "/", "%");
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.keyword("CASE")) {
                i = closingCase(tokens, i);
                continue;
            }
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

    static List<String> projectArgumentTypes(JdbcSession session, Call call, String sql, List<Token> statement,
                                             int caret) throws SQLException {
        var blocks = SqlCompletionScope.visibleBlocks(statement, caret, DatabaseType.POSTGRESQL);
        var expressions = new Expressions(session, sql, blocks, true);
        var types = new ArrayList<String>();
        for (var argument : call.arguments()) {
            var type = expressions.type(argument, 0);
            if (type.oid() == 0 || type.oid() == 705) return null;
            types.add(type.type());
        }
        return types;
    }

    static String projectDeclaredType(JdbcSession session, String spelling) throws SQLException {
        var type = catalogType(session, spelling, true);
        return type.oid() == 0 ? null : type.type();
    }

    private static Argument catalogType(JdbcSession session, String name, boolean requireQualifiedType)
            throws SQLException {
        try (var query = session.connection().prepareStatement("""
                SELECT t.oid::bigint, pg_catalog.format_type(t.oid, NULL), n.nspname
                FROM pg_catalog.pg_type t JOIN pg_catalog.pg_namespace n ON n.oid = t.typnamespace
                WHERE t.oid = pg_catalog.to_regtype(?)
                """)) {
            query.setQueryTimeout(5);
            query.setString(1, name);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return Argument.unknown();
                if (requireQualifiedType && !"pg_catalog".equals(rows.getString(3))) {
                    var tokens = QueryEditSupport.tokenize(name, DatabaseType.POSTGRESQL);
                    if (tokens.size() < 3 || !tokens.get(0).name() || !tokens.get(1).keyword(".") || !tokens.get(2).name())
                        return Argument.unknown();
                }
                return new Argument(null, rows.getString(2), rows.getLong(1));
            }
        } catch (SQLException invalidType) {
            if ("22P02".equals(invalidType.getSQLState()) || "42601".equals(invalidType.getSQLState()))
                return Argument.unknown();
            throw invalidType;
        }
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

    private record Candidate(String schema, String name, long oid, String result, int defaults,
                             long variadic, long resultOid, boolean returnsSet, boolean executable) {}

    private static List<NativeSignature> postgresSignatures(JdbcSession session, Call call) throws SQLException {
        var group = new LinkedHashMap<Candidate, List<NativeParameter>>();
        try (var query = session.connection().prepareStatement("""
                SELECT n.nspname, p.proname, p.oid::bigint AS identity, p.pronargdefaults,
                       p.provariadic::bigint AS variadic, p.prorettype::bigint AS result_oid, p.proretset,
                       pg_catalog.has_schema_privilege(p.pronamespace, 'USAGE')
                           AND pg_catalog.has_function_privilege(p.oid, 'EXECUTE') AS executable,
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
                            rows.getInt("pronargdefaults"), rows.getLong("variadic"), rows.getLong("result_oid"),
                            rows.getBoolean("proretset"), rows.getBoolean("executable"));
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
            return new NativeSignature(display, params, key.defaults(), key.variadic(),
                    key.resultOid(), key.returnsSet(), key.executable());
        }).toList();
    }

    private static boolean matching(NativeSignature candidate, List<Argument> arguments,
                                    java.util.function.BiPredicate<Long, Long> matches) {
        var shape = bind(candidate, arguments);
        return shape != null && shape.arguments().stream()
                .allMatch(argument -> argument.actual().oid() != 0 && matches.test(argument.actual().oid(), argument.expected()));
    }

    private static CallShape bind(NativeSignature candidate, List<Argument> arguments) {
        var parameters = candidate.parameters();
        int count = parameters.size();
        int variadic = candidate.variadic() == 0 ? -1 : count - 1;
        boolean explicit = !arguments.isEmpty() && arguments.get(arguments.size() - 1).explicitVariadic();
        if (explicit && variadic < 0) return null;
        if ((variadic < 0 || explicit) && arguments.size() > count) return null;
        boolean[] used = new boolean[count];
        var bound = new ArrayList<BoundArgument>(arguments.size());
        int next = 0;
        boolean named = false;
        for (var argument : arguments) {
            int index;
            if (argument.name() == null) {
                if (named) return null;
                index = variadic >= 0 && !explicit ? Math.min(next++, variadic) : next++;
            } else {
                named = true;
                index = 0;
                while (index < count && !argument.name().equals(parameters.get(index).display().name())) index++;
                if (index == variadic && !explicit) return null;
            }
            if (index >= count || (argument.explicitVariadic() && (!explicit || index != variadic))) return null;
            boolean expanded = index == variadic && !explicit;
            if (!expanded && used[index]) return null;
            used[index] = true;
            bound.add(new BoundArgument(argument, expanded ? candidate.variadic() : parameters.get(index).oid(), expanded));
        }
        if (variadic >= 0 && !used[variadic]) return null;
        boolean missingDefault = false;
        for (int index = 0; index < count; index++) {
            if (used[index]) continue;
            if (index < count - candidate.defaults()) return null;
            missingDefault |= PolymorphicType.from(parameters.get(index).oid()) != null;
        }
        return new CallShape(bound, missingDefault);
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
            if (!standard && depth == 0 && brackets == 0 && token.keyword("CASE")) {
                i = closingCase(tokens, i);
                continue;
            }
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
