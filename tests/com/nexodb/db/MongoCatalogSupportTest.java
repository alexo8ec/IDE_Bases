package com.nexodb.db;

import java.util.List;

/** Verifies MongoDB database presentation remains bounded to the selected catalog. */
public final class MongoCatalogSupportTest {
    public static void main(String[] args) {
        List<String> all = MongoCatalogSupport.visibleDatabases(List.of("sales", "Sales", "admin", ""), "");
        if (!all.equals(List.of("admin", "sales"))) throw new AssertionError("Catálogos MongoDB no normalizados: " + all);
        List<String> selected = MongoCatalogSupport.visibleDatabases(List.of("sales", "admin"), "SALES");
        if (!selected.equals(List.of("sales"))) throw new AssertionError("No respetó la base MongoDB seleccionada: " + selected);
        if (!MongoCatalogSupport.visibleDatabases(List.of(), "analytics").equals(List.of("analytics")))
            throw new AssertionError("No conservó el fallback de base MongoDB");
        if (!"Colecciones".equals(MongoCatalogSupport.collectionLabel())) throw new AssertionError("Etiqueta de colecciones incorrecta");
        System.out.println("MongoCatalogSupportTest: OK (bases y colecciones separadas de tablas)");
    }
}
