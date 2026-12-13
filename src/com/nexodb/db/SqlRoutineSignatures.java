package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlText;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import static com.nexodb.util.I18n.tr;

/** Catalog signatures for a function call and conservative inference for literal and cast arguments. */
public final class SqlRoutineSignatures {
    private SqlRoutineSignatures() {}

    public record Parameter(int position, String name, String type, int jdbcType,
                            boolean optional, boolean variadic, List<String> typeIdentity) {
        public Parameter { typeIdentity = List.copyOf(typeIdentity); }
        public Parameter(int position, String name, String type, int jdbcType, boolean optional, boolean variadic) {
            this(position, name, type, jdbcType, optional, variadic, List.of());
        }
        public Parameter(int position, String name, String type, int jdbcType) {
            this(position, name, type, jdbcType, false, false);
        }
    }
    public record Signature(String schema, String function, String specificName, String result, List<Parameter> parameters,
                            List<String> resultTypeIdentity) {
        public Signature {
            parameters = List.copyOf(parameters);
            resultTypeIdentity = List.copyOf(resultTypeIdentity);
        }
        public Signature(String schema, String function, String specificName, String result, List<Parameter> parameters) {
            this(schema, function, specificName, result, parameters, List.of());
        }
        public String declaration() {
            String qualified = schema.isBlank() ? function : schema + "." + function;
            return qualified + "(" + String.join(", ", parameters.stream()
                    .map(p -> p.name().isBlank() ? p.type() : p.name() + " " + p.type()).toList()) + ")";
        }

        public String label() {
            return declaration() + (result.isBlank() ? "" : " → " + result);
        }
    }
    public record Resolution(String function, List<String> arguments, List<Signature> signatures, Signature exact,
                             Signature compatible, Signature polymorphic) {
        public Resolution(String function, List<String> arguments, List<Signature> signatures, Signature exact,
                          Signature compatible) {
            this(function, arguments, signatures, exact, compatible, null);
        }
        public Resolution(String function, List<String> arguments, List<Signature> signatures, Signature exact) {
            this(function, arguments, signatures, exact, null);
        }
    }
    record Call(String catalog, String schema, String function, List<List<Token>> arguments, boolean complete) {}
    private record Identity(String schema, String name, String specific) {}
    record Type(String name, int jdbc, List<String> identity) {
        Type(String name, int jdbc) { this(name, jdbc, List.of()); }
        static final Type UNKNOWN = new Type("?", Types.OTHER);
    }
    private record Argument(String name, Type type) {}
    private static final class SignatureDraft {
        final List<Parameter> input = new ArrayList<>();
        String result = "";
    }

    public static Resolution resolve(JdbcSession origin, JdbcSession reader, String sql, int caret) throws SQLException {
        if (origin != reader && origin.profile().type() == DatabaseType.SQLSERVER) {
            return SqlServerRoutineSignatures.readInEditorContext(origin, reader, sql, caret);
        }
        if (origin != reader && NativeScalarSignatures.supports(origin.profile().type())) {
            var identity = NativeScalarSignatures.readerIdentity(origin);
            if (!identity.equals(NativeScalarSignatures.readerIdentity(reader))) throw readerMismatch();
            var answer = resolve(reader, sql, caret);
            if (!identity.equals(NativeScalarSignatures.readerIdentity(origin))) throw readerMismatch();
            return answer;
        }
        if (origin.profile().type() != DatabaseType.POSTGRESQL || origin == reader) return resolve(reader, sql, caret);
        var context = PostgresRoutineSignatures.readContext(origin);
        PostgresRoutineSignatures.useContext(reader, context);
        Resolution result = resolve(reader, sql, caret);
        if (!context.equals(PostgresRoutineSignatures.readContext(origin))) {
            throw new SQLException(tr("Cambió la base, el rol o la ruta de esquemas durante la lectura de firmas."));
        }
        return result;
    }

    private static SQLException readerMismatch() {
        return new SQLException(tr("La lectura auxiliar no comparte el usuario o los roles de la consulta."));
    }

    public static Resolution resolve(JdbcSession session, String sql, int caret) throws SQLException {
        var engine = session.profile().type();
        var slice = SqlText.statementSlice(sql, caret, engine);
        var tokens = QueryEditSupport.tokenize(slice.text(), engine);
        var call = call(tokens, slice.caret(), engine);
        if (call == null) throw new IllegalArgumentException(tr("Sitúa el cursor en el nombre o los argumentos de una función."));
        if (engine == DatabaseType.POSTGRESQL) {
            return PostgresRoutineSignatures.resolve(session, slice.text(), slice.caret(), call, tokens);
        }
        var visible = SqlCompletionScope.visibleBlocks(tokens, slice.caret(), engine);
        return new Expressions(session, engine, visible).resolve(call, 0);
    }

    private static final class Expressions {
        private final JdbcSession session;
        private final DatabaseType engine;
        private final List<SqlCompletionScope.Block> visible;
        private final SqlColumnCompletion catalog;
        private final String database;
        private final java.util.Map<Call, List<Signature>> cache = new java.util.HashMap<>();
        private int budget = 48;

        Expressions(JdbcSession session, DatabaseType engine, List<SqlCompletionScope.Block> visible) throws SQLException {
            this.session = session;
            this.engine = engine;
            this.visible = visible;
            this.catalog = new SqlColumnCompletion(session);
            this.database = engine == DatabaseType.ORACLE ? JdbcDatabaseContext.oracleSchema(session.connection())
                    : text(session.connection().getCatalog());
        }

        Resolution resolve(Call call, int depth) throws SQLException {
            List<Argument> inferred = new ArrayList<>();
            for (var argument : call.arguments()) {
                boolean named = engine == DatabaseType.ORACLE && argument.size() > 3 && argument.get(0).name()
                        && argument.get(1).keyword("=") && argument.get(2).keyword(">");
                String name = named ? spelling(argument.get(0), engine) : "";
                inferred.add(new Argument(name, infer(named ? argument.subList(3, argument.size()) : argument, depth)));
            }
            var key = new Call(call.catalog(), call.schema(), call.function(), List.of(), true);
            var candidates = cache.get(key);
            if (candidates == null) {
                candidates = switch (engine) {
                    case SQLSERVER -> SqlServerRoutineSignatures.read(session, call);
                    case MYSQL, MARIADB, ORACLE -> NativeScalarSignatures.read(session, call, database);
                    default -> signatures(session, call);
                };
                cache.put(key, candidates);
            }
            var matches = call.complete() ? candidates.stream().filter(candidate -> matches(candidate, inferred, false)).toList()
                    : List.<Signature>of();
            Signature exact = matches.size() == 1 ? matches.get(0) : null;
            Signature compatible = null;
            if (call.complete() && matches.isEmpty()
                    && (engine == DatabaseType.SQLSERVER || engine == DatabaseType.MYSQL || engine == DatabaseType.MARIADB)) {
                var widened = candidates.stream().filter(candidate -> matches(candidate, inferred, true)).toList();
                if (widened.size() == 1) compatible = widened.get(0);
            }
            return new Resolution(call.function(), inferred.stream().map(argument -> argument.type().name()).toList(),
                    candidates, exact, compatible);
        }

        private Type infer(List<Token> tokens, int depth) throws SQLException {
            if (tokens.isEmpty() || depth > 8 || budget-- <= 0 || Thread.currentThread().isInterrupted()) return Type.UNKNOWN;
            int size = tokens.size();
            if (tokens.get(0).keyword("(") && SqlCompletionScope.closing(tokens, 0, size) == size - 1)
                return infer(tokens.subList(1, size - 1), depth + 1);
            Type literal = type(tokens, engine);
            if (literal != Type.UNKNOWN) return literal;
            if (engine == DatabaseType.SQLSERVER) {
                var nativeExpression = sqlServerNativeExpression(tokens, depth);
                if (nativeExpression != null) return nativeExpression;
            }
            if (engine == DatabaseType.ORACLE) {
                var declared = castTarget(tokens);
                if (!declared.isEmpty()) return oracleObject(declared);
            }
            int open = 0;
            while (open < size && !tokens.get(open).keyword("(")) open++;
            if (open > 0 && open < size && SqlCompletionScope.closing(tokens, open, size) == size - 1
                    && !identifierParts(tokens.subList(0, open)).isEmpty()) {
                var nested = call(tokens, tokens.get(open - 1).start(), engine);
                if (nested != null) {
                    var result = resolve(nested, depth + 1);
                    var signature = result.exact() != null ? result.exact() : result.compatible();
                    if (signature != null) {
                        if (!signature.resultTypeIdentity().isEmpty())
                            return new Type(signature.result(), Types.OTHER, signature.resultTypeIdentity());
                        var builtin = cast(signature.result().replaceFirst("\\([^()]*\\)$", ""), engine);
                        return builtin != Type.UNKNOWN || engine != DatabaseType.ORACLE ? builtin
                                : oracleObject(QueryEditSupport.tokenize(signature.result(), engine));
                    }
                }
            }
            if (engine == DatabaseType.SQLSERVER)
                return SqlServerRoutineSignatures.columnType(session, tokens, visible);
            return catalogType(tokens, visible, catalog, database, engine);
        }

        private Type sqlServerNativeExpression(List<Token> tokens, int depth) throws SQLException {
            int open = trailingCallOpen(tokens);
            if (open < 1) return null;
            if (open == 1) {
                String type = SqlServerRoutineSignatures.nativeClrName(sqlServerConversionTarget(tokens));
                return type == null ? null : SqlServerRoutineSignatures.describeNativeExpression(session,
                        "SELECT CAST(NULL AS " + type + ")");
            }
            var member = tokens.get(open - 1);
            if (!member.value().matches("[A-Za-z][A-Za-z0-9_]{0,127}")) return null;
            String method = member.value();
            String caller;
            String declaration = "";
            if (open >= 4 && tokens.get(open - 3).keyword(":") && tokens.get(open - 2).keyword(":")
                    && tokens.get(open - 3).end() == tokens.get(open - 2).start()) {
                String nativeType = SqlServerRoutineSignatures.nativeClrName(tokens.subList(0, open - 3));
                if (nativeType == null) return null;
                caller = nativeType + "::";
            } else if (open >= 3 && tokens.get(open - 2).keyword(".")) {
                var receiver = tokens.subList(0, open - 2);
                if (!receiver.get(receiver.size() - 1).keyword(")") && !isSqlServerColumnReference(receiver))
                    return null;
                String nativeType = SqlServerRoutineSignatures.nativeClrOperand(infer(receiver, depth + 1));
                if (nativeType == null) return Type.UNKNOWN;
                declaration = "DECLARE @receiver " + nativeType + "; ";
                caller = "@receiver.";
            } else {
                return null;
            }
            var group = argumentGroups(tokens, open + 1, tokens.size() - 1, false);
            if (!group.balanced() || group.arguments().size() > 8) return Type.UNKNOWN;
            var placeholders = new ArrayList<String>();
            for (var argument : group.arguments()) {
                String placeholder = sqlServerMethodArgument(argument, depth);
                if (placeholder == null) return Type.UNKNOWN;
                placeholders.add(placeholder);
            }
            // The server binds only generated metadata SQL. The user's expressions and literal values stay in the editor.
            return SqlServerRoutineSignatures.describeNativeExpression(session,
                    declaration + "SELECT " + caller + method + "(" + String.join(", ", placeholders) + ")");
        }

        private boolean isSqlServerColumnReference(List<Token> tokens) {
            var parts = identifierParts(tokens);
            return parts.size() > 1 && visible.stream().anyMatch(block -> block.sources().stream()
                    .anyMatch(source -> SqlCompletionScope.matches(source, parts.subList(0, parts.size() - 1), engine)));
        }

        private String sqlServerMethodArgument(List<Token> argument, int depth) throws SQLException {
            if (argument.size() == 1 && argument.get(0).keyword("NULL")) return "NULL";
            if (argument.size() == 1 && !argument.get(0).identifier() && argument.get(0).value().matches("0[xX][0-9a-fA-F]*"))
                return "CAST(NULL AS varbinary(max))";
            var type = infer(argument, depth + 1);
            String name = SqlServerRoutineSignatures.nativeClrOperand(type);
            if (name == null && type.identity().isEmpty()) {
                name = switch (type.jdbc()) {
                    case Types.BIT -> "bit";
                    case Types.TINYINT -> "tinyint";
                    case Types.SMALLINT -> "smallint";
                    case Types.INTEGER -> "int";
                    case Types.BIGINT -> "bigint";
                    case Types.NUMERIC, Types.DECIMAL -> "decimal(38,10)";
                    case Types.DOUBLE, Types.FLOAT -> "float";
                    case Types.REAL -> "real";
                    case Types.NCHAR, Types.NVARCHAR -> "nvarchar(max)";
                    case Types.CHAR, Types.VARCHAR -> "varchar(max)";
                    case Types.SQLXML -> "xml";
                    case Types.BINARY, Types.VARBINARY -> "varbinary(max)";
                    default -> null;
                };
            }
            return name == null ? null : "CAST(NULL AS " + name + ")";
        }

        private Type oracleObject(List<Token> name) throws SQLException {
            var parts = identifierParts(name);
            if (parts.isEmpty() || parts.size() > 2) return Type.UNKNOWN;
            String owner = parts.size() == 2 ? spelling(parts.get(0), engine) : database;
            String type = spelling(parts.get(parts.size() - 1), engine);
            var identity = List.of(owner, type);
            try (var query = session.connection().prepareStatement("""
                    SELECT 1 FROM SYS.ALL_TYPES WHERE OWNER = ? AND TYPE_NAME = ? AND TYPECODE IN ('OBJECT', 'COLLECTION')
                    """)) {
                query.setQueryTimeout(5);
                query.setString(1, owner);
                query.setString(2, type);
                try (var rows = query.executeQuery()) {
                    return rows.next() ? new Type(NativeScalarSignatures.oracleTypeName(identity), Types.OTHER, identity)
                            : Type.UNKNOWN;
                }
            }
        }
    }

    private static int trailingCallOpen(List<Token> tokens) {
        if (!tokens.get(tokens.size() - 1).keyword(")")) return -1;
        int brackets = 0;
        for (int index = tokens.size() - 1; index >= 0; index--) {
            if (tokens.get(index).keyword(")")) brackets++;
            if (tokens.get(index).keyword("(") && --brackets == 0) return index;
        }
        return -1;
    }

    private static List<Signature> signatures(JdbcSession session, Call call) throws SQLException {
        var connection = session.connection();
        var metadata = connection.getMetaData();
        String escape = metadata.getSearchStringEscape();
        String schema = call.schema().isEmpty() ? null : escaped(call.schema(), escape);
        String function = escaped(call.function(), escape);
        var byIdentity = new LinkedHashMap<Identity, SignatureDraft>();
        try (var results = metadata.getFunctionColumns(connection.getCatalog(), schema, function, "%")) {
            for (int count = 0; results.next(); count++) {
                if (count >= 2000) throw new SQLException(tr("Acota la búsqueda al esquema de la función."));
                String name = results.getString("FUNCTION_NAME");
                if (!call.function().equals(name)) continue;
                var key = new Identity(text(results.getString("FUNCTION_SCHEM")), name, text(results.getString("SPECIFIC_NAME")));
                var draft = byIdentity.computeIfAbsent(key, ignored -> new SignatureDraft());
                int kind = results.getInt("COLUMN_TYPE");
                String type = text(results.getString("TYPE_NAME"));
                if (kind == DatabaseMetaData.functionReturn) draft.result = type;
                if (kind == DatabaseMetaData.functionColumnIn || kind == DatabaseMetaData.functionColumnInOut) {
                    draft.input.add(new Parameter(results.getInt("ORDINAL_POSITION"), text(results.getString("COLUMN_NAME")),
                            type, results.getInt("DATA_TYPE")));
                }
            }
        }
        List<Signature> result = new ArrayList<>();
        byIdentity.forEach((key, draft) -> result.add(new Signature(key.schema(), key.name(), key.specific(), draft.result,
                draft.input.stream().sorted(Comparator.comparingInt(Parameter::position)).toList())));
        return List.copyOf(result);
    }

    private static boolean matches(Signature candidate, List<Argument> inferred, boolean allowWidening) {
        var parameters = candidate.parameters();
        boolean[] used = new boolean[parameters.size()];
        boolean named = false;
        int positional = 0;
        for (var argument : inferred) {
            int index;
            if (argument.name().isEmpty()) {
                if (named) return false;
                index = positional++;
            } else {
                named = true;
                index = 0;
                while (index < parameters.size() && !argument.name().equals(parameters.get(index).name())) index++;
            }
            if (index >= parameters.size() || used[index]) return false;
            used[index] = true;
            var parameter = parameters.get(index);
            if (!argument.type().identity().isEmpty() || !parameter.typeIdentity().isEmpty()) {
                if (!argument.type().identity().equals(parameter.typeIdentity())) return false;
                continue;
            }
            int from = argument.type().jdbc(), to = parameter.jdbcType();
            if (from == Types.OTHER || (from != to && !(allowWidening && integerWidening(from, to)))) return false;
        }
        for (int i = 0; i < used.length; i++) if (!used[i] && !parameters.get(i).optional()) return false;
        return true;
    }

    private static boolean integerWidening(int from, int to) {
        return switch (from) {
            case Types.TINYINT -> to == Types.SMALLINT || to == Types.INTEGER || to == Types.BIGINT;
            case Types.SMALLINT -> to == Types.INTEGER || to == Types.BIGINT;
            case Types.INTEGER -> to == Types.BIGINT;
            default -> false;
        };
    }

    record ArgumentGroups(List<List<Token>> arguments, boolean balanced) {}

    static ArgumentGroups argumentGroups(List<Token> tokens, int start, int end, boolean brackets) {
        var args = new ArrayList<List<Token>>();
        var delimiters = new java.util.ArrayDeque<String>();
        for (int i = start; i < end; i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) delimiters.push(")");
            else if (brackets && token.keyword("[")) delimiters.push("]");
            else if (token.keyword(")") || brackets && token.keyword("]")) {
                if (delimiters.isEmpty() || !token.keyword(delimiters.pop()))
                    return new ArgumentGroups(args, false);
            } else if (delimiters.isEmpty() && token.keyword(",")) {
                args.add(tokens.subList(start, i));
                start = i + 1;
            }
        }
        if (start < end || !args.isEmpty()) args.add(tokens.subList(start, end));
        return new ArgumentGroups(args, delimiters.isEmpty() && args.stream().noneMatch(List::isEmpty));
    }

    private static final java.util.Set<String> POSTGRES_SPECIAL_FORMS =
            java.util.Set.of("CASE", "COALESCE", "NULLIF", "GREATEST", "LEAST");

    static Call call(List<Token> tokens, int caret, DatabaseType dialect) {
        Call found = null;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var name = tokens.get(i);
            if (name.start() > caret) break;
            if (!name.name() || !tokens.get(i + 1).keyword("(") || name.keyword("CAST") || name.keyword("IN")
                    || name.keyword("VALUES") || name.keyword("OVER")) continue;
            if (dialect == DatabaseType.POSTGRESQL && !name.identifier()
                    && (i == 0 || !tokens.get(i - 1).keyword("."))
                    && POSTGRES_SPECIAL_FORMS.contains(name.value().toUpperCase(Locale.ROOT))) continue;
            int close = SqlCompletionScope.closing(tokens, i + 1, tokens.size());
            boolean complete = close < tokens.size();
            if (complete && caret > tokens.get(close).end()) continue;
            var groups = argumentGroups(tokens, i + 2, close, dialect == DatabaseType.POSTGRESQL);
            String schema = i >= 2 && tokens.get(i - 1).keyword(".") && tokens.get(i - 2).name()
                    ? spelling(tokens.get(i - 2), dialect) : "";
            String catalog = "";
            if ((dialect == DatabaseType.SQLSERVER || dialect == DatabaseType.ORACLE) && i >= 3 && tokens.get(i - 3).keyword(".")) {
                if (schema.isEmpty() || i < 4 || !tokens.get(i - 4).name()
                        || i >= 5 && tokens.get(i - 5).keyword(".")) continue;
                catalog = spelling(tokens.get(i - 4), dialect);
            }
            found = new Call(catalog, schema, spelling(name, dialect), groups.arguments(), complete && groups.balanced());
        }
        return found;
    }

    private static Type type(List<Token> argument, DatabaseType dialect) {
        if (argument.size() == 1) {
            var token = argument.get(0);
            if (dialect != DatabaseType.SQLSERVER && (token.keyword("TRUE") || token.keyword("FALSE")))
                return new Type("BOOLEAN", Types.BOOLEAN);
            if (token.value().equals("<string>") && !token.identifier())
                return cast(dialect == DatabaseType.ORACLE ? "CHAR" : "VARCHAR", dialect);
        }
        int size = argument.size();
        var target = castTarget(argument);
        if (!target.isEmpty()) return castType(target, dialect);
        if (size == 2 && argument.get(0).keyword("N") && argument.get(1).value().equals("<string>"))
            return cast(dialect == DatabaseType.SQLSERVER ? "NVARCHAR" : dialect == DatabaseType.ORACLE ? "NCHAR" : "VARCHAR", dialect);
        if (dialect != DatabaseType.SQLSERVER && size == 2 && argument.get(1).value().equals("<string>")
                && (argument.get(0).keyword("DATE") || argument.get(0).keyword("TIMESTAMP") || argument.get(0).keyword("TIME")))
            return cast(argument.get(0).value(), dialect);
        return numericLiteral(argument, dialect);
    }

    private static List<Token> castTarget(List<Token> argument) {
        return castTarget(argument, false);
    }

    private static List<Token> sqlServerConversionTarget(List<Token> expression) {
        if (expression.get(0).keyword("CONVERT") || expression.get(0).keyword("TRY_CONVERT")) {
            var groups = argumentGroups(expression, 2, expression.size() - 1, false);
            if (groups.balanced() && (groups.arguments().size() == 2 || groups.arguments().size() == 3)
                    && groups.arguments().stream().noneMatch(List::isEmpty)) return groups.arguments().get(0);
            return List.of();
        }
        return castTarget(expression, true);
    }

    private static List<Token> castTarget(List<Token> argument, boolean sqlServer) {
        int size = argument.size();
        if (size >= 5 && (argument.get(0).keyword("CAST") || sqlServer && argument.get(0).keyword("TRY_CAST"))
                && argument.get(1).keyword("(")
                && SqlCompletionScope.closing(argument, 1, size) == size - 1) {
            int depth = 0;
            for (int i = 2; i < size - 1; i++) {
                var token = argument.get(i);
                if (token.keyword("(")) depth++;
                else if (token.keyword(")")) depth--;
                else if (depth == 0 && token.keyword("AS") && i > 2)
                    return argument.subList(i + 1, size - 1);
            }
        }
        return List.of();
    }

    private static Type castType(List<Token> type, DatabaseType dialect) {
        if (type.isEmpty() || !type.get(0).name() || type.get(0).identifier()) return Type.UNKNOWN;
        String name = type.get(0).value();
        if (type.size() == 1 || (type.size() == 2 && type.get(1).keyword("INTEGER")
                && (type.get(0).keyword("SIGNED") || type.get(0).keyword("UNSIGNED"))))
            return cast(name, dialect);
        if (type.size() >= 4 && type.get(1).keyword("(") && type.get(type.size() - 1).keyword(")")
                && validTypeModifiers(type.subList(2, type.size() - 1), dialect)) {
            return cast(name, dialect);
        }
        return Type.UNKNOWN;
    }

    private static boolean validTypeModifiers(List<Token> modifiers, DatabaseType dialect) {
        var first = modifiers.get(0);
        if (dialect == DatabaseType.SQLSERVER && modifiers.size() == 1 && first.keyword("MAX")) return true;
        if (!unsignedInteger(first)) return false;
        if (modifiers.size() == 1) return true;
        if (dialect == DatabaseType.ORACLE && modifiers.size() == 2
                && (modifiers.get(1).keyword("BYTE") || modifiers.get(1).keyword("CHAR"))) return true;
        if (!modifiers.get(1).keyword(",")) return false;
        return modifiers.size() == 3 && unsignedInteger(modifiers.get(2))
                || dialect == DatabaseType.ORACLE && modifiers.size() == 4
                && modifiers.get(2).keyword("-") && unsignedInteger(modifiers.get(3));
    }

    private static boolean unsignedInteger(Token token) {
        return !token.identifier() && token.value().matches("[0-9]+");
    }

    private static Type numericLiteral(List<Token> tokens, DatabaseType dialect) {
        if (tokens.isEmpty() || tokens.size() > 7) return Type.UNKNOWN;
        var literal = new StringBuilder();
        int end = tokens.get(0).start();
        for (var token : tokens) {
            if (token.identifier() || token.start() != end) return Type.UNKNOWN;
            literal.append(token.value());
            end = token.end();
        }
        String value = literal.toString();
        if (value.length() > 64 || !value.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?"))
            return Type.UNKNOWN;
        if (dialect == DatabaseType.ORACLE) return cast("NUMBER", dialect);
        if (value.indexOf('e') >= 0 || value.indexOf('E') >= 0)
            return cast(dialect == DatabaseType.SQLSERVER ? "FLOAT" : "DOUBLE", dialect);
        if (value.contains(".")) return cast("DECIMAL", dialect);
        try {
            long integral = Long.parseLong(value);
            if (integral >= Integer.MIN_VALUE && integral <= Integer.MAX_VALUE) return cast("INT", dialect);
            return cast(dialect == DatabaseType.SQLSERVER ? "DECIMAL" : "BIGINT", dialect);
        } catch (NumberFormatException outsideLong) {
            return dialect == DatabaseType.SQLSERVER && value.length() <= 38 ? cast("DECIMAL", dialect) : Type.UNKNOWN;
        }
    }

    private static Type catalogType(List<Token> argument, List<SqlCompletionScope.Block> blocks,
                                    SqlColumnCompletion catalog, String database, DatabaseType dialect) throws SQLException {
        var path = identifierParts(argument);
        if (path.isEmpty()) return Type.UNKNOWN;
        var leaf = path.get(path.size() - 1);
        var parts = path.subList(0, path.size() - 1);
        for (var block : blocks) {
            var sources = block.sources().stream().filter(source -> parts.isEmpty()
                    || SqlCompletionScope.matches(source, parts, dialect)).toList();
            if (sources.isEmpty()) continue;
            List<Integer> candidates = new ArrayList<>();
            for (var source : sources) {
                if (source.parts().isEmpty() || source.projection() != null) return Type.UNKNOWN;
                var columns = catalog.catalogColumns(source, database);
                if (columns.isEmpty()) return Type.UNKNOWN;
                for (var column : columns) {
                    String expected = spelling(leaf, dialect);
                    if (column.name().equals(expected) || (dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB)
                            && column.name().equalsIgnoreCase(expected)) candidates.add(column.jdbcType());
                }
            }
            if (candidates.size() > 1) return Type.UNKNOWN;
            if (candidates.size() == 1) {
                int jdbc = candidates.get(0);
                try { return new Type(java.sql.JDBCType.valueOf(jdbc).getName(), jdbc); }
                catch (IllegalArgumentException ignored) { return Type.UNKNOWN; }
            }
            if (!parts.isEmpty()) return Type.UNKNOWN;
        }
        return Type.UNKNOWN;
    }

    static List<Token> identifierParts(List<Token> argument) {
        if (argument.isEmpty() || argument.size() > 7 || argument.size() % 2 == 0) return List.of();
        var parts = new ArrayList<Token>();
        for (int i = 0; i < argument.size(); i++) {
            var token = argument.get(i);
            if (i % 2 == 0 && token.name()) parts.add(token);
            else if (i % 2 != 1 || !token.keyword(".")) return List.of();
        }
        return List.copyOf(parts);
    }

    static int sqlServerType(String name) {
        return cast(name, DatabaseType.SQLSERVER).jdbc();
    }

    static int nativeType(String name, DatabaseType dialect) {
        return cast(name, dialect).jdbc();
    }

    private static Type cast(String name, DatabaseType dialect) {
        String sql = name.toUpperCase(Locale.ROOT);
        int type = switch (sql) {
            case "INT", "INTEGER", "INT4" -> dialect == DatabaseType.ORACLE ? Types.NUMERIC : Types.INTEGER;
            case "INT8", "BIGINT" -> Types.BIGINT;
            case "SIGNED" -> dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB ? Types.BIGINT : Types.OTHER;
            case "SMALLINT", "INT2" -> Types.SMALLINT;
            case "TINYINT" -> Types.TINYINT;
            case "MEDIUMINT", "PLS_INTEGER", "BINARY_INTEGER" -> Types.INTEGER;
            case "NUMERIC", "NUMBER" -> Types.NUMERIC;
            case "DECIMAL", "DEC" -> dialect == DatabaseType.POSTGRESQL ? Types.NUMERIC : Types.DECIMAL;
            case "CHAR", "CHARACTER" -> Types.CHAR;
            case "VARCHAR", "VARCHAR2" -> Types.VARCHAR;
            case "NCHAR" -> Types.NCHAR;
            case "NVARCHAR", "NVARCHAR2" -> Types.NVARCHAR;
            case "TEXT" -> Types.LONGVARCHAR;
            case "BOOLEAN", "BOOL" -> Types.BOOLEAN;
            case "DATE" -> Types.DATE;
            case "DATETIME2", "DATETIME", "SMALLDATETIME" -> Types.TIMESTAMP;
            case "TIMESTAMP" -> dialect == DatabaseType.SQLSERVER ? Types.BINARY : Types.TIMESTAMP;
            case "TIME" -> Types.TIME;
            case "BINARY", "ROWVERSION" -> Types.BINARY;
            case "RAW", "VARBINARY" -> Types.VARBINARY;
            case "BIT" -> Types.BIT;
            case "XML" -> dialect == DatabaseType.SQLSERVER ? Types.SQLXML : Types.OTHER;
            case "REAL", "FLOAT4" -> Types.REAL;
            case "BINARY_FLOAT" -> Types.REAL;
            case "BINARY_DOUBLE", "DOUBLE", "FLOAT8" -> Types.DOUBLE;
            case "FLOAT" -> dialect == DatabaseType.SQLSERVER ? Types.DOUBLE
                    : dialect == DatabaseType.ORACLE ? Types.NUMERIC : Types.FLOAT;
            default -> Types.OTHER;
        };
        return type == Types.OTHER ? Type.UNKNOWN : new Type(sql, type);
    }

    private static String escaped(String text, String escape) {
        if (escape == null || escape.isEmpty()) return text;
        return text.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
    }

    static String spelling(Token token, DatabaseType dialect) {
        if (token.identifier()) return token.value();
        return switch (dialect) {
            case ORACLE, H2 -> token.value().toUpperCase(Locale.ROOT);
            case POSTGRESQL -> token.value().toLowerCase(Locale.ROOT);
            default -> token.value();
        };
    }

    static String text(String value) { return value == null ? "" : value; }
}

