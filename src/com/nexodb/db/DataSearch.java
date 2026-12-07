package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import static com.nexodb.util.I18n.tr;

/** SQLyog-style words, quoted phrases, OR and exclusions, emitted as bound LIKE conditions. */
public final class DataSearch {
    public record Condition(String sql,List<String> parameters){}
    private record Term(String value,boolean excluded){}
    private DataSearch(){}

    @FunctionalInterface
    public interface ReadAction<T> {
        T read(JdbcSession session) throws Exception;
    }

    /** Keep search off the editor transaction while preserving its effective database identity. */
    public static <T> T inReadSession(JdbcSession origin, SqlTransferControl control, ReadAction<T> read) throws Exception {
        control.check();
        var expected = identity(origin);
        try (var sibling = origin.openAuxiliary(true); var pin = ManagedConnection.pin(sibling.connection())) {
            control.check();
            if (!expected.equals(identity(sibling))) {
                throw new SQLException(tr("La búsqueda auxiliar usa otra cuenta o rol de base de datos."), "42501");
            }
            T result = read.read(sibling);
            control.check();
            if (!expected.equals(identity(origin))) {
                throw new SQLException(tr("La cuenta o el rol cambió durante la búsqueda."), "42501");
            }
            return result;
        }
    }

    private static List<String> identity(JdbcSession session) throws SQLException {
        if (session.queryInProgress()) {
            throw new SQLException(tr("Espera a que termine la consulta activa antes de buscar."), "HY010");
        }
        var connection = session.connection();
        var type = session.profile().type();
        String sql = switch (type) {
            case POSTGRESQL -> "SELECT pg_catalog.current_database(), current_user, session_user";
            case SQLSERVER -> "SELECT DB_NAME(), USER_NAME(), SUSER_SNAME()";
            case MYSQL, MARIADB -> type == DatabaseType.MARIADB || connection.getMetaData().getDatabaseMajorVersion() >= 8
                    ? "SELECT DATABASE(), CURRENT_USER(), CURRENT_ROLE()" : "SELECT DATABASE(), CURRENT_USER()";
            case ORACLE -> """
                    SELECT SYS_CONTEXT('USERENV', 'CON_NAME'), SYS_CONTEXT('USERENV', 'SESSION_USER'),
                           SYS_CONTEXT('USERENV', 'CURRENT_USER')
                    FROM DUAL
                    """;
            case H2 -> "SELECT CURRENT_USER";
            case SQLITE -> null;
            default -> throw new SQLException(tr("Este motor no admite la búsqueda en una conexión auxiliar."));
        };
        if (sql == null) return List.of();
        var identity = new ArrayList<String>();
        synchronized (connection) {
            try (var statement = connection.prepareStatement(sql)) {
                statement.setQueryTimeout(5);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new SQLException(tr("No se pudo identificar el usuario activo."));
                    for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++) {
                        identity.add(rows.getString(column));
                    }
                }
            }
            if (type == DatabaseType.ORACLE) {
                try (var statement = connection.prepareStatement("SELECT ROLE FROM SESSION_ROLES ORDER BY ROLE")) {
                    statement.setQueryTimeout(5);
                    try (var roles = statement.executeQuery()) {
                        while (roles.next()) identity.add(roles.getString(1));
                    }
                }
            }
        }
        return identity;
    }
    public static Condition condition(DatabaseType type,String quote,List<String> columns,String search){
        List<List<Term>> groups=new ArrayList<>();List<Term> group=new ArrayList<>();groups.add(group);
        var matcher=java.util.regex.Pattern.compile("(-?)\"([^\"]+)\"|([^\\s]+)").matcher(search);
        while(matcher.find()){String word=matcher.group(2)!=null?matcher.group(2):matcher.group(3);if(word.equalsIgnoreCase("OR")){if(!group.isEmpty()){group=new ArrayList<>();groups.add(group);}continue;}if(word.equalsIgnoreCase("AND"))continue;boolean excluded="-".equals(matcher.group(1))||word.startsWith("-");if(word.startsWith("-"))word=word.substring(1);if(!word.isBlank())group.add(new Term(word,excluded));}
        if(columns.isEmpty()||groups.stream().allMatch(List::isEmpty))throw new IllegalArgumentException("Introduce texto y selecciona al menos una columna.");List<String> parameters=new ArrayList<>(),ors=new ArrayList<>();
        for(List<Term> terms:groups){List<String> ands=new ArrayList<>();for(Term term:terms){List<String> likes=new ArrayList<>();for(String column:columns){String identifier=VisualQuery.quote(column,quote);String cast=switch(type){case MYSQL,MARIADB->"CAST("+identifier+" AS CHAR)";case SQLSERVER->"CAST("+identifier+" AS NVARCHAR(MAX))";case POSTGRESQL,SQLITE->"CAST("+identifier+" AS TEXT)";default->"CAST("+identifier+" AS VARCHAR(4000))";};likes.add("COALESCE("+cast+", '') LIKE ? ESCAPE '!'");parameters.add("%"+term.value().replace("!","!!").replace("%","!%").replace("_","!_")+"%");}ands.add((term.excluded()?"NOT ":"")+"("+String.join(" OR ",likes)+")");}if(!ands.isEmpty())ors.add("("+String.join(" AND ",ands)+")");}
        return new Condition(String.join(" OR ",ors),List.copyOf(parameters));
    }
    public static String literal(DatabaseType type, String value) {
        if (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
            return "CONVERT(X'" + HexFormat.of().formatHex(value.getBytes(StandardCharsets.UTF_8)) + "' USING utf8mb4)";
        }
        String quoted = value.replace("'", "''");
        return switch (type) {
            case POSTGRESQL -> "E'" + quoted.replace("\\", "\\\\") + "'";
            case SQLSERVER -> "N'" + quoted + "'";
            default -> "'" + quoted + "'";
        };
    }
    public static String inline(DatabaseType type,Condition condition){String sql=condition.sql();List<SqlScriptTools.Token> placeholders=SqlScriptTools.tokens(sql).stream().filter(t->t.text().equals("?")&&sql.charAt(t.start())=='?').toList();if(placeholders.size()!=condition.parameters().size())throw new IllegalArgumentException("Invalid search placeholders");StringBuilder result=new StringBuilder(sql);for(int i=placeholders.size()-1;i>=0;i--){var token=placeholders.get(i);result.replace(token.start(),token.end(),literal(type,condition.parameters().get(i)));}return result.toString();}
}
