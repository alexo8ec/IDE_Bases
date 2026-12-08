package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MysqlStatementPerformance;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import static com.nexodb.util.I18n.tr;

final class MysqlStatementPerformanceDialog extends CenteredDialog {
    private final JdbcSession origin;
    private final JLabel status = new JLabel(" ");
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final DefaultTableModel rows = new DefaultTableModel(new Object[]{tr("Consulta normalizada"),
            tr("Ejecuciones"), tr("Total (ms)"), tr("Promedio (ms)"), tr("Filas examinadas"),
            tr("Sin índice"), tr("Sin índice adecuado"), tr("Errores")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
        @Override public Class<?> getColumnClass(int column) {
            return switch (column) { case 0 -> String.class; case 2, 3 -> Double.class; default -> Long.class; };
        }
    };

    MysqlStatementPerformanceDialog(Component owner, JdbcSession origin) {
        super(DialogPosition.owner(owner), tr("Rendimiento de consultas"), Dialog.ModalityType.MODELESS);
        this.origin = origin;
        var table = new JTable(rows);
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(380);
        var renderer = new DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", true);
        table.getColumnModel().getColumn(0).setCellRenderer(renderer);
        refresh.addActionListener(event -> load());
        var bottom = new JPanel(new BorderLayout(8, 0));
        status.putClientProperty("html.disable", true);
        status.addPropertyChangeListener("text", event -> status.setToolTipText(status.getText()));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(refresh, BorderLayout.EAST);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(950, 420);
        load();
    }

    private void load() {
        refresh.setEnabled(false);
        rows.setRowCount(0);
        status.setText(tr("Consultando Performance Schema…"));
        new SwingWorker<MysqlStatementPerformance.Report, Void>() {
            @Override protected MysqlStatementPerformance.Report doInBackground() throws Exception {
                return MysqlStatementPerformance.inspect(origin, origin.connection().getCatalog());
            }

            @Override protected void done() {
                if (!isDisplayable()) return;
                refresh.setEnabled(true);
                try {
                    var report = get();
                    for (var item : report.statements()) rows.addRow(new Object[]{item.query(), item.executions(),
                            item.totalMillis(), item.averageMillis(), item.rowsExamined(), item.noIndex(),
                            item.noGoodIndex(), item.errors()});
                    status.setText(report.database() + " · " + tr(report.capped() ? "100 consultas con mayor tiempo acumulado"
                            : rows.getRowCount() == 0 ? "Sin consultas registradas" : "Métricas acumuladas por el servidor"));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException failure) {
                    status.setText(failure.getCause().getMessage());
                }
            }
        }.execute();
    }
}
