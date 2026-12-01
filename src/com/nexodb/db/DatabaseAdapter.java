package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;

/**
 * Small engine-neutral boundary for services that consume a live connection.
 * It deliberately exposes only operations backed by the current implementation;
 * unsupported DDL, backups or administration are not represented as promises.
 */
public interface DatabaseAdapter {
    enum ObjectGroup {
        TABLES, VIEWS,
        PROCEDURES, FUNCTIONS, TRIGGERS, EVENTS,
        MATERIALIZED_VIEWS, SEQUENCES, PARTITIONS, TYPES, DOMAINS, EXTENSIONS, FOREIGN_TABLES,
        PACKAGES, SYNONYMS, JOBS, SCHEMAS
    }

    DatabaseType type();

    /** Stable identifier used by logs and future CLI/MCP callers. */
    String id();

    /** Reads the normalized catalog with the caller's explicit policy. */
    MetadataCatalog.Snapshot readCatalog(String database, Set<String> selected,
                                         MetadataCatalog.ReadOptions options) throws SQLException;

    /** Lists an engine-native object group; unsupported groups fail explicitly. */
    List<SchemaObjectLister.Item> listObjects(String database, String schema,
                                              ObjectGroup group) throws SQLException;

    /** Cached variant for interactive consumers; implementations may tune TTL. */
    default MetadataCatalog.Snapshot readCachedCatalog(String database, Set<String> selected,
                                                       MetadataCatalog.ReadOptions options) throws SQLException {
        return readCatalog(database, selected, options);
    }

    /** Runs the existing read-only, permission-aware administration probes. */
    EngineAdministration.Report inspect() throws SQLException;

    default Set<MetadataCatalog.Capability> supportedCapabilities() {
        return MetadataCatalog.supportedCapabilities(type());
    }

    default boolean supports(MetadataCatalog.Capability capability) {
        return capability != null && supportedCapabilities().contains(capability);
    }
}
