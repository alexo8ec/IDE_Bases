package com.nexodb.db;

import java.sql.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SqlTransferControl {
    @FunctionalInterface
    interface BeforeWrite {
        void check() throws SQLException;
    }

    private final AtomicBoolean cancelled=new AtomicBoolean();
    private volatile Statement active;
    public void cancel() {
        cancelled.set(true);
        cancelStatement(active);
    }

    public void cancelInBackground() {
        cancelled.set(true);
        Statement current = active;
        if (current == null) return;
        var thread = new Thread(() -> cancelStatement(current), "nexodb-transfer-cancel");
        thread.setDaemon(true);
        thread.start();
    }

    private static void cancelStatement(Statement current) {
        if (current != null) try { current.cancel(); } catch (SQLException ignored) {}
    }
    public boolean cancelled(){return cancelled.get();}
    public void check(){if(cancelled.get())throw new CancellationException();}
    public void active(Statement statement){active=statement;if(statement!=null)check();}
}
