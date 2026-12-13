package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.nexodb.util.I18n.tr;

/** Index of relation declarations and references with dialect-aware identifier ranges. */
public final class SqlProjectSymbols {
    private static final java.util.Set<String> SQL_SERVER_TABLE_HINTS = java.util.Set.of(
            "HOLDLOCK", "NOLOCK", "NOWAIT", "PAGLOCK", "READCOMMITTED", "READCOMMITTEDLOCK", "READPAST",
            "READUNCOMMITTED", "REPEATABLEREAD", "ROWLOCK", "SERIALIZABLE", "SNAPSHOT", "TABLOCK",
            "TABLOCKX", "UPDLOCK", "XLOCK", "NOEXPAND", "INDEX", "FORCESEEK", "FORCESCAN");
    private SqlProjectSymbols() {}

    public enum Kind { RELATION, COLUMN, FUNCTION, PROCEDURE }
    private record Identity(Kind kind, String key) {}

    public record Hit(Path file, String name, int start, int end, int line, boolean declaration, String key, Kind kind,
                      List<String> identifiers) {
        public Hit { identifiers = List.copyOf(identifiers); }

        private Identity identity() { return new Identity(kind, key); }
        @Override public String toString() {
            return name + " · " + file + ":" + line + " · "
                    + com.nexodb.util.I18n.tr(declaration ? "Definición" : "Referencia");
        }
    }

    public record Edit(Path file, String hash, String before, String after) {}
    public static final class RenamePlan {
        private final List<Edit> edits;
        private final Map<Path, String> hashes;
        private final CatalogReview catalog;

        private RenamePlan(List<Edit> edits, Map<Path, String> hashes, CatalogReview catalog) {
            this.edits = List.copyOf(edits);
            this.hashes = Map.copyOf(hashes);
            this.catalog = catalog;
        }

        public List<Edit> edits() { return edits; }
        public String catalogSql() { return catalog == null ? "" : catalog.preview().sql(); }
        public String retirementSql() { return catalog == null ? "" : catalog.preview().retirementSql(); }
        public boolean catalogVerified() { return catalog != null; }

        public void exportFunctionMigration(Path destination) throws IOException {
            if (catalogSql().isBlank() || retirementSql().isBlank())
                throw new IOException(tr("La revisión no contiene las dos etapas del cambio de función."));
            var bytes = new java.io.ByteArrayOutputStream();
            try (var zip = new java.util.zip.ZipOutputStream(bytes, java.nio.charset.StandardCharsets.UTF_8)) {
                writeMigrationEntry(zip, "01-install.sql", catalogSql());
                writeMigrationEntry(zip, "02-retire.sql", retirementSql());
                writeMigrationEntry(zip, "README.txt", tr("Ejecuta primero 01-install.sql en la conexión revisada.")
                        + "\n" + tr("Migra los consumidores y comprueba las dependencias externas antes de ejecutar 02-retire.sql.")
                        + "\n");
            }
            SqlFiles.writeBytes(destination, bytes.toByteArray());
        }

        private static void writeMigrationEntry(java.util.zip.ZipOutputStream zip, String name, String text)
                throws IOException {
            zip.putNextEntry(new java.util.zip.ZipEntry(name));
            zip.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    interface RoutinePreview {
        List<Hit> hits();
        String sql();
        default String retirementSql() { return ""; }
    }

    private record CatalogReview(JdbcSession session, Index index, Hit hit, String name, RoutinePreview preview) {}

    public static boolean canReviewRoutine(JdbcSession session, Hit hit) {
        if (session == null || hit == null || hit.kind() != Kind.FUNCTION) return false;
        int parts = hit.identifiers().size();
        return switch (session.profile().type()) {
            case SQLSERVER -> parts == 2 || parts == 3;
            case POSTGRESQL -> parts == 2;
            default -> false;
        };
    }

    private static RoutinePreview routinePreview(Index index, Hit hit, String name, JdbcSession session)
            throws IOException, SQLException {
        if (!canReviewRoutine(session, hit)) throw new IOException(tr("Se requiere una función con esquema y una conexión activa compatible."));
        return session.profile().type() == DatabaseType.SQLSERVER
                ? SqlServerProjectRoutines.preview(index, hit, name, session)
                : PostgresProjectRoutines.preview(index, hit, name, session);
    }

    public static final class Index {
        private final List<Hit> hits;
        private final Map<Path, SqlFiles.Loaded> documents;
        private final Map<Identity, List<Hit>> byIdentity;

        private Index(List<Hit> hits, Map<Path, SqlFiles.Loaded> documents) {
            this.hits = List.copyOf(hits);
            this.documents = Map.copyOf(documents);
            var groups = new LinkedHashMap<Identity, List<Hit>>();
            for (var hit : hits) groups.computeIfAbsent(hit.identity(), ignored -> new ArrayList<>()).add(hit);
            groups.replaceAll((key, group) -> List.copyOf(group));
            byIdentity = Map.copyOf(groups);
        }

        public List<Hit> hits() { return hits; }
        public Map<Path, SqlFiles.Loaded> documents() { return documents; }

        public Hit at(Path file, int offset) {
            return hits.stream().filter(hit -> hit.file().equals(file) && offset >= hit.start() && offset <= hit.end())
                    .max(Comparator.comparingInt(Hit::start)).orElse(null);
        }

        public List<Hit> uses(Hit selection) {
            return byIdentity.getOrDefault(selection.identity(), List.of()).stream()
                    .sorted(Comparator.comparing(Hit::declaration).reversed()
                            .thenComparing(hit -> hit.file().toString()).thenComparingInt(Hit::start)).toList();
        }

        public RenamePlan prepareRename(Hit selection, String name, DatabaseType dialect) throws IOException {
            return new RenamePlan(rename(selection, name, dialect), hashes(), null);
        }

        public List<Hit> routineUses(Hit selection, JdbcSession session) throws IOException, SQLException {
            if (!canReviewRoutine(session, selection))
                throw new IOException(tr("Se requiere una función con esquema y una conexión activa compatible."));
            var dialect = session.profile().type();
            checkUnindexedUses(selection, null, dialect, dialect == DatabaseType.POSTGRESQL);
            return routinePreview(this, selection, null, session).hits();
        }

        public RenamePlan prepareRoutineRename(Hit selection, String name, JdbcSession session) throws IOException, SQLException {
            checkName(selection, name);
            if (!canReviewRoutine(session, selection))
                throw new IOException(tr("Se requiere una función con esquema y una conexión activa compatible."));
            var dialect = session.profile().type();
            checkUnindexedUses(selection, name, dialect, dialect == DatabaseType.POSTGRESQL);
            var preview = routinePreview(this, selection, name, session);
            var edits = editFiles(preview.hits(), JdbcDatabaseContext.quote(name, dialect));
            return new RenamePlan(edits, hashes(), new CatalogReview(session, this, selection, name, preview));
        }

        private Map<Path, String> hashes() {
            var hashes = new LinkedHashMap<Path, String>();
            documents.forEach((path, document) -> hashes.put(path, document.diskHash()));
            return hashes;
        }

        private void checkName(Hit selection, String name) throws IOException {
            if (!name.matches("[\\p{L}_][\\p{L}\\p{N}_]*"))
                throw new IOException("Indica un identificador simple como nombre nuevo.");
            if (selection == null || !hits.contains(selection)) throw new IOException("Actualiza el índice antes de preparar el cambio.");
        }

        public List<Edit> rename(Hit selection, String name, DatabaseType dialect) throws IOException {
            checkName(selection, name);
            String key = selection.key();
            long qualifiers = key.chars().filter(ch -> ch == 1).count();
            if (qualifiers < (selection.kind() == Kind.COLUMN ? 2 : 1))
                throw new IOException("Califica el objeto con su esquema antes de renombrar entre archivos.");
            var related = uses(selection);
            var definitions = related.stream().filter(Hit::declaration).toList();
            if (definitions.size() != 1)
                throw new IOException("Se requiere una definición única en el proyecto. Revisa las sobrecargas y duplicados.");
            Hit definition = definitions.get(0);
            char opening = documents.get(definition.file()).text().charAt(definition.start());
            boolean quoted = opening == '"' || opening == '`' || opening == '[';
            String spelling = quoted ? name : fold(name, dialect);
            String replacement = JdbcDatabaseContext.quote(spelling, dialect);
            String renamed = key.substring(0, key.lastIndexOf((char) 1) + 1) + spelling;
            if (!renamed.equals(key) && byIdentity.containsKey(new Identity(selection.kind(), renamed)))
                throw new IOException("El nuevo nombre ya aparece en ese ámbito.");
            checkUnindexedUses(selection, spelling, dialect, false);
            return editFiles(related, replacement);
        }

        private List<Edit> editFiles(List<Hit> related, String replacement) {
            var groups = new LinkedHashMap<Path, List<Hit>>();
            for (var hit : related) groups.computeIfAbsent(hit.file(), ignored -> new ArrayList<>()).add(hit);
            List<Edit> edits = new ArrayList<>();
            for (var entry : groups.entrySet()) {
                SqlFiles.Loaded file = documents.get(entry.getKey());
                var changed = new StringBuilder(file.text());
                for (var hit : entry.getValue().stream().sorted(Comparator.comparingInt(Hit::start).reversed()).toList())
                    changed.replace(hit.start(), hit.end(), replacement);
                if (!file.text().contentEquals(changed))
                    edits.add(new Edit(entry.getKey(), file.diskHash(), file.text(), changed.toString()));
            }
            return List.copyOf(edits);
        }

        private void checkUnindexedUses(Hit selected, String spelling, DatabaseType dialect, boolean nativeRoutine) throws IOException {
            String leaf = selected.key().substring(selected.key().lastIndexOf((char) 1) + 1);
            var byFile = new LinkedHashMap<Path, Map<Integer, Hit>>();
            for (var hit : hits) byFile.computeIfAbsent(hit.file(), ignored -> new LinkedHashMap<>()).put(hit.start(), hit);
            String identifier = "(?iu)(?<![\\p{L}\\p{N}_$])" + java.util.regex.Pattern.quote(leaf)
                    + "(?![\\p{L}\\p{N}_$])";
            var opaqueName = java.util.regex.Pattern.compile(identifier);
            for (var document : documents.entrySet()) {
                var known = byFile.getOrDefault(document.getKey(), Map.of());
                String text = document.getValue().text();
                try (var script = new SqlScriptReader(new StringReader(text), dialect)) {
                    for (var statement = script.next(); statement != null; statement = script.next()) {
                        String sql = statement.sql();
                        int offset = Math.toIntExact(script.statementOffset());
                        var tokens = QueryEditSupport.tokenize(sql, dialect);
                        if (tokens.isEmpty()) continue;
                        boolean routine = routineHeader(tokens) != null;
                        if (dialect == DatabaseType.POSTGRESQL) {
                            int lineOffset = PostgresProjectDynamicSql.blockingLine(sql, tokens, routine, leaf, opaqueName);
                            if (lineOffset >= 0) {
                                long line = 1 + text.substring(0, offset).chars().filter(c -> c == '\n').count() + lineOffset;
                                throw new IOException(com.nexodb.util.I18n.tr("Revisa el SQL dinámico antes de renombrar en")
                                        + " " + document.getKey() + ":" + line);
                            }
                        }
                        int dynamic = switch (dialect) {
                            case SQLSERVER -> SqlServerProjectDynamicSql.blockingOffset(sql, tokens, opaqueName);
                            case ORACLE -> OracleProjectDynamicSql.blockingOffset(sql, tokens, opaqueName);
                            default -> -1;
                        };
                        if (dynamic >= 0) {
                            long line = 1 + text.substring(0, offset + dynamic).chars().filter(c -> c == '\n').count();
                            throw new IOException(tr("Revisa el SQL dinámico antes de renombrar en")
                                    + " " + document.getKey() + ":" + line);
                        }
                        boolean opaque = routine || tokens.stream()
                                .anyMatch(t -> t.keyword("EXECUTE") || t.keyword("EXEC") || t.keyword("PREPARE"));
                        if (opaque && tokens.stream().anyMatch(t -> t.value().equals("<string>")
                                && opaqueName.matcher(sql.substring(t.start(), t.end())).find()))
                            throw unclear(document.getKey());
                        for (int i = 0; i < tokens.size(); i++) {
                            Token token = tokens.get(i);
                            Hit indexed = known.get(offset + token.start());
                            if (selected.kind() == Kind.COLUMN && token.keyword("*")
                                    && containsOwner(known, selected, offset, offset + sql.length())
                                    && (i == 0 || SqlProjectSymbols.at(tokens, i - 1, ".") || SqlProjectSymbols.at(tokens, i - 1, "SELECT")
                                        || SqlProjectSymbols.at(tokens, i - 1, "DISTINCT") || SqlProjectSymbols.at(tokens, i - 1, ",")))
                                throw unclear(document.getKey());
                            if (!token.name()) continue;
                            if (nativeRoutine && SqlProjectSymbols.at(tokens, i + 1, "(")) {
                                boolean qualified = i > 0 && SqlProjectSymbols.at(tokens, i - 1, ".");
                                if (spelling != null && token.value().equalsIgnoreCase(spelling)
                                        && (!qualified || indexed == null || indexed.identifiers().size() != 2
                                            || indexed.identifiers().get(0).equals(selected.identifiers().get(0))))
                                    throw unclear(document.getKey());
                                if (token.value().equalsIgnoreCase(leaf) && (indexed == null || indexed.kind() != Kind.FUNCTION))
                                    throw unclear(document.getKey());
                            }
                            if (selected.kind() == Kind.COLUMN && token.value().equalsIgnoreCase(spelling)
                                    && !spelling.equals(leaf) && (indexed == null || indexed.identity().equals(selected.identity())))
                                throw unclear(document.getKey());
                            if (!token.value().equalsIgnoreCase(leaf)) continue;
                            if (indexed == null) throw unclear(document.getKey());
                            // A qualified homonym in a different scope is already accounted for.
                            if (!indexed.identity().equals(selected.identity()) && indexed.kind() == selected.kind()
                                    && indexed.key().indexOf(1) < 0) throw unclear(document.getKey());
                        }
                    }
                }
            }
        }

        private static boolean containsOwner(Map<Integer, Hit> known, Hit selected, int start, int end) {
            String owner = selected.key().substring(0, selected.key().lastIndexOf((char) 1));
            return known.values().stream().anyMatch(hit -> hit.start() >= start && hit.start() < end
                    && hit.kind() == Kind.RELATION && hit.key().equals(owner));
        }

        private static IOException unclear(Path file) {
            return new IOException("Hay una posible colisión o una referencia sin resolver en " + file
                    + ". Califica los nombres y vuelve a revisar.");
        }
    }

    public static Index index(SqlProjectService project, DatabaseType dialect) throws IOException {
        return index(readDocuments(project), dialect);
    }

    private static Map<Path, SqlFiles.Loaded> readDocuments(SqlProjectService project) throws IOException {
        var documents = new LinkedHashMap<Path, SqlFiles.Loaded>();
        Files.walkFileTree(project.root(), new java.nio.file.SimpleFileVisitor<>() {
            private long bytes;
            private int entries;

            private void checkTraversal() throws IOException {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                if (++entries > 20_000) throw new IOException("El proyecto supera el límite de archivos del índice.");
            }

            @Override public java.nio.file.FileVisitResult preVisitDirectory(Path directory,
                    java.nio.file.attribute.BasicFileAttributes attributes) throws IOException {
                checkTraversal();
                return !directory.equals(project.root()) && directory.getFileName().toString().equalsIgnoreCase(".git")
                        ? java.nio.file.FileVisitResult.SKIP_SUBTREE : java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override public java.nio.file.FileVisitResult visitFile(Path path,
                    java.nio.file.attribute.BasicFileAttributes attributes) throws IOException {
                checkTraversal();
                if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
                    return java.nio.file.FileVisitResult.CONTINUE;
                if (!attributes.isRegularFile()) throw new IOException("El índice requiere archivos SQL locales: " + path.getFileName());
                if (documents.size() >= 512 || attributes.size() > 2_000_000 || (bytes += attributes.size()) > 8_000_000)
                    throw new IOException("El proyecto SQL supera el límite del índice de símbolos.");
                Path relative = project.root().relativize(path);
                documents.put(relative, project.read(relative));
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        return documents;
    }

    static Index index(Map<Path, SqlFiles.Loaded> documents, DatabaseType dialect) throws IOException {
        List<Hit> hits = new ArrayList<>();
        for (var file : documents.entrySet()) {
            String text = file.getValue().text();
            var lineStarts = new ArrayList<Integer>();
            lineStarts.add(0);
            for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lineStarts.add(i + 1);
            try (var reader = new SqlScriptReader(new StringReader(text), dialect)) {
                for (var statement = reader.next(); statement != null; statement = reader.next()) {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    List<Token> tokens = QueryEditSupport.tokenize(statement.sql(), dialect);
                    if (tokens.isEmpty()) continue;
                    if (tokens.size() > 20_000) throw new IOException("Una sentencia supera el límite del índice de símbolos.");
                    var found = new LinkedHashMap<Integer, Hit>();
                    int base = Math.toIntExact(reader.statementOffset());
                    int queryStart = 0;
                    Kind routine = routineHeader(tokens);
                    if (routine != null) {
                        int declaration = routineName(tokens);
                        add(found, file.getKey(), name(tokens, declaration), base, lineStarts, dialect, true, routine);
                        hits.addAll(found.values());
                        continue;
                    }
                    if (tokens.get(0).keyword("CREATE")) {
                        int object = 1;
                        if (at(tokens, object, "OR") && at(tokens, object + 1, "REPLACE")) object += 2;
                        if (at(tokens, object, "MATERIALIZED")) object++;
                        if (at(tokens, object, "TABLE") || at(tokens, object, "VIEW")) {
                            int start = object + 1;
                            if (at(tokens, start, "IF") && at(tokens, start + 1, "NOT") && at(tokens, start + 2, "EXISTS")) start += 3;
                            var relation = name(tokens, start);
                            add(found, file.getKey(), relation, base, lineStarts, dialect, true);
                            if (at(tokens, object, "TABLE")) addColumnDefinitions(found, file.getKey(), tokens, start,
                                    relation, base, lineStarts, dialect);
                            queryStart = statementQuery(tokens, start);
                        } else {
                            continue;
                        }
                    }
                    if (at(tokens, 0, "INSERT") && at(tokens, 1, "INTO")) {
                        add(found, file.getKey(), name(tokens, 2), base, lineStarts, dialect, false);
                        queryStart = statementQuery(tokens, 2);
                    }
                    if (at(tokens, 0, "DELETE") && at(tokens, 1, "FROM"))
                        add(found, file.getKey(), name(tokens, 2), base, lineStarts, dialect, false);
                    if (at(tokens, 0, "UPDATE"))
                        add(found, file.getKey(), name(tokens, 1), base, lineStarts, dialect, false);
                    if (at(tokens, 0, "CALL") || at(tokens, 0, "EXECUTE") || at(tokens, 0, "EXEC"))
                        add(found, file.getKey(), name(tokens, 1), base, lineStarts, dialect, false, Kind.PROCEDURE);
                    if (at(tokens, 0, "ALTER") && at(tokens, 1, "TABLE"))
                        add(found, file.getKey(), name(tokens, 2), base, lineStarts, dialect, false);
                    var query = tokens.subList(queryStart, tokens.size());
                    int scopes = 0;
                    for (var token : query) {
                        if (!token.keyword("SELECT")) continue;
                        if (++scopes > 128) throw new IOException("Una sentencia supera el límite de ámbitos del índice.");
                        var block = SqlCompletionScope.visibleBlocks(query, token.end(), dialect).get(0);
                        if (block.start() >= block.end() || query.get(block.start()) != token) continue;
                        for (var source : block.sources()) {
                            if (source.projection() == null)
                                add(found, file.getKey(), source.parts(), base, lineStarts, dialect, false);
                        }
                    }
                    addExpressionUses(found, file.getKey(), query, base, lineStarts, dialect);
                    hits.addAll(found.values());
                }
            }
        }
        return new Index(hits, documents);
    }

    private static Kind routineHeader(List<Token> tokens) {
        if (!at(tokens, 0, "CREATE")) return null;
        int kind = 1;
        if (at(tokens, kind, "OR") && (at(tokens, kind + 1, "REPLACE") || at(tokens, kind + 1, "ALTER")))
            kind += 2;
        if (at(tokens, kind, "FUNCTION")) return Kind.FUNCTION;
        if (at(tokens, kind, "PROCEDURE") || at(tokens, kind, "PROC")) return Kind.PROCEDURE;
        return null;
    }

    private static int routineName(List<Token> tokens) {
        int name = at(tokens, 1, "OR") ? 4 : 2;
        return at(tokens, name, "IF") && at(tokens, name + 1, "NOT") && at(tokens, name + 2, "EXISTS") ? name + 3 : name;
    }

    private static void addColumnDefinitions(Map<Integer, Hit> hits, Path file, List<Token> tokens, int start,
            List<Token> relation, int base, List<Integer> lines, DatabaseType dialect) {
        int open = start + relation.size() * 2 - 1;
        if (relation.isEmpty() || !at(tokens, open, "(")) return;
        var startOfField = open + 1;
        int close = SqlCompletionScope.closing(tokens, open, tokens.size());
        for (int i = startOfField; i < close; i++) {
            if (i == startOfField && i + 1 < close && tokens.get(i).name()
                    && !at(tokens, i, "CONSTRAINT") && !at(tokens, i, "PRIMARY")
                    && !at(tokens, i, "FOREIGN") && !at(tokens, i, "UNIQUE")
                    && !at(tokens, i, "CHECK") && !at(tokens, i, "KEY") && !at(tokens, i, "INDEX")
                    && !at(tokens, i, "LIKE") && !at(tokens, i + 1, "(")) {
                addColumn(hits, file, relation, tokens.get(i), base, lines, dialect, true);
            }
            if (at(tokens, i, "(")) i = SqlCompletionScope.closing(tokens, i, close);
            else if (at(tokens, i, ",")) startOfField = i + 1;
        }
    }

    private static void addExpressionUses(Map<Integer, Hit> hits, Path file, List<Token> query, int base,
                                           List<Integer> lines, DatabaseType dialect) throws IOException {
        int qualified = 0;
        for (int i = 0; i + 2 < query.size(); i++) {
            if (!query.get(i).name() || !at(query, i + 1, ".")) continue;
            var chain = name(query, i);
            int before = i - 1;
            int next = i + chain.size() * 2 - 1;
            i = next - 1;
            if (chain.size() < 2) continue;
            var leaf = chain.get(chain.size() - 1);
            if (hits.containsKey(leaf.start() + base)) continue;
            if (++qualified > 1024) throw new IOException("Una sentencia supera el límite de referencias calificadas.");
            var qualifiers = chain.subList(0, chain.size() - 1);
            if (at(query, next, "(")) {
                boolean into = before >= 0 && at(query, before, "INTO");
                boolean tablePosition = before >= 0 && (at(query, before, "FROM") || at(query, before, "JOIN"));
                if (!hits.containsKey(chain.get(0).start() + base)
                        && !into && (!tablePosition || dialect == DatabaseType.SQLSERVER && !tableHint(query, next + 1)))
                    add(hits, file, chain, base, lines, dialect, false, Kind.FUNCTION);
                continue;
            }
            for (var block : SqlCompletionScope.visibleBlocks(query, leaf.start(), dialect)) {
                var matches = block.sources().stream().filter(source -> SqlCompletionScope.matches(source, qualifiers, dialect)).toList();
                if (matches.isEmpty()) continue;
                if (matches.size() == 1 && matches.get(0).projection() == null && !matches.get(0).parts().isEmpty())
                    addColumn(hits, file, matches.get(0).parts(), leaf, base, lines, dialect, false);
                break;
            }
        }
    }

    private static boolean tableHint(List<Token> tokens, int start) {
        if (start >= tokens.size()) return false;
        var token = tokens.get(start);
        return !token.identifier() && SQL_SERVER_TABLE_HINTS.contains(token.value().toUpperCase(Locale.ROOT));
    }

    private static void addColumn(Map<Integer, Hit> hits, Path file, List<Token> relation, Token column, int base,
                                  List<Integer> lines, DatabaseType dialect, boolean declaration) {
        var parts = new ArrayList<>(relation);
        parts.add(column);
        add(hits, file, parts, base, lines, dialect, declaration, Kind.COLUMN);
    }

    private static int statementQuery(List<Token> tokens, int start) {
        int depth = 0;
        for (int i = start; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (token.keyword("(")) depth++;
            else if (token.keyword(")")) depth--;
            else if (depth == 0 && SqlCompletionScope.startsQuery(token)) return i;
        }
        return tokens.size();
    }

    private static List<Token> name(List<Token> tokens, int i) {
        var parts = new ArrayList<Token>();
        while (i < tokens.size() && tokens.get(i).name()) {
            parts.add(tokens.get(i));
            if (!at(tokens, i + 1, ".")) break;
            i += 2;
        }
        return parts;
    }

    private static boolean at(List<Token> tokens, int at, String value) {
        return at < tokens.size() && tokens.get(at).keyword(value);
    }

    private static void add(Map<Integer, Hit> hits, Path file, List<Token> parts, int base, List<Integer> lines,
                            DatabaseType dialect, boolean declaration) {
        add(hits, file, parts, base, lines, dialect, declaration, Kind.RELATION);
    }

    private static void add(Map<Integer, Hit> hits, Path file, List<Token> parts, int base, List<Integer> lines,
                            DatabaseType dialect, boolean declaration, Kind kind) {
        if (parts.isEmpty()) return;
        Token last = parts.get(parts.size() - 1);
        int start = base + last.start();
        int index = java.util.Collections.binarySearch(lines, start);
        int line = index >= 0 ? index + 1 : -index - 1;
        String name = String.join(".", parts.stream().map(Token::value).toList());
        List<String> identifiers = parts.stream().map(token -> token.identifier()
                ? token.value() : fold(token.value(), dialect)).toList();
        String key = String.join(String.valueOf((char) 1), identifiers);
        hits.putIfAbsent(start, new Hit(file, name, start, base + last.end(), line, declaration, key, kind, identifiers));
    }

    private static String fold(String name, DatabaseType dialect) {
        return switch (dialect) {
            case ORACLE, H2 -> name.toUpperCase(Locale.ROOT);
            case POSTGRESQL, SQLITE -> name.toLowerCase(Locale.ROOT);
            default -> name;
        };
    }

    private record Installed(Edit edit, byte[] original, String hash) {}

    public static void apply(SqlProjectService project, RenamePlan plan) throws IOException {
        if (plan.catalog != null) throw new IOException(tr("El renombrado requiere volver a verificar el catálogo activo."));
        verifyProject(project, plan.hashes);
        apply(project, plan.edits, plan.hashes);
    }

    public static void apply(SqlProjectService project, RenamePlan plan, JdbcSession active) throws IOException, SQLException {
        if (plan.catalog == null) {
            apply(project, plan);
            return;
        }
        var review = plan.catalog;
        if (review.session() != active || !review.preview().equals(
                routinePreview(review.index(), review.hit(), review.name(), active)))
            throw new IOException(tr("Cambió la firma o el contexto del catálogo desde la vista previa. Vuelve a revisar."));
        verifyProject(project, plan.hashes);
        apply(project, plan.edits, plan.hashes);
    }

    public static void apply(SqlProjectService project, Collection<Edit> edits) throws IOException {
        apply(project, edits, null);
    }

    private static void verifyProject(SqlProjectService project, Map<Path, String> expected) throws IOException {
        var current = readDocuments(project);
        if (!current.keySet().equals(expected.keySet()) || current.entrySet().stream()
                .anyMatch(entry -> !entry.getValue().diskHash().equals(expected.get(entry.getKey()))))
            throw new IOException("Cambió el conjunto de archivos SQL desde la vista previa. Vuelve a revisar.");
    }

    private static void apply(SqlProjectService project, Collection<Edit> edits, Map<Path, String> hashes) throws IOException {
        var written = new ArrayList<Installed>();
        for (var edit : edits) verify(project, edit.file(), edit.hash());
        try {
            for (var edit : edits) {
                Path path = verify(project, edit.file(), edit.hash());
                byte[] original = Files.readAllBytes(path);
                if (!SqlFiles.hash(original).equals(edit.hash()))
                    throw new IOException("El archivo cambió desde la vista previa: " + edit.file());
                String installedHash = SqlFiles.writeBytes(path, encode(edit.after(), original));
                written.add(new Installed(edit, original, installedHash));
            }
            if (hashes != null) {
                var installed = new LinkedHashMap<>(hashes);
                written.forEach(item -> installed.put(item.edit().file(), item.hash()));
                verifyProject(project, installed);
            }
        } catch (IOException failure) {
            for (int i = written.size() - 1; i >= 0; i--) {
                var installed = written.get(i);
                try {
                    Path path = verify(project, installed.edit().file(), installed.hash());
                    SqlFiles.writeBytes(path, installed.original());
                } catch (IOException restore) { failure.addSuppressed(restore); }
            }
            throw failure;
        }
    }

    private static byte[] encode(String text, byte[] original) {
        var charset = java.nio.charset.StandardCharsets.UTF_8;
        int prefix = 0;
        if (original.length >= 3 && (original[0] & 255) == 239 && (original[1] & 255) == 187
                && (original[2] & 255) == 191) prefix = 3;
        else if (original.length >= 2 && (original[0] & 255) == 255 && (original[1] & 255) == 254) {
            prefix = 2;
            charset = java.nio.charset.StandardCharsets.UTF_16LE;
        } else if (original.length >= 2 && (original[0] & 255) == 254 && (original[1] & 255) == 255) {
            prefix = 2;
            charset = java.nio.charset.StandardCharsets.UTF_16BE;
        }
        byte[] contents = text.getBytes(charset);
        byte[] result = java.util.Arrays.copyOf(original, prefix + contents.length);
        System.arraycopy(contents, 0, result, prefix, contents.length);
        return result;
    }

    private static Path verify(SqlProjectService project, Path file, String expected) throws IOException {
        var loaded = project.read(file);
        if (!loaded.diskHash().equals(expected))
            throw new IOException("El archivo cambió desde la vista previa: " + file);
        return loaded.path();
    }
}
