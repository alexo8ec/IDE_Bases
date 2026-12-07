package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.PostgresLockMonitor;
import com.nexodb.db.PostgresLockMonitor.Edge;
import com.nexodb.db.PostgresLockMonitor.Snapshot;
import com.nexodb.db.SqlTransferControl;
import java.awt.BorderLayout;
import java.awt.Font;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import static com.nexodb.util.I18n.tr;

final class PostgresLockMonitorPanel extends JPanel {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);
    private final JdbcSession origin;
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final JButton cancel = UiLanguage.button("Cancelar");
    private final JLabel scope = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JLabel detail = new JLabel(" ");
    private final WaitsModel model = new WaitsModel();
    private final JTable table = new JTable(model);
    private SqlTransferControl active;
    private boolean disposed;

    PostgresLockMonitorPanel(JdbcSession origin) {
        super(new BorderLayout(0, 10));
        this.origin = Objects.requireNonNull(origin);
        setName("postgres-lock-monitor");
        setBorder(new EmptyBorder(12, 14, 12, 14));

        var title = new JLabel(tr("Bloqueos de PostgreSQL"), IconFactory.of(IconFactory.Kind.LOCK, 18), SwingConstants.LEADING);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 4));
        refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH, 16));
        cancel.setIcon(IconFactory.of(IconFactory.Kind.CANCEL, 16));
        var header = new JPanel(new BorderLayout(8, 4));
        header.add(title, BorderLayout.WEST);
        header.add(UiDesign.controlGroup(8, refresh, cancel), BorderLayout.EAST);
        header.add(scope, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        table.setName("postgres-lock-waits");
        table.getAccessibleContext().setAccessibleName(tr("Consultas en espera y sesiones que bloquean"));
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getSelectionModel().addListSelectionListener(event -> select());
        add(new JScrollPane(table), BorderLayout.CENTER);

        var footer = new JPanel(new BorderLayout(0, 4));
        footer.add(detail, BorderLayout.NORTH);
        footer.add(status, BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
        refresh.addActionListener(event -> load());
        cancel.addActionListener(event -> cancelRead());
        load();
    }

    JdbcSession origin() { return origin; }

    void disposePanel() {
        disposed = true;
        cancelRead();
    }

    private void load() {
        if (disposed || active != null || !origin.isOpen()) return;
        active = new SqlTransferControl();
        var control = active;
        refresh.setEnabled(false);
        cancel.setEnabled(true);
        status.setText(tr("Consultando bloqueos…"));
        new SwingWorker<Snapshot, Void>() {
            @Override protected Snapshot doInBackground() throws Exception {
                return PostgresLockMonitor.inspect(origin, control);
            }

            @Override protected void done() {
                if (disposed) return;
                try {
                    var snapshot = get();
                    if (control.cancelled()) status.setText(tr("Lectura cancelada. Se conserva la última muestra."));
                    else show(snapshot);
                } catch (ExecutionException failure) {
                    if (control.cancelled()) status.setText(tr("Lectura cancelada. Se conserva la última muestra."));
                    else showFailure(failure.getCause());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    active = null;
                    refresh.setEnabled(origin.isOpen());
                    cancel.setEnabled(false);
                }
            }
        }.execute();
    }

    private void showFailure(Throwable failure) {
        String state = failure instanceof java.sql.SQLException sql ? Objects.toString(sql.getSQLState(), "") : "";
        switch (state) {
            case "42501" -> {
                model.update(List.of());
                scope.setText(" ");
                scope.setToolTipText(null);
                select();
                status.setText(tr("El rol activo o sus permisos impiden leer los bloqueos."));
            }
            case "HY010" -> status.setText(tr("Abre el monitor desde otra sesión de la base mientras esta ejecuta SQL."));
            default -> status.setText(tr("No se pudieron leer los bloqueos. Comprueba la conexión y vuelve a intentar."));
        }
        status.setToolTipText(status.getText());
    }

    private void show(Snapshot snapshot) {
        scope.setText(tr("Base %s · Rol %s · Muestra %s", snapshot.database(), snapshot.role(), TIME.format(snapshot.sampledAt())));
        scope.setToolTipText(scope.getText());
        model.update(snapshot.edges());
        if (model.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
        else select();
        String message = model.getRowCount() == 0 ? tr("Sin esperas de bloqueo visibles.") : tr("Bloqueos observados: %s", model.getRowCount());
        if (!snapshot.allSessionsVisible()) message += " " + tr("Visibilidad limitada por el rol.");
        if (snapshot.capped()) message += " " + tr("Se alcanzó el límite de la muestra.");
        status.setText(message);
        status.setToolTipText(message);
    }

    private void select() {
        int row = table.getSelectedRow();
        if (row < 0) {
            detail.setText(" ");
        } else {
            Edge edge = model.edges.get(table.convertRowIndexToModel(row));
            String blocker = edge.blockingPid() == 0 ? tr("Transacción preparada") : Objects.toString(edge.blockingRole(), "—");
            detail.setText(tr("Rol en espera %s · Rol que bloquea %s", Objects.toString(edge.waitingRole(), "—"), blocker));
        }
        detail.setToolTipText(detail.getText());
    }

    private void cancelRead() {
        if (active == null || !cancel.isEnabled()) return;
        cancel.setEnabled(false);
        CompletableFuture.runAsync(active::cancel);
    }

    private static final class WaitsModel extends AbstractTableModel {
        private final String[] names = {tr("PID en espera"), tr("PID que bloquea"), tr("Evento"), tr("Consulta activa (ms)")};
        private List<Edge> edges = List.of();
        void update(List<Edge> replacement) { edges = replacement; fireTableDataChanged(); }
        @Override public int getRowCount() { return edges.size(); }
        @Override public int getColumnCount() { return names.length; }
        @Override public String getColumnName(int index) { return names[index]; }
        @Override public Class<?> getColumnClass(int index) { return index == 2 ? String.class : Long.class; }
        @Override public Object getValueAt(int row, int column) {
            var edge = edges.get(row);
            return switch (column) {
                case 0 -> (long) edge.waitingPid();
                case 1 -> (long) edge.blockingPid();
                case 2 -> edge.waitEvent();
                case 3 -> edge.queryAgeMillis();
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }
}
