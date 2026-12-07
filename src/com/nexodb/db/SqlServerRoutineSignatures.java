package com.nexodb.db;

import com.nexodb.db.SqlRoutineSignatures.Call;
import com.nexodb.db.SqlRoutineSignatures.Parameter;
import com.nexodb.db.SqlRoutineSignatures.Resolution;
import com.nexodb.db.SqlRoutineSignatures.Signature;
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
                       t.name AS type_name, ts.name AS type_schema, t.is_user_defined, t.is_assembly_type
                FROM %1$sobjects o
                JOIN %1$sschemas s ON s.schema_id = o.schema_id
                LEFT JOIN %1$sparameters p ON p.object_id = o.object_id
                LEFT JOIN %1$stypes t ON t.user_type_id = p.user_type_id
                LEFT JOIN %1$sschemas ts ON ts.schema_id = t.schema_id
                WHERE s.name = ? AND o.name = ? AND o.type IN ('FN', 'IF', 'TF', 'FS', 'FT')
                ORDER BY o.object_id, p.parameter_id
                """.formatted(system))) {
            query.setString(1, call.schema());
            query.setString(2, call.function());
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
                    String declaration = type(name, rows.getString("type_schema"), custom,
                            rows.getInt("max_length"), rows.getInt("precision"), rows.getInt("scale"));
                    if (position == 0) parameters.result = declaration;
                    else parameters.inputs.add(new Parameter(position, rows.getString("parameter_name"), declaration,
                            custom || name == null ? Types.OTHER : SqlRoutineSignatures.sqlServerType(name)));
                }
            }
        }
        return candidates.entrySet().stream().map(entry -> {
            var routine = entry.getKey();
            var params = entry.getValue();
            String schema = call.catalog().isEmpty() ? routine.schema() : quote(catalog) + "." + quote(routine.schema());
            return new Signature(schema, routine.name(), Integer.toString(routine.id()), params.result, params.inputs);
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
