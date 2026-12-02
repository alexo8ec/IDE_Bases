package com.nexodb.update;

import com.nexodb.util.AppVersion;
import java.util.List;

/** Verifies the release history parser and the changelog embedded in the package. */
public final class VersionHistoryTest {
    public static void main(String[] args) {
        List<VersionHistory.Entry> parsed = VersionHistory.parse("# Changelog\n\n## 1.2.0 — Prueba\n\n- Primera mejora\n- Segunda mejora\n\n## 1.1.0\n- Corrección");
        check(parsed.size() == 2, "se esperaban dos versiones");
        check(parsed.get(0).heading().equals("1.2.0 — Prueba"), "título de versión incorrecto");
        check(parsed.get(0).changes().size() == 2, "no se conservaron las novedades");
        List<VersionHistory.Entry> shipped = VersionHistory.load();
        check(!shipped.isEmpty(), "el changelog no está incluido en el paquete");
        check(shipped.get(0).version().equals(AppVersion.current()), "la primera versión no coincide con VERSION");
        System.out.println("VersionHistoryTest: OK (historial embebido y parser de novedades)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
