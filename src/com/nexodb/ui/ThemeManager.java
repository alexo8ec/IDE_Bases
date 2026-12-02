package com.nexodb.ui;

import com.formdev.flatlaf.*;
import com.nexodb.util.AppSettings;
import javax.swing.*;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

public final class ThemeManager {
    private static volatile String preference = AppSettings.get("theme", "system");
    private static volatile boolean systemDark;
    private static final ScheduledExecutorService watcher = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "nexodb-system-theme"); thread.setDaemon(true); return thread;
    });
    private ThemeManager() {}

    public static void initialize() {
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
    public static Color color(int light, int dark) { return new Color(FlatLaf.isLafDark() ? dark : light); }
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
        UIManager.put("Component.arc", 4);
        UIManager.put("Button.arc", 3);
        UIManager.put("TextComponent.arc", 4);
        UIManager.put("Component.focusWidth", 1);
        // Visual Studio 2026-inspired palette.  The hierarchy is intentionally
        // quiet: the workspace is the deepest surface, tool windows are one
        // step lighter, and the purple accent is reserved for focus, selection
        // and primary actions.  No component is moved; only its visual role is
        // changed so the same layout remains familiar in both themes.
        Color accent=new Color(dark?0x9B8AFB:0x6558D3), accentStrong=new Color(dark?0xB3A8FF:0x5144C7);
        Color buttonAccent=new Color(dark?0x5B4BC7:0x5144C7);
        // Disabled controls must look unavailable without disappearing.  The
        // default FlatLaf light palette combines a pale fill with a very
        // light label when a button has a custom foreground; that is
        // especially confusing for confirmation and update actions.  Keep a
        // neutral, readable disabled state for every JButton, including
        // default and toolbar variants.
        Color disabledButtonBackground=new Color(dark?0x34343B:0xE3E5EA);
        Color disabledButtonText=new Color(dark?0xA6A6B0:0x626570);
        Color disabledSelectedBackground=new Color(dark?0x3E3E46:0xD6D9E1);
        Color surface=new Color(dark?0x252526:0xFFFFFF),field=new Color(dark?0x1F1F1F:0xFFFFFF),foreground=new Color(dark?0xF1F1F1:0x242424),muted=new Color(dark?0xA0A0A0:0x616161);
        Color workspace=new Color(dark?0x1E1E1E:0xF7F7F8),toolbar=new Color(dark?0x1E1E1E:0xF5F5F6),border=new Color(dark?0x3F3F46:0xD7D7DB);
        Color hover=new Color(dark?0x2D2D30:0xEEEEF2),pressed=new Color(dark?0x49494F:0xDCD9F4),selection=new Color(dark?0x3E3E42:0xE8E6F8);
        UIManager.put("defaultFont", new Font("Segoe UI", Font.PLAIN, 13));
        UIManager.put("Component.accentColor",accent);
        UIManager.put("Component.borderColor",border);
        UIManager.put("Button.margin",new Insets(5,9,5,9));
        UIManager.put("Button.iconTextGap",7);
        UIManager.put("Button.background",surface);
        UIManager.put("Button.foreground",foreground);
        UIManager.put("Button.hoverBackground",hover);
        UIManager.put("Button.hoverForeground",foreground);
        UIManager.put("Button.pressedBackground",pressed);
        UIManager.put("Button.pressedForeground",foreground);
        UIManager.put("Button.disabledBackground",disabledButtonBackground);
        UIManager.put("Button.disabledText",disabledButtonText);
        UIManager.put("Button.disabledForeground",disabledButtonText);
        UIManager.put("Button.disabledSelectedBackground",disabledSelectedBackground);
        UIManager.put("Button.disabledSelectedForeground",disabledButtonText);
        // Keep the label readable when a dialog's default button owns the
        // keyboard focus. FlatLaf otherwise derives a very pale focused fill
        // in the light theme while retaining a white label.
        UIManager.put("Button.focusedBackground",buttonAccent);
        UIManager.put("Button.focusedForeground",Color.WHITE);
        UIManager.put("Button.default.focusedBackground",buttonAccent);
        UIManager.put("Button.default.focusedForeground",Color.WHITE);
        UIManager.put("Button.default.hoverForeground",Color.WHITE);
        UIManager.put("Button.default.pressedForeground",Color.WHITE);
        UIManager.put("Button.default.background",buttonAccent);
        UIManager.put("Button.default.foreground",Color.WHITE);
        UIManager.put("Button.default.disabledBackground",disabledButtonBackground);
        UIManager.put("Button.default.disabledText",disabledButtonText);
        UIManager.put("Button.default.disabledForeground",disabledButtonText);
        UIManager.put("Button.default.disabledSelectedBackground",disabledSelectedBackground);
        UIManager.put("Button.default.disabledSelectedForeground",disabledButtonText);
        UIManager.put("MenuItem.margin",new Insets(5,9,5,9));
        UIManager.put("MenuItem.minimumIconSize",new Dimension(18,18));
        UIManager.put("MenuBar.background",toolbar);
        UIManager.put("MenuBar.foreground",foreground);
        UIManager.put("MenuBar.border",BorderFactory.createMatteBorder(0,0,1,0,border));
        UIManager.put("Menu.background",toolbar);
        UIManager.put("Menu.foreground",foreground);
        UIManager.put("MenuItem.background",surface);
        UIManager.put("MenuItem.foreground",foreground);
        UIManager.put("MenuItem.hoverBackground",hover);
        UIManager.put("MenuItem.selectionBackground",selection);
        UIManager.put("MenuItem.selectionForeground",foreground);
        UIManager.put("PopupMenu.background",surface);
        UIManager.put("PopupMenu.borderColor",border);
        UIManager.put("Separator.foreground",border);
        UIManager.put("TabbedPane.tabHeight",31);
        UIManager.put("TabbedPane.selectedBackground",field);
        UIManager.put("TabbedPane.background",surface);
        UIManager.put("TabbedPane.foreground",muted);
        UIManager.put("TabbedPane.selectedForeground",foreground);
        UIManager.put("TabbedPane.underlineColor",accent);
        UIManager.put("TabbedPane.inactiveUnderlineColor",new Color(dark?0x4A4A50:0xC8C8D0));
        UIManager.put("TabbedPane.hoverColor",hover);
        UIManager.put("TabbedPane.tabInsets",new Insets(4,10,4,10));
        UIManager.put("Tree.rowHeight",25);
        UIManager.put("Component.focusColor",accent);
        UIManager.put("ProgressBar.foreground",accent);
        // Keep every splitter easy to drag without introducing heavy seams
        // between the explorer, editor, results and auxiliary workspaces.
        UIManager.put("SplitPane.dividerSize", 4);
        UIManager.put("SplitPane.background", workspace);
        UIManager.put("SplitPaneDivider.background", workspace);
        UIManager.put("SplitPaneDivider.border", BorderFactory.createMatteBorder(0, 1, 0, 1,
                border));
        UIManager.put("Panel.background",workspace);
        UIManager.put("ToolBar.background",toolbar);
        UIManager.put("ToolBar.border",BorderFactory.createMatteBorder(0,0,1,0,border));
        UIManager.put("Label.foreground",foreground);
        UIManager.put("Label.disabledForeground",muted);
        UIManager.put("Table.background",surface);
        UIManager.put("Table.foreground",foreground);
        UIManager.put("TableHeader.background",new Color(dark?0x2D2D30:0xF1F1F1));
        UIManager.put("TableHeader.foreground",foreground);
        UIManager.put("Tree.background",surface);UIManager.put("Tree.foreground",foreground);
        UIManager.put("List.background",surface);UIManager.put("List.foreground",foreground);
        UIManager.put("TextField.background",field);UIManager.put("TextField.foreground",foreground);
        UIManager.put("FormattedTextField.background",field);UIManager.put("FormattedTextField.foreground",foreground);
        UIManager.put("PasswordField.background",field);UIManager.put("PasswordField.foreground",foreground);
        UIManager.put("TextArea.background",field);UIManager.put("TextArea.foreground",foreground);
        UIManager.put("TextPane.background",field);UIManager.put("TextPane.foreground",foreground);
        UIManager.put("EditorPane.background",surface);UIManager.put("EditorPane.foreground",foreground);
        UIManager.put("ComboBox.background",field);UIManager.put("ComboBox.foreground",foreground);
        UIManager.put("Viewport.background",surface);UIManager.put("ScrollPane.background",surface);
        UIManager.put("ScrollPane.border",BorderFactory.createLineBorder(border));
        UIManager.put("OptionPane.background",surface);UIManager.put("OptionPane.messageForeground",foreground);
        UIManager.put("TitledBorder.titleColor",foreground);
        UIManager.put("Table.alternateRowColor",new Color(dark?0x29292D:0xF8F8FA));
        UIManager.put("Table.selectionBackground",selection);
        UIManager.put("Table.selectionForeground",foreground);
        UIManager.put("List.selectionBackground",selection);
        UIManager.put("List.selectionForeground",foreground);
        UIManager.put("Tree.selectionBackground",selection);
        UIManager.put("Tree.selectionForeground",foreground);
        UIManager.put("TextField.placeholderForeground",muted);
        UIManager.put("ComboBox.buttonBackground",field);
        UIManager.put("ComboBox.buttonEditableBackground",field);
        UIManager.put("ScrollBar.track",workspace);
        UIManager.put("ScrollBar.thumb",new Color(dark?0x5A5A60:0xC7C7CC));
        UIManager.put("ScrollBar.hoverThumbColor",accent);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("TabbedPane.showTabSeparators", true);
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
