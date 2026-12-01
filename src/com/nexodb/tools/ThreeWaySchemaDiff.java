package com.nexodb.tools;

import com.nexodb.db.MetadataCatalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Compares the connected database, the committed repository and the working
 * tree without applying any SQL or Git operation.
 */
public final class ThreeWaySchemaDiff {
    public enum Status {
        IN_SYNC,
        LOCAL_CHANGED,
        REPOSITORY_CHANGED,
        CONFLICT,
        LOCAL_ONLY,
        REPOSITORY_ONLY,
        BASE_ONLY,
        REVIEW_REQUIRED
    }

    public record Change(String key, String type, String name, Status status,
                         String baseFingerprint, String repositoryFingerprint,
                         String localFingerprint, String detail) {
        public Change {
            key = Objects.toString(key, "");
            type = Objects.toString(type, "").toUpperCase(Locale.ROOT);
            name = Objects.toString(name, "");
            status = Objects.requireNonNull(status, "status");
            baseFingerprint = Objects.toString(baseFingerprint, "");
            repositoryFingerprint = Objects.toString(repositoryFingerprint, "");
            localFingerprint = Objects.toString(localFingerprint, "");
            detail = Objects.toString(detail, "");
        }
    }

    public record Result(List<Change> changes, List<String> warnings) {
        public Result {
            changes = List.copyOf(changes == null ? List.of() : changes);
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
        }

        public Map<String, Change> byKey() {
            Map<String, Change> result = new LinkedHashMap<>();
            changes.forEach(change -> result.put(change.key(), change));
            return Collections.unmodifiableMap(result);
        }

        public long conflicts() { return changes.stream().filter(change -> change.status() == Status.CONFLICT).count(); }
    }

    private ThreeWaySchemaDiff() {}

    /** Compares a snapshot with committed and working repository catalogs. */
    public static Result compare(MetadataCatalog.Snapshot base,
                                 List<SchemaRepositoryReader.Entry> repository,
                                 List<SchemaRepositoryReader.Entry> local) {
        Objects.requireNonNull(base, "base");
        Map<String, SchemaRepositoryReader.Entry> repo = index(repository);
        Map<String, SchemaRepositoryReader.Entry> work = index(local);
        Map<String, String> baseFingerprints = base.objectFingerprints();
        Map<String, String> baseKeys = new LinkedHashMap<>();
        base.schema().objects().keySet().forEach(key -> baseKeys.put(key, key));
        Map<String, String> keys = new LinkedHashMap<>();
        baseKeys.keySet().forEach(key -> keys.put(key, key));
        repo.keySet().forEach(key -> keys.put(key, key));
        work.keySet().forEach(key -> keys.put(key, key));
        List<Change> result = new ArrayList<>();
        for (String key : keys.keySet()) {
            SchemaRepositoryReader.Entry repositoryEntry = repo.get(key);
            SchemaRepositoryReader.Entry localEntry = work.get(key);
            boolean basePresent = baseKeys.containsKey(key);
            result.add(resolve(key, basePresent, baseFingerprints.get(key), repositoryEntry, localEntry));
        }
        result.sort(Comparator.comparing(Change::key));
        List<String> warnings = new ArrayList<>();
        if (!base.relationsComplete()) warnings.add("La comparación de tres vías usa un catálogo base parcial para relaciones.");
        if (result.stream().anyMatch(change -> change.status() == Status.REVIEW_REQUIRED))
            warnings.add("Algunos objetos no tienen DDL introspectable en la base y requieren revisión manual.");
        return new Result(result, warnings);
    }

    private static Change resolve(String key, boolean basePresent, String baseFingerprint,
                                  SchemaRepositoryReader.Entry repository,
                                  SchemaRepositoryReader.Entry local) {
        boolean repositoryPresent = repository != null;
        boolean localPresent = local != null;
        String repositoryFingerprint = repository == null ? "" : repository.fingerprint();
        String localFingerprint = local == null ? "" : local.fingerprint();
        String[] identity = identity(key, repository, local);
        String type = identity[0], name = identity[1];
        if (!basePresent && !repositoryPresent && localPresent)
            return change(key, type, name, Status.LOCAL_ONLY, baseFingerprint, repositoryFingerprint, localFingerprint, "Objeto creado solo en el espacio de trabajo local.");
        if (!basePresent && repositoryPresent && !localPresent)
            return change(key, type, name, Status.REPOSITORY_ONLY, baseFingerprint, repositoryFingerprint, localFingerprint, "Objeto presente en el repositorio, pero no en la base ni en el espacio local.");
        if (basePresent && !repositoryPresent && !localPresent)
            return change(key, type, name, Status.BASE_ONLY, baseFingerprint, repositoryFingerprint, localFingerprint, "Objeto presente solo en la base conectada.");
        if (!basePresent && repositoryPresent && localPresent) {
            if (same(repositoryFingerprint, localFingerprint))
                return change(key, type, name, Status.IN_SYNC, baseFingerprint, repositoryFingerprint, localFingerprint, "Objeto nuevo presente de forma idéntica en repositorio y espacio local.");
            return change(key, type, name, Status.CONFLICT, baseFingerprint, repositoryFingerprint, localFingerprint, "Objeto nuevo modificado de forma distinta en repositorio y espacio local.");
        }
        if (basePresent && repositoryPresent && !localPresent) {
            if (baseFingerprint.isBlank() || repositoryFingerprint.isBlank())
                return change(key, type, name, Status.REVIEW_REQUIRED, baseFingerprint, repositoryFingerprint, localFingerprint,
                        "El objeto falta en el espacio local, pero no hay huellas suficientes para atribuir la eliminación.");
            if (same(baseFingerprint, repositoryFingerprint))
                return change(key, type, name, Status.LOCAL_CHANGED, baseFingerprint, repositoryFingerprint, localFingerprint,
                        "El objeto fue eliminado solo del espacio local; el repositorio aún coincide con la base.");
            return change(key, type, name, Status.CONFLICT, baseFingerprint, repositoryFingerprint, localFingerprint,
                    "El repositorio cambió y el espacio local eliminó el objeto; requiere resolución explícita.");
        }
        if (basePresent && !repositoryPresent && localPresent) {
            if (baseFingerprint.isBlank() || localFingerprint.isBlank())
                return change(key, type, name, Status.REVIEW_REQUIRED, baseFingerprint, repositoryFingerprint, localFingerprint,
                        "El objeto falta en el repositorio, pero no hay huellas suficientes para atribuir la eliminación.");
            if (same(baseFingerprint, localFingerprint))
                return change(key, type, name, Status.REPOSITORY_CHANGED, baseFingerprint, repositoryFingerprint, localFingerprint,
                        "El objeto fue eliminado solo del repositorio; el espacio local aún coincide con la base.");
            return change(key, type, name, Status.CONFLICT, baseFingerprint, repositoryFingerprint, localFingerprint,
                    "El espacio local cambió y el repositorio eliminó el objeto; requiere resolución explícita.");
        }
        if (baseFingerprint.isBlank() || repositoryFingerprint.isBlank() || localFingerprint.isBlank())
            return change(key, type, name, Status.REVIEW_REQUIRED, baseFingerprint, repositoryFingerprint, localFingerprint, "No hay una huella comparable para los tres estados.");
        if (same(repositoryFingerprint, localFingerprint))
            return change(key, type, name, same(baseFingerprint, repositoryFingerprint) ? Status.IN_SYNC : Status.REPOSITORY_CHANGED,
                    baseFingerprint, repositoryFingerprint, localFingerprint,
                    same(baseFingerprint, repositoryFingerprint) ? "Los tres estados son equivalentes." : "Repositorio y espacio local coinciden, pero difieren de la base.");
        if (same(baseFingerprint, repositoryFingerprint))
            return change(key, type, name, Status.LOCAL_CHANGED, baseFingerprint, repositoryFingerprint, localFingerprint, "Solo el espacio local cambió respecto a la base y al repositorio.");
        if (same(baseFingerprint, localFingerprint))
            return change(key, type, name, Status.REPOSITORY_CHANGED, baseFingerprint, repositoryFingerprint, localFingerprint, "Solo el repositorio cambió; el espacio local aún coincide con la base.");
        return change(key, type, name, Status.CONFLICT, baseFingerprint, repositoryFingerprint, localFingerprint, "La base, el repositorio y el espacio local contienen cambios diferentes.");
    }

    private static Change change(String key, String type, String name, Status status,
                                 String baseFingerprint, String repositoryFingerprint,
                                 String localFingerprint, String detail) {
        return new Change(key, type, name, status, baseFingerprint, repositoryFingerprint, localFingerprint, detail);
    }

    private static Map<String, SchemaRepositoryReader.Entry> index(List<SchemaRepositoryReader.Entry> entries) {
        Map<String, SchemaRepositoryReader.Entry> result = new LinkedHashMap<>();
        if (entries != null) entries.forEach(entry -> result.put(entry.key(), entry));
        return result;
    }

    private static String[] identity(String key, SchemaRepositoryReader.Entry repository,
                                     SchemaRepositoryReader.Entry local) {
        SchemaRepositoryReader.Entry value = repository != null ? repository : local;
        if (value != null) return new String[]{value.type(), value.name()};
        int separator = key.indexOf(':');
        return new String[]{separator < 0 ? "" : key.substring(0, separator).toUpperCase(Locale.ROOT), separator < 0 ? key : key.substring(separator + 1)};
    }

    private static boolean same(String left, String right) {
        return !Objects.toString(left, "").isBlank() && Objects.equals(left, right);
    }
}
