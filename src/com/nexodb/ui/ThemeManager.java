package com.nexodb.ui;

import com.formdev.flatlaf.*;
import com.nexodb.util.AppSettings;
import javax.swing.*;
import java.awt.*;
import java.nio.charset.StandardCharsets;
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
    private static void apply() {
        boolean dark = "dark".equals(preference) || ("system".equals(preference) && systemDark);
        if (dark) FlatDarkLaf.setup(); else FlatLightLaf.setup();
        UIManager.put("Component.arc", 4);
        UIManager.put("Button.arc", 3);
        UIManager.put("TextComponent.arc", 4);
        UIManager.put("Component.focusWidth", 1);
        // The light palette follows the classic SSMS workspace: a calm
        // blue-gray desktop with crisp white work surfaces and a single
        // Windows-blue accent. Dark mode keeps the existing VS-style palette.
        Color accent=new Color(dark?0x3794FF:0x0078D4),surface=new Color(dark?0x252526:0xF8FBFD),field=new Color(dark?0x1E1E1E:0xFFFFFF),foreground=new Color(dark?0xD4D4D4:0x17212B),muted=new Color(dark?0x858585:0x526575);
        Color workspace=new Color(dark?0x252526:0xEEF3F7),toolbar=new Color(dark?0x252526:0xF6F8FA),border=new Color(dark?0x3A3A3D:0xC7D2DE);
        UIManager.put("Component.accentColor",accent);
        UIManager.put("Button.margin",new Insets(5,9,5,9));
        UIManager.put("Button.iconTextGap",7);
        UIManager.put("MenuItem.margin",new Insets(5,9,5,9));
        UIManager.put("MenuItem.minimumIconSize",new Dimension(18,18));
        UIManager.put("TabbedPane.tabHeight",31);
        UIManager.put("TabbedPane.selectedBackground",field);
        UIManager.put("TabbedPane.background",dark?surface:new Color(0xE8EEF4));
        UIManager.put("TabbedPane.foreground",muted);
        UIManager.put("TabbedPane.selectedForeground",foreground);
        UIManager.put("TabbedPane.underlineColor",accent);
        UIManager.put("TabbedPane.inactiveUnderlineColor",new Color(dark?0x3C3C3C:0x9BB7C7));
        UIManager.put("TabbedPane.hoverColor",new Color(dark?0x2A2D2E:0xE8F1F6));
        UIManager.put("Tree.rowHeight",25);
        UIManager.put("Component.focusColor",accent);
        UIManager.put("ProgressBar.foreground",accent);
        // Keep every splitter easy to drag without introducing heavy seams
        // between the explorer, editor, results and auxiliary workspaces.
        UIManager.put("SplitPane.dividerSize", 6);
        UIManager.put("SplitPane.background", new Color(dark?0x252A31:0xEEF3F7));
        UIManager.put("SplitPaneDivider.background", new Color(dark?0x252A31:0xEEF3F7));
        UIManager.put("SplitPaneDivider.border", BorderFactory.createMatteBorder(0, 1, 0, 1,
                new Color(dark?0x343B46:0xD7E0E8)));
        UIManager.put("Panel.background",workspace);
        UIManager.put("MenuBar.background",dark?new Color(0x181818):new Color(0xF2F5F8));
        UIManager.put("ToolBar.background",toolbar);
        UIManager.put("Label.foreground",foreground);
        UIManager.put("Label.disabledForeground",muted);
        UIManager.put("Table.background",surface);
        UIManager.put("Table.foreground",foreground);
        UIManager.put("TableHeader.background",new Color(dark?0x2D2D30:0xE4EEF4));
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
        UIManager.put("OptionPane.background",dark?new Color(0x252526):new Color(0xF3F7FA));UIManager.put("OptionPane.messageForeground",foreground);
        UIManager.put("TitledBorder.titleColor",foreground);
        UIManager.put("Table.alternateRowColor",new Color(dark?0x243341:0xF7FAFC));
        UIManager.put("Table.selectionBackground",new Color(dark?0x264F78:0xD8EAF8));
        UIManager.put("Table.selectionForeground",new Color(dark?0xFFFFFF:0x102A43));
        UIManager.put("List.selectionBackground",new Color(dark?0x264F78:0xD8EAF8));
        UIManager.put("List.selectionForeground",new Color(dark?0xFFFFFF:0x102A43));
        UIManager.put("Tree.selectionBackground",new Color(dark?0x264F78:0xD8EAF8));
        UIManager.put("Tree.selectionForeground",new Color(dark?0xFFFFFF:0x102A43));
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("TabbedPane.showTabSeparators", true);
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.showVerticalLines", false);
        UIManager.put("Table.intercellSpacing", new Dimension(0, 1));
        FlatLaf.updateUI();
        for(Window window:Window.getWindows())if(window instanceof MainFrame main){
            UiDesign.enhance(window);
            main.refreshTheme();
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
