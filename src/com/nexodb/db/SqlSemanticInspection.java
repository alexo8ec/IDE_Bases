package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** Offline name checks whose scope can be established without querying the database. */
public final class SqlSemanticInspection {
    public record Issue(int line, String kind, String identifier) {}
    private static final int MAX_STATEMENT_LENGTH = 128_000;
    private static final int MAX_BLOCKS = 256;

    private SqlSemanticInspection() {}

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine) throws IOException {
        return inspect(sql, type, firstLine, null, "");
    }

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine, JdbcSession session, String database) throws IOException {
        var catalog = session == null ? null : new SqlColumnCompletion(session);
        List<Issue> issues = new ArrayList<>();
        String contextDatabase = database;
        try (var reader = new SqlScriptReader(new StringReader(sql), type)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) {
                if (statement.sql().length() > MAX_STATEMENT_LENGTH) continue;
                if (JdbcDatabaseContext.supportsUse(type) && JdbcDatabaseContext.isUseStatement(statement.sql())) {
                    String selected = SqlScriptTools.databaseDirective(statement.sql());
                    if (selected != null) contextDatabase = selected;
                    continue;
                }
                var tokens = QueryEditSupport.tokenize(statement.sql());
                if (tokens.isEmpty() || !(tokens.get(0).keyword("WITH") || tokens.get(0).keyword("SELECT"))) continue;
                var found = new TreeMap<Integer, Issue>();
                List<Integer> newlineOffsets = new ArrayList<>();
                for (int i = 0; i < statement.sql().length(); i++) {
                    if (statement.sql().charAt(i) == '\n') newlineOffsets.add(i);
                }
                int baseLine = firstLine + statement.line() - 1;
                reportDuplicates(SqlCompletionScope.cteDeclarations(tokens), type, baseLine, newlineOffsets, "CTE", found);
                int blocks = 0;
                for (var token : tokens) {
                    if (!token.keyword("SELECT") || blocks++ >= MAX_BLOCKS) continue;
                    var aliases = SqlCompletionScope.sources(tokens, token.end()).stream()
                            .map(SqlCompletionScope.Source::aliasToken).filter(java.util.Objects::nonNull).toList();
                    reportDuplicates(aliases, type, baseLine, newlineOffsets, "ALIAS", found);
                }
                if (catalog != null) inspectCatalog(statement.sql(), tokens, type, contextDatabase, catalog, baseLine, newlineOffsets, found);
                issues.addAll(found.values());
            }
        }
        return List.copyOf(issues);
    }

    private static final Set<Integer> NUMERIC_TYPES = Set.of(Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
            Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE);
    private static final Set<String> COMPARISONS = Set.of("=", ">", "<", "!");

    private static void inspectCatalog(String sql, List<QueryEditSupport.Token> tokens, DatabaseType type, String database,
                                       SqlColumnCompletion catalog, int firstLine, List<Integer> newlines,
                                       TreeMap<Integer, Issue> found) {
        int inspected = 0;
        for (int i = 0; i + 2 < tokens.size() && inspected < MAX_BLOCKS; i++) {
            var qualifier = tokens.get(i);
            var name = tokens.get(i + 2);
            if (!qualifier.name() || !tokens.get(i + 1).keyword(".") || !name.name() || i > 0 && tokens.get(i - 1).keyword(".")) continue;
            if (i + 3 < tokens.size() && (tokens.get(i + 3).keyword(".") || tokens.get(i + 3).keyword("("))) continue;
            inspected++;
            var sources = SqlCompletionScope.sources(tokens, qualifier.start()).stream()
                    .filter(source -> source.aliasToken() != null
                            && folded(source.aliasToken(), type).equals(folded(qualifier, type))
                            && source.parts().stream().noneMatch(part -> part.start() == qualifier.start()))
                    .toList();
            if (sources.size() != 1 || sources.get(0).projected() != null) continue;
            List<SqlColumnCompletion.CatalogColumn> columns;
            try { columns = catalog.catalogColumns(sources.get(0), database); }
            catch (SQLException unavailable) { continue; }
            if (columns.isEmpty()) continue;
            var column = columns.stream().filter(value -> type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE
                            ? value.name().equals(folded(name, type)) : value.name().equalsIgnoreCase(name.value()))
                    .findFirst();
            String identifier = qualifier.value() + "." + name.value();
            if (column.isEmpty()) {
                recordIssue(name.start(), firstLine, newlines, "COLUMN", identifier, found);
                continue;
            }
            if ((type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER)
                    && NUMERIC_TYPES.contains(column.get().jdbcType()) && incompatibleLiteral(sql, tokens, i + 3)) {
                recordIssue(name.start(), firstLine, newlines, "TYPE", identifier, found);
            }
        }
    }

    private static boolean incompatibleLiteral(String sql, List<QueryEditSupport.Token> tokens, int cursor) {
        if (cursor >= tokens.size() || !COMPARISONS.contains(tokens.get(cursor).value())
                || tokens.get(cursor).identifier()) return false;
        if (++cursor < tokens.size() && (tokens.get(cursor).keyword("=") || tokens.get(cursor).keyword(">"))) cursor++;
        if (cursor >= tokens.size()) return false;
        var value = tokens.get(cursor);
        if (!value.keyword("<string>")) return false;
        if (cursor + 1 < tokens.size() && !Set.of("AND", "OR", ")", "ORDER", "GROUP", "LIMIT", "HAVING")
                .contains(tokens.get(cursor + 1).value().toUpperCase(Locale.ROOT))) return false;
        String raw = sql.substring(value.start() + 1, value.end() - 1).strip();
        // Restrict this warning to unequivocal text. Values accepted by implicit casts vary by type.
        return raw.matches("(?i)[a-záéíóúüñ][a-záéíóúüñ ]*")
                && !Set.of("nan", "inf", "infinity").contains(raw.toLowerCase(Locale.ROOT));
    }

    private static String folded(QueryEditSupport.Token token, DatabaseType type) {
        if (token.identifier()) return token.value();
        return switch (type) {
            case POSTGRESQL -> token.value().toLowerCase(Locale.ROOT);
            case ORACLE -> token.value().toUpperCase(Locale.ROOT);
            default -> token.value();
        };
    }

    private static void recordIssue(int offset, int firstLine, List<Integer> newlines, String kind, String identifier,
                                    TreeMap<Integer, Issue> issues) {
        int position = java.util.Collections.binarySearch(newlines, offset);
        int previousLines = position >= 0 ? position : -position - 1;
        issues.putIfAbsent(offset, new Issue(firstLine + previousLines, kind, identifier));
    }

    private static void reportDuplicates(List<QueryEditSupport.Token> names, DatabaseType type, int firstLine,
                                         List<Integer> newlineOffsets, String kind, TreeMap<Integer, Issue> issues) {
        Set<String> seen = new HashSet<>();
        for (var token : names) {
            if (seen.add(folded(token, type))) continue;
            recordIssue(token.start(), firstLine, newlineOffsets, kind, token.value(), issues);
        }
    }
}
