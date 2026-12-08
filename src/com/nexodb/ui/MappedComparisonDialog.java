package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.DataComparison;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.MysqlRowSynchronization;
import com.nexodb.db.QueryResult;
import com.nexodb.db.SqlTransferControl;
import com.nexodb.reporting.ui.WrapLayout;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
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

    private record Reviewed(DataComparison.Recipe recipe, DataComparison.Result result,
                            MysqlRowSynchronization.Plan synchronization, int limit) {}

    record Loaded(String name, QueryResult result) {
        JPanel form(String label) {
            var panel = new JPanel(new BorderLayout(0, 8));
            panel.setBorder(BorderFactory.createTitledBorder(tr(label)));
            var nameField = new JLabel(name);
            nameField.putClientProperty("html.disable", true);
            panel.add(nameField, BorderLayout.NORTH);
            panel.add(new JScrollPane(new JList<>(labels().toArray(String[]::new))), BorderLayout.CENTER);
            panel.add(new JLabel(tr("%s filas cargadas", result.rows().size())), BorderLayout.SOUTH);
            return panel;
        }

        List<String> labels() { return result.columns().subList(0, result.visibleColumnCount()); }
    }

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
                        scroll.setPreferredSize(new Dimension(360, 260));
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
    private final Loaded loadedLeft, loadedRight;
    private final DefaultTableModel mapping = new DefaultTableModel(
            new Object[]{tr("Columna origen"), tr("Columna destino"), tr("Clave")}, 0) {
        @Override public Class<?> getColumnClass(int column) { return column == 2 ? Boolean.class : String.class; }
    };
    private final JTable columns = new JTable(mapping);
    private final JTabbedPane reviewTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
    private final DefaultTableModel details = new DefaultTableModel(
            new Object[]{tr("Estado"), tr("Clave"), tr("Columna origen"), tr("Columna destino"),
                    tr("Valor origen"), tr("Valor destino")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable differences = new JTable(details);
    private final JSpinner limit = new JSpinner(new SpinnerNumberModel(5_000, 1, 20_000, 500));
    private final JCheckBox includeValues = new JCheckBox(tr("Incluir claves y valores de muestra en JSON"));
    private final JCheckBox reviewDeletions = new JCheckBox(tr("Revisar filas que solo existen en el destino"));
    private final JLabel status = new JLabel(tr("Introduce los nombres exactos de las columnas o sus alias."));
    private final JButton run = new JButton(tr("Comparar")), stop = new JButton(tr("Cancelar"));
    private final JMenuItem open = new JMenuItem(tr("Abrir receta…")), save = new JMenuItem(tr("Guardar receta…"));
    private final JButton saveReport = new JButton(tr("Informe"));
    private final JMenuItem synchronize = new JMenuItem(tr("Sincronizar filas…"));
    private DataComparison.SynchronizationMode synchronizationMode = DataComparison.SynchronizationMode.REVIEWED_BATCH;
    private SqlTransferControl control;
    private Reviewed reviewed;
    private long revision;
    private boolean savingReport;
    private boolean synchronizing;

    MappedComparisonDialog(Window owner, JdbcSession active, List<JdbcSession> sessions) {
        this(owner, new Input(sessions, active),
                new Input(sessions, sessions.stream().filter(s -> s != active).findFirst().orElse(active)), null, null);
    }

    MappedComparisonDialog(Window owner, Loaded source, Loaded target) {
        this(owner, null, null, source, target);
    }

    private MappedComparisonDialog(Window owner, Input left, Input right, Loaded loadedLeft, Loaded loadedRight) {
        super(owner, tr(loadedLeft == null ? "Comparar tablas o consultas" : "Comparar resultados cargados"),
                Dialog.ModalityType.APPLICATION_MODAL);
        this.left = left;
        this.right = right;
        this.loadedLeft = loadedLeft;
        this.loadedRight = loadedRight;
        boolean loaded = loadedLeft != null;
        var root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        var inputs = new JPanel(new GridLayout(1, 2, 8, 0));
        inputs.add(loaded ? loadedLeft.form("Origen") : left.form("Origen"));
        inputs.add(loaded ? loadedRight.form("Destino") : right.form("Destino"));
        var inputArea = new JPanel(new BorderLayout(0, 6));
        var options = wrappingRow(root, FlowLayout.LEFT);
        options.add(new JLabel(tr("Filas por lado")));
        options.add(limit);
        if (loaded) {
            options.add(new JLabel(tr("Se compara la página cargada de cada resultado.")));
            for (String name : new java.util.LinkedHashSet<>(loadedLeft.labels())) {
                if (java.util.Collections.frequency(loadedLeft.labels(), name) == 1
                        && java.util.Collections.frequency(loadedRight.labels(), name) == 1)
                    mapping.addRow(new Object[]{name, name, false});
            }
            status.setText(tr("Marca las columnas que identifican cada fila."));
        } else {
            options.add(includeValues);
            options.add(reviewDeletions);
        }
        reviewDeletions.setToolTipText(tr("En MySQL y MariaDB se requiere mapear todas las columnas del destino y confirmar la eliminación."));
        inputArea.add(inputs, BorderLayout.CENTER);
        inputArea.add(options, BorderLayout.SOUTH);
        var inputScroll = new JScrollPane(inputArea);
        inputScroll.setBorder(BorderFactory.createEmptyBorder());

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
        sample.setBorder(BorderFactory.createEmptyBorder());
        sample.setToolTipText(tr("Muestra de hasta 200 diferencias"));
        differences.setFillsViewportHeight(true);
        reviewTabs.addTab(tr("Origen y destino"), inputScroll);
        reviewTabs.addTab(tr("Mapeo de columnas"), maps);
        reviewTabs.addTab(tr("Diferencias"), sample);
        root.add(reviewTabs, BorderLayout.CENTER);

        var footer = new JPanel(new BorderLayout());
        status.putClientProperty("html.disable", true);
        status.addPropertyChangeListener("text", change -> status.setToolTipText(status.getText()));
        footer.add(status, BorderLayout.NORTH);
        var actions = wrappingRow(root, FlowLayout.RIGHT);
        var extraActions = new JPopupMenu();
        extraActions.add(open);
        extraActions.add(save);
        extraActions.addSeparator();
        extraActions.add(synchronize);
        if (loaded) {
            open.setVisible(false);
            save.setVisible(false);
            synchronize.setVisible(false);
        }
        var more = new JButton(IconFactory.of(IconFactory.Kind.SETTINGS, 16));
        more.putClientProperty("JComponent.minimumWidth", 0);
        more.setToolTipText(tr("Recetas y sincronización"));
        more.getAccessibleContext().setAccessibleName(tr("Recetas y sincronización"));
        more.addActionListener(event -> extraActions.show(more, 0, more.getHeight()));
        if (!loaded) actions.add(more);
        saveReport.setToolTipText(tr("Guardar informe HTML…"));
        actions.add(saveReport);
        actions.add(run);
        actions.add(stop);
        footer.add(actions, BorderLayout.SOUTH);
        root.add(footer, BorderLayout.SOUTH);

        open.addActionListener(e -> openRecipe());
        save.addActionListener(e -> saveRecipe());
        saveReport.addActionListener(e -> saveReport());
        synchronize.addActionListener(e -> synchronize());
        run.addActionListener(e -> start());
        stop.addActionListener(e -> cancel());
        stop.setEnabled(false);
        stop.setVisible(false);
        stop.addPropertyChangeListener("enabled", event -> {
            stop.setVisible(stop.isEnabled());
            run.setVisible(!stop.isEnabled());
            footer.revalidate();
        });
        saveReport.setEnabled(false);
        synchronize.setEnabled(false);
        synchronize.setToolTipText(tr("Compara tablas completas de MySQL, MariaDB, PostgreSQL o SQL Server y marca la clave primaria del destino."));
        if (mapping.getRowCount() == 0) mapping.addRow(new Object[]{"", "", true});
        if (!loaded) {
            left.watch(this::invalidateResult);
            right.watch(this::invalidateResult);
            right.profile.addActionListener(e -> updateDeletionReview());
            updateDeletionReview();
        }
        mapping.addTableModelListener(e -> invalidateResult());
        columns.addPropertyChangeListener("tableCellEditor", e -> { if (columns.isEditing()) invalidateResult(); });
        limit.addChangeListener(e -> invalidateResult());
        reviewDeletions.addActionListener(e -> invalidateResult());
        watchText(((JSpinner.DefaultEditor) limit.getEditor()).getTextField(), this::invalidateResult);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setContentPane(root);
        var screen = getGraphicsConfiguration();
        var bounds = screen.getBounds();
        var insets = getToolkit().getScreenInsets(screen);
        setSize(Math.min(1050, bounds.width - insets.left - insets.right - 24),
                Math.min(670, bounds.height - insets.top - insets.bottom - 24));
    }

    private void updateDeletionReview() {
        var type = right.selected().profile().type();
        boolean enabled = type == com.nexodb.model.DatabaseType.MYSQL || type == com.nexodb.model.DatabaseType.MARIADB;
        reviewDeletions.setEnabled(enabled);
        if (!enabled) reviewDeletions.setSelected(false);
    }

    private static JPanel wrappingRow(JPanel workspace, int alignment) {
        var layout = new WrapLayout();
        layout.setAlignment(alignment);
        return new JPanel(layout) {
            @Override public Dimension getPreferredSize() {
                var insets = workspace.getInsets();
                int width = workspace.getWidth() - insets.left - insets.right;
                return width > 0 ? layout.preferredLayoutSize(this, width) : super.getPreferredSize();
            }
        };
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
        synchronize.setEnabled(false);
    }

    private boolean commitMapping() { return !columns.isEditing() || columns.getCellEditor().stopCellEditing(); }

    private DataComparison.Recipe recipe() throws java.text.ParseException {
        var pairs = mappings();
        return new DataComparison.Recipe(left.source(), right.source(), pairs, (Integer) limit.getValue(),
                includeValues.isSelected(), synchronizationMode);
    }

    private List<DataComparison.Column> mappings() throws java.text.ParseException {
        if (!commitMapping()) throw new IllegalArgumentException(tr("Completa el mapeo."));
        limit.commitEdit();
        var pairs = new ArrayList<DataComparison.Column>();
        for (int i = 0; i < mapping.getRowCount(); i++) {
            pairs.add(new DataComparison.Column(String.valueOf(mapping.getValueAt(i, 0)).trim(),
                    String.valueOf(mapping.getValueAt(i, 1)).trim(), Boolean.TRUE.equals(mapping.getValueAt(i, 2))));
        }
        return List.copyOf(pairs);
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
            synchronizationMode = saved.synchronization();
            mapping.setRowCount(0);
            details.setRowCount(0);
            for (var column : saved.columns()) mapping.addRow(new Object[]{column.source(), column.target(), column.key()});
            reviewTabs.setSelectedIndex(0);
            status.setText(tr("Receta cargada."));
        } catch (Exception failure) { error(failure); }
    }

    private void saveRecipe() {
        try {
            var recipe = recipe();
            var picker = new JFileChooser();
            picker.setSelectedFile(new java.io.File("comparacion.json"));
            var mode = new JComboBox<>(new String[]{tr("Lote revisado"), tr("Origen → destino por lotes"),
                    tr("Ambos sentidos por lotes")});
            mode.setSelectedIndex(synchronizationMode.ordinal());
            mode.setToolTipText(tr("Por lotes se requieren claves primarias numéricas en ambas tablas MySQL o MariaDB."));
            var settings = new JPanel(new BorderLayout(0, 6));
            settings.add(new JLabel(tr("Modo de sincronización programada")), BorderLayout.NORTH);
            settings.add(mode, BorderLayout.CENTER);
            picker.setAccessory(settings);
            if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            var file = picker.getSelectedFile().toPath().toAbsolutePath();
            if (Files.exists(file) && JOptionPane.showConfirmDialog(this, tr("¿Reemplazar la receta existente?"),
                    tr("Guardar receta"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            var selectedMode = DataComparison.SynchronizationMode.values()[mode.getSelectedIndex()];
            new DataComparison.Recipe(recipe.source(), recipe.target(), recipe.columns(), recipe.limit(),
                    recipe.includeValues(), selectedMode).save(file);
            synchronizationMode = selectedMode;
            status.setText(tr("Receta guardada. Puedes abrirla desde Tareas programadas."));
        } catch (Exception failure) { error(failure); }
    }

    private void start() {
        try {
            boolean loaded = loadedLeft != null;
            var requested = loaded ? null : recipe();
            var cachedMapping = loaded ? mappings() : List.<DataComparison.Column>of();
            int rowLimit = (Integer) limit.getValue();
            var origin = loaded ? null : left.selected();
            var destination = loaded ? null : right.selected();
            boolean includeDeletions = reviewDeletions.isSelected();
            var cancellation = new SqlTransferControl();
            invalidateResult();
            long request = revision;
            control = cancellation;
            for (var button : List.of(run, open, save)) button.setEnabled(false);
            stop.setEnabled(true);
            status.setText(tr(loaded ? "Comparando los resultados cargados…" : "Leyendo y comparando los resultados…"));
            new SwingWorker<DataComparison.Review, Void>() {
                @Override protected DataComparison.Review doInBackground() throws Exception {
                    if (loaded) return new DataComparison.Review(DataComparison.compareLoaded(loadedLeft.result(),
                            loadedRight.result(), cachedMapping, rowLimit, cancellation), null);
                    try (var source = origin.openAuxiliary(true); var target = destination.openAuxiliary(true)) {
                        return destination.profile().readOnly()
                                ? new DataComparison.Review(DataComparison.compare(requested, source, target, cancellation), null)
                                : DataComparison.review(requested, source, target, cancellation, includeDeletions);
                    }
                }

                @Override protected void done() {
                    control = null;
                    for (var button : List.of(run, open, save)) button.setEnabled(true);
                    stop.setEnabled(false);
                    if (!isDisplayable() || request != revision) return;
                    try {
                        var review = get();
                        var result = review.result();
                        if (cancellation.cancelled()) {
                            status.setText(tr("Comparación cancelada."));
                            return;
                        }
                        for (var item : result.differences()) details.addRow(new Object[]{item.state(), String.join(" / ", item.key()),
                                item.sourceColumn(), item.targetColumn(), item.sourceValue(), item.targetValue()});
                        reviewed = new Reviewed(requested, result, review.synchronization(), rowLimit);
                        saveReport.setEnabled(!savingReport);
                        synchronize.setEnabled(review.synchronization() != null);
                        reviewTabs.setSelectedIndex(2);
                        String block = review.synchronizationBlock();
                        status.setText(block.isBlank() ? result.summary() : result.summary() + " · " + tr(block));
                    } catch (Exception failure) {
                        if (cancellation.cancelled()) status.setText(tr("Comparación cancelada."));
                        else if (isDisplayable()) error(failure);
                    }
                }
            }.execute();
        } catch (Exception failure) { error(failure); }
    }

    private void synchronize() {
        var current = reviewed;
        if (current == null || current.synchronization() == null || synchronizing) return;
        var plan = current.synchronization();
        var origin = left.selected();
        var destination = right.selected();
        var items = new DefaultTableModel(new Object[]{tr("Aplicar"), tr("Acción"), tr("Clave"), tr("Columnas")}, 0) {
            @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int row, int column) { return column == 0; }
        };
        for (var change : plan.changes()) items.addRow(new Object[]{false,
                tr(switch (change.operation()) {
                    case INSERT -> "Insertar";
                    case UPDATE -> "Actualizar";
                    case DELETE -> "Eliminar";
                }),
                String.join(" / ", change.key()), String.join(", ", change.fields().stream().map(MysqlRowSynchronization.Field::column).toList())});
        var table = new JTable(items);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setMaxWidth(80);
        var values = new JTextArea(5, 40);
        values.setEditable(false);
        values.setLineWrap(true);
        values.setWrapStyleWord(true);
        table.getSelectionModel().addListSelectionListener(event -> {
            int row = table.getSelectedRow();
            if (row < 0) return;
            var change = plan.changes().get(row);
            values.setText(change.fields().stream().map(field -> field.column() + "   " + field.before()
                    + " → " + field.after()).collect(java.util.stream.Collectors.joining("\n")));
            values.setCaretPosition(0);
        });
        table.setRowSelectionInterval(0, 0);
        var grid = new JScrollPane(table);
        grid.setPreferredSize(new Dimension(540, 180));
        var review = new JPanel(new BorderLayout(0, 6));
        var heading = new JPanel(new GridLayout(0, 1, 0, 4));
        heading.add(new JLabel(destination.profile().name() + " · " + plan.target() + " · " + plan.account()));
        heading.add(new JLabel(tr("Marca las filas que quieres aplicar. Se muestran %s de %s cambios.",
                plan.changes().size(), plan.total())));
        heading.add(new JLabel(tr("La base aplica sus restricciones y disparadores.")));
        review.add(heading, BorderLayout.NORTH);
        review.add(grid, BorderLayout.CENTER);
        review.add(new JScrollPane(values), BorderLayout.SOUTH);
        if (JOptionPane.showConfirmDialog(this, review, tr("Sincronizar filas"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION || current != reviewed) return;
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        var selected = new ArrayList<Integer>();
        for (int i = 0; i < items.getRowCount(); i++) if (Boolean.TRUE.equals(items.getValueAt(i, 0))) selected.add(i);
        if (selected.isEmpty()) {
            status.setText(tr("Marca al menos una fila para sincronizar."));
            return;
        }
        long deletions = selected.stream().filter(index -> plan.changes().get(index).operation()
                == MysqlRowSynchronization.Operation.DELETE).count();
        if (deletions > 0 && !Confirmations.ask(this, "Confirmar eliminaciones",
                tr("Se eliminarán %s filas de %s. Las claves foráneas y los disparadores pueden afectar filas relacionadas.",
                        deletions, plan.target()))) return;
        var cancellation = new SqlTransferControl();
        control = cancellation;
        synchronizing = true;
        for (var button : List.of(run, open, save, synchronize)) button.setEnabled(false);
        stop.setToolTipText(tr("Cancelar sincronización"));
        stop.setEnabled(true);
        status.setText(tr("Verificando y sincronizando las filas elegidas…"));
        new SwingWorker<MysqlRowSynchronization.Result, Void>() {
            @Override protected MysqlRowSynchronization.Result doInBackground() throws Exception {
                try (var source = origin.openAuxiliary(true); var writer = destination.openAuxiliary(false)) {
                    return MysqlRowSynchronization.apply(plan, selected, source, writer, cancellation);
                }
            }

            @Override protected void done() {
                control = null;
                synchronizing = false;
                if (!isDisplayable()) return;
                for (var button : List.of(run, open, save)) button.setEnabled(true);
                stop.setToolTipText(tr("Cancelar comparación"));
                stop.setEnabled(false);
                invalidateResult();
                try {
                    var result = get();
                    status.setText(tr("Insertadas %s, actualizadas %s, eliminadas %s. Vuelve a comparar.",
                            result.inserted(), result.updated(), result.deleted()));
                } catch (ExecutionException failure) {
                    if (failure.getCause() instanceof java.util.concurrent.CancellationException)
                        status.setText(tr("Sincronización cancelada. Vuelve a comparar."));
                    else status.setText(tr("Sincronización detenida. %s", failure.getCause().getMessage()));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    status.setText(tr("La revisión se interrumpió. Vuelve a comparar."));
                }
            }
        }.execute();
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
                if (current.recipe() == null)
                    current.result().writeHtml(loadedLeft.name(), loadedRight.name(), current.limit(), file);
                else current.result().writeHtml(current.recipe(), file);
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

