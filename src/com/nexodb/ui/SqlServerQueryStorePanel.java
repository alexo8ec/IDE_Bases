package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryPlan;
import com.nexodb.db.SqlServerQueryStore;
import com.nexodb.db.SqlServerQueryStore.Metric;
import com.nexodb.db.SqlServerQueryStore.Snapshot;
import com.nexodb.model.DatabaseType;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import static com.nexodb.util.I18n.tr;

final class SqlServerQueryStorePanel extends JPanel {
    record HistoricalPlan(String database, long planId, String statement, QueryPlan.Result parsed) {}

    private enum Window {
        HOUR(1, "Última hora"), DAY(24, "Últimas 24 horas"), WEEK(168, "Últimos 7 días");

        final int hours;
        final String label;
        Window(int hours, String label) { this.hours = hours; this.label = label; }
        @Override public String toString() { return tr(label); }
    }

    private final JdbcSession origin;
    private final Consumer<HistoricalPlan> openPlan;
    private final Consumer<QueryStorePlanComparisonPanel.Request> openComparison;
    private final JLabel details = new JLabel();
    private final JLabel status = new JLabel(" ");
    private final JComboBox<Window> period = new JComboBox<>(Window.values());
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final JButton showSql = UiLanguage.button("Ver SQL capturado");
    private final JButton showPlan = UiLanguage.button("Último plan registrado");
    private final JButton comparePlans = UiLanguage.button("Comparar planes");
    private final MetricsModel model = new MetricsModel();
    private final JTable table = new JTable(model);
    private SwingWorker<?, Void> worker;
    private Snapshot snapshot;
    private boolean disposed;

    SqlServerQueryStorePanel(JdbcSession origin, Consumer<HistoricalPlan> openPlan,
                             Consumer<QueryStorePlanComparisonPanel.Request> openComparison) {
        super(new BorderLayout(8, 8));
        this.origin = Objects.requireNonNull(origin);
        this.openPlan = Objects.requireNonNull(openPlan);
        this.openComparison = Objects.requireNonNull(openComparison);
        setName("sql-server-query-store");
        setBorder(new EmptyBorder(10, 10, 10, 10));

        period.setSelectedItem(Window.DAY);
        period.setToolTipText(tr("Los totales incluyen los intervalos agregados con actividad dentro del periodo."));
        var actions = new JPanel(new com.nexodb.reporting.ui.WrapLayout());
        var range = new JLabel(tr("Intervalo"));
        range.setLabelFor(period);
        actions.add(range);
        actions.add(period);
        refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH, 16));
        refresh.addActionListener(event -> load());
        actions.add(refresh);
        showSql.setIcon(IconFactory.of(IconFactory.Kind.SQL, 16));
        showSql.addActionListener(event -> openCapturedSql());
        actions.add(showSql);
        showPlan.setIcon(IconFactory.of(IconFactory.Kind.DIAGRAM, 16));
        showPlan.addActionListener(event -> openLatestPlan());
        actions.add(showPlan);
        comparePlans.setIcon(IconFactory.of(IconFactory.Kind.COMPARE, 16));
        comparePlans.addActionListener(event -> {
            var metric = selectedMetric();
            if (metric == null || metric.plans() < 2 || worker != null) return;
            openComparison.accept(new QueryStorePlanComparisonPanel.Request(snapshot.scope(), metric.queryId(),
                    ((Window) period.getSelectedItem()).hours));
        });
        actions.add(comparePlans);
        var header = new JPanel(new BorderLayout(0, 4));
        header.add(actions, BorderLayout.NORTH);
        header.add(details, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        table.setName("query-store-metrics");
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getSelectionModel().addListSelectionListener(event -> updateActions());
        table.setRowHeight(26);
        int[] widths = {96, 108, 70, 150, 140, 125, 200};
        for (int column = 0; column < widths.length; column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(widths[column]);
        }
        table.setDefaultRenderer(OffsetDateTime.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                                      boolean focus, int row, int column) {
                String formatted = value instanceof OffsetDateTime time
                        ? time.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.MEDIUM)
                                .withLocale(com.nexodb.util.I18n.locale())) : "";
                return super.getTableCellRendererComponent(table, formatted, selected, focus, row, column);
            }
        });
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        period.addActionListener(event -> load());
        load();
    }

    JdbcSession origin() { return origin; }

    @Override public void removeNotify() {
        disposed = true;
        if (worker != null) worker.cancel(true);
        super.removeNotify();
    }

    private void load() {
        if (disposed || worker != null || !origin.isOpen()) return;
        int hours = ((Window) period.getSelectedItem()).hours;
        status.setText(tr("Leyendo Query Store en segundo plano…"));
        worker = new SwingWorker<Snapshot, Void>() {
            @Override protected Snapshot doInBackground() throws Exception {
                return SqlServerQueryStore.inspect(origin, hours, 100);
            }

            @Override protected void done() {
                try {
                    if (disposed || isCancelled()) return;
                    snapshot = get();
                    model.setMetrics(snapshot.metrics());
                    var options = snapshot.options();
                    details.setText(tr("%s · Estado %s · %s de %s MB", snapshot.scope().database(),
                            stateLabel(options.actualState()), options.usedMegabytes(), options.limitMegabytes()));
                    details.setToolTipText(tr("Estado configurado %s · Código de solo lectura %s",
                            stateLabel(options.desiredState()), options.readOnlyReason()));
                    if ("OFF".equals(options.actualState())) {
                        status.setText(tr("Query Store está desactivado en esta base."));
                    } else if (snapshot.metrics().isEmpty()) {
                        status.setText(tr("Sin ejecuciones completadas para este intervalo."));
                    } else {
                        status.setText(tr("%s consultas · orden inicial por duración total · intervalos agregados",
                                snapshot.metrics().size()));
                    }
                } catch (InterruptedException | ExecutionException error) {
                    clearReport();
                    status.setText(diagnostic(error));
                } finally {
                    worker = null;
                    updateActions();
                }
            }
        };
        updateActions();
        worker.execute();
    }

    private void openCapturedSql() {
        if (snapshot == null || worker != null || table.getSelectedRow() < 0) return;
        var scope = snapshot.scope();
        long queryId = snapshot.metrics().get(table.convertRowIndexToModel(table.getSelectedRow())).queryId();
        worker = new SwingWorker<String, Void>() {
            @Override protected String doInBackground() throws Exception {
                return SqlServerQueryStore.capturedSql(origin, scope, queryId);
            }

            @Override protected void done() {
                try {
                    if (disposed || isCancelled()) return;
                    String sql = get();
                    if (sql == null) {
                        status.setText(tr("SQL capturado no disponible o restringido por el servidor."));
                        return;
                    }
                    var body = new JTextArea(sql, 17, 60);
                    body.setCaretPosition(0);
                    body.setEditable(false);
                    body.setFont(new Font(Font.MONOSPACED, Font.PLAIN, body.getFont().getSize()));
                    body.setLineWrap(true);
                    body.setWrapStyleWord(true);
                    JOptionPane.showMessageDialog(DialogPosition.owner(SqlServerQueryStorePanel.this),
                            new JScrollPane(body), tr("SQL capturado · consulta %s", queryId),
                            JOptionPane.PLAIN_MESSAGE);
                } catch (InterruptedException | ExecutionException error) {
                    clearReport();
                    status.setText(diagnostic(error));
                } finally {
                    worker = null;
                    updateActions();
                }
            }
        };
        updateActions();
        worker.execute();
    }

    private void openLatestPlan() {
        if (snapshot == null || worker != null || table.getSelectedRow() < 0) return;
        var scope = snapshot.scope();
        long queryId = snapshot.metrics().get(table.convertRowIndexToModel(table.getSelectedRow())).queryId();
        status.setText(tr("Leyendo el plan histórico…"));
        worker = new SwingWorker<HistoricalPlan, Void>() {
            @Override protected HistoricalPlan doInBackground() throws Exception {
                var plan = SqlServerQueryStore.latestPlan(origin, scope, queryId);
                if (plan == null) return null;
                return new HistoricalPlan(scope.database(), plan.planId(), plan.statement(),
                        QueryPlan.parse(DatabaseType.SQLSERVER, plan.xml(), false, 0));
            }

            @Override protected void done() {
                try {
                    if (disposed || isCancelled()) return;
                    HistoricalPlan plan = get();
                    if (plan != null) {
                        openPlan.accept(plan);
                        status.setText(tr("Plan histórico abierto."));
                    } else {
                        status.setText(tr("El plan no está disponible, está restringido o excede el límite de lectura."));
                    }
                } catch (InterruptedException | ExecutionException error) {
                    status.setText(diagnostic(error));
                } finally {
                    worker = null;
                    updateActions();
                }
            }
        };
        updateActions();
        worker.execute();
    }

    private void clearReport() {
        snapshot = null;
        model.setMetrics(List.of());
        details.setText("");
        details.setToolTipText(null);
    }

    private static String stateLabel(String state) {
        return switch (state) {
            case "OFF" -> tr("Desactivado");
            case "READ_WRITE" -> tr("Capturando");
            case "READ_ONLY" -> tr("Solo lectura");
            case "ERROR" -> tr("Error del motor");
            default -> state;
        };
    }

    private void updateActions() {
        boolean ready = !disposed && worker == null && origin.isOpen();
        refresh.setEnabled(ready);
        period.setEnabled(ready);
        var metric = selectedMetric();
        boolean selected = ready && metric != null;
        showSql.setEnabled(selected);
        showPlan.setEnabled(selected);
        comparePlans.setEnabled(selected && metric.plans() >= 2);
    }

    private Metric selectedMetric() {
        int row = table.getSelectedRow();
        if (snapshot == null || row < 0 || row >= table.getRowCount()) return null;
        int selected = table.convertRowIndexToModel(row);
        return selected < snapshot.metrics().size() ? snapshot.metrics().get(selected) : null;
    }

    static String diagnostic(Exception error) {
        var cause = error.getCause();
        if (cause instanceof SQLException sql && (sql.getErrorCode() == 229 || sql.getErrorCode() == 297)) {
            return tr("Permiso insuficiente para leer Query Store en esta base.");
        }
        return tr("No se pudo leer Query Store.") + " " + Objects.toString(
                cause == null ? error.getMessage() : cause.getMessage(), "");
    }

    private static final class MetricsModel extends AbstractTableModel {
        private final String[] labels = {"Consulta", "Ejecuciones", "Planes", "Duración total (ms)",
                "Duración media (ms)", "CPU total (ms)", "Última ejecución (UTC)"};
        private List<Metric> metrics = List.of();

        void setMetrics(List<Metric> rows) { metrics = rows; fireTableDataChanged(); }
        @Override public int getRowCount() { return metrics.size(); }
        @Override public int getColumnCount() { return labels.length; }
        @Override public String getColumnName(int column) { return tr(labels[column]); }
        @Override public Class<?> getColumnClass(int column) {
            return switch (column) {
                case 0, 1 -> Long.class;
                case 2 -> Integer.class;
                case 3, 4, 5 -> Double.class;
                default -> OffsetDateTime.class;
            };
        }

        @Override public Object getValueAt(int row, int column) {
            Metric item = metrics.get(row);
            return switch (column) {
                case 0 -> item.queryId();
                case 1 -> item.executions();
                case 2 -> item.plans();
                case 3 -> item.totalDurationMillis();
                case 4 -> item.meanDurationMillis();
                case 5 -> item.totalCpuMillis();
                default -> item.lastExecution();
            };
        }
    }
}
