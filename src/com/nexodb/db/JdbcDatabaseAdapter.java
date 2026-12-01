package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.List;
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

    @Override
    public List<SchemaObjectLister.Item> listObjects(String database, String schema,
                                                     ObjectGroup group) throws SQLException {
        Objects.requireNonNull(group, "group");
        return switch (group) {
            case TABLES -> SchemaObjectLister.list(session, database, schema, false);
            case VIEWS -> SchemaObjectLister.list(session, database, schema, true);
            case PROCEDURES -> switch (type) {
                case MYSQL, MARIADB -> SchemaObjectLister.listMysqlRoutines(session, database, schema, true);
                case SQLSERVER -> SchemaObjectLister.listSqlServerProcedures(session, database, schema, false);
                case POSTGRESQL -> SchemaObjectLister.listPostgresRoutines(session, schema, true);
                case ORACLE -> SchemaObjectLister.listOracleRoutines(session, schema, false);
                default -> unsupported(group);
            };
            case FUNCTIONS -> switch (type) {
                case MYSQL, MARIADB -> SchemaObjectLister.listMysqlRoutines(session, database, schema, false);
                case SQLSERVER -> SchemaObjectLister.listSqlServerFunctions(session, database, schema, false);
                case POSTGRESQL -> SchemaObjectLister.listPostgresRoutines(session, schema, false);
                case ORACLE -> SchemaObjectLister.listOracleRoutines(session, schema, true);
                default -> unsupported(group);
            };
            case TRIGGERS -> switch (type) {
                case MYSQL, MARIADB -> SchemaObjectLister.listMysqlTriggers(session, database, schema);
                case SQLITE -> SchemaObjectLister.listSqliteTriggers(session, schema);
                case SQLSERVER -> SchemaObjectLister.listSqlServerTriggers(session, database, schema);
                case POSTGRESQL -> SchemaObjectLister.listPostgresTriggers(session, schema);
                case ORACLE -> SchemaObjectLister.listOracleTriggers(session, schema);
                default -> unsupported(group);
            };
            case EVENTS -> switch (type) {
                case MYSQL, MARIADB -> SchemaObjectLister.listMysqlEvents(session, database, schema);
                case SQLSERVER -> SchemaObjectLister.listSqlServerEvents(session, database);
                default -> unsupported(group);
            };
            case MATERIALIZED_VIEWS -> switch (type) {
                case POSTGRESQL -> SchemaObjectLister.listPostgresMaterializedViews(session, schema);
                case ORACLE -> SchemaObjectLister.listOracleMaterializedViews(session, schema);
                default -> unsupported(group);
            };
            case SEQUENCES -> switch (type) {
                case POSTGRESQL -> SchemaObjectLister.listPostgresSequences(session, schema);
                case ORACLE -> SchemaObjectLister.listOracleSequences(session, schema);
                default -> unsupported(group);
            };
            case PARTITIONS -> switch (type) {
                case MYSQL, MARIADB -> SchemaObjectLister.listMysqlPartitions(session, database, schema);
                case POSTGRESQL -> SchemaObjectLister.listPostgresPartitions(session, schema);
                case ORACLE -> SchemaObjectLister.listOraclePartitions(session, schema);
                default -> unsupported(group);
            };
            case TYPES -> switch (type) {
                case POSTGRESQL -> SchemaObjectLister.listPostgresTypes(session, schema);
                case ORACLE -> SchemaObjectLister.listOracleTypes(session, schema);
                default -> unsupported(group);
            };
            case DOMAINS -> type == DatabaseType.POSTGRESQL
                    ? SchemaObjectLister.listPostgresDomains(session, schema) : unsupported(group);
            case EXTENSIONS -> type == DatabaseType.POSTGRESQL
                    ? SchemaObjectLister.listPostgresExtensions(session) : unsupported(group);
            case FOREIGN_TABLES -> type == DatabaseType.POSTGRESQL
                    ? SchemaObjectLister.listPostgresForeignTables(session, schema) : unsupported(group);
            case PACKAGES -> type == DatabaseType.ORACLE
                    ? SchemaObjectLister.listOraclePackages(session, schema) : unsupported(group);
            case SYNONYMS -> type == DatabaseType.ORACLE
                    ? SchemaObjectLister.listOracleSynonyms(session, schema) : unsupported(group);
            case JOBS -> type == DatabaseType.ORACLE
                    ? SchemaObjectLister.listOracleJobs(session, schema) : unsupported(group);
            case SCHEMAS -> SchemaObjectLister.listSchemas(session, database, schema);
        };
    }

    private static <T> T unsupported(ObjectGroup group) throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException("El adaptador " + group + " no está implementado para este motor.");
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
