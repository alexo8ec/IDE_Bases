package com.nexodb.tools;

/** Verifies WinGet's localized and English "already installed" responses. */
public final class GitHubCliMessageTest {
    public static void main(String[] args) {
        if (!SqlProjectService.alreadyInstalledMessage("No hay versiones más recientes del paquete disponibles en las fuentes configuradas."))
            throw new AssertionError("No reconoció la respuesta localizada de WinGet");
        if (!SqlProjectService.alreadyInstalledMessage("No newer package versions are available from configured sources."))
            throw new AssertionError("No reconoció la respuesta inglesa de WinGet");
        if (SqlProjectService.alreadyInstalledMessage("Installation failed: package not found"))
            throw new AssertionError("Clasificó un error real como instalación existente");
        System.out.println("GitHubCliMessageTest: OK (WinGet localizado y en inglés)");
    }
}
