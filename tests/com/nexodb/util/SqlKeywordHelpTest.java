package com.nexodb.util;

import com.nexodb.model.DatabaseType;

public final class SqlKeywordHelpTest {
    public static void main(String[] args) {
        require(SqlKeywordHelp.find("coalesce", DatabaseType.MYSQL) != null, "Common function was not found");
        require(SqlKeywordHelp.tooltip("COALESCE", DatabaseType.MYSQL).contains("expression1"), "COALESCE syntax missing");
        require(SqlKeywordHelp.find("ifnull", DatabaseType.MYSQL) != null, "MySQL function was not found");
        require(SqlKeywordHelp.find("nvl", DatabaseType.ORACLE) != null, "Oracle function was not found");
        require(SqlKeywordHelp.find("strftime", DatabaseType.SQLITE) != null, "SQLite function was not found");
        require(SqlKeywordHelp.find("$match", DatabaseType.MONGODB) != null, "MongoDB operator was not found");
        require(SqlKeywordHelp.find("columna_inexistente", DatabaseType.MYSQL) == null, "Unknown identifier returned help");
        System.out.println("SqlKeywordHelpTest: OK");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
