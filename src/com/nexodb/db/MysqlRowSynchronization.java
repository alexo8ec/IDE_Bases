package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import com.nexodb.util.AuditLog;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/** Applies selected inserts and updates from a complete, reviewed table comparison. */
public final class MysqlRowSynchronization {
    private static final int MAX_CHANGES = 200;

    private MysqlRowSynchronization() {}

    public enum Operation { INSERT, UPDATE, DELETE }

    public record Field(String column, String before, String after) {}
    public record Change(Operation operation, List<String> key, List<Field> fields) {}
    public record Result(int inserted, int updated, int deleted) {}

    @FunctionalInterface
    interface WriteApproval { void verify() throws SQLException, IOException; }

    private record Mutation(List<Object> key, List<Object> before, List<Object> after, List<Integer> columns) {}
    private record Identity(String account, String host, int port, long serverId) {}
    private record TableContext(Identity identity, String role, String definition) {}
    record ReviewScope(TableContext source, TableContext target) {}

    public static final class Plan {
        private final DataComparison.Recipe recipe;
        private final Identity identity;
        private final ReviewScope reviewScope;
        private final List<Mutation> mutations;
        private final List<Change> changes;
        private final int total;
        private final AtomicBoolean used = new AtomicBoolean();
        private final String auditId = UUID.randomUUID().toString();

        private Plan(DataComparison.Recipe recipe, Identity identity, ReviewScope reviewScope,
                     List<Mutation> mutations, int total) {
            this.recipe = recipe;
            this.identity = identity;
            this.reviewScope = reviewScope;
            this.mutations = List.copyOf(mutations);
            this.total = total;
            changes = this.mutations.stream().map(item -> new Change(
                    item.before() == null ? Operation.INSERT : item.after() == null ? Operation.DELETE : Operation.UPDATE,
                    item.key().stream().map(DataComparison::display).toList(),
                    item.columns().stream().map(index -> new Field(recipe.columns().get(index).target(),
                            item.before() == null ? "" : DataComparison.display(item.before().get(index)),
                            item.after() == null ? "" : DataComparison.display(item.after().get(index)))).toList())).toList();
        }

        public List<Change> changes() { return changes; }
        public int total() { return total; }
        public String target() { return recipe.target().database() + "." + recipe.target().table(); }
        public String account() { return identity.account(); }
    }

    static boolean supports(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target) {
        return mysql(source.profile().type()) && mysql(target.profile().type())
                && mysqlTable(recipe.source()) && mysqlTable(recipe.target())
                && !recipe.source().equals(recipe.target());
    }

    private static boolean mysql(DatabaseType engine) {
        return engine == DatabaseType.MYSQL || engine == DatabaseType.MARIADB;
    }

    private static boolean mysqlTable(DataComparison.Source side) {
        return !side.table().isBlank() && (side.schema().isBlank() || side.schema().equals(side.database()));
    }

    static Plan plan(DataComparison.Recipe recipe, JdbcSession target, Map<List<Object>, List<Object>> source,
                     Map<List<Object>, List<Object>> destination, int total, boolean includeDeletions,
                     ReviewScope reviewScope) throws SQLException {
        if (total == 0 && !includeDeletions) return null;
        try (var pin = ManagedConnection.pin(target.connection())) {
            if (!validTable(target.connection(), recipe)) return null;
            var changes = new ArrayList<Mutation>();
            for (var entry : source.entrySet()) {
                var before = destination.get(entry.getKey());
                var after = entry.getValue();
                if (after.equals(before)) continue;
                var fields = new ArrayList<Integer>();
                for (int i = 0; i < after.size(); i++) {
                    if (before == null || (!recipe.columns().get(i).key() && !after.get(i).equals(before.get(i)))) {
                        fields.add(i);
                    }
                }
                if (!fields.isEmpty()) changes.add(new Mutation(entry.getKey(), before, after, List.copyOf(fields)));
                if (changes.size() == MAX_CHANGES) break;
            }
            if (includeDeletions && allTargetColumnsMapped(target.connection(), recipe)) {
                var fields = java.util.stream.IntStream.range(0, recipe.columns().size()).boxed().toList();
                for (var entry : destination.entrySet()) {
                    if (source.containsKey(entry.getKey())) continue;
                    total++;
                    if (changes.size() < MAX_CHANGES)
                        changes.add(new Mutation(entry.getKey(), entry.getValue(), null, fields));
                }
            }
            if (changes.isEmpty()) return null;
            Identity expected = reviewScope == null ? identity(target.connection()) : reviewScope.target().identity();
            return new Plan(recipe, expected, reviewScope, changes, total);
        }
    }

    public static Result apply(Plan plan, List<Integer> selectedRows, JdbcSession source, JdbcSession target,
                               SqlTransferControl control) throws SQLException, IOException {
        return apply(plan, selectedRows, source, target, control, () -> {});
    }

    static Result apply(Plan plan, List<Integer> selectedRows, JdbcSession source, JdbcSession target,
                        SqlTransferControl control, WriteApproval approval) throws SQLException, IOException {
        return apply(plan, selectedRows, source, target, control, approval,
                keys -> DataComparison.synchronizationSource(plan.recipe, source, control));
    }

    static Result applyPage(Plan plan, JdbcSession source, JdbcSession target, SqlTransferControl control,
                            WriteApproval approval) throws SQLException, IOException {
        var selected = java.util.stream.IntStream.range(0, plan.mutations.size()).boxed().toList();
        return apply(plan, selected, source, target, control, approval,
                keys -> MysqlPagedSynchronization.find(source, plan.recipe, keys, control));
    }

    @FunctionalInterface
    private interface SourceCheck {
        Map<List<Object>, List<Object>> read(List<List<Object>> keys) throws SQLException, IOException;
    }

    private static Result apply(Plan plan, List<Integer> selectedRows, JdbcSession source, JdbcSession target,
                                SqlTransferControl control, WriteApproval approval, SourceCheck sourceCheck)
            throws SQLException, IOException {
        var recipe = plan.recipe;
        var selected = List.copyOf(selectedRows);
        if (!supports(recipe, source, target) || target.profile().readOnly() || target.getReadOnly()
                || !target.profile().id().equals(recipe.target().profile()))
            throw new SQLException("El destino revisado debe seguir abierto y permitir escritura.");
        if (selected.isEmpty() || selected.stream().distinct().count() != selected.size()
                || selected.stream().anyMatch(index -> index < 0 || index >= plan.mutations.size()))
            throw new IllegalArgumentException("Selecciona al menos una fila de la revisión.");
        var mutations = selected.stream().sorted().map(plan.mutations::get).toList();
        if (!plan.used.compareAndSet(false, true)) throw stale();
        var audit = AuditLog.configured();
        audit.record("MYSQL_ROW_SYNC", target.profile().name(), plan.target(), "APPROVED", plan.auditId);
        try (var pin = ManagedConnection.pin(source.connection())) {
            verifySource(plan, source);
            var original = sourceCheck.read(mutations.stream().map(Mutation::key).toList());
            for (var mutation : mutations) {
                if (!Objects.equals(mutation.after(), original.get(mutation.key()))) throw stale();
            }
            var result = write(plan, mutations, source, target, control, approval);
            audit.record("MYSQL_ROW_SYNC", target.profile().name(), plan.target(), "EXECUTED", plan.auditId);
            return result;
        } catch (CancellationException failure) {
            audit.record("MYSQL_ROW_SYNC", target.profile().name(), plan.target(), "CANCELLED", plan.auditId);
            throw failure;
        } catch (SQLException | IOException | RuntimeException failure) {
            String outcome = failure instanceof SQLException sql && "08007".equals(sql.getSQLState())
                    ? "RESULT_UNKNOWN" : "FAILED";
            audit.record("MYSQL_ROW_SYNC", target.profile().name(), plan.target(), outcome, plan.auditId);
            throw failure;
        }
    }

    private static Result write(Plan plan, List<Mutation> mutations, JdbcSession reader, JdbcSession session,
                                SqlTransferControl control, WriteApproval approval) throws SQLException, IOException {
        var recipe = plan.recipe;
        var connection = session.connection();
        try (var pin = ManagedConnection.pin(connection)) {
            if (!connection.getAutoCommit() || ManagedConnection.hasActiveTransaction(connection)) throw stale();
            JdbcDatabaseContext.selectTaskTarget(session, recipe.target().database());
            if (!plan.identity.equals(identity(connection))) throw stale();
            control.check();
            connection.setAutoCommit(false);
            boolean committing = false;
            int inserted = 0, deleted = 0;
            try {
                var table = quote(recipe.target().database()) + "." + quote(recipe.target().table());
                var names = recipe.columns().stream().map(column -> quote(column.target())).toList();
                String where = recipe.columns().stream().filter(DataComparison.Column::key)
                        .map(column -> quote(column.target()) + " = ?").collect(Collectors.joining(" AND "));
                String select = "SELECT " + String.join(", ", names) + " FROM " + table + " WHERE " + where + " FOR UPDATE";
                for (var item : mutations) {
                    if (!Objects.equals(item.before(), readLocked(connection, select, item.key(), control))) throw stale();
                }
                // The locking reads retain a metadata lock through commit, including when a row is missing.
                if (!validTable(connection, recipe)) throw stale();
                if (plan.reviewScope != null) {
                    if (!plan.reviewScope.target().equals(tableContext(session, recipe.target()))) throw stale();
                    verifySource(plan, reader);
                }
                if (!foreignKeysEnabled(connection))
                    throw new SQLException("El destino tiene desactivada la comprobación de claves foráneas. Actívala y vuelve a comparar.");
                if (mutations.stream().anyMatch(item -> item.after() == null)
                        && !allTargetColumnsMapped(connection, recipe)) throw stale();
                control.check();
                approval.verify();
                for (var item : mutations) {
                    var values = new ArrayList<Object>();
                    String sql;
                    if (item.after() == null) {
                        sql = "DELETE FROM " + table + " WHERE " + where;
                        values.addAll(item.key());
                        deleted++;
                    } else if (item.before() == null) {
                        sql = "INSERT INTO " + table + " (" + String.join(", ", names) + ") VALUES ("
                                + String.join(", ", java.util.Collections.nCopies(names.size(), "?")) + ")";
                        values.addAll(item.after());
                        inserted++;
                    } else {
                        String assignments = item.columns().stream().map(index -> names.get(index) + " = ?")
                                .collect(Collectors.joining(", "));
                        sql = "UPDATE " + table + " SET " + assignments + " WHERE " + where;
                        for (int index : item.columns()) values.add(item.after().get(index));
                        values.addAll(item.key());
                    }
                    try (var statement = connection.prepareStatement(sql)) {
                        prepare(statement, values, control);
                        if (statement.executeUpdate() != 1 || statement.getWarnings() != null)
                            throw new SQLException("El destino rechazó el valor revisado o cambió más de una fila.");
                    } finally {
                        control.active(null);
                    }
                }
                for (var item : mutations) {
                    if (!Objects.equals(item.after(), readLocked(connection, select, item.key(), control)))
                        throw new SQLException("La fila escrita difiere del valor revisado. Se revierte el lote.");
                }
                control.check();
                committing = true;
                connection.commit();
                return new Result(inserted, mutations.size() - inserted - deleted, deleted);
            } catch (SQLException | IOException | RuntimeException failure) {
                if (committing) throw unknown(failure);
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                    throw unknown(failure);
                }
                throw failure;
            }
            // The caller owns the dedicated writer and closes it after this operation.
        }
    }

    private static void verifySource(Plan plan, JdbcSession source) throws SQLException {
        if (plan.reviewScope != null && !plan.reviewScope.source().equals(tableContext(source, plan.recipe.source())))
            throw stale();
    }

    static ReviewScope reviewScope(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target) throws SQLException {
        var left = source.connection();
        var right = target.connection();
        try (var sourcePin = ManagedConnection.pin(left); var targetPin = ManagedConnection.pin(right)) {
            return new ReviewScope(tableContext(source, recipe.source()), tableContext(target, recipe.target()));
        }
    }

    private static TableContext tableContext(JdbcSession session, DataComparison.Source table) throws SQLException {
        var connection = session.connection();
        String role = "";
        if (session.profile().type() == DatabaseType.MARIADB || connection.getMetaData().getDatabaseMajorVersion() >= 8) {
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(15);
                try (var row = statement.executeQuery("SELECT CURRENT_ROLE()")) {
                    if (!row.next()) throw stale();
                    role = Objects.toString(row.getString(1), "");
                }
            }
        }
        return new TableContext(identity(connection), role, tableDefinition(connection, table));
    }

    private static boolean allTargetColumnsMapped(Connection connection, DataComparison.Recipe recipe) throws SQLException {
        var columns = new HashSet<String>();
        try (var statement = connection.prepareStatement(
                "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE BINARY TABLE_SCHEMA = ? AND BINARY TABLE_NAME = ?")) {
            bindTable(statement, recipe.target());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) columns.add(rows.getString(1));
            }
        }
        return columns.equals(recipe.columns().stream().map(DataComparison.Column::target).collect(Collectors.toSet()));
    }

    private static boolean foreignKeysEnabled(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(15);
            try (var row = statement.executeQuery("SELECT @@SESSION.foreign_key_checks")) {
                return row.next() && row.getBoolean(1);
            }
        }
    }

    static String scope(DataComparison.Recipe recipe, JdbcSession source, JdbcSession target) throws SQLException {
        if (!supports(recipe, source, target) || target.profile().readOnly() || target.getReadOnly())
            throw new SQLException("Se requieren dos tablas MySQL o MariaDB y un destino que permita escritura.");
        var left = source.connection();
        var right = target.connection();
        try (var sourcePin = ManagedConnection.pin(left); var targetPin = ManagedConnection.pin(right)) {
            if (!validTable(right, recipe))
                throw new SQLException("La tabla destino debe usar InnoDB y el mapeo debe incluir su clave primaria completa.");
            var sourceIdentity = identity(left);
            var targetIdentity = identity(right);
            var origin = recipe.source();
            var destination = recipe.target();
            if (sourceIdentity.host().equals(targetIdentity.host()) && sourceIdentity.port() == targetIdentity.port()
                    && sourceIdentity.serverId() == targetIdentity.serverId()
                    && origin.database().equalsIgnoreCase(destination.database())
                    && origin.table().equalsIgnoreCase(destination.table()))
                throw new SQLException("El origen y el destino corresponden a la misma tabla.");
            return com.nexodb.util.SqlFiles.hash(recipe.text() + "\0" + sourceIdentity + "\0" + targetIdentity
                    + "\0" + tableDefinition(left, origin) + "\0" + tableDefinition(right, destination));
        }
    }

    private static String tableDefinition(Connection connection, DataComparison.Source table) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(15);
            try (var row = statement.executeQuery("SHOW CREATE TABLE " + quote(table.database()) + "." + quote(table.table()))) {
                if (!row.next() || !row.getMetaData().getColumnLabel(1).equalsIgnoreCase("Table")) throw stale();
                // The server's current auto-increment counter is data, and changes after normal inserts.
                return row.getString(2).replaceFirst("(?m)^(\\) ENGINE=[^\\r\\n]*?) AUTO_INCREMENT=\\d+", "$1");
            }
        }
    }

    private static List<Object> readLocked(Connection connection, String sql, List<Object> key,
                                           SqlTransferControl control) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            prepare(statement, key, control);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                var values = new ArrayList<Object>();
                for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) values.add(DataComparison.value(rows, i));
                if (rows.next()) throw stale();
                return values;
            }
        } finally {
            control.active(null);
        }
    }

    private static void prepare(PreparedStatement statement, List<Object> values, SqlTransferControl control)
            throws SQLException {
        control.active(statement);
        statement.setQueryTimeout(30);
        for (int i = 0; i < values.size(); i++) statement.setObject(i + 1, DataComparison.jdbcValue(values.get(i)));
    }

    private static Identity identity(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(15);
            try (var row = statement.executeQuery("SELECT CURRENT_USER(), @@hostname, @@port, @@server_id")) {
                if (!row.next()) throw stale();
                return new Identity(row.getString(1), row.getString(2), row.getInt(3), row.getLong(4));
            }
        }
    }

    private static boolean validTable(Connection connection, DataComparison.Recipe recipe) throws SQLException {
        String tableFilter = " WHERE BINARY TABLE_SCHEMA = ? AND BINARY TABLE_NAME = ?";
        try (var statement = connection.prepareStatement(
                "SELECT ENGINE FROM information_schema.TABLES" + tableFilter + " AND TABLE_TYPE = 'BASE TABLE'")) {
            bindTable(statement, recipe.target());
            try (var row = statement.executeQuery()) {
                if (!row.next() || !"InnoDB".equalsIgnoreCase(row.getString(1))) return false;
            }
        }
        var primary = new HashSet<String>();
        try (var statement = connection.prepareStatement(
                "SELECT COLUMN_NAME FROM information_schema.STATISTICS" + tableFilter + " AND INDEX_NAME = 'PRIMARY'")) {
            bindTable(statement, recipe.target());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) primary.add(rows.getString(1));
            }
        }
        return primary.equals(recipe.columns().stream().filter(DataComparison.Column::key)
                .map(DataComparison.Column::target).collect(Collectors.toSet()));
    }

    private static void bindTable(PreparedStatement statement, DataComparison.Source table) throws SQLException {
        statement.setQueryTimeout(15);
        statement.setString(1, table.database());
        statement.setString(2, table.table());
    }

    private static String quote(String identifier) {
        return JdbcDatabaseContext.quote(identifier, DatabaseType.MYSQL);
    }

    private static SQLException stale() {
        return new SQLException("Cambió una fila, la cuenta, el rol o la definición de alguna tabla. Vuelve a comparar antes de sincronizar.");
    }

    private static SQLException unknown(Exception cause) {
        return new SQLException("No se pudo confirmar el resultado de la transacción. Reconecta y compara antes de reintentar.",
                "08007", cause);
    }
}
