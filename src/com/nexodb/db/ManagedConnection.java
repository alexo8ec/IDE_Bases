package com.nexodb.db;

import java.lang.reflect.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Idle validation and session recovery. SQL statements are never replayed. */
public final class ManagedConnection implements InvocationHandler {
    @FunctionalInterface public interface Opener { Connection open() throws Exception; }
    interface RecoveryListener {void recovering(Connection connection);void recovered(Connection connection);void failed(Connection connection);}
    /** Android's java.sql.Connection omits schema methods; expose them to the compatibility adapter. */
    public interface SchemaAccess { String getSchema() throws SQLException; void setSchema(String schema) throws SQLException; }
    private static final long IDLE_NANOS=TimeUnit.SECONDS.toNanos(15);
    private static final Pattern SQL_PREFIX = Pattern.compile("(?s)\\A(?:\\s+|--[^\\r\\n]*(?:\\r?\\n|$)|#[^\\r\\n]*(?:\\r?\\n|$)|/\\*.*?\\*/)*");
    private static final Pattern TRANSACTION_BEGIN = Pattern.compile("(?is)^(BEGIN\\b|START\\s+TRANSACTION\\b|SET\\s+(?:SESSION\\s+)?AUTOCOMMIT\\s*=\\s*0\\b).*");
    private static final Pattern TRANSACTION_END = Pattern.compile("(?is)^(COMMIT\\b|ROLLBACK\\b|SET\\s+(?:SESSION\\s+)?AUTOCOMMIT\\s*=\\s*1\\b).*");
    private static final Pattern ROLLBACK_TO_SAVEPOINT = Pattern.compile("(?is)^ROLLBACK\\b.*\\bTO\\b.*");
    private static final Pattern SQL_CONTEXT = Pattern.compile("(?is)^(SET|USE|RESET)\\b.*");
    private static final ScheduledThreadPoolExecutor TIMER=new ScheduledThreadPoolExecutor(2,r->{Thread t=new Thread(r,"nexodb-connection-keepalive");t.setDaemon(true);return t;});
    private static volatile RecoveryListener RECOVERY_LISTENER=new RecoveryListener(){public void recovering(Connection c){}public void recovered(Connection c){}public void failed(Connection c){}};
    static { TIMER.setRemoveOnCancelPolicy(true); }
    static void recoveryListener(RecoveryListener listener){RECOVERY_LISTENER=listener==null?RECOVERY_LISTENER:listener;}
    private final Opener opener;private final Runnable cleanup;
    private final IdentityHashMap<Object,Handle> handles=new IdentityHashMap<>();
    private Connection physical,proxy;private ScheduledFuture<?> heartbeat;
    private volatile boolean closed, autoCommit, readOnly;
    private volatile String catalog, schema;
    private boolean broken, sqlTransaction, reconnectRequired;
    private Integer isolation;
    private long lastActivity=System.nanoTime();
    private long generation;
    private long transactionVersion;
    private int pins;

    private ManagedConnection(Connection first,Opener opener,Runnable cleanup)throws SQLException{
        physical=first;this.opener=opener;this.cleanup=cleanup;autoCommit=first.getAutoCommit();readOnly=first.isReadOnly();
        try{catalog=first.getCatalog();}catch(SQLException ignored){}
        try{isolation=first.getTransactionIsolation();}catch(SQLException ignored){}
        schema=readSchema(first);
    }
    public static Connection wrap(Connection first,Opener opener,Runnable cleanup)throws SQLException{
        ManagedConnection owner=new ManagedConnection(first,opener,cleanup);
        owner.proxy=(Connection)Proxy.newProxyInstance(ManagedConnection.class.getClassLoader(),new Class<?>[]{Connection.class,SchemaAccess.class},owner);
        owner.heartbeat=TIMER.scheduleWithFixedDelay(owner::keepAlive,15,15,TimeUnit.SECONDS);
        return owner.proxy;
    }
    /** Also used by deterministic transport-failure tests without waiting for a timer. */
    static void maintain(Connection connection){((ManagedConnection)Proxy.getInvocationHandler(connection)).keepAliveNow();}
    /** Opens an independent read-only sibling while keeping credentials inside the existing opener closure. */
    static Connection openReadOnlySibling(Connection connection)throws SQLException{
        return openSibling(connection, true);
    }
    static Connection openSibling(Connection connection, boolean readOnly) throws SQLException {
        if (!Proxy.isProxyClass(connection.getClass()) || !(Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed)) {
            throw new SQLException("La conexión no admite sesiones auxiliares.");
        }
        return managed.openSibling(readOnly);
    }
    static boolean supportsReadOnlySibling(Connection connection){
        return connection != null && Proxy.isProxyClass(connection.getClass())
                && Proxy.getInvocationHandler(connection) instanceof ManagedConnection;
    }

    /** Resolves optional JDBC extensions in the same class loader as the physical driver. */
    static ClassLoader driverClassLoader(Connection connection) {
        synchronized (connection) {
            return supportsReadOnlySibling(connection)
                    ? ((ManagedConnection) Proxy.getInvocationHandler(connection)).physical.getClass().getClassLoader()
                    : connection.getClass().getClassLoader();
        }
    }

    /** Update the JDBC cache after checking a dialect's server-side schema. */
    static void verifiedSchema(Connection connection, String schema) {
        synchronized (connection) {
            if (Proxy.isProxyClass(connection.getClass())
                    && Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed) {
                managed.schema = schema;
            }
        }
    }
    /** Account DDL can implicitly commit; never run it over an active user transaction. */
    public static boolean hasActiveTransaction(Connection connection)throws SQLException{
        synchronized(connection){
            if(Proxy.isProxyClass(connection.getClass())&&Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed)return managed.inTransaction();
            return !connection.getAutoCommit();
        }
    }
    static long generation(Connection connection) {
        synchronized (connection) {
            return Proxy.isProxyClass(connection.getClass())
                    && Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed ? managed.generation : 0;
        }
    }

    static long transactionVersion(Connection connection) {
        synchronized (connection) {
            return Proxy.isProxyClass(connection.getClass())
                    && Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed ? managed.transactionVersion : 0;
        }
    }

    /** An unresolved write requires an explicit reconnect before issuing more SQL. */
    static void requireReconnect(Connection connection) {
        synchronized (connection) {
            if (Proxy.isProxyClass(connection.getClass())
                    && Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed) {
                managed.reconnectRequired = true;
            }
        }
    }

    /** Keeps connection-scoped state alive for the entire guarded operation. */
    public static Pin pin(Connection connection) throws SQLException {
        synchronized (connection) {
            if (connection.isClosed()) throw new SQLException("La conexión está cerrada.", "08003");
            if (Proxy.isProxyClass(connection.getClass())
                    && Proxy.getInvocationHandler(connection) instanceof ManagedConnection managed) {
                managed.pins++;
                return new Pin(managed);
            }
            return new Pin(null);
        }
    }

    public static final class Pin implements AutoCloseable {
        private final ManagedConnection owner;
        private boolean closed;

        private Pin(ManagedConnection owner) { this.owner = owner; }

        @Override public void close() {
            if (owner == null) return;
            synchronized (owner.proxy) {
                if (!closed) owner.pins--;
                closed = true;
            }
        }
    }

    private void keepAlive(){synchronized(proxy){if(System.nanoTime()-lastActivity<IDLE_NANOS)return;keepAliveNow();}}
    private void keepAliveNow(){synchronized(proxy){
        if(closed||reconnectRequired||pins>0||inTransaction()||resourcesOpen())return;
        try{validateAndRecover();}catch(Exception ignored){broken=true;}
    }}
    private boolean resourcesOpen(){return handles.values().stream().anyMatch(h->h.resource&&!h.closed);}
    private boolean inTransaction(){return !autoCommit||sqlTransaction;}
    private void validateAndRecover()throws SQLException{
        boolean valid=false;
        try{valid=!broken&&!physical.isClosed()&&physical.isValid(5);}catch(SQLException ignored){}catch(AbstractMethodError|UnsupportedOperationException unsupported){return;}
        if(!valid)recover();lastActivity=System.nanoTime();
    }
    private void ready()throws SQLException{
        if(closed)throw new SQLException("La conexión está cerrada.","08003");
        checkReconnectRequired();
        try{if(physical.isClosed())broken=true;}catch(SQLException e){broken=true;}
        if(broken){recover();return;}
        if(!inTransaction()&&!resourcesOpen()&&System.nanoTime()-lastActivity>=IDLE_NANOS)validateAndRecover();
    }
    private void checkReconnectRequired() throws SQLException {
        if (reconnectRequired) {
            throw new SQLException("Reconecta la sesión para resolver el estado de la operación anterior.", "08007");
        }
    }
    private void recover()throws SQLException{
        if(pins>0)throw new SQLException("La conexión física se perdió durante una operación protegida.", "08007");
        if(inTransaction())throw new SQLException("La conexión se interrumpió durante una transacción. No se reconectó ni se repitieron sentencias. Desconecta y vuelve a conectar para iniciar una sesión nueva.","08007");
        if(resourcesOpen())throw new SQLException("La conexión se interrumpió. Cierra la operación actual y vuelve a intentarlo.","08006");
        RECOVERY_LISTENER.recovering(proxy);Connection replacement=null;
        try{
            replacement=opener.open();replacement.setAutoCommit(true);replacement.setReadOnly(readOnly);
            if(catalog!=null)replacement.setCatalog(catalog);
            if(schema!=null)writeSchema(replacement,schema);
            if(isolation!=null&&isolation!=Connection.TRANSACTION_NONE&&replacement.getTransactionIsolation()!=isolation)replacement.setTransactionIsolation(isolation);
            Connection previous=physical;physical=replacement;replacement=null;broken=false;handles.clear();lastActivity=System.nanoTime();
            generation++;
            try{previous.close();}catch(SQLException ignored){}
            RECOVERY_LISTENER.recovered(proxy);
        }catch(Exception error){broken=true;RECOVERY_LISTENER.failed(proxy);throw new SQLException("No se pudo recuperar la conexión. Comprueba la red o el servidor y vuelve a intentarlo. No se ejecutó ninguna sentencia.","08001",error);}
        finally{if(replacement!=null)try{replacement.close();}catch(SQLException ignored){}}
    }
    private Connection openSibling(boolean readonlySibling)throws SQLException{
        String savedCatalog, savedSchema;
        Integer savedIsolation;
        long savedGeneration;
        synchronized (proxy) {
            ready();
            savedCatalog = catalog;
            savedSchema = schema;
            savedIsolation = isolation;
            savedGeneration = generation;
        }
        Connection first=null;
        try{
            first=opener.open();first.setAutoCommit(true);first.setReadOnly(readonlySibling);
            if(savedCatalog!=null)first.setCatalog(savedCatalog);if(savedSchema!=null)writeSchema(first,savedSchema);
            if(savedIsolation!=null&&savedIsolation!=Connection.TRANSACTION_NONE&&first.getTransactionIsolation()!=savedIsolation)first.setTransactionIsolation(savedIsolation);
            synchronized (proxy) {
                checkReconnectRequired();
                if (closed || generation != savedGeneration || !Objects.equals(catalog, savedCatalog)
                        || !Objects.equals(schema, savedSchema) || !Objects.equals(isolation, savedIsolation))
                    throw new SQLException("Cambió la sesión mientras se abría la conexión auxiliar.", "08003");
            }
            return wrap(first,opener,()->{});
        }catch(Exception error){if(first!=null)try{first.close();}catch(SQLException ignored){}throw error instanceof SQLException sql?sql:new SQLException("No se pudo abrir una conexión auxiliar.","08001",error);}
    }
    @Override public Object invoke(Object ignored,Method method,Object[] args)throws Throwable{
        String name=method.getName();
        // Cached state keeps toolbar refresh and cancel responsive while a batch owns the session.
        if(method.getDeclaringClass()==Object.class)return identity(proxy,name,args);
        if(name.equals("isClosed"))return closed;
        if(name.equals("getAutoCommit"))return autoCommit;
        if(name.equals("isReadOnly"))return readOnly;
        if(name.equals("getCatalog"))return catalog;
        if(name.equals("getSchema"))return schema;
        synchronized(proxy){
        if(name.equals("close")){close();return null;}
        ready();
        if(name.equals("setSchema")){writeSchema(physical,(String)args[0]);schema=(String)args[0];lastActivity=System.nanoTime();return null;}
        if(name.equals("unwrap")&&((Class<?>)args[0]).isInstance(proxy))return proxy;
        if(name.equals("isWrapperFor")&&((Class<?>)args[0]).isInstance(proxy))return true;
        try{
            Object value=method.invoke(physical,args);
            if (name.equals("setAutoCommit")) {
                boolean enabled = (Boolean) args[0];
                if (autoCommit != enabled || enabled && sqlTransaction) transactionVersion++;
                autoCommit = enabled;
                if (autoCommit) sqlTransaction = false;
            }
            if (name.equals("commit") || name.equals("rollback")) {
                transactionVersion++;
                sqlTransaction = false;
            }
            if(name.equals("setReadOnly"))readOnly=(Boolean)args[0];
            if(name.equals("setCatalog"))catalog=physical.getCatalog();
            if(name.equals("setTransactionIsolation"))isolation=(Integer)args[0];
            lastActivity=System.nanoTime();Object wrapped=wrapValue(value,null,method.getReturnType());
            if(value instanceof PreparedStatement&&args!=null&&args.length>0&&args[0] instanceof String sql)handles.get(value).preparedSql=sql;
            return wrapped;
        }catch(InvocationTargetException e){throw failure(e.getCause());}
    }}
    private Throwable failure(Throwable error){
        if(error instanceof SQLException sql){String state=sql.getSQLState();if(state!=null&&state.startsWith("08"))broken=true;else try{if(physical.isClosed())broken=true;}catch(SQLException ignored){broken=true;}
            if(broken&&inTransaction()){SQLException lost=new SQLException("La conexión se interrumpió durante una transacción; no se reconectó ni se repitió la operación. Desconecta y vuelve a conectar.","08007");lost.addSuppressed(sql);return lost;}
        }return error;
    }
    private Object wrapValue(Object value,Handle parent,Class<?> declaredType){
        if(value==null)return null;
        // SQLite's result object also implements ResultSetMetaData. Respect the method's
        // declared return type instead of handing a ResultSet-only proxy to getMetaData().
        if(declaredType==ResultSetMetaData.class)return value;
        Class<?> type=value instanceof CallableStatement?CallableStatement.class:value instanceof PreparedStatement?PreparedStatement.class:value instanceof Statement?Statement.class:value instanceof ResultSet?ResultSet.class:value instanceof DatabaseMetaData?DatabaseMetaData.class:null;
        if(type==null)return value;
        // Metadata has no close method: do not retain each metadata view for the session's lifetime.
        if(type==DatabaseMetaData.class)return new Handle(null,type,parent).wrapper;
        Handle existing=handles.get(value);if(existing!=null&&!existing.closed)return existing.wrapper;
        Handle handle=new Handle(value,type,parent);handles.put(value,handle);return handle.wrapper;
    }
    private final class Handle implements InvocationHandler {
        final Object target,wrapper;final boolean resource;final Handle parent;boolean closed;String preparedSql;
        Handle(Object target,Class<?> type,Handle parent){this.target=target;this.parent=parent;resource=type!=DatabaseMetaData.class;wrapper=Proxy.newProxyInstance(ManagedConnection.class.getClassLoader(),new Class<?>[]{type},this);}
        @Override public Object invoke(Object ignored,Method method,Object[] args)throws Throwable{
            // Drivers implement cancellation concurrently with the executing statement.
            if(method.getName().equals("cancel")){try{return method.invoke(target,args);}catch(InvocationTargetException e){throw e.getCause();}}
            synchronized(proxy){
                String name=method.getName();if(method.getDeclaringClass()==Object.class)return identity(wrapper,name,args);
                if(name.equals("getConnection"))return proxy;
                if(name.equals("close")&&closed)return null;
                if(closed)throw new SQLException("El resultado o la sentencia ya se cerró.");
                if(!resource)ready();
                boolean executing = name.startsWith("execute");
                if (executing) checkReconnectRequired();
                try{
                    String sql = executing ? (args != null && args.length > 0 && args[0] instanceof String text ? text : preparedSql) : null;
                    String control = sql == null ? null : SQL_PREFIX.matcher(sql).replaceFirst("");
                    boolean begins = control != null && TRANSACTION_BEGIN.matcher(control).matches();
                    if (begins) sqlTransaction = true;
                    Object result=method.invoke(resource?target:physical.getMetaData(),args);
                    if (control != null) {
                        boolean finishes = TRANSACTION_END.matcher(control).matches() && !ROLLBACK_TO_SAVEPOINT.matcher(control).matches();
                        if (finishes) sqlTransaction = false;
                        if (begins || finishes) transactionVersion++;
                        if (SQL_CONTEXT.matcher(control).matches()) {
                            try {
                                catalog = physical.getCatalog();
                                schema = readSchema(physical);
                            } catch (SQLException stateUnavailable) {}
                        }
                    }
                    lastActivity=System.nanoTime();return wrapValue(result,this,method.getReturnType());
                }catch(InvocationTargetException e){throw failure(e.getCause());}
                finally{if(name.equals("close")){closed=true;handles.remove(target);for(Handle handle:new ArrayList<>(handles.values()))if(handle.parent==this){handle.closed=true;handles.remove(handle.target);}}}
            }
        }
    }
    private static Object identity(Object proxy,String name,Object[] args){return switch(name){case "equals"->proxy==args[0];case "hashCode"->System.identityHashCode(proxy);default->"NexoDB managed JDBC resource";};}
    private void close()throws SQLException{
        if(closed)return;closed=true;heartbeat.cancel(false);try{physical.close();}finally{handles.clear();cleanup.run();}
    }
    private static String readSchema(Connection connection){try{return (String)connection.getClass().getMethod("getSchema").invoke(connection);}catch(Exception|AbstractMethodError ignored){return null;}}
    private static void writeSchema(Connection connection,String schema)throws Exception{connection.getClass().getMethod("setSchema",String.class).invoke(connection,schema);}
}
