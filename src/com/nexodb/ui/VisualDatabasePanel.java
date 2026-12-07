package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;
import com.nexodb.db.*;
import com.nexodb.model.DatabaseType;
import com.nexodb.reporting.ui.WrapLayout;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.table.*;
import javax.swing.undo.AbstractUndoableEdit;
import javax.swing.undo.UndoManager;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Visual SELECT builder and schema explorer. SQL is handed to a separate editor for review. */
public final class VisualDatabasePanel extends JPanel {
    private static final int MAX_DIAGRAM_COORDINATE = 1_000_000;
    private final JdbcSession session;private final String database;private final boolean designer;
    private final Consumer<String> sqlConsumer;private final Consumer<SchemaItem> structureConsumer;private final Runnable schemaChanged;
    private final DefaultListModel<String> names=new DefaultListModel<>();private final JList<String> tables=new JList<>(names);
    private final JPanel canvas=new JPanel(null){protected void paintComponent(Graphics g){super.paintComponent(g);g.setColor(ThemeManager.color(0xF8FAFC,0x252A31));g.fillRect(0,0,getWidth(),getHeight());paintGrid((Graphics2D)g);paintLinks((Graphics2D)g);}};private final JScrollPane canvasScroll=new JScrollPane(canvas);
    private final JCheckBox graphPaper=UiLanguage.text(new JCheckBox("",true),UiLanguage.key("Cuadrícula"));
    private final UndoManager layoutHistory = new UndoManager();
    private final Action undoLayout = historyAction("Deshacer diseño", false);
    private final Action redoLayout = historyAction("Rehacer diseño", true);
    private final JButton exportImage = button("Exportar imagen…");
    private final JButton exportFormats = new JButton(IconFactory.of(IconFactory.Kind.DOWN, 14));
    private final JButton cancelExport = button("Cancelar exportación");
    private final AtomicBoolean exportCancelled = new AtomicBoolean();
    private SwingWorker<Dimension, Void> exportWorker;
    private final Map<String,Card> cards=new LinkedHashMap<>();private final Map<String,SchemaMetadataReader.DbObject> metadata=new LinkedHashMap<>();
    private final List<VisualQuery.Join> joins=new ArrayList<>();private final SqlEditorPane preview=new SqlEditorPane();private VisualQuery.Join selectedJoin;
    private final String diagramSchema;
    private String metadataCatalog;
    private final Map<String,ForeignKeyDefinition> foreignKeys=new LinkedHashMap<>();private int relationshipLoadGeneration;
    private Card dragCard;private String dragColumn;private Point dragPoint;private ColumnHit dropTarget;private Point panStart,panOrigin;
    private record ColumnHit(Card card,String column) {}
    private record CardLayout(Rectangle bounds, Color tint) {}
    private final DefaultTableModel fields=new DefaultTableModel(new Object[]{"✓",tr("Tabla"),tr("Columna"),tr("Agregado"),"Alias",tr("Orden"),tr("Criterio")},0){public Class<?> getColumnClass(int col){return col==0?Boolean.class:String.class;}public boolean isCellEditable(int r,int c){return c!=1&&c!=2;}};
    private final JTable grid=new JTable(fields);private final JComboBox<String> joinType=new JComboBox<>();
    private final JCheckBox distinct=new JCheckBox("DISTINCT"),link=new JCheckBox(tr("Relacionar columnas"));private final JSpinner limit=new JSpinner(new SpinnerNumberModel(1000,0,100000,100));
    private final JLabel status=new JLabel(tr("Leyendo objetos…"));private final JProgressBar progress=new JProgressBar();private final JTextField filter=new JTextField();private String quote="\"",pendingAlias,pendingColumn,pendingCreatedTable;private boolean pendingFullDiagram,disposed;private javax.swing.Timer generationTimer;private SwingWorker<?,?> metadataWorker,relationshipWorker;
    public VisualDatabasePanel(JdbcSession session,String database,boolean designer,Consumer<String> sqlConsumer,Consumer<SchemaItem> structureConsumer){
        this(session,database,designer,sqlConsumer,structureConsumer,()->{});
    }
    public VisualDatabasePanel(JdbcSession session, String database, boolean designer, Consumer<String> sqlConsumer,
                               Consumer<SchemaItem> structureConsumer, Runnable schemaChanged) {
        this(session, database, null, designer, sqlConsumer, structureConsumer, schemaChanged);
    }

    public VisualDatabasePanel(JdbcSession session, String database, String diagramSchema, boolean designer,
                               Consumer<String> sqlConsumer, Consumer<SchemaItem> structureConsumer, Runnable schemaChanged) {
        super(new BorderLayout(8,8));
        this.session=session;
        this.database=database;
        this.diagramSchema=diagramSchema;
        this.designer=designer;
        this.sqlConsumer=sqlConsumer;
        this.structureConsumer=structureConsumer;
        this.schemaChanged=schemaChanged;
        setBorder(new EmptyBorder(10,10,10,10));
        VisualQuery.joinTypes(session.profile().type()).forEach(joinType::addItem);
        WrapLayout actionsLayout = new WrapLayout();
        JPanel bar = new JPanel(actionsLayout);
        bar.setName("visualDatabaseActions");
        JLabel context = new JLabel(session.profile().name() + " · " + targetLabel(),
                IconFactory.of(IconFactory.Kind.DATABASE, 16), SwingConstants.LEADING);
        context.setBorder(new EmptyBorder(2, 5, 2, 5));
        context.setToolTipText(context.getText());
        JPanel header = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                int available = getWidth();
                Dimension contents = actionsLayout.preferredLayoutSize(bar, available);
                return new Dimension(contents.width, context.getPreferredSize().height + contents.height);
            }
        };
        header.add(context, BorderLayout.NORTH);
        header.add(bar, BorderLayout.CENTER);
        add(header, BorderLayout.NORTH);
        JButton add=button("Agregar tabla"),remove=button("Quitar tabla"),send=button("Abrir SQL en consulta nueva"),refresh=button("Actualizar");bar.add(add);bar.add(remove);bar.add(refresh);
        if (designer) {
            JButton create = button("Nueva tabla…"), structure = button("Editar estructura…");
            JButton save = button("Guardar diagrama…"), load = button("Abrir diagrama…"), generate = button("Generar ER completo");
            for (JButton action : List.of(create, structure, save, load, generate)) bar.add(action);
            bar.add(imageActions());
            bar.add(layoutHistoryControls());
            bar.add(UiLanguage.text(link, UiLanguage.key("Crear clave foránea")));
            create.addActionListener(e -> createTable());
            structure.addActionListener(e -> openStructure());
            save.addActionListener(e -> saveLayout());
            load.addActionListener(e -> loadLayout());
            generate.addActionListener(e -> generateErDiagram());
        } else {
            bar.add(UiLanguage.text(link, UiLanguage.key("Relacionar columnas")));
            bar.add(joinType);
            bar.add(distinct);
            JLabel label = UiLanguage.label("Límite: ");
            label.setLabelFor(limit);
            bar.add(UiDesign.controlGroup(4, label, limit));
            bar.add(send);
        }
        bar.add(graphPaper);graphPaper.addActionListener(e->canvas.repaint());
        JPanel list=new JPanel(new BorderLayout(4,5));UiLanguage.placeholder(filter,"Buscar tablas…");list.add(filter,BorderLayout.NORTH);list.add(new JScrollPane(tables));tables.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){void update(){refreshNames();}public void insertUpdate(javax.swing.event.DocumentEvent e){update();}public void removeUpdate(javax.swing.event.DocumentEvent e){update();}public void changedUpdate(javax.swing.event.DocumentEvent e){}});
        canvas.setPreferredSize(new Dimension(1800,1200));canvas.setBackground(ThemeManager.color(0xF8FAFC,0x252A31));canvas.setFocusable(true);canvas.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_HOME,InputEvent.CTRL_DOWN_MASK),"diagram-home");canvas.getActionMap().put("diagram-home",new AbstractAction(){public void actionPerformed(ActionEvent e){homeDiagram();}});canvas.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_END,InputEvent.CTRL_DOWN_MASK),"diagram-end");canvas.getActionMap().put("diagram-end",new AbstractAction(){public void actionPerformed(ActionEvent e){endDiagram();}});JSplitPane horizontal=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,list,canvasScroll);horizontal.setDividerLocation(220);horizontal.setResizeWeight(.15);
        if(designer)add(horizontal,BorderLayout.CENTER);else{
            preview.setEditable(false);UiLanguage.headers(grid);grid.setRowHeight(25);grid.getColumnModel().getColumn(0).setMaxWidth(40);grid.getColumnModel().getColumn(3).setCellEditor(new DefaultCellEditor(new JComboBox<>(new String[]{"","COUNT","SUM","AVG","MIN","MAX"})));grid.getColumnModel().getColumn(5).setCellEditor(new DefaultCellEditor(new JComboBox<>(new String[]{"","ASC","DESC"})));
            JPanel options=new JPanel(new BorderLayout(4,4));options.add(new JScrollPane(grid));JButton delete=button("Quitar columna");delete.addActionListener(e->{int row=grid.getSelectedRow();if(row>=0)fields.removeRow(grid.convertRowIndexToModel(row));});JPanel fieldActions=new JPanel(new FlowLayout(FlowLayout.RIGHT,3,0));fieldActions.add(delete);options.add(fieldActions,BorderLayout.SOUTH);
            JSplitPane lower=new JSplitPane(JSplitPane.VERTICAL_SPLIT,options,new JScrollPane(preview));lower.setResizeWeight(.5);lower.setDividerLocation(130);JSplitPane split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,horizontal,lower);split.setDividerLocation(300);split.setResizeWeight(.55);add(split);
        }
        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(190, 8));
        progress.setVisible(false);
        JPanel activity = new JPanel(new BorderLayout(8, 0));
        activity.add(status, BorderLayout.CENTER);
        cancelExport.setVisible(false);
        cancelExport.addActionListener(event -> cancelDiagramExport());
        activity.add(UiDesign.controlGroup(4, progress, cancelExport), BorderLayout.EAST);
        JPanel foot = new JPanel(new BorderLayout());
        foot.add(activity, BorderLayout.NORTH);
        foot.add(UiLanguage.label(designer
                ? "Arrastra una columna hija a la columna referenciada. Clic derecho en columnas o líneas para gestionar relaciones. Esc cancela."
                : "Doble clic en una columna para agregarla. Arrastra para crear un JOIN; doble clic o clic derecho en su línea para modificarlo o quitarlo."), BorderLayout.SOUTH);
        add(foot, BorderLayout.SOUTH);
        add.addActionListener(e->tables.getSelectedValuesList().forEach(this::addTable));remove.addActionListener(e->{for(String name:tables.getSelectedValuesList())removeTable(name);});refresh.addActionListener(e->load());send.addActionListener(e->{if(grid.isEditing())grid.getCellEditor().stopCellEditing();generate();if(!preview.getText().isBlank())sqlConsumer.accept(preview.getText());});
        tables.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) showSelectedTables();
            }
        });
        tables.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "show-tables");
        tables.getActionMap().put("show-tables", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { showSelectedTables(); }
        });
        UiLanguage.tooltip(tables, UiLanguage.key("Doble clic o Enter para mostrar la tabla en el diagrama."));
        fields.addTableModelListener(e->generate());distinct.addActionListener(e->generate());limit.addChangeListener(e->generate());
        link.addActionListener(e->{if(!link.isSelected())cancelRelation();else status.setText(tr("Selecciona primero la columna hija y después la columna referenciada."));});
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),"cancel-relation");getActionMap().put("cancel-relation",new AbstractAction(){public void actionPerformed(ActionEvent e){cancelRelation();}});
        canvas.addMouseListener(new MouseAdapter(){
            public void mousePressed(MouseEvent e){if(designer)canvasMenu(e);else queryJoinMenu(e);}
            public void mouseReleased(MouseEvent e){if(designer)canvasMenu(e);else queryJoinMenu(e);}
            public void mouseClicked(MouseEvent e){if(!SwingUtilities.isLeftMouseButton(e))return;if(designer){if(e.getClickCount()==2){var key=relationshipAt(e.getPoint());if(key!=null)editRelationship(key);}}else{selectedJoin=queryJoinAt(e.getPoint());canvas.repaint();if(selectedJoin!=null&&e.getClickCount()==2)editQueryJoin(selectedJoin);}}
        });
        canvas.addMouseListener(new MouseAdapter(){public void mousePressed(MouseEvent e){if(!SwingUtilities.isMiddleMouseButton(e))return;canvas.requestFocusInWindow();JViewport viewport=canvasViewport();if(viewport==null)return;panStart=e.getPoint();panOrigin=viewport.getViewPosition();canvas.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));}public void mouseReleased(MouseEvent e){if(SwingUtilities.isMiddleMouseButton(e)){panStart=null;panOrigin=null;canvas.setCursor(Cursor.getDefaultCursor());}}});
        canvas.addMouseMotionListener(new MouseMotionAdapter(){public void mouseDragged(MouseEvent e){if(panStart==null||panOrigin==null)return;JViewport viewport=canvasViewport();if(viewport==null)return;int x=Math.max(0,Math.min(canvas.getWidth()-viewport.getWidth(),panOrigin.x-(e.getX()-panStart.x)));int y=Math.max(0,Math.min(canvas.getHeight()-viewport.getHeight(),panOrigin.y-(e.getY()-panStart.y)));viewport.setViewPosition(new Point(x,y));}});
        load();
    }
    private JPanel imageActions() {
        exportImage.setIcon(IconFactory.of(IconFactory.Kind.EXPORT, 16));
        exportImage.addActionListener(e -> exportDiagramImage("PNG"));
        exportFormats.setName("diagramExportFormats");
        exportFormats.getAccessibleContext().setAccessibleName(tr("Opciones de exportación de imagen"));
        UiLanguage.tooltip(exportFormats, UiLanguage.key("Opciones de exportación de imagen"));
        JPopupMenu menu = new JPopupMenu();
        for (String format : List.of("JPG", "PDF")) {
            menu.add(menuItem("Exportar " + format, () -> exportDiagramImage(format)));
        }
        menu.addSeparator();
        menu.add(menuItem("Exportar vista visible como PNG…", () -> exportDiagramImage("PNG", true)));
        exportFormats.setComponentPopupMenu(menu);
        exportFormats.addActionListener(e -> menu.show(exportFormats,
                Math.min(0, exportFormats.getWidth() - menu.getPreferredSize().width), exportFormats.getHeight()));
        JPanel actions = new JPanel(new BorderLayout(2, 0));
        actions.add(exportImage, BorderLayout.CENTER);
        actions.add(exportFormats, BorderLayout.LINE_END);
        return actions;
    }
    private JPanel layoutHistoryControls() {
        int shortcut = GraphicsEnvironment.isHeadless() ? InputEvent.CTRL_DOWN_MASK
                : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        InputMap keys = getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcut), "undo-diagram-layout");
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK), "redo-diagram-layout");
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, shortcut), "redo-diagram-layout");
        getActionMap().put("undo-diagram-layout", undoLayout);
        getActionMap().put("redo-diagram-layout", redoLayout);
        layoutHistory.setLimit(100);
        updateLayoutHistoryActions();

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 2, 0));
        actions.add(layoutHistoryButton(undoLayout, "Deshacer diseño", IconFactory.Kind.UNDO));
        actions.add(layoutHistoryButton(redoLayout, "Rehacer diseño", IconFactory.Kind.REDO));
        return actions;
    }

    private static JButton layoutHistoryButton(Action action, String label, IconFactory.Kind icon) {
        JButton button = new JButton(action);
        button.setHideActionText(true);
        button.setIcon(IconFactory.of(icon, 16));
        button.getAccessibleContext().setAccessibleName(tr(label));
        UiLanguage.tooltip(button, UiLanguage.key(label));
        return button;
    }

    private Action historyAction(String label, boolean redo) {
        return new AbstractAction(tr(label)) {
            @Override public void actionPerformed(ActionEvent event) {
                if (!isEnabled()) return;
                if (redo) layoutHistory.redo(); else layoutHistory.undo();
                growCanvas();
                updateLayoutHistoryActions();
            }
        };
    }

    private void rememberCardLayout(Card card, CardLayout before) {
        if (!designer || cards.get(card.name) != card) return;
        CardLayout after = card.captureLayout();
        if (before.equals(after)) return;
        layoutHistory.addEdit(new AbstractUndoableEdit() {
            @Override public void undo() { super.undo(); card.applyLayout(before); }
            @Override public void redo() { super.redo(); card.applyLayout(after); }
        });
        updateLayoutHistoryActions();
    }

    private void updateLayoutHistoryActions() {
        undoLayout.setEnabled(layoutHistory.canUndo());
        redoLayout.setEnabled(layoutHistory.canRedo());
    }

    private void resetLayoutHistory() {
        layoutHistory.discardAllEdits();
        updateLayoutHistoryActions();
    }
    private static JButton button(String text){return UiLanguage.text(new JButton(tr(text)),UiLanguage.key(text));}
    private SchemaItem item(String name) {
        if (diagramSchema != null) return new SchemaItem(SchemaItem.Kind.TABLE, database, diagramSchema, name, "");
        boolean catalog = SchemaMetadataReader.catalogNamespace(session.profile().type());
        return new SchemaItem(SchemaItem.Kind.TABLE, catalog ? database : metadataCatalog, catalog ? null : database, name, "");
    }

    private String targetLabel() {
        return diagramSchema == null ? database : database + "." + diagramSchema;
    }
    private void refreshNames(){String text=filter.getText().toLowerCase(Locale.ROOT);names.clear();metadata.keySet().stream().filter(n->n.toLowerCase(Locale.ROOT).contains(text)).forEach(names::addElement);}
    private void load(){
        if(!LicenseGate.ensure(this))return;
        stopDiagramGeneration();
        cancelRelationshipRead();
        if (metadataWorker != null) metadataWorker.cancel(false);
        status.setText(tr("Leyendo objetos…"));progress.setIndeterminate(true);progress.setVisible(true);
        metadataWorker=new SwingWorker<SchemaMetadataReader.SchemaDef,Void>(){
            private String catalog;

            @Override protected SchemaMetadataReader.SchemaDef doInBackground() throws Exception {
                var connection = session.connection();
                quote = connection.getMetaData().getIdentifierQuoteString();
                if (session.profile().type() == DatabaseType.POSTGRESQL) catalog = connection.getCatalog();
                return diagramSchema == null ? SchemaMetadataReader.read(session, database)
                        : SchemaMetadataReader.readSqlServerSchema(session, database, diagramSchema);
            }
            protected void done(){if(disposed||metadataWorker!=this)return;try{
                Map<String,SchemaMetadataReader.DbObject> refreshed=new LinkedHashMap<>();get().objects().values().stream().filter(o->o.type().equals("TABLE")).forEach(o->refreshed.put(o.name(),o));metadataCatalog=catalog;metadata.clear();metadata.putAll(refreshed);refreshNames();
                for(String name:new ArrayList<>(cards.keySet()))if(!metadata.containsKey(name))removeTable(name);
                for(Card card:new ArrayList<>(cards.values())){SchemaMetadataReader.DbObject object=metadata.get(card.name);if(object!=null)card.refreshColumns(object);}
                joins.removeIf(join->!joinStillValid(join));selectedJoin=joins.contains(selectedJoin)?selectedJoin:null;pruneFields();cancelRelation();
                if(designer)foreignKeys.values().removeIf(key->!metadata.containsKey(key.table()));
                String created=pendingCreatedTable;pendingCreatedTable=null;if(created!=null&&metadata.containsKey(created)){addTable(created);tables.setSelectedValue(created,true);status.setText(tr("Tabla %s creada y agregada al diagrama.",created));}else status.setText(tr("%s tablas disponibles",names.size()));growCanvas();progress.setVisible(false);if(designer&&created==null)loadForeignKeys();
                if(pendingFullDiagram){pendingFullDiagram=false;SwingUtilities.invokeLater(VisualDatabasePanel.this::generateErDiagram);}
            }catch(Exception error){if(!disposed){progress.setVisible(false);status.setText(error.getCause()==null?error.getMessage():error.getCause().getMessage());}}finally{if(metadataWorker==this)metadataWorker=null;}}
        };
        metadataWorker.execute();
    }
    void disposePanel(){if(disposed)return;disposed=true;exportCancelled.set(true);pendingFullDiagram=false;if(generationTimer!=null){generationTimer.stop();generationTimer=null;}relationshipLoadGeneration++;if(metadataWorker!=null)metadataWorker.cancel(true);if(relationshipWorker!=null)relationshipWorker.cancel(true);metadataWorker=null;relationshipWorker=null;foreignKeys.clear();joins.clear();resetLayoutHistory();cards.clear();canvas.removeAll();canvas.revalidate();canvas.repaint();}
    private boolean joinStillValid(VisualQuery.Join join){Card left=byAlias(join.left()),right=byAlias(join.right());return left!=null&&right!=null&&left.hasColumn(join.leftColumn())&&right.hasColumn(join.rightColumn());}
    private void pruneFields(){for(int i=fields.getRowCount()-1;i>=0;i--){Card card=byAlias(value(i,1));if(card==null||!card.hasColumn(value(i,2)))fields.removeRow(i);}}
    private void showSelectedTables() {
        List<String> selected = tables.getSelectedValuesList();
        if (selected.size() == 1) showCard(selected.get(0), null);
        else selected.forEach(this::addTable);
    }

    private void showCard(String table, String column) {
        addTable(table);
        Card card = cards.get(table);
        if (card == null) return;
        growCanvas();
        SwingUtilities.invokeLater(() -> {
            if (disposed || cards.get(table) != card) return;
            JViewport viewport = canvasViewport();
            if (viewport == null) return;
            Rectangle bounds = card.getBounds();
            Dimension extent = viewport.getExtentSize();
            Dimension view = viewport.getViewSize();
            int x = clamp(bounds.x + (bounds.width - extent.width) / 2, 0, Math.max(0, view.width - extent.width));
            int y = clamp(bounds.y + (bounds.height - extent.height) / 2, 0, Math.max(0, view.height - extent.height));
            viewport.setViewPosition(new Point(x, y));
            if (column != null && card.hasColumn(column)) {
                card.columns.setSelectedValue(column, true);
                card.columns.requestFocusInWindow();
            }
        });
    }

    private void addTable(String name){
        if(cards.containsKey(name)||!metadata.containsKey(name))return;String alias=designer?name:SqlTableAliases.next(name,cards.values().stream().map(c->c.alias).toList());Card card=new Card(metadata.get(name),alias);cards.put(name,card);canvas.add(card);int index=cards.size()-1;card.setBounds(40+(index%4)*300,35+(index/4)*300,255,Math.min(320,78+card.columns.getModel().getSize()*25));canvas.revalidate();canvas.repaint();if(designer&&generationTimer==null)loadForeignKeys();generate();
    }
    private void removeTable(String name){Card removed=cards.remove(name);if(removed==null)return;resetLayoutHistory();canvas.remove(removed);foreignKeys.values().removeIf(k->k.table().equals(name));joins.removeIf(j->j.left().equals(removed.alias)||j.right().equals(removed.alias)||designer&&(j.left().equals(name)||j.right().equals(name)));for(int i=fields.getRowCount()-1;i>=0;i--)if(fields.getValueAt(i,1).equals(removed.alias))fields.removeRow(i);if(Objects.equals(pendingAlias,removed.alias)||dragCard==removed)cancelRelation();canvas.repaint();generate();}
    private void chooseColumn(Card card,String column){
        if(link.isSelected()){
            if(pendingAlias==null){pendingAlias=card.alias;pendingColumn=column;card.columns.repaint();status.setText(tr("Selecciona la columna referenciada o usa el menú de la otra columna."));}
            else if(!pendingAlias.equals(card.alias)||designer&&!pendingColumn.equals(column)){
                Card left=cards.values().stream().filter(c->c.alias.equals(pendingAlias)).findFirst().orElseThrow();int leftIndex=new ArrayList<>(cards.values()).indexOf(left),rightIndex=new ArrayList<>(cards.values()).indexOf(card);
                if(designer){String local=pendingColumn;cancelRelation();showRelationship(left.name,local,card.name,column,null);}
                else{String type=joinType.getSelectedItem().toString();joins.add(leftIndex<rightIndex?new VisualQuery.Join(left.alias,pendingColumn,card.alias,column,type):new VisualQuery.Join(card.alias,column,left.alias,pendingColumn,type.equals("LEFT")?"RIGHT":type.equals("RIGHT")?"LEFT":type));}pendingAlias=null;pendingColumn=null;link.setSelected(false);canvas.repaint();generate();
            }
        }else if(!designer)fields.addRow(new Object[]{true,card.alias,column,"","","",""});
    }
    private void generate(){if(designer)return;try{
        List<VisualQuery.Table> from=cards.values().stream().map(c->new VisualQuery.Table(c.name,c.alias)).toList();List<VisualQuery.Field> selected=new ArrayList<>();for(int i=0;i<fields.getRowCount();i++)selected.add(new VisualQuery.Field(value(i,1),value(i,2),Boolean.TRUE.equals(fields.getValueAt(i,0)),value(i,3),value(i,4),value(i,5),value(i,6)));
        preview.restoreText(VisualQuery.select(session.profile().type(),quote,database,diagramSchema,from,joins,selected,distinct.isSelected(),((Number)limit.getValue()).intValue()));status.setText(tr("SQL listo para revisar. No se ha ejecutado."));
    }catch(Exception error){preview.restoreText("");status.setText(error.getMessage());}}
    private String value(int row,int col){return Objects.toString(fields.getValueAt(row,col),"").trim();}
    private void loadForeignKeys(){
        if(!designer)return;
        int generation=++relationshipLoadGeneration;
        cancelRelationshipRead();
        List<String> snapshot = List.copyOf(cards.keySet());
        int total = snapshot.size();
        if(total==0){foreignKeys.clear();joins.clear();progress.setVisible(false);canvas.repaint();return;}
        progress.setIndeterminate(true);progress.setVisible(true);status.setText(tr("Leyendo relaciones: 0/")+total+tr(" tablas…"));
        relationshipWorker=new SwingWorker<List<ForeignKeyDefinition>,Integer>(){
            protected List<ForeignKeyDefinition> doInBackground()throws Exception{
                List<ForeignKeyDefinition> all;
                synchronized(session.connection()){
                    if(isCancelled())return List.of();
                    all = diagramSchema == null ? ForeignKeyDefinition.readAll(session.connection(), session.profile().type(), database, snapshot)
                            : SqlServerDiagramCatalog.readForeignKeys(session.connection(), database, diagramSchema, snapshot);
                }
                publish(total);
                return all;
            }
            protected void process(List<Integer> progressValues){if(relationshipWorker!=this||generation!=relationshipLoadGeneration||progressValues.isEmpty())return;int current=progressValues.get(progressValues.size()-1);progress.setIndeterminate(false);progress.setMaximum(total);progress.setValue(Math.min(total,current));status.setText(tr("Leyendo relaciones: ")+current+"/"+total+tr(" tablas…"));}
            @Override protected void done() {
                try {
                    if (disposed || relationshipWorker != this || generation != relationshipLoadGeneration) return;
                    List<ForeignKeyDefinition> read = get();
                    foreignKeys.clear();
                    joins.clear();
                    for (var key : read) {
                        if (!cards.containsKey(key.table())) continue;
                        boolean parentVisible = cards.containsKey(key.parentTable());
                        if (parentVisible || canFollowReferences()) foreignKeys.put(key.key(), key);
                        if (!parentVisible || !inDiagramSchema(key)) continue;
                        for (var pair : key.columns()) {
                            joins.add(new VisualQuery.Join(key.table(), pair.local(), key.parentTable(), pair.referenced(), "FK"));
                        }
                    }
                    canvas.repaint();
                    status.setText(tr("Relaciones cargadas: ") + read.size());
                } catch (Exception error) {
                    if (!disposed && generation == relationshipLoadGeneration) {
                        status.setText(tr("No se pudieron leer algunas relaciones."));
                    }
                } finally {
                    if (relationshipWorker == this) {
                        relationshipWorker = null;
                        progress.setVisible(false);
                    }
                }
            }
        };
        relationshipWorker.execute();
    }
    private void cancelRelationshipRead() {
        var previous = relationshipWorker;
        relationshipWorker = null;
        if (previous != null) previous.cancel(false);
    }
    private Card byAlias(String alias){return designer?cards.get(alias):cards.values().stream().filter(c->c.alias.equals(alias)).findFirst().orElse(null);}
    private void paintGrid(Graphics2D g){if(!graphPaper.isSelected())return;Rectangle clip=g.getClipBounds();if(clip==null)clip=new Rectangle(0,0,canvas.getWidth(),canvas.getHeight());for(int x=Math.max(0,clip.x/10*10);x<clip.x+clip.width;x+=10){g.setColor(x%50==0?ThemeManager.color(0xD8E1EB,0x3A4653):ThemeManager.color(0xEAF0F5,0x2E3844));g.drawLine(x,clip.y,x,clip.y+clip.height);}for(int y=Math.max(0,clip.y/10*10);y<clip.y+clip.height;y+=10){g.setColor(y%50==0?ThemeManager.color(0xD8E1EB,0x3A4653):ThemeManager.color(0xEAF0F5,0x2E3844));g.drawLine(clip.x,y,clip.x+clip.width,y);}}
    private void paintLinks(Graphics2D g){
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);g.setStroke(new BasicStroke(2));g.setColor(ThemeManager.color(0x2563EB,0x82AAFF));
        if(designer){for(var key:foreignKeys.values())for(var pair:key.columns()){
            List<Point> path=relationshipPath(key,pair);if(path.isEmpty())continue;
            for(int i=1;i<path.size();i++)g.drawLine(path.get(i-1).x,path.get(i-1).y,path.get(i).x,path.get(i).y);
            Point end=path.get(3),before=path.get(2);int direction=before.x<=end.x?1:-1;g.drawLine(end.x,end.y,end.x-7*direction,end.y-5);g.drawLine(end.x,end.y,end.x-7*direction,end.y+5);
            if(pair==key.columns().get(0))g.drawString("FK",path.get(1).x-7,Math.min(path.get(0).y,path.get(3).y)-9);
        }}else for(var join:joins){List<Point> path=queryJoinPath(join);if(path.isEmpty())continue;boolean selected=Objects.equals(join,selectedJoin);g.setColor(selected?ThemeManager.color(0xD97706,0xFBBF24):ThemeManager.color(0x2563EB,0x82AAFF));g.setStroke(new BasicStroke(selected?3f:2f));for(int i=1;i<path.size();i++)g.drawLine(path.get(i-1).x,path.get(i-1).y,path.get(i).x,path.get(i).y);Point label=path.get(1);FontMetrics metrics=g.getFontMetrics();int labelX=label.x-metrics.stringWidth(join.type())/2,labelY=Math.min(path.get(0).y,path.get(3).y)-6;g.drawString(join.type(),labelX,labelY);}
        if(dragCard!=null&&dragPoint!=null){Point start=dragCard.anchor(dragColumn);g.setStroke(new BasicStroke(2,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,1,new float[]{6,5},0));g.setColor(dropTarget==null?ThemeManager.color(0x64748B,0xCBD5E1):ThemeManager.color(0x059669,0x34D399));g.drawLine(start.x,start.y,dragPoint.x,dragPoint.y);}
    }
    private List<Point> queryJoinPath(VisualQuery.Join join){
        Card left=byAlias(join.left()),right=byAlias(join.right());if(left==null||right==null)return List.of();boolean exitsRight=left.getX()+left.getWidth()/2<=right.getX()+right.getWidth()/2;Point from=left.anchor(join.leftColumn(),exitsRight),to=right.anchor(join.rightColumn(),!exitsRight);List<VisualQuery.Join> group=joins.stream().filter(candidate->sameJoinPair(candidate,join)).toList();int index=Math.max(0,group.indexOf(join));int offset=(int)Math.round((index-(group.size()-1)/2.0)*12);int bend=(from.x+to.x)/2+offset;return List.of(from,new Point(bend,from.y),new Point(bend,to.y),to);
    }
    private VisualQuery.Join queryJoinAt(Point point){List<VisualQuery.Join> reversed=new ArrayList<>(joins);Collections.reverse(reversed);for(VisualQuery.Join join:reversed){List<Point> path=queryJoinPath(join);for(int i=1;i<path.size();i++)if(Line2D.ptSegDist(path.get(i-1).x,path.get(i-1).y,path.get(i).x,path.get(i).y,point.x,point.y)<=8)return join;}return null;}
    private static boolean sameJoinPair(VisualQuery.Join a,VisualQuery.Join b){return a.left().equals(b.left())&&a.right().equals(b.right());}
    private void queryJoinMenu(MouseEvent e){
        if(!e.isPopupTrigger())return;VisualQuery.Join join=queryJoinAt(e.getPoint());JPopupMenu menu=new JPopupMenu();
        if(join!=null){selectedJoin=join;canvas.repaint();JMenuItem heading=new JMenuItem(join.left()+"."+join.leftColumn()+"  →  "+join.right()+"."+join.rightColumn());heading.setEnabled(false);menu.add(heading);menu.add(menuItem("Modificar JOIN…",()->editQueryJoin(join)));JMenu types=UiLanguage.text(new JMenu(tr("Tipo de JOIN")),UiLanguage.key("Tipo de JOIN"));for(String type:VisualQuery.joinTypes(session.profile().type())){JRadioButtonMenuItem option=new JRadioButtonMenuItem(type,type.equals(join.type()));option.addActionListener(x->changeJoinType(join,type));types.add(option);}menu.add(types);menu.add(menuItem("Eliminar condición del JOIN",()->removeJoinCondition(join)));menu.add(menuItem("Eliminar JOIN entre tablas",()->removeJoinGroup(join)));menu.addSeparator();}
        menu.add(menuItem("Agregar tabla",()->tables.getSelectedValuesList().forEach(this::addTable)));menu.add(menuItem("Actualizar",this::load));menu.add(menuItem("Cancelar relación",this::cancelRelation));menu.show(canvas,e.getX(),e.getY());
    }
    private void editQueryJoin(VisualQuery.Join join){
        Card left=byAlias(join.left()),right=byAlias(join.right());if(left==null||right==null)return;JComboBox<String> leftColumn=new JComboBox<>(left.columnNames()),rightColumn=new JComboBox<>(right.columnNames()),type=new JComboBox<>(VisualQuery.joinTypes(session.profile().type()).toArray(String[]::new));leftColumn.setSelectedItem(join.leftColumn());rightColumn.setSelectedItem(join.rightColumn());type.setSelectedItem(join.type());JPanel form=new JPanel(new GridLayout(0,2,8,8));form.setBorder(new EmptyBorder(10,10,10,10));form.add(new JLabel(left.name+" ["+left.alias+"]"));form.add(leftColumn);form.add(new JLabel(right.name+" ["+right.alias+"]"));form.add(rightColumn);form.add(UiLanguage.label("Tipo de JOIN"));form.add(type);int answer=JOptionPane.showConfirmDialog(DialogPosition.owner(this),form,tr("Modificar JOIN"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE);if(answer!=JOptionPane.OK_OPTION)return;int index=joins.indexOf(join);if(index<0)return;VisualQuery.Join replacement=new VisualQuery.Join(join.left(),Objects.toString(leftColumn.getSelectedItem()),join.right(),Objects.toString(rightColumn.getSelectedItem()),Objects.toString(type.getSelectedItem()));joins.set(index,replacement);changeJoinType(replacement,replacement.type());selectedJoin=replacement;canvas.repaint();generate();
    }
    private void changeJoinType(VisualQuery.Join join,String type){for(int i=0;i<joins.size();i++){VisualQuery.Join current=joins.get(i);if(sameJoinPair(current,join))joins.set(i,new VisualQuery.Join(current.left(),current.leftColumn(),current.right(),current.rightColumn(),type));}selectedJoin=joins.stream().filter(candidate->candidate.leftColumn().equals(join.leftColumn())&&candidate.rightColumn().equals(join.rightColumn())&&sameJoinPair(candidate,join)).findFirst().orElse(null);canvas.repaint();generate();}
    private void removeJoinCondition(VisualQuery.Join join){joins.remove(join);selectedJoin=null;canvas.repaint();generate();status.setText(tr("Condición del JOIN eliminada. Las tablas permanecen en el lienzo."));}
    private void removeJoinGroup(VisualQuery.Join join){joins.removeIf(candidate->sameJoinPair(candidate,join));selectedJoin=null;canvas.repaint();generate();status.setText(tr("JOIN eliminado. Las tablas permanecen en el lienzo."));}
    private List<Point> relationshipPath(ForeignKeyDefinition key,ForeignKeyDefinition.ColumnPair pair){
        Card child=cards.get(key.table()),parent=cards.get(key.parentTable());
        if(child==null||parent==null||!inDiagramSchema(key))return List.of();
        boolean right=child==parent||child.getX()+child.getWidth()/2<=parent.getX()+parent.getWidth()/2;
        Point from=child.anchor(pair.local(),right),to=parent.anchor(pair.referenced(),child==parent||!right);
        int bend=child==parent?Math.max(from.x,to.x)+45:(from.x+to.x)/2;
        return List.of(from,new Point(bend,from.y),new Point(bend,to.y),to);
    }
    private ForeignKeyDefinition relationshipAt(Point point){
        List<ForeignKeyDefinition> reversed=new ArrayList<>(foreignKeys.values());Collections.reverse(reversed);
        for(var key:reversed)for(var pair:key.columns()){
            List<Point> path=relationshipPath(key,pair);
            for(int i=1;i<path.size();i++)if(Line2D.ptSegDist(path.get(i-1).x,path.get(i-1).y,path.get(i).x,path.get(i).y,point.x,point.y)<=7)return key;
        }return null;
    }
    private void cancelRelation(){pendingAlias=null;pendingColumn=null;link.setSelected(false);dragCard=null;dragColumn=null;dragPoint=null;dropTarget=null;canvas.setCursor(Cursor.getDefaultCursor());cards.values().forEach(c->{c.columns.setCursor(Cursor.getDefaultCursor());c.columns.repaint();});canvas.repaint();}
    private ColumnHit columnAt(Point point){
        for(Card card:cards.values()){
            Point local=SwingUtilities.convertPoint(canvas,point,card.columns);int row=card.columns.locationToIndex(local);
            if(row>=0&&card.columns.getVisibleRect().contains(local)&&card.columns.getCellBounds(row,row).contains(local))return new ColumnHit(card,card.columns.getModel().getElementAt(row));
        }return null;
    }
    private JMenuItem menuItem(String key,Runnable action){JMenuItem item=UiLanguage.text(new JMenuItem(tr(key)),UiLanguage.key(key));item.addActionListener(e->action.run());return item;}
    private void canvasMenu(MouseEvent e){
        if(!e.isPopupTrigger())return;ForeignKeyDefinition key=relationshipAt(e.getPoint());JPopupMenu menu=new JPopupMenu();
        if (key != null) {
            menu.add(new JMenuItem(Objects.toString(key.name(), "FK"))).setEnabled(false);
            if (canFollowReferences()) {
                menu.add(foreignKeyDestination(key, null));
                menu.add(menuItem("Mostrar tabla hija", () -> showCard(key.table(), key.columns().get(0).local())));
                menu.addSeparator();
            }
            menu.add(menuItem("Modificar relación…", () -> editRelationship(key)));
            menu.add(menuItem("Eliminar relación…", () -> deleteRelationship(key)));
            menu.addSeparator();
        }
        menu.add(menuItem("Agregar tabla",()->tables.getSelectedValuesList().forEach(this::addTable)));menu.add(menuItem("Nueva tabla…",this::createTable));menu.add(menuItem("Actualizar",this::load));menu.addSeparator();menu.add(menuItem("Centrar diagrama",this::centerDiagram));menu.add(menuItem("Ir al inicio",this::homeDiagram));menu.add(menuItem("Cancelar relación",this::cancelRelation));menu.show(canvas,e.getX(),e.getY());
    }
    private boolean canFollowReferences() {
        // SQL Server's diagram catalog currently retains database identity without the parent schema.
        return diagramSchema != null || session.profile().type() != DatabaseType.SQLSERVER;
    }

    private boolean inDiagramSchema(ForeignKeyDefinition key) {
        return key.parentDatabase() == null || Objects.toString(diagramSchema, database).equals(key.parentDatabase());
    }

    private JMenuItem foreignKeyDestination(ForeignKeyDefinition key, String localColumn) {
        String parentColumn = key.columns().stream().filter(pair -> pair.local().equals(localColumn))
                .map(ForeignKeyDefinition.ColumnPair::referenced).findFirst().orElse(key.columns().get(0).referenced());
        if (inDiagramSchema(key) && metadata.containsKey(key.parentTable())) {
            return menuItem("Mostrar tabla referenciada", () -> showCard(key.parentTable(), parentColumn));
        }
        boolean usesCatalog = SchemaMetadataReader.catalogNamespace(session.profile().type());
        SchemaItem parent = diagramSchema != null ? new SchemaItem(SchemaItem.Kind.TABLE, database, key.parentDatabase(), key.parentTable(), "")
                : new SchemaItem(SchemaItem.Kind.TABLE, usesCatalog ? key.parentDatabase() : metadataCatalog,
                usesCatalog ? null : key.parentDatabase(), key.parentTable(), "");
        return menuItem("Abrir estructura de la tabla referenciada", () -> structureConsumer.accept(parent));
    }

    private void editRelationship(ForeignKeyDefinition key){
        if(diagramSchema == null && session.profile().type() != DatabaseType.POSTGRESQL
                && !supportsCatalogRelationships()
                && (!inDiagramSchema(key)||!metadata.containsKey(key.parentTable()))){structureConsumer.accept(item(key.table()));return;}
        var pair=key.columns().get(0);showRelationship(key.table(),pair.local(),key.parentTable(),pair.referenced(),key);
    }
    private void showRelationship(String child, String local, String parent, String referenced, ForeignKeyDefinition previous) {
        cancelRelation();
        DatabaseType type = session.profile().type();
        String referenceCatalog = diagramSchema != null ? database
                : type == DatabaseType.POSTGRESQL ? metadataCatalog : null;
        var editor = new ForeignKeyEditor(Objects.toString(diagramSchema, database), child, local, parent, referenced, metadata, previous, type, quote,
                referenceCatalog == null && !supportsCatalogRelationships() ? null : session, referenceCatalog);
        showRelationshipDialog(editor, previous == null ? "Nueva clave foránea" : "Modificar relación", () -> {
            editor.stopEditing();
            ForeignKeyDefinition next = editor.definition();
            String identifierQuote = quote;
            if (previous == null) {
                String sql = next.createSql(type, identifierQuote);
                if (type == DatabaseType.SQLSERVER && diagramSchema != null) {
                    return new DdlChange(sql, () -> reviewedRelationship(
                            SqlServerForeignKeyReview.prepareCreation(session, database, next)));
                }
                if (type == DatabaseType.POSTGRESQL) {
                    return new DdlChange(sql, () -> reviewedRelationship(
                            PostgresForeignKeyReview.prepareCreation(session, next, identifierQuote)));
                }
                return new DdlChange(sql, () -> applyRelationship(sql));
            }

            String sql = type == DatabaseType.SQLSERVER && diagramSchema != null
                    ? SqlServerForeignKeyReview.script(previous, next, database)
                    : next.replaceSql(previous, type, identifierQuote);
            if (type == DatabaseType.SQLSERVER && diagramSchema != null) {
                return new DdlChange(sql, () -> reviewedRelationship(
                        SqlServerForeignKeyReview.prepare(session, database, previous, next)));
            }
            if (type != DatabaseType.POSTGRESQL) {
                return new DdlChange(sql, () -> ForeignKeyDefinition.replace(session, previous, next, identifierQuote));
            }
            String script = ForeignKeyDefinition.postgresReplacementScript(previous, next, referenceCatalog, identifierQuote);
            return new DdlChange(script, () -> {
                var review = ForeignKeyDefinition.reviewPostgresReplacement(session, previous, next, identifierQuote);
                return new ReviewedDdl(review.sql(), review.account(), review::execute);
            });
        }, child);
    }

    private boolean supportsCatalogRelationships() {
        DatabaseType type=session.profile().type();
        return type==DatabaseType.MYSQL||type==DatabaseType.MARIADB;
    }

    private void deleteRelationship(ForeignKeyDefinition key) {
        String script = key.dropSql(session.profile().type(), quote);
        SqlEditorPane sql = new SqlEditorPane();
        sql.setEditable(false);
        sql.restoreText(script);
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(new EmptyBorder(12, 12, 12, 12));
        panel.add(new JLabel(key.table() + " → " + key.parentTable() + " · " + key.name()), BorderLayout.NORTH);
        panel.add(new JScrollPane(sql));
        panel.add(UiLanguage.label("Se eliminará únicamente la restricción de clave foránea. Las tablas y los datos se conservarán."),
                BorderLayout.SOUTH);
        panel.setPreferredSize(new Dimension(760, 300));
        showRelationshipDialog(panel, "Eliminar relación", () -> {
            if (diagramSchema != null) {
                return new DdlChange(script, () -> reviewedRelationship(
                        SqlServerForeignKeyReview.prepareRemoval(session, database, key)));
            }
            if (session.profile().type() == DatabaseType.POSTGRESQL) {
                return new DdlChange(script, () -> reviewedRelationship(
                        PostgresForeignKeyReview.prepareRemoval(session, key, quote)));
            }
            return new DdlChange(script, () -> applyRelationship(script));
        }, key.table());
    }

    private static ReviewedDdl reviewedRelationship(SqlServerForeignKeyReview review) {
        return new ReviewedDdl(review.changeSql(), review.account(), review::execute);
    }

    private static ReviewedDdl reviewedRelationship(PostgresForeignKeyReview review) {
        return new ReviewedDdl(review.sql(), review.account(), review::execute);
    }

    private void applyRelationship(String sql) throws Exception {
        if (diagramSchema != null) SqlServerDiagramCatalog.apply(session, database, sql);
        else ForeignKeyDefinition.apply(session, sql);
    }

    @FunctionalInterface
    private interface DdlAction { void run() throws Exception; }

    private record ReviewedDdl(String sql, String account, DdlAction execute) {
        ReviewedDdl(String sql, DdlAction execute) { this(sql, "", execute); }
    }

    private record DdlChange(String sql, java.util.concurrent.Callable<ReviewedDdl> prepare) {
        DdlChange(String sql, DdlAction action) {
            this(sql, () -> new ReviewedDdl(sql, action));
        }
    }

    private void showRelationshipDialog(JComponent form, String title, Supplier<DdlChange> change, String child) {
        JDialog dialog = new JDialog(DialogPosition.owner(this), tr(title), Dialog.ModalityType.APPLICATION_MODAL);
        dialog.add(form);
        if (form instanceof ForeignKeyEditor editor) {
            dialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) { editor.cancelReferenceReads(); }
            });
        }
        JButton generate = button("Abrir SQL en consulta nueva");
        JButton apply = button("Aplicar relación…");
        JButton close = button("Cerrar");
        JLabel state = new JLabel();
        JPanel footer = new JPanel(new BorderLayout(6, 6));
        footer.setBorder(new EmptyBorder(6, 12, 12, 12));
        footer.add(state);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(generate);
        buttons.add(apply);
        buttons.add(close);
        footer.add(buttons, BorderLayout.SOUTH);
        dialog.add(footer, BorderLayout.SOUTH);

        class ReviewActions {
            private boolean busy;

            void updateButtons() {
                boolean ready = !busy && !(form instanceof ForeignKeyEditor editor && editor.readingReference());
                apply.setEnabled(ready && !session.profile().readOnly());
                generate.setEnabled(ready);
            }

            void setState(boolean busy, String message) {
                this.busy = busy;
                updateButtons();
                close.setEnabled(!busy);
                dialog.setDefaultCloseOperation(busy ? WindowConstants.DO_NOTHING_ON_CLOSE : WindowConstants.DISPOSE_ON_CLOSE);
                state.setText(tr(message));
            }

            void showError(Throwable error) {
                String message = error.getMessage();
                if (error.getCause() != null && error.getCause().getMessage() != null
                        && !error.getCause().getMessage().equals(message)) {
                    message += "\n\n" + tr("Detalle del servidor:") + " " + error.getCause().getMessage();
                }
                setState(false, "Revisa el SQL antes de aplicar el cambio.");
                JOptionPane.showMessageDialog(DialogPosition.owner(dialog), message, tr(title), JOptionPane.ERROR_MESSAGE);
            }

            void confirm(ReviewedDdl reviewed) {
                String destination = session.profile().name() + " · " + targetLabel() + " · " + child;
                if (!reviewed.account().isBlank()) destination += "\n" + tr("Cuenta de ejecución:") + " " + reviewed.account();
                if (!Confirmations.ask(dialog, title, destination + "\n\n" + reviewed.sql() + "\n"
                        + tr("¿Aplicar este cambio en la base de datos?"))) {
                    setState(false, "Revisa el SQL antes de aplicar el cambio.");
                    return;
                }
                setState(true, "Aplicando cambio de estructura…");
                new SwingWorker<Void, Void>() {
                    @Override protected Void doInBackground() throws Exception {
                        reviewed.execute().run();
                        return null;
                    }
                    @Override protected void done() {
                        try {
                            get();
                            dialog.dispose();
                            if (cards.containsKey(child)) loadForeignKeys();
                            status.setText(tr("Relaciones actualizadas."));
                        } catch (Exception error) {
                            showError(error.getCause() == null ? error : error.getCause());
                        }
                    }
                }.execute();
            }

            void prepare(DdlChange selected) {
                setState(true, "Comprobando la relación actual…");
                new SwingWorker<ReviewedDdl, Void>() {
                    @Override protected ReviewedDdl doInBackground() throws Exception {
                        return selected.prepare().call();
                    }
                    @Override protected void done() {
                        try {
                            confirm(get());
                        } catch (Exception error) {
                            showError(error.getCause() == null ? error : error.getCause());
                        }
                    }
                }.execute();
            }
        }

        var actions = new ReviewActions();
        form.addPropertyChangeListener(ForeignKeyEditor.READING_REFERENCE, event -> actions.updateButtons());
        actions.setState(false, session.profile().readOnly()
                ? "La conexión es de solo lectura. Puedes generar el SQL para revisarlo."
                : "Revisa el SQL antes de aplicar el cambio.");
        generate.addActionListener(e -> {
            try {
                String script = change.get().sql();
                dialog.dispose();
                sqlConsumer.accept(script);
            } catch (Exception error) {
                JOptionPane.showMessageDialog(DialogPosition.owner(dialog), error.getMessage(), tr(title), JOptionPane.WARNING_MESSAGE);
            }
        });
        close.addActionListener(e -> dialog.dispose());
        apply.addActionListener(e -> {
            try {
                if (LicenseGate.ensure(dialog)) actions.prepare(change.get());
            } catch (Exception error) {
                actions.showError(error);
            }
        });
        dialog.pack();
        fitRelationshipDialog(dialog, form);
        dialog.setVisible(true);
    }

    private static void fitRelationshipDialog(JDialog dialog, JComponent form) {
        dialog.setLocationRelativeTo(DialogPosition.owner(dialog.getOwner()));
        GraphicsConfiguration screen = dialog.getGraphicsConfiguration();
        Rectangle bounds = screen.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(screen);
        int left = bounds.x + insets.left + 6;
        int top = bounds.y + insets.top + 6;
        int right = bounds.x + bounds.width - insets.right - 6;
        int bottom = bounds.y + bounds.height - insets.bottom - 6;
        int width = Math.min(right - left, dialog.getWidth());
        int height = Math.min(bottom - top, dialog.getHeight());
        if (width != dialog.getWidth() || height != dialog.getHeight()) {
            dialog.remove(form);
            var scroll = new JScrollPane(form);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getVerticalScrollBar().setUnitIncrement(20);
            dialog.add(scroll, BorderLayout.CENTER);
        }
        dialog.setBounds(Math.max(left, Math.min(dialog.getX(), right - width)),
                Math.max(top, Math.min(dialog.getY(), bottom - height)), width, height);
    }

    private void columnMenu(Card card,String column,Component source,int x,int y){
        tables.setSelectedValue(card.name,true);JPopupMenu menu=new JPopupMenu();
        menu.add(new JMenuItem(card.name+(column==null?"":" · "+column))).setEnabled(false);
        menu.add(menuItem("Crear clave foránea…",()->showRelationship(card.name,column,null,null,null)));
        if(column!=null){
            menu.add(menuItem("Usar como columna hija",()->{cancelRelation();pendingAlias=card.alias;pendingColumn=column;link.setSelected(true);card.columns.repaint();status.setText(tr("Selecciona la columna referenciada o usa el menú de la otra columna."));}));
            JMenuItem target=menuItem("Referenciar esta columna",()->{Card child=byAlias(pendingAlias);String local=pendingColumn;if(child!=null)showRelationship(child.name,local,card.name,column,null);});target.setEnabled(pendingAlias!=null&&(!pendingAlias.equals(card.alias)||!Objects.equals(pendingColumn,column)));menu.add(target);
        }
        JMenu relations=UiLanguage.text(new JMenu(tr("Relaciones de esta tabla")),UiLanguage.key("Relaciones de esta tabla"));
        for (var key : foreignKeys.values()) {
            boolean child = key.table().equals(card.name);
            boolean parent = inDiagramSchema(key) && key.parentTable().equals(card.name);
            if (!child && !parent) continue;
            String destination = inDiagramSchema(key) ? key.parentTable() : key.parentDatabase() + "." + key.parentTable();
            JMenu entry = new JMenu(Objects.toString(key.name(), "FK") + " · " + key.table() + " → " + destination);
            if (canFollowReferences()) {
                if (child) entry.add(foreignKeyDestination(key, column));
                if (parent) {
                    String target = key.columns().stream().filter(pair -> pair.referenced().equals(column))
                            .map(ForeignKeyDefinition.ColumnPair::local).findFirst().orElse(key.columns().get(0).local());
                    entry.add(menuItem("Mostrar tabla hija", () -> showCard(key.table(), target)));
                }
                entry.addSeparator();
            }
            entry.add(menuItem("Modificar relación…", () -> editRelationship(key)));
            entry.add(menuItem("Eliminar relación…", () -> deleteRelationship(key)));
            relations.add(entry);
        }
        relations.setEnabled(relations.getItemCount()>0);menu.add(relations);menu.addSeparator();menu.add(colorMenu(card));menu.add(menuItem("Editar estructura…",()->structureConsumer.accept(item(card.name))));menu.add(menuItem("Quitar tabla del diagrama",()->removeTable(card.name)));menu.add(menuItem("Cancelar relación",this::cancelRelation));UiDesign.enhance(menu);menu.show(source,x,y);
    }
    private JMenu colorMenu(Card card){JMenu colors=UiLanguage.text(new JMenu(),UiLanguage.key("Color de la tabla"));String[] names={"Azul","Verde","Naranja","Violeta","Rosa","Turquesa"};for(int i=0;i<PALETTE.length;i++){Color color=new Color(PALETTE[i]);JMenuItem option=menuItem(names[i],()->card.changeTint(color));option.setIcon(new javax.swing.Icon(){public int getIconWidth(){return 16;}public int getIconHeight(){return 16;}public void paintIcon(Component c,Graphics g,int x,int y){g.setColor(color);g.fillRoundRect(x+1,y+1,14,14,5,5);}});colors.add(option);}colors.addSeparator();colors.add(menuItem("Personalizar color…",()->{Color selected=JColorChooser.showDialog(DialogPosition.owner(this),tr("Color de la tabla"),card.tint);if(selected!=null)card.changeTint(selected);}));return colors;}
    private void joinColumns(Card left,String local,Card right,String referenced){if(left==right)return;pendingAlias=left.alias;pendingColumn=local;link.setSelected(true);chooseColumn(right,referenced);}
    private static final int[] PALETTE={0x2563EB,0x16856B,0xD38A24,0x8055C5,0xC14F85,0x138FA8};
    private void openStructure(){String name=tables.getSelectedValue();if(name==null&&!cards.isEmpty())name=cards.keySet().iterator().next();if(name!=null)structureConsumer.accept(item(name));}
    void createTable(){new NewTableDialog(SwingUtilities.getWindowAncestor(this)).setVisible(true);}
    private final class NewTableDialog extends CenteredDialog {
        private static final int NAME=0,TYPE=1,PRIMARY=2,NULLABLE=3,AUTO=4,UNSIGNED=5,DEFAULT=6,COLLATION=7,ZEROFILL=8,BINARY=9,UPDATE=10,CHARSET=11,COMMENT=12,GENERATED=13,EXPRESSION=14,INVISIBLE=15,VALUES=16;
        private final CreateTableDefinition.Features features=CreateTableDefinition.features(session.profile().type());
        private final JTextField tableName=new JTextField("nueva_tabla"),charset=new JTextField(),comment=new JTextField(),expression=new JTextField();
        private final JComboBox<String> defaultValue=new JComboBox<>(new String[]{"","NULL","0","1","''","CURRENT_TIMESTAMP","CURRENT_TIMESTAMP(6)","CURRENT_DATE","UUID()"});
        private final JCheckBox primary=new JCheckBox("PRIMARY KEY"),notNull=new JCheckBox("NOT NULL"),autoIncrement=new JCheckBox(tr("Auto incremento")),unsigned=new JCheckBox("UNSIGNED"),zerofill=new JCheckBox("ZEROFILL"),binary=new JCheckBox(tr("Binario")),updateTimestamp=new JCheckBox("ON UPDATE CURRENT_TIMESTAMP"),invisible=new JCheckBox(tr("Invisible"));
        private final JComboBox<String> collation=new JComboBox<>(new String[]{""}),generated=new JComboBox<>(new String[]{"","VIRTUAL","STORED"});
        private final JLabel state=new JLabel(" ");private final JButton create=button("Crear tabla"),cancel=button("Cancelar"),add=button("Agregar columna"),remove=button("Quitar columna"),enumValues=button("Editar valores ENUM/SET…");
        private final SqlEditorPane sqlPreview=new SqlEditorPane();private boolean loadingProperties,busy;
        private final DefaultTableModel columns=new DefaultTableModel(new Object[]{tr("Nombre"),tr("Tipo SQL"),"PRIMARY KEY",tr("Permitir NULL"),tr("Auto incremento"),"UNSIGNED",tr("Predeterminado"),"Collation","ZEROFILL",tr("Binario"),"ON UPDATE","Charset",tr("Comentario"),tr("Generada"),tr("Expresión"),tr("Invisible"),tr("Valores")},0){
            public Class<?> getColumnClass(int c){return Set.of(PRIMARY,NULLABLE,AUTO,UNSIGNED,ZEROFILL,BINARY,UPDATE,INVISIBLE).contains(c)?Boolean.class:String.class;}
            public boolean isCellEditable(int row,int col){return !busy&&(col!=AUTO||features.autoIncrement())&&(col!=UNSIGNED||features.unsigned())&&(col!=COLLATION||features.collation());}
        };
        private final JTable columnGrid=new JTable(columns);
        NewTableDialog(Window owner){
            super(owner,tr("Nueva tabla"),ModalityType.APPLICATION_MODAL);setDefaultCloseOperation(DISPOSE_ON_CLOSE);setLayout(new BorderLayout(8,8));((JComponent)getContentPane()).setBorder(new EmptyBorder(10,10,10,10));
            defaultValue.setEditable(true);defaultValue.setModel(new DefaultComboBoxModel<>(defaultChoices()));
            JPanel heading=new JPanel(new BorderLayout(8,0));JPanel identity=new JPanel(new GridLayout(1,4,8,0));identity.add(UiLanguage.label("Nombre de la tabla"));identity.add(tableName);identity.add(UiLanguage.label("Motor"));JTextField engine=new JTextField(session.profile().type().displayName());engine.setEditable(false);identity.add(engine);heading.add(identity,BorderLayout.NORTH);
            JLabel hint=UiLanguage.text(new JLabel(tr("Diseñador visual · los valores predeterminados se escriben como expresiones SQL del motor seleccionado.")),UiLanguage.key("Diseñador visual · los valores predeterminados se escriben como expresiones SQL del motor seleccionado."));hint.setBorder(new EmptyBorder(6,2,2,2));heading.add(hint,BorderLayout.SOUTH);add(heading,BorderLayout.NORTH);
            columns.addRow(row("id",features.types().get(0),true,false));UiLanguage.headers(columnGrid);columnGrid.setRowHeight(27);columnGrid.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);int[] widths={155,170,90,100,115,90,145,175};for(int i=0;i<widths.length;i++)columnGrid.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            JComboBox<String> types=new JComboBox<>(features.types().toArray(String[]::new));types.setEditable(true);columnGrid.getColumnModel().getColumn(TYPE).setCellEditor(new DefaultCellEditor(types));JComboBox<String> defaults=defaultEditor();columnGrid.getColumnModel().getColumn(DEFAULT).setCellEditor(new DefaultCellEditor(defaults));JComboBox<String> collations=new JComboBox<>(new String[]{""});collations.setEditable(true);columnGrid.getColumnModel().getColumn(COLLATION).setCellEditor(new DefaultCellEditor(collations));
            while(columnGrid.getColumnModel().getColumnCount()>8)columnGrid.removeColumn(columnGrid.getColumnModel().getColumn(8));
            add.setIcon(IconFactory.of(IconFactory.Kind.ADD, 16));
            remove.setIcon(IconFactory.of(IconFactory.Kind.MINUS, 16));
            add.setToolTipText(tr("Agregar una columna nueva"));
            remove.setToolTipText(tr("Quitar la columna seleccionada"));
            add.putClientProperty("JButton.buttonType", "toolBarButton");
            remove.putClientProperty("JButton.buttonType", "toolBarButton");
            JPanel left=new JPanel(new BorderLayout(5,5));JToolBar actions=new JToolBar();actions.setFloatable(false);actions.setBorderPainted(false);actions.add(add);actions.add(remove);left.add(actions,BorderLayout.NORTH);left.add(new JScrollPane(columnGrid));
            JPanel properties=propertiesPanel();JSplitPane columnsSplit=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,left,new JScrollPane(properties));columnsSplit.setResizeWeight(.72);columnsSplit.setDividerLocation(760);
            sqlPreview.setEditable(false);JPanel previewPanel=new JPanel(new BorderLayout(4,4));previewPanel.setBorder(UiLanguage.border("Vista previa SQL"));previewPanel.add(new JScrollPane(sqlPreview));JSplitPane center=new JSplitPane(JSplitPane.VERTICAL_SPLIT,columnsSplit,previewPanel);center.setResizeWeight(.68);center.setDividerLocation(410);add(center);
            JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(create);buttons.add(cancel);JPanel footer=new JPanel(new BorderLayout());footer.add(state);footer.add(buttons,BorderLayout.EAST);add(footer,BorderLayout.SOUTH);
            add.addActionListener(e->{stopEditing();String type=features.types().contains("VARCHAR(255)")?"VARCHAR(255)":features.types().get(Math.min(1,features.types().size()-1));columns.addRow(row("columna",type,false,true));int row=columns.getRowCount()-1;columnGrid.setRowSelectionInterval(row,row);columnGrid.scrollRectToVisible(columnGrid.getCellRect(row,0,true));});
            remove.addActionListener(e->{stopEditing();int row=columnGrid.getSelectedRow();if(row>=0)columns.removeRow(columnGrid.convertRowIndexToModel(row));if(columns.getRowCount()==0)columns.addRow(row("id",features.types().get(0),true,false));columnGrid.setRowSelectionInterval(Math.min(Math.max(0,row),columns.getRowCount()-1),Math.min(Math.max(0,row),columns.getRowCount()-1));});
            cancel.addActionListener(e->dispose());create.addActionListener(e->apply());columnGrid.getSelectionModel().addListSelectionListener(e->{if(!e.getValueIsAdjusting())loadProperties();});columns.addTableModelListener(e->{if(!loadingProperties){if(e.getColumn()==TYPE&&e.getFirstRow()==selected())loadProperties();preview();}});tableName.getDocument().addDocumentListener(listener(this::preview));
            enumValues.addActionListener(e->editEnumValues());installPropertyListeners();columnGrid.setRowSelectionInterval(0,0);loadProperties();loadCollations(collations);preview();setPreferredSize(new Dimension(1180,680));pack();
        }
        private Object[] row(String name,String type,boolean key,boolean nullable){return new Object[]{name,type,key,nullable,key&&features.autoIncrement(),false,"","",false,false,false,"","","","",false,List.of()};}
        private JPanel propertiesPanel(){
            JPanel panel=new JPanel(new GridBagLayout());panel.setBorder(UiLanguage.border("Propiedades de la columna"));GridBagConstraints g=new GridBagConstraints();g.insets=new Insets(4,7,4,7);g.anchor=GridBagConstraints.WEST;g.fill=GridBagConstraints.HORIZONTAL;g.weightx=1;int row=0;
            for(JCheckBox option:List.of(primary,notNull,unsigned,zerofill,binary,autoIncrement,updateTimestamp,invisible)){g.gridy=row++;g.gridx=0;g.gridwidth=2;panel.add(option,g);}
            JComponent[] inputs={defaultValue,charset,collation,generated,enumValues,expression,comment};String[] labels={"Predeterminado SQL","Charset","Collation","Columna generada","Valores ENUM / SET","Expresión","Comentario"};for(int i=0;i<inputs.length;i++){g.gridy=row++;g.gridwidth=1;g.gridx=0;g.weightx=0;panel.add(UiLanguage.label(labels[i]),g);g.gridx=1;g.weightx=1;panel.add(inputs[i],g);}g.gridy=row;g.weighty=1;panel.add(new JLabel(),g);
            boolean mysql=session.profile().type()==DatabaseType.MYSQL||session.profile().type()==DatabaseType.MARIADB;unsigned.setEnabled(features.unsigned());for(JComponent c:List.of(zerofill,binary,updateTimestamp,charset,generated,expression,invisible,comment))c.setEnabled(mysql);autoIncrement.setEnabled(features.autoIncrement());collation.setEditable(true);collation.setEnabled(features.collation());return panel;
        }
        private void installPropertyListeners(){
            for(AbstractButton input:List.of(primary,notNull,autoIncrement,unsigned,zerofill,binary,updateTimestamp,invisible))input.addActionListener(e->storeProperties());for(JComboBox<?> input:List.of(collation,generated))input.addActionListener(e->storeProperties());
            defaultValue.addActionListener(e->storeProperties());if(defaultValue.getEditor().getEditorComponent() instanceof javax.swing.text.JTextComponent text)text.getDocument().addDocumentListener(listener(this::storeProperties));for(javax.swing.text.JTextComponent input:List.of(charset,comment,expression))input.getDocument().addDocumentListener(listener(this::storeProperties));
        }
        private javax.swing.event.DocumentListener listener(Runnable action){return new javax.swing.event.DocumentListener(){public void insertUpdate(javax.swing.event.DocumentEvent e){action.run();}public void removeUpdate(javax.swing.event.DocumentEvent e){action.run();}public void changedUpdate(javax.swing.event.DocumentEvent e){action.run();}};}
        private int selected(){int row=columnGrid.getSelectedRow();return row<0?-1:columnGrid.convertRowIndexToModel(row);}
        private void loadProperties(){int row=selected();if(row<0)return;loadingProperties=true;try{primary.setSelected(check(row,PRIMARY));notNull.setSelected(!check(row,NULLABLE));autoIncrement.setSelected(check(row,AUTO));unsigned.setSelected(check(row,UNSIGNED));zerofill.setSelected(check(row,ZEROFILL));binary.setSelected(check(row,BINARY));updateTimestamp.setSelected(check(row,UPDATE));invisible.setSelected(check(row,INVISIBLE));defaultValue.getEditor().setItem(text(row,DEFAULT));charset.setText(text(row,CHARSET));collation.setSelectedItem(text(row,COLLATION));comment.setText(text(row,COMMENT));generated.setSelectedItem(text(row,GENERATED));expression.setText(text(row,EXPRESSION));}finally{loadingProperties=false;}enumValues.setEnabled(isEnum(row)&&!busy);}
        private void storeProperties(){int row=selected();if(loadingProperties||row<0)return;loadingProperties=true;try{if(autoIncrement.isSelected()){primary.setSelected(true);notNull.setSelected(true);defaultValue.getEditor().setItem("");}columns.setValueAt(primary.isSelected(),row,PRIMARY);columns.setValueAt(!notNull.isSelected(),row,NULLABLE);columns.setValueAt(autoIncrement.isSelected(),row,AUTO);columns.setValueAt(unsigned.isSelected(),row,UNSIGNED);columns.setValueAt(defaultText(),row,DEFAULT);columns.setValueAt(Objects.toString(collation.getSelectedItem(),""),row,COLLATION);columns.setValueAt(zerofill.isSelected(),row,ZEROFILL);columns.setValueAt(binary.isSelected(),row,BINARY);columns.setValueAt(updateTimestamp.isSelected(),row,UPDATE);columns.setValueAt(charset.getText(),row,CHARSET);columns.setValueAt(comment.getText(),row,COMMENT);columns.setValueAt(Objects.toString(generated.getSelectedItem(),""),row,GENERATED);columns.setValueAt(expression.getText(),row,EXPRESSION);columns.setValueAt(invisible.isSelected(),row,INVISIBLE);}finally{loadingProperties=false;}preview();}
        private String defaultText(){return Objects.toString(defaultValue.getEditor().getItem(),"").trim();}
        private String[] defaultChoices(){return switch(session.profile().type()){
            case SQLSERVER -> new String[]{"","NULL","0","1","''","GETDATE()","SYSUTCDATETIME()","NEWID()"};
            case POSTGRESQL -> new String[]{"","NULL","0","1","''","CURRENT_TIMESTAMP","CURRENT_DATE","gen_random_uuid()"};
            case ORACLE -> new String[]{"","NULL","0","1","''","SYSDATE","SYSTIMESTAMP","SYS_GUID()"};
            default -> new String[]{"","NULL","0","1","''","CURRENT_TIMESTAMP","CURRENT_TIMESTAMP(6)","CURRENT_DATE","UUID()"};
        };}
        private JComboBox<String> defaultEditor(){JComboBox<String> editor=new JComboBox<>(defaultChoices());editor.setEditable(true);editor.setToolTipText(tr("Expresión SQL; también puedes escribir una función o literal propio."));return editor;}
        private boolean check(int row,int col){return Boolean.TRUE.equals(columns.getValueAt(row,col));}private String text(int row,int col){return Objects.toString(columns.getValueAt(row,col),"").trim();}
        private List<CreateTableDefinition.Column> definition(){List<CreateTableDefinition.Column> result=new ArrayList<>();for(int row=0;row<columns.getRowCount();row++)result.add(new CreateTableDefinition.Column(text(row,NAME),text(row,TYPE),check(row,PRIMARY),check(row,NULLABLE),check(row,AUTO),check(row,UNSIGNED),text(row,DEFAULT),text(row,COLLATION),check(row,ZEROFILL),check(row,BINARY),check(row,UPDATE),text(row,CHARSET),Objects.toString(columns.getValueAt(row,COMMENT),""),text(row,GENERATED),text(row,EXPRESSION),check(row,INVISIBLE),values(row)));return result;}
        private boolean isEnum(int row){String type=text(row,TYPE).toUpperCase(Locale.ROOT);return type.equals("ENUM")||type.equals("SET");}
        private List<String> values(int row){Object raw=columns.getValueAt(row,VALUES);if(!(raw instanceof List<?> list))return List.of();return list.stream().map(String::valueOf).toList();}
        private void editEnumValues(){stopEditing();int row=selected();if(row<0||!isEnum(row))return;EnumValuesEditor.edit(this,text(row,TYPE),values(row)).ifPresent(saved->{columns.setValueAt(saved,row,VALUES);preview();});}
        private String script(){return CreateTableDefinition.createSql(session.profile().type(),quote,database,diagramSchema,tableName.getText(),definition());}
        private void preview(){if(busy)return;try{sqlPreview.restoreText(script());state.setText(tr("Revisa la vista previa y pulsa Crear tabla."));create.setEnabled(!session.profile().readOnly());}catch(Exception error){sqlPreview.restoreText("");state.setText(error.getMessage());create.setEnabled(false);}}
        private void stopEditing(){if(columnGrid.isEditing())columnGrid.getCellEditor().stopCellEditing();storeProperties();}
        private void setBusy(boolean value){busy=value;create.setEnabled(!value);cancel.setEnabled(!value);add.setEnabled(!value);remove.setEnabled(!value);columnGrid.setEnabled(!value);enumValues.setEnabled(!value&&selected()>=0&&isEnum(selected()));}
        private void apply(){stopEditing();final String script,created=tableName.getText().trim();try{script=script();}catch(Exception error){state.setText(error.getMessage());JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("No se pudo crear la tabla"),JOptionPane.WARNING_MESSAGE);return;}setBusy(true);state.setText(tr("Creando tabla…"));
            new SwingWorker<Void,Void>(){protected Void doInBackground()throws Exception{if (diagramSchema == null) applyCreateTable(session, database, script); else SqlServerDiagramCatalog.apply(session,database,script);return null;}protected void done(){try{get();pendingCreatedTable=created;filter.setText("");load();schemaChanged.run();dispose();}catch(Exception error){setBusy(false);Throwable root=error;while(root.getCause()!=null)root=root.getCause();preview();state.setText(tr("No se creó la tabla. El formulario conserva todos los datos."));JOptionPane.showMessageDialog(DialogPosition.owner(NewTableDialog.this),root.getMessage(),tr("No se pudo crear la tabla"),JOptionPane.ERROR_MESSAGE);}}}.execute();
        }
        private void loadCollations(JComboBox<String> gridEditor){new SwingWorker<List<String>,Void>(){protected List<String> doInBackground(){return CreateTableDefinition.collations(session);}protected void done(){try{List<String> values=get();if(values.isEmpty())return;DefaultComboBoxModel<String> model=new DefaultComboBoxModel<>();model.addElement("");values.forEach(model::addElement);collation.setModel(model);DefaultComboBoxModel<String> gridModel=new DefaultComboBoxModel<>();gridModel.addElement("");values.forEach(gridModel::addElement);gridEditor.setModel(gridModel);}catch(Exception ignored){}}}.execute();}
    }

    /** SQL Server connections often open on master even when the designer is
     * showing another catalog. Switch the JDBC catalog for the DDL and restore
     * it afterwards so CREATE TABLE is never sent to master accidentally. */
    private static void applyCreateTable(JdbcSession session,String database,String script)throws Exception{
        if(session.profile().type()!=DatabaseType.SQLSERVER||database==null||database.isBlank()){
            ForeignKeyDefinition.apply(session,script);return;
        }
        synchronized(session.connection()){
            String previous=null;boolean switched=false;
            try{
                previous=session.connection().getCatalog();
                if(previous==null||!database.equalsIgnoreCase(previous)){
                    session.connection().setCatalog(database);switched=true;
                }
                ForeignKeyDefinition.apply(session,script);
            }finally{
                if(switched&&previous!=null&&!previous.isBlank())try{session.connection().setCatalog(previous);}catch(SQLException ignored){}
            }
        }
    }
    private Properties layoutState(){Properties p=new Properties();p.setProperty("database",database);if(diagramSchema!=null)p.setProperty("schema",diagramSchema);p.setProperty("grid",Boolean.toString(graphPaper.isSelected()));int i=0;for(Card card:cards.values()){p.setProperty(i+".table",card.name);p.setProperty(i+".x",""+card.getX());p.setProperty(i+".y",""+card.getY());p.setProperty(i+".width",""+card.getWidth());p.setProperty(i+".height",""+card.getHeight());p.setProperty(i+".color",String.format("%06x",card.tint.getRGB()&0xffffff));i++;}p.setProperty("count",""+i);return p;}
    private record SavedCard(String table, int x, int y, int width, int height, Color tint) {}

    private void restoreLayout(Properties properties) {
        String savedSchema = properties.getProperty("schema");
        if (!database.equals(properties.getProperty("database")) || (savedSchema != null && !savedSchema.equals(diagramSchema))) {
            throw new IllegalArgumentException(tr("El diagrama corresponde a otra base de datos."));
        }
        int count = Integer.parseInt(properties.getProperty("count", "0"));
        if (count < 0 || count > properties.size()) throw new IllegalArgumentException(tr("Diagrama no válido."));
        List<SavedCard> layout = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String prefix = i + ".";
            String table = properties.getProperty(prefix + "table");
            if (!metadata.containsKey(table)) continue;
            int defaultHeight = Math.min(320, 78 + metadata.get(table).columns().size() * 25);
            String color = properties.getProperty(prefix + "color", "");
            Color tint = color.matches("[0-9a-fA-F]{6}") ? new Color(Integer.parseInt(color, 16)) : null;
            layout.add(new SavedCard(table,
                    clamp(Integer.parseInt(properties.getProperty(prefix + "x", "0")), 0, MAX_DIAGRAM_COORDINATE),
                    clamp(Integer.parseInt(properties.getProperty(prefix + "y", "0")), 0, MAX_DIAGRAM_COORDINATE),
                    clamp(Integer.parseInt(properties.getProperty(prefix + "width", "255")), 190, 3000),
                    clamp(Integer.parseInt(properties.getProperty(prefix + "height", Integer.toString(defaultHeight))), 85, 4000),
                    tint));
        }
        stopDiagramGeneration();
        cancelRelationshipRead();
        boolean showGrid = Boolean.parseBoolean(properties.getProperty("grid", "true"));
        Map<String, Card> restored = new LinkedHashMap<>();
        if (layout.size() < 35) {
            layout.forEach(saved -> stageSavedCard(restored, saved));
            installRestoredDiagram(restored, showGrid);
            return;
        }
        progress.setIndeterminate(false);
        progress.setMinimum(0);
        progress.setMaximum(layout.size());
        progress.setValue(0);
        progress.setVisible(true);
        status.setText(tr("Abriendo diagrama…"));
        Iterator<SavedCard> pending = layout.iterator();
        generationTimer = new javax.swing.Timer(12, event -> {
            long deadline = System.nanoTime() + 8_000_000L;
            do {
                stageSavedCard(restored, pending.next());
                progress.setValue(progress.getValue() + 1);
            } while (pending.hasNext() && System.nanoTime() < deadline);
            if (!pending.hasNext()) {
                generationTimer.stop();
                generationTimer = null;
                installRestoredDiagram(restored, showGrid);
            }
        });
        generationTimer.start();
    }

    private void stopDiagramGeneration() {
        if (generationTimer == null) return;
        generationTimer.stop();
        generationTimer = null;
    }

    private void stageSavedCard(Map<String, Card> restored, SavedCard saved) {
        var object = metadata.get(saved.table());
        if (object == null) return;
        Card card = new Card(object, saved.table());
        card.setBounds(saved.x(), saved.y(), saved.width(), saved.height());
        if (saved.tint() != null) card.setTint(saved.tint());
        restored.put(saved.table(), card);
    }

    private void installRestoredDiagram(Map<String, Card> restored, boolean showGrid) {
        resetLayoutHistory();
        cancelRelation();
        graphPaper.setSelected(showGrid);
        canvas.removeAll();
        cards.clear();
        foreignKeys.clear();
        joins.clear();
        cards.putAll(restored);
        cards.values().forEach(canvas::add);
        growCanvas();
        loadForeignKeys();
    }
    private void saveLayout(){JFileChooser chooser=new JFileChooser();chooser.setSelectedFile(new java.io.File("diagrama.nexodiagram"));if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;try{com.nexodb.util.AtomicProperties.write(chooser.getSelectedFile().toPath(),layoutState());status.setText(tr("Diagrama guardado."));}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage());}}
    private void loadLayout(){
        if (metadataWorker != null) {
            status.setText(tr("Espera a que termine la lectura del catálogo para abrir un diagrama."));
            return;
        }
        JFileChooser chooser=new JFileChooser();if(chooser.showOpenDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;try{restoreLayout(com.nexodb.util.AtomicProperties.read(chooser.getSelectedFile().toPath()));}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage());}
    }
    private void generateErDiagram(){
        if(!designer)return;
        List<String> available=Collections.list(names.elements());
        if(available.isEmpty()){status.setText(tr("No se encontraron tablas para generar el diagrama."));return;}
        if(available.size()>180){
            int answer=JOptionPane.showConfirmDialog(DialogPosition.owner(this),
                    tr("La base contiene ")+available.size()+tr(" tablas. Generar un diagrama tan grande puede ser difícil de revisar. ¿Continuar?"),
                    tr("Generar diagrama ER"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE);
            if(answer!=JOptionPane.YES_OPTION)return;
        }
        startBatchGeneration(available);
    }
    /** Used by the object explorer's context menu to open a complete ER view. */
    void generateEntireDiagram(){if(metadata.isEmpty()){pendingFullDiagram=true;status.setText(tr("Esperando el catálogo para generar el diagrama ER…"));}else generateErDiagram();}
    private void startBatchGeneration(List<String> available){
        if(generationTimer!=null&&generationTimer.isRunning())generationTimer.stop();
        Iterator<String> pending=available.iterator();int total=available.size();int[] added={0};
        progress.setIndeterminate(false);progress.setMinimum(0);progress.setMaximum(total);progress.setValue(0);progress.setVisible(true);status.setText(tr("Generando diagrama ER: 0/")+total+tr(" tablas…"));
        generationTimer=new javax.swing.Timer(20,event->{
            int batch=0;
            while(pending.hasNext()&&batch++<6){addTable(pending.next());added[0]++;}
            progress.setValue(added[0]);status.setText(tr("Generando diagrama ER: ")+added[0]+"/"+total+tr(" tablas. Leyendo relaciones…"));
            if(!pending.hasNext()){
                generationTimer.stop();generationTimer=null;tables.clearSelection();resetLayoutHistory();arrangeCards();growCanvas();
                status.setText(tr("Diagrama ER generado: ")+total+tr(" tablas. Las relaciones se están cargando…"));loadForeignKeys();
            }
        });
        generationTimer.setRepeats(true);generationTimer.start();
    }
    private void exportDiagramImage(String format){
        exportDiagramImage(format, false);
    }
    private void exportDiagramImage(String format, boolean visibleOnly){
        if (exportWorker != null) return;
        if(!designer||cards.isEmpty()){status.setText(tr("Agrega tablas antes de exportar el diagrama."));return;}
        String extension=safeExportFormat(format);
        JFileChooser chooser=new JFileChooser();
        String description="pdf".equals(extension)?"Documento PDF (*.pdf)":"jpg".equals(extension)?"Imagen JPG (*.jpg, *.jpeg)":"Imagen PNG (*.png)";
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(description,extension,"jpg".equals(extension)?"jpeg":extension));
        chooser.setSelectedFile(new java.io.File("diagrama-er-"+safeFileName(targetLabel())+"."+extension));
        if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;
        try{
            java.io.File selected=chooser.getSelectedFile();
            String typedExtension=extension(selected.getName());
            if(typedExtension.isBlank())selected=new java.io.File(selected.getParentFile(),selected.getName()+"."+extension);
            else if(!typedExtension.equals(extension)&&!("jpg".equals(extension)&&"jpeg".equals(typedExtension)))selected=new java.io.File(selected.getParentFile(),selected.getName()+"."+extension);
            startDiagramExport(selected.toPath().toAbsolutePath().normalize(), extension, visibleOnly);
        }catch(Exception error){
            JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("No se pudo exportar el diagrama"),JOptionPane.ERROR_MESSAGE);
        }
    }

    private void startDiagramExport(Path target, String format, boolean visibleOnly) {
        if (exportWorker != null) return;
        DiagramRaster snapshot = captureDiagram(visibleOnly);
        exportCancelled.set(false);
        setExportInProgress(true);
        status.setText(tr("Exportando diagrama…"));
        exportWorker = new SwingWorker<>() {
            @Override protected Dimension doInBackground() throws Exception {
                BufferedImage image = snapshot.render(exportCancelled::get);
                DiagramImageOutput.write(target, format, image, exportCancelled::get);
                return new Dimension(image.getWidth(), image.getHeight());
            }

            @Override protected void done() {
                exportWorker = null;
                if (disposed) return;
                setExportInProgress(false);
                try {
                    Dimension image = get();
                    status.setText(tr("Diagrama exportado: ") + target.getFileName() + " · " + image.width + " × " + image.height);
                } catch (Exception error) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    if (cause instanceof CancellationException) {
                        status.setText(tr("Exportación cancelada."));
                        return;
                    }
                    status.setText(tr("No se pudo exportar el diagrama"));
                    JOptionPane.showMessageDialog(DialogPosition.owner(VisualDatabasePanel.this), cause.getMessage(),
                            tr("No se pudo exportar el diagrama"), JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        exportWorker.execute();
    }

    private void setExportInProgress(boolean active) {
        exportImage.setEnabled(!active);
        exportFormats.setEnabled(!active);
        cancelExport.setEnabled(active);
        cancelExport.setVisible(active);
    }

    private void cancelDiagramExport() {
        if (exportWorker == null) return;
        exportCancelled.set(true);
        cancelExport.setEnabled(false);
        status.setText(tr("Cancelando exportación…"));
    }

    private DiagramRaster captureDiagram(boolean visibleOnly) {
        Dimension extent = canvas.getPreferredSize();
        Rectangle full = new Rectangle(0, 0, Math.max(420, extent.width), Math.max(260, extent.height));
        for (Card card : cards.values()) full.add(card.getBounds());
        Rectangle area = visibleOnly ? canvasScroll.getViewport().getViewRect().intersection(full) : full;
        if (area.isEmpty()) throw new IllegalStateException(tr("No hay una vista visible para exportar."));
        var palette = new DiagramRaster.Palette(ThemeManager.color(0xF8FAFC, 0x252A31),
                ThemeManager.color(0xEAF0F5, 0x2E3844), ThemeManager.color(0xD8E1EB, 0x3A4653),
                ThemeManager.color(0x1E293B, 0xE2E8F0), ThemeManager.color(0x475569, 0xCBD5E1),
                ThemeManager.color(0x2563EB, 0x82AAFF));
        List<DiagramRaster.Link> links = new ArrayList<>();
        for (var key : foreignKeys.values()) {
            Card child = cards.get(key.table()), parent = cards.get(key.parentTable());
            if (child == null || parent == null || !inDiagramSchema(key)) continue;
            boolean right = child == parent || child.getX() + child.getWidth() / 2 <= parent.getX() + parent.getWidth() / 2;
            for (var pair : key.columns()) {
                var from = child.exportAnchor(pair.local(), right, tables.getFont());
                var to = parent.exportAnchor(pair.referenced(), child == parent || !right, tables.getFont());
                int bend = child == parent ? Math.max(from.x(), to.x()) + 45 : (from.x() + to.x()) / 2;
                links.add(new DiagramRaster.Link(from, to, bend, pair == key.columns().get(0)));
            }
        }
        List<DiagramRaster.Card> snapshot = new ArrayList<>(cards.size());
        Component[] ordered = canvas.getComponents();
        for (int index = ordered.length - 1; index >= 0; index--) {
            if (ordered[index] instanceof Card card && area.intersects(card.getBounds())) snapshot.add(card.captureExportCard());
        }
        return new DiagramRaster(new DiagramRaster.Region(area.x, area.y, area.width, area.height),
                graphPaper.isSelected(), palette, tables.getFont(), snapshot, links);
    }
    private static String safeFileName(String value){
        String clean=Objects.toString(value,"base").replaceAll("[^a-zA-Z0-9._-]+","-");
        return clean.isBlank()?"base":clean;
    }
    private static String extension(String name){
        int dot=name.lastIndexOf('.');
        return dot>0&&dot<name.length()-1?name.substring(dot+1).toLowerCase(Locale.ROOT):"";
    }
    private static String safeExportFormat(String format){return switch(Objects.toString(format,"").toLowerCase(Locale.ROOT)){case "jpg","jpeg"->"jpg";case "pdf"->"pdf";default->"png";};}
    private static int clamp(int value,int minimum,int maximum){return Math.max(minimum,Math.min(maximum,value));}
    private static Color blend(Color first,Color second,double amount){double ratio=Math.max(0,Math.min(1,amount));return new Color((int)Math.round(first.getRed()*(1-ratio)+second.getRed()*ratio),(int)Math.round(first.getGreen()*(1-ratio)+second.getGreen()*ratio),(int)Math.round(first.getBlue()*(1-ratio)+second.getBlue()*ratio));}
    private static String escapeHtml(String value){return Objects.toString(value,"").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    private void arrangeCards(){List<DiagramLayout.Node> nodes=cards.values().stream().map(card->new DiagramLayout.Node(card.name,card.getWidth(),card.getHeight())).toList();Map<String,DiagramLayout.Placement> placements=new HashMap<>();for(DiagramLayout.Placement placement:DiagramLayout.arrange(nodes))placements.put(placement.id(),placement);for(Card card:cards.values()){DiagramLayout.Placement placement=placements.get(card.name);if(placement!=null)card.setBounds(placement.x(),placement.y(),placement.width(),placement.height());}canvas.revalidate();canvas.repaint();}
    private void growCanvas(){int width=1800,height=1200;for(Card card:cards.values()){width=Math.max(width,card.getX()+card.getWidth()+80);height=Math.max(height,card.getY()+card.getHeight()+80);}canvas.setPreferredSize(new Dimension(width,height));canvas.revalidate();canvas.repaint();}
    private JViewport canvasViewport(){return (JViewport)SwingUtilities.getAncestorOfClass(JViewport.class,canvas);}
    private void centerDiagram(){JViewport viewport=canvasViewport();if(viewport==null)return;int x=Math.max(0,(canvas.getWidth()-viewport.getWidth())/2),y=Math.max(0,(canvas.getHeight()-viewport.getHeight())/2);viewport.setViewPosition(new Point(x,y));canvas.requestFocusInWindow();}
    private void homeDiagram(){JViewport viewport=canvasViewport();if(viewport==null)return;viewport.setViewPosition(new Point(0,0));canvas.requestFocusInWindow();}
    private void endDiagram(){JViewport viewport=canvasViewport();if(viewport==null)return;viewport.setViewPosition(new Point(Math.max(0,canvas.getWidth()-viewport.getWidth()),Math.max(0,canvas.getHeight()-viewport.getHeight())));canvas.requestFocusInWindow();}
    private final class Card extends JPanel {
        final String name,alias;final JList<String> columns;int fkReadGeneration;Color tint;
        private SchemaMetadataReader.DbObject definition;
        Card(SchemaMetadataReader.DbObject object,String alias){super(new BorderLayout(0,0));this.name=object.name();this.alias=alias;tint=new Color(PALETTE[Math.floorMod(name.hashCode(),PALETTE.length)]);setTint(tint);
            definition = object;
            JLabel title=new JLabel(name+(designer?"":"  ["+alias+"]"),IconFactory.of(object.type().equalsIgnoreCase("VIEW")?IconFactory.Kind.VIEW:IconFactory.Kind.TABLE,16),SwingConstants.LEFT);title.setFont(title.getFont().deriveFont(Font.BOLD));
            JPanel header=new JPanel(new BorderLayout(6,0)){public Color getBackground(){Color base=ThemeManager.color(0xFFFFFF,0x202833);return blend(base,tint,.24);}};
            header.setBorder(new CompoundBorder(new MatteBorder(0,0,1,0,blend(tint,Color.WHITE,.35)),new EmptyBorder(6,8,6,5)));header.add(title);
            JLabel kind=new JLabel(object.type().equalsIgnoreCase("VIEW")?tr("VISTA"):tr("TABLA"));kind.setFont(kind.getFont().deriveFont(Font.PLAIN,10f));kind.setForeground(ThemeManager.color(0x475569,0xCBD5E1));header.add(kind,BorderLayout.WEST);
            JButton close=new JButton(IconFactory.of(IconFactory.Kind.CLOSE,13));close.setName("close-diagram-table");close.setFocusable(false);close.setMargin(new Insets(1,4,1,4));close.putClientProperty("JButton.buttonType","toolBarButton");UiLanguage.tooltip(close,UiLanguage.key("Quitar del diagrama. La tabla y sus datos se conservan."));close.addActionListener(e->removeTable(name));header.add(close,BorderLayout.EAST);add(header,BorderLayout.NORTH);
            String[] columnNames=object.columns().values().stream().map(SchemaMetadataReader.ColumnDef::name).toArray(String[]::new);columns=new JList<>(columnNames);columns.setFixedCellHeight(25);columns.setBorder(new EmptyBorder(4,4,4,4));columns.setBackground(ThemeManager.color(0xFFFFFF,0x252A31));columns.setForeground(ThemeManager.color(0x1E293B,0xE2E8F0));
            columns.setCellRenderer(new DefaultListCellRenderer() {
                @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                                                                         int index, boolean selected, boolean focus) {
                    JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                    String column = Objects.toString(value, "");
                    String details = columnDetails(definition.columns().get(column.toLowerCase(Locale.ROOT)));
                    label.setBorder(new EmptyBorder(0, 6, 0, 6));
                    boolean linking = dropTarget != null && dropTarget.card() == Card.this && column.equals(dropTarget.column())
                            || alias.equals(pendingAlias) && column.equals(pendingColumn);
                    if (!selected) {
                        label.setBackground(index % 2 == 0 ? ThemeManager.color(0xFFFFFF, 0x252A31)
                                : ThemeManager.color(0xF8FAFC, 0x2B333D));
                        label.setForeground(ThemeManager.color(0x1E293B, 0xE2E8F0));
                    }
                    if (linking) {
                        label.setBackground(ThemeManager.color(0xD1FAE5, 0x065F46));
                        label.setForeground(ThemeManager.color(0x064E3B, 0xECFDF5));
                    }
                    Color detail = selected || linking ? label.getForeground() : ThemeManager.color(0x475569, 0xCBD5E1);
                    String color = String.format("#%06x", detail.getRGB() & 0xffffff);
                    label.setText("<html>" + escapeHtml(column) + "<span style='color:" + color + "'>&nbsp; "
                            + escapeHtml(details) + "</span></html>");
                    return label;
                }
            });
            JScrollPane columnScroll=new JScrollPane(columns);columnScroll.setBorder(new MatteBorder(0,0,0,0,new Color(0,0,0,0)));columnScroll.getVerticalScrollBar().setUnitIncrement(18);add(columnScroll,BorderLayout.CENTER);installResize();
            MouseAdapter drag = new MouseAdapter() {
                private Point start;
                private CardLayout before;

                @Override public void mousePressed(MouseEvent event) {
                    if (SwingUtilities.isLeftMouseButton(event)) {
                        start = SwingUtilities.convertPoint(title, event.getPoint(), canvas);
                        before = captureLayout();
                        tables.setSelectedValue(name, true);
                    }
                    showMenu(event);
                }

                @Override public void mouseReleased(MouseEvent event) {
                    if (SwingUtilities.isLeftMouseButton(event) && before != null) {
                        rememberCardLayout(Card.this, before);
                        start = null;
                        before = null;
                        growCanvas();
                    }
                    showMenu(event);
                }

                @Override public void mouseDragged(MouseEvent event) {
                    if (start == null) return;
                    Point point = SwingUtilities.convertPoint(title, event.getPoint(), canvas);
                    moveFrom(before.bounds(), point.x - start.x, point.y - start.y);
                    canvas.repaint();
                }

                @Override public void mouseClicked(MouseEvent event) {
                    if (designer && SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2) {
                        structureConsumer.accept(item(name));
                    }
                }

                private void showMenu(MouseEvent event) {
                    if (designer && event.isPopupTrigger()) columnMenu(Card.this, null, title, event.getX(), event.getY());
                }
            };
            title.addMouseListener(drag);
            title.addMouseMotionListener(drag);
            MouseAdapter columnsMouse=new MouseAdapter(){Point start;String sourceColumn;boolean dragged;
                private int row(MouseEvent e){int index=columns.locationToIndex(e.getPoint());return index>=0&&columns.getCellBounds(index,index).contains(e.getPoint())?index:-1;}
                private void popup(MouseEvent e){if(!designer||!e.isPopupTrigger())return;int row=row(e);if(row>=0){columns.setSelectedIndex(row);columnMenu(Card.this,columns.getModel().getElementAt(row),columns,e.getX(),e.getY());}}
                public void mousePressed(MouseEvent e){popup(e);if(!SwingUtilities.isLeftMouseButton(e))return;dragged=false;int row=row(e);start=e.getPoint();sourceColumn=row<0?null:columns.getModel().getElementAt(row);}
                public void mouseDragged(MouseEvent e){if(start==null||sourceColumn==null||start.distance(e.getPoint())<5&&!dragged)return;dragged=true;dragCard=Card.this;dragColumn=sourceColumn;dragPoint=SwingUtilities.convertPoint(columns,e.getPoint(),canvas);dropTarget=columnAt(dragPoint);if(dropTarget!=null&&dropTarget.card()==Card.this&&(!designer||dropTarget.column().equals(sourceColumn)))dropTarget=null;columns.setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));cards.values().forEach(c->c.columns.repaint());canvas.repaint();}
                public void mouseReleased(MouseEvent e){popup(e);start=null;sourceColumn=null;if(dragCard!=Card.this||!SwingUtilities.isLeftMouseButton(e))return;ColumnHit target=dropTarget;String local=dragColumn;cancelRelation();columns.setCursor(Cursor.getDefaultCursor());if(target!=null)SwingUtilities.invokeLater(()->{if(designer)showRelationship(name,local,target.card().name,target.column(),null);else joinColumns(Card.this,local,target.card(),target.column());});else status.setText(tr("Suelta la columna sobre una columna referenciada. No se ha modificado la base."));}
                public void mouseClicked(MouseEvent e){if(dragged||!SwingUtilities.isLeftMouseButton(e))return;int row=row(e);if(row>=0&&(link.isSelected()||e.getClickCount()==2))chooseColumn(Card.this,columns.getModel().getElementAt(row));}
            };columns.addMouseListener(columnsMouse);columns.addMouseMotionListener(columnsMouse);
            columns.getAccessibleContext().setAccessibleName(tr("Columnas de %s", name));
            columns.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "choose-column");
            columns.getActionMap().put("choose-column", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    String selected = columns.getSelectedValue();
                    if (selected == null) return;
                    if (designer && !link.isSelected()) openColumnMenu();
                    else chooseColumn(Card.this, selected);
                }
            });
            if (designer) {
                columns.setToolTipText(tr("Arrastra para crear una relación. Pulsa Enter o usa clic derecho para ver las opciones."));
                var shortcuts = columns.getInputMap(WHEN_FOCUSED);
                shortcuts.put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "column-menu");
                shortcuts.put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "column-menu");
                columns.getActionMap().put("column-menu", new AbstractAction() {
                    @Override public void actionPerformed(ActionEvent event) { openColumnMenu(); }
                });
                installKeyboardMove(KeyEvent.VK_LEFT, -16, 0);
                installKeyboardMove(KeyEvent.VK_RIGHT, 16, 0);
                installKeyboardMove(KeyEvent.VK_UP, 0, -16);
                installKeyboardMove(KeyEvent.VK_DOWN, 0, 16);
                columnScroll.getViewport().addChangeListener(e -> canvas.repaint());
            }
            else{JPopupMenu menu=new JPopupMenu();menu.add(colorMenu(this));menu.add(menuItem("Quitar tabla",()->removeTable(name)));menu.add(menuItem("Quitar relaciones de esta tabla",()->{joins.removeIf(j->j.left().equals(alias)||j.right().equals(alias));canvas.repaint();generate();}));setComponentPopupMenu(menu);title.setComponentPopupMenu(menu);}
        }
        private String columnDetails(SchemaMetadataReader.ColumnDef field) {
            if (field == null) return "";
            String type = field.type();
            if (field.size() > 0 && (type.toUpperCase(Locale.ROOT).contains("CHAR")
                    || type.equalsIgnoreCase("DECIMAL") || type.equalsIgnoreCase("NUMERIC"))) {
                type += "(" + field.size() + (field.decimals() > 0 ? "," + field.decimals() : "") + ")";
            }
            return field.defaultValue() == null || field.defaultValue().isBlank() ? type : type + " · " + tr("Predeterminado");
        }

        private DiagramRaster.Card captureExportCard() {
            List<DiagramRaster.Row> rows = definition.columns().values().stream()
                    .map(field -> new DiagramRaster.Row(field.name(), columnDetails(field))).toList();
            int scroll = ((JViewport) columns.getParent()).getViewPosition().y;
            return new DiagramRaster.Card(getX(), getY(), getWidth(), getHeight(), name, tr("TABLA"),
                    ThemeManager.color(0xFFFFFF, 0x252A31), blend(ThemeManager.color(0xFFFFFF, 0x202833), tint, .24),
                    blend(tint, ThemeManager.color(0xFFFFFF, 0x0F172A), .35),
                    ThemeManager.color(0xF8FAFC, 0x2B333D), Math.max(1, columns.getFixedCellHeight()), scroll, rows);
        }

        private DiagramRaster.Anchor exportAnchor(String column, boolean right, Font font) {
            int rowHeight = Math.max(1, columns.getFixedCellHeight());
            int header = DiagramRaster.headerHeight(getHeight(), font);
            int offset = ((JViewport) columns.getParent()).getViewPosition().y;
            int index = 0;
            while (index < columns.getModel().getSize() && !column.equals(columns.getModel().getElementAt(index))) index++;
            int minimum = Math.min(getHeight(), header + 7);
            int ordinate = clamp(header + 1 + index * rowHeight + rowHeight / 2 - offset,
                    minimum, Math.max(minimum, getHeight() - 8));
            return new DiagramRaster.Anchor(right ? getX() + getWidth() : getX(), getY() + ordinate);
        }
        private void installKeyboardMove(int key, int dx, int dy) {
            String name = "move-card-" + key;
            columns.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, InputEvent.ALT_DOWN_MASK), name);
            columns.getActionMap().put(name, new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    CardLayout before = captureLayout();
                    moveFrom(before.bounds(), dx, dy);
                    rememberCardLayout(Card.this, before);
                    growCanvas();
                    canvas.scrollRectToVisible(getBounds());
                }
            });
        }

        private void moveFrom(Rectangle bounds, int dx, int dy) {
            setLocation(clamp(bounds.x + dx, 0, MAX_DIAGRAM_COORDINATE),
                    clamp(bounds.y + dy, 0, MAX_DIAGRAM_COORDINATE));
        }

        private CardLayout captureLayout() { return new CardLayout(getBounds(), tint); }

        private void applyLayout(CardLayout state) {
            setBounds(state.bounds());
            setTint(state.tint());
            revalidate();
        }

        private void changeTint(Color color) {
            CardLayout before = captureLayout();
            setTint(color);
            rememberCardLayout(this, before);
        }
        private void openColumnMenu() {
            int index = columns.getSelectedIndex();
            if (index < 0) return;
            columns.ensureIndexIsVisible(index);
            Rectangle row = columns.getCellBounds(index, index);
            if (row != null) columnMenu(this, columns.getSelectedValue(), columns, row.x, row.y + row.height);
        }
        void refreshColumns(SchemaMetadataReader.DbObject object){definition=object;String selected=columns.getSelectedValue();columns.setListData(object.columns().values().stream().map(SchemaMetadataReader.ColumnDef::name).toArray(String[]::new));if(selected!=null)columns.setSelectedValue(selected,true);columns.revalidate();columns.repaint();}
        boolean hasColumn(String column){for(int i=0;i<columns.getModel().getSize();i++)if(columns.getModel().getElementAt(i).equalsIgnoreCase(column))return true;return false;}
        String[] columnNames(){String[] values=new String[columns.getModel().getSize()];for(int i=0;i<values.length;i++)values[i]=columns.getModel().getElementAt(i);return values;}
        void setTint(Color color){tint=color;setBorder(new CompoundBorder(new LineBorder(blend(color,ThemeManager.color(0xFFFFFF,0x0F172A),.35),1),new EmptyBorder(5,5,5,5)));repaint();}
        Point anchor(String column){return anchor(column,true);}
        private int edge(Point p){int edge=0;if(p.x<7)edge|=1;else if(p.x>=getWidth()-7)edge|=2;if(p.y<7)edge|=4;else if(p.y>=getHeight()-7)edge|=8;return edge;}
        private int resizeCursor(int edges){return switch(edges){case 1,2->Cursor.E_RESIZE_CURSOR;case 4,8->Cursor.N_RESIZE_CURSOR;case 5,10->Cursor.NW_RESIZE_CURSOR;case 6,9->Cursor.NE_RESIZE_CURSOR;default->Cursor.DEFAULT_CURSOR;};}
        private void installResize(){MouseAdapter resize=new MouseAdapter(){int edges;Point start;CardLayout original;
            public void mouseMoved(MouseEvent e){setCursor(Cursor.getPredefinedCursor(resizeCursor(edge(e.getPoint()))));}
            public void mouseExited(MouseEvent e){if(start==null)setCursor(Cursor.getDefaultCursor());}
            public void mousePressed(MouseEvent e){if(!SwingUtilities.isLeftMouseButton(e))return;edges=edge(e.getPoint());if(edges!=0){start=SwingUtilities.convertPoint(Card.this,e.getPoint(),canvas);original=captureLayout();}}
            public void mouseDragged(MouseEvent e){if(start==null)return;Point current=SwingUtilities.convertPoint(Card.this,e.getPoint(),canvas);int dx=current.x-start.x,dy=current.y-start.y;Rectangle before=original.bounds(),bounds=new Rectangle(before);if((edges&1)!=0){int width=clamp(before.width-dx,190,3000);bounds.x=Math.max(0,before.x+before.width-width);bounds.width=before.x+before.width-bounds.x;}else if((edges&2)!=0)bounds.width=clamp(before.width+dx,190,3000);if((edges&4)!=0){int height=clamp(before.height-dy,85,4000);bounds.y=Math.max(0,before.y+before.height-height);bounds.height=before.y+before.height-bounds.y;}else if((edges&8)!=0)bounds.height=clamp(before.height+dy,85,4000);setBounds(bounds);revalidate();growCanvas();}
            public void mouseReleased(MouseEvent e){if(!SwingUtilities.isLeftMouseButton(e))return;if(original!=null)rememberCardLayout(Card.this,original);original=null;start=null;edges=0;setCursor(Cursor.getDefaultCursor());}
        };addMouseListener(resize);addMouseMotionListener(resize);}
        Point anchor(String column, boolean right) {
            Rectangle visible = columns.getVisibleRect();
            int y = visible.y + visible.height / 2;
            for (int i = 0; i < columns.getModel().getSize(); i++) {
                if (!columns.getModel().getElementAt(i).equals(column)) continue;
                Rectangle row = columns.getCellBounds(i, i);
                if (row != null) y = row.y + row.height / 2;
                break;
            }
            int margin = Math.min(8, visible.height / 2);
            int withinView = clamp(y, visible.y + margin, visible.y + visible.height - margin);
            int canvasY = SwingUtilities.convertPoint(columns, 0, withinView, canvas).y;
            return new Point(right ? getX() + getWidth() : getX(), canvasY);
        }
    }
}
