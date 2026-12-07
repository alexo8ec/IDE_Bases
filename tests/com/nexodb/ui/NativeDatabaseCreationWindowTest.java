package com.nexodb.ui;

import com.nexodb.db.ComparisonAndSymbolsTest;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.ScheduledTasks;
import com.nexodb.db.StoredObjectService;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.swing.*;

/** Called with two connections to the disposable PostgreSQL cluster. */
public final class NativeDatabaseCreationWindowTest {
    private NativeDatabaseCreationWindowTest() {}

    public static void verify(JdbcSession target, JdbcSession observer) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        System.setProperty("nexodb.disableDraftPersistence", "true");
        var create = MainFrame.class.getDeclaredMethod("createDatabase", JdbcSession.class);
        create.setAccessible(true);
        var frame = edt(() -> {
            I18n.initialize("es");
            ThemeManager.select("dark");
            var window = new MainFrame();
            window.setVisible(true);
            return window;
        });
        try {
            SwingUtilities.invokeLater(() -> {
                try { create.invoke(frame, target); }
                catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            String database = "Qa_Explorer";
            var input = await(() -> dialog(window -> find(window, JTextField.class, field -> true) != null
                    && find(window, JButton.class, button -> button.getText().equals("Confirmar operación")) == null));
            edt(() -> {
                find(input, JTextField.class, field -> true).setText(database);
                find(input, JButton.class, button -> button == input.getRootPane().getDefaultButton()).doClick(0);
                return null;
            });
            var review = await(() -> dialog(window -> find(window, JButton.class,
                    button -> button.getText().equals("Confirmar operación")) != null));
            edt(() -> {
                var text = find(review, JTextArea.class, area -> area.getText().contains("CREATE DATABASE"));
                var field = find(review, JTextField.class, value -> true);
                var confirm = find(review, JButton.class, button -> button.getText().equals("Confirmar operación"));
                if (text == null || !text.getText().contains("CREATE DATABASE \"Qa_Explorer\"")
                        || !text.getText().contains("Usuario efectivo · qa") || confirm.isEnabled()
                        || !review.getRootPane().getDefaultButton().getText().equals("Cancelar")) {
                    throw new AssertionError("The review did not expose the SQL, identity and safe default");
                }
                field.setText("qa_explorer");
                if (confirm.isEnabled()) throw new AssertionError("A different target enabled approval");
                field.setText(database);
                if (!confirm.isEnabled() || !confirm.isShowing()) throw new AssertionError("Exact confirmation is not usable");
                confirm.doClick(0);
                return null;
            });
            await(() -> StoredObjectService.scalar(observer.connection(),
                    "SELECT datname FROM pg_database WHERE datname='Qa_Explorer'").equals(database) ? database : null,
                    false);
            System.out.println("PostgreSQL Explorer: real Swing dialogs showed the account and SQL, rejected wrong case and created the approved database at scale "
                    + System.getProperty("sun.java2d.uiScale"));
        } finally {
            edt(() -> {
                var field = MainFrame.class.getDeclaredField("scheduledTasks");
                field.setAccessible(true);
                ((ScheduledTasks) field.get(frame)).close();
                for (Window window : Window.getWindows()) if (window.isShowing()) window.dispose();
                return null;
            });
        }
    }

    private static JDialog dialog(Predicate<JDialog> match) {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing() && dialog.getTitle().equals("Nueva base de datos")
                    && match.test(dialog)) return dialog;
        }
        return null;
    }

    private static <T extends Component> T find(Container container, Class<T> type, Predicate<T> predicate) {
        for (Component child : container.getComponents()) {
            if (type.isInstance(child) && predicate.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container nested) {
                T match = find(nested, type, predicate);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> T await(Callable<T> probe) throws Exception { return await(probe, true); }

    private static <T> T await(Callable<T> probe, boolean onEdt) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            T value = onEdt ? edt(probe) : probe.call();
            if (value != null) return value;
            Thread.sleep(30);
        }
        throw new AssertionError("Timed out waiting for the database creation workflow");
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var result = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(result);
        return result.get();
    }
}
