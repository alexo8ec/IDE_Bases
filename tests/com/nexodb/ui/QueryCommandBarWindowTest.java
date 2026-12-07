package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryResult;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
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
        ThemeManager.select("dark");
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
                field(window, "queryPanel", QueryPanel.class).setSession(session);
                return window;
            });
            try {
                verify(frame, args.length == 0 ? null : Path.of(args[0]));
            } finally {
                edt(() -> {
                    field(frame, "scheduledTasks", com.nexodb.db.ScheduledTasks.class).close();
                    frame.dispose();
                    return null;
                });
            }
        }
        System.out.println("QueryCommandBarWindowTest: OK (global toolbar, active tab, per-query limit and read-only state, overflow and retained global actions)");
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
            require(more.isShowing() && connections.isShowing(), "The global entries are unavailable");
            return null;
        });
        await(() -> edt(execute::isEnabled));
        edt(() -> { execute.doClick(0); return null; });
        awaitResult(query, 1);
        edt(() -> {
            readOnly.setSelected(false);
            require(query.openNewQuery("SELECT id FROM toolbar_rows WHERE id >= 2 ORDER BY id;"), "Could not open second query");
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
            tabs.setSelectedIndex(2);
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
            var recovery = new JPanel();
            workspace.addTab("Herramienta de prueba", recovery);
            workspace.setSelectedComponent(recovery);
            require(!bar.isShowing(), "SQL commands remained visible outside a query");
            workspace.setSelectedComponent(query);
            require(bar.isShowing() && count(query) == 2, "Returning to the query lost the toolbar or result");
            return null;
        });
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
