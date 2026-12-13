package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.MetadataFixture;
import com.nexodb.db.CsvJobsIntegrationTest.SharedH2Driver;
import com.nexodb.db.JdbcDatabaseContext;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.ScheduledTasks;
import com.nexodb.model.*;
import com.nexodb.tools.ExternalTaskScheduler;
import com.nexodb.util.AtomicProperties;
import com.nexodb.util.I18n;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class ScheduledTasksPanelTest {
    public static void main(String[] args)throws Exception{
        FlatDarkLaf.setup();Path root=Files.createTempDirectory("adisdb-tasks-panel-"),runner=Files.writeString(root.resolve("AdisDB Tasks.exe"),"test");ConnectionProfile profile=new ConnectionProfile("p","MySQL",DatabaseType.MYSQL,"localhost",3306,"ventas","user","","","",true);ExternalTaskScheduler scheduler=new ExternalTaskScheduler(ExternalTaskScheduler.Platform.WINDOWS,runner,(command,timeout)->new ExternalTaskScheduler.Result(command.contains("/Query")?0:0,"ok"));ScheduledTasks engine=new ScheduledTasks(root.resolve("tasks.properties"),id->profile,id->new char[0],message->{},false);ScheduledTasksPanel[] panel=new ScheduledTasksPanel[1];try{SwingUtilities.invokeAndWait(()->panel[0]=new ScheduledTasksPanel(engine,()->List.of(profile),profile.id(),"ventas",scheduler));JLabel status=field(panel[0],"runnerStatus",JLabel.class);await(()->status.getText().contains("activo"));JButton install=field(panel[0],"installRunner",JButton.class),remove=field(panel[0],"removeRunner",JButton.class),run=field(panel[0],"runRunner",JButton.class),result=field(panel[0],"viewResult",JButton.class);equal(true,install.isEnabled());require(install.getText().contains("Actualizar"),install.getText());equal(true,remove.isEnabled());equal(true,run.isEnabled());equal(false,result.isEnabled());require(panel[0].getBackground()!=null,"Dark panel background missing");}finally{engine.close();}
        require(ScheduledTasksPanel.diagnostic("Access denied for user 'amite'@'186.3.217.69'").contains("No es la contraseña de Windows"),"Access denied diagnosis missing");require(ScheduledTasksPanel.diagnostic("Access denied for user 'amite'@'186.3.217.69' (using password: NO)").contains("no recibió una contraseña"),"Missing-password diagnosis missing");require(ScheduledTasksPanel.diagnostic("Cancelada por el usuario").contains("No es un error de contraseña"),"Cancellation diagnosis missing");require(ScheduledTasksPanel.diagnostic("Interrumpida al cerrar AdisDB").contains("reintentará"),"Close handoff diagnosis missing");require(ScheduledTasksPanel.diagnostic("Unable to load example.dll").contains("DLL"),"DLL diagnosis missing");require(ScheduledTasksPanel.requiresCredentialReentry("Access denied for user",new char[0],AuthenticationMode.DATABASE),"Rejected stored credential should require reentry");require(!ScheduledTasksPanel.requiresCredentialReentry("Access denied for user","nueva".toCharArray(),AuthenticationMode.DATABASE),"Typed credential should be accepted for verification");require(!ScheduledTasksPanel.requiresCredentialReentry("Access denied for user",new char[0],AuthenticationMode.WINDOWS),"Integrated authentication must not request a database password");
        try(JdbcSession mysql=MetadataFixture.session("mysql",DatabaseType.MYSQL,(p,m,a)->switch(m.getName()){case "getCatalogs"->MetadataFixture.rows(new String[]{"TABLE_CAT"},new Object[]{"ventas"},new Object[]{"archivo"});default->throw new AssertionError(m.getName());})){equal(List.of("archivo","db1","ventas"),ScheduledTasksPanel.databaseNames(mysql.profile(),mysql.connection()));}
        try(JdbcSession postgres=MetadataFixture.session("postgres",DatabaseType.POSTGRESQL,(p,m,a)->{throw new AssertionError(m.getName());})){equal(List.of("db1"),ScheduledTasksPanel.databaseNames(postgres.profile(),postgres.connection()));}
        verifyH2TaskPicker();
        verifyReviewNotice(root);
        Instant normalized=ScheduledTasksPanel.scheduledInstant(Date.from(Instant.parse("2026-11-19T15:55:47Z")));equal(0,normalized.atZone(ZoneId.systemDefault()).getSecond());
        System.out.println("ScheduledTasksPanelTest: OK (dark UI, verified independent credentials, detailed diagnostics, database selector, daily controls and external runner)");
    }
    private static void verifyReviewNotice(Path root) throws Exception {
        Path queue = root.resolve("paused.properties");
        var properties = new Properties();
        properties.setProperty("count", "2");
        for (int i = 0; i < 2; i++) {
            properties.setProperty(i + ".id", "task" + i);
            properties.setProperty(i + ".name", "Task " + i);
            properties.setProperty(i + ".profile", "fixture");
            properties.setProperty(i + ".database", "test");
            properties.setProperty(i + ".kind", "MIGRATION");
            properties.setProperty(i + ".output", root.toString());
            properties.setProperty(i + ".next", Instant.EPOCH.toString());
            properties.setProperty(i + ".reviewRequired", "true");
        }
        String reason = ScheduledTasks.MIGRATION_REVIEW_REQUIRED + "\nPermiso requerido: INSERT · \"hija\".\"valor\"";
        properties.setProperty("0.status", reason);
        properties.setProperty("1.status", ScheduledTasks.WRITE_REVIEW_REQUIRED);
        AtomicProperties.write(queue, properties);
        try (var tasks = new ScheduledTasks(queue, id -> null, id -> new char[0], message -> {}, false)) {
            equal(reason, tasks.reviewNotice("task0"));
            equal(ScheduledTasks.WRITE_REVIEW_REQUIRED, tasks.reviewNotice("task1"));
            try {
                tasks.enable("task0", true);
                throw new AssertionError("An invalidated task was enabled without review");
            } catch (java.io.IOException expected) {
                equal(reason, expected.getMessage());
            }
            String language = I18n.locale().getLanguage();
            try {
                I18n.initialize("es");
                equal(reason, ScheduledTasksPanel.diagnostic(reason));
                if (!GraphicsEnvironment.isHeadless()) verifyReviewDialogs(tasks, reason, root);
                I18n.initialize("en");
                String visible = ScheduledTasksPanel.reviewText(tasks.reviewNotice("task0"));
                require(visible.startsWith("The migration paused before writing.") &&
                        visible.endsWith("Required privilege: INSERT · \"hija\".\"valor\""), visible);
            } finally {
                I18n.initialize(language);
            }
        }
    }

    private static void verifyReviewDialogs(ScheduledTasks tasks, String reason, Path root) throws Exception {
        var external = new ExternalTaskScheduler(ExternalTaskScheduler.Platform.WINDOWS, root.resolve("AdisDB Tasks.exe"),
                (command, timeout) -> new ExternalTaskScheduler.Result(0, "ok"));
        SwingUtilities.invokeAndWait(() -> {
            var panel = new ScheduledTasksPanel(tasks, List::of, "fixture", "test", external);
            var window = new JFrame("AdisDB review notice");
            try {
                window.add(panel);
                window.pack();
                window.setVisible(true);
                field(panel, "table", JTable.class).setRowSelectionInterval(0, 0);
                for (String action : List.of("Ejecutar ahora", "Editar")) {
                    var button = components(panel, JButton.class).stream()
                            .filter(candidate -> action.equals(candidate.getText())).findFirst().orElseThrow();
                    var visible = new AtomicReference<String>();
                    var observer = new javax.swing.Timer(30, event -> {
                        for (var owned : window.getOwnedWindows()) {
                            if (!(owned instanceof JDialog dialog) || !dialog.isShowing()) continue;
                            var labels = components(dialog, JLabel.class).stream().map(JLabel::getText)
                                    .filter(Objects::nonNull).toList();
                            var areas = components(dialog, JTextArea.class).stream().map(JTextArea::getText).toList();
                            visible.set(String.join("\n", labels) + "\n" + String.join("\n", areas));
                            dialog.dispose();
                        }
                    });
                    observer.start();
                    try {
                        button.doClick();
                    } finally {
                        observer.stop();
                    }
                    String message = Objects.toString(visible.get(), "").replaceAll("\\s+", " ");
                    require(message.contains(reason.replaceAll("\\s+", " ")), action + " lost the review reason: " + message);
                }
            } finally {
                window.dispose();
            }
        });
        System.out.println("Scheduled migration dialogs: execute and edit show the persisted pre-write reason.");
    }

    private static <T extends Component> List<T> components(Component root, Class<T> kind) {
        var matches = new ArrayList<T>();
        if (kind.isInstance(root)) matches.add(kind.cast(root));
        if (root instanceof Container container) {
            for (var child : container.getComponents()) matches.addAll(components(child, kind));
        }
        return matches;
    }

    private static void verifyH2TaskPicker() throws Exception {
        var secured = new ConnectionProfile("secured", "Secured", DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:mem:scheduledCredential;DB_CLOSE_DELAY=-1", SharedH2Driver.class.getName(),
                Path.of("build/h2-test.jar").toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(secured, "correcta".toCharArray())) {
            ScheduledTasksPanel.validateTaskConnection(secured, "correcta".toCharArray(), "PUBLIC");
            String catalog = session.connection().getCatalog();
            ScheduledTasksPanel.validateTaskConnection(secured, "correcta".toCharArray(), catalog);
            String schema = JdbcDatabaseContext.quote(catalog, DatabaseType.H2);
            session.execute("CREATE SCHEMA " + schema, 1);
            session.execute("CREATE SCHEMA QA_REPORTS", 1);
            var targets = ScheduledTasksPanel.databaseNames(secured, session.connection());
            equal("PUBLIC", targets.get(0));
            equal(true, targets.contains("QA_REPORTS"));
            equal(true, targets.contains(schema));
            equal(false, targets.contains(catalog));
            try {
                ScheduledTasksPanel.validateTaskConnection(secured, "correcta".toCharArray(), catalog);
                throw new AssertionError("Ambiguous catalog and schema accepted");
            } catch (java.sql.SQLException expected) {
                require(expected.getMessage().contains("mismo nombre"), expected.getMessage());
            }
            ScheduledTasksPanel.validateTaskConnection(secured, "correcta".toCharArray(), schema);
        }
    }
    private static void await(BooleanSupplier condition)throws Exception{long end=System.nanoTime()+Duration.ofSeconds(Long.getLong("adisdb.test.schedulerWaitSeconds", 5L)).toNanos();while(System.nanoTime()<end){AtomicBoolean value=new AtomicBoolean();SwingUtilities.invokeAndWait(()->value.set(condition.getAsBoolean()));if(value.get())return;Thread.sleep(25);}throw new AssertionError("Timed out");}
    private static <T>T field(Object target,String name,Class<T> type){try{Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);return type.cast(field.get(target));}catch(Exception error){throw new RuntimeException(error);}}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
}
