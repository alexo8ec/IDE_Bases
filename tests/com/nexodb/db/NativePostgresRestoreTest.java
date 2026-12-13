package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Explicit native integration fixture. It only writes to a loopback server with the supplied temporary data directory. */
public final class NativePostgresRestoreTest {
    private static final DatabaseType ENGINE = DatabaseType.POSTGRESQL;
    private static final String SOURCE = "adisdb_qa_source";
    private static final String DESTINATION = "adisdb_qa_restore";
    private static final String STAGING = "adisdb_qa_stage";
    private static final String APPROVAL = "adisdb_qa_approval";
    private static final String MAINTENANCE = "adisdb_qa_maintenance";
    private static final String REJECT = "adisdb_qa_reject";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path root = Path.of(args[1]).toRealPath();
        Path driver = Path.of(args[2]).toRealPath();
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var admin = open(port, "postgres", driver, password)) {
            Path data = Path.of(scalar(admin.connection(), "SHOW data_directory")).toRealPath();
            if (port <= 1024 || !root.resolve("data").toRealPath().equals(data))
                throw new IllegalStateException("El servidor no pertenece al laboratorio PostgreSQL.");
            System.out.println(scalar(admin.connection(), "SHOW server_version"));
            for (String db : List.of(SOURCE, DESTINATION, STAGING, APPROVAL, REJECT, MAINTENANCE)) execute(admin.connection(), "CREATE DATABASE " + db);
        }
        for (String database : List.of(APPROVAL, STAGING, REJECT)) {
            try (var target = open(port, database, driver, password)) {
                execute(target.connection(), "CREATE TABLE environment_marker(allowed boolean NOT NULL)");
                execute(target.connection(), "INSERT INTO environment_marker VALUES(" + !REJECT.equals(database) + ")");
            }
        }
        try (var source = open(port, SOURCE, driver, password); var target = open(port, DESTINATION, driver, password)) {
            SandboxProvidersTest.verifyNativeTransfer(ENGINE, source.connection());
            execute(source.connection(), "DROP TABLE transfer_copy, transfer_source");
            verifyBackup(source, target, root);
            verifyInspection(source);
            verifyInspectionContext(source);
            verifyReconnect(source, target);
        }
        try (var scratch = open(port, MAINTENANCE, driver, password);
             var peer = open(port, MAINTENANCE, driver, password)) {
            verifyMaintenance(scratch, peer);
            verifyGridPrivileges(scratch);
        }
        verifyPromotion(port, root, driver, password);
        verifyPinnedSession(port, driver, password);
        java.util.Arrays.fill(password, '\0');
        System.out.println("NativePostgresRestoreTest: round trip, reconnect, constraints, editor and TLS staging OK");
    }

    private static void verifyInspectionContext(JdbcSession source) throws Exception {
        var connection = source.connection();
        execute(connection, "CREATE SCHEMA qa_inspect_first");
        execute(connection, "CREATE SCHEMA qa_inspect_second");
        execute(connection, "CREATE TABLE qa_inspect_first.scope_item (first_id integer, hidden integer)");
        execute(connection, "CREATE TABLE qa_inspect_second.scope_item (second_id integer)");
        execute(connection, "CREATE TABLE qa_inspect_second.fallback_item (available integer)");
        execute(connection, "CREATE ROLE adisdb_qa_inspect_reader NOLOGIN");
        execute(connection, "GRANT USAGE ON SCHEMA qa_inspect_first TO adisdb_qa_inspect_reader");
        execute(connection, "GRANT SELECT (first_id), INSERT (first_id), UPDATE (first_id) "
                + "ON qa_inspect_first.scope_item TO adisdb_qa_inspect_reader");
        var catalogGap = SqlSemanticInspection.CoverageGap.CATALOG;
        execute(connection, "SET search_path TO qa_inspect_first, qa_inspect_second, public");
        var completion = new SqlColumnCompletion(source);
        String item = "SELECT i. FROM scope_item i";
        equal(List.of("available"), completion.columns("SELECT f. FROM fallback_item f", "f", SOURCE, List.of()));
        equal(List.of("first_id", "hidden"), completion.columns(item, "i", SOURCE, List.of()));
        equal(List.of("first_id", "hidden", "available"), completion.columns(
                "SELECT * FROM scope_item i JOIN fallback_item f ON true", "", SOURCE, List.of()));
        equal(List.of("second_id"), completion.columns("SELECT i. FROM qa_inspect_second.scope_item i", "i", SOURCE, List.of()));
        execute(connection, "SET search_path TO qa_inspect_second, qa_inspect_first, public");
        equal(List.of("second_id"), completion.columns(item, "i", SOURCE, List.of()));
        execute(connection, "SET search_path TO qa_inspect_first, qa_inspect_second, public");
        try (var auxiliary = source.openAuxiliary(true)) {
            execute(auxiliary.connection(), "SET search_path TO qa_inspect_second");
            var binding = SqlSemanticInspection.reportInEditorContext(
                    "SELECT i.first_id, i.second_id, f.available FROM scope_item i CROSS JOIN fallback_item f",
                    ENGINE, 1, source, auxiliary, SOURCE);
            equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "i.second_id")),
                    binding.findings().stream().map(SqlSemanticInspection.Finding::issue).toList());
            equal(List.of(), binding.gaps());
            equal("qa_inspect_second", scalar(auxiliary.connection(), "SELECT current_schema()"));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_COLUMN", "scope_item.typo")),
                    SqlSemanticInspection.inspect("INSERT INTO scope_item (first_id, typo) VALUES (1,2)",
                            ENGINE, 1, source, SOURCE));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_COLUMN", "scope_item.typo")),
                    SqlSemanticInspection.inspect("UPDATE scope_item s SET first_id=2, typo=1",
                            ENGINE, 1, source, SOURCE));
            equal(List.of(new SqlSemanticInspection.Issue(2, "WRITE_WIDTH", "2 / 1")), SqlSemanticInspection.inspect(
                    "WITH cfg AS (SELECT 2 AS v)\nINSERT INTO scope_item (first_id, hidden) SELECT v FROM cfg",
                    ENGINE, 1, source, SOURCE));
            equal(List.of(new SqlSemanticInspection.Issue(2, "WRITE_COLUMN", "scope_item.typo")), SqlSemanticInspection.inspect(
                    "WITH cfg AS (SELECT 2 AS v)\nUPDATE ONLY scope_item s SET (first_id, typo)=(cfg.v, 0) FROM cfg",
                    ENGINE, 1, source, SOURCE));
            equal(List.of(new SqlSemanticInspection.Issue(1, "WRITE_WIDTH", "2 / 1")), SqlSemanticInspection.inspect(
                    "UPDATE scope_item SET (first_id, hidden)=ROW(1)", ENGINE, 1, source, SOURCE));
            execute(connection, "WITH cfg AS (SELECT 2 AS v) UPDATE ONLY scope_item s "
                    + "SET (first_id, hidden)=(cfg.v, 0) FROM cfg WHERE s.first_id=-1");
            equal("0", scalar(connection, "SELECT count(*) FROM qa_inspect_first.scope_item"));
            var script = SqlSemanticInspection.reportInEditorContext(
                    "SET search_path TO qa_inspect_second; SELECT i.second_id FROM scope_item i;",
                    ENGINE, 1, source, auxiliary, SOURCE);
            equal(List.of(), script.findings());
            equal(true, script.gaps().contains(catalogGap));

            connection.setAutoCommit(false);
            try {
                equal(List.of(), completion.columns(item, "i", SOURCE, List.of()));
                equal(List.of("projected"), completion.columns("SELECT d. FROM (SELECT 1 AS projected) d",
                        "d", SOURCE, List.of()));
                var manual = SqlSemanticInspection.reportInEditorContext("SELECT i.second_id FROM scope_item i",
                        ENGINE, 1, source, auxiliary, SOURCE);
                equal(List.of(), manual.findings());
                equal(List.of(catalogGap), manual.gaps());
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }

            execute(connection, "CREATE TEMP TABLE scope_item (local_only int)");
            equal(List.of("local_only"), completion.columns(item, "i", SOURCE, List.of()));
            equal(List.of("local_only"), completion.columns("SELECT i. FROM pg_temp.scope_item i", "i", SOURCE, List.of()));
            var temporary = SqlSemanticInspection.reportInEditorContext(
                    "SELECT i.local_only FROM scope_item i", ENGINE, 1, source, auxiliary, SOURCE);
            equal(List.of(), temporary.findings());
            equal(List.of(catalogGap), temporary.gaps());
            execute(connection, "DROP TABLE pg_temp.scope_item");

            execute(connection, "ALTER TABLE qa_inspect_first.scope_item ADD COLUMN write_only int");
            execute(connection, "GRANT INSERT (write_only), UPDATE (write_only) ON qa_inspect_first.scope_item TO adisdb_qa_inspect_reader");
            execute(connection, "SET ROLE adisdb_qa_inspect_reader");
            try {
                String hidden = "SELECT i.hidden FROM qa_inspect_first.scope_item i";
                reject(connection, hidden, "42501");
                equal(List.of("first_id"), completion.columns(item, "i", SOURCE, List.of()));
                String insertList = "INSERT INTO scope_item ( ) VALUES (1)";
                String assignment = "UPDATE scope_item AS i SET first_id=(1+1),  WHERE i.first_id=10";
                equal(List.of("first_id", "write_only"), completion.suggestions(insertList, insertList.indexOf(')'),
                        "", SOURCE, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                equal(List.of("first_id", "write_only"), completion.suggestions(assignment, assignment.indexOf(" WHERE"),
                        "", SOURCE, List.of()).stream().map(SqlColumnCompletion.Suggestion::insertion).toList());
                equal(List.of("first_id"), completion.suggestions(assignment, assignment.indexOf("1+1"),
                        "", SOURCE, List.of()).stream().map(SqlColumnCompletion.Suggestion::column).toList());
                try (var grants = source.openAuxiliary(false)) {
                    execute(grants.connection(), "GRANT SELECT (hidden) ON qa_inspect_first.scope_item TO adisdb_qa_inspect_reader");
                    equal(List.of("first_id", "hidden"), completion.columns(item, "i", SOURCE, List.of()));
                    execute(grants.connection(), "REVOKE SELECT (hidden) ON qa_inspect_first.scope_item FROM adisdb_qa_inspect_reader");
                    equal(List.of("first_id"), completion.columns(item, "i", SOURCE, List.of()));
                }
                var restricted = SqlSemanticInspection.report(hidden, ENGINE, 1, source, SOURCE);
                equal(List.of(), restricted.findings());
                equal(List.of(catalogGap), restricted.gaps());
                var mismatch = SqlSemanticInspection.reportInEditorContext(
                        hidden + "; SELECT i.missing FROM qa_inspect_first.scope_item i;",
                        ENGINE, 1, source, auxiliary, SOURCE);
                equal(List.of(), mismatch.findings());
                equal(List.of(catalogGap), mismatch.gaps());
                var write = SqlSemanticInspection.report("UPDATE qa_inspect_first.scope_item SET hidden=1", ENGINE, 1, source, SOURCE);
                equal(List.of(), write.findings());
                equal(true, write.gaps().contains(catalogGap));
            } finally {
                execute(connection, "RESET ROLE");
            }
        } finally {
            execute(connection, "RESET search_path");
        }
        System.out.println("PostgreSQL inspection: OK (effective schema path, shadowing, temporary table, role and DML targets)");
        System.out.println("PostgreSQL completion: OK (ordered namespaces, local temporary relations, fresh grants and local projections)");
    }

    private static void verifyMaintenance(JdbcSession session, JdbcSession peer) throws Exception {
        var connection = session.connection();
        execute(connection, "CREATE SCHEMA app_inventory");
        execute(connection, "CREATE TABLE public.parent(id int PRIMARY KEY)");
        execute(connection, "CREATE TABLE app_inventory.child(id int REFERENCES public.parent(id))");
        execute(connection, "CREATE VIEW public.keep_view AS SELECT 1 AS n");
        execute(connection, "INSERT INTO public.parent VALUES(3)");
        execute(connection, "INSERT INTO app_inventory.child VALUES(3)");
        var scope = new SchemaItem(SchemaItem.Kind.SCHEMA, MAINTENANCE, null, MAINTENANCE, "");
        var stale = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
        var parent = new SchemaItem(SchemaItem.Kind.TABLE, MAINTENANCE, "public", "parent", "");
        var staleTable = DatabaseTableMaintenance.prepare(session, parent, TableMaintenance.DROP);
        String previousBackend = scalar(connection, "SELECT pg_backend_pid()");
        equal("1", scalar(peer.connection(), "SELECT CASE WHEN pg_terminate_backend("
                + Integer.parseInt(previousBackend) + ",5000) THEN 1 ELSE 0 END"));
        ManagedConnection.maintain(connection);
        if (previousBackend.equals(scalar(connection, "SELECT pg_backend_pid()"))) {
            throw new AssertionError("The test did not reconnect");
        }
        for (var review : List.of(stale, staleTable)) {
            try {
                DatabaseTableMaintenance.execute(session, review, review.target());
                throw new AssertionError("An approval survived reconnection");
            } catch (SQLException expected) {
                if (!expected.getMessage().contains("Cambió la sesión")) throw expected;
            }
        }
        equal("1", scalar(connection, "SELECT COUNT(*) FROM public.parent"));
        var empty = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY);
        if (!empty.plan().tables().equals(List.of("app_inventory.child", "public.parent"))) {
            throw new AssertionError(empty.plan().tables());
        }
        DatabaseTableMaintenance.execute(session, empty, empty.target());
        equal("0", scalar(connection, "SELECT COUNT(*) FROM public.parent"));
        equal("0", scalar(connection, "SELECT COUNT(*) FROM app_inventory.child"));

        execute(connection, "CREATE VIEW public.depends_on_parent AS SELECT id FROM public.parent");
        var drop = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.DROP);
        try {
            DatabaseTableMaintenance.execute(session, drop, drop.target());
            throw new AssertionError("A dependent view must prevent the drop");
        } catch (SQLException expected) {
            equal("2BP01", expected.getSQLState());
        }
        equal("0", scalar(connection, "SELECT COUNT(*) FROM app_inventory.child"));
        execute(connection, "DROP VIEW public.depends_on_parent");
        var revised = DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.DROP);
        DatabaseTableMaintenance.execute(session, revised, revised.target());
        if (!DatabaseTableMaintenance.prepare(session, scope, TableMaintenance.EMPTY).plan().tables().isEmpty())
            throw new AssertionError("Tables remain after the confirmed drop");
        equal("1", scalar(connection, "SELECT n FROM public.keep_view"));
        System.out.println("PostgreSQL database maintenance: OK (single-table and schema approvals, reconnect, FK order, rollback and views)");
    }

    private static void verifyGridPrivileges(JdbcSession session) throws Exception {
        var connection = session.connection();
        execute(connection, "CREATE TABLE public.adisdb_grid_permissions (id integer PRIMARY KEY, label text)");
        execute(connection, "INSERT INTO public.adisdb_grid_permissions VALUES (1, 'original')");
        execute(connection, "CREATE ROLE adisdb_qa_grid_reader NOLOGIN");
        execute(connection, "GRANT USAGE ON SCHEMA public TO adisdb_qa_grid_reader");
        execute(connection, "GRANT SELECT ON public.adisdb_grid_permissions TO adisdb_qa_grid_reader");
        execute(connection, "SET ROLE adisdb_qa_grid_reader");
        try {
            var result = session.execute("SELECT id,label FROM public.adisdb_grid_permissions", 10);
            var target = result.editing().target();
            var review = GridWriteReview.prepare(session, target, JdbcDatabaseContext.Namespace.capture(connection));
            review.enable();
            var changes = List.of(new QueryEditSupport.RowChange(0, result.rows().get(0), java.util.Map.of(1, "denied")));
            try {
                review.batch(target, changes, false).execute();
                throw new AssertionError("A read-only server role was allowed to edit the grid");
            } catch (SQLException denied) {
                equal("42501", denied.getSQLState());
            }
            var table = new SchemaItem(SchemaItem.Kind.TABLE, MAINTENANCE, "public", "adisdb_grid_permissions", "");
            var maintenance = DatabaseTableMaintenance.prepare(session, table, TableMaintenance.EMPTY);
            try {
                DatabaseTableMaintenance.execute(session, maintenance, maintenance.target());
                throw new AssertionError("A restricted server role was allowed to empty the table");
            } catch (SQLException denied) {
                equal("42501", denied.getSQLState());
            }
            equal("original", scalar(connection, "SELECT label FROM public.adisdb_grid_permissions"));
        } finally {
            execute(connection, "RESET ROLE");
        }
        System.out.println("PostgreSQL grid privileges: OK (server denied write, original row preserved)");
    }

    private static void verifyReconnect(JdbcSession source, JdbcSession target) throws SQLException {
        var connection = source.connection();
        connection.setSchema("inventory");
        var mutation = "UPDATE inventory.parent SET label='unapproved-after-reconnect'";
        var sqlReview = SqlWriteReview.prepare(source, ENGINE, SOURCE, List.of(mutation));
        String old = scalar(connection, "SELECT pg_backend_pid()");
        String independent = scalar(target.connection(), "SELECT pg_backend_pid()");
        equal("1", scalar(target.connection(), "SELECT CASE WHEN pg_terminate_backend("
                + Integer.parseInt(old) + ",5000) THEN 1 ELSE 0 END"));
        ManagedConnection.maintain(connection);
        if (old.equals(scalar(connection, "SELECT pg_backend_pid()")))
            throw new AssertionError("La sesión no abrió una conexión nueva");
        try {
            sqlReview.execute(source, () -> {
                source.executeAllEditable(mutation, 10, sqlReview, 0);
                return new SqlWriteReview.Result<>(null, 1, false, false);
            });
            throw new AssertionError("An editor approval survived physical reconnect");
        } catch (SQLException expected) {
            equal("08007", expected.getSQLState());
        }
        equal(SOURCE, scalar(connection, "SELECT current_database()"));
        equal("inventory", scalar(connection, "SELECT current_schema()"));
        equal("1", scalar(connection, "SELECT COUNT(*) FROM parent"));
        equal("demo", scalar(connection, "SELECT label FROM parent"));
        equal(independent, scalar(target.connection(), "SELECT pg_backend_pid()"));
    }

    private static JdbcSession open(int port, String database, Path driver, char[] password) throws Exception {
        var profile = new ConnectionProfile("", database, ENGINE, "127.0.0.1", port, database, "qa",
                ENGINE.buildUrl("127.0.0.1", port, database) + "?sslmode=require", ENGINE.driverClass(), driver.toString(), false);
        return JdbcSession.open(profile, password);
    }

    private static void verifyBackup(JdbcSession source, JdbcSession target, Path root) throws Exception {
        Connection origin = source.connection(), destination = target.connection();
        execute(origin, "CREATE SCHEMA inventory");
        origin.setSchema("inventory");
        execute(origin, "CREATE TABLE parent(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, label text NOT NULL)");
        execute(origin, "CREATE TABLE child(id integer PRIMARY KEY, parent_id bigint REFERENCES parent(id), label text, "
                + "payload bytea, qty int CHECK(qty>=0), data jsonb, doubled int GENERATED ALWAYS AS (qty*2) STORED)");
        execute(origin, "CREATE UNIQUE INDEX qualified_native ON child(lower(label)) INCLUDE (qty) WHERE qty>0");
        execute(origin, "INSERT INTO parent(id,label) OVERRIDING SYSTEM VALUE VALUES(8,'demo')");
        execute(origin, "INSERT INTO child(id,parent_id,label,payload,qty,data) VALUES (1,8,'Español 🌱 '' \\',decode('00ff','hex'),4,'{\"part\":9}'::jsonb)");
        execute(origin, "CREATE VIEW z_base AS SELECT id,data #>> '{part}' AS part FROM child");
        execute(origin, "CREATE VIEW a_nested AS SELECT part FROM z_base");
        Path file = root.resolve("backup.sql");
        var list = PortableBackupService.objects(origin, SOURCE);
        equal(4, list.size());
        var report = PortableBackupService.write(origin, ENGINE, SOURCE, list,
                new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, true, true, true),
                file, new SqlTransferControl(), ignored -> {});
        equal(2L, report.rows());
        var analyzed = SqlImportService.analyze(file, ENGINE, new SqlTransferControl());
        equal(analyzed.statements(), PortableBackupService.restore(destination, ENGINE, analyzed,
                new SqlTransferControl(), ignored -> {}).executed());
        equal("Español 🌱 ' \\", scalar(destination, "SELECT label FROM inventory.child"));
        equal("00ff", scalar(destination, "SELECT encode(payload,'hex') FROM inventory.child"));
        equal("8", scalar(destination, "SELECT doubled FROM inventory.child"));
        equal("9", scalar(destination, "SELECT part FROM inventory.a_nested"));
        reject(destination, "INSERT INTO inventory.child(id,parent_id,qty) VALUES (2,999,1)", "23503");
        reject(destination, "INSERT INTO inventory.child(id,parent_id,qty) VALUES (2,8,-1)", "23514");
        reject(destination, "INSERT INTO inventory.child(id,parent_id,label,qty) SELECT 2,8,upper(label),4 FROM inventory.child WHERE id=1", "23505");
        execute(destination, "INSERT INTO inventory.parent(label) VALUES ('restored')");
        equal("9", scalar(destination, "SELECT MAX(id) FROM inventory.parent"));
        equal("1", scalar(origin, "SELECT COUNT(*) FROM parent"));

        Path damaged = root.resolve("tampered.sql");
        Files.writeString(damaged, "SELECT 1;");
        var before = SqlImportService.analyze(damaged, ENGINE, new SqlTransferControl());
        Files.writeString(damaged, "DELETE FROM inventory.child;");
        try {
            PortableBackupService.restore(destination, ENGINE, before, new SqlTransferControl(), ignored -> {});
            throw new AssertionError("Se aceptó un archivo modificado");
        } catch (java.io.IOException expected) { equal("1", scalar(destination, "SELECT COUNT(*) FROM inventory.child")); }

        Files.writeString(damaged, "INSERT INTO inventory.child(id,qty) VALUES(7,2);\nINVALID SQL;");
        try {
            PortableBackupService.restore(destination, ENGINE, SqlImportService.analyze(damaged, ENGINE, new SqlTransferControl()),
                    new SqlTransferControl(), ignored -> {});
            throw new AssertionError("Se aceptó un archivo inválido");
        } catch (SqlImportService.ImportFailure expected) { equal("0", scalar(destination, "SELECT COUNT(*) FROM inventory.child WHERE id=7")); }
    }

    private static void verifyInspection(JdbcSession source) throws Exception {
        var type = SqlSemanticInspection.inspect("SELECT c.qty, c.missing FROM inventory.child c WHERE c.qty='texto';", ENGINE, 1, source, SOURCE);
        equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "c.missing"),
                new SqlSemanticInspection.Issue(1, "TYPE", "c.qty")), type);
        equal(List.of(), SqlSemanticInspection.inspect("SELECT c.qty FROM inventory.child c WHERE c.qty='42';", ENGINE, 1, source, SOURCE));
        equal(List.of(new SqlSemanticInspection.Issue(1, "UNRESOLVED", "missing_qty"),
                        new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "id")),
                SqlSemanticInspection.inspect("SELECT COALESCE(missing_qty, 0), COUNT(DISTINCT id) FROM inventory.child c"
                        + " CROSS JOIN inventory.parent p", ENGINE, 1, source, SOURCE));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT SUM(COALESCE(qty, 0)), COUNT(DISTINCT id) FROM inventory.child c JOIN inventory.parent p USING (id)",
                ENGINE, 1, source, SOURCE));
        String setQuery = "SELECT 2 AS first_name UNION ALL SELECT 1 AS later_name ORDER BY ";
        equal("1", scalar(source.connection(), setQuery + "first_name"));
        reject(source.connection(), setQuery + "later_name", "42703");
        equal(List.of(new SqlSemanticInspection.Issue(1, "PROJECTION", "later_name")),
                SqlSemanticInspection.inspect(setQuery + "later_name", ENGINE, 1, source, SOURCE));
        equal(List.of(new SqlSemanticInspection.Issue(1, "AMBIGUOUS", "id"),
                        new SqlSemanticInspection.Issue(1, "UNRESOLVED", "absent")),
                SqlSemanticInspection.inspect("SELECT id, absent FROM inventory.child c "
                        + "JOIN inventory.parent p ON p.id=c.parent_id", ENGINE, 1, source, SOURCE));
        equal(List.of(), SqlSemanticInspection.inspect(
                "SELECT id FROM inventory.child c JOIN inventory.parent p USING (id) WHERE qty=7",
                ENGINE, 1, source, SOURCE));
        equal(List.of(new SqlSemanticInspection.Issue(1, "TYPE", "qty"),
                        new SqlSemanticInspection.Issue(1, "TYPE", "qty")),
                SqlSemanticInspection.inspect("SELECT qty FROM inventory.child WHERE 'texto'=qty OR qty=TRUE",
                        ENGINE, 1, source, SOURCE));
        equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "c.absent")),
                SqlSemanticInspection.inspect("SELECT c.qty FROM inventory.child c WHERE EXISTS "
                        + "(SELECT 1 FROM inventory.parent p WHERE p.id=c.parent_id AND c.absent=1)",
                        ENGINE, 1, source, SOURCE));
        equal(List.of(new SqlSemanticInspection.Issue(1, "COLUMN", "inventory.child.absent")),
                SqlSemanticInspection.inspect("SELECT inventory.child.absent FROM inventory.child",
                        ENGINE, 1, source, SOURCE));
        var provider = new SqlColumnCompletion(source);
        String quoted = "SELECT (SELECT \"Outer Alias\". FROM inventory.parent p) FROM inventory.child \"Outer Alias\"";
        equal(true, provider.suggestions(quoted, quoted.indexOf("\".") + 2, "\"Outer Alias\"", SOURCE, List.of())
                .stream().anyMatch(value -> value.column().equals("qty")));
        String folded = "SELECT d. FROM (SELECT 1 AS Mixed, 2 AS \"Kept.Case\") d";
        equal(List.of("mixed", "Kept.Case"), provider.suggestions(folded, folded.indexOf("d.") + 2, "d", SOURCE, List.of())
                .stream().map(SqlColumnCompletion.Suggestion::column).toList());
        String script = "SELECT 1;\nWITH ready(qty) AS (SELECT child.qty FROM inventory.child)\n"
                + "SELECT ready.missing FROM ready; SELECT child.other FROM inventory.child;";
        var findings = SqlSemanticInspection.findings(script, ENGINE, 11, source, SOURCE);
        equal(List.of(new SqlSemanticInspection.Issue(13, "PROJECTION", "ready.missing"),
                new SqlSemanticInspection.Issue(13, "COLUMN", "child.other")),
                findings.stream().map(SqlSemanticInspection.Finding::issue).toList());
        equal(List.of("missing", "other"), findings.stream().map(f -> script.substring(f.start(), f.end())).toList());
    }

    private static void verifyPromotion(int port, Path root, Path driver, char[] password) throws Exception {
        Files.copy(root.resolve("server.crt"), root.resolve("review-ca.crt"));
        String rolePassword = java.util.UUID.randomUUID().toString();
        try (var staging = open(port, STAGING, driver, password); var rejected = open(port, REJECT, driver, password)) {
            execute(staging.connection(), "CREATE ROLE stage_writer LOGIN PASSWORD '" + rolePassword + "'");
            execute(staging.connection(), "CREATE ROLE stage_reader LOGIN PASSWORD '" + rolePassword + "'");
            for (var session : List.of(staging, rejected)) {
                execute(session.connection(), "GRANT USAGE, CREATE ON SCHEMA public TO stage_writer");
                execute(session.connection(), "GRANT SELECT ON environment_marker TO stage_writer, stage_reader");
            }
        }
        Path migrations = Files.createDirectory(root.resolve("migrations"));
        Path artifact = Files.createDirectory(migrations.resolve("V1__staging"));
        Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"POSTGRESQL\",\"requiresApproval\":true}");
        Path up = artifact.resolve("up.sql");
        String approvedSql = "CREATE TABLE stage_probe(id integer PRIMARY KEY);\nINSERT INTO stage_probe VALUES(12);";
        Files.writeString(up, approvedSql);
        Files.writeString(artifact.resolve("verify.sql"), "SELECT id FROM stage_probe WHERE id=12 AND EXISTS (SELECT 1 FROM environment_marker WHERE allowed);");
        Files.writeString(artifact.resolve("down.sql"), "DROP TABLE stage_probe;");
        var evidence = MigrationSandboxService.run(ENGINE, () -> {
            JdbcSession sandbox = open(port, APPROVAL, driver, password);
            return new MigrationSandboxService.SandboxTarget(ENGINE, "TESTING", APPROVAL, true, sandbox.connection(),
                    new MigrationSandboxService.IsolationEvidence("PostgreSQL de prueba", "qa-run", APPROVAL, true, true), sandbox);
        }, artifact, () -> false);
        if (!evidence.success()) throw new AssertionError(evidence.errors());
        var approval = MigrationApprovalService.write(artifact, evidence);
        String readerReview = targetReview(root, migrations, STAGING, port, "stage_reader", rolePassword);
        String denied = promote(root, migrations, STAGING, port, "stage_reader", rolePassword, readerReview, 1);
        String reviewed = targetReview(root, migrations, STAGING, port, "stage_writer", rolePassword);
        verifyCiReceipt(root, migrations, port, rolePassword, reviewed, "reviewed", "REVISADA", approval, null);
        if (!denied.contains("42501"))
            throw new AssertionError("The CLI did not reject the read-only staging role with SQLSTATE 42501: " + denied);
        Files.writeString(up, approvedSql + "\nINSERT INTO stage_probe VALUES(13);");
        try {
            if (!promote(root, migrations, STAGING, port, "stage_writer", rolePassword, reviewed, 1).contains("artefacto cambió"))
                throw new AssertionError("The changed artifact was not rejected by the approval check");
            verifyCiReceipt(root, migrations, port, rolePassword, reviewed, "changed-artifact", "ARTEFACTO_RECHAZADO", null, null);
            try (var staging = open(port, STAGING, driver, password)) {
                equal("0", scalar(staging.connection(), "SELECT COUNT(*) FROM pg_tables WHERE tablename='stage_probe'"));
            }
        } finally {
            Files.writeString(up, approvedSql);
        }
        try (var blocker = open(port, STAGING, driver, password)) {
            equal("1", scalar(blocker.connection(),
                    "SELECT CASE WHEN pg_try_advisory_lock(1972536486,790134) THEN 1 ELSE 0 END"));
            if (!promote(root, migrations, STAGING, port, "stage_writer", rolePassword, reviewed, 1).contains("bloqueo de promoción")) {
                throw new AssertionError("The CLI did not report the held promotion lock");
            }
            equal("0", scalar(blocker.connection(), "SELECT COUNT(*) FROM pg_tables WHERE tablename='stage_probe'"));
        }
        String wrongRole = promote(root, migrations, STAGING, port, "stage_reader", rolePassword, reviewed, 1);
        if (!wrongRole.contains("Cambió el esquema, la cuenta o el plan")) throw new AssertionError(wrongRole);
        try (var staging = open(port, STAGING, driver, password)) {
            execute(staging.connection(), "ALTER TABLE environment_marker ADD COLUMN destination_changed integer");
            equal(approval.artifactHash(), MigrationApprovalService.artifactHash(artifact));
            String refused = promote(root, migrations, STAGING, port, "stage_writer", rolePassword, reviewed, 1);
            if (!refused.contains("Cambió el esquema, la cuenta o el plan")) throw new AssertionError(refused);
            verifyCiReceipt(root, migrations, port, rolePassword, reviewed, "changed-target", "REVISION_DESTINO", approval, null);
            equal("0", scalar(staging.connection(), "SELECT COUNT(*) FROM pg_tables"
                    + " WHERE tablename IN ('stage_probe','adisdb_schema_history')"));
        }
        String fresh = targetReview(root, migrations, STAGING, port, "stage_writer", rolePassword);
        if (fresh.equals(reviewed)) throw new AssertionError("The destination review did not change");
        if (!verifyCiReceipt(root, migrations, port, rolePassword, fresh, "applied", "CORRECTA", approval, 1)) {
            String result = promote(root, migrations, STAGING, port, "stage_writer", rolePassword, fresh, 0);
            if (!result.contains("\"applied\":1")) throw new AssertionError(result);
        }
        verifyCiReceipt(root, migrations, port, rolePassword, fresh, "replay", "CORRECTA", approval, 0);
        verifyCiReceipt(root, migrations, port, rolePassword, fresh, "missing-audit", "SIN_AUDITORIA", approval, 0);
        if (!promote(root, migrations, STAGING, port, "stage_writer", rolePassword, fresh, 0).contains("\"applied\":0"))
            throw new AssertionError("Migración repetida");
        String rejectedReview = targetReview(root, migrations, REJECT, port, "stage_writer", rolePassword);
        if (!promote(root, migrations, REJECT, port, "stage_writer", rolePassword, rejectedReview, 1).contains("22000"))
            throw new AssertionError("Se aceptó verify.sql sin filas");
        try (var staging = open(port, STAGING, driver, password); var rejected = open(port, REJECT, driver, password)) {
            equal("12", scalar(staging.connection(), "SELECT id FROM stage_probe"));
            equal("stage_writer", scalar(staging.connection(), "SELECT tableowner FROM pg_tables WHERE tablename='stage_probe'"));
            equal("1", scalar(staging.connection(), "SELECT COUNT(*) FROM adisdb_schema_history WHERE success"));
            equal("0", scalar(rejected.connection(), "SELECT COUNT(*) FROM pg_tables WHERE tablename='stage_probe'"));
        }
        System.out.println("DESTINATION_DRIFT POSTGRESQL_CLI BLOCKED · changed schema and effective role rejected before DDL");

        System.out.println("TLS staging: restricted writer applied once, read-only role and altered approval rejected, empty verification rolled back");
    }

    private static boolean verifyCiReceipt(Path root, Path migrations, int port, String password,
                                           String review, String label, String outcome,
                                           MigrationApprovalService.Approval approval, Integer applied) throws Exception {
        String reports = System.getenv("ADISDB_QA_CI_REPORTS");
        if (reports == null) return false;
        Path output = Path.of(reports).resolve(label);
        Path jar = Path.of(System.getenv("ADISDB_QA_CI_JAR"));
        String revision = System.getenv("ADISDB_QA_CI_REVISION");
        String target = "localhost:" + port + "/" + STAGING;
        var command = new java.util.ArrayList<>(List.of(
                System.getenv("ADISDB_QA_CI_PYTHON"), System.getenv("ADISDB_QA_CI_RUNNER"),
                "--jar", jar.toString(), "--migrations", migrations.toString(), "--output", output.toString(),
                "--revision", revision, "--java", Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        boolean reviewOnly = outcome.equals("REVISADA");
        if (reviewOnly) command.add("--review-only");
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        var env = builder.environment();
        env.put("ENGINE", "POSTGRESQL");
        env.put("SELECTED_ENVIRONMENT", "staging");
        env.put("EXPECTED_TARGET", target);
        env.put("CONFIRMATION", "APLICAR");
        env.put("TARGET_REVIEW", review);
        env.put("ADISDB_PROMOTION_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_HOST", "localhost");
        env.put("ADISDB_PROMOTION_PORT", Integer.toString(port));
        env.put("ADISDB_PROMOTION_DATABASE", STAGING);
        env.put("ADISDB_PROMOTION_USER", "stage_writer");
        env.put("ADISDB_PROMOTION_PASSWORD", password);
        env.put("PROMOTION_CA_PEM", Files.readString(root.resolve("server.crt")));
        boolean auditDisabled = outcome.equals("SIN_AUDITORIA");
        if (auditDisabled) {
            env.put("JAVA_TOOL_OPTIONS", env.getOrDefault("JAVA_TOOL_OPTIONS", "") + " -Dnexodb.disableDraftPersistence=true");
        }
        var process = builder.start();
        if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("The CI executable exceeded its test deadline");
        }
        boolean success = reviewOnly || outcome.equals("CORRECTA");
        equal(success ? 0 : 1, process.exitValue());
        String receipt = Files.readString(output.resolve("promotion-result.json"));
        Path auditPath = output.resolve("audit-log.properties");
        equal(!auditDisabled, Files.exists(auditPath));
        String auditFile = auditDisabled ? "" : Files.readString(auditPath);
        for (String forbidden : List.of(password, "stage_writer", "localhost:", "BEGIN CERTIFICATE", "CREATE TABLE stage_probe")) {
            if (receipt.contains(forbidden) || auditFile.contains(forbidden)) throw new AssertionError("Sensitive evidence field published");
        }
        var records = com.nexodb.util.Json.object(receipt);
        equal(revision, records.get("revision"));
        String jarDigest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(jar)));
        equal(jarDigest, records.get("jarSha256"));
        equal("POSTGRESQL", records.get("engine"));
        equal("staging", records.get("environment"));
        equal(outcome, records.get("outcome"));
        equal(review, records.get("targetReview"));
        equal(success, records.get("success"));
        if (reviewOnly) equal(1, ((Number) records.get("pending")).intValue());
        if (applied != null) {
            equal(applied.intValue(), ((Number) records.get("applied")).intValue());
            equal(applied == 1 ? List.of("1") : List.of(), records.get("versions"));
        }
        var approvals = approval == null ? List.of() : List.of(java.util.Map.of(
                "version", "1", "artifactHash", approval.artifactHash(), "approvalHash", approval.approvalHash()));
        equal(approvals, records.get("approvals"));
        String targetHash = com.nexodb.util.AuditLog.fingerprint(target);
        equal(targetHash, records.get("targetFingerprint"));
        if (auditDisabled) {
            equal("CORRECTA", records.get("cliOutcome"));
            System.out.println("CI_RECEIPT missing-audit · success withheld when the audit record was unavailable");
            return true;
        }
        var audit = com.nexodb.util.AtomicProperties.read(auditPath);
        boolean linked = false;
        for (String key : audit.stringPropertyNames()) {
            if (!key.endsWith(".fingerprint") || !audit.getProperty(key).equals(records.get("attemptFingerprint"))) continue;
            String prefix = key.substring(0, key.length() - "fingerprint".length());
            if (outcome.equals(audit.getProperty(prefix + "outcome")) && targetHash.equals(audit.getProperty(prefix + "connection"))) {
                linked = true;
            }
        }
        if (!linked) throw new AssertionError("The CI receipt did not match its local audit");
        System.out.println("CI_RECEIPT " + label + " · " + outcome + " · commit, JAR, target and audit verified");
        return true;
    }

    private static void verifyPinnedSession(int port, Path driver, char[] password) throws Exception {
        try (var guarded = open(port, STAGING, driver, password); var peer = open(port, STAGING, driver, password)) {
            var connection = guarded.connection();
            String pid = scalar(connection, "SELECT pg_backend_pid()");
            try (var pin = ManagedConnection.pin(connection)) {
                equal("1", scalar(connection,
                        "SELECT CASE WHEN pg_try_advisory_lock(1972536486,790134) THEN 1 ELSE 0 END"));
                equal("1", scalar(peer.connection(), "SELECT CASE WHEN pg_terminate_backend("
                        + Integer.parseInt(pid) + ",5000) THEN 1 ELSE 0 END"));
                try { scalar(connection, "SELECT 1"); }
                catch (SQLException expected) { /* The driver may report the disconnect on this first call. */ }
                reject(connection, "INSERT INTO stage_probe VALUES(99)", "08007");
                equal("1", scalar(peer.connection(),
                        "SELECT CASE WHEN pg_try_advisory_lock(1972536486,790134) THEN 1 ELSE 0 END"));
                equal("0", scalar(peer.connection(), "SELECT COUNT(*) FROM stage_probe WHERE id=99"));
            }
            if (pid.equals(scalar(connection, "SELECT pg_backend_pid()")))
                throw new AssertionError("Normal session recovery did not resume outside the guard");
        }
    }

    private static String targetReview(Path root, Path migrations, String db, int port, String user, String password)
            throws Exception {
        String result = promote(root, migrations, db, port, user, password, null, 0);
        String json = result.lines().filter(line -> line.startsWith("{")).findFirst().orElseThrow();
        return (String) com.nexodb.util.Json.object(json).get("review");
    }

    private static String promote(Path root, Path migrations, String db, int port, String user, String password,
                                  String review, int exit) throws Exception {
        var executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new java.util.ArrayList<>(List.of(executable, "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                "-Dnexodb.settingsFile=" + root.resolve("settings.properties"),
                "-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli", "migration",
                review == null ? "review-target" : "promote", "POSTGRESQL", migrations.toString(),
                "staging", "localhost:" + port + "/" + db));
        if (review != null) command.addAll(List.of("APLICAR", review));
        var process = new ProcessBuilder(command).redirectErrorStream(true);
        var env = process.environment();
        env.put("ADISDB_PROMOTION_ENVIRONMENT", "staging");
        env.put("ADISDB_PROMOTION_HOST", "localhost");
        env.put("ADISDB_PROMOTION_PORT", Integer.toString(port));
        env.put("ADISDB_PROMOTION_DATABASE", db);
        env.put("ADISDB_PROMOTION_USER", user);
        env.put("ADISDB_PROMOTION_PASSWORD", password);
        env.put("ADISDB_PROMOTION_TLS_CA", root.resolve(review == null ? "review-ca.crt" : "server.crt").toString());
        var running = process.start();
        if (!running.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)) {
            running.destroyForcibly();
            throw new AssertionError("La promoción de prueba excedió el tiempo");
        }
        String output = new String(running.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (running.exitValue() != exit) throw new AssertionError(output);
        return output;
    }

    private static void reject(Connection connection, String sql, String state) throws Exception {
        try { execute(connection, sql); }
        catch (SQLException error) { equal(state, error.getSQLState()); return; }
        throw new AssertionError("Se aceptó SQL que viola una restricción");
    }
    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute(sql); }
    }
    private static String scalar(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            if (!rows.next()) throw new AssertionError(sql);
            return rows.getString(1);
        }
    }
    private static void equal(Object expected, Object current) {
        if (!java.util.Objects.equals(expected, current)) throw new AssertionError(expected + " != " + current);
    }
}
