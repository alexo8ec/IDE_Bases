package com.nexodb.db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Compares SQL Server operator positions and the objects they access. */
public final class HistoricalPlanComparison {
    public enum Change { ADDED, REMOVED, CHANGED }
    public record Operator(String physical, String logical, String object, String predicate, String estimatedRows) {}
    public record Difference(String position, Change change, Operator baseline, Operator comparison) {}
    public record Result(int baselineOperators, int comparisonOperators, List<Difference> differences) {
        public Result { differences = List.copyOf(differences); }
    }

    private HistoricalPlanComparison() {}

    public static Result compare(QueryPlan.Result baseline, QueryPlan.Result comparison) {
        Map<String, Operator> before = new LinkedHashMap<>();
        Map<String, Operator> after = new LinkedHashMap<>();
        collect(baseline.root(), "", before);
        collect(comparison.root(), "", after);

        var positions = new LinkedHashSet<>(before.keySet());
        positions.addAll(after.keySet());
        var changes = new ArrayList<Difference>();
        for (String position : positions) {
            var old = before.get(position);
            var current = after.get(position);
            if (Objects.equals(old, current)) continue;

            Change change = old == null ? Change.ADDED : current == null ? Change.REMOVED : Change.CHANGED;
            changes.add(new Difference(position, change, old, current));
        }
        return new Result(before.size(), after.size(), changes);
    }

    private static void collect(QueryPlan.Node parent, String position, Map<String, Operator> operators) {
        var children = parent.children();
        for (int index = 0; index < children.size(); index++) {
            QueryPlan.Node node = children.get(index);
            String path = position.isEmpty() ? Integer.toString(index + 1) : position + "." + (index + 1);
            var attrs = node.attributes();
            String object = join(".", attrs.get("Object · Database"), attrs.get("Object · Schema"),
                    attrs.get("Object · Table"), attrs.get("Object · Index"));
            String predicate = join(" · ", attrs.get("Predicate"), attrs.get("SeekPredicates"));
            operators.put(path, new Operator(attrs.getOrDefault("PhysicalOp", node.title()), attrs.getOrDefault("LogicalOp", ""),
                    object, predicate, attrs.getOrDefault("EstimateRows", "")));
            collect(node, path, operators);
        }
    }

    private static String join(String separator, String... values) {
        return String.join(separator, java.util.Arrays.stream(values).filter(Objects::nonNull)
                .filter(value -> !value.isBlank()).toList());
    }
}
