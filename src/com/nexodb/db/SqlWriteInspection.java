package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlColumnCatalog.Access;
import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.db.SqlSemanticInspection.CoverageGap;
import com.nexodb.model.DatabaseType;
import java.io.InterruptedIOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Checks write targets and row width in common statement forms without preparing a write. */
final class SqlWriteInspection {
    private static final int MAX_ITEMS = 2_048;
    private SqlWriteInspection() {}

    static void inspect(List<Token> tokens, DatabaseType type, SqlColumnCatalog catalog, String database,
                        SqlSemanticInspection.StatementFindings found, EnumSet<CoverageGap> gaps)
            throws InterruptedIOException {
        var block = SqlCompletionScope.visibleBlocks(tokens, -1, type).get(0);
        var insert = SqlWriteScope.insert(tokens, block, type);
        if (insert != null) inspectInsert(tokens, type, insert, catalog, database, found, gaps);
        var update = SqlWriteScope.update(tokens, block, type);
        if (update != null) inspectUpdate(tokens, type, update, catalog, database, found, gaps);
    }

    private static void inspectInsert(List<Token> tokens, DatabaseType type, SqlWriteScope.Insert target,
                                      SqlColumnCatalog catalog, String database,
                                      SqlSemanticInspection.StatementFindings found, EnumSet<CoverageGap> gaps)
            throws InterruptedIOException {
        int opening = target.opening();
        int close = SqlCompletionScope.closing(tokens, opening, tokens.size());
        if (close == tokens.size()) return;
        var groups = SqlRoutineSignatures.argumentGroups(tokens, opening + 1, close, false);
        if (!groups.balanced() || groups.arguments().isEmpty()) return;
        if (groups.arguments().size() > MAX_ITEMS) {
            gaps.add(CoverageGap.LIMIT);
            return;
        }
        var columns = new ArrayList<Token>();
        for (var group : groups.arguments()) {
            if (group.size() != 1 || !group.get(0).name()) return;
            columns.add(group.get(0));
        }
        inspectColumns(columns, type, target.source(), true, catalog, database, found, gaps);
        int data = close + 1;
        if (at(tokens, data, "OVERRIDING") && (at(tokens, data + 1, "SYSTEM") || at(tokens, data + 1, "USER"))
                && at(tokens, data + 2, "VALUE")) data += 3;
        if (at(tokens, data, "VALUES")) {
            inspectRows(tokens, type, data + 1, columns.size(), found, gaps);
        } else {
            int end = SqlWriteScope.clauseStart(tokens, data + 1, tokens.size(), Set.of("RETURNING", "ON"), type);
            checkProjectionWidth(tokens, type, data, end, columns.size(), found);
        }
    }

    private static void inspectRows(List<Token> tokens, DatabaseType type, int row, int expected,
                                    SqlSemanticInspection.StatementFindings found, EnumSet<CoverageGap> gaps)
            throws InterruptedIOException {
        for (int count = 0; at(tokens, row, "("); count++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (count == MAX_ITEMS) {
                gaps.add(CoverageGap.LIMIT);
                return;
            }
            int close = SqlCompletionScope.closing(tokens, row, tokens.size());
            if (close == tokens.size()) return;
            var values = SqlRoutineSignatures.argumentGroups(tokens, row + 1, close, type == DatabaseType.POSTGRESQL);
            if (values.balanced()) checkWidth(expected, values.arguments().size(), tokens.get(row), found);
            if (!at(tokens, close + 1, ",")) return;
            row = close + 2;
        }
    }

    private static void inspectUpdate(List<Token> tokens, DatabaseType type, SqlWriteScope.Update update,
                                      SqlColumnCatalog catalog, String database,
                                      SqlSemanticInspection.StatementFindings found, EnumSet<CoverageGap> gaps)
            throws InterruptedIOException {
        var assignments = SqlRoutineSignatures.argumentGroups(tokens, update.start(), update.end(), type == DatabaseType.POSTGRESQL);
        if (!assignments.balanced()) return;
        if (assignments.arguments().size() > MAX_ITEMS) {
            gaps.add(CoverageGap.LIMIT);
            return;
        }
        var byTarget = new LinkedHashMap<Source, List<Token>>();
        for (var assignment : assignments.arguments()) {
            if (type == DatabaseType.SQLSERVER && update.targets().size() == 1 && update.targets().get(0).cteWrite() != null) {
                var name = SqlWriteScope.sqlServerAssignment(assignment);
                if (name != null) byTarget.computeIfAbsent(update.targets().get(0), ignored -> new ArrayList<>()).add(name);
                continue;
            }
            int equals = SqlWriteScope.clauseStart(assignment, 0, assignment.size(), Set.of("="), type);
            if (equals == 0 || equals >= assignment.size() - 1) continue;
            var lhs = assignment.subList(0, equals);
            if (type == DatabaseType.POSTGRESQL && at(lhs, 0, "(")) {
                var tuple = tupleColumns(lhs);
                if (!tuple.isEmpty() && update.targets().size() == 1) {
                    byTarget.computeIfAbsent(update.targets().get(0), ignored -> new ArrayList<>()).addAll(tuple);
                    checkTupleWidth(assignment, equals + 1, tuple.size(), found);
                }
                continue;
            }
            var parts = SqlWriteScope.identifierParts(lhs);
            if (parts.isEmpty()) continue;
            var candidates = parts.size() == 1 ? update.targets()
                    : MysqlColumnCatalog.supports(type) ? update.targets().stream()
                            .filter(source -> SqlCompletionScope.matches(source, parts.subList(0, parts.size() - 1), type)).toList()
                            : List.<Source>of();
            if (candidates.size() == 1) byTarget.computeIfAbsent(candidates.get(0), ignored -> new ArrayList<>())
                    .add(parts.get(parts.size() - 1));
        }
        for (var entry : byTarget.entrySet()) {
            inspectColumns(entry.getValue(), type, entry.getKey(), false, catalog, database, found, gaps);
        }
    }

    private static List<Token> tupleColumns(List<Token> lhs) {
        int close = SqlCompletionScope.closing(lhs, 0, lhs.size());
        if (close != lhs.size() - 1) return List.of();
        var groups = SqlRoutineSignatures.argumentGroups(lhs, 1, close, true);
        if (!groups.balanced()) return List.of();
        var result = new ArrayList<Token>();
        for (var group : groups.arguments()) {
            if (group.size() != 1 || !group.get(0).name()) return List.of();
            result.add(group.get(0));
        }
        return result;
    }

    private static void checkTupleWidth(List<Token> tokens, int right, int expected, SqlSemanticInspection.StatementFindings found) {
        int opening = at(tokens, right, "ROW") ? right + 1 : right;
        if (!at(tokens, opening, "(")) return;
        int close = SqlCompletionScope.closing(tokens, opening, tokens.size());
        if (close != tokens.size() - 1) return;
        if (opening == right && opening + 1 < close && SqlCompletionScope.startsQuery(tokens.get(opening + 1))) {
            checkProjectionWidth(tokens, DatabaseType.POSTGRESQL, opening + 1, close, expected, found);
        } else {
            var values = SqlRoutineSignatures.argumentGroups(tokens, opening + 1, close, true);
            if (values.balanced()) checkWidth(expected, values.arguments().size(), tokens.get(opening), found);
        }
    }

    private static void checkProjectionWidth(List<Token> tokens, DatabaseType type, int start, int end, int expected,
                                             SqlSemanticInspection.StatementFindings found) {
        if (start >= end) return;
        int select = start + SqlCompletionScope.mainStatementStart(tokens.subList(start, end), type);
        if (select >= end || !at(tokens, select, "SELECT")) return;
        if (tokens.subList(select, end).stream().anyMatch(token -> token.keyword("["))) return;
        var projection = SqlCompletionScope.projection(tokens, select, end, type);
        if (projection.fixedWidth()) checkWidth(expected, projection.positions().size(), tokens.get(select), found);
    }

    private static void inspectColumns(List<Token> columns, DatabaseType type, Source source, boolean insert,
                                       SqlColumnCatalog catalog, String database, SqlSemanticInspection.StatementFindings found,
                                       EnumSet<CoverageGap> gaps) throws InterruptedIOException {
        if (columns.isEmpty()) return;
        boolean rejectsDuplicates = type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER
                || insert && (type == DatabaseType.ORACLE || type == DatabaseType.MYSQL
                        || type == DatabaseType.MARIADB || type == DatabaseType.H2);
        Set<String> seen = new HashSet<>();
        Set<String> confirmed = verifiedColumns(type, source, insert, catalog, database, gaps);
        var cte = source.cteWrite();
        Map<SqlServerColumnCatalog.ColumnLookup, SqlServerColumnCatalog.ColumnMatch> matches = Map.of();
        var lookups = cte == null ? List.<SqlServerColumnCatalog.ColumnLookup>of() : cte.lookups();
        if (!lookups.isEmpty()) {
            if (catalog instanceof SqlServerColumnCatalog server) {
                try { matches = server.matchColumns(lookups, database); }
                catch (SQLException unavailable) { /* Report only names that can be verified. */ }
            }
            if (matches.size() < lookups.size()) gaps.add(CoverageGap.CATALOG);
        }
        SqlCteWrite.Origin chosen = null;
        for (var column : columns) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            String name = MysqlColumnCatalog.supports(type) ? column.value().toLowerCase(Locale.ROOT)
                    : type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE
                            ? SqlCompletionScope.identifierKey(column, type) : column.value();
            var resolution = cte == null ? SqlCteWrite.Resolution.UNKNOWN : cte.resolve(name, matches);
            var projected = resolution.column();
            if (rejectsDuplicates && !seen.add(name)) {
                found.add(column, "WRITE_DUPLICATE", column.value());
            } else if (resolution.ambiguous()) {
                found.add(column, "WRITE_AMBIGUOUS", column.value());
            } else if (projected != null && chosen != null && !chosen.equals(projected.origin())) {
                found.add(column, "WRITE_RELATION", column.value());
            } else if (confirmed != null && !confirmed.contains(name)) {
                found.add(column, "WRITE_COLUMN", source.table() + "." + column.value());
            }
            if (chosen == null && projected != null) chosen = projected.origin();
        }
    }

    private static Set<String> verifiedColumns(DatabaseType type, Source source, boolean insert,
                                               SqlColumnCatalog catalog, String database, EnumSet<CoverageGap> gaps) {
        boolean mysql = MysqlColumnCatalog.supports(type);
        if (type != DatabaseType.POSTGRESQL && (!mysql || catalog == null)) return null;
        if (catalog != null && source.projection() == null) {
            try {
                var shape = catalog.columns(source, insert ? Access.INSERT : Access.UPDATE, database);
                if (shape.complete()) {
                    var names = new HashSet<String>();
                    shape.visible().forEach(column -> names.add(mysql ? column.name().toLowerCase(Locale.ROOT) : column.name()));
                    return names;
                }
            } catch (SQLException unavailable) {
                // A restricted or unavailable catalog cannot establish that a column is absent.
            }
        }
        gaps.add(CoverageGap.CATALOG);
        return null;
    }

    private static void checkWidth(int expected, int actual, Token position, SqlSemanticInspection.StatementFindings found) {
        if (actual != expected) found.add(position, "WRITE_WIDTH", expected + " / " + actual);
    }

    private static boolean at(List<Token> tokens, int index, String keyword) {
        return index < tokens.size() && tokens.get(index).keyword(keyword);
    }
}
