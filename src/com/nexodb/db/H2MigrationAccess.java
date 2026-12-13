package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;

import static com.nexodb.db.ScheduledMigrationAccess.Denied;

/** Checks H2 grants without executing a write or firing a trigger. */
final class H2MigrationAccess {
    private static final int ACCESS_DENIED = 90096;
    private static final String SCHEMA_ACCESS = """
            SELECT 1 FROM INFORMATION_SCHEMA.SCHEMATA s
            WHERE s.SCHEMA_NAME = ?
              AND (s.SCHEMA_OWNER = CURRENT_USER OR EXISTS (
                  SELECT 1 FROM INFORMATION_SCHEMA.USERS u WHERE u.USER_NAME = CURRENT_USER AND u.IS_ADMIN))
            """;
    private static final String INSERT_ACCESS = SCHEMA_ACCESS + """
            UNION ALL
            SELECT 1 FROM INFORMATION_SCHEMA.TABLE_PRIVILEGES
            WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND PRIVILEGE_TYPE = 'INSERT'
              AND GRANTEE IN (CURRENT_USER, 'PUBLIC')
            """;

    private H2MigrationAccess() {}

    static void requireCreate(JdbcSession session, String schema) throws SQLException {
        Connection connection = session.connection();
        if (checkEmbedded(connection, schema, null, "CREATE TABLE")) return;
        try (var statement = connection.prepareStatement(SCHEMA_ACCESS)) {
            statement.setQueryTimeout(5);
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new Denied("CREATE TABLE o propiedad del esquema", quote(schema));
            }
        }
    }

    static void requireTable(JdbcSession session, SchemaItem table, boolean insert) throws SQLException {
        Connection connection = session.connection();
        String schema = table.schema() == null || table.schema().isBlank() ? connection.getSchema() : table.schema();
        String relation = quote(schema) + "." + quote(table.name());
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(5);
            // H2 checks SELECT while building the plan. Plain EXPLAIN does not run SELECT triggers.
            try (var rows = statement.executeQuery("EXPLAIN SELECT 1 FROM " + relation)) {
                rows.next();
            }
        } catch (SQLException failure) {
            if (failure.getErrorCode() == ACCESS_DENIED) throw denied("SELECT", relation, failure);
            throw failure;
        }
        if (!insert || checkEmbedded(connection, schema, table.name(), "INSERT")) return;
        // TCP exposes direct and PUBLIC table grants and ownership, but can hide inherited privileges.
        try (var statement = connection.prepareStatement(INSERT_ACCESS)) {
            statement.setQueryTimeout(5);
            statement.setString(1, schema);
            statement.setString(2, schema);
            statement.setString(3, table.name());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new Denied("INSERT visible para la cuenta", relation);
            }
        }
    }

    private static boolean checkEmbedded(Connection connection, String schema, String table, String privilege)
            throws SQLException {
        String scope = table == null ? quote(schema) : quote(schema) + "." + quote(table);
        synchronized (connection) {
            try {
                var loader = ManagedConnection.driverClassLoader(connection);
                Class<?> jdbcType = loader.loadClass("org.h2.jdbc.JdbcConnection");
                if (!connection.isWrapperFor(jdbcType)) return false;
                Object session = jdbcType.getMethod("getSession").invoke(connection.unwrap(jdbcType));
                Class<?> localType = loader.loadClass("org.h2.engine.SessionLocal");
                if (!localType.isInstance(session)) return false;
                Class<?> userType = loader.loadClass("org.h2.engine.User");
                Class<?> schemaType = loader.loadClass("org.h2.schema.Schema");
                Object user = localType.getMethod("getUser").invoke(session);
                Object database = localType.getMethod("getDatabase").invoke(session);
                Object destination = database.getClass().getMethod("findSchema", String.class).invoke(database, schema);
                if (destination == null) throw new Denied("esquema existente", scope);
                if (table == null) {
                    userType.getMethod("checkSchemaOwner", schemaType).invoke(user, destination);
                } else {
                    Class<?> tableType = loader.loadClass("org.h2.table.Table");
                    Object relation = schemaType.getMethod("findTableOrView", localType, String.class)
                            .invoke(destination, session, table);
                    if (relation == null) throw new Denied("tabla existente", scope);
                    int mask = loader.loadClass("org.h2.engine.Right").getField("INSERT").getInt(null);
                    userType.getMethod("checkTableRight", tableType, int.class).invoke(user, relation, mask);
                }
                return true;
            } catch (ClassNotFoundException | NoSuchMethodException | NoSuchFieldException unsupported) {
                return false;
            } catch (InvocationTargetException failure) {
                SQLException nativeFailure = jdbcFailure(failure.getCause());
                if (nativeFailure.getErrorCode() == ACCESS_DENIED) throw denied(privilege, scope, nativeFailure);
                throw nativeFailure;
            } catch (ReflectiveOperationException failure) {
                throw new SQLException("No se pudieron comprobar los permisos de H2.", failure);
            }
        }
    }

    private static SQLException jdbcFailure(Throwable failure) {
        try {
            if (failure instanceof SQLException sql) return sql;
            Object translated = failure.getClass().getMethod("getSQLException").invoke(failure);
            if (translated instanceof SQLException sql) return sql;
        } catch (ReflectiveOperationException ignored) {
            // Older drivers may expose a different exception type.
        }
        return new SQLException("No se pudieron comprobar los permisos de H2.", failure);
    }

    private static SQLException denied(String privilege, String scope, SQLException failure) {
        var denied = new Denied(privilege, scope);
        denied.initCause(failure);
        return denied;
    }

    private static String quote(String name) {
        return JdbcDatabaseContext.quote(name, DatabaseType.H2);
    }
}
