package com.nexodb.tools;

import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.model.DatabaseType;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ThreeWaySchemaDiffTest {
    public static void main(String[] args) throws Exception {
        SchemaMetadataReader.ColumnDef id = new SchemaMetadataReader.ColumnDef("id", "BIGINT", 0, 0, false, null, "NO");
        SchemaMetadataReader.SchemaDef schema = new SchemaMetadataReader.SchemaDef(Map.of(
                "table:clientes", new SchemaMetadataReader.DbObject("TABLE", "clientes", Map.of("id", id))));
        MetadataCatalog.Snapshot base = new MetadataCatalog.Snapshot("adisdb_test",
                new MetadataCatalog.EngineIdentity(DatabaseType.MYSQL, "MySQL", "8", "fixture", "1", false),
                Instant.EPOCH, schema, MetadataCatalog.Relations.empty(), true, Set.of(), List.of(), "");
        String baseFingerprint = base.objectFingerprints().get("table:clientes");
        SchemaRepositoryReader.Entry same = entry("clientes", baseFingerprint);
        SchemaRepositoryReader.Entry changedRepo = entry("clientes", "repo-changed");
        SchemaRepositoryReader.Entry changedLocal = entry("clientes", "local-changed");

        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(same), List.of(same)), "table:clientes", ThreeWaySchemaDiff.Status.IN_SYNC);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(same), List.of(changedLocal)), "table:clientes", ThreeWaySchemaDiff.Status.LOCAL_CHANGED);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(changedRepo), List.of(same)), "table:clientes", ThreeWaySchemaDiff.Status.REPOSITORY_CHANGED);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(changedRepo), List.of(changedLocal)), "table:clientes", ThreeWaySchemaDiff.Status.CONFLICT);
        // A deletion is attributed to the side that diverged while the other
        // side still matches the connected base. If both sides diverged, it
        // must remain an explicit conflict instead of being auto-selected.
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(), List.of(same)), "table:clientes", ThreeWaySchemaDiff.Status.REPOSITORY_CHANGED);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(same), List.of()), "table:clientes", ThreeWaySchemaDiff.Status.LOCAL_CHANGED);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(), List.of(changedLocal)), "table:clientes", ThreeWaySchemaDiff.Status.CONFLICT);
        assertStatus(ThreeWaySchemaDiff.compare(base, List.of(changedRepo), List.of()), "table:clientes", ThreeWaySchemaDiff.Status.CONFLICT);
        if (ThreeWaySchemaDiff.compare(base, List.of(), List.of(entry("nuevo", "local"))).changes().stream()
                .noneMatch(change -> change.status() == ThreeWaySchemaDiff.Status.LOCAL_ONLY))
            throw new AssertionError("Local-only object was not detected");
        SqlProjectService project = SqlProjectService.create(Files.createTempDirectory("adisdb-three-way-"), "Three way");
        if (!project.initGit().ok()) throw new AssertionError("Git repository was not initialized");
        if (!project.configureIdentity("AdisDB Test", "adisdb@example.test").ok()) throw new AssertionError("Git identity was not configured");
        project.writeProjectFile(Path.of("schema", "tables", "clientes.sql"), "CREATE TABLE clientes (id BIGINT NOT NULL);");
        if (!project.stageAll().ok() || !project.commit("base schema").ok()) throw new AssertionError("Git base commit was not created");
        if (SchemaRepositoryReader.readAtRevision(project, "HEAD").stream().noneMatch(item -> item.key().equals("table:clientes")))
            throw new AssertionError("Committed schema could not be read");
        System.out.println("ThreeWaySchemaDiffTest: OK (base, repositorio, local y conflictos)");
    }

    private static SchemaRepositoryReader.Entry entry(String name, String fingerprint) {
        return new SchemaRepositoryReader.Entry("TABLE", name, Path.of("schema", "tables", name + ".sql"),
                "CREATE TABLE " + name + " (id BIGINT NOT NULL);", Map.of(), List.of(), List.of(), List.of(), fingerprint);
    }

    private static void assertStatus(ThreeWaySchemaDiff.Result result, String key, ThreeWaySchemaDiff.Status expected) {
        ThreeWaySchemaDiff.Change change = result.byKey().get(key);
        if (change == null || change.status() != expected)
            throw new AssertionError("Expected " + expected + " for " + key + " but got " + (change == null ? "missing" : change.status()));
    }
}
