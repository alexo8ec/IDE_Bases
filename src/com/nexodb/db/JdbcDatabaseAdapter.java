package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;

/** JDBC-backed adapter that delegates to the normalized catalog and probes. */
public final class JdbcDatabaseAdapter implements DatabaseAdapter {
    private final JdbcSession session;
    private final DatabaseType type;

    JdbcDatabaseAdapter(JdbcSession session) {
        this.session = Objects.requireNonNull(session, "session");
        this.type = session.profile().type();
    }

    public JdbcSession session() { return session; }
    @Override public DatabaseType type() { return type; }
    @Override public String id() { return "jdbc/" + type.name().toLowerCase(java.util.Locale.ROOT); }

    @Override public MetadataCatalog.Snapshot readCatalog(String database, Set<String> selected,
                                                           MetadataCatalog.ReadOptions options) throws SQLException {
        return MetadataCatalog.read(session, database, selected, options);
    }

    /** Cached path for interactive callers that may refresh the same catalog. */
    @Override public MetadataCatalog.Snapshot readCachedCatalog(String database, Set<String> selected,
                                                                MetadataCatalog.ReadOptions options) throws SQLException {
        return MetadataCatalog.readCached(session, database, selected, options, 15_000L);
    }

    @Override public EngineAdministration.Report inspect() throws SQLException {
        return EngineAdministration.inspect(session);
    }
}
