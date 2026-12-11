package com.nexodb.db;

import com.nexodb.util.BackgroundOperations;
import java.lang.reflect.Proxy;
import java.sql.*;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class ManagedConnectionTest {
    public static void main(String[] args)throws Exception {
        AtomicInteger opened=new AtomicInteger(),cleaned=new AtomicInteger();Wire first=new Wire(),next=new Wire();
        Connection managed=ManagedConnection.wrap(first.connection(),()->{opened.incrementAndGet();return next.connection();},cleaned::incrementAndGet);
        Class.forName("com.nexodb.db.JdbcSession");BackgroundOperations.clearFinished();BackgroundOperations.registerConnection(managed,"Conexión de prueba");
        managed.setCatalog("chosen_database");managed.setSchema("reporting");managed.setReadOnly(true);managed.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        verifyStateWhileBusy(managed);
        try(Statement active=managed.createStatement()){int validations=first.validations;ManagedConnection.maintain(managed);equal(validations,first.validations);}
        ManagedConnection.maintain(managed);equal(1,first.validations);
        first.valid=false;ManagedConnection.maintain(managed);equal(1,opened.get());equal("chosen_database",next.catalog);equal("reporting",next.schema);equal(true,next.readOnly);equal(Connection.TRANSACTION_SERIALIZABLE,next.isolation);equal(0,next.executions);
        if(BackgroundOperations.snapshots().stream().noneMatch(item->item.kind()==BackgroundOperations.Kind.CONNECTION&&item.state()==BackgroundOperations.State.COMPLETED))throw new AssertionError("Connection recovery was not reported");
        BackgroundOperations.unregisterConnection(managed);managed.close();equal(1,cleaned.get());ManagedConnection.maintain(managed);equal(1,opened.get());BackgroundOperations.clearFinished();

        Wire lost=new Wire();opened.set(0);cleaned.set(0);
        managed=ManagedConnection.wrap(lost.connection(),()->{opened.incrementAndGet();return new Wire().connection();},cleaned::incrementAndGet);
        managed.setAutoCommit(false);lost.valid=false;lost.closed=true;ManagedConnection.maintain(managed);equal(0,lost.validations);equal(0,opened.get());
        try{managed.createStatement();throw new AssertionError("A lost transaction must not reconnect");}catch(SQLException error){equal("08007",error.getSQLState());}
        managed.close();equal(1,cleaned.get());

        Wire explicit=new Wire();opened.set(0);managed=ManagedConnection.wrap(explicit.connection(),()->{opened.incrementAndGet();return new Wire().connection();},()->{});
        try(Statement statement=managed.createStatement()){statement.execute("-- Manual transaction\nBEGIN");}
        explicit.closed=true;ManagedConnection.maintain(managed);equal(0,explicit.validations);equal(0,opened.get());
        try{managed.createStatement();throw new AssertionError("Explicit BEGIN must not be silently discarded");}catch(SQLException error){equal("08007",error.getSQLState());}managed.close();

        Wire ambiguous=new Wire(),fresh=new Wire();opened.set(0);managed=ManagedConnection.wrap(ambiguous.connection(),()->{opened.incrementAndGet();return fresh.connection();},()->{});
        ambiguous.failAfterExecute=true;
        try(Statement statement=managed.createStatement()){try{statement.execute("UPDATE fixture SET value=2");throw new AssertionError("Expected connection reset");}catch(SQLException error){equal("08006",error.getSQLState());}}
        equal(1,ambiguous.executions);equal(0,fresh.executions);equal(0,opened.get());
        try(Statement statement=managed.createStatement()){equal(1,opened.get());equal(0,fresh.executions);}
        managed.close();

        Wire primary=new Wire(),sibling=new Wire();opened.set(0);managed=ManagedConnection.wrap(primary.connection(),()->{opened.incrementAndGet();return sibling.connection();},()->{});
        managed.setCatalog("analytics");managed.setSchema("reporting");managed.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        try(Connection background=ManagedConnection.openReadOnlySibling(managed)){equal(1,opened.get());equal(true,background.isReadOnly());equal("analytics",background.getCatalog());equal("reporting",background.getSchema());equal(Connection.TRANSACTION_SERIALIZABLE,background.getTransactionIsolation());try(Statement ignored=background.createStatement()){}}
        equal(false,managed.isClosed());managed.close();
        verifySlowSiblingRejectsChangedContext();
        verifyExplicitReconnect();
        verifyStatementControl();
        System.out.println("ManagedConnectionTest: OK (idle heartbeat, recovery, independent read-only siblings, transaction exclusion, state restoration, no SQL replay and cleanup)");
    }

    private static void verifyStatementControl() throws Exception {
        var wire = new Wire();
        try (var connection = ManagedConnection.wrap(wire.connection(), wire::connection, () -> {});
             var statement = connection.createStatement();
             var begin = connection.prepareStatement("/* control */ START TRANSACTION")) {
            begin.execute();
            equal(true, ManagedConnection.hasActiveTransaction(connection));
            statement.execute("ROLLBACK TO SAVEPOINT checkpoint");
            equal(true, ManagedConnection.hasActiveTransaction(connection));
            statement.execute("COMMIT");
            equal(false, ManagedConnection.hasActiveTransaction(connection));
            statement.execute("SET SESSION AUTOCOMMIT = 0");
            equal(true, ManagedConnection.hasActiveTransaction(connection));
            statement.execute("SET SESSION AUTOCOMMIT = 1");
            equal(false, ManagedConnection.hasActiveTransaction(connection));
        }
    }

    private static void verifySlowSiblingRejectsChangedContext() throws Exception {
        var opening = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var sibling = new Wire();
        try (var primary = ManagedConnection.wrap(new Wire().connection(), () -> {
            opening.countDown();
            if (!release.await(6, TimeUnit.SECONDS)) throw new SQLException("Timed out waiting for fixture");
            return sibling.connection();
        }, () -> {})) {
            var pending = new FutureTask<>(() -> ManagedConnection.openReadOnlySibling(primary));
            var worker = new Thread(pending, "jdbc-slow-sibling-test");
            worker.setDaemon(true);
            worker.start();
            try {
                equal(true, opening.await(3, TimeUnit.SECONDS));
                var catalogChange = new FutureTask<>(() -> {
                    primary.setCatalog("other_database");
                    return primary.getCatalog();
                });
                javax.swing.SwingUtilities.invokeLater(catalogChange);
                equal("other_database", catalogChange.get(2, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            try (var unexpected = pending.get(3, TimeUnit.SECONDS)) {
                throw new AssertionError("A sibling opened against an outdated parent context");
            } catch (ExecutionException rejected) {
                equal("08003", ((SQLException) rejected.getCause()).getSQLState());
            }
            equal(true, sibling.closed);
        }
    }
    private static void verifyExplicitReconnect() throws Exception {
        AtomicInteger reopened = new AtomicInteger();
        var wire = new Wire();
        try (var connection = ManagedConnection.wrap(wire.connection(), () -> {
            reopened.incrementAndGet();
            return new Wire().connection();
        }, () -> {}); var existing = connection.createStatement()) {
            ManagedConnection.requireReconnect(connection);
            ManagedConnection.maintain(connection);
            try {
                connection.commit();
                throw new AssertionError("The session tried to commit an unresolved write");
            } catch (SQLException expected) {
                equal("08007", expected.getSQLState());
            }
            try {
                existing.execute("UPDATE fixture SET value=3");
                throw new AssertionError("An existing statement tried to write on a blocked session");
            } catch (SQLException expected) {
                equal("08007", expected.getSQLState());
            }
            equal(0, wire.executions);
            equal(0, reopened.get());
        }
    }

    private static void verifyStateWhileBusy(Connection managed) throws Exception {
        var state = new FutureTask<>(() -> List.of(managed.isClosed(), managed.getAutoCommit(),
                managed.isReadOnly(), managed.getCatalog(), managed.getSchema()));
        synchronized (managed) {
            Thread reader = new Thread(state, "jdbc-state-test");
            reader.setDaemon(true);
            reader.start();
            equal(List.of(false, true, true, "chosen_database", "reporting"), state.get(2, TimeUnit.SECONDS));
        }
    }

    private static final class Wire {
        boolean valid=true,closed,autoCommit=true,readOnly,failAfterExecute;String catalog="initial",schema="public";int isolation=Connection.TRANSACTION_READ_COMMITTED,validations,executions;
        Connection connection(){return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->switch(method.getName()){
            case "getAutoCommit"->autoCommit;case "setAutoCommit"->{autoCommit=(Boolean)args[0];yield null;}
            case "isReadOnly"->readOnly;case "setReadOnly"->{readOnly=(Boolean)args[0];yield null;}
            case "getCatalog"->catalog;case "setCatalog"->{catalog=(String)args[0];yield null;}
            case "getSchema"->schema;case "setSchema"->{schema=(String)args[0];yield null;}
            case "getTransactionIsolation"->isolation;case "setTransactionIsolation"->{isolation=(Integer)args[0];yield null;}
            case "isValid"->{validations++;yield valid&&!closed;}case "isClosed"->closed;case "close"->{closed=true;yield null;}
            case "createStatement","prepareStatement"->Proxy.newProxyInstance(Statement.class.getClassLoader(),new Class<?>[]{method.getReturnType()},(p,m,a)->{if(m.getName().equals("execute")){executions++;if(failAfterExecute){closed=true;throw new SQLException("Connection reset","08006");}return false;}return null;});
            default->null;
        });}
    }
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
}
