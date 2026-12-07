package com.nexodb.ui;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class NativeMongoExplainWindowTest {
    private NativeMongoExplainWindowTest() {}

    public static void verify(int port, Path drivers, String database, String collection, String user, String password)
            throws Exception {
        var window = edt(() -> {
            I18n.initialize("es");
            ThemeManager.select("dark");
            var profile = new ConnectionProfile("mongo-qa", "MongoDB QA", DatabaseType.MONGODB,
                    "127.0.0.1", port, "", user, "", "", "", true);
            var panel = new NativeDataExplorerPanel(profile);
            field(panel, "mongoAuth", JTextField.class).setText(database);
            field(panel, "mongoDrivers", JTextField.class).setText(drivers.toString());
            field(panel, "mongoPassword", JPasswordField.class).setText(password);
            field(panel, "mongoModes", JTabbedPane.class).setSelectedIndex(0);
            var frame = new JFrame("AdisDB");
            frame.setContentPane(panel);
            frame.setSize(920, 650);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            return frame;
        });
        try {
            var panel = (NativeDataExplorerPanel) window.getContentPane();
            var output = edt(() -> field(panel, "mongoOutput", JTextArea.class));
            edt(() -> {
                button(panel, "Bases").doClick(0);
                return null;
            });
            waitFor(output, database);
            edt(() -> {
                panel.selectMongoCollection(database, collection);
                field(panel, "mongoFilter", JTextField.class).setText("{\"reference\":701}");
                var plan = button(panel, "Ver plan de consulta");
                if (!plan.isShowing() || !plan.isEnabled() || button(panel, "Eliminar colección…").isEnabled()) {
                    throw new AssertionError("The read-only profile hid Explain or enabled removal");
                }
                plan.doClick(0);
                return null;
            });
            waitFor(output, "winningPlan");
            edt(() -> {
                if (output.getText().contains("\"executionStats\"")) throw new AssertionError("Planning executed the query");
                var metrics = find(panel, JCheckBox.class, "Medir ejecución");
                metrics.setSelected(true);
                button(panel, "Ver plan de consulta").doClick(0);
                return null;
            });
            waitFor(output, "executionStats");
            edt(() -> {
                var view = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, output);
                Path report = Path.of(System.getenv("ADISDB_QA_MONGO_PREVIEW"));
                var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try { panel.printAll(graphics); } finally { graphics.dispose(); }
                ImageIO.write(image, "png", report.toFile());
                var summary = field(panel, "mongoPlanSummary", JLabel.class);
                if (!summary.isShowing() || !summary.getText().contains("Documentos examinados: 1")) {
                    throw new AssertionError("MongoDB's plan metrics were not summarized");
                }
                if (!output.isShowing() || output.isEditable() || !output.getText().contains("IXSCAN")
                        || view.getViewport().getHeight() < output.getFontMetrics(output.getFont()).getHeight() * 4) {
                    throw new AssertionError("The compact window hid the native query plan: "
                            + view.getViewport().getSize());
                }
                return null;
            });
            System.out.println("NativeMongoExplainWindowTest: OK (browse before selecting a collection, read-only role, plan and statistics)");
        } finally {
            edt(() -> { window.dispose(); return null; });
        }
    }

    private static JButton button(NativeDataExplorerPanel panel, String text) {
        JButton button = find(panel, JButton.class, text);
        if (button == null) throw new AssertionError("Missing action " + text);
        return button;
    }

    private static <T extends JComponent> T field(NativeDataExplorerPanel panel, String name, Class<T> type) throws Exception {
        var field = panel.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(panel));
    }

    private static <T extends AbstractButton> T find(Container parent, Class<T> type, String text) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && text.equals(type.cast(child).getText())) return type.cast(child);
            if (child instanceof Container nested) {
                T result = find(nested, type, text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void waitFor(JTextArea output, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (edt(() -> output.getText().contains(expected))) return;
            Thread.sleep(30);
        }
        throw new AssertionError("Missing section in MongoDB output: " + expected);
    }

    private static <T> T edt(Callable<T> callback) throws Exception {
        var task = new FutureTask<>(callback);
        SwingUtilities.invokeLater(task);
        return task.get(6, TimeUnit.SECONDS);
    }
}
