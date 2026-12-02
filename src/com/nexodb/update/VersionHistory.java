package com.nexodb.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the shipped changelog so the desktop UI can show verified release history. */
public final class VersionHistory {
    private static final Pattern RELEASE = Pattern.compile("^##\\s+([0-9]+(?:\\.[0-9]+)+)(?:\\s+—\\s*(.*))?\\s*$");

    private VersionHistory() {}

    public record Entry(String version, String title, List<String> changes) {
        public Entry {
            version = version == null ? "" : version.trim();
            title = title == null ? "" : title.trim();
            changes = changes == null ? List.of() : List.copyOf(changes);
        }

        public String heading() {
            return title.isBlank() ? version : version + " — " + title;
        }
    }

    public static List<Entry> load() {
        try (InputStream input = VersionHistory.class.getResourceAsStream("/com/nexodb/update/changelog.md")) {
            if (input == null) return List.of();
            return parse(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException error) {
            return List.of();
        }
    }

    static List<Entry> parse(String markdown) {
        List<Entry> entries = new ArrayList<>();
        String version = null;
        String title = "";
        List<String> changes = new ArrayList<>();
        String source = markdown == null ? "" : markdown;
        for (String line : source.split("\\R", -1)) {
            Matcher release = RELEASE.matcher(line.trim());
            if (release.matches()) {
                if (version != null) entries.add(new Entry(version, title, changes));
                version = release.group(1);
                title = release.group(2) == null ? "" : release.group(2);
                changes = new ArrayList<>();
                continue;
            }
            if (version != null) {
                String item = line.trim();
                if (item.startsWith("- ") && item.length() > 2) changes.add(item.substring(2).trim());
            }
        }
        if (version != null) entries.add(new Entry(version, title, changes));
        return List.copyOf(entries);
    }
}
