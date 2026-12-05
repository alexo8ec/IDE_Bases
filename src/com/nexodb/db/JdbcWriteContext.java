package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.sql.SQLException;

/** Session facts used when a human review and the write run at different times. */
record JdbcWriteContext(JdbcDatabaseContext.Namespace namespace, long generation, long transactionVersion,
                        boolean autoCommit, boolean inTransaction) {
    static JdbcWriteContext read(JdbcSession session) throws SQLException {
        return capture(session, JdbcDatabaseContext.Namespace.capture(session.connection()));
    }

    static JdbcWriteContext read(JdbcSession session, DatabaseType dialect) throws SQLException {
        if (dialect != DatabaseType.ORACLE) return read(session);
        var connection = session.connection();
        return capture(session, new JdbcDatabaseContext.Namespace(
                JdbcDatabaseContext.Namespace.capture(connection).catalog(), JdbcDatabaseContext.oracleSchema(connection)));
    }

    private static JdbcWriteContext capture(JdbcSession session, JdbcDatabaseContext.Namespace namespace) throws SQLException {
        var connection = session.connection();
        return new JdbcWriteContext(namespace, ManagedConnection.generation(connection),
                ManagedConnection.transactionVersion(connection), connection.getAutoCommit(),
                ManagedConnection.hasActiveTransaction(connection));
    }
}

