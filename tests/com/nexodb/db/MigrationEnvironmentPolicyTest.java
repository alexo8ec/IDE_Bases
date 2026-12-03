package com.nexodb.db;

/** Contract tests for environment-specific promotion gates. */
public final class MigrationEnvironmentPolicyTest {
    public static void main(String[] args) {
        require(MigrationEnvironmentPolicy.isEnvironment("Producción"), "Accented production must normalize");
        require(MigrationEnvironmentPolicy.rule("produccion").requiresTypedConfirmation(), "Production needs typed confirmation");
        require(MigrationEnvironmentPolicy.rule("produccion").requiresAllProtectedApprovals(), "Production needs protected approvals");
        require(!MigrationEnvironmentPolicy.rule("staging").requiresTypedConfirmation(), "Staging must not ask for production phrase");
        var blocked = MigrationEnvironmentPolicy.evaluate("produccion", null, 1, 1, true, "PRODUCCION");
        require(!blocked.allowed() && blocked.summary().contains("abierta"), "Closed destination must block promotion");
        var missingApproval = MigrationEnvironmentPolicy.evaluate("produccion", null, 2, 1, true, "PRODUCCION");
        require(missingApproval.blockers().stream().anyMatch(item -> item.contains("aprobación")), "Production approval gate missing");
        require(MigrationEnvironmentPolicy.evaluate("staging", null, 1, 0, true, "").blockers().size() >= 1,
                "Staging still requires an open destination");
        System.out.println("MigrationEnvironmentPolicyTest: OK (environment gates and safe defaults)");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
