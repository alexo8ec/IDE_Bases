package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.util.List;
import java.util.regex.Pattern;

/** Spots PL/pgSQL commands whose references cannot be certified for a project rename. */
final class PostgresProjectDynamicSql {
    private PostgresProjectDynamicSql() {}

    static int blockingLine(String statement, List<Token> tokens, boolean routine, String name, Pattern mention) {
        boolean anonymous = tokens.get(0).keyword("DO");
        if (!routine && !anonymous) return -1;

        Token body = null;
        String language = anonymous ? "plpgsql" : "";
        int depth = 0;
        for (int i = 1; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            if (token.keyword(")")) depth--;
            if (depth != 0) continue;
            if (token.keyword("LANGUAGE") && i + 1 < tokens.size()) {
                var value = tokens.get(++i);
                language = value.name() ? value.value() : decodeLiteral(statement, value);
            } else if (anonymous && token.value().equals("<string>")) {
                body = token;
            } else if (routine && token.keyword("AS") && i + 1 < tokens.size()) {
                body = tokens.get(i + 1);
            }
        }
        if (!"plpgsql".equalsIgnoreCase(language)) return -1;
        if (body == null) return 0;
        int bodyLine = newlines(statement, body.start());
        String code = decodeLiteral(statement, body);
        if (code == null) return bodyLine;

        var bodyTokens = QueryEditSupport.tokenize(code, DatabaseType.POSTGRESQL);
        if (bodyTokens.isEmpty() && !code.isBlank()) return bodyLine;
        for (int i = 0; i < bodyTokens.size(); i++) {
            var command = bodyTokens.get(i);
            if (!command.keyword("EXECUTE") || privilegeKeyword(bodyTokens, i)) continue;
            if (!independentConstant(code, bodyTokens, i, name, mention))
                return bodyLine + newlines(code, command.start());
        }
        return -1;
    }

    private static boolean privilegeKeyword(List<Token> tokens, int index) {
        return index > 0 && index + 1 < tokens.size() && tokens.get(index + 1).keyword("ON")
                && (tokens.get(index - 1).keyword("GRANT") || tokens.get(index - 1).keyword("REVOKE"));
    }

    private static boolean independentConstant(String code, List<Token> tokens, int command, String name, Pattern mention) {
        int start = command + 1;
        if (start + 1 >= tokens.size()) return false;
        int end = start + 1;
        String literal = decodeLiteral(code, tokens.get(start));
        if (literal == null && start + 3 < tokens.size() && tokens.get(start).keyword("pg_catalog")
                && tokens.get(start + 1).keyword(".") && tokens.get(start + 2).keyword("format")
                && tokens.get(start + 3).keyword("(")) {
            int close = SqlCompletionScope.closing(tokens, start + 3, tokens.size());
            if (close + 1 >= tokens.size()) return false;
            var arguments = SqlRoutineSignatures.argumentGroups(tokens, start + 4, close, true);
            if (!arguments.balanced()) return false;
            literal = formatConstant(code, arguments.arguments());
            end = close + 1;
        }
        var next = tokens.get(end);
        if (literal == null || literal.indexOf('\\') >= 0
                || !(next.keyword(";") || next.keyword("INTO") || next.keyword("USING"))) return false;
        if (mention.matcher(literal).find()) return false;
        var nested = QueryEditSupport.tokenize(literal, DatabaseType.POSTGRESQL);
        if (nested.isEmpty()) return false;
        return nested.stream().noneMatch(token -> token.value().equalsIgnoreCase(name)
                || token.keyword("EXECUTE") || token.keyword("DO") || token.keyword("PREPARE"));
    }

    private static String formatConstant(String sql, List<List<Token>> arguments) {
        if (arguments.isEmpty() || arguments.size() > 32) return null;
        var literals = new java.util.ArrayList<String>();
        for (var argument : arguments) {
            if (argument.size() != 1) return null;
            String value = decodeLiteral(sql, argument.get(0));
            if (value == null) return null;
            literals.add(value);
        }
        String format = literals.get(0);
        var output = new StringBuilder();
        int argument = 1;
        for (int i = 0; i < format.length(); i++) {
            char current = format.charAt(i);
            if (current != '%') {
                output.append(current);
                continue;
            }
            if (++i == format.length()) return null;
            char conversion = format.charAt(i);
            if (conversion == '%') {
                output.append('%');
            } else if ((conversion == 'I' || conversion == 'L') && argument < literals.size()) {
                String value = literals.get(argument++);
                if (conversion == 'I') {
                    output.append(JdbcDatabaseContext.quote(value, DatabaseType.POSTGRESQL));
                } else {
                    output.append('\'').append(value.replace("'", "''")).append('\'');
                }
            } else {
                return null;
            }
        }
        return argument == literals.size() ? output.toString() : null;
    }

    private static String decodeLiteral(String sql, Token token) {
        if (!"<string>".equals(token.value())) return null;
        String raw = sql.substring(token.start(), token.end());
        if (raw.charAt(0) == '$') {
            int delimiter = raw.indexOf('$', 1) + 1;
            if (delimiter <= 0 || raw.length() < delimiter * 2 || !raw.endsWith(raw.substring(0, delimiter))) return null;
            return raw.substring(delimiter, raw.length() - delimiter);
        }
        if (raw.length() < 2 || raw.charAt(0) != '\'' || raw.charAt(raw.length() - 1) != '\''
                || raw.indexOf('\\') >= 0) return null;
        return raw.substring(1, raw.length() - 1).replace("''", "'");
    }

    private static int newlines(String text, int end) {
        int lines = 0;
        for (int i = 0; i < end; i++) if (text.charAt(i) == '\n') lines++;
        return lines;
    }
}
