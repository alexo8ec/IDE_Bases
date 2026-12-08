package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryResult;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

public final class MappedComparisonWindowTest {
    public static void main(String[] args) throws Exception {
        I18n.initialize("es");
        com.formdev.flatlaf.FlatLightLaf.setup();
        Path directory = Files.createTempDirectory("adisdb-mapped-ui-");
        Path report = directory.resolve("private-report.html");
        try (var left = JdbcSession.open(profile("mapped_left"), new char[0]);
             var right = JdbcSession.open(profile("mapped_right"), new char[0])) {
            left.execute("CREATE TABLE LEFT_ROWS(id INT PRIMARY KEY, label VARCHAR(20))", 10);
            left.execute("INSERT INTO LEFT_ROWS VALUES(1,'secret-left'),(2,'outside')", 10);
            right.execute("CREATE TABLE RIGHT_ROWS(code INT PRIMARY KEY, title VARCHAR(20))", 10);
            right.execute("INSERT INTO RIGHT_ROWS VALUES(1,'secret-right')", 10);
            var dialog = edt(() -> {
                var window = new MappedComparisonDialog(null, left, List.of(left, right));
                window.setModal(false);
                window.setSize(480, 350);
                window.setVisible(true);
                return window;
            });
            try { verify(dialog, report, args.length == 0 ? null : Path.of(args[0])); }
            finally {
                edt(() -> {
                    for (Window popup : dialog.getOwnedWindows()) popup.dispose();
                    dialog.dispose();
                    return null;
                });
            }
        } finally {
            Files.deleteIfExists(report);
            Files.deleteIfExists(directory);
        }
        verifyLoaded();
        System.out.println("MappedComparisonWindowTest: OK (stale comparison, private HTML, visible actions, offline results with partial coverage)");
    }

    private static void verifyLoaded() throws Exception {
        QueryResult origin, target;
        try (var session = JdbcSession.open(profile("mapped_cached"), new char[0])) {
            session.execute("CREATE TABLE ITEM (ID INT PRIMARY KEY, LABEL VARCHAR(20))", 5);
            session.execute("INSERT INTO ITEM VALUES (1, 'anterior'), (2, 'otra')", 5);
            origin = session.execute("SELECT ID, LABEL FROM ITEM ORDER BY ID", 5);
            session.execute("UPDATE ITEM SET LABEL='actual' WHERE ID=1", 5);
            target = session.execute("SELECT ID, LABEL FROM ITEM ORDER BY ID", 1);
        }
        var dialog = edt(() -> {
            var window = new MappedComparisonDialog(null, new MappedComparisonDialog.Loaded("Anterior", origin),
                    new MappedComparisonDialog.Loaded("Actual", target));
            window.setModal(false);
            window.setSize(480, 350);
            window.setVisible(true);
            return window;
        });
        try {
            edt(() -> {
                var mapping = field(dialog, "mapping", DefaultTableModel.class);
                require(mapping.getRowCount() == 2, "The loaded labels were not mapped");
                mapping.setValueAt(Boolean.TRUE, 0, 2);
                field(dialog, "run", JButton.class).doClick(0);
                return null;
            });
            JButton report = field(dialog, "saveReport", JButton.class);
            await(() -> edt(report::isEnabled));
            edt(() -> {
                var details = field(dialog, "details", DefaultTableModel.class);
                require(details.getRowCount() == 1 && "anterior".equals(details.getValueAt(0, 4))
                        && "actual".equals(details.getValueAt(0, 5)), "The comparison did not use the original rows");
                require(field(dialog, "status", JLabel.class).getText().contains("sin determinar"), "Unloaded rows appeared missing");
                require(!field(dialog, "synchronize", JMenuItem.class).isVisible(), "A cached comparison allowed writing");
                return null;
            });
        } finally {
            edt(() -> { dialog.dispose(); return null; });
        }
    }

    private static void verify(MappedComparisonDialog dialog, Path report, Path preview) throws Exception {
        JButton run = field(dialog, "run", JButton.class);
        JButton save = field(dialog, "saveReport", JButton.class);
        var status = field(dialog, "status", JLabel.class);
        var details = field(dialog, "details", DefaultTableModel.class);
        var differences = field(dialog, "differences", JTable.class);
        edt(() -> {
            var left = field(dialog, "left", Object.class);
            var right = field(dialog, "right", Object.class);
            field(left, "query", JTextArea.class).setText("SELECT id, label FROM LEFT_ROWS ORDER BY id");
            var query = field(right, "query", JTextArea.class);
            query.setText("SELECT code, title FROM RIGHT_ROWS");
            var mapping = field(dialog, "mapping", DefaultTableModel.class);
            mapping.setValueAt("ID", 0, 0);
            mapping.setValueAt("CODE", 0, 1);
            mapping.addRow(new Object[]{"LABEL", "TITLE", false});
            field(dialog, "limit", JSpinner.class).setValue(1);
            run.doClick(0);
            query.setText("SELECT code, title FROM RIGHT_ROWS WHERE 'private-predicate'='private-predicate'");
            return null;
        });
        await(() -> edt(run::isEnabled));
        edt(() -> {
            require(!save.isEnabled() && details.getRowCount() == 0 && status.getText().startsWith("Cambió la configuración"),
                    "A result from an edited comparison was published");
            run.doClick(0);
            return null;
        });
        await(() -> edt(save::isEnabled));
        edt(() -> {
            if (preview != null) {
                var root = dialog.getContentPane();
                var image = new java.awt.image.BufferedImage(root.getWidth(), root.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { root.printAll(graphics); } finally { graphics.dispose(); }
                javax.imageio.ImageIO.write(image, "png", preview.toFile());
            }
            require(status.getText().contains("Comparación parcial") && status.getText().contains("sin determinar")
                    && details.getRowCount() == 1, "The comparison lost its partial coverage details");
            require(differences.isShowing() && differences.getVisibleRect().height >= differences.getRowHeight(),
                    "The comparison row was clipped: " + differences.getVisibleRect());
            require(save.getVisibleRect().width == save.getWidth()
                            && save.getVisibleRect().height == save.getHeight()
                            && save.getWidth() >= save.getPreferredSize().width,
                    "The report action was clipped: visible " + save.getVisibleRect() + " actual " + save.getSize()
                            + " preferred " + save.getPreferredSize());
            return null;
        });
        SwingUtilities.invokeLater(() -> save.doClick(0));
        await(() -> edt(() -> {
            for (Window window : Window.getWindows()) {
                if (window == dialog || !window.isShowing()) continue;
                JFileChooser picker = chooser(window);
                if (picker == null) continue;
                picker.setSelectedFile(report.toFile());
                picker.approveSelection();
                return true;
            }
            return false;
        }));
        await(() -> Files.isRegularFile(report));
        String html = Files.readString(report);
        require(html.contains("Comparación parcial") && html.contains("Columna modificada")
                && !html.contains("secret-left") && !html.contains("secret-right") && !html.contains("private-predicate"),
                "The saved HTML did not preserve coverage or redact data");
        edt(() -> {
            var tabs = field(dialog, "reviewTabs", JTabbedPane.class);
            require(tabs.getSelectedComponent() == SwingUtilities.getAncestorOfClass(JScrollPane.class, differences),
                    "The comparison did not show its results tab");
            tabs.setSelectedIndex(1);
            require(field(dialog, "columns", JTable.class).isShowing(), "Column mapping became inaccessible");
            tabs.setSelectedIndex(0);
            require(field(field(dialog, "left", Object.class), "query", JTextArea.class).isShowing(),
                    "The source form became inaccessible");
            var limit = field(dialog, "limit", JSpinner.class);
            ((JSpinner.DefaultEditor) limit.getEditor()).getTextField().setText("2");
            require(!save.isEnabled() && details.getRowCount() == 0, "A typed limit left a stale export enabled");
            return null;
        });
    }

    private static JFileChooser chooser(Component component) {
        if (component instanceof JFileChooser picker) return picker;
        if (component instanceof Container parent) {
            for (Component child : parent.getComponents()) {
                var found = chooser(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ConnectionProfile profile(String id) {
        String database = "mem:" + id;
        String driver = Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString();
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, database, "sa", "jdbc:h2:" + database,
                "org.h2.Driver", driver, false);
    }

    private static <T> T field(Object target, String name, Class<T> type) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }

    private static void await(Callable<Boolean> ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            if (ready.call()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for the comparison window");
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var result = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(result);
        return result.get();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
