package com.nexodb.ui;

import com.nexodb.util.I18n;
import com.nexodb.util.AppSettings;
import com.formdev.flatlaf.util.UIScale;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;

public final class AppearanceTest {
    public static void main(String[] args) throws Exception {
        Path preferences = Files.createTempDirectory("nexodb-settings-test-");
        System.setProperty("nexodb.settingsFile", preferences.resolve("settings.properties").toString());
        AppSettings.put("language", "en");
        AppSettings.put("theme", "dark");
        if (!AppSettings.get("language", "es").equals("en") || !AppSettings.get("theme", "light").equals("dark")) {
            throw new AssertionError("Preferences were not persisted");
        }
        if (!I18n.resolved("system", Locale.forLanguageTag("en-US")).equals("en")) throw new AssertionError();
        if (!I18n.resolved("system", Locale.forLanguageTag("es-EC")).equals("es")) throw new AssertionError();
        I18n.initialize("en");
        if (!I18n.tr("Guardar y conectar").equals("Save and connect")) throw new AssertionError("English resource missing");
        String initial = "-- AdisDB\n-- Selecciona una consulta o coloca el cursor dentro de ella y presiona Ctrl+Enter.\n\n";
        if (!I18n.tr(initial).contains("Select a query")) throw new AssertionError("Multiline translation failed");
        SwingUtilities.invokeAndWait(() -> {
            try {
                ThemeManager.select("light");
                String requestedScale = System.getProperty("flatlaf.uiScale");
                if (requestedScale != null && Math.abs(Float.parseFloat(requestedScale) - UIScale.getUserScaleFactor()) > 0.01f) {
                    throw new AssertionError("FlatLaf did not apply the requested test scale");
                }
                QueryPanel panel = new QueryPanel(text -> {}, busy -> {});
                UiDesign.enhance(panel);
                JButton execute = field(panel, "execute", JButton.class);
                if (!execute.getText().equals("Execute")) throw new AssertionError("Toolbar not translated");
                SqlEditorPane editor = field(panel, "editor", SqlEditorPane.class);
                String sql = "SELECT 'Español — English' AS value;\n-- User SQL must stay unchanged\n";
                editor.setText(sql);
                assertEditorTheme(editor, execute);
                snapshot(panel, "light-en");
                Style style = field(editor, "defaultStyle", Style.class);
                Color light = StyleConstants.getForeground(style);
                ThemeManager.select("dark");
                ThemeManager.updateComponentTreeUI(panel);
                UiDesign.enhance(panel);
                Color dark = StyleConstants.getForeground(style);
                if (light.equals(dark) || dark.getRed() < 180) throw new AssertionError("SQL text did not adapt to dark theme");
                if (!sql.equals(editor.getText())) throw new AssertionError("Theme change modified SQL text");
                if (editor.getBackground().getRed() > 100) throw new AssertionError("SQL editor background stayed light");
                assertEditorTheme(editor, execute);
                snapshot(panel, "dark-en");
                editor.select(2, 6);
                ThemeManager.selectEditorTheme("light");
                ThemeManager.updateComponentTreeUI(panel);
                if (!ThemeManager.isDark() || editor.getBackground().getRed() < 240
                        || editor.getSelectionStart() != 2 || editor.getSelectionEnd() != 6
                        || !sql.equals(editor.getText()) || !AppSettings.get("editor.theme", "").equals("light")) {
                    throw new AssertionError("The editor override changed the workspace, document or selection");
                }
                assertEditorTheme(editor, execute);
                Color renderedKeyword = StyleConstants.getForeground(editor.getStyledDocument().getCharacterElement(0).getAttributes());
                ButtonContrastTest.assertReadable(editor.getBackground(), renderedKeyword, "Rendered keyword in mixed theme");
                snapshot(panel, "dark-workspace-light-editor");
                ThemeManager.selectEditorTheme("workspace");
                ThemeManager.select("light");
                ThemeManager.updateComponentTreeUI(panel);
                if (StyleConstants.getForeground(style).getRed() > 100) throw new AssertionError("Light theme not restored");
                editor.setCaretPosition(sql.indexOf('\n') + 3);
                var position = field(panel, "editorPosition", JLabel.class);
                if (!position.getText().equals("Ln 2 · Col 3")) throw new AssertionError(position.getText());
                assertToolbarLayout(panel, "More actions");
                UiLanguage.change("es", panel);
                if (!I18n.tr("Guardar y conectar").equals("Guardar y conectar")) throw new AssertionError("Spanish not restored");
                assertToolbarLayout(panel, "Más acciones");
                panel.removeNotify();
            } catch (Exception error) { throw new RuntimeException(error); }
        });
        System.out.println("AppearanceTest: OK (scale " + UIScale.getUserScaleFactor() + ")");
        Files.delete(preferences.resolve("settings.properties"));
        Files.delete(preferences);
        System.clearProperty("nexodb.settingsFile");
    }

    private static void assertToolbarLayout(QueryPanel panel, String menuText) {
        JPanel commands = (JPanel) ((BorderLayout) panel.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        var dock = (JPanel) ((BorderLayout) commands.getLayout()).getLayoutComponent(BorderLayout.EAST);
        JButton more = (JButton) dock.getComponent(0);
        if (!more.getText().equals(menuText) || !more.isFocusable()) throw new AssertionError("Missing action menu");
        int wideHeight = 0;
        JPanel controls = (JPanel) ((BorderLayout) commands.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        long wideGroups = 0;
        for (int width : new int[]{1600, 630, 900, 1600}) {
            panel.setSize(width, 630);
            layout(panel);
            assertControlsFit(commands, commands);
            long visibleGroups = java.util.Arrays.stream(controls.getComponents()).filter(Component::isVisible).count();
            if (wideHeight == 0) {
                wideHeight = commands.getHeight();
                wideGroups = visibleGroups;
            }
            if (commands.getHeight() != wideHeight) throw new AssertionError("Toolbar used more than one row");
            if (width == 630 && visibleGroups >= wideGroups) throw new AssertionError("Compact toolbar did not move actions to its menu");
            if (width == 1600 && visibleGroups != wideGroups) throw new AssertionError("Toolbar did not restore actions when enlarged");
        }
    }

    private static void assertControlsFit(Container group, JPanel toolbar) {
        for (Component child : group.getComponents()) {
            if (!child.isVisible()) continue;
            Rectangle bounds = SwingUtilities.convertRectangle(group, child.getBounds(), toolbar);
            if (bounds.isEmpty() || !new Rectangle(toolbar.getSize()).contains(bounds)) {
                throw new AssertionError(child.getClass().getSimpleName() + " clipped at " + toolbar.getSize() + ": " + bounds);
            }
            if (child instanceof JPanel panel) assertControlsFit(panel, toolbar);
            if (child instanceof JScrollPane) throw new AssertionError("Unexpected horizontal scroll in toolbar");
        }
    }

    private static void assertEditorTheme(SqlEditorPane editor, JButton execute) throws Exception {
        if (!ThemeManager.editorCanvas().equals(editor.getBackground())) throw new AssertionError("The SQL canvas did not follow the palette");
        for (String name : new String[]{"defaultStyle", "keywordStyle", "stringStyle", "commentStyle", "numberStyle", "identifierStyle"}) {
            var style = field(editor, name, Style.class);
            ButtonContrastTest.assertReadable(editor.getBackground(), StyleConstants.getForeground(style), name);
        }
        if (!UIManager.getColor("Button.default.background").equals(execute.getBackground())
                || !Color.WHITE.equals(execute.getForeground())
                || "toolBarButton".equals(execute.getClientProperty("JButton.buttonType"))) {
            throw new AssertionError("The SQL action lost its primary appearance");
        }
        ButtonContrastTest.assertReadable(execute.getBackground(), execute.getForeground(), "SQL action");
        boolean enabled = execute.isEnabled();
        try {
            execute.setEnabled(true);
            assertButtonFill(execute, "Button.default.background");
            execute.getModel().setRollover(true);
            assertButtonFill(execute, "Button.default.hoverBackground");
        } finally {
            execute.getModel().setRollover(false);
            execute.setEnabled(enabled);
        }
    }

    private static void assertButtonFill(JButton button, String color) {
        Dimension size = button.getPreferredSize();
        button.setSize(size);
        BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try { button.paint(graphics); } finally { graphics.dispose(); }
        Color fill = new Color(image.getRGB(size.width - 7, size.height / 2));
        if (!UIManager.getColor(color).equals(fill)) throw new AssertionError("Unexpected button fill for " + color + ": " + fill);
    }
    private static void snapshot(JComponent panel, String name) throws Exception {
        SqlEditorPane editor = field(panel, "editor", SqlEditorPane.class);
        Method highlight = SqlEditorPane.class.getDeclaredMethod("highlight");
        highlight.setAccessible(true);
        highlight.invoke(editor);
        panel.setSize(1100, 650);
        layout(panel);
        BufferedImage image = new BufferedImage(1100, 650, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        panel.printAll(graphics);
        graphics.dispose();
        Path folder = Path.of("build/previews");
        Files.createDirectories(folder);
        ImageIO.write(image, "png", folder.resolve(name + ".png").toFile());
    }
    private static void layout(Container parent) { parent.doLayout(); for (Component c : parent.getComponents()) if (c instanceof Container child) layout(child); }
    private static <T> T field(Object target, String name, Class<T> type) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return type.cast(field.get(target));
    }
}
