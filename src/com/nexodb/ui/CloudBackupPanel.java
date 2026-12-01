package com.nexodb.ui;

import com.nexodb.db.CloudBackupService;
import java.awt.*;
import java.net.URI;
import java.nio.file.*;
import java.util.Arrays;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Cloud backup transfer and restore preflight without storing cloud credentials. */
public final class CloudBackupPanel extends JPanel {
    private final JTextField local = new JTextField();
    private final JTextField endpoint = new JTextField();
    private final JPasswordField token = new JPasswordField();
    private final JLabel status = new JLabel("Selecciona un respaldo local para comenzar.");

    public CloudBackupPanel() {
        super(new BorderLayout(10, 10));
        setBorder(new EmptyBorder(14, 14, 14, 14));
        JLabel title = new JLabel("<html><h2>Respaldos cloud</h2>Sube respaldos SQL a un destino HTTPS compatible con PUT/GET y prueba su restauración sin ejecutar cambios.</html>");
        title.setIcon(IconFactory.of(IconFactory.Kind.SAVE, 26));
        add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(5, 5, 5, 5); g.fill = GridBagConstraints.HORIZONTAL;
        int row = 0;
        field(form, g, row++, "Respaldo SQL local:", fileField(local, false));
        field(form, g, row++, "Destino HTTPS / URL prefirmada:", endpoint);
        field(form, g, row++, "Token Bearer (opcional, solo esta sesión):", token);
        JLabel help = new JLabel("<html>AdisDB no guarda la URL ni el token. Puedes usar una URL prefirmada de S3/Azure/GCS o un gateway WebDAV que acepte PUT y GET. El archivo se verifica con SHA-256 antes y después de transferirlo.</html>");
        help.setFont(help.getFont().deriveFont(help.getFont().getSize2D() - 1f));
        g.gridx = 0; g.gridy = row++; g.gridwidth = 2; form.add(help, g);
        add(form, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JButton upload = new JButton("Subir respaldo", IconFactory.of(IconFactory.Kind.EXPORT));
        JButton download = new JButton("Descargar y probar restauración", IconFactory.of(IconFactory.Kind.REFRESH));
        JButton test = new JButton("Probar respaldo local", IconFactory.of(IconFactory.Kind.INFO));
        upload.addActionListener(e -> upload());
        download.addActionListener(e -> download());
        test.addActionListener(e -> testLocal());
        actions.add(upload); actions.add(download); actions.add(test);
        JPanel footer = new JPanel(new BorderLayout(0, 4));
        footer.add(actions, BorderLayout.NORTH);
        footer.add(status, BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
    }

    private JPanel fileField(JTextField field, boolean directory) {
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.add(field, BorderLayout.CENTER);
        JButton browse = new JButton();
        browse.setIcon(IconFactory.of(IconFactory.Kind.FOLDER, 16));
        UiLanguage.tooltip(browse, UiLanguage.key("Seleccionar archivo"));
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(directory ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) field.setText(chooser.getSelectedFile().toPath().toString());
        });
        panel.add(browse, BorderLayout.EAST);
        return panel;
    }

    private void field(JPanel panel, GridBagConstraints g, int row, String label, Component input) {
        g.gridx = 0; g.gridy = row; g.gridwidth = 1; g.weightx = 0; panel.add(new JLabel(label), g);
        g.gridx = 1; g.weightx = 1; panel.add(input, g);
    }

    private URI uri() {
        String value = endpoint.getText().trim();
        if (value.isBlank()) throw new IllegalArgumentException("Escribe el destino HTTPS del respaldo.");
        return URI.create(value);
    }

    private void upload() {
        Path file = path(); if (file == null) return;
        char[] secret = token.getPassword(); setBusy("Subiendo respaldo…");
        new SwingWorker<CloudBackupService.TransferResult, Void>() {
            protected CloudBackupService.TransferResult doInBackground() throws Exception { return CloudBackupService.upload(file, uri(), secret); }
            protected void done() { try { var result = get(); status.setText("OK · " + result.detail() + " SHA-256 " + result.sha256()); } catch (Exception error) { showError(error); } finally { Arrays.fill(secret, '\0'); setBusy(null); } }
        }.execute();
    }

    private void download() {
        Path destination = chooseDestination(); if (destination == null) return;
        char[] secret = token.getPassword(); setBusy("Descargando y verificando respaldo…");
        new SwingWorker<CloudBackupService.RestoreCheck, Void>() {
            protected CloudBackupService.RestoreCheck doInBackground() throws Exception {
                CloudBackupService.download(uri(), destination, secret, "");
                return CloudBackupService.restoreTest(destination);
            }
            protected void done() { try { var check = get(); status.setText((check.valid() ? "OK · " : "Error · ") + check.detail() + " · " + check.statements() + " sentencias · " + check.destructive() + " destructivas"); } catch (Exception error) { showError(error); } finally { Arrays.fill(secret, '\0'); setBusy(null); } }
        }.execute();
    }

    private void testLocal() {
        Path file = path(); if (file == null) return; setBusy("Analizando respaldo…");
        new SwingWorker<CloudBackupService.RestoreCheck, Void>() {
            protected CloudBackupService.RestoreCheck doInBackground() { return CloudBackupService.restoreTest(file); }
            protected void done() { try { var check = get(); status.setText((check.valid() ? "OK · " : "Error · ") + check.detail() + " · " + check.statements() + " sentencias · " + check.destructive() + " destructivas"); } catch (Exception error) { showError(error); } finally { setBusy(null); } }
        }.execute();
    }

    private Path path() {
        String value = local.getText().trim();
        if (value.isBlank()) { JOptionPane.showMessageDialog(this, "Selecciona un archivo SQL.", "Respaldos cloud", JOptionPane.WARNING_MESSAGE); return null; }
        return Path.of(value);
    }

    private Path chooseDestination() {
        JFileChooser chooser = new JFileChooser(); chooser.setDialogTitle("Guardar respaldo descargado");
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return null;
        return chooser.getSelectedFile().toPath();
    }

    private void setBusy(String message) { setCursor(message == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR)); if (message != null) status.setText(message); }
    private void showError(Exception error) { Throwable cause = error; while (cause.getCause() != null) cause = cause.getCause(); status.setText("Error · " + cause.getMessage()); }
}
