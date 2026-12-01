package com.nexodb.db;

import java.util.*;

/** Small engine-specific helpers for presenting MongoDB catalogs as databases/collections. */
public final class MongoCatalogSupport {
    private MongoCatalogSupport() { }

    public static List<String> visibleDatabases(Collection<String> catalogs, String requested) {
        String selected = Objects.requireNonNullElse(requested, "").trim();
        Map<String, String> unique = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (catalogs != null) for (String value : catalogs) {
            String name = Objects.requireNonNullElse(value, "").trim();
            if (!name.isBlank() && (selected.isBlank() || name.equalsIgnoreCase(selected))) unique.putIfAbsent(name, name);
        }
        if (unique.isEmpty() && !selected.isBlank()) unique.put(selected, selected);
        return List.copyOf(unique.values());
    }

    public static String collectionLabel() { return "Colecciones"; }
    public static String collectionDetail() { return "Colección"; }
}
