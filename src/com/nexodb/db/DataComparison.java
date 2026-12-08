package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.util.DataExporter;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.nexodb.util.I18n.tr;

/** Read-only comparison of two explicitly mapped tables or SELECT results. */
public final class DataComparison {
    private static final int MAX_ROWS = 20_000;
    private static final int MAX_VALUE = 65_536;
    private static final int MAX_SAMPLE = 200;
    private static final int MAX_FILE = 512 * 1024;
    private static final long MAX_VALUE_CHARS = 4_000_000;
    private static final int MAX_FIELDS = 256;

    private DataComparison() {}

    public record Source(String profile, String database, String schema, String table, String query) {
        public Source {
            profile = required(profile);
            database = required(database);
            schema = Objects.requireNonNull(schema).trim();
            table = Objects.requireNonNull(table).trim();
            query = Objects.requireNonNull(query).trim();
            if (table.isEmpty() == query.isEmpty()) throw new IllegalArgumentException("Indica una tabla o una consulta SELECT.");
            if (query.length() > 120_000) throw new IllegalArgumentException("La consulta supera el tamaño admitido.");
        }

        private Map<String, Object> encode() {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("profile", profile);
            fields.put("database", database);
            fields.put("schema", schema);
            fields.put("table", table);
            fields.put("query", query);
            return fields;
        }
    }

    public record Column(String source, String target, boolean key) {
        public Column {
            source = required(source);
            target = required(target);
        }

        private Map<String, Object> encode() {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("source", source);
            fields.put("target", target);
            fields.put("key", key);
            return fields;
        }
    }

    public enum SynchronizationMode { REVIEWED_BATCH, PAGED_ONE_WAY, PAGED_BOTH_WAYS }

    public record Recipe(Source source, Source target, List<Column> columns, int limit, boolean includeValues,
                         SynchronizationMode synchronization) {
        public Recipe(Source source, Source target, List<Column> columns, int limit, boolean includeValues) {
            this(source, target, columns, limit, includeValues, SynchronizationMode.REVIEWED_BATCH);
        }
        public Recipe {
            Objects.requireNonNull(source);
            Objects.requireNonNull(target);
            Objects.requireNonNull(synchronization);
            columns = List.copyOf(columns);
            validateMapping(columns, limit);
        }

        public String text() {
            // The scheduler must compute the same approval fingerprint in a new JVM.
            var fields = new LinkedHashMap<String, Object>();
            fields.put("format", "adisdb-comparison-1");
            fields.put("source", source.encode());
            fields.put("target", target.encode());
            fields.put("limit", limit);
            fields.put("includeValues", includeValues);
            fields.put("columns", columns.stream().map(Column::encode).toList());
            if (synchronization != SynchronizationMode.REVIEWED_BATCH) fields.put("synchronization", synchronization.name());
            return Json.stringify(fields) + "\n";
        }

        Recipe reversed() {
            return new Recipe(target, source, columns.stream().map(c -> new Column(c.target(), c.source(), c.key())).toList(),
                    limit, includeValues, synchronization);
        }

        public void save(Path file) throws IOException { SqlFiles.write(file, text()); }
    }

    public record Difference(String state, List<String> key, String sourceColumn, String targetColumn,
                             String sourceValue, String targetValue) {}
    public record ColumnDifference(String source, String target, int rows) {}
    public record Result(int sourceRows, int targetRows, int missing, int additional, int changed,
                         boolean sourcePartial, boolean targetPartial, List<Difference> differences,
                         List<ColumnDifference> changedColumns) {
        public Result {
            differences = List.copyOf(differences);
            changedColumns = List.copyOf(changedColumns);
        }

        public boolean partial() { return sourcePartial || targetPartial; }

        public String summary() {
            return tr(partial() ? "Comparación parcial" : "Comparación completa")
                    + " · " + tr("Modificadas") + " " + count(changed, partial())
                    + " · " + tr("Faltantes") + " " + missingCount()
                    + " · " + tr("Adicionales") + " " + additionalCount();
        }

        private String missingCount() { return targetPartial ? tr("sin determinar") : count(missing, sourcePartial); }
        private String additionalCount() { return sourcePartial ? tr("sin determinar") : count(additional, targetPartial); }

        private static String count(int rows, boolean lowerBound) {
            return lowerBound ? tr("al menos %s", rows) : Integer.toString(rows);
        }

        public String report(boolean includeValues) {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("sourceRows", sourceRows);
            report.put("targetRows", targetRows);
            report.put("missing", missing);
            report.put("additional", additional);
            report.put("changed", changed);
            report.put("partial", partial());
            report.put("sourcePartial", sourcePartial);
            report.put("targetPartial", targetPartial);
            report.put("columnsChanged", changedColumns.stream().map(item -> Map.of("source", item.source(),
                    "target", item.target(), "rows", item.rows())).toList());
            report.put("details", differences.stream().map(item -> includeValues
                    ? Map.of("state", item.state(), "key", item.key(), "sourceColumn", item.sourceColumn(),
                            "targetColumn", item.targetColumn(), "sourceValue", item.sourceValue(), "targetValue", item.targetValue())
                    : Map.of("state", item.state(), "sourceColumn", item.sourceColumn(), "targetColumn", item.targetColumn())).toList());
            return Json.stringify(report) + "\n";
        }

        /** A shareable summary that excludes SQL, row keys, values and profile identifiers. */
        public void writeHtml(Recipe recipe, Path path) throws Exception {
            writeHtml(describe(recipe.source()), describe(recipe.target()), recipe.limit(), path);
        }

        public void writeHtml(String source, String target, int limit, Path path) throws Exception {
            DataExporter.writeStreaming(path, DataExporter.Format.HTML, "", writer -> {
                writer.start(List.of(tr("Comparación de datos"), tr("Resultado")));
                writer.row(List.of(tr("Estado"), tr(partial() ? "Comparación parcial" : "Comparación completa")));
                writer.row(List.of(tr("Origen"), source));
                writer.row(List.of(tr("Destino"), target));
                writer.row(List.of(tr("Límite por lado"), limit));
                writer.row(List.of(tr("Filas leídas en origen"), coverage(sourceRows, sourcePartial)));
                writer.row(List.of(tr("Filas leídas en destino"), coverage(targetRows, targetPartial)));
                writer.row(List.of(tr("Modificadas"), count(changed, partial())));
                writer.row(List.of(tr("Faltantes"), missingCount()));
                writer.row(List.of(tr("Adicionales"), additionalCount()));
                for (var item : changedColumns) {
                    writer.row(List.of(tr("Columna modificada") + " · " + item.source() + " → " + item.target(), count(item.rows(), partial())));
                }
                return 9L + changedColumns.size();
            });
        }

        private static String describe(Source source) {
            if (source.table().isEmpty()) return source.database() + " · " + tr("Resultado de consulta SQL");
            return source.database() + " · " + (source.schema().isEmpty() ? "" : source.schema() + ".") + source.table();
        }

        private static String coverage(int rows, boolean partial) {
            return rows + " · " + tr(partial ? "límite alcanzado" : "lectura completa");
        }
    }

    public static ConnectionProfile readOnly(ConnectionProfile profile) {
        return ScheduledMigration.access(profile, true);
    }

    public static Path htmlCompanion(Path jsonReport) {
        String name = jsonReport.getFileName().toString();
        return jsonReport.resolveSibling(name.replaceFirst("\\.json$", "") + ".html");
    }

    private record Snapshot(Map<List<Object>, List<Object>> rows, boolean partial) {}
    private enum Null { VALUE }
    private record Binary(String encoded) {
        @Override public String toString() { return encoded; }
    }


    public static Recipe load(Path path) throws IOException { return load(path, null); }

    public static Recipe load(Path path, String expectedHash) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(path)) { bytes = input.readNBytes(MAX_FILE + 1); }
        if (bytes.length > MAX_FILE) throw new IOException("La receta de comparación supera el tamaño admitido.");
        if (expectedHash != null && !SqlFiles.hash(bytes).equals(expectedHash))
            throw new IOException("La receta de comparación cambió. Revisa y guarda de nuevo la tarea.");
        try {
            var data = Json.object(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            if (!"adisdb-comparison-1".equals(data.get("format"))) throw new IllegalArgumentException();
            var columns = new ArrayList<Column>();
            for (Object value : (List<?>) data.get("columns")) {
                var column = (Map<?, ?>) value;
                columns.add(new Column(string(column, "source"), string(column, "target"), Boolean.TRUE.equals(column.get("key"))));
            }
            int limit = new BigDecimal(data.get("limit").toString()).intValueExact();
            var mode = data.containsKey("synchronization")
                    ? SynchronizationMode.valueOf(string(data, "synchronization")) : SynchronizationMode.REVIEWED_BATCH;
            return new Recipe(source(data.get("source")), source(data.get("target")), columns, limit,
                    Boolean.TRUE.equals(data.get("includeValues")), mode);
        } catch (RuntimeException error) {
            throw new IOException("La receta de comparación no es válida.", error);
        }
    }

    private static Source source(Object value) {
        Map<?, ?> item = (Map<?, ?>) value;
        return new Source(string(item, "profile"), string(item, "database"), string(item, "schema"),
                string(item, "table"), string(item, "query"));
    }

    private static String string(Map<?, ?> data, String key) { return (String) data.get(key); }

    private static String required(String text) {
        if (text == null || text.isBlank() || text.indexOf(0) >= 0) throw new IllegalArgumentException("Completa los campos obligatorios.");
        return text;
    }

    public static Result compare(Recipe recipe, JdbcSession source, JdbcSession target, SqlTransferControl control)
            throws IOException, SQLException {
        var left = read(recipe.source(), source, recipe, true, control);
        var right = read(recipe.target(), target, recipe, false, control);
        return differences(recipe.columns(), left, right, control);
    }

    public static Result compareLoaded(QueryResult source, QueryResult target, List<Column> columns, int limit,
                                       SqlTransferControl control) throws SQLException {
        validateMapping(columns, limit);
        return differences(columns, loaded(source, columns, limit, true, control),
                loaded(target, columns, limit, false, control), control);
    }

    private static void validateMapping(List<Column> columns, int limit) {
        if (limit < 1 || limit > MAX_ROWS) throw new IllegalArgumentException("El límite debe estar entre 1 y " + MAX_ROWS + ".");
        if (columns.size() > MAX_FIELDS || columns.stream().noneMatch(Column::key)
                || new HashSet<>(columns.stream().map(Column::source).toList()).size() != columns.size()
                || new HashSet<>(columns.stream().map(Column::target).toList()).size() != columns.size())
            throw new IllegalArgumentException("Marca una clave y asigna cada columna una sola vez.");
    }

    private static Snapshot loaded(QueryResult result, List<Column> columns, int limit, boolean left,
                                   SqlTransferControl control) throws SQLException {
        var labels = result.columns().subList(0, result.visibleColumnCount());
        var positions = new HashMap<String, Integer>();
        for (int i = 0; i < labels.size(); i++) positions.merge(labels.get(i), i + 1, (a, b) -> 0);
        int[] indexes = mappedColumns(positions, columns, left);
        Map<List<Object>, List<Object>> snapshot = new LinkedHashMap<>();
        long bytes = 0;
        for (var row : result.rows()) {
            control.check();
            if (snapshot.size() == limit) return new Snapshot(snapshot, true);
            var values = new ArrayList<Object>(indexes.length);
            var keys = new ArrayList<Object>();
            for (int col = 0; col < indexes.length; col++) {
                int index = indexes[col] - 1;
                Object raw = row.get(index);
                Object value = cachedValue(raw, result.jdbcTypes().get(index));
                bytes += retainedSize(value);
                checkBudget(bytes);
                values.add(value);
                if (columns.get(col).key()) addKey(keys, value);
            }
            recordRow(snapshot, keys, values);
        }
        return new Snapshot(snapshot, result.truncated());
    }

    public record Review(Result result, MysqlRowSynchronization.Plan synchronization, String synchronizationBlock) {
        public Review(Result result, MysqlRowSynchronization.Plan synchronization) {
            this(result, synchronization, "");
        }
    }

    public static Review review(Recipe recipe, JdbcSession source, JdbcSession target, SqlTransferControl control)
            throws IOException, SQLException {
        return review(recipe, source, target, control, false);
    }

    public static Review review(Recipe recipe, JdbcSession source, JdbcSession target, SqlTransferControl control,
                                boolean includeDeletions) throws IOException, SQLException {
        control.check();
        boolean canSynchronize = MysqlRowSynchronization.supports(recipe, source, target);
        var initial = canSynchronize ? reviewScopeOrNull(recipe, source, target) : null;
        var left = read(recipe.source(), source, recipe, true, control);
        var right = read(recipe.target(), target, recipe, false, control);
        var result = differences(recipe.columns(), left, right, control);
        if (!canSynchronize) return new Review(result, null);
        if (result.partial())
            return new Review(result, null, "Lectura incompleta. Ajusta el límite y vuelve a comparar para sincronizar.");
        var observed = initial == null ? null : reviewScopeOrNull(recipe, source, target);
        if (observed == null)
            return new Review(result, null, "No se pudieron verificar las definiciones de ambas tablas para sincronizar.");
        if (!initial.equals(observed))
            return new Review(result, null, "Cambió una definición durante la lectura. Vuelve a comparar para sincronizar.");
        var plan = MysqlRowSynchronization.plan(recipe, target, left.rows(), right.rows(),
                result.missing() + result.changed(), includeDeletions, initial);
        return new Review(result, plan);
    }

    private static MysqlRowSynchronization.ReviewScope reviewScopeOrNull(Recipe recipe, JdbcSession source, JdbcSession target) {
        try {
            return MysqlRowSynchronization.reviewScope(recipe, source, target);
        } catch (SQLException unavailable) {
            // Data may still be readable with a role that cannot supply the write review metadata.
            return null;
        }
    }

    static Map<List<Object>, List<Object>> synchronizationSource(Recipe recipe, JdbcSession source,
                                                                 SqlTransferControl control)
            throws SQLException, IOException {
        var snapshot = read(recipe.source(), source, recipe, true, control);
        if (snapshot.partial()) throw new SQLException("El origen supera el límite. Vuelve a comparar antes de sincronizar.");
        return snapshot.rows();
    }

    private static Result differences(List<Column> columns, Snapshot left, Snapshot right, SqlTransferControl control) {
        var sample = new ArrayList<Difference>();
        int[] changedCounts = new int[columns.size()];
        int missing = 0, additional = 0, changed = 0;
        for (var item : left.rows().entrySet()) {
            control.check();
            var match = right.rows().get(item.getKey());
            if (match == null) {
                if (!right.partial()) {
                    missing++;
                    add(sample, "Faltante", item.getKey(), "", "", "", "");
                }
                continue;
            }
            if (item.getValue().equals(match)) continue;
            changed++;
            for (int i = 0; i < columns.size(); i++) {
                Object before = item.getValue().get(i), after = match.get(i);
                if (Objects.equals(before, after)) continue;
                changedCounts[i]++;
                Column column = columns.get(i);
                add(sample, "Modificada", item.getKey(), column.source(), column.target(), display(before), display(after));
            }
        }
        if (!left.partial()) {
            for (var key : right.rows().keySet()) {
                control.check();
                if (!left.rows().containsKey(key)) {
                    additional++;
                    add(sample, "Adicional", key, "", "", "", "");
                }
            }
        }
        var changedColumns = new ArrayList<ColumnDifference>();
        for (int i = 0; i < changedCounts.length; i++) {
            if (changedCounts[i] == 0) continue;
            Column mapping = columns.get(i);
            changedColumns.add(new ColumnDifference(mapping.source(), mapping.target(), changedCounts[i]));
        }
        control.check();
        return new Result(left.rows().size(), right.rows().size(), missing, additional, changed,
                left.partial(), right.partial(), sample, changedColumns);
    }

    private static Snapshot read(Source side, JdbcSession session, Recipe recipe, boolean left, SqlTransferControl control)
            throws SQLException, IOException {
        if (!session.profile().readOnly() || !side.profile().equals(session.profile().id()))
            throw new SQLException("La comparación requiere una sesión dedicada de solo lectura para cada conexión.");
        DatabaseType engine = session.profile().type();
        if (engine == DatabaseType.MONGODB || engine == DatabaseType.GENERIC)
            throw new SQLException("Selecciona un motor SQL compatible con la comparación.");
        String sql = query(side, engine, recipe.columns(), left);
        control.check();
        Map<List<Object>, List<Object>> snapshot = new LinkedHashMap<>();
        var connection = session.connection();
        try (var pin = ManagedConnection.pin(connection)) {
            if (!connection.getAutoCommit())
                throw new SQLException("La sesión de comparación ya tiene una transacción abierta.");
            JdbcDatabaseContext.selectTaskTarget(session, side.database());
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                control.active(statement);
                switch (engine) {
                    case MYSQL, MARIADB -> statement.execute("START TRANSACTION READ ONLY");
                    case POSTGRESQL, ORACLE -> statement.execute("SET TRANSACTION READ ONLY");
                    default -> { /* JDBC read-only session and SELECT validation. */ }
                }
                statement.setMaxRows(recipe.limit() + 1);
                statement.setFetchSize(Math.min(recipe.limit() + 1, 128));
                statement.setQueryTimeout(60);
                try (var rows = statement.executeQuery(sql)) {
                    int[] indexes = mappedColumns(rows, recipe.columns(), left);
                    long bytes = 0;
                    while (rows.next()) {
                        control.check();
                        if (snapshot.size() == recipe.limit()) return new Snapshot(snapshot, true);
                        var keys = new ArrayList<Object>();
                        var values = new ArrayList<Object>();
                        for (int col = 0; col < indexes.length; col++) {
                            Object value = value(rows, indexes[col]);
                            bytes += retainedSize(value);
                            checkBudget(bytes);
                            values.add(value);
                            if (recipe.columns().get(col).key()) addKey(keys, value);
                        }
                        recordRow(snapshot, keys, values);
                    }
                }
            } finally {
                control.active(null);
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
        return new Snapshot(snapshot, false);
    }

    private static void checkBudget(long bytes) throws SQLException {
        if (bytes > MAX_VALUE_CHARS) throw new SQLException("El resultado supera el presupuesto de memoria. Reduce el límite o las columnas.");
    }

    private static void addKey(List<Object> keys, Object value) throws SQLException {
        if (value == Null.VALUE) throw new SQLException("La clave de comparación contiene NULL.");
        keys.add(value);
    }

    private static void recordRow(Map<List<Object>, List<Object>> snapshot, List<Object> keys, List<Object> values)
            throws SQLException {
        if (snapshot.putIfAbsent(List.copyOf(keys), List.copyOf(values)) != null)
            throw new SQLException("La clave de comparación se repite en un resultado.");
    }

    private static String query(Source source, DatabaseType type, List<Column> columns, boolean left) throws IOException {
        if (!source.table().isBlank()) {
            var projection = columns.stream().map(c -> JdbcDatabaseContext.quote(left ? c.source() : c.target(), type)).toList();
            var table = JdbcDatabaseContext.quote(source.table(), type);
            if (!source.schema().isEmpty()) table = JdbcDatabaseContext.quote(source.schema(), type) + "." + table;
            return "SELECT " + String.join(", ", projection) + " FROM " + table;
        }
        try (var reader = new SqlScriptReader(new StringReader(source.query()), type)) {
            var sql = reader.next();
            if (sql != null && reader.next() == null) {
                var tokens = SqlScriptTools.tokens(sql.sql());
                if (!tokens.isEmpty() && (tokens.get(0).is("SELECT") || tokens.get(0).is("WITH"))
                        && SqlExecutionPolicy.readOnly(sql.sql())) return sql.sql();
            }
        }
        throw new IOException("Cada lado admite una sola consulta SELECT de solo lectura.");
    }

    private static int[] mappedColumns(ResultSet rows, List<Column> columns, boolean left) throws SQLException {
        var metadata = rows.getMetaData();
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
            String label = metadata.getColumnLabel(i);
            positions.merge(label, i, (a, b) -> 0);
        }
        return mappedColumns(positions, columns, left);
    }

    private static int[] mappedColumns(Map<String, Integer> positions, List<Column> columns, boolean left) throws SQLException {
        int[] indexes = new int[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            String label = left ? columns.get(i).source() : columns.get(i).target();
            int index = positions.getOrDefault(label, 0);
            if (index == 0) throw new SQLException("La columna falta o su alias es ambiguo: " + label);
            indexes[i] = index;
        }
        return indexes;
    }

    static Object value(ResultSet rows, int index) throws SQLException {
        int type = rows.getMetaData().getColumnType(index);
        if (type == Types.CLOB || type == Types.BLOB || type == Types.NCLOB || type == Types.SQLXML
                || type == Types.LONGVARBINARY || type == Types.LONGVARCHAR || type == Types.LONGNVARCHAR)
            throw new SQLException("Excluye las columnas de objetos grandes del mapeo.");
        Object value = rows.getObject(index);
        if (value == null || value instanceof Number || value instanceof byte[] || value instanceof Boolean)
            return cachedValue(value, type);
        return boundedText(rows.getString(index));
    }

    private static Object cachedValue(Object value, int type) throws SQLException {
        if (value == null) return Null.VALUE;
        if (value instanceof Number number) {
            String text = number.toString();
            if (text.length() > MAX_VALUE) throw new SQLException("Un valor supera el tamaño admitido.");
            try { return new BigDecimal(text).stripTrailingZeros(); }
            catch (NumberFormatException ignored) { return text; }
        }
        if (value instanceof byte[] data) {
            if (data.length > MAX_VALUE) throw new SQLException("El valor binario supera el tamaño admitido.");
            return new Binary(Base64.getEncoder().encodeToString(data));
        }
        if (value instanceof Boolean flag) return flag;
        if (type == Types.BINARY || type == Types.VARBINARY || type == Types.LONGVARBINARY || type == Types.BLOB)
            throw new SQLException("El resultado cargado solo muestra un resumen del binario. Excluye esa columna.");
        return boundedText(value.toString());
    }

    private static Object boundedText(String text) throws SQLException {
        if (text == null) return Null.VALUE;
        if (text.length() > MAX_VALUE) throw new SQLException("Un valor supera el tamaño admitido.");
        return text;
    }

    static long retainedSize(Object value) {
        if (value instanceof String text) return 32L + text.length();
        if (value instanceof Binary binary) return 64L + binary.encoded().length();
        if (value instanceof BigDecimal number) return 64L + number.precision();
        return 64L;
    }

    private static void add(List<Difference> sample, String state, List<Object> key, String source, String target,
                            String left, String right) {
        if (sample.size() < MAX_SAMPLE) sample.add(new Difference(state, key.stream().map(DataComparison::display).toList(),
                source, target, left, right));
    }

    static String display(Object value) {
        if (value == Null.VALUE) return "(NULL)";
        String text = value.toString();
        return text.length() > 240 ? text.substring(0, 240) + "…" : text;
    }

    static Object jdbcValue(Object value) {
        if (value == Null.VALUE) return null;
        if (value instanceof Binary binary) return Base64.getDecoder().decode(binary.encoded());
        return value;
    }
}
