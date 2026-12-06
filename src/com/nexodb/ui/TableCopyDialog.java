package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.RelatedTablePlan;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.TransferCompatibilityPolicy;
import com.nexodb.model.DatabaseType;
import com.nexodb.db.RelatedMigrationRecipe;
import com.nexodb.db.RelatedMigrationRecipe.Mode;
import com.nexodb.db.RelatedRowTransfer;
import com.nexodb.db.RelatedTableMigration;
import com.nexodb.util.AppSettings;
import static com.nexodb.db.TableCopyService.*;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Copies a table between databases or active connections without exposing credentials. */
public final class TableCopyDialog extends CenteredDialog {
    private final JdbcSession source;
    private final SchemaItem sourceTable;
    private final JComboBox<SessionOption> targetConnection = new JComboBox<>();
    private final JComboBox<String> targetDatabase = new JComboBox<>();
    private final JTextField targetName = new JTextField(28);
    private final JCheckBox copyStructure = UiLanguage.text(new JCheckBox(tr("Copiar estructura"), true), UiLanguage.key("Copiar estructura"));
    private final JCheckBox copyData = UiLanguage.text(new JCheckBox(tr("Copiar datos"), true), UiLanguage.key("Copiar datos"));
    private final JCheckBox replace = UiLanguage.text(new JCheckBox(tr("Reemplazar la tabla si ya existe"), false), UiLanguage.key("Reemplazar la tabla si ya existe"));
    private final JComboBox<DataMode> dataMode = new JComboBox<>(DataMode.values());
    private final JComboBox<TransferCompatibilityPolicy.Mode> compatibility = new JComboBox<>(TransferCompatibilityPolicy.Mode.values());
    private final JCheckBox includeDependents = new JCheckBox(tr("Incluir también las tablas que dependen de la seleccionada"));
    private final JComboBox<Mode> migrationMode = new JComboBox<>(Mode.values());
    private final JButton loadRecipe = new JButton(tr("Abrir tarea…"));
    private final JButton cancel = new JButton(tr("Cancelar migración"));
    private final AtomicBoolean migrationCancelled = new AtomicBoolean();
    private final JButton copy = UiLanguage.text(new JButton(tr("Copiar tabla")), UiLanguage.key("Copiar tabla"));
    private final JButton verify = UiLanguage.text(new JButton(tr("Verificar copia")), UiLanguage.key("Verificar copia"));
    private final JButton close = UiLanguage.text(new JButton(tr("Cerrar")), UiLanguage.key("Cerrar"));
    private final JProgressBar progress = new JProgressBar();
    private final JLabel state = UiLanguage.text(new JLabel(tr("Selecciona el destino.")), UiLanguage.key("Selecciona el destino."));
    private final Runnable completed;
    private final boolean duplicate;
    private final boolean related;
    private int destinationRequest;
    private RelatedMigrationRecipe activeRecipe;
    private String requestedNamespace;

    public TableCopyDialog(Window owner, JdbcSession source, SchemaItem sourceTable,
                           List<JdbcSession> sessions, Runnable completed) {
        this(owner, source, sourceTable, sessions, completed, false);
    }

    public TableCopyDialog(Window owner, JdbcSession source, SchemaItem sourceTable,
                           List<JdbcSession> sessions, Runnable completed, boolean duplicate) {
        this(owner, source, sourceTable, sessions, completed, duplicate, false);
    }

    TableCopyDialog(Window owner, JdbcSession source, SchemaItem sourceTable,
                    List<JdbcSession> sessions, Runnable completed, boolean duplicate, boolean related) {
        super(owner, tr(related ? "Migrar tablas relacionadas" : "Copiar tabla a otra base"),
                related ? ModalityType.MODELESS : ModalityType.APPLICATION_MODAL);
        UiLanguage.title(this, UiLanguage.key(related ? "Migrar tablas relacionadas" : "Copiar tabla a otra base"));
        this.source = source;
        this.sourceTable = sourceTable;
        this.completed = completed == null ? () -> {} : completed;
        this.duplicate = duplicate;
        this.related = related;
        for (JdbcSession session : sessions) {
            if (session != null && session.isOpen() && (!related || RelatedTableMigration.supports(session.profile().type()))) {
                targetConnection.addItem(new SessionOption(session));
            }
        }
        int duplicateLimit = Math.min(sourceTable.name().length(), 58);
        targetName.setText(duplicate ? sourceTable.name().substring(0, duplicateLimit) + "_copia" : sourceTable.name());
        if (duplicate) {
            UiLanguage.title(this, UiLanguage.key("Duplicar estructura o datos…"));
            targetConnection.setEnabled(false);
            targetDatabase.setEnabled(false);
            copyStructure.setEnabled(false);
            replace.setEnabled(false);
            dataMode.setSelectedItem(DataMode.ALL);
            dataMode.setEnabled(false);
        }
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setContentPane(build());
        bind();
        setMinimumSize(new Dimension(650, 400));
        pack();
        selectInitialTarget();
        loadDatabases();
    }

    public void showDialog() { setVisible(true); }

    private JComponent build() {
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(18, 20, 16, 20));
        String heading = related ? tr("Migrar ") : tr("Copiar ");
        String description = related ? tr("Revisa las tablas relacionadas antes de copiar o comparar sus filas.")
                : tr("El origen no se modifica. Selecciona otra base o conexión como destino.");
        JLabel title = new JLabel("<html><b style='font-size:14px'>" + heading + html(sourceTable.qualifiedName())
                + "</b><br>" + description + "</html>",
                IconFactory.of(IconFactory.Kind.TABLE, 32), JLabel.LEFT);
        title.setIconTextGap(12);
        root.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(6, 6, 6, 6); gc.fill = GridBagConstraints.HORIZONTAL; gc.gridy = 0;
        row(form, gc, tr("Conexión de destino"), targetConnection);
        row(form, gc, tr("Base / esquema de destino"), targetDatabase);
        if (related) {
            JPanel scope = new JPanel(new GridLayout(0, 1, 3, 3));
            scope.add(new JLabel(tr("Tabla seleccionada y todas las tablas que referencia.")));
            scope.add(includeDependents);
            row(form, gc, tr("Alcance"), scope);
            row(form, gc, tr("Operación"), migrationMode);
        } else {
            row(form, gc, tr("Nombre de la tabla"), targetName);
            JPanel options = new JPanel(new GridLayout(0, 1, 3, 3));
            options.add(copyStructure); options.add(copyData); options.add(replace);
            row(form, gc, tr("Opciones"), options);
            row(form, gc, tr("Modo de datos"), dataMode);
            row(form, gc, tr("Política de compatibilidad"), compatibility);
        }
        root.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(8, 8));
        progress.setIndeterminate(true); progress.setVisible(false);
        JPanel activity = new JPanel(new BorderLayout(8, 0)); activity.add(state, BorderLayout.CENTER); activity.add(progress, BorderLayout.EAST);
        footer.add(activity, BorderLayout.NORTH);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        copy.setIcon(IconFactory.of(IconFactory.Kind.TABLE, 16));
        verify.setIcon(IconFactory.of(IconFactory.Kind.TEST, 16));
        close.setIcon(IconFactory.of(IconFactory.Kind.CANCEL, 16));
        copy.setBackground(IconFactory.BLUE); copy.setForeground(Color.WHITE);
        if (related) {
            UiLanguage.text(copy, UiLanguage.key("Revisar plan…"));
            cancel.setVisible(false);
            actions.add(loadRecipe);
            actions.add(cancel);
        } else actions.add(verify);
        actions.add(copy); actions.add(close); footer.add(actions, BorderLayout.SOUTH);
        root.add(footer, BorderLayout.SOUTH);
        return root;
    }

    private static void row(JPanel panel, GridBagConstraints gc, String label, Component field) {
        gc.gridx = 0; gc.weightx = 0; panel.add(UiLanguage.text(new JLabel(), UiLanguage.caption(label), ":"), gc);
        gc.gridx = 1; gc.weightx = 1; panel.add(field, gc); gc.gridy++;
    }

    private void bind() {
        targetConnection.addActionListener(e -> loadDatabases());
        if (related) targetDatabase.addActionListener(e -> copy.setEnabled(
                targetDatabase.getSelectedItem() != null && !progress.isVisible()));
        copyStructure.addActionListener(e -> replace.setEnabled(!duplicate && copyStructure.isSelected()));
        copy.addActionListener(e -> { if (related) reviewMigration(); else startCopy(); });
        verify.addActionListener(e -> verifyCopy());
        close.addActionListener(e -> dispose());
        loadRecipe.addActionListener(e -> loadMigrationRecipe());
        cancel.addActionListener(e -> {
            migrationCancelled.set(true);
            cancel.setEnabled(false);
            state.setText(tr("Cancelando y limpiando los cambios…"));
        });
        getRootPane().setDefaultButton(copy);
    }

    private void selectInitialTarget() {
        for (int i = 0; i < targetConnection.getItemCount(); i++) {
            if (targetConnection.getItemAt(i).session() != source) { targetConnection.setSelectedIndex(i); return; }
        }
    }

    private JdbcSession target() {
        SessionOption option = (SessionOption) targetConnection.getSelectedItem();
        return option == null ? null : option.session();
    }

    private void loadDatabases() {
        JdbcSession target = target();
        int request = ++destinationRequest;
        String preferred = requestedNamespace;
        requestedNamespace = null;
        targetDatabase.removeAllItems();
        copy.setEnabled(false);
        verify.setEnabled(false);
        if (target == null) return;
        UiLanguage.text(state, UiLanguage.key("Cargando bases de "), target.profile().name(), "…");
        new SwingWorker<List<String>, Void>() {
            @Override protected List<String> doInBackground() throws Exception {
                List<String> names = new ArrayList<>();
                if (target.profile().type() == DatabaseType.SQLITE) {
                    try (var statement = target.connection().createStatement(); var rows = statement.executeQuery("PRAGMA database_list")) {
                        while (rows.next()) names.add(rows.getString("name"));
                    }
                    return List.copyOf(names);
                }
                DatabaseMetaData metadata = target.connection().getMetaData();
                if (catalogNamespace(target.profile().type())) try (ResultSet rs = metadata.getCatalogs()) {
                    while (rs.next()) { String name = rs.getString(1); if (name != null && !name.isBlank()) names.add(name); }
                }
                if (names.isEmpty()) try (ResultSet rs = metadata.getSchemas()) {
                    while (rs.next()) { String name = rs.getString(1); if (name != null && !name.isBlank()) names.add(name); }
                }
                names.sort(String.CASE_INSENSITIVE_ORDER);
                return names.stream().distinct().toList();
            }
            @Override protected void done() {
                if (request != destinationRequest) return;
                try {
                    for (String name : get()) targetDatabase.addItem(name);
                    String sourceDb = preferred == null ? copyNamespace(source.profile().type(), sourceTable) : preferred;
                    if (duplicate || preferred != null) targetDatabase.setSelectedIndex(-1);
                    for (int i = 0; i < targetDatabase.getItemCount(); i++) {
                        String candidate = targetDatabase.getItemAt(i);
                        if (duplicate || preferred != null ? sourceDb.equals(candidate) : sourceDb.equalsIgnoreCase(candidate)) { targetDatabase.setSelectedIndex(i); break; }
                    }
                    state.setText(targetDatabase.getSelectedItem() == null ? tr("No se encontraron bases en el destino.") : tr("Destino listo."));
                    copy.setEnabled(related ? targetDatabase.getSelectedItem() != null
                            : targetDatabase.getSelectedItem() != null && !target.profile().readOnly());
                    verify.setEnabled(targetDatabase.getSelectedItem() != null);
                    if (target.profile().readOnly()) UiLanguage.text(state, UiLanguage.key("La conexión de destino está configurada como solo lectura."));
                } catch (Exception error) {
                    UiLanguage.text(state, UiLanguage.key("No se pudieron cargar las bases del destino."));
                }
            }
        }.execute();
    }

    private void loadMigrationRecipe() {
        JFileChooser picker = new JFileChooser();
        picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(tr("Tarea de migración JSON"), "json"));
        if (picker.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            RelatedMigrationRecipe recipe = RelatedMigrationRecipe.load(picker.getSelectedFile().toPath());
            if (!recipe.origin().equals(source.profile().id()) || !recipe.seed().equals(RelatedMigrationRecipe.asTable(sourceTable))) {
                warn(tr("Abre el asistente desde la tabla y la conexión de origen de esta tarea.")
                        + "\n" + recipe.seed().label());
                return;
            }
            for (int index = 0; index < targetConnection.getItemCount(); index++) {
                SessionOption option = targetConnection.getItemAt(index);
                if (!option.session().profile().id().equals(recipe.destination())) continue;
                activeRecipe = recipe;
                includeDependents.setSelected(recipe.includeDependents());
                migrationMode.setSelectedItem(recipe.mode());
                requestedNamespace = recipe.namespace();
                if (targetConnection.getSelectedIndex() == index) loadDatabases();
                else targetConnection.setSelectedIndex(index);
                return;
            }
            warn(tr("Abre la conexión de destino guardada en esta tarea e inicia el asistente de nuevo."));
        } catch (java.io.IOException error) {
            warn(error.getMessage());
        }
    }

    private void saveMigrationRecipe(RelatedMigrationRecipe recipe) {
        JFileChooser picker = new JFileChooser();
        picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(tr("Tarea de migración JSON"), "json"));
        picker.setSelectedFile(new java.io.File("migracion-" + sourceTable.name().replaceAll("[^\\p{L}\\p{N}_-]", "_") + ".json"));
        if (picker.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        var path = picker.getSelectedFile().toPath();
        if (java.nio.file.Files.exists(path) && JOptionPane.showConfirmDialog(this,
                tr("¿Reemplazar el archivo de tarea seleccionado?"), tr("Guardar tarea"),
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try {
            recipe.save(path);
            activeRecipe = recipe;
            state.setText(tr("Tarea de migración guardada."));
        } catch (java.io.IOException error) {
            warn(error.getMessage());
        }
    }

    private record MigrationReview(RelatedTablePlan plan, List<RelatedRowTransfer.ColumnMapping> columns) {}

    private void reviewMigration() {
        JdbcSession target = target();
        String namespace = (String) targetDatabase.getSelectedItem();
        if (target == null || namespace == null || !LicenseGate.ensure(this)) return;
        boolean dependents = includeDependents.isSelected();
        Mode mode = (Mode) migrationMode.getSelectedItem();
        List<RelatedRowTransfer.ColumnMapping> saved = activeRecipe != null
                && activeRecipe.destination().equals(target.profile().id())
                && activeRecipe.namespace().equals(namespace)
                && activeRecipe.includeDependents() == dependents ? activeRecipe.mappings() : List.of();
        setRunning(true, tr("Leyendo tablas y claves foráneas…"));
        new SwingWorker<MigrationReview, Void>() {
            @Override protected MigrationReview doInBackground() throws Exception {
                try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = target.openAuxiliary(mode == Mode.COMPARE)) {
                    RelatedTablePlan plan = RelatedTablePlan.read(reader, sourceTable, dependents);
                    if (mode == Mode.CREATE) {
                        RelatedTableMigration.verifyDestination(writer, namespace, plan);
                        return new MigrationReview(plan, List.of());
                    }
                    if (mode == Mode.CHECKPOINTED)
                        RelatedRowTransfer.validateCheckpoints(reader, writer, namespace, plan);
                    return new MigrationReview(plan, RelatedRowTransfer.columnsToReview(reader, writer, namespace, plan, saved));
                }
            }

            @Override protected void done() {
                setRunning(false, "");
                try {
                    MigrationReview review = get();
                    RelatedTablePlan plan = review.plan();
                    state.setText(tr("Plan listo para revisar."));
                    String details = tr("Destino") + " · " + target.profile().name() + " · " + namespace + "\n\n"
                            + tr("Tablas") + " (" + plan.tables().size() + ")\n"
                            + String.join("\n", plan.tables().stream().map(RelatedTablePlan.Table::label).toList())
                            + "\n\n" + tr("Claves foráneas") + " (" + plan.keys().size() + ")\n"
                            + String.join("\n", plan.keys().stream()
                                    .map(key -> key.child().label() + " → " + key.parent().label()).toList());
                    JTextArea preview = new JTextArea(details, mode == Mode.CREATE ? 17 : 8, 54);
                    preview.setEditable(false);
                    preview.setCaretPosition(0);
                    JPanel panel = new JPanel(new BorderLayout(0, 10));
                    panel.add(new JScrollPane(preview), BorderLayout.NORTH);
                    var columns = new javax.swing.table.DefaultTableModel(
                            new Object[]{tr("Tabla"), tr("Columna de origen"), tr("Columna de destino")}, 0) {
                        @Override public boolean isCellEditable(int row, int column) { return column == 2; }
                    };
                    JTable table = new JTable(columns);
                    table.putClientProperty("terminateEditOnFocusLost", true);
                    if (mode != Mode.CREATE) {
                        for (var match : review.columns())
                            columns.addRow(new Object[]{match.table().label(), match.source(), match.target()});
                        JPanel mapping = new JPanel(new BorderLayout(0, 4));
                        mapping.add(new JLabel(tr("Edita los nombres de destino en la tercera columna.")), BorderLayout.NORTH);
                        JScrollPane scroll = new JScrollPane(table);
                        scroll.setPreferredSize(new Dimension(560, 205));
                        mapping.add(scroll, BorderLayout.CENTER);
                        panel.add(mapping, BorderLayout.CENTER);
                    }
                    boolean supportsBatches = mode == Mode.RESUME
                            && RelatedRowTransfer.supportsCheckpoints(source.profile().type())
                            && RelatedRowTransfer.supportsCheckpoints(target.profile().type());
                    Object[] buttons = supportsBatches
                            ? new Object[]{mode.toString(), tr("Guardar tarea…"), tr("Copiar por lotes y reanudar…"), tr("Volver")}
                            : new Object[]{mode.toString(), tr("Guardar tarea…"), tr("Volver")};
                    int action = JOptionPane.showOptionDialog(TableCopyDialog.this, panel, tr("Revisar migración"),
                            JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, buttons, buttons[buttons.length - 1]);
                    boolean batchShortcut = supportsBatches && action == 2;
                    if (action != 0 && action != 1 && !batchShortcut) return;
                    if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
                    List<RelatedRowTransfer.ColumnMapping> mappings = new ArrayList<>();
                    for (int i = 0; i < review.columns().size(); i++) {
                        var previous = review.columns().get(i);
                        mappings.add(new RelatedRowTransfer.ColumnMapping(previous.table(), previous.source(),
                                java.util.Objects.toString(columns.getValueAt(i, 2), "")));
                    }
                    Mode reviewedMode = batchShortcut ? Mode.CHECKPOINTED : mode;
                    var recipe = new RelatedMigrationRecipe(source.profile().id(), RelatedMigrationRecipe.asTable(sourceTable),
                            target.profile().id(), namespace, dependents, reviewedMode, mappings);
                    if (action == 1) saveMigrationRecipe(recipe);
                    else if (mode == Mode.CREATE) runMigration(target, namespace, dependents, plan);
                    else if (reviewedMode != Mode.CHECKPOINTED || Confirmations.ask(TableCopyDialog.this, "Copiar por lotes y reanudar…",
                            tr("Los lotes confirmados permanecen en la base si la copia se detiene. Para reanudar, abre la misma receta o repite la misma selección."))) {
                        runRowComparison(target, recipe, plan);
                    }
                } catch (Exception error) {
                    migrationError(error);
                }
            }
        }.execute();
    }

    private void runRowComparison(JdbcSession target, RelatedMigrationRecipe recipe, RelatedTablePlan reviewed) {
        boolean checkpointed = recipe.mode() == Mode.CHECKPOINTED;
        boolean write = recipe.mode() != Mode.COMPARE;
        if (checkpointed) activeRecipe = recipe;
        migrationCancelled.set(false);
        cancel.setVisible(true);
        cancel.setEnabled(true);
        setRunning(true, tr("Comprobando las claves de las tablas…"));
        new SwingWorker<List<RelatedRowTransfer.Comparison>, String>() {
            private java.nio.file.Path report;

            @Override protected List<RelatedRowTransfer.Comparison> doInBackground() throws Exception {
                try (JdbcSession reader = source.openAuxiliary(true); JdbcSession destination = target.openAuxiliary(!write)) {
                    RelatedTableMigration.startSourceSnapshot(reader);
                    RelatedTablePlan plan = RelatedTablePlan.read(reader, sourceTable, recipe.includeDependents());
                    if (!reviewed.equals(plan)) throw new SQLException(tr("Las relaciones de origen cambiaron. Vuelve a revisar el plan."));
                    if (checkpointed) {
                        var result = RelatedRowTransfer.runCheckpointed(reader, destination, recipe.namespace(), plan, recipe.mappings(),
                                AppSettings.file().resolveSibling("migration-checkpoints"), migrationCancelled::get, this::publish);
                        report = result.file();
                        return result.tables();
                    }
                    return RelatedRowTransfer.run(reader, destination, recipe.namespace(), plan,
                            recipe.mappings(), write, migrationCancelled::get, message -> publish(message));
                }
            }

            @Override protected void process(List<String> messages) {
                if (!migrationCancelled.get()) state.setText(messages.get(messages.size() - 1));
            }

            @Override protected void done() {
                cancel.setVisible(false);
                setRunning(false, "");
                try {
                    var results = get();
                    activeRecipe = recipe;
                    if (write) completed.run();
                    StringBuilder details = new StringBuilder();
                    for (var item : results) {
                        details.append(item.table().label()).append('\n')
                                .append(tr("Iguales")).append(" · ").append(item.matching()).append("    ")
                                .append(tr("Faltantes")).append(" · ").append(item.missing()).append("    ")
                                .append(tr("Distintas")).append(" · ").append(item.different()).append("    ")
                                .append(tr("Solo en destino")).append(" · ").append(item.extra()).append("    ")
                                .append(tr("Insertadas")).append(" · ").append(item.inserted()).append('\n');
                        for (var example : item.examples())
                            details.append("  ").append(example.type()).append(" · ").append(String.join(" | ", example.key())).append('\n');
                        details.append('\n');
                    }
                    if (report != null) details.append(tr("Registro de avance")).append(" · ").append(report);
                    JTextArea summary = new JTextArea(details.toString(), 16, 62);
                    summary.setEditable(false);
                    summary.setCaretPosition(0);
                    boolean missing = checkpointed && results.stream().anyMatch(item -> item.missing() > 0);
                    boolean differences = checkpointed && results.stream().anyMatch(item -> item.different() > 0);
                    state.setText(tr(missing ? "Copia por lotes incompleta. Revisa las filas faltantes."
                            : differences ? "Copia por lotes terminada con diferencias."
                            : write ? "Copia de filas faltantes completada." : "Comparación completada."));
                    JOptionPane.showMessageDialog(TableCopyDialog.this, new JScrollPane(summary),
                            state.getText(), JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception error) {
                    migrationError(error);
                }
            }
        }.execute();
    }

    private void runMigration(JdbcSession target, String namespace, boolean dependents, RelatedTablePlan reviewed) {
        migrationCancelled.set(false);
        cancel.setVisible(true);
        cancel.setEnabled(true);
        setRunning(true, tr("Comprobando el plan de migración…"));
        new SwingWorker<RelatedTableMigration.Report, String>() {
            @Override protected RelatedTableMigration.Report doInBackground() throws Exception {
                try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = target.openAuxiliary(false)) {
                    RelatedTableMigration.startSourceSnapshot(reader);
                    RelatedTablePlan plan = RelatedTablePlan.read(reader, sourceTable, dependents);
                    if (!reviewed.equals(plan)) throw new SQLException(tr("Las relaciones de origen cambiaron. Vuelve a revisar el plan."));
                    return RelatedTableMigration.run(reader, writer, namespace, plan,
                            migrationCancelled::get, message -> publish(message));
                }
            }

            @Override protected void process(List<String> messages) {
                if (!migrationCancelled.get()) state.setText(messages.get(messages.size() - 1));
            }

            @Override protected void done() {
                cancel.setVisible(false);
                setRunning(false, "");
                try {
                    RelatedTableMigration.Report report = get();
                    String totals = tr("Tablas") + " · " + report.tables() + "    " + tr("Filas") + " · " + report.rows()
                            + "    " + tr("Claves foráneas") + " · " + report.keys();
                    state.setText(totals);
                    completed.run();
                    JTextArea details = new JTextArea(totals
                            + (report.warnings().isEmpty() ? "" : "\n\n" + tr("Advertencias") + "\n"
                            + String.join("\n", report.warnings())));
                    details.setEditable(false);
                    details.setLineWrap(true);
                    details.setWrapStyleWord(true);
                    JScrollPane scroll = new JScrollPane(details);
                    scroll.setPreferredSize(new Dimension(510, report.warnings().isEmpty() ? 55 : 230));
                    JOptionPane.showMessageDialog(TableCopyDialog.this, scroll,
                            tr("Migración completada"), JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception error) {
                    migrationError(error);
                }
            }
        }.execute();
    }

    private void migrationError(Exception error) {
        Throwable cause = error.getCause() == null ? error : error.getCause();
        state.setText(tr("Migración detenida."));
        warn(cause.getMessage());
    }

    private void startCopy() {
        JdbcSession target = target();
        String database = (String) targetDatabase.getSelectedItem();
        String name = targetName.getText().trim();
        if (target == null || database == null || database.isBlank()) return;
        if (name.isBlank()) { warn(tr("Escribe el nombre de la tabla de destino.")); return; }
        if (!copyStructure.isSelected() && !copyData.isSelected()) { warn(tr("Selecciona estructura, datos o ambos.")); return; }
        if (target.profile().readOnly()) { warn(tr("La conexión de destino es de solo lectura.")); return; }
        if (source == target && copyNamespace(source.profile().type(), sourceTable).equalsIgnoreCase(database) && sourceTable.name().equalsIgnoreCase(name)) {
            warn(tr("El origen y el destino son la misma tabla.")); return;
        }
        if(!LicenseGate.ensure(this)||!Confirmations.ask(this,"Copiar tabla",source.profile().name()+" · "+sourceTable.name()+" → "+target.profile().name()+" · "+database+"."+name+"\n"+tr("Estructura: ")+copyStructure.isSelected()+" · "+tr("Datos: ")+copyData.isSelected()+" · "+tr("Reemplazar: ")+replace.isSelected()+"\n"+tr("¿Iniciar la copia con estas opciones?")))return;
        setRunning(true, tr("Copiando tabla…"));
        new SwingWorker<CopyReport, Integer>() {
            @Override protected CopyReport doInBackground() throws Exception {
                if (duplicate) {
                    try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = target.openAuxiliary(false)) {
                        return copyTable(reader, sourceTable, writer, database, name, true, copyData.isSelected(),
                                false, false, (TransferCompatibilityPolicy.Mode) compatibility.getSelectedItem());
                    }
                }
                return copyTable(source, sourceTable, target, database, name, copyStructure.isSelected(), copyData.isSelected(),
                        replace.isSelected(), dataMode.getSelectedItem() == DataMode.MISSING_ONLY,
                        (TransferCompatibilityPolicy.Mode) compatibility.getSelectedItem());
            }
            @Override protected void done() {
                setRunning(false, "");
                try {
                    CopyReport report = get();
                    UiLanguage.text(state, UiLanguage.key("Copia completada: "), report.inserted(), UiLanguage.key(" nuevas; "), report.skipped(), UiLanguage.key(" ya existían."));
                    completed.run();
                    JOptionPane.showMessageDialog(DialogPosition.owner(TableCopyDialog.this),
                            tr("La copia terminó correctamente.\n\nDestino: ") + report.destination()
                                    + tr("\nFilas insertadas: ") + report.inserted() + tr("\nFilas que ya existían: ") + report.skipped(),
                            tr("Copia completada"), JOptionPane.INFORMATION_MESSAGE);
                    if (!report.warnings().isEmpty()) {
                        JOptionPane.showMessageDialog(DialogPosition.owner(TableCopyDialog.this),
                                tr("Revisa las advertencias de la copia:\n\n")
                                        + String.join("\n", report.warnings()),
                                tr("Advertencias de compatibilidad"), JOptionPane.WARNING_MESSAGE);
                    }
                } catch (Exception error) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    UiLanguage.text(state, UiLanguage.key("No se pudo copiar la tabla."));
                    JOptionPane.showMessageDialog(DialogPosition.owner(TableCopyDialog.this), cause.getMessage(), tr("Error al copiar"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void setRunning(boolean running, String text) {
        progress.setVisible(running); copy.setEnabled(!running); verify.setEnabled(!running); close.setEnabled(!running);
        includeDependents.setEnabled(!running);
        migrationMode.setEnabled(!running);
        loadRecipe.setEnabled(!running);
        setDefaultCloseOperation(running ? DO_NOTHING_ON_CLOSE : DISPOSE_ON_CLOSE);
        targetConnection.setEnabled(!running && !duplicate); targetDatabase.setEnabled(!running && !duplicate); targetName.setEnabled(!running);
        copyStructure.setEnabled(!running && !duplicate); copyData.setEnabled(!running); dataMode.setEnabled(!running && !duplicate);
        compatibility.setEnabled(!running);
        replace.setEnabled(!running && !duplicate && copyStructure.isSelected());
        if (!text.isBlank()) state.setText(text);
    }

    private void verifyCopy() {
        JdbcSession target = target();
        String database = (String) targetDatabase.getSelectedItem();
        String name = targetName.getText().trim();
        if (target == null || database == null || name.isBlank()) return;
        setRunning(true, tr("Verificando filas por clave primaria…"));
        new SwingWorker<Verification, Void>() {
            @Override protected Verification doInBackground() throws Exception {
                if (!tableExists(target, database, name)) throw new SQLException(tr("La tabla de destino todavía no existe."));
                return verifyTable(source, sourceTable, target, database, name);
            }
            @Override protected void done() {
                setRunning(false, "");
                try {
                    Verification result = get();
                    String detail = result.hasKeys()
                            ? tr("Filas en origen: ") + result.sourceRows() + tr("\nFilas en destino: ") + result.targetRows()
                                + tr("\nFaltan en destino: ") + result.missing() + tr("\nAdicionales en destino: ") + result.extra()
                            : tr("Filas en origen: ") + result.sourceRows() + tr("\nFilas en destino: ") + result.targetRows()
                                + tr("\n\nLa tabla no tiene clave primaria; solamente se pudieron comparar los conteos.");
                    UiLanguage.text(state, (result.missing() == 0 ? tr("Verificación completa: no faltan filas.") : tr("Verificación: faltan ") + result.missing()), UiLanguage.key(" filas."));
                    JOptionPane.showMessageDialog(DialogPosition.owner(TableCopyDialog.this), detail, tr("Resultado de la verificación"), JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception error) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    UiLanguage.text(state, UiLanguage.key("No se pudo verificar la copia."));
                    JOptionPane.showMessageDialog(DialogPosition.owner(TableCopyDialog.this), cause.getMessage(), tr("Error al verificar"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void warn(String message) { JOptionPane.showMessageDialog(DialogPosition.owner(this), message, tr("Revisa la copia"), JOptionPane.WARNING_MESSAGE); }
    private static String html(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    private record SessionOption(JdbcSession session) {
        @Override public String toString() { return session.profile().name() + " · " + session.profile().host() + ":" + session.profile().port(); }
    }
    private enum DataMode {
        MISSING_ONLY("Solo filas faltantes / reanudar (recomendado)"),
        ALL("Insertar todas las filas");
        private final String label;
        DataMode(String label) { this.label = label; }
        @Override public String toString() { return tr(label); }
    }
}
