package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Collects relations and projected names from the query block that owns the caret. */
final class SqlCompletionScope {
    private static final Set<String> CLAUSES = Set.of("WHERE", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER",
            "CROSS", "FULL", "ON", "USING", "SET", "VALUES", "ORDER", "GROUP", "HAVING", "LIMIT",
            "OFFSET", "UNION", "INTERSECT", "EXCEPT", "MINUS", "RETURNING", "OUTPUT", "FETCH", "FOR", "WITH", "QUALIFY");
    private static final Set<String> PROJECTION_END = Set.of("FROM", "WHERE", "ORDER", "GROUP", "HAVING", "LIMIT",
            "OFFSET", "FETCH", "FOR", "UNION", "INTERSECT", "EXCEPT", "MINUS", "QUALIFY");
    private static final Set<String> UNNAMED_EXPRESSIONS = Set.of("NULL", "TRUE", "FALSE", "UNKNOWN",
            "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "SYSDATE", "SYSTIMESTAMP");

    record Projection(List<Token> names, boolean complete) {
        static final Projection UNKNOWN = new Projection(List.of(), false);

        Projection rename(List<Token> aliases) {
            if (!complete || aliases.size() > names.size()) return new Projection(aliases, false);
            List<Token> renamed = new ArrayList<>(aliases);
            renamed.addAll(names.subList(aliases.size(), names.size()));
            return new Projection(List.copyOf(renamed), true);
        }
    }

    record Source(List<Token> parts, Token aliasToken, Projection projection) {
        String alias() { return aliasToken == null ? "" : aliasToken.value(); }
        String table() { return parts.get(parts.size() - 1).value(); }
        Token qualifier() { return aliasToken == null ? parts.get(parts.size() - 1) : aliasToken; }
        List<String> projected() {
            return projection == null ? null : projection.names().stream().map(Token::value).distinct().toList();
        }
    }

    private record With(int start, int end, Map<String, Source> entries) {}

    static List<String> cteNames(String statement, int caret) {
        List<Token> tokens = QueryEditSupport.tokenize(statement);
        return with(tokens, caret, DatabaseType.GENERIC, null).entries().values().stream().map(Source::table).toList();
    }

    static List<Source> sources(List<Token> tokens, int caret, DatabaseType type) {
        With with = with(tokens, caret, type, null);
        int start = with.start();
        int end = with.end();
        // Descend into SELECT subqueries containing the caret. Parentheses in
        // function calls still leave the caret in the surrounding query block.
        if (caret >= 0) {
            for (int i = start; i + 1 < end && tokens.get(i).start() < caret; i++) {
                if (!tokens.get(i).keyword("(") || !tokens.get(i + 1).keyword("SELECT")) continue;
                int close = closing(tokens, i, end);
                if (close == end || tokens.get(close).start() >= caret) {
                    start = i + 1;
                    end = close;
                }
            }
        }
        for (int i = start; caret >= 0 && i < end; i++) {
            Token token = tokens.get(i);
            if (token.keyword("(")) {
                i = closing(tokens, i, end);
            } else if (token.keyword("UNION") || token.keyword("INTERSECT") || token.keyword("EXCEPT") || token.keyword("MINUS")) {
                if (token.start() >= caret) {
                    end = i;
                    break;
                }
                start = i + 1;
            }
        }
        List<Source> sources = new ArrayList<>();
        boolean inFrom = false;
        for (int i = start; i < end; i++) {
            Token token = tokens.get(i);
            boolean from = token.keyword("FROM");
            boolean relation = from || token.keyword("JOIN") || token.keyword("UPDATE")
                    || token.keyword("INTO") || (inFrom && token.keyword(","));
            if (from) inFrom = true;
            else if (!relation && !token.identifier() && CLAUSES.contains(key(token))) inFrom = false;
            if (!relation || i + 1 >= end) {
                if (token.keyword("(")) i = closing(tokens, i, end);
                continue;
            }
            int next = i + 1;
            List<Token> parts = new ArrayList<>();
            Projection projected = null;
            if (tokens.get(next).keyword("(")) {
                int close = closing(tokens, next, end);
                if (close == end) break;
                projected = projection(tokens, next + 1, close);
                next = close + 1;
            } else if (tokens.get(next).name()) {
                parts.add(tokens.get(next++));
                while (next + 1 < end && tokens.get(next).keyword(".") && tokens.get(next + 1).name()) {
                    parts.add(tokens.get(next + 1));
                    next += 2;
                }
                if (parts.size() == 1) {
                    Source cte = with.entries().get(identifierKey(parts.get(0), type));
                    if (cte != null) projected = cte.projection();
                }
            } else continue;
            if (next < end && tokens.get(next).keyword("AS")) next++;
            Token alias = next < end && alias(tokens.get(next)) ? tokens.get(next++) : null;
            if (alias != null && next < end && tokens.get(next).keyword("(")) {
                int close = closing(tokens, next, end);
                if (close == end) break;
                List<Token> renamed = nameList(tokens, next + 1, close);
                projected = renamed.isEmpty() ? Projection.UNKNOWN
                        : (projected == null ? Projection.UNKNOWN : projected).rename(renamed);
                next = close + 1;
            }
            if (parts.isEmpty() && alias != null) parts.add(alias);
            if (!parts.isEmpty()) sources.add(new Source(List.copyOf(parts), alias, projected));
            i = next - 1;
        }
        return sources;
    }

    static List<Token> cteDeclarations(List<Token> tokens) {
        List<Token> declarations = new ArrayList<>();
        with(tokens, -1, DatabaseType.GENERIC, declarations);
        return declarations;
    }

    private static With with(List<Token> tokens, int caret, DatabaseType type, List<Token> declarations) {
        Map<String, Source> entries = new LinkedHashMap<>();
        if (tokens.isEmpty() || !tokens.get(0).keyword("WITH")) return new With(0, tokens.size(), entries);
        boolean recursive = tokens.size() > 1 && tokens.get(1).keyword("RECURSIVE");
        int i = recursive ? 2 : 1;
        while (i < tokens.size() && tokens.get(i).name()) {
            Token name = tokens.get(i++);
            List<Token> columns = null;
            if (i < tokens.size() && tokens.get(i).keyword("(")) {
                int close = closing(tokens, i, tokens.size());
                columns = nameList(tokens, i + 1, close);
                i = close + 1;
            }
            if (i >= tokens.size() || !tokens.get(i++).keyword("AS")) break;
            if (i < tokens.size() && tokens.get(i).keyword("NOT")) i++;
            if (i < tokens.size() && tokens.get(i).keyword("MATERIALIZED")) i++;
            if (i >= tokens.size() || !tokens.get(i).keyword("(")) break;
            int close = closing(tokens, i, tokens.size());
            Projection projected = projection(tokens, i + 1, close);
            if (columns != null) projected = columns.isEmpty() ? Projection.UNKNOWN : projected.rename(columns);
            if (close + 1 < tokens.size() && (tokens.get(close + 1).keyword("SEARCH") || tokens.get(close + 1).keyword("CYCLE"))) {
                projected = new Projection(projected.names(), false);
            }
            if (caret >= 0 && (close == tokens.size() || tokens.get(close).end() >= caret)) {
                if (recursive) entries.put(identifierKey(name, type), new Source(List.of(name), null, projected));
                return new With(i + 1, close, entries);
            }
            entries.put(identifierKey(name, type), new Source(List.of(name), null, projected));
            if (declarations != null) declarations.add(name);
            i = close + 1;
            if (i >= tokens.size() || !tokens.get(i).keyword(",")) return new With(Math.min(i, tokens.size()), tokens.size(), entries);
            i++;
        }
        return new With(0, tokens.size(), entries);
    }

    private static List<Token> nameList(List<Token> tokens, int start, int end) {
        List<Token> names = new ArrayList<>();
        for (int i = start; i < end; i += 2) {
            if (!tokens.get(i).name() || (i + 1 < end && !tokens.get(i + 1).keyword(","))) return List.of();
            names.add(tokens.get(i));
        }
        return (end - start) % 2 == 0 ? List.of() : List.copyOf(names);
    }

    private static Projection projection(List<Token> tokens, int start, int end) {
        if (start >= end || !tokens.get(start).keyword("SELECT")) return Projection.UNKNOWN;
        int columnStart = start + 1;
        if (columnStart < end && (tokens.get(columnStart).keyword("ALL") || tokens.get(columnStart).keyword("DISTINCT"))) columnStart++;
        List<Token> names = new ArrayList<>();
        boolean complete = true;
        for (int i = columnStart; i <= end; i++) {
            if (i < end && tokens.get(i).keyword("(")) {
                i = closing(tokens, i, end);
                if (i < end) continue;
            }
            boolean finished = i == end || (!tokens.get(i).identifier() && PROJECTION_END.contains(key(tokens.get(i))));
            if (finished || tokens.get(i).keyword(",")) {
                if (i < end && tokens.get(i).keyword("FOR")) complete = false;
                int size = i - columnStart;
                if (size > 0) {
                    Token last = tokens.get(i - 1);
                    boolean simple = (size == 1 && (last.identifier() || !UNNAMED_EXPRESSIONS.contains(key(last))))
                            || (size == 3 && tokens.get(i - 2).keyword(".") && tokens.get(i - 3).name());
                    boolean named = size > 1 && tokens.get(i - 2).keyword("AS");
                    if (last.name() && (simple || named)) names.add(last);
                    else complete = false;
                }
                if (finished) break;
                columnStart = i + 1;
            }
        }
        return new Projection(List.copyOf(names), complete && !names.isEmpty());
    }

    private static int closing(List<Token> tokens, int open, int end) {
        int depth = 1;
        for (int i = open + 1; i < end; i++) {
            if (tokens.get(i).keyword("(")) depth++;
            if (tokens.get(i).keyword(")") && --depth == 0) return i;
        }
        return end;
    }

    private static boolean alias(Token token) {
        return token.name() && (token.identifier() || !CLAUSES.contains(key(token)));
    }

    private static String key(Token token) {
        return token.identifier() ? token.value() : token.value().toUpperCase(Locale.ROOT);
    }

    static String identifierKey(Token token, DatabaseType type) {
        return switch (type) {
            case POSTGRESQL -> token.identifier() ? token.value() : token.value().toLowerCase(Locale.ROOT);
            case ORACLE -> token.identifier() ? token.value() : token.value().toUpperCase(Locale.ROOT);
            default -> token.value().toUpperCase(Locale.ROOT);
        };
    }
}
