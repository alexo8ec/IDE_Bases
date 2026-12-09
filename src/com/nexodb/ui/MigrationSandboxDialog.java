package com.nexodb.ui;

import com.nexodb.db.MigrationSandboxService;
import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationReviewReport;
import com.nexodb.model.DatabaseType;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Reviewable sandbox runner. It never invents a target: a real isolated provider must be injected. */
final class MigrationSandboxDialog {
    private MigrationSandboxDialog() {}

    static void show(Component owner, DatabaseType type, Path initial, MigrationSandboxService.SandboxFactory factory) {
        show(owner, type, initial, factory, ignored -> {});
    }

    static void show(Component owner, DatabaseType type, Path initial, MigrationSandboxService.SandboxFactory factory,
                     Consumer<MigrationSandboxService.Evidence> resultConsumer) {
        show(owner, type, initial, factory, resultConsumer, ignored -> {});
    }

    static void show(Component owner, DatabaseType type, Path initial, MigrationSandboxService.SandboxFactory factory,
                     Consumer<MigrationSandboxService.Evidence> resultConsumer, Consumer<Path> approvalConsumer) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(owner), "Validación en sandbox", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setLayout(new BorderLayout(10, 10));
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(12, 14, 12, 14));
        JTextField folder = new JTextField(initial == null ? "" : initial.toAbsolutePath().normalize().toString());
        JButton browse = UiLanguage.button("Elegir carpeta…");
        JLabel artifactStatus = new JLabel(" ");
        JPanel selector = new JPanel(new BorderLayout(8, 0));
        selector.add(folder, BorderLayout.CENTER); selector.add(browse, BorderLayout.EAST);
        JPanel selectorBlock = new JPanel(new BorderLayout(4, 4));
        selectorBlock.add(selector, BorderLayout.NORTH); selectorBlock.add(artifactStatus, BorderLayout.SOUTH);
        content.add(selectorBlock, BorderLayout.NORTH);
        JTextArea evidence = new JTextArea(16, 72);
        evidence.setEditable(false); evidence.setLineWrap(true); evidence.setWrapStyleWord(true);
        evidence.setText(factory == null
                ? "Este motor no admite artefactos SQL en el sandbox integrado.\n"
                + "La ejecución queda bloqueada para proteger la base real. Usa H2 para una prueba local o configura el laboratorio Docker del motor."
                : type == DatabaseType.H2
                ? "Listo para ejecutar contra un destino H2 en memoria creado para esta prueba.\n"
                + "La conexión real no se reutiliza y el destino se cierra al finalizar."
                : type == DatabaseType.SQLITE
                ? "Listo para ejecutar contra un archivo SQLite temporal creado para esta prueba.\n"
                + "La conexión real no se reutiliza y el archivo temporal se elimina al finalizar."
                : "Listo para preparar un laboratorio " + type.displayName() + " aislado con Docker Compose.\n"
                + "AdisDB prepara automáticamente el Compose y credenciales locales; creará un proyecto temporal y lo eliminará al terminar.");
        content.add(new JScrollPane(evidence), BorderLayout.CENTER);
        JProgressBar progress = new JProgressBar(0, 3); progress.setStringPainted(true); progress.setVisible(false);
        content.add(progress, BorderLayout.SOUTH);
        dialog.add(content, BorderLayout.CENTER);
        JButton run = UiLanguage.button("Ejecutar sandbox"), approve = UiLanguage.button("Aprobar resultado"), close = UiLanguage.button("Cerrar");
        JButton report = UiLanguage.button("Ver informe…");
        report.setEnabled(false);
        final MigrationReviewReport.Run[] completed = new MigrationReviewReport.Run[1];
        report.addActionListener(event -> {
            if (completed[0] != null) MigrationReviewReportDialog.show(dialog, completed[0].markdown());
        });
        Runnable updateArtifactState = () -> {
            Path candidate;
            try { candidate = Path.of(folder.getText().trim()); }
            catch (Exception error) { candidate = null; }
            boolean valid = candidate != null && Files.isDirectory(candidate)
                    && Files.isRegularFile(candidate.resolve("up.sql"))
                    && Files.isRegularFile(candidate.resolve("verify.sql"));
            if (candidate == null || !Files.isDirectory(candidate)) {
                artifactStatus.setText("Selecciona una carpeta de migración válida.");
                artifactStatus.setForeground(new Color(170, 80, 70));
            } else if (!valid) {
                artifactStatus.setText("Faltan up.sql o verify.sql; down.sql es opcional para la limpieza compensatoria.");
                artifactStatus.setForeground(new Color(170, 80, 70));
            } else {
                artifactStatus.setText(Files.isRegularFile(candidate.resolve("down.sql"))
                        ? "Artefacto listo · up.sql · verify.sql · down.sql"
                        : "Artefacto listo · up.sql · verify.sql · limpieza manual (sin down.sql)");
                artifactStatus.setForeground(new Color(60, 130, 90));
            }
            run.setEnabled(factory != null && valid);
        };
        folder.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { changedUpdate(event); }
            public void removeUpdate(DocumentEvent event) { changedUpdate(event); }
            public void changedUpdate(DocumentEvent event) {
                completed[0] = null;
                approve.setEnabled(false);
                report.setEnabled(false);
                updateArtifactState.run();
            }
        });
        AtomicBoolean cancelRequested = new AtomicBoolean();
        AtomicReference<Thread> provisioning = new AtomicReference<>();
        Runnable requestCancel = () -> {
            if (folder.isEnabled()) {
                dialog.dispose();
                return;
            }
            cancelRequested.set(true);
            synchronized (provisioning) {
                Thread thread = provisioning.get();
                if (thread != null) thread.interrupt();
            }
            close.setEnabled(false);
            progress.setString("Cancelando y limpiando el laboratorio…");
        };
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) { requestCancel.run(); }
        });
        close.addActionListener(e -> requestCancel.run());
        approve.setEnabled(false);
        approve.addActionListener(e -> {
            var reviewed = completed[0];
            if (reviewed == null || !reviewed.evidence().success()) return;
            var result = reviewed.evidence();
            try {
                MigrationApprovalService.Approval approval = MigrationApprovalService.write(Path.of(result.artifact()), result, reviewed.hash());
                evidence.append("\n\nAprobación creada: " + approval.approvalHash());
                approve.setEnabled(false);
                if (approvalConsumer != null) approvalConsumer.accept(Path.of(result.artifact()).resolve("approval.json"));
            } catch (Exception error) {
                evidence.append("\n\nNo se pudo crear la aprobación: " + error.getMessage());
            }
        });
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
            if (!Files.isRegularFile(artifact.resolve("up.sql")) || !Files.isRegularFile(artifact.resolve("verify.sql"))) {
                evidence.setText("El artefacto debe contener up.sql y verify.sql. down.sql es opcional."); return;
            }
            cancelRequested.set(false);
            run.setEnabled(false); browse.setEnabled(false); folder.setEnabled(false);
            progress.setVisible(true); progress.setValue(0); progress.setIndeterminate(true);
            progress.setString("Preparando el laboratorio…");
            close.setText("Cancelar");
            completed[0] = null; approve.setEnabled(false); report.setEnabled(false);
            SwingWorker<MigrationReviewReport.Run, MigrationSandboxService.Progress> worker = new SwingWorker<>() {
                protected MigrationReviewReport.Run doInBackground() throws Exception {
                    return MigrationReviewReport.run(type, () -> {
                        synchronized (provisioning) {
                            provisioning.set(Thread.currentThread());
                        }
                        try {
                            if (cancelRequested.get()) throw new CancellationException();
                            return factory.open();
                        } finally {
                            synchronized (provisioning) {
                                provisioning.set(null);
                                if (cancelRequested.get()) Thread.interrupted();
                            }
                        }
                    }, artifact, cancelRequested::get, value -> publish(value));
                }
                protected void process(java.util.List<MigrationSandboxService.Progress> values) {
                    if (values.isEmpty() || cancelRequested.get()) return;
                    MigrationSandboxService.Progress last = values.get(values.size() - 1);
                    progress.setIndeterminate(false); progress.setValue(last.completed()); progress.setString(last.stage());
                }
                protected void done() {
                    try {
                        var reviewed = get();
                        completed[0] = reviewed;
                        var result = reviewed.evidence();
                        evidence.setText(format(result));
                        approve.setEnabled(result.success() && !cancelRequested.get());
                        report.setEnabled(true);
                        if (resultConsumer != null) resultConsumer.accept(result);
                    } catch (ExecutionException error) {
                        Throwable cause = error.getCause();
                        if ((cause instanceof InterruptedException || cause instanceof CancellationException)
                                && cause.getSuppressed().length == 0) {
                            evidence.setText("Ejecución cancelada.");
                        } else {
                            evidence.setText("No se pudo ejecutar el sandbox: " + Objects.toString(cause.getMessage(), cause.toString()));
                            for (Throwable failure : cause.getSuppressed()) evidence.append("\n" + failure.getMessage());
                        }
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    } finally {
                        folder.setEnabled(true);
                        updateArtifactState.run();
                        browse.setEnabled(true);
                        close.setEnabled(true);
                        close.setText("Cerrar");
                        progress.setVisible(false);
                    }
                }
            };
            worker.execute();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0)); actions.add(run); actions.add(approve); actions.add(report); actions.add(close);
        dialog.add(actions, BorderLayout.SOUTH);
        updateArtifactState.run();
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
