package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

/** Copies ordered references whose parent can be resolved within the target namespace. */
public final class TableReferenceTransfer {
    private record Reference(String name, String parent, String parentCatalog, String parentSchema,
                             String deleteAction, String updateAction, boolean immediate, boolean localNamespace) {}

    private TableReferenceTransfer() {}

    public static List<String> create(JdbcSession source, SchemaItem item, JdbcSession target, String namespace,
                                      String table, TransferCompatibilityPolicy.Mode mode) throws SQLException {
        var references = new LinkedHashMap<Reference, SortedMap<Integer, ForeignKeyDefinition.ColumnPair>>();
        try (var rows = source.connection().getMetaData().getImportedKeys(item.catalog(), item.schema(), item.name())) {
            while (rows.next()) {
                var reference = new Reference(rows.getString("FK_NAME"), rows.getString("PKTABLE_NAME"),
                        rows.getString("PKTABLE_CAT"), rows.getString("PKTABLE_SCHEM"),
                        action(rows.getInt("DELETE_RULE")), action(rows.getInt("UPDATE_RULE")),
                        rows.getInt("DEFERRABILITY") == DatabaseMetaData.importedKeyNotDeferrable,
                        sameNamespace(rows.getString("FKTABLE_CAT"), rows.getString("PKTABLE_CAT"))
                                && sameNamespace(rows.getString("FKTABLE_SCHEM"), rows.getString("PKTABLE_SCHEM")));
                var key = new ForeignKeyDefinition.ColumnPair(rows.getString("FKCOLUMN_NAME"), rows.getString("PKCOLUMN_NAME"));
                var columns = references.computeIfAbsent(reference, ignored -> new TreeMap<>());
                if (columns.putIfAbsent(rows.getInt("KEY_SEQ"), key) != null) {
                    throw new SQLException("El catálogo no distingue las claves foráneas de " + item.name() + ".");
                }
            }
        }
        var warnings = new ArrayList<String>();
        for (var entry : references.entrySet()) {
            var reference = entry.getKey();
            if (!supportsAlter(target.profile().type()) || !reference.immediate() || reference.name() == null
                    || !reference.localNamespace()
                    || reference.deleteAction() == null || reference.updateAction() == null
                    || reference.parent() == null || entry.getValue().values().stream()
                            .anyMatch(pair -> pair.local() == null || pair.referenced() == null)) {
                String warning = "La relación " + Objects.toString(reference.name(), reference.parent())
                        + " requiere adaptar su esquema, acciones o restricciones en el motor de destino.";
                if (mode != TransferCompatibilityPolicy.Mode.BEST_EFFORT) throw new SQLException(warning);
                warnings.add(warning);
                continue;
            }
            String name = "fk_adis_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            String parent = reference.parent().equals(item.name()) ? table : reference.parent();
            var definition = new ForeignKeyDefinition(namespace, table, name, namespace, parent,
                    List.copyOf(entry.getValue().values()), reference.deleteAction(), reference.updateAction());
            String quote = target.connection().getMetaData().getIdentifierQuoteString().trim();
            try (var statement = target.connection().createStatement()) {
                statement.executeUpdate(definition.createSql(quote));
            } catch (SQLException error) {
                throw new SQLException("No se pudo conservar la relación " + reference.name() + " con " + parent
                        + ". Verifica que la tabla padre y sus registros existan en el destino.", error);
            }
        }
        return warnings;
    }

    public static void requireNoIncomingReferences(JdbcSession target, String namespace, String table) throws SQLException {
        var type = target.profile().type();
        boolean catalogNamespace = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
        String catalog = catalogNamespace ? namespace : target.connection().getCatalog();
        String schema = catalogNamespace ? null : namespace;
        if (type == DatabaseType.SQLITE) {
            requireNoSqliteReferences(target, namespace, table);
            return;
        }
        try (var rows = target.connection().getMetaData().getExportedKeys(catalog, schema, table)) {
            while (rows.next()) {
                String child = rows.getString("FKTABLE_NAME");
                if (!table.equals(child) || !sameNamespace(rows.getString("PKTABLE_CAT"), rows.getString("FKTABLE_CAT"))
                        || !sameNamespace(rows.getString("PKTABLE_SCHEM"), rows.getString("FKTABLE_SCHEM"))) {
                    throw incoming(child);
                }
            }
        }
    }

    private static void requireNoSqliteReferences(JdbcSession session, String namespace, String table) throws SQLException {
        String scope = IndexTransfer.quoted(namespace == null || namespace.isBlank() ? "main" : namespace, "\"") + ".";
        List<String> names = new ArrayList<>();
        try (var statement = session.connection().createStatement();
             var rows = statement.executeQuery("SELECT name FROM " + scope + "sqlite_schema WHERE type='table'")) {
            while (rows.next()) names.add(rows.getString(1));
        }
        try (var statement = session.connection().createStatement()) {
            for (String child : names) {
                if (table.equalsIgnoreCase(child)) continue;
                try (var rows = statement.executeQuery("PRAGMA " + scope + "foreign_key_list(" + IndexTransfer.quoted(child, "\"") + ")")) {
                    while (rows.next()) if (table.equalsIgnoreCase(rows.getString("table"))) throw incoming(child);
                }
            }
        }
    }

    private static SQLException incoming(String child) {
        return new SQLException("No se puede reemplazar la tabla mientras " + child
                + " la referencie. Usa otro destino o revisa la relación antes de sustituirla.");
    }

    private static boolean supportsAlter(DatabaseType type) {
        return switch (type) {
            case H2, MYSQL, MARIADB, POSTGRESQL -> true;
            default -> false;
        };
    }

    private static boolean sameNamespace(String left, String right) {
        return Objects.toString(left, "").equals(Objects.toString(right, ""));
    }

    private static String action(int rule) {
        return switch (rule) {
            case DatabaseMetaData.importedKeyNoAction -> "NO ACTION";
            case DatabaseMetaData.importedKeyRestrict -> "RESTRICT";
            case DatabaseMetaData.importedKeyCascade -> "CASCADE";
            case DatabaseMetaData.importedKeySetNull -> "SET NULL";
            default -> null;
        };
    }
}
