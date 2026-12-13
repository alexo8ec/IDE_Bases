package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.util.List;
import java.util.regex.Pattern;

/** Detects PL/SQL calls whose targets would be hidden from the project index. */
final class OracleProjectDynamicSql {
    private OracleProjectDynamicSql() {}

    static int blockingOffset(String sql, List<Token> tokens, Pattern mention) {
        for (int i = 0; i < tokens.size(); i++) {
            if (at(tokens, i, "EXECUTE") && at(tokens, i + 1, "IMMEDIATE")) {
                if (!independent(sql, tokens, i + 2, mention)) return tokens.get(i).start();
            } else if (at(tokens, i, "OPEN")) {
                int cursor = at(tokens, i + 1, ":") ? i + 2 : i + 1;
                if (cursor + 1 >= tokens.size() || !tokens.get(cursor).name() || !at(tokens, cursor + 1, "FOR")) continue;
                int command = cursor + 2;
                if (!(at(tokens, command, "SELECT") || at(tokens, command, "WITH"))
                        && !independent(sql, tokens, command, mention)) return tokens.get(i).start();
            } else if (i + 2 < tokens.size() && tokens.get(i).name()
                    && "DBMS_SQL".equalsIgnoreCase(tokens.get(i).value()) && at(tokens, i + 1, ".")
                    && "PARSE".equalsIgnoreCase(tokens.get(i + 2).value())) {
                return tokens.get(i).start();
            }
        }
        return -1;
    }

    private static boolean independent(String sql, List<Token> tokens, int start, Pattern mention) {
        if (!at(tokens, start, "<string>")) return false;
        int after = start + 1;
        if (after < tokens.size() && !at(tokens, after, "INTO") && !at(tokens, after, "USING")
                && !at(tokens, after, ";")) return false;
        var token = tokens.get(start);
        String raw = sql.substring(token.start(), token.end());
        if (raw.length() < 2 || raw.charAt(0) != '\'' || raw.charAt(raw.length() - 1) != '\''
                || raw.indexOf('\\') >= 0) return false;
        String inner = raw.substring(1, raw.length() - 1).replace("''", "'");
        if (mention.matcher(inner).find()) return false;
        var query = QueryEditSupport.tokenize(inner, DatabaseType.ORACLE);
        return query.size() == 4 && at(query, 0, "SELECT") && query.get(1).value().matches("[0-9]+")
                && !query.get(1).identifier() && at(query, 2, "FROM") && at(query, 3, "DUAL");
    }

    private static boolean at(List<Token> tokens, int index, String word) {
        return index < tokens.size() && tokens.get(index).keyword(word);
    }
}
