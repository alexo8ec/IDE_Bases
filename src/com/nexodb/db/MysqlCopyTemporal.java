package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reads the native temporal clauses that JDBC column metadata cannot fully represent. */
record MysqlCopyTemporal(String type, String defaultSql, String onUpdate) {
    private static final Pattern TYPE = Pattern.compile("(?i)^(?:DATETIME|TIMESTAMP|DATE|TIME)(?:\\([0-6]\\))?(?=\\s|$)");
    private static final Pattern SIMPLE_DEFAULT = Pattern.compile(
            "(?i)^(?:NULL|0|'[0-9: .+-]+'|(?:CURRENT_TIMESTAMP|NOW|LOCALTIME|LOCALTIMESTAMP)(?:\\([0-6]?\\))?|(?:CURRENT_DATE|CURDATE)(?:\\(\\))?)$");
    private static final Pattern LEGACY_DATE = Pattern.compile("^'(?:0000-\\d{2}-\\d{2}|\\d{4}-(?:00-\\d{2}|\\d{2}-00))(?: [0-9:.]+)?'$");

    static boolean supports(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    static Map<String, MysqlCopyTemporal> read(JdbcSession source, SchemaItem table, JdbcSession target,
                                                List<TableCopyService.ColumnDef> columns) throws SQLException {
        if (!supports(source.profile().type()) || !supports(target.profile().type())
                || columns.stream().noneMatch(column -> column.typeName() != null && TYPE.matcher(column.typeName()).find())) return Map.of();
        Connection connection = source.connection();
        boolean noBackslash = Arrays.asList(sqlMode(connection).split(",")).contains("NO_BACKSLASH_ESCAPES");
        String ddl = MysqlTableDesign.ddl(connection, TableCopyService.copyNamespace(source.profile().type(), table), table.name());
        Map<String, MysqlCopyTemporal> temporal = new HashMap<>();
        MysqlTableDesign.columnDefinitions(ddl, noBackslash).forEach((name, definition) -> {
            var type = TYPE.matcher(definition);
            if (!type.find()) return;
            String rawDefault = MysqlTableDesign.defaultExpression(definition, noBackslash);
            temporal.put(name, new MysqlCopyTemporal(type.group(), rawDefault,
                    MysqlTableDesign.timestampUpdateExpression(definition, noBackslash)));
        });
        return temporal;
    }

    String portableDefault() {
        return defaultSql.isBlank() || SIMPLE_DEFAULT.matcher(defaultSql).matches() ? defaultSql : null;
    }

    boolean legacyDate() {
        return LEGACY_DATE.matcher(defaultSql).matches() || "0".equals(defaultSql)
                && !type.equalsIgnoreCase("TIME") && !type.regionMatches(true, 0, "TIME(", 0, 5);
    }

    private static String sqlMode(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT @@SESSION.sql_mode")) {
            if (!rows.next()) throw new SQLException("No se pudo leer el modo SQL de la sesión MySQL.");
            return rows.getString(1);
        }
    }

    static void matchTimeZone(Connection original, Connection auxiliary) throws SQLException {
        String zone;
        try (var statement = original.createStatement();
             var rows = statement.executeQuery("SELECT @@SESSION.time_zone")) {
            if (!rows.next()) throw new SQLException("No se pudo leer la zona horaria de la sesión MySQL.");
            zone = rows.getString(1);
        }
        try (var statement = auxiliary.prepareStatement("SET SESSION time_zone = ?")) {
            statement.setString(1, zone);
            statement.execute();
        }
    }

    /** Call on the dedicated destination for this copy. Its SQL mode ends when the session closes. */
    static void allowLegacyDates(Connection original, Connection connection) throws SQLException {
        String mode = sqlMode(original);
        // TRADITIONAL is a shorthand. Its component modes are already expanded in @@sql_mode.
        var legacyModes = Set.of("NO_ZERO_DATE", "NO_ZERO_IN_DATE", "TRADITIONAL");
        String allowed = Arrays.stream(mode.split(","))
                .filter(item -> !legacyModes.contains(item))
                .collect(Collectors.joining(","));
        try (var statement = connection.prepareStatement("SET SESSION sql_mode = ?")) {
            statement.setString(1, allowed);
            statement.execute();
        }
    }
}
