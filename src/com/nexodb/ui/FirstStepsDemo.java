package com.nexodb.ui;

import com.nexodb.db.MigrationReviewReport;
import com.nexodb.db.SandboxProviders;
import com.nexodb.model.DatabaseType;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutionException;

import static com.nexodb.util.I18n.tr;

final class FirstStepsDemo {
    private static final List<String> FILES = List.of("up.sql", "verify.sql", "down.sql");
    private static final String CREATE = "CREATE TABLE seguimiento(id INTEGER PRIMARY KEY, estado TEXT NOT NULL)";
    private static final String INSERT = "INSERT INTO seguimiento VALUES (1, 'Pendiente')";

    private FirstStepsDemo() {}

    static void show(Window owner) {
        var dialog = new JDialog(owner, tr("Base de ejemplo SQLite"), Dialog.ModalityType.APPLICATION_MODAL);
        var layout = new JPanel(new BorderLayout(10, 10));
        layout.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
        var detail = new JTextArea(tr("Preparando dos archivos SQLite temporales…"), 12, 60);
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        layout.add(new JScrollPane(detail), BorderLayout.CENTER);
        var run = UiLanguage.button("Ensayar el cambio");
        var report = UiLanguage.button("Ver informe…");
        var save = UiLanguage.button("Guardar artefacto…");
        var close = UiLanguage.button("Cerrar");
        run.setEnabled(false); report.setEnabled(false); save.setEnabled(false);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(run); actions.add(report); actions.add(save); actions.add(close);
        layout.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(layout);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        close.addActionListener(e -> dialog.dispose());
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent event) {
                if (close.isEnabled()) dialog.dispose();
            }
        });
        run.addActionListener(e -> {
            run.setEnabled(false); close.setEnabled(false);
            detail.append("\n\n" + tr("Ejecutando la migración y verificando la fila de ejemplo…"));
            new SwingWorker<MigrationReviewReport.Run, Void>() {
                @Override protected MigrationReviewReport.Run doInBackground() throws Exception {
                    Path folder = Files.createTempDirectory("adisdb-demo-");
                    try {
                        writeArtifact(folder);
                        return MigrationReviewReport.run(DatabaseType.SQLITE, SandboxProviders.sqliteFile("sqlite-demo"),
                                folder, this::isCancelled, null);
                    } finally {
                        for (String name : FILES) Files.deleteIfExists(folder.resolve(name));
                        Files.deleteIfExists(folder);
                    }
                }

                @Override protected void done() {
                    close.setEnabled(true);
                    try {
                        var result = get();
                        detail.append("\n" + tr(result.evidence().success() ? "Ensayo correcto. La verificación encontró la fila esperada y se comprobó la limpieza."
                                : "El ensayo falló. Abre el informe para ver las comprobaciones."));
                        report.addActionListener(event -> MigrationReviewReportDialog.show(dialog, result.markdown()));
                        report.setEnabled(true);
                        save.setEnabled(true);
                        dialog.getRootPane().setDefaultButton(report);
                    } catch (Exception error) {
                        detail.append("\n" + failure(error));
                        run.setEnabled(true);
                    }
                }
            }.execute();
        });
        save.addActionListener(event -> saveArtifact(dialog));
        new SwingWorker<int[], Void>() {
            @Override protected int[] doInBackground() throws Exception { return compare(); }

            @Override protected void done() {
                if (!dialog.isDisplayable()) return;
                try {
                    var counts = get();
                    detail.setText(tr("Referencia SQLite: %s tabla. Destino SQLite: %s tablas.", counts[0], counts[1])
                            + "\n\n" + tr("Diferencia detectada: falta la tabla seguimiento en el destino.")
                            + "\n\n" + tr("El ensayo creará la tabla, insertará una fila de ejemplo, comprobará su estado y revertirá el cambio."));
                    run.setEnabled(true);
                    dialog.getRootPane().setDefaultButton(run);
                } catch (Exception error) { detail.setText(failure(error)); }
            }
        }.execute();
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    static int[] compare() throws Exception {
        try (var reference = SandboxProviders.sqliteFile("demo-reference").open();
             var destination = SandboxProviders.sqliteFile("demo-destination").open()) {
            try (var sql = reference.connection().createStatement()) {
                sql.executeUpdate(CREATE);
                sql.executeUpdate(INSERT);
            }
            return new int[]{count(reference.connection()), count(destination.connection())};
        }
    }

    private static int count(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='seguimiento'")) {
            return rows.next() ? rows.getInt(1) : 0;
        }
    }

    static void writeArtifact(Path folder) throws java.io.IOException {
        Files.writeString(folder.resolve("up.sql"), CREATE + ";\n" + INSERT + ";\n");
        Files.writeString(folder.resolve("verify.sql"), "SELECT 1 FROM seguimiento WHERE id=1 AND estado='Pendiente';\n");
        Files.writeString(folder.resolve("down.sql"), "DROP TABLE seguimiento;\n");
    }

    private static void saveArtifact(Component owner) {
        var chooser = new JFileChooser();
        chooser.setDialogTitle(tr("Elige dónde crear la carpeta del ejemplo"));
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(owner) != JFileChooser.APPROVE_OPTION) return;
        try {
            Path folder = Files.createTempDirectory(chooser.getSelectedFile().toPath(), "adisdb-ejemplo-");
            writeArtifact(folder);
            JOptionPane.showMessageDialog(owner, tr("Artefacto guardado en %s", folder));
        } catch (Exception error) {
            JOptionPane.showMessageDialog(owner, failure(error));
        }
    }

    private static String failure(Exception error) {
        Throwable cause = error instanceof ExecutionException && error.getCause() != null ? error.getCause() : error;
        return tr("No se pudo preparar o ejecutar el ejemplo.") + "\n" + cause.getMessage();
    }
}
