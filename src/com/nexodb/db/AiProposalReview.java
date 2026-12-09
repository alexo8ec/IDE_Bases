package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Reviews the exact draft locally, without a database connection or a model call. */
public final class AiProposalReview {
    public enum Effect { READ, SESSION, REVIEW }
    public record Statement(int line, Effect effect) {}
    public record Report(List<Statement> statements, List<SqlSemanticInspection.Issue> findings, boolean complete) {
        public Report {
            statements = List.copyOf(statements);
            findings = List.copyOf(findings);
        }
    }

    private AiProposalReview() {}

    public static Report inspect(String sql, DatabaseType dialect) throws IOException {
        if (sql.length() > 120_000) return new Report(List.of(), List.of(), false);
        List<Statement> statements = new ArrayList<>();
        try (var reader = new SqlScriptReader(new StringReader(sql), dialect)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (statements.size() == 150) return new Report(statements, List.of(), false);
                var text = statement.sql();
                var tokens = QueryEditSupport.tokenize(text, dialect);
                Effect effect = effect(text, dialect, tokens);
                statements.add(new Statement(statement.line(), effect));
            }
        }
        return new Report(statements, SqlSemanticInspection.inspect(sql, dialect, 1), true);
    }

    private static Effect effect(String sql, DatabaseType dialect, List<QueryEditSupport.Token> tokens) {
        // The script reader returns executable MySQL comments even when there are no ordinary tokens.
        boolean mysql = dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB;
        if (tokens.isEmpty() || mysql && hasExecutableComment(sql, tokens)) return Effect.REVIEW;
        if (JdbcDatabaseContext.isUseStatement(sql)) {
            return JdbcDatabaseContext.supportsUse(dialect) ? Effect.SESSION : Effect.REVIEW;
        }
        if (SqlExecutionPolicy.sessionVariableAssignment(sql, dialect)) return Effect.SESSION;
        if (!SqlExecutionPolicy.readOnly(sql, dialect)) return Effect.REVIEW;
        Set<String> sensitiveFunctions = switch (dialect) {
            case POSTGRESQL -> Set.of("set_config", "pg_notify", "pg_read_file", "pg_read_binary_file",
                    "pg_ls_dir", "lo_import", "lo_export", "dblink", "dblink_exec", "pg_cancel_backend", "pg_terminate_backend");
            case MYSQL, MARIADB -> Set.of("get_lock", "release_lock", "release_all_locks", "load_file");
            case SQLITE -> Set.of("load_extension", "readfile", "writefile", "edit");
            case H2 -> Set.of("file_read", "file_write", "csvread", "csvwrite", "link_schema");
            default -> Set.of();
        };
        for (int index = 0; index + 1 < tokens.size(); index++) {
            var first = tokens.get(index);
            var next = tokens.get(index + 1);
            if (first.keyword("FOR") && (next.keyword("SHARE") || next.keyword("KEY") || next.keyword("NO"))) {
                return Effect.REVIEW;
            }
            if (mysql && first.keyword(":") && next.keyword("=")) return Effect.REVIEW;
            if (first.name() && next.keyword("(")) {
                if (index > 0 && tokens.get(index - 1).keyword(".")) return Effect.REVIEW;
                String function = first.value().toLowerCase(Locale.ROOT);
                if (sensitiveFunctions.contains(function) || (dialect == DatabaseType.POSTGRESQL
                        && (function.startsWith("pg_advisory_") || function.startsWith("pg_try_advisory_")))) {
                    return Effect.REVIEW;
                }
            }
        }
        return Effect.READ;
    }

    private static boolean hasExecutableComment(String sql, List<QueryEditSupport.Token> tokens) {
        int tokenIndex = 0;
        for (int offset = sql.indexOf("/*"); offset >= 0; offset = sql.indexOf("/*", offset + 2)) {
            while (tokenIndex < tokens.size() && tokens.get(tokenIndex).end() <= offset) tokenIndex++;
            if (tokenIndex < tokens.size() && offset >= tokens.get(tokenIndex).start()) continue;
            if (sql.startsWith("/*!", offset) || sql.regionMatches(true, offset, "/*M!", 0, 4)) return true;
            offset = sql.indexOf("*/", offset + 2);
            if (offset < 0) break;
        }
        return false;
    }
}
