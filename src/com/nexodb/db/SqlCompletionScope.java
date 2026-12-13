package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Collects relations and projected names from the query block that owns the caret. */
final class SqlCompletionScope {
    private static final Set<String> CLAUSES = Set.of("WHERE", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER",
            "CROSS", "FULL", "ON", "USING", "SET", "VALUES", "ORDER", "GROUP", "HAVING", "LIMIT",
            "OFFSET", "UNION", "INTERSECT", "EXCEPT", "MINUS", "RETURNING", "OUTPUT", "FETCH", "FOR", "WITH", "QUALIFY", "NATURAL", "LATERAL", "APPLY", "WINDOW", "CONNECT", "START", "TABLESAMPLE", "PARTITION", "PIVOT", "UNPIVOT");
    private static final Set<String> PROJECTION_END = Set.of("FROM", "WHERE", "ORDER", "GROUP", "HAVING", "LIMIT",
            "OFFSET", "FETCH", "FOR", "UNION", "INTERSECT", "EXCEPT", "MINUS", "QUALIFY", "WINDOW", "INTO");
    private static final Set<String> UNNAMED_EXPRESSIONS = Set.of("NULL", "TRUE", "FALSE", "UNKNOWN",
            "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "SYSDATE", "SYSTIMESTAMP");

    private static final Set<String> END_FROM = Set.of("WHERE", "GROUP", "HAVING", "ORDER", "LIMIT",
            "OFFSET", "FETCH", "FOR", "QUALIFY", "WINDOW", "RETURNING", "OUTPUT", "SET", "VALUES", "CONNECT", "START");
    private static final Set<String> ALIAS_PREFIXES = Set.of("AS", "NOT", "COLLATE", "ZONE", "INTERVAL", "DATE",
            "TIMESTAMP", "TIME", "NEW");
    private static final Set<String> SET_OPERATORS = Set.of("UNION", "INTERSECT", "EXCEPT", "MINUS");

    record Projection(List<Token> positions, boolean fixedWidth) {
        static final Projection UNKNOWN = new Projection(List.of(), false);

        List<Token> names() { return positions.stream().filter(java.util.Objects::nonNull).toList(); }
        boolean complete() { return fixedWidth && !positions.isEmpty() && positions.stream().noneMatch(java.util.Objects::isNull); }

        Projection rename(List<Token> aliases) {
            if (!fixedWidth || aliases.size() > positions.size()) return new Projection(aliases, false);
            List<Token> renamed = new ArrayList<>(positions);
            for (int i = 0; i < aliases.size(); i++) renamed.set(i, aliases.get(i));
            return new Projection(Collections.unmodifiableList(renamed), true);
        }
    }

    record Source(List<Token> parts, Token aliasToken, Projection projection, SqlCteWrite cteWrite) {
        Source(List<Token> parts, Token aliasToken, Projection projection) {
            this(parts, aliasToken, projection, null);
        }

        String alias() { return aliasToken == null ? "" : aliasToken.value(); }
        String table() { return parts.get(parts.size() - 1).value(); }
        Token qualifier() { return aliasToken == null ? parts.get(parts.size() - 1) : aliasToken; }
        List<String> projected(DatabaseType type) {
            return projection == null ? null : projection.names().stream()
                    .map(token -> outputName(token, type)).distinct().toList();
        }
    }

    private record With(int start, int end, Map<String, Source> entries) {}
    private record CteTrace(String name, int depth) {}

    static List<String> cteNames(String statement, int caret, DatabaseType type) {
        List<Token> tokens = QueryEditSupport.tokenize(statement, type);
        return with(tokens, caret, type, null).entries().values().stream()
                .map(source -> outputName(source.qualifier(), type)).toList();
    }

    /** Nearest block first. A derived table has its own namespace. */
    record Block(int start, int end, int previousStart, int setOperator, List<Source> sources, Set<Integer> derivedTables,
                 Map<Integer, Block> lateralParents, Map<Integer, JoinMerge> merges, boolean complete, boolean setOperation,
                 Projection setOutput) {}

    record JoinMerge(boolean natural, Set<String> columns) {
        boolean includes(String name) { return natural || columns.contains(name); }
    }

    static List<Source> sources(List<Token> tokens, int caret, DatabaseType type) {
        return visibleBlocks(tokens, caret, type).get(0).sources();
    }

    static List<Block> visibleBlocks(List<Token> tokens, int caret, DatabaseType type) {
        List<Block> parents = new ArrayList<>();
        Map<String, Source> entries = new LinkedHashMap<>();
        int start = 0, end = tokens.size();
        while (true) {
            With local = with(tokens.subList(start, end), caret, type, null);
            entries.putAll(local.entries());
            end = start + local.end();
            start += local.start();

            boolean setOperation = false;
            int previousStart = -1, setOperator = -1, firstStart = start, firstSetOperator = -1;
            for (int i = start; caret >= 0 && i < end; i++) {
                Token token = tokens.get(i);
                if (token.keyword("(")) {
                    i = closing(tokens, i, end);
                } else if (!token.identifier() && SET_OPERATORS.contains(key(token))) {
                    setOperation = true;
                    if (token.start() >= caret) {
                        end = i;
                        break;
                    }
                    if (firstSetOperator < 0) firstSetOperator = i;
                    previousStart = start;
                    setOperator = i;
                    start = i + 1;
                    if (start < end && (tokens.get(start).keyword("ALL") || tokens.get(start).keyword("DISTINCT"))) start++;
                }
            }

            boolean firstBranchNames = type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER
                    || type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
            Projection setOutput = firstSetOperator >= 0 && firstBranchNames
                    ? projection(tokens, firstStart, firstSetOperator, type) : null;
            Block block = readBlock(tokens, start, end, previousStart, setOperator, type, entries, setOperation, setOutput, null);
            int child = subqueryAt(tokens, start, end, caret);
            if (child < 0) {
                var visible = new ArrayList<Block>();
                visible.add(block);
                for (int i = parents.size() - 1; i >= 0; i--) visible.add(parents.get(i));
                return List.copyOf(visible);
            }
            Block lateral = block.lateralParents().get(child);
            if (lateral != null) parents.add(lateral);
            else if (block.derivedTables().contains(child)) parents.clear();
            else parents.add(block);
            end = closing(tokens, child, end);
            start = child + 1;
        }
    }

    private static int subqueryAt(List<Token> tokens, int start, int end, int caret) {
        for (int i = start; caret >= 0 && i + 1 < end && tokens.get(i).start() < caret; i++) {
            if (!tokens.get(i).keyword("(") || !startsQuery(tokens.get(i + 1))) continue;
            int close = closing(tokens, i, end);
            if (close == end || tokens.get(close).start() >= caret) return i;
            i = close;
        }
        return -1;
    }

    static boolean startsQuery(Token token) {
        return token.keyword("SELECT") || token.keyword("WITH");
    }

    private static Block readBlock(List<Token> tokens, int start, int end, int previousStart, int setOperator,
                                   DatabaseType type,
                                   Map<String, Source> entries, boolean setOperation, Projection setOutput, CteTrace trace) {
        List<Source> sources = new ArrayList<>();
        Set<Integer> derived = new HashSet<>();
        Map<Integer, Block> lateralParents = new LinkedHashMap<>();
        Map<Integer, JoinMerge> merges = new LinkedHashMap<>();
        boolean inFrom = false, natural = false, complete = true;
        for (int i = start; i < end; i++) {
            Token token = tokens.get(i);
            boolean from = token.keyword("FROM");
            boolean insert = type == DatabaseType.SQLSERVER && i == start && token.keyword("INSERT");
            boolean relation = from || token.keyword("JOIN") || token.keyword("APPLY") || token.keyword("UPDATE")
                    || token.keyword("INTO") || insert || (inFrom && token.keyword(","));
            boolean rootUpdate = i == start && token.keyword("UPDATE");
            if (from || rootUpdate && MysqlColumnCatalog.supports(type)) inFrom = true;
            else if (!token.identifier() && END_FROM.contains(key(token))) inFrom = false;
            if (inFrom && token.keyword("NATURAL")) natural = true;
            if (inFrom && token.keyword("USING") && i + 1 < end && tokens.get(i + 1).keyword("(")) {
                int close = closing(tokens, i + 1, end);
                Set<String> columns = new HashSet<>();
                for (Token column : nameList(tokens, i + 2, close)) columns.add(identifierKey(column, type));
                if (!sources.isEmpty()) merges.put(sources.size() - 1, new JoinMerge(false, Set.copyOf(columns)));
                i = close;
                continue;
            }
            if (!relation || i + 1 >= end) {
                if (token.keyword("(")) i = closing(tokens, i, end);
                if (relation) complete = false;
                continue;
            }
            int next = rootUpdate || insert ? SqlWriteScope.afterModifiers(tokens, i + 1, end, type) : i + 1;
            if (insert && next < end && tokens.get(next).keyword("INTO")) next++;
            if (next >= end) {
                complete = false;
                break;
            }
            boolean lateral = token.keyword("APPLY") || tokens.get(next).keyword("LATERAL");
            if (tokens.get(next).keyword("LATERAL") || tokens.get(next).keyword("ONLY")) next++;
            if (next >= end) {
                complete = false;
                break;
            }
            List<Token> parts = new ArrayList<>();
            Projection projected = null;
            SqlCteWrite cteWrite = null;
            int derivedStart = -1, derivedEnd = -1;
            if (tokens.get(next).keyword("(")) {
                derived.add(next);
                if (lateral) lateralParents.put(next, new Block(start, next, previousStart, setOperator, List.copyOf(sources), Set.of(), Map.of(),
                        Map.copyOf(merges), complete, setOperation, setOutput));
                int close = closing(tokens, next, end);
                if (close == end) {
                    complete = false;
                    break;
                }
                projected = projection(tokens, next + 1, close, type);
                derivedStart = next + 1;
                derivedEnd = close;
                next = close + 1;
            } else if (tokens.get(next).name()) {
                parts.add(tokens.get(next++));
                while (next + 1 < end && tokens.get(next).keyword(".") && tokens.get(next + 1).name()) {
                    parts.add(tokens.get(next + 1));
                    next += 2;
                }
                if (parts.size() == 1) {
                    Source cte = entries.get(identifierKey(parts.get(0), type));
                    if (cte != null) {
                        projected = cte.projection();
                        cteWrite = cte.cteWrite();
                    }
                }
                if (next < end && tokens.get(next).keyword("(") && (inFrom || token.keyword("APPLY"))) {
                    // A table-valued function needs catalog information about its result, not its name as a table.
                    projected = Projection.UNKNOWN;
                    cteWrite = null;
                    next = closing(tokens, next, end) + 1;
                }
            } else {
                complete = false;
                continue;
            }
            if (next < end && tokens.get(next).keyword("AS")) next++;
            Token alias = next < end && alias(tokens.get(next)) ? tokens.get(next++) : null;
            boolean renamedProjection = false, validAliasCount = true;
            if (alias != null && next < end && tokens.get(next).keyword("(")) {
                int close = closing(tokens, next, end);
                if (close == end) {
                    complete = false;
                    break;
                }
                List<Token> renamed = nameList(tokens, next + 1, close);
                renamedProjection = true;
                validAliasCount = projected != null && projected.fixedWidth() && renamed.size() == projected.positions().size();
                projected = renamed.isEmpty() ? Projection.UNKNOWN
                        : (projected == null ? Projection.UNKNOWN : projected).rename(renamed);
                cteWrite = null;
                next = close + 1;
            }
            if (trace != null && derivedStart >= 0 && alias != null && validAliasCount) {
                cteWrite = SqlCteWrite.resolve(tokens, derivedStart, derivedEnd, trace.name(), entries, projected,
                        renamedProjection, trace.depth() + 1);
            }
            if (parts.isEmpty() && alias != null) parts.add(alias);
            if (parts.isEmpty()) complete = false;
            else {
                if (natural && token.keyword("JOIN")) merges.put(sources.size(), new JoinMerge(true, Set.of()));
                sources.add(new Source(List.copyOf(parts), alias, projected, cteWrite));
            }
            if (token.keyword("JOIN")) natural = false;
            i = next - 1;
        }
        return new Block(start, end, previousStart, setOperator, List.copyOf(sources), Set.copyOf(derived), Map.copyOf(lateralParents),
                Map.copyOf(merges), complete, setOperation, setOutput);
    }

    static List<Token> cteDeclarations(List<Token> tokens) {
        List<Token> declarations = new ArrayList<>();
        with(tokens, -1, DatabaseType.GENERIC, declarations);
        return declarations;
    }

    static boolean hasMainSelect(List<Token> tokens, DatabaseType type) {
        int start = mainStatementStart(tokens, type);
        return start < tokens.size() && tokens.get(start).keyword("SELECT");
    }

    static int mainStatementStart(List<Token> tokens, DatabaseType type) {
        return with(tokens, -1, type, null).start();
    }

    static List<Source> cteSources(List<Token> tokens, int from, int end, Map<String, Source> earlier, String name, int depth) {
        var block = readBlock(tokens, from, end, -1, -1, DatabaseType.SQLSERVER, earlier, false, null, new CteTrace(name, depth));
        return block.complete() ? block.sources() : List.of();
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
            Projection projected = projection(tokens, i + 1, close, type);
            boolean validColumnCount = columns == null || projected.fixedWidth() && columns.size() == projected.positions().size();
            if (columns != null) projected = columns.isEmpty() ? Projection.UNKNOWN : projected.rename(columns);
            if (close + 1 < tokens.size() && (tokens.get(close + 1).keyword("SEARCH") || tokens.get(close + 1).keyword("CYCLE"))) {
                projected = new Projection(projected.names(), false);
            }
            if (caret >= 0 && (close == tokens.size() || tokens.get(close).end() >= caret)) {
                if (recursive) entries.put(identifierKey(name, type), new Source(List.of(name), null, projected));
                return new With(i + 1, close, entries);
            }
            String key = identifierKey(name, type);
            var cteWrite = type == DatabaseType.SQLSERVER && validColumnCount && !entries.containsKey(key)
                    ? SqlCteWrite.resolve(tokens, i + 1, close, key, entries, projected, columns != null, 0) : null;
            entries.put(key, new Source(List.of(name), null, projected, cteWrite));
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

    static Projection projection(List<Token> tokens, int start, int end, DatabaseType type) {
        if (start >= end || !tokens.get(start).keyword("SELECT")) return Projection.UNKNOWN;
        int columnStart = selectListStart(tokens, start + 1, end, type);
        List<Token> positions = new ArrayList<>();
        boolean fixedWidth = true;
        for (int i = columnStart; i <= end; i++) {
            if (i < end && tokens.get(i).keyword("(")) {
                i = closing(tokens, i, end);
                if (i < end) continue;
            }
            boolean finished = i == end || (!tokens.get(i).identifier() && PROJECTION_END.contains(key(tokens.get(i))));
            if (finished || tokens.get(i).keyword(",")) {
                if (i < end && tokens.get(i).keyword("FOR")) fixedWidth = false;
                int size = i - columnStart;
                if (size > 0) {
                    Token last = tokens.get(i - 1);
                    boolean simple = (size == 1 && (last.identifier() || !UNNAMED_EXPRESSIONS.contains(key(last))))
                            || (size == 3 && tokens.get(i - 2).keyword(".") && tokens.get(i - 3).name());
                    boolean named = size > 1 && tokens.get(i - 2).keyword("AS");
                    boolean wildcard = last.keyword("*") && (size == 1 || tokens.get(i - 2).keyword("."));
                    positions.add(last.name() && (simple || named || implicitAlias(tokens, columnStart, i)) ? last : null);
                    fixedWidth &= !wildcard;
                } else fixedWidth = false;
                if (finished) break;
                columnStart = i + 1;
            }
        }
        return new Projection(Collections.unmodifiableList(positions), fixedWidth);
    }

    static int selectListStart(List<Token> tokens, int start, int end, DatabaseType type) {
        if (start < end && (tokens.get(start).keyword("ALL") || tokens.get(start).keyword("DISTINCT"))) {
            boolean distinct = tokens.get(start++).keyword("DISTINCT");
            if (distinct && (type == DatabaseType.POSTGRESQL || type == DatabaseType.GENERIC) && start + 1 < end && tokens.get(start).keyword("ON") && tokens.get(start + 1).keyword("("))
                start = Math.min(end, closing(tokens, start + 1, end) + 1);
        }
        if ((type == DatabaseType.SQLSERVER || type == DatabaseType.GENERIC) && start + 1 < end && tokens.get(start).keyword("TOP")
                && (tokens.get(start + 1).keyword("(") || tokens.get(start + 1).value().matches("[0-9]+"))) {
            start++;
            start = tokens.get(start).keyword("(") ? Math.min(end, closing(tokens, start, end) + 1) : start + 1;
            if (start < end && tokens.get(start).keyword("PERCENT")) start++;
            if (start + 1 < end && tokens.get(start).keyword("WITH") && tokens.get(start + 1).keyword("TIES")) start += 2;
        }
        return start;
    }

    static boolean implicitAlias(List<Token> tokens, int start, int end) {
        if (end - start < 2) return false;
        Token last = tokens.get(end - 1), previous = tokens.get(end - 2);
        if (!alias(last) || previous.end() == last.start() || tokens.get(start).keyword("INTERVAL")) return false;
        if (previous.identifier() || previous.keyword(")") || previous.keyword("<string>")
                || previous.value().matches("[0-9]+") || previous.keyword("END")) return true;
        // Two adjacent identifiers can be a column followed by its alias. For
        // longer expressions accept a qualified column or a clear terminator above.
        return (end - start == 2 || end - start == 4 && tokens.get(start + 1).keyword("."))
                && previous.name() && !ALIAS_PREFIXES.contains(key(previous));
    }

    static int closing(List<Token> tokens, int open, int end) {
        int depth = 1;
        for (int i = open + 1; i < end; i++) {
            if (tokens.get(i).keyword("(")) depth++;
            if (tokens.get(i).keyword(")") && --depth == 0) return i;
        }
        return end;
    }

    static boolean alias(Token token) {
        return token.name() && (token.identifier() || !CLAUSES.contains(key(token)));
    }

    private static String key(Token token) {
        return token.identifier() ? token.value() : token.value().toUpperCase(Locale.ROOT);
    }

    static boolean inOrderBy(List<Token> tokens, Block block, int caret) {
        if (caret < 0) return false;
        boolean ordering = false;
        for (int i = block.start(); i < block.end() && tokens.get(i).start() < caret; i++) {
            Token token = tokens.get(i);
            if (token.keyword("(")) {
                int close = closing(tokens, i, block.end());
                if (close == block.end() || tokens.get(close).start() >= caret) return false;
                i = close;
            } else if (token.keyword("ORDER") && i + 1 < block.end() && tokens.get(i + 1).keyword("BY")
                    && tokens.get(i + 1).end() <= caret) {
                ordering = true;
                i++;
            } else if (ordering && !token.identifier() && END_FROM.contains(key(token))) {
                ordering = false;
            }
        }
        return ordering;
    }

    static String outputName(Token token, DatabaseType type) {
        return type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE ? identifierKey(token, type) : token.value();
    }

    static boolean matches(Source source, List<Token> qualifier, DatabaseType type) {
        if (qualifier.size() == 1) return identifierKey(source.qualifier(), type).equals(identifierKey(qualifier.get(0), type));
        if (source.aliasToken() != null || qualifier.size() > source.parts().size()) return false;
        int offset = source.parts().size() - qualifier.size();
        for (int i = 0; i < qualifier.size(); i++) {
            if (!identifierKey(qualifier.get(i), type).equals(identifierKey(source.parts().get(i + offset), type))) return false;
        }
        return true;
    }

    static String identifierKey(Token token, DatabaseType type) {
        return switch (type) {
            case POSTGRESQL -> token.identifier() ? token.value() : token.value().toLowerCase(Locale.ROOT);
            case ORACLE -> token.identifier() ? token.value() : token.value().toUpperCase(Locale.ROOT);
            default -> token.value().toUpperCase(Locale.ROOT);
        };
    }
}
