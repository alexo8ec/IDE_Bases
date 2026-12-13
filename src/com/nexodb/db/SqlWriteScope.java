package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlColumnCatalog.Access;
import com.nexodb.db.SqlCompletionScope.Block;
import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.model.DatabaseType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Identifies assignment destinations separately from the readable sources of a write. */
final class SqlWriteScope {
    private static final Set<String> UPDATE_END = Set.of("FROM", "WHERE", "RETURNING", "OUTPUT", "ORDER", "LIMIT", "OPTION");
    private static final Set<String> MYSQL_MODIFIERS = Set.of("LOW_PRIORITY", "HIGH_PRIORITY", "DELAYED", "IGNORE");
    private static final Set<String> COMPOUND_ASSIGNMENT = Set.of("+", "-", "*", "/", "%", "&", "^", "|");
    private SqlWriteScope() {}

    private record Name(Source source, int end) {}
    record Insert(Source source, int opening) {}
    record Update(List<Source> targets, Source aliasPlaceholder, int start, int end) {}
    record Completion(List<Source> targets, Access access, boolean qualify, List<String> assigned) {
        Completion(List<Source> targets, Access access, boolean qualify) {
            this(targets, access, qualify, List.of());
        }
    }

    static Insert insert(List<Token> tokens, Block block, DatabaseType type) {
        int start = block.start();
        if (!at(tokens, start, "INSERT")) return null;
        int name = afterModifiers(tokens, start + 1, block.end(), type);
        if (at(tokens, name, "INTO")) name++;
        else if (type != DatabaseType.SQLSERVER && !MysqlColumnCatalog.supports(type)) return null;
        var target = readName(tokens, name, block.end());
        if (target == null) return null;
        int opening = target.end();
        if (at(tokens, opening, "AS") && opening + 1 < block.end() && tokens.get(opening + 1).name()) opening += 2;
        if (opening >= block.end() || !at(tokens, opening, "(")) return null;
        Source source = type == DatabaseType.SQLSERVER ? sourceAt(block, target.source()) : target.source();
        return new Insert(source, opening);
    }

    static Update update(List<Token> tokens, Block block, DatabaseType type) {
        int start = block.start();
        if (!at(tokens, start, "UPDATE")) return null;
        int name = afterModifiers(tokens, start + 1, block.end(), type);
        if (type == DatabaseType.POSTGRESQL && at(tokens, name, "ONLY")) name++;
        var target = readName(tokens, name, block.end());
        if (target == null) return null;
        int set = clauseStart(tokens, target.end(), block.end(), Set.of("SET"), type);
        if (set >= block.end()) return null;
        int end = clauseStart(tokens, set + 1, block.end(), UPDATE_END, type);
        var direct = sourceAt(block, target.source());

        if (MysqlColumnCatalog.supports(type)) {
            if (set == target.end() || set == target.end() + 1 && direct.aliasToken() != null
                    || set == target.end() + 2 && at(tokens, target.end(), "AS") && direct.aliasToken() != null) {
                return new Update(physical(List.of(direct)), null, set + 1, end);
            }
            // A joined update may write to each physical source in its table list.
            var candidates = block.sources().stream().filter(source -> source.parts().get(0).start() < tokens.get(set).start()).toList();
            return new Update(physical(candidates), null, set + 1, end);
        }

        if (type == DatabaseType.SQLSERVER) {
            int from = clauseStart(tokens, end, block.end(), Set.of("FROM", "WHERE", "OPTION"), type);
            if (direct.parts().size() == 1 && direct.aliasToken() == null && at(tokens, from, "FROM")) {
                String nameKey = SqlCompletionScope.identifierKey(direct.qualifier(), type);
                var matches = block.sources().stream().filter(source -> source.aliasToken() != null
                        && source.parts().get(0).start() > tokens.get(from).start()
                        && nameKey.equals(SqlCompletionScope.identifierKey(source.qualifier(), type))).toList();
                if (!matches.isEmpty()) {
                    return new Update(matches.size() == 1 ? writable(matches) : List.of(), direct, set + 1, end);
                }
            }
            return new Update(writable(List.of(direct)), null, set + 1, end);
        }

        // PostgreSQL resolves the physical target even if a CTE in the statement has the same name.
        Source source = type == DatabaseType.POSTGRESQL ? target.source() : direct;
        return new Update(physical(List.of(source)), null, set + 1, end);
    }

    static Completion completion(List<Token> tokens, Block block, Update update, int caret, String qualifier, DatabaseType type) {
        if (caret < 0) return null;
        var insert = insert(tokens, block, type);
        if (insert != null && tokens.get(insert.opening()).end() <= caret) {
            int close = SqlCompletionScope.closing(tokens, insert.opening(), block.end());
            if (close == block.end() || tokens.get(close).start() >= caret) {
                var assigned = insert.source().cteWrite() == null ? List.<String>of()
                        : assignedColumns(tokens, insert.opening() + 1, close, caret, true);
                return new Completion(qualifier.isBlank() ? writable(List.of(insert.source())) : List.of(), Access.INSERT, false, assigned);
            }
        }
        if (update == null || !assignmentAt(tokens, update, caret)) return null;
        if (qualifier.isBlank()) {
            var access = update.targets().stream().anyMatch(source -> source.cteWrite() != null) ? Access.CTE_UPDATE : Access.UPDATE;
            var assigned = access == Access.CTE_UPDATE ? assignedColumns(tokens, update.start(), update.end(), caret, false)
                    : List.<String>of();
            return new Completion(update.targets(), access, update.targets().size() > 1, assigned);
        }
        if (!MysqlColumnCatalog.supports(type)) return new Completion(List.of(), Access.UPDATE, false);
        var names = QueryEditSupport.tokenize(qualifier, type);
        var parts = identifierParts(names);
        var matching = parts.isEmpty() ? List.<Source>of() : update.targets().stream()
                .filter(source -> SqlCompletionScope.matches(source, parts, type)).toList();
        return new Completion(matching.size() == 1 ? matching : List.of(), Access.UPDATE, false);
    }

    private static List<String> assignedColumns(List<Token> tokens, int start, int end, int caret, boolean insert) {
        var groups = SqlRoutineSignatures.argumentGroups(tokens, start, end, false);
        var assigned = new ArrayList<String>();
        int lower = tokens.get(start - 1).end();
        int next = start;
        for (var group : groups.arguments()) {
            next += group.size();
            int upper = next == tokens.size() ? Integer.MAX_VALUE : tokens.get(next).start();
            if (caret < lower || caret > upper) {
                var name = insert ? singleName(group) : sqlServerAssignment(group);
                if (name != null) assigned.add(name.value());
            }
            lower = next < tokens.size() ? tokens.get(next).end() : upper;
            next++;
        }
        return List.copyOf(assigned);
    }

    static Token sqlServerAssignment(List<Token> group) {
        int equals = clauseStart(group, 0, group.size(), Set.of("="), DatabaseType.SQLSERVER);
        if (equals == 0 || equals >= group.size() - 1) return null;
        int end = equals;
        Token prior = group.get(end - 1);
        if (!prior.identifier() && COMPOUND_ASSIGNMENT.contains(prior.value())) end--;
        return singleName(group.subList(0, end));
    }

    private static Token singleName(List<Token> group) {
        return group.size() == 1 && group.get(0).name() ? group.get(0) : null;
    }

    private static boolean assignmentAt(List<Token> tokens, Update update, int caret) {
        if (tokens.get(update.start() - 1).end() > caret) return false;
        if (update.end() < tokens.size() && tokens.get(update.end()).start() < caret) return false;
        boolean assigning = true;
        int brackets = 0;
        for (int i = update.start(); i < update.end() && tokens.get(i).start() < caret; i++) {
            if (at(tokens, i, "(")) {
                int close = SqlCompletionScope.closing(tokens, i, update.end());
                if (close == update.end() || tokens.get(close).start() >= caret) return assigning && brackets == 0;
                i = close;
            } else if (at(tokens, i, "[")) brackets++;
            else if (at(tokens, i, "]")) brackets--;
            else if (brackets == 0 && at(tokens, i, "=")) assigning = false;
            else if (brackets == 0 && at(tokens, i, ",")) assigning = true;
        }
        return assigning && brackets == 0;
    }

    static int afterModifiers(List<Token> tokens, int start, int end, DatabaseType type) {
        if (type == DatabaseType.SQLSERVER && at(tokens, start, "TOP") && at(tokens, start + 1, "(")) {
            int close = SqlCompletionScope.closing(tokens, start + 1, end);
            int next = Math.min(close + 1, end);
            return next < end && at(tokens, next, "PERCENT") ? next + 1 : next;
        }
        while (MysqlColumnCatalog.supports(type) && start < end && !tokens.get(start).identifier()
                && MYSQL_MODIFIERS.contains(tokens.get(start).value().toUpperCase(Locale.ROOT))) start++;
        return start;
    }

    static List<Token> identifierParts(List<Token> tokens) {
        if (tokens.isEmpty() || tokens.size() % 2 == 0 || tokens.size() > 5) return List.of();
        var parts = new ArrayList<Token>();
        for (int i = 0; i < tokens.size(); i += 2) {
            if (!tokens.get(i).name() || i > 0 && !at(tokens, i - 1, ".")) return List.of();
            parts.add(tokens.get(i));
        }
        return List.copyOf(parts);
    }

    static int clauseStart(List<Token> tokens, int start, int end, Set<String> terms, DatabaseType type) {
        int brackets = 0;
        for (int i = start; i < end; i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) i = SqlCompletionScope.closing(tokens, i, end);
            else if (type == DatabaseType.POSTGRESQL && token.keyword("[")) brackets++;
            else if (type == DatabaseType.POSTGRESQL && token.keyword("]")) brackets--;
            else if (brackets == 0 && !token.identifier() && terms.contains(token.value().toUpperCase(Locale.ROOT))) {
                if (token.keyword("FROM") && i > start && at(tokens, i - 1, "DISTINCT")) continue;
                return i;
            }
        }
        return end;
    }

    private static Name readName(List<Token> tokens, int start, int end) {
        var parts = new ArrayList<Token>();
        while (start < end && tokens.get(start).name()) {
            parts.add(tokens.get(start++));
            if (start == end || !at(tokens, start, ".")) return new Name(new Source(List.copyOf(parts), null, null), start);
            if (parts.size() >= 3) return null;
            start++;
        }
        return null;
    }

    private static Source sourceAt(Block block, Source parsed) {
        return block.sources().stream().filter(source -> source.parts().equals(parsed.parts())).findFirst().orElse(parsed);
    }

    private static List<Source> physical(List<Source> sources) {
        return sources.stream().filter(source -> source.projection() == null).toList();
    }

    private static List<Source> writable(List<Source> sources) {
        return sources.stream().filter(source -> source.projection() == null || source.cteWrite() != null).toList();
    }

    private static boolean at(List<Token> tokens, int index, String keyword) {
        return index < tokens.size() && tokens.get(index).keyword(keyword);
    }
}
