package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.ui.DatabaseDevOpsPanel;
import com.nexodb.ui.ExecutionPlanPanel;
import com.nexodb.ui.MainFrame;
import com.nexodb.ui.QueryPanel;
import com.nexodb.ui.ThemeManager;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.JDialog;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.text.JTextComponent;
import javax.swing.SwingUtilities;

public final class NativeSqlServerDevOpsScopeTest {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (port < 1024 || port == 1433 || !args[1].matches("[0-9a-f]{32}")) {
            throw new AssertionError("Missing isolated SQL Server target");
        }
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("scope-qa", "Temporary comparison database", DatabaseType.SQLSERVER,
                "127.0.0.1", port, "master", "", url, DatabaseType.SQLSERVER.driverClass(),
                Path.of(args[2]).toAbsolutePath().toString(), AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            var connection = session.connection();
            if (!args[1].equals(StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    || !"4".equals(StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('EngineEdition')"))) {
                throw new AssertionError("Missing disposable fixture");
            }
            connection.setCatalog("adisdb_diagram");
            try (var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE sales.customer(id int PRIMARY KEY, sales_code varchar(12))");
                statement.execute("CREATE TABLE archive.customer(id bigint PRIMARY KEY, archive_code varchar(70))");
                statement.execute("CREATE TABLE archive.hidden_in_sales(id int)");
                statement.execute("CREATE TABLE sales.orders(id int PRIMARY KEY, parent_id bigint, "
                        + "CONSTRAINT fk_order_archive FOREIGN KEY(parent_id) REFERENCES archive.customer(id))");
                statement.execute("CREATE VIEW sales.statement_view AS SELECT archive_code FROM archive.customer");
                statement.execute("CREATE VIEW archive.statement_view AS SELECT sales_code FROM sales.customer");
            } finally {
                connection.setCatalog("master");
            }
            var snapshot = read(session, "sales");
            var salesCustomer = snapshot.schema().objects().get("table:customer");
            if (salesCustomer == null || !salesCustomer.columns().keySet().equals(java.util.Set.of("id", "sales_code"))
                    || snapshot.schema().objects().containsKey("table:hidden_in_sales")) {
                throw new AssertionError("SQL Server catalog mixed same-name tables from different schemas: "
                        + (salesCustomer == null ? "missing customer" : salesCustomer.columns().keySet()));
            }
            var constraints = snapshot.relations().foreignKeys().getOrDefault("table:orders", List.of());
            if (constraints.size() != 1 || !"archive.customer".equals(constraints.get(0).referencedTable())) {
                throw new AssertionError("The foreign key lost the target schema: " + constraints);
            }
            if (snapshot.dependencies().stream().noneMatch(dependency -> dependency.source().equals("sales.statement_view")
                    && dependency.target().equals("archive.customer"))
                    || snapshot.dependencies().stream().anyMatch(dependency -> dependency.source().equals("archive.statement_view"))) {
                throw new AssertionError("Programmable dependencies escaped the selected scope: " + snapshot.dependencies());
            }
            if (!"master".equals(connection.getCatalog())
                    || snapshot.fingerprint().equals(read(session, "archive").fingerprint())) {
                throw new AssertionError("The read changed the active database or lost the schema in its fingerprint");
            }
            verifyWorkspace(session);
        }
        System.out.println("NativeSqlServerDevOpsScopeTest: OK (same-name tables isolated, cross-schema FK and view dependencies, chooser and independent tabs)");
        System.exit(0);
    }

    private static MetadataCatalog.Snapshot read(JdbcSession session, String schema) throws Exception {
        try {
            var method = MetadataCatalog.class.getMethod("readSqlServerSchema", JdbcSession.class, String.class,
                    String.class, MetadataCatalog.ReadOptions.class);
            return (MetadataCatalog.Snapshot) method.invoke(null, session, "adisdb_diagram", schema,
                    MetadataCatalog.ReadOptions.adaptive());
        } catch (NoSuchMethodException expectedOnBaseline) {
            return MetadataCatalog.read(session, "adisdb_diagram", MetadataCatalog.ReadOptions.adaptive());
        }
    }

    private static void verifyWorkspace(JdbcSession session) throws Exception {
        I18n.initialize("es");
        ThemeManager.select("dark");
        Path root = Path.of(System.getProperty("nexodb.settingsFile")).resolveSibling("project");
        var project = SqlProjectService.create(root, "scoped-sqlserver");
        project.writeProjectFile(Path.of("schema/tables/sales_customer.sql"),
                "CREATE TABLE [sales].[customer] (id int PRIMARY KEY, sales_code varchar(12));");
        project.writeProjectFile(Path.of("schema/tables/archive_customer.sql"),
                "CREATE TABLE [archive].[customer] (id bigint PRIMARY KEY, archive_code varchar(70));");
        if (!project.initGit().ok() || !project.configureIdentity("AdisDB Fixture", "qa@example.invalid").ok()
                || !project.stageAll().ok()) {
            throw new AssertionError("Could not prepare the temporary Git comparison");
        }
        var hooks = Files.createDirectory(root.resolve("empty-hooks"));
        var commit = new ProcessBuilder("git", "-C", root.toString(), "-c", "commit.gpgSign=false",
                "-c", "core.hooksPath=" + hooks, "commit", "-m", "Fixture tables").redirectErrorStream(true).start();
        if (!commit.waitFor(15, TimeUnit.SECONDS) || commit.exitValue() != 0) {
            commit.destroyForcibly();
            throw new AssertionError("Could not create the temporary HEAD comparison");
        }
        MainFrame frame = edt(() -> new MainFrame());
        try {
            var openProject = MainFrame.class.getDeclaredMethod("openSqlProjectService", SqlProjectService.class);
            openProject.setAccessible(true);
            var openDevOps = MainFrame.class.getDeclaredMethod("openDatabaseDevOps");
            openDevOps.setAccessible(true);
            var query = (QueryPanel) field(frame, "queryPanel");
            var tabs = (JTabbedPane) field(frame, "workspaceTabs");
            edt(() -> {
                frame.setSize(950, 670);
                frame.setVisible(true);
                var active = MainFrame.class.getDeclaredField("session");
                active.setAccessible(true);
                active.set(frame, session);
                query.setSession(session);
                query.selectDatabase("adisdb_diagram");
                openProject.invoke(frame, project);
                return null;
            });
            await(() -> "adisdb_diagram".equals(query.activeDatabase())
                    && "adisdb_diagram".equals(session.connection().getCatalog()), "database selector");
            edt(() -> { openDevOps.invoke(frame); return null; });
            choose("sales");
            DatabaseDevOpsPanel sales = waitForComparison(tabs, "sales");
            edt(() -> { openDevOps.invoke(frame); return null; });
            choose("archive");
            DatabaseDevOpsPanel archive = waitForComparison(tabs, "archive");
            if (archive == sales || !"adisdb_diagram".equals(session.connection().getCatalog())) {
                throw new AssertionError("The chooser reused another schema's tab or changed the editor database");
            }
            edt(() -> {
                var salesTable = (JTable) field(sales, "table");
                var archiveTable = (JTable) field(archive, "table");
                if (contains(salesTable, "hidden_in_sales") || !contains(archiveTable, "hidden_in_sales")
                        || !contains(salesTable, "orders") || contains(archiveTable, "orders")) {
                    throw new AssertionError("The DevOps tabs contain objects from the wrong schema");
                }
                for (String source : List.of("localByKey", "repositoryByKey")) {
                    requireProjectEntry(sales, source, "sales_code", "archive_code");
                    requireProjectEntry(archive, source, "archive_code", "sales_code");
                }
                return null;
            });
            var order = edt(() -> ((java.util.List<?>) field(sales, "changes")).get(1));
            var verification = DatabaseDevOpsPanel.class.getDeclaredMethod("verifyFor", order.getClass());
            verification.setAccessible(true);
            String check = edt(() -> (String) verification.invoke(sales, order));
            if (!check.contains("[sales].[orders]")) throw new AssertionError("The verification omitted the selected schema");
            try (var statement = session.connection().createStatement()) { statement.execute(check); }
            try (var reader = session.openAuxiliary(true)) {
                reader.connection().setCatalog("master");
                try (var statement = reader.connection().createStatement()) {
                    statement.execute(check);
                    throw new AssertionError("Verification accepted a missing table");
                } catch (java.sql.SQLException expected) {
                    if (expected.getErrorCode() != 50001) throw expected;
                }
            }
            checkEditorCancellation(query, session);
            checkQueryStore(frame, tabs, session);
        } finally {
            edt(() -> {
                var chooser = chooser();
                if (chooser != null) chooser.dispose();
                ((ScheduledTasks) field(frame, "scheduledTasks")).close();
                frame.dispose();
                return null;
            });
        }
    }

    private static void checkQueryStore(MainFrame frame, JTabbedPane tabs, JdbcSession session) throws Exception {
        var database = session.connection();
        try (var ddl = database.createStatement()) {
            ddl.setQueryTimeout(12);
            ddl.execute("ALTER DATABASE adisdb_diagram SET QUERY_STORE = ON (OPERATION_MODE = READ_WRITE, QUERY_CAPTURE_MODE = ALL)");
            ddl.execute("CREATE TABLE sales.fixture_plan_history(id int NOT NULL PRIMARY KEY, seek_key int NOT NULL, payload varchar(64) NOT NULL)");
            ddl.execute("""
                    WITH seed AS (
                        SELECT TOP (20000) ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS n
                        FROM sys.all_objects a CROSS JOIN sys.all_objects b
                    )
                    INSERT INTO sales.fixture_plan_history SELECT n, n, REPLICATE('QA', 20) FROM seed
                    """);
            for (int repeat = 0; repeat < 3; repeat++) {
                ddl.executeQuery("SELECT payload AS fixture_query_store_id FROM sales.fixture_plan_history WHERE seek_key=42").close();
            }
            ddl.execute("CREATE INDEX fixture_history_lookup ON sales.fixture_plan_history(seek_key) INCLUDE(payload)");
            for (int repeat = 0; repeat < 3; repeat++) {
                ddl.executeQuery("SELECT payload AS fixture_query_store_id FROM sales.fixture_plan_history WHERE seek_key=42").close();
            }
            ddl.execute("EXEC sys.sp_query_store_flush_db");
        }
        long id;
        try (var lookup = database.prepareStatement("""
                 SELECT TOP (1) q.query_id
                 FROM sys.query_store_query q JOIN sys.query_store_query_text t ON t.query_text_id=q.query_text_id
                 WHERE t.query_sql_text LIKE ?
                 ORDER BY q.query_id DESC
                 """)) {
            lookup.setString(1, "%fixture_query_store_id%");
            try (var rows = lookup.executeQuery()) {
                if (!rows.next()) throw new AssertionError("The real query was not captured. Query Store state: "
                        + StoredObjectService.scalar(database, "SELECT actual_state_desc FROM sys.database_query_store_options")
                        + ", captured texts: " + StoredObjectService.scalar(database, "SELECT COUNT(*) FROM sys.query_store_query_text"));
                id = rows.getLong(1);
            }
        }
        var report = SqlServerQueryStore.inspect(session, 24, 100);
        if (!session.connection().getCatalog().equals(report.scope().database())
                || !"READ_WRITE".equals(report.options().actualState())) {
            throw new AssertionError("Query Store did not preserve database scope and state");
        }
        var metric = report.metrics().stream().filter(item -> item.queryId() == id).findFirst().orElseThrow();
        if (metric.executions() < 3 || metric.plans() < 1 || metric.lastExecution() == null
                || metric.totalDurationMillis() < metric.meanDurationMillis() || metric.totalCpuMillis() < 0) {
            throw new AssertionError("Invalid native Query Store aggregates " + metric);
        }
        if (!SqlServerQueryStore.capturedSql(session, report.scope(), id).contains("fixture_query_store_id")) {
            throw new AssertionError("Did not read the captured statement");
        }
        var archived = SqlServerQueryStore.latestPlan(session, report.scope(), id);
        if (archived == null || !archived.xml().contains("ShowPlanXML")) {
            throw new AssertionError("The captured plan XML was not available");
        }
        var variants = SqlServerQueryStore.planActivity(session, report.scope(), id, 24);
        if (variants.size() != 2 || variants.stream().anyMatch(value -> value.executions() != 3 || !value.readable())
                || variants.get(0).meanLogicalReads() >= variants.get(1).meanLogicalReads()) {
            throw new AssertionError("Expected two real plans and lower logical reads with the new index: " + variants);
        }
        var pair = SqlServerQueryStore.archivedPlans(session, report.scope(), id, variants.get(1).planId(), variants.get(0).planId());
        var differences = HistoricalPlanComparison.compare(QueryPlan.parse(DatabaseType.SQLSERVER, pair.baseline().xml(), false, 0),
                QueryPlan.parse(DatabaseType.SQLSERVER, pair.comparison().xml(), false, 0));
        if (differences.differences().stream().noneMatch(diff -> diff.comparison() != null
                && diff.comparison().object().contains("fixture_history_lookup"))) {
            throw new AssertionError("The comparison lost the new access path: " + differences);
        }
        try {
            SqlServerQueryStore.archivedPlans(session, report.scope(), id, variants.get(1).planId(), Long.MAX_VALUE);
            throw new AssertionError("An unavailable plan was accepted");
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().contains("ya no está disponible")) throw expected;
        }
        var open = MainFrame.class.getDeclaredMethod("openEngineAdministration");
        open.setAccessible(true);
        edt(() -> {
            open.invoke(frame);
            var action = button(tabs.getSelectedComponent(), "Query Store");
            if (action == null) throw new AssertionError("Missing Query Store action in engine administration");
            action.doClick(0);
            return null;
        });
        await(() -> "sql-server-query-store".equals(tabs.getSelectedComponent().getName())
                        && field(tabs.getSelectedComponent(), "snapshot") != null, "Query Store window");
        var queryStore = edt(tabs::getSelectedComponent);
        edt(() -> {
            var metrics = (JTable) field(tabs.getSelectedComponent(), "table");
            boolean found = false;
            for (int row = 0; row < metrics.getRowCount(); row++) {
                if (Long.valueOf(id).equals(metrics.getValueAt(row, 0))) {
                    metrics.setRowSelectionInterval(row, row);
                    found = true;
                    break;
                }
            }
            if (!found || !((JButton) field(tabs.getSelectedComponent(), "showSql")).isEnabled()) {
                throw new AssertionError("The captured query cannot be selected in the UI");
            }
            String preview = System.getenv("ADISDB_QUERY_STORE_PREVIEW");
            if (preview != null && !preview.isBlank()) {
                var panel = tabs.getSelectedComponent();
                var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { panel.printAll(graphics); } finally { graphics.dispose(); }
                ImageIO.write(image, "png", Path.of(preview).toFile());
            }
            ((JButton) field(tabs.getSelectedComponent(), "showSql")).doClick(0);
            return null;
        });
        await(() -> capturedDialog(id) != null, "captured SQL dialog");
        edt(() -> {
            var dialog = capturedDialog(id);
            try {
                var details = optionPane(dialog);
                var scroll = (javax.swing.JScrollPane) details.getMessage();
                var text = (javax.swing.JTextArea) scroll.getViewport().getView();
                if (text.isEditable() || !text.getText().contains("fixture_query_store_id")) {
                    throw new AssertionError("The Query Store preview did not show SQL in read-only mode");
                }
            } finally {
                dialog.dispose();
            }
            return null;
        });
        var latest = (JButton) field(queryStore, "showPlan");
        await(latest::isEnabled, "historical plan action");
        edt(() -> { latest.doClick(0); return null; });
        try {
            await(() -> tabs.getSelectedComponent() instanceof ExecutionPlanPanel, "historical plan workspace");
        } catch (AssertionError missing) {
            throw new AssertionError("Historical plan status: " + edt(() ->
                    ((javax.swing.JLabel) field(queryStore, "status")).getText()), missing);
        }
        edt(() -> {
            var plan = (ExecutionPlanPanel) tabs.getSelectedComponent();
            if (!plan.rawPlan().contains("ShowPlanXML") || button(plan, "Obtener plan") != null
                    || ((JTextComponent) field(plan, "sql")).isEditable()) {
                throw new AssertionError("The archived plan did not open as a read-only view");
            }
            return null;
        });
        edt(() -> {
            tabs.setSelectedComponent(queryStore);
            var action = (JButton) field(queryStore, "comparePlans");
            if (!action.isEnabled()) throw new AssertionError("The history row did not offer plan comparison");
            action.doClick(0);
            return null;
        });
        var comparison = edt(tabs::getSelectedComponent);
        if (!"query-store-plan-comparison".equals(comparison.getName())) throw new AssertionError("The comparison tab did not open");
        var runComparison = (JButton) field(comparison, "compare");
        await(runComparison::isEnabled, "comparable historic plans");
        edt(() -> { runComparison.doClick(0); return null; });
        var changed = (JTable) field(comparison, "table");
        await(() -> changed.getRowCount() > 0, "operator differences");
        edt(() -> {
            boolean found = false;
            for (int row = 0; row < changed.getRowCount(); row++) {
                if (changed.getValueAt(row, 3).toString().contains("fixture_history_lookup")) {
                    changed.setRowSelectionInterval(row, row);
                    found = true;
                    break;
                }
            }
            var detail = (javax.swing.JTextArea) field(comparison, "details");
            if (!found || detail.isEditable() || !detail.getText().contains("fixture_history_lookup")) {
                throw new AssertionError("The comparison did not present the index change");
            }
            var visible = changed.getVisibleRect();
            if (visible.height < changed.getRowHeight() || !visible.intersects(changed.getCellRect(changed.getSelectedRow(), 0, true))) {
                throw new AssertionError("The selected difference is clipped by the compact comparison view");
            }
            String preview = System.getenv("ADISDB_QUERY_STORE_COMPARE_PREVIEW");
            if (preview != null && !preview.isBlank()) {
                var image = new BufferedImage(comparison.getWidth(), comparison.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { comparison.printAll(graphics); } finally { graphics.dispose(); }
                ImageIO.write(image, "png", Path.of(preview).toFile());
            }
            return null;
        });
        var repeated = SqlServerQueryStore.inspect(session, 24, 100).metrics().stream()
                .filter(item -> item.queryId() == id).findFirst().orElseThrow();
        if (repeated.executions() != metric.executions()) throw new AssertionError("The captured SQL ran again");
        try (var ddl = database.createStatement()) {
            ddl.execute("CREATE USER fixture_no_store WITHOUT LOGIN");
            ddl.execute("EXECUTE AS USER='fixture_no_store'");
            try {
                try {
                    SqlServerQueryStore.inspect(session, 1, 20);
                    throw new AssertionError("A restricted origin read Query Store through another effective user");
                } catch (java.sql.SQLException rejected) {
                    if (!rejected.getMessage().contains("usuario efectivo")) throw rejected;
                }
            } finally {
                ddl.execute("REVERT");
            }
        }
        database.setCatalog("master");
        try {
            SqlServerQueryStore.capturedSql(session, report.scope(), id);
            throw new AssertionError("The selected query ID was read from a different database");
        } catch (java.sql.SQLException rejected) {
            if (!rejected.getMessage().contains("Cambió la base")) throw rejected;
        } finally {
            database.setCatalog("adisdb_diagram");
        }
        try (var ddl = database.createStatement()) {
            ddl.setQueryTimeout(12);
            ddl.execute("ALTER DATABASE adisdb_diagram SET QUERY_STORE = OFF");
        }
        var stopped = SqlServerQueryStore.inspect(session, 24, 100);
        if (!"OFF".equals(stopped.options().actualState()) || !stopped.metrics().isEmpty()) {
            throw new AssertionError("The read-only report misrepresented disabled Query Store");
        }
        System.out.println("NativeSqlServerQueryStore: OK (live metrics, read-only SQL and historical plan, OFF state, scope and role guards)");
        System.out.println("NativeSqlServerQueryStoreComparison: OK (two real plans, per-plan reads, changed index, unchanged execution count)");
    }

    private static JDialog capturedDialog(long id) {
        for (var window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()
                    && ("SQL capturado · consulta " + id).equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static JButton button(Component root, String title) {
        if (root instanceof JButton button && title.equals(button.getText())) return button;
        if (root instanceof Container container) for (var child : container.getComponents()) {
            JButton candidate = button(child, title);
            if (candidate != null) return candidate;
        }
        return null;
    }

    private static void checkEditorCancellation(QueryPanel query, JdbcSession session) throws Exception {
        int original = Integer.parseInt(StoredObjectService.scalar(session.connection(), "SELECT @@SPID"));
        try (var writer = session.openAuxiliary(false); var observer = session.openAuxiliary(true)) {
            var target = writer.connection();
            target.setCatalog("adisdb_diagram");
            int blocker = Integer.parseInt(StoredObjectService.scalar(target, "SELECT @@SPID"));
            try (var update = target.createStatement();
                 var status = observer.connection().prepareStatement("""
                         SELECT count(*) FROM sys.dm_exec_requests WHERE session_id=? AND blocking_session_id=?
                         """)) {
                update.setQueryTimeout(5);
                status.setQueryTimeout(4);
                update.execute("INSERT INTO sales.customer VALUES (42, 'fixture')");
                target.setAutoCommit(false);
                status.setInt(1, original);
                status.setInt(2, blocker);
                try {
                    update.executeUpdate("UPDATE sales.customer SET sales_code='held' WHERE id=42");
                    edt(() -> {
                        ((JTextComponent) field(query, "editor")).setText(
                                "SELECT id FROM sales.customer WITH (READCOMMITTEDLOCK) WHERE id=42;");
                        query.executeCurrent();
                        return null;
                    });
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    boolean blocked = false;
                    while (!blocked && System.nanoTime() < deadline) {
                        try (var rows = status.executeQuery()) { blocked = rows.next() && rows.getInt(1) == 1; }
                        if (!blocked) Thread.sleep(40);
                    }
                    if (!blocked) throw new AssertionError("The query never waited for the fixture row lock");
                    edt(() -> { ((JButton) field(query, "cancel")).doClick(0); return null; });
                    await(() -> !Boolean.TRUE.equals(field(query, "queryRunning")), "SQL Server cancellation");
                    try (var rows = status.executeQuery()) {
                        if (!rows.next() || rows.getInt(1) != 0) throw new AssertionError("SQL Server retained the blocked request");
                    }
                    String after = StoredObjectService.scalar(session.connection(), "SELECT @@SPID");
                    if (!Integer.toString(original).equals(after)) throw new AssertionError("The editor changed SQL Server sessions");
                } finally {
                    target.rollback();
                    target.setAutoCommit(true);
                }
            }
        }
        System.out.println("NativeSqlServerEditorCancellation: OK (row lock, native cancellation, same session)");
    }

    private static void choose(String schema) throws Exception {
        await(() -> chooser() != null, "schema chooser");
        edt(() -> {
            var pane = optionPane(chooser());
            if (!List.of(pane.getSelectionValues()).contains(schema)) throw new AssertionError("Schema missing: " + schema);
            pane.setInputValue(schema);
            pane.setValue(JOptionPane.OK_OPTION);
            return null;
        });
    }

    private static DatabaseDevOpsPanel waitForComparison(JTabbedPane tabs, String schema) throws Exception {
        await(() -> tabs.getSelectedComponent() instanceof DatabaseDevOpsPanel panel
                && schema.equals(field(panel, "reviewedNamespace")) && field(panel, "comparisonWorker") == null,
                "DevOps comparison for " + schema);
        return edt(() -> (DatabaseDevOpsPanel) tabs.getSelectedComponent());
    }

    private static JDialog chooser() {
        for (var window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()
                    && "Esquema de SQL Server".equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static JOptionPane optionPane(Component component) {
        if (component instanceof JOptionPane pane) return pane;
        if (component instanceof Container parent) for (var child : parent.getComponents()) {
            var pane = optionPane(child);
            if (pane != null) return pane;
        }
        return null;
    }

    private static boolean contains(JTable table, String name) {
        for (int row = 0; row < table.getRowCount(); row++) if (name.equals(table.getValueAt(row, 1))) return true;
        return false;
    }

    private static void requireProjectEntry(DatabaseDevOpsPanel panel, String source, String expected, String excluded)
            throws Exception {
        var local = (java.util.Map<?, ?>) field(field(panel, "threeWayPanel"), source);
        var customer = (com.nexodb.tools.SchemaRepositoryReader.Entry) local.get("table:customer");
        if (local.size() != 1 || customer == null || !customer.columns().containsKey(expected)
                || customer.columns().containsKey(excluded)) {
            throw new AssertionError("The SQL project mixed declarations from different schemas");
        }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, String stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (System.nanoTime() < deadline) {
            if (edt(condition)) return;
            Thread.sleep(35);
        }
        throw new AssertionError("Timed out during " + stage);
    }
}
