package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.*;

/** Native ordered-index differences for a table already present on both sides. */
public final class MysqlIndexComparison {
    private MysqlIndexComparison() {}

    public record Difference(String name, MysqlTableDesign.Index source, MysqlTableDesign.Index target, String sql) {}

    public static boolean supports(DatabaseType source, DatabaseType target) {
        return mysql(source) && mysql(target);
    }

    private static boolean mysql(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    public static List<Difference> compare(JdbcSession source, String sourceDatabase, String sourceTable,
                                           JdbcSession target, String targetDatabase, String targetTable)
            throws SQLException {
        if (!supports(source.profile().type(), target.profile().type()))
            throw new IllegalArgumentException("La comparación nativa de índices requiere MySQL o MariaDB.");
        var left = byName(read(source, sourceDatabase, sourceTable));
        var right = byName(read(target, targetDatabase, targetTable));
        var keys = new LinkedHashSet<>(left.keySet());
        keys.addAll(right.keySet());
        var result = new ArrayList<Difference>();
        String table = MysqlTableDesign.quote(targetDatabase) + "." + MysqlTableDesign.quote(targetTable);
        for (String key : keys) {
            var origin = left.get(key);
            var destination = right.get(key);
            if (Objects.equals(origin, destination)) continue;
            String ddl = "";
            if (writable(origin, destination, target.profile().type())) {
                String replace = destination == null ? "" : "DROP INDEX " + MysqlTableDesign.quote(destination.name()) + ", ";
                ddl = "ALTER TABLE " + table + " " + replace + "ADD " + MysqlTableDesign.indexSql(origin, true) + ";";
            }
            result.add(new Difference(origin == null ? destination.name() : origin.name(), origin, destination, ddl));
        }
        return List.copyOf(result);
    }

    private static boolean writable(MysqlTableDesign.Index origin, MysqlTableDesign.Index destination, DatabaseType target) {
        return origin != null && !"PRIMARY".equals(origin.kind()) && origin.unsupported().isBlank()
                && (destination == null || destination.unsupported().isBlank())
                && (target == DatabaseType.MYSQL || !origin.invisible())
                && !origin.comment().contains("\\");
    }

    private static Map<String, MysqlTableDesign.Index> byName(List<MysqlTableDesign.Index> indexes) {
        var result = new LinkedHashMap<String, MysqlTableDesign.Index>();
        for (var index : indexes) result.put(index.name().toLowerCase(Locale.ROOT), index);
        return result;
    }

    private static List<MysqlTableDesign.Index> read(JdbcSession session, String database, String table) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection); var statement = connection.createStatement()) {
                statement.setQueryTimeout(15);
                boolean noBackslash;
                try (var row = statement.executeQuery("SELECT @@SESSION.sql_mode")) {
                    noBackslash = row.next() && Arrays.asList(row.getString(1).split(",")).contains("NO_BACKSLASH_ESCAPES");
                }
                String definition = MysqlTableDesign.ddl(connection, database, table);
                return MysqlTableDesign.readIndexes(connection, database, table, definition, noBackslash);
            }
        }
    }
}
