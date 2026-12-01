package com.nexodb.db;

import java.util.Objects;

/** Factory for the adapter boundary used by UI and non-Swing services. */
public final class DatabaseAdapters {
    private DatabaseAdapters() { }

    public static DatabaseAdapter forSession(JdbcSession session) {
        Objects.requireNonNull(session, "session");
        return new JdbcDatabaseAdapter(session);
    }
}
