package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.util.List;
import java.util.regex.Pattern;

/** Protects project renames from references hidden in T-SQL batch execution. */
final class SqlServerProjectDynamicSql {
    private SqlServerProjectDynamicSql() {}

    static int blockingOffset(String sql, List<Token> tokens, Pattern mention) {
        for (int i = 0; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.name() && "sp_executesql".equalsIgnoreCase(token.value())) {
                // A user procedure with this name could implement a different contract.
                if (i < 2 || !tokens.get(i - 1).keyword(".") || !tokens.get(i - 2).keyword("sys")
                        || i >= 3 && tokens.get(i - 3).keyword(".")) return token.start();
                int argument = i + 1;
                if (at(tokens, argument, "@") && at(tokens, argument + 1, "stmt") && at(tokens, argument + 2, "="))
                    argument += 3;
                int literal = literalIndex(tokens, argument);
                if (literal < 0 || literal + 1 < tokens.size() && !at(tokens, literal + 1, ",")
                        && !at(tokens, literal + 1, ";") || !independent(sql, tokens.get(literal), mention))
                    return token.start();
            } else if (token.keyword("EXEC") || token.keyword("EXECUTE")) {
                int command = i + 1;
                if (at(tokens, command, "@")) {
                    if (!at(tokens, command + 2, "=")) return token.start();
                    command += 3;
                }
                if (at(tokens, command, "(")) {
                    int literal = literalIndex(tokens, command + 1);
                    if (literal < 0 || !at(tokens, literal + 1, ")")
                            || literal + 2 < tokens.size() && !at(tokens, literal + 2, ";")
                            || !independent(sql, tokens.get(literal), mention)) return token.start();
                } else if (literalIndex(tokens, command) >= 0) {
                    return token.start();
                }
            }
        }
        return -1;
    }

    private static int literalIndex(List<Token> tokens, int start) {
        if (at(tokens, start, "N")) start++;
        return at(tokens, start, "<string>") ? start : -1;
    }

    private static boolean independent(String sql, Token token, Pattern mention) {
        String raw = sql.substring(token.start(), token.end());
        if (raw.length() < 2 || raw.charAt(0) != '\'' || raw.charAt(raw.length() - 1) != '\''
                || raw.indexOf('\\') >= 0) return false;
        String batch = raw.substring(1, raw.length() - 1).replace("''", "'");
        if (mention.matcher(batch).find()) return false;
        var commands = QueryEditSupport.tokenize(batch, DatabaseType.SQLSERVER);
        if (commands.size() < 2 || !at(commands, 0, "SELECT")) return false;
        // Only scalar SELECT batches without object identifiers can be certified locally.
        for (int i = 1; i < commands.size(); i++) {
            var part = commands.get(i);
            if (part.keyword("@") && i + 1 < commands.size() && commands.get(i + 1).name()) {
                i++;
            } else if (part.keyword("N") && at(commands, i + 1, "<string>")) {
                i++;
            } else if (part.identifier() || !part.keyword("<string>") && !part.keyword("NULL") && !part.value().matches("[0-9]+")
                    && !part.keyword("+") && !part.keyword("-") && !part.keyword(".") && !part.keyword(",")
                    && !(part.keyword(";") && i == commands.size() - 1)) {
                return false;
            }
        }
        return true;
    }

    private static boolean at(List<Token> tokens, int position, String value) {
        return position < tokens.size() && tokens.get(position).keyword(value);
    }
}
