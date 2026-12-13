package com.nexodb.ui;

import com.nexodb.util.I18n;
import javax.swing.*;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class NativeRedisExplorerWindowTest {
    private NativeRedisExplorerWindowTest() {}

    public static void verify(int port, String password, Path authority) throws Exception {
        var frame = edt(() -> {
            I18n.initialize("es");
            ThemeManager.select("dark");
            var panel = new RedisExplorerPanel();
            field(panel, "host", JTextField.class).setText(authority == null ? "127.0.0.1" : "localhost");
            field(panel, "port", JSpinner.class).setValue(port);
            field(panel, "user", JTextField.class).setText("browser");
            field(panel, "password", JPasswordField.class).setText(password);
            field(panel, "pattern", JTextField.class).setText("qa:text-*");
            if (authority != null) {
                field(panel, "tls", JCheckBox.class).setSelected(true);
                field(panel, "authority", TlsAuthorityPicker.class).load(authority);
            }
            var window = new JFrame("AdisDB Redis QA");
            window.setContentPane(panel);
            window.setSize(900, 620);
            window.setVisible(true);
            field(panel, "search", JButton.class).doClick(0);
            return window;
        });
        try {
            var panel = (RedisExplorerPanel) frame.getContentPane();
            waitFor(() -> field(panel, "status", JLabel.class).getText().contains("Usuario ACL: browser"));
            edt(() -> {
                var keys = field(panel, "keyList", JList.class);
                if (keys.getModel().getSize() != 1 || !keys.getModel().getElementAt(0).equals("qa:text-ñ")) {
                    throw new AssertionError("The window did not display the filtered key");
                }
                keys.setSelectedIndex(0);
                field(panel, "inspect", JButton.class).doClick(0);
                return null;
            });
            waitFor(() -> field(panel, "preview", JTextArea.class).getText().contains("texto á"));
            edt(() -> {
                field(panel, "user", JTextField.class).setText("keyonly");
                field(panel, "inspect", JButton.class).doClick(0);
                return null;
            });
            waitFor(() -> field(panel, "status", JLabel.class).getText().contains("NOPERM"));
            edt(() -> {
                var preview = field(panel, "preview", JTextArea.class);
                if (!preview.getText().isEmpty() || preview.getHeight() < 120) {
                    throw new AssertionError("The window exposed a stale value or hid the preview");
                }
                return null;
            });
        } finally {
            edt(() -> { frame.dispose(); return null; });
        }
        System.out.println("NativeRedisExplorerWindowTest: OK (ACL status, key selection, preview and denied values)");
    }

    private static <T> T field(RedisExplorerPanel panel, String name, Class<T> type) throws Exception {
        var field = RedisExplorerPanel.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(panel));
    }

    private static void waitFor(Callable<Boolean> condition) throws Exception {
        long start = System.nanoTime();
        while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(18)) {
            if (edt(condition)) return;
            Thread.sleep(75);
        }
        throw new AssertionError("Timed out while waiting for Redis explorer");
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }
}
