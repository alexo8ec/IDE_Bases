package com.nexodb.tools;

import com.nexodb.db.DataComparison;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.MysqlRowSynchronization;
import com.nexodb.db.SqlTransferControl;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.util.AppVersion;
import com.nexodb.util.Json;
import com.nexodb.util.ProfileStore;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One-shot comparison and explicitly approved synchronization. */
final class ComparisonCli {
    static final String USAGE = "compare <recipe.json> [--html <report.html>] [--audit <new.jsonl>]"
            + " [--fail-on-difference | --preview-sync [--rows <1,3>] | --approve <token> [--rows <1,3>]]";

    private enum Status {
        MATCHED(0), COMPARED(0), NO_CHANGES(0), REVIEW_READY(0), APPLIED(0), ERROR(1), INVALID_ARGUMENTS(2),
        DIFFERENT(3), PARTIAL(4), REVIEW_REJECTED(5), RESULT_UNKNOWN(6), AUDIT_FAILED(7);

        final int code;
        Status(int code) { this.code = code; }
    }

    private record Options(Path recipe, Path html, Path audit, boolean strict, boolean preview,
                           String approval, List<Integer> rows) {
        boolean synchronization() { return preview || approval != null; }
    }

    private ComparisonCli() {}

    static int run(String[] args, PrintStream out, PrintStream err) {
        Options options;
        try {
            options = parse(args);
            if (samePath(options.recipe(), options.html()) || samePath(options.recipe(), options.audit())
                    || samePath(options.html(), options.audit())) {
                throw new IllegalArgumentException("Usa rutas distintas para la receta y los informes.");
            }
        } catch (IOException | IllegalArgumentException failure) {
            err.println("Uso: --cli " + USAGE);
            return Status.INVALID_ARGUMENTS.code;
        }

        var id = UUID.randomUUID().toString();
        var report = new LinkedHashMap<String, Object>();
        report.put("runId", id);
        Status status;
        try (var journal = options.audit() == null ? null : FileChannel.open(options.audit(),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            audit(journal, report, "STARTED", Map.of("command", options.preview() ? "PREVIEW" :
                    options.synchronization() ? "APPLY" : "COMPARE", "version", AppVersion.current()));
            try {
                status = samePath(options.html(), options.audit())
                        ? Status.INVALID_ARGUMENTS : execute(options, report, journal);
            } catch (MysqlRowSynchronization.ReviewChangedException failure) {
                status = Status.REVIEW_REJECTED;
            } catch (SQLException failure) {
                status = "08007".equals(failure.getSQLState()) ? Status.RESULT_UNKNOWN : Status.ERROR;
                if (failure.getSQLState() != null && failure.getSQLState().matches("[0-9A-Z]{5}"))
                    report.put("sqlState", failure.getSQLState());
                legacyError(options, err, failure);
            } catch (AuditException failure) {
                throw failure;
            } catch (Exception failure) {
                status = Status.ERROR;
                legacyError(options, err, failure);
            }
            audit(journal, report, "FINISHED", Map.of("outcome", status.name(), "exitCode", status.code));
        } catch (IOException failure) {
            status = Status.AUDIT_FAILED;
        }
        report.put("outcome", status.name());
        report.put("exitCode", status.code);
        if (!options.synchronization() && options.audit() == null && report.containsKey("comparison")
                && (status.code == 0 || status == Status.PARTIAL || status == Status.DIFFERENT)) {
            out.println(Json.stringify(report.get("comparison")));
        } else if (options.synchronization() || options.audit() != null || status != Status.ERROR) {
            out.println(Json.stringify(report));
        }
        return status.code;
    }

    private static void legacyError(Options options, PrintStream err, Exception failure) {
        if (!options.synchronization() && options.audit() == null)
            err.println("No se pudo comparar: " + Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()));
    }

    private static Status execute(Options options, Map<String, Object> report, FileChannel journal) throws Exception {
        var recipe = DataComparison.load(options.recipe());
        report.put("recipeSha256", SqlFiles.hash(recipe.text()));
        var profiles = new ProfileStore().load();
        var source = profiles.stream().filter(profile -> profile.id().equals(recipe.source().profile())).findFirst().orElseThrow();
        var target = profiles.stream().filter(profile -> profile.id().equals(recipe.target().profile())).findFirst().orElseThrow();
        var control = new SqlTransferControl();
        try (var left = open(source, "SOURCE", true); var right = open(target, "TARGET", true)) {
            var review = options.synchronization() ? DataComparison.review(recipe, left, right, control) : null;
            var result = review == null ? DataComparison.compare(recipe, left, right, control) : review.result();
            report.put("comparison", Json.object(result.report(false)));
            if (options.html() != null) result.writeHtml(recipe, options.html());
            if (result.partial()) {
                report.put("comparison", Json.object(result.report(!options.synchronization() && recipe.includeValues())));
                return Status.PARTIAL;
            }
            boolean different = result.missing() + result.changed() + result.additional() > 0;
            if (review == null) {
                report.put("comparison", Json.object(result.report(recipe.includeValues())));
                return different ? (options.strict() ? Status.DIFFERENT : Status.COMPARED) : Status.MATCHED;
            }
            boolean supported = MysqlRowSynchronization.supports(recipe, left, right);
            if (!supported || target.readOnly() || recipe.synchronization() != DataComparison.SynchronizationMode.REVIEWED_BATCH) {
                report.put("reason", "SYNC_REQUIRES_REVIEWED_TABLES");
                return Status.REVIEW_REJECTED;
            }
            if (result.missing() + result.changed() == 0) {
                if (options.preview()) return Status.NO_CHANGES;
                report.put("reason", "REVIEW_CHANGED");
                return Status.REVIEW_REJECTED;
            }
            var plan = review.synchronization();
            if (plan == null || plan.total() != plan.changes().size()) {
                report.put("reason", "NO_COMPLETE_WRITABLE_PLAN");
                return Status.REVIEW_REJECTED;
            }
            var order = plan.reviewOrder();
            var rows = options.rows().isEmpty() ? java.util.stream.IntStream.rangeClosed(1, order.size()).boxed().toList()
                    : options.rows();
            if (rows.get(rows.size() - 1) > order.size()) {
                report.put("reason", "ROW_OUTSIDE_REVIEW");
                return options.preview() ? Status.INVALID_ARGUMENTS : Status.REVIEW_REJECTED;
            }
            var selected = rows.stream().map(row -> order.get(row - 1)).toList();
            report.put("target", plan.target());
            report.put("account", plan.account());
            report.put("selection", rows);
            report.put("changes", describe(plan, order, false));
            String prefix = options.preview() ? UUID.randomUUID().toString().replace("-", "") : options.approval().substring(0, 32);
            String context = Json.stringify(List.of("adisdb-cli-sync-1", AppVersion.current(), prefix,
                    profileContext(source), profileContext(target)));
            String approval = prefix + "." + plan.approvalDigest(rows, context);
            if (options.preview()) {
                report.put("approval", approval);
                if (recipe.includeValues()) report.put("values", describe(plan, order, true));
                return Status.REVIEW_READY;
            }
            if (!MessageDigest.isEqual(approval.getBytes(StandardCharsets.US_ASCII),
                    options.approval().getBytes(StandardCharsets.US_ASCII))) {
                report.put("reason", "REVIEW_CHANGED");
                return Status.REVIEW_REJECTED;
            }
            try (var writer = open(target, "TARGET", false)) {
                audit(journal, report, "APPROVED", Map.of());
                var written = MysqlRowSynchronization.apply(plan, selected, left, writer, control);
                report.put("written", Map.of("inserted", written.inserted(), "updated", written.updated()));
                return Status.APPLIED;
            }
        }
    }

    private static List<Map<String, Object>> describe(MysqlRowSynchronization.Plan plan, List<Integer> order,
                                                      boolean includeValues) {
        var changes = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < order.size(); i++) {
            var change = plan.changes().get(order.get(i));
            var row = new LinkedHashMap<String, Object>();
            row.put("row", i + 1);
            row.put("operation", change.operation().name());
            row.put("columns", change.fields().stream().map(MysqlRowSynchronization.Field::column).toList());
            if (includeValues) {
                row.put("key", change.key());
                row.put("fields", change.fields().stream().map(field -> Map.of("column", field.column(),
                        "before", field.before(), "after", field.after())).toList());
            }
            changes.add(row);
        }
        return changes;
    }

    private static List<Object> profileContext(ConnectionProfile profile) {
        return List.of(profile.type().name(), profile.host(), profile.port(), profile.database(), profile.username(),
                profile.jdbcUrl(), profile.driverClass(), profile.driverJar(), profile.authenticationMode().name(),
                profile.ssh().toString());
    }

    private static JdbcSession open(ConnectionProfile profile, String side, boolean readOnly) throws Exception {
        char[] password = System.getenv().getOrDefault("ADISDB_COMPARE_" + side + "_PASSWORD", "").toCharArray();
        char[] ssh = System.getenv().getOrDefault("ADISDB_COMPARE_" + side + "_SSH_SECRET", "").toCharArray();
        try {
            return JdbcSession.open(readOnly ? DataComparison.readOnly(profile) : profile, password, ssh, ignored -> {});
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(ssh, '\0');
        }
    }

    private static final class AuditException extends IOException {
        AuditException(IOException cause) { super(cause); }
    }

    private static void audit(FileChannel journal, Map<String, Object> report, String event, Map<String, Object> extras)
            throws AuditException {
        if (journal == null) return;
        var fields = new LinkedHashMap<>(report);
        fields.remove("approval");
        fields.remove("values");
        if (fields.get("comparison") instanceof Map<?, ?> comparison) {
            var summary = new LinkedHashMap<>(comparison);
            summary.remove("details");
            fields.put("comparison", summary);
        }
        fields.put("event", event);
        fields.put("time", Instant.now().toString());
        fields.putAll(extras);
        var bytes = StandardCharsets.UTF_8.encode(Json.stringify(fields) + "\n");
        try {
            while (bytes.hasRemaining()) journal.write(bytes);
            journal.force(true);
        } catch (IOException failure) {
            throw new AuditException(failure);
        }
    }

    private static Options parse(String[] args) {
        if (args.length < 2 || args[1].isBlank()) throw new IllegalArgumentException();
        Path html = null, audit = null;
        String approval = null;
        boolean strict = false, preview = false;
        List<Integer> rows = List.of();
        var seen = new HashSet<String>();
        for (int i = 2; i < args.length; i++) {
            var option = args[i];
            if (!seen.add(option)) throw new IllegalArgumentException();
            switch (option) {
                case "--fail-on-difference" -> strict = true;
                case "--preview-sync" -> preview = true;
                case "--html" -> html = Path.of(argument(args, ++i));
                case "--audit" -> audit = Path.of(argument(args, ++i));
                case "--approve" -> {
                    approval = argument(args, ++i);
                    if (!approval.matches("[a-f0-9]{32}\\.[a-f0-9]{64}")) throw new IllegalArgumentException();
                }
                case "--rows" -> {
                    String selection = argument(args, ++i);
                    if (selection.length() > 800 || !selection.matches("[1-9][0-9]{0,2}(,[1-9][0-9]{0,2})*"))
                        throw new IllegalArgumentException();
                    rows = Arrays.stream(selection.split(",")).map(Integer::valueOf).sorted().toList();
                    if (rows.get(rows.size() - 1) > 200 || new HashSet<>(rows).size() != rows.size())
                        throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
        }
        boolean synchronization = preview || approval != null;
        if ((preview && approval != null) || (approval != null && audit == null)
                || (strict && synchronization) || (!rows.isEmpty() && !synchronization)) {
            throw new IllegalArgumentException();
        }
        return new Options(Path.of(args[1]), html, audit, strict, preview, approval, rows);
    }

    private static String argument(String[] args, int index) {
        if (index >= args.length || args[index].isBlank() || args[index].startsWith("--"))
            throw new IllegalArgumentException();
        return args[index];
    }

    private static boolean samePath(Path left, Path right) throws IOException {
        if (left == null || right == null) return false;
        return left.toAbsolutePath().normalize().equals(right.toAbsolutePath().normalize())
                || (Files.exists(left) && Files.exists(right) && Files.isSameFile(left, right));
    }
}
