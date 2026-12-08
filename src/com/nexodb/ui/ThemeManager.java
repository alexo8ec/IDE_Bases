package com.nexodb.ui;

import com.formdev.flatlaf.*;
import com.formdev.flatlaf.util.UIScale;
import com.nexodb.util.AppSettings;
import javax.swing.*;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

public final class ThemeManager {
    static final String DEFAULT_ZOOM = "default";
    private static final java.util.Set<String> INTERFACE_ZOOM_LEVELS =
            java.util.Set.of("80", "85", "90", "100", "110", "125", "150");
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    private static volatile String preference = AppSettings.get("theme", "system");
    private static String editorPreference = AppSettings.get("editor.theme", "workspace");
    private static volatile boolean systemDark;
    private static final ScheduledExecutorService watcher = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "nexodb-system-theme"); thread.setDaemon(true); return thread;
    });
    private ThemeManager() {}

    public static void initialize() {
        // FlatLaf zoom changes logical dimensions. Java's display transform continues to handle Retina pixels.
        if (!MAC) FlatLaf.setPreferredFontFamily("Segoe UI");
        UIScale.setZoomFactor(interfaceZoomPercent(MAC, interfaceZoomPreference()) / 100f);
        systemDark = detectSystemDark();
        apply();
        watcher.scheduleWithFixedDelay(() -> {
            if (!"system".equals(preference)) return;
            boolean detected = detectSystemDark();
            if (detected != systemDark) {
                systemDark = detected;
                SwingUtilities.invokeLater(ThemeManager::apply);
            }
        }, 15, 15, TimeUnit.SECONDS);
    }
    public static String preference() { return preference; }
    static boolean isMac() { return MAC; }
    static String interfaceZoomPreference() {
        String saved = AppSettings.get("ui.zoom", DEFAULT_ZOOM);
        return INTERFACE_ZOOM_LEVELS.contains(saved) ? saved : DEFAULT_ZOOM;
    }

    static int interfaceZoomPercent(boolean mac, String preference) {
        return INTERFACE_ZOOM_LEVELS.contains(preference) ? Integer.parseInt(preference) : (mac ? 80 : 100);
    }

    static void saveInterfaceZoom(String value) {
        if (!DEFAULT_ZOOM.equals(value) && !INTERFACE_ZOOM_LEVELS.contains(value))
            throw new IllegalArgumentException(value);
        AppSettings.put("ui.zoom", value);
    }
    /** Stores a preference for the next launch without changing the current UI. */
    static void saveForRestart(String value) {
        if (!java.util.Set.of("light", "dark", "system").contains(value)) throw new IllegalArgumentException(value);
        AppSettings.put("theme", value);
    }
    public static void select(String value) {
        if (!java.util.Set.of("light", "dark", "system").contains(value)) throw new IllegalArgumentException(value);
        preference = value;
        AppSettings.put("theme", value);
        apply();
    }
    public static boolean isDark() { return FlatLaf.isLafDark(); }
    public static Color color(int light, int dark) { return new Color(isDark() ? dark : light); }
    static Color workspace() { return color(0xE7EBF4, 0x15161E); }
    static Color surface() { return color(0xF8FAFF, 0x1E202B); }
    static Color canvas() { return color(0xFFFFFF, 0x171921); }
    static Color chrome() { return color(0xF1F3FA, 0x252634); }
    static Color seam() { return color(0xCCD4E5, 0x3E4154); }
    static Color foreground() { return color(0x19243A, 0xEBEEF9); }
    static Color muted() { return color(0x4D5C75, 0xB1B8D1); }
    static Color accent() { return color(0x4A46B6, 0xB5AAFF); }

    static String editorPreference() { return editorPreference; }

    static void selectEditorTheme(String value) {
        if (!java.util.Set.of("workspace", "light", "dark").contains(value)) throw new IllegalArgumentException(value);
        if (editorPreference.equals(value)) return;
        editorPreference = value;
        AppSettings.put("editor.theme", value);
        for (Window window : Window.getWindows()) refreshEditors(window);
    }

    static Color editorColor(int light, int dark) {
        boolean darkEditor = switch (editorPreference) {
            case "dark" -> true;
            case "light" -> false;
            default -> isDark();
        };
        return new Color(darkEditor ? dark : light);
    }

    private static void refreshEditors(Component component) {
        if (component instanceof SqlEditorPane editor) editor.refreshPalette();
        else if (component instanceof Container container)
            for (Component child : container.getComponents()) refreshEditors(child);
    }

    static Color editorCanvas() { return editorColor(0xFFFFFF, 0x171921); }
    static Color editorGutter() { return editorColor(0xF1F3FA, 0x20222E); }
    static Color editorSeam() { return editorColor(0xCCD4E5, 0x3E4154); }

    private static void uiColor(String key, Color value) {
        UIManager.put(key, new ColorUIResource(value));
    }
    /** Updates a detached component tree without leaving scroll-tab UI listeners behind. */
    static void updateComponentTreeUI(Component root) {
        if (root == null) return;
        List<JTabbedPane> scrollTabs = new ArrayList<>();
        collectScrollableTabs(root, scrollTabs);
        SwingUtilities.updateComponentTreeUI(root);
        restoreScrollableTabsLater(scrollTabs);
    }
    private static void apply() {
        boolean dark = "dark".equals(preference) || ("system".equals(preference) && systemDark);
        // BasicTabbedPaneUI can receive a queued viewport resize after its
        // ScrollableTabSupport has been detached during a look-and-feel swap.
        // Temporarily using wrap layout removes that support before the swap;
        // the original scroll policy is restored only after the new UI exists.
        List<JTabbedPane> scrollTabs = suspendScrollableTabs();
        if (dark) FlatDarkLaf.setup(); else FlatLightLaf.setup();
        UIManager.put("Component.arc", 9);
        UIManager.put("Button.arc", 9);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("Component.focusWidth", 1);
        Color accent = accent();
        Color buttonAccent = color(0x484DB7, 0x555ABC);
        Color buttonHover = color(0x383D9C, 0x6065C5);
        Color buttonPressed = color(0x303584, 0x474B9F);
        Color disabledButtonBackground = color(0xE6EAF4, 0x2C344A);
        Color disabledButtonText = color(0x5E6A81, 0xAAB8D1);
        Color disabledSelectedBackground = color(0xDDE3F1, 0x343F59);
        Color surface = surface(), field = canvas(), foreground = foreground(), muted = muted();
        Color workspace = workspace(), toolbar = chrome(), border = seam();
        Color hover = color(0xE7EBF9, 0x313349), pressed = color(0xDCE1F5, 0x3C405A);
        Color selection = color(0xE0E4FA, 0x39395B), inactiveSelection = color(0xE7EAF5, 0x2C2E3D);
        // Keep the established desktop font at 100% outside macOS. Explicit zoom uses FlatLaf's scaled font.
        UIManager.put("defaultFont", !MAC && UIScale.getZoomFactor() == 1f
                ? new FontUIResource("Segoe UI", Font.PLAIN, 13) : null);
        uiColor("Component.accentColor", accent);
        uiColor("Component.borderColor", border);
        UIManager.put("Button.margin",new Insets(5,9,5,9));
        UIManager.put("Button.iconTextGap",7);
        uiColor("Button.background", surface);
        uiColor("Button.foreground", foreground);
        uiColor("Button.hoverBackground", hover);
        uiColor("Button.hoverForeground", foreground);
        uiColor("Button.pressedBackground", pressed);
        uiColor("Button.pressedForeground", foreground);
        uiColor("Button.disabledBackground", disabledButtonBackground);
        uiColor("Button.disabledText", disabledButtonText);
        uiColor("Button.disabledForeground", disabledButtonText);
        uiColor("Button.disabledSelectedBackground", disabledSelectedBackground);
        uiColor("Button.disabledSelectedForeground", disabledButtonText);
        uiColor("Button.focusedBackground", hover);
        uiColor("Button.focusedForeground", foreground);
        uiColor("Button.default.focusedBackground", buttonAccent);
        uiColor("Button.default.focusedForeground", Color.WHITE);
        uiColor("Button.default.hoverBackground", buttonHover);
        uiColor("Button.default.hoverForeground", Color.WHITE);
        uiColor("Button.default.pressedBackground", buttonPressed);
        uiColor("Button.default.pressedForeground", Color.WHITE);
        uiColor("Button.default.background", buttonAccent);
        uiColor("Button.default.foreground", Color.WHITE);
        uiColor("Button.default.disabledBackground", disabledButtonBackground);
        uiColor("Button.default.disabledText", disabledButtonText);
        uiColor("Button.default.disabledForeground", disabledButtonText);
        uiColor("Button.default.disabledSelectedBackground", disabledSelectedBackground);
        uiColor("Button.default.disabledSelectedForeground", disabledButtonText);
        uiColor("Button.default.borderColor", buttonAccent);
        uiColor("Button.default.hoverBorderColor", buttonHover);
        uiColor("Button.toolbar.hoverBackground", hover);
        uiColor("Button.toolbar.pressedBackground", pressed);
        uiColor("Button.toolbar.selectedBackground", selection);
        UIManager.put("[style]Button.adisdb-primary", """
                background: $Button.default.background;
                foreground: $Button.default.foreground;
                focusedBackground: $Button.default.focusedBackground;
                focusedForeground: $Button.default.focusedForeground;
                hoverBackground: $Button.default.hoverBackground;
                hoverForeground: $Button.default.hoverForeground;
                pressedBackground: $Button.default.pressedBackground;
                pressedForeground: $Button.default.pressedForeground;
                borderColor: $Button.default.borderColor;
                hoverBorderColor: $Button.default.hoverBorderColor;
                """.replace('\n', ' '));
        UIManager.put("MenuItem.margin",new Insets(5,9,5,9));
        UIManager.put("MenuItem.minimumIconSize",new Dimension(18,18));
        uiColor("MenuBar.background", toolbar);
        uiColor("MenuBar.foreground", foreground);
        UIManager.put("MenuBar.border",BorderFactory.createMatteBorder(0,0,1,0,border));
        uiColor("Menu.background", toolbar);
        uiColor("Menu.foreground", foreground);
        uiColor("MenuItem.background", surface);
        uiColor("MenuItem.foreground", foreground);
        uiColor("MenuItem.hoverBackground", hover);
        uiColor("MenuItem.selectionBackground", selection);
        uiColor("MenuItem.selectionForeground", foreground);
        uiColor("PopupMenu.background", surface);
        uiColor("PopupMenu.borderColor", border);
        uiColor("Separator.foreground", border);
        UIManager.put("TabbedPane.tabHeight",32);
        UIManager.put("TabbedPane.cardTabArc",10);
        UIManager.put("TabbedPane.cardTabSelectionHeight",2);
        UIManager.put("TabbedPane.tabSelectionHeight",2);
        uiColor("TabbedPane.contentAreaColor", border);
        uiColor("TabbedPane.selectedBackground", field);
        uiColor("TabbedPane.background", surface);
        uiColor("TabbedPane.foreground", muted);
        uiColor("TabbedPane.selectedForeground", foreground);
        uiColor("TabbedPane.underlineColor", accent);
        uiColor("TabbedPane.inactiveUnderlineColor", color(0x9AA9C8, 0x597099));
        uiColor("TabbedPane.hoverColor", hover);
        UIManager.put("TabbedPane.tabInsets",new Insets(4,10,4,10));
        UIManager.put("Tree.rowHeight",25);
        uiColor("Component.focusColor", accent);
        uiColor("ProgressBar.foreground", accent);
        UIManager.put("ProgressBar.arc",8);
        // Keep every splitter easy to drag without introducing heavy seams
        // between the explorer, editor, results and auxiliary workspaces.
        UIManager.put("SplitPane.dividerSize", 4);
        uiColor("SplitPane.background", workspace);
        uiColor("SplitPaneDivider.background", workspace);
        UIManager.put("SplitPaneDivider.border", BorderFactory.createMatteBorder(0, 1, 0, 1,
                border));
        uiColor("Panel.background", workspace);
        uiColor("ToolBar.background", toolbar);
        UIManager.put("ToolBar.border",BorderFactory.createMatteBorder(0,0,1,0,border));
        uiColor("Label.foreground", foreground);
        uiColor("Label.disabledForeground", muted);
        uiColor("Table.background", surface);
        uiColor("Table.foreground", foreground);
        uiColor("TableHeader.background", color(0xE8EDF8, 0x292C3B));
        uiColor("TableHeader.foreground", foreground);
        uiColor("TableHeader.separatorColor", border);
        uiColor("TableHeader.bottomSeparatorColor", border);
        uiColor("Table.gridColor", color(0xE3E8F3, 0x343747));
        uiColor("Tree.background", surface);uiColor("Tree.foreground", foreground);
        uiColor("List.background", surface);uiColor("List.foreground", foreground);
        uiColor("TextField.background", field);uiColor("TextField.foreground", foreground);
        uiColor("FormattedTextField.background", field);uiColor("FormattedTextField.foreground", foreground);
        uiColor("PasswordField.background", field);uiColor("PasswordField.foreground", foreground);
        uiColor("TextArea.background", field);uiColor("TextArea.foreground", foreground);
        uiColor("TextPane.background", field);uiColor("TextPane.foreground", foreground);
        uiColor("EditorPane.background", surface);uiColor("EditorPane.foreground", foreground);
        uiColor("ComboBox.background", field);uiColor("ComboBox.foreground", foreground);
        uiColor("Viewport.background", surface);uiColor("ScrollPane.background", surface);
        UIManager.put("ScrollPane.border",BorderFactory.createLineBorder(border));
        uiColor("OptionPane.background", surface);uiColor("OptionPane.messageForeground", foreground);
        uiColor("TitledBorder.titleColor", foreground);
        uiColor("Table.alternateRowColor", color(0xF5F7FD, 0x1E2538));
        uiColor("Table.selectionBackground", selection);
        uiColor("Table.selectionForeground", foreground);
        uiColor("List.selectionBackground", selection);
        uiColor("List.selectionForeground", foreground);
        uiColor("Tree.selectionBackground", selection);
        uiColor("Tree.selectionForeground", foreground);
        for (String component : List.of("Table", "List", "Tree")) {
            uiColor(component + ".selectionInactiveBackground", inactiveSelection);
            uiColor(component + ".selectionInactiveForeground", foreground);
        }
        uiColor("TextPane.selectionBackground", selection);
        uiColor("TextPane.selectionForeground", foreground);
        uiColor("TitlePane.background", toolbar);
        uiColor("TitlePane.foreground", foreground);
        uiColor("TextField.placeholderForeground", muted);
        uiColor("ComboBox.buttonBackground", field);
        uiColor("ComboBox.buttonEditableBackground", field);
        uiColor("ScrollBar.track", workspace);
        uiColor("ScrollBar.thumb", color(0xAEBAD2, 0x4E5D7B));
        uiColor("ScrollBar.hoverThumbColor", accent);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("TabbedPane.showTabSeparators", false);
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.showVerticalLines", false);
        UIManager.put("Table.intercellSpacing", new Dimension(0, 1));
        FlatLaf.updateUI();
        restoreScrollableTabsLater(scrollTabs);
        for(Window window:Window.getWindows())if(window instanceof MainFrame main){
            UiDesign.enhance(window);
            main.refreshTheme();
        }
    }
    private static List<JTabbedPane> suspendScrollableTabs() {
        List<JTabbedPane> tabs = new ArrayList<>();
        for (Window window : Window.getWindows()) collectScrollableTabs(window, tabs);
        return tabs;
    }
    private static void collectScrollableTabs(Component component, List<JTabbedPane> tabs) {
        if (component instanceof JTabbedPane pane && pane.getTabLayoutPolicy() == JTabbedPane.SCROLL_TAB_LAYOUT) {
            tabs.add(pane);
            pane.setTabLayoutPolicy(JTabbedPane.WRAP_TAB_LAYOUT);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) collectScrollableTabs(child, tabs);
        }
    }
    private static void restoreScrollableTabsLater(List<JTabbedPane> tabs) {
        if (tabs.isEmpty()) return;
        SwingUtilities.invokeLater(() -> restoreScrollableTabs(tabs));
    }
    private static void restoreScrollableTabs(List<JTabbedPane> tabs) {
        for (JTabbedPane pane : tabs) {
            // A detached/headless component tree has no viewport to scroll.
            // Do not recreate ScrollableTabSupport there; it can receive a
            // late resize event after the temporary look-and-feel transition.
            if (pane.isDisplayable() || SwingUtilities.getWindowAncestor(pane) != null) {
                pane.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
            }
        }
    }
    static boolean detectSystemDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return command("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                    "/v", "AppsUseLightTheme").matches("(?s).*AppsUseLightTheme\\s+REG_DWORD\\s+0x0\\s*.*");
        }
        if (os.contains("mac")) return command("/usr/bin/defaults", "read", "-g", "AppleInterfaceStyle").toLowerCase(Locale.ROOT).contains("dark");
        // The desktop portal works for GNOME, KDE and other portal-enabled Linux desktops.
        String portal = command("gdbus", "call", "--session", "--dest", "org.freedesktop.portal.Desktop",
                "--object-path", "/org/freedesktop/portal/desktop", "--method", "org.freedesktop.portal.Settings.Read",
                "org.freedesktop.appearance", "color-scheme");
        if (portal.contains("uint32 1")) return true;
        if (portal.contains("uint32 2")) return false;
        String gnome = command("gsettings", "get", "org.gnome.desktop.interface", "color-scheme");
        if (gnome.contains("prefer-dark")) return true;
        String gtk = System.getenv().getOrDefault("GTK_THEME", "");
        if (gtk.toLowerCase(Locale.ROOT).contains("dark")) return true;
        return command("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme").toLowerCase(Locale.ROOT).contains("dark");
    }
    private static String command(String... arguments) {
        Process process = null;
        try {
            process = new ProcessBuilder(arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(1200, TimeUnit.MILLISECONDS)) return "";
            return process.exitValue() == 0 ? new String(process.getInputStream().readNBytes(8192), StandardCharsets.UTF_8).trim() : "";
        } catch (Exception ignored) { return ""; }
        finally { if (process != null && process.isAlive()) process.destroyForcibly(); }
    }
}
