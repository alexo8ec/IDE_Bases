package com.nexodb.ui;

import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.*;
import com.nexodb.model.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public final class DiagramCardSizingTest {
    public static void main(String[] args)throws Exception{
        FlatLightLaf.setup();var profile=new ConnectionProfile("sizing","Diagram test",DatabaseType.H2,"",0,"mem:sizing","sa","jdbc:h2:mem:sizing","org.h2.Driver",Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(),false);
        try(JdbcSession session=JdbcSession.open(profile,new char[0])){
            session.execute("CREATE TABLE parent(id INT PRIMARY KEY)",10);session.execute("CREATE TABLE child(id INT PRIMARY KEY,parent_id INT,FOREIGN KEY(parent_id) REFERENCES parent(id))",10);session.execute("INSERT INTO parent VALUES(1)",10);session.execute("INSERT INTO child VALUES(2,1)",10);
            AtomicReference<VisualDatabasePanel> ref=new AtomicReference<>();JFrame frame=edt(()->{JFrame f=new JFrame("Diagram sizing test");var panel=new VisualDatabasePanel(session,"PUBLIC",true,s->{},i->{});ref.set(panel);f.add(panel);f.setSize(1250,850);f.setVisible(true);return f;});
            try{
                VisualDatabasePanel panel=ref.get();await(()->field(panel,"names",DefaultListModel.class).size()==2);
                SwingUtilities.invokeAndWait(()->invoke(panel,"addTable","CHILD"));
                JComponent card=edt(()->(JComponent)field(panel,"cards",Map.class).get("CHILD"));
                await(() -> field(panel, "foreignKeys", Map.class).size() == 1);
                SwingUtilities.invokeAndWait(() -> followReference(panel, card));
                SwingUtilities.invokeAndWait(() -> {
                    JComponent parent = (JComponent) field(panel, "cards", Map.class).get("PARENT");
                    equal("ID", field(parent, "columns", JList.class).getSelectedValue());
                    equal(2, field(panel, "cards", Map.class).size());
                });
                SwingUtilities.invokeAndWait(()->{
                    verifyLayoutHistory(panel, card);
                    int width=card.getWidth(),height=card.getHeight();resize(card,new Point(width-2,height-2),new Point(width+198,height+178));equal(width+200,card.getWidth());equal(height+180,card.getHeight());
                    resize(card,new Point(card.getWidth()-2,card.getHeight()-2),new Point(-10000,-10000));equal(190,card.getWidth());equal(85,card.getHeight());
                    resize(card,new Point(card.getWidth()-2,card.getHeight()-2),new Point(450,500));frame.validate();
                    invoke(card,"setTint",Color.MAGENTA);Properties state=(Properties)invoke(panel,"layoutState");Rectangle bounds=card.getBounds();equal(""+bounds.width,state.getProperty("0.width"));equal(""+bounds.height,state.getProperty("0.height"));equal("ff00ff",state.getProperty("0.color"));invoke(panel,"restoreLayout",state);equal(bounds,((JComponent)field(panel,"cards",Map.class).get("CHILD")).getBounds());equal(Color.MAGENTA,field(field(panel,"cards",Map.class).get("CHILD"),"tint",Color.class));
                    equal(false, panel.getActionMap().get("undo-diagram-layout").isEnabled());
                });
                JComponent replacement=edt(()->(JComponent)field(panel,"cards",Map.class).get("CHILD"));Rectangle before=edt(replacement::getBounds);session.execute("ALTER TABLE child ADD refreshed VARCHAR(20)",10);SwingUtilities.invokeAndWait(()->invoke(panel,"load"));await(()->Boolean.TRUE.equals(invoke(replacement,"hasColumn","REFRESHED")));equal(replacement,edt(()->(JComponent)field(panel,"cards",Map.class).get("CHILD")));equal(before,edt(()->((JComponent)field(panel,"cards",Map.class).get("CHILD")).getBounds()));equal(Color.MAGENTA,edt(()->field(field(panel,"cards",Map.class).get("CHILD"),"tint",Color.class)));
                await(() -> field(panel, "relationshipWorker", SwingWorker.class) == null);
                SwingUtilities.invokeAndWait(() -> verifyRefreshedColumns(panel, replacement));
                SwingUtilities.invokeAndWait(() -> {
                    Properties saved = (Properties) invoke(panel, "layoutState");
                    Properties invalid = new Properties();
                    invalid.putAll(saved);
                    invalid.setProperty("1.x", "malformado");
                    try {
                        invoke(panel, "restoreLayout", invalid);
                        throw new AssertionError("Malformed file was accepted");
                    } catch (RuntimeException rejected) {
                        if (!(rejected.getCause() instanceof InvocationTargetException invocation)
                                || !(invocation.getCause() instanceof NumberFormatException)) throw rejected;
                    }
                    equal(replacement, field(panel, "cards", Map.class).get("CHILD"));
                    equal(saved, invoke(panel, "layoutState"));
                    int generation = field(panel, "relationshipLoadGeneration", Integer.class);
                    saved.setProperty("0.y", "30100");
                    invoke(panel, "restoreLayout", saved);
                    equal(generation + 1, field(panel, "relationshipLoadGeneration", Integer.class));
                    equal(30100, ((JComponent) field(panel, "cards", Map.class).get("CHILD")).getY());
                });
                await(() -> field(panel, "foreignKeys", Map.class).size() == 1);
                SwingUtilities.invokeAndWait(() -> {
                    JList<?> tables = field(panel, "tables", JList.class);
                    tables.setSelectedValue("CHILD", true);
                    tables.getActionMap().get("show-tables").actionPerformed(new ActionEvent(tables, 0, "show"));
                });
                SwingUtilities.invokeAndWait(() -> {
                    JScrollPane canvasScroll = field(panel, "canvasScroll", JScrollPane.class);
                    JComponent focused = (JComponent) field(panel, "cards", Map.class).get("CHILD");
                    equal(30100, focused.getY());
                    equal(2, field(panel, "cards", Map.class).size());
                    if (!canvasScroll.getViewport().getViewRect().intersects(focused.getBounds())) {
                        throw new AssertionError("Enter did not reveal the card");
                    }
                });
                SwingUtilities.invokeAndWait(()->{JComponent parent=(JComponent)field(panel,"cards",Map.class).get("PARENT");JButton close=close(parent);if(close==null)throw new AssertionError("Missing corner close button");close.doClick();equal(false,field(panel,"cards",Map.class).containsKey("PARENT"));});
                equal(1,session.execute("SELECT * FROM parent",10).rows().size());equal(1,session.execute("SELECT * FROM child",10).rows().size());
            }finally{SwingUtilities.invokeAndWait(frame::dispose);}
        }
        System.out.println("DiagramCardSizingTest: OK (card movement and resizing, undo/redo, keyboard navigation to off-canvas FK, live column type and relationship position)");System.exit(0);
    }
    private static void followReference(VisualDatabasePanel panel, JComponent child) {
        equal(1, field(panel, "cards", Map.class).size());
        JList<?> columns = field(child, "columns", JList.class);
        columns.setSelectedValue("PARENT_ID", true);
        var stroke = KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK);
        var action = columns.getActionMap().get(columns.getInputMap(JComponent.WHEN_FOCUSED).get(stroke));
        action.actionPerformed(new ActionEvent(columns, ActionEvent.ACTION_PERFORMED, "reference"));
        var manager = MenuSelectionManager.defaultManager();
        try {
            var popup = (JPopupMenu) manager.getSelectedPath()[0];
            var relations = (JMenu) Arrays.stream(popup.getComponents())
                    .filter(item -> item instanceof JMenu menu && menu.getText().equals("Relaciones de esta tabla"))
                    .findFirst().orElseThrow();
            var relationship = (JMenu) relations.getItem(0);
            var follow = Arrays.stream(relationship.getMenuComponents())
                    .filter(item -> item instanceof JMenuItem actionItem
                            && actionItem.getText().equals("Mostrar tabla referenciada"))
                    .map(JMenuItem.class::cast).findFirst().orElseThrow();
            follow.doClick(0);
        } finally {
            manager.clearSelectedPath();
        }
    }

    private static void verifyLayoutHistory(VisualDatabasePanel panel, JComponent card) {
        Action undo = panel.getActionMap().get("undo-diagram-layout");
        Action redo = panel.getActionMap().get("redo-diagram-layout");
        ActionEvent event = new ActionEvent(card, ActionEvent.ACTION_PERFORMED, "layout");
        Rectangle original = card.getBounds();
        Color color = field(card, "tint", Color.class);
        equal(false, undo.isEnabled());
        equal(false, redo.isEnabled());

        JList<?> columns = field(card, "columns", JList.class);
        var moveRight = KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_DOWN_MASK);
        Object move = columns.getInputMap(JComponent.WHEN_FOCUSED).get(moveRight);
        columns.getActionMap().get(move).actionPerformed(event);
        Rectangle moved = card.getBounds();
        equal(original.x + 16, moved.x);
        resize(card, new Point(moved.width - 2, moved.height - 2), new Point(moved.width + 38, moved.height + 18));
        Rectangle resized = card.getBounds();
        equal(moved.width + 40, resized.width);
        equal(moved.height + 20, resized.height);
        invoke(card, "changeTint", Color.MAGENTA);

        undo.actionPerformed(event);
        equal(color, field(card, "tint", Color.class));
        equal(resized, card.getBounds());
        undo.actionPerformed(event);
        equal(moved, card.getBounds());
        redo.actionPerformed(event);
        equal(resized, card.getBounds());
        redo.actionPerformed(event);
        equal(Color.MAGENTA, field(card, "tint", Color.class));
        undo.actionPerformed(event);
        undo.actionPerformed(event);
        undo.actionPerformed(event);
        equal(original, card.getBounds());
        equal(color, field(card, "tint", Color.class));
        equal(false, undo.isEnabled());
        columns.getActionMap().get(move).actionPerformed(event);
        equal(false, redo.isEnabled());
    }
    @SuppressWarnings("unchecked")
    private static void verifyRefreshedColumns(VisualDatabasePanel panel, JComponent card) {
        JList<String> columns = (JList<String>) field(card, "columns", JList.class);
        int index = -1;
        for (int row = 0; row < columns.getModel().getSize(); row++) {
            if (columns.getModel().getElementAt(row).equals("REFRESHED")) index = row;
        }
        if (index < 0) throw new AssertionError("New column is absent");
        Rectangle row = columns.getCellBounds(index, index);
        columns.scrollRectToVisible(row);
        JPanel canvas = field(panel, "canvas", JPanel.class);
        Point center = SwingUtilities.convertPoint(columns, 0, row.y + row.height / 2, canvas);
        Point link = (Point) invoke(card, "anchor", "REFRESHED", true);
        equal(center.y, link.y);
        JLabel label = (JLabel) columns.getCellRenderer().getListCellRendererComponent(columns, "REFRESHED", index, false, false);
        if (!label.getText().contains("(20)")) throw new AssertionError("Refreshed column type is stale: " + label.getText());
        columns.setSelectedIndex(index);
        var menuStroke = KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK);
        Object menuAction = columns.getInputMap(JComponent.WHEN_FOCUSED).get(menuStroke);
        if (menuAction == null) throw new AssertionError("Column menu is not reachable from the keyboard");
        columns.getActionMap().get(menuAction).actionPerformed(new ActionEvent(columns, ActionEvent.ACTION_PERFORMED, "menu"));
        var manager = MenuSelectionManager.defaultManager();
        try {
            if (manager.getSelectedPath().length == 0) throw new AssertionError("Column menu did not open");
        } finally {
            manager.clearSelectedPath();
        }
    }
    private static void resize(JComponent card,Point start,Point end){card.dispatchEvent(new MouseEvent(card,MouseEvent.MOUSE_PRESSED,1,MouseEvent.BUTTON1_DOWN_MASK,start.x,start.y,1,false,MouseEvent.BUTTON1));card.dispatchEvent(new MouseEvent(card,MouseEvent.MOUSE_DRAGGED,2,MouseEvent.BUTTON1_DOWN_MASK,end.x,end.y,0,false,MouseEvent.NOBUTTON));card.dispatchEvent(new MouseEvent(card,MouseEvent.MOUSE_RELEASED,3,0,end.x,end.y,1,false,MouseEvent.BUTTON1));}
    private static JButton close(Container c){for(Component item:c.getComponents()){if(item instanceof JButton b&&"close-diagram-table".equals(b.getName()))return b;if(item instanceof Container nested){JButton found=close(nested);if(found!=null)return found;}}return null;}
    private static void await(java.util.function.BooleanSupplier condition)throws Exception{long end=System.currentTimeMillis()+15000;while(System.currentTimeMillis()<end){if(edt(condition::getAsBoolean))return;Thread.sleep(30);}throw new AssertionError("Timed out");}
    private static <T>T edt(java.util.concurrent.Callable<T> work)throws Exception{AtomicReference<T> result=new AtomicReference<>();SwingUtilities.invokeAndWait(()->{try{result.set(work.call());}catch(Exception e){throw new RuntimeException(e);}});return result.get();}
    private static Object invoke(Object target,String name,Object...args){try{Method m=Arrays.stream(target.getClass().getDeclaredMethods()).filter(x->x.getName().equals(name)&&x.getParameterCount()==args.length).findFirst().orElseThrow();m.setAccessible(true);return m.invoke(target,args);}catch(Exception e){throw new RuntimeException(e);}}
    private static <T>T field(Object target,String name,Class<T> type){try{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return type.cast(f.get(target));}catch(Exception e){throw new RuntimeException(e);}}
    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
