package com.nexodb.db;

import java.util.*;

/** Token positions refer to the original script. Strings and ordinary comments are never rewritten. */
final class SqlScriptTools {
    private static final Set<String> TABLE_CONTEXT=Set.of("FROM","JOIN","INTO","UPDATE","TABLE","VIEW","REFERENCES","PROCEDURE","FUNCTION","TRIGGER","EVENT","TRUNCATE");
    record Token(String text,int start,int end,boolean name) {boolean is(String word){return text.equalsIgnoreCase(word);}}
    record RoutineDependencies(String sql, int remapped, List<String> external, int unresolvedDynamic) {}
    private SqlScriptTools() {}
    static List<Token> tokens(String sql) {
        return tokens(sql, Integer.MAX_VALUE);
    }

    static List<Token> tokens(String sql, int limit) {
        List<Token> result=new ArrayList<>();boolean executable=false;
        for(int i=0;i<sql.length() && result.size()<limit;){
            char c=sql.charAt(i);int start=i;
            if(Character.isWhitespace(c)||c=='\uFEFF'){i++;continue;}
            if(executable&&sql.startsWith("*/",i)){executable=false;i+=2;continue;}
            if(c=='#'||sql.startsWith("--",i)&&(i+2==sql.length()||Character.isWhitespace(sql.charAt(i+2)))){int end=sql.indexOf('\n',i);i=end<0?sql.length():end+1;continue;}
            if(sql.startsWith("/*",i)){
                int marker=sql.startsWith("/*!",i)?3:sql.startsWith("/*M!",i)?4:0;
                if(marker>0){i+=marker;while(i<sql.length()&&Character.isDigit(sql.charAt(i)))i++;executable=true;continue;}
                int end=sql.indexOf("*/",i+2);i=end<0?sql.length():end+2;continue;
            }
            if(c=='\''||c=='"'||c=='`'){
                char quote=c;StringBuilder value=quote=='\''?null:new StringBuilder();i++;
                while(i<sql.length()){c=sql.charAt(i++);if(c==quote){if(i<sql.length()&&sql.charAt(i)==quote){if(value!=null)value.append(quote);i++;}else break;}else if(c=='\\'&&quote!='`'&&i<sql.length()){char escaped=sql.charAt(i++);if(value!=null)value.append(escaped);}else if(value!=null)value.append(c);}
                // Double quotes are identifiers under ANSI_QUOTES. A following dot disambiguates
                // a qualified name, so remapping also works for such dumps without touching literals.
                result.add(new Token(value==null?"<string>":value.toString(),start,i,value!=null));continue;
            }
            if(Character.isLetterOrDigit(c)||c=='_'||c=='$'){
                i++;while(i<sql.length()&&(Character.isLetterOrDigit(sql.charAt(i))||sql.charAt(i)=='_'||sql.charAt(i)=='$'))i++;
                result.add(new Token(sql.substring(start,i),start,i,true));continue;
            }
            result.add(new Token(String.valueOf(c),i,i+1,false));i++;
        }
        return result;
    }
    static String createdMysqlTable(String sql) {
        var header = tokens(sql, 8);
        if (header.size() < 3 || !header.get(0).is("CREATE") || !header.get(1).is("TABLE")) return null;
        int name = header.get(2).is("IF") && header.size() > 5 && header.get(3).is("NOT")
                && header.get(4).is("EXISTS") ? 5 : 2;
        return tableName(header, name);
    }

    static String droppedMysqlTable(String sql) {
        var header = tokens(sql, 7);
        if (header.size() < 3 || !header.get(0).is("DROP") || !header.get(1).is("TABLE")) return null;
        return tableName(header, header.size() >= 5 && header.get(2).is("IF") && header.get(3).is("EXISTS") ? 4 : 2);
    }

    static String insertedMysqlTable(String sql) {
        var header = tokens(sql, 5);
        if (header.size() < 3 || !header.get(0).is("INSERT") || !header.get(1).is("INTO")) return null;
        return tableName(header, 2);
    }

    static Set<String> mysqlTriggerWrites(String ddl, String database, boolean caseInsensitive) {
        var tokens = tokens(ddl);
        int body = 0;
        while (body + 2 < tokens.size() && !(tokens.get(body).is("FOR")
                && tokens.get(body + 1).is("EACH") && tokens.get(body + 2).is("ROW"))) body++;
        Set<String> tables = new LinkedHashSet<>();
        for (int i = body + 3; i + 1 < tokens.size(); i++) {
            Token verb = tokens.get(i);
            if (!Character.isLetter(ddl.charAt(verb.start()))) continue;
            int target = i + 1;
            if (verb.is("INSERT") || verb.is("REPLACE")) {
                while (target < tokens.size() && Set.of("LOW_PRIORITY", "DELAYED", "HIGH_PRIORITY", "IGNORE")
                        .contains(tokens.get(target).text().toUpperCase(Locale.ROOT))) target++;
                if (target >= tokens.size() || !tokens.get(target).is("INTO")) continue;
                target++;
            } else if (verb.is("DELETE") && tokens.get(target).is("FROM")) {
                target++;
            } else if (verb.is("UPDATE") && !tokens.get(i - 1).is("KEY") && !tokens.get(i - 1).is("FOR")) {
                while (target < tokens.size() && (tokens.get(target).is("LOW_PRIORITY") || tokens.get(target).is("IGNORE"))) target++;
            } else {
                continue;
            }
            if (target >= tokens.size() || !tokens.get(target).name()) continue;
            String first = tokens.get(target).text();
            if (target + 2 < tokens.size() && tokens.get(target + 1).is(".")
                    && !(caseInsensitive ? database.equalsIgnoreCase(first) : database.equals(first))) continue;
            tables.add(tableName(tokens, target));
        }
        return tables;
    }

    private static String tableName(List<Token> header, int index) {
        Token first = header.get(index);
        if (!first.name()) return null;
        if (index + 2 < header.size() && header.get(index + 1).is(".") && header.get(index + 2).name()) {
            return header.get(index + 2).text();
        }
        return first.text();
    }

    static String databaseDirective(String sql){
        List<Token> tokens=tokens(sql);if(tokens.size()>1&&tokens.get(0).is("USE")&&tokens.get(1).name())return tokens.get(1).text();
        if(tokens.size()>2&&tokens.get(0).is("CREATE")&&(tokens.get(1).is("DATABASE")||tokens.get(1).is("SCHEMA"))){int index=2;if(tokens.get(index).is("IF"))index+=3;return index<tokens.size()&&tokens.get(index).name()?tokens.get(index).text():null;}
        return null;
    }
    static String remap(String sql,Set<String> sources,String target){
        List<Token> tokens=tokens(sql);StringBuilder result=new StringBuilder(sql);
        for(int i=tokens.size()-2;i>=0;i--){Token token=tokens.get(i);if(token.name()&&sources.contains(token.text())&&tokens.get(i+1).is("."))result.replace(token.start(),token.end(),SqlBackupService.quote(target));}
        return result.toString();
    }
    static String withoutDefiner(String ddl){
        List<Token> tokens=tokens(ddl);
        for(int i=0;i<tokens.size();i++){
            Token token=tokens.get(i);
            if(i>0&&(token.is("VIEW")||token.is("PROCEDURE")||token.is("FUNCTION")||token.is("TRIGGER")||token.is("EVENT")))break;
            if(token.is("DEFINER")&&i+4<tokens.size()&&tokens.get(i+1).is("=")&&tokens.get(i+3).is("@"))return ddl.substring(0,token.start())+ddl.substring(tokens.get(i+4).end()).stripLeading();
        }
        return ddl;
    }
    static String disableEvent(String ddl) {
        int nameEnd = StoredObjectService.header(ddl, SchemaItem.Kind.EVENT).end();
        for (Token token : tokens(ddl)) {
            if (token.start() < nameEnd || !Character.isLetter(ddl.charAt(token.start()))) continue;
            if (token.is("DISABLE")) return ddl;
            if (token.is("ENABLE")) return ddl.substring(0, token.start()) + "DISABLE" + ddl.substring(token.end());
            if (token.is("COMMENT") || token.is("DO")) return ddl.substring(0, token.start()) + "DISABLE " + ddl.substring(token.start());
        }
        throw new IllegalArgumentException("No se pudo comprobar el estado del evento en el respaldo.");
    }
    static boolean destructive(String sql){List<Token> t=tokens(sql);return !t.isEmpty()&&Set.of("DROP","TRUNCATE","DELETE","UPDATE","REPLACE","ALTER").contains(t.get(0).text().toUpperCase(Locale.ROOT));}
    static Set<String> referencedDatabases(String sql){
        Set<String> databases=new LinkedHashSet<>();List<Token> tokens=tokens(sql);
        for(int i=0;i<tokens.size()-3;i++)if(TABLE_CONTEXT.contains(tokens.get(i).text().toUpperCase(Locale.ROOT))){
            int next=i+1;if(tokens.get(next).is("IF"))next+=tokens.get(next+1).is("NOT")?3:2;
            if(next+2<tokens.size()&&tokens.get(next).name()&&tokens.get(next+1).is(".")&&tokens.get(next+2).name())databases.add(tokens.get(next).text());
        }
        return databases;
    }

    static RoutineDependencies mysqlRoutineDependencies(String sql, String source, String target) {
        return mysqlRoutineDependencies(sql, source, target, true);
    }

    private static RoutineDependencies mysqlRoutineDependencies(String sql, String source, String target, boolean allowDynamic) {
        var tokens = tokens(sql);
        var rewritten = new StringBuilder(sql);
        var external = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var contexts = Set.of("FROM", "JOIN", "INTO", "UPDATE", "CALL");
        int remapped = 0;
        int unresolvedDynamic = 0;
        for (int i = tokens.size() - 1; i >= 0; i--) {
            Token keyword = tokens.get(i);
            if (!Character.isLetter(sql.charAt(keyword.start()))) continue;
            int literalIndex = -1;
            if (allowDynamic && keyword.is("PREPARE") && (i == 0 || !tokens.get(i - 1).is("DEALLOCATE"))
                    && i + 3 < tokens.size() && tokens.get(i + 1).name() && tokens.get(i + 2).is("FROM")) {
                literalIndex = i + 3;
            }
            if (allowDynamic && keyword.is("EXECUTE") && i + 2 < tokens.size() && tokens.get(i + 1).is("IMMEDIATE")) {
                literalIndex = i + 2;
            }
            if (literalIndex >= 0) {
                Token argument = tokens.get(literalIndex);
                String raw = sql.substring(argument.start(), argument.end());
                boolean complete = literalIndex + 1 == tokens.size() || tokens.get(literalIndex + 1).is(";")
                        || keyword.is("EXECUTE") && tokens.get(literalIndex + 1).is("USING");
                if (complete && argument.is("<string>") && raw.endsWith("'") && raw.length() >= 2 && raw.indexOf('\\') < 0) {
                    String literal = raw.substring(1, raw.length() - 1).replace("''", "'");
                    var nested = mysqlRoutineDependencies(literal, source, target, false);
                    remapped += nested.remapped();
                    external.addAll(nested.external());
                    if (nested.remapped() > 0) {
                        rewritten.replace(argument.start(), argument.end(), "'" + nested.sql().replace("'", "''") + "'");
                    }
                } else {
                    unresolvedDynamic++;
                }
            }
            if (i + 3 >= tokens.size() || !contexts.contains(keyword.text().toUpperCase(Locale.ROOT))) continue;
            if (keyword.is("UPDATE") && i > 0 && tokens.get(i - 1).is("KEY")) continue;
            Token schema = tokens.get(i + 1);
            if (!schema.name() || !tokens.get(i + 2).is(".") || !tokens.get(i + 3).name()) continue;
            if (schema.text().equals(source) && !source.equals(target)) {
                rewritten.replace(schema.start(), schema.end(), SqlBackupService.quote(target));
                remapped++;
            } else if (!schema.text().equals(target)) {
                external.add(schema.text());
            }
        }
        return new RoutineDependencies(rewritten.toString(), remapped, List.copyOf(external), unresolvedDynamic);
    }
}
