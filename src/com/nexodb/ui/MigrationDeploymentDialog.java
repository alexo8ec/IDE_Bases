package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationEnvironmentPolicy;
import com.nexodb.db.MigrationService;
import com.nexodb.util.MigrationEnvironmentStore;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Final review gate shown immediately before applying pending migrations. */
final class MigrationDeploymentDialog extends CenteredDialog {
    record Decision(boolean accepted, String environment, JdbcSession targetSession, String review) {}
    private boolean accepted;
    private String environment = "staging";
    private JdbcSession selectedTarget;
    private boolean bindingMissing;
    private JLabel bindingLabel;
    private MigrationService.TargetReview targetReview;
    private SwingWorker<MigrationService.TargetReview, Void> reviewWorker;
    private final MigrationEnvironmentStore environmentStore = MigrationEnvironmentStore.configured();

    private MigrationDeploymentDialog(Component owner, JdbcSession session, Path root,
                                      List<MigrationService.Plan> pending, List<JdbcSession> availableSessions) {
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
        final int verifiedApprovals = protectedCount;
        JTable table = new JTable(model);
        table.setRowHeight(26);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(110);
        table.getColumnModel().getColumn(2).setPreferredWidth(150);
        content.add(new JScrollPane(table), BorderLayout.CENTER);

        List<JdbcSession> targets = new ArrayList<>();
        for (JdbcSession candidate : availableSessions == null ? List.<JdbcSession>of() : availableSessions) {
            if (candidate != null && candidate.isOpen() && targets.stream().noneMatch(item -> item == candidate)) targets.add(candidate);
        }
        if (targets.stream().noneMatch(item -> item == session)) targets.add(0, session);
        JComboBox<JdbcSession> targetChoice = new JComboBox<>(targets.toArray(JdbcSession[]::new));
        targetChoice.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                      boolean selected, boolean focused) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focused);
                if (value instanceof JdbcSession item) {
                    label.setText(item.profile().name() + " · " + item.profile().type().displayName()
                            + " · " + item.profile().host() + ":" + item.profile().port());
                }
                return label;
            }
        });
        targetChoice.setSelectedItem(session);
        selectedTarget = session;
        JComboBox<String> environmentChoice = new JComboBox<>(new String[]{tr("Laboratorio"), tr("Staging"), tr("Producción")});
        environmentChoice.setSelectedIndex(1);
        JCheckBox confirm = new JCheckBox(tr("Confirmo el ambiente destino y la revisión del SQL"));
        JTextField productionConfirmation = new JTextField(14);
        productionConfirmation.setToolTipText(tr("Escribe PRODUCCION para habilitar una promoción de producción."));
        JLabel productionPrompt = new JLabel(tr("Confirmación de producción:") + " ");
        JPanel productionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        productionRow.add(productionPrompt);
        productionRow.add(productionConfirmation);
        JLabel policyLabel = new JLabel(" ");
        policyLabel.setFont(policyLabel.getFont().deriveFont(policyLabel.getFont().getSize2D() - 1f));
        JLabel reviewLabel = new JLabel(tr("Revisa el esquema del destino antes de aplicar."));
        JLabel targetLabel = new JLabel("<html><b>" + tr("Conexión destino") + ":</b> " + escape(targetText(session))
                + "<br><b>" + tr("Migraciones") + ":</b> " + pending.size()
                + " &nbsp; <b>" + tr("Aprobaciones verificadas") + ":</b> " + verifiedApprovals + "</html>");
        JPanel review = new JPanel(new BorderLayout(8, 4));
        JPanel environmentPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        environmentPanel.add(new JLabel(tr("Ambiente de promoción: ") + " "));
        environmentPanel.add(environmentChoice);
        environmentPanel.add(Box.createHorizontalStrut(12));
        environmentPanel.add(new JLabel(tr("Conexión: ") + " "));
        environmentPanel.add(targetChoice);
        bindingLabel = new JLabel(" ");
        bindingLabel.setFont(bindingLabel.getFont().deriveFont(bindingLabel.getFont().getSize2D() - 1f));
        review.add(targetLabel, BorderLayout.NORTH);
        review.add(environmentPanel, BorderLayout.CENTER);
        JPanel confirmation = new JPanel(new BorderLayout(4, 2));
        JButton clearBinding = UiLanguage.button("Desvincular");
        clearBinding.setVisible(false);
        JPanel bindingRow = new JPanel(new BorderLayout(4, 0));
        bindingRow.add(bindingLabel, BorderLayout.CENTER);
        bindingRow.add(clearBinding, BorderLayout.EAST);
        JPanel policyDetails = new JPanel();
        policyDetails.setLayout(new BoxLayout(policyDetails, BoxLayout.Y_AXIS));
        policyDetails.add(bindingRow);
        policyDetails.add(reviewLabel);
        policyDetails.add(policyLabel);
        policyDetails.add(productionRow);
        confirmation.add(policyDetails, BorderLayout.NORTH);
        confirmation.add(confirm, BorderLayout.SOUTH);
        review.add(confirmation, BorderLayout.SOUTH);
        content.add(review, BorderLayout.SOUTH);
        add(content, BorderLayout.CENTER);

        JButton cancel = UiLanguage.button("Cancelar"), apply = UiLanguage.button("Aplicar migraciones");
        JButton inspectTarget = UiLanguage.button("Revisar destino");
        apply.setIcon(IconFactory.of(IconFactory.Kind.COMMIT, 16));
        cancel.setIcon(IconFactory.of(IconFactory.Kind.CLOSE, 16));
        apply.setEnabled(false);
        Runnable invalidateReview = () -> {
            if (reviewWorker != null) reviewWorker.cancel(true);
            reviewWorker = null;
            targetReview = null;
            confirm.setSelected(false);
            reviewLabel.setText(tr("Revisa el esquema del destino antes de aplicar."));
            reviewLabel.setToolTipText(null);
        };
        Runnable refreshBinding = () -> {
            boolean reviewing = reviewWorker != null;
            targetChoice.setEnabled(!reviewing);
            environmentChoice.setEnabled(!reviewing);
            confirm.setEnabled(!reviewing);
            productionConfirmation.setEnabled(!reviewing);
            clearBinding.setEnabled(!reviewing);
            if (reviewing) {
                inspectTarget.setEnabled(false);
                apply.setEnabled(false);
                return;
            }
            String bound = environmentStore.profileId(environment);
            bindingMissing = false;
            if (bound.isBlank()) {
                bindingLabel.setText(tr("Sin perfil vinculado; al confirmar se guardará este destino para el ambiente."));
                bindingLabel.setForeground(UIManager.getColor("Label.foreground"));
                if (selectedTarget == null || !targets.contains(selectedTarget)) {
                    targetChoice.setSelectedItem(session);
                    selectedTarget = session;
                }
            } else {
                JdbcSession linked = targets.stream().filter(item -> bound.equals(item.profile().id())).findFirst().orElse(null);
                if (linked == null) {
                    bindingMissing = true;
                    bindingLabel.setText(tr("El perfil vinculado no está abierto. Conéctalo antes de promover: ") + bound);
                    bindingLabel.setForeground(new Color(190, 75, 25));
                } else {
                    if (targetChoice.getSelectedItem() != linked) targetChoice.setSelectedItem(linked);
                    selectedTarget = linked;
                    bindingLabel.setText(tr("Perfil vinculado verificado para este ambiente."));
                    bindingLabel.setForeground(new Color(35, 125, 85));
                }
            }
            clearBinding.setVisible(bindingMissing);
            MigrationEnvironmentPolicy.Evaluation policy = policy(environment, selectedTarget, pending.size(), verifiedApprovals,
                    confirm.isSelected(), productionConfirmation.getText());
            policyLabel.setText(policy.allowed() ? tr("Política del ambiente verificada.")
                    : tr("Bloqueado: ") + policy.blockers().get(0));
            policyLabel.setForeground(policy.allowed() ? new Color(35, 125, 85) : new Color(190, 75, 25));
            productionRow.setVisible(MigrationEnvironmentPolicy.PRODUCCION.equals(environment));
            inspectTarget.setEnabled(!bindingMissing && reviewWorker == null && selectedTarget != null && selectedTarget.isOpen());
            apply.setEnabled(policy.allowed() && !bindingMissing && targetReview != null && reviewWorker == null);
        };
        clearBinding.addActionListener(event -> {
            invalidateReview.run();
            environmentStore.clear(environment);
            refreshBinding.run();
        });
        environmentChoice.addActionListener(event -> {
            invalidateReview.run();
            int index = environmentChoice.getSelectedIndex();
            environment = index == 0 ? "laboratorio" : index == 2 ? "produccion" : "staging";
            if ("produccion".equals(environment)) {
                apply.setToolTipText(tr("La producción requiere confirmación explícita del ambiente."));
            } else apply.setToolTipText(null);
            refreshBinding.run();
        });
        targetChoice.addActionListener(event -> {
            Object selected = targetChoice.getSelectedItem();
            if (selected instanceof JdbcSession targetSession) {
                if (selectedTarget != targetSession) invalidateReview.run();
                targetLabel.setText("<html><b>" + tr("Conexión destino") + ":</b> " + escape(targetText(targetSession))
                        + "<br><b>" + tr("Migraciones") + ":</b> " + pending.size()
                        + " &nbsp; <b>" + tr("Aprobaciones verificadas") + ":</b> " + verifiedApprovals + "</html>");
                selectedTarget = targetSession;
                refreshBinding.run();
            }
        });
        DocumentListener policyInput = new DocumentListener() {
            private void update() { refreshBinding.run(); }
            @Override public void insertUpdate(DocumentEvent event) { update(); }
            @Override public void removeUpdate(DocumentEvent event) { update(); }
            @Override public void changedUpdate(DocumentEvent event) { update(); }
        };
        productionConfirmation.getDocument().addDocumentListener(policyInput);
        confirm.addActionListener(event -> refreshBinding.run());
        List<String> expectedVersions = pending.stream().map(item -> item.migration().version()).toList();
        inspectTarget.addActionListener(event -> {
            invalidateReview.run();
            JdbcSession target = selectedTarget;
            String reviewedEnvironment = environment;
            reviewLabel.setText(tr("Leyendo la estructura del destino…"));
            reviewWorker = new SwingWorker<>() {
                @Override protected MigrationService.TargetReview doInBackground() throws Exception {
                    return MigrationService.reviewTarget(target.connection(), target.profile().type(), root, reviewedEnvironment);
                }

                @Override protected void done() {
                    if (reviewWorker != this || !isDisplayable()) return;
                    reviewWorker = null;
                    try {
                        var completed = get();
                        if (!expectedVersions.equals(completed.versions())) {
                            reviewLabel.setText(tr("Las migraciones pendientes difieren. Abre el plan en la conexión destino."));
                        } else {
                            targetReview = completed;
                            reviewLabel.setText(tr("Huella del destino revisada") + " · " + completed.fingerprint().substring(0, 12));
                            reviewLabel.setToolTipText(completed.fingerprint());
                        }
                    } catch (Exception failure) {
                        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                        reviewLabel.setText(tr("No se pudo revisar el destino."));
                        reviewLabel.setToolTipText(cause.getMessage());
                    }
                    refreshBinding.run();
                }
            };
            refreshBinding.run();
            reviewWorker.execute();
        });
        apply.addActionListener(event -> {
            MigrationEnvironmentPolicy.Evaluation policy = policy(environment, selectedTarget, pending.size(), verifiedApprovals,
                    confirm.isSelected(), productionConfirmation.getText());
            if (policy.allowed() && !bindingMissing && targetReview != null) { accepted = true; dispose(); }
        });
        cancel.addActionListener(event -> dispose());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        actions.add(cancel); actions.add(inspectTarget); actions.add(apply);
        add(actions, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(apply);
        pack();
        refreshBinding.run();
    }

    static Decision show(Component owner, JdbcSession session, Path root, List<MigrationService.Plan> pending,
                         List<JdbcSession> availableSessions) {
        if (pending == null || pending.isEmpty()) return new Decision(false, "", session, null);
        MigrationDeploymentDialog dialog = new MigrationDeploymentDialog(owner, session, root, pending, availableSessions);
        dialog.setVisible(true);
        JdbcSession target = dialog.selectedTarget == null ? session : dialog.selectedTarget;
        if (dialog.reviewWorker != null) dialog.reviewWorker.cancel(true);
        if (dialog.accepted) MigrationEnvironmentStore.configured().bind(dialog.environment, target.profile());
        return new Decision(dialog.accepted, dialog.environment, target,
                dialog.targetReview == null ? null : dialog.targetReview.fingerprint());
    }

    private static String targetText(JdbcSession session) {
        return session.profile().name() + " · " + session.profile().type().name()
                + " · " + session.profile().host() + ":" + session.profile().port();
    }

    private static MigrationEnvironmentPolicy.Evaluation policy(String environment, JdbcSession target, int pending,
                                                                 int protectedApprovals, boolean confirmed, String phrase) {
        return MigrationEnvironmentPolicy.evaluate(environment, target, pending, protectedApprovals, confirmed, phrase);
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
