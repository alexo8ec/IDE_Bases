package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.SchemaObjectLister;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.util.I18n;
import javax.swing.*;
import javax.swing.tree.TreePath;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

public final class SqlProjectPanelTest {
    public static void main(String[] args)throws Exception{
        if (args.length == 3) {
            verifyPostgresCatalog(Integer.parseInt(args[0]), Path.of(args[1]), Path.of(args[2]));
            return;
        }
        FlatDarkLaf.setup();Path root=Files.createTempDirectory("adisdb-project-panel-").resolve("project");SqlProjectService service=SqlProjectService.create(root,"Proyecto oscuro");Path script=service.createSql(Path.of("consulta.sql"));ok(service.initGit());ok(service.configureIdentity("AdisDB Test","adisdb@example.invalid"));ok(service.stageAll());ok(service.commit("historial inicial"));AtomicReference<Path> opened=new AtomicReference<>(),panelRoot=new AtomicReference<>();AtomicReference<SqlProjectPanel> holder=new AtomicReference<>();SwingUtilities.invokeAndWait(()->{SqlProjectPanel panel=new SqlProjectPanel(service,opened::set);holder.set(panel);panelRoot.set(panel.root());});SqlProjectPanel panel=holder.get();equal(root.toAbsolutePath(),panelRoot.get());equal("Proyecto oscuro",panel.projectName());JTree tree=field(panel,"tree",JTree.class);await(()->tree.getRowCount()>=2);SwingUtilities.invokeAndWait(()->selectTreePath(tree,script));await(()->script.equals(field(panel,"current",Path.class)));SqlEditorPane editor=field(panel,"editor",SqlEditorPane.class);SwingUtilities.invokeAndWait(()->editor.restoreText("SELECT 'proyecto';\n"));await(()->field(panel,"dirty",Boolean.class));SwingUtilities.invokeAndWait(()->{equal(true,invoke(panel,"save"));invoke(panel,"openInQuery");});equal("SELECT 'proyecto';\n",service.read(script).text());equal(root.resolve(script),opened.get());await(()->!field(panel,"busy",Boolean.class));Path stored=Path.of("objetos","ventas","procedure","sp_cierre.sql");SwingUtilities.invokeAndWait(()->panel.importSql(stored,"CREATE PROCEDURE sp_cierre() SELECT 1;\n"));await(()->Files.exists(root.resolve(stored)));equal("CREATE PROCEDURE sp_cierre() SELECT 1;\n",service.read(stored).text());await(()->!field(panel,"busy",Boolean.class));SwingUtilities.invokeAndWait(()->invoke(panel,"loadHistory"));GitHistoryPanel history=field(panel,"history",GitHistoryPanel.class);await(()->history.historySize()>0);await(()->history.changeCount()>0);await(()->!history.patchText().isBlank());SwingUtilities.invokeAndWait(()->invoke(panel,"loadFileHistory"));await(()->!field(panel,"busy",Boolean.class));require(history.historySize()>0,"File history was not loaded");await(()->history.changeCount()>0);SwingUtilities.invokeAndWait(history::showFullFile);await(()->history.patchText().contains("consulta.sql"));equal("consulta.sql",field(panel,"filePath",JLabel.class).getText());equal("hace 2 min",GitHistoryPanel.relativeDate("2026-11-20T10:00:00-05:00",java.time.Instant.parse("2026-11-20T15:02:00Z")));equal(true,panel.canClose());
        verifyNavigation(root.resolveSibling("symbols"));
        Path h2 = Path.of("build/h2-test.jar").toAbsolutePath();
        if (Files.isRegularFile(h2)) {
            var profile = new ConnectionProfile("qa", "H2 QA", DatabaseType.H2, "", 0, "PUBLIC", "sa",
                    "jdbc:h2:mem:project_catalog", "org.h2.Driver", h2.toString(), false);
            try (var session = JdbcSession.open(profile, new char[0])) {
                prepareCatalog(session);
                verifyCatalogNavigation(root.resolveSibling("catalog"), session, false);
                verifyStructureLoading(session);
            }
            System.out.println("SqlProjectPanelTest: OK (catalog F12, exact quoted names, session drift, metadata-first structure)");
        } else {
            System.out.println("SqlProjectPanelTest: skipped H2 catalog fixture (driver unavailable)");
        }
        if (Files.isRegularFile(Path.of("build/sqlite-test.jar"))) verifySqliteCatalog();
        System.out.println("SqlProjectPanelTest: OK (file history, safe query handoff and cross-file definition from F12)");
    }

    private static void verifySqliteCatalog() throws Exception {
        Path file = Files.createTempFile("adisdb-catalog-qa-", ".sqlite");
        var profile = new ConnectionProfile("sqlite", "SQLite QA", DatabaseType.SQLITE, "", 0, file.toString(),
                "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", Path.of("build/sqlite-test.jar").toAbsolutePath().toString(), false);
        try (var owner = JdbcSession.open(profile, new char[0])) {
            try (var statement = owner.connection().createStatement()) {
                statement.execute("CREATE TABLE \"registro_1\" (identidad INT)");
                statement.execute("CREATE TABLE \"registroX1\" (otro_objeto INT)");
                statement.execute("CREATE VIEW \"vista_1\" AS SELECT identidad FROM \"registro_1\"");
            }
            try (var session = owner.openAuxiliary(true)) {
                var matches = SchemaObjectLister.findRelation(session, List.of("main", "REGISTRO_1"));
                equal(1, matches.size());
                equal("registro_1", matches.get(0).name());
                equal(SchemaItem.Kind.VIEW, SchemaObjectLister.findRelation(session, List.of("vista_1")).get(0).kind());
                equal(List.of(), SchemaObjectLister.findRelation(session, List.of("other", "registro_1")));
            }
        } finally { Files.deleteIfExists(file); }
        System.out.println("SqlProjectPanelTest: OK (SQLite main and exact JDBC metadata patterns)");
    }

    private static void verifyPostgresCatalog(int port, Path lab, Path driver) throws Exception {
        require(port > 1024 && port <= 65535 && port != 5432, "Expected a disposable PostgreSQL port");
        System.setProperty("java.awt.headless", "true");
        FlatDarkLaf.setup();
        char[] adminPassword = Objects.requireNonNull(System.getenv("ADISDB_NATIVE_QA_PASSWORD")).toCharArray();
        char[] password = UUID.randomUUID().toString().toCharArray();
        String root = java.net.URLEncoder.encode(lab.resolve("server.crt").toString(), java.nio.charset.StandardCharsets.UTF_8);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert=" + root;
        try (var admin = JdbcSession.open(postgres(port, "qa", url, driver), adminPassword)) {
            var dataDirectory = admin.execute("SHOW data_directory", 1).rows().get(0).get(0);
            require(Path.of(dataDirectory.toString()).toRealPath().equals(lab.resolve("data").toRealPath()),
                    "Expected disposable PostgreSQL data directory");
            prepareCatalog(admin);
            admin.execute("CREATE FUNCTION \"Lab_\".project_probe(integer) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$", 1);
            admin.execute("CREATE FUNCTION \"Lab_\".project_probe(text) RETURNS int LANGUAGE sql AS $$ SELECT 2 $$", 1);
            admin.execute("CREATE ROLE catalog_reader LOGIN PASSWORD '" + new String(password) + "'", 1);
            admin.execute("GRANT USAGE ON SCHEMA \"Lab_\" TO catalog_reader", 1);
            admin.execute("GRANT SELECT (identidad) ON \"Lab_\".\"registro_1\" TO catalog_reader", 1);
            admin.execute("GRANT SELECT ON \"Lab_\".\"vista_riesgo\" TO catalog_reader", 1);
            try (var reader = JdbcSession.open(postgres(port, "catalog_reader", url, driver), password)) {
                verifyCatalogNavigation(lab.resolve("catalog-project"), reader, true);
                verifyRoutineNavigation(lab.resolve("routine-project"), reader);
                var metadata = reader.connection().getMetaData();
                System.out.println("SqlProjectPanelTest: OK (PostgreSQL " + metadata.getDatabaseProductVersion()
                        + ", JDBC " + metadata.getDriverVersion() + ", TLS, column grant and invisible relation)");
            }
        } finally {
            Arrays.fill(adminPassword, '\0');
            Arrays.fill(password, '\0');
        }
    }

    private static void verifyRoutineNavigation(Path root, JdbcSession reader) throws Exception {
        var project = SqlProjectService.create(root, "Routines");
        Path source = Path.of("calls.sql"), expected = Path.of("integer.sql"), other = Path.of("text.sql");
        project.write(source, "SELECT \"Lab_\".project_probe(1);");
        project.write(expected, "CREATE FUNCTION \"Lab_\".project_probe(integer) RETURNS int LANGUAGE sql AS $$ SELECT 1 $$;");
        project.write(other, "CREATE FUNCTION \"Lab_\".project_probe(text) RETURNS int LANGUAGE sql AS $$ SELECT 2 $$;");
        var holder = new AtomicReference<SqlProjectPanel>();
        SwingUtilities.invokeAndWait(() -> holder.set(new SqlProjectPanel(project, path -> {}, () -> reader, (session, item) -> {})));
        var panel = holder.get();
        var tree = field(panel, "tree", JTree.class);
        await(() -> tree.getRowCount() >= 4 && !field(panel, "busy", Boolean.class));
        SwingUtilities.invokeAndWait(() -> selectTreePath(tree, source));
        await(() -> source.equals(field(panel, "current", Path.class)) && !field(panel, "busy", Boolean.class));
        var editor = field(panel, "editor", SqlEditorPane.class);
        SwingUtilities.invokeAndWait(() -> definitionAt(editor, "project_probe"));
        await(() -> expected.equals(field(panel, "current", Path.class)) && !field(panel, "busy", Boolean.class));
        equal("project_probe", editor.getSelectedText());
        System.out.println("SqlProjectPanelTest: OK (F12 opens only the matching PostgreSQL overload in its source file)");
    }

    private static ConnectionProfile postgres(int port, String user, String url, Path driver) {
        return new ConnectionProfile(user, "PostgreSQL catalog QA", DatabaseType.POSTGRESQL, "localhost",
                port, "postgres", user, url, "org.postgresql.Driver", driver.toString(), false);
    }

    private static void prepareCatalog(JdbcSession session) throws Exception {
        for (String sql : List.of("CREATE SCHEMA \"Lab_\"", "CREATE SCHEMA \"LabX\"",
                "CREATE TABLE \"Lab_\".\"registro_1\" (identidad INT)",
                "CREATE TABLE \"Lab_\".\"registroX1\" (otro_objeto INT)",
                "CREATE TABLE \"LabX\".\"registro_1\" (otro_esquema INT)",
                "CREATE TABLE \"Lab_\".\"oculta\" (n INT)",
                "INSERT INTO \"Lab_\".\"registro_1\" VALUES (0)",
                "CREATE VIEW \"Lab_\".\"vista_riesgo\" AS SELECT 1 / identidad AS cociente FROM \"Lab_\".\"registro_1\""))
            session.execute(sql, 1);
    }

    private static void verifyCatalogNavigation(Path root, JdbcSession session, boolean restricted) throws Exception {
        var project = SqlProjectService.create(root, "Catalog");
        Path query = Path.of("catalog.sql");
        project.write(query, """
                -- navegación con acentos 🚀
                SELECT * FROM "Lab_"."registro_1";
                SELECT * FROM "Lab_"."vista_riesgo";
                SELECT * FROM "Lab_"."Registro_1";
                SELECT * FROM "Lab_"."oculta";
                """);
        var active = new AtomicReference<>(session);
        var selected = new AtomicReference<SchemaItem>();
        var holder = new AtomicReference<SqlProjectPanel>();
        SwingUtilities.invokeAndWait(() -> holder.set(new SqlProjectPanel(project, path -> {}, active::get,
                (target, item) -> {
                    equal(session, target);
                    selected.set(item);
                })));
        var panel = holder.get();
        var tree = field(panel, "tree", JTree.class);
        await(() -> tree.getRowCount() >= 2 && !field(panel, "busy", Boolean.class));
        SwingUtilities.invokeAndWait(() -> selectTreePath(tree, query));
        await(() -> query.equals(field(panel, "current", Path.class)) && !field(panel, "busy", Boolean.class));
        var editor = field(panel, "editor", SqlEditorPane.class);
        SwingUtilities.invokeAndWait(() -> definitionAt(editor, "registro_1"));
        await(() -> selected.get() != null);
        equal("Lab_", selected.get().schema());
        equal("registro_1", selected.get().name());
        equal(SchemaItem.Kind.TABLE, selected.get().kind());

        selected.set(null);
        SwingUtilities.invokeAndWait(() -> definitionAt(editor, "vista_riesgo"));
        await(() -> selected.get() != null);
        equal(SchemaItem.Kind.VIEW, selected.get().kind());

        var status = field(panel, "status", JLabel.class);
        String unresolved = I18n.tr("Definición sin resolver. Califica la tabla o vista y verifica el acceso al catálogo activo.");
        for (String name : restricted ? List.of("Registro_1", "oculta") : List.of("Registro_1")) {
            selected.set(null);
            SwingUtilities.invokeAndWait(() -> definitionAt(editor, name));
            await(() -> unresolved.equals(status.getText()));
            equal(null, selected.get());
        }
        SwingUtilities.invokeAndWait(() -> {
            definitionAt(editor, "registro_1");
            active.set(null);
        });
        await(() -> I18n.tr("Cambió la conexión o el catálogo. Vuelve a buscar el símbolo.").equals(status.getText()));
        equal(null, selected.get());
    }

    private static void verifyStructureLoading(JdbcSession session) throws Exception {
        var window = new AtomicReference<TableWorkbenchPanel>();
        var view = new SchemaItem(SchemaItem.Kind.VIEW, session.connection().getCatalog(), "Lab_", "vista_riesgo", "");
        SwingUtilities.invokeAndWait(() -> window.set(new TableWorkbenchPanel(session, view, "\"Lab_\".\"vista_riesgo\"",
                message -> {}, TableWorkbenchPanel.COLUMNS)));
        var columns = field(window.get(), "columnsTable", JTable.class);
        await(() -> columns.getRowCount() == 1);
        equal("COCIENTE", columns.getValueAt(0, 0));
        equal(0, field(window.get(), "dataTable", JTable.class).getRowCount());

        var table = new SchemaItem(SchemaItem.Kind.TABLE, session.connection().getCatalog(), "Lab_", "registro_1", "");
        SwingUtilities.invokeAndWait(() -> window.set(new TableWorkbenchPanel(session, table, "\"Lab_\".\"registro_1\"",
                message -> {}, TableWorkbenchPanel.COLUMNS)));
        var data = field(window.get(), "dataTable", JTable.class);
        equal(0, data.getRowCount());
        SwingUtilities.invokeAndWait(() -> window.get().selectSection(TableWorkbenchPanel.DATA));
        await(() -> data.getRowCount() == 1);
    }

    private static void definitionAt(SqlEditorPane editor, String name) {
        editor.setCaretPosition(editor.getText().indexOf(name) + 2);
        Object key = editor.getInputMap().get(KeyStroke.getKeyStroke("F12"));
        editor.getActionMap().get(key).actionPerformed(new java.awt.event.ActionEvent(editor, 0, "F12"));
    }

    private static void verifyNavigation(Path root) throws Exception {
        var project = SqlProjectService.create(root, "Symbols");
        Path definition = Path.of("definition.sql"), query = Path.of("usage.sql");
        project.write(definition, "CREATE TABLE sales.orders (amount numeric);\n");
        project.write(query, "SELECT o.amount FROM sales.orders AS o;\n");
        var holder = new AtomicReference<SqlProjectPanel>();
        SwingUtilities.invokeAndWait(() -> holder.set(new SqlProjectPanel(project, path -> {})));
        var panel = holder.get();
        var tree = field(panel, "tree", JTree.class);
        var editor = field(panel, "editor", SqlEditorPane.class);
        await(() -> tree.getRowCount() >= 3 && !field(panel, "busy", Boolean.class));
        SwingUtilities.invokeAndWait(() -> selectTreePath(tree, query));
        await(() -> query.equals(field(panel, "current", Path.class)) && !field(panel, "busy", Boolean.class));
        SwingUtilities.invokeAndWait(() -> {
            editor.setCaretPosition(editor.getText().indexOf("amount") + 2);
            Object key = editor.getInputMap().get(KeyStroke.getKeyStroke("F12"));
            editor.getActionMap().get(key).actionPerformed(new java.awt.event.ActionEvent(editor, 0, "F12"));
        });
        await(() -> definition.equals(field(panel, "current", Path.class)) && "amount".equals(editor.getSelectedText()));
        equal("CREATE TABLE sales.orders (amount numeric);\n", project.read(definition).text());
    }
    private static void await(BooleanSupplier condition)throws Exception{long end=System.currentTimeMillis()+10_000;while(System.currentTimeMillis()<end){AtomicBoolean result=new AtomicBoolean();SwingUtilities.invokeAndWait(()->result.set(condition.getAsBoolean()));if(result.get())return;Thread.sleep(25);}throw new AssertionError("Timed out");}
    private static void selectTreePath(JTree tree,Path relative){String target=relative.toString();for(int row=0;row<tree.getRowCount();row++){TreePath path=tree.getPathForRow(row);if(path!=null&&path.toString().contains(target)){tree.setSelectionPath(path);return;}}throw new AssertionError("Project file was not listed: "+target);}
    private static Object invoke(Object target,String name,Object...args){try{Method method=Arrays.stream(target.getClass().getDeclaredMethods()).filter(item->item.getName().equals(name)&&item.getParameterCount()==args.length).findFirst().orElseThrow();method.setAccessible(true);return method.invoke(target,args);}catch(Exception error){throw new RuntimeException(error);}}
    private static <T>T field(Object target,String name,Class<T> type){try{Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);return type.cast(field.get(target));}catch(Exception error){throw new RuntimeException(error);}}
    private static void ok(SqlProjectService.GitResult result){if(!result.ok())throw new AssertionError(result.output());}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
}
