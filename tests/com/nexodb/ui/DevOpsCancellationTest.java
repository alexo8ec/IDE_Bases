package com.nexodb.ui;

import com.nexodb.MetadataFixture;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.ManagedConnection;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.sql.Connection;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JTable;
import javax.swing.SwingUtilities;

/** Exercises the comparison lifecycle with controlled delay in the JDBC transport. */
public final class DevOpsCancellationTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-devops-cancellation-");
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        try {
            verify(Files.createDirectory(root.resolve("shared")), false, false);
            verify(Files.createDirectory(root.resolve("auxiliary")), true, false);
            verify(Files.createDirectory(root.resolve("closed-tab")), true, true);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("DevOpsCancellationTest: OK (slow close off the EDT, shared session retained, cancelled result rejected, fresh retry and closed-tab cleanup)");
    }

    private static void verify(Path root, boolean useAuxiliary, boolean disposeDuringRead) throws Exception {
        var stallNextRead = new AtomicBoolean();
        var tableName = new AtomicReference<>("before_cancel");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closingAuxiliary = new CountDownLatch(1);
        var releaseClose = new CountDownLatch(1);
        var originClosed = new AtomicBoolean();
        try (var metadata = MetadataFixture.session("cancellation-qa", DatabaseType.MYSQL, (proxy, method, values) -> switch (method.getName()) {
            case "getTables" -> {
                String name = tableName.get();
                if (stallNextRead.getAndSet(false)) {
                    entered.countDown();
                    boolean waiting = true;
                    while (waiting) {
                        try { waiting = !release.await(10, TimeUnit.SECONDS); }
                        catch (InterruptedException ignored) { }
                    }
                }
                yield MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"}, new Object[]{name, "TABLE"});
            }
            case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME","COLUMN_NAME","TYPE_NAME","COLUMN_SIZE",
                            "DECIMAL_DIGITS","NULLABLE","COLUMN_DEF","IS_AUTOINCREMENT","ORDINAL_POSITION"},
                    new Object[]{tableName.get(),"id","BIGINT",19,0,0,null,"YES",1});
            case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[]{"COLUMN_NAME"});
            default -> throw new AssertionError("Unexpected metadata call: " + method.getName());
        }); var session = useAuxiliary ? managed(metadata, originClosed, closingAuxiliary, releaseClose) : metadata) {
            var project = SqlProjectService.create(root, "cancel");
            var panel = edt(() -> new DatabaseDevOpsPanel(session, "db1", project, ignored -> {}));
            await(() -> field(panel, "comparisonWorker") == null);
            var grid = (JTable) field(panel, "table");
            if (!"before_cancel".equals(grid.getValueAt(0, 1))) throw new AssertionError("The baseline result did not load");
            var refresh = button(panel, "Comparar ahora");
            var cancel = button(panel, "Cancelar");
            tableName.set("cancelled_result");
            stallNextRead.set(true);
            edt(() -> { refresh.doClick(0); return null; });
            if (!entered.await(5, TimeUnit.SECONDS)) {
                release.countDown();
                releaseClose.countDown();
                throw new AssertionError("The delayed catalog read did not begin");
            }
            Object reading = field(panel, "comparisonWorker");
            try {
                var cancelAndRetry = new FutureTask<>(() -> {
                    if (disposeDuringRead) panel.disposePanel();
                    else cancel.doClick(0);
                    refresh.doClick(0);
                    if (field(panel, "comparisonWorker") != reading) {
                        throw new AssertionError("A new comparison took ownership before the cancelled one released its reader");
                    }
                    if (!"before_cancel".equals(grid.getValueAt(0, 1))) {
                        throw new AssertionError("Cancel discarded the previously displayed result");
                    }
                    return true;
                });
                SwingUtilities.invokeLater(cancelAndRetry);
                if (!cancelAndRetry.get(3, TimeUnit.SECONDS)) throw new AssertionError("The EDT stalled on cancellation");
            } finally {
                release.countDown();
            }
            try {
                if (useAuxiliary) {
                    if (!closingAuxiliary.await(5, TimeUnit.SECONDS)) throw new AssertionError("The auxiliary reader was not closed");
                    var heartbeat = new FutureTask<>(() -> !originClosed.get() && field(panel, "comparisonWorker") == reading);
                    SwingUtilities.invokeLater(heartbeat);
                    if (!heartbeat.get(2, TimeUnit.SECONDS)) throw new AssertionError("The original connection or interface was blocked");
                }
            } finally {
                releaseClose.countDown();
            }
            await(() -> field(panel, "comparisonWorker") == null);
            if (!"before_cancel".equals(grid.getValueAt(0, 1))) throw new AssertionError("The cancelled result was published");
            if (disposeDuringRead) {
                if (originClosed.get()) throw new AssertionError("Closing a comparison tab closed the primary session");
                return;
            }
            tableName.set("after_retry");
            edt(() -> { refresh.doClick(0); return null; });
            await(() -> field(panel, "comparisonWorker") == null);
            if (!"after_retry".equals(grid.getValueAt(0, 1))) throw new AssertionError("The next comparison could not refresh the view");
        }
    }

    private static JdbcSession managed(JdbcSession metadata, AtomicBoolean originClosed,
                                       CountDownLatch closing, CountDownLatch releaseClose) throws Exception {
        var closeOnce = new AtomicBoolean();
        Connection raw = metadata.connection();
        Connection connection = ManagedConnection.wrap(physical(raw, originClosed, () -> {}), () ->
                physical(raw, new AtomicBoolean(), () -> {
                    if (!closeOnce.compareAndSet(false, true)) return;
                    closing.countDown();
                    if (!releaseClose.await(8, TimeUnit.SECONDS)) throw new AssertionError("The slow-close fixture was not released");
                }), () -> {});
        var factory = JdbcSession.class.getDeclaredConstructor(com.nexodb.model.ConnectionProfile.class,
                Connection.class, URLClassLoader.class);
        factory.setAccessible(true);
        return factory.newInstance(metadata.profile(), connection, null);
    }

    private static Connection physical(Connection raw, AtomicBoolean closed, CloseFixture onClose) {
        return (Connection) Proxy.newProxyInstance(DevOpsCancellationTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "close" -> {
                        onClose.run();
                        closed.set(true);
                        yield null;
                    }
                    case "isClosed" -> closed.get();
                    case "isValid" -> !closed.get();
                    case "getSchema" -> "public";
                    case "getTransactionIsolation" -> Connection.TRANSACTION_READ_COMMITTED;
                    case "setCatalog", "setSchema", "setReadOnly", "setTransactionIsolation", "setAutoCommit" -> null;
                    default -> {
                        try { yield method.invoke(raw, args); }
                        catch (InvocationTargetException wrapped) { throw wrapped.getCause(); }
                    }
                });
    }

    @FunctionalInterface
    private interface CloseFixture { void run() throws Exception; }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
    private static JButton button(Component root, String title) {
        if (root instanceof JButton button && title.equals(button.getText())) return button;
        if (root instanceof Container container) for (var child : container.getComponents()) {
            JButton result = button(child, title);
            if (result != null) return result;
        }
        return null;
    }
    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
    private static void await(Callable<Boolean> condition) throws Exception {
        for (int attempt = 0; attempt < 250; attempt++) {
            if (edt(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("The comparison did not finish");
    }
}
