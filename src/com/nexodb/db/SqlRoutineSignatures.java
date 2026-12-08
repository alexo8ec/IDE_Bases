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
                            boolean optional, boolean variadic) {
        public Parameter(int position, String name, String type, int jdbcType) {
            this(position, name, type, jdbcType, false, false);
        }
    }
    public record Signature(String schema, String function, String specificName, String result, List<Parameter> parameters) {
        public Signature { parameters = List.copyOf(parameters); }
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
                             Signature compatible) {
        public Resolution(String function, List<String> arguments, List<Signature> signatures, Signature exact) {
            this(function, arguments, signatures, exact, null);
        }
    }
    record Call(String catalog, String schema, String function, List<List<Token>> arguments) {}
    private record Identity(String schema, String name, String specific) {}
    private record Type(String name, int jdbc) {
        static final Type UNKNOWN = new Type("?", Types.OTHER);
    }
    private static final class SignatureDraft {
        final List<Parameter> input = new ArrayList<>();
        String result = "";
    }

    public static Resolution resolve(JdbcSession origin, JdbcSession reader, String sql, int caret) throws SQLException {
        if (origin != reader && origin.profile().type() == DatabaseType.SQLSERVER) {
            return SqlServerRoutineSignatures.readInEditorContext(origin, reader, sql, caret);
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
        var catalog = new SqlColumnCompletion(session);
        String database = text(session.connection().getCatalog());
        List<Type> inferred = new ArrayList<>();
        for (var arg : call.arguments()) {
            Type known = type(arg, engine);
            inferred.add(known == Type.UNKNOWN ? catalogType(arg, visible, catalog, database, engine) : known);
        }
        var candidates = engine == DatabaseType.SQLSERVER ? SqlServerRoutineSignatures.read(session, call) : signatures(session, call);
        var matches = candidates.stream().filter(candidate ->
                candidate.parameters().size() == inferred.size() && exactArguments(candidate, inferred)).toList();
        return new Resolution(call.function(), inferred.stream().map(Type::name).toList(), candidates,
                matches.size() == 1 ? matches.get(0) : null);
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

    private static boolean exactArguments(Signature candidate, List<Type> inferred) {
        for (int i = 0; i < inferred.size(); i++) {
            Type actual = inferred.get(i);
            if (actual.jdbc() == Types.OTHER || actual.jdbc() != candidate.parameters().get(i).jdbcType()) return false;
        }
        return true;
    }

    static Call call(List<Token> tokens, int caret, DatabaseType dialect) {
        Call found = null;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var name = tokens.get(i);
            if (name.start() > caret) break;
            if (!name.name() || !tokens.get(i + 1).keyword("(") || name.keyword("CAST") || name.keyword("IN")
                    || name.keyword("VALUES") || name.keyword("OVER")) continue;
            int close = SqlCompletionScope.closing(tokens, i + 1, tokens.size());
            if (close >= tokens.size() || caret > tokens.get(close).end()) continue;
            var args = new ArrayList<List<Token>>();
            int start = i + 2, depth = 0;
            for (int j = start; j < close; j++) {
                Token token = tokens.get(j);
                if (token.keyword("(")) depth++;
                else if (token.keyword(")")) depth--;
                else if (depth == 0 && token.keyword(",")) {
                    args.add(tokens.subList(start, j));
                    start = j + 1;
                }
            }
            if (start < close) args.add(tokens.subList(start, close));
            String schema = i >= 2 && tokens.get(i - 1).keyword(".") && tokens.get(i - 2).name()
                    ? spelling(tokens.get(i - 2), dialect) : "";
            String catalog = "";
            if (dialect == DatabaseType.SQLSERVER && i >= 3 && tokens.get(i - 3).keyword(".")) {
                if (schema.isEmpty() || i < 4 || !tokens.get(i - 4).name()
                        || i >= 5 && tokens.get(i - 5).keyword(".")) continue;
                catalog = spelling(tokens.get(i - 4), dialect);
            }
            found = new Call(catalog, schema, spelling(name, dialect), args);
        }
        return found;
    }

    private static Type type(List<Token> argument, DatabaseType dialect) {
        if (argument.size() == 1) {
            var token = argument.get(0);
            if (token.keyword("TRUE") || token.keyword("FALSE")) return new Type("BOOLEAN", Types.BOOLEAN);
            if (!token.identifier() && token.value().matches("[+-]?[0-9]+")) {
                try { Integer.parseInt(token.value()); return new Type("INTEGER", Types.INTEGER); }
                catch (NumberFormatException ignored) { return Type.UNKNOWN; }
            }
            if (!token.identifier() && token.value().equals("<string>") && dialect != DatabaseType.POSTGRESQL)
                return new Type("VARCHAR", Types.VARCHAR);
        }
        int size = argument.size();
        if (size >= 5 && argument.get(0).keyword("CAST") && argument.get(size - 3).keyword("AS")
                && argument.get(size - 1).keyword(")"))
            return cast(argument.get(size - 2).value(), dialect);
        if (dialect == DatabaseType.POSTGRESQL && size >= 4 && argument.get(size - 3).keyword(":")
                && argument.get(size - 2).keyword(":")) return cast(argument.get(size - 1).value(), dialect);
        if (size == 2 && argument.get(1).value().equals("<string>")) return cast(argument.get(0).value(), dialect);
        return Type.UNKNOWN;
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
                    if (column.name().equals(spelling(leaf, dialect))) candidates.add(column.jdbcType());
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

    private static Type cast(String name, DatabaseType dialect) {
        String sql = name.toUpperCase(Locale.ROOT);
        int type = switch (sql) {
            case "INT", "INTEGER", "INT4" -> dialect == DatabaseType.ORACLE ? Types.NUMERIC : Types.INTEGER;
            case "INT8", "BIGINT" -> Types.BIGINT;
            case "SMALLINT", "INT2" -> Types.SMALLINT;
            case "NUMERIC", "NUMBER" -> Types.NUMERIC;
            case "DECIMAL", "DEC" -> dialect == DatabaseType.POSTGRESQL ? Types.NUMERIC : Types.DECIMAL;
            case "CHAR", "CHARACTER" -> Types.CHAR;
            case "VARCHAR", "VARCHAR2" -> Types.VARCHAR;
            case "TEXT" -> Types.LONGVARCHAR;
            case "BOOLEAN", "BOOL" -> Types.BOOLEAN;
            case "DATE" -> Types.DATE;
            case "TIMESTAMP", "DATETIME" -> Types.TIMESTAMP;
            case "REAL", "FLOAT4" -> Types.REAL;
            case "DOUBLE", "FLOAT8" -> Types.DOUBLE;
            default -> Types.OTHER;
        };
        return new Type(sql, type);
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

