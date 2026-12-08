package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.SqlServerAgent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.util.EnumMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

import static com.nexodb.util.I18n.tr;

final class SqlServerAgentDialog extends CenteredDialog {
    private final JdbcSession origin;
    private final DefaultTableModel rows = new DefaultTableModel(new Object[]{tr("Trabajo"), tr("Habilitado"),
            tr("Actividad"), tr("Último resultado")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable table = new JTable(rows);
    private final JLabel status = new JLabel(" ");
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final JButton history = UiLanguage.button("Historial");
    private final EnumMap<SqlServerAgent.Action, JButton> actions = new EnumMap<>(SqlServerAgent.Action.class);
    private SqlServerAgent.Inventory inventory;
    private boolean busy;

    SqlServerAgentDialog(Component owner, JdbcSession origin) {
        super(DialogPosition.owner(owner), "SQL Server Agent", Dialog.ModalityType.APPLICATION_MODAL);
        this.origin = origin;
        var toolbar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        toolbar.add(refresh);
        toolbar.add(history);
        for (var action : SqlServerAgent.Action.values()) {
            var button = UiLanguage.button(label(action));
            button.addActionListener(event -> confirm(action));
            actions.put(action, button);
            toolbar.add(button);
        }
        refresh.addActionListener(event -> load());
        history.addActionListener(event -> openHistory());
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getSelectionModel().addListSelectionListener(event -> updateActions());
        status.putClientProperty("html.disable", true);
        status.addPropertyChangeListener("text", event -> status.setToolTipText(status.getText()));
        add(toolbar, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(700, 420);
        load();
    }

    private void load() {
        work(() -> SqlServerAgent.inspect(origin), value -> {
            inventory = value;
            rows.setRowCount(0);
            for (var job : value.jobs()) rows.addRow(new Object[]{job.name(), job.enabled() ? tr("Sí") : tr("No"),
                    activity(job.activity()), outcome(job.lastOutcome())});
            status.setText(value.scope().server() + " · " + value.scope().login());
        });
    }

    private void openHistory() {
        var job = selected();
        if (job == null) return;
        var scope = inventory.scope();
        work(() -> SqlServerAgent.history(origin, scope, job.id()), entries -> {
            var report = new JTextArea(18, 62);
            report.setEditable(false);
            report.setLineWrap(true);
            report.setWrapStyleWord(true);
            for (var item : entries) report.append(String.format(java.util.Locale.ROOT, "%08d %06d · %s · %s%n%s%n%n",
                    item.date(), item.time(), outcome(item.outcome()), item.name(), item.message()));
            if (entries.isEmpty()) report.setText(tr("Sin entradas de historial."));
            report.setCaretPosition(0);
            JOptionPane.showMessageDialog(this, new JScrollPane(report), tr("Historial") + " · " + job.name(), JOptionPane.PLAIN_MESSAGE);
        });
    }

    private void confirm(SqlServerAgent.Action action) {
        var job = selected();
        if (job == null) return;
        var review = SqlServerAgent.review(inventory, job, action);
        if (!Confirmations.ask(this, label(action), review.scope().server() + " · " + review.scope().login()
                + "\n" + review.job().name())) return;
        work(() -> { SqlServerAgent.apply(origin, review); return null; }, ignored -> {
            status.setText(tr("Solicitud enviada a SQL Server Agent."));
            load();
        });
    }

    private <T> void work(Callable<T> operation, Consumer<T> complete) {
        if (busy) return;
        busy = true;
        updateActions();
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return operation.call(); }
            @Override protected void done() {
                busy = false;
                if (!isDisplayable()) return;
                try { complete.accept(get()); }
                catch (ExecutionException error) { status.setText(error.getCause().getMessage()); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                updateActions();
            }
        }.execute();
    }

    private SqlServerAgent.Job selected() {
        int row = table.getSelectedRow();
        return row < 0 || inventory == null ? null : inventory.jobs().get(table.convertRowIndexToModel(row));
    }

    private void updateActions() {
        var job = selected();
        refresh.setEnabled(!busy);
        history.setEnabled(!busy && job != null);
        actions.forEach((action, button) -> button.setEnabled(!busy && job != null && !origin.profile().readOnly()
                && switch (action) {
                    case START -> job.activity() == 4;
                    case STOP -> job.activity() != 4;
                    case ENABLE -> !job.enabled();
                    case DISABLE -> job.enabled();
                }));
    }

    private static String label(SqlServerAgent.Action action) { return switch (action) {
        case START -> "Iniciar trabajo";
        case STOP -> "Detener trabajo";
        case ENABLE -> "Habilitar trabajo";
        case DISABLE -> "Deshabilitar trabajo";
    }; }

    private static String activity(int state) { return switch (state) {
        case 1 -> tr("Ejecutando");
        case 2 -> tr("Esperando");
        case 3 -> tr("Reintentando");
        case 4 -> tr("Inactivo");
        case 7 -> tr("Finalizando");
        default -> Integer.toString(state);
    }; }

    private static String outcome(int state) { return switch (state) {
        case 0 -> tr("Falló");
        case 1 -> tr("Completado");
        case 2 -> tr("Reintento");
        case 3 -> tr("Cancelado");
        case 4 -> tr("En curso");
        default -> "—";
    }; }
}
