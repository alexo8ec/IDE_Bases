package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class NativePostgresRoutineSignatureTest {
    public static void main(String[] args) throws Exception {
        var fixture = Path.of(args[1]);
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) throw new AssertionError("Missing disposable fixture");
        System.setProperty("nexodb.settingsFile", fixture.resolve("settings.properties").toString());
        int port = Integer.parseInt(args[0]);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("routine-probe", "Temporary signature fixture",
                DatabaseType.POSTGRESQL, "localhost", port, "postgres", "qa", url,
                DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        try (var session = JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray())) {
            var connection = session.connection();
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SHOW data_directory")) {
                if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data"))) {
                    throw new AssertionError("The server is not the disposable fixture");
                }
            }
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE SCHEMA primary_app");
                sql.execute("CREATE SCHEMA secondary_app");
                sql.execute("CREATE DOMAIN primary_app.\"CaseCode\" AS text");
                sql.execute("CREATE DOMAIN secondary_app.\"CaseCode\" AS text");
                sql.execute("CREATE FUNCTION primary_app.pick(primary_app.\"CaseCode\") RETURNS text LANGUAGE sql AS $$ SELECT 'one' $$");
                sql.execute("CREATE FUNCTION primary_app.pick(secondary_app.\"CaseCode\") RETURNS text LANGUAGE sql AS $$ SELECT 'two' $$");
                sql.execute("CREATE FUNCTION primary_app.pick(primary_app.\"CaseCode\"[]) RETURNS text LANGUAGE sql AS $$ SELECT 'array' $$");
                sql.execute("CREATE FUNCTION secondary_app.pick(primary_app.\"CaseCode\") RETURNS int LANGUAGE sql AS $$ SELECT 99 $$");
                sql.execute("CREATE TABLE primary_app.signature_runs(id int)");
                sql.execute("CREATE FUNCTION primary_app.describe(code primary_app.\"CaseCode\", format text DEFAULT ''"
                        + ") RETURNS text LANGUAGE plpgsql AS $$ BEGIN INSERT INTO primary_app.signature_runs VALUES (1); "
                        + "RETURN code::text; END; $$");
                sql.execute("CREATE FUNCTION primary_app.zero() RETURNS int LANGUAGE sql AS $$ SELECT 1 $$");
                String longType = "primary_app.very_long_argument_type_for_the_signature_viewport";
                sql.execute("CREATE DOMAIN " + longType + " AS text");
                sql.execute("CREATE FUNCTION primary_app.long_signature("
                        + String.join(", ", java.util.Collections.nCopies(14, longType))
                        + ") RETURNS int LANGUAGE sql AS $$ SELECT 1 $$");
                sql.execute("CREATE FUNCTION primary_app.variadic_test(VARIADIC args int[]) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$");
                sql.execute("CREATE FUNCTION primary_app.overlapping(VARIADIC args int[]) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$");
                sql.execute("CREATE FUNCTION secondary_app.overlapping(arg int) RETURNS int LANGUAGE sql AS $$ SELECT 2 $$");
                sql.execute("CREATE TABLE primary_app.codes(code primary_app.\"CaseCode\")");
                sql.execute("CREATE TABLE secondary_app.codes(code secondary_app.\"CaseCode\")");
                sql.execute("CREATE TABLE primary_app.vectors(codes primary_app.\"CaseCode\"[], matrix int[][], doc jsonb)");
                sql.execute("INSERT INTO primary_app.vectors VALUES (ARRAY['A'::primary_app.\"CaseCode\", 'B'::primary_app.\"CaseCode\"], "
                        + "ARRAY[[1, 2],[3, 4]], '{\"a\":1}')");
                sql.execute("CREATE FUNCTION primary_app.mix(int) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$");
                sql.execute("CREATE FUNCTION primary_app.mix(bigint) RETURNS bigint LANGUAGE sql AS $$ SELECT 1::bigint $$");
                sql.execute("CREATE FUNCTION primary_app.mix(numeric) RETURNS numeric LANGUAGE sql AS $$ SELECT 1::numeric $$");
                sql.execute("CREATE FUNCTION primary_app.mix(text) RETURNS text LANGUAGE sql AS $$ SELECT 'text' $$");
                sql.execute("CREATE FUNCTION primary_app.mix(int[]) RETURNS int[] LANGUAGE sql AS $$ SELECT $1 $$");
                sql.execute("CREATE FUNCTION primary_app.widen_only(bigint) RETURNS bigint LANGUAGE sql AS $$ SELECT 1::bigint $$");
                sql.execute("CREATE FUNCTION primary_app.widen_ambiguous(bigint) RETURNS bigint LANGUAGE sql AS $$ SELECT 1::bigint $$");
                sql.execute("CREATE FUNCTION primary_app.widen_ambiguous(numeric) RETURNS numeric LANGUAGE sql AS $$ SELECT 1::numeric $$");
                sql.execute("SET search_path TO primary_app, secondary_app");
            }
            verifyArrayArguments(session, fixture.resolve("array-project"));
            require(session, "SELECT pick('A'::primary_app.\"CaseCode\")", "primary_app", "text", false);
            require(session, "SELECT pick(CAST('A' AS secondary_app.\"CaseCode\"))", "primary_app", "text", false);
            var array = require(session, "SELECT pick(NULL::primary_app.\"CaseCode\"[])", "primary_app", "text", false);
            if (!array.parameters().get(0).type().endsWith("[]")) throw new AssertionError("Lost array type");
            var named = require(session, "SELECT describe(code => 'A'::primary_app.\"CaseCode\")", "primary_app", "text", false);
            if (named.parameters().size() != 2 || !"format".equals(named.parameters().get(1).name())
                    || !named.parameters().get(1).optional() || named.parameters().get(0).optional()) {
                throw new AssertionError("Lost the optional parameter");
            }
            var column = require(session, "SELECT pick(src.code) FROM secondary_app.codes AS src", "primary_app", "text", false);
            if (!column.parameters().get(0).type().startsWith("secondary_app.")) {
                throw new AssertionError("Domain identity of the referenced column was lost");
            }
            require(session, "SELECT pick(code) FROM primary_app.codes l CROSS JOIN secondary_app.codes r",
                    null, null, true);
            verifyConditionalArguments(session);
            require(session, "SELECT mix(1e2)", "primary_app", "numeric", false);
            require(session, "SELECT mix(CAST(1 AS numeric(12, 2)))", "primary_app", "numeric", false);
            require(session, "SELECT mix(1::numeric(12, 2))", "primary_app", "numeric", false);
            require(session, "SELECT mix(ARRAY[1, 2])", "primary_app", "integer[]", false);
            require(session, "SELECT mix(ARRAY[1 + 2, (3 * 4)])", "primary_app", "integer[]", false);
            require(session, "SELECT mix(ARRAY[]::integer[])", "primary_app", "integer[]", false);
            require(session, "SELECT mix(ARRAY[1, 2147483648])", null, null, true);
            require(session, "SELECT mix(ARRAY[])", null, null, true);
            require(session, "SELECT mix(ARRAY[1, ])", null, null, true);
            var element = require(session, "SELECT pick(v.codes[1 + 0]) FROM primary_app.vectors v", "primary_app", "text", false);
            if (!"\"CaseCode\"".equals(element.parameters().get(0).type()))
                throw new AssertionError("Lost exact domain identity when reading an array element");
            var slice = require(session, "SELECT pick(v.codes[:2]) FROM primary_app.vectors v", "primary_app", "text", false);
            if (!"\"CaseCode\"[]".equals(slice.parameters().get(0).type()))
                throw new AssertionError("The slice must retain its array identity");
            require(session, "SELECT mix(v.matrix[1][2]) FROM primary_app.vectors v", "primary_app", "integer", false);
            require(session, "SELECT mix(v.matrix[1][2:]) FROM primary_app.vectors v", "primary_app", "integer[]", false);
            require(session, "SELECT mix((ARRAY[2, 3])[1] + 1)", "primary_app", "integer", false);
            require(session, "SELECT mix(v.matrix['bad']) FROM primary_app.vectors v", null, null, true);
            require(session, "SELECT mix(v.doc['a']) FROM primary_app.vectors v", null, null, true);
            try (var sql = connection.createStatement(); var row = sql.executeQuery("""
                    SELECT pick(codes[1 + 0]), pick(codes[:2]), pg_typeof(matrix[1][2])::text,
                           pg_typeof(matrix[1][2:])::text FROM primary_app.vectors
                    """)) {
                if (!row.next() || !"one".equals(row.getString(1)) || !"array".equals(row.getString(2))
                        || !"integer".equals(row.getString(3)) || !"integer[]".equals(row.getString(4)))
                    throw new AssertionError("The inspected overloads did not agree with PostgreSQL");
            }
            verifyCompositeArguments(session);
            verifyPolymorphicArguments(session);
            verifyProjectRename(session, fixture.resolve("routine-project"));
            var constructed = require(session, "SELECT pick(ARRAY['A'::primary_app.\"CaseCode\", 'B'::primary_app.\"CaseCode\"])",
                    "primary_app", "text", false);
            if (!constructed.parameters().get(0).type().endsWith("[]")) throw new AssertionError("Lost exact domain array from constructor");
            require(session, "SELECT mix(-2147483649)", "primary_app", "bigint", false);
            require(session, "SELECT mix('prefix'::text || 4::integer)", null, null, true);
            require(session, "SELECT mix(CAST('prefix'::text || 4::integer AS text))", "primary_app", "text", false);
            require(session, "SELECT zero()", "primary_app", "integer", false);
            require(session, "SELECT secondary_app.pick('A'::primary_app.\"CaseCode\")", "secondary_app", "integer", false);
            require(session, "SELECT pick('unknown')", null, null, true);
            require(session, "SELECT variadic_test(1, 2)", "primary_app", "integer", false);
            require(session, "SELECT variadic_test(VARIADIC NULL::int[])", "primary_app", "integer", false);
            require(session, "SELECT variadic_test(VARIADIC ARRAY[1, 2])", "primary_app", "integer", false);
            require(session, "SELECT mix((1 + 2) * 3)", "primary_app", "integer", false);
            require(session, "SELECT mix(1 + 2147483648)", "primary_app", "bigint", false);
            require(session, "SELECT mix(zero() + 3)", "primary_app", "integer", false);
            var coercion = SqlRoutineSignatures.resolve(session, "SELECT widen_only(7)", 11);
            if (coercion.exact() != null || coercion.compatible() == null
                    || !coercion.compatible().parameters().get(0).type().equals("bigint"))
                throw new AssertionError("A numeric conversion was not distinguished from an exact match");
            var ambiguous = SqlRoutineSignatures.resolve(session, "SELECT widen_ambiguous(7)", 11);
            if (ambiguous.exact() != null || ambiguous.compatible() != null || ambiguous.signatures().size() != 2)
                throw new AssertionError("Multiple compatible conversions were resolved without enough information");
            require(session, "SELECT overlapping(1)", null, null, true);
            require(session, "SELECT secondary_app.overlapping(1)", "secondary_app", "integer", false);
            var variadic = SqlRoutineSignatures.resolve(session, "SELECT variadic_test(1, 2)", 20);
            if (!variadic.signatures().get(0).parameters().get(0).variadic()) {
                throw new AssertionError("The array parameter was not identified as variadic");
            }
            String batch = "SELECT pick(src.code) FROM secondary_app.codes src;\n"
                    + "SELECT pick(src.code) FROM primary_app.codes src";
            var select = SqlRoutineSignatures.resolve(session, batch, batch.lastIndexOf("pick") + 1);
            if (select.exact() == null || !"\"CaseCode\"".equals(select.exact().parameters().get(0).type())) {
                throw new AssertionError("The resolver used aliases from a different SQL statement: " + select);
            }
            try (var sql = connection.createStatement()) {
                sql.execute("SET search_path TO secondary_app, primary_app");
            }
            require(session, "SELECT pick('A'::primary_app.\"CaseCode\")", "secondary_app", "integer", false);
            try (var reader = session.openAuxiliary(true)) {
                var metadata = SqlRoutineSignatures.resolve(session, reader, "SELECT zero()", 11);
                if (metadata.exact() == null || !"primary_app".equals(metadata.exact().schema())) {
                    throw new AssertionError("The auxiliary catalog dropped the second schema in the editor's search_path");
                }
            }
            try (var sql = session.connection().createStatement()) {
                sql.execute("CREATE ROLE alternate_signature_role");
                sql.execute("SET ROLE alternate_signature_role");
                try (var reader = session.openAuxiliary(true)) {
                    try {
                        SqlRoutineSignatures.resolve(session, reader, "SELECT zero()", 11);
                        throw new AssertionError("The auxiliary connection ignored the active role");
                    } catch (java.sql.SQLException denied) {
                        if (!denied.getMessage().contains("rol activo")) throw denied;
                    }
                } finally {
                    sql.execute("RESET ROLE");
                }
            }
            com.nexodb.ui.NativeRoutineSignatureWindowTest.verifyPostgres(session);
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM primary_app.signature_runs")) {
                if (!rows.next() || rows.getInt(1) != 0) throw new AssertionError("A routine under inspection executed");
            }
        }
        System.out.println("NativePostgresRoutineSignatureTest: OK (OID identity, composite fields, domain and array subscripts, "
                + "column grants, editor search_path, named/default input, polymorphic arguments and role checks)");
    }

    private static void verifyPolymorphicArguments(JdbcSession session) throws Exception {
        try (var sql = session.connection().createStatement()) {
            sql.execute("""
                    CREATE TYPE primary_app.poly_color AS ENUM ('red', 'blue');
                    CREATE FUNCTION primary_app.poly_first(x anyarray) RETURNS anyelement
                        LANGUAGE sql AS $$ SELECT x[1] $$;
                    CREATE FUNCTION primary_app.poly_same(x anyelement, y anyelement) RETURNS anyelement
                        LANGUAGE sql AS $$ SELECT x $$;
                    CREATE FUNCTION primary_app.poly_enum(x anyenum) RETURNS anyenum
                        LANGUAGE sql AS $$ SELECT x $$;
                    CREATE FUNCTION primary_app.poly_bound(x anyrange) RETURNS anyelement
                        LANGUAGE sql AS $$ SELECT pg_catalog.lower(x) $$;
                    CREATE FUNCTION primary_app.poly_pack(VARIADIC vals anycompatiblearray) RETURNS anycompatiblearray
                        LANGUAGE sql AS $$ SELECT vals $$;
                    CREATE FUNCTION primary_app.poly_overlap(x anycompatible) RETURNS anycompatible
                        LANGUAGE sql AS $$ SELECT x $$;
                    CREATE FUNCTION primary_app.poly_overlap(x bigint) RETURNS text
                        LANGUAGE sql AS $$ SELECT 'fixed'::text $$;
                    CREATE FUNCTION primary_app.poly_write(x anyelement) RETURNS anyelement LANGUAGE plpgsql AS $$
                        BEGIN INSERT INTO primary_app.signature_runs DEFAULT VALUES; RETURN x; END $$;
                    REVOKE EXECUTE ON FUNCTION primary_app.poly_write(anyelement) FROM PUBLIC;
                    """);
            record Example(String call, String result) {}
            var examples = java.util.List.of(
                    new Example("pg_catalog.array_append(ARRAY[1], 2147483648)", "bigint[]"),
                    new Example("pg_catalog.array_cat(ARRAY[1], ARRAY[2147483648])", "bigint[]"),
                    new Example("pg_catalog.array_prepend(2147483648, ARRAY[1])", "bigint[]"),
                    new Example("pg_catalog.array_append(ARRAY['a'::varchar], 'b'::text)", "character varying[]"),
                    new Example("pg_catalog.array_prepend('a'::text, ARRAY['b'::varchar])", "text[]"),
                    new Example("pg_catalog.array_cat(ARRAY['a'::varchar], ARRAY['b'::text])", "character varying[]"),
                    new Example("pg_catalog.array_append(NULL, 1)", "integer[]"),
                    new Example("pg_catalog.array_append(ARRAY[1], NULL)", "integer[]"),
                    new Example("pg_catalog.array_append(NULL, NULL)", "text[]"),
                    new Example("pg_catalog.array_position(ARRAY[1, 2], 2147483648)", "integer"),
                    new Example("primary_app.poly_first(ARRAY[2147483648])", "bigint"),
                    new Example("primary_app.poly_same(y => 2::bigint, x => 1::bigint)", "bigint"),
                    new Example("primary_app.poly_same(NULL, 2::bigint)", "bigint"),
                    new Example("primary_app.poly_enum('red'::primary_app.poly_color)", "poly_color"),
                    new Example("primary_app.poly_bound('[1,5)'::int4range)", "integer"),
                    new Example("pg_catalog.multirange('[1,5)'::int4range)", "int4multirange"),
                    new Example("pg_catalog.range_merge('{[1,3),[4,6)}'::int4multirange)", "int4range"),
                    new Example("pg_catalog.range_merge('[1,3)'::int4range, '[4,6)'::int4range)", "int4range"),
                    new Example("primary_app.poly_pack(1, 2147483648)", "bigint[]"),
                    new Example("primary_app.poly_pack(VARIADIC ARRAY[1, 2147483648])", "bigint[]"));
            for (var sample : examples) {
                try (var rows = sql.executeQuery("SELECT pg_catalog.pg_typeof(" + sample.call() + ")::text")) {
                    if (!rows.next() || !sample.result().equals(rows.getString(1)))
                        throw new AssertionError("Incorrect PostgreSQL expectation: " + sample);
                }
                var match = resolveCall(session, sample.call()).polymorphic();
                var actual = match == null ? "unresolved" : match.result();
                System.out.println("POSTGRES_POLYMORPHIC: " + sample.call() + " engine=" + sample.result()
                        + " editor=" + actual);
                if (!sample.result().equals(actual)) throw new AssertionError("Polymorphic resolution disagrees: " + sample);
            }
            for (var call : java.util.List.of("primary_app.poly_same(1, 2::bigint)", "primary_app.poly_same(NULL, NULL)",
                    "primary_app.poly_enum(1)", "pg_catalog.array_append(1, 2)", "pg_catalog.array_append(ARRAY['a'::text], 1)",
                    "primary_app.poly_overlap(1)", "pg_catalog.array_append(ARRAY[1], 'unfinished')")) {
                var result = resolveCall(session, call);
                if (result.polymorphic() != null || result.exact() != null || result.compatible() != null)
                    throw new AssertionError("Unsafe inference for " + call);
            }
            if (resolveCall(session, "primary_app.poly_overlap(2::bigint)").exact() == null)
                throw new AssertionError("The exact function lost priority");

            if (resolveCall(session, "primary_app.poly_write(1)").polymorphic() == null)
                throw new AssertionError("Expected metadata-only resolution of a volatile function");
            sql.execute("SET ROLE signature_reader");
            try {
                if (resolveCall(session, "primary_app.poly_write(1)").polymorphic() != null)
                    throw new AssertionError("A function without EXECUTE was shown as resolved");
            } finally {
                sql.execute("RESET ROLE");
            }
        }
    }

    private static SqlRoutineSignatures.Resolution resolveCall(JdbcSession session, String call) throws Exception {
        String source = "SELECT " + call;
        return SqlRoutineSignatures.resolve(session, source, source.indexOf('(') + 1);
    }

    private static void verifyArrayArguments(JdbcSession session, Path root) throws Exception {
        var project = com.nexodb.tools.SqlProjectService.create(root, "Disposable array project");
        var definition = Path.of("routines.sql");
        var references = Path.of("queries.sql");
        String declarations = """
                CREATE FUNCTION primary_app.array_choice(value integer[]) RETURNS integer[] LANGUAGE sql AS $$ SELECT $1 $$;
                CREATE FUNCTION primary_app.array_choice(value bigint[]) RETURNS bigint[] LANGUAGE sql AS $$ SELECT $1 $$;
                CREATE FUNCTION primary_app.array_choice(value numeric[]) RETURNS numeric[] LANGUAGE sql AS $$ SELECT $1 $$;
                CREATE FUNCTION primary_app.array_choice(value text[]) RETURNS text[] LANGUAGE sql AS $$ SELECT $1 $$;
                CREATE FUNCTION primary_app.array_choice(value primary_app.intbag[]) RETURNS primary_app.intbag[]
                    LANGUAGE sql AS $$ SELECT $1 $$;
                """;
        String calls = """
                SELECT primary_app.array_choice(ARRAY[1, 2147483648]);
                SELECT primary_app.array_choice(ARRAY[[1, 2], [2147483648, 3]]);
                SELECT primary_app.array_choice(pg_catalog.array_append(ARRAY[1], 2147483648));
                SELECT primary_app.array_choice(ARRAY[1, 2]);
                SELECT primary_app.array_choice(ARRAY['a', NULL]);
                """;
        record Example(String expression, String type) {}
        var samples = java.util.List.of(
                new Example("ARRAY[1, 2147483648]", "bigint[]"),
                new Example("ARRAY[1, 2.5]", "numeric[]"),
                new Example("ARRAY[1, NULL]", "integer[]"),
                new Example("ARRAY[NULL, NULL]", "text[]"),
                new Example("ARRAY['a', NULL]", "text[]"),
                new Example("ARRAY['a'::text, 'b'::varchar]", "text[]"),
                new Example("COALESCE(ARRAY['a'::text], ARRAY['b'::varchar])", "text[]"),
                new Example("ARRAY[[1, 2], [2147483648, 3]]", "bigint[]"),
                new Example("ARRAY[ARRAY[1, 2], ARRAY[3, 4]]", "integer[]"),
                new Example("ARRAY[ARRAY[1.5], ARRAY[2147483648]]", "numeric[]"),
                new Example("ARRAY[ARRAY[1]::primary_app.intbag, ARRAY[2]::primary_app.intbag]", "intbag[]"),
                new Example("COALESCE(ARRAY[1], ARRAY[2147483648])", "bigint[]"),
                new Example("CASE WHEN true THEN ARRAY[1] ELSE ARRAY[2147483648] END", "bigint[]"),
                new Example("ARRAY[v.matrix[1:2][1:2], ARRAY[[5, 6], [7, 8]]]", "integer[]"));
        try (var sql = session.connection().createStatement()) {
            sql.execute("CREATE DOMAIN primary_app.intbag AS integer[]");
            sql.execute(declarations);
            for (var sample : samples) {
                try (var rows = sql.executeQuery("SELECT pg_typeof(" + sample.expression() + ")::text "
                        + "FROM primary_app.vectors v")) {
                    if (!rows.next() || !sample.type().equals(rows.getString(1)))
                        throw new AssertionError("Incorrect native expectation for " + sample);
                }
                String source = "SELECT primary_app.array_choice(" + sample.expression() + ") FROM primary_app.vectors v";
                var actual = SqlRoutineSignatures.resolve(session, source, source.indexOf('(') + 1).exact();
                String inferred = actual == null ? "unresolved" : actual.result();
                System.out.println("POSTGRES_ARRAY: " + sample.expression() + " engine=" + sample.type() + " editor=" + inferred);
                if (!sample.type().equals(inferred)) throw new AssertionError("Editor and PostgreSQL disagree for " + sample);
            }
            require(session, "SELECT array_choice(ARRAY[])", null, null, true);
            require(session, "SELECT array_choice(ARRAY[[1], [2, ]])", null, null, true);
            require(session, "SELECT array_choice(ARRAY[ARRAY[1], 2])", null, null, true);
            require(session, "SELECT array_choice(ARRAY[1, 'not an integer'])", null, null, true);
            require(session, "SELECT array_choice(ARRAY[v.doc]) FROM primary_app.vectors v", null, null, true);
            require(session, "SELECT array_choice(ARRAY[NULL::primary_app.intbag, NULL])", null, null, true);
            require(session, "SELECT array_choice(ARRAY['x'::text, describe('A'::primary_app.\"CaseCode\")])",
                    "primary_app", "text[]", false);
            try (var rows = sql.executeQuery("SELECT count(*) FROM primary_app.signature_runs")) {
                if (!rows.next() || rows.getLong(1) != 0) throw new AssertionError("Editor executed a volatile argument");
            }

            project.write(definition, declarations);
            project.write(references, calls);
            var ambiguousFile = Path.of("unqualified.sql");
            project.write(ambiguousFile, "SELECT primary_app.array_choice(array_append(ARRAY[1], 2147483648));");
            var ambiguous = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            var unsafeHit = ambiguous.at(references, calls.indexOf("array_choice(ARRAY[1, 2147483648]"));
            rejectProjectRename(() -> ambiguous.prepareRoutineRename(unsafeHit, "renamed_bigint_array", session));
            project.write(ambiguousFile, "");
            var index = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            var hit = index.at(references, calls.indexOf("array_choice(ARRAY[1, 2147483648]"));
            var uses = index.routineUses(hit, session);
            if (uses.size() != 4 || uses.stream().filter(SqlProjectSymbols.Hit::declaration).count() != 1)
                throw new AssertionError("Resolved the wrong array overload across files: " + uses);
            var rename = index.prepareRoutineRename(hit, "renamed_bigint_array", session);
            if (!rename.catalogSql().contains("bigint[]")) throw new AssertionError(rename.catalogSql());
            SqlProjectSymbols.apply(project, rename, session);
            String changed = project.read(references).text();
            if (!changed.contains("\"renamed_bigint_array\"(ARRAY[1, 2147483648])")
                    || !changed.contains("\"renamed_bigint_array\"(ARRAY[[1, 2], [2147483648, 3]])")
                    || !changed.contains("\"renamed_bigint_array\"(pg_catalog.array_append(ARRAY[1], 2147483648))")
                    || !changed.contains("array_choice(ARRAY[1, 2])")
                    || !changed.contains("array_choice(ARRAY['a', NULL])"))
                throw new AssertionError("Renamed references from another overload: " + changed);
            sql.execute(rename.catalogSql());
            try (var rows = sql.executeQuery("""
                    SELECT pg_typeof(primary_app.renamed_bigint_array(ARRAY[1, 2147483648]))::text,
                           pg_typeof(primary_app.array_choice(ARRAY[1, 2]))::text,
                           pg_typeof(primary_app.array_choice(ARRAY['a', NULL]))::text,
                           pg_typeof(primary_app.renamed_bigint_array(pg_catalog.array_append(ARRAY[1], 2147483648)))::text
                    """)) {
                if (!rows.next() || !"bigint[]".equals(rows.getString(1)) || !"integer[]".equals(rows.getString(2))
                        || !"text[]".equals(rows.getString(3)) || !"bigint[]".equals(rows.getString(4)))
                    throw new AssertionError("Changed unrelated catalog overloads");
            }
        }
        System.out.println("POSTGRES_ARRAY_RENAME: one declaration and three calls, including the qualified polymorphic argument");
    }

    private static void verifyProjectRename(JdbcSession session, Path root) throws Exception {
        var project = com.nexodb.tools.SqlProjectService.create(root, "Disposable routine project");
        var definition = Path.of("routines.sql");
        var references = Path.of("queries.sql");
        String declarations = """
                CREATE FUNCTION primary_app.refactor_probe(value primary_app.contact) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$;
                CREATE FUNCTION primary_app.refactor_probe(value int) RETURNS int LANGUAGE sql AS $$ SELECT 2 $$;
                """;
        String calls = """
                SELECT primary_app.refactor_probe(NULL::primary_app.contact);
                SELECT primary_app.refactor_probe(src.contact) FROM primary_app.rename_inputs src;
                SELECT primary_app.refactor_probe(CASE WHEN true THEN src.contact ELSE NULL::primary_app.contact END)
                    FROM primary_app.rename_inputs src;
                SELECT primary_app.refactor_probe((COALESCE(ARRAY[src.contact], ARRAY[NULL::primary_app.contact]))[1])
                    FROM primary_app.rename_inputs src;
                SELECT primary_app.refactor_probe(42);
                SELECT primary_app.refactor_probe(src.number) FROM primary_app.rename_inputs src;
                SELECT primary_app.refactor_probe(COALESCE(src.number, 0)) FROM primary_app.rename_inputs src;
                SELECT 'primary_app.refactor_probe' AS literal;
                """;
        try (var sql = session.connection().createStatement()) {
            sql.execute(declarations);
            sql.execute("CREATE TABLE primary_app.rename_inputs(contact primary_app.contact, number int)");
            sql.execute("INSERT INTO primary_app.rename_inputs VALUES (NULL, 42)");
            sql.execute("GRANT SELECT (contact) ON primary_app.rename_inputs TO signature_reader");
            project.write(definition, declarations);
            project.write(references, calls);
            var index = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            var hit = index.at(references, calls.indexOf("refactor_probe(src.contact)"));
            var uses = index.routineUses(hit, session);
            if (uses.size() != 5 || !uses.get(0).declaration() || !uses.get(0).file().equals(definition))
                throw new AssertionError("The selected signature did not navigate to exactly one declaration: " + uses);

            var initial = index.prepareRoutineRename(hit, "refactor_contact", session);
            if (initial.edits().size() != 2 || initial.catalogSql().isBlank())
                throw new AssertionError("Missing the catalog statement or affected files");
            if (!project.read(definition).text().equals(declarations) || !project.read(references).text().equals(calls))
                throw new AssertionError("Preview changed the project");
            rejectProjectRename(() -> index.prepareRoutineRename(hit, "pick", session));
            String password = java.util.UUID.randomUUID().toString();
            sql.execute("ALTER ROLE signature_reader LOGIN PASSWORD '" + password + "'");
            var source = session.profile();
            var restrictedProfile = new ConnectionProfile("rename-limited", "Disposable restricted profile", source.type(),
                    source.host(), source.port(), source.database(), "signature_reader", source.jdbcUrl(),
                    source.driverClass(), source.driverJar(), true);
            try (var restricted = JdbcSession.open(restrictedProfile, password.toCharArray())) {
                rejectProjectRename(() -> index.prepareRoutineRename(hit, "refactor_contact", restricted));
                String allowedCall = "SELECT primary_app.refactor_probe(src.contact) FROM primary_app.rename_inputs src;";
                project.write(references, allowedCall);
                var allowed = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
                if (allowed.routineUses(allowed.at(references, allowedCall.indexOf("refactor_probe")), restricted).size() != 2)
                    throw new AssertionError("The restricted role lost access to its granted column");
                project.write(references, calls);
            }
            verifyDynamicProjectRename(project, root, session, references, hit.start());

            project.write(Path.of("ambiguous.sql"), "SELECT primary_app.refactor_probe(NULL);");
            var ambiguous = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> ambiguous.prepareRoutineRename(ambiguous.at(references, hit.start()), "refactor_contact", session));
            rejectProjectRename(() -> SqlProjectSymbols.apply(project, initial, session));
            project.write(Path.of("ambiguous.sql"), "SELECT primary_app.refactor_probe(NULL::contact);");
            var unqualified = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> unqualified.prepareRoutineRename(unqualified.at(references, hit.start()), "refactor_contact", session));
            project.write(Path.of("ambiguous.sql"), "SELECT primary_app.refactor_probe(src.contact) FROM rename_inputs src;");
            var unqualifiedSource = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> unqualifiedSource.prepareRoutineRename(unqualifiedSource.at(references, hit.start()), "refactor_contact", session));
            project.write(Path.of("ambiguous.sql"), "SELECT primary_app.refactor_probe(COALESCE(src.contact, NULL::contact)) "
                    + "FROM primary_app.rename_inputs src;");
            var nestedUnqualified = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> nestedUnqualified.prepareRoutineRename(
                    nestedUnqualified.at(references, hit.start()), "refactor_contact", session));
            Files.delete(root.resolve("ambiguous.sql"));
            sql.execute("ALTER TABLE primary_app.rename_inputs ALTER COLUMN contact TYPE int USING NULL::int");
            rejectProjectRename(() -> SqlProjectSymbols.apply(project, initial, session));
            sql.execute("ALTER TABLE primary_app.rename_inputs ALTER COLUMN contact TYPE primary_app.contact USING NULL::primary_app.contact");
            sql.execute("CREATE OR REPLACE FUNCTION primary_app.refactor_probe(value primary_app.contact) "
                    + "RETURNS int LANGUAGE sql AS $$ SELECT 3 $$");
            rejectProjectRename(() -> SqlProjectSymbols.apply(project, initial, session));
            var proposed = index.prepareRoutineRename(hit, "refactor_contact", session);
            SqlProjectSymbols.apply(project, proposed, session);
            var renamed = project.read(references).text();
            if (!renamed.contains("primary_app.\"refactor_contact\"(NULL::primary_app.contact)")
                    || !renamed.contains("primary_app.\"refactor_contact\"(src.contact)")
                    || !renamed.contains("primary_app.\"refactor_contact\"(CASE WHEN true")
                    || !renamed.contains("primary_app.\"refactor_contact\"((COALESCE(ARRAY[")
                    || !renamed.contains("primary_app.refactor_probe(src.number)")
                    || !renamed.contains("primary_app.refactor_probe(COALESCE(src.number, 0))")
                    || !renamed.contains("primary_app.refactor_probe(42)")
                    || !renamed.contains("'primary_app.refactor_probe'"))
                throw new AssertionError("Rename edited a different overload or a string: " + renamed);
            try (var row = sql.executeQuery("SELECT primary_app.refactor_probe(NULL::primary_app.contact)")) {
                if (!row.next() || row.getInt(1) != 3) throw new AssertionError("File changes wrote to the database");
            }
            sql.execute("SET search_path TO pg_catalog");
            try {
                sql.execute(proposed.catalogSql());
            } finally {
                sql.execute("SET search_path TO primary_app, secondary_app");
            }
            try (var row = sql.executeQuery("SELECT primary_app.refactor_contact(NULL::primary_app.contact), primary_app.refactor_probe(42)")) {
                if (!row.next() || row.getInt(1) != 3 || row.getInt(2) != 2)
                    throw new AssertionError("Catalog SQL renamed the wrong overload");
            }
            try (var row = sql.executeQuery("SELECT primary_app.refactor_contact(src.contact), primary_app.refactor_probe(src.number) FROM primary_app.rename_inputs src")) {
                if (!row.next() || row.getInt(1) != 3 || row.getInt(2) != 2)
                    throw new AssertionError("Renamed column calls selected the wrong overload");
            }
            try (var row = sql.executeQuery("""
                    SELECT primary_app.refactor_contact(CASE WHEN true THEN src.contact ELSE NULL::primary_app.contact END),
                           primary_app.refactor_contact((COALESCE(ARRAY[src.contact], ARRAY[NULL::primary_app.contact]))[1]),
                           primary_app.refactor_probe(COALESCE(src.number, 0))
                    FROM primary_app.rename_inputs src
                    """)) {
                if (!row.next() || row.getInt(1) != 3 || row.getInt(2) != 3 || row.getInt(3) != 2)
                    throw new AssertionError("Catalog execution changed the conditional call's overload");
            }
        }
        System.out.println("PostgreSQL project rename: OK (conditional and array arguments, qualified sources, permissions, drift, dynamic SQL and catalog DDL)");
    }

    private static void verifyDynamicProjectRename(com.nexodb.tools.SqlProjectService project, Path root,
                                                  JdbcSession session, Path references, int caret) throws Exception {
        Path file = Path.of("dynamic.sql");
        try {
            project.write(file, """
                    -- The identifier is assembled at runtime.
                    DO $body$
                    BEGIN
                        EXECUTE format('SELECT %I.%I(42)', 'primary_app', 'refactor_' || 'probe');
                    END
                    $body$;
                    """);
            var index = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            try {
                index.prepareRoutineRename(index.at(references, caret), "refactor_contact", session);
                throw new AssertionError("A computed dynamic command was accepted");
            } catch (java.io.IOException expected) {
                if (!expected.getMessage().contains("dynamic.sql:4")) throw expected;
            }

            project.write(file, "DO $body$ BEGIN EXECUTE $$SELECT primary_app.refactor_probe(42)$$; END $body$;");
            var literalReference = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> literalReference.prepareRoutineRename(literalReference.at(references, caret), "refactor_contact", session));

            project.write(file, """
                    DO $body$
                    BEGIN
                        EXECUTE pg_catalog.format('SELECT %L::int', '1');
                        EXECUTE pg_catalog.format('SELECT %I FROM (VALUES (1)) AS t(v)', 'v');
                    END
                    $body$;
                    """);
            var unrelated = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            var plan = unrelated.prepareRoutineRename(unrelated.at(references, caret), "refactor_contact", session);
            if (plan.edits().stream().anyMatch(edit -> edit.file().equals(file)))
                throw new AssertionError("An independent constant command was changed");
            try (var statement = session.connection().createStatement()) {
                statement.execute(project.read(file).text());
            }
            project.write(file, """
                    DO $body$ BEGIN
                        EXECUTE pg_catalog.format('SELECT %I.%I(42)', 'primary_app', 'refactor_probe');
                    END $body$;
                    """);
            var formatReference = SqlProjectSymbols.index(project, DatabaseType.POSTGRESQL);
            rejectProjectRename(() -> formatReference.prepareRoutineRename(formatReference.at(references, caret),
                    "refactor_contact", session));
            System.out.println("PostgreSQL project dynamic SQL: OK (literal format, computed names blocked)");
        } finally {
            Files.deleteIfExists(root.resolve(file));
        }
    }

    private static void rejectProjectRename(ProjectAction action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Expected project rename to stop");
        } catch (java.io.IOException expected) {
            // No file change is authorized by an ambiguous or stale preview.
        }
    }

    @FunctionalInterface
    private interface ProjectAction { void run() throws Exception; }

    private static void verifyConditionalArguments(JdbcSession session) throws Exception {
        record Example(String expression, String type) {}
        var examples = java.util.List.of(
                new Example("CASE WHEN true THEN 1 WHEN false THEN 2147483648 ELSE NULL END", "bigint"),
                new Example("CASE 2 WHEN 1 THEN CASE WHEN false THEN 1 ELSE 2.5 END ELSE 4::numeric END", "numeric"),
                new Example("CASE WHEN (1 + 2) = 3 THEN 2 ELSE 3 END + 1", "integer"),
                new Example("CASE WHEN EXISTS (SELECT 1 AS end) THEN 2 ELSE 3 END", "integer"),
                new Example("CASE WHEN true THEN 1 ELSE 2 END::bigint", "bigint"),
                new Example("CASE WHEN true THEN ARRAY[1] ELSE ARRAY[2] END", "integer[]"),
                new Example("CASE WHEN true THEN 'THEN ELSE END' ELSE 'otro' END", "text"),
                new Example("CASE WHEN true THEN NULL END", "text"),
                new Example("COALESCE(NULL, 2::bigint, 3)", "bigint"),
                new Example("COALESCE('texto'::text, 'otro')", "text"),
                new Example("COALESCE(NULL::primary_app.\"CaseCode\", NULL)", "text"),
                new Example("CASE WHEN true THEN NULL::primary_app.\"CaseCode\" END", "text"));
        try (var sql = session.connection().createStatement()) {
            for (var example : examples) {
                require(session, "SELECT mix(" + example.expression() + ")", "primary_app", example.type(), false);
                try (var rows = sql.executeQuery("SELECT pg_typeof(" + example.expression() + ")::text")) {
                    if (!rows.next() || !example.type().equals(rows.getString(1))) {
                        throw new AssertionError("The inferred conditional type differs from PostgreSQL: " + example);
                    }
                }
            }
            sql.execute("CREATE FUNCTION primary_app.\"coalesce\"(int) RETURNS int LANGUAGE sql AS $$ SELECT $1 $$");
            require(session, "SELECT primary_app.coalesce(1)", "primary_app", "integer", false);
            require(session, "SELECT \"coalesce\"(1)", "primary_app", "integer", false);
            var domain = "CASE WHEN true THEN 'A'::primary_app.\"CaseCode\" ELSE 'B'::primary_app.\"CaseCode\" END";
            var match = require(session, "SELECT pick(" + domain + ")", "primary_app", "text", false);
            if (!"\"CaseCode\"".equals(match.parameters().get(0).type())) {
                throw new AssertionError("An identical domain must retain its identity");
            }
            try (var rows = sql.executeQuery("SELECT pick(" + domain + "), pg_typeof(" + domain + ")::text")) {
                if (!rows.next() || !"one".equals(rows.getString(1)) || !"\"CaseCode\"".equals(rows.getString(2))) {
                    throw new AssertionError("PostgreSQL chose another conditional domain overload");
                }
            }
        }
        require(session, "SELECT mix(CASE WHEN true THEN 'default'::text "
                + "ELSE describe('A'::primary_app.\"CaseCode\") END)", "primary_app", "text", false);
        require(session, "SELECT mix(CASE WHEN true THEN 1 ELSE 'not an integer' END)", null, null, true);
        require(session, "SELECT mix(CASE WHEN true THEN 1 ELSE 'str'::text END)", null, null, true);
        require(session, "SELECT mix(CASE WHEN true THEN 1)", null, null, true);
        require(session, "SELECT mix(COALESCE(NULL, 1, ))", null, null, true);
        System.out.println("PostgreSQL conditional signatures: OK (CASE, COALESCE, typed NULL, OIDs and conservative ambiguity)");
    }

    private static void verifyCompositeArguments(JdbcSession session) throws Exception {
        try (var sql = session.connection().createStatement()) {
            sql.execute("CREATE TYPE primary_app.contact AS (\"Code\" secondary_app.\"CaseCode\", obsolete int)");
            sql.execute("ALTER TYPE primary_app.contact DROP ATTRIBUTE obsolete");
            sql.execute("CREATE DOMAIN primary_app.code_list AS primary_app.\"CaseCode\"[]");
            sql.execute("CREATE TYPE primary_app.profile AS (\"Contact\" primary_app.contact, codes primary_app.code_list)");
            sql.execute("CREATE DOMAIN primary_app.profile_domain AS primary_app.profile");
            sql.execute("CREATE TABLE primary_app.profiles(details primary_app.profile_domain, private_details primary_app.profile)");
            sql.execute("CREATE FUNCTION primary_app.make_contact() RETURNS primary_app.contact LANGUAGE sql AS $$ "
                    + "SELECT ROW('A')::primary_app.contact $$");
            sql.execute("INSERT INTO primary_app.profiles VALUES "
                    + "(ROW(make_contact(), ARRAY['B'::primary_app.\"CaseCode\"])::primary_app.profile, NULL)");
            sql.execute("CREATE ROLE signature_reader");
            sql.execute("GRANT USAGE ON SCHEMA primary_app, secondary_app TO signature_reader");
            sql.execute("GRANT SELECT (details) ON primary_app.profiles TO signature_reader");
            sql.execute("SET ROLE signature_reader");
            try {
                String source = " FROM primary_app.profiles p";
                var member = require(session, "SELECT pick((p.details).\"Contact\".\"Code\")" + source,
                        "primary_app", "text", false);
                if (!"secondary_app.\"CaseCode\"".equals(member.parameters().get(0).type()))
                    throw new AssertionError("A nested field lost its domain OID");
                require(session, "SELECT pick((make_contact()).\"Code\")", "primary_app", "text", false);
                require(session, "SELECT pick((CAST(NULL AS contact)).\"Code\")", "primary_app", "text", false);
                require(session, "SELECT pick((p.details).codes[1])" + source, "primary_app", "text", false);
                var slice = require(session, "SELECT pick((p.details).codes[:1])" + source, "primary_app", "text", false);
                if (!"\"CaseCode\"[]".equals(slice.parameters().get(0).type()))
                    throw new AssertionError("A slice through a domain must have the underlying array type");
                require(session, "SELECT pick((p.private_details).\"Contact\".\"Code\")" + source, null, null, true);
                require(session, "SELECT pick(CASE WHEN true THEN (p.details).\"Contact\".\"Code\" "
                        + "ELSE (p.private_details).\"Contact\".\"Code\" END)" + source, null, null, true);
                require(session, "SELECT mix((p.details).\"Contact\".obsolete)" + source, null, null, true);
                require(session, "SELECT pick((p.details).contact.\"Code\")" + source, null, null, true);
                require(session, "SELECT mix((1).anything)", null, null, true);
                try (var rows = sql.executeQuery("""
                        SELECT pick((details)."Contact"."Code"), pick((make_contact())."Code"),
                               pick((details).codes[1]), pick((details).codes[:1])
                        FROM primary_app.profiles
                        """)) {
                    if (!rows.next() || !"two".equals(rows.getString(1)) || !"two".equals(rows.getString(2))
                            || !"one".equals(rows.getString(3)) || !"array".equals(rows.getString(4)))
                        throw new AssertionError("The inspected composite fields did not agree with PostgreSQL");
                }
            } finally {
                sql.execute("RESET ROLE");
            }
        }
    }

    private static SqlRoutineSignatures.Signature require(JdbcSession session, String sql, String schema,
                                                            String result, boolean ambiguous) throws Exception {
        int caret = sql.indexOf('(') + 1;
        var value = SqlRoutineSignatures.resolve(session, sql, caret);
        var match = value.exact();
        if (ambiguous ? match != null || value.signatures().isEmpty()
                : match == null || !schema.equals(match.schema()) || !result.equals(match.result())) {
            throw new AssertionError(sql + " returned " + value);
        }
        return match;
    }
}
