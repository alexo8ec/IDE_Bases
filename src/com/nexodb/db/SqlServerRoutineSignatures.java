package com.nexodb.db;

import com.nexodb.db.SqlRoutineSignatures.Call;
import com.nexodb.db.SqlRoutineSignatures.Parameter;
import com.nexodb.db.SqlRoutineSignatures.Resolution;
import com.nexodb.db.SqlRoutineSignatures.Signature;
import com.nexodb.db.SqlRoutineSignatures.Type;
import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static com.nexodb.util.I18n.tr;

/** Lists local scalar and table-valued functions through qualified catalog views. */
final class SqlServerRoutineSignatures {
    private SqlServerRoutineSignatures() {}

    private record Context(String catalog, String principal, String login) {}
    private record Routine(int id, String schema, String name, boolean tableValued) {}
    private static final class Parameters {
        String result;
        List<String> resultTypeIdentity = List.of();
        final List<Parameter> inputs = new ArrayList<>();

        Parameters(boolean tableValued) { this.result = tableValued ? "TABLE" : ""; }
    }

    static Resolution readInEditorContext(JdbcSession origin, JdbcSession reader, String sql, int caret) throws SQLException {
        Context expected = context(origin);
        if (!expected.equals(context(reader))) throw mismatch();
        Resolution answer = SqlRoutineSignatures.resolve(reader, sql, caret);
        if (!expected.equals(context(origin))) throw mismatch();
        return answer;
    }

    private static Context context(JdbcSession session) throws SQLException {
        var connection = session.connection();
        synchronized (connection) {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT DB_NAME(), USER_NAME(), SUSER_SNAME()")) {
                if (!rows.next()) throw mismatch();
                return new Context(rows.getString(1), rows.getString(2), rows.getString(3));
            }
        }
    }

    private static SQLException mismatch() {
        return new SQLException(tr("La lectura auxiliar no comparte la base o el usuario activo de SQL Server."));
    }

    static Type columnType(JdbcSession session, List<Token> argument, List<SqlCompletionScope.Block> blocks)
            throws SQLException {
        var parts = SqlRoutineSignatures.identifierParts(argument);
        if (parts.isEmpty()) return Type.UNKNOWN;
        var qualifier = parts.subList(0, parts.size() - 1);
        var column = parts.get(parts.size() - 1);
        for (var block : blocks) {
            if (!block.merges().isEmpty() && qualifier.isEmpty()) return Type.UNKNOWN;
            Type known = null;
            boolean matchedSource = false;
            for (var source : block.sources()) {
                if (!qualifier.isEmpty() && !SqlCompletionScope.matches(source, qualifier, DatabaseType.SQLSERVER)) continue;
                matchedSource = true;
                if (source.projection() != null || source.parts().isEmpty() || source.parts().size() > 3) return Type.UNKNOWN;
                Type resolved = describeColumn(session, source.parts(), column.value());
                if (resolved == null) continue;
                if (resolved == Type.UNKNOWN || known != null) return Type.UNKNOWN;
                known = resolved;
            }
            if (known != null) return known;
            if (!qualifier.isEmpty() && matchedSource) return Type.UNKNOWN;
        }
        return Type.UNKNOWN;
    }

    // SQL Server parses this generated projection for metadata with the active user's permissions.
    // Only delimited identifiers from a recognized source enter the projection.
    private static Type describeColumn(JdbcSession session, List<Token> relation, String column) throws SQLException {
        String source = String.join(".", relation.stream().map(part -> quote(part.value())).toList());
        try (var query = session.connection().prepareStatement("""
                SELECT error_number, system_type_name, user_type_database, user_type_schema, user_type_name
                FROM sys.dm_exec_describe_first_result_set(?, NULL, 0)
                """)) {
            query.setNString(1, "SELECT " + quote(column) + " FROM " + source);
            query.setQueryTimeout(5);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return Type.UNKNOWN;
                int error = rows.getInt("error_number");
                if (error == 207) return null; // No column of that name on this source.
                if (error != 0) return Type.UNKNOWN;
                String database = rows.getString("user_type_database");
                String schema = rows.getString("user_type_schema");
                String custom = rows.getString("user_type_name");
                if (database != null && schema != null && custom != null)
                    return new Type(quote(schema) + "." + quote(custom), Types.OTHER, List.of(database, schema, custom));
                String builtin = rows.getString("system_type_name");
                var alias = columnAlias(session, relation, source, column);
                if (alias != null) return alias;
                if (builtin != null) {
                    int jdbc = SqlRoutineSignatures.sqlServerType(builtin.replaceFirst("\\([^()]*\\)$", ""));
                    if (jdbc != Types.OTHER) return new Type(builtin, jdbc);
                }
                return Type.UNKNOWN;
            }
        } catch (SQLException failure) {
            if (failure.getErrorCode() == 207) return null;
            if (failure.getErrorCode() == 229 || failure.getErrorCode() == 230) return Type.UNKNOWN;
            throw failure;
        }
    }

    // The descriptor can expose only the base type of a cross-database projection.
    private static Type columnAlias(JdbcSession session, List<Token> relation, String source, String column)
            throws SQLException {
        var connection = session.connection();
        String database = relation.size() == 3 ? relation.get(0).value() : connection.getCatalog();
        if (database == null || database.isBlank()) return null;
        String catalog = quote(database) + ".sys.";
        try (var query = connection.prepareStatement("""
                SELECT DB_NAME(DB_ID(?)), s.name, t.name
                FROM %1$scolumns c
                JOIN %1$stypes t ON t.user_type_id = c.user_type_id
                JOIN %1$sschemas s ON s.schema_id = t.schema_id
                WHERE c.object_id = OBJECT_ID(?) AND c.name = ?
                  AND (t.is_user_defined = 1 OR t.is_assembly_type = 1)
                """.formatted(catalog))) {
            query.setNString(1, database);
            query.setNString(2, source);
            query.setNString(3, column);
            query.setQueryTimeout(5);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getString(1) == null) return null;
                String schema = rows.getString(2), name = rows.getString(3);
                return new Type(quote(schema) + "." + quote(name), Types.OTHER, List.of(rows.getString(1), schema, name));
            }
        }
    }

    static List<Signature> read(JdbcSession reader, Call call) throws SQLException {
        if (call.schema().isBlank()) return List.of();
        var connection = reader.connection();
        String catalog = call.catalog().isBlank() ? connection.getCatalog() : call.catalog();
        if (catalog == null || catalog.isBlank()) return List.of();
        String system = quote(catalog) + ".sys.";
        var candidates = new LinkedHashMap<Routine, Parameters>();
        try (var query = connection.prepareStatement("""
                SELECT o.object_id, o.name AS function_name, s.name AS function_schema, o.type,
                       p.parameter_id, p.name AS parameter_name, p.max_length, p.precision, p.scale,
                       t.name AS type_name, ts.name AS type_schema, t.is_user_defined, t.is_assembly_type,
                       DB_NAME(DB_ID(?)) AS type_database
                FROM %1$sobjects o
                JOIN %1$sschemas s ON s.schema_id = o.schema_id
                LEFT JOIN %1$sparameters p ON p.object_id = o.object_id
                LEFT JOIN %1$stypes t ON t.user_type_id = p.user_type_id
                LEFT JOIN %1$sschemas ts ON ts.schema_id = t.schema_id
                WHERE s.name = ? AND o.name = ? AND o.type IN ('FN', 'IF', 'TF', 'FS', 'FT')
                ORDER BY o.object_id, p.parameter_id
                """.formatted(system))) {
            query.setNString(1, catalog);
            query.setNString(2, call.schema());
            query.setNString(3, call.function());
            query.setQueryTimeout(5);
            query.setMaxRows(2001);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    if (count == 2000) throw new SQLException(tr("Acota la búsqueda al esquema de la función."));
                    String kind = rows.getString("type").trim();
                    var routine = new Routine(rows.getInt("object_id"), rows.getString("function_schema"),
                            rows.getString("function_name"), "IF".equals(kind) || "TF".equals(kind) || "FT".equals(kind));
                    var parameters = candidates.computeIfAbsent(routine, key -> new Parameters(key.tableValued()));
                    int position = rows.getInt("parameter_id");
                    if (rows.wasNull()) continue;
                    String name = rows.getString("type_name");
                    boolean custom = rows.getBoolean("is_user_defined") || rows.getBoolean("is_assembly_type");
                    String typeSchema = rows.getString("type_schema");
                    String typeDatabase = rows.getString("type_database");
                    var identity = custom && typeDatabase != null && typeSchema != null && name != null
                            ? List.of(typeDatabase, typeSchema, name) : List.<String>of();
                    String declaration = type(name, typeSchema, custom,
                            rows.getInt("max_length"), rows.getInt("precision"), rows.getInt("scale"));
                    if (position == 0) {
                        parameters.result = declaration;
                        parameters.resultTypeIdentity = identity;
                    }
                    else parameters.inputs.add(new Parameter(position, rows.getString("parameter_name"), declaration,
                            custom || name == null ? Types.OTHER : SqlRoutineSignatures.sqlServerType(name),
                            false, false, identity));
                }
            }
        }
        return candidates.entrySet().stream().map(entry -> {
            var routine = entry.getKey();
            var params = entry.getValue();
            String schema = call.catalog().isEmpty() ? routine.schema() : quote(catalog) + "." + quote(routine.schema());
            return new Signature(schema, routine.name(), Integer.toString(routine.id()), params.result, params.inputs,
                    params.resultTypeIdentity);
        }).toList();
    }

    private static String type(String name, String schema, boolean custom, int bytes, int precision, int scale) {
        if (name == null) return "?";
        if (custom) return quote(schema) + "." + quote(name);
        return switch (name) {
            case "varchar", "char", "varbinary", "binary" -> name + "(" + (bytes == -1 ? "max" : bytes) + ")";
            case "nvarchar", "nchar" -> name + "(" + (bytes == -1 ? "max" : bytes / 2) + ")";
            case "decimal", "numeric" -> name + "(" + precision + ", " + scale + ")";
            case "datetime2", "datetimeoffset", "time" -> name + "(" + scale + ")";
            default -> name;
        };
    }

    private static String quote(String name) {
        return JdbcDatabaseContext.quote(name, DatabaseType.SQLSERVER);
    }
}
