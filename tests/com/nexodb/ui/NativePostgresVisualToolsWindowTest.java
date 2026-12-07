package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.ComparisonAndSymbolsTest;
import com.nexodb.db.ForeignKeyDefinition;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.ScheduledTasks;
import com.nexodb.db.SchemaItem;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.swing.DefaultListModel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

public final class NativePostgresVisualToolsWindowTest {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[1]);
        if (!root.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(root.resolve("data/PG_VERSION"))) throw new AssertionError("Missing disposable fixture");
        System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        FlatLightLaf.setup();
        I18n.initialize("es");
        int port = Integer.parseInt(args[0]);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(root.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("postgres-model-fixture", "PostgreSQL ER fixture", DatabaseType.POSTGRESQL,
                "localhost", port, "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), args[2], false);
        try (var session = JdbcSession.open(profile, System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray())) {
            try (var sql = session.connection().createStatement()) {
                try (var rows = sql.executeQuery("SHOW data_directory")) {
                    if (!rows.next() || !Files.isSameFile(Path.of(rows.getString(1)), root.resolve("data"))) {
                        throw new AssertionError("Refusing a database outside the fixture");
                    }
                }
                sql.execute("CREATE SCHEMA reports");
                sql.execute("CREATE SCHEMA inventory");
                sql.execute("CREATE TABLE reports.sales(id int PRIMARY KEY)");
                sql.execute("CREATE TABLE inventory.items(id int PRIMARY KEY)");
                sql.execute("CREATE TABLE inventory.children(id int PRIMARY KEY, item_id int, CONSTRAINT items_fk FOREIGN KEY (item_id) REFERENCES inventory.items(id))");
                sql.execute("CREATE TABLE reports.items(id int PRIMARY KEY, report_source text)");
                sql.execute("CREATE SCHEMA targets");
                sql.execute("CREATE TABLE targets.items(id int PRIMARY KEY)");
                sql.execute("CREATE TABLE targets.\"Items\"(\"ID\" int PRIMARY KEY, id int)");
                sql.execute("CREATE TABLE inventory.cross_child(item_id int, CONSTRAINT \"cross child 'key\" FOREIGN KEY (item_id) REFERENCES reports.items(id))");
                sql.execute("SET search_path TO reports, public");
            }
            MainFrame frame = edt(() -> connectFrame(session));
            try {
                QueryPanel query = (QueryPanel) field(frame, "queryPanel");
                JTabbedPane tabs = (JTabbedPane) field(frame, "workspaceTabs");
                await(() -> "postgres".equals(query.activeDatabase()));
                edt(() -> invoke(frame, "openQueryTool", new Class<?>[]{String.class}, "builder"));
                await(() -> showsTable(tabs, "reports", "sales"));

                var item = new SchemaItem(SchemaItem.Kind.TABLE, "postgres", "inventory", "items", "");
                edt(() -> invoke(frame, "openEntityRelationshipDiagram", new Class<?>[]{JdbcSession.class, SchemaItem.class}, session, item));
                await(() -> showsTable(tabs, "inventory", "items")
                        && field(tabs.getSelectedComponent(), "generationTimer") == null);
                var diagram = edt(() -> (VisualDatabasePanel) tabs.getSelectedComponent());
                verifyForeignKeyDialog(session, diagram);
                verifyCrossSchemaReference(tabs, diagram);
                verifyCrossSchemaEdit(session, tabs, diagram);
                verifyExportedCrossSchemaDraft(session, query, tabs, diagram);
                String activeDatabase = edt(query::activeDatabase);
                String activeSchema = session.connection().getSchema();
                if (!"postgres".equals(activeDatabase) || !"reports".equals(activeSchema)) {
                    throw new AssertionError("The original editor and JDBC namespace were not restored: "
                            + activeDatabase + " / " + activeSchema);
                }
            } finally {
                edt(() -> {
                    JTabbedPane tabs = (JTabbedPane) field(frame, "workspaceTabs");
                    for (var component : tabs.getComponents()) if (component instanceof VisualDatabasePanel model) model.disposePanel();
                    ((ScheduledTasks) field(frame, "scheduledTasks")).close();
                    frame.dispose();
                    return null;
                });
            }
        }
        System.out.println("NativePostgresVisualToolsWindowTest: OK (editor uses reports, ER from explorer uses inventory, active catalog and schema unchanged)");
        System.exit(0);
    }

    private static void verifyCrossSchemaReference(JTabbedPane tabs, VisualDatabasePanel diagram) throws Exception {
        edt(() -> invoke(diagram, "addTable", new Class<?>[]{String.class}, "cross_child"));
        await(() -> diagramKey(diagram, "cross_child") != null);
        edt(() -> {
            var card = ((Map<?, ?>) field(diagram, "cards")).get("cross_child");
            var columns = (javax.swing.JList<?>) field(card, "columns");
            columns.setSelectedValue("item_id", true);
            var key = javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK);
            var action = columns.getActionMap().get(columns.getInputMap().get(key));
            action.actionPerformed(new java.awt.event.ActionEvent(columns, java.awt.event.ActionEvent.ACTION_PERFORMED, "reference"));
            var manager = javax.swing.MenuSelectionManager.defaultManager();
            try {
                var popup = (javax.swing.JPopupMenu) manager.getSelectedPath()[0];
                var relationships = component(popup, javax.swing.JMenu.class,
                        menu -> "Relaciones de esta tabla".equals(menu.getText()));
                var relation = (javax.swing.JMenu) relationships.getItem(0);
                var destination = component(relation.getPopupMenu(), javax.swing.JMenuItem.class,
                        menu -> "Abrir estructura de la tabla referenciada".equals(menu.getText()));
                if (destination == null) throw new AssertionError("Cross-schema reference menu is missing");
                destination.doClick(0);
            } finally {
                manager.clearSelectedPath();
            }
            return null;
        });
        await(() -> {
            if (!(tabs.getSelectedComponent() instanceof TableWorkbenchPanel structure)
                    || !"reports.items".equals(structure.item().qualifiedName())
                    || !"postgres".equals(structure.item().catalog())) return false;
            var columns = (javax.swing.table.TableModel) field(structure, "columnsModel");
            for (int row = 0; row < columns.getRowCount(); row++) {
                if ("report_source".equals(columns.getValueAt(row, 0))) return true;
            }
            return false;
        });
        System.out.println("NativePostgresCrossSchemaNavigation: OK (opens reports.items with homonymous inventory.items on the ER canvas)");
    }

    private static void verifyCrossSchemaEdit(JdbcSession session, JTabbedPane tabs,
                                              VisualDatabasePanel diagram) throws Exception {
        var key = edt(() -> {
            tabs.setSelectedComponent(diagram);
            return diagramKey(diagram, "cross_child");
        });
        try (var sql = session.connection().createStatement()) {
            sql.execute("INSERT INTO reports.items(id) VALUES (56)");
            sql.execute("INSERT INTO inventory.items(id) VALUES (56)");
            sql.execute("INSERT INTO targets.\"Items\"(\"ID\") VALUES (56)");
            sql.execute("INSERT INTO inventory.cross_child(item_id) VALUES (56)");
        }
        SwingUtilities.invokeLater(() -> {
            try {
                invoke(diagram, "editRelationship", new Class<?>[]{ForeignKeyDefinition.class}, key);
            } catch (Exception error) {
                throw new IllegalStateException(error);
            }
        });
        await(() -> {
            var form = dialog("Modificar relación");
            if (form == null) return false;
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            var namespaces = editor.referenceDatabase;
            for (int index = 0; index < namespaces.getItemCount(); index++) {
                if ("targets".equals(namespaces.getItemAt(index))) return editor.grid.isEnabled();
            }
            return false;
        });
        edt(() -> {
            var form = dialog("Modificar relación");
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            var button = component(form, javax.swing.JButton.class, candidate -> "Aplicar relación…".equals(candidate.getText()));
            var location = button.getLocationOnScreen();
            var actionBounds = new java.awt.Rectangle(location, button.getSize());
            var graphics = form.getGraphicsConfiguration();
            var display = graphics.getBounds();
            var insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(graphics);
            var workArea = new java.awt.Rectangle(display.x + insets.left, display.y + insets.top,
                    display.width - insets.left - insets.right, display.height - insets.top - insets.bottom);
            if (!workArea.contains(actionBounds)) throw new AssertionError("Confirmation action is off-screen");
            if (!"reports".equals(editor.referenceDatabase.getSelectedItem())
                    || !"items".equals(editor.parent.getSelectedItem())
                    || !"id".equals(editor.mapping.getValueAt(0, 1))) {
                throw new AssertionError("Cross-schema editor did not open the current PostgreSQL definition");
            }
            editor.referenceDatabase.setSelectedItem("targets");
            return null;
        });
        await(() -> {
            var form = dialog("Modificar relación");
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            return editor.grid.isEnabled();
        });
        edt(() -> {
            var form = dialog("Modificar relación");
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            editor.parent.setSelectedItem("Items");
            return null;
        });
        await(() -> component(dialog("Modificar relación"), ForeignKeyEditor.class, candidate -> true).grid.isEnabled());
        edt(() -> {
            var form = dialog("Modificar relación");
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            if (!"ID".equals(editor.mapping.getValueAt(0, 1))) {
                throw new AssertionError("The selected quoted PostgreSQL table or column was folded to lower case");
            }
            editor.onDelete.setSelectedItem("CASCADE");
            if (!editor.preview.getText().contains("REFERENCES \"targets\".\"Items\" (\"ID\")")) {
                throw new AssertionError("The SQL preview names a different PostgreSQL destination");
            }
            SwingUtilities.invokeLater(() -> component(form, javax.swing.JButton.class,
                    button -> "Aplicar relación…".equals(button.getText())).doClick());
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            if (!"No".equals(confirmation().getInitialValue())) throw new AssertionError("Unsafe approval default");
            confirmation().setValue("Sí");
            return null;
        });
        await(() -> dialog("Modificar relación") == null);
        var edited = ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "cross_child").get(0);
        if (!"targets".equals(edited.parentDatabase()) || !"CASCADE".equals(edited.onDelete())
                || !edited.name().equals(key.name()) || !"Items".equals(edited.parentTable())
                || !edited.columns().equals(java.util.List.of(new ForeignKeyDefinition.ColumnPair("item_id", "ID")))) {
            throw new AssertionError("The editor changed the wrong PostgreSQL relation");
        }
        try (var sql = session.connection().createStatement()) {
            sql.executeUpdate("DELETE FROM targets.\"Items\" WHERE \"ID\"=56");
            try (var rows = sql.executeQuery("SELECT count(*) FROM inventory.cross_child")) {
                if (!rows.next() || rows.getInt(1) != 0) throw new AssertionError("The new CASCADE was not enforced");
            }
        }
        System.out.println("NativePostgresCrossSchemaEdit: OK (deferred loading, exact quoted names, retargeted relation and CASCADE)");
    }

    private static void verifyExportedCrossSchemaDraft(JdbcSession session, QueryPanel query, JTabbedPane tabs,
                                                       VisualDatabasePanel diagram) throws Exception {
        await(() -> {
            var key = diagramKey(diagram, "cross_child");
            return key != null && "targets".equals(key.parentDatabase());
        });
        var key = edt(() -> {
            tabs.setSelectedComponent(diagram);
            return diagramKey(diagram, "cross_child");
        });
        SwingUtilities.invokeLater(() -> {
            try {
                invoke(diagram, "editRelationship", new Class<?>[]{ForeignKeyDefinition.class}, key);
            } catch (Exception error) {
                throw new IllegalStateException(error);
            }
        });
        await(() -> {
            var form = dialog("Modificar relación");
            return form != null && component(form, ForeignKeyEditor.class, candidate -> true).grid.isEnabled();
        });
        String exported = edt(() -> {
            var form = dialog("Modificar relación");
            var editor = component(form, ForeignKeyEditor.class, candidate -> true);
            editor.onDelete.setSelectedItem("NO ACTION");
            component(form, javax.swing.JButton.class, button -> "Abrir SQL en consulta nueva".equals(button.getText())).doClick();
            var documents = (Map<?, ?>) field(query, "documents");
            var sqlEditor = (SqlEditorPane) field(query, "editor");
            var document = documents.get(sqlEditor);
            if (!"postgres".equals(field(document, "requiredDatabase")) || session != field(document, "requiredSession")
                    || !sqlEditor.getText().contains("ON DELETE NO ACTION")) {
                throw new AssertionError("The generated DDL was not bound to the selected PostgreSQL database");
            }
            return sqlEditor.getText();
        });
        if (!ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "cross_child").contains(key)) {
            throw new AssertionError("Opening the SQL draft changed the PostgreSQL foreign key");
        }
        System.out.println("NativePostgresScopedForeignKeyDraft: OK (bound to reviewed connection and PostgreSQL database, never executed on open)");
        verifyExportedScript(session, key, exported);
    }

    private static void verifyExportedScript(JdbcSession session, ForeignKeyDefinition previous, String exported) throws Exception {
        if (com.nexodb.util.SqlText.executionStatements(exported, DatabaseType.POSTGRESQL).size() != 1) {
            throw new AssertionError("The guarded SQL was split into more than one editor statement");
        }
        var replacement = new ForeignKeyDefinition(previous.database(), previous.table(), previous.name(),
                previous.parentDatabase(), previous.parentTable(), previous.columns(), "NO ACTION", previous.onUpdate());
        String wrongCatalog = ForeignKeyDefinition.postgresReplacementScript(previous, replacement, "other_database", "\"");
        expectSqlState(session, wrongCatalog, "3D000");
        try (var statement = session.connection().createStatement()) {
            statement.execute("SET lock_timeout = '80ms'");
            session.executeAll(exported, 1);
            try (var rows = statement.executeQuery("SHOW lock_timeout")) {
                if (!rows.next() || !"80ms".equals(rows.getString(1))) throw new AssertionError("Exported SQL changed the session timeout");
            }
        }
        expectSqlState(session, exported, "55000");
        if (!ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "cross_child").contains(replacement)) {
            throw new AssertionError("Exported SQL changed the wrong relation");
        }
        var review = ForeignKeyDefinition.reviewPostgresReplacement(session, replacement, previous, "\"");
        session.executeAll(replacement.replaceSql(replacement, DatabaseType.POSTGRESQL, "\""), 1);
        expectStale(review);
        var priorRole = ForeignKeyDefinition.reviewPostgresReplacement(session, replacement, previous, "\"");
        try (var statement = session.connection().createStatement()) {
            statement.execute("CREATE ROLE changed_fixture_role");
            statement.execute("SET ROLE changed_fixture_role");
            try {
                expectStale(priorRole);
            } finally {
                statement.execute("RESET ROLE");
            }
            try (var rows = statement.executeQuery("SELECT current_schema()")) {
                if (!rows.next() || !"reports".equals(rows.getString(1))
                        || !rows.getString(1).equals(session.connection().getSchema())) {
                    throw new AssertionError("RESET ROLE left the JDBC schema different from the server");
                }
            }
        }
        if (!ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "cross_child").contains(replacement)) {
            throw new AssertionError("Rejecting a stale approval changed the chosen relation");
        }
        System.out.println("NativePostgresGuardedForeignKeySql: OK (database and definition guards, atomic export, lock timeout, replaced object and changed role rejected)");
    }

    private static void expectSqlState(JdbcSession session, String script, String state) throws Exception {
        try {
            session.executeAll(script, 1);
            throw new AssertionError("Expected exported SQL to fail with " + state);
        } catch (java.sql.SQLException error) {
            if (!state.equals(error.getSQLState())) throw error;
        }
    }

    private static void expectStale(ForeignKeyDefinition.PostgresReplacementReview review) throws Exception {
        try {
            review.execute();
            throw new AssertionError("A stale foreign-key review was executed");
        } catch (java.sql.SQLException error) {
            if (!error.getMessage().contains("Vuelve a revisar")) throw error;
        }
    }

    private static void verifyForeignKeyDialog(JdbcSession session, VisualDatabasePanel panel) throws Exception {
        edt(() -> invoke(panel, "addTable", new Class<?>[]{String.class}, "children"));
        await(() -> diagramKey(panel, "children") != null);
        var key = edt(() -> diagramKey(panel, "children"));
        SwingUtilities.invokeLater(() -> {
            try {
                invoke(panel, "editRelationship", new Class<?>[]{com.nexodb.db.ForeignKeyDefinition.class}, key);
            } catch (Exception error) {
                throw new IllegalStateException(error);
            }
        });
        await(() -> {
            var current = dialog("Modificar relación");
            return current != null && component(current, ForeignKeyEditor.class, candidate -> true).grid.isEnabled();
        });
        var edit = edt(() -> dialog("Modificar relación"));
        edt(() -> {
            var editor = component(edit, ForeignKeyEditor.class, candidate -> true);
            editor.onDelete.setSelectedItem("CASCADE");
            component(edit, javax.swing.JButton.class, button -> "Aplicar relación…".equals(button.getText())).doClick();
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            if (!"No".equals(confirmation().getInitialValue())) throw new AssertionError("Unsafe approval default");
            confirmation().setValue("No");
            return null;
        });
        if (!com.nexodb.db.ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "children").contains(key)) {
            throw new AssertionError("Declining the confirmation changed the foreign key");
        }
        edt(() -> {
            component(edit, javax.swing.JButton.class, button -> "Aplicar relación…".equals(button.getText())).doClick();
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            confirmation().setValue("Sí");
            return null;
        });
        await(() -> !edit.isVisible() && ((Map<?, ?>) field(panel, "foreignKeys")).values().stream()
                .anyMatch(value -> "CASCADE".equals(((com.nexodb.db.ForeignKeyDefinition) value).onDelete())));
        var updated = com.nexodb.db.ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "children").get(0);
        if (!"CASCADE".equals(updated.onDelete()) || !key.name().equals(updated.name())) {
            throw new AssertionError("Confirmed change was not installed on the expected table");
        }
        System.out.println("NativePostgresForeignKeyDialog: OK (cancel leaves FK, confirmed edit preserves name, diagram refresh)");
        verifyCreateAndDropWindow(session, panel, updated);
    }

    private static void verifyCreateAndDropWindow(JdbcSession session, VisualDatabasePanel panel, ForeignKeyDefinition key)
            throws Exception {
        SwingUtilities.invokeLater(() -> {
            try {
                invoke(panel, "deleteRelationship", new Class<?>[]{ForeignKeyDefinition.class}, key);
            } catch (Exception error) { throw new IllegalStateException(error); }
        });
        await(() -> dialog("Eliminar relación") != null);
        reviewWindow("Eliminar relación", "DROP CONSTRAINT", "No");
        if (!ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "children").contains(key)) {
            throw new AssertionError("Cancelled removal changed the foreign key");
        }
        reviewWindow("Eliminar relación", "DROP CONSTRAINT", "Sí");
        await(() -> dialog("Eliminar relación") == null && diagramKey(panel, "children") == null);
        SwingUtilities.invokeLater(() -> {
            try {
                invoke(panel, "showRelationship", new Class<?>[]{String.class, String.class, String.class, String.class,
                        ForeignKeyDefinition.class}, "children", "item_id", "items", "id", null);
            } catch (Exception error) { throw new IllegalStateException(error); }
        });
        await(() -> {
            var form = dialog("Nueva clave foránea");
            return form != null && component(form, ForeignKeyEditor.class, candidate -> true).grid.isEnabled();
        });
        reviewWindow("Nueva clave foránea", "ADD CONSTRAINT", "Sí");
        await(() -> dialog("Nueva clave foránea") == null && diagramKey(panel, "children") != null);
        var restored = ForeignKeyDefinition.read(session.connection(), DatabaseType.POSTGRESQL, "inventory", "children");
        if (restored.size() != 1 || !"inventory".equals(restored.get(0).parentDatabase())
                || !"items".equals(restored.get(0).parentTable()) || !key.columns().equals(restored.get(0).columns())) {
            throw new AssertionError("The approved relationship was not created at the chosen endpoints");
        }
        System.out.println("NativePostgresForeignKeyCreateDropWindow: OK (account, DDL, default No, cancellation and both mutations)");
    }

    private static void reviewWindow(String title, String ddl, String answer) throws Exception {
        edt(() -> {
            component(dialog(title), javax.swing.JButton.class, button -> "Aplicar relación…".equals(button.getText())).doClick();
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            var pane = confirmation();
            var details = (javax.swing.JScrollPane) pane.getMessage();
            String text = ((javax.swing.JTextArea) details.getViewport().getView()).getText();
            if (!"No".equals(pane.getInitialValue()) || !text.contains("Cuenta de ejecución: qa") || !text.contains(ddl)) {
                throw new AssertionError("Confirmation omitted the DDL, role or safe default");
            }
            pane.setValue(answer);
            return null;
        });
        await(() -> confirmation() == null);
    }

    private static ForeignKeyDefinition diagramKey(VisualDatabasePanel diagram, String table) throws Exception {
        return ((Map<?, ?>) field(diagram, "foreignKeys")).values().stream().map(ForeignKeyDefinition.class::cast)
                .filter(key -> table.equals(key.table())).findFirst().orElse(null);
    }

    private static javax.swing.JDialog dialog(String title) {
        for (var window : java.awt.Window.getWindows()) {
            if (window instanceof javax.swing.JDialog dialog && dialog.isVisible() && title.equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static javax.swing.JOptionPane confirmation() {
        for (var window : java.awt.Window.getWindows()) {
            if (!window.isVisible()) continue;
            var pane = component(window, javax.swing.JOptionPane.class, candidate -> candidate.getOptions() != null
                    && java.util.Arrays.asList(candidate.getOptions()).contains("Sí"));
            if (pane != null) return pane;
        }
        return null;
    }

    private static <T extends java.awt.Component> T component(java.awt.Container container, Class<T> type,
                                                              java.util.function.Predicate<T> match) {
        for (var child : container.getComponents()) {
            if (type.isInstance(child) && match.test(type.cast(child))) return type.cast(child);
            if (child instanceof java.awt.Container nested) {
                T found = component(nested, type, match);
                if (found != null) return found;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static MainFrame connectFrame(JdbcSession session) throws Exception {
        MainFrame frame = new MainFrame();
        ((Map<String, JdbcSession>) field(frame, "sessions")).put(session.profile().id(), session);
        invoke(frame, "activateSession", new Class<?>[]{JdbcSession.class}, session);
        frame.setSize(1250, 780);
        frame.setVisible(true);
        return frame;
    }

    private static boolean showsTable(JTabbedPane tabs, String schema, String table) throws Exception {
        if (!(tabs.getSelectedComponent() instanceof VisualDatabasePanel panel)) return false;
        var names = (DefaultListModel<?>) field(panel, "names");
        return schema.equals(field(panel, "database")) && names.contains(table);
    }

    private static Object field(Object target, String key) throws Exception {
        Field field = target.getClass().getDeclaredField(key);
        field.setAccessible(true);
        return field.get(target);
    }

    private static Object invoke(Object target, String name, Class<?>[] signature, Object... arguments) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, signature);
        method.setAccessible(true);
        return method.invoke(target, arguments);
    }

    private static <T> T edt(Callable<T> callback) throws Exception {
        var task = new FutureTask<>(callback);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(Callable<Boolean> check) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (System.nanoTime() < deadline) {
            if (edt(check)) return;
            Thread.sleep(40);
        }
        throw new AssertionError("Visual tool did not load the expected schema");
    }
}
