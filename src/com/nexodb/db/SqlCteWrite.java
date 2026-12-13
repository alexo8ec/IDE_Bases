package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlCompletionScope.Projection;
import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.db.SqlServerColumnCatalog.ColumnLookup;
import com.nexodb.db.SqlServerColumnCatalog.ColumnMatch;
import com.nexodb.model.DatabaseType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Traces SQL Server's writable CTE outputs to physical relation occurrences. */
record SqlCteWrite(SqlCteWrite.Origin wildcard, Map<String, SqlCteWrite.Column> columns) {
    private static final DatabaseType DIALECT = DatabaseType.SQLSERVER;
    private static final int MAX_DEPTH = 32;
    private static final Set<String> NON_WRITABLE = Set.of("INTO", "GROUP", "HAVING", "UNION", "INTERSECT",
            "EXCEPT", "FOR", "OFFSET", "PIVOT", "UNPIVOT");
    private static final Set<String> VALUE_TOKENS = Set.of("NULL", "DEFAULT", "CURRENT_TIMESTAMP", "CURRENT_USER",
            "SESSION_USER", "SYSTEM_USER", "USER");

    record Origin(Source table, List<Integer> references) {
        Origin through(int reference) {
            return through(List.of(reference));
        }

        Origin through(List<Integer> referencesInOuterScope) {
            if (referencesInOuterScope.isEmpty()) return this;
            var path = new ArrayList<>(references);
            path.addAll(referencesInOuterScope);
            return new Origin(table, List.copyOf(path));
        }
    }

    record Resolution(Column column, boolean ambiguous) {
        static final Resolution UNKNOWN = new Resolution(null, false);
        static final Resolution AMBIGUOUS = new Resolution(null, true);
    }

    private record Alternative(ColumnLookup lookup, Column column) {}

    record Column(Origin origin, String name, List<Alternative> alternatives, List<Integer> references) {
        Column(Origin origin, String name) { this(origin, name, List.of(), List.of()); }

        static Column deferred(String name, List<Alternative> alternatives) {
            return new Column(null, name, List.copyOf(alternatives), List.of());
        }

        Column through(int reference) {
            if (origin != null) return new Column(origin.through(reference), name);
            var path = new ArrayList<>(references);
            path.add(reference);
            return new Column(null, name, alternatives, List.copyOf(path));
        }

        Resolution resolve(Map<ColumnLookup, ColumnMatch> matches) {
            return resolve(matches, 0);
        }

        private Resolution resolve(Map<ColumnLookup, ColumnMatch> matches, int depth) {
            if (origin != null) return new Resolution(this, false);
            if (depth >= MAX_DEPTH) return Resolution.UNKNOWN;
            Alternative bound = null;
            ColumnMatch matched = null;
            boolean complete = true;
            for (var candidate : alternatives) {
                var match = candidate.lookup() == null ? null : matches.get(candidate.lookup());
                if (match == null) complete = false;
                else if (match.name() != null) {
                    if (bound != null) return Resolution.AMBIGUOUS;
                    bound = candidate;
                    matched = match;
                }
            }
            if (!complete || bound == null || bound.column() == null) return Resolution.UNKNOWN;
            if (bound.lookup().projectedName() == null) {
                return new Resolution(new Column(bound.column().origin().through(references), matched.name()), false);
            }
            var inherited = bound.column().resolve(matches, depth + 1);
            if (inherited.column() == null) return inherited;
            var column = inherited.column();
            return new Resolution(new Column(column.origin().through(references), column.name()), false);
        }
    }

    static SqlCteWrite resolve(List<Token> tokens, int start, int end, String name, Map<String, Source> earlier,
                               Projection projected, boolean renamed, int depth) {
        if (depth >= MAX_DEPTH || start + 1 >= end || !tokens.get(start).keyword("SELECT") || tokens.get(start + 1).keyword("DISTINCT")
                || SqlWriteScope.clauseStart(tokens, start + 1, end, NON_WRITABLE, DIALECT) < end) return null;
        int from = SqlWriteScope.clauseStart(tokens, start + 1, end, Set.of("FROM"), DIALECT);
        if (from >= end) return null;
        var sources = SqlCompletionScope.cteSources(tokens, from, end, earlier, name, depth);
        if (sources.isEmpty() || sources.stream().anyMatch(source -> source.parts().size() == 1
                && !source.parts().get(0).equals(source.aliasToken())
                && SqlCompletionScope.identifierKey(source.parts().get(0), DIALECT).equals(name))) return null;
        int first = SqlCompletionScope.selectListStart(tokens, start + 1, from, DIALECT);
        var expression = tokens.subList(first, from);
        if (!renamed && !expression.isEmpty() && expression.get(expression.size() - 1).keyword("*")) {
            Source selected = expression.size() == 1 && sources.size() == 1 ? sources.get(0)
                    : expression.size() == 3 && expression.get(1).keyword(".") ? input(sources, expression.subList(0, 1)) : null;
            if (selected != null) return relation(selected);
        }
        if (!projected.complete()) return null;
        var arguments = SqlRoutineSignatures.argumentGroups(tokens, first, from, false);
        if (!arguments.balanced() || arguments.arguments().size() != projected.positions().size()) return null;
        var bindings = new IdentityHashMap<Source, SqlCteWrite>();
        var outputs = new LinkedHashMap<String, Column>();
        var seen = new HashSet<String>();
        for (int i = 0; i < projected.positions().size(); i++) {
            Token output = projected.positions().get(i);
            if (!seen.add(SqlCompletionScope.identifierKey(output, DIALECT))) return null;
            var item = arguments.arguments().get(i);
            int limit = item.size();
            if (limit > 1 && item.get(limit - 2).keyword("AS")) limit -= 2;
            else if (SqlCompletionScope.implicitAlias(item, 0, limit)) limit--;
            var parts = SqlWriteScope.identifierParts(item.subList(0, limit));
            if (parts.isEmpty()) continue;
            Token columnName = parts.get(parts.size() - 1);
            if (parts.size() == 1 && !columnName.identifier()
                    && VALUE_TOKENS.contains(columnName.value().toUpperCase(Locale.ROOT))) continue;
            if (parts.size() == 1 && sources.size() > 1) {
                var choices = new ArrayList<Alternative>();
                for (var source : sources) addAlternatives(source, bindings.computeIfAbsent(source, SqlCteWrite::relation),
                        columnName.value(), choices);
                outputs.put(output.value(), Column.deferred(columnName.value(), choices));
                continue;
            }
            Source selected = input(sources, parts.subList(0, parts.size() - 1));
            if (selected == null) continue;
            var binding = bindings.computeIfAbsent(selected, SqlCteWrite::relation);
            var column = binding == null ? null : binding.column(columnName.value());
            if (column == null && binding != null && selected.projection() != null && selected.projection().complete()) {
                var choices = new ArrayList<Alternative>();
                addAlternatives(selected, binding, columnName.value(), choices);
                column = Column.deferred(columnName.value(), choices);
            }
            if (column != null) outputs.put(output.value(), column);
        }
        return outputs.isEmpty() ? null : new SqlCteWrite(null, Collections.unmodifiableMap(outputs));
    }

    private static void addAlternatives(Source source, SqlCteWrite binding, String name, List<Alternative> choices) {
        if (binding != null && binding.wildcard() != null) {
            choices.add(new Alternative(new ColumnLookup(binding.wildcard().table(), name), binding.column(name)));
            return;
        }
        var projection = source.projection();
        if (projection != null) {
            for (Token output : projection.names()) {
                var column = binding == null ? null : binding.column(output.value());
                choices.add(new Alternative(ColumnLookup.projected(name, output.value()), column));
            }
        }
        if (projection == null || !projection.complete()) {
            // An unexpanded source can still contain a name that would make the reference ambiguous.
            choices.add(new Alternative(null, null));
        }
    }

    private static Source input(List<Source> sources, List<Token> qualifier) {
        if (qualifier.isEmpty()) return sources.size() == 1 ? sources.get(0) : null;
        var matches = sources.stream().filter(source -> SqlCompletionScope.matches(source, qualifier, DIALECT)).toList();
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private static SqlCteWrite relation(Source source) {
        if (source.projection() == null) return new SqlCteWrite(new Origin(source, List.of()), Map.of());
        if (source.cteWrite() == null) return null;
        int reference = source.parts().get(0).start();
        var inherited = source.cteWrite();
        if (inherited.wildcard() != null) return new SqlCteWrite(inherited.wildcard().through(reference), Map.of());
        var outputs = new LinkedHashMap<String, Column>();
        inherited.columns().forEach((label, column) -> outputs.put(label, column.through(reference)));
        return new SqlCteWrite(null, Collections.unmodifiableMap(outputs));
    }

    Column column(String name) {
        return wildcard == null ? columns.get(name) : new Column(wildcard, name);
    }

    List<ColumnLookup> lookups() {
        var pending = new ArrayDeque<>(columns.values());
        var visited = Collections.newSetFromMap(new IdentityHashMap<Column, Boolean>());
        var lookups = new LinkedHashSet<ColumnLookup>();
        while (!pending.isEmpty()) {
            var column = pending.removeFirst();
            if (!visited.add(column)) continue;
            for (var candidate : column.alternatives()) {
                if (candidate.lookup() != null) lookups.add(candidate.lookup());
                if (lookups.size() > SqlServerColumnCatalog.MAX_COLUMN_LOOKUPS) return List.copyOf(lookups);
                if (candidate.column() != null && !candidate.column().alternatives().isEmpty()) pending.addLast(candidate.column());
            }
        }
        return List.copyOf(lookups);
    }

    Resolution resolve(String name, Map<ColumnLookup, ColumnMatch> matches) {
        var column = column(name);
        return column == null ? Resolution.UNKNOWN : column.resolve(matches);
    }

    List<Source> tables(Map<ColumnLookup, ColumnMatch> matches) {
        return wildcard != null ? List.of(wildcard.table())
                : columns.values().stream().map(column -> column.resolve(matches).column()).filter(java.util.Objects::nonNull)
                        .map(column -> column.origin().table()).distinct().toList();
    }

    List<String> writableNames(Map<Source, SqlColumnCatalog.Columns> catalog, List<String> assigned,
                               Map<ColumnLookup, ColumnMatch> matches) {
        var used = new HashSet<>(assigned);
        if (wildcard != null) return visible(catalog, wildcard.table()).stream()
                .map(SqlColumnCompletion.CatalogColumn::name).filter(name -> !used.contains(name)).toList();
        Origin chosen = null;
        for (String name : assigned) {
            var column = resolve(name, matches).column();
            if (column == null || chosen != null && !chosen.equals(column.origin())) return List.of();
            chosen = column.origin();
        }
        var permitted = new LinkedHashMap<Source, Set<String>>();
        var suggestions = new ArrayList<String>();
        for (var entry : columns.entrySet()) {
            var column = entry.getValue().resolve(matches).column();
            if (column == null || used.contains(entry.getKey()) || chosen != null && !chosen.equals(column.origin())) continue;
            var names = permitted.computeIfAbsent(column.origin().table(), source -> {
                var visible = new HashSet<String>();
                visible(catalog, source).forEach(item -> visible.add(item.name()));
                return visible;
            });
            if (names.contains(column.name())) suggestions.add(entry.getKey());
        }
        return List.copyOf(suggestions);
    }

    private static List<SqlColumnCompletion.CatalogColumn> visible(Map<Source, SqlColumnCatalog.Columns> catalog, Source table) {
        return catalog.getOrDefault(table, SqlColumnCatalog.Columns.UNKNOWN).visible();
    }
}
