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
                       POSITION, ARGUMENT_NAME, DATA_TYPE, DEFAULTED, IN_OUT,
                       TYPE_OWNER, TYPE_NAME, TYPE_SUBNAME, TYPE_LINK,
                       CASE WHEN TYPE_LINK IS NULL AND (TYPE_SUBNAME IS NULL OR TYPE_SUBNAME = TYPE_NAME)
                           AND EXISTS (SELECT 1 FROM SYS.ALL_TYPES t
                               WHERE t.OWNER = a.TYPE_OWNER AND t.TYPE_NAME = a.TYPE_NAME
                                 AND t.TYPECODE IN ('OBJECT', 'COLLECTION'))
                           THEN 1 ELSE 0 END AS SCHEMA_TYPE
                FROM SYS.ALL_ARGUMENTS a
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
                    String customOwner = java.util.Objects.toString(rows.getString("TYPE_OWNER"), "");
                    String customType = java.util.Objects.toString(rows.getString("TYPE_NAME"), "");
                    String subtype = java.util.Objects.toString(rows.getString("TYPE_SUBNAME"), "");
                    String link = text(rows.getString("TYPE_LINK"));
                    boolean schemaType = rows.getInt("SCHEMA_TYPE") == 1;
                    List<String> typeIdentity = schemaType && !customOwner.isEmpty() && !customType.isEmpty()
                            && link.isEmpty() ? List.of(customOwner, customType) : List.of();
                    String display = customType.isEmpty() ? type : oracleTypeName(schemaType || subtype.isEmpty()
                            ? List.of(customOwner, customType) : List.of(customOwner, customType, subtype));
                    if (!link.isEmpty()) display += "@" + JdbcDatabaseContext.quote(link, DatabaseType.ORACLE);
                    if (position == 0) entry.result = display;
                    else if ("IN".equals(rows.getString(10))) {
                        int jdbc = customType.isEmpty() ? nativeType(type, DatabaseType.ORACLE) : Types.OTHER;
                        entry.input.add(new Parameter(position, text(rows.getString(7)), display, jdbc,
                                "Y".equals(rows.getString(9)), false, typeIdentity));
                    } else {
                        entry.outputArgument = true;
                    }
                }
            }
        }
        return collect(entries);
    }

    static String oracleTypeName(List<String> identity) {
        return String.join(".", identity.stream().map(part -> JdbcDatabaseContext.quote(part, DatabaseType.ORACLE)).toList());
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
