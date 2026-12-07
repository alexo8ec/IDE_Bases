package com.nexodb.ui;

import com.nexodb.db.ForeignKeyDefinition;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

public final class NativeMariaDbCatalogRelationshipTest {
    private static final String CHILD_DB = "design_left";
    private static final String ORIGINAL_DB = "design_right";
    private static final String TARGET_DB = "design_targets";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path expected = Path.of(args[1]).resolve("data");
        if (port < 1024 || port == 3306 || port == 3307
                || !expected.getParent().getFileName().toString().startsWith("adisdb-maria-editor-")) {
            throw new AssertionError("The isolated fixture is required");
        }
        System.setProperty("nexodb.settingsFile", expected.getParent().resolve("settings.properties").toString());
        I18n.initialize("es");
        ThemeManager.select("dark");
        String url = "jdbc:mariadb://127.0.0.1:" + port + "/mysql";
        var profile = new ConnectionProfile("er-fixture", "Disposable MariaDB designer", DatabaseType.MARIADB,
                "127.0.0.1", port, "mysql", "root", url, DatabaseType.MARIADB.driverClass(), args[2], false);
        char[] token = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, token)) {
            try (var sql = session.connection().createStatement()) {
                try (var path = sql.executeQuery("SELECT @@datadir")) {
                    if (!path.next() || !Files.isSameFile(expected, Path.of(path.getString(1)))) {
                        throw new AssertionError("Refusing a server outside the fixture");
                    }
                }
                sql.execute("CREATE DATABASE " + CHILD_DB);
                sql.execute("CREATE DATABASE " + ORIGINAL_DB);
                sql.execute("CREATE DATABASE " + TARGET_DB);
                sql.execute("CREATE TABLE design_left.parent(tenant int, local_id int, PRIMARY KEY(tenant,local_id))");
                sql.execute("CREATE TABLE design_right.parent(tenant int, id int, PRIMARY KEY(tenant,id))");
                sql.execute("CREATE TABLE design_targets.parent(tenant int, shifted_id int, PRIMARY KEY(tenant,shifted_id))");
                sql.execute("""
                    CREATE TABLE design_left.child(tenant int,id int,parent_id int,PRIMARY KEY(tenant,id),
                       CONSTRAINT cross_catalog FOREIGN KEY (tenant,parent_id) REFERENCES design_right.parent (tenant,id))
                    """);
                sql.execute("INSERT INTO design_right.parent VALUES(7,32)");
                sql.execute("INSERT INTO design_targets.parent VALUES(7,32)");
                sql.execute("INSERT INTO design_left.child VALUES(7,1,32)");
            }
            checkDialog(session);
        } finally {
            java.util.Arrays.fill(token, '\0');
        }
        System.out.println("NativeMariaDbCatalogRelationshipTest: OK (cross-catalog selection, qualified composite DDL, approval, cascade and stale review)");
        System.exit(0);
    }

    private static void checkDialog(JdbcSession session) throws Exception {
        var panel = edt(() -> new VisualDatabasePanel(session, CHILD_DB, true, ignored -> {}, ignored -> {}));
        var frame = edt(() -> {
            var window = new JFrame("AdisDB");
            window.add(panel);
            window.setSize(900, 620);
            window.setVisible(true);
            return window;
        });
        try {
            await(() -> ((Map<?, ?>) field(panel, "metadata")).containsKey("child"), "diagram catalog");
            var initial = ForeignKeyDefinition.read(session.connection(), DatabaseType.MARIADB, CHILD_DB, "child").get(0);
            equal(ORIGINAL_DB, initial.parentDatabase());
            edt(() -> {
                var add = VisualDatabasePanel.class.getDeclaredMethod("addTable", String.class);
                add.setAccessible(true);
                add.invoke(panel, "child");
                add.invoke(panel, "parent");
                return null;
            });
            await(() -> ((Map<?, ?>) field(panel, "foreignKeys")).containsValue(initial), "cross-catalog relationship");
            SwingUtilities.invokeLater(() -> {
                try {
                    var edit = VisualDatabasePanel.class.getDeclaredMethod("editRelationship", ForeignKeyDefinition.class);
                    edit.setAccessible(true);
                    edit.invoke(panel, initial);
                } catch (Exception error) { throw new AssertionError(error); }
            });
            await(() -> dialog("Modificar relación") != null, "relationship editor");
            var dialog = edt(() -> dialog("Modificar relación"));
            var editor = edt(() -> find(dialog, ForeignKeyEditor.class));
            await(() -> !editor.readingReference() && contains(editor.referenceDatabase, TARGET_DB), "catalog picker");
            edt(() -> {
                equal(true, editor.referenceDatabase.isEnabled());
                equal(ORIGINAL_DB, editor.referenceDatabase.getSelectedItem());
                equal("id", editor.mapping.getValueAt(1, 1));
                editor.referenceDatabase.setSelectedItem(TARGET_DB);
                return null;
            });
            await(() -> !editor.readingReference() && editor.parent.isEnabled(), "target relation columns");
            edt(() -> {
                equal("parent", editor.parent.getSelectedItem());
                editor.mapping.setValueAt("tenant", 0, 1);
                editor.mapping.setValueAt("shifted_id", 1, 1);
                editor.onDelete.setSelectedItem("CASCADE");
                if (!editor.sql().contains("`design_targets`.`parent`")) throw new AssertionError("Wrong parent in SQL");
                if (!dialog.getGraphicsConfiguration().getBounds().contains(dialog.getBounds())) {
                    throw new AssertionError("Relationship editor overflowed the screen");
                }
                String preview = System.getenv("ADISDB_RELATION_PREVIEW");
                if (preview != null && !preview.isBlank()) {
                    var image = new BufferedImage(dialog.getWidth(), dialog.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try { dialog.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", Path.of(preview).toFile());
                }
                button(dialog, "Aplicar relación…").doClick(0);
                return null;
            });
            await(() -> confirmation() != null, "first confirmation");
            edt(() -> { confirmation().setValue("No"); return null; });
            equal(initial, ForeignKeyDefinition.read(session.connection(), DatabaseType.MARIADB, CHILD_DB, "child").get(0));
            edt(() -> { button(dialog, "Aplicar relación…").doClick(0); return null; });
            await(() -> confirmation() != null, "second confirmation");
            edt(() -> { confirmation().setValue("Sí"); return null; });
            await(() -> !dialog.isShowing(), "completed relationship change");
            var updated = ForeignKeyDefinition.read(session.connection(), DatabaseType.MARIADB, CHILD_DB, "child").get(0);
            equal(TARGET_DB, updated.parentDatabase());
            equal("CASCADE", updated.onDelete());
            equal("shifted_id", updated.columns().get(1).referenced());
            equal("mysql", session.connection().getCatalog());
            try {
                ForeignKeyDefinition.replace(session, initial, updated, "`");
                throw new AssertionError("Accepted an obsolete relationship definition");
            } catch (SQLException expected) {
                if (!expected.getMessage().contains("cambió")) throw expected;
            }
            try (var sql = session.connection().createStatement()) {
                sql.executeUpdate("DELETE FROM design_targets.parent WHERE tenant=7 AND shifted_id=32");
                try (var remaining = sql.executeQuery("SELECT COUNT(*) FROM design_left.child")) {
                    if (!remaining.next() || remaining.getInt(1) != 0) {
                        throw new AssertionError("The native constraint did not cascade");
                    }
                }
            }
        } finally {
            edt(() -> {
                for (var window : Window.getWindows()) if (window instanceof JDialog) window.dispose();
                panel.disposePanel();
                frame.dispose();
                return null;
            });
        }
    }

    private static boolean contains(javax.swing.JComboBox<String> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) if (value.equals(combo.getItemAt(i))) return true;
        return false;
    }

    private static JDialog dialog(String title) {
        for (var window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing() && title.equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static JOptionPane confirmation() {
        for (var window : Window.getWindows()) {
            if (window instanceof JDialog && window.isShowing()) {
                var pane = find((Container) window, JOptionPane.class);
                if (pane != null && pane.getOptions() != null && java.util.List.of(pane.getOptions()).contains("Sí")) return pane;
            }
        }
        return null;
    }

    private static JButton button(Container root, String title) {
        for (Component part : root.getComponents()) {
            if (part instanceof JButton button && title.equals(button.getText())) return button;
            if (part instanceof Container child) {
                JButton found = button(child, title);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        for (Component part : root.getComponents()) {
            if (type.isInstance(part)) return type.cast(part);
            if (part instanceof Container child) {
                T found = find(child, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        var member = object.getClass().getDeclaredField(name);
        member.setAccessible(true);
        return member.get(object);
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(4, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, String stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (edt(condition)) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Timed out " + stage);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
