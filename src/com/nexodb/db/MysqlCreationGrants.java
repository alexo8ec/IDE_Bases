package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Evaluates grants needed for a scheduled copy whose destination tables do not yet exist. */
final class MysqlCreationGrants {
    enum Privilege { CREATE, INSERT, ALTER, INDEX, REFERENCES }
    private enum Access { ALLOWED, MISSING, AMBIGUOUS }

    private record Grant(String schema, String table, boolean revoke, boolean all,
                         Privilege privilege, List<String> columns) {
        boolean allows(Privilege required, String column) {
            return all || privilege == required && (columns.isEmpty() || column != null
                    && columns.stream().anyMatch(column::equalsIgnoreCase));
        }
    }

    private final List<List<Grant>> accounts;
    private final boolean partialRevokes;
    private final boolean ignoreCase;

    private MysqlCreationGrants(List<List<Grant>> accounts, boolean partialRevokes, boolean ignoreCase) {
        this.accounts = accounts;
        this.partialRevokes = partialRevokes;
        this.ignoreCase = ignoreCase;
    }

    static MysqlCreationGrants read(JdbcSession session) throws SQLException {
        DatabaseType type = session.effectiveType();
        var accounts = new LinkedHashMap<String, List<Grant>>();
        boolean partial = false;
        boolean caseInsensitive = false;
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(5);
            try (var variables = statement.executeQuery("SHOW VARIABLES WHERE Variable_name IN ('partial_revokes','lower_case_table_names')")) {
                while (variables.next()) {
                    if ("partial_revokes".equalsIgnoreCase(variables.getString(1)))
                        partial = "ON".equalsIgnoreCase(variables.getString(2));
                    else caseInsensitive = !"0".equals(variables.getString(2));
                }
            }
            // The unqualified form includes the active role graph. MariaDB emits its grants per principal.
            try (var rows = statement.executeQuery("SHOW GRANTS")) {
                while (rows.next()) parse(rows.getString(1), type, accounts);
            }
        }
        return new MysqlCreationGrants(List.copyOf(accounts.values()), partial, caseInsensitive);
    }

    void require(Privilege privilege, String schema, String table, String column) throws SQLException {
        boolean uncertain = false;
        for (var grants : accounts) {
            var access = permits(grants, privilege, schema, table, column);
            if (access == Access.ALLOWED) return;
            uncertain |= access == Access.AMBIGUOUS;
        }
        String scope = MysqlTableDesign.quote(schema) + "." + MysqlTableDesign.quote(table);
        if (column != null) scope += "." + MysqlTableDesign.quote(column);
        throw new ScheduledMigrationAccess.Denied(uncertain
                ? "verificar " + privilege + " con concesiones de base superpuestas" : privilege.name(), scope);
    }

    private Access permits(List<Grant> grants, Privilege needed, String schema, String table, String column) {
        boolean restricted = grants.stream().anyMatch(grant -> grant.revoke() && grant.schema() != null
                && grant.table() == null && matches(grant.schema(), schema) && grant.allows(needed, column));
        if (!restricted && grants.stream().anyMatch(grant -> !grant.revoke() && grant.schema() == null
                && grant.allows(needed, column))) return Access.ALLOWED;
        if (grants.stream().anyMatch(grant -> !grant.revoke() && grant.schema() != null && grant.table() != null
                && matches(grant.schema(), schema) && matches(grant.table(), table) && grant.allows(needed, column))) return Access.ALLOWED;

        var matched = grants.stream().filter(grant -> !grant.revoke() && grant.schema() != null && grant.table() == null
                && schemaMatches(grant.schema(), schema)).toList();
        var exact = matched.stream().filter(grant -> partialRevokes || !UserAdministration.hasMysqlWildcard(grant.schema())).toList();
        if (!exact.isEmpty())
            return exact.stream().anyMatch(grant -> grant.allows(needed, column)) ? Access.ALLOWED : Access.MISSING;
        // The server can choose the first overlapping wildcard grant. SHOW GRANTS does not preserve grant order.
        var patterns = new LinkedHashSet<String>();
        var allowedPatterns = new LinkedHashSet<String>();
        for (var grant : matched) {
            patterns.add(grant.schema());
            if (grant.allows(needed, column)) allowedPatterns.add(grant.schema());
        }
        if (allowedPatterns.isEmpty()) return Access.MISSING;
        return allowedPatterns.equals(patterns) ? Access.ALLOWED : Access.AMBIGUOUS;
    }

    private boolean schemaMatches(String pattern, String schema) {
        return partialRevokes ? matches(pattern, schema) : UserAdministration.mysqlPatternMatches(pattern, schema, ignoreCase);
    }

    private boolean matches(String stored, String actual) {
        return ignoreCase ? stored.equalsIgnoreCase(actual) : stored.equals(actual);
    }

    private static void parse(String sql, DatabaseType type, Map<String, List<Grant>> accounts) {
        if (sql == null) return;
        var tokens = QueryEditSupport.tokenize(sql, type);
        if (tokens.isEmpty() || !(tokens.get(0).keyword("GRANT") || tokens.get(0).keyword("REVOKE"))) return;
        boolean revoke = tokens.get(0).keyword("REVOKE");
        int on = clause(tokens, "ON", 1);
        if (on < 0) return; // Role assignments are outside the object grant grammar.
        int principal = on + 4;
        if (principal >= tokens.size() || !tokens.get(principal).keyword(revoke ? "FROM" : "TO")
                || !tokens.get(on + 2).keyword(".")) return;
        var database = tokens.get(on + 1);
        var table = tokens.get(on + 3);
        if (!(database.name() || database.keyword("*")) || !(table.name() || table.keyword("*"))) return;
        String schema = database.keyword("*") ? null : database.value();
        String relation = table.keyword("*") ? null : table.value();
        if (schema == null && relation != null) return;
        String account = "";
        if (type == DatabaseType.MARIADB) {
            int user = principal + 1;
            if (user >= tokens.size()) return;
            int end = user + 2 < tokens.size() && tokens.get(user + 1).keyword("@") ? user + 2 : user;
            account = sql.substring(tokens.get(user).start(), tokens.get(end).end());
        }
        var result = accounts.computeIfAbsent(account, ignored -> new ArrayList<>());
        for (int begin = 1, end; begin < on; begin = end + 1) {
            end = clause(tokens, ",", begin);
            if (end < 0 || end > on) end = on;
            var name = tokens.get(begin);
            if (name.keyword("ALL")) {
                result.add(new Grant(schema, relation, revoke, true, null, List.of()));
                continue;
            }
            Privilege privilege;
            try { privilege = Privilege.valueOf(name.value().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException otherPrivilege) { continue; }
            if (name.identifier()) continue;
            var columns = new ArrayList<String>();
            if (end > begin + 1) {
                if (!tokens.get(begin + 1).keyword("(") || !tokens.get(end - 1).keyword(")")) continue;
                for (int index = begin + 2; index < end - 1; index++) {
                    if (tokens.get(index).name()) columns.add(tokens.get(index).value());
                }
                if (columns.isEmpty()) continue;
            }
            result.add(new Grant(schema, relation, revoke, false, privilege, columns));
        }
    }

    private static int clause(List<QueryEditSupport.Token> tokens, String name, int start) {
        int depth = 0;
        for (int i = start; i < tokens.size(); i++) {
            var token = tokens.get(i);
            if (depth == 0 && token.keyword(name)) return i;
            if (token.keyword("(")) depth++;
            if (token.keyword(")")) depth--;
        }
        return -1;
    }
}
