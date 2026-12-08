package com.nexodb.db;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Reconciles indexed pages while holding at most one destination transaction at a time. */
final class MysqlPagedSynchronization {
    private static final int PAGE_SIZE = 128;
    private static final long PAGE_BYTES = 4_000_000;
    private static final Set<String> KEY_TYPES = Set.of("smallint", "mediumint", "int", "integer", "bigint", "decimal", "numeric");

    private MysqlPagedSynchronization() {}

    record Count(long scanned, long inserted, long updated) {}

    static String scope(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target, JdbcSession reverseWriter)
            throws SQLException {
        String forward = MysqlRowSynchronization.scope(recipe, source, target);
        validateKey(source, new Selection(recipe));
        validateKey(target, new Selection(recipe.reversed()));
        if (reverseWriter == null) return forward;
        String reverse = MysqlRowSynchronization.scope(recipe.reversed(), target, reverseWriter);
        return com.nexodb.util.SqlFiles.hash(forward + ":" + reverse);
    }

    static Count run(DataComparison.Recipe recipe, JdbcSession source, JdbcSession targetReader, JdbcSession writer,
                     boolean missingOnly, SqlTransferControl control, MysqlRowSynchronization.WriteApproval approval,
                     Runnable committed) throws IOException, SQLException {
        var from = new Selection(recipe);
        var to = new Selection(recipe.reversed());
        int pageSize = Math.min(PAGE_SIZE, recipe.limit());
        var tail = read(source, from, "", List.of(), " ORDER BY "
                + from.keyNames().stream().map(name -> name + " DESC").collect(Collectors.joining(", ")) + " LIMIT 1", control);
        if (tail.isEmpty()) return new Count(0, 0, 0);
        var upperKey = tail.keySet().iterator().next();
        String upperBound = "NOT (" + from.after(upperKey) + ")";
        var upperParameters = from.afterParameters(upperKey);
        List<Object> cursor = List.of();
        long scanned = 0, inserted = 0, updated = 0;
        for (;;) {
            String predicate = cursor.isEmpty() ? upperBound : "(" + from.after(cursor) + ") AND " + upperBound;
            var parameters = new ArrayList<>(from.afterParameters(cursor));
            parameters.addAll(upperParameters);
            var sourceRows = read(source, from, predicate, parameters, " ORDER BY " + String.join(", ", from.keyNames()) + " LIMIT " + pageSize, control);
            if (sourceRows.isEmpty()) return new Count(scanned, inserted, updated);
            scanned += sourceRows.size();
            for (var key : sourceRows.keySet()) cursor = key;
            var destination = find(targetReader, to, List.copyOf(sourceRows.keySet()), control);
            if (missingOnly) sourceRows.keySet().removeAll(destination.keySet());
            int changed = 0;
            for (var row : sourceRows.entrySet()) {
                if (!Objects.equals(row.getValue(), destination.get(row.getKey()))) changed++;
            }
            if (changed == 0) continue;
            var plan = MysqlRowSynchronization.plan(recipe, targetReader, sourceRows, destination, changed, false, null);
            if (plan == null || plan.total() != plan.changes().size())
                throw new SQLException("Cambió la tabla durante la sincronización por lotes.");
            var result = MysqlRowSynchronization.applyPage(plan, source, writer, control, approval);
            committed.run();
            inserted += result.inserted();
            updated += result.updated();
            // The shared writer has committed; changing autocommit cannot commit further changes.
            writer.setAutoCommit(true);
        }
    }

    static Map<List<Object>, List<Object>> find(JdbcSession reader, DataComparison.Recipe recipe,
                                                List<List<Object>> keys, SqlTransferControl control) throws SQLException {
        return find(reader, new Selection(recipe), keys, control);
    }

    private static Map<List<Object>, List<Object>> find(JdbcSession reader, Selection selection,
                                                       List<List<Object>> keys, SqlTransferControl control)
            throws SQLException {
        if (keys.isEmpty()) return Map.of();
        String list = selection.keyNames().size() == 1 ? selection.keyNames().get(0)
                : "(" + String.join(", ", selection.keyNames()) + ")";
        String param = selection.keyNames().size() == 1 ? "?"
                : "(" + String.join(", ", java.util.Collections.nCopies(selection.keyNames().size(), "?")) + ")";
        String where = list + " IN (" + String.join(", ", java.util.Collections.nCopies(keys.size(), param)) + ")";
        var rows = read(reader, selection, where, keys.stream().flatMap(List::stream).toList(), "", control);
        if (!keys.containsAll(rows.keySet())) throw new SQLException("El servidor devolvió una clave diferente de la solicitada.");
        return rows;
    }

    private static LinkedHashMap<List<Object>, List<Object>> read(JdbcSession session, Selection selection,
            String predicate, List<Object> parameters, String suffix, SqlTransferControl control) throws SQLException {
        var table = selection.table();
        if (!session.profile().readOnly() || !table.profile().equals(session.profile().id()))
            throw new SQLException("La sincronización por lotes requiere una sesión de lectura dedicada.");
        String sql = "SELECT " + String.join(", ", selection.names()) + " FROM "
                + MysqlTableDesign.quote(table.database()) + "." + MysqlTableDesign.quote(table.table())
                + (predicate.isEmpty() ? "" : " WHERE " + predicate) + suffix;
        control.check();
        var connection = session.connection();
        try (var pin = ManagedConnection.pin(connection); var statement = connection.prepareStatement(sql)) {
            control.active(statement);
            statement.setQueryTimeout(30);
            for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, parameters.get(i));
            try (var result = statement.executeQuery()) {
                var rows = new LinkedHashMap<List<Object>, List<Object>>();
                long bytes = 0;
                while (result.next()) {
                    control.check();
                    var values = new ArrayList<Object>();
                    for (int i = 0; i < selection.names().size(); i++) {
                        Object value = DataComparison.value(result, i + 1);
                        bytes += DataComparison.retainedSize(value);
                        if (bytes > PAGE_BYTES)
                            throw new SQLException("El lote supera el tamaño de lectura. Reduce el límite o el mapeo de la receta.");
                        values.add(value);
                    }
                    var key = selection.keyPositions().stream().map(values::get).toList();
                    if (key.stream().anyMatch(value -> !(value instanceof BigDecimal)))
                        throw new SQLException("La sincronización por lotes requiere claves numéricas exactas.");
                    if (rows.putIfAbsent(key, List.copyOf(values)) != null)
                        throw new SQLException("La clave de comparación se repite en un lote.");
                    if (rows.size() > PAGE_SIZE) throw new SQLException("La consulta excedió el tamaño del lote.");
                }
                return rows;
            }
        } finally {
            control.active(null);
        }
    }

    private static void validateKey(JdbcSession session, Selection selection) throws SQLException {
        var table = selection.table();
        var connection = session.connection();
        String sql = "SELECT s.COLUMN_NAME, c.DATA_TYPE, t.ENGINE FROM information_schema.STATISTICS s "
                + "JOIN information_schema.COLUMNS c ON c.TABLE_SCHEMA=s.TABLE_SCHEMA AND c.TABLE_NAME=s.TABLE_NAME "
                + "AND c.COLUMN_NAME=s.COLUMN_NAME JOIN information_schema.TABLES t "
                + "ON t.TABLE_SCHEMA=s.TABLE_SCHEMA AND t.TABLE_NAME=s.TABLE_NAME "
                + "WHERE BINARY s.TABLE_SCHEMA=? AND BINARY s.TABLE_NAME=? AND s.INDEX_NAME='PRIMARY' "
                + "ORDER BY s.SEQ_IN_INDEX";
        try (var pin = ManagedConnection.pin(connection); var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(15);
            statement.setString(1, table.database());
            statement.setString(2, table.table());
            try (var result = statement.executeQuery()) {
                var key = new ArrayList<String>();
                while (result.next()) {
                    if (!"InnoDB".equalsIgnoreCase(result.getString(3))
                            || !KEY_TYPES.contains(result.getString(2).toLowerCase(Locale.ROOT))) throw unsupportedKey();
                    key.add(MysqlTableDesign.quote(result.getString(1)));
                }
                if (key.size() > 8 || !key.equals(selection.keyNames())) throw unsupportedKey();
            }
        }
    }

    private static SQLException unsupportedKey() {
        return new SQLException("Mapea las claves primarias numéricas exactas de ambas tablas InnoDB en el orden de sus índices (hasta ocho columnas).");
    }

    private record Selection(DataComparison.Source table, List<String> names, List<Integer> keyPositions) {
        Selection(DataComparison.Recipe recipe) {
            this(recipe.source(), recipe.columns().stream().map(c -> MysqlTableDesign.quote(c.source())).toList(),
                    java.util.stream.IntStream.range(0, recipe.columns().size())
                            .filter(i -> recipe.columns().get(i).key()).boxed().toList());
        }

        List<String> keyNames() { return keyPositions.stream().map(names::get).toList(); }

        String after(List<Object> cursor) {
            if (cursor.isEmpty()) return "";
            var keys = keyNames();
            var alternatives = new ArrayList<String>();
            for (int i = 0; i < keys.size(); i++) {
                String leading = keys.subList(0, i).stream().map(key -> key + " = ? AND ").collect(Collectors.joining());
                alternatives.add("(" + leading + keys.get(i) + " > ?)");
            }
            return String.join(" OR ", alternatives);
        }

        List<Object> afterParameters(List<Object> cursor) {
            var parameters = new ArrayList<Object>();
            for (int i = 1; i <= cursor.size(); i++) parameters.addAll(cursor.subList(0, i));
            return parameters;
        }
    }
}
