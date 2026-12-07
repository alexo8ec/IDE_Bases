package com.nexodb.ui;

import com.nexodb.MetadataFixture;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.tools.ThreeWaySchemaDiff;
import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;

public final class DevOpsCompactWindowTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-devops-compact-");
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        try {
            verify(root, args.length == 0 ? null : Path.of(args[0]));
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("DevOpsCompactWindowTest: OK (reachable lists, movable divider and fixed actions after 2,000 differences)");
        System.exit(0);
    }

    private static void verify(Path root, Path preview) throws Exception {
        ThemeManager.select("dark");
        SqlProjectService project = SqlProjectService.create(root, "temporary-review");
        try (var session = MetadataFixture.session("layout-qa", DatabaseType.MYSQL, (proxy, method, values) -> switch (method.getName()) {
            case "getTables" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"},
                    new Object[]{"invoices", "TABLE"});
            case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME","COLUMN_NAME","TYPE_NAME","COLUMN_SIZE",
                            "DECIMAL_DIGITS","NULLABLE","COLUMN_DEF","IS_AUTOINCREMENT","ORDINAL_POSITION"},
                    new Object[]{"invoices","id","BIGINT",19,0,0,null,"YES",1});
            case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[]{"COLUMN_NAME"});
            default -> throw new AssertionError("Unexpected metadata operation: " + method.getName());
        })) {
            var comparisons = new AtomicInteger();
            var panel = edt(() -> {
                var workspace = new DatabaseDevOpsPanel(session, "db1", project, ignored -> {});
                ((JTable) field(workspace, "table")).getModel().addTableModelListener(event -> comparisons.incrementAndGet());
                return workspace;
            });
            var window = edt(() -> {
                var frame = new JFrame("Database DevOps compact");
                frame.add(panel);
                frame.setSize(900, 620);
                frame.setVisible(true);
                return frame;
            });
            try {
                for (int count = 0; edt(() -> field(panel, "comparisonWorker") != null); count++) {
                    if (count >= 200) throw new AssertionError("The fixture comparison did not finish");
                    Thread.sleep(50);
                }
                edt(() -> {
                    var review = (ThreeWayReviewPanel) field(panel, "threeWayPanel");
                    var mainTable = (JTable) field(panel, "table");
                    var changes = (JTable) field(review, "changes");
                    var reviewEvents = new AtomicInteger();
                    changes.getModel().addTableModelListener(event -> reviewEvents.incrementAndGet());
                    var differentSchemas = IntStream.range(0, 2_000).mapToObj(index -> {
                        String tableName = index == 0 ? "invoices" : "test_" + index;
                        return new ThreeWaySchemaDiff.Change("table:" + tableName, "TABLE", tableName,
                                ThreeWaySchemaDiff.Status.BASE_ONLY, "sample", "", "", "Only in the test database.");
                    }).toList();
                    review.setData(null, List.of(), List.of(), new ThreeWaySchemaDiff.Result(differentSchemas, List.of()));
                    if (comparisons.get() != 1 || reviewEvents.get() != 1 || changes.getRowCount() != differentSchemas.size()) {
                        throw new AssertionError("A comparison should populate its table in one event");
                    }
                    var tabs = find(panel, JTabbedPane.class);
                    if (tabs == null) throw new AssertionError("Missing review tabs");
                    tabs.setSelectedComponent(review);
                    window.validate();
                    var divider = find(panel, JSplitPane.class);
                    int minimum = divider.getMinimumDividerLocation();
                    int maximum = divider.getMaximumDividerLocation();
                    if (maximum - minimum < 20) throw new AssertionError("The review divider has no room to move");
                    int location = minimum + (maximum - minimum) / 2;
                    divider.setDividerLocation(location);
                    window.validate();
                    if (divider.getUI().getDividerLocation(divider) != location) {
                        throw new AssertionError("The comparison divider did not keep its new position");
                    }
                    var resolution = (JButton) field(review, "useBase");
                    assertRow(panel, mainTable, "Main migration selector");
                    assertRow(panel, changes, "Three-way object list");
                    reveal(panel, resolution, new Rectangle(resolution.getSize()));
                    if (!resolution.getVisibleRect().contains(new Rectangle(resolution.getSize()))) {
                        throw new AssertionError("The resolution action is clipped: " + resolution.getVisibleRect());
                    }
                    resolution.doClick(0);
                    if (review.resolutionFor("table:invoices") != ThreeWayReviewPanel.Resolution.BASE) {
                        throw new AssertionError("The visible action did not save the selected source");
                    }
                    for (String action : List.of("Copiar SQL", "Diseñar migración", "Validar sandbox")) {
                        JButton button = findButton(panel, action);
                        if (button == null || !button.getVisibleRect().contains(new Rectangle(button.getSize()))) {
                            throw new AssertionError("The workspace footer action is out of reach: " + action);
                        }
                    }
                    if (preview != null) {
                        var header = changes.getTableHeader();
                        reveal(panel, header, new Rectangle(header.getSize()));
                        writePreview(window, preview);
                    }
                    return null;
                });
            } finally {
                edt(() -> { window.dispose(); return null; });
            }
        }
    }

    private static void assertRow(DatabaseDevOpsPanel panel, JTable table, String name) {
        if (table.getRowCount() == 0) throw new AssertionError(name + " lost comparison data");
        reveal(panel, table, table.getCellRect(0, 0, true));
        Rectangle visible = table.getVisibleRect();
        if (visible.width <= 0 || visible.height < table.getRowHeight()) {
            for (Component child = table; child != null; child = child.getParent()) {
                System.out.println(child.getClass().getSimpleName() + " " + child.getBounds()
                        + " min=" + child.getMinimumSize());
            }
            throw new AssertionError(name + " clips its first row (" + visible + ", row height " + table.getRowHeight() + ")");
        }
    }

    private static void reveal(DatabaseDevOpsPanel panel, Component component, Rectangle local) {
        for (Component child : panel.getComponents()) {
            if (!(child instanceof JScrollPane scroll)) continue;
            var view = scroll.getViewport().getView();
            if (!SwingUtilities.isDescendingFrom(component, view)) continue;
            Rectangle target = SwingUtilities.convertRectangle(component, local, view);
            scroll.getVerticalScrollBar().setValue(Math.max(0, target.y - 12));
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static <T extends Component> T find(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) for (var child : container.getComponents()) {
            T result = find(child, type);
            if (result != null) return result;
        }
        return null;
    }

    private static JButton findButton(Component root, String title) {
        if (root instanceof JButton button && title.equals(button.getText())) return button;
        if (root instanceof Container container) for (var child : container.getComponents()) {
            JButton result = findButton(child, title);
            if (result != null) return result;
        }
        return null;
    }

    private static void writePreview(JFrame window, Path output) throws Exception {
        var pane = window.getRootPane();
        var image = new BufferedImage(pane.getWidth(), pane.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { pane.printAll(graphics); }
        finally { graphics.dispose(); }
        ImageIO.write(image, "png", output.toFile());
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
