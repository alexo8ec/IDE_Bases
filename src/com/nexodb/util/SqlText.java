package com.nexodb.util;

import com.nexodb.model.DatabaseType;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.util.ArrayList;
import java.util.List;

public final class SqlText {
    public record Batch(List<String> statements, String incompleteTail) {}
    public record StatementSlice(String text, int caret) {}
    private SqlText() {}

    /** Run exactly the selection, or the entire buffer when no text is selected. */
    public static String selectedOrAll(JTextComponent editor) {
        String selected = editor.getSelectedText();
        return (selected == null || selected.isEmpty() ? editor.getText() : selected).trim();
    }

    public static List<String> executionStatements(String sql) throws java.io.IOException {
        return executionStatements(sql, null);
    }

    /** Splits using the client batch rules of the selected engine. */
    public static List<String> executionStatements(String sql, DatabaseType engine) throws java.io.IOException {
        List<String> statements = new ArrayList<>();
        try (var reader = new com.nexodb.db.SqlScriptReader(new java.io.StringReader(sql), engine)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) statements.add(statement.sql());
        }
        return List.copyOf(statements);
    }

    public static String selectedOrCurrent(JTextComponent editor) {
        String selected = editor.getSelectedText();
        if (selected != null && !selected.isBlank()) return selected.trim();
        return currentStatement(editor.getText(), editor.getCaretPosition()).trim();
    }

    public static String currentStatement(String sql, int caret) {
        return statementSlice(sql, caret).text();
    }

    public static StatementSlice statementSlice(String sql, int caret) {
        return statementSlice(sql, caret, DatabaseType.GENERIC);
    }

    public static StatementSlice statementSlice(String sql, int caret, DatabaseType dialect) {
        if (sql == null || sql.isEmpty()) return new StatementSlice("", 0);
        int safeCaret = Math.max(0, Math.min(caret, sql.length()));
        if(safeCaret==sql.length()&&safeCaret>0&&sql.charAt(safeCaret-1)==';')safeCaret--;
        int start = 0;
        int end = sql.length();
        boolean single = false;
        char identifierEnd = 0;
        String dollar = null;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char n = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (lineComment) {
                if (c == '\n') lineComment = false;
                continue;
            }
            if (blockComment) {
                if (c == '*' && n == '/') { blockComment = false; i++; }
                continue;
            }
            if (dollar != null) {
                if (sql.startsWith(dollar, i)) { i += dollar.length() - 1; dollar = null; }
                continue;
            }
            if (identifierEnd != 0) {
                if (c == identifierEnd) {
                    if (n == identifierEnd) i++; else identifierEnd = 0;
                }
                continue;
            }
            if (single) {
                if ((dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB || dialect == DatabaseType.GENERIC)
                        && c == '\\' && n != '\0') i++;
                else if (c == '\'') { if (n == '\'') i++; else single = false; }
                continue;
            }
            if (c == '-' && n == '-') { lineComment = true; i++; continue; }
            if (c == '/' && n == '*') { blockComment = true; i++; continue; }
            if ((dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB) && c == '#') { lineComment = true; continue; }
            if (c == '\'') { single = true; continue; }
            if (c == '"' || c == '`' || c == '[' && dialect == DatabaseType.SQLSERVER) {
                identifierEnd = c == '[' ? ']' : c;
                continue;
            }
            if (c == '$' && dialect == DatabaseType.POSTGRESQL
                    && (i == 0 || !Character.isJavaIdentifierPart(sql.charAt(i - 1)))) {
                int next = sql.indexOf('$', i + 1);
                if (next > i && next - i <= 128 && sql.substring(i + 1, next).matches("(?:[A-Za-z_][A-Za-z_0-9]*)?")) {
                    dollar = sql.substring(i, next + 1);
                    i = next;
                    continue;
                }
            }
            if (c == ';') {
                if (i < safeCaret) start = i + 1;
                else { end = i; break; }
            }
        }
        return new StatementSlice(sql.substring(start, end), Math.min(safeCaret, end) - start);
    }

    public static Batch splitCompleteStatements(String sql) {
        if (sql == null || sql.isBlank()) return new Batch(List.of(), "");
        List<String> statements = new ArrayList<>();
        boolean single = false, doub = false, backtick = false, lineComment = false, blockComment = false;
        int start = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (lineComment) {
                if (c == '\n' || c == '\r') lineComment = false;
                continue;
            }
            if (blockComment) {
                if (c == '*' && next == '/') { blockComment = false; i++; }
                continue;
            }
            if (single) {
                if (c == '\\') { i++; continue; }
                if (c == '\'' && next == '\'') { i++; continue; }
                if (c == '\'') single = false;
                continue;
            }
            if (doub) {
                if (c == '\\') { i++; continue; }
                if (c == '"' && next == '"') { i++; continue; }
                if (c == '"') doub = false;
                continue;
            }
            if (backtick) {
                if (c == '`' && next == '`') { i++; continue; }
                if (c == '`') backtick = false;
                continue;
            }
            if (c == '-' && next == '-') { lineComment = true; i++; continue; }
            if (c == '#') { lineComment = true; continue; }
            if (c == '/' && next == '*') { blockComment = true; i++; continue; }
            if (c == '\'') { single = true; continue; }
            if (c == '"') { doub = true; continue; }
            if (c == '`') { backtick = true; continue; }
            if (c == ';') {
                String statement = sql.substring(start, i).trim();
                if (!statement.isBlank()) statements.add(statement);
                start = i + 1;
            }
        }
        return new Batch(List.copyOf(statements), sql.substring(start).trim());
    }
}

