package com.nexodb.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Explicit policy for cross-engine transfers.  The policy is deliberately independent of
 * Swing and JDBC so the same decision can be reused by the table-copy dialog, CLI and MCP.
 */
public final class TransferCompatibilityPolicy {
    public enum Mode {
        STRICT("Estricta"),
        COMPATIBLE("Compatible"),
        BEST_EFFORT("Mejor esfuerzo");

        private final String label;
        Mode(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    public enum Action { PRESERVE, TRANSLATE, OMIT, REJECT }

    public record Decision(String column, String original, String translated, Action action, String detail) {
        public Decision {
            column = Objects.toString(column, "").trim();
            original = Objects.toString(original, "").trim();
            translated = Objects.toString(translated, "").trim();
            detail = Objects.toString(detail, "").trim();
        }
        public boolean safe() { return action != Action.REJECT; }
    }

    public record Report(Mode mode, List<Decision> decisions) {
        public Report {
            mode = Objects.requireNonNull(mode, "mode");
            decisions = List.copyOf(decisions == null ? List.of() : decisions);
        }
        public boolean accepted() { return decisions.stream().noneMatch(d -> d.action() == Action.REJECT); }
        public List<Decision> omitted() { return decisions.stream().filter(d -> d.action() == Action.OMIT).toList(); }
        public List<Decision> translated() { return decisions.stream().filter(d -> d.action() == Action.TRANSLATE).toList(); }
    }

    private TransferCompatibilityPolicy() {}

    /** Evaluates one default expression without silently deleting it. */
    public static Decision defaultDecision(Mode mode, String column, String original, String translated) {
        Objects.requireNonNull(mode, "mode");
        String source = Objects.toString(original, "").trim();
        String target = Objects.toString(translated, "").trim();
        if (source.isBlank()) return new Decision(column, source, target, Action.PRESERVE, "Sin valor predeterminado.");
        if (!target.isBlank()) {
            boolean changed = !source.equalsIgnoreCase(target);
            return new Decision(column, source, target, changed ? Action.TRANSLATE : Action.PRESERVE,
                    changed ? "La expresión se tradujo al dialecto de destino." : "La expresión es portable.");
        }
        if (mode == Mode.STRICT) {
            return new Decision(column, source, "", Action.REJECT,
                    "El destino no ofrece una equivalencia segura para este valor predeterminado.");
        }
        return new Decision(column, source, "", Action.OMIT,
                mode == Mode.BEST_EFFORT
                        ? "Se omitió por modo mejor esfuerzo; la copia no es exacta."
                        : "Se omitió porque el destino no ofrece una equivalencia segura.");
    }

    public static Report defaults(Mode mode, List<Decision> decisions) {
        return new Report(mode, new ArrayList<>(decisions == null ? List.of() : decisions));
    }
}
