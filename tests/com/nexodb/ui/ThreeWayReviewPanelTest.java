package com.nexodb.ui;

import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SchemaRepositoryReader;
import com.nexodb.tools.ThreeWaySchemaDiff;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ThreeWayReviewPanelTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        SchemaMetadataReader.ColumnDef id = new SchemaMetadataReader.ColumnDef(
                "id", "BIGINT", 0, 0, false, null, "NO");
        MetadataCatalog.Snapshot base = new MetadataCatalog.Snapshot("demo",
                new MetadataCatalog.EngineIdentity(DatabaseType.MYSQL, "MySQL", "8", "fixture", "1", false),
                Instant.EPOCH,
                new SchemaMetadataReader.SchemaDef(Map.of("table:clientes",
                        new SchemaMetadataReader.DbObject("TABLE", "clientes", Map.of("id", id)))),
                MetadataCatalog.Relations.empty(), true, Set.of(), List.of(), "");
        SchemaRepositoryReader.Entry repository = entry("clientes", "CREATE TABLE clientes (id BIGINT NOT NULL);", "repo");
        SchemaRepositoryReader.Entry local = entry("clientes", "CREATE TABLE clientes (id BIGINT NOT NULL, nombre VARCHAR(80));", "local");
        ThreeWaySchemaDiff.Result result = ThreeWaySchemaDiff.compare(base, List.of(repository), List.of(local));
        ThreeWayReviewPanel panel = new ThreeWayReviewPanel();
        panel.setData(base, List.of(repository), List.of(local), result);
        if (panel.changeCount() != 1) throw new AssertionError("Expected one three-way change");
        if (!panel.selectKey("table:clientes")) throw new AssertionError("Change was not selectable");
        if (!panel.sourceText(ThreeWayReviewPanel.Resolution.BASE).contains("clientes"))
            throw new AssertionError("Base source was not rendered");
        if (!panel.sourceText(ThreeWayReviewPanel.Resolution.REPOSITORY).contains("CREATE TABLE"))
            throw new AssertionError("Repository source was not rendered");
        if (!panel.sourceText(ThreeWayReviewPanel.Resolution.LOCAL).contains("nombre"))
            throw new AssertionError("Local source was not rendered");
        panel.resolve(ThreeWayReviewPanel.Resolution.LOCAL);
        if (panel.resolutionFor("table:clientes") != ThreeWayReviewPanel.Resolution.LOCAL)
            throw new AssertionError("Explicit local resolution was not recorded");
        System.out.println("ThreeWayReviewPanelTest: OK (tres fuentes y resolución explícita)");
        System.exit(0);
    }

    private static SchemaRepositoryReader.Entry entry(String name, String script, String fingerprint) {
        return new SchemaRepositoryReader.Entry("TABLE", name, Path.of("schema", "tables", name + ".sql"),
                script, Map.of(), List.of(), List.of(), List.of(), fingerprint);
    }
}
