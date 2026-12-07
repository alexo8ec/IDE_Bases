package com.nexodb.ui;

import com.nexodb.db.DataSearch;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.db.SqlTransferControl;
import com.nexodb.db.VisualQuery;
import com.nexodb.model.DatabaseType;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import static com.nexodb.util.I18n.tr;

public final class DataSearchPanel extends JPanel {
    private record Match(String table, String count, String detail, String sql) {}

    private final JdbcSession origin;
    private final String database;
    private final String schema;
    private final Consumer<String> open;
    private final JTextField search = new JTextField();
    private final JTextField filter = new JTextField();
    private final JButton run = UiLanguage.button("Buscar");
    private final JButton cancel = UiLanguage.button("Cancelar");
    private final JButton results = UiLanguage.button("Abrir resultados");
    private final JButton selectVisible = UiLanguage.button("Marcar");
    private final JButton clear = UiLanguage.button("Limpiar");
    private final JLabel scope = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JProgressBar progress = new JProgressBar();
    private final TableSelection tables = new TableSelection();
    private final DefaultTableModel matches = new DefaultTableModel(new Object[]{tr("Tabla"), tr("Filas"), tr("Detalle")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final TableRowSorter<TableSelection> sorter = new TableRowSorter<>(tables);
    private final JTable selected = new JTable(tables);
    private final JTable found = new JTable(matches);
    private final List<Match> rows = new ArrayList<>();
    private SwingWorker<?, ?> worker;
    private SqlTransferControl control;
    private boolean disposed;

    public DataSearchPanel(JdbcSession session, String database, Consumer<String> open) {
        this(session, database, null, "", open);
    }

    public DataSearchPanel(JdbcSession session, String database, String initialTable, Consumer<String> open) {
        this(session, database, null, initialTable, open);
    }

    DataSearchPanel(JdbcSession session, String database, String schema, String initialTable, Consumer<String> open) {
        super(new BorderLayout(0, 10));
        this.origin = session;
        this.database = database;
        this.schema = schema;
        this.open = open;
        setName("data-search");
        setBorder(new EmptyBorder(12, 14, 12, 14));
        add(header(), BorderLayout.NORTH);
        add(body(), BorderLayout.CENTER);
        var footer = new JPanel(new BorderLayout(8, 4));
        footer.add(status, BorderLayout.CENTER);
        footer.add(results, BorderLayout.EAST);
        footer.add(progress, BorderLayout.SOUTH);
        progress.getAccessibleContext().setAccessibleName(tr("Progreso de búsqueda"));
        results.setIcon(IconFactory.of(IconFactory.Kind.SQL, 16));
        add(footer, BorderLayout.SOUTH);

        run.addActionListener(event -> search());
        search.addActionListener(event -> search());
        cancel.addActionListener(event -> cancel());
        results.addActionListener(event -> openSelected());
        selectVisible.addActionListener(event -> mark(true));
        clear.addActionListener(event -> mark(false));
        UiLanguage.tooltip(selectVisible, UiLanguage.key("Marcar las tablas visibles"));
        UiLanguage.tooltip(clear, UiLanguage.key("Desmarcar todas las tablas"));
        selectVisible.getAccessibleContext().setAccessibleName(tr("Marcar las tablas visibles"));
        clear.getAccessibleContext().setAccessibleName(tr("Desmarcar todas las tablas"));
        filter.getDocument().addDocumentListener((DocumentChanges) this::filterTables);
        tables.addTableModelListener(event -> updateScope());
        found.getSelectionModel().addListSelectionListener(event -> updateActions());
        found.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int row = found.rowAtPoint(event.getPoint());
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2 && row >= 0) {
                    found.setRowSelectionInterval(row, row);
                    openSelected();
                }
            }
        });
        found.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open-search-match");
        found.getActionMap().put("open-search-match", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { openSelected(); }
        });
        loadTables(initialTable);
    }

    private JPanel header() {
        var title = new JLabel(tr("Buscar datos"), IconFactory.of(IconFactory.Kind.SEARCH, 18), SwingConstants.LEADING);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 4));
        var context = new JLabel(origin.profile().name() + " · " + (schema == null ? database : database + "." + schema));
        context.setToolTipText(context.getText());
        var top = new JPanel(new BorderLayout(8, 6));
        top.add(title, BorderLayout.NORTH);
        top.add(context, BorderLayout.CENTER);
        var controls = new JPanel(new BorderLayout(8, 0));
        search.setName("data-search-term");
        var caption = UiLanguage.label("Texto a buscar");
        caption.setLabelFor(search);
        UiLanguage.placeholder(search, "Palabras, \"frases\", OR y -exclusiones");
        run.setIcon(IconFactory.of(IconFactory.Kind.SEARCH, 16));
        cancel.setIcon(IconFactory.of(IconFactory.Kind.CANCEL, 16));
        controls.add(caption, BorderLayout.WEST);
        controls.add(search, BorderLayout.CENTER);
        controls.add(UiDesign.controlGroup(6, run, cancel), BorderLayout.EAST);
        top.add(controls, BorderLayout.SOUTH);
        return top;
    }

    private JSplitPane body() {
        selected.setRowSorter(sorter);
        selected.setFillsViewportHeight(true);
        found.setFillsViewportHeight(true);
        found.setAutoCreateRowSorter(true);
        found.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        selected.setName("data-search-tables");
        found.setName("data-search-matches");
        selected.getAccessibleContext().setAccessibleName(tr("Tablas de búsqueda"));
        found.getAccessibleContext().setAccessibleName(tr("Resultados de búsqueda"));
        UiLanguage.headers(selected);
        UiLanguage.headers(found);
        selected.getColumnModel().getColumn(0).setPreferredWidth(105);
        selected.getColumnModel().getColumn(0).setMaxWidth(110);
        found.getColumnModel().getColumn(1).setPreferredWidth(75);

        var left = new JPanel(new BorderLayout(0, 6));
        left.setBorder(UiLanguage.border("Tablas de búsqueda"));
        var selection = new JPanel(new BorderLayout(0, 4));
        filter.setName("data-search-table-filter");
        filter.getAccessibleContext().setAccessibleName(tr("Filtrar tablas por nombre"));
        UiLanguage.placeholder(filter, "Filtrar tablas por nombre");
        selection.add(filter, BorderLayout.NORTH);
        var markActions = new JPanel(new GridLayout(1, 2, 6, 0));
        markActions.add(selectVisible);
        markActions.add(clear);
        selection.add(markActions, BorderLayout.CENTER);
        selection.add(scope, BorderLayout.SOUTH);
        left.add(selection, BorderLayout.NORTH);
        left.add(new JScrollPane(selected), BorderLayout.CENTER);
        var right = new JPanel(new BorderLayout());
        right.setBorder(UiLanguage.border("Resultados de búsqueda"));
        right.add(new JScrollPane(found));
        left.setMinimumSize(new Dimension(205, 0));
        right.setMinimumSize(new Dimension(160, 0));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(.32);
        return split;
    }

    private void filterTables() {
        String term = filter.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(term.isEmpty() ? null : new RowFilter<>() {
            @Override public boolean include(Entry<? extends TableSelection, ? extends Integer> entry) {
                return entry.getStringValue(1).toLowerCase(Locale.ROOT).contains(term);
            }
        });
        selectVisible.setEnabled(worker == null && selected.getRowCount() > 0);
    }

    private void mark(boolean value) {
        if (selected.isEditing()) selected.getCellEditor().stopCellEditing();
        if (value) {
            for (int row = 0; row < selected.getRowCount(); row++) tables.checked.set(selected.convertRowIndexToModel(row));
        } else {
            tables.checked.clear();
        }
        tables.fireTableDataChanged();
    }

    private List<String> selectedNames() {
        return tables.checked.stream().mapToObj(tables.names::get).toList();
    }

    private void updateScope() {
        scope.setText(tr("%s de %s tablas marcadas", tables.checked.cardinality(), tables.getRowCount()));
        scope.setToolTipText(scope.getText());
        updateActions();
    }

    private void updateActions() {
        boolean idle = !disposed && worker == null && origin.isOpen();
        run.setEnabled(idle && !tables.checked.isEmpty());
        clear.setEnabled(idle && tables.getRowCount() > 0);
        selectVisible.setEnabled(idle && selected.getRowCount() > 0);
        selected.setEnabled(idle);
        int row = found.getSelectedRow();
        results.setEnabled(idle && row >= 0 && !rows.get(found.convertRowIndexToModel(row)).sql().isBlank());
    }

    private void loadTables(String initial) {
        status(tr("Leyendo objetos…"));
        progress.setIndeterminate(true);
        control = new SqlTransferControl();
        SqlTransferControl current = control;
        cancel.setEnabled(true);
        worker = new SwingWorker<List<SchemaMetadataReader.DbObject>, Void>() {
            @Override protected List<SchemaMetadataReader.DbObject> doInBackground() throws Exception {
                return DataSearch.inReadSession(origin, current, sibling -> SchemaMetadataReader.listObjects(sibling, database, schema));
            }
            @Override protected void done() {
                if (disposed) return;
                try {
                    var names = get().stream().filter(object -> object.type().equals("TABLE"))
                            .map(SchemaMetadataReader.DbObject::name).distinct().sorted().toList();
                    tables.load(names, initial);
                    status(tables.getRowCount() == 0 ? tr("No hay tablas disponibles.")
                            : tr("Se muestran hasta 100 coincidencias por tabla. La búsqueda solo lee datos."));
                } catch (ExecutionException failure) {
                    reportFailure(current, failure, tr("No se pudo leer el catálogo de búsqueda. Comprueba la conexión."));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    finished();
                }
            }
        };
        worker.execute();
        updateScope();
    }

    private void search() {
        if (disposed || worker != null || !origin.isOpen() || !LicenseGate.ensure(this)) return;
        if (selected.isEditing()) selected.getCellEditor().stopCellEditing();
        List<String> names = selectedNames();
        if (names.isEmpty()) return;
        String term = search.getText().strip();
        if (term.isEmpty()) {
            status(tr("Escribe el texto que deseas buscar."));
            search.requestFocusInWindow();
            return;
        }
        matches.setRowCount(0);
        rows.clear();
        control = new SqlTransferControl();
        SqlTransferControl current = control;
        progress.setMaximum(names.size());
        progress.setValue(0);
        progress.setIndeterminate(true);
        cancel.setEnabled(true);
        status(tr("Preparando la búsqueda…"));
        worker = new SwingWorker<List<Match>, Integer>() {
            @Override protected List<Match> doInBackground() throws Exception {
                return DataSearch.inReadSession(origin, current, sibling -> {
                    var found = new ArrayList<Match>();
                    var definitions = SchemaMetadataReader.searchColumns(sibling, database, schema, names, current);
                    var quote = sibling.connection().getMetaData().getIdentifierQuoteString();
                    int completed = 0;
                    for (var name : names) {
                        current.check();
                        Match match = scan(sibling, current, quote, name, definitions.get(name), term);
                        if (match != null) found.add(match);
                        publish(++completed);
                    }
                    return found;
                });
            }
            @Override protected void process(List<Integer> updates) {
                if (disposed || control != current) return;
                int completed = updates.get(updates.size() - 1);
                progress.setIndeterminate(false);
                progress.setValue(completed);
                if (!current.cancelled()) status(tr("Tablas revisadas %s de %s", completed, names.size()));
            }
            @Override protected void done() {
                if (disposed) return;
                try {
                    List<Match> result = get();
                    if (current.cancelled()) status(tr("Búsqueda cancelada"));
                    else {
                        for (Match match : result) {
                            rows.add(match);
                            matches.addRow(new Object[]{match.table(), match.count(), match.detail()});
                        }
                        progress.setValue(names.size());
                        status(tr("Búsqueda terminada: %s tablas", rows.size()));
                    }
                } catch (ExecutionException failure) {
                    reportFailure(current, failure, tr("La búsqueda se interrumpió. Comprueba la conexión."));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    finished();
                }
            }
        };
        worker.execute();
        updateActions();
    }

    private Match scan(JdbcSession sibling, SqlTransferControl current, String quote,
                       String name, List<String> columns, String term) {
        if (columns.isEmpty()) return new Match(name, "", tr("No hay columnas disponibles para buscar."), "");
        DatabaseType type = sibling.profile().type();
        var condition = DataSearch.condition(type, quote, columns, term);
        String qualified = schema == null ? VisualQuery.qualified(database, name, quote)
                : VisualQuery.quote(database, quote) + "." + VisualQuery.qualified(schema, name, quote);
        String base = "SELECT * FROM " + qualified + " WHERE ";
        try (var statement = sibling.connection().prepareStatement(base + condition.sql())) {
            current.active(statement);
            statement.setMaxRows(101);
            try { statement.setQueryTimeout(30); } catch (SQLException ignored) {}
            for (int i = 0; i < condition.parameters().size(); i++) statement.setString(i + 1, condition.parameters().get(i));
            int count = 0;
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    current.check();
                    count++;
                }
            }
            return count == 0 ? null : new Match(name, count > 100 ? "100+" : Integer.toString(count), "",
                    base + DataSearch.inline(type, condition) + ";");
        } catch (SQLException failure) {
            current.check();
            return new Match(name, "", Objects.toString(failure.getMessage(), tr("No se pudo leer la tabla.")), "");
        } finally {
            current.active(null);
        }
    }

    private void finished() {
        worker = null;
        control = null;
        progress.setIndeterminate(false);
        cancel.setEnabled(false);
        updateScope();
    }

    private void reportFailure(SqlTransferControl current, ExecutionException failure, String fallback) {
        Throwable cause = failure.getCause();
        if (current.cancelled()) status(tr("Búsqueda cancelada"));
        else if (cause instanceof SQLException sql && ("42501".equals(sql.getSQLState()) || "HY010".equals(sql.getSQLState()))) {
            status(sql.getMessage());
        } else if (cause instanceof IllegalArgumentException error) status(tr(error.getMessage()));
        else status(fallback);
    }

    private void cancel() {
        if (control == null || !cancel.isEnabled()) return;
        cancel.setEnabled(false);
        status(tr("Cancelando búsqueda…"));
        CompletableFuture.runAsync(control::cancel);
    }

    void disposePanel() {
        disposed = true;
        cancel();
        if (control == null && worker != null) worker.cancel(true);
    }

    private void openSelected() {
        if (!results.isEnabled()) return;
        open.accept(rows.get(found.convertRowIndexToModel(found.getSelectedRow())).sql());
    }

    private void status(String text) {
        status.setText(text);
        status.setToolTipText(text);
    }

    private static final class TableSelection extends AbstractTableModel {
        private List<String> names = List.of();
        private final BitSet checked = new BitSet();
        void load(List<String> tables, String initial) {
            names = tables;
            checked.clear();
            if (initial.isBlank()) checked.set(0, names.size());
            else {
                int row = names.indexOf(initial);
                if (row >= 0) checked.set(row);
            }
            fireTableDataChanged();
        }
        @Override public int getRowCount() { return names.size(); }
        @Override public int getColumnCount() { return 2; }
        @Override public String getColumnName(int column) { return tr(column == 0 ? "Marcar" : "Tabla"); }
        @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int column) { return column == 0; }
        @Override public Object getValueAt(int row, int column) { return column == 0 ? checked.get(row) : names.get(row); }
        @Override public void setValueAt(Object value, int row, int column) {
            checked.set(row, Boolean.TRUE.equals(value));
            fireTableCellUpdated(row, column);
        }
    }

    @FunctionalInterface
    private interface DocumentChanges extends javax.swing.event.DocumentListener {
        void update();
        @Override default void insertUpdate(javax.swing.event.DocumentEvent event) { update(); }
        @Override default void removeUpdate(javax.swing.event.DocumentEvent event) { update(); }
        @Override default void changedUpdate(javax.swing.event.DocumentEvent event) { update(); }
    }
}
