package com.nexodb.db;

import com.nexodb.db.SqlRoutineSignatures.Call;
import com.nexodb.db.SqlRoutineSignatures.Parameter;
import com.nexodb.db.SqlRoutineSignatures.Signature;
import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static com.nexodb.db.SqlRoutineSignatures.nativeType;
import static com.nexodb.db.SqlRoutineSignatures.text;
import static com.nexodb.util.I18n.tr;

/** Catalog-only signatures for stored functions in Oracle and the MySQL family. */
final class NativeScalarSignatures {
    private NativeScalarSignatures() {}

    private record Routine(String schema, String name, String identity) {}
    private static final class Draft {
        String result;
        final List<Parameter> input = new ArrayList<>();
        boolean outputArgument;
    }

    static boolean supports(DatabaseType engine) {
        return engine == DatabaseType.MYSQL || engine == DatabaseType.MARIADB || engine == DatabaseType.ORACLE;
    }

    static List<String> readerIdentity(JdbcSession session) throws SQLException {
        var connection = session.connection();
        var engine = session.profile().type();
        synchronized (connection) {
            boolean oracle = engine == DatabaseType.ORACLE;
            boolean roles = engine == DatabaseType.MARIADB || !oracle && connection.getMetaData().getDatabaseMajorVersion() >= 8;
            String identitySql = oracle
                    ? "SELECT SYS_CONTEXT('USERENV','SESSION_USER'), SYS_CONTEXT('USERENV','CURRENT_USER'), SYS_CONTEXT('USERENV','CON_NAME') FROM dual"
                    : roles ? "SELECT CURRENT_USER(), CURRENT_ROLE()" : "SELECT CURRENT_USER()";
            var values = new ArrayList<String>();
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(5);
                try (var rows = statement.executeQuery(identitySql)) {
                    if (!rows.next()) throw new SQLException(tr("No se pudo identificar el contexto de la consulta."));
                    for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) values.add(text(rows.getString(i)));
                }
                if (oracle) try (var rows = statement.executeQuery("SELECT ROLE FROM SESSION_ROLES ORDER BY ROLE")) {
                    while (rows.next()) values.add(rows.getString(1));
                }
            }
            return List.copyOf(values);
        }
    }

    static List<Signature> read(JdbcSession session, Call call, String database) throws SQLException {
        return session.profile().type() == DatabaseType.ORACLE ? oracle(session, call, database) : mysql(session, call, database);
    }

    private static List<Signature> mysql(JdbcSession session, Call call, String database) throws SQLException {
        String schema = call.schema().isBlank() ? database : call.schema();
        if (schema.isBlank()) return List.of();
        var entries = new LinkedHashMap<Routine, Draft>();
        try (var query = session.connection().prepareStatement("""
                SELECT SPECIFIC_SCHEMA, SPECIFIC_NAME, ORDINAL_POSITION, PARAMETER_NAME, DATA_TYPE, DTD_IDENTIFIER
                FROM information_schema.PARAMETERS
                WHERE SPECIFIC_SCHEMA = ? AND SPECIFIC_NAME = ? AND ROUTINE_TYPE = 'FUNCTION'
                ORDER BY SPECIFIC_SCHEMA, SPECIFIC_NAME, ORDINAL_POSITION
                """)) {
            query.setString(1, schema);
            query.setString(2, call.function());
            query.setQueryTimeout(5);
            query.setMaxRows(2001);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    verifyLimit(count);
                    if (!schema.equals(rows.getString(1))) continue;
                    String name = rows.getString(2);
                    var entry = entries.computeIfAbsent(new Routine(schema, name, name), ignored -> new Draft());
                    int position = rows.getInt(3);
                    String declaration = text(rows.getString(6));
                    String type = text(rows.getString(5));
                    if (position == 0) entry.result = declaration;
                    else {
                        int jdbc = declaration.toLowerCase(java.util.Locale.ROOT).contains(" unsigned")
                                ? Types.OTHER : nativeType(type, session.profile().type());
                        entry.input.add(new Parameter(position, text(rows.getString(4)), declaration, jdbc));
                    }
                }
            }
        }
        return collect(entries);
    }

    private static List<Signature> oracle(JdbcSession session, Call call, String currentSchema) throws SQLException {
        var entries = new LinkedHashMap<Routine, Draft>();
        String qualifier = call.schema();
        try (var query = session.connection().prepareStatement("""
                SELECT OWNER, PACKAGE_NAME, OBJECT_NAME, OBJECT_ID, SUBPROGRAM_ID,
                       POSITION, ARGUMENT_NAME, DATA_TYPE, DEFAULTED, IN_OUT, TYPE_OWNER, TYPE_NAME
                FROM ALL_ARGUMENTS
                WHERE OBJECT_NAME = ? AND DATA_LEVEL = 0 AND (
                """ + (!call.catalog().isBlank() ? "OWNER = ? AND PACKAGE_NAME = ?"
                : qualifier.isBlank() ? "OWNER = ? AND PACKAGE_NAME IS NULL"
                : "(OWNER = ? AND PACKAGE_NAME IS NULL) OR (OWNER = ? AND PACKAGE_NAME = ?)") + """
                )
                ORDER BY OWNER, PACKAGE_NAME, OBJECT_ID, SUBPROGRAM_ID, SEQUENCE
                """)) {
            query.setString(1, call.function());
            if (!call.catalog().isBlank()) {
                query.setString(2, call.catalog());
                query.setString(3, qualifier);
            } else if (qualifier.isBlank()) {
                query.setString(2, currentSchema);
            } else {
                query.setString(2, qualifier);
                query.setString(3, currentSchema);
                query.setString(4, qualifier);
            }
            query.setQueryTimeout(5);
            query.setMaxRows(2001);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    verifyLimit(count);
                    String owner = rows.getString(1), pack = text(rows.getString(2));
                    String schema = pack.isEmpty() ? owner : owner + "." + pack;
                    var key = new Routine(schema, rows.getString(3), rows.getLong(4) + ":" + rows.getLong(5));
                    var entry = entries.computeIfAbsent(key, ignored -> new Draft());
                    int position = rows.getInt(6);
                    String type = text(rows.getString(8));
                    String customOwner = text(rows.getString(11)), customType = text(rows.getString(12));
                    String display = customType.isEmpty() ? type : customOwner + "." + customType;
                    if (position == 0) entry.result = display;
                    else if ("IN".equals(rows.getString(10))) {
                        int jdbc = customType.isEmpty() ? nativeType(type, DatabaseType.ORACLE) : Types.OTHER;
                        entry.input.add(new Parameter(position, text(rows.getString(7)), display, jdbc,
                                "Y".equals(rows.getString(9)), false));
                    } else {
                        entry.outputArgument = true;
                    }
                }
            }
        }
        return collect(entries);
    }

    private static List<Signature> collect(LinkedHashMap<Routine, Draft> entries) {
        var result = new ArrayList<Signature>();
        entries.forEach((routine, draft) -> {
            if (draft.result != null && !draft.outputArgument)
                result.add(new Signature(routine.schema(), routine.name(), routine.identity(), draft.result, draft.input));
        });
        return List.copyOf(result);
    }

    private static void verifyLimit(int count) throws SQLException {
        if (count == 2000) throw new SQLException(tr("Acota la búsqueda al esquema de la función."));
    }
}
