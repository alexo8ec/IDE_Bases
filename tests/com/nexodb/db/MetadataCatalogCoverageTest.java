package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** Verifies that snapshots expose explicit coverage and object-state semantics. */
public final class MetadataCatalogCoverageTest {
    public static void main(String[] args) {
        MetadataCatalog.EngineIdentity identity = new MetadataCatalog.EngineIdentity(
                DatabaseType.POSTGRESQL, "PostgreSQL", "16", "", "driver", "1", "reader", true,
                MetadataCatalog.PermissionSnapshot.unknown());
        SchemaMetadataReader.SchemaDef schema = new SchemaMetadataReader.SchemaDef(Map.of());
        MetadataCatalog.Snapshot snapshot = new MetadataCatalog.Snapshot(
                "db", identity, Instant.now(), schema, MetadataCatalog.Relations.empty(),
                java.util.List.of(new MetadataCatalog.NativeObject("FUNCTION", "", "public", "f_exists", "")),
                java.util.List.of(), true,
                Map.of("schema", new MetadataCatalog.Coverage(MetadataCatalog.CatalogState.COMPLETE, "ok"),
                        "native:FUNCTIONS", new MetadataCatalog.Coverage(MetadataCatalog.CatalogState.COMPLETE, "ok"),
                        "native:PACKAGES", new MetadataCatalog.Coverage(MetadataCatalog.CatalogState.UNSUPPORTED, "not applicable")),
                Set.of(MetadataCatalog.Capability.FUNCTIONS), java.util.List.of(), "fingerprint");

        require(snapshot.objectState("FUNCTION", "f_exists") == MetadataCatalog.ObjectState.PRESENT,
                "No identificó una función observada");
        require(snapshot.objectState("FUNCTION", "f_missing") == MetadataCatalog.ObjectState.NONEXISTENT,
                "No distinguió una función inexistente en un área completa");
        require(snapshot.objectState("PACKAGE", "pkg") == MetadataCatalog.ObjectState.UNSUPPORTED,
                "No distinguió un grupo no soportado");
        require(snapshot.objectState("SEQUENCE", "seq") == MetadataCatalog.ObjectState.NOT_INSPECTED,
                "Una zona no inspeccionada no debe declararse ausente");
        System.out.println("MetadataCatalogCoverageTest: OK (cobertura y estados explícitos)");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
