package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.db.SqlProjectSymbols.Hit;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlFiles;
import com.nexodb.util.SqlText;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static com.nexodb.util.I18n.tr;

/** Binds a restricted set of project declarations and calls to live PostgreSQL function identities. */
final class PostgresProjectRoutines {
    private static final DatabaseType DIALECT = DatabaseType.POSTGRESQL;

    private PostgresProjectRoutines() {}

    record Function(long oid, String identity, String definitionHash) {}
    record Preview(PostgresRoutineSignatures.ReadContext context, List<Hit> hits, List<Function> functions, String sql) {}

    static Preview preview(SqlProjectSymbols.Index index, Hit selected, String newName, JdbcSession origin)
            throws SQLException, IOException {
        if (origin == null || origin.profile().type() != DIALECT || !origin.supportsReadOnlySibling()
                || selected.kind() != SqlProjectSymbols.Kind.FUNCTION || selected.identifiers().size() != 2)
            throw new IOException(tr("Califica la función con su esquema y selecciona una conexión PostgreSQL activa."));
        List<Hit> related = index.uses(selected);
        if (related.size() > 256)
            throw new IOException(tr("El renombrado por firma admite hasta 256 referencias al mismo nombre."));

        var context = PostgresRoutineSignatures.readContext(origin);
        try (var reader = origin.openAuxiliary(true)) {
            PostgresRoutineSignatures.useContext(reader, context);
            var bindings = new LinkedHashMap<Hit, Function>();
            var catalog = new LinkedHashMap<String, Function>();
            for (var hit : related) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                var slice = SqlText.statementSlice(index.documents().get(hit.file()).text(), hit.start(), DIALECT);
                var tokens = QueryEditSupport.tokenize(slice.text(), DIALECT);
                var call = SqlRoutineSignatures.call(tokens, slice.caret(), DIALECT);
                if (call == null || !call.complete() || !hit.identifiers().equals(List.of(call.schema(), call.function())))
                    throw unresolved(hit);
                var types = argumentTypes(reader, hit, call, slice.text(), tokens, slice.caret());
                String lookup = quote(call.schema()) + "." + quote(call.function()) + "(" + String.join(", ", types) + ")";
                var function = catalog.get(lookup);
                if (function == null) {
                    function = read(reader, lookup);
                    if (function == null) throw unresolved(hit);
                    catalog.put(lookup, function);
                }
                if (!hit.declaration()) {
                    var actual = PostgresRoutineSignatures.resolve(reader, slice.text(), slice.caret(), call, tokens).exact();
                    if (actual == null || !Long.toString(function.oid()).equals(actual.specificName())) throw unresolved(hit);
                }
                bindings.put(hit, function);
            }
            var chosen = bindings.get(selected);
            if (chosen == null) throw unresolved(selected);
            var hits = related.stream().filter(hit -> bindings.get(hit).oid() == chosen.oid()).toList();
            if (newName != null && hits.stream().filter(Hit::declaration).count() != 1)
                throw new IOException(tr("Se requiere una declaración de esa firma en el proyecto."));
            if (newName != null) verifyNewName(reader, selected.identifiers().get(0), newName);
            if (!context.equals(PostgresRoutineSignatures.readContext(origin)))
                throw new SQLException(tr("Cambió la base, el rol o la ruta de esquemas durante la lectura de firmas."));
            String ddl = newName == null ? "" : "ALTER FUNCTION " + chosen.identity() + " RENAME TO " + quote(newName) + ";";
            return new Preview(context, hits, List.copyOf(catalog.values()), ddl);
        } catch (IOException | SQLException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new SQLException(tr("No se pudo cerrar la lectura auxiliar del catálogo."), failure);
        }
    }

    private static List<String> argumentTypes(JdbcSession reader, Hit hit, SqlRoutineSignatures.Call call, String sql,
                                              List<Token> tokens, int caret)
            throws SQLException, IOException {
        List<String> types = new ArrayList<>();
        for (var argument : call.arguments()) {
            String type;
            if (hit.declaration()) {
                var input = argument.get(0).keyword("IN") ? argument.subList(1, argument.size()) : argument;
                type = typeName(reader, input, sql);
                if (type == null && input.size() > 1 && input.get(0).name()
                        && !input.get(0).keyword("OUT") && !input.get(0).keyword("INOUT") && !input.get(0).keyword("VARIADIC"))
                    type = typeName(reader, input.subList(1, input.size()), sql);
            } else {
                String explicit = PostgresRoutineSignatures.postgresCast(argument, sql);
                if (explicit == null) explicit = PostgresRoutineSignatures.postgresLiteralType(argument, sql);
                type = explicit == null ? PostgresRoutineSignatures.projectColumnType(reader, argument, tokens, caret)
                        : canonicalType(reader, explicit);
            }
            if (type == null) throw unresolved(hit);
            types.add(type);
        }
        return types;
    }

    private static String typeName(JdbcSession reader, List<Token> tokens, String sql) throws SQLException {
        if (tokens.isEmpty() || !tokens.get(0).name()
                || tokens.stream().anyMatch(token -> !token.name() && !token.keyword(".") && !token.keyword("[")
                        && !token.keyword("]") && !token.keyword("(") && !token.keyword(")") && !token.keyword(",")
                        && !token.value().matches("[0-9]+"))) return null;
        return canonicalType(reader, sql.substring(tokens.get(0).start(), tokens.get(tokens.size() - 1).end()));
    }

    private static String canonicalType(JdbcSession reader, String spelling) throws SQLException {
        try (var query = reader.connection().prepareStatement("""
                SELECT pg_catalog.format_type(t.oid, NULL), n.nspname
                FROM pg_catalog.pg_type t JOIN pg_catalog.pg_namespace n ON n.oid = t.typnamespace
                WHERE t.oid = pg_catalog.to_regtype(?)
                """)) {
            query.setQueryTimeout(5);
            query.setString(1, spelling);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                if (!"pg_catalog".equals(rows.getString(2))) {
                    var tokens = QueryEditSupport.tokenize(spelling, DIALECT);
                    if (tokens.size() < 3 || !tokens.get(0).name() || !tokens.get(1).keyword(".") || !tokens.get(2).name())
                        return null;
                }
                return rows.getString(1);
            }
        } catch (SQLException invalidType) {
            if ("42601".equals(invalidType.getSQLState()) || "22P02".equals(invalidType.getSQLState())) return null;
            throw invalidType;
        }
    }

    private static Function read(JdbcSession reader, String lookup) throws SQLException {
        try (var query = reader.connection().prepareStatement("""
                SELECT p.oid::bigint, o.identity, pg_catalog.pg_get_functiondef(p.oid)
                FROM pg_catalog.pg_proc p
                CROSS JOIN LATERAL pg_catalog.pg_identify_object('pg_catalog.pg_proc'::pg_catalog.regclass, p.oid, 0) o
                WHERE p.oid = pg_catalog.to_regprocedure(?) AND p.prokind = 'f'
                  AND pg_catalog.has_schema_privilege(p.pronamespace, 'USAGE')
                  AND pg_catalog.has_function_privilege(p.oid, 'EXECUTE')
                """)) {
            query.setQueryTimeout(5);
            query.setString(1, lookup);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                return new Function(rows.getLong(1), rows.getString(2),
                        SqlFiles.hash(rows.getString(3)));
            }
        }
    }

    private static void verifyNewName(JdbcSession reader, String schema, String name) throws SQLException, IOException {
        try (var query = reader.connection().prepareStatement("""
                SELECT pg_catalog.octet_length(?) <= pg_catalog.current_setting('max_identifier_length')::integer
                    AND NOT EXISTS (
                        SELECT 1 FROM pg_catalog.pg_namespace n
                        WHERE n.nspname = ? AND (
                            EXISTS (SELECT 1 FROM pg_catalog.pg_proc p WHERE p.pronamespace = n.oid AND p.proname = ?)
                            OR EXISTS (SELECT 1 FROM pg_catalog.pg_type t WHERE t.typnamespace = n.oid AND t.typname = ?)))
                """)) {
            query.setQueryTimeout(5);
            query.setString(1, name);
            query.setString(2, schema);
            query.setString(3, name);
            query.setString(4, name);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1))
                    throw new IOException(tr("El nombre nuevo ya existe en el catálogo o supera el límite de PostgreSQL."));
            }
        }
    }

    private static String quote(String identifier) { return JdbcDatabaseContext.quote(identifier, DIALECT); }

    private static IOException unresolved(Hit hit) {
        return new IOException(tr("No se pudo verificar la firma de PostgreSQL en") + " " + hit.file() + ":" + hit.line());
    }
}
