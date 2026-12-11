package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.ManagedConnection;
import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.RelatedMigrationRecipe;
import com.nexodb.db.RelatedRowTransfer;
import com.nexodb.db.RelatedTablePlan;
import com.nexodb.db.SchemaItem;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.I18n;
import java.awt.Window;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

/** Runs the desktop cancel action while a restricted PostgreSQL writer waits on a real lock. */
public final class NativePostgresTransferCancellationTest {
    private static final int ROWS = 1_251;
    private static final SchemaItem CHILD = new SchemaItem(
            SchemaItem.Kind.TABLE, "postgres", "transfer_src", "child", "");

    public static void main(String[] args) throws Exception {
        try {
            runFixture(args);
        } catch (Exception | AssertionError failure) {
            failure.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }

    private static void runFixture(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path root = Path.of(args[1]).toRealPath();
        require(port > 1024 && port != 5432 && root.getFileName().toString().startsWith("adisdb-pg128-")
                && Files.isRegularFile(root.resolve("data/PG_VERSION")), "Expected a disposable PostgreSQL fixture");
        var driver = Path.of(args[2]).toRealPath();
        var ownerPassword = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        require(ownerPassword != null && !ownerPassword.isBlank(), "Missing laboratory credential");
        var password = UUID.randomUUID().toString();
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        I18n.initialize("es");
        try (var owner = open(port, driver, "qa", ownerPassword, "public", false);
             var blocker = open(port, driver, "qa", ownerPassword, "public", false)) {
            require(Files.isSameFile(root.resolve("data"), Path.of(scalar(owner, "SHOW data_directory"))),
                    "Connected outside the PostgreSQL fixture");
            prepare(owner, password);
            try (var source = open(port, driver, "page_source", password, "transfer_src", true);
                 var target = open(port, driver, "page_writer", password, "transfer_dst", false)) {
                var plan = RelatedTablePlan.read(source, CHILD, false);
                verifyCancellation(root, owner, blocker, source, target, plan);
                verifyResume(root, owner, source, target, plan);
                verifySourceTransaction(root, source, target, plan);
                verifyTransactionGuard(root, owner, source, target, plan);
            }
        }
        System.out.println("PostgreSQL transfer: blocked JDBC cancelled from the desktop, acknowledged rows preserved, retry verified, SQL BEGIN protected");
    }

    private static void prepare(JdbcSession owner, String password) throws SQLException {
        for (String schema : List.of("transfer_src", "transfer_dst")) {
            sql(owner, "CREATE SCHEMA " + schema,
                    "CREATE TABLE " + schema + ".parent(tenant int NOT NULL, id int NOT NULL, label varchar(32), PRIMARY KEY(tenant,id))",
                    "CREATE TABLE " + schema + ".child(tenant int NOT NULL, id int NOT NULL, parent_id int NOT NULL,"
                            + " PRIMARY KEY(tenant,id), FOREIGN KEY(tenant,parent_id) REFERENCES " + schema + ".parent)");
        }
        sql(owner, "INSERT INTO transfer_src.parent SELECT 1, i, 'fixture-' || i FROM generate_series(1," + ROWS + ") i",
                "INSERT INTO transfer_src.child SELECT 1, i, i FROM generate_series(1," + ROWS + ") i",
                "CREATE TABLE transfer_dst.tx_guard(id int PRIMARY KEY)",
                "CREATE ROLE page_source LOGIN PASSWORD '" + password + "'",
                "CREATE ROLE page_writer LOGIN PASSWORD '" + password + "'",
                "GRANT USAGE ON SCHEMA transfer_src TO page_source",
                "GRANT SELECT ON ALL TABLES IN SCHEMA transfer_src TO page_source",
                "GRANT USAGE ON SCHEMA transfer_dst TO page_writer",
                "GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA transfer_dst TO page_writer");
    }

    private static void verifyCancellation(Path root, JdbcSession owner, JdbcSession blocker, JdbcSession source,
                                           JdbcSession target, RelatedTablePlan plan) throws Exception {
        var recipe = new RelatedMigrationRecipe(source.profile().id(), new RelatedTablePlan.Table(
                "postgres", "transfer_src", "child"), target.profile().id(), "transfer_dst", false,
                RelatedMigrationRecipe.Mode.CHECKPOINTED, List.of());
        var dialog = edt(() -> new TableCopyDialog(null, source, CHILD, List.of(source, target), () -> {}, false, true));
        var button = TableCopyDialog.class.getDeclaredField("cancel");
        button.setAccessible(true);
        var start = TableCopyDialog.class.getDeclaredMethod("runRowComparison", JdbcSession.class,
                RelatedMigrationRecipe.class, RelatedTablePlan.class);
        start.setAccessible(true);
        var peak = new AtomicLong();
        var sampler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        var memory = java.lang.management.ManagementFactory.getMemoryMXBean();
        sampler.scheduleAtFixedRate(() -> peak.accumulateAndGet(memory.getHeapMemoryUsage().getUsed(), Math::max),
                0, 10, TimeUnit.MILLISECONDS);
        try {
            blocker.setAutoCommit(false);
            try {
                sql(blocker, "LOCK TABLE transfer_dst.child IN SHARE MODE");
                edt(() -> { start.invoke(dialog, target, recipe, plan); return null; });
                await(() -> "1".equals(scalar(owner, """
                        SELECT COUNT(*) FROM pg_catalog.pg_stat_activity
                        WHERE application_name = 'adisdb-page_writer' AND wait_event_type = 'Lock'
                          AND query LIKE '%INSERT INTO%child%'
                        """)), 15, "Transfer did not reach the blocked insert");
                var catalog = MetadataCatalog.read(source, "transfer_src", MetadataCatalog.ReadOptions.fast());
                require(catalog.schema().objects().size() == 2, "Independent catalog did not return both source tables");
                var times = new long[20];
                for (int i = 0; i < times.length; i++) {
                    long time = System.nanoTime();
                    equal(Integer.toString(ROWS), scalar(owner, "SELECT COUNT(*) FROM transfer_dst.parent"));
                    times[i] = System.nanoTime() - time;
                }
                long cancelledAt = System.nanoTime();
                edt(() -> { ((JButton) button.get(dialog)).doClick(0); return null; });
                await(() -> edt(() -> !((JButton) button.get(dialog)).isVisible()), 5,
                        "The desktop did not cancel JDBC while the table was still locked");
                double cancelMs = (System.nanoTime() - cancelledAt) / 1_000_000.0;
                Arrays.sort(times);
                equal("0", scalar(owner, "SELECT COUNT(*) FROM transfer_dst.child"));
                var status = AtomicProperties.read(report(root));
                equal("CANCELLED", status.getProperty("result"));
                equal(Integer.toString(ROWS), status.getProperty("0.confirmed"));
                equal("0", status.getProperty("1.confirmed"));
                System.out.printf(java.util.Locale.ROOT,
                        "%s / JDBC %s / %.2f MiB peak of %d MiB · independent query p95 %.2f ms · lock cancellation %.2f ms%n",
                        scalar(owner, "SHOW server_version"), owner.connection().getMetaData().getDriverVersion(),
                        peak.get() / 1048576.0, Runtime.getRuntime().maxMemory() / 1048576, times[18] / 1_000_000.0, cancelMs);
            } finally {
                blocker.rollback();
                blocker.setAutoCommit(true);
            }
        } finally {
            sampler.shutdownNow();
            edt(() -> { for (Window window : dialog.getOwnedWindows()) window.dispose(); dialog.dispose(); return null; });
        }
    }

    private static void verifyResume(Path root, JdbcSession owner, JdbcSession source, JdbcSession target,
                                     RelatedTablePlan plan) throws Exception {
        Path original = report(root);
        for (long expected : new long[]{ROWS, 0}) {
            try (var reader = source.openAuxiliary(true); var writer = target.openAuxiliary(false)) {
                var report = RelatedRowTransfer.runCheckpointed(reader, writer, "transfer_dst", plan, List.of(),
                        root.resolve("migration-checkpoints"), () -> false, message -> {});
                equal(original, report.file());
                require(!report.incomplete(), "Transfer did not complete after the lock was released");
                equal(expected, report.tables().stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum());
            }
        }
        equal("COMPLETE", AtomicProperties.read(original).getProperty("result"));
        equal(Integer.toString(ROWS), scalar(owner, """
                SELECT COUNT(*) FROM transfer_dst.child c JOIN transfer_dst.parent p
                ON c.tenant=p.tenant AND c.parent_id=p.id AND p.label='fixture-' || c.id
                """));
    }

    private static void verifyTransactionGuard(Path root, JdbcSession owner, JdbcSession source, JdbcSession target,
                                               RelatedTablePlan plan) throws Exception {
        sql(target, "BEGIN", "INSERT INTO transfer_dst.tx_guard VALUES (1)");
        try {
            reject(() -> RelatedRowTransfer.runCheckpointed(source, target, "transfer_dst", plan, List.of(),
                    root.resolve("guard"), () -> false, message -> {}));
            reject(() -> RelatedRowTransfer.run(source, target, "transfer_dst", plan, List.of(),
                    true, () -> false, message -> {}));
            equal("1", scalar(target, "SELECT COUNT(*) FROM transfer_dst.tx_guard"));
            equal("0", scalar(owner, "SELECT COUNT(*) FROM transfer_dst.tx_guard"));
            require(!Files.exists(root.resolve("guard")), "Transfer created a journal before rejecting the transaction");
        } finally {
            sql(target, "ROLLBACK");
        }
        equal("0", scalar(owner, "SELECT COUNT(*) FROM transfer_dst.tx_guard"));
    }

    private static void verifySourceTransaction(Path root, JdbcSession source, JdbcSession target,
                                                RelatedTablePlan plan) throws Exception {
        sql(source, "BEGIN");
        try (var writer = target.openAuxiliary(false)) {
            var report = RelatedRowTransfer.runCheckpointed(source, writer, "transfer_dst", plan, List.of(),
                    root.resolve("source-transaction"), () -> false, message -> {});
            require(!report.incomplete() && report.tables().stream().allMatch(table -> table.inserted() == 0),
                    "Transfer repeated writes while verifying the source transaction");
            require(source.getAutoCommit() && ManagedConnection.hasActiveTransaction(source.connection()),
                    "Transfer changed the caller's SQL transaction mode at the source");
        } finally {
            sql(source, "ROLLBACK");
        }
    }

    private static void reject(Callable<?> attempt) throws Exception {
        try {
            attempt.call();
        } catch (SQLException denied) {
            require(denied.getMessage().contains("destino independiente"), "Unexpected transaction rejection: " + denied.getMessage());
            return;
        }
        throw new AssertionError("Transfer accepted a destination with SQL BEGIN");
    }

    private static Path report(Path root) throws Exception {
        try (var files = Files.list(root.resolve("migration-checkpoints"))) {
            return files.filter(path -> path.toString().endsWith(".properties")).findFirst().orElseThrow();
        }
    }

    private static JdbcSession open(int port, Path driver, String user, String password, String schema, boolean readOnly)
            throws Exception {
        var type = DatabaseType.POSTGRESQL;
        String url = type.buildUrl("127.0.0.1", port, "postgres") + "?sslmode=require"
                + "&currentSchema=" + schema + "&ApplicationName=adisdb-" + user;
        var profile = new ConnectionProfile(user, user, type, "127.0.0.1", port, "postgres", user, url,
                type.driverClass(), driver.toString(), readOnly);
        return JdbcSession.open(profile, password.toCharArray());
    }

    private static String scalar(JdbcSession session, String query) throws SQLException {
        try (var stmt = session.connection().createStatement()) {
            stmt.setQueryTimeout(3);
            try (var rows = stmt.executeQuery(query)) { return rows.next() ? rows.getString(1) : null; }
        }
    }

    private static void sql(JdbcSession session, String... queries) throws SQLException {
        try (var stmt = session.connection().createStatement()) {
            stmt.setQueryTimeout(6);
            for (String query : queries) stmt.execute(query);
        }
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, int seconds, String failure) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < until) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError(failure);
    }

    private static void equal(Object expected, Object actual) {
        require(java.util.Objects.equals(expected, actual), "Expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String failure) {
        if (!condition) throw new AssertionError(failure);
    }
}
