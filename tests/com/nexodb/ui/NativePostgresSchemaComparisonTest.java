package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MigrationService;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class NativePostgresSchemaComparisonTest {
    public static void main(String[] args) throws Exception {
        Path folder = Path.of(args[1]);
        if (!folder.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(folder.resolve("data/PG_VERSION"))) throw new AssertionError("Missing disposable fixture");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        System.setProperty("nexodb.language", "es");
        int port = Integer.parseInt(args[0]);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(folder.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("schema-fixture", "Temporary comparison fixture",
                DatabaseType.POSTGRESQL, "localhost", port, "postgres", "qa", url,
                DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        try (var session = JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray());
             var sql = session.connection().createStatement()) {
            try (var rows = sql.executeQuery("SHOW data_directory")) {
                if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), folder.resolve("data"))) {
                    throw new AssertionError("The server is not the disposable fixture");
                }
            }
            sql.execute("CREATE SCHEMA source_ddl; CREATE SCHEMA target_ddl");
            sql.execute("CREATE DOMAIN source_ddl.local_code AS text");
            sql.execute("CREATE TABLE source_ddl.invoice (label varchar(30) DEFAULT 'ABC' NOT NULL, "
                    + "amount numeric(14,2), note text, local_only source_ddl.local_code)");
            sql.execute("CREATE TABLE target_ddl.invoice (label varchar(10) DEFAULT 'abc', amount numeric(8,2), target_only int)");
            sql.execute("INSERT INTO target_ddl.invoice (label, amount) VALUES ('example', 15.5)");

            var reference = new AtomicReference<SchemaCompareDialog>();
            var proposal = new AtomicReference<String>();
            var migration = new AtomicReference<String>();
            SwingUtilities.invokeAndWait(() -> reference.set(
                    new SchemaCompareDialog(null, session, List.of(session), (endpoint, script) -> {
                        if (endpoint != session) throw new AssertionError("Wrong migration endpoint");
                        proposal.set(script);
                    })));
            var dialog = reference.get();
            try {
                var compare = field(dialog, "compare", JButton.class);
                await(compare::isEnabled);
                SwingUtilities.invokeAndWait(() -> {
                    field(dialog, "source", JComboBox.class).setSelectedItem("source_ddl");
                    field(dialog, "target", JComboBox.class).setSelectedItem("target_ddl");
                });
                await(compare::isEnabled);
                SwingUtilities.invokeAndWait(compare::doClick);
                var generate = field(dialog, "generate", JButton.class);
                await(generate::isEnabled);
                SwingUtilities.invokeAndWait(() -> {
                    var rows = field(dialog, "model", DefaultTableModel.class);
                    check(rows, "invoice.local_only", false);
                    check(rows, "invoice.target_only", false);
                    check(rows, "invoice.note", true);
                    check(rows, "invoice.label", true);
                    int amount = check(rows, "invoice.amount", true);
                    rows.setValueAt(Boolean.FALSE, amount, 4);
                    if (Boolean.TRUE.equals(rows.getValueAt(amount, 4))) throw new AssertionError("Change still selected");
                    migration.set(migrationScript(dialog));
                    generate.doClick();
                });
                String script = proposal.get();
                if (script == null || !script.contains("BEGIN;") || !script.contains("COMMIT;")
                        || !script.contains("SET NOT NULL") || !script.contains("'ABC'")
                        || script.contains("\"amount\"") || script.contains("local_only") || script.contains("target_only")) {
                    throw new AssertionError("Selected draft is incorrect: " + script);
                }
                String saved = migration.get();
                if (saved.contains("BEGIN;") || saved.contains("COMMIT;") || !saved.contains("SET NOT NULL"))
                    throw new AssertionError("A saved migration must use the migration service transaction.");
                Path failure = Files.createDirectory(folder.resolve("failing-migration"));
                Files.writeString(failure.resolve("V1__rollback_rehearsal.sql"), saved + "\n"
                        + "ALTER TABLE target_ddl.invoice ALTER COLUMN missing_column SET NOT NULL;\n");
                try {
                    MigrationService.migrate(session.connection(), DatabaseType.POSTGRESQL, failure, () -> false);
                    throw new AssertionError("The invalid migration succeeded.");
                } catch (java.sql.SQLException expected) {
                    if (!"42703".equals(expected.getSQLState())) throw expected;
                }
                try (var rows = sql.executeQuery("SELECT label, amount FROM target_ddl.invoice")) {
                    if (!rows.next() || rows.getMetaData().getPrecision(1) != 10) {
                        throw new AssertionError("The failed migration left part of its schema changes.");
                    }
                }
                sql.execute("DROP TABLE public.adisdb_schema_history");
                Path success = Files.createDirectory(folder.resolve("approved-migration"));
                Files.writeString(success.resolve("V2__schema_draft.sql"), saved);
                var reviewed = MigrationService.reviewTarget(session.connection(), DatabaseType.POSTGRESQL, success, "staging");
                if (MigrationService.migrate(session.connection(), DatabaseType.POSTGRESQL, success, () -> false,
                        "staging", reviewed.fingerprint()).applied() != 1)
                    throw new AssertionError("The generated migration was not applied.");
                try (var rows = sql.executeQuery("""
                        SELECT column_name, character_maximum_length, numeric_precision, column_default, is_nullable
                        FROM information_schema.columns WHERE table_schema = 'target_ddl' AND table_name = 'invoice'
                        ORDER BY column_name
                        """)) {
                    if (!rows.next() || !rows.getString(1).equals("amount") || rows.getInt(3) != 8
                            || !rows.next() || !rows.getString(1).equals("label") || rows.getInt(2) != 30
                            || !rows.getString(4).startsWith("'ABC'") || !rows.getString(5).equals("NO")
                            || !rows.next() || !rows.getString(1).equals("note")
                            || !rows.next() || !rows.getString(1).equals("target_only") || rows.next()) {
                        throw new AssertionError("Unexpected target column definitions");
                    }
                }
                try (var rows = sql.executeQuery("SELECT label, amount FROM target_ddl.invoice")) {
                    if (!rows.next() || !rows.getString(1).equals("example")
                            || rows.getBigDecimal(2).compareTo(new java.math.BigDecimal("15.5")) != 0 || rows.next()) {
                        throw new AssertionError("The existing row changed during migration.");
                    }
                }
            } finally {
                SwingUtilities.invokeAndWait(dialog::dispose);
            }
        }
        System.out.println("NativePostgresSchemaComparisonTest: OK (selective transactional DDL, literal case, existing rows, manual domain review)");
    }

    private static String migrationScript(SchemaCompareDialog dialog) {
        try {
            var method = SchemaCompareDialog.class.getDeclaredMethod("selectedScript", boolean.class);
            method.setAccessible(true);
            return (String) method.invoke(dialog, false);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static int check(DefaultTableModel rows, String name, boolean hasSql) {
        for (int row = 0; row < rows.getRowCount(); row++) {
            if (name.equals(rows.getValueAt(row, 1))) {
                if (hasSql != rows.isCellEditable(row, 4)) throw new AssertionError("Unexpected inclusion for " + name);
                return row;
            }
        }
        throw new AssertionError("Missing difference " + name);
    }

    private static <T> T field(Object object, String name, Class<T> type) {
        try {
            var member = object.getClass().getDeclaredField(name);
            member.setAccessible(true);
            return type.cast(member.get(object));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void await(BooleanSupplier predicate) throws Exception {
        long deadline = System.nanoTime() + 15_000_000_000L;
        var state = new java.util.concurrent.atomic.AtomicBoolean();
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> state.set(predicate.getAsBoolean()));
            if (state.get()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for the schema comparison window.");
    }
}
