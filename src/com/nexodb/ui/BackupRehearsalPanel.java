package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.BackupRehearsal;
import com.nexodb.db.SqlTransferControl;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;

/** Restores a local backup without taking a connection from the workspace. */
final class BackupRehearsalPanel extends JPanel {
    static final String TITLE = "Ensayar restauración";
    private final JTextField backup = new JTextField();
    private final JTextField postgres = new JTextField();
    private final JButton browseBackup = button("Elegir respaldo…", IconFactory.Kind.FOLDER);
    private final JButton browsePostgres = button("Elegir carpeta…", IconFactory.Kind.FOLDER);
    private final JButton run = button(TITLE, IconFactory.Kind.PLAY);
    private final JButton cancel = button("Cancelar", IconFactory.Kind.CANCEL);
    private final JTextArea report = new JTextArea();
    private final JProgressBar progress = new JProgressBar();
    private SqlTransferControl active;

    BackupRehearsalPanel() {
        this(null);
    }

    BackupRehearsalPanel(Path initialBackup) {
        super(new BorderLayout(0, 12));
        setBorder(new EmptyBorder(14, 16, 14, 16));
        JPanel header = new JPanel(new BorderLayout(0, 12));
        JLabel title = label(TITLE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 5));
        title.setIcon(IconFactory.of(IconFactory.Kind.BACKUP, 22));
        header.add(title, BorderLayout.NORTH);
        JPanel fields = new JPanel(new GridLayout(0, 1, 0, 8));
        fields.add(field("Respaldo SQL con manifiesto SHA-256", backup, browseBackup));
        fields.add(field("Carpeta bin de PostgreSQL (opcional)", postgres, browsePostgres));
        header.add(fields, BorderLayout.CENTER);
        add(header, BorderLayout.NORTH);

        report.setEditable(false);
        report.setLineWrap(true);
        report.setWrapStyleWord(true);
        report.setMargin(new java.awt.Insets(8, 8, 8, 8));
        report.getAccessibleContext().setAccessibleName(tr("Resultado del ensayo"));
        JScrollPane results = new JScrollPane(report);
        results.setBorder(UiLanguage.border("Resultado del ensayo"));
        add(results, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(0, 8));
        progress.getAccessibleContext().setAccessibleName(tr("Progreso del ensayo"));
        footer.add(progress, BorderLayout.NORTH);
        footer.add(UiDesign.controlGroup(8, run, cancel), BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
        UiDesign.primaryAction(run, IconFactory.Kind.PLAY);

        browseBackup.addActionListener(event -> choose(backup, false));
        browsePostgres.addActionListener(event -> choose(postgres, true));
        run.addActionListener(event -> start());
        cancel.addActionListener(event -> requestCancel());
        DocumentListener changes = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { resetReport(); }
            @Override public void removeUpdate(DocumentEvent event) { resetReport(); }
            @Override public void changedUpdate(DocumentEvent event) { resetReport(); }
        };
        backup.getDocument().addDocumentListener(changes);
        postgres.getDocument().addDocumentListener(changes);
        if (initialBackup != null) backup.setText(initialBackup.toString());
        resetReport();
    }

    private void resetReport() {
        show(tr("El ensayo crea y elimina una base temporal de H2, SQLite o PostgreSQL.")
                + "\n\n" + tr("Para PostgreSQL, elige la carpeta bin de una instalación local o deja el campo vacío para usar Docker."));
        updateActions();
    }

    private void start() {
        if (active != null || backup.getText().isBlank()) return;
        Path file;
        Path bin;
        try {
            file = Path.of(backup.getText().strip()).toAbsolutePath().normalize();
            bin = postgres.getText().isBlank() ? null : Path.of(postgres.getText().strip());
        } catch (InvalidPathException error) {
            show(tr("Revisa la ruta del respaldo o de PostgreSQL."));
            return;
        }

        var control = new SqlTransferControl();
        active = control;
        show(tr("Verificando el respaldo y preparando la base temporal…"));
        updateActions();
        new SwingWorker<BackupRehearsal.Result, Void>() {
            @Override protected BackupRehearsal.Result doInBackground() throws Exception {
                return bin == null ? BackupRehearsal.run(file, control) : BackupRehearsal.runWithPostgresBinaries(file, control, bin);
            }

            @Override protected void done() {
                try {
                    var result = get();
                    if (control.cancelled()) show(tr("Ensayo cancelado."));
                    else showResult(result);
                } catch (ExecutionException error) {
                    Throwable cause = error.getCause();
                    if (control.cancelled() && cause.getSuppressed().length == 0) show(tr("Ensayo cancelado."));
                    else if (cause instanceof BackupRehearsal.ReviewFailure) show(tr(cause.getMessage()));
                    else show(tr("No se pudo completar el ensayo. Revisa el controlador, el motor y el respaldo."));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    show(tr("No se pudo completar el ensayo. Revisa el controlador, el motor y el respaldo."));
                } finally {
                    active = null;
                    updateActions();
                }
            }
        }.execute();
    }

    private void showResult(BackupRehearsal.Result result) {
        show(tr(result.passed() ? "Restauración de prueba completada." : "Las filas restauradas difieren del manifiesto.")
                + "\n\n" + tr("Motor: %s", result.engine())
                + "\n" + tr("Tablas: %s · Vistas: %s", result.tables(), result.views())
                + "\n" + tr("Filas esperadas: %s · Restauradas: %s", result.expectedRows(), result.restoredRows())
                + "\n" + tr("Sentencias ejecutadas: %s", result.executedStatements())
                + "\n\nSHA-256\n" + result.sha256());
    }

    private void requestCancel() {
        var control = active;
        if (control == null || !cancel.isEnabled()) return;
        show(tr("Cancelando el ensayo y cerrando la base temporal…"));
        cancel.setEnabled(false);
        CompletableFuture.runAsync(control::cancel);
    }

    @Override public void removeNotify() {
        requestCancel();
        super.removeNotify();
    }

    private void updateActions() {
        boolean idle = active == null;
        for (var input : List.of(backup, postgres, browseBackup, browsePostgres)) input.setEnabled(idle);
        run.setEnabled(idle && !backup.getText().isBlank());
        cancel.setEnabled(!idle);
        progress.setIndeterminate(!idle);
        progress.setVisible(!idle);
    }

    private void show(String text) {
        report.setText(text);
        report.setCaretPosition(0);
    }

    private static void choose(JTextField target, boolean directory) {
        var picker = new JFileChooser();
        if (directory) picker.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        else picker.setFileFilter(new FileNameExtensionFilter(tr("Archivo SQL"), "sql"));
        if (picker.showOpenDialog(DialogPosition.owner(target)) == JFileChooser.APPROVE_OPTION) {
            target.setText(picker.getSelectedFile().getAbsolutePath());
        }
    }

    private static JPanel field(String caption, JTextField input, JButton picker) {
        var row = new JPanel(new BorderLayout(0, 4));
        var prompt = label(caption);
        prompt.setLabelFor(input);
        var entry = new JPanel(new BorderLayout(8, 0));
        entry.add(input, BorderLayout.CENTER);
        entry.add(picker, BorderLayout.EAST);
        row.add(prompt, BorderLayout.NORTH);
        row.add(entry, BorderLayout.CENTER);
        return row;
    }

    private static JLabel label(String text) {
        return UiLanguage.text(new JLabel(tr(text)), UiLanguage.key(text));
    }

    private static JButton button(String text, IconFactory.Kind icon) {
        return UiLanguage.text(new JButton(tr(text), IconFactory.of(icon, 16)), UiLanguage.key(text));
    }
}
