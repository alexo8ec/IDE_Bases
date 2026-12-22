package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.MetadataFixture;
import com.nexodb.db.*;
import com.nexodb.model.*;
import javax.swing.*;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;

public final class QueryBatchTest {
    public static void main(String[] args) throws Exception {
        var profile=new ConnectionProfile("query-batch","Test",DatabaseType.H2,"",0,"mem:query_batch","sa","jdbc:h2:mem:query_batch","org.h2.Driver",Path.of("build/h2-test.jar").toAbsolutePath().toString(),false);
        try (JdbcSession session=JdbcSession.open(profile,new char[0])) {
            var busy=new AtomicBoolean();var reference=new AtomicReference<QueryPanel>();
            SwingUtilities.invokeAndWait(()->{var panel=new QueryPanel(s->{},busy::set,null);set(panel,"session",session);reference.set(panel);});
            QueryPanel panel=reference.get();
            for (int caret:List.of(0,9,18)) {
                run(panel,busy,"SELECT 1; SELECT 2",caret,-1);
                equal(List.of(1,2),values(panel));
            }
            SwingUtilities.invokeAndWait(() -> {
                var tabs = field(panel, "outputTabs", JTabbedPane.class);
                equal(3, tabs.getTabCount());
                equal(tabs.getComponentAt(0), tabs.getSelectedComponent());
                equal(true, tabs.getComponentAt(1) instanceof QueryResultPanel);
                equal(tr("Mensajes"), tabs.getTitleAt(2));
            });
            run(panel,busy,"SELECT 1; SELECT 2; SELECT 3",10,18);equal(List.of(2),values(panel));
            run(panel,busy,"SELECT ';' AS marker; -- ignored ;\n SELECT 4; -- trailing comment",0,-1);equal(List.of(";",4),values(panel));
            run(panel,busy,"SELECT 5; SELECT * FROM missing_table; SELECT 6",0,-1);equal(List.of(5,6),values(panel));
            if (!field(panel,"messages",JTextArea.class).getText().contains("missing_table")) throw new AssertionError("Statement error missing");
            run(panel,busy,"SELECT 5;\n\nSELECT * FROM missing_table;\nSELECT 6",0,-1);SwingUtilities.invokeAndWait(()->{var editor=field(panel,"editor",SqlEditorPane.class);equal(Set.of(3),editor.errorLines().keySet());equal(3,editor.getDocument().getDefaultRootElement().getElementIndex(editor.getCaretPosition())+1);});
            String selected="SELECT 7;\n\n  SELECT * FROM missing_table;\nSELECT 8";run(panel,busy,selected,selected.indexOf("  SELECT"),selected.indexOf(";\nSELECT 8"));SwingUtilities.invokeAndWait(()->{var editor=field(panel,"editor",SqlEditorPane.class);equal(Set.of(3),editor.errorLines().keySet());editor.restoreText("SELECT 1");equal(true,editor.errorLines().isEmpty());});
            session.execute("CREATE TABLE writes(id INT PRIMARY KEY)",10);
            var confirmations=new AtomicInteger();
            SwingUtilities.invokeAndWait(()->{field(panel,"readOnly",JCheckBox.class).setSelected(false);set(panel,"confirm",(java.util.function.BiPredicate<String,String>)(title,text)->{confirmations.incrementAndGet();return true;});});
            run(panel,busy,"INSERT INTO writes VALUES(1); INSERT INTO writes VALUES(1); INSERT INTO writes VALUES(2)",0,-1);
            equal(1,confirmations.get());equal(List.of(List.of(1)),session.execute("SELECT id FROM writes",10).rows());
            SwingUtilities.invokeAndWait(() -> {
                var tabs = field(panel, "outputTabs", JTabbedPane.class);
                equal(3, tabs.getTabCount());
                equal(tr("Sentencia ") + 1, tabs.getTitleAt(0));
                equal(true, tabs.getComponentAt(1) instanceof SqlErrorPanel);
                equal(tr("Mensajes"), tabs.getTitleAt(2));
            });
        }
        verifySessionVariableBatch(DatabaseType.MYSQL, "MySQL", false);
        verifySessionVariableBatch(DatabaseType.GENERIC, "MariaDB", false);
        verifySessionVariableBatch(DatabaseType.MARIADB, "MariaDB", true);
        verifyMultipleDatabases();
        verifyFederatedResult();
        verifySlowCancellation(false);
        verifySlowCancellation(true);
        System.out.println("QueryBatchTest: OK (batches and databases, slow cancellation scoped to the editor statement)");
    }

    private static void verifyFederatedResult() throws Exception {
        var first = new ConnectionProfile("federated-ui-a","Sucursales",DatabaseType.H2,"",0,"mem:federated_ui_a","sa",
                "jdbc:h2:mem:federated_ui_a","org.h2.Driver",Path.of("build/h2-test.jar").toAbsolutePath().toString(),false);
        var second = new ConnectionProfile("federated-ui-b","Humanlabs",DatabaseType.H2,"",0,"mem:federated_ui_b","sa",
                "jdbc:h2:mem:federated_ui_b","org.h2.Driver",Path.of("build/h2-test.jar").toAbsolutePath().toString(),false);
        try (var a = JdbcSession.open(first,new char[0]); var b = JdbcSession.open(second,new char[0])) {
            a.execute("CREATE TABLE users(id INT PRIMARY KEY)",1);
            b.execute("CREATE TABLE users(id INT PRIMARY KEY)",1);
            a.execute("INSERT INTO users SELECT X FROM SYSTEM_RANGE(1,1000)",1);
            b.execute("INSERT INTO users VALUES(1001),(1002)",1);
            var busy = new AtomicBoolean();
            var panelRef = new AtomicReference<QueryPanel>();
            SwingUtilities.invokeAndWait(() -> {
                var panel = new QueryPanel(s -> {}, busy::set, null);
                set(panel, "session", a);
                panel.setQueryConnections(() -> List.of(a,b));
                panelRef.set(panel);
            });
            var panel = panelRef.get();
            run(panel,busy,"SELECT id FROM @Sucursales.PUBLIC.USERS UNION ALL SELECT id FROM @Humanlabs.PUBLIC.USERS",0,-1);
            SwingUtilities.invokeAndWait(() -> {
                var tabs = field(panel,"outputTabs",JTabbedPane.class);
                equal(2,tabs.getTabCount());
                var result = (QueryResultPanel) tabs.getSelectedComponent();
                equal(1000,result.result().rows().size());
                equal(true,field(result,"reload",JButton.class).isEnabled());
                equal(true,field(result,"edit",JToggleButton.class).isEnabled());
                equal(true,field(result,"next",JButton.class).isEnabled());
                equal(true,field(result,"countRows",JButton.class).isEnabled());
                field(result,"countRows",JButton.class).doClick();
            });
            var total=new AtomicLong(-1);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(total.get()!=1002&&System.nanoTime()<deadline){
                SwingUtilities.invokeAndWait(()->{
                    var result=(QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent();
                    total.set(field(result,"totalRows",Long.class));
                });
                Thread.sleep(25);
            }
            equal(1002L,total.get());
            SwingUtilities.invokeAndWait(()->{
                var result=(QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent();
                field(result,"next",JButton.class).doClick();
            });
            awaitBusy(busy);
            SwingUtilities.invokeAndWait(() -> {
                var result=(QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent();
                equal(List.of(List.of(1001),List.of(1002)),result.result().rows());
                equal(true,field(result,"previous",JButton.class).isEnabled());
                equal(false,field(result,"next",JButton.class).isEnabled());
                field(result,"previous",JButton.class).doClick();
            });
            awaitBusy(busy);
            SwingUtilities.invokeAndWait(()->{
                var result=(QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent();
                equal(1000,result.result().rows().size());
                field(result,"lastPage",JButton.class).doClick();
            });
            awaitBusy(busy);
            SwingUtilities.invokeAndWait(()->{
                var result=(QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent();
                equal(List.of(List.of(1001),List.of(1002)),result.result().rows());
                field(result,"reload",JButton.class).doClick();
            });
            awaitBusy(busy);
            verifyCompleteExport(panel,1002);
            run(panel,busy,"SELECT X AS id FROM SYSTEM_RANGE(1,1500) ORDER BY id LIMIT 1100",0,-1);
            verifyCompleteExport(panel,1100);
        }
    }

    private static void verifyCompleteExport(QueryPanel panel,int rows)throws Exception {
        Path file=java.nio.file.Files.createTempFile("adisdb-ui-export-", ".csv");
        try {
            var result=new AtomicReference<QueryResultPanel>();
            SwingUtilities.invokeAndWait(()->{
                result.set((QueryResultPanel)field(panel,"outputTabs",JTabbedPane.class).getSelectedComponent());
                equal(true,result.get().canExportComplete());
                result.get().startCompleteExport(new ExportChooser.Request(file,com.nexodb.util.DataExporter.Format.CSV));
            });
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            var running=new AtomicBoolean(true);
            while(running.get()&&System.nanoTime()<deadline){
                SwingUtilities.invokeAndWait(()->running.set(field(result.get(),"exportWorker",SwingWorker.class)!=null));
                Thread.sleep(25);
            }
            equal(false,running.get());
            try(var lines=java.nio.file.Files.lines(file)){
                var records=lines.toList();
                equal(rows+1,records.size());
                equal("1",records.get(1));
                equal(Integer.toString(rows),records.get(rows));
            }
        } finally {java.nio.file.Files.deleteIfExists(file);}
    }

    private static void verifySlowCancellation(boolean viaRegistry) throws Exception {
        String profile = viaRegistry ? "query-registry-cancel" : "query-toolbar-cancel";
        var executing = new CountDownLatch(1);
        var finishExecution = new CountDownLatch(1);
        var cancelling = new CountDownLatch(1);
        var finishCancellation = new CountDownLatch(1);
        var statementClosed = new CountDownLatch(1);
        var count = new AtomicInteger();
        var panelRef = new AtomicReference<QueryPanel>();
        var busy = new AtomicBoolean();
        try (var session = MetadataFixture.session(profile, DatabaseType.H2, (proxy, method, arguments) -> null,
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getSchema" -> "PUBLIC";
                    case "setReadOnly" -> null;
                    case "createStatement" -> (Statement) Proxy.newProxyInstance(
                            QueryBatchTest.class.getClassLoader(), new Class<?>[]{Statement.class},
                            (statement, call, values) -> switch (call.getName()) {
                                case "execute" -> {
                                    if (count.incrementAndGet() == 1) {
                                        executing.countDown();
                                        if (!finishExecution.await(10, TimeUnit.SECONDS)) {
                                            throw new AssertionError("The fixture statement waited too long");
                                        }
                                        throw new SQLException("Test statement cancelled", "57014");
                                    }
                                    yield "SELECT 42".equals(values[0]);
                                }
                                case "getResultSet" -> MetadataFixture.rows(new String[]{"value"}, new Object[]{"42"});
                                case "getMoreResults" -> false;
                                case "getUpdateCount" -> -1;
                                case "close" -> { statementClosed.countDown(); yield null; }
                                case "cancel" -> {
                                    cancelling.countDown();
                                    if (!finishCancellation.await(10, TimeUnit.SECONDS)) {
                                        throw new AssertionError("The fixture cancellation waited too long");
                                    }
                                    yield null;
                                }
                                default -> null;
                            });
                    default -> null;
                })) {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    var panel = new QueryPanel(status -> {}, busy::set, null);
                    panelRef.set(panel);
                    set(panel, "session", session);
                    field(panel, "editor", SqlEditorPane.class).restoreText("SELECT 1; SELECT 2");
                    panel.executeCurrent();
                });
                if (!executing.await(3, TimeUnit.SECONDS)) throw new AssertionError("No statement was started");
                var panel = panelRef.get();
                SwingUtilities.invokeLater(() -> {
                    if (viaRegistry) {
                        var task = field(panel, "queryOperation", com.nexodb.util.BackgroundOperations.Operation.class);
                        com.nexodb.util.BackgroundOperations.cancel(task.id());
                    } else field(panel, "cancel", JButton.class).doClick();
                });
                if (!cancelling.await(3, TimeUnit.SECONDS)) throw new AssertionError("Driver was not asked to cancel");
                var heartbeat = new FutureTask<>(() -> true);
                SwingUtilities.invokeLater(heartbeat);
                equal(true, heartbeat.get(2, TimeUnit.SECONDS));

                finishExecution.countDown();
                if (!statementClosed.await(3, TimeUnit.SECONDS)) throw new AssertionError("The statement did not close");
                SwingUtilities.invokeAndWait(() -> {
                    equal(true, busy.get());
                    equal(false, field(panel, "execute", JButton.class).isEnabled());
                    panel.executeCurrent();
                });
                equal(1, count.get());
                finishCancellation.countDown();
                awaitBusy(busy);
                equal(1, count.get());
                run(panel, busy, "SELECT 42", 0, -1);
                equal(List.of("42"), values(panel));
                equal(2, count.get());
            } finally {
                finishExecution.countDown();
                finishCancellation.countDown();
                SwingUtilities.invokeAndWait(() -> {
                    if (panelRef.get() != null) panelRef.get().disposePanel();
                });
            }
        }
    }

    private static void verifyMultipleDatabases() throws Exception {
        var h2 = Path.of("build/h2-test.jar").toUri().toURL();
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{h2}, QueryBatchTest.class.getClassLoader())) {
            var driver = (Driver) loader.loadClass("org.h2.Driver").getConstructor().newInstance();
            verifyMultipleDatabases(driver);
        }
    }

    private static void verifyMultipleDatabases(Driver driver) throws Exception {
        String url = "jdbc:h2:mem:cross_database;MODE=MySQL";
        var credentials = new Properties();
        credentials.setProperty("user", "sa");
        ManagedConnection.Opener opener = () -> mysqlCatalogFixture(driver.connect(url, credentials));
        var profile = new ConnectionProfile("multi-database", "Test", DatabaseType.MYSQL, "", 0,
                "PUBLIC", "", "", "", "", true);
        var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, java.net.URLClassLoader.class);
        constructor.setAccessible(true);
        try (var session = constructor.newInstance(profile, ManagedConnection.wrap(opener.open(), opener, () -> {}), null)) {
            session.execute("CREATE SCHEMA FIRST_DB", 1);
            session.execute("CREATE SCHEMA \"SECOND DB\"", 1);
            session.execute("CREATE TABLE FIRST_DB.sales(id INT)", 1);
            session.execute("CREATE TABLE \"SECOND DB\".sales(id INT, extra INT DEFAULT 200)", 1);
            session.execute("INSERT INTO FIRST_DB.sales VALUES (11), (12), (13), (14)", 1);
            session.execute("INSERT INTO \"SECOND DB\".sales(id) VALUES (21), (22), (23)", 1);
            var busy = new AtomicBoolean();
            var panelRef = new AtomicReference<QueryPanel>();
            SwingUtilities.invokeAndWait(() -> {
                var panel = new QueryPanel(status -> {}, busy::set, null);
                set(panel, "session", session);
                field(panel, "maxRows", JSpinner.class).setValue(2);
                panelRef.set(panel);
            });
            QueryPanel panel = panelRef.get();
            String select = "SELECT id FROM sales ORDER BY id";
            run(panel, busy, "USE FIRST_DB; " + select + "; /* branch */ USE `SECOND DB`; " + select, 0, -1);
            equal(List.of(11, 21), values(panel));
            equal("PUBLIC", session.connection().getCatalog());
            var first = new AtomicReference<QueryResultPanel>();
            var second = new AtomicReference<QueryResultPanel>();
            SwingUtilities.invokeAndWait(() -> {
                var tabs = field(panel, "outputTabs", JTabbedPane.class);
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (!(tabs.getComponentAt(i) instanceof QueryResultPanel grid)) continue;
                    (first.get() == null ? first : second).set(grid);
                    field(grid, "countTimer", javax.swing.Timer.class).stop();
                    field(grid, "prefetchTimer", javax.swing.Timer.class).stop();
                    equal(true, field(grid, "next", JButton.class).isEnabled());
                }
                equal(true, tabs.getTitleAt(tabs.indexOfComponent(first.get())).startsWith("FIRST_DB · "));
                equal(true, tabs.getTitleAt(tabs.indexOfComponent(second.get())).startsWith("SECOND DB · "));
                field(first.get(), "next", JButton.class).doClick();
            });
            awaitBusy(busy);
            equal(List.of(List.of(13), List.of(14)), first.get().result().rows());
            equal("PUBLIC", session.connection().getCatalog());
            equal(List.of(List.of(21), List.of(22)), reload(second.get()).rows());
            equal(List.of(List.of(13), List.of(14)), reload(first.get()).rows());
            equal(3L, count(second.get()));

            run(panel, busy, "USE FIRST_DB; " + select + "; USE UNKNOWN_DB; " + select, 0, -1);
            equal(List.of(11), values(panel));
            equal(Set.of(1), field(panel, "editor", SqlEditorPane.class).errorLines().keySet());
            equal("PUBLIC", session.connection().getCatalog());

            run(panel, busy, "SELECT a.id + b.id FROM FIRST_DB.sales a CROSS JOIN `SECOND DB`.sales b WHERE a.id = 11 AND b.id = 21", 0, -1);
            equal(List.of(32), values(panel));

            String repeat = "SELECT * FROM sales LIMIT 2";
            run(panel, busy, "USE FIRST_DB;\r\n" + repeat + ";\r\nUSE `SECOND DB`;\r\n" + repeat, 0, -1);
            SwingUtilities.invokeAndWait(() -> {
                var tabs = field(panel, "outputTabs", JTabbedPane.class);
                var widths = new ArrayList<Integer>();
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (tabs.getComponentAt(i) instanceof QueryResultPanel grid) widths.add(grid.result().columns().size());
                }
                equal(List.of(1, 2), widths);
            });
            run(panel, busy, "USE FIRST_DB;\r\n" + repeat + ";\r\nUSE `SECOND DB`;\r\nSELECT * FROM missing_table", 0, -1);
            equal(Set.of(4), field(panel, "editor", SqlEditorPane.class).errorLines().keySet());
        }
    }

    /** H2 executes the queries while this adapter models drivers whose catalog selects the database. */
    private static Connection mysqlCatalogFixture(Connection actual) {
        return (Connection) Proxy.newProxyInstance(QueryBatchTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getCatalog": return actual.getSchema();
                        case "setCatalog": actual.setSchema((String) arguments[0]); return null;
                        case "getSchema": return null;
                        default:
                            try { return method.invoke(actual, arguments); }
                            catch (InvocationTargetException error) { throw error.getCause(); }
                    }
                });
    }

    private static QueryResult reload(QueryResultPanel panel) throws Exception {
        var completed = new java.util.concurrent.CompletableFuture<QueryResult>();
        SwingUtilities.invokeAndWait(() -> panel.reloadForReport((result, error) -> {
            if (error == null) completed.complete(result);
            else completed.completeExceptionally(error);
        }));
        return completed.get(15, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static long count(QueryResultPanel panel) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            field(panel, "countTimer", javax.swing.Timer.class).stop();
            JButton count = field(panel, "countRows", JButton.class);
            if (field(panel, "countWorker", SwingWorker.class) == null) count.doClick();
        });
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
        var total = new AtomicLong(-1);
        while (total.get() < 0 && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> total.set(field(panel, "totalRows", Long.class)));
            if (total.get() < 0) Thread.sleep(20);
        }
        return total.get();
    }

    private static void verifySessionVariableBatch(DatabaseType profileType, String databaseProduct, boolean failAssignment) throws Exception {
        List<String> expected = List.of(
                "SET @empresa = 'EMP-DEMO'",
                "SET @fecha_desde = '2025-01-01'",
                "SET @fecha_hasta = '2025-12-31'",
                "SET @codigo = NULL",
                "-- NULL incluye todos los códigos.\nWITH kardex AS (SELECT @empresa AS empresa) SELECT empresa FROM kardex");
        List<String> executed = new ArrayList<>();
        var busy = new AtomicBoolean();
        var readOnly = new AtomicBoolean();
        var panelRef = new AtomicReference<QueryPanel>();
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(QueryBatchTest.class.getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getDatabaseProductName" -> databaseProduct;
                    default -> null;
                });
        Connection connection = (Connection) Proxy.newProxyInstance(QueryBatchTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getMetaData" -> metadata;
                    case "isClosed" -> false;
                    case "getAutoCommit" -> true;
                    case "isReadOnly" -> readOnly.get();
                    case "setReadOnly" -> { readOnly.set((Boolean) arguments[0]); yield null; }
                    case "createStatement" -> variableStatement(expected, executed, readOnly, failAssignment);
                    default -> null;
                });
        var profile = new ConnectionProfile("variable-batch", "Test", profileType, "", 0, "", "", "", "", "", true);
        var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, Connection.class, java.net.URLClassLoader.class);
        constructor.setAccessible(true);
        try (var session = constructor.newInstance(profile, connection, null)) {
            SwingUtilities.invokeAndWait(() -> {
                var panel = new QueryPanel(status -> {}, busy::set, null);
                set(panel, "session", session);
                panelRef.set(panel);
            });
            var panel = panelRef.get();
            String prefix = "DELETE FROM inventario;\n";
            String selected = String.join(";\n", expected) + ";";
            run(panel, busy, prefix + selected + "\nDROP TABLE inventario;", prefix.length(), prefix.length() + selected.length());
            if (failAssignment) {
                equal(expected.subList(0, 3), executed);
                equal(List.of(), values(panel));
                SwingUtilities.invokeAndWait(() -> {
                    var tabs = field(panel, "outputTabs", JTabbedPane.class);
                    equal(2, tabs.getTabCount());
                    equal(true, tabs.getSelectedComponent() instanceof SqlErrorPanel);
                    equal(tr("Mensajes"), tabs.getTitleAt(1));
                    String messages = field(panel, "messages", JTextArea.class).getText();
                    equal(true, messages.contains("Fixture rejected variable assignment"));
                    equal(Set.of(4), field(panel, "editor", SqlEditorPane.class).errorLines().keySet());
                });
            } else {
                equal(expected, executed);
                equal(List.of("EMP-DEMO"), values(panel));
                SwingUtilities.invokeAndWait(() -> {
                    var tabs = field(panel, "outputTabs", JTabbedPane.class);
                    equal(2, tabs.getTabCount());
                    equal(tabs.getComponentAt(0), tabs.getSelectedComponent());
                    equal(tr("Mensajes"), tabs.getTitleAt(1));
                    var grid = (QueryResultPanel) tabs.getSelectedComponent();
                    equal(session, grid.origin());
                    equal(false, field(grid, "reload", JButton.class).isEnabled());
                    equal(false, field(grid, "pageable", Boolean.class));
                    String messages = field(panel, "messages", JTextArea.class).getText();
                    for (int statement = 1; statement < expected.size(); statement++) {
                        String heading = "] " + tr("Sentencia ") + statement + "\n";
                        if (!messages.contains(heading)) throw new AssertionError("Missing SET completion: " + statement);
                    }
                });
            }
        }
    }

    private static Statement variableStatement(List<String> expected, List<String> executed, AtomicBoolean readOnly, boolean failAssignment) {
        AtomicReference<ResultSet> rows = new AtomicReference<>();
        AtomicInteger updateCount = new AtomicInteger(-1);
        return (Statement) Proxy.newProxyInstance(QueryBatchTest.class.getClassLoader(), new Class<?>[]{Statement.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "execute" -> {
                        equal(true, readOnly.get());
                        String sql = (String) arguments[0];
                        equal(expected.get(executed.size()), sql);
                        executed.add(sql);
                        if (failAssignment && executed.size() == 3) throw new SQLException("Fixture rejected variable assignment", "42000");
                        if (executed.size() == expected.size()) {
                            rows.set(MetadataFixture.rows(new String[]{"empresa"}, new Object[]{"EMP-DEMO"}));
                            yield true;
                        }
                        updateCount.set(0);
                        yield false;
                    }
                    case "getResultSet" -> rows.get();
                    case "getUpdateCount" -> updateCount.get();
                    case "getMoreResults" -> { updateCount.set(-1); yield false; }
                    default -> null;
                });
    }

    private static void run(QueryPanel panel,AtomicBoolean busy,String sql,int start,int end) throws Exception {
        SwingUtilities.invokeAndWait(()->{var editor=field(panel,"editor",SqlEditorPane.class);editor.restoreText(sql);if(end<0)editor.setCaretPosition(Math.min(start,sql.length()));else editor.select(start,end);panel.executeCurrent();});
        awaitBusy(busy);
    }

    private static void awaitBusy(AtomicBoolean busy) throws Exception {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (busy.get() && System.nanoTime()<deadline) Thread.sleep(20);
        SwingUtilities.invokeAndWait(()->{});
        if (busy.get()) throw new AssertionError("Query timed out");
    }

    private static List<Object> values(QueryPanel panel) throws Exception {
        var results=new AtomicReference<List<Object>>();
        SwingUtilities.invokeAndWait(()->{var values=new ArrayList<Object>();var tabs=field(panel,"outputTabs",JTabbedPane.class);for(int i=0;i<tabs.getTabCount();i++)if(tabs.getComponentAt(i) instanceof QueryResultPanel grid)values.add(grid.result().rows().get(0).get(0));results.set(values);});
        return results.get();
    }
    private static <T>T field(Object obj,String name,Class<T> type) {try {var field=obj.getClass().getDeclaredField(name);field.setAccessible(true);return type.cast(field.get(obj));}catch(Exception error){throw new RuntimeException(error);}}
    private static void set(Object obj,String name,Object value) {try {var field=obj.getClass().getDeclaredField(name);field.setAccessible(true);field.set(obj,value);}catch(Exception error){throw new RuntimeException(error);}}
    private static void equal(Object expected,Object actual) {if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
}
