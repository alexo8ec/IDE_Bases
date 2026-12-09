package com.nexodb.ui;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.nexodb.util.I18n.tr;

final class MigrationReviewReportDialog {
    private MigrationReviewReportDialog() {}

    static void show(Component owner, String markdown) {
        Window parent = owner instanceof Window topLevel ? topLevel : SwingUtilities.getWindowAncestor(owner);
        var window = new JDialog(parent, tr("Informe para revisión"),
                Dialog.ModalityType.APPLICATION_MODAL);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        var preview = new JTextArea(markdown, 22, 65);
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, preview.getFont().getSize()));
        preview.setEditable(false);
        preview.setCaretPosition(0);
        content.add(new JLabel(tr("Revisa el SQL y sus valores antes de compartir el informe.")), BorderLayout.NORTH);
        content.add(new JScrollPane(preview), BorderLayout.CENTER);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var copy = UiLanguage.button("Copiar Markdown");
        var save = UiLanguage.button("Guardar Markdown…");
        var close = UiLanguage.button("Cerrar");
        copy.addActionListener(event -> {
            try { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(markdown), null); }
            catch (IllegalStateException error) { showFailure(window); }
        });
        save.addActionListener(event -> {
            var chooser = new JFileChooser();
            chooser.setFileFilter(new FileNameExtensionFilter("Markdown (*.md)", "md"));
            chooser.setSelectedFile(Path.of("revision-migracion.md").toFile());
            if (chooser.showSaveDialog(window) != JFileChooser.APPROVE_OPTION) return;
            Path file = chooser.getSelectedFile().toPath();
            if (!file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                file = file.resolveSibling(file.getFileName() + ".md");
            }
            if (Files.exists(file) && !Confirmations.ask(window, tr("Reemplazar archivo"), file.getFileName().toString())) return;
            try { Files.writeString(file, markdown); }
            catch (java.io.IOException error) { showFailure(window); }
        });
        close.addActionListener(event -> window.dispose());
        actions.add(copy); actions.add(save); actions.add(close);
        content.add(actions, BorderLayout.SOUTH);
        window.setContentPane(content);
        window.pack();
        window.setLocationRelativeTo(owner);
        window.setVisible(true);
    }

    private static void showFailure(Component owner) {
        JOptionPane.showMessageDialog(owner, tr("No se pudo copiar o guardar el informe."),
                tr("Informe para revisión"), JOptionPane.ERROR_MESSAGE);
    }
}
