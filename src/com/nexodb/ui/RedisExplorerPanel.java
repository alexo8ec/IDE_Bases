package com.nexodb.ui;

import com.nexodb.db.RedisNativeClient;
import com.nexodb.reporting.ui.WrapLayout;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.IOException;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

final class RedisExplorerPanel extends JPanel {
    private final JTextField host = new JTextField("localhost", 14);
    private final JSpinner port = new JSpinner(new SpinnerNumberModel(6379, 1, 65535, 1));
    private final JSpinner database = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 1));
    private final JTextField user = new JTextField(12);
    private final JPasswordField password = new JPasswordField(12);
    private final JCheckBox tls = new JCheckBox("TLS");
    private final TlsAuthorityPicker authority = new TlsAuthorityPicker(tls, this::resetSearch);
    private final JTextField pattern = new JTextField("*", 16);
    private final JTextField exactKey = new JTextField(25);
    private final DefaultListModel<String> keys = new DefaultListModel<>();
    private final JList<String> keyList = new JList<>(keys);
    private final JTextArea preview = new JTextArea();
    private final JLabel status = new JLabel(tr("Busca claves con un patrón o abre una clave por su nombre."));
    private final JButton search = UiLanguage.button("Buscar claves");
    private final JButton next = UiLanguage.button("Página siguiente");
    private final JButton inspect = UiLanguage.button("Ver clave");
    private final JButton editText = UiLanguage.button("Editar texto…");
    private final JButton cancel = UiLanguage.button("Cancelar");
    private SwingWorker<?, ?> worker;
    private String cursor = "0";
    private volatile long revision;
    private volatile boolean cancelled;
    private volatile Socket activeTransport;

    RedisExplorerPanel() {
        super(new BorderLayout(0, 8));
        var connection = new JPanel(new WrapLayout());
        labeled(connection, "Host", host);
        labeled(connection, "Puerto", port);
        labeled(connection, "Base", database);
        labeled(connection, "Usuario", user);
        labeled(connection, "Contraseña", password);
        connection.add(tls);

        var controls = new JPanel(new WrapLayout());
        labeled(controls, "Patrón de claves", pattern);
        controls.add(search);
        controls.add(next);
        labeled(controls, "Clave exacta", exactKey);
        controls.add(inspect);
        controls.add(editText);
        controls.add(cancel);
        var header = new JPanel(new BorderLayout());
        var connectionSettings = new JPanel(new BorderLayout());
        connectionSettings.add(connection, BorderLayout.NORTH);
        connectionSettings.add(authority, BorderLayout.CENTER);
        header.add(connectionSettings, BorderLayout.NORTH);
        header.add(controls, BorderLayout.CENTER);
        add(header, BorderLayout.NORTH);

        keyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        keyList.getAccessibleContext().setAccessibleName(tr("Claves de Redis"));
        keyList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && keyList.getSelectedValue() != null) exactKey.setText(keyList.getSelectedValue());
        });
        preview.setEditable(false);
        preview.getAccessibleContext().setAccessibleName(tr("Muestra de Redis"));
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(keyList), new JScrollPane(preview));
        split.setResizeWeight(0.30);
        add(split, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        search.addActionListener(e -> scan("0"));
        pattern.addActionListener(e -> scan("0"));
        next.addActionListener(e -> scan(cursor));
        inspect.addActionListener(e -> inspect());
        exactKey.addActionListener(e -> inspect());
        editText.addActionListener(e -> reviewText());
        cancel.addActionListener(e -> cancelRead());
        DocumentListener changes = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { resetSearch(); }
            public void removeUpdate(DocumentEvent e) { resetSearch(); }
            public void changedUpdate(DocumentEvent e) { resetSearch(); }
        };
        for (JTextField field : List.of(host, user, password, pattern)) field.getDocument().addDocumentListener(changes);
        exactKey.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { keyChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { keyChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { keyChanged(); }
        });
        tls.addActionListener(e -> resetSearch());
        port.addChangeListener(e -> resetSearch());
        database.addChangeListener(e -> resetSearch());
        updateButtons();
    }

    private static void labeled(JPanel panel, String label, JComponent field) {
        JLabel caption = new JLabel(tr(label));
        caption.setLabelFor(field);
        panel.add(caption);
        panel.add(field);
    }

    private void resetSearch() {
        revision++;
        cursor = "0";
        keys.clear();
        preview.setText("");
        status.setText(tr("Busca claves con un patrón o abre una clave por su nombre."));
        updateButtons();
    }

    private void scan(String start) {
        if (worker != null) return;
        String filter = pattern.getText();
        read(client -> () -> {
            String account = identity(client);
            return new Page(client.scanPage(start, filter, 100, () -> cancelled), account);
        }, result -> {
            var page = result.page();
            keys.clear();
            page.names().forEach(keys::addElement);
            cursor = page.nextCursor();
            status.setText(tr("Claves visibles: %d · Sin permiso: %d · Claves binarias omitidas: %d · %s",
                    keys.size(), page.deniedKeys(), page.binaryKeys(), result.account()));
        });
    }

    private void inspect() {
        if (worker != null) return;
        String name = exactKey.getText();
        read(client -> () -> new Inspection(client.inspect(name), identity(client)), result -> {
            var key = result.key();
            if ("none".equals(key.type())) {
                preview.setText(tr("La clave no existe o ya expiró."));
            } else {
                String ttl = key.ttl() == -1 ? tr("Sin vencimiento") : tr("%d segundos", key.ttl());
                preview.setText(key.name() + "\n" + tr("Tipo: %s", key.type()) + "\n" + tr("TTL: %s", ttl)
                        + "\n\n" + tr("Muestra de contenido") + "\n" + key.preview());
                preview.setCaretPosition(0);
            }
            status.setText(result.account());
        });
    }

    private void keyChanged() {
        revision++;
        preview.setText("");
        updateButtons();
    }

    private void reviewText() {
        if (worker != null || exactKey.getText().isEmpty()) return;
        String name = exactKey.getText();
        long reviewedRevision = revision;
        read(client -> () -> client.reviewText(name),
                review -> SwingUtilities.invokeLater(() -> confirmText(review, reviewedRevision)));
    }

    private void confirmText(RedisNativeClient.TextReview review, long reviewedRevision) {
        if (revision != reviewedRevision || worker != null || !isShowing()) return;
        var text = new JTextArea(review.value(), 12, 42);
        text.getAccessibleContext().setAccessibleName(tr("Nuevo valor de Redis"));
        text.setFont(preview.getFont());
        var form = new JPanel(new BorderLayout(0, 8));
        var details = new JTextArea(tr("Destino: %s · Base %d · Cuenta %s",
                host.getText().trim() + ":" + port.getValue(), database.getValue(), review.account())
                + "\n" + tr("Clave: %s", review.key()) + "\n" + tr("Se conservará el vencimiento de la clave."));
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setOpaque(false);
        form.add(new JScrollPane(details), BorderLayout.NORTH);
        form.add(new JScrollPane(text), BorderLayout.CENTER);
        var choices = new Object[]{tr("Guardar valor"), tr("Cancelar")};
        int choice = JOptionPane.showOptionDialog(this, form, tr("Revisar cambio en Redis"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, choices, choices[1]);
        if (choice != 0 || revision != reviewedRevision || !isShowing() || review.value().equals(text.getText())) return;
        String replacement = text.getText();
        run(client -> () -> {
            client.replaceText(review, replacement, () -> cancelled || revision != reviewedRevision);
            return null;
        }, ignored -> {
            preview.setText("");
            status.setText(tr("Valor de Redis guardado. Usa Ver clave para comprobarlo."));
        }, true);
    }

    private static String identity(RedisNativeClient client) throws Exception {
        try {
            String account = client.identity();
            return account.isBlank() ? tr("El servidor no ofrece identidad ACL.") : tr("Usuario ACL: %s", account);
        } catch (RedisNativeClient.PermissionDenied denied) {
            return tr("El rol no permite consultar su identidad ACL.");
        }
    }

    private <T> void read(java.util.function.Function<RedisNativeClient, Callable<T>> task, Consumer<T> result) {
        run(task, result, false);
    }

    private <T> void run(java.util.function.Function<RedisNativeClient, Callable<T>> task, Consumer<T> result,
                         boolean writing) {
        String target = host.getText().trim();
        String account = user.getText().trim();
        int remotePort = (Integer) port.getValue();
        int index = (Integer) database.getValue();
        boolean encrypted = tls.isSelected();
        var trust = authority.context();
        char[] secret = password.getPassword();
        long requestedRevision = revision;
        cancelled = false;
        status.setText(tr(writing ? "Guardando valor de Redis…" : "Leyendo Redis…"));
        worker = new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception {
                try (var transport = new Socket()) {
                    activeTransport = transport;
                    if (cancelled) throw new InterruptedException();
                    try (var client = new RedisNativeClient(target, remotePort, encrypted, account, secret, trust, transport)) {
                        if (cancelled) throw new InterruptedException();
                        client.selectDatabase(index);
                        return task.apply(client).call();
                    }
                } finally {
                    activeTransport = null;
                    Arrays.fill(secret, '\0');
                }
            }
            @Override protected void done() {
                try {
                    if (requestedRevision != revision) return;
                    if (cancelled && !writing) status.setText(tr("Lectura cancelada."));
                    else result.accept(get());
                } catch (ExecutionException error) {
                    preview.setText("");
                    status.setText(error.getCause().getLocalizedMessage());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    status.setText(tr("Lectura cancelada."));
                } finally {
                    worker = null;
                    updateButtons();
                }
            }
        };
        updateButtons();
        worker.execute();
    }

    private void cancelRead() {
        cancelled = true;
        Socket transport = activeTransport;
        if (transport != null) {
            try { transport.close(); } catch (IOException ignored) { }
        }
        updateButtons();
    }

    @Override public void removeNotify() {
        if (worker != null) cancelRead();
        super.removeNotify();
    }

    private void updateButtons() {
        search.setEnabled(worker == null);
        next.setEnabled(worker == null && !"0".equals(cursor));
        inspect.setEnabled(worker == null);
        editText.setEnabled(worker == null && !exactKey.getText().isEmpty());
        cancel.setEnabled(worker != null && !cancelled);
    }

    private record Page(RedisNativeClient.ScanPage page, String account) {}
    private record Inspection(RedisNativeClient.Key key, String account) {}
}
