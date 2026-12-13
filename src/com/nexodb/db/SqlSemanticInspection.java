package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlCompletionScope.Block;
import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Checks SQL names and proven column shapes without executing the inspected statements. */
public final class SqlSemanticInspection {
    public record Issue(int line, String kind, String identifier) {}
    /** Zero-based half-open range in the supplied script. */
    public record Finding(Issue issue, int start, int end) {}
    public enum CoverageGap {
        CATALOG("Catálogo sin verificar"),
        LIMIT("Límite de análisis alcanzado"),
        STATEMENT("Sentencias fuera de alcance");

        private final String label;
        CoverageGap(String label) { this.label = label; }
        public String label() { return label; }
    }
    public record Report(List<Finding> findings, List<CoverageGap> gaps) {
        public Report {
            findings = List.copyOf(findings);
            gaps = List.copyOf(gaps);
        }
    }
    private static final int MAX_STATEMENT_LENGTH = 128_000;
    private static final int MAX_BLOCKS = 256;
    private static final Set<String> POSTGRES_CONTEXT_STATEMENTS = Set.of(
            "SET", "RESET", "DISCARD", "CREATE", "ALTER", "DROP", "DO", "CALL", "EXECUTE",
            "BEGIN", "START", "END", "ABORT", "COMMIT", "ROLLBACK");
    private static final Set<String> SQLSERVER_CONTEXT_STATEMENTS = Set.of(
            "SET", "EXEC", "EXECUTE", "REVERT", "CREATE", "ALTER", "DROP", "GRANT", "REVOKE", "DENY");
    private static final Set<String> MYSQL_CONTEXT_STATEMENTS = Set.of(
            "SET", "CALL", "EXECUTE", "CREATE", "ALTER", "DROP", "GRANT", "REVOKE", "RENAME");

    private SqlSemanticInspection() {}

    public static String label(Issue issue) {
        return switch (issue.kind()) {
            case "CTE" -> "CTE duplicada";
            case "COLUMN" -> "Columna ausente en el catálogo";
            case "PROJECTION" -> "Columna ausente en la proyección";
            case "TYPE" -> "Tipos incompatibles en la comparación";
            case "AMBIGUOUS" -> "Columna ambigua. Indica la tabla o el alias";
            case "UNRESOLVED" -> "Columna ausente en el ámbito visible";
            case "SET_WIDTH" -> "Cantidad de columnas distinta entre consultas";
            case "WRITE_WIDTH" -> "Cantidad de valores distinta de las columnas de destino";
            case "WRITE_DUPLICATE" -> "Columna de destino repetida";
            case "WRITE_AMBIGUOUS" -> "Columna proyectada ambigua. Indica el alias en la CTE";
            case "WRITE_RELATION" -> "La escritura en una CTE debe apuntar a una sola tabla de origen";
            case "WRITE_COLUMN" -> "Columna de destino ausente en el catálogo";
            default -> "Alias duplicado";
        };
    }

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine) throws IOException {
        return inspect(sql, type, firstLine, null, "");
    }

    public static List<Issue> inspect(String sql, DatabaseType type, int firstLine, JdbcSession session, String database) throws IOException {
        return findings(sql, type, firstLine, session, database).stream().map(Finding::issue).toList();
    }

    public static List<Finding> findings(String sql, DatabaseType type, int firstLine, JdbcSession session,
                                         String database) throws IOException {
        return report(sql, type, firstLine, session, database).findings();
    }

    public static Report report(String sql, DatabaseType type, int firstLine, JdbcSession session,
                                String database) throws IOException {
        return reportInEditorContext(sql, type, firstLine, session, session, database);
    }

    public static Report reportInEditorContext(String sql, DatabaseType type, int firstLine, JdbcSession origin,
                                               JdbcSession reader, String database) throws IOException {
        if (MysqlColumnCatalog.supports(type) && origin != null && origin.profile().type() == type
                && origin.supportsReadOnlySibling()) {
            // Another session cannot resolve a temporary table or inherit SET ROLE from the query tab.
            if (!origin.queryInProgress()) {
                try {
                    if (origin.getAutoCommit()) {
                        var context = MysqlColumnCatalog.context(origin);
                        var result = inspectScript(sql, type, firstLine, null, new MysqlColumnCatalog(origin, context), context.database());
                        if (!origin.queryInProgress() && origin.getAutoCommit()
                                && context.equals(MysqlColumnCatalog.context(origin))) return result;
                    }
                } catch (SQLException unavailable) {
                    // Retain local checks when the live context cannot be verified.
                }
            }
            return inspectScript(sql, type, firstLine, null, null, database);
        }
        if (type != DatabaseType.POSTGRESQL && type != DatabaseType.SQLSERVER) {
            return inspectScript(sql, type, firstLine, reader == null ? null : new SqlColumnCompletion(reader), null, database);
        }
        if (origin != null && reader != null && !origin.queryInProgress()
                && origin.profile().type() == type && reader.profile().type() == type) {
            try {
                if (origin.getAutoCommit()) {
                    if (type == DatabaseType.POSTGRESQL) {
                        var context = PostgresRoutineSignatures.readContext(origin);
                        var auxiliary = origin == reader ? context : PostgresRoutineSignatures.readContext(reader);
                        if (context.role().equals(auxiliary.role()) && context.database().equals(auxiliary.database())) {
                            var result = inspectScript(sql, type, firstLine, null, new PostgresColumnCatalog(reader, context), database);
                            if (!origin.queryInProgress() && origin.getAutoCommit()
                                    && context.equals(PostgresRoutineSignatures.readContext(origin))) return result;
                        }
                    } else {
                        var context = SqlServerRoutineSignatures.context(origin);
                        if (origin == reader || context.equals(SqlServerRoutineSignatures.context(reader))) {
                            var result = inspectScript(sql, type, firstLine, null,
                                    new SqlServerColumnCatalog(reader, origin == reader), context.catalog());
                            if (!origin.queryInProgress() && origin.getAutoCommit()
                                    && context.equals(SqlServerRoutineSignatures.context(origin))) return result;
                        }
                    }
                }
            } catch (SQLException unavailable) {
                // Unverified context leaves the local syntax and projection checks available.
            }
        }
        return inspectScript(sql, type, firstLine, null, null, database);
    }

    private static Report inspectScript(String sql, DatabaseType type, int firstLine, SqlColumnCompletion catalog,
                                        SqlColumnCatalog nativeCatalog, String database) throws IOException {
        List<Finding> issues = new ArrayList<>();
        var gaps = EnumSet.noneOf(CoverageGap.class);
        String contextDatabase = database;
        int scannedUntil = 0;
        int statementLine = firstLine;
        try (var reader = new SqlScriptReader(new StringReader(sql), type)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                String text = statement.sql();
                if (text.length() > MAX_STATEMENT_LENGTH) {
                    gaps.add(CoverageGap.LIMIT);
                    continue;
                }
                if (JdbcDatabaseContext.supportsUse(type) && JdbcDatabaseContext.isUseStatement(text)) {
                    String selected = SqlScriptTools.databaseDirective(text);
                    if (selected != null) contextDatabase = selected;
                    continue;
                }
                var tokens = QueryEditSupport.tokenize(text, type);
                if (tokens.isEmpty()) continue;
                if (nativeCatalog != null && changesCatalogContext(tokens, type)) nativeCatalog = null;
                int main = SqlCompletionScope.mainStatementStart(tokens, type);
                boolean writes = main < tokens.size() && (tokens.get(main).keyword("INSERT") || tokens.get(main).keyword("UPDATE"));
                if (!(writes || tokens.get(0).keyword("WITH") || tokens.get(0).keyword("SELECT"))) {
                    gaps.add(CoverageGap.STATEMENT);
                    continue;
                }
                if (writes || tokens.get(0).keyword("WITH") && !SqlCompletionScope.hasMainSelect(tokens, type)) {
                    gaps.add(CoverageGap.STATEMENT);
                }
                int offset = Math.toIntExact(reader.statementOffset());
                for (; scannedUntil < offset; scannedUntil++) {
                    if (sql.charAt(scannedUntil) == '\n') statementLine++;
                }
                var results = new StatementFindings(offset, statementLine, text);
                reportDuplicates(SqlCompletionScope.cteDeclarations(tokens), type, "CTE", results);
                if (writes) {
                    SqlWriteInspection.inspect(tokens, type, nativeCatalog, contextDatabase, results, gaps);
                } else {
                    new ColumnInspection(text, tokens, type, contextDatabase, catalog, nativeCatalog, results, gaps).inspect();
                }
                issues.addAll(results.byOffset.values());
            }
        }
        return new Report(issues, List.copyOf(gaps));
    }

    private static boolean changesCatalogContext(List<Token> tokens, DatabaseType type) {
        var first = tokens.get(0);
        if (MysqlColumnCatalog.supports(type)) return !first.identifier() && MYSQL_CONTEXT_STATEMENTS.contains(keyword(first));
        if (type == DatabaseType.SQLSERVER) return !first.identifier() && SQLSERVER_CONTEXT_STATEMENTS.contains(keyword(first));
        if (!first.identifier() && POSTGRES_CONTEXT_STATEMENTS.contains(keyword(first))) return true;
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (tokens.get(i).value().equalsIgnoreCase("set_config") && tokens.get(i + 1).keyword("(")) return true;
        }
        return false;
    }

    static final class StatementFindings {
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
    private static final Set<String> PREDICATES = Set.of("IS", "IN", "LIKE", "ILIKE", "BETWEEN", "REGEXP", "RLIKE");
    private static final Set<String> CONSTANTS = Set.of("NULL", "TRUE", "FALSE", "UNKNOWN", "DEFAULT", "CURRENT_DATE",
            "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "SESSION_USER", "SYSTEM_USER", "LOCALTIME",
            "LOCALTIMESTAMP", "SYSDATE", "SYSTIMESTAMP", "USER");
    private static final Set<String> PROJECTION_END = Set.of("FROM", "WHERE", "GROUP", "HAVING", "ORDER",
            "LIMIT", "OFFSET", "FETCH", "FOR", "INTO", "WINDOW", "QUALIFY");
    private static final Set<String> PREDICATE_START = Set.of("WHERE", "ON", "HAVING", "QUALIFY", "AND", "OR", "NOT", "WHEN", "(");
    private static final Set<String> EXPRESSION_END = Set.of("AND", "OR", ")", "JOIN", "LEFT", "RIGHT",
            "INNER", "OUTER", "CROSS", "FULL", "THEN");
    private static final Set<String> VALUE_FUNCTIONS = Set.of("ABS", "AVG", "CEIL", "COALESCE", "COUNT", "FLOOR",
            "LOWER", "MAX", "MIN", "NULLIF", "ROUND", "SUM", "UPPER");
    private static final int MAX_COLUMN_REFERENCES = 2_048;

    private enum Clause { SELECT, FILTER, GROUP, HAVING, ORDER, OTHER }

    private record Shape(Map<String, List<Integer>> columns, boolean complete) {
        private static final Shape UNKNOWN = new Shape(Map.of(), false);
    }

    private static final class ColumnInspection {
        private final String sql;
        private final List<Token> tokens;
        private final DatabaseType type;
        private final String database;
        private final SqlColumnCompletion catalog;
        private final SqlColumnCatalog nativeCatalog;
        private final StatementFindings found;
        private final EnumSet<CoverageGap> gaps;
        private final Map<Source, Shape> shapes = new HashMap<>();
        private int references;

        ColumnInspection(String sql, List<Token> tokens, DatabaseType type, String database,
                         SqlColumnCompletion catalog, SqlColumnCatalog nativeCatalog,
                         StatementFindings found, EnumSet<CoverageGap> gaps) {
            this.sql = sql;
            this.tokens = tokens;
            this.type = type;
            this.database = database;
            this.catalog = catalog;
            this.nativeCatalog = nativeCatalog;
            this.found = found;
            this.gaps = gaps;
        }

        void inspect() throws InterruptedIOException {
            Set<Integer> blocks = new HashSet<>();
            int attempts = 0;
            for (Token token : tokens) {
                if (!token.keyword("SELECT")) continue;
                if (attempts++ >= MAX_BLOCKS || references >= MAX_COLUMN_REFERENCES) {
                    gaps.add(CoverageGap.LIMIT);
                    break;
                }
                checkInterrupted();
                List<Block> visible = SqlCompletionScope.visibleBlocks(tokens, token.end(), type);
                Block block = visible.get(0);
                if (block.start() >= block.end() || tokens.get(block.start()) != token || !blocks.add(block.start())) continue;
                var aliases = block.sources().stream().map(Source::aliasToken).filter(java.util.Objects::nonNull).toList();
                reportDuplicates(aliases, type, "ALIAS", found);
                inspectBlock(block, visible);
            }
        }

        private void inspectBlock(Block block, List<Block> visible) throws InterruptedIOException {
            var projection = SqlCompletionScope.projection(tokens, block.start(), block.end(), type);
            if (block.setOperator() >= 0 && projection.fixedWidth()) {
                var previous = SqlCompletionScope.projection(tokens, block.previousStart(), block.setOperator(), type);
                if (previous.fixedWidth() && previous.positions().size() != projection.positions().size()) {
                    Token operator = tokens.get(block.setOperator());
                    found.add(operator, "SET_WIDTH", keyword(operator) + " · " + previous.positions().size()
                            + " / " + projection.positions().size());
                }
            }
            Set<String> outputNames = new HashSet<>();
            for (Token name : projection.names())
                outputNames.add(folded(name, type));
            var setOutput = block.setOutput();
            Map<String, Integer> setAliases = new HashMap<>();
            if (setOutput != null) {
                for (Token name : setOutput.names()) setAliases.merge(folded(name, type), 1, Integer::sum);
            }

            Clause clause = Clause.SELECT;
            var parentheses = new ArrayDeque<Boolean>();
            int start = SqlCompletionScope.selectListStart(tokens, block.start() + 1, block.end(), type);
            for (int i = start; i < block.end(); i++) {
                if (references >= MAX_COLUMN_REFERENCES) {
                    gaps.add(CoverageGap.LIMIT);
                    break;
                }
                Token token = tokens.get(i);
                if (token.keyword("(")) {
                    if (i + 1 < block.end() && SqlCompletionScope.startsQuery(tokens.get(i + 1))) {
                        i = SqlCompletionScope.closing(tokens, i, block.end());
                    } else {
                        parentheses.push(i > start && valueFunction(tokens.get(i - 1), type));
                    }
                    continue;
                }
                if (token.keyword(")")) {
                    if (!parentheses.isEmpty()) parentheses.pop();
                    continue;
                }
                if (parentheses.isEmpty() && !token.identifier()) clause = clauseAt(clause, token);
                if (clause == Clause.OTHER || !token.name() || constant(token)) continue;
                Token previous = i > start ? tokens.get(i - 1) : null;
                if (previous != null && (previous.keyword(".") || previous.keyword(":") || previous.keyword("@")
                        || previous.keyword("AS") || previous.keyword("COLLATE"))) continue;
                if (clause == Clause.ORDER && setOutput != null) {
                    if (bareCandidate(i, start, block.end(), clause, parentheses.size())) {
                        int occurrences = setAliases.getOrDefault(folded(token, type), 0);
                        if (occurrences > 1) found.add(token, "AMBIGUOUS", token.value());
                        if (occurrences == 0 && setOutput.complete()) found.add(token, "PROJECTION", token.value());
                    }
                    continue;
                }
                int last = i;
                while (last + 2 < block.end() && tokens.get(last + 1).keyword(".") && tokens.get(last + 2).name()) last += 2;
                if (last > i) {
                    if (!at(last + 1, block.end(), "(") && !at(last + 1, block.end(), ".")) {
                        checkInterrupted();
                        references++;
                        qualified(tokens.subList(i, last + 1), visible, i, last, block.end());
                    }
                    i = last;
                    continue;
                }
                if (at(i + 1, block.end(), "(") || at(i + 1, block.end(), ".")) continue;
                boolean argument = Boolean.TRUE.equals(parentheses.peek()) && standaloneArgument(i, start, block.end());
                if (!argument && !bareCandidate(i, start, block.end(), clause, parentheses.size())) continue;
                String name = folded(token, type);
                boolean outputAlias = outputNames.contains(name);
                if (clause == Clause.ORDER && (outputAlias || block.setOperation())) continue;
                boolean aliasFallback = outputAlias && (clause == Clause.GROUP && type != DatabaseType.SQLSERVER
                        || clause == Clause.HAVING && type != DatabaseType.POSTGRESQL && type != DatabaseType.SQLSERVER);
                checkInterrupted();
                references++;
                unqualified(token, visible, i, block.end(), aliasFallback);
            }
        }

        private boolean standaloneArgument(int index, int start, int end) {
            if (index <= start || !(at(index + 1, end, ",") || at(index + 1, end, ")"))) return false;
            Token before = tokens.get(index - 1);
            if ((before.keyword("DISTINCT") || before.keyword("ALL") || (type == DatabaseType.ORACLE && before.keyword("UNIQUE")))
                    && index - 2 >= start && tokens.get(index - 2).keyword("(")) return true;
            return before.keyword("(") || before.keyword(",");
        }

        private boolean bareCandidate(int index, int start, int end, Clause clause, int depth) {
            Token before = index > start ? tokens.get(index - 1) : null;
            Token after = index + 1 < end ? tokens.get(index + 1) : null;
            return switch (clause) {
                case SELECT -> depth == 0 && (before == null || before.keyword(","))
                        && (projectionBoundary(after) || after.keyword("AS")
                        || index + 1 < end && SqlCompletionScope.implicitAlias(tokens, index, index + 2)
                        && projectionBoundary(index + 2 < end ? tokens.get(index + 2) : null));
                case GROUP, ORDER -> depth == 0 && before != null && (before.keyword("BY") || before.keyword(","))
                        && (projectionBoundary(after) || after.keyword("ASC") || after.keyword("DESC")
                        || after.keyword("NULLS"));
                case FILTER, HAVING -> before != null && (
                        predicateStart(before) && (expressionEnd(after) || comparison(after)
                        || !after.identifier() && PREDICATES.contains(keyword(after))
                        || after.keyword("NOT") && index + 2 < end && PREDICATES.contains(keyword(tokens.get(index + 2))))
                        || comparison(before) && expressionEnd(after));
                default -> false;
            };
        }

        private void qualified(List<Token> parts, List<Block> visible, int start, int last, int end) {
            Token name = parts.get(parts.size() - 1);
            List<Token> qualifier = new ArrayList<>();
            for (int i = 0; i + 1 < parts.size(); i += 2) qualifier.add(parts.get(i));
            String identifier = parts.stream().map(Token::value).collect(java.util.stream.Collectors.joining());
            for (Block block : visible) {
                List<Source> matching = block.sources().stream().filter(source -> SqlCompletionScope.matches(source, qualifier, type)).toList();
                if (matching.isEmpty()) continue;
                if (matching.size() != 1) return;
                Source source = matching.get(0);
                if (source.projection() == null && implicitColumn(name, type)) return;
                Shape shape = shape(source);
                List<Integer> matches = shape.columns().getOrDefault(folded(name, type), List.of());
                if (matches.size() > 1) found.add(name, "AMBIGUOUS", identifier);
                else if (matches.isEmpty() && shape.complete()) {
                    found.add(name, source.projection() == null ? "COLUMN" : "PROJECTION", identifier);
                } else if (matches.size() == 1) checkType(name, identifier, matches.get(0), start, last, end);
                return;
            }
        }

        private void unqualified(Token name, List<Block> visible, int index, int end, boolean aliasFallback) {
            if (implicitColumn(name, type)) return;
            String key = folded(name, type);
            boolean sourcesFound = false;
            for (Block block : visible) {
                boolean complete = block.complete();
                int matches = 0;
                int jdbcType = Types.OTHER;
                boolean rowReference = false;
                for (int i = 0; i < block.sources().size(); i++) {
                    Source source = block.sources().get(i);
                    sourcesFound = true;
                    rowReference |= type == DatabaseType.POSTGRESQL && key.equals(folded(source.qualifier(), type));
                    Shape shape = shape(source);
                    complete &= shape.complete();
                    List<Integer> columns = shape.columns().getOrDefault(key, List.of());
                    var merge = block.merges().get(i);
                    if (merge == null || !merge.includes(key) || matches != 1 || columns.size() != 1)
                        matches += columns.size();
                    if (columns.size() == 1) jdbcType = columns.get(0);
                }
                if (matches > 1)
                    found.add(name, "AMBIGUOUS", name.value());
                if (matches == 1 && complete) checkType(name, name.value(), jdbcType, index, index, end);
                if (matches > 0 || !complete || rowReference) return;
            }
            if (sourcesFound && !aliasFallback) found.add(name, "UNRESOLVED", name.value());
        }

        private Shape shape(Source source) {
            return shapes.computeIfAbsent(source, row -> {
                var columns = new HashMap<String, List<Integer>>();
                if (row.projection() != null) {
                    for (Token column : row.projection().names())
                        columns.computeIfAbsent(folded(column, type), name -> new ArrayList<>()).add(Types.OTHER);
                    return new Shape(columns, row.projection().complete());
                }
                try {
                    List<SqlColumnCompletion.CatalogColumn> visible;
                    boolean complete;
                    if (nativeCatalog != null) {
                        var shape = nativeCatalog.columns(row, SqlColumnCatalog.Access.SELECT, database);
                        visible = shape.visible();
                        complete = shape.complete();
                        if (!complete) gaps.add(CoverageGap.CATALOG);
                    } else {
                        if (catalog == null) return unknownCatalogShape();
                        visible = catalog.catalogColumns(row, database);
                        complete = !visible.isEmpty();
                    }
                    for (var column : visible) {
                        String key = type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE
                                ? column.name() : column.name().toUpperCase(Locale.ROOT);
                        columns.computeIfAbsent(key, name -> new ArrayList<>()).add(column.jdbcType());
                    }
                    return columns.isEmpty() ? unknownCatalogShape() : new Shape(columns, complete);
                } catch (SQLException unavailable) {
                    return unknownCatalogShape();
                }
            });
        }

        private Shape unknownCatalogShape() {
            gaps.add(CoverageGap.CATALOG);
            return Shape.UNKNOWN;
        }

        private void checkType(Token column, String identifier, int jdbcType, int start, int last, int end) {
            if (type != DatabaseType.POSTGRESQL && type != DatabaseType.SQLSERVER) return;
            int right = last + 1;
            if (right < end && comparison(tokens.get(right))) {
                int value = right + 1;
                if (at(value, end, "=") || at(value, end, ">")) value++;
                if (value < end && expressionEnd(value + 1 < end ? tokens.get(value + 1) : null)
                        && incompatibleLiteral(tokens.get(value), jdbcType)) {
                    found.add(column, "TYPE", identifier);
                    return;
                }
            }
            int left = start - 1;
            if (left > 0 && comparison(tokens.get(left))) {
                int value = left - 1;
                if ((tokens.get(left).keyword("=") || tokens.get(left).keyword(">")) && comparison(tokens.get(value))) value--;
                if (value >= 0 && (value == 0 || predicateStart(tokens.get(value - 1)))
                        && expressionEnd(last + 1 < end ? tokens.get(last + 1) : null)
                        && incompatibleLiteral(tokens.get(value), jdbcType)) found.add(column, "TYPE", identifier);
            }
        }

        private boolean incompatibleLiteral(Token value, int jdbcType) {
            if (NUMERIC_TYPES.contains(jdbcType)) {
                if (type == DatabaseType.POSTGRESQL && (value.keyword("TRUE") || value.keyword("FALSE"))) return true;
                if (!value.keyword("<string>") || sql.charAt(value.start()) != '\'') return false;
                String raw = sql.substring(value.start() + 1, value.end() - 1).strip();
                return raw.matches("(?i)[a-záéíóúüñ][a-záéíóúüñ ]*")
                        && !Set.of("nan", "inf", "infinity").contains(raw.toLowerCase(Locale.ROOT));
            }
            return type == DatabaseType.POSTGRESQL && jdbcType == Types.BOOLEAN
                    && !value.identifier() && value.value().matches("[0-9]+");
        }

        private boolean at(int index, int end, String word) {
            return index < end && tokens.get(index).keyword(word);
        }
    }

    private static boolean valueFunction(Token token, DatabaseType type) {
        if (token.identifier()) return false;
        String name = keyword(token);
        if (VALUE_FUNCTIONS.contains(name)) return true;
        return switch (type) {
            case MYSQL, MARIADB -> name.equals("IFNULL") || name.equals("ISNULL");
            case SQLITE -> name.equals("IFNULL");
            case SQLSERVER -> name.equals("LEN") || name.equals("ISNULL");
            case ORACLE -> name.equals("LENGTH") || name.equals("NVL");
            case POSTGRESQL, H2 -> name.equals("LENGTH") || name.equals("CHAR_LENGTH");
            default -> false;
        };
    }

    private static Clause clauseAt(Clause previous, Token token) {
        return switch (keyword(token)) {
            case "WHERE", "ON" -> Clause.FILTER;
            case "GROUP" -> Clause.GROUP;
            case "ORDER" -> Clause.ORDER;
            case "HAVING", "QUALIFY" -> Clause.HAVING;
            case "FROM", "JOIN", "APPLY", "USING", "INTO", "LIMIT", "OFFSET", "FETCH", "FOR", "WINDOW",
                    "START", "CONNECT" -> Clause.OTHER;
            default -> previous;
        };
    }

    private static boolean projectionBoundary(Token token) {
        return token == null || token.keyword(",") || !token.identifier() && PROJECTION_END.contains(keyword(token));
    }

    private static boolean predicateStart(Token token) {
        return !token.identifier() && PREDICATE_START.contains(keyword(token));
    }

    private static boolean expressionEnd(Token token) {
        return projectionBoundary(token) || !token.identifier() && EXPRESSION_END.contains(keyword(token));
    }

    private static boolean constant(Token token) {
        return !token.identifier() && (CONSTANTS.contains(keyword(token)) || token.value().startsWith("$") && token.value().substring(1).matches("[0-9]+"));
    }

    private static boolean comparison(Token token) {
        return token != null && !token.identifier() && COMPARISONS.contains(token.value());
    }

    private static String keyword(Token token) {
        return token.value().toUpperCase(Locale.ROOT);
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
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

    private static String folded(Token token, DatabaseType type) {
        return SqlCompletionScope.identifierKey(token, type);
    }

    private static void reportDuplicates(List<QueryEditSupport.Token> names, DatabaseType type, String kind,
                                         StatementFindings issues) {
        Set<String> seen = new HashSet<>();
        for (var token : names) {
            if (!seen.add(folded(token, type))) issues.add(token, kind, token.value());
        }
    }
}
