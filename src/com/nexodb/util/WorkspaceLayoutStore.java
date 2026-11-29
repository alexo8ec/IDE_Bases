package com.nexodb.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Small local store for named, non-sensitive workspace layouts. */
public final class WorkspaceLayoutStore {
    public record Layout(boolean explorerVisible, int explorerWidth, int navigatorTab, int windowX, int windowY,
                         int windowWidth, int windowHeight, boolean maximized, boolean editorSplit) {}
    private final Path file;
    private WorkspaceLayoutStore(Path file) { this.file = file; }
    public static WorkspaceLayoutStore configured() {
        return Boolean.getBoolean("nexodb.disableDraftPersistence") ? null
                : new WorkspaceLayoutStore(AppSettings.file().resolveSibling("workspace-layouts.properties"));
    }
    public synchronized List<String> names() {
        Properties values = read();
        int count = number(values, "count", 0);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String name = values.getProperty("workspace." + i + ".name", "").trim();
            if (!name.isBlank()) result.add(name);
        }
        return List.copyOf(result);
    }
    public synchronized Layout load(String name) {
        if (name == null || name.isBlank()) return null;
        Properties values = read();
        int count = number(values, "count", 0);
        for (int i = 0; i < count; i++) {
            String prefix = "workspace." + i + ".";
            if (name.equals(values.getProperty(prefix + "name", ""))) {
                return new Layout(Boolean.parseBoolean(values.getProperty(prefix + "explorerVisible", "true")),
                        number(values, prefix + "explorerWidth", 310), number(values, prefix + "navigatorTab", 1),
                        number(values, prefix + "windowX", -1), number(values, prefix + "windowY", -1),
                        number(values, prefix + "windowWidth", 1320), number(values, prefix + "windowHeight", 840),
                        Boolean.parseBoolean(values.getProperty(prefix + "maximized", "false")),
                        Boolean.parseBoolean(values.getProperty(prefix + "editorSplit", "false")));
            }
        }
        return null;
    }
    public synchronized void save(String name, Layout layout) throws IOException {
        String safe = name == null ? "" : name.trim();
        if (safe.isBlank() || safe.length() > 80 || safe.contains("\n") || safe.contains("\r") || safe.contains("="))
            throw new IllegalArgumentException("El nombre del espacio de trabajo no es válido.");
        Properties values = read();
        int count = Math.min(50, Math.max(0, number(values, "count", 0)));
        int found = -1;
        for (int i = 0; i < count; i++) if (safe.equals(values.getProperty("workspace." + i + ".name", ""))) { found = i; break; }
        if (found < 0) found = count++;
        String prefix = "workspace." + found + ".";
        values.setProperty(prefix + "name", safe);
        values.setProperty(prefix + "explorerVisible", Boolean.toString(layout.explorerVisible()));
        values.setProperty(prefix + "explorerWidth", Integer.toString(Math.max(250, Math.min(900, layout.explorerWidth()))));
        values.setProperty(prefix + "navigatorTab", Integer.toString(Math.max(0, layout.navigatorTab())));
        values.setProperty(prefix + "windowX", Integer.toString(layout.windowX()));
        values.setProperty(prefix + "windowY", Integer.toString(layout.windowY()));
        values.setProperty(prefix + "windowWidth", Integer.toString(Math.max(980, layout.windowWidth())));
        values.setProperty(prefix + "windowHeight", Integer.toString(Math.max(680, layout.windowHeight())));
        values.setProperty(prefix + "maximized", Boolean.toString(layout.maximized()));
        values.setProperty(prefix + "editorSplit", Boolean.toString(layout.editorSplit()));
        values.setProperty("count", Integer.toString(count));
        AtomicProperties.write(file, values);
    }
    private Properties read() { try { return AtomicProperties.read(file); } catch (IOException | SecurityException ignored) { return new Properties(); } }
    private static int number(Properties values, String key, int fallback) { try { return Integer.parseInt(values.getProperty(key, Integer.toString(fallback))); } catch (RuntimeException ignored) { return fallback; } }
}
