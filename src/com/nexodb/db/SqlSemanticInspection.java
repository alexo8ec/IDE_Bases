package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/** Checks SQL names and proven column shapes without executing the inspected statements. */
public final class SqlSemanticInspection {
    public record Issue(int line, String kind, String identifier) {}
    /** Zero-based half-open range in the supplied script. */
    public record Finding(Issue issue, int start, int end) {}
    private static final int MAX_STATEMENT_LENGTH = 128_000;
    private static final int MAX_BLOCKS = 256;

    private SqlSemanticInspection() {}

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine) throws IOException {
        return inspect(sql, type, firstLine, null, "");
    }

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine, JdbcSession session, String database) throws IOException {
        return findings(sql, type, firstLine, session, database).stream().map(Finding::issue).toList();
    }

    public static List<Finding> findings(String sql, DatabaseType type, int firstLine, JdbcSession session,
                                         String database) throws IOException {
        var catalog = session == null ? null : new SqlColumnCompletion(session);
        List<Finding> issues = new ArrayList<>();
        String contextDatabase = database;
        int scannedUntil = 0;
        int statementLine = firstLine;
        try (var reader = new SqlScriptReader(new StringReader(sql), type)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                String text = statement.sql();
                if (text.length() > MAX_STATEMENT_LENGTH) continue;
                if (JdbcDatabaseContext.supportsUse(type) && JdbcDatabaseContext.isUseStatement(text)) {
                    String selected = SqlScriptTools.databaseDirective(text);
                    if (selected != null) contextDatabase = selected;
                    continue;
                }
                var tokens = QueryEditSupport.tokenize(text, type);
                if (tokens.isEmpty() || !(tokens.get(0).keyword("WITH") || tokens.get(0).keyword("SELECT"))) continue;
                int offset = Math.toIntExact(reader.statementOffset());
                for (; scannedUntil < offset; scannedUntil++) {
                    if (sql.charAt(scannedUntil) == '\n') statementLine++;
                }
                var results = new StatementFindings(offset, statementLine, text);
                reportDuplicates(SqlCompletionScope.cteDeclarations(tokens), type, "CTE", results);
                int blocks = 0;
                for (var token : tokens) {
                    if (!token.keyword("SELECT") || blocks++ >= MAX_BLOCKS) continue;
                    var aliases = SqlCompletionScope.sources(tokens, token.end(), type).stream()
                            .map(SqlCompletionScope.Source::aliasToken).filter(java.util.Objects::nonNull).toList();
                    reportDuplicates(aliases, type, "ALIAS", results);
                }
                inspectColumns(text, tokens, type, contextDatabase, catalog, results);
                issues.addAll(results.byOffset.values());
            }
        }
        return List.copyOf(issues);
    }

    private static final class StatementFindings {
        private final int offset, firstLine;
        private final List<Integer> lineStarts;
        private final TreeMap<Integer, Finding> byOffset = new TreeMap<>();

        StatementFindings(int offset, int firstLine, String statement) {
            this.offset = offset;
            this.firstLine = firstLine;
            lineStarts = new ArrayList<>();
            lineStarts.add(0);
            for (int i = 0; i < statement.length(); i++) {
                if (statement.charAt(i) == '\n') lineStarts.add(i + 1);
            }
        }

        void add(QueryEditSupport.Token token, String kind, String identifier) {
            int start = offset + token.start();
            int index = Collections.binarySearch(lineStarts, token.start());
            int line = firstLine + (index >= 0 ? index : -index - 2);
            byOffset.putIfAbsent(start, new Finding(new Issue(line, kind, identifier), start, offset + token.end()));
        }
    }

    private static final Set<Integer> NUMERIC_TYPES = Set.of(Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
            Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.FLOAT, Types.DOUBLE);
    private static final Set<String> COMPARISONS = Set.of("=", ">", "<", "!");

    private static void inspectColumns(String sql, List<QueryEditSupport.Token> tokens, DatabaseType type, String database,
                                       SqlColumnCompletion catalog, StatementFindings found) throws InterruptedIOException {
        int inspected = 0;
        for (int i = 0; i + 2 < tokens.size() && inspected < MAX_BLOCKS; i++) {
            var qualifier = tokens.get(i);
            var name = tokens.get(i + 2);
            if (!qualifier.name() || !tokens.get(i + 1).keyword(".") || !name.name() || i > 0 && tokens.get(i - 1).keyword(".")) continue;
            if (i + 3 < tokens.size() && (tokens.get(i + 3).keyword(".") || tokens.get(i + 3).keyword("("))) continue;
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            inspected++;
            var sources = SqlCompletionScope.sources(tokens, qualifier.start(), type).stream()
                    .filter(source -> folded(source.qualifier(), type).equals(folded(qualifier, type))
                            && source.parts().stream().noneMatch(part -> part.start() == qualifier.start()))
                    .toList();
            if (sources.size() != 1) continue;
            var source = sources.get(0);
            var projection = source.projection();
            String identifier = qualifier.value() + "." + name.value();
            if (projection != null) {
                if (projection.complete() && projection.names().stream().noneMatch(column -> folded(column, type).equals(folded(name, type)))) {
                    found.add(name, "PROJECTION", identifier);
                }
                continue;
            }
            if (catalog == null || implicitColumn(name, type)) continue;
            List<SqlColumnCompletion.CatalogColumn> columns;
            try { columns = catalog.catalogColumns(source, database); }
            catch (SQLException unavailable) { continue; }
            if (columns.isEmpty()) continue;
            var column = columns.stream().filter(value -> type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE
                            ? value.name().equals(folded(name, type)) : value.name().equalsIgnoreCase(name.value()))
                    .findFirst();
            if (column.isEmpty()) {
                found.add(name, "COLUMN", identifier);
                continue;
            }
            if ((type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER)
                    && NUMERIC_TYPES.contains(column.get().jdbcType()) && incompatibleLiteral(sql, tokens, i + 3)) {
                found.add(name, "TYPE", identifier);
            }
        }
    }

    private static boolean implicitColumn(QueryEditSupport.Token name, DatabaseType type) {
        String value = folded(name, type);
        return switch (type) {
            case POSTGRESQL -> Set.of("ctid", "tableoid", "xmin", "xmax", "cmin", "cmax").contains(value);
            case ORACLE -> Set.of("ROWNUM", "ROWID").contains(value);
            case SQLITE -> Set.of("ROWID", "_ROWID_", "OID").contains(value.toUpperCase(Locale.ROOT));
            default -> false;
        };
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

    private static void reportDuplicates(List<QueryEditSupport.Token> names, DatabaseType type, String kind,
                                         StatementFindings issues) {
        Set<String> seen = new HashSet<>();
        for (var token : names) {
            if (!seen.add(folded(token, type))) issues.add(token, kind, token.value());
        }
    }
}
