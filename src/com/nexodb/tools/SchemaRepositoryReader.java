package com.nexodb.tools;

import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.db.StoredObjectService;
import com.nexodb.model.DatabaseType;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads schema SQL files into a small, dialect-tolerant catalog for review. */
public final class SchemaRepositoryReader {
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?is)\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([^\\s(]+)\\s*\\(");
    private static final Pattern TYPE = Pattern.compile("(?is)^([A-Za-z][A-Za-z0-9_]*(?:\\s+(?:PRECISION|VARYING|CHARACTER))?)(?:\\s*\\((\\d+)(?:\\s*,\\s*(\\d+))?\\))?");
    private static final Pattern DEFAULT = Pattern.compile("(?is)\\bDEFAULT\\s+(.+?)(?=\\s+(?:NOT\\s+NULL|NULL|PRIMARY|UNIQUE|CHECK|REFERENCES|CONSTRAINT)\\b|$)");
    private record Source(Path path, String script) {}
    private record Scope(DatabaseType engine, String catalog, String schema) {
        boolean accepts(List<String> name) {
            if (name.size() < 2) return true;
            return name.size() <= 3 && schema.equals(name.get(name.size() - 2))
                    && (name.size() != 3 || catalog.equals(name.get(0)));
        }
    }

    public record Entry(String type, String name, Path path, String script,
                        Map<String, SchemaMetadataReader.ColumnDef> columns,
                        List<MetadataCatalog.PrimaryKey> primaryKeys,
                        List<MetadataCatalog.ForeignKey> foreignKeys,
                        List<MetadataCatalog.Index> indexes, String fingerprint) {
        public Entry {
            type = Objects.toString(type, "").toUpperCase(Locale.ROOT);
            name = Objects.toString(name, "");
            script = Objects.toString(script, "");
            columns = Map.copyOf(columns == null ? Map.of() : columns);
            primaryKeys = List.copyOf(primaryKeys == null ? List.of() : primaryKeys);
            foreignKeys = List.copyOf(foreignKeys == null ? List.of() : foreignKeys);
            indexes = List.copyOf(indexes == null ? List.of() : indexes);
            fingerprint = Objects.toString(fingerprint, "");
        }

        public String key() { return SchemaMetadataReader.key(type, name); }
    }

    private SchemaRepositoryReader() {}

    public static List<Entry> read(SqlProjectService project) throws Exception {
        return read(project, null, "", "");
    }

    public static List<Entry> read(SqlProjectService project, DatabaseType engine, String catalog,
                                   String schema) throws Exception {
        List<Source> sources = new ArrayList<>();
        for (SqlProjectService.Entry file : project.entries()) {
            if (!file.directory()) sources.add(new Source(file.relative(), project.readProjectFile(file.relative())));
        }
        return readSources(sources, scope(engine, catalog, schema));
    }

    /** Reads the committed schema at a Git revision without modifying the worktree. */
    public static List<Entry> readAtRevision(SqlProjectService project, String revision) throws Exception {
        return readAtRevision(project, revision, null, "", "");
    }

    public static List<Entry> readAtRevision(SqlProjectService project, String revision, DatabaseType engine,
                                             String catalog, String schema) throws Exception {
        List<Source> sources = new ArrayList<>();
        for (Path path : project.filesAtRevision(revision, "schema")) {
            if (path.toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
                sources.add(new Source(path, project.readFileAtRevision(revision, path)));
        }
        return readSources(sources, scope(engine, catalog, schema));
    }

    private static Scope scope(DatabaseType engine, String catalog, String schema) {
        return engine == null || schema == null || schema.isBlank()
                ? null : new Scope(engine, Objects.toString(catalog, ""), schema);
    }

    private static List<Entry> readSources(List<Source> sources, Scope scope) {
        List<Entry> result = new ArrayList<>();
        for (Source file : sources) {
            String portable = file.path().toString().replace('\\', '/');
            String[] parts = portable.split("/");
            if (parts.length < 3 || !parts[0].equalsIgnoreCase("schema")) continue;
            String type = typeFromFolder(parts[1]);
            if (type.isBlank()) continue;
            String name = file.path().getFileName().toString().replaceFirst("(?i)\\.sql$", "");
            String script = file.script();
            if (scope != null) {
                var declared = StoredObjectService.declaredName(script, scope.engine(), type);
                if (!scope.accepts(declared)) continue;
                if (!declared.isEmpty()) name = declared.get(declared.size() - 1);
            }
            Map<String, SchemaMetadataReader.ColumnDef> columns = type.equals("TABLE") ? parseColumns(script) : Map.of();
            List<MetadataCatalog.PrimaryKey> primaryKeys = type.equals("TABLE") ? parsePrimaryKeys(script, name) : List.of();
            List<MetadataCatalog.ForeignKey> foreignKeys = type.equals("TABLE") ? parseForeignKeys(script, name) : List.of();
            List<MetadataCatalog.Index> indexes = type.equals("TABLE") ? parseIndexes(script, name, primaryKeys) : List.of();
            result.add(new Entry(type, name, file.path(), script, columns, primaryKeys, foreignKeys, indexes,
                    fingerprint(type, name, script, columns, primaryKeys, foreignKeys, indexes)));
        }
        result.sort(Comparator.comparing(Entry::key));
        return List.copyOf(result);
    }

    static Map<String, SchemaMetadataReader.ColumnDef> parseColumns(String script) {
        String body = tableBody(script);
        if (body.isBlank()) return Map.of();
        Map<String, SchemaMetadataReader.ColumnDef> columns = new LinkedHashMap<>();
        for (String raw : splitTopLevel(body)) {
            String definition = raw.trim();
            if (definition.isBlank() || isConstraint(definition)) continue;
            String name = identifier(definition);
            if (name.isBlank()) continue;
            String remainder = definition.substring(identifierLength(definition)).trim();
            Matcher type = TYPE.matcher(remainder);
            if (!type.find()) continue;
            String typeName = type.group(1).trim().replaceAll("\\s+", " ");
            int size = number(type.group(2)), decimals = number(type.group(3));
            boolean nullable = !Pattern.compile("(?i)\\bNOT\\s+NULL\\b").matcher(remainder).find();
            Matcher defaultValue = DEFAULT.matcher(remainder);
            String defaultSql = defaultValue.find() ? defaultValue.group(1).trim() : null;
            boolean generated = Pattern.compile("(?i)\\b(?:AUTO_INCREMENT|IDENTITY|GENERATED\\s+ALWAYS\\s+AS\\s+IDENTITY)\\b").matcher(remainder).find();
            columns.put(name.toLowerCase(Locale.ROOT), new SchemaMetadataReader.ColumnDef(name, typeName, size, decimals,
                    nullable, defaultSql, generated ? "YES" : "NO"));
        }
        return columns;
    }

    static List<MetadataCatalog.PrimaryKey> parsePrimaryKeys(String script, String table) {
        String body = tableBody(script); List<MetadataCatalog.PrimaryKey> values = new ArrayList<>();
        Matcher tableKey = Pattern.compile("(?is)(?:CONSTRAINT\\s+([^\\s(]+)\\s+)?PRIMARY\\s+KEY\\s*\\(([^)]*)\\)").matcher(body);
        while (tableKey.find()) { String name = unquote(tableKey.group(1)); if (name.isBlank()) name = "PRIMARY"; addKeyColumns(values, table, name, tableKey.group(2)); }
        for (String raw : splitTopLevel(body)) {
            String definition = raw.trim(); if (isConstraint(definition)) continue;
            String column = identifier(definition);
            if (!column.isBlank() && Pattern.compile("(?i)\\bPRIMARY\\s+KEY\\b").matcher(definition).find())
                values.add(new MetadataCatalog.PrimaryKey(table, "PRIMARY", column, 1));
        }
        values.sort(Comparator.comparingInt(MetadataCatalog.PrimaryKey::sequence).thenComparing(MetadataCatalog.PrimaryKey::column, String.CASE_INSENSITIVE_ORDER));
        return distinctPrimaryKeys(values);
    }

    static List<MetadataCatalog.ForeignKey> parseForeignKeys(String script, String table) {
        String body = tableBody(script); List<MetadataCatalog.ForeignKey> values = new ArrayList<>();
        Matcher matcher = Pattern.compile("(?is)(?:CONSTRAINT\\s+([^\\s(]+)\\s+)?FOREIGN\\s+KEY\\s*\\(([^)]*)\\)\\s+REFERENCES\\s+([^\\s(]+)\\s*\\(([^)]*)\\)").matcher(body);
        while (matcher.find()) {
            String name = unquote(matcher.group(1)); if (name.isBlank()) name = "FK_" + table;
            List<String> local = identifiers(matcher.group(2)), referenced = identifiers(matcher.group(4));
            for (int i = 0; i < Math.min(local.size(), referenced.size()); i++)
                values.add(new MetadataCatalog.ForeignKey(name, table, local.get(i), unquote(matcher.group(3)), referenced.get(i), i + 1, (short) 0, (short) 0));
        }
        values.sort(Comparator.comparing(MetadataCatalog.ForeignKey::name, String.CASE_INSENSITIVE_ORDER).thenComparingInt(MetadataCatalog.ForeignKey::sequence));
        return values;
    }

    static List<MetadataCatalog.Index> parseIndexes(String script, String table, List<MetadataCatalog.PrimaryKey> primaryKeys) {
        String body = tableBody(script); List<MetadataCatalog.Index> values = new ArrayList<>();
        primaryKeys.forEach(value -> values.add(new MetadataCatalog.Index(value.name(), table, value.column(), value.sequence(), true, true)));
        Matcher matcher = Pattern.compile("(?is)(?:(UNIQUE)\\s+)?(?:INDEX|KEY)\\s*([^\\s(]*)\\s*\\(([^)]*)\\)").matcher(body);
        while (matcher.find()) {
            String before = body.substring(0, matcher.start()).trim();
            if (before.matches("(?is).*PRIMARY\\s*$")) continue;
            String name = unquote(matcher.group(2)); if (name.isBlank()) name = "IDX_" + table + "_" + (values.size() + 1);
            boolean unique = matcher.group(1) != null;
            List<String> columns = identifiers(matcher.group(3));
            for (int i = 0; i < columns.size(); i++) values.add(new MetadataCatalog.Index(name, table, columns.get(i), i + 1, unique, "PRIMARY".equalsIgnoreCase(name)));
        }
        values.sort(Comparator.comparing(MetadataCatalog.Index::name, String.CASE_INSENSITIVE_ORDER).thenComparingInt(MetadataCatalog.Index::sequence));
        return values;
    }

    private static void addKeyColumns(List<MetadataCatalog.PrimaryKey> target, String table, String name, String columns) {
        List<String> names = identifiers(columns); for (int i = 0; i < names.size(); i++) target.add(new MetadataCatalog.PrimaryKey(table, name, names.get(i), i + 1));
    }

    private static List<MetadataCatalog.PrimaryKey> distinctPrimaryKeys(List<MetadataCatalog.PrimaryKey> values) {
        Map<String, MetadataCatalog.PrimaryKey> unique = new LinkedHashMap<>();
        values.forEach(value -> unique.put(value.name().toLowerCase(Locale.ROOT) + ":" + value.sequence(), value));
        return List.copyOf(unique.values());
    }

    private static List<String> identifiers(String value) { List<String> values = new ArrayList<>(); for (String item : value.split(",")) { String clean = unquote(item.trim()); if (!clean.isBlank()) values.add(clean); } return values; }
    private static String unquote(String value) { if (value == null) return ""; String clean = value.trim(); if (clean.contains(".")) clean = clean.substring(clean.lastIndexOf('.') + 1).trim(); if (clean.length() >= 2 && ((clean.startsWith("`") && clean.endsWith("`")) || (clean.startsWith("\"") && clean.endsWith("\"")) || (clean.startsWith("[") && clean.endsWith("]")))) clean = clean.substring(1, clean.length() - 1); return clean; }

    private static String tableBody(String script) {
        Matcher matcher = CREATE_TABLE.matcher(Objects.toString(script, ""));
        if (!matcher.find()) return "";
        int start = matcher.end(), depth = 1;
        boolean single = false, doubleQuote = false, backtick = false;
        for (int i = start; i < script.length(); i++) {
            char c = script.charAt(i);
            if (c == '\\' && i + 1 < script.length()) { i++; continue; }
            if (c == '\'' && !doubleQuote && !backtick) single = !single;
            else if (c == '"' && !single && !backtick) doubleQuote = !doubleQuote;
            else if (c == '`' && !single && !doubleQuote) backtick = !backtick;
            else if (!single && !doubleQuote && !backtick) {
                if (c == '(') depth++;
                else if (c == ')' && --depth == 0) return script.substring(start, i);
            }
        }
        return "";
    }

    private static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        int start = 0, depth = 0;
        boolean single = false, doubleQuote = false, backtick = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) { i++; continue; }
            if (c == '\'' && !doubleQuote && !backtick) single = !single;
            else if (c == '"' && !single && !backtick) doubleQuote = !doubleQuote;
            else if (c == '`' && !single && !doubleQuote) backtick = !backtick;
            else if (!single && !doubleQuote && !backtick) {
                if (c == '(') depth++;
                else if (c == ')') depth--;
                else if (c == ',' && depth == 0) { parts.add(text.substring(start, i)); start = i + 1; }
            }
        }
        parts.add(text.substring(start));
        return parts;
    }

    private static boolean isConstraint(String definition) {
        return definition.matches("(?is)^(?:CONSTRAINT|PRIMARY\\s+KEY|FOREIGN\\s+KEY|UNIQUE(?:\\s+KEY)?|CHECK|INDEX|KEY|FULLTEXT|SPATIAL)\\b.*");
    }

    private static String identifier(String definition) {
        int length = identifierLength(definition);
        if (length == 0) return "";
        String value = definition.substring(0, length).trim();
        if ((value.startsWith("`") && value.endsWith("`")) || (value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("[") && value.endsWith("]"))) value = value.substring(1, value.length() - 1);
        return value;
    }

    private static int identifierLength(String definition) {
        String value = definition.trim();
        if (value.isBlank()) return 0;
        char first = value.charAt(0);
        if (first == '`' || first == '"') { int end = value.indexOf(first, 1); return end < 0 ? 0 : end + 1; }
        if (first == '[') { int end = value.indexOf(']', 1); return end < 0 ? 0 : end + 1; }
        int index = 0;
        while (index < value.length() && !Character.isWhitespace(value.charAt(index))) index++;
        return index;
    }

    private static int number(String value) { try { return value == null ? 0 : Integer.parseInt(value); } catch (NumberFormatException ignored) { return 0; } }

    private static String typeFromFolder(String folder) {
        return switch (folder.toLowerCase(Locale.ROOT)) {
            case "tables" -> "TABLE";
            case "views", "materialized_views" -> "VIEW";
            case "procedures" -> "PROCEDURE";
            case "functions" -> "FUNCTION";
            case "triggers" -> "TRIGGER";
            case "sequences" -> "SEQUENCE";
            case "packages" -> "PACKAGE";
            case "types" -> "TYPE";
            default -> "";
        };
    }

    private static String fingerprint(String type, String name, String script,
                                      Map<String, SchemaMetadataReader.ColumnDef> columns,
                                      List<MetadataCatalog.PrimaryKey> primaryKeys,
                                      List<MetadataCatalog.ForeignKey> foreignKeys,
                                      List<MetadataCatalog.Index> indexes) {
        StringBuilder normalized = new StringBuilder(type).append('|').append(name.toLowerCase(Locale.ROOT));
        if (columns.isEmpty()) normalized.append('|').append(script.replaceAll("(?s)--.*?(?:\\R|$)", "")
                .replaceAll("/\\*.*?\\*/", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT));
        else columns.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                normalized.append('|').append(entry.getKey()).append('=').append(entry.getValue().normalized()));
        primaryKeys.forEach(value -> normalized.append("|pk:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column()));
        foreignKeys.forEach(value -> normalized.append("|fk:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column()).append("->").append(value.referencedTable()).append('.').append(value.referencedColumn()));
        indexes.forEach(value -> normalized.append("|idx:").append(value.name()).append(':').append(value.sequence()).append(':').append(value.column()).append(':').append(value.unique()));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format(Locale.ROOT, "%02x", value));
            return hex.toString();
        } catch (Exception error) { throw new IllegalStateException("No se pudo crear la huella del archivo SQL", error); }
    }
}
