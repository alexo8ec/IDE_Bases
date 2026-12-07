package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class NativePostgresLockMonitorWindowTest {
    private NativePostgresLockMonitorWindowTest() {}

    public static void verify(JdbcSession monitor, int waiter, int blocker) throws Exception {
        var admin = onEdt(() -> {
            I18n.initialize("es");
            ThemeManager.select("dark");
            var frame = new JFrame("AdisDB");
            var source = new EngineAdministrationPanel(monitor, () -> { throw new AssertionError("Opened Query Store"); },
                    () -> {
                        var old = (EngineAdministrationPanel) frame.getContentPane();
                        old.disposePanel();
                        frame.setContentPane(new PostgresLockMonitorPanel(monitor));
                        frame.revalidate();
                    });
            frame.setContentPane(source);
            frame.setSize(795, 520);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            return frame;
        });
        try {
            var panel = onEdt(() -> {
                var button = find(admin, JButton.class, "Bloqueos");
                if (button == null || !button.isShowing()) throw new AssertionError("Lock monitor action was not visible");
                button.doClick(0);
                return (PostgresLockMonitorPanel) admin.getContentPane();
            });
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                boolean ready = onEdt(() -> {
                    var table = find(panel, JTable.class, null);
                    if (table.getRowCount() != 1) return false;
                    if ((long) table.getValueAt(0, 0) != waiter || (long) table.getValueAt(0, 1) != blocker
                            || table.getSelectedRow() != 0 || table.getAccessibleContext().getAccessibleName().isBlank()
                            || table.getVisibleRect().height <= table.getRowHeight()) {
                        throw new AssertionError("The real wait graph did not fit the window or lost the PIDs");
                    }
                    String target = System.getenv("ADISDB_QA_POSTGRES_LOCKS_PREVIEW");
                    if (target != null) {
                        var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                        var graphics = image.createGraphics();
                        try { panel.printAll(graphics); } finally { graphics.dispose(); }
                        ImageIO.write(image, "png", Path.of(target).toFile());
                    }
                    return true;
                });
                if (ready) {
                    System.out.println("NativePostgresLockMonitorWindowTest: OK (engine menu, compact wait details and accessible table)");
                    return;
                }
                Thread.sleep(35);
            }
            throw new AssertionError("The lock monitor did not present PostgreSQL's wait graph");
        } finally {
            onEdt(() -> {
                if (admin.getContentPane() instanceof PostgresLockMonitorPanel panel) panel.disposePanel();
                else if (admin.getContentPane() instanceof EngineAdministrationPanel panel) panel.disposePanel();
                admin.dispose();
                return null;
            });
        }
    }

    private static <T extends Component> T find(Container parent, Class<T> type, String label) {
        for (Component part : parent.getComponents()) {
            if (type.isInstance(part) && (label == null || part instanceof JButton button && label.equals(button.getText()))) {
                return type.cast(part);
            }
            if (part instanceof Container children) {
                T match = find(children, type, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> T onEdt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(6, TimeUnit.SECONDS);
    }
}
