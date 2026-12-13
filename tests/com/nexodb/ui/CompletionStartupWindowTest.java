package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.event.ActionEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class CompletionStartupWindowTest {
    public static void main(String[] args) throws Exception {
        FlatLightLaf.setup();
        Path driver = Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath();
        String database = "completion_startup";
        var profile = new ConnectionProfile(database, "Completion test", DatabaseType.H2, "", 0,
                "mem:" + database, "sa", "jdbc:h2:mem:" + database,
                "org.h2.Driver", driver.toString(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            session.execute("CREATE TABLE people(id INT, name VARCHAR(20), note VARCHAR(30))", 10);
            verify(session);
        }
    }

    static void verify(JdbcSession session) throws Exception {
        var schemaDiscovery = new CountDownLatch(1);
        var releaseDiscovery = new CountDownLatch(1);
        var panelRef = new AtomicReference<QueryPanel>();
        var windowRef = new AtomicReference<JFrame>();
        try (JdbcSession delayed = withDelayedSchemas(session, schemaDiscovery, releaseDiscovery)) {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    var panel = new QueryPanel(text -> {}, busy -> {});
                    panel.setSession(delayed);
                    panelRef.set(panel);
                    var window = new JFrame();
                    windowRef.set(window);
                    window.setContentPane(panel);
                    window.setSize(1100, 700);
                    window.setVisible(true);
                    SqlEditorPane editor = field(panel, "editor", SqlEditorPane.class);
                    editor.setText("SELECT p. FROM people p");
                    editor.setCaretPosition("SELECT p.".length());
                    field(panel, "completionTimer", javax.swing.Timer.class).stop();
                });
                if (!schemaDiscovery.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("The initial schema discovery did not reach the JDBC driver");
                }
                QueryPanel panel = panelRef.get();
                SqlEditorPane editor = field(panel, "editor", SqlEditorPane.class);
                SwingUtilities.invokeAndWait(() -> {
                    windowRef.get().toFront();
                    editor.requestFocusInWindow();
                });
                await(editor::isFocusOwner);
                SwingUtilities.invokeAndWait(() -> {
                    var trigger = editor.getActionMap().get("show-completions");
                    trigger.actionPerformed(new ActionEvent(editor, ActionEvent.ACTION_PERFORMED, "complete"));
                    if (field(panel, "columnWorker", SwingWorker.class) != null) {
                        throw new AssertionError("Column completion used an unfinished JDBC schema");
                    }
                    if (field(panel, "deferredCompletion", Object.class) == null) {
                        throw new AssertionError("The request was lost while loading its JDBC schema");
                    }
                    invoke(panel, "dismissCompletionOrCancelSql", new Class<?>[0]);
                    equal(null, field(panel, "deferredCompletion", Object.class));
                    trigger.actionPerformed(new ActionEvent(editor, ActionEvent.ACTION_PERFORMED, "complete"));
                });
                releaseDiscovery.countDown();
                await(() -> field(panel, "completionModel", DefaultListModel.class).contains("NAME"));
                SwingUtilities.invokeAndWait(() -> {
                    JList<?> list = field(panel, "completionList", JList.class);
                    DefaultListModel<?> values = field(panel, "completionModel", DefaultListModel.class);
                    int index = values.indexOf("NAME");
                    if (index < 0) throw new AssertionError("NAME completion disappeared");
                    list.setSelectedIndex(index);
                    equal("NAME", list.getSelectedValue());
                    invoke(panel, "acceptCompletion", new Class<?>[0]);
                    equal("SELECT p.NAME FROM people p", editor.getText());
                });
            } finally {
                releaseDiscovery.countDown();
                SwingUtilities.invokeAndWait(() -> {
                    if (windowRef.get() != null) windowRef.get().dispose();
                });
            }
        }
        System.out.println("Completion while discovering an H2 schema: OK (deferred, cancel and replay)");
    }

    private static JdbcSession withDelayedSchemas(JdbcSession session, CountDownLatch started,
                                                  CountDownLatch release) throws Exception {
        var delegate = session.connection();
        var metadata = delegate.getMetaData();
        var delayedMetadata = (java.sql.DatabaseMetaData) Proxy.newProxyInstance(
                CompletionStartupWindowTest.class.getClassLoader(), new Class<?>[]{java.sql.DatabaseMetaData.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getSchemas") && method.getParameterCount() == 0) {
                        started.countDown();
                        if (!release.await(20, TimeUnit.SECONDS)) {
                            throw new java.sql.SQLException("The test did not release schema discovery");
                        }
                    }
                    return forward(metadata, method, args);
                });
        var connection = (java.sql.Connection) Proxy.newProxyInstance(CompletionStartupWindowTest.class.getClassLoader(),
                new Class<?>[]{java.sql.Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "close" -> null;
                    case "getMetaData" -> delayedMetadata;
                    default -> forward(delegate, method, args);
                });
        var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, java.sql.Connection.class,
                java.net.URLClassLoader.class);
        constructor.setAccessible(true);
        return constructor.newInstance(session.profile(), connection, null);
    }

    private static Object forward(Object delegate, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(delegate, args);
        } catch (InvocationTargetException error) {
            throw error.getCause();
        }
    }

    private static void await(BooleanSupplier condition) throws Exception {
        var matched = new AtomicBoolean();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> matched.set(condition.getAsBoolean()));
            if (matched.get()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for the deferred completion");
    }

    private static <T> T field(Object target, String name, Class<T> type) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(target));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void invoke(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Method method = target.getClass().getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(target, args);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected [" + expected + "] got [" + actual + "]");
        }
    }
}
