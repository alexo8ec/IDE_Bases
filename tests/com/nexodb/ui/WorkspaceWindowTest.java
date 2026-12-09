package com.nexodb.ui;

import com.formdev.flatlaf.util.UIScale;
import com.nexodb.util.AppSettings;
import com.nexodb.util.WorkspaceLayoutStore;

import javax.swing.SwingUtilities;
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
            SwingUtilities.invokeAndWait(() -> verify(frame[0], mac));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (frame[0] != null) frame[0].dispose();
            });
        }
        System.out.printf("WorkspaceWindowTest: OK (workspace displayed at %.0f%%)%n",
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
}
