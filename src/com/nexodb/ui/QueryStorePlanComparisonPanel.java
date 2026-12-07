package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.HistoricalPlanComparison;
import com.nexodb.db.HistoricalPlanComparison.Difference;
import com.nexodb.db.HistoricalPlanComparison.Operator;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryPlan;
import com.nexodb.db.SqlServerQueryStore;
import com.nexodb.db.SqlServerQueryStore.PlanActivity;
import com.nexodb.model.DatabaseType;
import com.nexodb.reporting.ui.WrapLayout;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.text.NumberFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;

final class QueryStorePlanComparisonPanel extends JPanel {
    record Request(SqlServerQueryStore.Scope scope, long queryId, int hours) {}

    private record Choice(PlanActivity activity) {
        @Override public String toString() { return tr("Plan %s", activity.planId()); }
    }

    private final JdbcSession origin;
    private final Request request;
    private final JComboBox<Choice> baseline = new JComboBox<>();
    private final JComboBox<Choice> comparison = new JComboBox<>();
    private final JButton compare = UiLanguage.button("Comparar planes");
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final JLabel status = new JLabel(" ");
    private final JTextArea baselineMetrics = textArea();
    private final JTextArea comparisonMetrics = textArea();
    private final JTextArea details = textArea();
    private final DifferencesModel model = new DifferencesModel();
    private final JTable table = new JTable(model);
    private SwingWorker<?, Void> worker;
    private boolean disposed;

    QueryStorePlanComparisonPanel(JdbcSession origin, Request request) {
        super(new BorderLayout(0, 8));
        this.origin = origin;
        this.request = request;
        setName("query-store-plan-comparison");
        setBorder(new EmptyBorder(10, 12, 10, 12));
        var header = new JPanel(new BorderLayout(0, 6));
        header.add(new JLabel(tr("%s · Consulta %s · Últimas %s h", request.scope().database(), request.queryId(), request.hours())),
                BorderLayout.NORTH);
        var tools = new JPanel(new WrapLayout());
        tools.add(field("Plan de referencia", baseline));
        tools.add(field("Comparar con", comparison));
        UiDesign.primaryAction(compare, IconFactory.Kind.COMPARE);
        compare.addActionListener(event -> compare());
        refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH, 16));
        refresh.addActionListener(event -> load());
        tools.add(compare);
        tools.add(refresh);
        header.add(tools, BorderLayout.CENTER);

        var metrics = new JPanel(new GridLayout(1, 2, 10, 0));
        metrics.add(section("Actividad de referencia", baselineMetrics));
        metrics.add(section("Actividad del otro plan", comparisonMetrics));
        add(header, BorderLayout.NORTH);

        table.setFillsViewportHeight(true);
        table.setRowHeight(25);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(66);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(190);
        table.getColumnModel().getColumn(3).setPreferredWidth(190);
        table.getSelectionModel().addListSelectionListener(event -> showDifference());
        var differences = new JScrollPane(table);
        differences.setMinimumSize(new Dimension(0, table.getTableHeader().getPreferredSize().height + table.getRowHeight() + 4));
        var operator = section("Detalle del operador", details);
        operator.setMinimumSize(new Dimension(0, 55));
        var body = new JSplitPane(JSplitPane.VERTICAL_SPLIT, differences, operator);
        body.setResizeWeight(.68);
        body.setContinuousLayout(true);
        var views = new JTabbedPane();
        views.addTab(tr("Operadores"), body);
        views.addTab(tr("Actividad por plan"), metrics);
        add(views, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        baseline.addActionListener(event -> changedSelection());
        comparison.addActionListener(event -> changedSelection());
        load();
    }

    JdbcSession origin() { return origin; }
    Request request() { return request; }

    @Override public void removeNotify() {
        disposed = true;
        if (worker != null) worker.cancel(true);
        super.removeNotify();
    }

    private void load() {
        if (worker != null || disposed) return;
        status.setText(tr("Leyendo los planes registrados…"));
        start(() -> SqlServerQueryStore.planActivity(origin, request.scope(), request.queryId(), request.hours()), values -> {
            var choices = values.stream().filter(PlanActivity::readable).map(Choice::new).toArray(Choice[]::new);
            baseline.setModel(new DefaultComboBoxModel<>(choices));
            comparison.setModel(new DefaultComboBoxModel<>(choices));
            if (choices.length >= 2) {
                baseline.setSelectedIndex(1);
                status.setText(tr("Selecciona dos planes distintos para comparar sus operadores."));
            } else {
                status.setText(tr("La consulta tiene menos de dos planes comparables en el intervalo elegido."));
            }
            if (values.size() > choices.length) status.setToolTipText(tr("Algunos planes no incluyen XML legible."));
            else status.setToolTipText(null);
        });
    }

    private void compare() {
        var before = (Choice) baseline.getSelectedItem();
        var after = (Choice) comparison.getSelectedItem();
        if (worker != null || before == null || before.equals(after) || after == null) return;
        status.setText(tr("Leyendo y comparando los operadores…"));
        start(() -> {
            var pair = SqlServerQueryStore.archivedPlans(origin, request.scope(), request.queryId(),
                    before.activity().planId(), after.activity().planId());
            return HistoricalPlanComparison.compare(QueryPlan.parse(DatabaseType.SQLSERVER, pair.baseline().xml(), false, 0),
                    QueryPlan.parse(DatabaseType.SQLSERVER, pair.comparison().xml(), false, 0));
        }, result -> {
            model.replace(result.differences());
            if (!result.differences().isEmpty()) table.setRowSelectionInterval(0, 0);
            if (result.baselineOperators() == 0 && result.comparisonOperators() == 0) {
                status.setText(tr("Los planes no contienen operadores comparables."));
            } else if (result.differences().isEmpty()) {
                status.setText(tr("Los operadores comparados coinciden por posición."));
            } else {
                status.setText(tr("Posiciones con diferencias: %s · Operadores: %s / %s",
                        result.differences().size(), result.baselineOperators(), result.comparisonOperators()));
            }
        });
    }

    private <T> void start(Callable<T> read, Consumer<T> success) {
        worker = new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return read.call(); }

            @Override protected void done() {
                try {
                    if (!disposed && !isCancelled()) success.accept(get());
                } catch (ExecutionException | InterruptedException error) {
                    status.setText(SqlServerQueryStorePanel.diagnostic(error));
                } finally {
                    worker = null;
                    updateActions();
                }
            }
        };
        updateActions();
        worker.execute();
    }

    private void changedSelection() {
        model.replace(List.of());
        details.setText("");
        setMetrics(baselineMetrics, (Choice) baseline.getSelectedItem());
        setMetrics(comparisonMetrics, (Choice) comparison.getSelectedItem());
        if (worker == null) status.setText(tr("Selecciona dos planes distintos para comparar sus operadores."));
        updateActions();
    }

    private void updateActions() {
        boolean idle = !disposed && worker == null && origin.isOpen();
        refresh.setEnabled(idle);
        baseline.setEnabled(idle && baseline.getItemCount() > 0);
        comparison.setEnabled(idle && comparison.getItemCount() > 0);
        compare.setEnabled(idle && baseline.getSelectedItem() != null && comparison.getSelectedItem() != null
                && !baseline.getSelectedItem().equals(comparison.getSelectedItem()));
    }

    private void showDifference() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= model.getRowCount()) {
            details.setText("");
            return;
        }
        var difference = model.rows.get(table.convertRowIndexToModel(row));
        details.setText(tr("Plan de referencia") + "\n" + describe(difference.baseline())
                + "\n\n" + tr("Otro plan") + "\n" + describe(difference.comparison()));
        details.setCaretPosition(0);
    }

    private static String describe(Operator operator) {
        if (operator == null) return tr("Sin operador en esta posición.");
        return tr("Operación física: %s", operator.physical()) + "\n" + tr("Operación lógica: %s", operator.logical())
                + "\n" + tr("Objeto e índice: %s", operator.object())
                + "\n" + tr("Filas estimadas: %s", operator.estimatedRows())
                + "\n" + tr("Predicado: %s", operator.predicate());
    }

    private static void setMetrics(JTextArea target, Choice choice) {
        if (choice == null) {
            target.setText("");
            return;
        }
        var value = choice.activity();
        var number = NumberFormat.getNumberInstance(com.nexodb.util.I18n.locale());
        number.setMaximumFractionDigits(3);
        target.setText(tr("%s ejecuciones · %s ms por ejecución", value.executions(), number.format(value.meanDurationMillis()))
                + "\n" + tr("CPU medio %s ms · Lecturas lógicas medias %s", number.format(value.meanCpuMillis()),
                        number.format(value.meanLogicalReads()))
                + (value.forced() ? "\n" + tr("Plan forzado") : ""));
        target.setCaretPosition(0);
    }

    private static JTextArea textArea() {
        var area = new JTextArea(3, 16);
        area.setEditable(false);
        area.setWrapStyleWord(true);
        area.setLineWrap(true);
        return area;
    }

    private static JScrollPane section(String caption, JTextArea content) {
        var scroll = new JScrollPane(content);
        scroll.setBorder(UiLanguage.border(caption));
        content.getAccessibleContext().setAccessibleName(tr(caption));
        return scroll;
    }

    private static JPanel field(String caption, JComboBox<?> box) {
        var group = new JPanel(new BorderLayout(6, 0));
        var label = new JLabel(tr(caption));
        label.setLabelFor(box);
        group.add(label, BorderLayout.WEST);
        group.add(box, BorderLayout.CENTER);
        return group;
    }

    private static final class DifferencesModel extends AbstractTableModel {
        private static final String[] HEADINGS = {"Posición", "Estado", "Plan de referencia", "Otro plan"};
        private List<Difference> rows = List.of();

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return HEADINGS.length; }
        @Override public String getColumnName(int column) { return tr(HEADINGS[column]); }

        @Override public Object getValueAt(int row, int column) {
            var item = rows.get(row);
            return switch (column) {
                case 0 -> item.position();
                case 1 -> tr(switch (item.change()) {
                    case ADDED -> "Agregado";
                    case REMOVED -> "Eliminado";
                    case CHANGED -> "Modificado";
                });
                case 2 -> label(item.baseline());
                case 3 -> label(item.comparison());
                default -> "";
            };
        }

        void replace(List<Difference> differences) {
            rows = differences;
            fireTableDataChanged();
        }

        private static String label(Operator operator) {
            return operator == null ? "—" : operator.physical() + (operator.object().isBlank() ? "" : " · " + operator.object());
        }
    }
}
