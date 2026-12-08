package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.tools.SqlProjectService;
import javax.swing.*;
import javax.swing.tree.TreePath;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

public final class SqlProjectPanelTest {
    public static void main(String[] args)throws Exception{
        FlatDarkLaf.setup();Path root=Files.createTempDirectory("adisdb-project-panel-").resolve("project");SqlProjectService service=SqlProjectService.create(root,"Proyecto oscuro");Path script=service.createSql(Path.of("consulta.sql"));ok(service.initGit());ok(service.configureIdentity("AdisDB Test","adisdb@example.invalid"));ok(service.stageAll());ok(service.commit("historial inicial"));AtomicReference<Path> opened=new AtomicReference<>(),panelRoot=new AtomicReference<>();AtomicReference<SqlProjectPanel> holder=new AtomicReference<>();SwingUtilities.invokeAndWait(()->{SqlProjectPanel panel=new SqlProjectPanel(service,opened::set);holder.set(panel);panelRoot.set(panel.root());});SqlProjectPanel panel=holder.get();equal(root.toAbsolutePath(),panelRoot.get());equal("Proyecto oscuro",panel.projectName());JTree tree=field(panel,"tree",JTree.class);await(()->tree.getRowCount()>=2);SwingUtilities.invokeAndWait(()->selectTreePath(tree,script));await(()->script.equals(field(panel,"current",Path.class)));SqlEditorPane editor=field(panel,"editor",SqlEditorPane.class);SwingUtilities.invokeAndWait(()->editor.restoreText("SELECT 'proyecto';\n"));await(()->field(panel,"dirty",Boolean.class));SwingUtilities.invokeAndWait(()->{equal(true,invoke(panel,"save"));invoke(panel,"openInQuery");});equal("SELECT 'proyecto';\n",service.read(script).text());equal(root.resolve(script),opened.get());await(()->!field(panel,"busy",Boolean.class));Path stored=Path.of("objetos","ventas","procedure","sp_cierre.sql");SwingUtilities.invokeAndWait(()->panel.importSql(stored,"CREATE PROCEDURE sp_cierre() SELECT 1;\n"));await(()->Files.exists(root.resolve(stored)));equal("CREATE PROCEDURE sp_cierre() SELECT 1;\n",service.read(stored).text());await(()->!field(panel,"busy",Boolean.class));SwingUtilities.invokeAndWait(()->invoke(panel,"loadHistory"));GitHistoryPanel history=field(panel,"history",GitHistoryPanel.class);await(()->history.historySize()>0);await(()->history.changeCount()>0);await(()->!history.patchText().isBlank());SwingUtilities.invokeAndWait(()->invoke(panel,"loadFileHistory"));await(()->!field(panel,"busy",Boolean.class));require(history.historySize()>0,"File history was not loaded");await(()->history.changeCount()>0);SwingUtilities.invokeAndWait(history::showFullFile);await(()->history.patchText().contains("consulta.sql"));equal("consulta.sql",field(panel,"filePath",JLabel.class).getText());equal("hace 2 min",GitHistoryPanel.relativeDate("2026-11-20T10:00:00-05:00",java.time.Instant.parse("2026-11-20T15:02:00Z")));equal(true,panel.canClose());
        verifyNavigation(root.resolveSibling("symbols"));
        System.out.println("SqlProjectPanelTest: OK (file history, safe query handoff and cross-file definition from F12)");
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
