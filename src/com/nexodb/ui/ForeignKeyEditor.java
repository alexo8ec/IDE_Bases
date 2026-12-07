package com.nexodb.ui;

import com.nexodb.db.*;
import com.nexodb.model.DatabaseType;
import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.sql.SQLException;
import java.util.*;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Shared form for mouse drops, column menus and existing relationship lines. Does not execute SQL. */
final class ForeignKeyEditor extends JPanel {
    final JTextField name=new JTextField();
    final JComboBox<String> parent=new JComboBox<>();
    final JComboBox<String> referenceDatabase=new JComboBox<>();
    final JComboBox<String> onDelete=new JComboBox<>(new String[]{"RESTRICT","NO ACTION","CASCADE","SET NULL"});
    final JComboBox<String> onUpdate=new JComboBox<>(new String[]{"RESTRICT","NO ACTION","CASCADE","SET NULL"});
    final DefaultTableModel mapping=new DefaultTableModel(new Object[]{tr("Columna hija"),tr("Columna referenciada")},0);
    final JTable grid=new JTable(mapping);
    final SqlEditorPane preview=new SqlEditorPane();
    final JLabel state=new JLabel();
    private final String database,child,quote;
    private final DatabaseType type;
    private final Map<String,SchemaMetadataReader.DbObject> objects;
    private Map<String,SchemaMetadataReader.DbObject> referenceObjects;
    private final String referenceCatalog;
    private final boolean postgresReference;
    private final boolean catalogReference;
    private final boolean modelReference;
    private SchemaMetadataReader.DbObject postgresChild;
    private SwingWorker<?, ?> referenceRead;
    private final JdbcSession session;private String referenceNamespace;private boolean loadingReferences;private int referenceRequest;
    private final ForeignKeyDefinition previous;
    ForeignKeyEditor(String database,String child,String local,String referencedTable,String referencedColumn,
                     Map<String,SchemaMetadataReader.DbObject> objects,ForeignKeyDefinition previous,DatabaseType type,String quote){
        this(database,child,local,referencedTable,referencedColumn,objects,previous,type,quote,null);
    }
    ForeignKeyEditor(String database,String child,String local,String referencedTable,String referencedColumn,
                     Map<String,SchemaMetadataReader.DbObject> objects,ForeignKeyDefinition previous,DatabaseType type,String quote,JdbcSession session){
        this(database, child, local, referencedTable, referencedColumn, objects, previous, type, quote, session, null);
    }

    ForeignKeyEditor(String database, String child, String local, String referencedTable, String referencedColumn,
                     Map<String, SchemaMetadataReader.DbObject> objects, ForeignKeyDefinition previous,
                     DatabaseType type, String quote, JdbcSession session, String referenceCatalog) {
        super(new BorderLayout(8,8));this.database=database;this.child=child;this.objects=Map.copyOf(objects);this.referenceObjects=this.objects;this.previous=previous;this.type=type;this.quote=quote;this.session=session;this.referenceCatalog=referenceCatalog;
        postgresReference = referenceCatalog != null && type == DatabaseType.POSTGRESQL;
        catalogReference = session != null && (type == DatabaseType.MYSQL || type == DatabaseType.MARIADB);
        modelReference = postgresReference || catalogReference;
        if (type == DatabaseType.SQLSERVER) {
            onDelete.removeItem("RESTRICT");
            onUpdate.removeItem("RESTRICT");
            onDelete.addItem("SET DEFAULT");
            onUpdate.addItem("SET DEFAULT");
        }
        referenceNamespace=previous==null?database:Objects.toString(previous.parentDatabase(),database);referenceDatabase.addItem(database);if(!referenceNamespace.equals(database))referenceDatabase.addItem(referenceNamespace);referenceDatabase.setSelectedItem(referenceNamespace);referenceDatabase.setEnabled(session!=null);
        setBorder(BorderFactory.createEmptyBorder(10,10,10,10));
        JPanel form=new JPanel(new GridLayout(0,2,8,8));
        addField(form,"Tabla hija",new JLabel(database+" · "+child));addField(form,"Nombre de la relación",name);
        addField(form, referenceCatalog == null ? "Base referenciada" : "Esquema referenciado", referenceDatabase);
        objects.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(parent::addItem);
        parent.setSelectedItem(referencedTable!=null?referencedTable:objects.keySet().stream().filter(n->!n.equals(child)).sorted().findFirst().orElse(child));
        addField(form,"Tabla referenciada",parent);addField(form,"Al eliminar",onDelete);addField(form,"Al actualizar",onUpdate);
        String base=("fk_"+child+"_"+Objects.toString(local,"")).replaceAll("[^\\p{L}\\p{N}_]","_");
        name.setText(previous==null?base.substring(0,Math.min(48,base.length()))+"_"+UUID.randomUUID().toString().substring(0,6):previous.name());
        if(previous!=null){onDelete.setSelectedItem(previous.onDelete());onUpdate.setSelectedItem(previous.onUpdate());}
        grid.setRowHeight(26);UiLanguage.headers(grid);installEditors();
        if(previous!=null)previous.columns().forEach(p->mapping.addRow(new Object[]{p.local(),p.referenced()}));
        else mapping.addRow(new Object[]{local==null?firstLocalColumn():local,referencedColumn==null?firstColumn(selectedParent()):referencedColumn});
        JPanel pairs=new JPanel(new BorderLayout(4,4));pairs.add(new JScrollPane(grid));JPanel pairButtons=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0));
        JButton add=button("Agregar pareja de columnas"),remove=button("Quitar pareja de columnas");pairButtons.add(add);pairButtons.add(remove);pairs.add(pairButtons,BorderLayout.SOUTH);
        add.addActionListener(e->{stopEditing();mapping.addRow(new Object[]{"",""});grid.editCellAt(mapping.getRowCount()-1,0);});
        remove.addActionListener(e->{stopEditing();int row=grid.getSelectedRow();if(row>=0)mapping.removeRow(grid.convertRowIndexToModel(row));});
        JPanel top=new JPanel(new BorderLayout(8,8));top.add(form,BorderLayout.NORTH);top.add(pairs);add(top,BorderLayout.NORTH);pairs.setPreferredSize(new Dimension(700,140));
        preview.setEditable(false);add(new JScrollPane(preview));
        JPanel footer=new JPanel(new GridLayout(0,1,0,3));footer.add(UiLanguage.label("La columna referenciada debe tener un índice compatible. Revisa los tipos de ambas columnas."));footer.add(state);add(footer,BorderLayout.SOUTH);
        parent.addActionListener(e->{if(loadingReferences)return;stopEditing();if (modelReference) { loadModelColumns(referenceNamespace, selectedParent()); return; }installEditors();for(int r=0;r<mapping.getRowCount();r++)mapping.setValueAt(firstColumn(selectedParent()),r,1);if(mapping.getRowCount()==0)mapping.addRow(new Object[]{firstLocalColumn(),firstColumn(selectedParent())});});
        referenceDatabase.addActionListener(e->{String selected=Objects.toString(referenceDatabase.getSelectedItem(),database);if(!selected.equals(referenceNamespace))loadReferences(selected,null);});
        mapping.addTableModelListener(e->updatePreview());onDelete.addActionListener(e->updatePreview());onUpdate.addActionListener(e->updatePreview());
        name.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){public void insertUpdate(javax.swing.event.DocumentEvent e){updatePreview();}public void removeUpdate(javax.swing.event.DocumentEvent e){updatePreview();}public void changedUpdate(javax.swing.event.DocumentEvent e){updatePreview();}});
        setPreferredSize(new Dimension(760,545));updatePreview();
        if(session!=null){
            new SwingWorker<List<String>, Void>() {
                @Override protected List<String> doInBackground() throws Exception {
                    if (catalogReference) return withCatalogReader(ForeignKeyEditor::availableCatalogs);
                    synchronized (session.connection()) {
                        if (referenceCatalog != null) {
                            return SchemaObjectLister.listSchemas(session, referenceCatalog, null).stream()
                                    .filter(item -> referenceCatalog.equals(item.catalog()))
                                    .filter(item -> type != DatabaseType.POSTGRESQL
                                            || !item.name().startsWith("pg_") && !item.name().equals("information_schema"))
                                    .map(SchemaObjectLister.Item::name).distinct().toList();
                        }
                        return availableCatalogs(session);
                    }
                }

                @Override protected void done() {
                    try {
                        for (String name : get()) {
                            boolean present = false;
                            for (int i = 0; i < referenceDatabase.getItemCount(); i++) {
                                if (referenceDatabase.getItemAt(i).equals(name)) present = true;
                            }
                            if (!present) referenceDatabase.addItem(name);
                        }
                    } catch (Exception error) {
                        referenceDatabase.setToolTipText(tr("No se pudo completar la lista de destinos referenciados."));
                    }
                }
            }.execute();
            if (modelReference) {
                String selectedTable = previous == null ? Objects.toString(referencedTable, selectedParent()) : previous.parentTable();
                loadModelReferences(referenceNamespace, previous, selectedTable, referencedColumn);
            } else if (!referenceNamespace.equals(database)) {
                loadReferences(referenceNamespace, previous);
            }
        }
    }
    private static JButton button(String key){return UiLanguage.text(new JButton(tr(key)),UiLanguage.key(key));}
    private static void addField(JPanel form,String key,JComponent control){form.add(UiLanguage.label(key));form.add(control);}
    private String selectedParent(){return Objects.toString(parent.getSelectedItem(),"");}
    private String firstColumn(String table){var object=referenceObjects.get(table);return object==null?"":object.columns().values().stream().map(SchemaMetadataReader.ColumnDef::name).findFirst().orElse("");}
    private String firstLocalColumn(){return objects.get(child).columns().values().stream().map(SchemaMetadataReader.ColumnDef::name).findFirst().orElse("");}
    private void installEditors(){
        grid.getColumnModel().getColumn(0).setCellEditor(new DefaultCellEditor(new JComboBox<>(childColumns().values().stream().map(SchemaMetadataReader.ColumnDef::name).toArray(String[]::new))));
        grid.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(new JComboBox<>(columnNames(selectedParent()))));
    }
    private String[] columnNames(String table){var object=referenceObjects.get(table);return object==null?new String[0]:object.columns().values().stream().map(SchemaMetadataReader.ColumnDef::name).toArray(String[]::new);}
    private void loadReferences(String namespace,ForeignKeyDefinition initial){
        if (modelReference) {
            loadModelReferences(namespace, initial, selectedParent(), null);
            return;
        }
        if(session==null)return;stopEditing();referenceNamespace=namespace;int request=++referenceRequest;loadingReferences=true;parent.setEnabled(false);grid.setEnabled(false);updatePreview();
        new SwingWorker<Map<String,SchemaMetadataReader.DbObject>,Void>(){protected Map<String,SchemaMetadataReader.DbObject> doInBackground()throws Exception{Map<String,SchemaMetadataReader.DbObject> read=new LinkedHashMap<>();(type == DatabaseType.SQLSERVER && referenceCatalog != null ? SchemaMetadataReader.readSqlServerSchema(session,referenceCatalog,namespace) : SchemaMetadataReader.read(session,namespace)).objects().values().stream().filter(o->o.type().equals("TABLE")).forEach(o->read.put(o.name(),o));return read;}protected void done(){if(request!=referenceRequest)return;try{referenceObjects=get();parent.removeAllItems();referenceObjects.keySet().stream().sorted().forEach(parent::addItem);if(initial!=null)parent.setSelectedItem(initial.parentTable());installEditors();if(initial!=null){mapping.setRowCount(0);initial.columns().forEach(p->mapping.addRow(new Object[]{p.local(),p.referenced()}));}else for(int r=0;r<mapping.getRowCount();r++)mapping.setValueAt(firstColumn(selectedParent()),r,1);loadingReferences=false;parent.setEnabled(true);grid.setEnabled(true);updatePreview();}catch(Exception error){loadingReferences=false;referenceObjects=Map.of();state.setText(tr("No se pudieron cargar las tablas de la base referenciada."));preview.restoreText("");}}}.execute();
    }
    private record ModelReference(List<String> tables, SchemaMetadataReader.DbObject selected,
                                     SchemaMetadataReader.DbObject childTable) {}

    private record CatalogUser(String account, String role) {}

    @FunctionalInterface
    private interface CatalogRead<T> {
        T read(JdbcSession reader) throws SQLException;
    }

    private <T> T withCatalogReader(CatalogRead<T> read) throws Exception {
        CatalogUser source = catalogUser(session);
        try (var lease = session.borrowReadOnly(5_000)) {
            JdbcSession reader = lease.session();
            if (!source.equals(catalogUser(reader))) {
                throw new SQLException(tr("La lectura auxiliar usa otra cuenta o rol de base de datos."));
            }
            T result = read.read(reader);
            if (!source.equals(catalogUser(session))) {
                throw new SQLException(tr("Cambió la cuenta o el rol durante la lectura del catálogo."));
            }
            return result;
        }
    }

    private static CatalogUser catalogUser(JdbcSession source) throws SQLException {
        var connection = source.connection();
        synchronized (connection) {
            boolean roles = source.effectiveType() == DatabaseType.MARIADB
                    || connection.getMetaData().getDatabaseMajorVersion() >= 8;
            String sql = roles ? "SELECT CURRENT_USER(), CURRENT_ROLE()" : "SELECT CURRENT_USER(), NULL";
            try (var statement = connection.prepareStatement(sql)) {
                statement.setQueryTimeout(5);
                try (var rows = statement.executeQuery()) {
                    if (rows.next() && rows.getString(1) != null) return new CatalogUser(rows.getString(1), rows.getString(2));
                    throw new SQLException(tr("No se pudo identificar el usuario de la sesión."));
                }
            }
        }
    }

    private static List<String> availableCatalogs(JdbcSession source) throws SQLException {
        List<String> names = new ArrayList<>();
        try (var rows = source.connection().getMetaData().getCatalogs()) {
            while (rows.next()) names.add(rows.getString(1));
        }
        return names;
    }

    private Map<String, SchemaMetadataReader.ColumnDef> childColumns() {
        return postgresChild == null ? objects.get(child).columns() : postgresChild.columns();
    }

    private void loadModelReferences(String namespace, ForeignKeyDefinition initial, String selectedTable,
                                        String selectedColumn) {
        int request = beginModelRead();
        referenceNamespace = namespace;
        var currentChild = postgresChild;
        var read = new SwingWorker<ModelReference, Void>() {
            @Override protected ModelReference doInBackground() throws Exception {
                if (catalogReference) return withCatalogReader(reader -> {
                    var tables = SchemaMetadataReader.listObjects(reader, namespace).stream()
                            .filter(item -> "TABLE".equals(item.type()))
                            .map(SchemaMetadataReader.DbObject::name).sorted().toList();
                    String table = selectedTable != null && tables.contains(selectedTable) ? selectedTable
                            : initial == null && !tables.isEmpty() ? tables.get(0) : null;
                    var found = table == null ? null : SchemaMetadataReader.readCatalogModelTable(reader, namespace, table);
                    return new ModelReference(tables, found, null);
                });
                var local = currentChild == null
                        ? SchemaMetadataReader.readPostgresModelTable(session, referenceCatalog, database, child) : currentChild;
                var tables = SchemaMetadataReader.listObjects(session, namespace).stream()
                        .filter(item -> "TABLE".equals(item.type()))
                        .map(SchemaMetadataReader.DbObject::name).sorted().toList();
                String table = selectedTable != null && tables.contains(selectedTable) ? selectedTable
                        : initial == null && !tables.isEmpty() ? tables.get(0) : null;
                var found = table == null ? null
                        : SchemaMetadataReader.readPostgresModelTable(session, referenceCatalog, namespace, table);
                return new ModelReference(tables, found, local);
            }

            @Override protected void done() {
                if (request != referenceRequest) return;
                try {
                    var result = get();
                    postgresChild = result.childTable();
                    parent.setModel(new DefaultComboBoxModel<>(result.tables().toArray(String[]::new)));
                    parent.setSelectedItem(result.selected() == null ? null : result.selected().name());
                    updateModelTarget(result.selected(), initial, selectedColumn);
                } catch (Exception error) {
                    failModelRead();
                }
            }
        };
        referenceRead = read;
        read.execute();
    }

    private void loadModelColumns(String namespace, String name) {
        int request = beginModelRead();
        var read = new SwingWorker<SchemaMetadataReader.DbObject, Void>() {
            @Override protected SchemaMetadataReader.DbObject doInBackground() throws Exception {
                if (catalogReference) return withCatalogReader(reader ->
                        SchemaMetadataReader.readCatalogModelTable(reader, namespace, name));
                return SchemaMetadataReader.readPostgresModelTable(session, referenceCatalog, namespace, name);
            }

            @Override protected void done() {
                if (request != referenceRequest) return;
                try {
                    updateModelTarget(get(), null, null);
                } catch (Exception error) {
                    failModelRead();
                }
            }
        };
        referenceRead = read;
        read.execute();
    }

    private int beginModelRead() {
        cancelReferenceReads();
        stopEditing();
        setReadingModelReference(true);
        parent.setEnabled(false);
        grid.setEnabled(false);
        updatePreview();
        return referenceRequest;
    }

    static final String READING_REFERENCE = "readingReference";

    boolean readingReference() { return modelReference && loadingReferences; }

    private void setReadingModelReference(boolean loading) {
        boolean previousValue = loadingReferences;
        loadingReferences = loading;
        firePropertyChange(READING_REFERENCE, previousValue, loading);
    }

    void cancelReferenceReads() {
        referenceRequest++;
        if (referenceRead != null) referenceRead.cancel(true);
    }

    private void failModelRead() {
        referenceObjects = Map.of();
        setReadingModelReference(false);
        parent.setEnabled(parent.getItemCount() > 0);
        grid.setEnabled(false);
        state.setText(tr("No se pudieron cargar las tablas de la base referenciada."));
        preview.restoreText("");
    }

    private void updateModelTarget(SchemaMetadataReader.DbObject selected, ForeignKeyDefinition initial,
                                      String selectedColumn) {
        referenceObjects = selected == null ? Map.of() : Map.of(selected.name(), selected);
        installEditors();
        if (initial != null) {
            mapping.setRowCount(0);
            initial.columns().forEach(pair -> mapping.addRow(new Object[]{pair.local(), pair.referenced()}));
        } else {
            String preferred = selected != null && selectedColumn != null && selected.columns().containsKey(selectedColumn)
                    ? selectedColumn : firstColumn(selectedParent());
            for (int row = 0; row < mapping.getRowCount(); row++) mapping.setValueAt(preferred, row, 1);
        }
        setReadingModelReference(false);
        parent.setEnabled(parent.getItemCount() > 0);
        grid.setEnabled(selected != null && !selected.columns().isEmpty());
        updatePreview();
    }

    void stopEditing(){if(grid.isEditing())grid.getCellEditor().stopCellEditing();}
    ForeignKeyDefinition definition(){
        if(loadingReferences)throw new IllegalArgumentException(tr("Leyendo tablas de la base referenciada…"));
        List<ForeignKeyDefinition.ColumnPair> pairs=new ArrayList<>();
        var object=referenceObjects.get(selectedParent());if(object==null)throw new IllegalArgumentException(tr("Selecciona una tabla referenciada disponible."));
        var local=childColumns();var target=object.columns();
        for(int i=0;i<mapping.getRowCount();i++){
            String a=Objects.toString(mapping.getValueAt(i,0),""),b=Objects.toString(mapping.getValueAt(i,1),"");
            var column=local.get(postgresReference ? a : a.toLowerCase(Locale.ROOT));
            if(column==null||!target.containsKey(modelReference ? b : b.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException(tr("Selecciona columnas existentes de ambas tablas."));
            if(("SET NULL".equals(onDelete.getSelectedItem())||"SET NULL".equals(onUpdate.getSelectedItem()))&&!column.nullable())throw new IllegalArgumentException(tr("SET NULL requiere que todas las columnas hijas permitan NULL."));
            pairs.add(new ForeignKeyDefinition.ColumnPair(a,b));
        }
        return new ForeignKeyDefinition(database,child,name.getText().trim(),referenceNamespace,selectedParent(),pairs,onDelete.getSelectedItem().toString(),onUpdate.getSelectedItem().toString());
    }
    String sql() {
        var key = definition();
        if (previous == null) return key.createSql(type, quote);
        return type == DatabaseType.SQLSERVER && referenceCatalog != null
                ? SqlServerForeignKeyReview.changeSql(previous, key) : key.replaceSql(previous, type, quote);
    }
    private void updatePreview(){try{preview.restoreText(sql());state.setText(tr("SQL listo para revisar. No se ha ejecutado."));}catch(IllegalArgumentException error){preview.restoreText("");state.setText(error.getMessage());}}
}
