import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationSandboxService;
import com.nexodb.model.DatabaseType;
import java.nio.file.Path;
import java.sql.DriverManager;

/** Generate real sandbox evidence for the MCP transport fixture. */
public final class CreateMigrationApproval {
    public static void main(String[] args) throws Exception {
        var artifact = Path.of(args[0]);
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:mcp-approval")) {
            var isolation = new MigrationSandboxService.IsolationEvidence("h2-memory", "scope-probe", "fixture-only", true, true);
            var evidence = MigrationSandboxService.run(DatabaseType.H2,
                    () -> new MigrationSandboxService.SandboxTarget(DatabaseType.H2, "test", "fixture-only", true, connection, isolation),
                    artifact, () -> false);
            MigrationApprovalService.write(artifact, evidence);
        }
    }
}
