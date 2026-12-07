package com.nexodb.ui;

import com.nexodb.util.BackgroundOperations;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

public final class BackgroundOperationsPanelTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("nexodb.settingsFile", Files.createTempDirectory("adisdb-operation-ui")
                .resolve("settings.properties").toString());
        boolean graphical = !GraphicsEnvironment.isHeadless();
        if (graphical) {
            I18n.initialize("en");
            ThemeManager.select("dark");
        }
        BackgroundOperations.configure(2, 1, 60);
        var export = BackgroundOperations.create(BackgroundOperations.Kind.EXPORT,
                "Sample export", "Test connection", () -> {}, null);
        export.awaitTurn();
        export.progress(35, "350 rows");
        SwingUtilities.invokeAndWait(() -> verify(export, graphical, args));
        export.complete("350 rows");
        BackgroundOperations.clearFinished();
        System.out.println("BackgroundOperationsPanelTest: OK (batch refresh, sorted selection and readable controls"
                + (graphical ? ", 900 x 620, English dark theme and applied limits" : "") + ")");
        System.exit(0);
    }

    private static void verify(BackgroundOperations.Operation export, boolean graphical, String[] args) {
        var panel = new BackgroundOperationsPanel();
        JFrame frame = null;
        try {
            if (graphical) {
                frame = new JFrame("AdisDB");
                frame.add(panel);
                frame.setSize(900, 620);
                frame.setVisible(true);
            }
            var table = (JTable) find(panel, "operations-table");
            var limits = (JButton) find(panel, "operations-limits");
            var summary = find(panel, "operations-summary");
            if (limits == null || summary == null) throw new AssertionError("Missing compact controls");
            equal(1, table.getRowCount());
            equal("Sample export", table.getValueAt(0, 0));
            equal("35%", table.getValueAt(0, 7));
            table.getRowSorter().toggleSortOrder(0);
            table.setRowSelectionInterval(0, 0);
            var events = new AtomicInteger();
            table.getModel().addTableModelListener(event -> events.incrementAndGet());
            try (var query = BackgroundOperations.create(BackgroundOperations.Kind.COUNT,
                    "Another task", "Another connection", null, null)) {
                refresh(panel);
                equal(1, events.get());
                equal("Sample export", table.getValueAt(table.getSelectedRow(), 0));
                export.progress(46, "460 rows");
                refresh(panel);
                equal(2, events.get());
                equal("46%", table.getValueAt(table.getSelectedRow(), 7));
            }
            if (graphical) {
                requireVisible(limits, panel);
                requireVisible(summary, panel);
                var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                if (scroll.getViewport().getExtentSize().height < table.getRowHeight() * 4) {
                    throw new AssertionError("The footer leaves too little room for the table");
                }
                checkLimitsDialog(limits);
                if (args.length > 0) {
                    var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try { panel.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", Path.of(args[0]).toFile());
                }
            }
        } catch (ReflectiveOperationException | java.io.IOException error) {
            throw new AssertionError(error);
        } finally {
            panel.disposePanel();
            if (frame != null) frame.dispose();
        }
    }

    private static void refresh(BackgroundOperationsPanel panel) throws ReflectiveOperationException {
        var method = BackgroundOperationsPanel.class.getDeclaredMethod("refresh");
        method.setAccessible(true);
        method.invoke(panel);
    }

    private static void checkLimitsDialog(JButton limits) {
        equal("Execution limits", limits.getText());
        var failure = new AtomicReference<Throwable>();
        var seen = new AtomicInteger();
        var interact = new Timer(100, event -> {
            for (Window window : Window.getWindows()) {
                if (!(window instanceof JDialog dialog) || !dialog.isShowing()) continue;
                try {
                    equal("Execution limits", dialog.getTitle());
                    List<JSpinner> inputs = collect(dialog, JSpinner.class);
                    equal(3, inputs.size());
                    inputs.get(0).setValue(3);
                    JButton apply = collect(dialog, JButton.class).stream()
                            .filter(button -> "Apply limits".equals(button.getText())).findFirst().orElseThrow();
                    seen.incrementAndGet();
                    apply.doClick();
                } catch (Throwable error) {
                    failure.set(error);
                    dialog.dispose();
                }
                return;
            }
            failure.set(new AssertionError("The limits dialog did not open"));
        });
        interact.setRepeats(false);
        interact.start();
        limits.doClick();
        if (failure.get() != null) throw new AssertionError(failure.get());
        equal(1, seen.get());
        equal(3, BackgroundOperations.maxConcurrent());
    }

    private static void requireVisible(Component component, Container panel) {
        Rectangle bounds = SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), panel);
        if (!new Rectangle(panel.getSize()).contains(bounds) || bounds.isEmpty()) {
            throw new AssertionError("Clipped component " + component.getName() + " at " + bounds);
        }
    }

    private static Component find(Container root, String name) {
        return collect(root, Component.class).stream()
                .filter(component -> Objects.equals(name, component.getName())).findFirst().orElse(null);
    }

    private static <T extends Component> List<T> collect(Container root, Class<T> type) {
        List<T> matches = new ArrayList<>();
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) matches.add(type.cast(component));
            if (component instanceof Container child) matches.addAll(collect(child, type));
        }
        return matches;
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
