package com.nexodb.ui;

import java.util.List;
import javax.swing.table.AbstractTableModel;

/** Publishes a completed comparison to the sorter and listeners in one operation. */
final class DevOpsTableModel extends AbstractTableModel {
    private final boolean selectable;
    private final String[] headings;
    private List<Object[]> rows = List.of();

    DevOpsTableModel(boolean selectable, String... headings) {
        this.selectable = selectable;
        this.headings = headings.clone();
    }

    void replaceRows(List<Object[]> snapshot) {
        rows = List.copyOf(snapshot);
        fireTableDataChanged();
    }

    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return headings.length; }
    @Override public String getColumnName(int column) { return headings[column]; }
    @Override public Class<?> getColumnClass(int column) {
        return selectable && column == 0 ? Boolean.class : String.class;
    }
    @Override public boolean isCellEditable(int row, int column) { return selectable && column == 0; }
    @Override public Object getValueAt(int row, int column) { return rows.get(row)[column]; }

    @Override public void setValueAt(Object value, int row, int column) {
        if (!isCellEditable(row, column) || !(value instanceof Boolean)) return;
        rows.get(row)[column] = value;
        fireTableCellUpdated(row, column);
    }
}
