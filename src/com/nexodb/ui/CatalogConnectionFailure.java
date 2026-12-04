package com.nexodb.ui;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.Callable;

/** Distinguishes a lost session from a catalog permission or a failed auxiliary connection. */
final class CatalogConnectionFailure extends Exception {
    private static final Set<String> SHUTDOWN = Set.of("57P01", "57P02", "57P05");

    CatalogConnectionFailure(Exception cause) {
        super(cause);
    }

    static <T> T read(Connection connection, Callable<T> operation) throws Exception {
        try {
            return operation.call();
        } catch (Exception error) {
            if (isTransportFailure(error) && !usable(connection)) throw new CatalogConnectionFailure(error);
            throw error;
        }
    }

    static boolean isTransportFailure(Throwable error) {
        var queued = new ArrayDeque<Throwable>();
        var inspected = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        queued.add(error);
        while (!queued.isEmpty()) {
            Throwable current = queued.removeFirst();
            if (!inspected.add(current)) continue;
            if (current instanceof ConnectException || current instanceof NoRouteToHostException
                    || current instanceof SocketException || current instanceof SocketTimeoutException) return true;
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && (state.startsWith("08") || SHUTDOWN.contains(state))) return true;
                if (sql.getNextException() != null) queued.add(sql.getNextException());
            }
            if (current.getCause() != null) queued.add(current.getCause());
        }
        return false;
    }

    private static boolean usable(Connection connection) {
        try {
            return !connection.isClosed() && connection.isValid(2);
        } catch (java.sql.SQLFeatureNotSupportedException | UnsupportedOperationException | AbstractMethodError unsupported) {
            // An auxiliary failure alone does not prove that the main connection was lost.
            return true;
        } catch (SQLException error) {
            return !isTransportFailure(error);
        }
    }
}
