package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationService;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.nio.file.Path;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Final review gate shown immediately before applying pending migrations. */
final class MigrationDeploymentDialog extends CenteredDialog {
    record Decision(boolean accepted, String environment) {}
    private boolean accepted;
    private String environment = "staging";

    private MigrationDeploymentDialog(Component owner, JdbcSession session, Path root,
                                      List<MigrationService.Plan> pending) {
        super(DialogPosition.owner(owner), tr("Revisión final de despliegue"), ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(680, 430));
        setLayout(new BorderLayout(12, 12));
        JPanel content = new JPanel(new BorderLayout(10, 10));
        content.setBorder(BorderFactory.createEmptyBorder(14, 16, 8, 16));
        JLabel title = new JLabel(tr("Revisión final antes de aplicar cambios"));
        title.setFont(title.getFont().deriveFont(Font.BOLD, 17f));
        content.add(title, BorderLayout.NORTH);

        int protectedCount = 0;
        DefaultTableModel model = new DefaultTableModel(new Object[]{tr("Versión"), tr("Descripción"), tr("Control")}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        for (MigrationService.Plan item : pending) {
            MigrationService.Migration migration = item.migration();
            if (migration == null) continue;
            boolean protectedArtifact = MigrationApprovalService.isProtectedArtifact(migration.file().getParent());
            if (protectedArtifact) protectedCount++;
            model.addRow(new Object[]{migration.version(), migration.description(),
                    protectedArtifact ? tr("Sandbox aprobado") : tr("Migración heredada")});
        }
        JTable table = new JTable(model);
        table.setRowHeight(26);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(110);
        table.getColumnModel().getColumn(2).setPreferredWidth(150);
        content.add(new JScrollPane(table), BorderLayout.CENTER);

        String target = session.profile().name() + " · " + session.profile().type().name()
                + " · " + session.profile().host() + ":" + session.profile().port();
        JComboBox<String> environmentChoice = new JComboBox<>(new String[]{tr("Laboratorio"), tr("Staging"), tr("Producción")});
        environmentChoice.setSelectedIndex(1);
        JCheckBox confirm = new JCheckBox(tr("Confirmo el ambiente destino y la revisión del SQL"));
        JLabel targetLabel = new JLabel("<html><b>" + tr("Conexión") + ":</b> " + escape(target)
                + "<br><b>" + tr("Migraciones") + ":</b> " + pending.size()
                + " &nbsp; <b>" + tr("Aprobaciones verificadas") + ":</b> " + protectedCount + "</html>");
        JPanel review = new JPanel(new BorderLayout(8, 4));
        JPanel environmentPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        environmentPanel.add(new JLabel(tr("Ambiente de promoción: ") + " "));
        environmentPanel.add(environmentChoice);
        review.add(targetLabel, BorderLayout.NORTH);
        review.add(environmentPanel, BorderLayout.CENTER);
        review.add(confirm, BorderLayout.SOUTH);
        content.add(review, BorderLayout.SOUTH);
        add(content, BorderLayout.CENTER);

        JButton cancel = UiLanguage.button("Cancelar"), apply = UiLanguage.button("Aplicar migraciones");
        apply.setIcon(IconFactory.of(IconFactory.Kind.COMMIT, 16));
        cancel.setIcon(IconFactory.of(IconFactory.Kind.CLOSE, 16));
        apply.setEnabled(false);
        confirm.addActionListener(event -> apply.setEnabled(confirm.isSelected()));
        environmentChoice.addActionListener(event -> {
            int index = environmentChoice.getSelectedIndex();
            environment = index == 0 ? "laboratorio" : index == 2 ? "produccion" : "staging";
            if ("produccion".equals(environment)) {
                apply.setToolTipText(tr("La producción requiere confirmación explícita del ambiente."));
            } else apply.setToolTipText(null);
        });
        apply.addActionListener(event -> { if (confirm.isSelected()) { accepted = true; dispose(); } });
        cancel.addActionListener(event -> dispose());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        actions.add(cancel); actions.add(apply);
        add(actions, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(apply);
        pack();
    }

    static Decision show(Component owner, JdbcSession session, Path root, List<MigrationService.Plan> pending) {
        if (pending == null || pending.isEmpty()) return new Decision(false, "");
        MigrationDeploymentDialog dialog = new MigrationDeploymentDialog(owner, session, root, pending);
        dialog.setVisible(true);
        return new Decision(dialog.accepted, dialog.environment);
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
