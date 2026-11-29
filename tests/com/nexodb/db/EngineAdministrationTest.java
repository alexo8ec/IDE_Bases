package com.nexodb.db;

import com.nexodb.model.DatabaseType;

public final class EngineAdministrationTest {
    public static void main(String[] args) {
        require(EngineAdministration.versionSql(DatabaseType.MYSQL).contains("VERSION"), "MySQL version probe missing");
        require(EngineAdministration.probes(DatabaseType.POSTGRESQL).stream().anyMatch(p -> p.name().contains("Replicación")), "PostgreSQL replication probe missing");
        require(EngineAdministration.probes(DatabaseType.SQLITE).stream().anyMatch(p -> p.name().contains("journal")), "SQLite journal probe missing");
        require(EngineAdministration.probes(DatabaseType.ORACLE).stream().anyMatch(p -> p.sql().contains("v$session")), "Oracle session probe missing");
        System.out.println("EngineAdministrationTest: OK (probes and safe dialect coverage)");
    }
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
}
