package com.nexodb.db;

import com.nexodb.db.SqlCompletionScope.Source;
import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Resolves local SQL Server names and evaluates column permissions in their owning databases. */
final class SqlServerColumnCatalog implements SqlColumnCatalog {
    private static final int MAX_COMPLETION_RELATIONS = 64;
    static final int MAX_COLUMN_LOOKUPS = 128;
    private static final String PERMANENT_COLUMNS = """
            WITH column_permissions AS (
                SELECT r.ordinal, c.name, c.system_type_id, c.column_id, c.is_computed, c.is_identity, p.allowed,
                       MIN(CASE WHEN @access = N'CTE_UPDATE' THEN COALESCE(p.allowed, 0) ELSE 1 END)
                           OVER (PARTITION BY r.ordinal) AS scope_allowed
                FROM (VALUES %s) r(ordinal, reference)
                JOIN sys.objects o ON o.object_id = OBJECT_ID(r.reference)
                JOIN sys.columns c ON c.object_id = o.object_id
                JOIN sys.schemas s ON s.schema_id = o.schema_id
                CROSS APPLY (VALUES (CASE WHEN @access = N'INSERT' THEN
                              HAS_PERMS_BY_NAME(QUOTENAME(s.name) + N'.' + QUOTENAME(o.name), N'OBJECT', @access)
                            ELSE HAS_PERMS_BY_NAME(QUOTENAME(s.name) + N'.' + QUOTENAME(o.name), N'OBJECT',
                              CASE WHEN @access = N'CTE_UPDATE' THEN N'UPDATE' ELSE @access END,
                              QUOTENAME(c.name), N'COLUMN') END)) p(allowed)
                WHERE o.type IN ('U', 'V', 'ET', 'S')
            )
            SELECT ordinal, CASE WHEN allowed = 1 AND scope_allowed = 1 THEN name END,
                            CASE WHEN allowed = 1 AND scope_allowed = 1 THEN system_type_id END
            FROM column_permissions
            WHERE @access = N'SELECT' OR (is_computed = 0 AND is_identity = 0 AND system_type_id <> 189)
            ORDER BY ordinal, column_id
            """;
    private static final String TEMPORARY_COLUMNS = """
            SELECT r.ordinal, c.name, c.system_type_id
            FROM (VALUES %s) r(ordinal, reference)
            JOIN tempdb.sys.columns c ON c.object_id = OBJECT_ID(r.reference, N'U')
            WHERE @access = N'SELECT' OR (c.is_computed = 0 AND c.is_identity = 0 AND c.system_type_id <> 189)
            ORDER BY r.ordinal, c.column_id
            """;
    private static final String COLUMN_MATCHES = """
            SELECT r.ordinal, CASE WHEN r.projected_name IS NULL THEN c.name
                        WHEN r.column_name COLLATE DATABASE_DEFAULT = r.projected_name COLLATE DATABASE_DEFAULT
                        THEN r.projected_name END
            FROM (VALUES %s) r(ordinal, reference, column_name, projected_name)
            LEFT JOIN %s sys_object ON sys_object.object_id = OBJECT_ID(r.reference)
            LEFT JOIN %s c ON c.object_id = sys_object.object_id AND c.name = r.column_name
            WHERE r.projected_name IS NOT NULL OR sys_object.type IN ('U', 'V', 'ET', 'S')
            """;

    private record Scope(String database, boolean temporary) {}
    private record Relation(Scope scope, String reference) {}
    private record Lookup(Source source, String reference) {}
    private record NameLookup(ColumnLookup key, String reference) {}
    record ColumnLookup(Source source, String name, String projectedName) {
        ColumnLookup(Source source, String name) { this(source, name, null); }
        static ColumnLookup projected(String name, String output) { return new ColumnLookup(null, name, output); }
    }
    // A returned row with a null name proves absence. An omitted lookup leaves the source unknown.
    record ColumnMatch(String name) {}
    private final JdbcSession session;
    private final boolean ownsTemporaryTables;

    SqlServerColumnCatalog(JdbcSession session, boolean ownsTemporaryTables) {
        this.session = session;
        this.ownsTemporaryTables = ownsTemporaryTables;
    }

    @Override public Columns columns(Source source, Access access, String database) throws SQLException {
        return read(List.of(source), access, database).getOrDefault(source, Columns.UNKNOWN);
    }

    static Map<Source, Columns> forCompletion(JdbcSession session, List<Source> sources, String database, Access access)
            throws SQLException {
        if (session.queryInProgress() || Thread.currentThread().isInterrupted()) return Map.of();
        var relations = sources.stream().filter(source -> source.projection() == null)
                .distinct().limit(MAX_COMPLETION_RELATIONS).toList();
        if (relations.isEmpty()) return Map.of();
        synchronized (session.connection()) {
            if (Thread.currentThread().isInterrupted() || !session.getAutoCommit()) return Map.of();
            return new SqlServerColumnCatalog(session, true).read(relations, access, database);
        }
    }

    Map<ColumnLookup, ColumnMatch> matchColumns(List<ColumnLookup> columns, String selectedDatabase) throws SQLException {
        if (columns.isEmpty() || session.queryInProgress() || Thread.currentThread().isInterrupted()) return Map.of();
        synchronized (session.connection()) {
            if (Thread.currentThread().isInterrupted() || !session.getAutoCommit()) return Map.of();
            String current = session.connection().getCatalog();
            String database = selectedDatabase == null || selectedDatabase.isBlank() ? current : selectedDatabase;
            var groups = new LinkedHashMap<Scope, List<NameLookup>>();
            for (var column : columns.stream().distinct().limit(MAX_COLUMN_LOOKUPS).toList()) {
                if (!valid(column.name())) continue;
                Relation relation;
                if (column.projectedName() != null) {
                    if (!valid(column.projectedName()) || !valid(database)) continue;
                    relation = new Relation(new Scope(database, false), null);
                } else {
                    relation = relation(column.source(), current, selectedDatabase);
                }
                if (relation == null) continue;
                groups.computeIfAbsent(relation.scope(), ignored -> new ArrayList<>()).add(new NameLookup(column, relation.reference()));
            }
            var result = new HashMap<ColumnLookup, ColumnMatch>();
            for (var group : groups.entrySet()) {
                if (Thread.currentThread().isInterrupted()) return Map.of();
                try {
                    result.putAll(matchGroup(group.getKey(), group.getValue()));
                } catch (SQLException unavailable) {
                    // Missing metadata for one database leaves only the corresponding lookups unverified.
                }
            }
            return result;
        }
    }

    private Map<ColumnLookup, ColumnMatch> matchGroup(Scope scope, List<NameLookup> lookups) throws SQLException {
        var values = new ArrayList<String>();
        var declarations = new ArrayList<String>();
        for (int i = 0; i < lookups.size(); i++) {
            values.add("(" + i + ", @table" + i + ", @column" + i + ", @projected" + i + ")");
            declarations.add("@table" + i + " nvarchar(520)");
            declarations.add("@column" + i + " nvarchar(128)");
            declarations.add("@projected" + i + " nvarchar(128)");
        }
        String schema = scope.temporary() ? "tempdb.sys." : "sys.";
        String sql = COLUMN_MATCHES.formatted(String.join(", ", values), schema + "objects", schema + "columns");
        try (var stmt = prepareCatalogQuery(scope, declarations, sql)) {
            int parameter = 3;
            for (var lookup : lookups) {
                stmt.setNString(parameter++, lookup.reference());
                stmt.setNString(parameter++, lookup.key().name());
                stmt.setNString(parameter++, lookup.key().projectedName());
            }
            try (var rows = stmt.executeQuery()) {
                var matches = new HashMap<ColumnLookup, ColumnMatch>();
                while (rows.next()) matches.put(lookups.get(rows.getInt(1)).key(), new ColumnMatch(rows.getString(2)));
                return matches;
            }
        }
    }

    private Relation relation(Source source, String current, String selectedDatabase) {
        var parts = source.parts();
        if (parts.isEmpty() || parts.size() > 3 || parts.stream().anyMatch(part -> !valid(part.value()))) return null;
        String name = source.table();
        boolean temporary = name.startsWith("#");
        if (temporary && (!ownsTemporaryTables || parts.size() != 1 || name.startsWith("##"))) return null;
        String fallback = selectedDatabase == null || selectedDatabase.isBlank() ? current : selectedDatabase;
        String database = temporary ? current : parts.size() == 3 ? parts.get(0).value() : fallback;
        if (!valid(database)) return null;
        String reference = temporary ? "tempdb.." + quote(name) : parts.size() == 1 ? quote(name)
                : quote(parts.get(parts.size() - 2).value()) + "." + quote(name);
        return new Relation(new Scope(database, temporary), reference);
    }

    private Map<Source, Columns> read(List<Source> sources, Access access, String selectedDatabase) throws SQLException {
        synchronized (session.connection()) {
            String current = session.connection().getCatalog();
            var groups = new LinkedHashMap<Scope, List<Lookup>>();
            for (Source source : sources) {
                var relation = relation(source, current, selectedDatabase);
                if (relation != null) groups.computeIfAbsent(relation.scope(), scope -> new ArrayList<>())
                        .add(new Lookup(source, relation.reference()));
            }
            var result = new HashMap<Source, Columns>();
            for (var group : groups.entrySet()) {
                if (Thread.currentThread().isInterrupted()) return Map.of();
                try {
                    result.putAll(readGroup(group.getKey(), group.getValue(), access));
                } catch (SQLException unavailable) {
                    // An inaccessible database cannot establish column names. Preserve the other groups.
                }
            }
            return result;
        }
    }

    private Map<Source, Columns> readGroup(Scope scope, List<Lookup> lookups, Access access) throws SQLException {
        var values = new ArrayList<String>();
        var declarations = new ArrayList<String>();
        declarations.add("@access nvarchar(10)");
        for (int i = 0; i < lookups.size(); i++) {
            String parameter = "@name" + i;
            values.add("(" + i + ", " + parameter + ")");
            declarations.add(parameter + " nvarchar(520)");
        }
        String sql = (scope.temporary() ? TEMPORARY_COLUMNS : PERMANENT_COLUMNS).formatted(String.join(", ", values));
        try (var stmt = prepareCatalogQuery(scope, declarations, sql)) {
            int parameter = 3;
            stmt.setNString(parameter++, access.name());
            for (var lookup : lookups) stmt.setNString(parameter++, lookup.reference());
            try (var rows = stmt.executeQuery()) {
                var visible = new HashMap<Source, List<SqlColumnCompletion.CatalogColumn>>();
                var restricted = new HashSet<Source>();
                while (rows.next()) {
                    var source = lookups.get(rows.getInt(1)).source();
                    String name = rows.getString(2);
                    if (name == null) restricted.add(source);
                    else visible.computeIfAbsent(source, ignored -> new ArrayList<>())
                            .add(new SqlColumnCompletion.CatalogColumn(name, jdbcType(rows.getInt(3))));
                }
                var catalogs = new HashMap<Source, Columns>();
                visible.forEach((source, columns) -> catalogs.put(source, new Columns(List.copyOf(columns), !restricted.contains(source))));
                return catalogs;
            }
        }
    }

    private java.sql.PreparedStatement prepareCatalogQuery(Scope scope, List<String> declarations, String sql) throws SQLException {
        return prepareCatalogQuery(session, scope.database(), declarations, sql);
    }

    static java.sql.PreparedStatement prepareCatalogQuery(JdbcSession session, String database,
                                                         List<String> declarations, String sql) throws SQLException {
        // Quote the database. Send the bounded metadata statement and every name as bound parameters.
        String call = "EXEC " + quote(database) + ".sys.sp_executesql ?, ?" + ", ?".repeat(declarations.size());
        var stmt = session.connection().prepareStatement(call);
        try {
            stmt.setQueryTimeout(5);
            stmt.setNString(1, sql);
            stmt.setNString(2, String.join(", ", declarations));
            return stmt;
        } catch (SQLException failure) {
            try { stmt.close(); } catch (SQLException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static boolean valid(String name) {
        return name != null && !name.isBlank() && name.length() <= 128 && name.indexOf('\0') < 0;
    }

    private static String quote(String name) { return JdbcDatabaseContext.quote(name, DatabaseType.SQLSERVER); }

    private static int jdbcType(int systemType) {
        return switch (systemType) {
            case 48 -> Types.TINYINT;
            case 52 -> Types.SMALLINT;
            case 56 -> Types.INTEGER;
            case 59 -> Types.REAL;
            case 60, 106, 122 -> Types.DECIMAL;
            case 62 -> Types.DOUBLE;
            case 104 -> Types.BIT;
            case 108 -> Types.NUMERIC;
            case 127 -> Types.BIGINT;
            default -> Types.OTHER;
        };
    }
}
