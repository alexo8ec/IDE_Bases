package com.nexodb.ui;

import com.nexodb.db.SqlSemanticInspection;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import static com.nexodb.util.I18n.tr;

/** Report for one inspected revision, kept alongside the editor that owns it. */
final class SqlInspectionPanel extends JPanel {
    private record Row(SqlSemanticInspection.Issue issue, int start, int end, int line, int column) {}

    private final SqlEditorPane editor;
    private final List<Row> rows;
    private final List<SqlSemanticInspection.CoverageGap> gaps;
    private final BooleanSupplier current;
    private final String failure;
    private final JTextArea status = new JTextArea(2, 0);
    private final JTable table;
    private final JButton navigate = UiLanguage.button("Ir a la incidencia");
    private final PropertyChangeListener revisionListener = event -> refreshValidity();
    private boolean stale;

    SqlInspectionPanel(SqlEditorPane editor, int offset, SqlSemanticInspection.Report result,
                       BooleanSupplier current, Runnable rerun, Consumer<SqlInspectionPanel> close, String failure) {
        super(new BorderLayout(6, 6));
        setName("sql-inspection-report");
        setBorder(javax.swing.BorderFactory.createEmptyBorder(6, 8, 6, 8));
        this.editor = editor;
        this.current = current;
        this.failure = failure;
        this.gaps = result.gaps();
        var lines = editor.getDocument().getDefaultRootElement();
        rows = result.findings().stream().map(finding -> {
            int start = offset + finding.start();
            int line = lines.getElementIndex(start);
            int column = start - lines.getElement(line).getStartOffset();
            return new Row(finding.issue(), start, offset + finding.end(), line + 1, column + 1);
        }).toList();
        String[] headers = {tr("Línea"), tr("Columna"), tr("Incidencia"), tr("Identificador")};
        table = new JTable(new AbstractTableModel() {
            @Override public int getRowCount() { return rows.size(); }
            @Override public int getColumnCount() { return headers.length; }
            @Override public String getColumnName(int column) { return headers[column]; }
            @Override public Class<?> getColumnClass(int column) { return column < 2 ? Integer.class : String.class; }
            @Override public Object getValueAt(int index, int column) {
                Row row = rows.get(index);
                return switch (column) {
                    case 0 -> row.line();
                    case 1 -> row.column();
                    case 2 -> tr(SqlSemanticInspection.label(row.issue()));
                    default -> row.issue().identifier();
                };
            }
        });
        table.setName("sql-inspection-findings");
        table.getAccessibleContext().setAccessibleName(tr("Inspección SQL"));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(54);
        table.getColumnModel().getColumn(1).setPreferredWidth(65);
        table.getColumnModel().getColumn(2).setPreferredWidth(270);
        table.getColumnModel().getColumn(3).setPreferredWidth(160);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "locateFinding");
        table.getActionMap().put("locateFinding", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { locate(); }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (event.getClickCount() == 2 && row >= 0) {
                    table.setRowSelectionInterval(row, row);
                    locate();
                }
            }
        });
        table.getSelectionModel().addListSelectionListener(event -> refreshValidity());
        if (!rows.isEmpty()) table.setRowSelectionInterval(0, 0);
        status.setName("sql-inspection-status");
        status.setEditable(false);
        status.setFocusable(false);
        status.setOpaque(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setFont(javax.swing.UIManager.getFont("Label.font"));
        add(status, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        navigate.setName("sql-inspection-locate");
        navigate.addActionListener(event -> locate());
        var refresh = UiLanguage.button("Inspeccionar de nuevo");
        refresh.setToolTipText(tr("Volver a inspeccionar la consulta completa"));
        refresh.setName("sql-inspection-refresh");
        refresh.addActionListener(event -> rerun.run());
        var dismiss = UiLanguage.button("Cerrar");
        dismiss.addActionListener(event -> close.accept(this));
        bar.add(navigate);
        bar.add(refresh);
        bar.add(dismiss);
        add(bar, BorderLayout.SOUTH);
        refreshValidity();
    }

    @Override public void addNotify() {
        super.addNotify();
        editor.addPropertyChangeListener("sqlTextRevision", revisionListener);
        refreshValidity();
    }

    @Override public void removeNotify() {
        editor.removePropertyChangeListener("sqlTextRevision", revisionListener);
        super.removeNotify();
    }

    void refreshValidity() {
        stale |= !current.getAsBoolean();
        String notice = stale ? tr("Cambió el SQL o su conexión. Ejecuta la inspección nuevamente.")
                : !failure.isEmpty() ? failure
                : !gaps.isEmpty() ? tr("Cobertura parcial") + " · " + gaps.stream()
                        .map(gap -> tr(gap.label())).collect(java.util.stream.Collectors.joining(" · "))
                : rows.isEmpty() ? tr("No se encontraron incidencias en los bloques SQL analizados.")
                : tr("Pulsa Intro en una incidencia para ir al editor.");
        if (!notice.equals(status.getText())) {
            status.setText(notice);
            status.setToolTipText(notice);
        }
        navigate.setEnabled(!stale && table.getSelectedRow() >= 0);
    }

    private void locate() {
        refreshValidity();
        if (!navigate.isEnabled()) return;
        Row row = rows.get(table.convertRowIndexToModel(table.getSelectedRow()));
        editor.goToRange(row.start(), row.end());
    }

    void focusFindings() { table.requestFocusInWindow(); }
}
