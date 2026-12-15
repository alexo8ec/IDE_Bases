package com.nexodb.ui;

import com.formdev.flatlaf.*;
import com.nexodb.db.*;
import com.nexodb.model.*;
import com.nexodb.util.I18n;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** UI smoke tests use only the isolated transfer test database. Run after SqlTransferIntegrationTest. */
public final class SqlTransferWindowTest {
    private static final Path ARTIFACTS = Path.of(System.getProperty("adisdb.test.mariadb.artifacts", "build"));

    public static void main(String[] args)throws Exception{
        if(!Boolean.getBoolean("nexodb.test.transfer"))throw new IllegalStateException("Isolated local database test only");
        FlatLightLaf.setup();I18n.initialize("es");
        int port = Integer.getInteger("adisdb.test.mariadb.port", 43179);
        ConnectionProfile profile=new ConnectionProfile("transfer-ui-test","Local isolated test",DatabaseType.MARIADB,"127.0.0.1",port,"nexodb_transfer_source","root","jdbc:mariadb://127.0.0.1:"+port+"/nexodb_transfer_source?sslMode=disable","org.mariadb.jdbc.Driver",Path.of("build/drivers/mariadb-java-client-4.0.0.jar").toAbsolutePath().toString(),false);
        try(JdbcSession probe=JdbcSession.open(profile,new char[0]);var s=probe.connection().createStatement();var r=s.executeQuery("SELECT @@datadir")){r.next();equal(Path.of(System.getProperty("adisdb.test.mariadb.data", "build/sql-transfer-test-data")).toRealPath(),Path.of(r.getString(1)).toRealPath());}
        AtomicReference<SqlTransferDialog> backup=new AtomicReference<>();
        SwingUtilities.invokeAndWait(()->{SqlTransferDialog dialog=new SqlTransferDialog(null,profile,new char[0],false,"nexodb_transfer_source","item");dialog.setModal(false);dialog.setVisible(true);backup.set(dialog);});
        await(()->field(backup.get(),"worker",SwingWorker.class)==null&&field(backup.get(),"table",JTable.class).getRowCount()>0);
        SwingUtilities.invokeAndWait(()->{
            SqlTransferDialog dialog=backup.get();JTable table=field(dialog,"table",JTable.class);equal(11,table.getRowCount());int selected=0;for(int i=0;i<table.getRowCount();i++)if(Boolean.TRUE.equals(table.getValueAt(i,0)))selected++;
            equal(2,selected);equal(true,field(dialog,"start",JButton.class).isEnabled());
            JComboBox<?> mode = field(dialog, "mode", JComboBox.class);
            equal(true, field(dialog, "drop", JCheckBox.class).isSelected());
            mode.setSelectedIndex(2);
            equal(false, field(dialog, "drop", JCheckBox.class).isEnabled());
            equal(false, field(dialog, "includeDependencies", JCheckBox.class).isEnabled());
            mode.setSelectedIndex(0);
            equal(true, field(dialog, "includeDependencies", JCheckBox.class).isEnabled());
            snapshot(dialog,"sql-backup-light.png");
        });
        verifyBackupConfirmation(backup.get());
        SwingUtilities.invokeAndWait(() -> {
            SqlTransferDialog dialog = backup.get();
            UiLanguage.change("en",dialog);equal("SQL backup",dialog.getTitle());equal("Create backup",field(dialog,"start",JButton.class).getText());
            equal("Include tables related by foreign keys and triggers", field(dialog, "includeDependencies", JCheckBox.class).getText());
            FlatDarkLaf.setup();SwingUtilities.updateComponentTreeUI(dialog);snapshot(dialog,"sql-backup-dark.png");invoke(dialog,"requestClose");
        });
        I18n.initialize("es");AtomicReference<SqlTransferDialog> restore=new AtomicReference<>();
        SwingUtilities.invokeAndWait(()->{SqlTransferDialog dialog=new SqlTransferDialog(null,profile,new char[0],true,"nexodb_transfer_target","");dialog.setModal(false);dialog.setVisible(true);restore.set(dialog);});
        await(()->field(restore.get(),"worker",SwingWorker.class)==null&&field(restore.get(),"dedicated",JdbcSession.class)!=null);
        SwingUtilities.invokeAndWait(()->{field(restore.get(),"file",JTextField.class).setText(ARTIFACTS.resolve("sql-transfer-full.sql").toAbsolutePath().toString());equal(false,field(restore.get(),"start",JButton.class).isEnabled());field(restore.get(),"review",JButton.class).doClick();});
        await(()->field(restore.get(),"worker",SwingWorker.class)==null&&field(restore.get(),"analysis",SqlImportService.Analysis.class)!=null);
        SwingUtilities.invokeAndWait(()->{
            SqlTransferDialog dialog=restore.get();equal(true,field(dialog,"start",JButton.class).isEnabled());snapshot(dialog,"sql-import-dark.png");
            field(dialog,"file",JTextField.class).setText(ARTIFACTS.resolve("sql-transfer-native.sql").toAbsolutePath().toString());equal(false,field(dialog,"start",JButton.class).isEnabled());invoke(dialog,"requestClose");
        });
        verifyEditorBackup(profile);
        SwingUtilities.invokeAndWait(()->{
            FlatLightLaf.setup();QueryPanel panel=new QueryPanel(text->{},busy->{},null);panel.insertSql("SELECT * FROM ct_ventas WHERE YEAR(fecha)=2026;\n");panel.insertSql("ALTER TABLE ejemplo ADD COLUMN nueva INT;\n");panel.setSize(1100,650);layout(panel);image(panel,"query-tabs-light.png");
        });
        System.out.println("SqlTransferWindowTest: OK (backup selection, import preview, inconsistent backup stopped in the editor, live captions and both themes)");
    }

    private static void verifyBackupConfirmation(SqlTransferDialog dialog) throws Exception {
        Path folder = Files.createTempDirectory(ARTIFACTS, "sql-backup-ui-review-");
        Path target = folder.resolve("review.sql").toAbsolutePath();
        AtomicReference<JDialog> confirmation = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                field(dialog, "file", JTextField.class).setText(target.toString());
                field(dialog, "start", JButton.class).doClick();
            });
            await(() -> {
                for (Window window : Window.getWindows()) {
                    if (window instanceof JDialog candidate && candidate.isShowing() && candidate.getTitle().equals("Crear respaldo SQL")) {
                        confirmation.set(candidate);
                        return true;
                    }
                }
                return false;
            });
            SwingUtilities.invokeAndWait(() -> {
                String detail = component(confirmation.get(), JTextArea.class, text -> true).getText();
                equal(true, detail.contains("Tablas relacionadas que se agregarán (3)\naudit\nparent\nregion"));
                component(confirmation.get(), JButton.class, button -> button.getText().equals("No")).doClick();
            });
            equal(false, Files.exists(target));
            var exported = new AtomicBoolean();
            var progress = field(dialog, "progress", JProgressBar.class);
            SwingUtilities.invokeAndWait(() -> {
                progress.addChangeListener(e -> {
                    if (progress.isStringPainted() && progress.getValue() > 0 && progress.getValue() < 100)
                        exported.set(true);
                });
                field(dialog, "start", JButton.class).doClick();
            });
            await(() -> {
                for (Window w : Window.getWindows()) if (w instanceof JDialog d && d.isShowing()
                        && d.getTitle().equals("Crear respaldo SQL")) {
                    confirmation.set(d);
                    return true;
                }
                return false;
            });
            SwingUtilities.invokeAndWait(() -> {
                equal(true, component(confirmation.get(), JTextArea.class, t -> true).getText().contains("DROP"));
                component(confirmation.get(), JButton.class, b -> b.getText().equals("Sí")).doClick();
            });
            await(() -> Files.exists(target) && progress.getValue() == 100);
            SwingUtilities.invokeAndWait(() -> {
                for (Window w : Window.getWindows()) if (w instanceof JDialog d && d.isShowing()
                        && d != dialog && d.getTitle().equals("Respaldo SQL")) d.dispose();
            });
            equal(true, exported.get());
            equal(true, Files.readString(target).contains("DROP TABLE IF EXISTS"));
            Files.deleteIfExists(target);
        } finally {
            if (confirmation.get() != null) SwingUtilities.invokeAndWait(() -> confirmation.get().dispose());
            Files.deleteIfExists(folder);
        }
    }

    private static <T extends Component> T component(Container parent, Class<T> type, java.util.function.Predicate<T> match) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && match.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container nested) {
                T found = component(nested, type, match);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void verifyEditorBackup(ConnectionProfile profile) throws Exception {
        String backup = Files.readString(ARTIFACTS.resolve("sql-transfer-rename-mismatch.sql"));
        var panel = new AtomicReference<QueryPanel>();
        var askedToWrite = new AtomicBoolean();
        try (var session = JdbcSession.open(profile, new char[0])) {
            SwingUtilities.invokeAndWait(() -> {
                var query = new QueryPanel(text -> {}, busy -> {}, null);
                panel.set(query);
                setConfirmation(query, (title, message) -> { askedToWrite.set(true); return false; });
                query.setSession(session);
                equal(true, query.openNewQuery(backup));
                field(query, "readOnly", JCheckBox.class).setSelected(false);
            });
            try {
                await(() -> field(panel.get(), "execute", JButton.class).isEnabled());
                SwingUtilities.invokeAndWait(panel.get()::executeCurrent);
                await(() -> field(panel.get(), "writeReviewWorker", SwingWorker.class) == null);
                SwingUtilities.invokeAndWait(() -> {
                    equal(false, askedToWrite.get());
                    String messages = field(panel.get(), "messages", JTextArea.class).getText();
                    equal(true, messages.contains("Respaldo incoherente") && messages.contains("`item`"));
                });
            } finally {
                SwingUtilities.invokeAndWait(panel.get()::disposePanel);
            }
        }
    }

    private static void setConfirmation(QueryPanel panel, java.util.function.BiPredicate<String, String> action) {
        try {
            var confirm = QueryPanel.class.getDeclaredField("confirm");
            confirm.setAccessible(true);
            confirm.set(panel, action);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
    private static void await(BooleanSupplier condition)throws Exception{long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);AtomicBoolean done=new AtomicBoolean();while(System.nanoTime()<deadline){SwingUtilities.invokeAndWait(()->done.set(condition.getAsBoolean()));if(done.get())return;Thread.sleep(30);}throw new AssertionError("UI timed out");}
    private static void snapshot(SqlTransferDialog dialog,String name){Container root=dialog.getContentPane();root.setSize(900,650);layout(root);image(root,name);}
    private static void layout(Container c){c.doLayout();for(Component child:c.getComponents())if(child instanceof Container nested)layout(nested);}
    private static void image(Component component,String name){try{BufferedImage image=new BufferedImage(component.getWidth(),component.getHeight(),BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();component.paint(g);g.dispose();Path output=ARTIFACTS.resolve("previews");Files.createDirectories(output);javax.imageio.ImageIO.write(image,"png",output.resolve(name).toFile());}catch(Exception error){throw new RuntimeException(error);}}
    private static void invoke(Object target,String name){try{Method m=target.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(target);}catch(Exception error){throw new RuntimeException(error);}}
    private static <T>T field(Object target,String name,Class<T> type){try{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return type.cast(f.get(target));}catch(Exception error){throw new RuntimeException(error);}}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
}
