package com.nexodb.db;

import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.SshConfig;
import java.nio.file.Path;
import java.util.List;

public final class NativeSqlServerDiagramCatalogTest {
    public static void main(String[] args) throws Exception {
        com.nexodb.util.I18n.initialize("en");
        if (!"SQL Server schema".equals(com.nexodb.util.I18n.tr("Esquema de SQL Server"))
                || !"Show referenced table".equals(com.nexodb.util.I18n.tr("Mostrar tabla referenciada"))) {
            throw new AssertionError("The diagram strings were not localized from the application resource");
        }
        com.nexodb.util.I18n.initialize("es");
        int port = Integer.parseInt(args[0]);
        if (port < 1024 || port == 1433 || !args[1].matches("[0-9a-f]{32}")) throw new AssertionError("Invalid lab target");
        boolean server = args.length == 4 && "--developer".equals(args[3]);
        if (!server && args.length != 3) throw new AssertionError("Invalid fixture arguments");
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("sqlserver-model", "SQL Server diagram fixture", DatabaseType.SQLSERVER,
                "127.0.0.1", port, "master", server ? "sa" : "", url, DatabaseType.SQLSERVER.driverClass(),
                Path.of(args[2]).toAbsolutePath().toString(), server ? AuthenticationMode.DATABASE : AuthenticationMode.WINDOWS,
                SshConfig.disabled(), false);
        char[] credential = server ? java.util.Objects.requireNonNull(System.getenv("MSSQL_SA_PASSWORD")).toCharArray() : new char[0];
        try (var session = JdbcSession.open(profile, credential)) {
            var conn = session.connection();
            if (!args[1].equals(StoredObjectService.scalar(conn, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                    || !(server ? "3" : "4").equals(StoredObjectService.scalar(conn, "SELECT SERVERPROPERTY('EngineEdition')"))) {
                throw new AssertionError("Missing disposable fixture");
            }
            conn.setCatalog("adisdb_diagram");
            try (var statement = conn.createStatement()) {
                statement.execute("CREATE TABLE adisdb_diagram.sales.items(a int, b int, sales_only varchar(10), PRIMARY KEY (a,b))");
                statement.execute("CREATE TABLE adisdb_diagram.archive.items(a int, b int, archive_only varchar(10), PRIMARY KEY (a,b), UNIQUE(b,a))");
                statement.execute("CREATE TABLE adisdb_diagram.sales.stock(x int, y int, CONSTRAINT fk_stock FOREIGN KEY (x,y) REFERENCES archive.items(b,a) ON DELETE CASCADE)");
                statement.execute("CREATE TABLE adisdb_diagram.archive.stock(x int, y int, CONSTRAINT fk_stock FOREIGN KEY (x,y) REFERENCES sales.items(a,b) ON UPDATE CASCADE)");
            }
            conn.setCatalog("master");
            var sales = SqlServerDiagramCatalog.readForeignKeys(conn, "adisdb_diagram", "sales", List.of("stock"));
            var archive = SqlServerDiagramCatalog.readForeignKeys(conn, "adisdb_diagram", "archive", List.of("stock"));
            var expectedSales = new ForeignKeyDefinition("sales", "stock", "fk_stock", "archive", "items",
                    List.of(new ForeignKeyDefinition.ColumnPair("x","b"), new ForeignKeyDefinition.ColumnPair("y","a")), "CASCADE", "NO ACTION");
            var expectedArchive = new ForeignKeyDefinition("archive", "stock", "fk_stock", "sales", "items",
                    List.of(new ForeignKeyDefinition.ColumnPair("x","a"), new ForeignKeyDefinition.ColumnPair("y","b")), "NO ACTION", "CASCADE");
            if (!"master".equals(conn.getCatalog()) || !sales.equals(List.of(expectedSales)) || !archive.equals(List.of(expectedArchive))) {
                throw new AssertionError("SQL Server foreign-key namespace or ordinal is incorrect: " + sales + " / " + archive);
            }
            if (!SqlServerDiagramCatalog.readForeignKeys(conn, "adisdb_diagram", "sales", List.of("items")).isEmpty())
                throw new AssertionError("An unselected child leaked into the diagram");
            var salesTables = SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "sales");
            var archiveTables = SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "archive");
            if (!salesTables.objects().get("table:items").columns().keySet().equals(java.util.Set.of("a","b","sales_only"))
                    || !archiveTables.objects().get("table:items").columns().keySet().equals(java.util.Set.of("a","b","archive_only"))
                    || !"master".equals(conn.getCatalog())) {
                throw new AssertionError("SQL Server table metadata used the wrong schema");
            }
            var table = new VisualQuery.Table("items", "i");
            var fields = List.of(new VisualQuery.Field("i", "archive_only", true, "", "", "", ""));
            String sql = VisualQuery.select(DatabaseType.SQLSERVER, "\"", "adisdb_diagram", "archive",
                    List.of(table), List.of(), fields, false, 10);
            try (var statement = conn.createStatement(); var rows = statement.executeQuery(sql)) {
                if (!"archive_only".equals(rows.getMetaData().getColumnName(1)) || !"master".equals(conn.getCatalog())) {
                    throw new AssertionError("The generated query used the wrong SQL Server schema: " + sql);
                }
            }
            conn.setCatalog("adisdb_diagram");
            var legacy = ForeignKeyDefinition.readAll(conn, DatabaseType.SQLSERVER, "adisdb_diagram", List.of("stock"));
            if (legacy.stream().anyMatch(reference -> "sales".equals(reference.parentDatabase()) || "archive".equals(reference.parentDatabase())))
                throw new AssertionError("The older catalog unexpectedly retained both namespaces");
            conn.setCatalog("master");
            verifyReplacement(session, expectedSales);
            String persistence = System.getProperty("nexodb.disableDraftPersistence", "true");
            if (System.getProperty("nexodb.settingsFile", "").isBlank()) {
                throw new AssertionError("The test requires temporary settings and an isolated audit file");
            }
            try {
                System.setProperty("nexodb.disableDraftPersistence", "false");
                verifyRestrictedUser(session, expectedSales);
                verifyCreationAndRemoval(session);
                var audit = com.nexodb.util.AuditLog.configured().entries().stream()
                        .filter(row -> row.action().equals("DIAGRAM_FOREIGN_KEY_REPLACE")).toList();
                if (!audit.stream().anyMatch(row -> row.outcome().equals("BLOCKED"))
                        || !audit.stream().anyMatch(row -> row.outcome().equals("FAILED"))
                        || !audit.stream().anyMatch(row -> row.outcome().equals("EXECUTED"))
                        || audit.stream().anyMatch(row -> !row.scope().equals("adisdb_diagram / sales / stock")
                                || !row.fingerprint().matches("[0-9a-f]{16}"))) {
                    throw new AssertionError("The foreign-key review did not audit its destination and outcome");
                }
                System.out.println("NativeSqlServerForeignKeyAudit: OK (blocked, failed and executed outcomes)");
            } finally {
                System.setProperty("nexodb.disableDraftPersistence", persistence);
            }
            verifyVisualNavigation(session);
            conn.setAutoCommit(false);
            String drop = expectedSales.dropSql(DatabaseType.SQLSERVER, "\"");
            try {
                SqlServerDiagramCatalog.apply(session, "adisdb_diagram", drop);
                throw new AssertionError("Schema DDL was allowed during an editor transaction");
            } catch (java.sql.SQLException expected) {
                if (!expected.getMessage().contains("Finaliza la transacción") || conn.getAutoCommit()
                        || !"master".equals(conn.getCatalog())) throw expected;
            } finally {
                conn.rollback();
                conn.setAutoCommit(true);
            }
            SqlServerDiagramCatalog.apply(session, "adisdb_diagram", drop);
            if (!"master".equals(conn.getCatalog())
                    || !SqlServerDiagramCatalog.readForeignKeys(conn, "adisdb_diagram", "sales", List.of("stock")).isEmpty()
                    || !SqlServerDiagramCatalog.readForeignKeys(conn, "adisdb_diagram", "archive", List.of("stock")).equals(List.of(expectedArchive))) {
                throw new AssertionError("The schema DDL targeted a homonym or changed the editor's catalog");
            }
            var id = new CreateTableDefinition.Column("id", "INT", true, false, false, false, "", "",
                    false, false, false, "", "", "", "", false, List.of());
            String create = CreateTableDefinition.createSql(DatabaseType.SQLSERVER, "\"", "adisdb_diagram",
                    "archive", "diagram_table", List.of(id));
            SqlServerDiagramCatalog.apply(session, "adisdb_diagram", create);
            if (!"master".equals(conn.getCatalog())
                    || !SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "archive").objects().containsKey("table:diagram_table")
                    || SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "sales").objects().containsKey("table:diagram_table")) {
                throw new AssertionError("CREATE TABLE used a different SQL Server schema");
            }
            System.out.println("NativeSqlServerDiagramCatalogTest: OK (" + conn.getMetaData().getDatabaseProductVersion()
                    + ", homonymous schemas and keys, composite column order, dedicated catalog, qualified SELECT, guarded create/drop in the chosen schema, unchanged editor database)");
        } finally {
            java.util.Arrays.fill(credential, '\0');
        }
    }

    private static void verifyVisualNavigation(JdbcSession session) throws Exception {
        String originalCatalog = session.connection().getCatalog();
        com.nexodb.util.I18n.initialize("es");
        if (Boolean.getBoolean("adisdb.test.darkDiagram")) com.formdev.flatlaf.FlatDarkLaf.setup();
        else com.formdev.flatlaf.FlatLightLaf.setup();
        var frame = edt(() -> {
            var window = new com.nexodb.ui.MainFrame();
            connectionMap(window).put(session.profile().id(), session);
            invoke(window, "activateSession", new Class<?>[]{JdbcSession.class}, session);
            window.setSize(1100, 740);
            window.setVisible(true);
            return window;
        });
        var tabs = edt(() -> (javax.swing.JTabbedPane) field(frame, "workspaceTabs"));
        var source = new SchemaItem(SchemaItem.Kind.TABLE, "adisdb_diagram", "sales", "stock", "");
        try {
            edt(() -> invoke(frame, "openEntityRelationshipDiagram",
                    new Class<?>[]{JdbcSession.class, SchemaItem.class}, session, source));
            await(() -> tabs.getSelectedComponent() instanceof com.nexodb.ui.VisualDatabasePanel diagram
                    && "sales".equals(field(diagram, "diagramSchema"))
                    && ((java.util.Map<?, ?>) field(diagram, "cards")).size() == 2);
            var panel = edt(() -> (com.nexodb.ui.VisualDatabasePanel) tabs.getSelectedComponent());
            verifyLayoutCompatibility(panel);
            String diagramCatalog = session.connection().getCatalog();
            await(() -> ((java.util.Map<?, ?>) field(panel, "foreignKeys")).size() == 1);
            edt(() -> {
                var child = ((java.util.Map<?, ?>) field(panel, "cards")).get("stock");
                var columns = (javax.swing.JList<?>) field(child, "columns");
                columns.setSelectedValue("y", true);
                var key = javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK);
                var show = columns.getActionMap().get(columns.getInputMap().get(key));
                show.actionPerformed(new java.awt.event.ActionEvent(columns, java.awt.event.ActionEvent.ACTION_PERFORMED, "reference"));
                var manager = javax.swing.MenuSelectionManager.defaultManager();
                try {
                    var popup = (javax.swing.JPopupMenu) manager.getSelectedPath()[0];
                    var refs = java.util.Arrays.stream(popup.getComponents())
                            .filter(item -> item instanceof javax.swing.JMenu menu && "Relaciones de esta tabla".equals(menu.getText()))
                            .map(javax.swing.JMenu.class::cast).findFirst().orElseThrow();
                    var keyMenu = (javax.swing.JMenu) refs.getItem(0);
                    var open = java.util.Arrays.stream(keyMenu.getMenuComponents())
                            .filter(item -> item instanceof javax.swing.JMenuItem action
                                    && "Abrir estructura de la tabla referenciada".equals(action.getText()))
                            .map(javax.swing.JMenuItem.class::cast).findFirst().orElseThrow();
                    open.doClick(0);
                } finally {
                    manager.clearSelectedPath();
                }
                return null;
            });
            await(() -> {
                if (!(tabs.getSelectedComponent() instanceof com.nexodb.ui.TableWorkbenchPanel structure)
                        || !new SchemaItem(SchemaItem.Kind.TABLE, "adisdb_diagram", "archive", "items", "").equals(structure.item())) {
                    return false;
                }
                var columns = (javax.swing.table.TableModel) field(structure, "columnsModel");
                for (int i = 0; i < columns.getRowCount(); i++) {
                    if ("archive_only".equals(columns.getValueAt(i, 0))) return true;
                }
                return false;
            });
            if (!diagramCatalog.equals(session.connection().getCatalog())) throw new AssertionError("Opening a cross-schema table changed the active catalog");
            var original = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                    .stream().filter(key -> "fk_stock".equals(key.name())).findFirst().orElseThrow();
            edt(() -> { tabs.setSelectedComponent(panel); return null; });
            changeDeleteAction(panel, original, "NO ACTION");
            var crossSchema = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                    .stream().filter(key -> "fk_stock".equals(key.name())).findFirst().orElseThrow();
            if (!"archive".equals(crossSchema.parentDatabase()) || !"NO ACTION".equals(crossSchema.onDelete())
                    || !original.columns().equals(crossSchema.columns())) {
                throw new AssertionError("The designer confused the selected parent schema during replacement");
            }
            changeReferencedSchema(panel, crossSchema);
            var moved = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                    .stream().filter(key -> "fk_stock".equals(key.name())).findFirst().orElseThrow();
            var movedPairs = List.of(new ForeignKeyDefinition.ColumnPair("x", "a"),
                    new ForeignKeyDefinition.ColumnPair("y", "b"));
            if (!"sales".equals(moved.parentDatabase()) || !"items".equals(moved.parentTable())
                    || !movedPairs.equals(moved.columns())) {
                throw new AssertionError("The confirmed change did not retarget the foreign key");
            }
            SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", moved, original).execute();
            System.out.println("NativeSqlServerCrossSchemaReplacementWindowTest: OK (loaded archive columns, retargeted to sales.items, preserved mapping)");
            chooseSchema(frame, tabs, "designer", "sales");
            var builder = chooseSchema(frame, tabs, "builder", "archive");
            edt(() -> invoke(builder, "addTable", new Class<?>[]{String.class}, "items"));
            String query = edt(() -> ((javax.swing.text.JTextComponent) field(builder, "preview")).getText());
            try (var statement = session.connection().createStatement(); var rows = statement.executeQuery(query)) {
                if (!"archive_only".equals(rows.getMetaData().getColumnName(3))) {
                    throw new AssertionError("The visual builder queried the wrong table: " + query);
                }
            }
            verifyScopedDraft(frame, builder, query);
            javax.swing.SwingUtilities.invokeLater(() ->
                    invokeUnchecked(frame, "openTableDesigner", new Class<?>[]{JdbcSession.class, SchemaItem.class}, session, source));
            await(() -> dialog("Nueva tabla") != null);
            String createCatalog = session.connection().getCatalog();
            edt(() -> {
                var create = dialog("Nueva tabla");
                ((javax.swing.JTextField) field(create, "tableName")).setText("diagram_ui_table");
                ((javax.swing.JButton) field(create, "create")).doClick();
                return null;
            });
            await(() -> dialog("Nueva tabla") == null);
            if (!SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "sales").objects().containsKey("table:diagram_ui_table")
                    || SchemaMetadataReader.readSqlServerSchema(session, "adisdb_diagram", "archive").objects().containsKey("table:diagram_ui_table")
                    || !createCatalog.equals(session.connection().getCatalog())) {
                throw new AssertionError("The designer created a table outside the selected schema or left the JDBC catalog changed");
            }
            verifyNewRelationship(session, tabs);
            System.out.println("NativeSqlServerDiagramWindowTest: OK (explorer, keyboard cross-schema navigation, schema picker, visual SELECT, table creation, confirmed FK and legacy layouts)");
        } finally {
            edt(() -> {
                for (var window : java.awt.Window.getWindows()) {
                    if (window != frame && window.isDisplayable()) window.dispose();
                }
                ((ScheduledTasks) field(frame, "scheduledTasks")).close();
                frame.dispose();
                return null;
            });
            session.connection().setCatalog(originalCatalog);
        }
    }

    private static void verifyLayoutCompatibility(com.nexodb.ui.VisualDatabasePanel panel) throws Exception {
        edt(() -> {
            var saved = (java.util.Properties) invoke(panel, "layoutState", new Class<?>[]{});
            String firstTable = saved.getProperty("0.table");
            if (firstTable == null || !"sales".equals(saved.remove("schema"))) {
                throw new AssertionError("The new layout omitted its SQL Server schema");
            }
            saved.setProperty("0.x", "270");
            invoke(panel, "restoreLayout", new Class<?>[]{java.util.Properties.class}, saved);
            var cards = (java.util.Map<?, ?>) field(panel, "cards");
            if (cards.size() != 2 || ((java.awt.Component) cards.get(firstTable)).getX() != 270) {
                throw new AssertionError("A layout saved before schemas were recorded could not be restored");
            }
            saved.setProperty("schema", "archive");
            try {
                invoke(panel, "restoreLayout", new Class<?>[]{java.util.Properties.class}, saved);
                throw new AssertionError("The designer loaded a layout explicitly saved for another schema");
            } catch (java.lang.reflect.InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IllegalArgumentException)) throw expected;
            }
            return null;
        });
    }

    private static void verifyNewRelationship(JdbcSession session, javax.swing.JTabbedPane tabs) throws Exception {
        await(() -> tabs.getSelectedComponent() instanceof com.nexodb.ui.VisualDatabasePanel panel
                && ((java.util.Map<?, ?>) field(panel, "metadata")).containsKey("diagram_ui_table"));
        var designer = edt(() -> (com.nexodb.ui.VisualDatabasePanel) tabs.getSelectedComponent());
        javax.swing.SwingUtilities.invokeLater(() -> invokeUnchecked(designer, "showRelationship",
                new Class<?>[]{String.class, String.class, String.class, String.class, ForeignKeyDefinition.class},
                "stock", "x", "diagram_ui_table", "id", null));
        await(() -> dialog("Nueva clave foránea") != null);
        edt(() -> {
            var form = dialog("Nueva clave foránea");
            var editor = java.util.Arrays.stream(form.getContentPane().getComponents())
                    .filter(child -> child.getClass().getSimpleName().equals("ForeignKeyEditor")).findFirst().orElseThrow();
            var deletion = (javax.swing.JComboBox<?>) field(editor, "onDelete");
            var update = (javax.swing.JComboBox<?>) field(editor, "onUpdate");
            if (!"NO ACTION".equals(deletion.getSelectedItem()) || !"NO ACTION".equals(update.getSelectedItem())) {
                throw new AssertionError("SQL Server should default to NO ACTION");
            }
            ((javax.swing.JTextField) field(editor, "name")).setText("diagram_ui_fk");
            clickButton(form, "Aplicar relación…");
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            var pane = confirmation();
            if (!"No".equals(pane.getInitialValue())) throw new AssertionError("SQL Server FK confirmation defaults to approval");
            pane.setValue("Sí");
            return null;
        });
        await(() -> dialog("Nueva clave foránea") == null);
        var created = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                .stream().filter(key -> "diagram_ui_fk".equals(key.name())).findFirst().orElseThrow();
        if (!"sales".equals(created.parentDatabase()) || !"diagram_ui_table".equals(created.parentTable())
                || !"NO ACTION".equals(created.onDelete()) || !"NO ACTION".equals(created.onUpdate())) {
            throw new AssertionError("The approved FK used a different SQL Server target");
        }
        changeDeleteAction(designer, created, "CASCADE");
        var edited = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                .stream().filter(key -> "diagram_ui_fk".equals(key.name())).findFirst().orElseThrow();
        if (!"CASCADE".equals(edited.onDelete()) || !"diagram_ui_table".equals(edited.parentTable())) {
            throw new AssertionError("The diagram did not install the reviewed relationship");
        }
        changeDeleteAction(designer, edited, "SET DEFAULT");
        var defaulted = SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock"))
                .stream().filter(key -> "diagram_ui_fk".equals(key.name())).findFirst().orElseThrow();
        if (!"SET DEFAULT".equals(defaulted.onDelete()) || !edited.columns().equals(defaulted.columns())) {
            throw new AssertionError("The documented SQL Server action was not installed");
        }
        System.out.println("NativeSqlServerReplacementWindowTest: OK (visual preview, default No, same-name replacement with CASCADE and SET DEFAULT)");
        javax.swing.SwingUtilities.invokeLater(() -> invokeUnchecked(designer, "deleteRelationship",
                new Class<?>[]{ForeignKeyDefinition.class}, defaulted));
        await(() -> dialog("Eliminar relación") != null);
        edt(() -> { clickButton(dialog("Eliminar relación"), "Aplicar relación…"); return null; });
        await(() -> confirmation() != null);
        edt(() -> {
            var pane = confirmation();
            var message = ((javax.swing.JTextArea) ((javax.swing.JScrollPane) pane.getMessage()).getViewport().getView()).getText();
            if (!"No".equals(pane.getInitialValue()) || !message.contains("Cuenta de ejecución:")
                    || !message.contains("DROP CONSTRAINT [diagram_ui_fk]")) {
                throw new AssertionError("Removal review omitted the effective account or exact DDL");
            }
            pane.setValue("No");
            return null;
        });
        await(() -> confirmation() == null);
        if (!SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock")).contains(defaulted)) {
            throw new AssertionError("Cancelling removal changed the foreign key");
        }
        edt(() -> { clickButton(dialog("Eliminar relación"), "Aplicar relación…"); return null; });
        await(() -> confirmation() != null);
        edt(() -> { confirmation().setValue("Sí"); return null; });
        await(() -> dialog("Eliminar relación") == null);
        if (SqlServerDiagramCatalog.readForeignKeys(session.connection(), "adisdb_diagram", "sales", List.of("stock")).contains(defaulted)) {
            throw new AssertionError("The reviewed foreign key was not removed in the diagram");
        }
        System.out.println("NativeSqlServerRemovalWindowTest: OK (effective account, default No, cancelled, reviewed and removed)");
    }

    private static void changeReferencedSchema(com.nexodb.ui.VisualDatabasePanel designer,
                                               ForeignKeyDefinition previous) throws Exception {
        javax.swing.SwingUtilities.invokeLater(() -> invokeUnchecked(designer, "editRelationship",
                new Class<?>[]{ForeignKeyDefinition.class}, previous));
        await(() -> {
            var dialog = dialog("Modificar relación");
            if (dialog == null) return false;
            var editor = find(dialog, javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            return editor != null && ((javax.swing.JTable) field(editor, "grid")).isEnabled();
        });
        edt(() -> {
            var editor = find(dialog("Modificar relación"), javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            ((javax.swing.JComboBox<?>) field(editor, "referenceDatabase")).setSelectedItem("sales");
            return null;
        });
        await(() -> {
            var form = dialog("Modificar relación");
            var editor = find(form, javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            return ((javax.swing.JTable) field(editor, "grid")).isEnabled();
        });
        edt(() -> {
            var form = dialog("Modificar relación");
            var editor = find(form, javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            ((javax.swing.JComboBox<?>) field(editor, "parent")).setSelectedItem("items");
            var model = (javax.swing.table.TableModel) field(editor, "mapping");
            model.setValueAt("a", 0, 1);
            model.setValueAt("b", 1, 1);
            if (!((javax.swing.text.JTextComponent) field(editor, "preview")).getText().contains("REFERENCES [sales].[items]")) {
                throw new AssertionError("The preview did not identify the selected schema");
            }
            javax.swing.SwingUtilities.invokeLater(() -> clickButton(form, "Aplicar relación…"));
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> { confirmation().setValue("Sí"); return null; });
        await(() -> dialog("Modificar relación") == null);
    }

    private static void changeDeleteAction(com.nexodb.ui.VisualDatabasePanel designer,
                                           ForeignKeyDefinition old, String action) throws Exception {
        javax.swing.SwingUtilities.invokeLater(() -> invokeUnchecked(designer, "editRelationship",
                new Class<?>[]{ForeignKeyDefinition.class}, old));
        await(() -> {
            var form = dialog("Modificar relación");
            if (form == null) return false;
            var editor = find(form, javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            return editor != null && ((javax.swing.JTable) field(editor, "grid")).isEnabled();
        });
        edt(() -> {
            var form = dialog("Modificar relación");
            var editor = find(form, javax.swing.JPanel.class, component -> component.getClass().getSimpleName().equals("ForeignKeyEditor"));
            ((javax.swing.JComboBox<?>) field(editor, "onDelete")).setSelectedItem(action);
            javax.swing.SwingUtilities.invokeLater(() -> clickButton(form, "Aplicar relación…"));
            return null;
        });
        await(() -> confirmation() != null);
        edt(() -> {
            var pane = confirmation();
            if (!"No".equals(pane.getInitialValue())) throw new AssertionError("Replacement defaults to approval");
            pane.setValue("Sí");
            return null;
        });
        await(() -> dialog("Modificar relación") == null);
    }

    private static javax.swing.JOptionPane confirmation() {
        for (var window : java.awt.Window.getWindows()) {
            if (!window.isVisible()) continue;
            var pane = find(window, javax.swing.JOptionPane.class, item -> item.getOptions() != null
                    && java.util.Arrays.asList(item.getOptions()).contains("Sí"));
            if (pane != null) return pane;
        }
        return null;
    }

    private static void clickButton(java.awt.Container root, String text) {
        var button = find(root, javax.swing.JButton.class, item -> text.equals(item.getText()));
        if (button == null) throw new AssertionError("Missing action: " + text);
        button.doClick(0);
    }

    private static <T extends java.awt.Component> T find(java.awt.Container root, Class<T> type, java.util.function.Predicate<T> predicate) {
        for (var component : root.getComponents()) {
            if (type.isInstance(component) && predicate.test(type.cast(component))) return type.cast(component);
            if (component instanceof java.awt.Container nested) {
                var result = find(nested, type, predicate);
                if (result != null) return result;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static void verifyScopedDraft(com.nexodb.ui.MainFrame frame, com.nexodb.ui.VisualDatabasePanel builder, String sql) throws Exception {
        var query = edt(() -> (com.nexodb.ui.QueryPanel) field(frame, "queryPanel"));
        edt(() -> {
            ((java.util.function.Consumer<String>) field(builder, "sqlConsumer")).accept(sql);
            query.selectDatabase("master");
            return null;
        });
        await(() -> "master".equals(query.activeDatabase()));
        javax.swing.SwingUtilities.invokeLater(query::executeCurrent);
        await(() -> dialog("Consulta SQL") != null);
        edt(() -> {
            var warning = dialog("Consulta SQL");
            var message = java.util.Arrays.stream(warning.getContentPane().getComponents())
                    .filter(javax.swing.JOptionPane.class::isInstance)
                    .map(javax.swing.JOptionPane.class::cast).findFirst().orElseThrow().getMessage();
            if (!String.valueOf(message).contains("Selecciona la base adisdb_diagram")) {
                throw new AssertionError("The designer's draft lost its database binding");
            }
            warning.dispose();
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, JdbcSession> connectionMap(com.nexodb.ui.MainFrame frame) throws Exception {
        return (java.util.Map<String, JdbcSession>) field(frame, "sessions");
    }

    private static com.nexodb.ui.VisualDatabasePanel chooseSchema(com.nexodb.ui.MainFrame frame, javax.swing.JTabbedPane tabs,
                                                                 String tool, String schema) throws Exception {
        edt(() -> invoke(frame, "openQueryTool", new Class<?>[]{String.class}, tool));
        await(() -> dialog("Esquema de SQL Server") != null);
        edt(() -> {
            var dlg = dialog("Esquema de SQL Server");
            var pane = java.util.Arrays.stream(dlg.getContentPane().getComponents())
                    .filter(javax.swing.JOptionPane.class::isInstance)
                    .map(javax.swing.JOptionPane.class::cast).findFirst().orElseThrow();
            pane.setInputValue(schema);
            pane.setValue(javax.swing.JOptionPane.OK_OPTION);
            return null;
        });
        await(() -> tabs.getSelectedComponent() instanceof com.nexodb.ui.VisualDatabasePanel panel
                && schema.equals(field(panel, "diagramSchema"))
                && ((javax.swing.DefaultListModel<?>) field(panel, "names")).getSize() == 2);
        return edt(() -> (com.nexodb.ui.VisualDatabasePanel) tabs.getSelectedComponent());
    }

    private static javax.swing.JDialog dialog(String title) {
        for (var window : java.awt.Window.getWindows()) {
            if (window instanceof javax.swing.JDialog dialog && dialog.isVisible() && title.equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static void invokeUnchecked(Object target, String method, Class<?>[] signature, Object... args) {
        try { invoke(target, method, signature, args); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private static Object invoke(Object target, String method, Class<?>[] signature, Object... args) throws Exception {
        var member = target.getClass().getDeclaredMethod(method, signature);
        member.setAccessible(true);
        return member.invoke(target, args);
    }

    private static Object field(Object object, String name) throws Exception {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static <T> T edt(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new java.util.concurrent.FutureTask<>(action);
        javax.swing.SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long start = System.nanoTime();
        while (System.nanoTime() - start < java.time.Duration.ofSeconds(20).toNanos()) {
            if (edt(condition)) return;
            Thread.sleep(50);
        }
        throw new AssertionError("The SQL Server diagram did not load");
    }

    private static void verifyRestrictedUser(JdbcSession session, ForeignKeyDefinition previous) throws Exception {
        var connection = session.connection();
        var replacement = new ForeignKeyDefinition("sales", "stock", previous.name(), "archive", "items",
                previous.columns(), "NO ACTION", previous.onUpdate());
        connection.setCatalog("adisdb_diagram");
        try (var fixture = connection.createStatement()) {
            fixture.execute("CREATE USER fk_operator WITHOUT LOGIN");
            fixture.execute("GRANT VIEW DEFINITION TO fk_operator");
            var elevatedReview = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
            fixture.execute("EXECUTE AS USER = 'fk_operator'");
            try {
                try {
                    elevatedReview.execute();
                    throw new AssertionError("A confirmation issued as owner survived an impersonation");
                } catch (java.sql.SQLException expected) {
                    if (!expected.getMessage().contains("Vuelve a revisar")) throw expected;
                }
                var readOnlyReview = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
                try {
                    readOnlyReview.execute();
                    throw new AssertionError("A catalog reader modified a foreign key");
                } catch (java.sql.SQLException denied) {
                    if (!List.of(229, 262, 297, 1088, 15151, 15247, 15248).contains(denied.getErrorCode())) {
                        throw new AssertionError("Expected a permissions error, got " + denied.getErrorCode(), denied);
                    }
                }
            } finally {
                fixture.execute("REVERT");
            }
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, "adisdb_diagram", "sales", List.of("stock"))
                    .equals(List.of(previous))) throw new AssertionError("Write denied but the original definition was lost");
            fixture.execute("GRANT ALTER ON SCHEMA::sales TO fk_operator");
            fixture.execute("GRANT SELECT ON OBJECT::sales.stock TO fk_operator");
            fixture.execute("GRANT SELECT, REFERENCES ON OBJECT::archive.items TO fk_operator");
            fixture.execute("EXECUTE AS USER = 'fk_operator'");
            try {
                SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement).execute();
                SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", replacement, previous).execute();
            } finally {
                fixture.execute("REVERT");
            }
        } finally {
            connection.setCatalog("master");
        }
        System.out.println("NativeSqlServerForeignKeyPrivileges: OK (principal drift rejected, reader denied, schema ALTER, SELECT and parent REFERENCES allowed)");
    }

    private static void verifyCreationAndRemoval(JdbcSession session) throws Exception {
        String database = "adisdb_diagram";
        var connection = session.connection();
        var key = new ForeignKeyDefinition("sales", "review_child", "fk_review_guard", "archive", "review_parent",
                List.of(new ForeignKeyDefinition.ColumnPair("parent_id", "id")), "NO ACTION", "NO ACTION");
        String createParent = "CREATE TABLE adisdb_diagram.archive.review_parent(id int PRIMARY KEY)";
        try (var command = connection.createStatement(); var other = session.openAuxiliary(false);
             var rival = other.connection().createStatement()) {
            command.execute(createParent);
            command.execute("CREATE TABLE adisdb_diagram.sales.review_child(id int PRIMARY KEY, parent_id int NOT NULL)");
            command.execute("INSERT INTO adisdb_diagram.archive.review_parent VALUES (13)");
            command.execute("INSERT INTO adisdb_diagram.sales.review_child VALUES (1, 13)");
            var outdatedCreation = SqlServerForeignKeyReview.prepareCreation(session, database, key);
            rival.execute("DROP TABLE adisdb_diagram.archive.review_parent");
            rival.execute(createParent);
            rival.execute("INSERT INTO adisdb_diagram.archive.review_parent VALUES (13)");
            expectReviewedFailure(outdatedCreation, "Las tablas de la relación cambiaron");
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, database, "sales", List.of("review_child")).isEmpty()) {
                throw new AssertionError("A stale approval created a key on the replacement table");
            }
            SqlServerForeignKeyReview.prepareCreation(session, database, key).execute();
            verifyTargetPrincipal(session, key);
            var outdatedRemoval = SqlServerForeignKeyReview.prepareRemoval(session, database, key);
            SqlServerDiagramCatalog.apply(other, database, key.dropSql(DatabaseType.SQLSERVER, "["));
            SqlServerDiagramCatalog.apply(other, database, key.createSql(DatabaseType.SQLSERVER, "["));
            expectReviewedFailure(outdatedRemoval, "La relación cambió");
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, database, "sales", List.of("review_child")).equals(List.of(key))) {
                throw new AssertionError("A stale approval removed a same-named key");
            }
            connection.setCatalog(database);
            command.execute("CREATE USER review_writer WITHOUT LOGIN");
            command.execute("GRANT ALTER ON OBJECT::sales.review_child TO review_writer");
            command.execute("GRANT REFERENCES ON OBJECT::archive.review_parent TO review_writer");
            command.execute("EXECUTE AS USER = 'review_writer'");
            try {
                if (!"0".equals(StoredObjectService.scalar(connection,
                        "SELECT HAS_PERMS_BY_NAME('sales.review_child','OBJECT','SELECT')"))) {
                    throw new AssertionError("Limited writer unexpectedly has SELECT privileges");
                }
                SqlServerForeignKeyReview.prepareRemoval(session, database, key).execute();
                try {
                    SqlServerForeignKeyReview.prepareCreation(session, database, key).execute();
                    throw new AssertionError("The server accepted validation of existing rows without SELECT");
                } catch (java.sql.SQLException denied) {
                    if (denied.getErrorCode() != 229) throw denied;
                }
            } finally { command.execute("REVERT"); }
            command.execute("GRANT SELECT ON OBJECT::sales.review_child TO review_writer");
            command.execute("GRANT SELECT ON OBJECT::archive.review_parent TO review_writer");
            command.execute("EXECUTE AS USER = 'review_writer'");
            try {
                SqlServerForeignKeyReview.prepareCreation(session, database, key).execute();
            } finally { command.execute("REVERT"); }
            command.execute("ALTER TABLE sales.review_child NOCHECK CONSTRAINT fk_review_guard");
            var approved = SqlServerForeignKeyReview.prepareRemoval(session, database, key);
            approved.execute();
            expectReviewedFailure(approved, "Vuelve a revisar");
            if (!SqlServerDiagramCatalog.readForeignKeys(connection, database, "sales", List.of("review_child")).isEmpty()
                    || !"1".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM sales.review_child"))) {
                throw new AssertionError("Dropping a disabled foreign key did not preserve the data");
            }
            var audit = com.nexodb.util.AuditLog.configured().entries();
            for (String action : List.of("DIAGRAM_FOREIGN_KEY_CREATE", "DIAGRAM_FOREIGN_KEY_DROP")) {
                if (audit.stream().noneMatch(row -> row.action().equals(action) && row.scope().equals("adisdb_diagram / sales / review_child")
                        && row.outcome().equals("EXECUTED") && row.fingerprint().matches("[0-9a-f]{16}"))) {
                    throw new AssertionError("Missing audit event for " + action);
                }
            }
        } finally {
            connection.setCatalog("master");
            try (var cleanup = connection.createStatement()) {
                cleanup.execute("DROP TABLE IF EXISTS adisdb_diagram.sales.review_child");
                cleanup.execute("DROP TABLE IF EXISTS adisdb_diagram.archive.review_parent");
            }
        }
        System.out.println("NativeSqlServerForeignKeyCreateDropReview: OK (recreated table and key, removal with ALTER, creation with validation grants, disabled key, rows and audit)");
    }

    private static void verifyTargetPrincipal(JdbcSession session, ForeignKeyDefinition key) throws Exception {
        var connection = session.connection();
        try (var command = connection.createStatement()) {
            String fixturePassword = "Qa9!" + java.util.UUID.randomUUID().toString();
            command.execute("CREATE LOGIN review_login WITH PASSWORD = N'" + fixturePassword + "'");
            command.execute("EXEC adisdb_diagram.sys.sp_executesql N'CREATE USER target_alias FOR LOGIN review_login; "
                    + "GRANT VIEW DEFINITION TO target_alias;'");
            command.execute("EXECUTE AS LOGIN = 'review_login'");
            try {
                String editorUser = StoredObjectService.scalar(connection, "SELECT USER_NAME()");
                var review = SqlServerForeignKeyReview.prepareRemoval(session, "adisdb_diagram", key);
                if ("target_alias".equals(editorUser) || !"review_login / target_alias".equals(review.account())
                        || !"master".equals(connection.getCatalog())) {
                    throw new AssertionError("The review displayed the editor's user instead of the destination principal");
                }
            } finally {
                command.execute("REVERT");
                command.execute("EXEC adisdb_diagram.sys.sp_executesql N'DROP USER target_alias;'");
                command.execute("DROP LOGIN review_login");
            }
        }
    }

    private static void expectReviewedFailure(SqlServerForeignKeyReview review, String message) throws Exception {
        try {
            review.execute();
            throw new AssertionError("An obsolete or consumed approval was executed");
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().contains(message)) throw expected;
        }
    }

    private static void verifyReplacement(JdbcSession session, ForeignKeyDefinition previous) throws Exception {
        var connection = session.connection();
        try (var insert = connection.createStatement()) {
            insert.execute("INSERT INTO adisdb_diagram.archive.items(a,b) VALUES(51,52)");
            insert.execute("INSERT INTO adisdb_diagram.sales.stock(x,y) VALUES(52,51)");
        }
        var invalid = new ForeignKeyDefinition("sales", "stock", previous.name(), "sales", "items",
                List.of(new ForeignKeyDefinition.ColumnPair("x", "a"), new ForeignKeyDefinition.ColumnPair("y", "b")),
                "NO ACTION", previous.onUpdate());
        var rejected = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, invalid);
        try {
            rejected.execute();
            throw new AssertionError("An orphaned FK replacement was committed");
        } catch (java.sql.SQLException expected) {
            if (expected.getErrorCode() != 547) throw expected;
        }
        if (!connection.getAutoCommit() || !"master".equals(connection.getCatalog())
                || !"-1".equals(StoredObjectService.scalar(connection, "SELECT @@LOCK_TIMEOUT"))
                || !SqlServerDiagramCatalog.readForeignKeys(connection, "adisdb_diagram", "sales", List.of("stock")).equals(List.of(previous))) {
            throw new AssertionError("SQL Server failed to roll back the original name and definition");
        }
        var replacement = new ForeignKeyDefinition("sales", "stock", previous.name(), "archive", "items",
                previous.columns(), "NO ACTION", previous.onUpdate());
        var stale = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
        connection.setCatalog("adisdb_diagram");
        try {
            stale.execute();
            throw new AssertionError("A review crossed a change to the current catalog");
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().contains("Vuelve a revisar")) throw expected;
        } finally { connection.setCatalog("master"); }
        try (var rival = session.openAuxiliary(false);
             var lock = rival.connection().createStatement();
             var setting = connection.createStatement()) {
            rival.connection().setAutoCommit(false);
            try (var held = lock.executeQuery("SELECT TOP (1) 1 FROM adisdb_diagram.sales.stock WITH (TABLOCKX, HOLDLOCK)")) {
                held.next();
            }
            setting.execute("SET LOCK_TIMEOUT 150");
            try {
                var waiting = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
                long started = System.nanoTime();
                try {
                    waiting.execute();
                    throw new AssertionError("The write was not blocked by the other session");
                } catch (java.sql.SQLException expected) {
                    if (expected.getErrorCode() != 1222 || !expected.getMessage().contains("se conservó")) throw expected;
                }
                if (java.time.Duration.ofNanos(System.nanoTime() - started).toMillis() > 2000
                        || !"150".equals(StoredObjectService.scalar(connection, "SELECT @@LOCK_TIMEOUT"))
                        || !"master".equals(connection.getCatalog()) || !connection.getAutoCommit()) {
                    throw new AssertionError("The timeout or original session settings were lost");
                }
            } finally {
                rival.connection().rollback();
                setting.execute("SET LOCK_TIMEOUT -1");
            }
        }
        String property = "@name=N'test_note', @level0type=N'SCHEMA', @level0name=N'sales', "
                + "@level1type=N'TABLE', @level1name=N'stock', @level2type=N'CONSTRAINT', @level2name=N'fk_stock'";
        SqlServerDiagramCatalog.apply(session, "adisdb_diagram",
                "EXEC sys.sp_addextendedproperty @value=N'keep this metadata', " + property);
        try {
            SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
            throw new AssertionError("The review accepted replacement of a key with extended properties");
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().contains("opciones avanzadas")) throw expected;
        } finally {
            SqlServerDiagramCatalog.apply(session, "adisdb_diagram", "EXEC sys.sp_dropextendedproperty " + property);
        }
        SqlServerDiagramCatalog.apply(session, "adisdb_diagram", "ALTER TABLE sales.stock NOCHECK CONSTRAINT fk_stock");
        try {
            SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
            throw new AssertionError("The review accepted silently re-enabling a disabled key");
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().contains("opciones avanzadas")) throw expected;
        } finally {
            SqlServerDiagramCatalog.apply(session, "adisdb_diagram", "ALTER TABLE sales.stock WITH CHECK CHECK CONSTRAINT fk_stock");
        }
        var approved = SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", previous, replacement);
        approved.execute();
        if (!SqlServerDiagramCatalog.readForeignKeys(connection, "adisdb_diagram", "sales", List.of("stock")).equals(List.of(replacement))) {
            throw new AssertionError("The reviewed replacement did not install the new definition");
        }
        String exported = SqlServerForeignKeyReview.script(replacement, previous, "adisdb_diagram");
        if (com.nexodb.util.SqlText.executionStatements(exported, DatabaseType.SQLSERVER).size() != 1) {
            throw new AssertionError("The transactional preview was split into multiple editor statements");
        }
        try (var wrongCatalog = connection.createStatement()) {
            wrongCatalog.execute(exported);
            throw new AssertionError("A copied SQL preview was accepted on the wrong database");
        } catch (java.sql.SQLException expected) {
            if (expected.getErrorCode() != 51002) throw expected;
        }
        String staleScript = SqlServerForeignKeyReview.script(previous, replacement, "adisdb_diagram");
        connection.setCatalog("adisdb_diagram");
        try (var settings = connection.createStatement()) {
            try {
                settings.execute(staleScript);
                throw new AssertionError("An exported script ignored the old key definition");
            } catch (java.sql.SQLException expected) {
                if (expected.getErrorCode() != 51001) throw expected;
            }
            settings.execute("SET IMPLICIT_TRANSACTIONS ON");
            try {
                SqlServerForeignKeyReview.prepare(session, "adisdb_diagram", replacement, previous);
                throw new AssertionError("The review accepted implicit transactions");
            } catch (java.sql.SQLException expected) {
                if (!expected.getMessage().contains("IMPLICIT_TRANSACTIONS")) throw expected;
            }
            try {
                settings.execute(exported);
                throw new AssertionError("The exported script ignored implicit transactions");
            } catch (java.sql.SQLException expected) {
                if (expected.getErrorCode() != 51000) throw expected;
            } finally {
                settings.execute("SET IMPLICIT_TRANSACTIONS OFF");
            }
            if (!"0".equals(StoredObjectService.scalar(connection, "SELECT @@TRANCOUNT"))) {
                throw new AssertionError("A rejected script left an open transaction");
            }
        } finally {
            connection.setCatalog("master");
        }
        SqlServerDiagramCatalog.inCatalog(session, "adisdb_diagram", () -> session.executeAll(exported, 1));
        if (!SqlServerDiagramCatalog.readForeignKeys(connection, "adisdb_diagram", "sales", List.of("stock")).equals(List.of(previous))) {
            throw new AssertionError("The exported preview did not restore the reviewed constraint");
        }
        try (var cleanup = connection.createStatement()) {
            cleanup.execute("DELETE FROM adisdb_diagram.sales.stock");
        }
        System.out.println("NativeSqlServerForeignKeyReplacement: OK (rename held until commit, rollback on error, stale catalog denied, bounded lock wait, advanced options retained, stale exported SQL and implicit transactions rejected, same-name replacement verified)");
    }
}
