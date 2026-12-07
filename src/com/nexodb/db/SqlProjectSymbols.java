package com.nexodb.db;

import com.nexodb.db.QueryEditSupport.Token;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Index of relation declarations and references with dialect-aware identifier ranges. */
public final class SqlProjectSymbols {
    private SqlProjectSymbols() {}

    public record Hit(Path file, String name, int start, int end, int line, boolean declaration, String key) {
        @Override public String toString() {
            return name + " · " + file + ":" + line + " · " + (declaration ? "Definición" : "Referencia");
        }
    }

    public record Edit(Path file, String hash, String before, String after) {}
    public record Index(List<Hit> hits, Map<Path, SqlFiles.Loaded> documents) {
        public Index { hits = List.copyOf(hits); documents = Map.copyOf(documents); }

        public List<Edit> rename(Hit selection, String name, DatabaseType dialect) throws IOException {
            if (!name.matches("[\\p{L}_][\\p{L}\\p{N}_]*"))
                throw new IOException("Indica un identificador simple como nombre nuevo.");
            String key = selection.key();
            if (key.indexOf('\u0001') < 0) throw new IOException("Califica la tabla con su esquema antes de renombrar entre archivos.");
            var definitions = hits.stream().filter(h -> h.key().equals(key) && h.declaration()).toList();
            if (definitions.size() != 1)
                throw new IOException("Se requiere una sola definición de la tabla o vista en el proyecto.");
            Hit definition = definitions.get(0);
            char opening = documents.get(definition.file()).text().charAt(definition.start());
            boolean quoted = opening == '"' || opening == '`' || opening == '[';
            String spelling = quoted ? name : fold(name, dialect);
            String replacement = JdbcDatabaseContext.quote(spelling, dialect);
            String renamed = key.substring(0, key.lastIndexOf((char) 1) + 1) + spelling;
            if (!renamed.equals(key) && hits.stream().anyMatch(h -> h.key().equals(renamed)))
                throw new IOException("El nuevo nombre ya aparece en ese esquema.");
            String leaf = key.substring(key.lastIndexOf('\u0001') + 1);
            if (hits.stream().anyMatch(hit -> hit.key().equals(leaf)))
                throw new IOException("Hay referencias sin calificar con el mismo nombre. Indica su esquema y vuelve a revisar.");
            var groups = new LinkedHashMap<Path, List<Hit>>();
            for (var hit : hits) if (hit.key().equals(key)) groups.computeIfAbsent(hit.file(), ignored -> new ArrayList<>()).add(hit);
            checkUnindexedUses(key, leaf, groups, dialect);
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

        private void checkUnindexedUses(String key, String leaf, Map<Path, List<Hit>> groups, DatabaseType dialect)
                throws IOException {
            for (var document : documents.entrySet()) {
                var ranges = groups.getOrDefault(document.getKey(), List.of()).stream().map(Hit::start)
                        .collect(java.util.stream.Collectors.toSet());
                var tokens = QueryEditSupport.tokenize(document.getValue().text(), dialect);
                for (int i = 0; i + 2 < tokens.size(); i++) {
                    if (!tokens.get(i).name() || !at(tokens, i + 1, ".")) continue;
                    var parts = name(tokens, i);
                    for (int n = 1; n < parts.size(); n++) {
                        Token last = parts.get(n);
                        if (objectKey(parts.subList(0, n + 1), dialect).equals(key) && !ranges.contains(last.start()))
                            throw new IOException("Hay una referencia fuera del alcance del renombrado en " + document.getKey());
                    }
                    Token first = parts.get(0);
                    if (objectKey(List.of(first), dialect).equals(leaf))
                        throw new IOException("Hay un calificador con el nombre anterior en " + document.getKey() + ". Usa un alias.");
                }
            }
        }

    }

    public static Index index(SqlProjectService project, DatabaseType dialect) throws IOException {
        var documents = new LinkedHashMap<Path, SqlFiles.Loaded>();
        long total = 0;
        for (var entry : project.entries()) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            Path path = entry.relative();
            if (entry.directory() || !path.toString().toLowerCase(Locale.ROOT).endsWith(".sql")) continue;
            long bytes = Files.size(project.root().resolve(path));
            if (documents.size() >= 512 || bytes > 2_000_000 || (total += bytes) > 8_000_000)
                throw new IOException("El proyecto SQL supera el límite del índice de símbolos.");
            documents.put(path, project.read(path));
        }
        return index(documents, dialect);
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
                    if (tokens.get(0).keyword("CREATE")) {
                        int object = 1;
                        if (at(tokens, object, "OR") && at(tokens, object + 1, "REPLACE")) object += 2;
                        if (at(tokens, object, "MATERIALIZED")) object++;
                        if (at(tokens, object, "TABLE") || at(tokens, object, "VIEW")) {
                            int start = object + 1;
                            if (at(tokens, start, "IF") && at(tokens, start + 1, "NOT") && at(tokens, start + 2, "EXISTS")) start += 3;
                            add(found, file.getKey(), name(tokens, start), base, lineStarts, dialect, true);
                            queryStart = statementQuery(tokens, start);
                        } else {
                            // Routine bodies and client-specific delimiters need their own parser.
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
                    hits.addAll(found.values());
                }
            }
        }
        return new Index(hits, documents);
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
        if (parts.isEmpty()) return;
        Token last = parts.get(parts.size() - 1);
        int start = base + last.start();
        int index = java.util.Collections.binarySearch(lines, start);
        int line = index >= 0 ? index + 1 : -index - 1;
        String name = String.join(".", parts.stream().map(Token::value).toList());
        String key = objectKey(parts, dialect);
        hits.putIfAbsent(start, new Hit(file, name, start, base + last.end(), line, declaration, key));
    }

    private static String objectKey(List<Token> parts, DatabaseType dialect) {
        return String.join(String.valueOf((char) 1), parts.stream().map(token -> token.identifier()
                ? token.value() : fold(token.value(), dialect)).toList());
    }

    private static String fold(String name, DatabaseType dialect) {
        return switch (dialect) {
            case ORACLE, H2 -> name.toUpperCase(Locale.ROOT);
            default -> name.toLowerCase(Locale.ROOT);
        };
    }

    private record Installed(Edit edit, byte[] original, String hash) {}

    public static void apply(SqlProjectService project, Collection<Edit> edits) throws IOException {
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
