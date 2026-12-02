package com.nexodb.ui;

import com.nexodb.db.MigrationSandboxService;
import com.nexodb.model.DatabaseType;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** Reviewable sandbox runner. It never invents a target: a real isolated provider must be injected. */
final class MigrationSandboxDialog {
    private MigrationSandboxDialog() {}

    static void show(Component owner, DatabaseType type, Path initial, MigrationSandboxService.SandboxFactory factory) {
        show(owner, type, initial, factory, ignored -> {});
    }

    static void show(Component owner, DatabaseType type, Path initial, MigrationSandboxService.SandboxFactory factory,
                     Consumer<MigrationSandboxService.Evidence> resultConsumer) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(owner), "Validación en sandbox", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setLayout(new BorderLayout(10, 10));
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(12, 14, 12, 14));
        JTextField folder = new JTextField(initial == null ? "" : initial.toAbsolutePath().normalize().toString());
        JButton browse = UiLanguage.button("Elegir carpeta…");
        JPanel selector = new JPanel(new BorderLayout(8, 0));
        selector.add(folder, BorderLayout.CENTER); selector.add(browse, BorderLayout.EAST);
        content.add(selector, BorderLayout.NORTH);
        JTextArea evidence = new JTextArea(16, 72);
        evidence.setEditable(false); evidence.setLineWrap(true); evidence.setWrapStyleWord(true);
        evidence.setText(factory == null
                ? "El proveedor de sandbox aislado todavía no está configurado para esta conexión.\n"
                + "La ejecución queda bloqueada para proteger la base real. Selecciona una carpeta para revisar el artefacto; un adaptador H2/Testcontainers podrá inyectarse sin cambiar esta pantalla."
                : "Listo para ejecutar únicamente contra el destino aislado proporcionado.");
        content.add(new JScrollPane(evidence), BorderLayout.CENTER);
        JProgressBar progress = new JProgressBar(0, 3); progress.setStringPainted(true); progress.setVisible(false);
        content.add(progress, BorderLayout.SOUTH);
        dialog.add(content, BorderLayout.CENTER);
        JButton run = UiLanguage.button("Ejecutar sandbox"), close = UiLanguage.button("Cerrar");
        run.setEnabled(factory != null); close.addActionListener(e -> dialog.dispose());
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(folder.getText().isBlank() ? null : Path.of(folder.getText()).toFile());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) folder.setText(chooser.getSelectedFile().toPath().toString());
        });
        run.addActionListener(e -> {
            Path artifact;
            try { artifact = Path.of(folder.getText().trim()); }
            catch (Exception error) { evidence.setText("Carpeta inválida: " + error.getMessage()); return; }
            if (!Files.isDirectory(artifact)) { evidence.setText("La carpeta no existe: " + artifact); return; }
            run.setEnabled(false); browse.setEnabled(false); progress.setVisible(true); progress.setValue(0);
            SwingWorker<MigrationSandboxService.Evidence, MigrationSandboxService.Progress> worker = new SwingWorker<>() {
                protected MigrationSandboxService.Evidence doInBackground() throws Exception {
                    return MigrationSandboxService.run(type, factory, artifact, this::isCancelled, value -> publish(value));
                }
                protected void process(java.util.List<MigrationSandboxService.Progress> values) {
                    if (values.isEmpty()) return;
                    MigrationSandboxService.Progress last = values.get(values.size() - 1);
                    progress.setValue(last.completed()); progress.setString(last.stage());
                }
                protected void done() {
                    try {
                        MigrationSandboxService.Evidence result = get();
                        evidence.setText(format(result));
                        if (resultConsumer != null) resultConsumer.accept(result);
                    } catch (CancellationException error) { evidence.setText("Ejecución cancelada."); }
                    catch (Exception error) { evidence.setText("No se pudo ejecutar el sandbox: " + Objects.toString(error.getMessage(), error.toString())); }
                    finally { run.setEnabled(factory != null); browse.setEnabled(true); progress.setVisible(false); }
                }
            };
            worker.execute();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0)); actions.add(run); actions.add(close);
        dialog.add(actions, BorderLayout.SOUTH);
        dialog.pack(); dialog.setMinimumSize(new Dimension(760, 480)); dialog.setLocationRelativeTo(owner); dialog.setVisible(true);
    }

    private static String format(MigrationSandboxService.Evidence evidence) {
        StringBuilder text = new StringBuilder();
        text.append(evidence.success() ? "Sandbox aprobado" : "Sandbox no aprobado")
                .append("\nMotor: ").append(evidence.type())
                .append(" · Entorno: ").append(evidence.environment())
                .append(" · Destino: ").append(evidence.identity())
                .append("\nArtefacto: ").append(evidence.artifact())
                .append("\nAislamiento: ").append(evidence.isolationProvider()).append(" · ejecución ").append(evidence.isolationRunId())
                .append("\nAplicadas: ").append(evidence.appliedStatements())
                .append(" · Verificación: ").append(evidence.verifyPassed() ? "OK" : "FALLÓ")
                .append(" · Aserciones: ").append(evidence.assertions().stream().filter(MigrationSandboxService.AssertionResult::passed).count())
                .append("/").append(evidence.assertions().size())
                .append(" · Limpieza: ").append(evidence.cleanupSucceeded() ? "OK" : "pendiente")
                .append("\nURL JDBC: ").append(evidence.jdbcUrl());
        if (!evidence.warnings().isEmpty()) text.append("\n\nAdvertencias:\n").append(String.join("\n", evidence.warnings()));
        if (!evidence.errors().isEmpty()) text.append("\n\nErrores:\n").append(String.join("\n", evidence.errors()));
        return text.toString();
    }
}
