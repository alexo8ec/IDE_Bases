package com.nexodb.db;

import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Checks effective column permissions using the session that owns the query and its temporary tables. */
final class MysqlColumnCatalog implements SqlColumnCatalog {
    private static final int MAX_COMPLETION_TABLES = 32;
    private static final int MAX_DEFINITION_LENGTH = 256_000;
    private static final Pattern TEMPORARY = Pattern.compile("(?i)^CREATE\\s+TEMPORARY\\s+TABLE\\b");
    private static final Pattern TABLE = Pattern.compile("(?i)^CREATE\\s+(?:TEMPORARY\\s+)?TABLE\\b");

    record Context(String database, String user, String roles, long connectionId, String mode, boolean quoteDefinition) {}
    record Field(String name, String privileges, boolean generated) {
        boolean allowed(Access access) {
            return (access == Access.SELECT || !generated) && hasPrivilege(access);
        }

        boolean hasPrivilege(Access access) {
            for (String privilege : privileges.split(",")) if (privilege.strip().equalsIgnoreCase(access.name())) return true;
            return false;
        }
    }

    private final JdbcSession session;
    private final Context context;

    MysqlColumnCatalog(JdbcSession session, Context context) {
        this.session = session;
        this.context = context;
    }

    static boolean supports(DatabaseType type) { return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB; }

    static Context context(JdbcSession session) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            boolean roles = session.effectiveType() == DatabaseType.MARIADB || connection.getMetaData().getDatabaseMajorVersion() >= 8;
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(3);
                try (var rows = statement.executeQuery("SELECT DATABASE(), CURRENT_USER(), " + (roles ? "CURRENT_ROLE()" : "NULL")
                        + ", CONNECTION_ID(), @@SESSION.sql_mode, @@SESSION.sql_quote_show_create")) {
                    if (!rows.next()) throw new SQLException("No se pudo comprobar el contexto del catálogo.");
                    return new Context(Objects.toString(rows.getString(1), ""), rows.getString(2), rows.getString(3),
                            rows.getLong(4), rows.getString(5), rows.getBoolean(6));
                }
            }
        }
    }

    static Map<Source, Columns> forCompletion(JdbcSession session, List<Source> sources, Access access) throws SQLException {
        if (session.queryInProgress() || !session.getAutoCommit()) return Map.of();
        var reader = new MysqlColumnCatalog(session, null);
        var tables = new HashMap<String, Columns>();
        var result = new HashMap<Source, Columns>();
        for (var source : sources) {
            if (Thread.currentThread().isInterrupted()) return Map.of();
            if (source.projection() != null) continue;
            String reference = reference(source, "");
            if (reference == null) continue;
            var columns = tables.get(reference);
            if (columns == null && tables.size() < MAX_COMPLETION_TABLES) {
                columns = reader.read(reference, access);
                tables.put(reference, columns);
            }
            if (columns != null) result.put(source, columns);
        }
        return result;
    }

    @Override public Columns columns(Source source, Access access, String database) throws SQLException {
        String reference = reference(source, database);
        return reference == null ? Columns.UNKNOWN : read(reference, access);
    }

    private Columns read(String reference, Access access) throws SQLException {
        if (session.queryInProgress() || Thread.currentThread().isInterrupted()) return Columns.UNKNOWN;
        synchronized (session.connection()) {
            if (Thread.currentThread().isInterrupted() || !session.getAutoCommit()) return Columns.UNKNOWN;
            try (var statement = session.connection().createStatement()) {
                statement.setQueryTimeout(3);
                // MySQL 8.4 SHOW FULL COLUMNS can report a permanent homonym instead of a local temporary table.
                String definition = session.effectiveType() == DatabaseType.MYSQL ? definition(statement, reference) : null;
                if (definition != null && TEMPORARY.matcher(definition).find()) {
                    return temporaryColumns(statement, definition, access);
                }
                List<Field> fields = readFields(statement, reference);
                List<Field> visible = fields.stream().filter(field -> field.allowed(access)).toList();
                if (definition == null && (visible.isEmpty() || context != null && context.quoteDefinition() && visible.size() == fields.size())) {
                    definition = definition(statement, reference);
                }
                boolean temporary = definition != null && TEMPORARY.matcher(definition).find();
                if (temporary) visible = fields.stream().filter(field -> access == Access.SELECT || !field.generated()).toList();
                if (visible.isEmpty()) return Columns.UNKNOWN;
                boolean complete = context != null && context.quoteDefinition() && completeDefinition(definition, visible);
                var result = visible.stream().map(field -> new SqlColumnCompletion.CatalogColumn(field.name(), Types.OTHER)).toList();
                return new Columns(result, complete);
            } catch (SQLException unavailable) {
                return Columns.UNKNOWN;
            }
        }
    }

    static List<Field> readFields(Statement statement, String reference) throws SQLException {
        var fields = new ArrayList<Field>();
        try (var rows = statement.executeQuery("SHOW FULL COLUMNS FROM " + reference)) {
            while (rows.next()) {
                String extra = Objects.toString(rows.getString("Extra"), "").toUpperCase(Locale.ROOT);
                boolean generated = extra.contains("VIRTUAL GENERATED") || extra.contains("STORED GENERATED")
                        || extra.contains("PERSISTENT GENERATED");
                fields.add(new Field(rows.getString("Field"), Objects.toString(rows.getString("Privileges"), ""), generated));
            }
        }
        return fields;
    }

    private static String definition(Statement statement, String reference) {
        try (var rows = statement.executeQuery("SHOW CREATE TABLE " + reference)) {
            if (rows.next()) {
                String result = rows.getString(2);
                if (result != null && result.length() <= MAX_DEFINITION_LENGTH && TABLE.matcher(result).find()) return result;
            }
        } catch (SQLException unavailable) {
            // Keep authorized suggestions when the definition is unavailable.
        }
        return null;
    }

    private boolean completeDefinition(String definition, List<Field> visible) {
        if (definition == null) return false;
        try {
            var declared = declarations(definition, context.mode());
            var names = new HashSet<String>();
            visible.forEach(field -> names.add(field.name()));
            return !declared.isEmpty() && names.equals(declared.keySet());
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }

    private Columns temporaryColumns(Statement statement, String definition, Access access) throws SQLException {
        String mode;
        boolean quoted;
        if (context == null) {
            try (var rows = statement.executeQuery("SELECT @@SESSION.sql_mode, @@SESSION.sql_quote_show_create")) {
                if (!rows.next()) return Columns.UNKNOWN;
                mode = rows.getString(1);
                quoted = rows.getBoolean(2);
            }
        } else {
            mode = context.mode();
            quoted = context.quoteDefinition();
        }
        if (!quoted) return Columns.UNKNOWN;
        try {
            var declared = declarations(definition, mode);
            if (declared.isEmpty()) return Columns.UNKNOWN;
            var visible = new ArrayList<SqlColumnCompletion.CatalogColumn>();
            declared.forEach((name, column) -> {
                boolean generated = QueryEditSupport.tokenize(column, DatabaseType.MYSQL).stream()
                        .anyMatch(token -> token.keyword("GENERATED") || token.keyword("VIRTUAL") || token.keyword("PERSISTENT"));
                if (access == Access.SELECT || !generated) visible.add(new SqlColumnCompletion.CatalogColumn(name, Types.OTHER));
            });
            return new Columns(List.copyOf(visible), visible.size() == declared.size());
        } catch (IllegalArgumentException unsupported) {
            return Columns.UNKNOWN;
        }
    }

    private static Map<String,String> declarations(String definition, String mode) {
        var modes = List.of(Objects.toString(mode, "").split(","));
        return MysqlTableDesign.columnDefinitions(definition, modes.contains("NO_BACKSLASH_ESCAPES"),
                modes.contains("ANSI_QUOTES") ? '"' : '`');
    }

    private static String reference(Source source, String database) {
        var parts = source.parts();
        if (parts.isEmpty() || parts.size() > 2 || !valid(source.table())) return null;
        String schema = parts.size() == 2 ? parts.get(0).value() : database;
        if (schema == null || schema.isEmpty()) return MysqlTableDesign.quote(source.table());
        return valid(schema) ? MysqlTableDesign.quote(schema) + "." + MysqlTableDesign.quote(source.table()) : null;
    }

    private static boolean valid(String identifier) {
        return !identifier.isBlank() && identifier.codePointCount(0, identifier.length()) <= 64 && identifier.indexOf('\0') < 0;
    }
}
