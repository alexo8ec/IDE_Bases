package com.nexodb.ui;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.I18n;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** A loopback peer holds a read until the real explorer closes its connection. */
public final class NoSqlCancellationWindowTest {
    public static void main(String[] args) throws Exception {
        Path drivers = Path.of(args[0]).toRealPath();
        var uncaught = new AtomicReference<Throwable>();
        var previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> uncaught.compareAndSet(null, error));
        try {
            edt(() -> { I18n.initialize("es"); return null; });
            for (boolean closeTab : new boolean[]{false, true}) {
                verifyRedis(closeTab);
                verifyMongo(drivers, closeTab);
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
        if (uncaught.get() != null) throw new AssertionError("A driver or UI thread failed during teardown", uncaught.get());
        System.out.println("NoSqlCancellationWindowTest: OK (MongoDB handshake and Redis AUTH, explicit cancellation, tab close and socket teardown)");
    }

    private static void verifyRedis(boolean closeTab) throws Exception {
        try (var peer = new WaitingPeer()) {
            var view = edt(() -> {
                var panel = new RedisExplorerPanel();
                field(panel, "host", JTextField.class).setText("127.0.0.1");
                field(panel, "port", JSpinner.class).setValue(peer.port());
                field(panel, "user", JTextField.class).setText("fixture");
                field(panel, "password", JPasswordField.class).setText("synthetic");
                return new View(window(panel), field(panel, "search", JButton.class), field(panel, "cancel", JButton.class),
                        field(panel, "status", JLabel.class)::getText);
            });
            exercise(peer, view, closeTab, 4);
        }
    }

    private static void verifyMongo(Path drivers, boolean closeTab) throws Exception {
        try (var peer = new WaitingPeer()) {
            var view = edt(() -> {
                var profile = new ConnectionProfile("cancel-fixture", "Cancel fixture", DatabaseType.MONGODB,
                        "127.0.0.1", peer.port(), "", "", "", "", "", true);
                var panel = new NativeDataExplorerPanel(profile);
                field(panel, "mongoDrivers", JTextField.class).setText(drivers.toString());
                field(panel, "mongoModes", JTabbedPane.class).setSelectedIndex(0);
                return new View(window(panel), button(panel, "Bases"), field(panel, "mongoCancel", JButton.class),
                        field(panel, "mongoOutput", JTextArea.class)::getText);
            });
            // The MongoDB monitor can wait for the initial hello socket timeout.
            exercise(peer, view, closeTab, 10);
        }
    }

    private static void exercise(WaitingPeer peer, View view, boolean closeTab, int socketSeconds) throws Exception {
        try {
            edt(() -> { view.read().doClick(0); return null; });
            if (!peer.request.await(5, TimeUnit.SECONDS)) throw new AssertionError("The explorer never reached the loopback peer");
            edt(() -> {
                if (!view.cancel().isEnabled()) throw new AssertionError("Cancel was disabled while waiting for the server");
                if (closeTab) {
                    view.frame().setContentPane(new JPanel());
                    view.frame().validate();
                } else view.cancel().doClick(0);
                return null;
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            while (System.nanoTime() < deadline) {
                if (edt(() -> view.read().isEnabled() && view.status().call().contains("cancelada"))) break;
                Thread.sleep(35);
            }
            if (!edt(() -> view.read().isEnabled() && view.status().call().contains("cancelada"))) {
                throw new AssertionError("The read controls did not recover after cancellation");
            }
            if (!peer.disconnected.await(socketSeconds, TimeUnit.SECONDS)) {
                throw new AssertionError("The stalled socket stayed open after " + (closeTab ? "closing the tab" : "Cancel"));
            }
        } finally {
            edt(() -> { view.frame().dispose(); return null; });
        }
    }

    private static JFrame window(JPanel panel) {
        var frame = new JFrame("AdisDB cancellation fixture");
        frame.setContentPane(panel);
        frame.setSize(960, 640);
        frame.setVisible(true);
        return frame;
    }

    private static JButton button(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) return button;
            if (component instanceof Container child) {
                var result = button(child, text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static <T> T field(Object instance, String name, Class<T> type) throws ReflectiveOperationException {
        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(instance));
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        return task.get(12, TimeUnit.SECONDS);
    }

    private record View(JFrame frame, JButton read, JButton cancel, Callable<String> status) {}

    private static final class WaitingPeer implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        private volatile Socket connected;
        private final CountDownLatch request = new CountDownLatch(1);
        private final CountDownLatch disconnected = new CountDownLatch(1);

        WaitingPeer() throws Exception {
            var thread = new Thread(() -> {
                try (var socket = listener.accept()) {
                    connected = socket;
                    var input = socket.getInputStream();
                    while (input.read() != -1) request.countDown();
                    disconnected.countDown();
                } catch (java.net.SocketException error) {
                    if (!listener.isClosed()) disconnected.countDown();
                } catch (java.io.IOException ignored) { }
            }, "nosql-waiting-fixture");
            thread.setDaemon(true);
            thread.start();
        }

        int port() { return listener.getLocalPort(); }

        @Override public void close() throws java.io.IOException {
            listener.close();
            var socket = connected;
            if (socket != null) socket.close();
        }
    }
}
