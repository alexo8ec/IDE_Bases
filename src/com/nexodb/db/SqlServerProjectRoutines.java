package com.nexodb.db;

import com.nexodb.db.SqlProjectSymbols.Hit;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.IOException;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.nexodb.util.I18n.tr;

/** Binds a schema-qualified source rename to a SQL Server function in the active catalog. */
final class SqlServerProjectRoutines {
    private static final DatabaseType DIALECT = DatabaseType.SQLSERVER;
    private static final Set<String> CONTROL_FLOW = Set.of("BEGIN", "IF", "ELSE", "WHILE", "GOTO", "RETURN", "THROW");
    private SqlServerProjectRoutines() {}

    record Function(int objectId, String schema, String name, String definitionHash) {}
    record Catalog(int id, String name) {}
    private record ProjectScope(Catalog active, List<Catalog> consumers, List<Hit> hits) {}
    record Preview(SqlServerRoutineSignatures.Context context, Function function, Catalog active,
                   List<Catalog> consumers, List<Hit> hits,
                   SqlServerFunctionRenameSql.Scripts scripts)
            implements SqlProjectSymbols.RoutinePreview {
        @Override public String sql() { return scripts.install(); }
        @Override public String retirementSql() { return scripts.retire(); }
    }

    static Preview preview(SqlProjectSymbols.Index index, Hit selected, String newName, JdbcSession origin)
            throws SQLException, IOException {
        if (!origin.supportsReadOnlySibling() || selected.identifiers().size() < 2 || selected.identifiers().size() > 3
                || selected.kind() != SqlProjectSymbols.Kind.FUNCTION)
            throw new IOException(tr("Califica la función con su esquema y selecciona una conexión SQL Server activa."));
        int last = selected.identifiers().size() - 1;
        String schema = selected.identifiers().get(last - 1), name = selected.identifiers().get(last);
        var context = SqlServerRoutineSignatures.context(origin);
        requireQuotedIdentifiers(origin);
        try (var reader = origin.openAuxiliary(true)) {
            if (!context.equals(SqlServerRoutineSignatures.context(reader))) throw changed();
            requireQuotedIdentifiers(reader);
            var function = read(reader, schema, name, newName);
            if (!function.schema().equals(schema) || !function.name().equals(name))
                throw spelling(schema, name);
            verifySpellings(index, reader, function, newName);
            var scope = reviewScope(index, reader, context, selected, function, newName);
            var scripts = newName == null ? SqlServerFunctionRenameSql.Scripts.absent()
                    : SqlServerFunctionRenameSql.prepare(reader, context, function, newName, scope.consumers());
            if (!context.equals(SqlServerRoutineSignatures.context(origin))) throw changed();
            requireQuotedIdentifiers(origin);
            return new Preview(context, function, scope.active(), scope.consumers(), scope.hits(), scripts);
        } catch (IOException | SQLException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new SQLException(tr("No se pudo cerrar la lectura auxiliar del catálogo."), failure);
        }
    }

    private static ProjectScope reviewScope(SqlProjectSymbols.Index index, JdbcSession reader,
                                            SqlServerRoutineSignatures.Context context, Hit selected,
                                            Function function, String newName) throws IOException, SQLException {
        var catalogs = new HashMap<String, Catalog>();
        var active = catalog(reader, catalogs, context.catalog());
        var hits = new ArrayList<Hit>();
        var consumers = new LinkedHashSet<Catalog>();
        var byFile = new HashMap<java.nio.file.Path, Map<Integer, Hit>>();
        for (var hit : index.hits()) {
            var parts = hit.identifiers();
            int last = parts.size() - 1;
            if (hit.kind() == SqlProjectSymbols.Kind.FUNCTION && last >= 1
                    && parts.get(last - 1).equals(function.schema())
                    && (parts.get(last).equals(function.name()) || parts.get(last).equals(newName)))
                byFile.computeIfAbsent(hit.file(), ignored -> new HashMap<>()).put(hit.start(), hit);
        }
        for (var document : index.documents().entrySet()) {
            var references = byFile.getOrDefault(document.getKey(), Map.of());
            var current = active;
            int batch = -1;
            boolean controlFlow = false;
            try (var script = new SqlScriptReader(new StringReader(document.getValue().text()), DIALECT)) {
                for (var statement = script.next(); statement != null; statement = script.next()) {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                    String sql = statement.sql();
                    var tokens = QueryEditSupport.tokenize(sql, DIALECT);
                    if (tokens.isEmpty()) continue;
                    if (batch != script.statementBatch()) {
                        batch = script.statementBatch();
                        controlFlow = false;
                    }
                    if (tokens.size() == 2 && tokens.get(0).keyword("USE") && tokens.get(1).name()) {
                        if (controlFlow) throw uncertain(document.getKey().toString());
                        current = catalog(reader, catalogs, tokens.get(1).value());
                        continue;
                    }
                    if (sql.contains("$(") || tokens.stream().anyMatch(token -> token.keyword("USE"))
                            || hasClientDirective(sql, tokens)) throw uncertain(document.getKey().toString());
                    controlFlow |= tokens.stream().anyMatch(token ->
                            !token.identifier() && CONTROL_FLOW.contains(token.value().toUpperCase(Locale.ROOT)));
                    int offset = Math.toIntExact(script.statementOffset());
                    for (var token : tokens) {
                        var hit = references.get(offset + token.start());
                        if (hit == null) continue;
                        var parts = hit.identifiers();
                        if (parts.size() > 3) throw uncertain(hit.file().toString());
                        var target = parts.size() == 2 ? current : catalog(reader, catalogs, parts.get(0));
                        if (!active.equals(target)) continue;
                        if (parts.size() == 3 && SqlCompletionScope.visibleBlocks(tokens, token.start(), DIALECT).stream()
                                .anyMatch(block -> block.sources().stream()
                                        .anyMatch(source -> source.qualifier().value().equalsIgnoreCase(parts.get(0)))))
                            throw uncertain(hit.file().toString());
                        if (parts.get(parts.size() - 1).equals(newName) && !newName.equals(function.name()))
                            throw new IOException(tr("El nuevo nombre ya aparece en ese ámbito."));
                        hits.add(hit);
                        if (!current.equals(active)) consumers.add(current);
                    }
                }
            }
        }
        if (!hits.contains(selected))
            throw new IOException(tr("Selecciona una referencia a la función de la base activa de SQL Server."));
        if (newName != null && hits.stream().filter(Hit::declaration).count() != 1)
            throw new IOException(tr("Se requiere una definición única en la base revisada del proyecto."));
        hits.sort(Comparator.comparing(Hit::declaration).reversed()
                .thenComparing(hit -> hit.file().toString()).thenComparingInt(Hit::start));
        return new ProjectScope(active, consumers.stream().sorted(Comparator.comparing(Catalog::name)).toList(),
                List.copyOf(hits));
    }

    private static Catalog catalog(JdbcSession reader, Map<String, Catalog> known, String name)
            throws SQLException, IOException {
        var previous = known.get(name);
        if (previous != null) return previous;
        try (var query = reader.connection().prepareStatement("""
                SELECT selected.id, DB_NAME(selected.id)
                FROM (SELECT DB_ID(?) AS id) selected
                WHERE selected.id IS NOT NULL
                """)) {
            query.setQueryTimeout(5);
            query.setNString(1, name);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getString(2) == null) throw uncertain(name);
                var catalog = new Catalog(rows.getInt(1), rows.getString(2));
                known.put(name, catalog);
                return catalog;
            }
        }
    }

    private static boolean hasClientDirective(String sql, List<QueryEditSupport.Token> tokens) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            var token = tokens.get(i);
            if (!token.keyword(":") && !(token.keyword("!") && tokens.get(i + 1).keyword("!"))) continue;
            int line = sql.lastIndexOf('\n', token.start() - 1) + 1;
            if (sql.substring(line, token.start()).isBlank()) return true;
        }
        return false;
    }

    private static IOException uncertain(String scope) {
        return new IOException(tr("No se pudo verificar la base o el contexto de una referencia en") + " " + scope);
    }

    private static Function read(JdbcSession reader, String schema, String name, String newName)
            throws SQLException, IOException {
        try (var query = reader.connection().prepareStatement("""
                SELECT o.object_id, s.name, o.name, m.definition,
                       CASE WHEN EXISTS (SELECT 1 FROM sys.objects other
                           WHERE other.schema_id = o.schema_id AND other.name = ?) THEN 1 ELSE 0 END,
                       (SELECT compatibility_level FROM sys.databases WHERE database_id = DB_ID()),
                       SQL_VARIANT_PROPERTY(CAST(o.name AS sql_variant), 'Collation'),
                       DATABASEPROPERTYEX(DB_NAME(), 'Collation')
                FROM sys.objects o JOIN sys.schemas s ON s.schema_id = o.schema_id
                JOIN sys.sql_modules m ON m.object_id = o.object_id
                WHERE s.name = ? AND o.name = ? AND o.type IN ('FN', 'IF', 'TF')
                """)) {
            query.setQueryTimeout(5);
            query.setNString(1, newName);
            query.setNString(2, schema);
            query.setNString(3, name);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getString(4) == null)
                    throw new IOException(tr("Se requiere una función de SQL Server con definición visible en el catálogo activo."));
                if (rows.getInt(6) < 130)
                    throw new IOException(tr("La revisión de nombres requiere compatibilidad 130 o superior en SQL Server."));
                String catalogCollation = rows.getString(7);
                if (catalogCollation == null || !catalogCollation.equalsIgnoreCase(rows.getString(8)))
                    throw new IOException(tr("La revisión requiere la misma intercalación en la base y el catálogo."));
                if (newName != null && (newName.length() > 128 || rows.getBoolean(5)))
                    throw new IOException(tr("El nombre nuevo ya existe en el catálogo o supera el límite de SQL Server."));
                return new Function(rows.getInt(1), rows.getString(2), rows.getString(3), SqlFiles.hash(rows.getString(4)));
            }
        }
    }

    private static void verifySpellings(SqlProjectSymbols.Index index, JdbcSession reader, Function function,
                                        String newName) throws SQLException, IOException {
        var variants = new LinkedHashSet<String>();
        for (var document : index.documents().entrySet()) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            // Literal values stay local. Dynamic commands are checked separately by the project index.
            String text = document.getValue().text();
            var tokens = QueryEditSupport.tokenize(text, DIALECT);
            for (int i = 0; i < tokens.size(); i++) {
                var token = tokens.get(i);
                if (token.keyword("SET") && i + 2 < tokens.size() && tokens.get(i + 1).keyword("QUOTED_IDENTIFIER")
                        && tokens.get(i + 2).keyword("OFF")) throw quotedIdentifierError();
                if (token.keyword("GO") && i + 1 < tokens.size() && countedBatch(text, token, tokens.get(i + 1)))
                    throw uncertain(document.getKey().toString());
                if (token.name()) addVariant(variants, token.value(), function);
            }
        }
        if (variants.isEmpty()) return;
        try (var query = reader.connection().prepareStatement("""
                SELECT TOP (1) variant.value
                FROM OPENJSON(?) variant
                JOIN sys.objects o ON o.object_id = ?
                JOIN sys.schemas s ON s.schema_id = o.schema_id
                WHERE variant.value COLLATE DATABASE_DEFAULT = o.name
                   OR variant.value COLLATE DATABASE_DEFAULT = s.name
                   OR variant.value COLLATE DATABASE_DEFAULT = ?
                """)) {
            query.setQueryTimeout(5);
            query.setNString(1, Json.stringify(variants));
            query.setInt(2, function.objectId());
            query.setNString(3, newName);
            try (var rows = query.executeQuery()) {
                if (rows.next()) throw spelling(function.schema(), function.name());
            }
        }
    }

    private static boolean countedBatch(String text, QueryEditSupport.Token go, QueryEditSupport.Token count) {
        if (count.identifier() || !count.value().matches("[0-9]+") || count.value().matches("0*1")) return false;
        int start = text.lastIndexOf('\n', go.start() - 1) + 1;
        int end = text.indexOf('\n', go.end());
        return (end < 0 || count.end() <= end) && text.substring(start, go.start()).isBlank()
                && text.substring(count.end(), end < 0 ? text.length() : end).isBlank();
    }

    private static void addVariant(LinkedHashSet<String> variants, String name, Function function) throws IOException {
        if (!name.equals(function.name()) && !name.equals(function.schema()) && variants.add(name) && variants.size() > 8_192)
            throw new IOException(tr("El proyecto supera el límite de nombres de la revisión de SQL Server."));
    }

    private static IOException spelling(String schema, String name) {
        return new IOException(tr("Usa los nombres exactos del catálogo y revisa las variantes en el proyecto.")
                + " " + JdbcDatabaseContext.quote(schema, DIALECT) + "." + JdbcDatabaseContext.quote(name, DIALECT));
    }

    private static void requireQuotedIdentifiers(JdbcSession session) throws SQLException, IOException {
        var connection = session.connection();
        synchronized (connection) {
            try (var query = connection.prepareStatement("SELECT SESSIONPROPERTY('QUOTED_IDENTIFIER')")) {
                query.setQueryTimeout(5);
                try (var rows = query.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) != 1) throw quotedIdentifierError();
                }
            }
        }
    }

    private static IOException quotedIdentifierError() {
        return new IOException(tr("La revisión del proyecto de SQL Server requiere QUOTED_IDENTIFIER ON."));
    }

    private static SQLException changed() {
        return new SQLException(tr("La lectura auxiliar no comparte la base o el usuario activo de SQL Server."));
    }
}
