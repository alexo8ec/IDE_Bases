package com.nexodb.util;

import com.nexodb.model.ConnectionProfile;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

/** Persists only environment-to-profile bindings; credentials never leave SecretStore. */
public final class MigrationEnvironmentStore {
    public static final String LABORATORIO = "laboratorio";
    public static final String STAGING = "staging";
    public static final String PRODUCCION = "produccion";
    private static final String[] ENVIRONMENTS = {LABORATORIO, STAGING, PRODUCCION};
    private final Preferences node;

    public MigrationEnvironmentStore() {
        node = Preferences.userRoot().node("com/nexodb/studio/migration-environments");
    }

    public static MigrationEnvironmentStore configured() { return new MigrationEnvironmentStore(); }

    public Map<String, String> bindings() {
        Map<String, String> result = new LinkedHashMap<>();
        for (String environment : ENVIRONMENTS) {
            String profile = safe(node.get(environment, ""));
            if (!profile.isBlank()) result.put(environment, profile);
        }
        return Map.copyOf(result);
    }

    public String profileId(String environment) {
        return safe(node.get(normalize(environment), ""));
    }

    public void bind(String environment, ConnectionProfile profile) {
        if (profile == null || profile.id().isBlank()) return;
        String key = normalize(environment);
        if (!isEnvironment(key)) return;
        node.put(key, profile.id());
    }

    public void clear(String environment) {
        String key = normalize(environment);
        if (isEnvironment(key)) node.remove(key);
    }

    public static boolean isEnvironment(String value) {
        return LABORATORIO.equals(value) || STAGING.equals(value) || PRODUCCION.equals(value);
    }

    private static String normalize(String value) { return safe(value).toLowerCase(Locale.ROOT); }
    private static String safe(String value) { return value == null ? "" : value.trim(); }
}
