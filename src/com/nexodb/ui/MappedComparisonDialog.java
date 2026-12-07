package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.DataComparison;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.SqlTransferControl;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.JTextComponent;

final class MappedComparisonDialog extends CenteredDialog {
    private record Session(JdbcSession value) {
        @Override public String toString() { return value.profile().name(); }
    }

    private record Reviewed(DataComparison.Recipe recipe, DataComparison.Result result) {}

    private static final class Input {
        final JComboBox<Session> profile;
        final JTextField database = new JTextField();
        final JTextField schema = new JTextField();
        final JTextField table = new JTextField();
        final JTextArea query = new JTextArea(3, 25);

        Input(List<JdbcSession> sessions, JdbcSession selected) {
            profile = new JComboBox<>(sessions.stream().map(Session::new).toArray(Session[]::new));
            profile.setSelectedItem(new Session(selected));
            profile.addActionListener(e -> selectDatabase());
            query.setLineWrap(true);
            query.setWrapStyleWord(true);
            selectDatabase();
        }

        JdbcSession selected() {
            Session item = (Session) profile.getSelectedItem();
            if (item == null) throw new IllegalArgumentException(tr("Selecciona una conexión activa."));
            return item.value();
        }

        private void selectDatabase() {
            var current = selected().profile();
            database.setText(switch (current.type()) {
                case SQLITE -> "main";
                case H2 -> "PUBLIC";
                case ORACLE -> current.username().toUpperCase(java.util.Locale.ROOT);
                default -> current.database();
            });
        }

        JPanel form(String title) {
            var form = new JPanel(new BorderLayout(0, 6));
            form.setBorder(BorderFactory.createTitledBorder(tr(title)));
            var fields = new JPanel(new GridLayout(0, 2, 6, 5));
            row(fields, "Conexión", profile);
            row(fields, "Base o contexto", database);
            row(fields, "Esquema de la tabla", schema);
            var tablePicker = new JPanel(new BorderLayout(3, 0));
            var browse = new JButton(tr("Elegir…"));
            tablePicker.add(table);
            tablePicker.add(browse, BorderLayout.EAST);
            browse.addActionListener(e -> browseTables(browse));
            row(fields, "Tabla", tablePicker);
            form.add(fields, BorderLayout.NORTH);
            var sql = new JPanel(new BorderLayout(0, 4));
            sql.add(new JLabel(tr("Consulta SELECT como alternativa a la tabla")), BorderLayout.NORTH);
            sql.add(new JScrollPane(query), BorderLayout.CENTER);
            form.add(sql);
            return form;
        }

        private void browseTables(JButton button) {
            var endpoint = selected();
            String context = database.getText().trim();
            String selectedSchema = schema.getText().trim();
            button.setEnabled(false);
            new SwingWorker<List<com.nexodb.db.SchemaObjectLister.Item>, Void>() {
                @Override protected List<com.nexodb.db.SchemaObjectLister.Item> doInBackground() throws Exception {
                    try (var reader = endpoint.openAuxiliary(true)) {
                        com.nexodb.db.JdbcDatabaseContext.selectTaskTarget(reader, context);
                        var connection = reader.connection();
                        return com.nexodb.db.SchemaObjectLister.list(reader, connection.getCatalog(),
                                selectedSchema.isBlank() ? connection.getSchema() : selectedSchema, false);
                    }
                }

                @Override protected void done() {
                    button.setEnabled(true);
                    if (!button.isDisplayable() || endpoint != selected() || !context.equals(database.getText().trim())
                            || !selectedSchema.equals(schema.getText().trim())) return;
                    try {
                        var items = get();
                        if (items.isEmpty()) {
                            JOptionPane.showMessageDialog(button, tr("No se encontraron tablas en ese esquema."));
                            return;
                        }
                        var names = new JList<>(items.stream().map(item -> item.name()
                                + (item.schema() == null ? "" : " · " + item.schema())).toArray(String[]::new));
                        names.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
                        names.setSelectedIndex(0);
                        var scroll = new JScrollPane(names);
                        scroll.setPreferredSize(new java.awt.Dimension(360, 260));
                        if (JOptionPane.showConfirmDialog(button, scroll, tr("Elegir tabla"),
                                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION && names.getSelectedIndex() >= 0) {
                            var item = items.get(names.getSelectedIndex());
                            table.setText(item.name());
                            if (item.schema() != null) schema.setText(item.schema());
                            query.setText("");
                        }
                    } catch (Exception failure) {
                        var cause = failure.getCause() == null ? failure : failure.getCause();
                        JOptionPane.showMessageDialog(button, cause.getMessage(), tr("Elegir tabla"), JOptionPane.ERROR_MESSAGE);
                    }
                }
            }.execute();
        }

        private static void row(JPanel panel, String label, JComponent field) {
            panel.add(new JLabel(tr(label)));
            panel.add(field);
        }

        DataComparison.Source source() {
            return new DataComparison.Source(selected().profile().id(), database.getText().trim(),
                    schema.getText(), table.getText(), query.getText());
        }

        void load(DataComparison.Source source) {
            for (int i = 0; i < profile.getItemCount(); i++) {
                if (source.profile().equals(profile.getItemAt(i).value().profile().id())) {
                    profile.setSelectedIndex(i);
                    database.setText(source.database());
                    schema.setText(source.schema());
                    table.setText(source.table());
                    query.setText(source.query());
                    return;
                }
            }
            throw new IllegalArgumentException(tr("Abre las conexiones guardadas en la receta."));
        }

        boolean available(String id) {
            for (int i = 0; i < profile.getItemCount(); i++) {
                if (id.equals(profile.getItemAt(i).value().profile().id())) return true;
            }
            return false;
        }

        void watch(Runnable onChange) {
            profile.addActionListener(e -> onChange.run());
            for (var field : List.of(database, schema, table, query)) watchText(field, onChange);
        }
    }

    private final Input left, right;
    private final DefaultTableModel mapping = new DefaultTableModel(
            new Object[]{tr("Columna origen"), tr("Columna destino"), tr("Clave")}, 0) {
        @Override public Class<?> getColumnClass(int column) { return column == 2 ? Boolean.class : String.class; }
    };
    private final JTable columns = new JTable(mapping);
    private final JTabbedPane reviewTabs = new JTabbedPane();
    private final DefaultTableModel details = new DefaultTableModel(
            new Object[]{tr("Estado"), tr("Clave"), tr("Columna origen"), tr("Columna destino"),
                    tr("Valor origen"), tr("Valor destino")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable differences = new JTable(details);
    private final JSpinner limit = new JSpinner(new SpinnerNumberModel(5_000, 1, 20_000, 500));
    private final JCheckBox includeValues = new JCheckBox(tr("Incluir claves y valores de muestra en JSON"));
    private final JLabel status = new JLabel(tr("Introduce los nombres exactos de las columnas o sus alias."));
    private final JButton run = new JButton(tr("Comparar")), stop = new JButton(tr("Cancelar comparación"));
    private final JButton open = new JButton(tr("Abrir receta…")), save = new JButton(tr("Guardar receta…"));
    private final JButton saveReport = new JButton(tr("Guardar informe HTML…"));
    private SqlTransferControl control;
    private Reviewed reviewed;
    private long revision;
    private boolean savingReport;

    MappedComparisonDialog(Window owner, JdbcSession active, List<JdbcSession> sessions) {
        super(owner, tr("Comparar tablas o consultas"), Dialog.ModalityType.APPLICATION_MODAL);
        left = new Input(sessions, active);
        right = new Input(sessions, sessions.stream().filter(s -> s != active).findFirst().orElse(active));
        var root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        var inputs = new JPanel(new GridLayout(1, 2, 8, 0));
        inputs.add(left.form("Origen"));
        inputs.add(right.form("Destino"));
        root.add(inputs, BorderLayout.NORTH);

        var maps = new JPanel(new BorderLayout(0, 5));
        maps.add(new JScrollPane(columns));
        var edit = new JPanel(new FlowLayout(FlowLayout.LEFT));
        var add = new JButton(tr("Agregar mapeo"));
        var remove = new JButton(tr("Quitar mapeo"));
        add.addActionListener(e -> mapping.addRow(new Object[]{"", "", false}));
        remove.addActionListener(e -> {
            int row = columns.getSelectedRow();
            if (row >= 0 && commitMapping()) mapping.removeRow(row);
        });
        edit.add(add);
        edit.add(remove);
        maps.add(edit, BorderLayout.SOUTH);
        var sample = new JScrollPane(differences);
        sample.setBorder(BorderFactory.createTitledBorder(tr("Muestra de hasta 200 diferencias")));
        reviewTabs.addTab(tr("Mapeo de columnas"), maps);
        reviewTabs.addTab(tr("Diferencias"), sample);
        root.add(reviewTabs, BorderLayout.CENTER);

        var footer = new JPanel(new BorderLayout());
        var messages = new JPanel(new GridLayout(0, 1));
        messages.add(status);
        var options = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        options.add(new JLabel(tr("Filas por lado")));
        options.add(limit);
        options.add(includeValues);
        messages.add(options);
        footer.add(messages, BorderLayout.NORTH);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(open);
        actions.add(save);
        actions.add(saveReport);
        actions.add(run);
        actions.add(stop);
        footer.add(actions, BorderLayout.SOUTH);
        root.add(footer, BorderLayout.SOUTH);

        open.addActionListener(e -> openRecipe());
        save.addActionListener(e -> saveRecipe());
        saveReport.addActionListener(e -> saveReport());
        run.addActionListener(e -> start());
        stop.addActionListener(e -> cancel());
        stop.setEnabled(false);
        saveReport.setEnabled(false);
        mapping.addRow(new Object[]{"", "", true});
        left.watch(this::invalidateResult);
        right.watch(this::invalidateResult);
        mapping.addTableModelListener(e -> invalidateResult());
        columns.addPropertyChangeListener("tableCellEditor", e -> { if (columns.isEditing()) invalidateResult(); });
        limit.addChangeListener(e -> invalidateResult());
        watchText(((JSpinner.DefaultEditor) limit.getEditor()).getTextField(), this::invalidateResult);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setContentPane(root);
        var screen = getGraphicsConfiguration();
        var bounds = screen.getBounds();
        var insets = getToolkit().getScreenInsets(screen);
        setSize(Math.min(1050, bounds.width - insets.left - insets.right - 24),
                Math.min(670, bounds.height - insets.top - insets.bottom - 24));
    }

    private static void watchText(JTextComponent field, Runnable change) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { change.run(); }
            @Override public void removeUpdate(DocumentEvent event) { change.run(); }
            @Override public void changedUpdate(DocumentEvent event) { change.run(); }
        });
    }

    private void invalidateResult() {
        revision++;
        if (reviewed != null || control != null) {
            status.setText(tr("Cambió la configuración. Vuelve a comparar para actualizar el resultado."));
        }
        reviewed = null;
        details.setRowCount(0);
        saveReport.setEnabled(false);
    }

    private boolean commitMapping() { return !columns.isEditing() || columns.getCellEditor().stopCellEditing(); }

    private DataComparison.Recipe recipe() throws java.text.ParseException {
        if (!commitMapping()) throw new IllegalArgumentException(tr("Completa el mapeo."));
        limit.commitEdit();
        var pairs = new ArrayList<DataComparison.Column>();
        for (int i = 0; i < mapping.getRowCount(); i++) {
            pairs.add(new DataComparison.Column(String.valueOf(mapping.getValueAt(i, 0)).trim(),
                    String.valueOf(mapping.getValueAt(i, 1)).trim(), Boolean.TRUE.equals(mapping.getValueAt(i, 2))));
        }
        return new DataComparison.Recipe(left.source(), right.source(), pairs, (Integer) limit.getValue(), includeValues.isSelected());
    }

    private void openRecipe() {
        var picker = new JFileChooser();
        if (picker.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            var saved = DataComparison.load(picker.getSelectedFile().toPath());
            if (!left.available(saved.source().profile()) || !right.available(saved.target().profile()))
                throw new IOException(tr("Abre las conexiones guardadas en la receta."));
            left.load(saved.source());
            right.load(saved.target());
            limit.setValue(saved.limit());
            includeValues.setSelected(saved.includeValues());
            mapping.setRowCount(0);
            details.setRowCount(0);
            for (var column : saved.columns()) mapping.addRow(new Object[]{column.source(), column.target(), column.key()});
            status.setText(tr("Receta cargada."));
        } catch (Exception failure) { error(failure); }
    }

    private void saveRecipe() {
        try {
            var recipe = recipe();
            var picker = new JFileChooser();
            picker.setSelectedFile(new java.io.File("comparacion.json"));
            if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            var file = picker.getSelectedFile().toPath().toAbsolutePath();
            if (Files.exists(file) && JOptionPane.showConfirmDialog(this, tr("¿Reemplazar la receta existente?"),
                    tr("Guardar receta"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            recipe.save(file);
            status.setText(tr("Receta guardada. Puedes abrirla desde Tareas programadas."));
        } catch (Exception failure) { error(failure); }
    }

    private void start() {
        try {
            var requested = recipe();
            var origin = left.selected();
            var destination = right.selected();
            var cancellation = new SqlTransferControl();
            invalidateResult();
            long request = revision;
            control = cancellation;
            for (var button : List.of(run, open, save)) button.setEnabled(false);
            stop.setEnabled(true);
            status.setText(tr("Leyendo y comparando los resultados…"));
            new SwingWorker<DataComparison.Result, Void>() {
                @Override protected DataComparison.Result doInBackground() throws Exception {
                    try (var source = origin.openAuxiliary(true); var target = destination.openAuxiliary(true)) {
                        return DataComparison.compare(requested, source, target, cancellation);
                    }
                }

                @Override protected void done() {
                    control = null;
                    for (var button : List.of(run, open, save)) button.setEnabled(true);
                    stop.setEnabled(false);
                    if (!isDisplayable() || request != revision) return;
                    try {
                        var result = get();
                        if (cancellation.cancelled()) {
                            status.setText(tr("Comparación cancelada."));
                            return;
                        }
                        for (var item : result.differences()) details.addRow(new Object[]{item.state(), String.join(" / ", item.key()),
                                item.sourceColumn(), item.targetColumn(), item.sourceValue(), item.targetValue()});
                        reviewed = new Reviewed(requested, result);
                        saveReport.setEnabled(!savingReport);
                        reviewTabs.setSelectedIndex(1);
                        status.setText(result.summary());
                    } catch (Exception failure) {
                        if (cancellation.cancelled()) status.setText(tr("Comparación cancelada."));
                        else if (isDisplayable()) error(failure);
                    }
                }
            }.execute();
        } catch (Exception failure) { error(failure); }
    }

    private void saveReport() {
        Reviewed current = reviewed;
        if (current == null || savingReport) return;
        var picker = new JFileChooser();
        picker.setDialogTitle(tr("Guardar informe de comparación"));
        picker.setSelectedFile(new java.io.File("comparacion.html"));
        if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION || reviewed != current) return;
        Path file = picker.getSelectedFile().toPath().toAbsolutePath();
        if (Files.exists(file) && !Confirmations.ask(this, "Reemplazar archivo", file.toString())) return;
        savingReport = true;
        saveReport.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                current.result().writeHtml(current.recipe(), file);
                return null;
            }

            @Override protected void done() {
                savingReport = false;
                if (!isDisplayable()) return;
                saveReport.setEnabled(reviewed != null);
                try {
                    get();
                    if (reviewed == current) status.setText(tr("Informe guardado en %s", file.getFileName()));
                } catch (Exception failure) {
                    Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
                    JOptionPane.showMessageDialog(MappedComparisonDialog.this, cause.getMessage(),
                            tr("No se pudo guardar el informe"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void cancel() {
        var active = control;
        if (active != null) new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() { active.cancel(); return null; }
        }.execute();
    }

    @Override public void dispose() {
        cancel();
        super.dispose();
    }

    private void error(Exception failure) {
        Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
        status.setText(tr("La comparación requiere revisión."));
        JOptionPane.showMessageDialog(this, cause.getMessage(), tr("Comparar tablas o consultas"), JOptionPane.ERROR_MESSAGE);
    }
}

