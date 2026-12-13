package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import java.nio.file.Path;

public final class NativeSqlServerRoutineSignatureTest {
    public static void main(String[] args) throws Exception {
        boolean developer = args.length == 4 && args[0].equals("--developer");
        int offset = developer ? 1 : 0;
        if (args.length != 4) throw new AssertionError("Disposable fixture arguments required");
        int port = Integer.parseInt(args[offset]);
        String marker = args[offset + 1];
        if (port < 1024 || port > 65535 || port == 1433 || !marker.matches("[0-9a-f]{32}")) {
            throw new AssertionError("Invalid lab target");
        }
        String password = developer ? System.getenv("MSSQL_SA_PASSWORD") : "";
        if (developer && (password == null || !password.matches("QA1[0-9a-f]{32}")))
            throw new AssertionError("Missing disposable Developer password");
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("sqlserver-routines", "Disposable SQL Server routine fixture", DatabaseType.SQLSERVER,
                "127.0.0.1", port, "master", developer ? "sa" : "", url, DatabaseType.SQLSERVER.driverClass(),
                Path.of(args[offset + 2]).toAbsolutePath().toString(),
                developer ? AuthenticationMode.DATABASE : AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        try (var session = JdbcSession.open(profile, password.toCharArray())) {
            var connection = session.connection();
            if (!marker.equals(StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    || !(developer ? "3" : "4").equals(StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')"))
                    || developer && !StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('Edition')").contains("Developer")) {
                throw new AssertionError("Missing disposable fixture");
            }
            if (developer) {
                System.out.println("SQL Server Developer " + StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('ProductVersion')"));
                verifyNativeTypeArguments(session);
                verifyCatalogQualifiedRename(session, java.nio.file.Files.createTempDirectory("adisdb-catalog-review-"));
                return;
            }
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE FUNCTION dbo.routine_catalog_qa(@code int) RETURNS int AS BEGIN RETURN @code END");
                statement.execute("CREATE FUNCTION dbo.qa_decimal(@p decimal(10,2)) RETURNS decimal(12,2) AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_total(@p decimal(12,2)) RETURNS decimal(12,2) AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_big(@p bigint) RETURNS bigint AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_unicode(@p nvarchar(10)) RETURNS nvarchar(10) AS BEGIN RETURN @p END");
                statement.execute("CREATE TYPE dbo.[Branch Code] FROM nvarchar(12) NULL");
                statement.execute("CREATE TABLE dbo.other_branches(code dbo.[Branch Code])");
                connection.setCatalog("adisdb_diagram");
                statement.execute("CREATE FUNCTION dbo.routine_catalog_qa(@code int) RETURNS bigint AS BEGIN RETURN @code END");
                statement.execute("CREATE TYPE sales.[Branch Code] FROM nvarchar(12) NULL");
                statement.execute("CREATE FUNCTION sales.typed_argument(@code sales.[Branch Code]) RETURNS nvarchar(12) AS BEGIN RETURN @code END");
                statement.execute("CREATE FUNCTION sales.return_code(@code sales.[Branch Code]) RETURNS sales.[Branch Code] AS BEGIN RETURN @code END");
                statement.execute("CREATE TABLE sales.branches(public_code sales.[Branch Code], private_code sales.[Branch Code])");
                statement.execute("INSERT INTO sales.branches VALUES (N'A1', N'B2')");
                statement.execute("CREATE USER adisdb_branch_reader WITHOUT LOGIN");
                statement.execute("GRANT SELECT ON OBJECT::sales.branches(public_code) TO adisdb_branch_reader");
                statement.execute("GRANT EXECUTE ON OBJECT::sales.typed_argument TO adisdb_branch_reader");
                statement.execute("GRANT REFERENCES ON TYPE::sales.[Branch Code] TO adisdb_branch_reader");
                statement.execute("CREATE FUNCTION sales.rows_for_customer(@code int) RETURNS TABLE AS RETURN(SELECT @code AS code)");
            } finally {
                connection.setCatalog("master");
            }
            verifyXmlArguments(session);
            verifyNativeTypeArguments(session);
            requireReturn(session, "SELECT dbo.routine_catalog_qa(1)", "int");
            requireReturn(session, "SELECT [adisdb_diagram].[dbo].[routine_catalog_qa](1)", "bigint");
            requireReturn(session, "SELECT [master].[dbo].[routine_catalog_qa](1)", "int");
            requireReturn(session, "SELECT dbo.qa_total(dbo.qa_decimal(CAST(15 AS decimal(10,2))))", "decimal(12, 2)");
            requireReturn(session, "SELECT dbo.qa_unicode(N'Á')", "nvarchar(10)");
            var compatible = SqlRoutineSignatures.resolve(session, "SELECT dbo.qa_big(1)", 13);
            if (compatible.compatible() == null || compatible.exact() != null)
                throw new AssertionError("Expected integer widening: " + compatible);
            var incomplete = SqlRoutineSignatures.resolve(session, "SELECT dbo.qa_big(", 18);
            if (incomplete.signatures().size() != 1 || incomplete.exact() != null)
                throw new AssertionError("Expected candidates while typing: " + incomplete);
            var alias = SqlRoutineSignatures.resolve(session, "SELECT [adisdb_diagram].sales.typed_argument('A')", 33);
            if (alias.exact() != null || alias.signatures().size() != 1
                    || !"[sales].[Branch Code]".equals(alias.signatures().get(0).parameters().get(0).type())
                    || !"nvarchar(12)".equals(alias.signatures().get(0).result())) {
                throw new AssertionError("Alias and length must appear without marking a known overload: " + alias);
            }
            requireReturn(session, "SELECT * FROM adisdb_diagram.sales.rows_for_customer(1)", "TABLE");
            String call = "SELECT [adisdb_diagram].sales.typed_argument(";
            String source = " FROM [adisdb_diagram].sales.branches b";
            String typed = call + "b.public_code)" + source;
            requireReturn(session, typed, "nvarchar(12)");
            requireReturn(session, call + "[adisdb_diagram].sales.return_code(b.public_code))" + source, "nvarchar(12)");
            if (!"A1".equals(StoredObjectService.scalar(connection, typed)))
                throw new AssertionError("SQL Server did not return the fixture column");
            requireUnknown(session, call + "o.code) FROM dbo.other_branches o", "[dbo].[Branch Code]");
            requireUnknown(session, call + "public_code)" + source + " CROSS JOIN [adisdb_diagram].sales.branches c", "?");
            connection.setCatalog("adisdb_diagram");
            try (var statement = connection.createStatement()) {
                statement.execute("EXECUTE AS USER = 'adisdb_branch_reader'");
                try {
                    requireReturn(session, "SELECT sales.typed_argument(b.public_code) FROM sales.branches b", "nvarchar(12)");
                    requireUnknown(session, "SELECT sales.typed_argument(b.private_code) FROM sales.branches b", "?");
                } finally {
                    statement.execute("REVERT");
                }
            } finally {
                connection.setCatalog("master");
            }
            try (var reader = session.openAuxiliary(true)) {
                var answer = SqlRoutineSignatures.resolve(session, reader, "SELECT dbo.routine_catalog_qa(1)", 15);
                if (answer.exact() == null) throw new AssertionError("Same-context auxiliary lookup failed");
                try (var statement = connection.createStatement()) {
                    statement.execute("CREATE USER adisdb_lookup_limited WITHOUT LOGIN");
                    statement.execute("EXECUTE AS USER = 'adisdb_lookup_limited'");
                    try {
                        SqlRoutineSignatures.resolve(session, reader, "SELECT dbo.routine_catalog_qa(1)", 15);
                        throw new AssertionError("The auxiliary connection exposed results outside the active user");
                    } catch (java.sql.SQLException expected) {
                        if (!expected.getMessage().contains("usuario activo")) throw expected;
                    } finally {
                        statement.execute("REVERT");
                    }
                }
            }
            if (!"master".equals(connection.getCatalog())) throw new AssertionError("The catalog lookup changed the editor database");
            verifyProjectRename(session, Path.of(args[3]).resolve("sql-project"));
            verifyTableValuedRename(session, Path.of(args[3]).resolve("table-functions"));
            verifySpatialProjectRename(session, Path.of(args[3]).resolve("spatial-function"));
            verifyCatalogQualifiedRename(session, Path.of(args[3]).resolve("catalog-qualified"));
            com.nexodb.ui.NativeRoutineSignatureWindowTest.verifySqlServer(session);
        }
        System.out.println("NativeSqlServerRoutineSignatureTest: OK (column and return alias identities, cross-database names, "
                + "ambiguity, column grants, table-valued result, active user and unchanged catalog)");
    }

    private static void verifyCatalogQualifiedRename(JdbcSession session, Path root) throws Exception {
        var connection = session.connection();
        String source = "CREATE FUNCTION dbo.project_catalog_value(@n int) RETURNS int AS BEGIN RETURN @n + 10 END;";
        String sibling = source.replace("+ 10", "+ 20");
        Path declaration = Path.of("definition.sql"), references = Path.of("consumers.sql"), other = Path.of("other.sql");
        String body = """
                USE [adisdb_diagram]
                GO
                SELECT [master].[dbo].[project_catalog_value](1), dbo.project_catalog_value(2),
                       [adisdb_diagram].dbo.project_catalog_value(3);
                USE [master];
                /* Outer /* Inner */ USE [adisdb_diagram]; */
                SELECT dbo.project_catalog_value(4);
                """;
        var project = com.nexodb.tools.SqlProjectService.create(root, "Disposable catalog-qualified project");
        try (var sql = connection.createStatement()) {
            sql.execute(source);
            connection.setCatalog("adisdb_diagram");
            sql.execute(sibling);
            sql.execute("CREATE VIEW dbo.project_catalog_consumer AS SELECT [master].dbo.project_catalog_value(7) AS result;");
            sql.execute("CREATE VIEW dbo.project_catalog_local AS SELECT dbo.project_catalog_value(8) AS result;");
            connection.setCatalog("master");
            project.write(declaration, source);
            project.write(references, body);
            String otherSource = "USE [adisdb_diagram];\nGO\n" + sibling;
            project.write(other, otherSource);
            var index = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
            var selected = index.at(declaration, source.indexOf("project_catalog_value"));
            if (index.routineUses(selected, session).size() != 3)
                throw new AssertionError("Incorrect reference set for a catalog-qualified function");

            var explicit = index.at(references, body.indexOf("project_catalog_value"));
            var foreign = index.at(references, body.indexOf("project_catalog_value(2)"));
            var plan = index.prepareRoutineRename(explicit, "project_catalog_next", session);
            if (plan.edits().size() != 2 || plan.retirementSql().isBlank() || !SqlProjectSymbols.canReviewRoutine(session, explicit))
                throw new AssertionError("Incomplete review started from a three-part reference");
            rejectProjectRename(() -> index.prepareRoutineRename(foreign, "project_catalog_next", session));

            Path ambiguous = Path.of("unresolved.sql");
            for (String text : java.util.List.of(
                    "IF 1 = 1 USE adisdb_diagram;",
                    "IF 1 = 0 BEGIN SELECT 1; USE adisdb_diagram; END;",
                    "PRINT N'initial'\nIF 1 = 0 BEGIN SELECT 1; USE adisdb_diagram; END;",
                    "USE adisdb_diagram\nGO 0\nSELECT dbo.project_catalog_value(1);",
                    ":connect SomeOtherServer\nSELECT dbo.project_catalog_value(1);",
                    "SELECT linked.master.dbo.project_catalog_value(7);",
                    "SELECT [missing_catalog].dbo.project_catalog_value(7);",
                    "SELECT [master].dbo.project_catalog_value(7) FROM sys.objects AS [master];",
                    "SELECT [master].dbo.project_catalog_next(7);")) {
                project.write(ambiguous, text);
                var unresolved = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
                rejectProjectRename(() -> unresolved.prepareRoutineRename(
                        unresolved.at(declaration, selected.start()), "project_catalog_next", session));
            }
            project.write(ambiguous, "");
            var reviewed = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
            var ready = reviewed.prepareRoutineRename(reviewed.at(references, explicit.start()), "project_catalog_next", session);
            SqlProjectSymbols.apply(project, ready, session);
            String changed = project.read(references).text();
            if (!changed.equals(body.replace("[master].[dbo].[project_catalog_value](1)", "[master].[dbo].[project_catalog_next](1)")
                    .replace("SELECT dbo.project_catalog_value(4)", "SELECT dbo.[project_catalog_next](4)"))
                    || !otherSource.equals(project.read(other).text()))
                throw new AssertionError("The preview changed qualified prefixes or references to the other database: " + changed);
            requireMigrationStatus(sql, ready.catalogSql(), "ready");
            requireRejected(sql, ready.retirementSql(), 51024);
            connection.setCatalog("adisdb_diagram");
            if (!"17".equals(StoredObjectService.scalar(connection, "SELECT result FROM dbo.project_catalog_consumer"))
                    || !"22".equals(StoredObjectService.scalar(connection, "SELECT dbo.project_catalog_value(2)")))
                throw new AssertionError("The original function or foreign homonym was altered");
            sql.execute("ALTER VIEW dbo.project_catalog_consumer AS SELECT [master].dbo.project_catalog_next(7) AS result;");
            sql.execute("CREATE SYNONYM dbo.project_catalog_alias FOR [master].[dbo].[project_catalog_value];");
            connection.setCatalog("master");
            requireRejected(sql, ready.retirementSql(), 51024);
            connection.setCatalog("adisdb_diagram");
            sql.execute("DROP SYNONYM dbo.project_catalog_alias;");
            sql.execute("CREATE PROCEDURE dbo.project_catalog_dynamic AS "
                    + "EXEC sys.sp_executesql N'SELECT [master].dbo.project_catalog_value(7)';");
            connection.setCatalog("master");
            requireRejected(sql, ready.retirementSql(), 51024);
            connection.setCatalog("adisdb_diagram");
            sql.execute("DROP PROCEDURE dbo.project_catalog_dynamic;");
            connection.setCatalog("master");
            requireMigrationStatus(sql, ready.retirementSql(), "retired");
            connection.setCatalog("adisdb_diagram");
            if (!"17".equals(StoredObjectService.scalar(connection, "SELECT result FROM dbo.project_catalog_consumer"))
                    || !"28".equals(StoredObjectService.scalar(connection, "SELECT result FROM dbo.project_catalog_local")))
                throw new AssertionError("The migrated consumer did not retain its value");
        } finally {
            connection.setCatalog("master");
        }
        System.out.println("SQL Server catalog-qualified rename: OK (USE, both reference forms, foreign homonym preserved, "
                + "cross-catalog dependency blocked retirement until its consumer migrated)");
    }

    private static void verifySpatialProjectRename(JdbcSession session, Path root) throws Exception {
        String declaration = "CREATE FUNCTION dbo.spatial_path_length(@line geometry) RETURNS float "
                + "AS BEGIN RETURN @line.STLength() END;";
        String invocation = "SELECT dbo.spatial_path_length(geometry::STGeomFromText('LINESTRING (0 0, 3 4)', 0));";
        var project = com.nexodb.tools.SqlProjectService.create(root, "Disposable spatial function");
        Path routines = Path.of("functions.sql"), queries = Path.of("queries.sql");
        try (var sql = session.connection().createStatement()) {
            sql.execute(declaration);
            project.write(routines, declaration);
            project.write(queries, invocation);
            requireReturn(session, invocation, "float");
            var index = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
            var selected = index.at(queries, invocation.indexOf("spatial_path_length"));
            var plan = index.prepareRoutineRename(selected, "reviewed_path_length", session);
            if (plan.edits().size() != 2 || plan.catalogSql().isBlank() || plan.retirementSql().isBlank())
                throw new AssertionError("Missing reviewed files or SQL for the spatial function");
            SqlProjectSymbols.apply(project, plan, session);
            requireMigrationStatus(sql, plan.catalogSql(), "ready");
            String edited = project.read(queries).text();
            requireReturn(session, edited, "float");
            try (var result = sql.executeQuery(edited)) {
                if (!result.next() || result.getDouble(1) != 5)
                    throw new AssertionError("The deployed spatial function returned a different length");
            }
            requireMigrationStatus(sql, plan.retirementSql(), "retired");
            if (!"1".equals(StoredObjectService.scalar(session.connection(),
                    "SELECT CASE WHEN OBJECT_ID(N'dbo.spatial_path_length') IS NULL THEN 1 ELSE 0 END")))
                throw new AssertionError("The original spatial function was not retired");
        }
        System.out.println("SQL Server spatial rename: OK (two files, exact geometry input, "
                + "reviewed deployment, length 5 and retirement)");
    }

    private static void verifyTableValuedRename(JdbcSession session, Path root) throws Exception {
        record Example(String name, String body) {}
        var examples = java.util.List.of(
                new Example("qa_inline", "RETURNS TABLE AS RETURN (SELECT @n AS n);"),
                new Example("qa_multistatement", "RETURNS @result TABLE (n int NOT NULL) "
                        + "AS BEGIN INSERT INTO @result VALUES (@n); RETURN; END;"));
        try (var sql = session.connection().createStatement()) {
            for (var example : examples) {
                String oldName = example.name(), newName = oldName + "_renamed";
                String definition = "CREATE FUNCTION dbo." + oldName + "(@n int) " + example.body();
                String call = "SELECT n FROM dbo." + oldName + "(19);";
                sql.execute(definition);
                var project = com.nexodb.tools.SqlProjectService.create(root.resolve(oldName), "Disposable table function");
                Path source = Path.of("function.sql"), invocation = Path.of("query.sql");
                project.write(source, definition);
                project.write(invocation, call);
                var index = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
                var selected = index.at(invocation, call.indexOf(oldName));
                var plan = index.prepareRoutineRename(selected, newName, session);
                if (plan.edits().size() != 2 || plan.retirementSql().isBlank())
                    throw new AssertionError("Incomplete table-valued rename: " + example);
                SqlProjectSymbols.apply(project, plan, session);
                requireMigrationStatus(sql, plan.catalogSql(), "ready");
                requireMigrationStatus(sql, plan.retirementSql(), "retired");
                if (!"19".equals(StoredObjectService.scalar(session.connection(), project.read(invocation).text())))
                    throw new AssertionError("The deployed table-valued function changed its result");
            }
        }
        System.out.println("SQL Server table-valued rename: OK (inline and multistatement functions)");
    }

    private static void verifyProjectRename(JdbcSession session, Path root) throws Exception {
        var project = com.nexodb.tools.SqlProjectService.create(root, "Disposable T-SQL project");
        Path definition = Path.of("functions.sql"), calls = Path.of("queries.sql");
        String source = "CREATE FUNCTION dbo.project_value(@p int) RETURNS int AS BEGIN RETURN @p END;";
        String references = "SELECT dbo.project_value(7), archive.project_value(8);";
        var dialect = DatabaseType.SQLSERVER;
        try (var sql = session.connection().createStatement()) {
            sql.execute("CREATE SCHEMA archive");
            sql.execute(source);
            sql.execute("CREATE FUNCTION archive.project_value(@p int) RETURNS int AS BEGIN RETURN @p + 10 END;");
            sql.execute("CREATE USER adisdb_rename_reader WITHOUT LOGIN");
            sql.execute("CREATE USER adisdb_rename_denied WITHOUT LOGIN");
            sql.execute("GRANT EXECUTE ON OBJECT::dbo.project_value TO adisdb_rename_reader WITH GRANT OPTION");
            sql.execute("DENY EXECUTE ON OBJECT::dbo.project_value TO adisdb_rename_denied");
            project.write(definition, source);
            project.write(calls, references);
            var index = SqlProjectSymbols.index(project, dialect);
            var selected = index.at(calls, references.indexOf("project_value"));
            if (!SqlProjectSymbols.canReviewRoutine(session, selected)) throw new AssertionError("Catalog flow unavailable");
            var uses = index.routineUses(selected, session);
            if (uses.size() != 2 || !uses.get(0).file().equals(definition))
                throw new AssertionError("Uses included an unrelated function: " + uses);

            var initial = index.prepareRoutineRename(selected, "project_next", session);
            if (initial.edits().size() != 2 || initial.catalogSql().isEmpty() || initial.retirementSql().isEmpty())
                throw new AssertionError("The preview must include two files and separate install and retirement batches");
            rejectProjectRename(() -> index.prepareRoutineRename(selected, "routine_catalog_qa", session));
            sql.execute("EXECUTE AS USER = 'adisdb_lookup_limited'");
            try {
                SqlProjectSymbols.apply(project, initial, session);
                throw new AssertionError("A changed SQL Server user reused the catalog review");
            } catch (java.sql.SQLException expected) {
                if (!expected.getMessage().contains("usuario activo")) throw expected;
                requireRejected(sql, initial.catalogSql(), 51023);
            } finally {
                sql.execute("REVERT");
            }
            sql.execute("ALTER FUNCTION dbo.project_value(@p int) RETURNS int AS BEGIN RETURN @p + 1 END;");
            rejectProjectRename(() -> SqlProjectSymbols.apply(project, initial, session));
            requireRejected(sql, initial.catalogSql(), 51022);
            if (!source.equals(project.read(definition).text()) || !references.equals(project.read(calls).text()))
                throw new AssertionError("A stale catalog preview updated at least one file");

            Path opaque = Path.of("maintenance.sql");
            for (String body : java.util.List.of(
                    "DECLARE @batch nvarchar(max) = N'SELECT dbo.project_' + N'value(99)'; EXEC sys.sp_executesql @batch;",
                    "EXEC sys.sp_executesql @stmt=N'SELECT dbo.project_value(99)';",
                    "SELECT linked.master.dbo.project_value(99);",
                    "SET QUOTED_IDENTIFIER OFF; SELECT \"synthetic literal\";")) {
                project.write(opaque, body);
                var unsafe = SqlProjectSymbols.index(project, dialect);
                rejectProjectRename(() -> unsafe.prepareRoutineRename(unsafe.at(calls, selected.start()), "project_next", session));
            }
            if ("1".equals(StoredObjectService.scalar(session.connection(),
                    "SELECT CASE WHEN N'PROJECT_VALUE' = N'project_value' THEN 1 ELSE 0 END"))) {
                project.write(opaque, "SELECT dbo.PROJECT_VALUE(99);");
                var caseVariant = SqlProjectSymbols.index(project, dialect);
                rejectProjectRename(() -> caseVariant.prepareRoutineRename(caseVariant.at(calls, selected.start()),
                        "project_next", session));
            }
            project.write(opaque, "EXEC sys.sp_executesql @stmt = N'SELECT 1';");
            var ready = SqlProjectSymbols.index(project, dialect);
            var plan = ready.prepareRoutineRename(ready.at(calls, selected.start()), "project_next", session);
            Path bundle = root.resolve("function-rename.zip");
            plan.exportFunctionMigration(bundle);
            String install, retire;
            try (var zip = new java.util.zip.ZipFile(bundle.toFile(), java.nio.charset.StandardCharsets.UTF_8)) {
                install = migrationMember(zip, "01-install.sql");
                retire = migrationMember(zip, "02-retire.sql");
                if (zip.size() != 3 || !install.equals(plan.catalogSql()) || !retire.equals(plan.retirementSql())
                        || migrationMember(zip, "README.txt").isBlank())
                    throw new AssertionError("The export changed the reviewed batches");
            }
            SqlProjectSymbols.apply(project, plan, session);
            if (!project.read(definition).text().contains("dbo.[project_next]")
                    || !project.read(calls).text().equals("SELECT dbo.[project_next](7), archive.project_value(8);")
                    || !project.read(opaque).text().equals("EXEC sys.sp_executesql @stmt = N'SELECT 1';"))
                throw new AssertionError("The file rename affected the wrong object or changed an unrelated batch");
            if (!"8".equals(StoredObjectService.scalar(session.connection(), "SELECT dbo.project_value(7)")))
                throw new AssertionError("Applying the source rename changed the catalog");
            if (StoredObjectService.scalar(session.connection(), "SELECT OBJECT_ID(N'dbo.project_next')") != null)
                throw new AssertionError("The catalog unexpectedly contains the new name");
            requireRejected(sql, retire, 51022);
            session.connection().setCatalog("adisdb_diagram");
            try {
                requireRejected(sql, install, 51023);
            } finally {
                session.connection().setCatalog("master");
            }
            sql.execute("BEGIN TRANSACTION");
            try {
                requireRejected(sql, install, 51020, 1);
            } finally {
                sql.execute("ROLLBACK TRANSACTION");
            }
            verifyInstallationLock(session, sql, install);
            sql.execute("GRANT VIEW DEFINITION ON OBJECT::dbo.project_value TO adisdb_rename_reader");
            requireRejected(sql, install, 51022);
            sql.execute("REVOKE VIEW DEFINITION ON OBJECT::dbo.project_value FROM adisdb_rename_reader");
            sql.execute("CREATE FUNCTION dbo.project_next(@p int) RETURNS int AS BEGIN RETURN -1 END;");
            requireRejected(sql, install, 51022);
            if (!"-1".equals(StoredObjectService.scalar(session.connection(), "SELECT dbo.project_next(7)")))
                throw new AssertionError("Installation replaced an unrelated function");
            sql.execute("DROP FUNCTION dbo.project_next");
            sql.execute("SET LOCK_TIMEOUT 2750");
            requireMigrationStatus(sql, install, "ready");
            requireMigrationStatus(sql, install, "ready");
            if (!"2750".equals(StoredObjectService.scalar(session.connection(), "SELECT @@LOCK_TIMEOUT")))
                throw new AssertionError("The installation leaked its lock timeout to the editor session");
            if (!"8".equals(StoredObjectService.scalar(session.connection(), "SELECT dbo.project_next(7)"))
                    || !"8".equals(StoredObjectService.scalar(session.connection(), "SELECT dbo.project_value(7)")))
                throw new AssertionError("The two function names must produce the same result during deployment");
            var signature = SqlRoutineSignatures.resolve(session, "SELECT dbo.project_next(7)", 24);
            if (signature.exact() == null || !"int".equals(signature.exact().result()))
                throw new AssertionError("The deployed function lost its signature");
            sql.execute("EXECUTE AS USER = 'adisdb_rename_reader'");
            try {
                if (!"8".equals(StoredObjectService.scalar(session.connection(), "SELECT dbo.project_next(7)")))
                    throw new AssertionError("The grant did not follow the new name");
            } finally {
                sql.execute("REVERT");
            }
            sql.execute("EXECUTE AS USER = 'adisdb_rename_denied'");
            try {
                requireRejected(sql, "SELECT dbo.project_next(7)", 229);
            } finally {
                sql.execute("REVERT");
            }

            sql.execute("GRANT VIEW DEFINITION ON OBJECT::dbo.project_next TO adisdb_rename_reader");
            requireRejected(sql, retire, 51022);
            sql.execute("REVOKE VIEW DEFINITION ON OBJECT::dbo.project_next FROM adisdb_rename_reader");
            sql.execute("CREATE VIEW dbo.project_consumer AS SELECT dbo.project_value(7) AS result;");
            requireRejected(sql, retire, 51024);
            sql.execute("ALTER VIEW dbo.project_consumer AS SELECT dbo.project_next(7) AS result;");
            sql.execute("CREATE PROCEDURE dbo.project_legacy AS BEGIN EXEC sys.sp_executesql N'SELECT dbo.project_value(7)'; END;");
            requireRejected(sql, retire, 51024);
            sql.execute("DROP PROCEDURE dbo.project_legacy;");
            requireMigrationStatus(sql, retire, "retired");
            if (StoredObjectService.scalar(session.connection(), "SELECT OBJECT_ID(N'dbo.project_value')") != null
                    || !"8".equals(StoredObjectService.scalar(session.connection(), "SELECT result FROM dbo.project_consumer"))
                    || !"18".equals(StoredObjectService.scalar(session.connection(), "SELECT archive.project_value(8)")))
                throw new AssertionError("Retirement broke the migrated consumer or the homonymous function");
            requireRejected(sql, retire, 51021);
            sql.execute("SET LOCK_TIMEOUT -1");
        }
        System.out.println("SQL Server project rename: OK (separate deployment, permissions, lock contention, rollback and dependency-guarded retirement)");
    }

    private static String migrationMember(java.util.zip.ZipFile zip, String name) throws java.io.IOException {
        try (var entry = zip.getInputStream(zip.getEntry(name))) {
            return new String(entry.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void requireMigrationStatus(java.sql.Statement statement, String batch, String status) throws Exception {
        try (var rows = statement.executeQuery(batch)) {
            if (!rows.next() || !status.equals(rows.getString("migration_status"))
                    || rows.getInt("original_object_id") == rows.getInt("replacement_object_id"))
                throw new AssertionError("Missing or unbound migration result: " + status);
        }
    }

    private static void requireRejected(java.sql.Statement statement, String command, int errorCode) throws Exception {
        requireRejected(statement, command, errorCode, 0);
    }

    private static void requireRejected(java.sql.Statement statement, String command, int errorCode,
                                        int expectedTransactionDepth) throws Exception {
        try {
            statement.execute(command);
            throw new AssertionError("Expected SQL Server error " + errorCode);
        } catch (java.sql.SQLException expected) {
            if (expected.getErrorCode() != errorCode) throw expected;
        }
        try (var rows = statement.executeQuery("SELECT @@TRANCOUNT")) {
            if (!rows.next() || rows.getInt(1) != expectedTransactionDepth)
                throw new AssertionError("A rejected batch changed the caller's transaction");
        }
    }

    private static void verifyInstallationLock(JdbcSession session, java.sql.Statement statement, String install)
            throws Exception {
        String objectId = StoredObjectService.scalar(session.connection(), "SELECT OBJECT_ID(N'dbo.project_value')");
        try (var peer = session.openAuxiliary(false);
             var lock = peer.connection().prepareStatement("""
                     BEGIN TRANSACTION;
                     DECLARE @result int;
                     EXEC @result = sys.sp_getapplock @Resource = ?, @LockMode = 'Exclusive', @LockOwner = 'Transaction';
                     SELECT @result;
                     """)) {
            lock.setNString(1, "AdisDB.FunctionRename." + objectId);
            try {
                try (var rows = lock.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) < 0) throw new AssertionError("The concurrent session did not lock the migration");
                }
                requireRejected(statement, install, 51025);
            } finally {
                try (var rollback = peer.connection().createStatement()) {
                    rollback.execute("IF @@TRANCOUNT <> 0 ROLLBACK TRANSACTION");
                }
            }
        }
    }

    @FunctionalInterface
    private interface ProjectAction { void run() throws Exception; }

    private static void rejectProjectRename(ProjectAction action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Expected the rename to stop");
        } catch (java.io.IOException expected) {
            // No project edits should occur for a stale or unresolved reference.
        }
    }

    private static void verifyXmlArguments(JdbcSession session) throws Exception {
        var connection = session.connection();
        String declarations = """
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xs:element name="item" type="xs:int"/>
                </xs:schema>
                """;
        connection.setCatalog("adisdb_diagram");
        try (var sql = connection.createStatement()) {
            sql.execute("CREATE XML SCHEMA COLLECTION sales.Items AS N'" + declarations + "'");
            sql.execute("CREATE XML SCHEMA COLLECTION archive.Items AS N'" + declarations + "'");
            sql.execute("CREATE TABLE sales.documents(payload xml(DOCUMENT sales.Items), "
                    + "fragment xml(CONTENT sales.Items), other_xml xml(DOCUMENT archive.Items), plain xml)");
            sql.execute("INSERT INTO sales.documents VALUES (N'<item>7</item>', N'<item>8</item><item>9</item>', "
                    + "N'<item>10</item>', N'<note/>')");
            sql.execute("CREATE FUNCTION sales.read_item(@value xml(DOCUMENT sales.Items)) RETURNS int "
                    + "AS BEGIN RETURN @value.value('(/item)[1]', 'int') END");
            sql.execute("CREATE FUNCTION sales.echo_item(@value xml(DOCUMENT sales.Items)) "
                    + "RETURNS xml(DOCUMENT sales.Items) AS BEGIN RETURN @value END");
            sql.execute("CREATE FUNCTION sales.read_plain(@value xml) RETURNS int AS BEGIN RETURN 1 END");
            sql.execute("GRANT SELECT ON OBJECT::sales.documents(payload) TO adisdb_branch_reader");
            sql.execute("GRANT EXECUTE ON OBJECT::sales.read_item TO adisdb_branch_reader");
            sql.execute("GRANT REFERENCES ON XML SCHEMA COLLECTION::sales.Items TO adisdb_branch_reader");
            String source = " FROM sales.documents d";
            String typed = "SELECT sales.read_item(d.payload)" + source;
            requireReturn(session, typed, "int");
            requireReturn(session, "SELECT sales.read_item(sales.echo_item(d.payload))" + source, "int");
            requireReturn(session, "SELECT sales.read_plain(d.plain)" + source, "int");
            requireReturn(session, "SELECT sales.read_plain(CAST(N'<note/>' AS xml))", "int");
            var signature = SqlRoutineSignatures.resolve(session, typed, typed.indexOf('(') + 1);
            if (!"xml(DOCUMENT [sales].[Items])".equals(signature.exact().parameters().get(0).type())
                    || !"7".equals(StoredObjectService.scalar(connection, typed)))
                throw new AssertionError("SQL Server and the inspector must agree on the document argument");
            requireUnknown(session, "SELECT sales.read_item(d.other_xml)" + source, "xml(DOCUMENT [archive].[Items])");
            requireUnknown(session, "SELECT sales.read_item(d.fragment)" + source, "xml(CONTENT [sales].[Items])");
            requireUnknown(session, "SELECT sales.read_item(d.plain)" + source, "xml");
            sql.execute("EXECUTE AS USER = 'adisdb_branch_reader'");
            try {
                requireReturn(session, typed, "int");
                requireUnknown(session, "SELECT sales.read_item(d.other_xml)" + source, "?");
            } finally {
                sql.execute("REVERT");
            }
        } finally {
            connection.setCatalog("master");
        }
        requireReturn(session, "SELECT adisdb_diagram.sales.read_item(d.payload) FROM adisdb_diagram.sales.documents d", "int");
        System.out.println("SQL Server XML signatures: OK (document, content, collection identity, nested return and column permissions)");
    }

    private static void verifyNativeTypeArguments(JdbcSession session) throws Exception {
        var connection = session.connection();
        try (var sql = connection.createStatement()) {
            sql.execute("CREATE FUNCTION dbo.qa_geometry(@value geometry) RETURNS geometry AS BEGIN RETURN @value END");
            connection.setCatalog("adisdb_diagram");
            sql.execute("CREATE TABLE sales.locations(planar geometry, globe geography, path hierarchyid)");
            sql.execute("INSERT INTO sales.locations VALUES (geometry::Point(1, 2, 0), geography::Point(1, 2, 4326), hierarchyid::GetRoot())");
            sql.execute("CREATE FUNCTION sales.qa_geometry(@value geometry) RETURNS geometry AS BEGIN RETURN @value END");
            sql.execute("CREATE FUNCTION sales.qa_geography(@value geography) RETURNS geography AS BEGIN RETURN @value END");
            sql.execute("CREATE FUNCTION sales.qa_hierarchy(@value hierarchyid) RETURNS hierarchyid AS BEGIN RETURN @value END");
            sql.execute("CREATE FUNCTION sales.qa_level(@value smallint) RETURNS smallint AS BEGIN RETURN @value END");
            var queries = java.util.List.of(
                    "SELECT sales.qa_geometry(geometry::Point(1, 2, 0))",
                    "SELECT sales.qa_geometry(GEOMETRY::STGeomFromText('POINT (3 4)', 0))",
                    "SELECT sales.qa_geometry(geometry::STGeomFromWKB(0x0101000000000000000000F03F0000000000000040, 0))",
                    "SELECT sales.qa_geography(geography::Point(1, 2, 4326))",
                    "SELECT sales.qa_hierarchy(hierarchyid::Parse(N'/1/'))",
                    "SELECT sales.qa_hierarchy(hierarchyid::GetRoot())",
                    "SELECT sales.qa_hierarchy(CAST(NULL AS hierarchyid))",
                    "SELECT sales.qa_hierarchy(TRY_CAST(NULL AS hierarchyid))",
                    "SELECT sales.qa_geography(CONVERT(geography, NULL))",
                    "SELECT sales.qa_geometry(TRY_CONVERT(geometry, NULL))",
                    "SELECT sales.qa_geometry(l.planar) FROM sales.locations l",
                    "SELECT sales.qa_geometry(sales.qa_geometry(l.planar)) FROM sales.locations l",
                    "SELECT master.dbo.qa_geometry(l.planar) FROM sales.locations l",
                    "SELECT sales.qa_hierarchy(l.path.GetAncestor(0)) FROM sales.locations l",
                    "SELECT sales.qa_geometry(l.planar.STCentroid()) FROM sales.locations l",
                    "SELECT sales.qa_level(l.path.GetLevel()) FROM sales.locations l");
            var failed = new java.util.ArrayList<String>();
            for (var query : queries) {
                int callStart = query.indexOf('(') + 1;
                try (var result = sql.executeQuery(query)) {
                    if (!result.next()) throw new AssertionError("Expected one row for " + query);
                    String nativeType = result.getMetaData().getColumnTypeName(1);
                    var signature = SqlRoutineSignatures.resolve(session, query, callStart);
                    String editor = signature.exact() == null ? "unresolved" : signature.exact().result();
                    System.out.println("SQLSERVER_NATIVE_TYPE: " + query + " engine=" + nativeType + " editor=" + editor);
                    if (!nativeType.equalsIgnoreCase(editor)) failed.add(query);
                }
            }
            if (!failed.isEmpty()) throw new AssertionError("Missing native type signatures: " + failed);
            requireUnknown(session, "SELECT sales.qa_geometry(geometry::Point(1, 2))", "?");
            requireUnknown(session, "SELECT sales.qa_geometry(geometry::Missing(1))", "?");
            requireUnknown(session, "SELECT sales.qa_hierarchy(l.path.Missing()) FROM sales.locations l", "?");
            requireUnknown(session, "SELECT sales.qa_geography(geometry::Point(1, 2, 0))", "geometry");
            requireReturn(session, "SELECT sales.qa_hierarchy(hierarchyid::Parse(N'not a path'))", "hierarchyid");
            sql.execute("CREATE USER adisdb_spatial_reader WITHOUT LOGIN");
            sql.execute("GRANT SELECT ON OBJECT::sales.locations(planar) TO adisdb_spatial_reader");
            sql.execute("GRANT EXECUTE ON OBJECT::sales.qa_geometry TO adisdb_spatial_reader");
            sql.execute("GRANT EXECUTE ON OBJECT::sales.qa_hierarchy TO adisdb_spatial_reader");
            sql.execute("EXECUTE AS USER = 'adisdb_spatial_reader'");
            try {
                requireReturn(session, "SELECT sales.qa_geometry(l.planar.STCentroid()) FROM sales.locations l", "geometry");
                requireUnknown(session, "SELECT sales.qa_hierarchy(l.path.GetAncestor(0)) FROM sales.locations l", "?");
            } finally {
                sql.execute("REVERT");
            }
            System.out.println("SQL Server native type signatures: OK (cross-database CLR identity, restricted columns, "
                    + "invalid methods and metadata-only inference)");
        } finally {
            connection.setCatalog("master");
        }
    }

    private static void requireUnknown(JdbcSession session, String sql, String argument) throws Exception {
        var result = SqlRoutineSignatures.resolve(session, sql, sql.indexOf('(') + 1);
        if (result.exact() != null || result.compatible() != null || !result.arguments().equals(java.util.List.of(argument)))
            throw new AssertionError(sql + " incorrectly resolved to " + result);
    }

    private static void requireReturn(JdbcSession session, String sql, String expected) throws Exception {
        var signature = SqlRoutineSignatures.resolve(session, sql, sql.indexOf('(') + 1);
        if (signature.exact() == null || !expected.equalsIgnoreCase(signature.exact().result())) {
            throw new AssertionError(sql + " expected " + expected + " but saw " + signature);
        }
    }
}
