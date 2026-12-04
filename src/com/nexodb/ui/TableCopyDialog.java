package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.TransferCompatibilityPolicy;
import com.nexodb.model.DatabaseType;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private final JButton copy = UiLanguage.text(new JButton(tr("Copiar tabla")), UiLanguage.key("Copiar tabla"));
    private final JButton verify = UiLanguage.text(new JButton(tr("Verificar copia")), UiLanguage.key("Verificar copia"));
    private final JButton close = UiLanguage.text(new JButton(tr("Cerrar")), UiLanguage.key("Cerrar"));
    private final JProgressBar progress = new JProgressBar();
    private final JLabel state = UiLanguage.text(new JLabel(tr("Selecciona el destino.")), UiLanguage.key("Selecciona el destino."));
    private final Runnable completed;
    private final boolean duplicate;

    public TableCopyDialog(Window owner, JdbcSession source, SchemaItem sourceTable,
                           List<JdbcSession> sessions, Runnable completed) {
        this(owner, source, sourceTable, sessions, completed, false);
    }

    public TableCopyDialog(Window owner, JdbcSession source, SchemaItem sourceTable,
                           List<JdbcSession> sessions, Runnable completed, boolean duplicate) {
        super(owner, tr("Copiar tabla a otra base"), ModalityType.APPLICATION_MODAL);
        UiLanguage.title(this, UiLanguage.key("Copiar tabla a otra base"));
        this.source = source;
        this.sourceTable = sourceTable;
        this.completed = completed == null ? () -> {} : completed;
        this.duplicate = duplicate;
        for (JdbcSession session : sessions) if (session != null && session.isOpen()) targetConnection.addItem(new SessionOption(session));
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
        JLabel title = new JLabel(tr("<html><b style='font-size:14px'>Copiar ") + html(sourceTable.qualifiedName())
                + tr("</b><br>El origen no se modifica. Selecciona otra base o conexión como destino.</html>"),
                IconFactory.of(IconFactory.Kind.TABLE, 32), JLabel.LEFT);
        title.setIconTextGap(12);
        root.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(6, 6, 6, 6); gc.fill = GridBagConstraints.HORIZONTAL; gc.gridy = 0;
        row(form, gc, tr("Conexión de destino"), targetConnection);
        row(form, gc, tr("Base / esquema de destino"), targetDatabase);
        row(form, gc, tr("Nombre de la tabla"), targetName);
        JPanel options = new JPanel(new GridLayout(0, 1, 3, 3));
        options.add(copyStructure); options.add(copyData); options.add(replace);
        row(form, gc, tr("Opciones"), options);
        row(form, gc, tr("Modo de datos"), dataMode);
        row(form, gc, tr("Política de compatibilidad"), compatibility);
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
        actions.add(verify); actions.add(copy); actions.add(close); footer.add(actions, BorderLayout.SOUTH);
        root.add(footer, BorderLayout.SOUTH);
        return root;
    }

    private static void row(JPanel panel, GridBagConstraints gc, String label, Component field) {
        gc.gridx = 0; gc.weightx = 0; panel.add(UiLanguage.text(new JLabel(), UiLanguage.caption(label), ":"), gc);
        gc.gridx = 1; gc.weightx = 1; panel.add(field, gc); gc.gridy++;
    }

    private void bind() {
        targetConnection.addActionListener(e -> loadDatabases());
        copyStructure.addActionListener(e -> replace.setEnabled(!duplicate && copyStructure.isSelected()));
        copy.addActionListener(e -> startCopy());
        verify.addActionListener(e -> verifyCopy());
        close.addActionListener(e -> dispose());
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
        targetDatabase.removeAllItems();
        copy.setEnabled(false);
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
                try {
                    for (String name : get()) targetDatabase.addItem(name);
                    String sourceDb = copyNamespace(source.profile().type(), sourceTable);
                    if (duplicate) targetDatabase.setSelectedIndex(-1);
                    for (int i = 0; i < targetDatabase.getItemCount(); i++) {
                        String candidate = targetDatabase.getItemAt(i);
                        if (duplicate ? sourceDb.equals(candidate) : sourceDb.equalsIgnoreCase(candidate)) { targetDatabase.setSelectedIndex(i); break; }
                    }
                    state.setText(targetDatabase.getSelectedItem() == null ? tr("No se encontraron bases en el destino.") : tr("Destino listo."));
                    copy.setEnabled(targetDatabase.getSelectedItem() != null && !target.profile().readOnly());
                    if (target.profile().readOnly()) UiLanguage.text(state, UiLanguage.key("La conexión de destino está configurada como solo lectura."));
                } catch (Exception error) {
                    UiLanguage.text(state, UiLanguage.key("No se pudieron cargar las bases del destino."));
                }
            }
        }.execute();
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

    static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly) throws Exception {
        return copyTable(source, table, target, targetDatabase, targetName, structure, data, replace, missingOnly,
                TransferCompatibilityPolicy.Mode.COMPATIBLE);
    }

    static CopyReport copyTable(JdbcSession source, SchemaItem table, JdbcSession target, String targetDatabase,
                                String targetName, boolean structure, boolean data, boolean replace, boolean missingOnly,
                                TransferCompatibilityPolicy.Mode compatibilityMode) throws Exception {
        if (structure && !target.connection().getAutoCommit()) {
            throw new SQLException(tr("Finaliza la transacción del destino antes de copiar la estructura."));
        }
        List<ColumnDef> columns = columns(source, table);
        if (columns.isEmpty()) throw new SQLException(tr("La tabla de origen no tiene columnas visibles."));
        String destination = qualified(target, targetDatabase, targetName);
        boolean exists = tableExists(target, targetDatabase, targetName);
        List<String> resultWarnings = new ArrayList<>();
        if (structure) {
            if (exists && !replace && !missingOnly) throw new SQLException(tr("La tabla de destino ya existe. Activa “Reemplazar” o usa “Solo filas faltantes”."));
            if (exists && replace) {
                return copyReplacingWithStaging(source, table, target, targetDatabase, targetName, columns, data, compatibilityMode);
            }
            if (!exists) {
                CreatedTable created = createTableWithFallback(source, table, target, targetDatabase, targetName, columns, compatibilityMode);
                resultWarnings.addAll(created.warnings());
                try {
                    resultWarnings.addAll(copyIndexes(source, table, target, targetDatabase, targetName, columns, compatibilityMode));
                    CopyData result = data ? copyRows(source, table, target, destination, targetDatabase, targetName, columns, missingOnly) : new CopyData(0, 0);
                    resultWarnings.addAll(com.nexodb.db.TableReferenceTransfer.create(source, table, target,
                            targetDatabase, targetName, compatibilityMode));
                    return new CopyReport(destination, result.inserted(), result.skipped(), resultWarnings);
                } catch (Exception error) {
                    dropQuietly(target, destination);
                    throw error;
                }
            }
        } else if (!exists) {
            throw new SQLException(tr("La tabla de destino no existe. Activa “Copiar estructura”."));
        }
        CopyData result = data ? copyRows(source, table, target, destination, targetDatabase, targetName, columns, missingOnly) : new CopyData(0, 0);
        return new CopyReport(destination, result.inserted(), result.skipped(), resultWarnings);
    }

    /**
     * Replaces an existing table only after the new structure and data have been prepared in a
     * temporary table. Engines without a reliable rename primitive fail closed instead of
     * dropping the existing destination.
     */
    private static CopyReport copyReplacingWithStaging(JdbcSession source, SchemaItem table, JdbcSession target,
                                                       String database, String targetName, List<ColumnDef> columns,
                                                       boolean data, TransferCompatibilityPolicy.Mode compatibilityMode) throws Exception {
        if (!supportsStagingSwap(target.profile().type())) {
            throw new SQLException("El motor " + target.profile().type().displayName()
                    + " no ofrece un intercambio seguro de tablas en esta versión; no se reemplazó el destino.");
        }
        com.nexodb.db.TableReferenceTransfer.requireNoIncomingReferences(target, database, targetName);
        String stageName = stagingName(target, database, targetName);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        List<String> warnings = new ArrayList<>();
        try {
            CreatedTable created = createTableWithFallback(source, table, target, database, stageName, columns, compatibilityMode);
            warnings.addAll(created.warnings());
            warnings.addAll(copyIndexes(source, table, target, database, stageName, columns, compatibilityMode));
            CopyData copied = data ? copyRows(source, table, target, staging, database, stageName, columns, false) : new CopyData(0, 0);
            warnings.addAll(com.nexodb.db.TableReferenceTransfer.create(source, table, target,
                    database, stageName, compatibilityMode));
            swapTables(target, database, targetName, stageName);
            warnings.add("La tabla existente se conservó hasta validar la estructura y los datos en staging.");
            return new CopyReport(destination, copied.inserted(), copied.skipped(), warnings);
        } catch (Exception error) {
            dropQuietly(target, staging);
            throw error;
        }
    }

    private static List<String> copyIndexes(JdbcSession source, SchemaItem table, JdbcSession target,
                                            String database, String name, List<ColumnDef> columns,
                                            TransferCompatibilityPolicy.Mode mode) throws SQLException {
        return com.nexodb.db.IndexTransfer.create(source, table, target, database, name, primaryKeys(source, table),
                columns.stream().map(ColumnDef::name).collect(java.util.stream.Collectors.toSet()), mode);
    }

    private static CreatedTable createTableWithFallback(JdbcSession source, SchemaItem table, JdbcSession target,
                                                        String database, String name, List<ColumnDef> columns,
                                                        TransferCompatibilityPolicy.Mode compatibilityMode) throws SQLException {
        String destination = qualified(target, database, name);
        List<String> warnings = new ArrayList<>();
        try (Statement statement = target.connection().createStatement()) {
            CreatePlan plan = createSql(source, table, target, database, name, columns, Set.of(), compatibilityMode);
            try {
                statement.executeUpdate(plan.sql());
                warnings.addAll(plan.warnings());
                return new CreatedTable(destination, warnings);
            } catch (SQLException error) {
                if (!isDefaultDefinitionError(error) || (compatibilityMode == TransferCompatibilityPolicy.Mode.STRICT
                        && error.getMessage() != null && error.getMessage().contains("modo estricto"))) throw error;
                String invalidColumn = invalidDefaultColumn(error.getMessage());
                Set<String> omitted = invalidColumn == null ? allDefaultColumns(columns) : Set.of(invalidColumn);
                CreatePlan fallback = createSql(source, table, target, database, name, columns, omitted,
                        compatibilityMode == TransferCompatibilityPolicy.Mode.STRICT
                                ? TransferCompatibilityPolicy.Mode.BEST_EFFORT : compatibilityMode);
                try {
                    statement.executeUpdate(fallback.sql());
                    warnings.addAll(fallback.warnings());
                    warnings.add(invalidColumn == null
                            ? "Se omitieron los valores predeterminados no portables porque el destino rechazó la definición: " + error.getMessage()
                            : "Se omitió únicamente el valor predeterminado de " + invalidColumn + " porque el destino lo rechazó: " + error.getMessage());
                    return new CreatedTable(destination, warnings);
                } catch (SQLException retryError) {
                    if (invalidColumn == null || !isDefaultDefinitionError(retryError)) throw retryError;
                    CreatePlan safe = createSql(source, table, target, database, name, columns,
                            allDefaultColumns(columns), TransferCompatibilityPolicy.Mode.BEST_EFFORT);
                    statement.executeUpdate(safe.sql());
                    warnings.addAll(safe.warnings());
                    warnings.add("Se omitieron los valores predeterminados no portables después de dos rechazos del destino: " + retryError.getMessage());
                    return new CreatedTable(destination, warnings);
                }
            }
        }
    }

    private static String stagingName(JdbcSession target, String database, String targetName) throws SQLException {
        String base = targetName + "__adisdb_stage_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String candidate = base;
        for (int index = 0; index < 5 && tableExists(target, database, candidate); index++)
            candidate = targetName + "__adisdb_stage_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        if (tableExists(target, database, candidate)) throw new SQLException("No se pudo reservar una tabla temporal de staging.");
        return candidate;
    }

    private static boolean supportsStagingSwap(DatabaseType type) {
        return switch (type) {
            case MYSQL, MARIADB, POSTGRESQL, ORACLE, SQLITE, H2 -> true;
            default -> false;
        };
    }

    private static void swapTables(JdbcSession target, String database, String targetName, String stageName) throws SQLException {
        String quote = identifierQuote(target);
        String destination = qualified(target, database, targetName);
        String staging = qualified(target, database, stageName);
        String backupName = targetName + "__adisdb_backup_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String backup = qualified(target, database, backupName);
        try (Statement statement = target.connection().createStatement()) {
            if (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB) {
                statement.executeUpdate("RENAME TABLE " + destination + " TO " + backup + ", " + staging + " TO " + destination);
                try { statement.executeUpdate("DROP TABLE " + backup); } catch (SQLException cleanup) {
                    // The replacement is already complete; report that the recoverable backup remains.
                    throw new SQLException("La tabla fue reemplazada, pero no se pudo limpiar el respaldo " + backupName + ".", cleanup);
                }
                return;
            }
            String renamed = renameTableSql(target.profile().type(), destination, backupName, quote);
            String promote = renameTableSql(target.profile().type(), staging, targetName, quote);
            statement.executeUpdate(renamed);
            try {
                statement.executeUpdate(promote);
            } catch (SQLException promoteError) {
                try { statement.executeUpdate(renameTableSql(target.profile().type(), backup, targetName, quote)); }
                catch (SQLException restoreError) { promoteError.addSuppressed(restoreError); }
                throw promoteError;
            }
            statement.executeUpdate("DROP TABLE " + backup);
        }
    }

    private static String renameTableSql(DatabaseType type, String qualifiedName, String newName, String quote) {
        if (type == DatabaseType.ORACLE) return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
        return "ALTER TABLE " + qualifiedName + " RENAME TO " + quote(newName, quote);
    }

    private static void dropQuietly(JdbcSession target, String table) {
        try (Statement statement = target.connection().createStatement()) { statement.executeUpdate("DROP TABLE " + table); }
        catch (SQLException ignored) { }
    }

    private static CopyData copyRows(JdbcSession source, SchemaItem table, JdbcSession target, String destination,
                                     String catalog, String targetName, List<ColumnDef> columns, boolean missingOnly) throws SQLException {
        StringBuilder insert = new StringBuilder("INSERT INTO ").append(destination).append(" (");
        String quote = identifierQuote(target);
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) insert.append(", "); insert.append(quote(columns.get(i).name(), quote));
        }
        insert.append(") VALUES (").append("?,".repeat(columns.size()));
        insert.setLength(insert.length() - 1); insert.append(')');
        List<String> primaryKeys = primaryKeys(source, table);
        if (missingOnly && primaryKeys.isEmpty()) throw new SQLException(
                tr("La tabla no tiene clave primaria. No es posible identificar de forma segura cuáles filas faltan; usa “Insertar todas” o crea una clave primaria."));
        Set<RowKey> existing = missingOnly ? readKeys(target, destination, primaryKeys) : Set.of();
        boolean originalAutoCommit = target.connection().getAutoCommit();
        Savepoint savepoint = null;
        int inserted = 0, skipped = 0, pending = 0;
        try {
            if (originalAutoCommit) target.connection().setAutoCommit(false);
            else savepoint = target.connection().setSavepoint("nexodb_copy_table");
            try (IdentityInsert identity = identityInsert(target, catalog, targetName, destination);
                 Statement select = source.connection().createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
                 ResultSet rows = select.executeQuery("SELECT * FROM " + sourceQualified(source, table));
                 PreparedStatement write = target.connection().prepareStatement(insert.toString())) {
                while (rows.next()) {
                    if (missingOnly && existing.contains(sourceKey(rows, columns, primaryKeys))) { skipped++; continue; }
                    for (int col = 1; col <= columns.size(); col++) {
                        Object value = transferValue(rows, col, columns.get(col - 1).jdbcType());
                        if (value == null) write.setNull(col, columns.get(col - 1).jdbcType()); else write.setObject(col, value);
                    }
                    write.addBatch(); inserted++; pending++;
                    if (pending == 250) { write.executeBatch(); pending = 0; }
                }
                if (pending > 0) write.executeBatch();
            }
            if (originalAutoCommit) target.connection().commit();
            return new CopyData(inserted, skipped);
        } catch (SQLException error) {
            if (originalAutoCommit) target.connection().rollback();
            else if (savepoint != null) target.connection().rollback(savepoint);
            throw error;
        } finally {
            if (originalAutoCommit) target.connection().setAutoCommit(true);
            else if (savepoint != null) try { target.connection().releaseSavepoint(savepoint); } catch (SQLException ignored) {}
        }
    }

    private interface IdentityInsert extends AutoCloseable {
        @Override void close() throws SQLException;
    }

    private static IdentityInsert identityInsert(JdbcSession target, String catalog, String name, String destination) throws SQLException {
        if (target.profile().type() != DatabaseType.SQLSERVER) return () -> {};
        var connection = target.connection();
        try (var columns = connection.getMetaData().getColumns(catalog, "dbo", name, null)) {
            while (columns.next()) {
                if (!name.equalsIgnoreCase(columns.getString("TABLE_NAME"))
                        || !"YES".equalsIgnoreCase(columns.getString("IS_AUTOINCREMENT"))) continue;
                try (var statement = connection.createStatement()) {
                    statement.execute("SET IDENTITY_INSERT " + destination + " ON");
                }
                return () -> {
                    try (var statement = connection.createStatement()) {
                        statement.execute("SET IDENTITY_INSERT " + destination + " OFF");
                    }
                };
            }
        }
        return () -> {};
    }

    private static CreatePlan createSql(JdbcSession source, SchemaItem table, JdbcSession target, String database,
                                         String name, List<ColumnDef> columns, Set<String> omittedDefaults,
                                         TransferCompatibilityPolicy.Mode compatibilityMode) throws SQLException {
        String quote = identifierQuote(target);
        List<String> warnings = new ArrayList<>();
        StringBuilder sql = new StringBuilder("CREATE TABLE ").append(qualified(target, database, name)).append(" (\n");
        for (int i = 0; i < columns.size(); i++) {
            ColumnDef col = columns.get(i);
            if (i > 0) sql.append(",\n");
            sql.append("  ").append(quote(col.name(), quote)).append(' ').append(typeFor(col, target.profile().type()));
            if (!col.nullable()) sql.append(" NOT NULL");
            boolean forcedOmit = omittedDefaults.stream().anyMatch(omittedName -> omittedName.equalsIgnoreCase(col.name()));
            String translated = forcedOmit ? null : portableDefault(col, target.profile().type());
            TransferCompatibilityPolicy.Decision decision = TransferCompatibilityPolicy.defaultDecision(
                    compatibilityMode, col.name(), col.defaultValue(), translated);
            if (!decision.safe()) throw new SQLException("El modo estricto rechazó el DEFAULT de " + col.name() + ": " + decision.detail());
            if (!col.autoIncrement() && decision.action() != TransferCompatibilityPolicy.Action.OMIT && !decision.translated().isBlank()) {
                sql.append(" DEFAULT ").append(decision.translated());
            } else if (!col.autoIncrement() && !decision.original().isBlank()) {
                warnings.add(col.name() + ": valor predeterminado omitido (" + decision.original() + ") — " + decision.detail());
            }
            if (col.autoIncrement()) {
                if (target.profile().type() == DatabaseType.MYSQL || target.profile().type() == DatabaseType.MARIADB) sql.append(" AUTO_INCREMENT");
                else if (target.profile().type() == DatabaseType.SQLSERVER) sql.append(" IDENTITY(1,1)");
                else sql.append(" GENERATED BY DEFAULT AS IDENTITY");
            }
        }
        List<String> primary = primaryKeys(source, table);
        if (!primary.isEmpty()) {
            sql.append(",\n  PRIMARY KEY");
            if (source.profile().type() == DatabaseType.SQLSERVER && target.profile().type() == DatabaseType.SQLSERVER) {
                sql.append(" NONCLUSTERED");
            }
            sql.append(" (");
            for (int i = 0; i < primary.size(); i++) { if (i > 0) sql.append(", "); sql.append(quote(primary.get(i), quote)); }
            sql.append(')');
        }
        Map<String, Boolean> numeric = new HashMap<>();
        for (ColumnDef column : columns) {
            numeric.put(column.name(), switch (column.jdbcType()) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL -> true;
                default -> false;
            });
        }
        var checks = com.nexodb.db.CheckTransfer.read(source, table, target, quote, numeric, compatibilityMode);
        for (String check : checks.clauses()) sql.append(",\n  ").append(check);
        warnings.addAll(checks.warnings());
        return new CreatePlan(sql.append("\n)").toString(), warnings);
    }

    private static Set<String> allDefaultColumns(List<ColumnDef> columns) {
        Set<String> names = new HashSet<>();
        for (ColumnDef column : columns) if (column.defaultValue() != null && !column.defaultValue().isBlank()) names.add(column.name());
        return names;
    }

    private static boolean isDefaultDefinitionError(SQLException error) {
        String message = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("default") || message.contains("created_at") || message.contains("invalid column definition");
    }

    static String invalidDefaultColumn(String message) {
        if (message == null || message.isBlank()) return null;
        String[] patterns = {
                "(?i)invalid\\s+default\\s+value\\s+for\\s+['\\\"`]([^'\\\"`]+)['\\\"`]",
                "(?i)default\\s+value\\s+for\\s+(?:column\\s+)?['\\\"`]([^'\\\"`]+)['\\\"`]\\s+is\\s+invalid",
                "(?i)column\\s+['\\\"`]([^'\\\"`]+)['\\\"`].*default"
        };
        for (String expression : patterns) {
            Matcher matcher = Pattern.compile(expression).matcher(message);
            if (matcher.find()) return matcher.group(1).trim();
        }
        return null;
    }

    private static Verification verifyTable(JdbcSession source, SchemaItem table, JdbcSession target,
                                            String targetDatabase, String targetName) throws SQLException {
        String sourceQualified = sourceQualified(source, table);
        String targetQualified = qualified(target, targetDatabase, targetName);
        long sourceRows = countRows(source, sourceQualified);
        long targetRows = countRows(target, targetQualified);
        List<String> keys = primaryKeys(source, table);
        if (keys.isEmpty()) return new Verification(sourceRows, targetRows, Math.max(0, sourceRows - targetRows),
                Math.max(0, targetRows - sourceRows), false);
        Set<RowKey> sourceKeys = readKeys(source, sourceQualified, keys);
        Set<RowKey> targetKeys = readKeys(target, targetQualified, keys);
        long missing = sourceKeys.stream().filter(key -> !targetKeys.contains(key)).count();
        long extra = targetKeys.stream().filter(key -> !sourceKeys.contains(key)).count();
        return new Verification(sourceRows, targetRows, missing, extra, true);
    }

    private static long countRows(JdbcSession session, String table) throws SQLException {
        try (Statement statement = session.connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    private static Set<RowKey> readKeys(JdbcSession session, String table, List<String> keys) throws SQLException {
        String quote = identifierQuote(session);
        String selected = keys.stream().map(key -> quote(key, quote)).collect(java.util.stream.Collectors.joining(", "));
        Set<RowKey> values = new HashSet<>();
        try (Statement statement = session.connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT " + selected + " FROM " + table)) {
            ResultSetMetaData metadata = rs.getMetaData();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= keys.size(); i++) row.add(keyPart(transferValue(rs, i, metadata.getColumnType(i))));
                values.add(new RowKey(List.copyOf(row)));
            }
        }
        return values;
    }

    private static RowKey sourceKey(ResultSet row, List<ColumnDef> columns, List<String> keys) throws SQLException {
        List<String> values = new ArrayList<>();
        for (String key : keys) {
            int index = -1;
            for (int i = 0; i < columns.size(); i++) if (columns.get(i).name().equalsIgnoreCase(key)) { index = i + 1; break; }
            if (index < 0) throw new SQLException(tr("No se encontró la clave primaria ") + key + tr(" entre las columnas de origen."));
            values.add(keyPart(transferValue(row, index, columns.get(index - 1).jdbcType())));
        }
        return new RowKey(List.copyOf(values));
    }

    private static Object transferValue(ResultSet rows, int column, int type) throws SQLException {
        return switch (type) {
            case Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> rows.getString(column);
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> rows.getBytes(column);
            default -> rows.getObject(column);
        };
    }

    private static String keyPart(Object value) {
        if (value == null) return "<NULL>";
        if (value instanceof byte[] bytes) return java.util.Base64.getEncoder().encodeToString(bytes);
        if (value instanceof java.math.BigDecimal decimal) return decimal.stripTrailingZeros().toPlainString();
        return value.toString();
    }

    static String typeFor(ColumnDef column, DatabaseType target) {
        int type = column.jdbcType();
        int size = Math.max(column.size(), 1);
        return switch (type) {
            case Types.BIT, Types.BOOLEAN -> target == DatabaseType.SQLSERVER || target == DatabaseType.MYSQL || target == DatabaseType.MARIADB ? "BIT" : "BOOLEAN";
            case Types.TINYINT, Types.SMALLINT -> target == DatabaseType.ORACLE ? "NUMBER(5)" : "SMALLINT";
            case Types.INTEGER -> target == DatabaseType.ORACLE ? "NUMBER(10)" : "INTEGER";
            case Types.BIGINT -> target == DatabaseType.ORACLE ? "NUMBER(19)" : "BIGINT";
            case Types.REAL -> "REAL";
            case Types.FLOAT, Types.DOUBLE -> target == DatabaseType.ORACLE ? "BINARY_DOUBLE" : "DOUBLE PRECISION";
            case Types.DECIMAL, Types.NUMERIC -> column.scale() >= 0 ? "DECIMAL(" + size + "," + column.scale() + ")" : "DECIMAL(" + size + ")";
            case Types.CHAR, Types.NCHAR -> target == DatabaseType.SQLSERVER ? "NCHAR(" + size + ")" : "CHAR(" + size + ")";
            case Types.VARCHAR, Types.NVARCHAR -> target == DatabaseType.SQLSERVER ? (size > 4000 ? "NVARCHAR(MAX)" : "NVARCHAR(" + size + ")") : (size > 0 ? "VARCHAR(" + size + ")" : "TEXT");
            case Types.LONGVARCHAR, Types.CLOB, Types.NCLOB, Types.LONGNVARCHAR -> target == DatabaseType.SQLSERVER ? "NVARCHAR(MAX)" : target == DatabaseType.ORACLE ? "CLOB" : "TEXT";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> target == DatabaseType.POSTGRESQL ? "BYTEA" : target == DatabaseType.SQLSERVER ? "VARBINARY(MAX)" : target == DatabaseType.ORACLE ? "BLOB" : "BLOB";
            case Types.DATE -> "DATE";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> target == DatabaseType.SQLSERVER ? "TIME" : "TIME";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> target == DatabaseType.SQLSERVER ? "DATETIME2" : target == DatabaseType.ORACLE ? "TIMESTAMP" : "TIMESTAMP";
            case Types.SQLXML -> target == DatabaseType.SQLSERVER || target == DatabaseType.POSTGRESQL ? "XML" : "CLOB";
            case Types.OTHER, Types.JAVA_OBJECT -> target == DatabaseType.POSTGRESQL ? "JSONB" : target == DatabaseType.MYSQL || target == DatabaseType.MARIADB ? "JSON" : "TEXT";
            default -> portableTypeName(column.typeName(), target);
        };
    }

    static String portableDefault(ColumnDef column, DatabaseType target) {
        String value = column.defaultValue();
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        String lower = normalized.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("on update") || lower.contains("nextval(") || lower.contains("0000-00-00") || lower.contains("::")) return null;
        if (lower.equals("current_timestamp") || lower.startsWith("current_timestamp(") || lower.equals("now()")) {
            if (column.jdbcType() == Types.DATE) {
                return target == DatabaseType.SQLSERVER ? "CAST(GETDATE() AS DATE)" : target == DatabaseType.ORACLE ? "CURRENT_DATE" : "CURRENT_DATE";
            }
            return target == DatabaseType.SQLSERVER ? "SYSDATETIME()" : target == DatabaseType.ORACLE ? "CURRENT_TIMESTAMP" : "CURRENT_TIMESTAMP";
        }
        return normalized;
    }

    private static String portableTypeName(String typeName, DatabaseType target) {
        String name = typeName == null || typeName.isBlank() ? "TEXT" : typeName.trim();
        String upper = name.toUpperCase(java.util.Locale.ROOT).replace(" UNSIGNED", "").replace(" ZEROFILL", "");
        if (upper.equals("DATETIME") || upper.startsWith("DATETIME(")) return target == DatabaseType.SQLSERVER ? "DATETIME2" : "TIMESTAMP";
        if (upper.equals("TINYINT(1)")) return target == DatabaseType.SQLSERVER ? "BIT" : "BOOLEAN";
        if (upper.startsWith("ENUM") || upper.startsWith("SET")) return target == DatabaseType.POSTGRESQL ? "TEXT" : "VARCHAR(255)";
        return upper;
    }

    private static List<ColumnDef> columns(JdbcSession session, SchemaItem table) throws SQLException {
        List<ColumnDef> values = new ArrayList<>();
        try (ResultSet rs = session.connection().getMetaData().getColumns(table.catalog(), table.schema(), table.name(), "%")) {
            while (rs.next()) values.add(new ColumnDef(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE"), rs.getString("TYPE_NAME"),
                    rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"), rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                    rs.getString("COLUMN_DEF"), "YES".equalsIgnoreCase(safe(rs, "IS_AUTOINCREMENT"))));
        }
        return values;
    }

    private static List<String> primaryKeys(JdbcSession session, SchemaItem table) throws SQLException {
        record Key(int order, String name) {}
        List<Key> keys = new ArrayList<>();
        try (ResultSet rs = session.connection().getMetaData().getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            while (rs.next()) keys.add(new Key(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME")));
        }
        keys.sort(Comparator.comparingInt(Key::order));
        return keys.stream().map(Key::name).toList();
    }

    private static boolean tableExists(JdbcSession target, String database, String name) throws SQLException {
        if (target.profile().type() == DatabaseType.SQLITE) {
            String scope = database == null || database.isBlank() ? "main" : database;
            try (var statement = target.connection().prepareStatement(
                    "SELECT 1 FROM " + quote(scope, identifierQuote(target))
                            + ".sqlite_schema WHERE type='table' AND name=? COLLATE NOCASE")) {
                statement.setString(1, name);
                try (var rows = statement.executeQuery()) { return rows.next(); }
            }
        }
        String catalog = catalogNamespace(target.profile().type()) ? database : null;
        String schema = target.profile().type() == DatabaseType.SQLSERVER ? "dbo"
                : catalogNamespace(target.profile().type()) ? null : database;
        if (target.profile().type() == DatabaseType.POSTGRESQL) catalog = target.connection().getCatalog();
        try (ResultSet rs = target.connection().getMetaData().getTables(catalog, schema, name, new String[]{"TABLE"})) {
            while (rs.next()) {
                String table = rs.getString("TABLE_NAME");
                boolean exact = target.profile().type() == DatabaseType.POSTGRESQL || target.profile().type() == DatabaseType.H2;
                boolean matches = exact ? name.equals(table) : name.equalsIgnoreCase(table);
                if (matches && (schema == null || schema.equalsIgnoreCase(rs.getString("TABLE_SCHEM")))) return true;
            }
            return false;
        }
    }

    private static String qualified(JdbcSession session, String database, String name) throws SQLException {
        String quote = identifierQuote(session);
        String prefix = database == null || database.isBlank() ? "" : quote(database, quote) + ".";
        if (session.profile().type() == DatabaseType.SQLSERVER) prefix += "[dbo].";
        return prefix + quote(name, quote);
    }
    private static String sourceQualified(JdbcSession source, SchemaItem table) throws SQLException {
        return switch (source.profile().type()) {
            case SQLSERVER -> {
                String schema = table.schema() == null || table.schema().isBlank() ? "dbo" : table.schema();
                String catalog = table.catalog() == null || table.catalog().isBlank() ? "" : quote(table.catalog(), "[") + ".";
                yield catalog + quote(schema, "[") + "." + quote(table.name(), "[");
            }
            case POSTGRESQL, H2, ORACLE -> qualified(source, table.schema(), table.name());
            default -> qualified(source, namespace(table), table.name());
        };
    }

    private static String identifierQuote(JdbcSession session) throws SQLException {
        String quote = session.connection().getMetaData().getIdentifierQuoteString();
        return session.profile().type() == DatabaseType.SQLSERVER ? "[" : quote == null ? "" : quote.trim();
    }
    private static String quote(String value, String quote) {
        if (quote.isBlank()) return value;
        String closing = "[".equals(quote) ? "]" : quote;
        return quote + value.replace(closing, closing + closing) + closing;
    }
    private static String copyNamespace(DatabaseType type, SchemaItem item) {
        if (catalogNamespace(type) || type == DatabaseType.SQLITE) return namespace(item);
        return item.schema() == null ? "" : item.schema();
    }
    private static String namespace(SchemaItem item) { return item.catalog() != null && !item.catalog().isBlank() ? item.catalog() : item.schema() == null ? "" : item.schema(); }
    private static boolean catalogNamespace(DatabaseType type) { return type == DatabaseType.MYSQL || type == DatabaseType.MARIADB || type == DatabaseType.SQLSERVER; }
    private static String safe(ResultSet rs, String column) { try { return rs.getString(column); } catch (SQLException ignored) { return ""; } }
    private void warn(String message) { JOptionPane.showMessageDialog(DialogPosition.owner(this), message, tr("Revisa la copia"), JOptionPane.WARNING_MESSAGE); }
    private static String html(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    private record SessionOption(JdbcSession session) {
        @Override public String toString() { return session.profile().name() + " · " + session.profile().host() + ":" + session.profile().port(); }
    }
    static record ColumnDef(String name, int jdbcType, String typeName, int size, int scale, boolean nullable,
                             String defaultValue, boolean autoIncrement) {}
    private record CreatePlan(String sql, List<String> warnings) {}
    private record CreatedTable(String destination, List<String> warnings) {}
    private record RowKey(List<String> values) {}
    private record CopyData(int inserted, int skipped) {}
    private record Verification(long sourceRows, long targetRows, long missing, long extra, boolean hasKeys) {}
    public record CopyReport(String destination, int inserted, int skipped, List<String> warnings) {
        public CopyReport {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
        public CopyReport(String destination, int inserted, int skipped) {
            this(destination, inserted, skipped, List.of());
        }
    }

    private enum DataMode {
        MISSING_ONLY("Solo filas faltantes / reanudar (recomendado)"),
        ALL("Insertar todas las filas");
        private final String label;
        DataMode(String label) { this.label = label; }
        @Override public String toString() { return tr(label); }
    }
}
