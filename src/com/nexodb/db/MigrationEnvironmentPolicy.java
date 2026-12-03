package com.nexodb.db;

import java.text.Normalizer;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * Reglas de seguridad aplicadas justo antes de una promoción DevOps.
 *
 * <p>La política no intenta adivinar privilegios del servidor ni ejecuta una
 * escritura de prueba. Solo valida el estado observable de la sesión, el
 * vínculo persistente del ambiente y las confirmaciones explícitas.</p>
 */
public final class MigrationEnvironmentPolicy {
    public static final String LABORATORIO = "laboratorio";
    public static final String STAGING = "staging";
    public static final String PRODUCCION = "produccion";

    public record Rule(String environment, String label, boolean requiresTypedConfirmation,
                       boolean requiresAllProtectedApprovals, String confirmationPhrase) {}

    public record Evaluation(boolean allowed, List<String> blockers, List<String> warnings) {
        public Evaluation {
            blockers = List.copyOf(blockers == null ? List.of() : blockers);
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
        }

        public String summary() {
            if (allowed) return "Política del ambiente verificada.";
            return String.join(" ", blockers);
        }
    }

    private MigrationEnvironmentPolicy() {}

    public static Rule rule(String environment) {
        String value = normalize(environment);
        return switch (value) {
            case LABORATORIO -> new Rule(LABORATORIO, "Laboratorio", false, false, "");
            case PRODUCCION -> new Rule(PRODUCCION, "Producción", true, true, "PRODUCCION");
            default -> new Rule(STAGING, "Staging", false, false, "");
        };
    }

    public static Evaluation evaluate(String environment, JdbcSession target, int pending,
                                      int protectedApprovals, boolean confirmed,
                                      String typedConfirmation) {
        Rule rule = rule(environment);
        java.util.ArrayList<String> blockers = new java.util.ArrayList<>();
        java.util.ArrayList<String> warnings = new java.util.ArrayList<>();
        if (!isEnvironment(environment)) blockers.add("Selecciona un ambiente válido.");
        if (target == null || !target.isOpen()) {
            blockers.add("La conexión destino debe estar abierta.");
        } else {
            if (target.profile().readOnly()) blockers.add("El perfil destino está configurado como solo lectura.");
            try {
                if (target.getReadOnly()) blockers.add("La sesión destino está en modo solo lectura.");
            } catch (SQLException error) {
                blockers.add("No se pudo verificar el modo de escritura del destino.");
            }
        }
        if (pending <= 0) blockers.add("No hay migraciones pendientes para aplicar.");
        if (rule.requiresAllProtectedApprovals() && protectedApprovals < pending) {
            blockers.add("Producción exige aprobación de sandbox para cada migración pendiente.");
        }
        if (!confirmed) blockers.add("Confirma explícitamente el ambiente y la revisión del SQL.");
        if (rule.requiresTypedConfirmation() && !rule.confirmationPhrase().equals(normalizePhrase(typedConfirmation))) {
            blockers.add("Escribe PRODUCCION para confirmar una promoción a producción.");
        }
        if (target != null && target.isOpen() && !target.profile().readOnly()) {
            warnings.add("Los privilegios efectivos siguen dependiendo del servidor y pueden rechazar el SQL.");
        }
        return new Evaluation(blockers.isEmpty(), blockers, warnings);
    }

    public static boolean isEnvironment(String environment) {
        String value = normalize(environment);
        return LABORATORIO.equals(value) || STAGING.equals(value) || PRODUCCION.equals(value);
    }

    public static String normalize(String environment) {
        String value = environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT);
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }

    private static String normalizePhrase(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
