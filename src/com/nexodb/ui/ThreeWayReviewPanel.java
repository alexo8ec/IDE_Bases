package com.nexodb.ui;

import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.tools.SchemaRepositoryReader;
import com.nexodb.tools.ThreeWaySchemaDiff;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Review-only three-way schema view. It never executes SQL or writes Git
 * state; the selected source is an explicit decision that callers can use
 * when designing a migration.
 */
public final class ThreeWayReviewPanel extends JPanel {
    public enum Resolution { UNRESOLVED, BASE, REPOSITORY, LOCAL }

    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"Objeto", "Estado", "Detalle"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable changes = new JTable(model);
    private final JTextArea baseText = area();
    private final JTextArea repositoryText = area();
    private final JTextArea localText = area();
    private final JLabel status = new JLabel("Inicializa Git para comparar base, repositorio y espacio local.");
    private final JButton useBase = UiLanguage.button("Usar base");
    private final JButton useRepository = UiLanguage.button("Usar repositorio");
    private final JButton useLocal = UiLanguage.button("Usar local");
    private final Map<String, ThreeWaySchemaDiff.Change> byKey = new LinkedHashMap<>();
    private final Map<String, SchemaRepositoryReader.Entry> repositoryByKey = new LinkedHashMap<>();
    private final Map<String, SchemaRepositoryReader.Entry> localByKey = new LinkedHashMap<>();
    private final Map<String, Resolution> resolutions = new LinkedHashMap<>();
    private MetadataCatalog.Snapshot base;
    private Runnable resolutionChanged = () -> { };

    public ThreeWayReviewPanel() {
        super(new BorderLayout(8, 8));
        setBorder(new EmptyBorder(8, 8, 8, 8));
        build();
    }

    public void setResolutionChanged(Runnable listener) {
        resolutionChanged = listener == null ? () -> { } : listener;
    }

    private void build() {
        changes.setAutoCreateRowSorter(true);
        changes.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        changes.setRowHeight(28);
        changes.setFillsViewportHeight(true);
        changes.setMinimumSize(new Dimension(420, 86));
        changes.getColumnModel().getColumn(0).setPreferredWidth(170);
        changes.getColumnModel().getColumn(1).setPreferredWidth(125);
        changes.getColumnModel().getColumn(2).setPreferredWidth(420);
        changes.getColumnModel().getColumn(0).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer(){
            public Component getTableCellRendererComponent(JTable view,Object value,boolean selected,boolean focused,int row,int column){
                super.getTableCellRendererComponent(view,value,selected,focused,row,column);
                String text=Objects.toString(value,"");int separator=text.indexOf(" · ");
                String type=separator<0?text:text.substring(0,separator);
                setText(separator<0?text:text.substring(separator+3));setIcon(DatabaseDevOpsPanelIcon.icon(type));setIconTextGap(7);setHorizontalAlignment(SwingConstants.LEFT);
                return this;
            }
        });
        changes.getSelectionModel().addListSelectionListener(event -> renderSelected());

        JPanel sources = new JPanel(new GridLayout(1, 3, 8, 8));
        sources.add(source("Base conectada", baseText));
        sources.add(source("Repositorio / HEAD", repositoryText));
        sources.add(source("Espacio local", localText));

        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setBorder(new EmptyBorder(4, 0, 0, 0));
        actions.add(status, BorderLayout.CENTER);
        JPanel resolutionButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        resolutionButtons.add(useBase);
        resolutionButtons.add(useRepository);
        resolutionButtons.add(useLocal);
        actions.add(resolutionButtons, BorderLayout.EAST);
        useBase.addActionListener(event -> resolve(Resolution.BASE));
        useRepository.addActionListener(event -> resolve(Resolution.REPOSITORY));
        useLocal.addActionListener(event -> resolve(Resolution.LOCAL));
        setActionsEnabled(false);

        sources.setMinimumSize(new Dimension(500, 180));
        JScrollPane changesScroll = new JScrollPane(changes);
        changesScroll.setMinimumSize(new Dimension(500, 100));
        JSplitPane sourceSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, changesScroll, sources);
        sourceSplit.setResizeWeight(.30);
        sourceSplit.setDividerSize(8);
        sourceSplit.setContinuousLayout(true);
        sourceSplit.setOneTouchExpandable(true);
        sourceSplit.setBorder(null);
        sourceSplit.setToolTipText("Arrastra el separador para dar más espacio a la lista o a las tres fuentes.");
        setMinimumSize(new Dimension(500, 320));
        JPanel heading = new JPanel(new BorderLayout());
        heading.add(new JLabel("Comparación de tres vías · revisión explícita, sin aplicar cambios"), BorderLayout.WEST);
        JLabel help = new JLabel("Selecciona una fila y arrastra el separador para revisar las tres fuentes.");
        help.setForeground(new Color(120, 130, 145));
        heading.add(help, BorderLayout.EAST);
        add(heading, BorderLayout.NORTH);
        JPanel center = new JPanel(new BorderLayout(0, 4));
        center.add(sourceSplit, BorderLayout.CENTER);
        center.add(actions, BorderLayout.SOUTH);
        add(center, BorderLayout.CENTER);
    }

    private JPanel source(String title, JTextArea text) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder(title));
        panel.add(new JScrollPane(text), BorderLayout.CENTER);
        return panel;
    }

    private static JTextArea area() {
        JTextArea value = new JTextArea();
        value.setEditable(false);
        value.setLineWrap(false);
        value.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        return value;
    }

    /** Replaces the displayed comparison. The caller should invoke this on the EDT. */
    public void setData(MetadataCatalog.Snapshot base,
                        List<SchemaRepositoryReader.Entry> repository,
                        List<SchemaRepositoryReader.Entry> local,
                        ThreeWaySchemaDiff.Result result) {
        this.base = base;
        byKey.clear();
        repositoryByKey.clear();
        localByKey.clear();
        resolutions.clear();
        if (repository != null) repository.forEach(entry -> repositoryByKey.put(entry.key(), entry));
        if (local != null) local.forEach(entry -> localByKey.put(entry.key(), entry));
        if (result != null) result.changes().forEach(change -> byKey.put(change.key(), change));
        model.setRowCount(0);
        byKey.values().forEach(change -> model.addRow(new Object[]{change.type() + " · " + change.name(),
                label(change.status()), change.detail()}));
        if (model.getRowCount() > 0) changes.setRowSelectionInterval(0, 0);
        else {
            baseText.setText("");
            repositoryText.setText("");
            localText.setText("");
        }
        status.setText(result == null
                ? "Inicializa Git para comparar base, repositorio y espacio local."
                : result.conflicts() + " conflictos · selecciona una fuente para cada objeto.");
        setActionsEnabled(model.getRowCount() > 0);
    }

    public int changeCount() { return model.getRowCount(); }

    public Resolution resolutionFor(String key) {
        return resolutions.getOrDefault(Objects.toString(key, ""), Resolution.UNRESOLVED);
    }

    public boolean isResolved(String key) {
        return resolutionFor(key) != Resolution.UNRESOLVED;
    }

    /** Returns the SQL selected for a repository/local resolution. */
    public String sourceScript(String key, Resolution source) {
        String normalized = Objects.toString(key, "");
        if (source == Resolution.REPOSITORY) {
            SchemaRepositoryReader.Entry entry = repositoryByKey.get(normalized);
            return entry == null ? "" : entry.script();
        }
        if (source == Resolution.LOCAL) {
            SchemaRepositoryReader.Entry entry = localByKey.get(normalized);
            return entry == null ? "" : entry.script();
        }
        return "";
    }

    public Map<String, Resolution> resolutions() {
        return Map.copyOf(resolutions);
    }

    public String sourceText(Resolution source) {
        return switch (source) {
            case BASE -> baseText.getText();
            case REPOSITORY -> repositoryText.getText();
            case LOCAL -> localText.getText();
            case UNRESOLVED -> "";
        };
    }

    /** Selects a change by its normalized key, useful for callers and tests. */
    public boolean selectKey(String key) {
        int modelRow = 0;
        for (ThreeWaySchemaDiff.Change change : byKey.values()) {
            if (change.key().equals(key)) {
                int viewRow = changes.convertRowIndexToView(modelRow);
                changes.setRowSelectionInterval(viewRow, viewRow);
                return true;
            }
            modelRow++;
        }
        return false;
    }

    /** Records an explicit source decision without applying it to the database. */
    public void resolve(Resolution resolution) {
        int viewRow = changes.getSelectedRow();
        if (viewRow < 0) return;
        int row = changes.convertRowIndexToModel(viewRow);
        ThreeWaySchemaDiff.Change selected = byKey.values().stream()
                .skip(row).findFirst().orElse(null);
        if (selected == null) return;
        resolutions.put(selected.key(), resolution);
        status.setText(selected.name() + " · origen seleccionado: " + resolutionLabel(resolution));
        resolutionChanged.run();
    }

    private void renderSelected() {
        int viewRow = changes.getSelectedRow();
        if (viewRow < 0) {
            setActionsEnabled(false);
            return;
        }
        int row = changes.convertRowIndexToModel(viewRow);
        ThreeWaySchemaDiff.Change selected = byKey.values().stream().skip(row).findFirst().orElse(null);
        if (selected == null) return;
        baseText.setText(baseDefinition(selected.key(), selected));
        repositoryText.setText(script(repositoryByKey.get(selected.key()), "No existe en HEAD."));
        localText.setText(script(localByKey.get(selected.key()), "No existe en el espacio local."));
        setActionsEnabled(true);
    }

    private String baseDefinition(String key, ThreeWaySchemaDiff.Change change) {
        if (base == null) return "No hay catálogo de base conectado.";
        SchemaMetadataReader.DbObject object = base.schema().objects().get(key);
        if (object == null) return "No existe en la base conectada.\n\nHuella: " + change.baseFingerprint();
        StringBuilder text = new StringBuilder("-- Base conectada\n-- Huella: ")
                .append(change.baseFingerprint()).append('\n')
                .append(object.type()).append(' ').append(object.name()).append('\n');
        object.columns().values().forEach(column -> text.append("  ").append(column.name()).append(' ')
                .append(column.sqlDefinition()).append('\n'));
        return text.toString();
    }

    private String script(SchemaRepositoryReader.Entry entry, String missing) {
        return entry == null ? missing : entry.script();
    }

    private void setActionsEnabled(boolean enabled) {
        useBase.setEnabled(enabled);
        useRepository.setEnabled(enabled);
        useLocal.setEnabled(enabled);
    }

    private static String label(ThreeWaySchemaDiff.Status status) {
        return switch (status) {
            case IN_SYNC -> "Sin cambios";
            case LOCAL_CHANGED -> "Cambio local";
            case REPOSITORY_CHANGED -> "Cambio repositorio";
            case CONFLICT -> "Conflicto";
            case LOCAL_ONLY -> "Solo local";
            case REPOSITORY_ONLY -> "Solo repositorio";
            case BASE_ONLY -> "Solo base";
            case REVIEW_REQUIRED -> "Revisión requerida";
        };
    }

    private static String resolutionLabel(Resolution resolution) {
        return switch (resolution) {
            case BASE -> "base conectada";
            case REPOSITORY -> "repositorio";
            case LOCAL -> "espacio local";
            case UNRESOLVED -> "sin resolver";
        };
    }

    /** Shared object icon mapping for the three-way review table. */
    private static final class DatabaseDevOpsPanelIcon {
        private static Icon icon(String type) {
            return IconFactory.of(switch (Objects.toString(type, "").toUpperCase(Locale.ROOT)) {
                case "TABLE" -> IconFactory.Kind.TABLE;
                case "VIEW" -> IconFactory.Kind.VIEW;
                case "INDEX" -> IconFactory.Kind.KEY;
                case "PROCEDURE" -> IconFactory.Kind.PROCEDURE;
                case "FUNCTION" -> IconFactory.Kind.FUNCTION;
                case "TRIGGER" -> IconFactory.Kind.TRIGGER;
                case "EVENT" -> IconFactory.Kind.EVENT;
                case "SEQUENCE" -> IconFactory.Kind.HISTORY;
                case "PACKAGE" -> IconFactory.Kind.TOOLS;
                case "TYPE" -> IconFactory.Kind.COLUMN;
                default -> IconFactory.Kind.OBJECTS;
            }, 16);
        }
    }
}
