package com.nexodb.ui;

import com.nexodb.MetadataFixture;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Regression test for the Database DevOps split hiding its change selector. */
public final class DatabaseDevOpsPanelTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path root = Files.createTempDirectory("adisdb-devops-");
        JdbcSession session = MetadataFixture.session("devops", DatabaseType.MYSQL, (proxy, method, values) -> switch (method.getName()) {
            case "getTables" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "TABLE_TYPE"},
                    new Object[]{"clientes", "TABLE"}, new Object[]{"facturas", "TABLE"});
            case "getColumns" -> MetadataFixture.rows(new String[]{"TABLE_NAME", "COLUMN_NAME", "TYPE_NAME", "COLUMN_SIZE",
                            "DECIMAL_DIGITS", "NULLABLE", "COLUMN_DEF", "IS_AUTOINCREMENT", "ORDINAL_POSITION"},
                    new Object[]{"clientes", "id", "BIGINT", 19, 0, 0, null, "YES", 1},
                    new Object[]{"facturas", "id", "BIGINT", 19, 0, 0, null, "YES", 1});
            case "getPrimaryKeys", "getImportedKeys", "getIndexInfo" -> MetadataFixture.rows(new String[]{"COLUMN_NAME"});
            default -> throw new AssertionError("Unexpected metadata operation: " + method.getName());
        });
        SqlProjectService project = SqlProjectService.create(root, "devops-test");
        AtomicReference<DatabaseDevOpsPanel> reference = new AtomicReference<>();
        AtomicReference<JPanel> hostReference = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            DatabaseDevOpsPanel panel = new DatabaseDevOpsPanel(session, "db1", project, ignored -> { });
            JPanel host = new JPanel(new BorderLayout());
            host.setSize(1200, 900);
            host.add(panel, BorderLayout.CENTER);
            panel.setBounds(0, 0, 1200, 900);
            host.doLayout();
            panel.validate();
            reference.set(panel);
            hostReference.set(host);
        });
        DatabaseDevOpsPanel panel = reference.get();
        JPanel host = hostReference.get();
        try {
            await(() -> field(panel, "comparisonWorker") == null);
            SwingUtilities.invokeAndWait(() -> {
                host.doLayout();
                panel.validate();
                JSplitPane split = find(panel, JSplitPane.class);
                JTable changes = find(panel, JTable.class);
                if (split == null || changes == null) throw new AssertionError("Database DevOps layout is incomplete");
                split.setSize(1200, 600);
                split.doLayout();
                if (split.getTopComponent().getHeight() < 200) throw new AssertionError("The change selector is hidden by the split divider: location=" + split.getDividerLocation() + ", height=" + split.getHeight() + ", top=" + split.getTopComponent().getHeight() + ", bottom=" + split.getBottomComponent().getHeight());
                if (changes.getRowCount() != 2) throw new AssertionError("Expected the catalog rows to remain visible");
                JTextArea preview = (JTextArea) field(panel, "preview");
                if (preview.getText().contains("Selecciona un objeto")) throw new AssertionError("The migration preview remained empty after comparison");
                JLabel status = (JLabel) field(panel, "status");
                JLabel selectionHint = (JLabel) field(panel, "selectionHint");
                if (status.getParent() == selectionHint.getParent() && status.getBounds().intersects(selectionHint.getBounds()))
                    throw new AssertionError("The DevOps footer status overlaps the selection hint");
            });
        } finally {
            session.close();
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (Exception ignored) { }
            });
        }
        System.out.println("DatabaseDevOpsPanelTest: OK (selector visible after asynchronous comparison)");
    }

    private static Object field(Object target, String name) {
        try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target); }
        catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static <T extends Component> T find(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container container) for (Component child : container.getComponents()) {
            T found = find(child, type);
            if (found != null) return found;
        }
        return null;
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            AtomicReference<Boolean> result = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> result.set(condition.getAsBoolean()));
            if (Boolean.TRUE.equals(result.get())) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for Database DevOps comparison");
    }
}
