package com.nexodb.ui;

import com.nexodb.db.*;
import com.nexodb.model.*;
import javax.swing.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class QuerySafetyTest {
    public static void main(String[] args)throws Exception{
        for(String sql:List.of("SELECT 1","SELECT 'DELETE FROM x'","SELECT `UPDATE` FROM t","WITH a AS(SELECT 1) SELECT * FROM a","SHOW CREATE TABLE t"))equal(true,SqlExecutionPolicy.readOnly(sql));
        for(String sql:List.of("DELETE FROM x","UPDATE x SET a=1","CREATE TABLE t(a INT)","SELECT * INTO OUTFILE '/tmp/x' FROM t","WITH a AS(DELETE FROM t RETURNING *) SELECT * FROM a","CALL p()","EXPLAIN ANALYZE DELETE FROM t"))equal(false,SqlExecutionPolicy.readOnly(sql));
        verifySessionVariablePolicy();
        for (String sql : List.of("SELECT NEXT VALUE FOR counter", "SELECT pg_catalog.nextval('counter')",
                "SELECT pg_catalog.\"setval\"('counter', 42)")) equal(false, SqlExecutionPolicy.readOnly(sql));
        for (String sql : List.of("SELECT 'NEXT VALUE FOR counter'", "SELECT nextval FROM items",
                "SELECT currval('counter')")) equal(true, SqlExecutionPolicy.readOnly(sql));
        ConnectionProfile profile=new ConnectionProfile("safety-test","Test",DatabaseType.H2,"",0,"mem:safety","sa","jdbc:h2:mem:safety","org.h2.Driver",Path.of("build/h2-test.jar").toAbsolutePath().toString(),false);
        try(JdbcSession session=JdbcSession.open(profile,new char[0])){
            session.execute("CREATE TABLE people(id INT PRIMARY KEY,name VARCHAR(100))",10);session.execute("INSERT INTO people SELECT X, 'name' FROM SYSTEM_RANGE(1,1205)",10);
            AtomicReference<QueryPanel> ref=new AtomicReference<>();AtomicBoolean busy=new AtomicBoolean();AtomicInteger confirms=new AtomicInteger();
            SwingUtilities.invokeAndWait(()->{try{QueryPanel panel=new QueryPanel(s->{},busy::set,null);ref.set(panel);set(panel,"session",session);set(panel,"confirm",(java.util.function.BiPredicate<String,String>)(title,text)->{confirms.incrementAndGet();return false;});equal(true,field(panel,"readOnly",JCheckBox.class).isSelected());equal(true,field(panel,"limitRows",JCheckBox.class).isSelected());field(panel,"editor",SqlEditorPane.class).restoreText("SELECT * FROM people;");panel.executeCurrent();}catch(Exception e){throw new RuntimeException(e);}});await(busy);equal(0,confirms.get());if(field(ref.get(),"currentResult",QueryResult.class)==null)throw new AssertionError(field(ref.get(),"messages",JTextArea.class).getText());equal(1000,field(ref.get(),"currentResult",QueryResult.class).rows().size());
            SwingUtilities.invokeAndWait(()->{field(ref.get(),"limitRows",JCheckBox.class).setSelected(false);ref.get().executeCurrent();});await(busy);equal(1000,field(ref.get(),"currentResult",QueryResult.class).rows().size());equal(true,field(ref.get(),"currentResult",QueryResult.class).truncated());equal(0,confirms.get());
            SwingUtilities.invokeAndWait(()->{QueryPanel p=ref.get();field(p,"readOnly",JCheckBox.class).setSelected(false);field(p,"editor",SqlEditorPane.class).restoreText("DELETE FROM people;");p.executeCurrent();});await(busy);equal(1,confirms.get());equal(1205,session.execute("SELECT * FROM people",2000).rows().size());
            verifyChangedSchema(ref.get(), session, busy);
            SwingUtilities.invokeAndWait(()->{try{set(ref.get(),"confirm",(java.util.function.BiPredicate<String,String>)(title,text)->true);ref.get().executeCurrent();}catch(Exception e){throw new RuntimeException(e);}});await(busy);equal(0,session.execute("SELECT * FROM people",10).rows().size());
            SwingUtilities.invokeAndWait(()->{QueryResult result;try{session.execute("INSERT INTO people VALUES(7,'kept')",10);result=session.execute("SELECT * FROM people",10);}catch(Exception e){throw new RuntimeException(e);}ResultTableModel model=new ResultTableModel();model.setResult(result);JTable table=new JTable(model);QueryResultPanel grid=new QueryResultPanel(session,result,model,table,"SELECT * FROM people",10,x->{},s->{},t->{});equal(false,table.isCellEditable(0,1));try{set(grid,"confirm",(java.util.function.BiPredicate<String,String>)(title,text)->false);}catch(Exception e){throw new RuntimeException(e);}field(grid,"edit",JToggleButton.class).doClick();equal(false,field(grid,"edit",JToggleButton.class).isSelected());equal(false,table.isCellEditable(0,1));});
        }
        verifyBoundBatch(profile);
        System.out.println("QuerySafetyTest: OK (dialect-specific session variables, default read-only, SELECT never prompts, row limit, DELETE confirmation, changed schema, sequence writes and denied grid edit)");
    }

    private static void verifyBoundBatch(ConnectionProfile profile) throws Exception {
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE approvals(id INT PRIMARY KEY)", 10);
            String reviewed = "INSERT INTO approvals VALUES(1)";
            String substitute = "INSERT INTO approvals VALUES(2)";
            var transaction = SqlWriteReview.prepare(session, DatabaseType.H2, "", List.of(reviewed));
            session.connection().setAutoCommit(false);
            expectChanged(() -> transaction.execute(session, () -> new SqlWriteReview.Result<>(null, 0, false, false)));
            var activeTransaction = SqlWriteReview.prepare(session, DatabaseType.H2, "", List.of(reviewed));
            session.connection().commit();
            expectChanged(() -> activeTransaction.execute(session, () -> new SqlWriteReview.Result<>(null, 0, false, false)));
            session.connection().setAutoCommit(true);

            var altered = SqlWriteReview.prepare(session, DatabaseType.H2, "", List.of(reviewed));
            expectChanged(() -> altered.execute(session, () -> {
                session.executeAllEditable(substitute, 10, altered, 0);
                return new SqlWriteReview.Result<>(null, 1, false, false);
            }));
            equal(0, session.execute("SELECT * FROM approvals", 10).rows().size());
            var approved = SqlWriteReview.prepare(session, DatabaseType.H2, "", List.of(reviewed));
            approved.execute(session, () -> new SqlWriteReview.Result<>(
                    session.executeAllEditable(reviewed, 10, approved, 0), 1, false, false));
            expectChanged(() -> approved.execute(session, () -> {
                throw new AssertionError("The approved batch ran more than once");
            }));
            equal(1, session.execute("SELECT * FROM approvals", 10).rows().size());

            session.execute("CREATE SEQUENCE review_counter START WITH 42", 10);
            session.execute("CREATE TABLE counter_source(id INT PRIMARY KEY, label VARCHAR(30))", 10);
            session.execute("INSERT INTO counter_source VALUES(1,'sample')", 10);
            String sequenceQuery = "SELECT NEXT VALUE FOR review_counter AS current_number, label FROM counter_source";
            var sequenceApproval = SqlWriteReview.prepare(session, DatabaseType.H2, "", List.of(sequenceQuery));
            var results = sequenceApproval.execute(session, () -> new SqlWriteReview.Result<>(
                    session.executeAllEditable(sequenceQuery, 10, sequenceApproval, 0), 1, false, false));
            equal("42", results.get(0).rows().get(0).get(0).toString());
            equal("43", session.execute("SELECT NEXT VALUE FOR review_counter", 10).rows().get(0).get(0).toString());
        }
    }

    private static void expectChanged(java.util.concurrent.Callable<?> attempt) throws Exception {
        try {
            attempt.call();
            throw new AssertionError("Expected the SQL review to block the attempt");
        } catch (java.sql.SQLException expected) {
            equal("08007", expected.getSQLState());
        }
    }

    private static void verifyChangedSchema(QueryPanel panel, JdbcSession session, AtomicBoolean busy) throws Exception {
        session.execute("CREATE SCHEMA OTHER_TARGET", 10);
        session.execute("CREATE TABLE OTHER_TARGET.people(id INT)", 10);
        session.execute("INSERT INTO OTHER_TARGET.people VALUES(1)", 10);
        SwingUtilities.invokeAndWait(() -> {
            try {
                set(panel, "confirm", (java.util.function.BiPredicate<String, String>) (title, preview) -> {
                    if (!preview.contains("PUBLIC") || !preview.contains("DELETE FROM people")) {
                        throw new AssertionError(preview);
                    }
                    try { session.connection().setSchema("OTHER_TARGET"); }
                    catch (java.sql.SQLException error) { throw new AssertionError(error); }
                    return true;
                });
                panel.executeCurrent();
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        });
        await(busy);
        equal(1, session.execute("SELECT * FROM OTHER_TARGET.people", 10).rows().size());
        equal(1205, session.execute("SELECT * FROM PUBLIC.people", 2000).rows().size());
        if (!field(panel,"messages",JTextArea.class).getText().contains("Vuelve a revisar")) {
            throw new AssertionError("Changing the schema did not invalidate the approval");
        }
        session.connection().setSchema("PUBLIC");
    }

    private static void verifySessionVariablePolicy() {
        List<String> safeAssignments = List.of(
                "SET @empresa = 'EMP-DEMO'",
                "SET @fecha_desde = '2025-01-01', @fecha_hasta = '2025-12-31'",
                "SET @codigo := NULL",
                "/* parámetro de consulta */ SET @nota = 'O''Reilly; -- demo' # variable de sesión",
                "SET @copia = @codigo, @n = -1.25e+2, @activo = TRUE"
        );
        List<String> protectedStatements = List.of(
                "SET GLOBAL sql_mode = 'ANSI_QUOTES'",
                "SET SESSION transaction_read_only = 0",
                "SET @@session.autocommit = 0",
                "SET @codigo = 1, @@session.autocommit = 0",
                "SET @codigo = next_id()",
                "SET @codigo = (SELECT id FROM inventario)",
                "SET @codigo = 1; DROP TABLE inventario",
                "SET @codigo = 1 /*! , autocommit = 0 */",
                "SET @codigo = 1 /*M! , autocommit = 0 */",
                "SET @codigo = 'texto sin cerrar",
                "SET @codigo = 1,"
        );
        for (DatabaseType type : List.of(DatabaseType.MYSQL, DatabaseType.MARIADB)) {
            safeAssignments.forEach(sql -> assertReadOnly(type, sql, true));
            protectedStatements.forEach(sql -> assertReadOnly(type, sql, false));
            assertReadOnly(type, "UPDATE inventario SET codigo = @codigo", false);
            assertReadOnly(type, "WITH a AS (SELECT @codigo) SELECT * FROM a", true);
        }
        for (DatabaseType type : List.of(DatabaseType.POSTGRESQL, DatabaseType.SQLSERVER, DatabaseType.H2)) {
            assertReadOnly(type, safeAssignments.get(0), false);
        }
        equal(false, SqlExecutionPolicy.readOnly(safeAssignments.get(0)));
        equal(true, SqlExecutionPolicy.referencesSessionVariables("WITH a AS (SELECT @codigo) SELECT * FROM a"));
        equal(false, SqlExecutionPolicy.referencesSessionVariables("SELECT 'valor @codigo' /* @otra */"));
    }

    private static void assertReadOnly(DatabaseType type, String sql, boolean expected) {
        if (SqlExecutionPolicy.readOnly(sql, type) != expected) {
            throw new AssertionError(type + " readOnly(" + sql + ") should be " + expected);
        }
    }
    private static void await(AtomicBoolean busy)throws Exception{long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);while(busy.get()&&System.nanoTime()<end)Thread.sleep(20);SwingUtilities.invokeAndWait(()->{});if(busy.get())throw new AssertionError("Operation timed out");}
    private static <T>T field(Object obj,String name,Class<T> type){try{Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return type.cast(f.get(obj));}catch(Exception e){throw new RuntimeException(e);}}
    private static void set(Object obj,String name,Object value)throws Exception{Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);f.set(obj,value);}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
}
