package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/** Built-in laboratory providers. H2 is intentionally limited to H2 artifacts. */
public final class SandboxProviders {
    private SandboxProviders() {}

    public static MigrationSandboxService.SandboxFactory h2InMemory(String targetId) {
        String identity = targetId == null || targetId.isBlank() ? "h2-lab" : targetId.trim();
        return () -> {
            String runId = "h2-" + Instant.now().toEpochMilli() + "-" + UUID.randomUUID();
            File driver = h2Driver();
            String database = "mem:adisdb_sandbox_" + UUID.randomUUID().toString().replace('-', '_') + ";DB_CLOSE_DELAY=-1";
            ConnectionProfile profile = new ConnectionProfile(
                    "sandbox-" + runId, "AdisDB H2 sandbox " + runId, DatabaseType.H2, "", 0,
                    database, "sa", "jdbc:h2:" + database, "org.h2.Driver", driver.getAbsolutePath(),
                    AuthenticationMode.DATABASE, SshConfig.disabled(), false);
            JdbcSession session = null;
            try {
                session = JdbcSession.open(profile, new char[0]);
                return new MigrationSandboxService.SandboxTarget(
                        DatabaseType.H2, "TESTING", identity, true, session.connection(),
                        new MigrationSandboxService.IsolationEvidence("H2 in-memory", runId, identity, true, true), session);
            } catch (Exception error) {
                if (session != null) try { session.close(); } catch (Exception ignored) {}
                throw error;
            }
        };
    }

    public static boolean isAvailable(DatabaseType type) {
        if (type != DatabaseType.H2) return false;
        try { return h2Driver(false) != null; } catch (Exception ignored) { return false; }
    }

    private static File h2Driver() throws Exception {
        File driver = h2Driver(false);
        return driver != null ? driver : DriverDownloadService.ensureDownloaded(DatabaseType.H2, null);
    }

    private static File h2Driver(boolean download) throws Exception {
        String override = System.getProperty("adisdb.h2.driver", "").trim();
        if (!override.isBlank() && Files.isRegularFile(Path.of(override))) return Path.of(override).toFile();
        Path local = Path.of("build", "h2-test.jar");
        if (Files.isRegularFile(local)) return local.toAbsolutePath().toFile();
        return DriverDownloadService.findDownloadedDriver(DatabaseType.H2);
    }
}
