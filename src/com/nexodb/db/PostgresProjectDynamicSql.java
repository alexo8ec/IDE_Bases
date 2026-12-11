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
        if (command + 2 >= tokens.size()) return false;
        String literal = decodeLiteral(code, tokens.get(command + 1));
        var next = tokens.get(command + 2);
        if (literal == null || !(next.keyword(";") || next.keyword("INTO") || next.keyword("USING"))) return false;
        if (mention.matcher(literal).find()) return false;
        var nested = QueryEditSupport.tokenize(literal, DatabaseType.POSTGRESQL);
        if (nested.isEmpty()) return false;
        return nested.stream().noneMatch(token -> token.value().equalsIgnoreCase(name)
                || token.keyword("EXECUTE") || token.keyword("DO") || token.keyword("PREPARE"));
    }

    private static String decodeLiteral(String sql, Token token) {
        if (!"<string>".equals(token.value())) return null;
        String raw = sql.substring(token.start(), token.end());
        if (raw.charAt(0) == '$') {
            int delimiter = raw.indexOf('$', 1) + 1;
            return raw.substring(delimiter, raw.length() - delimiter);
        }
        if (raw.charAt(0) != '\'' || raw.indexOf('\\') >= 0) return null;
        return raw.substring(1, raw.length() - 1).replace("''", "'");
    }

    private static int newlines(String text, int end) {
        int lines = 0;
        for (int i = 0; i < end; i++) if (text.charAt(i) == '\n') lines++;
        return lines;
    }
}
