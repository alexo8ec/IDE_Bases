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

    public static List<String> cteNames(String sql, int caret) {
        return cteNames(sql, caret, DatabaseType.GENERIC);
    }

    public static List<String> cteNames(String sql, int caret, DatabaseType type) {
        return SqlCompletionScope.cteNames(sql, caret, type);
    }

    public List<String> columns(String sql,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        return suggestions(sql,qualifier,database,knownTables).stream().map(Suggestion::column).distinct().toList();
    }
    public List<Suggestion> suggestions(String sql,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        return suggestions(sql, -1, qualifier, database, knownTables);
    }

    public List<Suggestion> suggestions(String sql,int caret,String qualifier,String database,Collection<String> knownTables)throws SQLException {
        if(session==null||!session.isOpen())return List.of();
        DatabaseType type = session.profile().type();
        var tokens = QueryEditSupport.tokenize(sql, type);
        var blocks = SqlCompletionScope.visibleBlocks(tokens, caret, type);
        var block = blocks.get(0);
        boolean explicit = !qualifier.isBlank();
        boolean ordering = SqlCompletionScope.inOrderBy(tokens, block, caret);
        boolean orderBySetOutput = ordering && block.setOutput() != null;
        List<Source> sources = orderBySetOutput ? List.of()
                : explicit ? qualifiedSources(blocks, qualifier, type, knownTables) : visibleSources(blocks, type);
        Set<Source> local = new HashSet<>(block.sources());
        List<Suggestion> result = new ArrayList<>();
        Set<String> labels = new LinkedHashSet<>();
        if (!explicit && ordering && (!block.setOperation() || orderBySetOutput)) {
            var columns = orderBySetOutput ? block.setOutput().names()
                    : SqlCompletionScope.projection(tokens, block.start(), block.end(), type).names();
            Map<String, Integer> appearances = new HashMap<>();
            for (Token column : columns) appearances.merge(SqlCompletionScope.identifierKey(column, type), 1, Integer::sum);
            for (Token column : columns) {
                String output = SqlCompletionScope.outputName(column, type);
                if (appearances.get(SqlCompletionScope.identifierKey(column, type)) == 1 && labels.add(output))
                    result.add(new Suggestion(output, column.identifier() ? identifier(output) : output, output, "", ""));
            }
        }
        for (Source source : sources) {
            if (Thread.currentThread().isInterrupted()) return List.of();
            List<String> columns;
            try {
                columns = source.projection() == null
                        ? catalogColumns(source, database).stream().map(CatalogColumn::name).toList()
                        : source.projected(type);
            } catch (SQLException unavailable) {
                continue;
            }
            String prefix = source.alias().isBlank() && sources.size() == 1 && local.contains(source) ? "" : source.qualifier().value();
            String qualifierSql = source.qualifier().identifier() ? identifier(prefix) : prefix;
            for (String column : columns) {
                String insertion = explicit || prefix.isBlank() ? column : qualifierSql + "." + column;
                String label = explicit || prefix.isBlank() ? column : column + "  ·  " + source.table() + " (" + prefix + ")";
                if (labels.add(label)) result.add(new Suggestion(label, insertion, column, source.table(), prefix));
            }
        }
        return List.copyOf(result);
    }

    private static List<Source> visibleSources(List<SqlCompletionScope.Block> blocks, DatabaseType type) {
        List<Source> sources = new ArrayList<>();
        Set<String> shadowed = new HashSet<>();
        for (var block : blocks) {
            for (Source source : block.sources()) {
                if (!shadowed.contains(SqlCompletionScope.identifierKey(source.qualifier(), type))) sources.add(source);
            }
            for (Source source : block.sources()) shadowed.add(SqlCompletionScope.identifierKey(source.qualifier(), type));
        }
        return sources;
    }

    private static List<Source> qualifiedSources(List<SqlCompletionScope.Block> blocks, String qualifier,
                                                 DatabaseType type, Collection<String> knownTables) {
        List<Token> parts = new ArrayList<>();
        for (Token token : QueryEditSupport.tokenize(qualifier, type)) {
            if (token.name()) parts.add(token);
            else if (!token.keyword(".")) return List.of();
        }
        if (parts.isEmpty()) return List.of();
        String last = parts.get(parts.size() - 1).value();
        boolean hiddenTable = false;
        for (var block : blocks) {
            List<Source> matching = block.sources().stream()
                    .filter(source -> SqlCompletionScope.matches(source, parts, type)).toList();
            if (!matching.isEmpty()) return matching.size() == 1 ? matching : List.of();
            hiddenTable |= block.sources().stream().anyMatch(source -> source.table().equalsIgnoreCase(last));
        }
        if (hiddenTable || knownTables.stream().noneMatch(name -> name.equalsIgnoreCase(qualifier)
                || name.equalsIgnoreCase(last) || name.toLowerCase(Locale.ROOT).endsWith("." + last.toLowerCase(Locale.ROOT)))) {
            return List.of();
        }
        return List.of(new Source(List.copyOf(parts), null, null));
    }

    public boolean needsCaseQuoting(String name) {
        return switch (session.profile().type()) {
            case POSTGRESQL -> !name.equals(name.toLowerCase(Locale.ROOT));
            case ORACLE -> !name.equals(name.toUpperCase(Locale.ROOT));
            default -> false;
        };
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
