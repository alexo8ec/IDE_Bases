package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class NativePostgresBackupRehearsalWindowTest {
    private NativePostgresBackupRehearsalWindowTest() {}

    public static void verify(Path backup, Path bin) throws Exception {
        var frame = edt(() -> {
            I18n.initialize("en");
            FlatDarkLaf.setup();
            var window = new JFrame("AdisDB");
            window.setContentPane(new BackupRehearsalPanel());
            window.setSize(850, 490);
            window.setLocationRelativeTo(null);
            window.setVisible(true);
            return window;
        });
        try {
            var form = (BackupRehearsalPanel) frame.getContentPane();
            var fields = edt(() -> findAll(form, JTextField.class));
            var report = edt(() -> findAll(form, JTextArea.class).get(0));
            var progress = edt(() -> findAll(form, JProgressBar.class).get(0));
            var run = edt(() -> findAll(form, JButton.class).stream()
                    .filter(b -> "Rehearse restore".equals(b.getText())).findFirst().orElseThrow());
            var cancel = edt(() -> findAll(form, JButton.class).stream()
                    .filter(b -> "Cancel".equals(b.getText())).findFirst().orElseThrow());
            edt(() -> {
                require(!run.isEnabled(), "The empty form allowed execution");
                fields.get(0).setText(backup.toString());
                fields.get(1).setText(bin.toString());
                run.doClick(0);
                require(progress.isVisible() && progress.isIndeterminate() && cancel.isEnabled() && !run.isEnabled(),
                        "Progress and cancellation were not accessible while the worker ran");
                return null;
            });
            await(report, text -> text.startsWith("Test restore completed."));
            edt(() -> {
                require(report.getText().contains("Expected rows: 2 · Restored: 2"), "The native result lost its counts");
                require(run.isEnabled() && !progress.isVisible(), "The completed form stayed busy");
                String screenshot = System.getenv("ADISDB_QA_BACKUP_PREVIEW");
                if (screenshot != null) {
                    var image = new BufferedImage(form.getWidth(), form.getHeight(), BufferedImage.TYPE_INT_ARGB);
                    var graphics = image.createGraphics();
                    try { form.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", Path.of(screenshot).toFile());
                }
                run.doClick(0);
                cancel.doClick(0);
                return null;
            });
            await(report, "Rehearsal cancelled."::equals);

            Files.writeString(backup, "\n-- modified after recording\n", java.nio.file.StandardOpenOption.APPEND);
            edt(() -> { run.doClick(0); return null; });
            await(report, "The SQL does not match its integrity manifest."::equals);
            System.out.println("NativePostgresBackupRehearsalWindowTest: OK (English dark, compact window, progress, cancellation and tamper rejection)");
        } finally {
            edt(() -> { frame.dispose(); return null; });
        }
    }

    private static void await(JTextArea report, Predicate<String> ready) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
        do {
            if (edt(() -> ready.test(report.getText()))) return;
            Thread.sleep(40);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Unexpected rehearsal result: " + edt(report::getText));
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }

    private static <T extends Component> List<T> findAll(Component component, Class<T> type) {
        List<T> matches = new ArrayList<>();
        if (type.isInstance(component)) matches.add(type.cast(component));
        if (component instanceof Container parent) {
            for (var child : parent.getComponents()) matches.addAll(findAll(child, type));
        }
        return matches;
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
