package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;

/** Verifies that the GUI provider opens a separate H2 target and closes its owner. */
public final class SandboxProvidersTest {
    public static void main(String[] args) throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-provider-artifact-");
        String previous = System.getProperty("adisdb.h2.driver");
        try {
            System.setProperty("adisdb.h2.driver", Path.of("build", "h2-test.jar").toAbsolutePath().toString());
            Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE laboratorio(id INT PRIMARY KEY);\n");
            Files.writeString(artifact.resolve("verify.sql"),
                    "SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='LABORATORIO';\n");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE laboratorio;\n");
            var evidence = MigrationSandboxService.run(DatabaseType.H2,
                    SandboxProviders.h2InMemory("provider-test"), artifact, () -> false);
            equal(true, evidence.success());
            equal(true, evidence.isolationProvider().contains("H2"));
            equal(true, evidence.assertions().get(0).passed());
        } finally {
            if (previous == null) System.clearProperty("adisdb.h2.driver");
            else System.setProperty("adisdb.h2.driver", previous);
            try (var files = Files.walk(artifact)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println("SandboxProvidersTest: OK (proveedor H2 aislado para la interfaz)");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
