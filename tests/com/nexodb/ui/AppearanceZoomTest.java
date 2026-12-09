package com.nexodb.ui;

import com.formdev.flatlaf.util.UIScale;
import com.nexodb.util.AppSettings;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.text.StyleConstants;
import java.awt.Rectangle;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

public final class AppearanceZoomTest {
    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("adisdb-zoom-test-");
        var settings = directory.resolve("settings.properties");
        System.setProperty("nexodb.settingsFile", settings.toString());
        try {
            for (String choice : new String[]{"default", "invalid"}) {
                if (ThemeManager.interfaceZoomPercent(true, choice) != 80
                        || ThemeManager.interfaceZoomPercent(false, choice) != 100)
                    throw new AssertionError("Incorrect platform default for " + choice);
            }
            if (ThemeManager.interfaceZoomPercent(true, "85") != 85
                    || ThemeManager.interfaceZoomPercent(true, "90") != 90
                    || ThemeManager.interfaceZoomPercent(true, "125") != 125)
                throw new AssertionError("The macOS default overwrote a saved zoom");
            AppSettings.put("theme", "light");
            if (args.length > 0) AppSettings.put("ui.zoom", args[0]);
            boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac");
            int expectedZoom = args.length == 0 || args[0].equals("invalid") || args[0].equals("default") ? (mac ? 80 : 100)
                    : Integer.parseInt(args[0]);
            SwingUtilities.invokeAndWait(() -> verify(expectedZoom));
            System.out.println("AppearanceZoomTest: OK (" + expectedZoom + "%)");
        } finally {
            Files.deleteIfExists(settings);
            Files.delete(directory);
        }
    }

    private static void verify(int expectedZoom) {
        ThemeManager.initialize();
        if (Math.abs(UIScale.getZoomFactor() - expectedZoom / 100f) > 0.01f)
            throw new AssertionError("Unexpected application zoom: " + UIScale.getZoomFactor());
        var button = new JButton("Zoom");
        var raster = IconFactory.database(com.nexodb.model.DatabaseType.H2, 20);
        var vector = IconFactory.of(IconFactory.Kind.PLAY, 20);
        int expectedIcon = ThemeManager.isMac() ? Math.round(20 * expectedZoom / 100f) : 20;
        if (raster.getIconWidth() != expectedIcon || vector.getIconHeight() != expectedIcon)
            throw new AssertionError("Custom icons do not match the platform zoom");
        int originalSize = button.getFont().getSize();
        var editor = new SqlEditorPane();
        int editorSize = StyleConstants.getFontSize(editor.getStyle("default"));
        if (editorSize != Math.round(14 * expectedZoom / 100f))
            throw new AssertionError("SQL editor did not receive the application zoom: " + editorSize);
        if (ThemeManager.isMac() || expectedZoom != 100) {
            if (!button.getFont().equals(UIManager.getLookAndFeelDefaults().getFont("defaultFont")))
                throw new AssertionError("Swing components are overriding the zoomed look-and-feel font");
        } else if (originalSize != 13) {
            throw new AssertionError("The default desktop font changed");
        }
        ThemeManager.select("dark");
        if (new JButton().getFont().getSize() != originalSize)
            throw new AssertionError("The chosen zoom changed with the theme");
        ThemeManager.saveInterfaceZoom("100");
        if (!AppSettings.get("ui.zoom", "").equals("100"))
            throw new AssertionError("Zoom was not persisted");
        ThemeManager.saveInterfaceZoom(ThemeManager.DEFAULT_ZOOM);
        if (!ThemeManager.interfaceZoomPreference().equals("default"))
            throw new AssertionError("The user cannot return to the platform default");
        var area = new Rectangle(-1440, 25, 1440, 800);
        var oversized = new Rectangle(-1500, 0, 1800, 1000);
        if (!DialogPosition.fitBounds(oversized, area).equals(area))
            throw new AssertionError("An oversized window did not fit a secondary monitor");
        var normal = new Rectangle(-1200, 45, 900, 670);
        if (!DialogPosition.fitBounds(normal, area).equals(normal))
            throw new AssertionError("A valid window was moved");
        var primary = new Rectangle(0, 25, 1440, 800);
        var above = new Rectangle(0, -900, 1440, 900);
        var screens = List.of(primary, area, above);
        if (!MainFrame.screenForWindow(normal, primary, screens).equals(area)
                || !MainFrame.screenForWindow(new Rectangle(140, -800, 900, 670), primary, screens).equals(above))
            throw new AssertionError("A workspace was moved away from its secondary monitor");
        if (!MainFrame.screenForWindow(new Rectangle(4000, -800, 900, 670), primary, screens).equals(primary))
            throw new AssertionError("A disconnected monitor did not fall back to the primary one");
        if (!MainFrame.screenForWindow(new Rectangle(-450, 50, 900, 670), primary, screens).equals(primary))
            throw new AssertionError("Equal overlap should leave the workspace on the primary monitor");
    }
}
