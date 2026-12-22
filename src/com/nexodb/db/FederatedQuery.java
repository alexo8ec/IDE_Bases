package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlText;
import java.io.IOException;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import static com.nexodb.util.I18n.tr;

/** Runs independent SELECT branches and combines their rows by ordinal, as UNION ALL does. */
public final class FederatedQuery {
    public static final int MAX_PAGE_SIZE = 10_000;
    public record Branch(JdbcSession session, String sql, String database) {}
    public record Plan(List<Branch> branches) {
        public Plan { branches = List.copyOf(branches); }
        public String sources() {
            return String.join(" · ", branches.stream().map(branch -> branch.session().profile().name()).distinct().toList());
        }
    }
    private record Reference(int start, int end, boolean explicit, List<QueryEditSupport.Token> names) {}
    private record Replacement(int start, int end, String text) {}
    public record RowSource(Branch branch, QueryEditSupport.Target target, List<Object> original,
                            JdbcDatabaseContext.Namespace namespace) {
        public boolean editable() {
            return target != null && !target.keys().isEmpty() && !branch.session().profile().readOnly()
                    && branch.session().isOpen() && target.keys().stream().allMatch(key -> original.get(key) != null);
        }
    }
    public record Page(QueryResult result, List<RowSource> sources, long total) {
        public Page { sources = List.copyOf(sources); }
    }

    private FederatedQuery() {}

    /** @connection.schema.table is unambiguous; MySQL also accepts connection.database.table. */
    public static Optional<Plan> plan(String sql, JdbcSession active, String activeDatabase,
                                      List<JdbcSession> sessions) throws IOException {
        var tokens = QueryEditSupport.tokenize(sql);
        boolean mysql = mysql(active.profile().type());
        if (references(tokens).stream().noneMatch(ref -> routed(ref, mysql, sessions))) return Optional.empty();
        if (sql.contains("/*!") || sql.contains("/*M!") || sql.contains("/*m!"))
            throw invalid("Las consultas entre conexiones no admiten comentarios ejecutables.");

        List<String> parts = split(sql, tokens);
        List<Branch> branches = new ArrayList<>();
        for (String part : parts) {
            var partTokens = QueryEditSupport.tokenize(part);
            if (partTokens.isEmpty() || !partTokens.get(0).keyword("SELECT"))
                throw invalid("Cada parte de una consulta entre conexiones debe comenzar con SELECT.");
            JdbcSession origin = null;
            var replacements = new ArrayList<Replacement>();
            for (Reference ref : references(partTokens)) {
                if (!routed(ref, mysql, sessions)) {
                    if (mysql && ref.names().size() > 2)
                        throw invalid("Conexión no encontrada. Abre la conexión o usa @nombre antes de la base.");
                    continue;
                }
                JdbcSession source = find(ref.names().get(0).value(), sessions);
                if (origin != null && origin != source)
                    throw invalid("Usa UNION ALL para combinar conexiones distintas. Cada SELECT debe usar una sola conexión.");
                origin = source;
                var names = ref.names().subList(1, ref.names().size());
                DatabaseType dialect = source.profile().type();
                if (names.size() < 2 || names.size() > (dialect == DatabaseType.SQLSERVER ? 3 : 2))
                    throw invalid("Indica conexión, base o esquema y tabla. SQL Server admite también base y esquema.");
                String qualified = String.join(".", names.stream().map(name ->
                        name.identifier() ? JdbcDatabaseContext.quote(name.value(), dialect) : name.value()).toList());
                replacements.add(new Replacement(ref.start(), ref.end(), qualified));
            }
            if (origin == null) origin = active;
            var rewritten = new StringBuilder(part);
            for (int i = replacements.size() - 1; i >= 0; i--) {
                var replacement = replacements.get(i);
                rewritten.replace(replacement.start(), replacement.end(), replacement.text());
            }
            String query = rewritten.toString();
            DatabaseType dialect = origin.profile().type();
            if (!SqlExecutionPolicy.readOnly(query) || SqlExecutionPolicy.referencesSessionVariables(query)
                    || SqlText.executionStatements(query, dialect).size() != 1)
                throw invalid("Las consultas entre conexiones admiten únicamente SELECT independientes de la sesión.");
            if (parts.size() > 1 && hasGlobalClause(partTokens))
                throw invalid("Para ordenar o limitar toda la unión, usa los controles del resultado. UNION ALL entre conexiones no admite ORDER BY, LIMIT, OFFSET o FETCH globales.");
            branches.add(new Branch(origin, query, origin == active ? activeDatabase : ""));
        }
        return Optional.of(new Plan(branches));
    }

    private static boolean mysql(DatabaseType type) {
        return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
    }

    private static boolean routed(Reference ref, boolean mysql, List<JdbcSession> sessions) {
        return ref.names().size() >= 3 && (ref.explicit() || mysql && sessions.stream()
                .anyMatch(session -> session.profile().name().equalsIgnoreCase(ref.names().get(0).value())));
    }

    private static JdbcSession find(String name, List<JdbcSession> sessions) {
        var matches = sessions.stream().filter(session -> session.profile().name().equalsIgnoreCase(name)).toList();
        if (matches.size() != 1 || !matches.get(0).isOpen())
            throw invalid(tr("Abre una conexión con nombre único: %s", name));
        var source = matches.get(0);
        if (!source.supportsReadOnlySibling())
            throw invalid(tr("La conexión no admite una lectura aislada: %s", name));
        return source;
    }

    private static List<Reference> references(List<QueryEditSupport.Token> tokens) {
        List<Reference> result = new ArrayList<>();
        var from = new ArrayList<Boolean>();
        from.add(false);
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) { from.add(false); continue; }
            if (token.keyword(")")) { if (from.size() > 1) from.remove(from.size() - 1); continue; }
            int depth = from.size() - 1;
            if (token.keyword("SELECT") || token.keyword("WHERE") || token.keyword("GROUP") || token.keyword("HAVING")
                    || token.keyword("ORDER") || token.keyword("UNION") || token.keyword("LIMIT")
                    || token.keyword("OFFSET") || token.keyword("FETCH")) from.set(depth, false);
            if (token.keyword("FROM")) from.set(depth, true);
            if (!token.keyword("FROM") && !token.keyword("JOIN") && !(from.get(depth) && token.keyword(","))) continue;
            int start = i + 1;
            boolean explicit = tokens.get(start).keyword("@");
            int name = explicit ? start + 1 : start;
            if (name >= tokens.size() || !tokens.get(name).name()) continue;
            List<QueryEditSupport.Token> names = new ArrayList<>();
            names.add(tokens.get(name));
            int end = name;
            while (end + 2 < tokens.size() && tokens.get(end + 1).keyword(".") && tokens.get(end + 2).name()) {
                end += 2;
                names.add(tokens.get(end));
            }
            if (explicit || names.size() >= 3)
                result.add(new Reference(tokens.get(start).start(), tokens.get(end).end(), explicit, names));
        }
        return result;
    }

    private static List<String> split(String sql, List<QueryEditSupport.Token> tokens) {
        List<String> parts = new ArrayList<>();
        int start = 0, depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            else if (token.keyword(")")) depth--;
            else if (depth == 0 && token.keyword("UNION")) {
                if (i + 1 == tokens.size() || !tokens.get(i + 1).keyword("ALL"))
                    throw invalid("Entre conexiones se admite UNION ALL.");
                parts.add(sql.substring(start, token.start()).strip());
                start = tokens.get(++i).end();
            }
        }
        if (depth != 0) throw invalid("Revisa los paréntesis de la consulta entre conexiones.");
        parts.add(sql.substring(start).strip());
        return parts;
    }

    private static boolean hasGlobalClause(List<QueryEditSupport.Token> tokens) {
        int depth = 0;
        for (var token : tokens) {
            if (token.keyword("(")) depth++;
            else if (token.keyword(")")) depth--;
            else if (depth == 0 && (token.keyword("ORDER") || token.keyword("LIMIT")
                    || token.keyword("OFFSET") || token.keyword("FETCH") || token.keyword("INTERSECT") || token.keyword("EXCEPT")))
                return true;
        }
        return false;
    }

    /** A bounded page over the concatenation of independent server results. */
    public static final class Pager {
        private final Plan plan;
        private final long[] counts;
        private final String[] queries;

        public Pager(Plan plan) {
            this.plan = plan;
            counts = new long[plan.branches().size()];
            queries = new String[counts.length];
            reset();
        }
        public String sources() { return plan.sources(); }
        public boolean available() { return plan.branches().stream().allMatch(branch -> branch.session().isOpen()); }
        public synchronized void reset() {
            Arrays.fill(counts, -1);
            Arrays.fill(queries, null);
        }

        public synchronized long count(JdbcSession.QueryCancellation cancellation) throws Exception {
            for (int i = 0; i < counts.length; i++) {
                check(cancellation);
                Branch branch = plan.branches().get(i);
                try (JdbcSession reader = reader(branch)) {
                    counts[i] = reader.countFederatedRows(query(i), cancellation);
                } catch (SQLException error) { throw sourceError(branch, error); }
            }
            return total();
        }

        /** Replays every branch once. The grid's page size, count cache and offset never limit an export. */
        public long stream(JdbcSession.ResultStream stream, JdbcSession.QueryCancellation cancellation,
                           java.util.function.LongConsumer progress) throws Exception {
            String[] exportQueries;
            synchronized (this) {
                exportQueries = new String[counts.length];
                for (int i = 0; i < counts.length; i++) exportQueries[i] = query(i);
            }
            JdbcSession.ResultStream combined = new JdbcSession.ResultStream() {
                private int width = -1;
                public void start(List<String> columns, List<Integer> types) throws Exception {
                    if (width < 0) {
                        width = columns.size();
                        stream.start(columns, types);
                    } else if (width != columns.size()) {
                        throw new SQLException(tr("UNION ALL requiere el mismo número de columnas en todas las conexiones."));
                    }
                }
                public void row(List<Object> values) throws Exception { stream.row(values); }
            };
            long total = 0;
            for (int i = 0; i < exportQueries.length; i++) {
                check(cancellation);
                Branch branch = plan.branches().get(i);
                final long previous = total;
                long rows;
                try (JdbcSession reader = reader(branch)) {
                    rows = reader.streamResult(exportQueries[i], List.of(), Long.MAX_VALUE, combined,
                            count -> progress.accept(Math.addExact(previous, count)), cancellation);
                } catch (SQLException error) { throw sourceError(branch, error); }
                total = Math.addExact(total, rows);
            }
            check(cancellation);
            return total;
        }

        public synchronized Page page(long offset, int size, JdbcSession.QueryCancellation cancellation,
                                      Consumer<Branch> progress) throws Exception {
            if (offset < 0 || size < 1 || size > MAX_PAGE_SIZE) throw new IllegalArgumentException("Invalid page");
            long started = System.nanoTime(), skip = offset;
            List<String> columns = null;
            List<Integer> types = null;
            List<List<Object>> rows = new ArrayList<>();
            List<RowSource> origins = new ArrayList<>();
            boolean more = false;
            for (int i = 0; i < counts.length; i++) {
                check(cancellation);
                Branch branch = plan.branches().get(i);
                progress.accept(branch);
                try (JdbcSession reader = reader(branch)) {
                    boolean skipped = counts[i] >= 0 && skip > 0 && skip >= counts[i];
                    long localOffset = skipped ? 0 : skip;
                    int request = skipped ? 1 : Math.max(1, size - rows.size());
                    QueryResult result = reader.executeFederatedPage(query(i), request, localOffset, cancellation);
                    if (queries[i] == null) {
                        queries[i] = orderedQuery(branch, result);
                        if (!queries[i].equals(branch.sql())) result = reader.executeFederatedPage(queries[i], request, localOffset, cancellation);
                    }
                    if (columns == null) {
                        columns = result.columns();
                        types = new ArrayList<>(result.jdbcTypes());
                    } else if (columns.size() != result.columns().size()) {
                        throw new SQLException(tr("UNION ALL requiere el mismo número de columnas en todas las conexiones."));
                    } else {
                        for (int c = 0; c < types.size(); c++) {
                            int next = result.jdbcTypes().get(c);
                            if (types.get(c) == Types.NULL) types.set(c, next);
                            else if (next != Types.NULL && next != types.get(c)) types.set(c, Types.OTHER);
                        }
                    }
                    if (skipped) {
                        skip -= counts[i];
                        continue;
                    }
                    if (localOffset > 0 && result.rows().isEmpty()) {
                        counts[i] = reader.countFederatedRows(query(i), cancellation);
                        if (localOffset < counts[i])
                            throw new SQLException("Cambió el resultado durante la lectura. Pulsa Recargar.");
                        skip -= counts[i];
                        continue;
                    }
                    skip = 0;
                    if (!result.truncated()) counts[i] = localOffset + result.rows().size();
                    else if (counts[i] >= 0 && counts[i] <= localOffset + result.rows().size()) counts[i] = -1;
                    var target = result.editing() == null ? null : result.editing().target();
                    var namespace = JdbcDatabaseContext.Namespace.capture(reader.connection());
                    int take = Math.min(size - rows.size(), result.rows().size());
                    for (int row = 0; row < take; row++) {
                        List<Object> values = result.rows().get(row);
                        rows.add(values);
                        origins.add(new RowSource(branch, target, values, namespace));
                    }
                    more |= result.truncated() || take < result.rows().size();
                } catch (SQLException error) { throw sourceError(branch, error); }
            }
            check(cancellation);
            var result = new QueryResult(columns, List.copyOf(rows), -1, (System.nanoTime() - started) / 1_000_000,
                    more, null, List.of(), types);
            return new Page(result, origins, total());
        }

        private String query(int index) { return queries[index] == null ? plan.branches().get(index).sql() : queries[index]; }
        private long total() {
            long sum = 0;
            for (long count : counts) {
                if (count < 0) return -1;
                sum = Math.addExact(sum, count);
            }
            return sum;
        }
        private static String orderedQuery(Branch branch, QueryResult result) throws IOException {
            var target = result.editing() == null ? null : result.editing().target();
            if (target == null || !QueryPaging.cheapCount(branch.sql())
                    || QueryPaging.order(branch.sql(), result.columns()).present()) return branch.sql();
            String order = String.join(", ", target.keys().stream().map(key -> Integer.toString(key + 1)).toList());
            return SqlText.executionStatements(branch.sql(), branch.session().profile().type()).get(0).stripTrailing()
                    + "\nORDER BY " + order;
        }
        private static JdbcSession reader(Branch branch) throws Exception {
            if (!branch.session().isOpen()) throw new SQLException(tr("Conexión cerrada: %s", branch.session().profile().name()));
            JdbcSession reader = branch.session().openAuxiliary(true);
            try {
                JdbcDatabaseContext.ensure(reader.connection(), reader.profile().type(), branch.database());
                return reader;
            } catch (Exception failure) {
                try { reader.close(); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        private static SQLException sourceError(Branch branch, SQLException error) {
            return new SQLException(branch.session().profile().name() + " · " + error.getMessage(), error.getSQLState(), error);
        }
        private static void check(JdbcSession.QueryCancellation cancellation) {
            if (cancellation.requested() || Thread.currentThread().isInterrupted()) throw new CancellationException();
        }
    }

    public static QueryResult execute(Plan plan, int requestedLimit, JdbcSession.QueryCancellation cancellation,
                                      Consumer<Branch> progress) throws Exception {
        return new Pager(plan).page(0, Math.min(MAX_PAGE_SIZE, Math.max(1, requestedLimit)), cancellation, progress).result();
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(tr(message)); }
}
