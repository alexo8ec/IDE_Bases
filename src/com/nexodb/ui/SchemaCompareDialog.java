package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.MigrationArtifactService;
import com.nexodb.db.MysqlIndexComparison;
import com.nexodb.db.PostgresColumnMigration;
import com.nexodb.db.RoutineTransfer;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.db.SchemaMetadataReader.SchemaDef;
import com.nexodb.db.SchemaMetadataReader.DbObject;
import com.nexodb.db.SchemaMetadataReader.ColumnDef;
import com.nexodb.model.DatabaseType;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** Compares catalogs/schemas from one or two active connections. */
public final class SchemaCompareDialog extends CenteredDialog {
    private final JComboBox<SessionOption> sourceConnection = new JComboBox<>();
    private final JComboBox<SessionOption> targetConnection = new JComboBox<>();
    private final BiConsumer<JdbcSession, String> scriptConsumer;
    private final BiConsumer<JdbcSession, RoutineTransfer.Replacement> replacementConsumer;
    private final JComboBox<String> source = new JComboBox<>();
    private final JComboBox<String> target = new JComboBox<>();
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{tr("Objeto"), tr("Nombre"), tr("Estado"), tr("Detalle"), tr("Incluir")}, 0) {
        @Override public Class<?> getColumnClass(int column) { return column == 4 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int column) {
            return column == 4 && lastComparison != null && lastComparison.differences().get(row).hasSql();
        }
    };
    private final JTable results = UiLanguage.headers(new JTable(model));
    private final JButton compare = UiLanguage.text(new JButton(tr("Comparar"), IconFactory.of(IconFactory.Kind.COMPARE, 16)), UiLanguage.key("Comparar"));
    private final JButton generate = UiLanguage.text(new JButton(tr("Generar script"), IconFactory.of(IconFactory.Kind.SQL, 16)), UiLanguage.key("Generar script"));
    private final JButton saveMigration = UiLanguage.text(new JButton(tr("Guardar como migración"), IconFactory.of(IconFactory.Kind.SAVE, 16)), UiLanguage.key("Guardar como migración"));
    private final JLabel status = UiLanguage.text(new JLabel(tr("Selecciona el origen y el destino.")), UiLanguage.key("Selecciona el origen y el destino."));
    private final JProgressBar progress = new JProgressBar();
    private Comparison lastComparison;
    private final ComparisonChoices choices;
    private final ComparisonDatabaseSelector databaseSelector;
    private final ComparisonDatabaseSelector.Side sourceDatabases, targetDatabases;
    private final JButton chooseObjects = UiLanguage.text(new JButton(tr("Seleccionar tablas…")), UiLanguage.key("Seleccionar tablas…"));
    private final Set<String> selectedObjects = new LinkedHashSet<>();
    private boolean selectionConfigured, comparing, disposed, choosing;
    private long selectionRevision;
    private JdbcSession comparisonTarget;
    private final Map<JdbcSession,String> quoteCache = new java.util.IdentityHashMap<>();

    public SchemaCompareDialog(Window owner, JdbcSession activeSession, List<JdbcSession> sessions, BiConsumer<JdbcSession, String> scriptConsumer) {
        this(owner, activeSession, sessions, scriptConsumer, new ComparisonChoices());
    }
    public SchemaCompareDialog(Window owner, JdbcSession activeSession, List<JdbcSession> sessions, BiConsumer<JdbcSession, String> scriptConsumer, ComparisonChoices choices) {
        this(owner, activeSession, sessions, scriptConsumer, choices, null);
    }

    SchemaCompareDialog(Window owner, JdbcSession activeSession, List<JdbcSession> sessions,
                        BiConsumer<JdbcSession, String> scriptConsumer, ComparisonChoices choices,
                        BiConsumer<JdbcSession, RoutineTransfer.Replacement> replacementConsumer) {
        super(owner, tr("Comparar esquemas"), ModalityType.APPLICATION_MODAL);
        UiLanguage.title(this, UiLanguage.key("Comparar esquemas"));
        this.scriptConsumer = scriptConsumer;
        this.replacementConsumer = replacementConsumer;
        this.choices = choices;
        selectedObjects.addAll(choices.tables()); selectionConfigured = choices.tablesConfigured();
        databaseSelector = new ComparisonDatabaseSelector(choices, this::selectionChanged,
                error -> UiLanguage.text(status, UiLanguage.key("No se pudieron cargar las bases: "), rootCause(error).getMessage()));
        sourceDatabases = databaseSelector.side(source, true); targetDatabases = databaseSelector.side(target, false);
        for (JdbcSession session : sessions) if (session != null && session.isOpen()) {
            SessionOption option = new SessionOption(session); sourceConnection.addItem(option); targetConnection.addItem(option);
        }
        selectSession(sourceConnection, choices.preferred(true, sessions) == null ? activeSession : choices.preferred(true, sessions));
        if (choices.preferred(false, sessions) == null) selectOtherSession(targetConnection, activeSession);
        else selectSession(targetConnection, choices.preferred(false, sessions));
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(850, 560));
        setSize(1040, 680);
        setContentPane(buildContent());
        configureTable();
        chooseObjects.addActionListener(event -> chooseObjects());
        updateSelectionCaption();
        loadDatabases(sourceSession(), source);
        loadDatabases(targetSession(), target);
    }

    public void showDialog() { setVisible(true); }

    private JComponent buildContent() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setBorder(new EmptyBorder(14, 16, 14, 16));
        root.add(buildSelectors(), BorderLayout.NORTH);
        root.add(new JScrollPane(results), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(8, 8));
        status.setIcon(IconFactory.of(IconFactory.Kind.INFO, 15));
        bottom.add(status, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton close = UiLanguage.text(new JButton(tr("Cerrar"), IconFactory.of(IconFactory.Kind.CANCEL, 16)), UiLanguage.key("Cerrar"));
        compare.addActionListener(e -> compare());
        generate.addActionListener(e -> generateScript());
        generate.setEnabled(false);
        saveMigration.addActionListener(e -> saveMigration());
        saveMigration.setEnabled(false);
        close.addActionListener(e -> dispose());
        actions.add(compare);
        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(130, 16));
        progress.setVisible(false);
        actions.add(progress);
        actions.add(generate);
        actions.add(saveMigration);
        actions.add(close);
        bottom.add(actions, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildSelectors() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(UiLanguage.border("Origen y destino"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(7, 8, 7, 8);
        c.gridy = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0;
        panel.add(UiLanguage.text(new JLabel(tr("Instancia de origen:")), UiLanguage.key("Instancia de origen:")), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(sourceConnection, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton swap = new JButton("⇄", IconFactory.of(IconFactory.Kind.COMPARE, 16));
        UiLanguage.tooltip(swap, UiLanguage.key("Intercambiar origen y destino"));
        swap.addActionListener(e -> {
            Object left = sourceConnection.getSelectedItem(), right = targetConnection.getSelectedItem();
            String leftName = (String) source.getSelectedItem(), rightName = (String) target.getSelectedItem();
            sourceConnection.setSelectedItem(right); targetConnection.setSelectedItem(left);
            sourceDatabases.load(sourceSession(), rightName); targetDatabases.load(targetSession(), leftName);
        });
        panel.add(swap, c);
        c.gridx = 3;
        panel.add(UiLanguage.text(new JLabel(tr("Instancia de destino:")), UiLanguage.key("Instancia de destino:")), c);
        c.gridx = 4;
        c.weightx = 1;
        panel.add(targetConnection, c);
        c.gridy = 1; c.gridx = 0; c.weightx = 0; panel.add(UiLanguage.text(new JLabel(tr("Base de origen:")), UiLanguage.key("Base de origen:")), c);
        c.gridx = 1; c.weightx = 1; panel.add(source, c);
        c.gridx = 3; c.weightx = 0; panel.add(UiLanguage.text(new JLabel(tr("Base de destino:")), UiLanguage.key("Base de destino:")), c);
        c.gridx = 4; c.weightx = 1; panel.add(target, c);
        c.gridy = 2; c.gridx = 0; c.gridwidth = 5;
        panel.add(chooseObjects, c);
        sourceConnection.addActionListener(e -> loadDatabases(sourceSession(), source));
        targetConnection.addActionListener(e -> loadDatabases(targetSession(), target));
        return panel;
    }

    private void configureTable() {
        results.setAutoCreateRowSorter(true);
        results.setRowHeight(27);
        results.setShowGrid(false);
        results.setIntercellSpacing(new Dimension(0, 1));
        results.getTableHeader().setReorderingAllowed(false);
        results.getColumnModel().getColumn(0).setPreferredWidth(95);
        results.getColumnModel().getColumn(1).setPreferredWidth(260);
        results.getColumnModel().getColumn(2).setPreferredWidth(140);
        results.getColumnModel().getColumn(3).setPreferredWidth(430);
        results.getColumnModel().getColumn(4).setMaxWidth(78);
        var checkbox = results.getDefaultRenderer(Boolean.class);
        var empty = new DefaultTableCellRenderer();
        results.getColumnModel().getColumn(4).setCellRenderer((table, value, selected, focus, row, column) ->
                (value == null ? empty : checkbox).getTableCellRendererComponent(table, value, selected, focus, row, column));
        model.addTableModelListener(event -> {
            if (event.getColumn() == 4) updateScriptActions();
        });
        results.getColumnModel().getColumn(2).setCellRenderer(new StatusRenderer());
        results.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent event) {
                int row = results.rowAtPoint(event.getPoint());
                if (event.getClickCount() == 2 && row >= 0) showDifference(row);
            }
        });
        results.getInputMap().put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "show-difference");
        results.getActionMap().put("show-difference", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                int row = results.getSelectedRow();
                if (row >= 0) showDifference(row);
            }
        });
    }

    private void showDifference(int row) {
        if (lastComparison == null) return;
        var change = lastComparison.differences().get(results.convertRowIndexToModel(row));
        var details = new JTextArea(String.valueOf(results.getValueAt(row, 3)), 20, 76);
        details.setEditable(false);
        details.setCaretPosition(0);
        var scroll = new JScrollPane(details);
        var area = getGraphicsConfiguration().getBounds();
        scroll.setPreferredSize(new Dimension(Math.min(740, area.width - 85), Math.min(440, area.height - 125)));
        String title = String.valueOf(results.getValueAt(row, 1));
        JComponent preview = change.definitions() == null ? scroll : sideBySide(change, scroll.getPreferredSize());
        var replacement = change.replacement();
        if (replacement == null || replacementConsumer == null || comparisonTarget == null
                || comparisonTarget.profile().readOnly()) {
            JOptionPane.showMessageDialog(this, preview, title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object[] actions = {tr("Revisar reemplazo…"), tr("Cerrar")};
        if (JOptionPane.showOptionDialog(this, preview, title, JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, actions, actions[1]) == 0) {
            replacementConsumer.accept(comparisonTarget, replacement);
            dispose();
        }
    }

    private JComponent sideBySide(Difference change, Dimension size) {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JPanel sides = new JPanel(new GridLayout(1, 2, 8, 0));
        sides.add(sqlPreview(tr("Definición de origen"), change.definitions().source()));
        sides.add(sqlPreview(tr("Definición de destino"), change.definitions().target()));
        panel.add(sides, BorderLayout.CENTER);
        panel.add(sqlPreview(tr("Script propuesto"), change.sql().isBlank() ? tr("Requiere revisión del DDL") : change.sql()),
                BorderLayout.SOUTH);
        panel.setPreferredSize(size);
        return panel;
    }

    private static JComponent sqlPreview(String title, String content) {
        var area = new JTextArea(content, 6, 28);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        area.setEditable(false);
        area.setCaretPosition(0);
        var pane = new JScrollPane(area);
        pane.setBorder(BorderFactory.createTitledBorder(title));
        return pane;
    }

    @Override public void dispose() { disposed = true; if (databaseSelector != null) databaseSelector.close(); super.dispose(); }
    private void loadDatabases(JdbcSession endpoint, JComboBox<String> combo) {
        (combo == source ? sourceDatabases : targetDatabases).load(endpoint);
    }
    private void updateActions() {
        boolean ready = sourceDatabases.ready() && targetDatabases.ready() && !comparing && !choosing;
        compare.setEnabled(ready); chooseObjects.setEnabled(ready);
    }
    private void selectionChanged() {
        selectionRevision++; lastComparison = null; comparisonTarget = null; model.setRowCount(0); updateScriptActions();
        updateActions();
        UiLanguage.text(status, UiLanguage.key("Selecciona las instancias y bases que deseas comparar."));
    }
    private void updateSelectionCaption() {
        if (selectionConfigured) UiLanguage.text(chooseObjects, UiLanguage.key("Tablas seleccionadas: "), selectedObjects.size());
        else UiLanguage.text(chooseObjects, UiLanguage.key("Seleccionar tablas…"));
    }
    private void chooseObjects() {
        JdbcSession left = sourceSession(), right = targetSession();
        String leftName = (String) source.getSelectedItem(), rightName = (String) target.getSelectedItem();
        if (left == null || right == null || leftName == null || rightName == null) return;
        long request = selectionRevision;
        choosing = true; updateActions(); progress.setVisible(true);
        new SwingWorker<List<ComparisonObjectChooser.Item>,Void>() {
            protected List<ComparisonObjectChooser.Item> doInBackground() throws Exception {
                Map<String,ComparisonObjectChooser.Item> items = new LinkedHashMap<>();
                for (DbObject object : SchemaMetadataReader.listObjects(left,leftName))
                    items.put(SchemaMetadataReader.key(object.type(),object.name()), new ComparisonObjectChooser.Item(SchemaMetadataReader.key(object.type(),object.name()), displayType(object.type()) + " · " + object.name()));
                for (DbObject object : SchemaMetadataReader.listObjects(right,rightName))
                    items.putIfAbsent(SchemaMetadataReader.key(object.type(),object.name()), new ComparisonObjectChooser.Item(SchemaMetadataReader.key(object.type(),object.name()), displayType(object.type()) + " · " + object.name()));
                return items.values().stream().sorted(java.util.Comparator.comparing(ComparisonObjectChooser.Item::label, String.CASE_INSENSITIVE_ORDER)).toList();
            }
            protected void done() {
                choosing = false; progress.setVisible(false); updateActions();
                if (disposed || request != selectionRevision) return;
                try {
                    List<ComparisonObjectChooser.Item> items = get();
                    if (items.isEmpty()) { UiLanguage.text(status, UiLanguage.key("La base no contiene tablas.")); return; }
                    ComparisonObjectChooser.choose(SchemaCompareDialog.this, items, selectedObjects, selectionConfigured).ifPresent(selected -> {
                        selectedObjects.clear(); selectedObjects.addAll(selected); selectionConfigured = true;
                        choices.tables(selectedObjects, true, true); updateSelectionCaption(); selectionChanged();
                    });
                } catch (Exception error) { JOptionPane.showMessageDialog(DialogPosition.owner(SchemaCompareDialog.this), rootCause(error).getMessage(), tr("No se pudieron cargar las tablas"), JOptionPane.ERROR_MESSAGE); }
            }
        }.execute();
    }

    private void compare() {
        JdbcSession sourceSession = sourceSession();
        JdbcSession targetSession = targetSession();
        String sourceName = (String) source.getSelectedItem();
        String targetName = (String) target.getSelectedItem();
        if (sourceSession == null || targetSession == null || sourceName == null || targetName == null) return;
        boolean sameName = sourceSession.profile().type() == DatabaseType.POSTGRESQL
                ? sourceName.equals(targetName) : sourceName.equalsIgnoreCase(targetName);
        if (sourceSession == targetSession && sameName) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Selecciona un origen y un destino diferentes."), tr("Comparar esquemas"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        long request = selectionRevision;
        comparing = true; updateActions();
        lastComparison = null;
        updateScriptActions();
        UiLanguage.text(status, UiLanguage.key("Comparando "), sourceName, UiLanguage.key(" con "), targetName, "…");
        progress.setVisible(true);
        model.setRowCount(0);
        new SwingWorker<Comparison, Void>() {
            @Override protected Comparison doInBackground() throws Exception {
                return buildComparison(sourceSession, sourceName, targetSession, targetName);
            }

            @Override protected void done() {
                comparing = false; updateActions(); progress.setVisible(false);
                if (disposed || request != selectionRevision) return;
                try {
                    lastComparison = get(); comparisonTarget = targetSession;
                    for (Difference difference : lastComparison.differences()) {
                        model.addRow(new Object[]{displayType(difference.type()), difference.name(), difference.status(),
                                difference.detail(), difference.hasSql() ? Boolean.TRUE : null});
                    }
                    updateScriptActions();
                    long changes = lastComparison.differences().stream().filter(d -> !d.status().equals(tr("Igual"))).count();
                    UiLanguage.text(status, (lastComparison.differences().size()), UiLanguage.key(" objetos revisados · "), changes, UiLanguage.key(" diferencias"));
                } catch (Exception error) {
                    Throwable cause = rootCause(error);
                    UiLanguage.text(status, UiLanguage.key("Error al comparar"));
                    JOptionPane.showMessageDialog(DialogPosition.owner(SchemaCompareDialog.this), cause.getMessage(),
                            tr("No se pudieron comparar los esquemas"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private Comparison buildComparison(JdbcSession sourceSession, String sourceName, JdbcSession targetSession, String targetName) throws Exception {
        Set<String> selected = selectionConfigured ? Set.copyOf(selectedObjects) : null;
        MetadataCatalog.Pair catalogs = MetadataCatalog.readPair(sourceSession, sourceName, targetSession, targetName,
                selected, MetadataCatalog.ReadOptions.fast());
        SchemaDef left = catalogs.source().schema(), right = catalogs.target().schema();
        if (selectionConfigured && left.objects().isEmpty() && right.objects().isEmpty())
            throw new IllegalStateException(tr("Las tablas seleccionadas no están disponibles en estas bases. Revisa la selección."));
        List<Difference> differences = new ArrayList<>();
        String header = new StringBuilder("-- AdisDB · Sincronización de esquema\n")
                .append("-- Origen: ").append(sourceName.replaceAll("\\R", " ")).append("\n")
                .append("-- Destino: ").append(targetName.replaceAll("\\R", " ")).append("\n")
                .append("-- Revisa cuidadosamente antes de ejecutar.\n\n").toString();

        Set<String> objectKeys = new LinkedHashSet<>();
        objectKeys.addAll(left.objects().keySet());
        objectKeys.addAll(right.objects().keySet());
        boolean nativeIndexes = MysqlIndexComparison.supports(sourceSession.profile().type(), targetSession.profile().type());
        var sourceType = sourceSession.profile().type();
        var targetType = targetSession.profile().type();
        PostgresColumns postgres = null;
        if (sourceType == DatabaseType.POSTGRESQL && targetType == DatabaseType.POSTGRESQL) {
            try {
                postgres = new PostgresColumns(PostgresColumnMigration.ordinaryColumns(sourceSession, sourceName),
                        PostgresColumnMigration.ordinaryColumns(targetSession, targetName));
            } catch (SQLException failure) {
                differences.add(new Difference(tr("Columnas"), "", tr("Sin revisar"),
                        tr("No se pudo verificar el tipo nativo de las columnas.") + " " + failure.getMessage()));
            }
        }
        int tableCount = 0;
        for (String key : objectKeys) {
            DbObject sourceObject = left.objects().get(key);
            DbObject targetObject = right.objects().get(key);
            if (nativeIndexes && selected == null && "VIEW".equals((sourceObject == null ? targetObject : sourceObject).type()))
                continue;
            if (sourceObject == null) {
                differences.add(new Difference(targetObject.type(), targetObject.name(), tr("Solo en destino"), tr("No se elimina automáticamente")));
                continue;
            }
            if (targetObject == null) {
                StringBuilder script = new StringBuilder();
                appendCreateObject(script, sourceSession, sourceName, targetSession, targetName, sourceObject);
                differences.add(new Difference(sourceObject.type(), sourceObject.name(), tr("Solo en origen"), tr("Debe crearse en el destino"),
                        null, script.toString(), null));
                continue;
            }
            if (!sourceObject.type().equals("TABLE")) {
                differences.add(new Difference(sourceObject.type(), sourceObject.name(), tr("Existe en ambos"), tr("La definición debe revisarse desde SQL / DDL")));
                continue;
            }
            compareColumns(sourceObject, targetObject, targetSession, targetName, postgres, differences);
            if (nativeIndexes && ++tableCount <= 200) {
                compareIndexes(sourceSession, sourceName, sourceObject.name(), targetSession, targetName,
                        targetObject.name(), differences);
            }
        }
        if (tableCount > 200) {
            differences.add(new Difference(tr("Índices"), tr("Cobertura parcial"), tr("Sin revisar"),
                    tr("Selecciona hasta 200 tablas para comprobar todos sus índices.")));
        }
        if (nativeIndexes && selected == null) compareProgrammableObjects(sourceSession, sourceName, targetSession, targetName, differences);
        return new Comparison(differences, header, targetSession.profile().type() == DatabaseType.POSTGRESQL);
    }

    private void compareProgrammableObjects(JdbcSession source, String sourceDatabase, JdbcSession target, String targetDatabase,
                                 List<Difference> differences) {
        try (var left = source.openAuxiliary(true); var right = target.openAuxiliary(true)) {
            var comparison = RoutineTransfer.compareMysqlObjects(left, sourceDatabase, right, targetDatabase);
            for (var change : comparison.differences()) {
                String state = tr(!change.detail().isBlank() ? "Sin revisar"
                        : !change.inSource() ? "Solo visible en destino" : !change.inTarget() ? "Solo visible en origen" : "Diferente");
                String detail = change.detail().isBlank() ? tr("Definición de origen") + "\n" + change.sourceSql() + "\n\n"
                        + tr("Definición de destino") + "\n" + change.targetSql() : change.detail();
                String type = switch (change.kind()) {
                    case VIEW -> "Vista";
                    case TRIGGER -> "Disparador";
                    case EVENT -> "Evento";
                    case PROCEDURE -> "Procedimiento";
                    default -> "Función";
                };
                var definitions = change.detail().isBlank() ? new DefinitionPair(change.sourceSql(), change.targetSql()) : null;
                differences.add(new Difference(tr(type), change.name(), state, detail, change.replacement(), change.draft(), definitions));
            }
            if (comparison.partial()) differences.add(new Difference(tr("Objetos programables"), tr("Cobertura parcial"), tr("Sin revisar"),
                    tr("Se revisan hasta 500 objetos por tipo. Consulta las definiciones sin revisar.")));
        } catch (Exception failure) {
            differences.add(new Difference(tr("Objetos programables"), "", tr("Sin revisar"), failure.getMessage()));
        }
    }

    private void compareIndexes(JdbcSession source, String sourceDatabase, String sourceTable,
                                JdbcSession target, String targetDatabase, String targetTable,
                                List<Difference> differences) {
        try {
            for (var change : MysqlIndexComparison.compare(source, sourceDatabase, sourceTable, target, targetDatabase, targetTable)) {
                String status = tr(change.source() == null ? "Solo en destino" : change.target() == null ? "Solo en origen" : "Diferente");
                String detail = change.sql().isBlank() ? tr("Requiere revisión del DDL")
                        : change.sql();
                differences.add(new Difference(tr("Índice"), targetTable + "." + change.name(), status, detail, null, change.sql(), null));
            }
        } catch (SQLException failure) {
            String message = tr("No se pudieron leer los índices de esta tabla.");
            String state = failure.getSQLState();
            if (state != null && state.matches("[0-9A-Z]{5}")) message += " (SQLSTATE " + state + ")";
            differences.add(new Difference(tr("Índices"), targetTable, tr("Sin revisar"), message));
        }
    }

    private void compareColumns(DbObject sourceTable, DbObject targetTable, JdbcSession targetSession, String targetDatabase,
                                PostgresColumns postgres, List<Difference> differences) {
        Set<String> names = new LinkedHashSet<>();
        names.addAll(sourceTable.columns().keySet());
        names.addAll(targetTable.columns().keySet());
        boolean tableEqual = true;
        DatabaseType targetType = targetSession.profile().type();
        boolean targetPg = targetType == DatabaseType.POSTGRESQL;
        boolean mysql = targetType == DatabaseType.MYSQL || targetType == DatabaseType.MARIADB;
        for (String key : names) {
            ColumnDef left = sourceTable.columns().get(key);
            ColumnDef right = targetTable.columns().get(key);
            String displayName = sourceTable.name() + "." + (left != null ? left.name() : right.name());
            var definitions = new DefinitionPair(left == null ? "" : left.sqlDefinition(),
                    right == null ? "" : right.sqlDefinition());
            if (left == null) {
                tableEqual = false;
                differences.add(new Difference(tr("Columna"), displayName, tr("Solo en destino"), tr("No se elimina automáticamente"),
                        null, "", definitions));
            } else if (right == null) {
                tableEqual = false;
                String sql = targetPg ? postgresDraft(postgres, targetDatabase, sourceTable, targetTable, left, null)
                        : "ALTER TABLE " + qualified(targetSession, targetDatabase, targetTable.name()) + " ADD COLUMN "
                        + quote(targetSession, left.name()) + " " + left.sqlDefinition() + ";";
                differences.add(new Difference(tr("Columna"), displayName, tr("Solo en origen"), left.sqlDefinition(),
                        null, sql, definitions));
            } else if (targetPg ? !left.equals(right) : !left.normalized().equals(right.normalized())) {
                tableEqual = false;
                String sql = targetPg ? postgresDraft(postgres, targetDatabase, sourceTable, targetTable, left, right)
                        : mysql ? "ALTER TABLE " + qualified(targetSession, targetDatabase, targetTable.name()) + " MODIFY COLUMN "
                        + quote(targetSession, left.name()) + " " + left.sqlDefinition() + ";" : "";
                differences.add(new Difference(tr("Columna"), displayName, tr("Diferente"),
                        tr("Origen: ") + left.sqlDefinition() + tr(" · Destino: ") + right.sqlDefinition(), null, sql, definitions));
            }
        }
        differences.add(new Difference(tr("Tabla"), sourceTable.name(), tableEqual ? tr("Igual") : tr("Diferente"),
                tableEqual ? tr("Estructura de columnas equivalente") : tr("Revisa las diferencias de columnas")));
    }

    private static String postgresDraft(PostgresColumns types, String schema, DbObject source, DbObject target,
                                        ColumnDef left, ColumnDef right) {
        if (types == null || !source.name().equals(target.name())
                || !types.source().contains(new PostgresColumnMigration.ColumnKey(source.name(), left.name()))
                || right != null && !types.target().contains(new PostgresColumnMigration.ColumnKey(target.name(), right.name()))) return "";
        return String.join("\n", PostgresColumnMigration.draft(schema, target.name(), left, right));
    }

    private void appendCreateObject(StringBuilder script, JdbcSession sourceSession, String sourceDatabase,
                                    JdbcSession targetSession, String targetDatabase, DbObject object) {
        if (object.type().equals("TABLE") && sourceSession == targetSession
                && (targetSession.profile().type() == DatabaseType.MYSQL || targetSession.profile().type() == DatabaseType.MARIADB)) {
            script.append("CREATE TABLE ").append(qualified(targetSession, targetDatabase, object.name()))
                    .append(" LIKE ").append(qualified(sourceSession, sourceDatabase, object.name())).append(";\n");
        } else if (object.type().equals("TABLE")) {
            script.append("CREATE TABLE ").append(qualified(targetSession, targetDatabase, object.name())).append(" (\n");
            int index = 0;
            for (ColumnDef column : object.columns().values()) {
                if (index++ > 0) script.append(",\n");
                script.append("    ").append(quote(targetSession, column.name())).append(' ').append(column.sqlDefinition());
            }
            script.append("\n);\n");
        } else {
            script.append("-- Crear ").append(object.type()).append(' ').append(object.name())
                    .append(tr(" en ")).append(targetDatabase).append("; revisa su DDL en el explorador.\n");
        }
    }

    private void generateScript() {
        String script = selectedScript(true);
        if (script.isBlank()) return;
        scriptConsumer.accept(comparisonTarget, script);
        dispose();
    }

    private void saveMigration(){
        // MigrationService manages the transaction and writes schema history within it.
        String script = selectedScript(false);
        if(script.isBlank())return;
        JFileChooser chooser=new JFileChooser();chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        String configured=com.nexodb.util.AppSettings.get("migrations.folder","");if(!configured.isBlank())chooser.setCurrentDirectory(Path.of(configured).toFile());
        if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;
        String description=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Descripción de la migración:"),"sincronizar_esquema");if(description==null)return;
        String safe=description.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_+|_+$","");if(safe.isBlank()){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Escribe una descripción válida."));return;}
        try{
            Path folder=chooser.getSelectedFile().toPath().toAbsolutePath();String version=java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
            MigrationArtifactService.Artifact artifact=MigrationArtifactService.write(folder,version,description,script,rollbackScript(script),comparisonTarget==null?null:comparisonTarget.profile().type(),"visual-schema-comparison");
            com.nexodb.util.AppSettings.put("migrations.folder",folder.toString());
            JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Paquete de migración creado para revisión:")+"\n"+artifact.up()+"\n"+artifact.down()+"\n"+artifact.verify()+"\n"+artifact.metadata());
        }catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Guardar migración"),JOptionPane.ERROR_MESSAGE);}
    }

    private void updateScriptActions() {
        boolean checked = !selectedScript(false).isBlank();
        generate.setEnabled(checked);
        saveMigration.setEnabled(checked);
    }

    private String selectedScript(boolean forEditor) {
        if (lastComparison == null) return "";
        var script = new StringBuilder();
        for (int row = 0; row < model.getRowCount(); row++) {
            if (Boolean.TRUE.equals(model.getValueAt(row, 4))) {
                script.append(lastComparison.differences().get(row).sql().stripTrailing()).append("\n\n");
            }
        }
        if (script.isEmpty()) return "";
        if (forEditor && lastComparison.transaction()) {
            script.insert(0, "-- PostgreSQL: ejecuta este borrador en una sesión dedicada, sin transacciones pendientes.\nBEGIN;\n\n")
                    .append("COMMIT;\n");
        }
        return script.insert(0, lastComparison.header()).toString();
    }
    private static String rollbackScript(String script){StringBuilder out=new StringBuilder("-- AdisDB · Rollback generado automáticamente\n-- Revisa cada sentencia antes de ejecutarla; los cambios destructivos quedan comentados.\n\n");String[] lines=script.split("\\R");for(int i=lines.length-1;i>=0;i--){String line=lines[i].trim();if(line.isBlank()||line.startsWith("--"))continue;java.util.regex.Matcher create=java.util.regex.Pattern.compile("(?i)^CREATE TABLE\\s+(.+?)\\s*\\(.*").matcher(line);if(create.find()){out.append("-- DROP TABLE ").append(create.group(1)).append("; -- revisar dependencias\n");continue;}java.util.regex.Matcher add=java.util.regex.Pattern.compile("(?i)^ALTER TABLE\\s+(.+?)\\s+ADD COLUMN\\s+([^\\s]+).*").matcher(line);if(add.find()){out.append("-- ALTER TABLE ").append(add.group(1)).append(" DROP COLUMN ").append(add.group(2)).append("; -- revisar datos y dependencias\n");continue;}out.append("-- Sin rollback automático: ").append(line).append('\n');}return out.toString();}

    private String qualified(JdbcSession endpoint, String database, String object) { return quote(endpoint, database) + "." + quote(endpoint, object); }

    private String quote(JdbcSession endpoint, String identifier) {
        try {
            String value = quoteCache.get(endpoint);
            if (value == null) {
                value = endpoint.connection().getMetaData().getIdentifierQuoteString();
                value = value == null ? "" : value.trim(); quoteCache.put(endpoint, value);
            }
            return value.isBlank() ? identifier : value + identifier.replace(value, value + value) + value;
        } catch (SQLException ignored) {
            return identifier;
        }
    }

    private static String key(String type, String name) { return type.toLowerCase(Locale.ROOT) + ":" + name.toLowerCase(Locale.ROOT); }
    private static String optional(ResultSet rs, String name) { try { return rs.getString(name); } catch (SQLException ignored) { return ""; } }
    private static Throwable rootCause(Throwable error) { Throwable cause = error; while (cause.getCause() != null) cause = cause.getCause(); return cause; }

    private JdbcSession sourceSession() { SessionOption option = (SessionOption) sourceConnection.getSelectedItem(); return option == null ? null : option.session(); }
    private JdbcSession targetSession() { SessionOption option = (SessionOption) targetConnection.getSelectedItem(); return option == null ? null : option.session(); }
    private static void selectSession(JComboBox<SessionOption> combo, JdbcSession session) {
        for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).session() == session) { combo.setSelectedIndex(i); return; }
    }
    private static void selectOtherSession(JComboBox<SessionOption> combo, JdbcSession active) {
        for (int i = 0; i < combo.getItemCount(); i++) if (combo.getItemAt(i).session() != active) { combo.setSelectedIndex(i); return; }
        selectSession(combo, active);
    }

    private record Difference(String type, String name, String status, String detail, RoutineTransfer.Replacement replacement,
                              String sql, DefinitionPair definitions) {
        Difference(String type, String name, String status, String detail) { this(type, name, status, detail, null, "", null); }
        boolean hasSql() { return sql.lines().anyMatch(line -> !line.isBlank() && !line.stripLeading().startsWith("--")); }
    }
    private record DefinitionPair(String source, String target) {}
    private record PostgresColumns(Set<PostgresColumnMigration.ColumnKey> source, Set<PostgresColumnMigration.ColumnKey> target) {}
    private record Comparison(List<Difference> differences, String header, boolean transaction) {}
    private record SessionOption(JdbcSession session) {
        @Override public String toString() {
            String host = session.profile().host();
            return session.profile().name() + (host.isBlank() ? "" : " · " + host + ":" + session.profile().port());
        }
    }

    private static String displayType(String type) { return type.equals("TABLE") ? tr("Tabla") : type.equals("VIEW") ? tr("Vista") : type; }

    private static final class StatusRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                                  boolean focus, int row, int column) {
            JLabel label = (JLabel) super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            if (!selected) {
                String status = value == null ? "" : value.toString();
                label.setForeground(status.equals(tr("Igual")) || status.equals(tr("Existe en ambos"))
                        ? IconFactory.GREEN : status.equals(tr("Diferente")) ? IconFactory.AMBER : IconFactory.RED);
            }
            return label;
        }
    }
}
