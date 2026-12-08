package com.nexodb.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Estimated plans from a temporary Oracle plan table, scoped to an auxiliary transaction. */
final class OracleExecutionPlan {
    private static final String TABLE = "SYS.PLAN_TABLE$";
    record Capture(QueryPlan.Node root, String raw) {}
    private record Entry(int id, String title, Map<String, String> attributes) {}

    private OracleExecutionPlan() {}

    static Capture capture(JdbcSession origin, String sql, String requestedSchema, QueryPlan.Control control)
            throws SQLException {
        QueryPlan.checkControl(control);
        var reviewed = OracleContainer.context(origin.connection());
        String schema = requestedSchema.isBlank() ? reviewed.schema() : requestedSchema;
        var readerIdentity = NativeScalarSignatures.readerIdentity(origin);
        try (var auxiliary = origin.openAuxiliary(true)) {
            var connection = auxiliary.connection();
            JdbcDatabaseContext.selectTaskTarget(auxiliary, schema);
            var target = OracleContainer.context(connection);
            if (!reviewed.sameDatabaseAndUser(target) || !schema.equals(target.schema())
                    || !readerIdentity.equals(NativeScalarSignatures.readerIdentity(auxiliary)))
                throw new SQLException("La conexión auxiliar de Oracle cambió de PDB, esquema o rol.");
            String id = "ADS" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
            connection.setAutoCommit(false);
            try {
                QueryPlan.checkControl(control);
                try (var explain = connection.createStatement()) {
                    QueryPlan.planStatement(control, explain);
                    explain.setQueryTimeout(45);
                    QueryPlan.checkControl(control);
                    explain.execute("EXPLAIN PLAN SET STATEMENT_ID = '" + id + "' INTO " + TABLE + " FOR " + sql);
                }
                var root = tree(connection, id, target, control);
                var raw = formatted(connection, id, control);
                connection.rollback();
                return new Capture(root, raw);
            } catch (SQLException | RuntimeException failure) {
                try { connection.rollback(); } catch (SQLException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            } finally {
                QueryPlan.planStatement(control, null);
            }
        }
    }

    private static QueryPlan.Node tree(Connection connection, String id, OracleContainer.Context target,
                                       QueryPlan.Control control) throws SQLException {
        var children = new LinkedHashMap<Integer, List<Entry>>();
        try (var query = connection.prepareStatement("""
                SELECT id, parent_id, operation, options, object_owner, object_name,
                       cardinality, cost, access_predicates, filter_predicates
                FROM SYS.PLAN_TABLE$ WHERE statement_id = ? ORDER BY id
                """)) {
            query.setString(1, id);
            query.setQueryTimeout(15);
            query.setMaxRows(2001);
            QueryPlan.planStatement(control, query);
            QueryPlan.checkControl(control);
            try (var rows = query.executeQuery()) {
                for (int count = 0; rows.next(); count++) {
                    QueryPlan.checkControl(control);
                    if (count == 2000) throw new SQLException("El plan de Oracle supera 2000 operadores.");
                    var attributes = new LinkedHashMap<String, String>();
                    String operation = rows.getString(3), option = Objects.toString(rows.getString(4), "");
                    String access = (operation + " " + option).strip();
                    attributes.put(PlanDiagnostics.ACCESS, access);
                    String owner = Objects.toString(rows.getString(5), ""), object = rows.getString(6);
                    if (object != null) {
                        String qualified = owner.isBlank() ? object : owner + "." + object;
                        put(attributes, operation.equals("INDEX") ? PlanDiagnostics.INDEX : PlanDiagnostics.TABLE, qualified);
                    }
                    put(attributes, PlanDiagnostics.ESTIMATED, rows.getString(7));
                    put(attributes, PlanDiagnostics.COST, rows.getString(8));
                    put(attributes, "Access predicates", rows.getString(9));
                    put(attributes, "Filter predicates", rows.getString(10));
                    int parent = rows.getInt(2);
                    Integer key = rows.wasNull() ? null : parent;
                    children.computeIfAbsent(key, ignored -> new ArrayList<>())
                            .add(new Entry(rows.getInt(1), access, attributes));
                }
            }
        }
        var roots = nodes(children, null, 0);
        if (roots.isEmpty()) throw new SQLException("Oracle no devolvió operadores para el plan estimado.");
        return new QueryPlan.Node("Oracle · plan estimado",
                Map.of("PDB", target.container(), "Esquema", target.schema()), roots);
    }

    private static List<QueryPlan.Node> nodes(Map<Integer, List<Entry>> children, Integer parent, int depth)
            throws SQLException {
        if (depth > 80) throw new SQLException("El plan de Oracle supera 80 niveles.");
        var result = new ArrayList<QueryPlan.Node>();
        for (var row : children.getOrDefault(parent, List.of()))
            result.add(new QueryPlan.Node(row.title(), row.attributes(), nodes(children, row.id(), depth + 1)));
        return result;
    }

    private static void put(Map<String, String> attrs, String key, String value) {
        if (value != null && !value.isBlank()) attrs.put(key, value);
    }

    private static String formatted(Connection connection, String id, QueryPlan.Control control) throws SQLException {
        var plan = new StringBuilder();
        try (var query = connection.prepareStatement(
                "SELECT plan_table_output FROM TABLE(SYS.DBMS_XPLAN.DISPLAY(?, ?, 'TYPICAL'))")) {
            query.setString(1, TABLE);
            query.setString(2, id);
            query.setQueryTimeout(15);
            QueryPlan.planStatement(control, query);
            QueryPlan.checkControl(control);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    QueryPlan.checkControl(control);
                    plan.append(rows.getString(1)).append('\n');
                    if (plan.length() > 4_000_000) throw new SQLException("El plan de Oracle supera 4 MB.");
                }
            }
        }
        return plan.toString();
    }
}
