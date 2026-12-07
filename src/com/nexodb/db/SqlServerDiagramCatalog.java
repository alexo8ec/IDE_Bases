package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import static com.nexodb.util.I18n.tr;

/** Resolves foreign keys within one real SQL Server catalog and child schema. */
public final class SqlServerDiagramCatalog {
    private SqlServerDiagramCatalog() {}

    public static void apply(JdbcSession session, String catalog, String sql) throws Exception {
        inCatalog(session, catalog, () -> ForeignKeyDefinition.apply(session, sql));
    }

    @FunctionalInterface
    interface SchemaChange { void apply() throws Exception; }

    static void inCatalog(JdbcSession session, String catalog, SchemaChange change) throws Exception {
        if (session.profile().type() != DatabaseType.SQLSERVER || catalog == null || catalog.isBlank()) {
            throw new SQLException(tr("Identifica la base de datos de SQL Server antes de aplicar el cambio."));
        }
        if (session.profile().readOnly()) throw new SQLException(tr("La conexión es de solo lectura."));
        var connection = session.connection();
        synchronized (connection) {
            try (var pin = ManagedConnection.pin(connection)) {
                requireIdle(connection);
                String previousCatalog = connection.getCatalog();
                if (previousCatalog == null || previousCatalog.isBlank()) {
                    throw new SQLException(tr("No se pudo identificar la base de datos activa."));
                }
                Exception failure = null;
                try {
                    JdbcDatabaseContext.selectTaskTarget(session, catalog);
                    change.apply();
                } catch (Exception operation) {
                    failure = operation;
                    throw operation;
                } finally {
                    try {
                        JdbcDatabaseContext.selectTaskTarget(session, previousCatalog);
                    } catch (SQLException reset) {
                        ManagedConnection.requireReconnect(connection);
                        if (failure instanceof SQLException uncertain && "08007".equals(uncertain.getSQLState())) {
                            uncertain.addSuppressed(reset);
                            throw uncertain;
                        }
                        if (failure != null) reset.addSuppressed(failure);
                        throw new SQLException(tr("No se pudo volver a la base original. Reconecta y verifica el cambio."),
                                "08007", reset);
                    }
                }
            }
        }
    }

    static void requireIdle(Connection connection) throws SQLException {
        if (ManagedConnection.hasActiveTransaction(connection)) {
            throw new SQLException(tr("Finaliza la transacción y activa Auto-commit antes de modificar relaciones."));
        }
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT @@TRANCOUNT, @@OPTIONS & 2")) {
            if (!rows.next() || rows.getInt(1) != 0 || rows.getInt(2) != 0) {
                throw new SQLException(tr("Finaliza la transacción y desactiva IMPLICIT_TRANSACTIONS antes de modificar relaciones."));
            }
        }
    }

    public static List<ForeignKeyDefinition> readForeignKeys(Connection connection, String catalog, String schema,
                                                       Collection<String> childTables) throws SQLException {
        Set<String> visible = Set.copyOf(childTables);
        if (visible.isEmpty()) return List.of();
        String system = JdbcDatabaseContext.quote(catalog, DatabaseType.SQLSERVER) + ".sys.";
        String query = """
                SELECT fk.object_id AS constraint_id, fk.name AS fk_name,
                       child.name AS child_name, parent_schema.name AS parent_schema,
                       parent.name AS parent_name, local_column.name AS local_name,
                       referenced_column.name AS referenced_name,
                       fk.delete_referential_action_desc AS on_delete,
                       fk.update_referential_action_desc AS on_update
                FROM %1$sforeign_keys fk
                JOIN %1$sforeign_key_columns pair ON pair.constraint_object_id = fk.object_id
                JOIN %1$stables child ON child.object_id = pair.parent_object_id
                JOIN %1$sschemas child_schema ON child_schema.schema_id = child.schema_id
                JOIN %1$stables parent ON parent.object_id = pair.referenced_object_id
                JOIN %1$sschemas parent_schema ON parent_schema.schema_id = parent.schema_id
                JOIN %1$scolumns local_column
                  ON local_column.object_id = child.object_id AND local_column.column_id = pair.parent_column_id
                JOIN %1$scolumns referenced_column
                  ON referenced_column.object_id = parent.object_id AND referenced_column.column_id = pair.referenced_column_id
                WHERE child_schema.name = ? AND child.is_ms_shipped = 0
                ORDER BY child.name, fk.name, pair.constraint_column_id
                """.formatted(system);
        record Key(String table, String name, String parentSchema, String parentTable, String delete, String update) {}
        var keys = new LinkedHashMap<Key, List<ForeignKeyDefinition.ColumnPair>>();
        try (var queryStatement = connection.prepareStatement(query)) {
            queryStatement.setString(1, schema);
            try (var rows = queryStatement.executeQuery()) {
                while (rows.next()) {
                    String child = rows.getString("child_name");
                    if (!visible.contains(child)) continue;
                    var key = new Key(child, rows.getString("fk_name"), rows.getString("parent_schema"), rows.getString("parent_name"),
                            rows.getString("on_delete").replace('_', ' '), rows.getString("on_update").replace('_', ' '));
                    keys.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new ForeignKeyDefinition.ColumnPair(
                            rows.getString("local_name"), rows.getString("referenced_name")));
                }
            }
        }
        return keys.entrySet().stream().map(entry -> {
            var key = entry.getKey();
            return new ForeignKeyDefinition(schema, key.table(), key.name(), key.parentSchema(), key.parentTable(),
                    entry.getValue(), key.delete(), key.update());
        }).toList();
    }
}
