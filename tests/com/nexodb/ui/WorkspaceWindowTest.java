package com.nexodb.ui;

import com.formdev.flatlaf.util.UIScale;
import com.nexodb.util.AppSettings;
import com.nexodb.util.WorkspaceLayoutStore;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.nio.file.Files;
import java.nio.file.Path;

public final class WorkspaceWindowTest {
    public static void main(String[] args) throws Exception {
        Path settings = Path.of(System.getProperty("nexodb.settingsFile"));
        if (Files.exists(settings)) throw new AssertionError("Expected an empty test profile");
        System.clearProperty("nexodb.disableDraftPersistence");
        AppSettings.put("theme", "light");
        AppSettings.put("workspace.last", "Test workspace");
        boolean mac = ThemeManager.isMac();
        WorkspaceLayoutStore.configured().save("Test workspace", new WorkspaceLayoutStore.Layout(
                true, 310, 1, mac ? -15_000 : 20, mac ? -15_000 : 20,
                mac ? 3_500 : 980, mac ? 2_500 : 680, false, false));
        MainFrame[] frame = new MainFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                ThemeManager.initialize();
                frame[0] = new MainFrame();
                frame[0].setVisible(true);
            });
            Toolkit.getDefaultToolkit().sync();
            SwingUtilities.invokeAndWait(() -> {
                verify(frame[0], mac);
                verifyWorkspaceClosing(frame[0]);
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) frame[0].dispose();
            });
        }
        System.out.printf("WorkspaceWindowTest: OK (workspace close and reopen at %.0f%%)%n",
                UIScale.getZoomFactor() * 100);
        System.exit(0);
    }

    private static void verify(MainFrame frame, boolean mac) {
        float expectedZoom = mac ? 0.8f : 1f;
        if (Math.abs(UIScale.getZoomFactor() - expectedZoom) > 0.01f)
            throw new AssertionError("Unexpected workspace zoom: " + UIScale.getZoomFactor());
        if (!frame.isShowing() || !frame.getJMenuBar().isShowing() || frame.getContentPane().getHeight() <= 0)
            throw new AssertionError("The main window, menus or workspace failed to display");
        if (mac) {
            GraphicsConfiguration primary = GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration();
            var insets = Toolkit.getDefaultToolkit().getScreenInsets(primary);
            Rectangle area = primary.getBounds();
            area.x += insets.left;
            area.y += insets.top;
            area.width -= insets.left + insets.right;
            area.height -= insets.top + insets.bottom;
            if (!area.contains(frame.getBounds()))
                throw new AssertionError("The restored window extends outside " + area + ": " + frame.getBounds());
        }
    }

    private static void verifyWorkspaceClosing(MainFrame frame) {
        QueryPanel query = find(frame, QueryPanel.class);
        JTabbedPane tabs = (JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, query);
        JButton toggle = button(frame, "Cerrar área de trabajo");
        if (!toggle.isShowing()) throw new AssertionError("The workspace toggle is hidden in the SQL toolbar");

        if (!query.openNewQuery("SELECT 216")) throw new AssertionError("Could not create a SQL draft");
        Component draft = tabs.getSelectedComponent();
        toggle.doClick();
        requireClosed(frame, tabs, toggle);
        toggle.doClick();
        if (!tabs.isShowing() || draft != tabs.getSelectedComponent() || !query.currentSql().equals("SELECT 216"))
            throw new AssertionError("Hiding the workspace lost the active draft");

        button(tabs.getTabComponentAt(0), "Cerrar consulta").doClick();
        if (!tabs.isShowing() || tabs.getTabCount() != 1 || draft != tabs.getSelectedComponent())
            throw new AssertionError("Closing a non-final tab changed the active draft or hid the workspace");

        JButton close = button(tabs.getTabComponentAt(0), "Cerrar consulta");
        answerClosePrompt(frame, close, "Cancelar");
        if (!tabs.isShowing() || !query.currentSql().equals("SELECT 216"))
            throw new AssertionError("Cancelling the close lost the draft");
        answerClosePrompt(frame, close, "No guardar");
        requireClosed(frame, tabs, toggle);

        button(frame, "Abrir área de trabajo", false).doClick();
        if (!tabs.isShowing() || tabs.getTabCount() != 1 || !query.currentSql().isBlank()
                || button(frame, "Abrir área de trabajo", false).isShowing())
            throw new AssertionError("The workspace did not reopen with an empty editor");

        button(tabs.getTabComponentAt(0), "Cerrar consulta").doClick();
        requireClosed(frame, tabs, toggle);
        if (!query.openNewQuery("SELECT 1") || !tabs.isShowing() || !query.currentSql().equals("SELECT 1"))
            throw new AssertionError("Opening a SQL query did not reveal the closed workspace");
    }

    private static void requireClosed(MainFrame frame, JTabbedPane tabs, JButton toggle) {
        if (tabs.isShowing() || !toggle.isShowing() || !toggle.getToolTipText().equals("Abrir área de trabajo")
                || !button(frame, "Abrir área de trabajo", false).isShowing())
            throw new AssertionError("The closed workspace did not expose its reopen controls");
    }

    private static void answerClosePrompt(MainFrame frame, JButton close, String answer) {
        boolean[] answered = {false};
        Timer timer = new Timer(25, event -> {
            for (var owned : frame.getOwnedWindows()) {
                if (!(owned instanceof JDialog dialog) || !dialog.isShowing()) continue;
                JOptionPane prompt = find(dialog, JOptionPane.class);
                if (prompt != null && dialog.getTitle().equals("Cerrar consulta")) {
                    answered[0] = true;
                    prompt.setValue(answer);
                }
            }
        });
        timer.start();
        try {
            close.doClick();
        } finally {
            timer.stop();
        }
        if (!answered[0]) throw new AssertionError("Closing the draft did not ask about unsaved changes");
    }

    private static JButton button(Component root, String caption) {
        return button(root, caption, true);
    }

    private static JButton button(Component root, String caption, boolean tooltip) {
        JButton button = find(root, JButton.class,
                candidate -> caption.equals(tooltip ? candidate.getToolTipText() : candidate.getText()));
        if (button == null) throw new AssertionError("Missing button " + caption);
        return button;
    }

    private static <T extends Component> T find(Component root, Class<T> type) {
        return find(root, type, component -> true);
    }

    private static <T extends Component> T find(Component root, Class<T> type,
                                                 java.util.function.Predicate<T> matches) {
        if (type.isInstance(root) && matches.test(type.cast(root))) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T result = find(child, type, matches);
            if (result != null) return result;
        }
        return null;
    }
}
