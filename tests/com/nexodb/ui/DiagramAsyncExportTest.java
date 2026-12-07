package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.awt.Color;
import java.awt.Container;
import java.awt.Font;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

public final class DiagramAsyncExportTest {
    private static final int TABLES = Integer.getInteger("nexodb.test.diagramTables", 500);

    public static void main(String[] args) throws Exception {
        FlatLightLaf.setup();
        Path root = Files.createTempDirectory("adisdb-er-export-qa-");
        var profile = new ConnectionProfile("er-export", "ER export fixture", DatabaseType.H2,
                "", 0, "PUBLIC", "sa", "jdbc:h2:mem:er_export", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            verifyFailedAndCancelledWrites(root);
            verifyCroppedRaster();
            List<String> names = new ArrayList<>();
            try (var statement = session.connection().createStatement()) {
                for (int index = 0; index < TABLES; index++) {
                    String name = "ER_" + index;
                    String relation = index % 2 == 1 ? ",PARENT_ID INT REFERENCES ER_0(ID)" : "";
                    statement.execute("CREATE TABLE " + name + " (ID INT PRIMARY KEY, LABEL VARCHAR(35) DEFAULT 'Café'" + relation + ")");
                    names.add(name);
                }
            }
            var pane = edt(() -> new VisualDatabasePanel(session, "PUBLIC", true, sql -> {}, item -> {}));
            try {
                await(() -> ((DefaultListModel<?>) field(pane, "names")).size() == names.size());
                edt(() -> invoke(pane, "startBatchGeneration", new Class<?>[]{List.class}, names));
                await(() -> field(pane, "generationTimer") == null && field(pane, "relationshipWorker") == null);
                DiagramRaster snapshot = edt(() -> (DiagramRaster) invoke(pane, "captureDiagram", new Class<?>[]{boolean.class}, false));
                if (snapshot.cards().size() != TABLES || snapshot.links().size() != TABLES / 2
                        || snapshot.cards().stream().flatMap(card -> card.rows().stream())
                        .noneMatch(row -> row.name().equals("LABEL") && row.detail().contains("(35)"))) {
                    throw new AssertionError("Incomplete export snapshot");
                }
                Path png = root.resolve("diagrama.png");
                AtomicInteger ticks = new AtomicInteger();
                Timer heartbeat = new Timer(20, event -> ticks.incrementAndGet());
                long started = System.nanoTime();
                edt(() -> {
                    heartbeat.start();
                    invoke(pane, "startDiagramExport", new Class<?>[]{Path.class, String.class, boolean.class}, png, "png", false);
                    var cancel = (JButton) field(pane, "cancelExport");
                    if (!cancel.isVisible() || !cancel.isEnabled()) throw new AssertionError("Cancellation is unavailable during export");
                    return null;
                });
                long submittedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
                await(() -> field(pane, "exportWorker") == null);
                edt(() -> { heartbeat.stop(); return null; });
                var image = ImageIO.read(png.toFile());
                if (ticks.get() == 0 || image == null || image.getWidth() > 12_000 || image.getHeight() > 12_000
                        || (long) image.getWidth() * image.getHeight() > 12_000_000) {
                    throw new AssertionError("Frozen window or invalid raster");
                }
                Path jpg = root.resolve("vista.jpg");
                edt(() -> {
                    pane.setSize(1_100, 740);
                    layout(pane);
                    return invoke(pane, "startDiagramExport", new Class<?>[]{Path.class, String.class, boolean.class}, jpg, "jpg", true);
                });
                await(() -> field(pane, "exportWorker") == null);
                var viewport = ImageIO.read(jpg.toFile());
                if (viewport == null || viewport.getWidth() > 1_100 || viewport.getHeight() > 740) {
                    throw new AssertionError("Visible-area export exceeds the viewport");
                }
                Path pdf = root.resolve("diagrama.pdf");
                Files.writeString(pdf, "old export");
                edt(() -> invoke(pane, "startDiagramExport", new Class<?>[]{Path.class, String.class, boolean.class}, pdf, "pdf", false));
                await(() -> field(pane, "exportWorker") == null);
                String pdfBytes = new String(Files.readAllBytes(pdf), StandardCharsets.ISO_8859_1);
                int reference = pdfBytes.lastIndexOf("startxref\n");
                if (!pdfBytes.startsWith("%PDF-1.4") || !pdfBytes.contains("/Subtype /Image") || reference < 0) {
                    throw new AssertionError("The completed PDF did not replace the previous file with a diagram");
                }
                int offsetStart = reference + "startxref\n".length();
                int xrefOffset = Integer.parseInt(pdfBytes.substring(offsetStart, pdfBytes.indexOf('\n', offsetStart)));
                if (!pdfBytes.startsWith("xref\n", xrefOffset)) throw new AssertionError("The PDF cross-reference offset is invalid");
                try (var files = Files.list(root)) {
                    if (files.anyMatch(path -> path.toString().endsWith(".tmp"))) throw new AssertionError("Export left a partial file");
                }
                System.out.printf("DiagramAsyncExportTest: OK (%d tables, %d relationships, %d x %d PNG, submitted in %d ms, %d EDT ticks, viewport JPG and PDF replacement, original retained after failure and cancellation)%n",
                        TABLES, TABLES / 2, image.getWidth(), image.getHeight(), submittedMillis, ticks.get());
            } finally { edt(() -> { pane.disposePanel(); return null; }); }
        } finally {
            try (var files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.exit(0);
    }

    private static void verifyFailedAndCancelledWrites(Path root) throws IOException {
        Path previous = root.resolve("original.png");
        String original = "contenido anterior";
        Files.writeString(previous, original);
        try {
            DiagramImageOutput.publish(previous, () -> false, temporary -> {
                Files.writeString(temporary, "archivo incompleto");
                throw new IOException("codec error");
            });
            throw new AssertionError("The encoder failure was not propagated");
        } catch (IOException error) {
            if (!"codec error".equals(error.getMessage()) || !original.equals(Files.readString(previous))) throw error;
        }
        var cancelled = new AtomicBoolean();
        try {
            DiagramImageOutput.publish(previous, cancelled::get, temporary -> {
                Files.writeString(temporary, "imagen completa que se canceló");
                cancelled.set(true);
            });
            throw new AssertionError("The export was published after cancellation");
        } catch (CancellationException expected) {
            if (!original.equals(Files.readString(previous))) throw new AssertionError("Cancellation modified the destination");
        }
    }

    private static void verifyCroppedRaster() {
        var palette = new DiagramRaster.Palette(Color.WHITE, Color.GRAY, Color.LIGHT_GRAY,
                Color.BLACK, Color.GRAY, Color.RED);
        var card = new DiagramRaster.Card(360, 140, 160, 95, "ORDERS", "TABLA", Color.WHITE,
                Color.GREEN, Color.BLACK, Color.LIGHT_GRAY, 25, 0, List.of(new DiagramRaster.Row("ID", "INT")));
        var link = new DiagramRaster.Link(new DiagramRaster.Anchor(280, 195), new DiagramRaster.Anchor(360, 195), 320, false);
        var raster = new DiagramRaster(new DiagramRaster.Region(300, 135, 180, 90), false, palette,
                new Font(Font.SANS_SERIF, Font.PLAIN, 12), List.of(card), List.of(link));
        var image = raster.render(() -> false);
        if (image.getWidth() != 180 || image.getHeight() != 90
                || image.getRGB(170, 8) != Color.GREEN.getRGB() || image.getRGB(10, 60) != Color.RED.getRGB()) {
            throw new AssertionError("The exported viewport moved or dropped a card or relationship");
        }
    }

    private static void layout(Container container) {
        container.doLayout();
        for (var child : container.getComponents()) if (child instanceof Container nested) layout(nested);
    }

    private static void await(Callable<Boolean> check) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        while (System.nanoTime() < deadline) {
            if (edt(check)) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Diagram operation timed out");
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... parameters) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(target, parameters);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static <T> T edt(Callable<T> callback) throws Exception {
        var task = new FutureTask<>(callback);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
