package com.nexodb.ui;

import com.nexodb.db.*;
import com.nexodb.model.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import javax.swing.*;

/** A sorted row must retain its server identity through the actual edit dialog. */
public final class FederatedEditWindowTest {
    public static void main(String[] args) throws Exception {
        com.formdev.flatlaf.FlatLightLaf.setup();
        com.nexodb.util.I18n.initialize("es");
        try (var a=open("Sucursales");var b=open("Humanlabs")) {
            a.execute("CREATE TABLE users(id INT PRIMARY KEY,nombre VARCHAR(40))",1);
            b.execute("CREATE TABLE users(id INT PRIMARY KEY,nombre VARCHAR(40))",1);
            a.execute("INSERT INTO users VALUES(1,'A')",1);
            b.execute("INSERT INTO users VALUES(1,'B')",1);
            var plan=FederatedQuery.plan("SELECT id,nombre,'Sucursales' AS base FROM @Sucursales.PUBLIC.USERS "
                    +"UNION ALL SELECT id,nombre,'Humanlabs' AS base FROM @Humanlabs.PUBLIC.USERS",a,"PUBLIC",List.of(a,b)).orElseThrow();
            var pager=new FederatedQuery.Pager(plan);
            var page=pager.page(0,10,new JdbcSession.QueryCancellation(),branch->{});
            var busy=new AtomicBoolean();var approved=new AtomicBoolean();var dialogVerified=new AtomicBoolean();
            var failure=new AtomicReference<Throwable>();var frame=new AtomicReference<JFrame>();
            try {
                SwingUtilities.invokeAndWait(()->{
                    var model=new ResultTableModel();model.setResult(page.result());
                    var table=new JTable(model);table.setAutoCreateRowSorter(true);
                    var panel=new QueryResultPanel(a,page.result(),model,table,"",10,busy::set,status->{},grid->{});
                    panel.attachFederated(pager,page);
                    try {
                        var confirm=QueryResultPanel.class.getDeclaredField("confirm");confirm.setAccessible(true);
                        confirm.set(panel,(java.util.function.BiPredicate<String,String>)(title,message)->{
                            approved.set(message.contains("Humanlabs")&&message.contains("USERS"));return approved.get();
                        });
                    } catch(Exception error){throw new RuntimeException(error);}
                    var window=new JFrame("Federated fixture");window.add(panel);window.setSize(900,500);window.setVisible(true);frame.set(window);
                    table.getRowSorter().toggleSortOrder(1);table.getRowSorter().toggleSortOrder(1);
                    table.changeSelection(0,1,false,false);
                    require(table.convertRowIndexToModel(0)==1,"The sorted first row belongs to Humanlabs");
                    var edit=find(panel,JToggleButton.class,"Editar origen");
                    require(edit!=null&&edit.isEnabled(),"Edit origin enabled");
                    long expires=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                    var timer=new Timer(50,event->{
                        for(Window candidate:Window.getWindows())if(candidate instanceof JDialog dialog&&dialog.isShowing()
                                &&dialog.getTitle().equals("Editar registro en origen")){
                            try {
                                var value=find(dialog,JTextArea.class,"B");
                                var computed=find(dialog,JTextArea.class,"Humanlabs");
                                require(value!=null&&value.isEnabled(),"Physical value editable");
                                require(computed!=null&&!computed.isEnabled(),"Calculated source label protected");
                                value.setText("B editado");
                                dialogVerified.set(true);
                                find(dialog,JOptionPane.class,null).setValue(JOptionPane.OK_OPTION);
                            }catch(Throwable error){failure.set(error);dialog.dispose();}
                            ((Timer)event.getSource()).stop();return;
                        }
                        if(System.nanoTime()>expires){((Timer)event.getSource()).stop();failure.set(new AssertionError("Edit dialog missing"));for(Window candidate:Window.getWindows())if(candidate instanceof JDialog)candidate.dispose();}
                    });
                    timer.start();edit.doClick();timer.stop();
                });
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(busy.get()&&System.nanoTime()<deadline)Thread.sleep(25);
                if(failure.get()!=null)throw new AssertionError(failure.get());
                require(!busy.get()&&dialogVerified.get()&&approved.get(),"Dialog and source confirmation");
                require(a.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("A"),"Other server unchanged");
                require(b.execute("SELECT nombre FROM users WHERE id=1",1).rows().get(0).get(0).equals("B editado"),"Correct server updated");
            }finally{SwingUtilities.invokeAndWait(()->{if(frame.get()!=null)frame.get().dispose();});}
        }
        System.out.println("FederatedEditWindowTest: OK (sorted selection, physical fields, computed label, reviewed source save)");
    }
    private static JdbcSession open(String name)throws Exception{
        String url="jdbc:h2:mem:federated_window_"+name;
        var profile=new ConnectionProfile(name,name,DatabaseType.H2,"",0,url.substring(8),"sa",url,"org.h2.Driver",
                    Path.of(System.getProperty("nexodb.test.h2Jar","build/h2-test.jar")).toAbsolutePath().toString(),false);
        return JdbcSession.open(profile,new char[0]);
    }
    private static <T extends Component> T find(Component root,Class<T> type,String text){
        if(type.isInstance(root)){
            String value=root instanceof AbstractButton button?button.getText():root instanceof JTextArea area?area.getText():null;
            if(text==null||text.equals(value))return type.cast(root);
        }
        if(root instanceof Container container)for(Component child:container.getComponents()){
            T found=find(child,type,text);if(found!=null)return found;
        }
        return null;
    }
    private static void require(boolean value,String description){if(!value)throw new AssertionError(description);}
}
