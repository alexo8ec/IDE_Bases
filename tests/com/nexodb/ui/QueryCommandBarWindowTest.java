package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryResult;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import com.nexodb.util.AppSettings;
import java.awt.Component;
import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class QueryCommandBarWindowTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory",
                com.nexodb.db.ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        var settings = Files.createTempDirectory("adisdb-query-chrome-");
        System.setProperty("nexodb.settingsFile", settings.resolve("settings.properties").toString());
        System.setProperty("nexodb.disableDraftPersistence", "true");
        I18n.initialize("es");
        if (Boolean.getBoolean("adisdb.test.applyDefaultZoom")) {
            AppSettings.put("theme", "dark");
            SwingUtilities.invokeAndWait(ThemeManager::initialize);
            float expected = ThemeManager.isMac() ? .80f : 1f;
            require(Math.abs(com.formdev.flatlaf.util.UIScale.getZoomFactor() - expected) < .01f,
                    "The query workspace did not use the platform default zoom");
        } else {
            ThemeManager.select("dark");
        }
        var profile = new ConnectionProfile("toolbar-fixture", "H2 de prueba", DatabaseType.H2, "", 0, "mem:toolbar",
                "sa", "jdbc:h2:mem:toolbar", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE toolbar_rows(id int primary key)", 10);
            session.execute("INSERT INTO toolbar_rows VALUES (1), (2), (3), (4), (5)", 10);
            var frame = edt(() -> {
                var window = new MainFrame();
                window.setSize(1450, 850);
                window.setVisible(true);
                var activate = MainFrame.class.getDeclaredMethod("activateSession", JdbcSession.class);
                activate.setAccessible(true);
                activate.invoke(window, session);
                return window;
            });
            try {
                verify(frame, args.length == 0 ? null : Path.of(args[0]));
                verifyFileDrop(frame, session, settings);
                verifyInspection(frame, session, settings);
                verifyMigrationTargetReview(frame, session, settings);
            } finally {
                edt(() -> {
                    field(frame, "scheduledTasks", com.nexodb.db.ScheduledTasks.class).close();
                    frame.dispose();
                    return null;
                });
            }
        }
        System.out.println("QueryCommandBarWindowTest: OK (global toolbar, flat SQL and tool tabs, retained results, independent close, file drops, compact actions and inspection navigation)");
        System.exit(0);
    }

    private static void verify(MainFrame frame, Path output) throws Exception {
        var query = field(frame, "queryPanel", QueryPanel.class);
        var workspace = field(frame, "workspaceTabs", JTabbedPane.class);
        var bar = find(frame, "sqlCommandBar", JComponent.class);
        var main = find(frame, "mainToolbarSurface", JComponent.class);
        var more = find(frame, "sqlMoreActions", JButton.class);
        var connections = find(frame, "sqlConnectionsMenu", JButton.class);
        var execute = field(query, "execute", JButton.class);
        var database = field(query, "database", JComboBox.class);
        var readOnly = field(query, "readOnly", JCheckBox.class);
        var maximum = field(query, "maxRows", JSpinner.class);
        var tabs = field(query, "queryTabs", JTabbedPane.class);
        await(() -> edt(() -> database.getItemCount() > 1));
        edt(() -> {
            query.selectDatabase("PUBLIC");
            require(query.openNewQuery("SELECT id FROM toolbar_rows ORDER BY id;"), "Could not open first query");
            maximum.setValue(1);
            require(SwingUtilities.isDescendingFrom(bar, main), "SQL toolbar is outside the global bar");
            require(!SwingUtilities.isDescendingFrom(bar, query), "The query area still has its own command row");
            require(tabs == workspace && workspace.getTabCount() == 2, "The SQL tabs are not in the main tab strip");
            require(query.getParent() == workspace.getSelectedComponent() && query.isShowing(),
                    "The selected SQL tab does not contain the editor");
            require(more.isShowing() && connections.isShowing(), "The global entries are unavailable");
            return null;
        });
        await(() -> edt(execute::isEnabled));
        edt(() -> { execute.doClick(0); return null; });
        awaitResult(query, 1);
        edt(() -> {
            readOnly.setSelected(false);
            workspace.addTab("Herramienta de prueba", new JPanel());
            workspace.setSelectedIndex(2);
            require(!bar.isShowing(), "SQL commands remained visible outside a query");
            require(query.openNewQuery("SELECT id FROM toolbar_rows WHERE id >= 2 ORDER BY id;"), "Could not open second query");
            require(workspace.getSelectedIndex() == 3 && bar.isShowing(), "The new query did not open beside the tool");
            require(readOnly.isSelected(), "A new tab inherited permission to modify data");
            maximum.setValue(2);
            execute.doClick(0);
            return null;
        });
        awaitResult(query, 2);
        edt(() -> {
            tabs.setSelectedIndex(1);
            require(Integer.valueOf(1).equals(maximum.getValue()) && !readOnly.isSelected() && count(query) == 1,
                    "Switching tabs lost local options or results");
            var firstGrid = field(query, "outputTabs", JTabbedPane.class).getSelectedComponent();
            require(firstGrid instanceof QueryResultPanel && !field(firstGrid, "disposed", Boolean.class),
                    "Moving the SQL editor disposed the first result");
            tabs.setSelectedIndex(3);
            require(Integer.valueOf(2).equals(maximum.getValue()) && readOnly.isSelected() && count(query) == 2,
                    "The second tab did not keep its own options and grid");
            if (output != null) image(frame, output.resolve("wide.png"));
            frame.setSize(980, 680);
            frame.validate();
            require(visible(more) && visible(connections), "The compact toolbar clipped a menu button");
            more.doClick(0);
            require(hasItem("Seleccionar esquema…") && hasItem("Limitar filas") && hasItem("Guardar consulta SQL")
                            && hasItem("Cancelar") && hasItem("Exportar…"),
                    "The overflow is missing query actions");
            MenuSelectionManager.defaultManager().clearSelectedPath();
            connections.doClick(0);
            require(hasItem("Conectar") && hasItem("Actualizar objetos") && hasItem("Mostrar u ocultar el explorador"),
                    "The connections menu lost global actions");
            MenuSelectionManager.defaultManager().clearSelectedPath();
            if (output != null) image(frame, output.resolve("compact.png"));
            workspace.setSelectedIndex(2);
            require(!bar.isShowing(), "The tool lost its general controls after changing tabs");
            require(query.openNewQuery(""), "Could not make a blank document from a tool");
            var header = (JPanel) workspace.getTabComponentAt(workspace.getSelectedIndex());
            for (Component part : header.getComponents()) {
                if (part instanceof JButton close) close.doClick(0);
            }
            require(workspace.getTabCount() == 4 && workspace.getSelectedIndex() == 3,
                    "Closing a single query removed or selected the wrong workspace tab");
            require(bar.isShowing() && query.isShowing() && count(query) == 2,
                    "Closing a query lost the previous document's toolbar or result");
            return null;
        });
    }

    private static void verifyFileDrop(MainFrame frame, JdbcSession session, Path folder) throws Exception {
        var query = field(frame, "queryPanel", QueryPanel.class);
        var workspace = field(frame, "workspaceTabs", JTabbedPane.class);
        Path first = Files.writeString(folder.resolve("revisión SQL.SQL"), "INSERT INTO toolbar_rows VALUES (99);");
        Path second = Files.writeString(folder.resolve("consulta dos.sql"), "SELECT 5;");
        Path ignored = Files.writeString(folder.resolve("notas.txt"), "No abrir");
        int before = edt(workspace::getTabCount);
        var previous = edt(() -> query.currentProjectQuery().pane());
        String original = edt(previous::getText);

        edt(() -> {
            TransferHandler editorDrop = previous.getTransferHandler();
            require(editorDrop != null, "The SQL editor has no drop handler");
            var clipboard = new Clipboard("editor SQL fixture");
            previous.select(0, 6);
            editorDrop.exportToClipboard(previous, clipboard, TransferHandler.COPY);
            require(original.substring(0, 6).equals(clipboard.getData(DataFlavor.stringFlavor)),
                    "The SQL file handler changed text copying");
            require(!editorDrop.importData(new TransferHandler.TransferSupport(previous, fileList(ignored))),
                    "A non-SQL file was accepted");
            require(editorDrop.importData(new TransferHandler.TransferSupport(previous, fileList(first))),
                    "Dropping a SQL file on the editor was rejected");
            return null;
        });
        await(() -> edt(() -> workspace.getTabCount() == before + 1));
        var firstTab = edt(workspace::getSelectedComponent);
        edt(() -> {
            require(query.currentProjectQuery().path().equals(first.toRealPath()), "The dropped file lost its name");
            require(query.currentSql().contains("VALUES (99)"), "The dropped SQL was not opened");
            require(original.equals(previous.getText()), "Dropping a file changed the original query");
            var drop = workspace.getTransferHandler();
            require(drop.importData(new TransferHandler.TransferSupport(workspace, fileList(first, second, ignored))),
                    "Dropping files on the tab strip was rejected");
            return null;
        });
        await(() -> edt(() -> workspace.getTabCount() == before + 2));
        edt(() -> {
            require(query.currentProjectQuery().path().equals(second.toRealPath()), "The second SQL file was skipped");
            workspace.setSelectedComponent(firstTab);
            require(query.currentProjectQuery().path().equals(first.toRealPath()), "An open file tab was replaced");
            var active = query.currentProjectQuery().pane();
            active.setCaretPosition(active.getDocument().getLength());
            require(active.getTransferHandler().importData(new TransferHandler.TransferSupport(active, new StringSelection(" -- pasted"))),
                    "The SQL file handler changed plain text paste");
            require(active.getText().endsWith(" -- pasted"), "Plain text paste produced unexpected SQL");
            return null;
        });
        require(session.execute("SELECT id FROM toolbar_rows WHERE id = 99", 10).rows().isEmpty(),
                "The imported SQL was executed automatically");
    }

    private static void verifyInspection(MainFrame frame, JdbcSession session, Path folder) throws Exception {
        var query = field(frame, "queryPanel", QueryPanel.class);
        var tabs = field(frame, "workspaceTabs", JTabbedPane.class);
        Path source = Files.writeString(folder.resolve("catálogo 🧪.sql"),
                "SELECT 0; WITH items AS (SELECT 1 AS id)\n"
                + "SELECT '🧪' AS tag, f.z_missing, f.a_missing FROM items f;");
        edt(() -> { query.openSqlPath(source); return null; });
        await(() -> edt(() -> source.toRealPath().equals(query.currentProjectQuery().path())));
        var origin = edt(tabs::getSelectedComponent);
        var pane = edt(() -> query.currentProjectQuery().pane());
        var output = edt(() -> field(query, "outputTabs", JTabbedPane.class));
        var state = edt(() -> field(query, "documents", java.util.Map.class).get(pane));
        String incomplete = "SELECT 'sin terminar";
        edt(() -> {
            pane.select(pane.documentText().indexOf("WITH"), pane.getDocument().getLength());
            inspectionAction(pane).doClick(0);
            require(query.openNewQuery(incomplete), "Could not open a second query while inspecting");
            inspectionAction(query.currentProjectQuery().pane()).doClick(0);
            return null;
        });
        await(() -> edt(() -> find(output, "sql-inspection-report", JPanel.class) != null));
        var other = edt(tabs::getSelectedComponent);
        var secondOutput = edt(() -> field(query, "outputTabs", JTabbedPane.class));
        await(() -> edt(() -> find(secondOutput, "sql-inspection-report", JPanel.class) != null));
        JPanel report = edt(() -> find(output, "sql-inspection-report", JPanel.class));
        edt(() -> {
            var failedReport = find(secondOutput, "sql-inspection-report", JPanel.class);
            require(find(failedReport, "sql-inspection-status", JTextArea.class).getText().contains("No se pudo analizar"),
                    "The incomplete SQL did not show a local error");
            require(find(failedReport, "sql-inspection-findings", JTable.class).getRowCount() == 0,
                    "The second query received the first query's findings");
            tabs.setSelectedComponent(origin);
            require(report.isShowing() && pane.isEditable()
                    && source.toRealPath().equals(query.currentProjectQuery().path()), "Report interrupted the owning file tab");
            var table = find(report, "sql-inspection-findings", JTable.class);
            require(table.getRowCount() == 2, "Both unresolved names must appear");
            table.getRowSorter().toggleSortOrder(3);
            table.setRowSelectionInterval(0, 0);
            int model = table.convertRowIndexToModel(0);
            String first = table.getModel().getValueAt(model, 3).toString();
            require(first.endsWith("a_missing"), "Expected sorting to choose the other finding");
            table.getActionMap().get(table.getInputMap().get(KeyStroke.getKeyStroke("ENTER")))
                    .actionPerformed(new java.awt.event.ActionEvent(table, 0, "ENTER"));
            require("a_missing".equals(pane.getSelectedText()), "Enter selected the wrong identifier");
            int expected = pane.documentText().indexOf("a_missing");
            require(pane.getSelectionStart() == expected, "Incorrect offset after a supplementary character");
            pane.getDocument().insertString(0, "-- Edición concurrente\n", null);
            require(!find(report, "sql-inspection-locate", JButton.class).isEnabled(), "Editing must immediately invalidate positions");
            require(find(report, "sql-inspection-status", JTextArea.class).getText().contains("Cambió"), "Missing stale warning");
            tabs.setSelectedComponent(other);
            require(incomplete.equals(query.currentSql()), "Navigation overwrote a different query");
            tabs.setSelectedComponent(origin);
            find(report, "sql-inspection-refresh", JButton.class).doClick(0);
            // The worker cannot publish before this edit because both events use the EDT.
            pane.getDocument().insertString(0, "-- Editado durante la inspección\n", null);
            return null;
        });
        await(() -> edt(() -> field(state, "inspection", SwingWorker.class) == null));
        edt(() -> {
            require(find(output, "sql-inspection-report", JPanel.class) == report, "A superseded worker replaced the report");
            pane.setText("SELECT 1;");
            find(report, "sql-inspection-refresh", JButton.class).doClick(0);
            return null;
        });
        await(() -> edt(() -> {
            var refreshed = find(output, "sql-inspection-report", JPanel.class);
            return refreshed != null && refreshed != report
                    && find(refreshed, "sql-inspection-findings", JTable.class).getRowCount() == 0;
        }));
        verifyPartialInspection(pane, output);
        try (var first = session.borrowReadOnly(4_000); var second = session.borrowReadOnly(4_000)) {
            verifyInspectionClose(query, tabs, output);
        }
    }

    private static void verifyPartialInspection(SqlEditorPane pane, JTabbedPane output) throws Exception {
        var previous = edt(() -> find(output, "sql-inspection-report", JPanel.class));
        edt(() -> {
            pane.setText("UPDATE toolbar_rows SET id = 0;\n"
                    + "SELECT t.id FROM absent_source t;\n"
                    + "SELECT '🧪', d.absent FROM (SELECT 1 AS id) d;");
            find(previous, "sql-inspection-refresh", JButton.class).doClick(0);
            return null;
        });
        await(() -> edt(() -> {
            var report = find(output, "sql-inspection-report", JPanel.class);
            return report != null && report != previous;
        }));
        edt(() -> {
            var report = find(output, "sql-inspection-report", JPanel.class);
            var notice = find(report, "sql-inspection-status", JTextArea.class).getText();
            require(notice.contains("Cobertura parcial") && notice.contains("Catálogo sin verificar")
                    && notice.contains("Sentencias fuera de alcance"), "Missing inspection coverage details");
            require(find(report, "sql-inspection-findings", JTable.class).getRowCount() == 1,
                    "Partial coverage hid a finding with a known source");
            find(report, "sql-inspection-locate", JButton.class).doClick(0);
            require("absent".equals(pane.getSelectedText()), "A partial report lost the exact finding location");
            return null;
        });
    }

    private static void verifyInspectionClose(QueryPanel query, JTabbedPane tabs, JTabbedPane output) throws Exception {
        edt(() -> {
            var existing = find(output, "sql-inspection-report", JPanel.class);
            require(query.openNewQuery(""), "Could not open a blank query to close");
            var closingPane = query.currentProjectQuery().pane();
            var closingState = field(query, "documents", java.util.Map.class).get(closingPane);
            var closingOutput = field(query, "outputTabs", JTabbedPane.class);
            inspectionAction(closingPane).doClick(0);
            var running = field(closingState, "inspection", SwingWorker.class);
            var header = (JPanel) tabs.getTabComponentAt(tabs.getSelectedIndex());
            for (Component part : header.getComponents()) {
                if (part instanceof JButton close) close.doClick(0);
            }
            require(running.isCancelled() && field(closingState, "inspection", SwingWorker.class) == null,
                    "Closing a query left its inspection running");
            require(find(closingOutput, "sql-inspection-report", JPanel.class) == null, "The closed query received a report");
            require(find(output, "sql-inspection-report", JPanel.class) == existing, "Closing one query removed another report");
            return null;
        });
    }

    private static JMenuItem inspectionAction(SqlEditorPane pane) {
        for (Component item : pane.getComponentPopupMenu().getComponents()) {
            if (item instanceof JMenuItem action && action.getText().equals("Inspeccionar SQL…")) return action;
        }
        throw new AssertionError("Missing SQL inspection action");
    }

    private static void verifyMigrationTargetReview(MainFrame frame, JdbcSession session, Path folder) throws Exception {
        session.connection().setReadOnly(false);
        Path migrations = Files.createDirectory(folder.resolve("review-target"));
        Files.writeString(migrations.resolve("V1__probe.sql"), "CREATE TABLE dialog_deploy_probe(id INTEGER);");
        var pending = com.nexodb.db.MigrationService.plan(session.connection(), DatabaseType.H2, migrations);
        var decision = new FutureTask<>(() -> MigrationDeploymentDialog.show(frame, session, migrations, pending, List.of(session)));
        SwingUtilities.invokeLater(decision);
        await(() -> edt(() -> java.util.Arrays.stream(java.awt.Window.getWindows())
                .anyMatch(window -> window instanceof MigrationDeploymentDialog && window.isShowing())));
        var dialog = edt(() -> java.util.Arrays.stream(java.awt.Window.getWindows())
                .filter(window -> window instanceof MigrationDeploymentDialog && window.isShowing()).findFirst().orElseThrow());
        try {
            var inspect = edt(() -> button(dialog, "Revisar destino"));
            var apply = edt(() -> button(dialog, "Aplicar migraciones"));
            var confirm = edt(() -> button(dialog, "Confirmo el ambiente destino y la revisión del SQL"));
            edt(() -> {
                confirm.doClick(0);
                require(!apply.isEnabled(), "Confirmation alone enabled migration");
                inspect.doClick(0);
                return null;
            });
            await(() -> edt(inspect::isEnabled));
            edt(() -> {
                require(!apply.isEnabled(), "A refreshed review retained a previous confirmation");
                confirm.doClick(0);
                require(apply.isEnabled(), "A reviewed and confirmed migration remained disabled");
                apply.doClick(0);
                return null;
            });
            var accepted = decision.get(20, TimeUnit.SECONDS);
            require(accepted.accepted() && accepted.review() != null, "Dialog did not pass its review to the deployment");
            session.execute("CREATE TABLE dialog_destination_change(id INTEGER)", 10);
            try {
                com.nexodb.db.MigrationService.migrate(session.connection(), DatabaseType.H2, migrations, () -> false,
                        accepted.environment(), accepted.review());
                throw new AssertionError("A reviewed dialog applied after target changes");
            } catch (com.nexodb.db.MigrationService.TargetReviewException expected) {
                require(com.nexodb.db.MigrationService.history(session.connection(), DatabaseType.H2).isEmpty(),
                        "Rejecting the dialog wrote migration history");
                require(session.execute("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME IN "
                        + "('DIALOG_DEPLOY_PROBE','adisdb_schema_history')", 1).rows().get(0).equals(List.of(0L)),
                        "Rejecting the dialog created a table");
            }
        } finally {
            edt(() -> { dialog.dispose(); return null; });
        }
    }

    private static AbstractButton button(Container root, String text) {
        for (Component item : root.getComponents()) {
            if (item instanceof AbstractButton candidate && text.equals(candidate.getText())) return candidate;
            if (item instanceof Container nested) {
                AbstractButton match = button(nested, text);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static Transferable fileList(Path... files) {
        return new Transferable() {
            @Override public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[]{DataFlavor.javaFileListFlavor};
            }
            @Override public boolean isDataFlavorSupported(DataFlavor flavor) {
                return DataFlavor.javaFileListFlavor.equals(flavor);
            }
            @Override public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
                return java.util.Arrays.stream(files).map(Path::toFile).toList();
            }
        };
    }

    private static int count(QueryPanel query) throws Exception {
        var result = field(query, "currentResult", QueryResult.class);
        return result == null ? 0 : result.rows().size();
    }

    private static void awaitResult(QueryPanel query, int expected) throws Exception {
        try {
            await(() -> edt(() -> count(query) == expected));
        } catch (AssertionError mismatch) {
            throw new AssertionError(edt(() -> "expected=" + expected + ", received=" + count(query)
                    + ", database=" + query.activeDatabase() + ", selected=" + query.currentSql()
                    + ", messages=" + field(query, "messages", JTextArea.class).getText()), mismatch);
        }
    }

    private static boolean visible(JComponent view) {
        return view.isShowing() && view.getVisibleRect().contains(0, 0, view.getWidth(), view.getHeight())
                && view.getWidth() >= view.getPreferredSize().width;
    }

    private static boolean hasItem(String text) {
        for (MenuElement path : MenuSelectionManager.defaultManager().getSelectedPath()) {
            if (path instanceof JPopupMenu menu) {
                for (Component item : menu.getComponents()) {
                    if (item instanceof JMenuItem entry && text.equals(entry.getText())) return true;
                    if (item instanceof JMenu submenu && containsItem(submenu, text)) return true;
                }
            }
        }
        return false;
    }

    private static boolean containsItem(JMenu menu, String text) {
        for (Component child : menu.getMenuComponents()) {
            if (child instanceof JMenuItem item && text.equals(item.getText())) return true;
            if (child instanceof JMenu submenu && containsItem(submenu, text)) return true;
        }
        return false;
    }

    private static void image(MainFrame frame, Path target) throws Exception {
        var panel = frame.getRootPane();
        var image = new BufferedImage(panel.getWidth(), Math.min(panel.getHeight(), 375), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try { panel.printAll(graphics); } finally { graphics.dispose(); }
        ImageIO.write(image, "png", target.toFile());
    }

    private static <T> T find(Container root, String name, Class<T> type) {
        for (Component part : root.getComponents()) {
            if (type.isInstance(part) && name.equals(part.getName())) return type.cast(part);
            if (part instanceof Container nested) {
                T found = find(nested, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }

    private static <T> T edt(Callable<T> test) throws Exception {
        var task = new FutureTask<>(test);
        SwingUtilities.invokeLater(task);
        return task.get(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 20), TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 25));
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError("The query result did not arrive");
    }

    private static void require(boolean passes, String message) {
        if (!passes) throw new AssertionError(message);
    }
}
