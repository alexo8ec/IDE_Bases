package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.*;
import java.util.regex.*;

/** Streaming SQL statements, including mysql/SQLyog DELIMITER and quoted routine bodies. */
public final class SqlScriptReader implements AutoCloseable {
    public record Statement(String sql,int line) {}
    private static final String SQLITE_TRIVIA = "(?:\\s++|--[^\\r\\n]*+|/\\*[^*]*+(?:\\*(?!/)[^*]*+)*+\\*/)++";
    private static final Pattern SQLITE_TRIGGER = Pattern.compile(
            "CREATE" + SQLITE_TRIVIA + "(?:(?:TEMP|TEMPORARY)" + SQLITE_TRIVIA + ")?TRIGGER\\b",
            Pattern.CASE_INSENSITIVE);
    private final PushbackReader input;
    private String delimiter=";", dollar;
    private int line=1,state,commentDepth,batch,statementBatch;
    private long offset, statementOffset;
    private boolean lineStart=true,noBackslash;
    private final boolean sqlServerBatches;
    private final boolean sqliteStatements;
    private final boolean mysqlComments;
    private final java.util.Map<String,Boolean> savedModes=new java.util.HashMap<>();
    public SqlScriptReader(Reader reader){this(reader,null,null);}
    public SqlScriptReader(Reader reader,String sqlMode){this(reader,null,sqlMode);}
    public SqlScriptReader(Reader reader, DatabaseType engine){this(reader,engine,null);}
    public SqlScriptReader(Reader reader, DatabaseType engine, String sqlMode){input=new PushbackReader(new BufferedReader(reader),256);sqlServerBatches=engine==DatabaseType.SQLSERVER;sqliteStatements=engine==DatabaseType.SQLITE;mysqlComments=engine==null||engine==DatabaseType.MYSQL||engine==DatabaseType.MARIADB;noBackslash=sqlMode!=null&&sqlMode.toUpperCase(java.util.Locale.ROOT).contains("NO_BACKSLASH_ESCAPES");}
    private boolean follows(String text)throws IOException {
        char[] chars=new char[text.length()];int count=0;
        while(count<chars.length){int read=input.read(chars,count,chars.length-count);if(read<0)break;count+=read;}
        if(count>0)input.unread(chars,0,count);return count==text.length()&&new String(chars).equals(text);
    }
    private boolean followsIgnoreCase(String text)throws IOException{char[] chars=new char[text.length()];int count=0;while(count<chars.length){int read=input.read(chars,count,chars.length-count);if(read<0)break;count+=read;}if(count>0)input.unread(chars,0,count);return count==text.length()&&new String(chars).equalsIgnoreCase(text);}
    private boolean dashComment()throws IOException{char[] peek=new char[2];int count=0;while(count<2){int read=input.read(peek,count,2-count);if(read<0)break;count+=read;}if(count>0)input.unread(peek,0,count);return count>0&&peek[0]=='-'&&(count==1||Character.isWhitespace(peek[1])||Character.isISOControl(peek[1]));}
    private int readChar() throws IOException {
        int next = input.read();
        if (next != -1) offset++;
        return next;
    }
    private void consume(int count)throws IOException{while(count-->0)readChar();}
    /** Character offset of the most recent returned statement in the original input. */
    public long statementOffset() { return statementOffset; }
    public int statementBatch() { return statementBatch; }
    private Statement finish(StringBuilder sql, int line, long start) {
        int leading = 0;
        while (leading < sql.length() && sql.charAt(leading) <= ' ') leading++;
        String statement = sql.toString().trim();
        statementOffset = start + leading;
        statementBatch = batch;
        updateMode(statement);
        return new Statement(statement, line);
    }
    public Statement next()throws IOException {
        StringBuilder sql=new StringBuilder();boolean code=false,routineBatch=false;int start=line;long startOffset=offset;
        boolean sqliteTrigger = false;
        int firstCode = -1, triggerSeparator = -1;
        for(int value;(value=readChar())!=-1;) {
            char c=(char)value;
            if(c=='\uFEFF'&&line==1&&sql.isEmpty()&&state==0){startOffset=offset;continue;}
            if(sql.length()>32*1024*1024)throw new IOException("Una sentencia supera 32 MB. Genera INSERT más pequeños para importar este archivo.");
            if(sqlServerBatches&&state==0&&lineStart&&(c=='G'||c=='g')&&followsIgnoreCase("O")){
                int second=readChar();StringBuilder rest=new StringBuilder();int next;while((next=readChar())!=-1&&next!='\n')rest.append((char)next);
                String suffix=rest.toString().trim();
                if(suffix.isEmpty()||suffix.matches("\\d+")){
                    if(next=='\n')line++;lineStart=true;
                    if(code) {
                        var completed = finish(sql,start,startOffset);
                        batch++;
                        return completed;
                    }
                    batch++;
                    sql.setLength(0);start=line;startOffset=offset;continue;
                }
                sql.append(c).append((char)second).append(rest);code=true;lineStart=false;
                if(next=='\n'){sql.append('\n');line++;lineStart=true;}continue;
            }
            if(state==0&&lineStart&&!code&&(c=='D'||c=='d')&&followsIgnoreCase("ELIMITER")) {
                consume(8);StringBuilder rest=new StringBuilder();int next;while((next=readChar())!=-1&&next!='\n')rest.append((char)next);
                String configured=rest.toString().trim();if(configured.isEmpty()||configured.length()>64||configured.chars().anyMatch(Character::isWhitespace))throw new IOException("DELIMITER no válido en la línea "+line);
                delimiter=configured;sql.setLength(0);if(next=='\n')line++;lineStart=true;start=line;startOffset=offset;continue;
            }
            if(state==0&&c==delimiter.charAt(0)&&follows(delimiter.substring(1))) {
                if (sqlServerBatches && delimiter.equals(";") && (routineBatch || isSqlServerDefinition(sql.toString()))) {
                    routineBatch = true;
                    sql.append(c);
                    lineStart = false;
                    continue;
                }
                if (sqliteStatements && delimiter.equals(";") && firstCode >= 0
                        && (sqliteTrigger || SQLITE_TRIGGER.matcher(sql).region(firstCode, sql.length()).lookingAt())) {
                    sqliteTrigger = true;
                    if (triggerSeparator < 0 || !isSqliteTriggerEnd(sql.substring(triggerSeparator + 1))) {
                        triggerSeparator = sql.length();
                        sql.append(c);
                        lineStart = false;
                        continue;
                    }
                }
                consume(delimiter.length()-1);lineStart=false;
                if(code)return finish(sql,start,startOffset);
                sql.setLength(0);start=line;startOffset=offset;continue;
            }
            if(!code&&!Character.isWhitespace(c)&&state==0)start=line;
            int currentPosition = sql.length();
            sql.append(c);
            if(state==5){if(c=='\n'||c=='\r')state=0;}
            else if(state==6){
                if(sqlServerBatches&&c=='/'&&follows("*")){consume(1);sql.append('*');commentDepth++;}
                else if(c=='*'&&follows("/")){consume(1);sql.append('/');if(--commentDepth==0)state=0;}
            }
            else if(state==7){if(c=='$'&&follows(dollar.substring(1))){consume(dollar.length()-1);sql.append(dollar.substring(1));state=0;dollar=null;}}
            else if(state>0){char quote=state==1?'\'':state==2?'"':state==3?'`':']';if(c=='\\'&&mysqlComments&&!noBackslash&&(state==1||state==2)){int escaped=readChar();if(escaped<0)throw new IOException("Texto SQL incompleto en la línea "+line);sql.append((char)escaped);if(escaped=='\n')line++;}else if(c==quote){if(follows(String.valueOf(quote))){consume(1);sql.append(quote);}else state=0;}}
            else {
                if(c=='#'&&mysqlComments)state=5;
                else if(c=='-'&&(mysqlComments?dashComment():follows("-"))){consume(1);sql.append('-');state=5;}
                else if(c=='/'&&follows("*")){consume(1);sql.append('*');state=6;commentDepth=1;if(follows("!")||follows("M!"))code=true;}
                else if(c=='\''||c=='"'||c=='`'||c=='['){state=c=='\''?1:c=='"'?2:c=='`'?3:4;code=true;}
                else if(c=='$'&&delimiter.equals(";")){StringBuilder tag=new StringBuilder("$");int read;while(tag.length()<64&&(read=readChar())!=-1){char t=(char)read;if(t=='$'){tag.append(t);break;}if(!Character.isLetterOrDigit(t)&&t!='_'){input.unread(t);offset--;break;}tag.append(t);}if(tag.length()>1&&tag.charAt(tag.length()-1)=='$'){dollar=tag.toString();sql.append(tag.substring(1));state=7;}else if(tag.length()>1){input.unread(tag.substring(1).toCharArray());offset-=tag.length()-1;}code=true;}
                else if(!Character.isWhitespace(c))code=true;
            }
            if (code && firstCode < 0) firstCode = currentPosition;
            if(c=='\n'){line++;lineStart=true;}else if(!Character.isWhitespace(c))lineStart=false;
        }
        if(state!=0&&state!=5)throw new IOException("Comillas o comentario sin cerrar cerca de la línea "+line);
        if(!code)return null;return finish(sql,start,startOffset);
    }
    private static boolean isSqliteTriggerEnd(String tail) {
        var tokens = QueryEditSupport.tokenize(tail, DatabaseType.SQLITE);
        return tokens.size() == 1 && tokens.get(0).keyword("END");
    }
    private static boolean isSqlServerDefinition(String sql) {
        var tokens = SqlScriptTools.tokens(sql);
        if (tokens.size() < 2 || !(tokens.get(0).is("CREATE") || tokens.get(0).is("ALTER"))) return false;
        int kind = tokens.size() > 3 && tokens.get(1).is("OR") && tokens.get(2).is("ALTER") ? 3 : 1;
        var token = tokens.get(kind);
        return token.is("FUNCTION") || token.is("PROCEDURE") || token.is("PROC") || token.is("TRIGGER");
    }
    private void updateMode(String sql){
        var tokens=SqlScriptTools.tokens(sql);if(tokens.isEmpty()||!tokens.get(0).is("SET"))return;
        for(int i=1;i<tokens.size();i++){
            if(tokens.get(i).is("@")&&i+5<tokens.size()&&tokens.get(i+2).is("=")&&tokens.get(i+3).is("@")&&tokens.get(i+4).is("@")&&tokens.get(i+5).is("SQL_MODE"))savedModes.put(tokens.get(i+1).text().toUpperCase(java.util.Locale.ROOT),noBackslash);
            if(tokens.get(i).is("SQL_MODE")&&i+2<tokens.size()&&tokens.get(i+1).is("=")){
                var value=tokens.get(i+2);String literal=sql.substring(value.start(),value.end());
                if(literal.startsWith("'")||literal.startsWith("\""))noBackslash=literal.toUpperCase(java.util.Locale.ROOT).contains("NO_BACKSLASH_ESCAPES");
                else if(value.is("@")&&i+3<tokens.size())noBackslash=savedModes.getOrDefault(tokens.get(i+3).text().toUpperCase(java.util.Locale.ROOT),noBackslash);
            }
        }
    }
    public void close()throws IOException{input.close();}
}
