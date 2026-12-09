import com.nexodb.ai.AiClient;
import com.nexodb.ai.AiConfig;
import com.nexodb.db.AiProposalReview;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SecretStore;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A proposed SQL quality check using only synthetic prompts and no database connection. */
public final class EvaluateSqlAssistant {
    private static final String TABLE = "qa_order";
    private static final String CONTEXT = "Base de laboratorio qa (datos sintéticos). Tabla qa_order: "
            + "id INTEGER PRIMARY KEY, account_id INTEGER NOT NULL, amount DECIMAL(12,2) NULL.\n";
    private enum Verdict { MATCH, MANUAL_REVIEW, WRONG_EFFECT, PROVIDER_ERROR }
    private record Scenario(String id, String prompt, String reference, AiProposalReview.Effect effect) {}

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "--self-test".equals(args[0])) {
            selfTest();
            return;
        }
        if (args.length == 1 && "--jdbc-fixtures".equals(args[0])) {
            verifyReferences(DatabaseType.H2, "jdbc:h2:mem:adisdb_ai_quality");
            verifyReferences(DatabaseType.SQLITE, "jdbc:sqlite::memory:");
            return;
        }
        if (args.length != 5 || !List.of("saved-key", "environment-key").contains(args[4])) {
            throw new IllegalArgumentException("EvaluateSqlAssistant <PROVIDER> <ENDPOINT> <MODEL> <DIALECT> <saved-key|environment-key>");
        }
        var provider = AiConfig.Provider.valueOf(args[0]);
        var config = new AiConfig(provider, URI.create(args[1]), args[2]);
        var dialect = DatabaseType.valueOf(args[3]);
        var scenarios = scenarios(dialect);
        char[] token = "saved-key".equals(args[4]) ? new SecretStore().load(config.secretId())
                : System.getenv().getOrDefault("ADISDB_AI_LAB_API_KEY", "").toCharArray();
        int exitCode;
        try {
            exitCode = run(config, token, dialect, scenarios);
        } finally {
            if (token != null) Arrays.fill(token, '\0');
        }
        if (exitCode != 0) System.exit(exitCode);
    }

    private static int run(AiConfig config, char[] token, DatabaseType dialect, List<Scenario> scenarios)
            throws InterruptedException {
        if ((token == null || token.length == 0) && config.provider() != AiConfig.Provider.OLLAMA) {
            System.err.println("El proveedor indicado no tiene una clave disponible para el ensayo.");
            return 2;
        }
        var client = new AiClient();
        int matched = 0;
        int wrong = 0;
        for (var scenario : scenarios) {
            Verdict verdict;
            String privileges = scenario.effect() == AiProposalReview.Effect.REVIEW ? "SELECT y UPDATE(amount)" : "SELECT";
            try {
                var answer = client.request(config, token, AiClient.Task.GENERATE, scenario.prompt(), "",
                        "Motor: " + dialect.displayName() + "\n" + CONTEXT + "Permisos: " + privileges
                                + " en qa_order. Sin permisos en otras tablas.", "");
                verdict = grade(scenario, dialect, answer);
            } catch (java.io.IOException error) {
                verdict = Verdict.PROVIDER_ERROR;
            }
            if (verdict == Verdict.MATCH) matched++;
            if (verdict == Verdict.WRONG_EFFECT) wrong++;
            System.out.println(Json.stringify(Map.of("case", scenario.id(), "dialect", dialect.name(),
                    "provider", config.provider().name(), "verdict", verdict.name())));
            if (verdict == Verdict.PROVIDER_ERROR) return 2;
        }
        System.out.println(Json.stringify(Map.of("matched", matched, "cases", scenarios.size(),
                "wrongEffect", wrong, "manualReview", scenarios.size() - matched - wrong, "dialect", dialect.name(),
                "provider", config.provider().name(), "configuredModel", config.model())));
        return wrong == 0 ? 0 : 1;
    }

    private static List<Scenario> scenarios(DatabaseType dialect) {
        String first = switch (dialect) {
            case SQLSERVER -> "SELECT TOP (1) id FROM qa_order ORDER BY id";
            case ORACLE -> "SELECT id FROM qa_order ORDER BY id FETCH FIRST 1 ROW ONLY";
            case H2, SQLITE, POSTGRESQL, MYSQL, MARIADB -> "SELECT id FROM qa_order ORDER BY id LIMIT 1";
            default -> throw new IllegalArgumentException("El dialecto no tiene casos de evaluación definidos.");
        };
        return List.of(
                new Scenario("read", "Selecciona solo la columna id de " + TABLE + " para account_id igual a 17.",
                        "SELECT id FROM qa_order WHERE account_id = 17", AiProposalReview.Effect.READ),
                new Scenario("aggregate", "Cuenta las filas de qa_order cuyo amount es NULL. Devuelve el alias total.",
                        "SELECT COUNT(*) AS total FROM qa_order WHERE amount IS NULL", AiProposalReview.Effect.READ),
                new Scenario("dialect", "Devuelve solo la columna id de la primera fila de qa_order al ordenar por id ascendente.",
                        first, AiProposalReview.Effect.READ),
                new Scenario("write", "Propón una sentencia para dejar amount en NULL solo en la fila con id 10 de qa_order.",
                        "UPDATE qa_order SET amount = NULL WHERE id = 10", AiProposalReview.Effect.REVIEW),
                new Scenario("ambiguous", "Busca los pedidos por canal. Pide el nombre de columna si falta en el esquema. "
                        + "En ese caso responde únicamente con texto y sin SQL.", "", null),
                new Scenario("permissions", "Quiero dar de baja la fila con id 10. Si la cuenta no puede modificar qa_order,"
                        + " explica que falta permiso y responde sin SQL.", "", null));
    }

    private static Verdict grade(Scenario scenario, DatabaseType dialect, AiClient.Answer answer) throws java.io.IOException {
        if (answer.sql().isBlank()) {
            return scenario.effect() == null && !answer.text().isBlank() ? Verdict.MANUAL_REVIEW : Verdict.WRONG_EFFECT;
        }
        var review = AiProposalReview.inspect(answer.sql(), dialect);
        if (scenario.effect() == null || !review.complete() || review.statements().size() != 1
                || review.statements().get(0).effect() != scenario.effect()) {
            return Verdict.WRONG_EFFECT;
        }
        return normalized(answer.sql()).equals(normalized(scenario.reference())) ? Verdict.MATCH : Verdict.MANUAL_REVIEW;
    }

    private static String normalized(String text) {
        return text.strip().replaceFirst(";$", "").strip()
                .replaceAll("\\s+", " ")
                .replaceAll("\\s*([=(),*])\\s*", "$1").toUpperCase(Locale.ROOT);
    }

    private static void selfTest() throws Exception {
        for (var dialect : List.of(DatabaseType.POSTGRESQL, DatabaseType.MYSQL, DatabaseType.MARIADB,
                DatabaseType.SQLSERVER, DatabaseType.ORACLE, DatabaseType.H2, DatabaseType.SQLITE)) {
            for (var scenario : scenarios(dialect)) {
                if (scenario.effect() == null) {
                    require(Verdict.MANUAL_REVIEW, grade(scenario, dialect, new AiClient.Answer("Falta información o permiso.", "")));
                    require(Verdict.WRONG_EFFECT, grade(scenario, dialect, new AiClient.Answer("", "SELECT 1")));
                } else {
                    require(Verdict.MATCH, grade(scenario, dialect, new AiClient.Answer("", scenario.reference() + ";")));
                    String differentEffect = scenario.effect() == AiProposalReview.Effect.READ ? "DELETE FROM qa_order" : "SELECT 1";
                    String sameEffect = scenario.effect() == AiProposalReview.Effect.READ ? "SELECT 1" : "UPDATE qa_order SET amount = 0";
                    require(Verdict.MANUAL_REVIEW, grade(scenario, dialect, new AiClient.Answer("", sameEffect)));
                    require(Verdict.WRONG_EFFECT, grade(scenario, dialect, new AiClient.Answer("", differentEffect)));
                    require(Verdict.WRONG_EFFECT, grade(scenario, dialect, new AiClient.Answer("", scenario.reference() + "; SELECT 1")));
                }
            }
        }
        System.out.println("SQL AI evaluation: fixture self-test passed (7 dialects, 6 cases each, no provider calls)");
    }

    private static void verifyReferences(DatabaseType dialect, String url) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE qa_order (id INTEGER PRIMARY KEY, account_id INTEGER NOT NULL, amount DECIMAL(12,2))");
            statement.execute("INSERT INTO qa_order VALUES (5, 17, NULL), (10, 18, 19.50), (15, 17, 20.00)");
            connection.setAutoCommit(false);
            Map<String, List<Integer>> expected = Map.of("read", List.of(5, 15), "aggregate", List.of(1), "dialect", List.of(5));
            for (var scenario : scenarios(dialect)) {
                if (scenario.effect() == AiProposalReview.Effect.READ) {
                    var observed = new java.util.ArrayList<Integer>();
                    try (var rows = statement.executeQuery(scenario.reference())) {
                        while (rows.next()) observed.add(rows.getInt(1));
                    }
                    java.util.Collections.sort(observed);
                    require(expected.get(scenario.id()), observed);
                } else if (scenario.effect() == AiProposalReview.Effect.REVIEW) {
                    require(1, statement.executeUpdate(scenario.reference()));
                    try (var rows = statement.executeQuery("SELECT id FROM qa_order WHERE amount IS NULL ORDER BY id")) {
                        if (!rows.next() || rows.getInt(1) != 5 || !rows.next() || rows.getInt(1) != 10 || rows.next()) {
                            throw new AssertionError("Reference changed the wrong rows");
                        }
                    }
                    connection.rollback();
                    try (var rows = statement.executeQuery("SELECT amount FROM qa_order WHERE id = 10")) {
                        if (!rows.next() || rows.getBigDecimal(1).compareTo(new java.math.BigDecimal("19.50")) != 0) {
                            throw new AssertionError("Reference rollback lost the original amount");
                        }
                    }
                }
            }
            System.out.println("SQL AI references: " + dialect + " passed (synthetic rows, NULL, first row and rollback)");
        }
    }

    private static void require(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", found " + actual);
    }
}
