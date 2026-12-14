package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.db.*;
import com.nexodb.model.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.ActionEvent;
import java.awt.datatransfer.StringSelection;
import java.awt.image.BufferedImage;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

public final class QueryGridIntegrationTest {
    public static void main(String[] args)throws Exception {
        FlatLightLaf.setup();
        com.nexodb.util.I18n.initialize("es");
        var numeric=new ResultGridActions.Filter(new ResultGridActions.Condition(ResultGridActions.Operator.GREATER,"10"),ResultGridActions.Junction.AND,new ResultGridActions.Condition(ResultGridActions.Operator.LESS_OR_EQUAL,"20"),false);
        equal(true,ResultGridActions.matches(15,numeric));equal(false,ResultGridActions.matches(25,numeric));
        var textFilter=new ResultGridActions.Filter(new ResultGridActions.Condition(ResultGridActions.Operator.STARTS_WITH,"car"),ResultGridActions.Junction.OR,new ResultGridActions.Condition(ResultGridActions.Operator.IS_NULL,null),false);
        equal(true,ResultGridActions.matches("Carol",textFilter));equal(true,ResultGridActions.matches(null,textFilter));equal(false,ResultGridActions.matches("Alice",textFilter));
        equal(List.of("PENDIENTE","EN_REVISION","O'HARE"),QueryResultPanel.enumChoices("enum('PENDIENTE','EN_REVISION','O''HARE')"));equal(List.of(),QueryResultPanel.enumChoices("varchar(20)"));
        ResultTableModel copied=new ResultTableModel();copied.setResult(new QueryResult(List.of("id","text","note"),List.of(Arrays.asList(1,"a\t\"b\n",null)),-1,0,false));
        equal("1\t\"a\t\"\"b\n\"\t(NULL)",ResultGridActions.text(copied,List.of(0),List.of(0,1,2)));
        Path driver=Path.of(System.getProperty("nexodb.test.h2Jar","build/h2-test.jar")).toAbsolutePath();
        ConnectionProfile profile=new ConnectionProfile("grid-test","Memory test",DatabaseType.H2,"",0,"mem:grid_test","sa",
                "jdbc:h2:mem:grid_test;DB_CLOSE_DELAY=-1","org.h2.Driver",driver.toString(),false);
        try(JdbcSession session=JdbcSession.open(profile,new char[0])) {
            session.execute("CREATE TABLE people(id INT PRIMARY KEY,name VARCHAR(100),note VARCHAR(100))",10);
            session.execute("INSERT INTO people VALUES(1,'Alice',NULL),(2,'Bob','one'),(3,'Carol','two')",10);
            QueryResult result=session.execute("SELECT * FROM people ORDER BY id",10);
            AtomicReference<QueryResultPanel> reference=new AtomicReference<>();AtomicBoolean busy=new AtomicBoolean();
            AtomicReference<JFrame> frame=new AtomicReference<>();
            SwingUtilities.invokeAndWait(()->{
                ResultTableModel model=new ResultTableModel();model.setResult(result);JTable table=new JTable(model);table.setRowHeight(26);table.setAutoCreateRowSorter(true);table.setCellSelectionEnabled(true);
                QueryResultPanel panel=new QueryResultPanel(session,result,model,table,"SELECT * FROM people ORDER BY id",10,busy::set,text->{},t->{});reference.set(panel);
                try{Field confirm=QueryResultPanel.class.getDeclaredField("confirm");confirm.setAccessible(true);confirm.set(panel,(java.util.function.BiPredicate<String,String>)(title,text)->true);}catch(Exception error){throw new RuntimeException(error);}
                JFrame window=new JFrame();frame.set(window);window.setContentPane(panel);window.setSize(1100,420);window.setVisible(true);window.validate();
                Rectangle cell=table.getCellRect(0,1,true);table.dispatchEvent(new MouseEvent(table,MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,cell.x+12,cell.y+12,2,false,MouseEvent.BUTTON1));
                equal(false,table.isEditing());table.changeSelection(0,1,false,false);Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection("No debe pegar"),null);table.getActionMap().get("paste-grid").actionPerformed(new ActionEvent(table,ActionEvent.ACTION_PERFORMED,"paste"));equal("Alice",model.getValueAt(0,1));
                button(panel,"query-edit").doClick();equal(4,model.getRowCount());equal(true,model.isAppendRow(3));equal(true,button(panel,"query-add-row").isEnabled());table.dispatchEvent(new MouseEvent(table,MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,cell.x+12,cell.y+12,2,false,MouseEvent.BUTTON1));
                equal(true,table.isEditing());equal(true,button(panel,"query-edit").isSelected());JTextField activeEditor=(JTextField)table.getEditorComponent();equal(0,activeEditor.getSelectionStart());equal(activeEditor.getText().length(),activeEditor.getSelectionEnd());activeEditor.setText("Alice changed");table.getCellEditor().stopCellEditing();
                table.changeSelection(1,1,false,false);table.getActionMap().get("grid-first-column").actionPerformed(new ActionEvent(table,ActionEvent.ACTION_PERFORMED,"home"));equal(0,table.getSelectedColumn());equal(1,table.getSelectedRow());table.getActionMap().get("grid-last-column").actionPerformed(new ActionEvent(table,ActionEvent.ACTION_PERFORMED,"end"));equal(2,table.getSelectedColumn());equal(1,table.getSelectedRow());
                equal(1,model.changeCount());equal(1,model.changes().get(0).values().size());
                table.changeSelection(0,2,false,false);Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection("Nota pegada"),null);table.getActionMap().get("paste-grid").actionPerformed(new ActionEvent(table,ActionEvent.ACTION_PERFORMED,"paste"));equal("Nota pegada",model.getValueAt(0,2));equal(2,model.changeCount());
                equal("texto exacto",ResultGridActions.clipboardCell("texto exacto"));equal("",ResultGridActions.clipboardCell(null));equal("paste-grid",table.getInputMap().get(KeyStroke.getKeyStroke("control V")));
                snapshot(panel,"query-grid-light.png");
            });
            QueryResultPanel panel=reference.get();
            equal("Alice",session.execute("SELECT name FROM people WHERE id=1",10).rows().get(0).get(0));
            SwingUtilities.invokeAndWait(()->button(panel,"query-discard").doClick());
            SwingUtilities.invokeAndWait(()->{
                ResultTableModel model=field(panel,"model",ResultTableModel.class);JTable table=field(panel,"table",JTable.class);
                table.changeSelection(0,2,false,false);model.setValueAt("Guardado al cambiar de fila",0,1);table.changeSelection(1,2,false,false);equal(1,table.getSelectedRow());equal(2,table.getSelectedColumn());
            });await(()->!busy.get());
            SwingUtilities.invokeAndWait(()->{JTable table=field(panel,"table",JTable.class);equal(1,table.getSelectedRow());equal(2,table.getSelectedColumn());});
            equal("Guardado al cambiar de fila",session.execute("SELECT name FROM people WHERE id=1",10).rows().get(0).get(0));
            SwingUtilities.invokeAndWait(()->{
                ResultTableModel model=field(panel,"model",ResultTableModel.class);JTable table=field(panel,"table",JTable.class);
                model.setValueAt("Edited",1,1);button(panel,"query-save").doClick();
            });await(()->!busy.get());
            equal("Edited",session.execute("SELECT name FROM people WHERE id=2",10).rows().get(0).get(0));
            SwingUtilities.invokeAndWait(()->{
                var actions=field(panel,"grid",ResultGridActions.class);JPopupMenu menu=invoke(actions,"menu",new Class[]{boolean.class},false);menuItem(menu,"Insertar nueva fila").doClick();
                JTable table=field(panel,"table",JTable.class);ResultTableModel model=field(panel,"model",ResultTableModel.class);
                equal(true,table.isEditing());((JTextField)table.getEditorComponent()).setText("4");table.getCellEditor().stopCellEditing();model.setValueAt("Delta",3,1);
                menuItem(invoke(actions,"menu",new Class[]{boolean.class},false),"Guardar cambios").doClick();
            });await(()->!busy.get());equal(4,session.execute("SELECT * FROM people",10).rows().size());
            SwingUtilities.invokeAndWait(()->{
                JTable rows=find(panel,"query-row-selector",JTable.class);rows.setValueAt(true,3,0);var actions=field(panel,"grid",ResultGridActions.class);
                menuItem(invoke(actions,"menu",new Class[]{boolean.class},false),"Eliminar filas seleccionadas").doClick();equal(true,field(panel,"model",ResultTableModel.class).isDeleted(3));
            });equal(4,session.execute("SELECT * FROM people",10).rows().size());
            SwingUtilities.invokeAndWait(()->{menuItem(invoke(field(panel,"grid",ResultGridActions.class),"menu",new Class[]{boolean.class},false),"Guardar cambios").doClick();});
            await(()->!busy.get());equal(3,session.execute("SELECT * FROM people",10).rows().size());
            SwingUtilities.invokeAndWait(()->{
                JTable table=field(panel,"table",JTable.class);ResultTableModel model=field(panel,"model",ResultTableModel.class);
                JTextField filter=field(panel,"filter",JTextField.class);filter.setText("Carol");equal(2,table.getRowCount());
                JTable rows=find(panel,"query-row-selector",JTable.class);rows.setValueAt(true,0,0);
                for(int column=0;column<table.getColumnCount();column++)equal(true,table.isCellSelected(0,column));
                snapshot(panel,"query-grid-checked-row.png");
                ResultGridActions actions=field(panel,"grid",ResultGridActions.class);equal(List.of(2),actions.selectedRows());
                JPopupMenu compact=invoke(actions,"columnFilterMenu",new Class[]{int.class},1);equal("Carol",find(compact,"column-filter-search",JTextField.class).getText());equal(true,find(compact,"column-filter-values",JList.class).getModel().getSize()>0);
                menuItem(compact,"Orden descendente").doClick();equal(SortOrder.DESCENDING,table.getRowSorter().getSortKeys().get(0).getSortOrder());equal(1,table.getRowSorter().getSortKeys().get(0).getColumn());
                JPopupMenu sorted=invoke(actions,"columnFilterMenu",new Class[]{int.class},1);equal(true,menuItem(sorted,"Orden descendente").isSelected());menuItem(sorted,"Quitar ordenación").doClick();equal(List.of(),table.getRowSorter().getSortKeys());
                filter.setText("");table.getRowSorter().toggleSortOrder(0);table.getRowSorter().toggleSortOrder(0);
                equal(List.of(2),actions.selectedRows());equal("Carol\ttwo",ResultGridActions.text(model,actions.selectedRows(),List.of(1,2)));
                // Reordered display columns still map NULL to the correct database column.
                table.moveColumn(2,0);table.changeSelection(0,0,false,false);button(panel,"query-null").doClick();
                equal(null,model.getValueAt(2,2));equal(1,model.changeCount());equal("Guardado al cambiar de fila",model.getValueAt(0,1));
                button(panel,"query-discard").doClick();equal("two",model.getValueAt(2,2));
                // Header click selects the entire column without changing sort order.
                List<? extends RowSorter.SortKey> order=table.getRowSorter().getSortKeys();
                table.getTableHeader().dispatchEvent(new MouseEvent(table.getTableHeader(),MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,10,10,1,false,MouseEvent.BUTTON1));
                equal(4,table.getSelectedRowCount());equal(1,table.getSelectedColumnCount());equal(order,table.getRowSorter().getSortKeys());
                Rectangle heading=table.getTableHeader().getHeaderRect(0);Component rendered=table.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(table,table.getColumnName(0),false,false,-1,0);if(!(rendered instanceof JLabel header)||header.getIcon()==null||header.getIcon().getIconWidth()<30||header.getHorizontalTextPosition()!=SwingConstants.LEFT)throw new AssertionError("Sort and filter icons must stay together at the right");
                int sortedModel=table.convertColumnIndexToModel(0);table.getTableHeader().dispatchEvent(new MouseEvent(table.getTableHeader(),MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,heading.x+heading.width-30,heading.y+10,1,false,MouseEvent.BUTTON1));equal(sortedModel,table.getRowSorter().getSortKeys().get(0).getColumn());equal(SortOrder.ASCENDING,table.getRowSorter().getSortKeys().get(0).getSortOrder());
                table.getTableHeader().dispatchEvent(new MouseEvent(table.getTableHeader(),MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,heading.x+heading.width-5,heading.y+10,1,false,MouseEvent.BUTTON1));
                equal(true,MenuSelectionManager.defaultManager().getSelectedPath().length>0);MenuSelectionManager.defaultManager().clearSelectedPath();
                table.getRowSorter().setSortKeys(order);
                table.changeSelection(0,0,false,false);
                JPopupMenu menu=invoke(actions,"menu",new Class[]{boolean.class},false);
                equal(true,menuItem(menu,"Insertar nueva fila").isEnabled());equal(true,menuItem(menu,"Eliminar filas seleccionadas").isEnabled());equal(false,menuItem(menu,"Guardar cambios").isEnabled());
                snapshot(menuImage(menu),"query-grid-menu.png");
                for(Component item:menu.getComponents())if(item instanceof JMenuItem entry&&entry.getText().equals("Filtrar por este valor"))entry.doClick();
                equal(2,table.getRowCount());equal("two",table.getValueAt(0,0));
                AtomicReference<String> structureColumn=new AtomicReference<>();panel.setColumnEditor((origin,target,column,delete)->{equal(session,origin);equal("PEOPLE",target.table().name());equal(true,delete);structureColumn.set(column);});
                JPopupMenu structure=invoke(actions,"menu",new Class[]{boolean.class},true);
                for(Component item:structure.getComponents())if(item instanceof JMenuItem entry&&entry.getText().equals("Eliminar columna de la tabla…"))entry.doClick();
                equal("NOTE",structureColumn.get());
                UiLanguage.change("en",panel);equal("Save",button(panel,"query-save").getText());equal("NAME",model.getColumnName(1));
                if(field(panel,"count",JLabel.class).getText().contains("%s"))throw new AssertionError("Unformatted result count");
                FlatDarkLaf.setup();SwingUtilities.updateComponentTreeUI(frame.get());frame.get().validate();snapshot(panel,"query-grid-dark.png");
            });
            SwingUtilities.invokeAndWait(frame.get()::dispose);
            com.nexodb.util.I18n.initialize("es");
            reloadCurrentResult(session);
            reloadKeepsEditMode(session);
            completion(session);
            joinTargetSelector(session);
            rejectChangedTransaction(session);
            keepPositionAndOpenWindow(session);
        }
        System.out.println("QueryGridIntegrationTest: OK (reload retains edit mode, pending changes, session and key changes, auto-save, filters and completion)");
    }

    private static void keepPositionAndOpenWindow(JdbcSession session) throws Exception {
        session.execute("CREATE TABLE grid_position(id INT PRIMARY KEY,price INT,note VARCHAR(30))",100);
        session.execute("INSERT INTO grid_position SELECT X,1000+X*10,CASE WHEN MOD(X,2)=0 THEN 'visible' ELSE 'hidden' END FROM SYSTEM_RANGE(1,70)",100);
        String sql="SELECT * FROM grid_position ORDER BY id";
        QueryResult result=session.executeEditable(sql,100);
        var reference=new AtomicReference<QueryResultPanel>();
        var frame=new AtomicReference<JFrame>();
        var busy=new AtomicBoolean();
        var position=new AtomicReference<Point>();
        var editedIndex=new AtomicInteger();
        var detached=new AtomicReference<JDialog>();
        try {
            SwingUtilities.invokeAndWait(()->{
                var model=new ResultTableModel();model.setResult(result);
                JTable table=new JTable(model);table.setAutoCreateRowSorter(true);table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);table.setCellSelectionEnabled(true);
                var panel=new QueryResultPanel(session,result,model,table,sql,100,saving->{
                    busy.set(saving);
                    reference.get().setAvailable(session,saving);
                },text->{},grid->{});
                reference.set(panel);
                try{Field confirm=QueryResultPanel.class.getDeclaredField("confirm");confirm.setAccessible(true);confirm.set(panel,(java.util.function.BiPredicate<String,String>)(title,text)->true);}catch(Exception error){throw new AssertionError(error);}
                JFrame window=new JFrame();frame.set(window);window.setContentPane(panel);window.setSize(900,410);window.setVisible(true);
                for(var column:Collections.list(table.getColumnModel().getColumns()))column.setPreferredWidth(420);
                window.validate();
                table.getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(1,SortOrder.DESCENDING)));
                button(panel,"query-edit").doClick();
                int row=table.convertRowIndexToView(35);
                editedIndex.set(row);
                table.changeSelection(row,1,false,false);
                model.setValueAt(9999,35,1);
                table.changeSelection(row+1,2,false,false);
                position.set(field(panel,"scroll",JScrollPane.class).getViewport().getViewPosition());
                if(position.get().x<=0||position.get().y<=0)throw new AssertionError("The test must scroll on both axes");
            });
            var panel=reference.get();
            await(()->!busy.get()&&!panel.hasChanges());
            SwingUtilities.invokeAndWait(()->{
                JTable table=field(panel,"table",JTable.class);
                equal(editedIndex.get(),table.convertRowIndexToView(35));
                equal(editedIndex.get()+1,table.getSelectedRow());equal(2,table.getSelectedColumn());
                equal(position.get(),field(panel,"scroll",JScrollPane.class).getViewport().getViewPosition());
                var model=field(panel,"model",ResultTableModel.class);
                table.changeSelection(editedIndex.get(),2,false,false);
                model.setValueAt(1001,35,1);
                position.set(field(panel,"scroll",JScrollPane.class).getViewport().getViewPosition());
                button(panel,"query-save").doClick();
            });
            await(()->!busy.get()&&!panel.hasChanges());
            equal(1001,session.execute("SELECT price FROM grid_position WHERE id=36",1).rows().get(0).get(0));
            SwingUtilities.invokeAndWait(()->{
                JTable table=field(panel,"table",JTable.class);
                equal(editedIndex.get(),table.convertRowIndexToView(35));equal(editedIndex.get(),table.getSelectedRow());equal(2,table.getSelectedColumn());
                equal(position.get(),field(panel,"scroll",JScrollPane.class).getViewport().getViewPosition());
                field(panel,"filter",JTextField.class).setText("visible");
                table.moveColumn(2,0);
                button(panel,"query-result-window").doClick();
                for(Window window:frame.get().getOwnedWindows())if(window instanceof JDialog dialog&&"query-result-window-dialog".equals(dialog.getName()))detached.set(dialog);
                var dialog=detached.get();
                equal(false,dialog.isModal());
                JTable viewer=find(dialog,"result-window-grid",JTable.class);
                equal(35,viewer.getRowCount());equal("NOTE",viewer.getColumnName(0));
                equal(table.getValueAt(0,2),viewer.getValueAt(0,2));equal(false,viewer.isCellEditable(0,0));
                equal(true,table.isShowing());
            });
        } finally {
            SwingUtilities.invokeAndWait(()->{
                if(detached.get()!=null)detached.get().dispose();
                if(reference.get()!=null)reference.get().disposePanel();
                if(frame.get()!=null)frame.get().dispose();
            });
        }
        System.out.println("Query grid position and result window: OK (sorted updates, both scroll axes, visible rows, no edit or query replay)");
    }
    private static void rejectChangedTransaction(JdbcSession session) throws Exception {
        String sql = "SELECT id, name FROM people WHERE id=2";
        QueryResult result = session.execute(sql, 10);
        var busy = new AtomicBoolean();
        var panelRef = new AtomicReference<QueryResultPanel>();
        var connection = session.connection();
        try {
            SwingUtilities.invokeAndWait(() -> {
                var model = new ResultTableModel();
                model.setResult(result);
                var panel = new QueryResultPanel(session, result, model, new JTable(model), sql, 10,
                        busy::set, text -> {}, table -> {});
                panelRef.set(panel);
                try {
                    Field confirm = QueryResultPanel.class.getDeclaredField("confirm");
                    confirm.setAccessible(true);
                    confirm.set(panel, (java.util.function.BiPredicate<String, String>) (title, text) -> {
                        if (title.equals("Guardar cambios en la base")) {
                            try { connection.setAutoCommit(false); }
                            catch (java.sql.SQLException error) { throw new AssertionError(error); }
                        }
                        return true;
                    });
                } catch (Exception error) { throw new AssertionError(error); }
                button(panel, "query-edit").doClick();
                model.setValueAt("draft stays", 0, 1);
                button(panel, "query-save").doClick();
            });
            await(() -> !busy.get());
            SwingUtilities.invokeAndWait(() -> {
                var panel = panelRef.get();
                equal(false, button(panel, "query-edit").isSelected());
                equal(1, field(panel, "model", ResultTableModel.class).changeCount());
                if (!field(panel, "status", JLabel.class).getText().contains("transacción")) {
                    throw new AssertionError("The blocked save did not explain the transaction change");
                }
                panel.disposePanel();
            });
            equal(result.rows().get(0).get(1), session.execute(sql, 10).rows().get(0).get(1));
        } finally {
            if (!connection.getAutoCommit()) { connection.rollback(); connection.setAutoCommit(true); }
        }
    }

    private static void reloadCurrentResult(JdbcSession session)throws Exception{
        String sql="SELECT COUNT(*) AS total FROM people";QueryResult initial=session.executeEditable(sql,10);int before=((Number)initial.rows().get(0).get(0)).intValue();
        AtomicBoolean busy=new AtomicBoolean();AtomicReference<QueryResultPanel> panelRef=new AtomicReference<>();AtomicReference<JFrame> windowRef=new AtomicReference<>();
        SwingUtilities.invokeAndWait(()->{ResultTableModel model=new ResultTableModel();model.setResult(initial);JTable table=new JTable(model);QueryResultPanel panel=new QueryResultPanel(session,initial,model,table,sql,10,busy::set,text->{},grid->{});panelRef.set(panel);JFrame window=new JFrame();windowRef.set(window);window.setContentPane(panel);window.setSize(700,320);window.setVisible(true);equal(true,button(panel,"query-reload").isEnabled());});
        session.execute("INSERT INTO people(id,name,note) VALUES(99,'Reloaded',NULL)",1);
        SwingUtilities.invokeAndWait(()->button(panelRef.get(),"query-reload").doClick());await(()->field(panelRef.get(),"reloadWorker",SwingWorker.class)==null);
        SwingUtilities.invokeAndWait(()->{ResultTableModel model=field(panelRef.get(),"model",ResultTableModel.class);equal(before+1,((Number)model.getValueAt(0,0)).intValue());equal(1,model.getColumnCount());windowRef.get().dispose();});
        session.execute("DELETE FROM people WHERE id=99",1);
    }

    private static void reloadKeepsEditMode(JdbcSession session) throws Exception {
        session.execute("CREATE TABLE reload_people(id INT PRIMARY KEY, name VARCHAR(50))", 10);
        session.execute("INSERT INTO reload_people VALUES(1,'North'),(2,'South'),(3,'West')", 10);
        String sql = "SELECT * FROM reload_people ORDER BY id";
        QueryResult initial = session.executeEditable(sql, 2);
        ResultTableModel model = new ResultTableModel();
        AtomicBoolean busy = new AtomicBoolean();
        AtomicInteger approvals = new AtomicInteger();
        AtomicReference<QueryResultPanel> panelRef = new AtomicReference<>();
        JFrame[] window = {null};
        try {
            SwingUtilities.invokeAndWait(() -> {
                model.setResult(initial);
                QueryResultPanel panel = new QueryResultPanel(session, initial, model, new JTable(model), sql, 2,
                        busy::set, message -> {}, table -> {});
                panelRef.set(panel);
                try {
                    Field confirm = QueryResultPanel.class.getDeclaredField("confirm");
                    confirm.setAccessible(true);
                    confirm.set(panel, (java.util.function.BiPredicate<String,String>) (title, message) -> {
                        if (title.equals("Habilitar edición de datos")) approvals.incrementAndGet();
                        return true;
                    });
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
                window[0] = new JFrame();
                window[0].setContentPane(panel);
                window[0].setSize(1000, 370);
                window[0].setVisible(true);
                button(panel, "query-edit").doClick();
            });
            QueryResultPanel panel = panelRef.get();
            session.execute("UPDATE reload_people SET name='North revised' WHERE id=1", 1);
            SwingUtilities.invokeAndWait(() -> button(panel, "query-reload").doClick());
            await(() -> field(panel, "reloadWorker", SwingWorker.class) == null);
            SwingUtilities.invokeAndWait(() -> {
                equal("North revised", model.getValueAt(0, 1));
                equal(true, button(panel, "query-edit").isSelected());
                equal(true, model.isCellEditable(0, 1));
                equal(true, model.isAppendRow(2));
                equal(1, field(panel, "mode", JComboBox.class).getSelectedIndex());
                equal(1, approvals.get());
                model.setValueAt("Draft kept", 0, 1);

                javax.swing.Timer answer = new javax.swing.Timer(25, event -> {
                    for (Window owned : window[0].getOwnedWindows()) {
                        if (!(owned instanceof JDialog dialog) || !dialog.isShowing()
                                || !dialog.getTitle().equals("Cambios pendientes")) continue;
                        JOptionPane pane = findPane(dialog);
                        if (pane != null) pane.setValue(JOptionPane.NO_OPTION);
                    }
                });
                answer.start();
                try { button(panel, "query-reload").doClick(); }
                finally { answer.stop(); }
                equal("Draft kept", model.getValueAt(0, 1));
                equal(true, panel.hasChanges());
                equal(true, button(panel, "query-edit").isSelected());
                acceptConfirmation();
                button(panel, "query-reload").doClick();
            });
            await(() -> field(panel, "reloadWorker", SwingWorker.class) == null);
            SwingUtilities.invokeAndWait(() -> {
                equal("North revised", model.getValueAt(0, 1));
                equal(false, panel.hasChanges());
                equal(true, button(panel, "query-edit").isSelected());
                equal(1, approvals.get());
                model.setValueAt("North saved after reload", 0, 1);
                button(panel, "query-save").doClick();
            });
            await(() -> !busy.get() && !panel.hasChanges());
            equal("North saved after reload", session.execute("SELECT name FROM reload_people WHERE id=1", 1)
                    .rows().get(0).get(0));
            SwingUtilities.invokeAndWait(() -> field(panel, "filter", JTextField.class).setText("North"));
            await(() -> !busy.get() && model.dataRowCount() == 1);
            SwingUtilities.invokeAndWait(() -> button(panel, "query-edit").doClick());
            session.execute("UPDATE reload_people SET name='North refreshed' WHERE id=1", 1);
            var report = new java.util.concurrent.CompletableFuture<QueryResult>();
            SwingUtilities.invokeAndWait(() -> panel.reloadForReport((result, error) -> {
                if (error == null) report.complete(result);
                else report.completeExceptionally(error);
            }));
            equal("North refreshed", report.get(10, TimeUnit.SECONDS).rows().get(0).get(1));
            SwingUtilities.invokeAndWait(() -> {
                equal(1, model.dataRowCount());
                equal(true, model.isCellEditable(0, 1));
                equal(2, approvals.get());
            });

            session.connection().setAutoCommit(false);
            SwingUtilities.invokeAndWait(() -> button(panel, "query-reload").doClick());
            await(() -> field(panel, "reloadWorker", SwingWorker.class) == null);
            SwingUtilities.invokeAndWait(() -> {
                equal(false, button(panel, "query-edit").isSelected());
                equal(false, model.isCellEditable(0, 1));
                equal(2, approvals.get());
            });
            session.connection().setAutoCommit(true);
            SwingUtilities.invokeAndWait(() -> button(panel, "query-edit").doClick());
            session.execute("ALTER TABLE reload_people DROP PRIMARY KEY", 1);
            SwingUtilities.invokeAndWait(() -> button(panel, "query-reload").doClick());
            await(() -> field(panel, "reloadWorker", SwingWorker.class) == null);
            SwingUtilities.invokeAndWait(() -> {
                equal(false, button(panel, "query-edit").isSelected());
                equal(false, model.isCellEditable(0, 1));
                equal(3, approvals.get());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> { if (window[0] != null) window[0].dispose(); });
            session.connection().setAutoCommit(true);
        }
    }
    private static void joinTargetSelector(JdbcSession session)throws Exception {
        session.execute("CREATE TABLE join_companies(id INT PRIMARY KEY,name VARCHAR(50)); CREATE TABLE join_docs(id INT PRIMARY KEY,company_id INT,status VARCHAR(30)); INSERT INTO join_companies VALUES(1,'Acme'); INSERT INTO join_docs VALUES(10,1,'draft')",100);
        QueryResult result=session.execute("SELECT c.id company_id,c.name,d.id document_id,d.status FROM join_companies c JOIN join_docs d ON d.company_id=c.id",100);
        SwingUtilities.invokeAndWait(()->{
            ResultTableModel model=new ResultTableModel();model.setResult(result);JTable table=new JTable(model);
            QueryResultPanel panel=new QueryResultPanel(session,result,model,table,"SELECT c.id company_id,c.name,d.id document_id,d.status FROM join_companies c JOIN join_docs d ON d.company_id=c.id",100,value->{},text->{},grid->{});
            try{Field confirm=QueryResultPanel.class.getDeclaredField("confirm");confirm.setAccessible(true);confirm.set(panel,(java.util.function.BiPredicate<String,String>)(title,text)->true);}catch(Exception error){throw new RuntimeException(error);}
            JComboBox<?> mode=field(panel,"mode",JComboBox.class);equal(3,mode.getItemCount());mode.setSelectedIndex(2);
            QueryEditSupport.Target target=field(panel,"target",QueryEditSupport.Target.class);equal("JOIN_DOCS",target.table().name().toUpperCase(Locale.ROOT));
            equal(false,model.isCellEditable(0,1));equal(true,model.isCellEditable(0,2));equal(true,model.isCellEditable(0,3));
        });
    }
    private static void completion(JdbcSession session)throws Exception {
        SqlColumnCompletion provider=new SqlColumnCompletion(session);
        equal(List.of("ID","NAME","NOTE"),provider.columns("SELECT p. FROM people p","p","",List.of("PEOPLE")));
        equal(List.of("ID","NAME","NOTE"),provider.columns("UPDATE people SET na","","",List.of()));
        equal(List.of("ID","NAME","NOTE"),provider.columns("SELECT * FROM people WHERE na","","",List.of()));
        equal(List.of(),provider.columns("SELECT p. FROM people p","other","",List.of()));
        equal(false,SqlColumnCompletion.inCode("SELECT 'unfinished"));equal(false,SqlColumnCompletion.inCode("SELECT -- comment"));
        equal(true,SqlColumnCompletion.inCode("SELECT 'finished' WHERE "));
        CompletionStartupWindowTest.verify(session);
    }

    private static AbstractButton button(Container root,String name){return find(root,name,AbstractButton.class);}
    private static void acceptConfirmation(){javax.swing.Timer timer=new javax.swing.Timer(30,null);timer.addActionListener(event->{for(Window window:Window.getWindows())if(window.isShowing()&&window instanceof JDialog){JOptionPane pane=findPane(window);if(pane!=null){pane.setValue(JOptionPane.YES_OPTION);timer.stop();return;}}});timer.start();}
    private static JOptionPane findPane(Component root){if(root instanceof JOptionPane pane)return pane;if(root instanceof Container c)for(Component child:c.getComponents()){JOptionPane pane=findPane(child);if(pane!=null)return pane;}return null;}
    private static JMenuItem menuItem(JPopupMenu root,String text){for(Component component:root.getComponents())if(component instanceof JMenuItem item&&text.equals(item.getText()))return item;throw new AssertionError("Missing menu action: "+text);}
    private static Component menuImage(JPopupMenu menu){menu.setSize(menu.getPreferredSize());menu.doLayout();return menu;}
    private static <T extends Component>T find(Component root,String name,Class<T> type){if(name.equals(root.getName())&&type.isInstance(root))return type.cast(root);if(root instanceof Container c)for(Component child:c.getComponents()){T found=find(child,name,type);if(found!=null)return found;}return null;}
    private static <T>T field(Object target,String name,Class<T> type){try{Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);return type.cast(field.get(target));}catch(Exception error){throw new RuntimeException(error);}}
    @SuppressWarnings("unchecked") private static <T>T invoke(Object target,String name,Class<?>[] types,Object... args){try{Method method=target.getClass().getDeclaredMethod(name,types);method.setAccessible(true);return (T)method.invoke(target,args);}catch(Exception error){throw new RuntimeException(error);}}
    private static void await(BooleanSupplier condition)throws Exception {AtomicBoolean value=new AtomicBoolean();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(System.nanoTime()<end){SwingUtilities.invokeAndWait(()->value.set(condition.getAsBoolean()));if(value.get())return;Thread.sleep(20);}throw new AssertionError("UI operation timed out");}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
    private static void snapshot(Component component,String name){try{BufferedImage image=new BufferedImage(component.getWidth(),component.getHeight(),BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();component.paint(g);g.dispose();Path path=Path.of("build/previews");Files.createDirectories(path);javax.imageio.ImageIO.write(image,"png",path.resolve(name).toFile());}catch(Exception error){throw new RuntimeException(error);}}
}
