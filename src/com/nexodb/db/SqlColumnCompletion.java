package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.*;
import java.util.*;
import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlCompletionScope.Source;

/** Bounded, short-lived column metadata cache; intended for background use only. */
public final class SqlColumnCompletion {
    public record Suggestion(String label,String insertion,String column,String table,String alias) {}
    record CatalogColumn(String name, int jdbcType) {}
    private record Cached(long time, List<CatalogColumn> columns) {}
    private final JdbcSession session;
    private final Map<String,Cached> cache=new LinkedHashMap<>(16,0.75f,true);
    private volatile String quote="\"";
    public SqlColumnCompletion(JdbcSession session){
        this.session=session;
        if (session != null) quote = switch (session.profile().type()) {
            case MYSQL, MARIADB -> "`";
            default -> "\"";
        };
    }
    public synchronized void clear(){cache.clear();}
    public String identifier(String name){
        String end = quote.equals("[") ? "]" : quote;
        return quote + name.replace(end,end+end) + end;
    }

    public static List<String> cteNames(String sql, int caret) { return SqlCompletionScope.cteNames(sql, caret); }

    public List<String> columns(String sql,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        return suggestions(sql,qualifier,database,knownTables).stream().map(Suggestion::column).distinct().toList();
    }
    public List<Suggestion> suggestions(String sql,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        return suggestions(sql, -1, qualifier, database, knownTables);
    }

    public List<Suggestion> suggestions(String sql,int caret,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        if(session==null||!session.isOpen())return List.of();
        DatabaseType type = session.profile().type();
        DatabaseType identifierRules = type == DatabaseType.POSTGRESQL || type == DatabaseType.ORACLE ? type : DatabaseType.GENERIC;
        List<Source> sources=SqlCompletionScope.sources(QueryEditSupport.tokenize(sql, type), caret, identifierRules);
        if(!qualifier.isBlank()) {
            String last=qualifier.substring(qualifier.lastIndexOf('.')+1).replace("`","").replace("\"","").replace("[","").replace("]","");
            sources=sources.stream().filter(source->source.alias().equalsIgnoreCase(last)||source.table().equalsIgnoreCase(last)).toList();
            if(sources.isEmpty()&&knownTables.stream().anyMatch(name->name.equalsIgnoreCase(qualifier)||name.equalsIgnoreCase(last)||name.toLowerCase(Locale.ROOT).endsWith("."+last.toLowerCase(Locale.ROOT)))) {
                List<Token> tokens=QueryEditSupport.tokenize(qualifier);List<Token> parts=new ArrayList<>();
                for(Token token:tokens)if(token.name())parts.add(token);
                if(!parts.isEmpty())sources=List.of(new Source(parts,null,null));
            }
        }
        boolean explicit=!qualifier.isBlank();List<Suggestion> result=new ArrayList<>();Set<String> labels=new LinkedHashSet<>();
        for(Source source:sources)for(String column:source.projected() == null ? catalogColumns(source,database).stream().map(CatalogColumn::name).toList() : source.projected()){
            String prefix=source.alias().isBlank()?(sources.size()>1?source.table():""):source.alias();
            String insertion=explicit||prefix.isBlank()?column:prefix+"."+column;
            String label=explicit||prefix.isBlank()?column:column+"  ·  "+source.table()+" ("+prefix+")";
            if(labels.add(label))result.add(new Suggestion(label,insertion,column,source.table(),prefix));
        }
        return List.copyOf(result);
    }
    List<CatalogColumn> catalogColumns(Source source,String database)throws SQLException {
        synchronized(session.connection()) {
            DatabaseMetaData metadata=session.connection().getMetaData();DatabaseType type=session.profile().type();
            String quoteString=metadata.getIdentifierQuoteString();if(quoteString!=null&&!quoteString.isBlank())quote=quoteString.trim();
            List<String> parts=new ArrayList<>();for(Token token:source.parts()) {
                String value=token.value();
                if(!token.identifier()){if(metadata.storesUpperCaseIdentifiers())value=value.toUpperCase(Locale.ROOT);else if(metadata.storesLowerCaseIdentifiers())value=value.toLowerCase(Locale.ROOT);}
                parts.add(value);
            }
            String table=parts.get(parts.size()-1),catalog=session.connection().getCatalog(),schema=null;
            if(type==DatabaseType.MYSQL||type==DatabaseType.MARIADB)catalog=parts.size()>1?parts.get(parts.size()-2):database.isBlank()?catalog:database;
            else if(type!=DatabaseType.SQLITE) {
                schema=parts.size()>1?parts.get(parts.size()-2):session.connection().getSchema();
                if (parts.size() > 2) catalog = parts.get(parts.size() - 3);
                else if (type == DatabaseType.SQLSERVER && !database.isBlank()) catalog = database;
            }
            String key=Objects.toString(catalog,"")+"\0"+Objects.toString(schema,"")+"\0"+table;
            long now=System.nanoTime();
            synchronized(this){Cached cached=cache.get(key);if(cached!=null&&now-cached.time()<30_000_000_000L)return cached.columns();}
            String escape=metadata.getSearchStringEscape();
            SortedMap<Integer,CatalogColumn> names=new TreeMap<>();
            try(ResultSet columns=metadata.getColumns(catalog,pattern(schema,escape),pattern(table,escape),"%")) {
                int fallback=0;while(columns.next()){int position=columns.getInt("ORDINAL_POSITION");names.put(position>0?position:++fallback,new CatalogColumn(columns.getString("COLUMN_NAME"),columns.getInt("DATA_TYPE")));}
            }
            List<CatalogColumn> columns=List.copyOf(names.values());
            synchronized(this){cache.put(key,new Cached(now,columns));while(cache.size()>128)cache.remove(cache.keySet().iterator().next());}
            return columns;
        }
    }
    private static String pattern(String value,String escape){if(value==null||escape==null||escape.isEmpty())return value;return value.replace(escape,escape+escape).replace("_",escape+"_").replace("%",escape+"%");}
    public static boolean inCode(String prefix){
        List<Token> tokens=QueryEditSupport.tokenize(prefix);if(tokens.isEmpty())return prefix.isBlank();
        String tail=prefix.substring(tokens.get(tokens.size()-1).end()).stripLeading();return !tail.startsWith("--")&&!tail.startsWith("#");
    }
}
