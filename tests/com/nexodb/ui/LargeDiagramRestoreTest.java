package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AtomicProperties;
import javax.swing.*;
import java.awt.Component;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class LargeDiagramRestoreTest {
    private static final int TABLES = Integer.getInteger("nexodb.test.diagramTables", 1_002);

    public static void main(String[] args) throws Exception {
        FlatLightLaf.setup();
        var profile = new ConnectionProfile("large-er", "Temporary ER model", DatabaseType.H2, "", 0,
                "PUBLIC", "sa", "jdbc:h2:mem:large_er", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        try (JdbcSession session = JdbcSession.open(profile, new char[0])) {
            List<String> names = new ArrayList<>();
            try (var sql = session.connection().createStatement()) {
                for (int i = 0; i < TABLES; i++) {
                    String name = "ER_" + String.format(Locale.ROOT, "%04d", i);
                    names.add(name);
                    String foreignKey = i > 0 && i % 2 == 1 ? ", PARENT_ID INT REFERENCES ER_0000(ID)" : "";
                    sql.execute("CREATE TABLE " + name + "(ID INT PRIMARY KEY" + foreignKey + ")");
                }
            }
            var panel = edt(() -> new VisualDatabasePanel(session, "PUBLIC", true, sql -> {}, table -> {}));
            JFrame frame = edt(() -> {
                JFrame window = new JFrame("Large ER");
                window.add(panel);
                window.setSize(1150, 740);
                window.setVisible(true);
                return window;
            });
            AtomicInteger heartbeats = new AtomicInteger();
            var heartbeat = new javax.swing.Timer(35, event -> heartbeats.incrementAndGet());
            try {
                await(() -> ((DefaultListModel<?>) field(panel, "names")).size() == TABLES);
                edt(() -> call(panel, "startBatchGeneration", List.class, names));
                await(() -> field(panel, "generationTimer") == null && field(panel, "relationshipWorker") == null);
                var baseline = edt(() -> (Properties) call(panel, "layoutState", null, null));
                Path file = Files.createTempFile("adisdb-large-er-", ".nexodiagram");
                Properties fromDisk;
                try {
                    AtomicProperties.write(file, baseline);
                    fromDisk = AtomicProperties.read(file);
                } finally {
                    Files.deleteIfExists(file);
                }
                long started = System.nanoTime();
                int generation = edt(() -> {
                    if (!Integer.toString(TABLES).equals(baseline.getProperty("count"))) throw new AssertionError("Incomplete saved diagram");
                    String farName = names.get(TABLES - 1);
                    var layoutCards = (Map<?, ?>) field(panel, "cards");
                    var before = ((Component) layoutCards.get(farName)).getBounds();
                    int beforeGeneration = (Integer) field(panel, "relationshipLoadGeneration");
                    heartbeat.start();
                    call(panel, "restoreLayout", Properties.class, fromDisk);
                    if (field(panel, "generationTimer") == null || layoutCards.size() != TABLES
                            || !before.equals(((Component) layoutCards.get(farName)).getBounds())) {
                        throw new AssertionError("Opening the new layout blocked or cleared the visible diagram");
                    }
                    return beforeGeneration;
                });
                await(() -> field(panel, "generationTimer") == null && field(panel, "relationshipWorker") == null);
                edt(() -> { heartbeat.stop(); return null; });
                long restoredMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                if (heartbeats.get() < 5) throw new AssertionError("The EDT did not dispatch events during restore");
                var restored = edt(() -> (Properties) call(panel, "layoutState", null, null));
                if (!baseline.equals(restored)
                        || edt(() -> (Integer) field(panel, "relationshipLoadGeneration")) != generation + 1) {
                    throw new AssertionError("Expected preserved layout and one relationship read");
                }
                int links = edt(() -> ((Map<?, ?>) field(panel, "foreignKeys")).size());
                if (links != TABLES / 2) throw new AssertionError("Missing foreign keys after restore: " + links);
                long exportStarted = System.nanoTime();
                DiagramRaster raster = edt(() -> (DiagramRaster) call(panel, "captureDiagram", boolean.class, false));
                BufferedImage full = raster.render(() -> false);
                long exportMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - exportStarted);
                if (full.getHeight() > 12_000 || full.getWidth() > 12_000
                        || (long) full.getWidth() * full.getHeight() > 12_000_000L) {
                    throw new AssertionError("Full-diagram raster exceeded the export limits");
                }
                System.out.printf(Locale.ROOT, "Large diagram: %d tables, %d FKs, preserved layout, one catalog refresh, restore %d ms, %d EDT heartbeats, raster %d ms (%d x %d)%n",
                        TABLES, links, restoredMillis, heartbeats.get(), exportMillis, full.getWidth(), full.getHeight());
            } finally {
                edt(() -> { heartbeat.stop(); panel.disposePanel(); frame.dispose(); return null; });
            }
        }
        System.exit(0);
    }

    private static Object field(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static Object call(Object target, String name, Class<?> parameter, Object value) throws Exception {
        Method method = parameter == null ? target.getClass().getDeclaredMethod(name) : target.getClass().getDeclaredMethod(name, parameter);
        method.setAccessible(true);
        return parameter == null ? method.invoke(target) : method.invoke(target, value);
    }

    private static <T> T edt(Callable<T> callback) throws Exception {
        var task = new FutureTask<>(callback);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(BooleanSupplier predicate) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            if (edt(predicate::getAsBoolean)) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Diagram operation did not finish");
    }
}
