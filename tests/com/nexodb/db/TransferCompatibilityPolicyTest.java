package com.nexodb.db;

/** Regression coverage for explicit transfer policies and default decisions. */
public final class TransferCompatibilityPolicyTest {
    public static void main(String[] args) {
        var translated = TransferCompatibilityPolicy.defaultDecision(
                TransferCompatibilityPolicy.Mode.COMPATIBLE, "created_at", "CURRENT_TIMESTAMP()", "CURRENT_TIMESTAMP");
        check(translated.action() == TransferCompatibilityPolicy.Action.TRANSLATE, "la traducción debe quedar registrada");
        check(translated.safe(), "una traducción segura no debe bloquear");

        var omitted = TransferCompatibilityPolicy.defaultDecision(
                TransferCompatibilityPolicy.Mode.COMPATIBLE, "updated_at", "CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP", "");
        check(omitted.action() == TransferCompatibilityPolicy.Action.OMIT, "compatible debe omitir solo el default no portable");
        check(omitted.original().contains("ON UPDATE"), "el informe debe conservar la expresión original");

        var strict = TransferCompatibilityPolicy.defaultDecision(
                TransferCompatibilityPolicy.Mode.STRICT, "updated_at", "CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP", "");
        check(strict.action() == TransferCompatibilityPolicy.Action.REJECT, "estricto debe rechazar la pérdida de semántica");
        check(!strict.safe(), "estricto no debe aceptar una omisión silenciosa");

        var best = TransferCompatibilityPolicy.defaultDecision(
                TransferCompatibilityPolicy.Mode.BEST_EFFORT, "updated_at", "CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP", "");
        check(best.action() == TransferCompatibilityPolicy.Action.OMIT && best.detail().contains("mejor esfuerzo"),
                "mejor esfuerzo debe informar la pérdida");
        System.out.println("TransferCompatibilityPolicyTest: OK (STRICT, COMPATIBLE y BEST_EFFORT)");
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
