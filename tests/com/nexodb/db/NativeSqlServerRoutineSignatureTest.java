package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import java.nio.file.Path;

public final class NativeSqlServerRoutineSignatureTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (port < 1024 || port == 1433 || !args[1].matches("[0-9a-f]{32}")) {
            throw new AssertionError("Invalid lab target");
        }
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("localdb-routines", "LocalDB routine fixture", DatabaseType.SQLSERVER,
                "127.0.0.1", port, "master", "", url, DatabaseType.SQLSERVER.driverClass(),
                Path.of(args[2]).toAbsolutePath().toString(), AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            var connection = session.connection();
            if (!args[1].equals(StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    || !"4".equals(StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')"))) {
                throw new AssertionError("Missing disposable fixture");
            }
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE FUNCTION dbo.routine_catalog_qa(@code int) RETURNS int AS BEGIN RETURN @code END");
                statement.execute("CREATE FUNCTION dbo.qa_decimal(@p decimal(10,2)) RETURNS decimal(12,2) AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_total(@p decimal(12,2)) RETURNS decimal(12,2) AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_big(@p bigint) RETURNS bigint AS BEGIN RETURN @p END");
                statement.execute("CREATE FUNCTION dbo.qa_unicode(@p nvarchar(10)) RETURNS nvarchar(10) AS BEGIN RETURN @p END");
                connection.setCatalog("adisdb_diagram");
                statement.execute("CREATE FUNCTION dbo.routine_catalog_qa(@code int) RETURNS bigint AS BEGIN RETURN @code END");
                statement.execute("CREATE TYPE sales.[Branch Code] FROM nvarchar(12) NULL");
                statement.execute("CREATE FUNCTION sales.typed_argument(@code sales.[Branch Code]) RETURNS nvarchar(12) AS BEGIN RETURN @code END");
                statement.execute("CREATE FUNCTION sales.rows_for_customer(@code int) RETURNS TABLE AS RETURN(SELECT @code AS code)");
            } finally {
                connection.setCatalog("master");
            }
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
            com.nexodb.ui.NativeRoutineSignatureWindowTest.verifySqlServer(session);
        }
        System.out.println("NativeSqlServerRoutineSignatureTest: OK (three-part names, homonymous functions, aliases and lengths, table-valued result, active user and unchanged catalog)");
    }

    private static void requireReturn(JdbcSession session, String sql, String expected) throws Exception {
        var signature = SqlRoutineSignatures.resolve(session, sql, sql.indexOf('(') + 1);
        if (signature.exact() == null || !expected.equalsIgnoreCase(signature.exact().result())) {
            throw new AssertionError(sql + " expected " + expected + " but saw " + signature);
        }
    }
}
