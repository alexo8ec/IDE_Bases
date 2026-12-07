package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.model.ConnectionProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public final class NativePostgresDiagramForeignKeysTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path fixture = Path.of(args[1]);
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) throw new AssertionError("Missing disposable fixture");
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + java.net.URLEncoder.encode(fixture.resolve("server.crt").toString(), java.nio.charset.StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("foreign-key-review-fixture", "PostgreSQL FK review fixture",
                DatabaseType.POSTGRESQL, "localhost", port, "postgres", "qa", url,
                DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        try (var session = JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray());
             var sql = session.connection().createStatement()) {
            try (var result = sql.executeQuery("SHOW data_directory")) {
                if (!result.next() || !Files.isSameFile(Path.of(result.getString(1)), fixture.resolve("data"))) {
                    throw new AssertionError("Refusing a database outside the disposable fixture");
                }
            }
            verify(session.connection());
            verifyReview(session);
            verifyCreationAndRemoval(session);
        }
    }

    private static void verifyCreationAndRemoval(JdbcSession session) throws Exception {
        var connection = session.connection();
        String parent = "CREATE TABLE model.review_parent(id int PRIMARY KEY)";
        var key = new ForeignKeyDefinition("model", "change_child", "change_fk", "model", "review_parent",
                List.of(new ForeignKeyDefinition.ColumnPair("parent_id", "id")), "NO ACTION", "NO ACTION");
        try (var command = connection.createStatement(); var other = session.openAuxiliary(false);
             var rival = other.connection().createStatement()) {
            command.execute(parent);
            command.execute("CREATE TABLE model.change_child(id int PRIMARY KEY, parent_id int)");
            command.execute("INSERT INTO model.change_child VALUES (1, NULL)");
            var staleCreation = PostgresForeignKeyReview.prepareCreation(session, key, "\"");
            rival.execute("DROP TABLE model.review_parent");
            rival.execute(parent);
            expectStale(staleCreation, "Las tablas de la relación cambiaron");
            if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "change_child").isEmpty()) {
                throw new AssertionError("A stale creation changed the replacement table");
            }
            var create = PostgresForeignKeyReview.prepareCreation(session, key, "\"");
            if (!"qa".equals(create.account())) throw new AssertionError("Incorrect effective role");
            create.execute();
            expectStale(create, "Vuelve a revisar");
            var removal = PostgresForeignKeyReview.prepareRemoval(session, key, "\"");
            rival.execute(key.dropSql(DatabaseType.POSTGRESQL, "\""));
            rival.execute(key.createSql(DatabaseType.POSTGRESQL, "\""));
            expectStale(removal, "Vuelve a revisar");
            var staleRole = PostgresForeignKeyReview.prepareRemoval(session, key, "\"");
            command.execute("CREATE ROLE review_reader");
            command.execute("GRANT USAGE ON SCHEMA model TO review_reader");
            command.execute("SET ROLE review_reader");
            try {
                expectStale(staleRole, "Vuelve a revisar");
                try {
                    PostgresForeignKeyReview.prepareRemoval(session, key, "\"").execute();
                    throw new AssertionError("Reader removed the foreign key");
                } catch (SQLException denied) {
                    if (!"42501".equals(denied.getSQLState())) throw denied;
                }
            } finally { command.execute("RESET ROLE"); }
            command.execute("ALTER TABLE model.change_child ALTER CONSTRAINT change_fk DEFERRABLE");
            command.execute("COMMENT ON CONSTRAINT change_fk ON model.change_child IS 'fixture'");
            PostgresForeignKeyReview.prepareRemoval(session, key, "\"").execute();
            if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "change_child").isEmpty()
                    || !"1".equals(StoredObjectService.scalar(connection, "SELECT count(*) FROM model.change_child"))
                    || !connection.getAutoCommit()) throw new AssertionError("Reviewed removal changed rows or transaction settings");
        }
        System.out.println("NativePostgresForeignKeyCreateDropReview: OK (recreated parent and key, role drift, reader denied, deferred key and row preserved)");
    }

    private static void expectStale(PostgresForeignKeyReview review, String message) throws SQLException {
        try {
            review.execute();
            throw new AssertionError("A stale or previously consumed review executed");
        } catch (SQLException denied) {
            if (!denied.getMessage().contains(message)) throw denied;
        }
    }

    private static void verifyReview(JdbcSession session) throws Exception {
        var connection = session.connection();
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE model.review_child (x int, y int, CONSTRAINT review_fk FOREIGN KEY (x,y) REFERENCES model.parent(b,a))");
        }
        var previous = ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "review_child").get(0);
        var replacement = new ForeignKeyDefinition("model", "review_child", previous.name(), previous.parentDatabase(),
                previous.parentTable(), previous.columns(), "CASCADE", "CASCADE");
        var stale = ForeignKeyDefinition.reviewPostgresReplacement(session, previous, replacement, "\"");
        try (var statement = connection.createStatement()) {
            statement.execute("SET search_path TO legacy, public");
            try {
                stale.execute();
                throw new AssertionError("The reviewed change followed a modified session context");
            } catch (SQLException denied) {
                if (!denied.getMessage().contains("Vuelve a revisar")) throw denied;
            } finally { statement.execute("RESET search_path"); }
        }
        try {
            stale.execute();
            throw new AssertionError("A refused review was accepted after the context was restored");
        } catch (SQLException denied) {
            if (!denied.getMessage().contains("Vuelve a revisar")) throw denied;
        }
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "review_child").contains(previous)) {
            throw new AssertionError("A stale review changed the constraint");
        }
        var approved = ForeignKeyDefinition.reviewPostgresReplacement(session, previous, replacement, "\"");
        if (!approved.sql().contains("DROP CONSTRAINT") || !approved.sql().contains("ON DELETE CASCADE")) {
            throw new AssertionError("The approved DDL differs from the requested change");
        }
        approved.execute();
        try {
            approved.execute();
            throw new AssertionError("An approval was used twice");
        } catch (SQLException denied) {
            if (!denied.getMessage().contains("Vuelve a revisar")) throw denied;
        }
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "review_child").contains(replacement)) {
            throw new AssertionError("The reviewed DDL was not installed");
        }
        verifyLockContention(session, replacement, previous);
        System.out.println("NativePostgresForeignKeyReview: OK (context drift, preview, approved edit and single-use approval)");
    }

    private static void verifyLockContention(JdbcSession session, ForeignKeyDefinition previous,
                                             ForeignKeyDefinition replacement) throws Exception {
        var connection = session.connection();
        try (var statement = connection.createStatement();
             var rival = session.openAuxiliary(false);
             var rivalStatement = rival.connection().createStatement()) {
            rival.connection().setAutoCommit(false);
            rivalStatement.execute("LOCK TABLE model.review_child IN ACCESS EXCLUSIVE MODE");
            try {
                for (String limit : List.of("0", "150ms")) {
                    statement.execute("SET lock_timeout = '" + limit + "'");
                    var change = ForeignKeyDefinition.reviewPostgresReplacement(session, previous, replacement, "\"");
                    long started = System.nanoTime();
                    try {
                        change.execute();
                        throw new AssertionError("The replacement ignored the competing exclusive lock");
                    } catch (SQLException expected) {
                        if (!"55P03".equals(expected.getSQLState()) || !expected.getMessage().contains("se conservó")) throw expected;
                    }
                    long elapsed = java.time.Duration.ofNanos(System.nanoTime() - started).toMillis();
                    if (elapsed > ("0".equals(limit) ? 7_000 : 2_000)) {
                        throw new AssertionError("Waiting too long to return to the diagram: " + elapsed + " ms");
                    }
                    try (var result = statement.executeQuery("SHOW lock_timeout")) {
                        if (!result.next() || !limit.equals(result.getString(1)) || !connection.getAutoCommit()) {
                            throw new AssertionError("The session did not retain its original lock timeout and transaction mode");
                        }
                    }
                }
            } finally {
                rival.connection().rollback();
                statement.execute("RESET lock_timeout");
            }
        }
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "review_child").contains(previous)) {
            throw new AssertionError("Lock timeout affected the existing foreign key");
        }
        System.out.println("NativePostgresForeignKeyContention: OK (bounded wait, session setting restored, existing FK preserved)");
    }

    static void verify(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA model");
            sql.execute("CREATE SCHEMA legacy");
            sql.execute("CREATE TABLE model.parent (a int, b int, PRIMARY KEY (a,b))");
            sql.execute("CREATE TABLE legacy.parent (a int, b int, PRIMARY KEY (a,b))");
            sql.execute("CREATE TABLE model.child (x int, y int, CONSTRAINT same_fk FOREIGN KEY (x,y) REFERENCES model.parent(b,a) ON UPDATE CASCADE ON DELETE SET NULL)");
            sql.execute("CREATE TABLE model.other_child (x int, y int, CONSTRAINT same_fk FOREIGN KEY (x,y) REFERENCES legacy.parent(a,b) ON DELETE RESTRICT)");

            var childKeys = ForeignKeyDefinition.readAll(connection, DatabaseType.POSTGRESQL, "model", List.of("child"));
            var child = childKeys.stream().filter(key -> key.table().equals("child")).findFirst().orElseThrow();
            var expected = List.of(new ForeignKeyDefinition.ColumnPair("x", "b"), new ForeignKeyDefinition.ColumnPair("y", "a"));
            if (!expected.equals(child.columns()) || !"model".equals(child.parentDatabase())) {
                throw new AssertionError("Composite key maps different columns or schema: " + child);
            }
            if (childKeys.size() != 1) throw new AssertionError("Catalog did not honor selected children: " + childKeys);
            if (!"SET NULL".equals(child.onDelete()) || !"CASCADE".equals(child.onUpdate())) {
                throw new AssertionError("Referential actions differ: " + child);
            }
            var both = ForeignKeyDefinition.readAll(connection, DatabaseType.POSTGRESQL, "model", List.of("child", "other_child"));
            if (both.size() != 2 || both.stream().noneMatch(key -> key.table().equals("other_child")
                    && "legacy".equals(key.parentDatabase()) && "RESTRICT".equals(key.onDelete()))) {
                throw new AssertionError("Duplicate constraint name or cross-schema endpoint was lost: " + both);
            }
            verifyReplacement(connection, child);
            String catalog = connection.getCatalog();
            try {
                sql.execute("SET search_path TO legacy, public");
                if (!"legacy".equals(PostgresSupport.visualSchema(connection, catalog, null))) {
                    throw new AssertionError("The editor did not resolve the active schema");
                }
                if (!"model".equals(PostgresSupport.visualSchema(connection, catalog, "model"))
                        || !"legacy".equals(connection.getSchema())) {
                    throw new AssertionError("The explorer changed the active schema instead of using the selected schema");
                }
                try {
                    PostgresSupport.visualSchema(connection, "adisdb_missing_catalog", "model");
                    throw new AssertionError("An unrelated PostgreSQL database was accepted");
                } catch (SQLException expectedCatalogRejection) {
                    if (!catalog.equals(connection.getCatalog())) throw expectedCatalogRejection;
                }
                sql.execute("SET search_path TO adisdb_missing_schema");
                try {
                    PostgresSupport.visualSchema(connection, catalog, null);
                    throw new AssertionError("An unresolved schema was accepted");
                } catch (SQLException expectedMissingSchema) {
                    if (connection.getSchema() != null) throw expectedMissingSchema;
                }
            } finally { sql.execute("RESET search_path"); }
            System.out.println("NativePostgresDiagramForeignKeysTest: OK ("
                    + connection.getMetaData().getDatabaseProductVersion() + ", composite and cross-schema FK, active and explicit schema, catalog guard)");
        }
    }

    private static void verifyReplacement(Connection connection, ForeignKeyDefinition previous) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE model.empty_parent (a int, b int, PRIMARY KEY (a,b))");
            statement.execute("INSERT INTO model.parent VALUES (7, 9)");
            statement.execute("INSERT INTO model.child VALUES (9, 7)");
        }
        var invalid = new ForeignKeyDefinition("model", "child", previous.name(), "model", "empty_parent",
                previous.columns(), "RESTRICT", "NO ACTION");
        try {
            ForeignKeyDefinition.replacePostgres(connection, previous, invalid, "\"");
            throw new AssertionError("PostgreSQL accepted an orphan after the FK replacement");
        } catch (SQLException expectedViolation) {
            if (!"23503".equals(expectedViolation.getSQLState())) throw expectedViolation;
        }
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "child").contains(previous)
                || !connection.getAutoCommit()) throw new AssertionError("Failed replacement did not restore the original constraint and session");

        var replacement = new ForeignKeyDefinition("model", "child", previous.name(), "model", "parent",
                previous.columns(), "RESTRICT", "NO ACTION");
        ForeignKeyDefinition.replacePostgres(connection, previous, replacement, "\"");
        if (!ForeignKeyDefinition.read(connection, DatabaseType.POSTGRESQL, "model", "child").equals(List.of(replacement))) {
            throw new AssertionError("Native same-name replacement did not retain its definition");
        }

        try {
            ForeignKeyDefinition.replacePostgres(connection, previous, invalid, "\"");
            throw new AssertionError("The replacement accepted an obsolete definition");
        } catch (SQLException stale) {
            if (!stale.getMessage().contains("cambió en el servidor")) throw stale;
        }

        try (var statement = connection.createStatement()) {
            statement.execute("COMMENT ON CONSTRAINT same_fk ON model.child IS 'Retain this comment'");
        }
        try {
            ForeignKeyDefinition.replacePostgres(connection, replacement, previous, "\"");
            throw new AssertionError("A constraint comment was discarded");
        } catch (SQLException commented) {
            if (!commented.getMessage().contains("opciones avanzadas")) throw commented;
        }
        try (var statement = connection.createStatement()) {
            statement.execute("COMMENT ON CONSTRAINT same_fk ON model.child IS NULL");
        }
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE model.child ALTER CONSTRAINT same_fk DEFERRABLE INITIALLY DEFERRED");
        }
        try {
            ForeignKeyDefinition.replacePostgres(connection, replacement, previous, "\"");
            throw new AssertionError("A deferred constraint lost its semantic options");
        } catch (SQLException advanced) {
            if (!advanced.getMessage().contains("opciones avanzadas")) throw advanced;
        }
        connection.setAutoCommit(false);
        try {
            ForeignKeyDefinition.replacePostgres(connection, replacement, previous, "\"");
            throw new AssertionError("The schema editor entered an active transaction");
        } catch (SQLException activeTransaction) {
            if (!activeTransaction.getMessage().contains("Finaliza la transacción")) throw activeTransaction;
        } finally { connection.rollback(); connection.setAutoCommit(true); }
        System.out.println("NativePostgresForeignKeyEdit: OK (same-name replacement, rollback preserves FK, stale and advanced definitions rejected, transaction guard)");
    }
}
