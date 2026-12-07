package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.awt.Graphics2D;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class DataSearchWindowTest {
    public static void main(String[] args) throws Exception {
        I18n.initialize("es");
        FlatDarkLaf.setup();
        var profile = new ConnectionProfile("search-window-fixture", "H2 de prueba", DatabaseType.H2, "", 0,
                "mem:data-search-window", "sa", "jdbc:h2:mem:data-search-window", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE ITEMS (id INTEGER PRIMARY KEY, label VARCHAR(50))", 10);
            session.execute("CREATE TABLE \"items\" (id INTEGER PRIMARY KEY, title VARCHAR(50), content BLOB)", 10);
            session.execute("INSERT INTO ITEMS VALUES (1, 'fixture-upper')", 10);
            session.execute("INSERT INTO \"items\" VALUES (2, 'fixture-lower', NULL)", 10);
            session.connection().setAutoCommit(false);
            session.execute("INSERT INTO ITEMS VALUES (3, 'fixture-uncommitted')", 10);
            verify(session, args.length == 0 ? null : Path.of(args[0]));
            if (session.connection().getAutoCommit() || session.execute("SELECT ID FROM ITEMS", 10).rows().size() != 2) {
                throw new AssertionError("The search changed the editor transaction");
            }
            session.connection().rollback();
        }
        System.out.println("DataSearchWindowTest: OK (case-sensitive tables, read-only sibling, compact controls, visible selection, progress and Enter)");
        System.exit(0);
    }

    private static void verify(JdbcSession session, Path preview) throws Exception {
        var opened = new AtomicReference<String>();
        var panel = edt(() -> new DataSearchPanel(session, "PUBLIC", "ITEMS", opened::set));
        var frame = edt(() -> {
            var window = new JFrame("AdisDB");
            window.setContentPane(panel);
            window.setSize(900, 620);
            window.setVisible(true);
            return window;
        });
        try {
            var run = field(panel, "run", JButton.class);
            var selected = field(panel, "selected", JTable.class);
            var results = field(panel, "found", JTable.class);
            var filter = field(panel, "filter", JTextField.class);
            var term = field(panel, "search", JTextField.class);
            await(() -> run.isEnabled() && selected.getRowCount() == 2);
            edt(() -> {
                field(panel, "clear", JButton.class).doClick(0);
                if (run.isEnabled()) throw new AssertionError("Search enabled with empty scope");
                filter.setText("unavailable");
                if (selected.getRowCount() != 0 || field(panel, "selectVisible", JButton.class).isEnabled()) {
                    throw new AssertionError("An empty table filter accepts selection");
                }
                filter.setText("items");
                field(panel, "selectVisible", JButton.class).doClick(0);
                term.setText("fixture");
                run.doClick(0);
                if (!field(panel, "progress", JProgressBar.class).isIndeterminate()) {
                    throw new AssertionError("No progress during catalog lookup");
                }
                return null;
            });
            await(() -> run.isEnabled() && results.getRowCount() == 2);
            edt(() -> {
                for (int row = 0; row < results.getRowCount(); row++) {
                    if (!"1".equals(results.getValueAt(row, 1))) throw new AssertionError("The search included an uncommitted row");
                }
                int lower = "items".equals(results.getValueAt(0, 0)) ? 0 : 1;
                results.setRowSelectionInterval(lower, lower);
                var open = results.getActionMap().get("open-search-match");
                open.actionPerformed(new ActionEvent(results, ActionEvent.ACTION_PERFORMED, ""));
                if (opened.get() == null || !opened.get().contains("\"PUBLIC\".\"items\"")
                        || !opened.get().contains("\"TITLE\"") || opened.get().contains("\"CONTENT\"")) {
                    throw new AssertionError("The result did not use the selected table's exact name and columns");
                }
                var progress = field(panel, "progress", JProgressBar.class);
                if (progress.getValue() != 2 || progress.getMaximum() != 2) throw new AssertionError("Wrong final progress");
                var split = (JSplitPane) SwingUtilities.getAncestorOfClass(JSplitPane.class, selected);
                for (int location : new int[]{250, 345}) {
                    split.setDividerLocation(location);
                    frame.validate();
                    for (String name : java.util.List.of("selectVisible", "clear", "run", "results")) {
                        var button = field(panel, name, JButton.class);
                        if (button.getWidth() < button.getPreferredSize().width ||
                                !button.getVisibleRect().contains(0, 0, button.getWidth(), button.getHeight())) {
                            throw new AssertionError("Button clipped at divider " + location + ": " + name
                                    + " (" + button.getSize() + ", preferred " + button.getPreferredSize()
                                    + ", visible " + button.getVisibleRect() + ")");
                        }
                    }
                }
                if (preview != null) {
                    var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D graphics = image.createGraphics();
                    try { panel.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", preview.toFile());
                }
                return null;
            });
        } finally {
            edt(() -> { panel.disposePanel(); frame.dispose(); return null; });
        }
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 35));
        while (System.nanoTime() < deadline) {
            if (edt(condition)) return;
            Thread.sleep(30);
        }
        throw new AssertionError("Timed out waiting for the search");
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<>(task);
        SwingUtilities.invokeLater(future);
        return future.get(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 20), TimeUnit.SECONDS);
    }

    private static <T> T field(DataSearchPanel panel, String name, Class<T> type) throws Exception {
        var field = DataSearchPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(panel));
    }
}
