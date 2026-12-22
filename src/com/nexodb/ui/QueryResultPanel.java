package com.nexodb.ui;

import com.nexodb.db.*;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.BackgroundOperations;
import com.nexodb.util.DataExporter;
import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.font.TextAttribute;
import java.sql.SQLException;
import java.util.EventObject;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import static com.nexodb.util.I18n.tr;

/** Editable result grid: changes are staged until the user explicitly saves them. */
final class QueryResultPanel extends JPanel {
    interface ColumnEditor {void open(JdbcSession session,QueryEditSupport.Target target,String column,boolean delete);}
    private final JdbcSession origin;
    private QueryEditSupport.Target target;
    private List<QueryEditSupport.Target> editTargets=List.of();
    private final ResultTableModel model;
    private final JTable table;
    private final JScrollPane scroll;
    private final String sql;
    private final int limit;
    private String viewSql;
    private List<Object> viewParameters=List.of();
    private final boolean serverView;
    private final List<String> viewColumns;
    private final List<Integer> viewTypes;
    private final QueryEditSupport.Eligibility viewEditing;
    private final List<QueryResult.Origin> viewOrigins;
    private final Timer viewTimer,countTimer,prefetchTimer;
    private ResultGridActions.ViewState activeView=new ResultGridActions.ViewState("",Map.of(),List.of()),pendingView=activeView;
    private final JToggleButton edit = UiLanguage.text(new JToggleButton(),UiLanguage.key("Editar"));
    private final JComboBox<String> mode=new JComboBox<>(new String[]{"Solo lectura"});
    private boolean updatingMode;
    private Runnable writeEnabled=()->{};
    private java.util.function.IntSupplier rowLimit;
    private java.util.function.BiPredicate<String,String> confirm=(title,text)->Confirmations.ask(this,title,text);
    private final JButton save = UiLanguage.text(new JButton(),UiLanguage.key("Guardar"));
    private final JButton addRow = UiLanguage.text(new JButton(),UiLanguage.key("Nueva fila"));
    private final JButton discard = UiLanguage.text(new JButton(),UiLanguage.key("Descartar"));
    private final JButton setNull = new JButton("NULL");
    private final JButton reload = UiLanguage.text(new JButton(),UiLanguage.key("Recargar"));
    private final JTextField filter = new JTextField(14);
    private final JLabel status = new JLabel(), count = new JLabel();
    private final JLabel elapsed=new JLabel(),pageLabel=new JLabel(),totalLabel=new JLabel();
    private final JButton diagnosis=UiLanguage.button("Diagnóstico");
    private final JButton firstPage=new JButton(),previous=new JButton(),next=new JButton(),lastPage=new JButton(),countRows=UiLanguage.button("Contar");
    private final JTextField pageNumber=new JTextField(4);
    private final JComboBox<String> pageSizeChoice=new JComboBox<>(new String[]{"100","500","1000","Personalizado…"});
    private long pageOffset;
    private int pageSize=1000;
    private boolean changingPageSize;
    private boolean pagingRequested;
    private boolean pageable;
    private boolean replayable;
    private final JdbcDatabaseContext.Namespace namespace;
    private final DatabaseType catalogType;
    private final Consumer<Boolean> busy;
    private final Consumer<String> changed;
    private final Consumer<JTable> resize;
    private final ResultGridActions grid;
    private Runnable exportAction;
    private SwingWorker<Long,Long> exportWorker;
    private SwingWorker<Long,Void> countWorker;
    private SwingWorker<List<PrefetchedPage>,Void> prefetchWorker;
    private SwingWorker<LoadedPage,Void> pageWorker;
    private SwingWorker<ReloadedResult,Void> reloadWorker;
    private BackgroundOperations.Operation exportOperation,countOperation,prefetchOperation,reloadOperation;
    private volatile JdbcSession.ReadLease countLease,prefetchLease,reloadLease;
    private long totalRows=-1,estimatedRows;
    private int countGeneration,prefetchGeneration,pageGeneration,reloadGeneration;
    private boolean pendingLastPage;
    private boolean available, saving, pendingCommit, stale,disposed;
    private List<ForeignKeyLookup.Reference> references=List.of();
    private final JButton referenceButton=UiLanguage.button("Ver referencia");
    private int referenceGeneration;
    private int enumGeneration;
    private int activeModelRow=-1;
    private long renderMillis;
    private List<PerformanceDiagnosis.Finding> latestDiagnosis=List.of();
    private String lastWriteFailure="";private long lastWriteFailureAt;
    private GridWriteReview writeReview;
    private final Set<Integer> autoSaveRows=new LinkedHashSet<>();
    private boolean autoSaveScheduled;
    private record PageKey(long offset,int size) {}
    private record PageAnchor(List<QueryPaging.Order> order,List<Object> values) {private PageAnchor{order=List.copyOf(order);values=List.copyOf(values);}}
    private record LoadedPage(QueryResult result,boolean keyset) {}
    private record ReloadedResult(LoadedPage page, GridWriteReview approval) {}
    private record PrefetchedPage(PageKey key,QueryResult result,boolean keyset) {}
    private final Map<PageKey,QueryResult> pageCache=new LinkedHashMap<>(5,0.75f,true){protected boolean removeEldestEntry(Map.Entry<PageKey,QueryResult> eldest){return size()>cacheLimit();}};
    private final Map<PageKey,PageAnchor> pageAnchors=new LinkedHashMap<>();
    private final Set<PageKey> keysetPages=new LinkedHashSet<>();
    private boolean keysetActive;
    private FederatedQuery.Pager federated;
    private FederatedQuery.Page federatedPage;
    private record FederatedLoaded(FederatedQuery.Page page,long offset) {}
    private SwingWorker<FederatedLoaded,Void> federatedWorker;
    private JdbcSession.QueryCancellation federatedCountCancellation;
    private BackgroundOperations.Operation federatedOperation;

    QueryResultPanel(JdbcSession origin, QueryResult result, ResultTableModel model, JTable table, String sql, int limit,
                     Consumer<Boolean> busy, Consumer<String> changed, Consumer<JTable> resize) {
        this(origin,result,model,table,sql,limit,JdbcDatabaseContext.Namespace.capture(origin.connection()),
                origin.profile().type(),busy,changed,resize);
    }

    QueryResultPanel(JdbcSession origin, QueryResult result, ResultTableModel model, JTable table, String sql, int limit,
                     JdbcDatabaseContext.Namespace namespace, DatabaseType catalogType,
                     Consumer<Boolean> busy, Consumer<String> changed, Consumer<JTable> resize) {
        super(new BorderLayout());this.origin=origin;this.model=model;this.table=table;this.sql=sql;this.viewSql=sql;this.limit=limit;
        this.namespace=namespace;
        this.catalogType=catalogType;
        pageable=QueryPaging.supported(sql);
        replayable=!sql.isBlank()&&SqlExecutionPolicy.readOnly(sql)&&!SqlExecutionPolicy.referencesSessionVariables(sql);
        viewColumns=List.copyOf(result.columns().subList(0,result.visibleColumnCount()));viewTypes=List.copyOf(result.jdbcTypes().subList(0,result.visibleColumnCount()));viewEditing=result.editing();viewOrigins=result.origins();
        serverView=(result.truncated()||limit==Integer.MAX_VALUE)&&result.hiddenColumns()==0&&ResultQuery.supported(sql,origin.profile().type(),viewColumns);
        pageSize=Math.min(10_000,Math.max(1,limit==Integer.MAX_VALUE?1000:limit));
        rowLimit=()->this.limit;
        this.busy=busy;this.changed=changed;this.resize=resize;
        configureTargets(result,null);
        table.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);
        table.setDefaultEditor(Object.class,new DefaultCellEditor(new JTextField()){
            private Object original;
            public Component getTableCellEditorComponent(JTable grid,Object value,boolean selected,int row,int column){
                original=value;Component field=super.getTableCellEditorComponent(grid,value==QueryEditSupport.DefaultValue.INSTANCE?"":value,selected,row,column);
                int modelRow=grid.convertRowIndexToModel(row),modelColumn=grid.convertColumnIndexToModel(column);
                JTextField text=(JTextField)field;
                // Start with the complete value selected. A key typed immediately after
                // entering edit mode replaces the cell, matching SQLyog and spreadsheet
                // behavior; users can still press an arrow or click to append/edit.
                text.selectAll();
                text.getInputMap().remove(KeyStroke.getKeyStroke("control SPACE"));
                if(!hasReference(modelColumn))return field;
                Runnable open=()->{if(stopCellEditing())openReferenceModel(modelRow,modelColumn);};
                text.getInputMap().put(KeyStroke.getKeyStroke("control SPACE"),"reference");text.getActionMap().put("reference",new AbstractAction(){public void actionPerformed(ActionEvent e){open.run();}});
                JPanel panel=new JPanel(new BorderLayout());panel.add(field);JButton lookup=new JButton();lookup.setIcon(IconFactory.of(IconFactory.Kind.SEARCH,14));lookup.setName("reference-cell-button");lookup.setMargin(new Insets(0,5,0,5));UiLanguage.tooltip(lookup,UiLanguage.key("Abrir referencia"));lookup.addActionListener(e->open.run());panel.add(lookup,BorderLayout.EAST);return panel;
            }
            public Object getCellEditorValue(){Object value=super.getCellEditorValue();return "".equals(value)&&(original==null||original==QueryEditSupport.DefaultValue.INSTANCE)?original:value;}
        });
        table.setDefaultRenderer(Object.class,new CellRenderer());
        JToolBar toolbar=new JToolBar();toolbar.setFloatable(false);
        wrapControls(toolbar, 3, 3);
        button(edit,"query-edit",IconFactory.Kind.EDIT,"Editar resultados");
        button(addRow,"query-add-row",IconFactory.Kind.ADD,"Agregar una fila nueva");
        button(save,"query-save",IconFactory.Kind.SAVE,"Guardar cambios");
        button(discard,"query-discard",IconFactory.Kind.CANCEL,"Descartar cambios");
        button(setNull,"query-null",IconFactory.Kind.DELETE,"Establecer NULL");
        button(reload,"query-reload",IconFactory.Kind.REFRESH,"Recargar consulta");
        JButton openWindow = UiLanguage.button("En ventana");
        button(openWindow,"query-result-window",IconFactory.Kind.NEW_TAB,"Abrir resultado en una ventana");
        openWindow.addActionListener(event -> openResultWindow());
        mode.setName("query-result-mode");UiLanguage.choices(mode);mode.setMaximumSize(new Dimension(180,28));toolbar.add(mode);toolbar.add(edit);toolbar.add(addRow);toolbar.add(save);toolbar.add(discard);toolbar.add(setNull);toolbar.addSeparator();toolbar.add(reload);toolbar.addSeparator();
        mode.addActionListener(e->{if(!updatingMode)selectMode();});
        JButton actions=new JButton();actions.setName("query-actions");actions.setIcon(IconFactory.of(IconFactory.Kind.DOWN,16));UiLanguage.tooltip(actions,UiLanguage.key("Acciones del resultado"));toolbar.add(actions);
        filter.putClientProperty("JTextField.leadingIcon", IconFactory.of(IconFactory.Kind.SEARCH, 15));
        UiLanguage.placeholder(filter,"Filtrar resultados…");filter.setName("query-filter");filter.setMaximumSize(new Dimension(200,28));toolbar.add(filter);
        JPanel footer=new JPanel(new BorderLayout(8,3));footer.setBorder(BorderFactory.createEmptyBorder(4,5,4,5));
        JPanel counts=new JPanel(new BorderLayout(8,0));counts.add(status);counts.add(count,BorderLayout.EAST);footer.add(counts,BorderLayout.NORTH);
        JPanel paging = new JPanel();
        paging.setName("result-paging");
        wrapControls(paging, 6, 2);
        paging.add(UiDesign.controlGroup(3, firstPage, previous, pageLabel, next, lastPage));
        JLabel pageCaption = UiLanguage.label("Página:");
        pageCaption.setLabelFor(pageNumber);
        paging.add(UiDesign.controlGroup(3, pageCaption, pageNumber));
        paging.add(totalLabel);
        paging.add(countRows);
        JLabel sizeCaption = UiLanguage.label("Filas por página:");
        sizeCaption.setLabelFor(pageSizeChoice);
        paging.add(UiDesign.controlGroup(3, sizeCaption, pageSizeChoice));
        paging.add(elapsed);
        diagnosis.setName("query-diagnosis");
        diagnosis.setIcon(IconFactory.of(IconFactory.Kind.INFO, 14));
        diagnosis.putClientProperty("JButton.buttonType", "toolBarButton");
        diagnosis.setMargin(new Insets(2, 5, 2, 5));
        diagnosis.setVisible(false);
        diagnosis.addActionListener(event -> showDiagnosis());
        paging.add(diagnosis);
        footer.add(paging, BorderLayout.SOUTH);
        firstPage.setName("query-page-first");previous.setName("query-page-previous");next.setName("query-page-next");lastPage.setName("query-page-last");
        // Use the shared vector icon set for pagination. Font glyphs such as
        // ◀/▶ rendered as empty squares on systems without the matching font.
        firstPage.setText("");previous.setText("");next.setText("");lastPage.setText("");
        firstPage.setIcon(IconFactory.of(IconFactory.Kind.FIRST_PAGE,16));
        previous.setIcon(IconFactory.of(IconFactory.Kind.PREVIOUS_PAGE,16));
        next.setIcon(IconFactory.of(IconFactory.Kind.NEXT_PAGE,16));
        lastPage.setIcon(IconFactory.of(IconFactory.Kind.LAST_PAGE,16));
        pageNumber.setName("query-page-number");totalLabel.setName("query-total-rows");countRows.setName("query-count-rows");pageSizeChoice.setName("query-page-size");elapsed.setName("query-elapsed");
        for(JButton button:List.of(firstPage,previous,next,lastPage))button.setMargin(new Insets(2,7,2,7));pageNumber.setHorizontalAlignment(JTextField.RIGHT);pageNumber.setMaximumSize(new Dimension(60,26));countRows.setMargin(new Insets(2,7,2,7));
        UiLanguage.tooltip(firstPage,UiLanguage.key("Primera página"));UiLanguage.tooltip(previous,UiLanguage.key("Página anterior"));UiLanguage.tooltip(next,UiLanguage.key("Página siguiente"));UiLanguage.tooltip(lastPage,UiLanguage.key("Última página"));UiLanguage.tooltip(pageNumber,UiLanguage.key("Escribe el número de página y presiona Enter"));
        changingPageSize=true;String initialSize=""+pageSize;if(!java.util.Set.of("100","500","1000").contains(initialSize))pageSizeChoice.insertItemAt(initialSize,0);pageSizeChoice.setSelectedItem(initialSize);changingPageSize=false;
        UiLanguage.tooltip(pageSizeChoice,UiLanguage.key(serverView?"La paginación, los filtros y el orden se ejecutan sobre todo el resultado en la base de datos.":"Cambiar de página vuelve a ejecutar el SELECT. Usa ORDER BY para mantener un orden estable."));
        firstPage.addActionListener(e->loadPage(0,pageSize));previous.addActionListener(e->loadPage(Math.max(0,pageOffset-pageSize),pageSize));next.addActionListener(e->loadPage(pageOffset+model.dataRowCount(),pageSize));lastPage.addActionListener(e->openLastPage());pageNumber.addActionListener(e->openPageNumber());countRows.addActionListener(e->{if(countWorker!=null&&!countWorker.isDone())cancelCount(true);else startCount(true);});
        pageSizeChoice.addActionListener(e->{if(changingPageSize||!pageable)return;String choice=(String)pageSizeChoice.getSelectedItem();int size=pageSize;
            try{if("Personalizado…".equals(choice)){String value=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Filas por página (1 a 10000):"),pageSize);if(value==null){restorePageChoice();return;}size=Integer.parseInt(value.trim());}else size=Integer.parseInt(choice);if(size<1||size>10000)throw new NumberFormatException();loadPage(0,size);}catch(NumberFormatException error){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El tamaño de página debe estar entre 1 y 10.000 filas."));restorePageChoice();}});
        scroll=new JScrollPane(table);
        grid=new ResultGridActions(table,model,scroll,filter,this::updateCount,changed);
        viewTimer=new Timer(350,event->applyServerView());viewTimer.setRepeats(false);countTimer=new Timer(700,event->{if(totalRows<0&&countWorker==null&&QueryPaging.cheapCount(viewSql))startCount(false);});countTimer.setRepeats(false);
        prefetchTimer=new Timer(350,event->prefetchPages());prefetchTimer.setRepeats(false);
        if(serverView){
            grid.serverView(this::scheduleServerView);
            filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){private void changed(){scheduleServerView(grid.viewState());}public void insertUpdate(javax.swing.event.DocumentEvent e){changed();}public void removeUpdate(javax.swing.event.DocumentEvent e){changed();}public void changedUpdate(javax.swing.event.DocumentEvent e){changed();}});
            UiLanguage.tooltip(filter,UiLanguage.key("Busca en todo el resultado; el filtro se ejecuta en la base de datos."));
        }
        grid.exportAction(this::exportResult);
        toolbar.add(ResultExports.button(this,target==null?"resultado":target.qualifiedTable(),this::exportResult));
        toolbar.add(openWindow);
        grid.editingActions(new ResultGridActions.EditingActions(this::editSelectedCell,()->insertRow(false),this::deleteRows,this::save,this::requestDiscard,this::setSelectionValue,this::pasteSelectionValue,()->insertRow(true),()->{if(exportAction!=null)exportAction.run();},this::canWrite,this::hasChanges,this::canEditSelectedCell,()->origin.profile().type()!=com.nexodb.model.DatabaseType.SQLITE,()->exportAction!=null));
        grid.referenceAction(()->openReference(table.getSelectedRow(),table.getSelectedColumn()),()->table.getSelectedColumn()>=0&&hasReference(table.convertColumnIndexToModel(table.getSelectedColumn())));
        referenceButton.setName("query-reference");referenceButton.setIcon(IconFactory.of(IconFactory.Kind.KEY,16));referenceButton.addActionListener(e->openReference(table.getSelectedRow(),table.getSelectedColumn()));toolbar.add(referenceButton);
        TableCellRenderer normalHeader=table.getTableHeader().getDefaultRenderer();table.getTableHeader().setDefaultRenderer((t,v,s,f,r,c)->{Component component=normalHeader.getTableCellRendererComponent(t,v,s,f,r,c);if(component instanceof JLabel label){int index=table.convertColumnIndexToModel(c);Icon base=label.getIcon();if(base instanceof ReferenceHeaderIcon composed)base=composed.base();label.setIcon(hasReference(index)?new ReferenceHeaderIcon(base,IconFactory.of(IconFactory.Kind.KEY,14)):base);label.setToolTipText(references.stream().filter(ref->ref.contains(index)).map(ref->ref.label()+" · "+String.join(", ",ref.parts().stream().map(p->p.local()+" → "+p.referenced()).toList())).collect(java.util.stream.Collectors.joining("; ")));}return component;});
        actions.addActionListener(event->grid.showMenu(actions));
        add(toolbar,BorderLayout.NORTH);add(scroll,BorderLayout.CENTER);add(footer,BorderLayout.SOUTH);
        setHint(result);
        edit.addActionListener(event->toggle());save.addActionListener(event->save());
        addRow.addActionListener(event->insertRow(false));
        discard.addActionListener(event->requestDiscard());
        reload.addActionListener(event->reload());
        setNull.addActionListener(event->setSelectionValue(null));
        table.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent event){if(SwingUtilities.isLeftMouseButton(event)&&event.getClickCount()==2){int row=table.rowAtPoint(event.getPoint()),column=table.columnAtPoint(event.getPoint());if(row>=0&&column>=0)openOrEditCell(row,column,event);}}});
        table.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){int row=table.rowAtPoint(e.getPoint()),col=table.columnAtPoint(e.getPoint());if(SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==1&&row>=0&&col>=0&&hasReference(table.convertColumnIndexToModel(col))){Rectangle cell=table.getCellRect(row,col,false);if(e.getX()>=cell.x+cell.width-44&&e.getX()<cell.x+cell.width-18)openReference(row,col);}}});
        table.getInputMap().put(KeyStroke.getKeyStroke("control SPACE"),"lookup-reference");table.getActionMap().put("lookup-reference",new AbstractAction(){public void actionPerformed(ActionEvent e){openReference(table.getSelectedRow(),table.getSelectedColumn());}});
        // Inicio/Fin navegan por las columnas de la fila actual, como en una
        // hoja de cálculo. Ctrl+Inicio/Ctrl+Fin conservan el comportamiento
        // de JTable para saltar a los extremos de toda la cuadrícula.
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_HOME,0),"grid-first-column");
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_END,0),"grid-last-column");
        table.getActionMap().put("grid-first-column",new AbstractAction(){public void actionPerformed(ActionEvent e){moveToColumnEdge(false);}});
        table.getActionMap().put("grid-last-column",new AbstractAction(){public void actionPerformed(ActionEvent e){moveToColumnEdge(true);}});
        table.getInputMap().put(KeyStroke.getKeyStroke("F2"),"edit-result-cell");table.getActionMap().put("edit-result-cell",new AbstractAction(){public void actionPerformed(ActionEvent event){editSelectedCell();}});
        installVirtualPaging();
        table.getSelectionModel().addListSelectionListener(event->rowSelectionChanged(event.getValueIsAdjusting()));
        table.getColumnModel().getSelectionModel().addListSelectionListener(event->updateActions());
        model.onChange(()->{updateActions();table.repaint();});
        setAvailable(origin,false);
        estimatedRows=result.rows().size()+(result.truncated()?1:0);if(!result.truncated())totalRows=result.rows().size();
        if(pageable){PageKey first=new PageKey(0,pageSize);pageCache.put(first,result);List<QueryPaging.Order> order=seekOrder();if(initialKeysetReady(order)){keysetPages.add(first);rememberNextAnchor(0,pageSize,result,order);keysetActive=true;}}
        updateCount();if(totalRows<0&&pageable)countTimer.restart();schedulePrefetch();
        loadReferences();
    }
    private static void button(AbstractButton button,String name,IconFactory.Kind icon,String hint){button.setName(name);button.setIcon(IconFactory.of(icon,16));UiLanguage.tooltip(button,UiLanguage.key(hint));}
    private void moveToColumnEdge(boolean last){
        int row=table.getSelectedRow();
        if(row<0)row=table.getEditingRow();
        if(row<0||table.getColumnCount()==0)return;
        int column=last?table.getColumnCount()-1:0;
        table.changeSelection(row,column,false,false);
        table.scrollRectToVisible(table.getCellRect(row,column,true));
    }
    private void configureTargets(QueryResult result,String preferred){
        // New results start in read-only mode unless replaceResult restores a matching review.
        edit.setSelected(false);
        autoSaveRows.clear();activeModelRow=-1;
        writeReview = null;
        editTargets=result.editing()==null?List.of():result.editing().targets();
        target=editTargets.stream().filter(item->preferred!=null&&item.qualifiedTable().equals(preferred)).findFirst().orElse(editTargets.isEmpty()?null:editTargets.get(0));
        model.setTarget(target);
        updatingMode=true;
        try{
            mode.removeAllItems();mode.addItem(federated==null?"Solo lectura":tr("Edición por origen"));
            for(QueryEditSupport.Target item:editTargets)mode.addItem(editTargets.size()==1?"Editar datos · "+item.qualifiedTable():item.qualifiedTable());
            mode.setMaximumSize(new Dimension(editTargets.size()>1?260:210,28));
            mode.setSelectedIndex(0);
        }finally{updatingMode=false;}
        loadEnumEditors();
    }
    private void replaceResult(QueryResult fresh, GridWriteReview retainedApproval) {
        GridWriteReview previous = writeReview == retainedApproval ? retainedApproval : null;
        String selected = target == null ? null : target.qualifiedTable();
        grid.clearChecked();
        grid.refreshing(() -> model.setResult(fresh));
        configureTargets(fresh, selected);
        if (previous != null && previous.targets(target)) {
            writeReview = previous;
            edit.setSelected(true);
        }
    }
    private void selectMode(){
        int index=mode.getSelectedIndex();
        if(index<=0){edit.setSelected(false);toggle();return;}
        QueryEditSupport.Target selected=editTargets.get(index-1);
        if(target!=selected&&hasChanges()&&!confirmDiscard()){updateActions();return;}
        target=selected;model.setTarget(target);edit.setSelected(true);toggle();
    }
    JdbcSession origin(){return origin;}
    void setWriteEnabled(Runnable callback){writeEnabled=callback;}
    void setRowLimit(java.util.function.IntSupplier supplier){rowLimit=supplier;}
    void setRenderMillis(long value){renderMillis=Math.max(0,value);updateCount();}
    void resetReadOnly(){finishEditing();writeReview=null;edit.setSelected(false);updateActions();}
    int minimumGridHeight() {
        int controls = getLayout().minimumLayoutSize(this).height - scroll.getMinimumSize().height;
        return controls + table.getTableHeader().getPreferredSize().height + 2 * table.getRowHeight()
                + scroll.getHorizontalScrollBar().getPreferredSize().height
                + scroll.getInsets().top + scroll.getInsets().bottom;
    }

    private static void wrapControls(JComponent controls, int horizontalGap, int verticalGap) {
        var layout = new com.nexodb.reporting.ui.WrapLayout();
        layout.setHgap(horizontalGap);
        layout.setVgap(verticalGap);
        controls.setLayout(layout);
        controls.addComponentListener(new ComponentAdapter() {
            private int width;
            @Override public void componentResized(ComponentEvent e) {
                if (width == controls.getWidth()) return;
                width = controls.getWidth();
                controls.revalidate();
            }
        });
    }

    void setExportAction(Runnable action){exportAction=action;}
    void attachFederated(FederatedQuery.Pager pager,FederatedQuery.Page page) {
        federated=pager;federatedPage=page;pageable=true;replayable=true;totalRows=page.total();
        UiLanguage.text(edit,UiLanguage.key("Editar origen"));
        UiLanguage.tooltip(edit,UiLanguage.key("Editar el registro en su conexión original"));
        updatingMode=true;try{mode.removeAllItems();mode.addItem(tr("Edición por origen"));}finally{updatingMode=false;}
        UiLanguage.tooltip(filter,UiLanguage.key("Filtra las filas de la página actual."));
        UiLanguage.tooltip(pageSizeChoice,UiLanguage.key("Consulta los registros de todas las conexiones por páginas."));
        setHint(page.result());updateActions();
    }
    boolean canCancel(){return federatedWorker!=null&&!federatedWorker.isDone()||exportWorker!=null&&!exportWorker.isDone()||countWorker!=null&&!countWorker.isDone()||reloadWorker!=null&&!reloadWorker.isDone();}
    void cancelOperation(){if(federatedWorker!=null&&!federatedWorker.isDone()){if(federatedOperation!=null)federatedOperation.requestCancel();return;}if(exportWorker!=null&&!exportWorker.isDone()){if(exportOperation!=null)exportOperation.requestCancel();changed.accept(tr("Cancelando exportación…"));return;}if(reloadWorker!=null&&!reloadWorker.isDone()){if(reloadOperation!=null)reloadOperation.requestCancel();else{reloadWorker.cancel(true);cancelLease(reloadLease);}changed.accept(tr("Actualización cancelada"));return;}cancelCount(true);}
    void exportData(){exportResult(null);}
    private void exportResult(DataExporter.Format initial){
        if(disposed||!finishEditing())return;
        if(exportWorker!=null){changed.accept(tr("Ya existe una exportación en curso."));return;}
        String name=target==null?"resultado":target.qualifiedTable();
        DataExporter.Format format=initial==null?DataExporter.Format.CSV:initial;
        if(!canExportComplete()){
            QueryResult snapshot=model.snapshot();
            if(snapshot.truncated()||pageOffset>0||hasChanges()||pendingCommit){
                if(!confirm.test("Exportar datos",tr("Solo están disponibles las %s filas cargadas. Guarda los cambios o ejecuta un SELECT independiente para exportar el resultado completo. ¿Exportar las filas cargadas?",snapshot.rows().size())))return;
            }
            ResultExports.write(this,snapshot,name,format,changed);
            return;
        }
        var request=ExportChooser.choose(this,name,format,tr("Se leerá toda la consulta de nuevo, respetando sus límites SQL y filtros de servidor. Los filtros locales de la cuadrícula no se aplican. ¿Exportar todos los registros?"));
        if(request!=null)startCompleteExport(request);
    }

    boolean canExportComplete(){
        return pageable&&!saving&&!hasChanges()&&!pendingCommit;
    }

    void startCompleteExport(ExportChooser.Request request){
        if(disposed||exportWorker!=null||!canExportComplete())return;
        String name=target==null?"resultado":target.qualifiedTable();
        cancelPrefetch();
        String exportSql=viewSql;
        List<Object> parameters=List.copyOf(viewParameters);
        FederatedQuery.Pager pager=federated;
        var cancellation=new JdbcSession.QueryCancellation();
        var operation=BackgroundOperations.create(BackgroundOperations.Kind.EXPORT,tr("Exportar resultado"),
                pager==null?origin.profile().name():pager.sources(),cancellation::request,
                ()->exportResult(request.format()),0);
        exportOperation=operation;
        exportWorker=new SwingWorker<>(){
            protected Long doInBackground()throws Exception{
                operation.awaitTurn();
                return DataExporter.writeStreaming(request.path(),request.format(),name,cancellation::requested,writer->{
                    var stream=new JdbcSession.ResultStream(){
                        public void start(List<String> columns,List<Integer> types)throws Exception{writer.start(columns);}
                        public void row(List<Object> values)throws Exception{writer.row(values);}
                    };
                    if(pager!=null)return pager.stream(stream,cancellation,rows->publish(rows));
                    try(JdbcSession.ReadLease lease=origin.borrowReadOnly(30_000)){
                        prepareReadContext(lease.session());
                        return lease.session().streamResult(exportSql,parameters,Long.MAX_VALUE,stream,rows->publish(rows),cancellation);
                    }
                });
            }
            protected void process(List<Long> values){
                if(!values.isEmpty()&&!cancellation.requested()){
                    long rows=values.get(values.size()-1);
                    operation.progress(-1,rows+tr(" filas"));
                    String message=tr("Exportando ")+rows+tr(" filas…");
                    status.setText(message);changed.accept(message);
                }
            }
            protected void done(){
                try{
                    long rows=get();
                    operation.complete(rows+tr(" filas"));
                    String message=request.format()+tr(" exportado · ")+rows+tr(" filas · ")+request.path().getFileName();
                    status.setText(message);changed.accept(message);
                }catch(Exception error){
                    if(cancellation.requested()||isCancellation(error)){
                        operation.cancelled(tr("Exportación cancelada"));
                        status.setText(tr("Exportación cancelada"));changed.accept(tr("Exportación cancelada"));
                    }else{
                        operation.fail(root(error));
                        showError(root(error),"No se pudo exportar");
                    }
                }finally{exportWorker=null;exportOperation=null;updateActions();}
            }
        };
        UiLanguage.text(status,UiLanguage.key("Exportando resultado completo en segundo plano…"));
        exportWorker.execute();updateActions();
    }
    void setColumnEditor(ColumnEditor editor){
        if(editor!=null&&target!=null)grid.columnEditor((column,delete)->{
            if(!available||saving||!confirmDiscard()||column<0||column>=target.columns().size())return;
            editor.open(origin,target,target.columns().get(column).sourceName(),delete);
        });
    }
    QueryResult result(){return model.snapshot();}

    private void openResultWindow() {
        if (disposed || !finishEditing()) return;
        var headings = new java.util.ArrayList<String>(table.getColumnCount());
        var types = new java.util.ArrayList<Integer>(table.getColumnCount());
        for (int column = 0; column < table.getColumnCount(); column++) {
            int index = table.convertColumnIndexToModel(column);
            headings.add(model.getColumnName(index));
            types.add(model.jdbcType(index));
        }
        var rows = new java.util.ArrayList<List<Object>>(table.getRowCount());
        for (int row = 0; row < table.getRowCount(); row++) {
            if (model.isAppendRow(table.convertRowIndexToModel(row))) continue;
            var values = new java.util.ArrayList<Object>(headings.size());
            for (int column = 0; column < headings.size(); column++) values.add(table.getValueAt(row,column));
            rows.add(values);
        }
        var snapshot = new ResultTableModel();
        snapshot.setResult(new QueryResult(headings,rows,-1,0,false,null,List.of(),types));
        var viewer = new JTable(snapshot);
        viewer.setName("result-window-grid");
        viewer.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        viewer.setAutoCreateRowSorter(true);
        viewer.setCellSelectionEnabled(true);
        viewer.setRowHeight(table.getRowHeight());
        viewer.setDefaultRenderer(Object.class,new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable grid,Object value,boolean selected,boolean focus,int row,int column) {
                super.getTableCellRendererComponent(grid,value,selected,focus,row,column);
                int type = snapshot.jdbcType(grid.convertColumnIndexToModel(column));
                setHorizontalAlignment(isNumericType(type) || value instanceof Number ? RIGHT : LEFT);
                setText(value == null ? "(NULL)" : String.valueOf(value));
                return this;
            }
        });
        for (int column = 0; column < headings.size(); column++) {
            viewer.getColumnModel().getColumn(column).setPreferredWidth(table.getColumnModel().getColumn(column).getWidth());
        }
        var owner = SwingUtilities.getWindowAncestor(this);
        var dialog = new CenteredDialog(owner,tr("Resultado de consulta"),Dialog.ModalityType.MODELESS);
        dialog.setName("query-result-window-dialog");
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.add(new JScrollPane(viewer),BorderLayout.CENTER);
        var summary = new JLabel(tr("Solo lectura · %s filas visibles al abrir",rows.size()));
        summary.setBorder(BorderFactory.createEmptyBorder(5,8,5,8));
        dialog.add(summary,BorderLayout.SOUTH);
        Rectangle screen = dialog.getGraphicsConfiguration().getBounds();
        dialog.setSize(Math.min(1000,screen.width * 9 / 10),Math.min(620,screen.height * 8 / 10));
        dialog.setVisible(true);
    }

    boolean canCompareLoaded() { return !disposed && !saving && !hasChanges() && !table.isEditing(); }

    QueryResult comparisonResult() {
        var loaded = model.definition();
        return pageOffset == 0 || loaded.truncated() ? loaded : loaded.withRows(loaded.rows(), true);
    }

    void compareLoadedAction(Runnable action, java.util.function.BooleanSupplier available) {
        grid.compareLoadedAction(action, available);
    }
    boolean hasChanges(){return model.changeCount()!=0;}
    boolean finishEditing(){return !table.isEditing()||table.getCellEditor().stopCellEditing();}
    private void cancelEditing(){if(table.isEditing())table.getCellEditor().cancelCellEditing();}
    boolean confirmDiscard(){
        if (!mayDiscardChanges()) return false;
        if (hasChanges()) discardChanges();
        return true;
    }
    boolean mayDiscardChanges(){
        if(!finishEditing())return false;
        if(!hasChanges())return true;
        return JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("Hay cambios sin guardar en este resultado. ¿Deseas descartarlos?"),tr("Cambios pendientes"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION;
    }
    void setAvailable(JdbcSession current,boolean operationBusy){
        boolean wasAvailable=available;
        boolean sameSession=!disposed&&!operationBusy&&(federated!=null?federated.available():current==origin&&origin.isOpen());
        available=sameSession&&canUseContext();
        if(!available)cancelPrefetch();
        else{
            if(!wasAvailable&&table.getRowCount()>0&&table.getSelectedRow()<0)
                table.changeSelection(0,Math.max(0,table.getColumnCount()-1),false,false);
            schedulePrefetch();
        }
        if(sameSession&&!available)UiLanguage.text(status,UiLanguage.key("Resultado de otra base; ejecuta de nuevo la consulta para actualizarlo."));
        updateActions();
    }
    void disposePanel(){
        if(federatedOperation!=null)federatedOperation.requestCancel();
        if(federatedCountCancellation!=null)federatedCountCancellation.request();
        if(disposed)return;disposed=true;available=false;viewTimer.stop();countTimer.stop();cancelPrefetch();countGeneration++;pageGeneration++;reloadGeneration++;if(pageWorker!=null&&!pageWorker.isDone()){pageWorker.cancel(true);try{origin.cancel();}catch(Exception ignored){}}
        if(exportOperation!=null)exportOperation.requestCancel();if(countOperation!=null)countOperation.requestCancel();else if(countWorker!=null)countWorker.cancel(true);if(reloadOperation!=null)reloadOperation.requestCancel();else if(reloadWorker!=null)reloadWorker.cancel(true);
        cancelLease(countLease);cancelLease(reloadLease);countLease=null;reloadLease=null;updateActions();
    }

    @Override public void removeNotify(){
        disposePanel();
        super.removeNotify();
    }
    void transactionFinished(boolean rollback){
        writeReview = null;
        edit.setSelected(false);
        if(rollback){cancelEditing();grid.clearChecked();model.discard();}
        if(!pendingCommit){updateActions();return;}
        pendingCommit=false;
        if(rollback){stale=true;edit.setSelected(false);UiLanguage.text(status,UiLanguage.key("Cambios revertidos. Recarga la consulta para actualizar el resultado."));}
        else UiLanguage.text(status,UiLanguage.key("Cambio guardado"));
        updateActions();
    }
    private void setHint(QueryResult result){
        if(federated!=null){UiLanguage.text(status,UiLanguage.key("Selecciona un registro y pulsa Editar origen para modificarlo en su conexión."));return;}
        if(target==null){String reason=result.editing()==null?"Este resultado es de solo lectura.":result.editing().reason();UiLanguage.text(status,UiLanguage.key(reason));UiLanguage.tooltip(status,UiLanguage.key(reason));}
        else UiLanguage.text(status,UiLanguage.key("Selecciona una tabla para editar. Al pasar a otra fila se guarda la fila anterior; Guardar aplica los demás cambios pendientes."));
    }
    private void updateCount(){
        UiLanguage.text(count,UiLanguage.key("Filas: "),model.dataRowCount(),UiLanguage.key(" · Marcadas: "),grid==null?0:grid.checkedCount(),UiLanguage.key(" · Cambios: "),model.changeCount());
        QueryResult.Timing timing=model.definition().timing();
        String text=tr("Tiempo: ")+timing.totalMillis()+" ms · "+tr("servidor ")+timing.serverMillis()+" · "+tr("lectura ")+timing.fetchMillis()+" · "+tr("preparación ")+timing.metadataMillis()+" · "+tr("interfaz ")+renderMillis;
        elapsed.setText(text);
        elapsed.setToolTipText("<html>"+tr("Tiempo total hasta recibir y preparar el resultado:")+" <b>"+timing.totalMillis()+" ms</b><br>"+tr("Servidor/red hasta responder:")+" "+timing.serverMillis()+" ms<br>"+tr("Lectura y conversión de filas:")+" "+timing.fetchMillis()+" ms<br>"+tr("Metadatos y edición segura:")+" "+timing.metadataMillis()+" ms<br>"+tr("Construcción de la cuadrícula:")+" "+renderMillis+" ms</html>");
        latestDiagnosis = PerformanceDiagnosis.result(timing, model.dataRowCount(), renderMillis);
        String diagnostic = PerformanceDiagnosis.summary(latestDiagnosis);
        diagnosis.setVisible(!diagnostic.isBlank());
        diagnosis.setToolTipText(diagnostic.isBlank() ? null : "<html>" + diagnostic + "</html>");
        pageLabel.setText((model.dataRowCount()==0?0:pageOffset+1)+"–"+(pageOffset+model.dataRowCount())+(model.definition().truncated()?" · +":"")+(keysetActive?" · clave":""));
        pageLabel.setToolTipText(keysetActive?tr("Paginación por clave activa: esta página no recorrió las filas anteriores."):tr("Paginación compatible por desplazamiento."));
        long pages=totalRows<0?-1:Math.max(1,(totalRows+pageSize-1)/pageSize);if(!pageNumber.isFocusOwner())pageNumber.setText(""+(pageOffset/pageSize+1));
        totalLabel.setText(totalRows>=0?tr("de ")+totalRows+tr(" filas · ")+pages+tr(" páginas"):tr("al menos ")+Math.max(estimatedRows,pageOffset+model.dataRowCount()+(model.definition().truncated()?1:0))+tr(" filas"));
        boolean idle=available&&!saving&&pageable;firstPage.setEnabled(idle&&pageOffset>0);previous.setEnabled(idle&&pageOffset>0);next.setEnabled(idle&&model.definition().truncated());lastPage.setEnabled(idle&&(totalRows<0||pageOffset+model.dataRowCount()<totalRows));pageNumber.setEnabled(idle);pageSizeChoice.setEnabled(idle);
        boolean counting=countWorker!=null&&!countWorker.isDone();countRows.setText(tr(counting?"Cancelar conteo":"Contar"));countRows.setEnabled(pageable&&(counting||available&&!saving&&totalRows<0));
    }

    private void showDiagnosis(){if(latestDiagnosis.isEmpty())return;StringBuilder html=new StringBuilder("<html><body style='width:560px;font-family:sans-serif'><h2>").append(tr("Diagnóstico del resultado")).append("</h2><p>").append(tr("Estas conclusiones se basan en tiempos medidos y volumen; no ejecutan ni modifican SQL.")).append("</p>");for(var finding:latestDiagnosis)html.append("<h3>").append(finding.severity()).append(" · ").append(finding.title()).append("</h3><p>").append(finding.detail()).append("</p>");html.append("<hr><b>").append(tr("Siguiente comprobación recomendada:")).append("</b> ").append(tr("abre Plan de ejecución si domina el servidor; abre Monitor de sesiones si sospechas bloqueos; reduce columnas o filas si domina la lectura o la interfaz.")).append("</body></html>");JEditorPane content=new JEditorPane("text/html",html.toString());content.setEditable(false);content.setCaretPosition(0);JScrollPane scroll=new JScrollPane(content);scroll.setPreferredSize(new Dimension(640,430));JOptionPane.showMessageDialog(DialogPosition.owner(this),scroll,tr("Diagnóstico de lentitud"),JOptionPane.INFORMATION_MESSAGE);}

    private void startCount(boolean requested){
        if(!pageable||!available||saving||totalRows>=0)return;if(countWorker!=null&&!countWorker.isDone()){if(requested)cancelCount(true);return;}
        boolean cheap=federated!=null||QueryPaging.cheapCount(viewSql);if(requested&&!cheap&&!confirm.test("Conteo exacto",tr("Esta consulta puede requerir un conteo costoso en el servidor y se cancelará automáticamente después de 20 segundos. ¿Continuar?"))){pendingLastPage=false;return;}
        if(requested)cancelPrefetch();int generation=++countGeneration;String source=viewSql;List<Object> parameters=List.copyOf(viewParameters);UiLanguage.text(status,UiLanguage.key("Calculando total…"));updateCount();
        var cancellation=federated==null?null:new JdbcSession.QueryCancellation();federatedCountCancellation=cancellation;
        BackgroundOperations.Operation operation=BackgroundOperations.create(BackgroundOperations.Kind.COUNT,tr("Contar filas"),federated==null?origin.profile().name():federated.sources(),()->{if(cancellation!=null)cancellation.request();else{SwingWorker<Long,Void> active=countWorker;if(active!=null)active.cancel(true);cancelLease(countLease);}},()->SwingUtilities.invokeLater(()->startCount(true)),federated==null?25:BackgroundOperations.timeoutSeconds());countOperation=operation;
        countWorker=new SwingWorker<>(){
            protected Long doInBackground()throws Exception{operation.awaitTurn();if(federated!=null){try{return federated.count(cancellation);}finally{cancellation.awaitCleanup();}}try(JdbcSession.ReadLease lease=origin.borrowReadOnly(requested?15_000:5_000)){countLease=lease;prepareReadContext(lease.session());return lease.session().countRows(source,parameters,20);}finally{countLease=null;}}
            protected void done(){
                if(generation!=countGeneration)return;boolean openLast=pendingLastPage;pendingLastPage=false;
                try{totalRows=get();operation.complete(totalRows+tr(" filas"));estimatedRows=Math.max(estimatedRows,totalRows);UiLanguage.text(status,UiLanguage.key("Total calculado: "),totalRows,UiLanguage.key(" filas"));}
                catch(Exception error){Throwable cause=root(error);if(isCancellation(cause))operation.cancelled(tr("Conteo cancelado"));else{operation.fail(cause);String message=cause instanceof java.sql.SQLTimeoutException||java.util.Objects.toString(cause.getMessage(),"").toLowerCase(java.util.Locale.ROOT).contains("timeout")?tr("El conteo superó 20 segundos y fue cancelado. Puedes continuar navegando con la estimación."):tr("No se pudo calcular el total: ")+java.util.Objects.toString(cause.getMessage(),cause.getClass().getSimpleName());UiLanguage.text(status,UiLanguage.key(message));changed.accept(message);}openLast=false;}
                finally{countWorker=null;countOperation=null;federatedCountCancellation=null;updateCount();}
                if(openLast)SwingUtilities.invokeLater(QueryResultPanel.this::loadLastPage);
            }
        };countWorker.execute();updateCount();
    }
    private void cancelCount(boolean report){
        if(federatedCountCancellation!=null)federatedCountCancellation.request();
        countTimer.stop();pendingLastPage=false;SwingWorker<Long,Void> worker=countWorker;if(worker==null||worker.isDone())return;countGeneration++;if(countOperation!=null){countOperation.cancelled(tr("Conteo cancelado"));countOperation=null;}worker.cancel(true);cancelLease(countLease);countWorker=null;if(report){UiLanguage.text(status,UiLanguage.key("Conteo cancelado"));changed.accept(tr("Conteo cancelado"));}updateCount();
    }
    private void resetTotal(){cancelCount(false);totalRows=-1;estimatedRows=0;pendingLastPage=false;updateCount();}
    private void scheduleCount(){if(totalRows<0&&pageable&&QueryPaging.cheapCount(viewSql))countTimer.restart();}
    private int cacheLimit(){long available=memoryHeadroom();return available<96L*1024*1024?2:available<384L*1024*1024?3:4;}
    private static long memoryHeadroom(){Runtime runtime=Runtime.getRuntime();return Math.max(0,runtime.maxMemory()-(runtime.totalMemory()-runtime.freeMemory()));}
    private boolean canPrefetch(){
        if(federated!=null)return false;
        if(!pageable||!available||saving||hasChanges()||prefetchWorker!=null&&!prefetchWorker.isDone())return false;
        long estimate=(long)Math.max(1,pageSize)*Math.max(1,viewColumns.size())*96L*2L;
        return model.definition().timing().totalMillis()<4_000&&memoryHeadroom()>Math.max(48L*1024*1024,estimate);
    }
    private void schedulePrefetch(){
        prefetchTimer.stop();if(!canPrefetch())return;long latency=model.definition().timing().totalMillis();prefetchTimer.setInitialDelay((int)Math.max(250,Math.min(1_500,200+latency*2)));prefetchTimer.restart();
    }
    private void cancelPrefetch(){
        prefetchTimer.stop();prefetchGeneration++;SwingWorker<List<PrefetchedPage>,Void> worker=prefetchWorker;if(prefetchOperation!=null){prefetchOperation.cancelled(tr("Precarga obsoleta"));prefetchOperation=null;}if(worker!=null&&!worker.isDone())worker.cancel(true);cancelLease(prefetchLease);prefetchWorker=null;prefetchLease=null;
    }
    private void prefetchPages(){
        if(!canPrefetch())return;List<PageKey> requested=new java.util.ArrayList<>(2);long nextOffset=pageOffset+model.dataRowCount();
        if(model.definition().truncated()){PageKey nextKey=new PageKey(nextOffset,pageSize);if(!pageCache.containsKey(nextKey))requested.add(nextKey);}
        if(pageOffset>0){PageKey previousKey=new PageKey(Math.max(0,pageOffset-pageSize),pageSize);if(!pageCache.containsKey(previousKey)&&(previousKey.offset()<=100_000||pageAnchors.containsKey(previousKey)))requested.add(previousKey);}
        if(requested.isEmpty())return;int generation=++prefetchGeneration;String source=viewSql;List<Object> parameters=List.copyOf(viewParameters);List<QueryPaging.Order> order=seekOrder();Map<PageKey,PageAnchor> anchors=new LinkedHashMap<>();for(PageKey key:requested){PageAnchor anchor=key.offset()==0?new PageAnchor(order,List.of()):pageAnchors.get(key);if(anchor!=null)anchors.put(key,anchor);}
        BackgroundOperations.Operation operation=BackgroundOperations.create(BackgroundOperations.Kind.PREFETCH,tr("Precargar páginas"),origin.profile().name(),()->{SwingWorker<List<PrefetchedPage>,Void> active=prefetchWorker;if(active!=null)active.cancel(true);cancelLease(prefetchLease);},null,Math.min(15,BackgroundOperations.timeoutSeconds()));prefetchOperation=operation;
        prefetchWorker=new SwingWorker<>(){
            protected List<PrefetchedPage> doInBackground()throws Exception{
                operation.awaitTurn();
                try(JdbcSession.ReadLease lease=origin.borrowReadOnly(750)){
                    prefetchLease=lease;prepareReadContext(lease.session());List<PrefetchedPage> pages=new java.util.ArrayList<>();for(PageKey key:requested){if(isCancelled())break;PageAnchor anchor=anchors.get(key);LoadedPage loaded=executePage(lease.session(),source,parameters,key.size(),key.offset(),order,anchor);pages.add(new PrefetchedPage(key,loaded.result(),loaded.keyset()));}return pages;
                }finally{prefetchLease=null;}
            }
            protected void done(){
                if(generation!=prefetchGeneration)return;try{List<PrefetchedPage> pages=get();for(PrefetchedPage page:pages){pageCache.put(page.key(),page.result());if(page.keyset())keysetPages.add(page.key());else keysetPages.remove(page.key());rememberNextAnchor(page.key().offset(),page.key().size(),page.result(),order);}operation.complete(pages.size()+tr(" páginas"));}catch(Exception error){if(isCancellation(error))operation.cancelled(tr("Precarga cancelada"));else operation.fail(root(error));}finally{prefetchWorker=null;prefetchOperation=null;updateCount();}
            }
        };prefetchWorker.execute();
    }

    private void openPageNumber(){
        if(!pageable||saving)return;try{long page=Long.parseLong(pageNumber.getText().trim());if(page<1)throw new NumberFormatException();long offset=Math.multiplyExact(page-1L,pageSize);if(totalRows>=0&&offset>=Math.max(totalRows,1))throw new NumberFormatException();
            if(offset>100_000&&!pageAnchors.containsKey(new PageKey(offset,pageSize))&&!confirm.test("Abrir página",tr("Ir directamente a una página profunda puede ser lento porque todavía no existe un cursor para esa posición. ¿Continuar?"))){updateCount();return;}loadPage(offset,pageSize);
        }catch(ArithmeticException|NumberFormatException error){JOptionPane.showMessageDialog(DialogPosition.owner(this),totalRows>=0?tr("Escribe una página entre 1 y ")+Math.max(1,(totalRows+pageSize-1)/pageSize)+".":tr("Escribe un número de página válido."));updateCount();}
    }
    private void openLastPage(){if(totalRows<0){pendingLastPage=true;startCount(true);return;}loadLastPage();}
    private void loadLastPage(){
        if(totalRows<0||!available||saving||!pageable)return;long offset=totalRows==0?0:((totalRows-1)/pageSize)*pageSize;if(offset==pageOffset)return;if(federated!=null){loadPage(offset,pageSize);return;}PageKey key=new PageKey(offset,pageSize);QueryResult cached=pageCache.get(key);if(cached!=null){showPage(cached,offset,pageSize,keysetPages.contains(key));return;}
        if(!confirmDiscard())return;cancelCount(false);cancelPrefetch();start();UiLanguage.text(status,UiLanguage.key("Cargando última página…"));
        new SwingWorker<LoadedPage,Void>(){
            protected LoadedPage doInBackground()throws Exception{
                return inResultContext(() -> {
                List<QueryPaging.Order> order=seekOrder();if(!order.isEmpty())try{int rows=(int)Math.max(1,totalRows-offset);QueryResult reverse=origin.executeSeekPage(viewSql,viewParameters,rows,viewColumns,QueryPaging.reverse(order),List.of());List<List<Object>> values=new java.util.ArrayList<>(reverse.rows());java.util.Collections.reverse(values);return new LoadedPage(reverse.withRows(values,false).withContext(viewEditing,viewOrigins),true);}catch(IllegalArgumentException error){}catch(java.sql.SQLException error){String state=java.util.Objects.toString(error.getSQLState(),"");if(state.startsWith("08")||state.equals("57014")||state.equalsIgnoreCase("HY008"))throw error;}
                QueryResult fallback=origin.executePage(viewSql,viewParameters,pageSize,offset);return new LoadedPage(!viewSql.equals(sql)&&viewEditing!=null?fallback.withContext(viewEditing,viewOrigins):fallback,false);
                });
            }
            protected void done(){try{LoadedPage loaded=get();pageCache.put(key,loaded.result());if(loaded.keyset())keysetPages.add(key);showPage(loaded.result(),offset,pageSize,loaded.keyset());}catch(Exception error){showError(root(error),"No se pudo cargar la última página");}finally{end();}}
        }.execute();
    }
    private void restorePageChoice(){changingPageSize=true;String value=""+pageSize;boolean present=false;for(int i=0;i<pageSizeChoice.getItemCount();i++)if(value.equals(pageSizeChoice.getItemAt(i)))present=true;if(!present)pageSizeChoice.insertItemAt(value,0);pageSizeChoice.setSelectedItem(value);changingPageSize=false;}
    private void scheduleServerView(ResultGridActions.ViewState state){if(!serverView)return;pendingView=state;viewTimer.restart();}
    private void applyServerView(){
        if(!serverView||pendingView.equals(activeView))return;if(saving||hasChanges()){viewTimer.restart();return;}
        try{
            List<ResultQuery.Filter> filters=new java.util.ArrayList<>();
            for(var entry:pendingView.filters().entrySet())filters.add(resultFilter(entry.getKey(),entry.getValue()));
            List<ResultQuery.Sort> sorts=pendingView.sorts().stream().filter(key->key.getSortOrder()!=SortOrder.UNSORTED).map(key->new ResultQuery.Sort(key.getColumn(),key.getSortOrder()==SortOrder.DESCENDING)).toList();
            ResultQuery.Prepared prepared=ResultQuery.prepare(sql,origin.profile().type(),viewColumns,viewTypes,pendingView.search(),filters,sorts);
            String previousSql=viewSql;List<Object> previousParameters=viewParameters;ResultGridActions.ViewState previousView=activeView;
            activeView=pendingView;viewSql=prepared.sql();viewParameters=prepared.parameters();resetTotal();resetPagingState();
            loadPage(0,pageSize,(fresh,error)->{if(error!=null){viewSql=previousSql;viewParameters=previousParameters;activeView=previousView;resetTotal();resetPagingState();scheduleCount();showError(error,"No se pudo aplicar el filtro u orden");}},false);
        }catch(Exception error){showError(error,"No se pudo aplicar el filtro u orden");}
    }
    private static ResultQuery.Filter resultFilter(int column,ResultGridActions.Filter filter){
        return new ResultQuery.Filter(column,resultCondition(filter.first()),ResultQuery.Junction.valueOf(filter.junction().name()),resultCondition(filter.second()),filter.caseSensitive());
    }
    private static ResultQuery.Condition resultCondition(ResultGridActions.Condition condition){return condition==null?null:new ResultQuery.Condition(ResultQuery.Operator.valueOf(condition.operator().name()),condition.value());}
    private List<QueryPaging.Order> seekOrder(){
        if(viewEditing==null||viewEditing.targets().size()!=1)return List.of();QueryEditSupport.Target source=viewEditing.targets().get(0);if(source.keys().isEmpty())return List.of();
        List<QueryPaging.Order> result=new java.util.ArrayList<>();
        if(!activeView.sorts().isEmpty())for(RowSorter.SortKey key:activeView.sorts())if(key.getSortOrder()!=SortOrder.UNSORTED)result.add(new QueryPaging.Order(key.getColumn(),key.getSortOrder()==SortOrder.DESCENDING));
        else{QueryPaging.OrderAnalysis original=QueryPaging.order(sql,viewColumns);if(!original.supported())return List.of();result.addAll(original.orders());}
        for(int key:source.keys()){if(key<0||key>=viewColumns.size())return List.of();if(result.stream().noneMatch(item->item.column()==key))result.add(new QueryPaging.Order(key,false));}
        Set<Integer> unique=new LinkedHashSet<>();for(QueryPaging.Order item:result)if(item.column()<0||item.column()>=viewTypes.size()||!unique.add(item.column())||!QueryPaging.comparable(viewTypes.get(item.column())))return List.of();
        return List.copyOf(result);
    }
    private boolean initialKeysetReady(List<QueryPaging.Order> order){
        if(order.isEmpty()||!activeView.sorts().isEmpty())return false;QueryPaging.OrderAnalysis original=QueryPaging.order(sql,viewColumns);return original.present()&&original.supported()&&original.orders().equals(order);
    }
    private LoadedPage executeViewPage(int size,long offset)throws java.sql.SQLException{
        List<QueryPaging.Order> order=seekOrder();PageAnchor anchor=offset==0?new PageAnchor(order,List.of()):pageAnchors.get(new PageKey(offset,size));return executePage(origin,viewSql,viewParameters,size,offset,order,anchor);
    }
    private LoadedPage executePage(JdbcSession source,String sourceSql,List<Object> parameters,int size,long offset,List<QueryPaging.Order> order,PageAnchor anchor)throws java.sql.SQLException{
        if(!order.isEmpty()&&anchor!=null&&anchor.order().equals(order))try{
            QueryResult fresh=source.executeSeekPage(sourceSql,parameters,size,viewColumns,order,anchor.values());
            return new LoadedPage(fresh.withContext(viewEditing,viewOrigins),true);
        }catch(IllegalArgumentException error){}catch(java.sql.SQLException error){String state=java.util.Objects.toString(error.getSQLState(),"");if(Thread.currentThread().isInterrupted()||state.startsWith("08")||state.equals("57014")||state.equalsIgnoreCase("HY008"))throw error;}
        QueryResult fresh=source.executePage(sourceSql,parameters,size,offset);return new LoadedPage(!sourceSql.equals(sql)&&viewEditing!=null?fresh.withContext(viewEditing,viewOrigins):fresh,false);
    }
    private void resetPagingState(){cancelPrefetch();pageCache.clear();pageAnchors.clear();keysetPages.clear();keysetActive=false;}
    private void rememberNextAnchor(long offset,int size,QueryResult result,List<QueryPaging.Order> order){
        if(order.isEmpty()||result.rows().isEmpty()||!result.truncated())return;List<Object> row=result.rows().get(result.rows().size()-1),values=new java.util.ArrayList<>();
        for(QueryPaging.Order item:order){if(item.column()>=row.size()||row.get(item.column())==null)return;values.add(row.get(item.column()));}
        pageAnchors.put(new PageKey(offset+result.rows().size(),size),new PageAnchor(order,values));
    }
    private void loadPage(long offset,int size){loadPage(offset,size,(fresh,error)->{if(error!=null)showError(error,"No se pudo cargar la página");});}
    private void loadPage(long offset,int size,java.util.function.BiConsumer<QueryResult,Throwable> completion){
        loadPage(offset,size,completion,true);
    }
    private void loadPage(long offset,int size,java.util.function.BiConsumer<QueryResult,Throwable> completion,boolean useCache){
        if(federated!=null){loadFederatedPage(offset,size,false,completion);return;}
        if(!available||saving||!pageable){restorePageChoice();completion.accept(null,new IllegalStateException(tr("El resultado no está disponible para actualizarse.")));return;}
        if(!confirmDiscard()){restorePageChoice();completion.accept(null,new java.util.concurrent.CancellationException(tr("Actualización cancelada.")));return;}
        if(useCache){PageKey current=new PageKey(pageOffset,pageSize),requested=new PageKey(offset,size);pageCache.put(current,model.definition());QueryResult cached=pageCache.get(requested);if(cached!=null){showPage(cached,offset,size,keysetPages.contains(requested));completion.accept(cached,null);return;}}
        cancelCount(false);cancelPrefetch();
        start();UiLanguage.text(status,UiLanguage.key("Cargando página…"));int generation=++pageGeneration;
        pageWorker=new SwingWorker<LoadedPage,Void>() {
            protected LoadedPage doInBackground()throws Exception{return inResultContext(() -> executeViewPage(size,offset));}
            protected void done(){try{if(generation!=pageGeneration||disposed)return;LoadedPage loaded=get();PageKey key=new PageKey(offset,size);pageCache.put(key,loaded.result());if(loaded.keyset())keysetPages.add(key);else keysetPages.remove(key);showPage(loaded.result(),offset,size,loaded.keyset());completion.accept(loaded.result(),null);}catch(Exception error){if(generation==pageGeneration&&!disposed)completion.accept(null,root(error));}finally{if(generation==pageGeneration)pageWorker=null;restorePageChoice();end();}}
        };pageWorker.execute();
    }

    private void loadFederatedPage(long offset,int size,boolean reset,java.util.function.BiConsumer<QueryResult,Throwable> completion) {
        if(!available||saving||disposed){restorePageChoice();completion.accept(null,new IllegalStateException(tr("El resultado no está disponible para actualizarse.")));return;}
        cancelCount(false);
        var cancellation=new JdbcSession.QueryCancellation();
        var operation=BackgroundOperations.create(BackgroundOperations.Kind.QUERY,tr("Consulta entre conexiones"),federated.sources(),cancellation::request,null);
        federatedOperation=operation;
        federatedWorker=new SwingWorker<>(){
            protected FederatedLoaded doInBackground()throws Exception{
                try{
                    operation.awaitTurn();if(reset)federated.reset();
                    long actualOffset=offset;
                    var page=federated.page(offset,size,cancellation,branch->operation.progress(0,branch.session().profile().name()));
                    if(page.total()>=0 && actualOffset>0 && actualOffset>=page.total()){
                        actualOffset=page.total()==0?0:((page.total()-1)/size)*size;
                        page=federated.page(actualOffset,size,cancellation,branch->operation.progress(0,branch.session().profile().name()));
                    }
                    return new FederatedLoaded(page,actualOffset);
                }finally{cancellation.awaitCleanup();}
            }
            protected void done(){
                try{
                    if(disposed)return;
                    if(cancellation.requested())throw new java.util.concurrent.CancellationException();
                    var loaded=get();federatedPage=loaded.page();totalRows=federatedPage.total();estimatedRows=0;
                    showPage(federatedPage.result(),loaded.offset(),size,false);
                    operation.complete(federatedPage.result().rows().size()+tr(" filas"));completion.accept(federatedPage.result(),null);
                }catch(Exception error){Throwable cause=root(error);if(isCancellation(cause))operation.cancelled(tr("Consulta cancelada"));else operation.fail(cause);if(!disposed)completion.accept(null,cause);}
                finally{federatedWorker=null;federatedOperation=null;restorePageChoice();end();}
            }
        };start();UiLanguage.text(status,UiLanguage.key("Cargando página…"));federatedWorker.execute();
    }
    private void showPage(QueryResult fresh,long offset,int size,boolean keyset){
        showPage(fresh, offset, size, keyset, null);
    }
    private void showPage(QueryResult fresh, long offset, int size, boolean keyset, GridWriteReview approval) {
        long renderStarted = System.nanoTime();
        int horizontal = scroll.getHorizontalScrollBar().getValue();
        pageOffset = offset;
        pageSize = size;
        pagingRequested = true;
        keysetActive = keyset;
        estimatedRows = Math.max(estimatedRows, offset + fresh.rows().size() + (fresh.truncated() ? 1 : 0));
        if (!fresh.truncated()) totalRows = offset + fresh.rows().size();
        replaceResult(fresh, approval);
        stale = false;
        resize.accept(table);
        scroll.getViewport().setViewPosition(new Point(horizontal, 0));
        if (keyset) rememberNextAnchor(offset, size, fresh, seekOrder());
        setHint(fresh);
        setRenderMillis((System.nanoTime() - renderStarted) / 1_000_000L);
        scheduleCount();
        schedulePrefetch();
        loadReferences();
    }
    private void installVirtualPaging(){
        scroll.addMouseWheelListener(e->{if(e.getWheelRotation()>0)SwingUtilities.invokeLater(this::loadNextIfNeeded);});
        scroll.getVerticalScrollBar().addMouseListener(new MouseAdapter(){public void mouseReleased(MouseEvent e){loadNextIfNeeded();}});
        table.addKeyListener(new KeyAdapter(){public void keyReleased(KeyEvent e){if(e.getKeyCode()==KeyEvent.VK_PAGE_DOWN||e.getKeyCode()==KeyEvent.VK_DOWN)SwingUtilities.invokeLater(QueryResultPanel.this::loadNextIfNeeded);}});
    }
    private void loadNextIfNeeded(){
        if(!pageable||!available||saving||hasChanges()||!model.definition().truncated())return;
        JScrollBar bar=scroll.getVerticalScrollBar();int margin=Math.max(48,table.getRowHeight()*3);
        if(bar.isVisible()&&bar.getValue()+bar.getVisibleAmount()>=bar.getMaximum()-margin)loadPage(pageOffset+model.dataRowCount(),pageSize);
    }
    private void updateActions(){
        boolean editableContext=!disposed&&!stale&&target!=null&&!origin.profile().readOnly();
        boolean enabled=editableContext&&available&&!saving;
        boolean editing=editableContext&&edit.isSelected();
        // Temporarily block writes without removing the placeholder. Its removal would resort pending values.
        CellCursor cursor=currentCursor();edit.setEnabled(enabled);model.setEditable(enabled&&editing,(available||saving)&&editing);if(table.getSelectedRow()<0)restoreCursor(cursor);
        mode.setEnabled(enabled&&!stale);updatingMode=true;try{int index=edit.isSelected()?editTargets.indexOf(target)+1:0;mode.setSelectedIndex(Math.max(0,index));}finally{updatingMode=false;}
        addRow.setEnabled(enabled&&!stale&&edit.isSelected());save.setEnabled(enabled&&!stale&&edit.isSelected()&&hasChanges());discard.setEnabled(available&&!saving&&hasChanges());reload.setEnabled(available&&!saving&&replayable);
        if(federated!=null){
            edit.setEnabled(canEditFederatedRow());
            int selected=table.getSelectedRow();
            int row=selected<0?-1:table.convertRowIndexToModel(selected);
            var source=row<0||row>=federatedPage.sources().size()?null:federatedPage.sources().get(row);
            UiLanguage.tooltip(edit,UiLanguage.key(source==null?"Selecciona un registro."
                    :source.branch().session().profile().readOnly()?"La conexión de origen está configurada en solo lectura."
                    :source.target()==null?"Incluye la clave primaria completa de una sola tabla para editar."
                    :"Editar el registro en su conexión original"));
        }
        int row=table.getSelectedRow(),column=table.getSelectedColumn();
        setNull.setEnabled(canEditSelectedCell());
        referenceButton.setEnabled(available&&!saving&&column>=0&&hasReference(table.convertColumnIndexToModel(column))&&row>=0);
        updateCount();
    }
    private void rowSelectionChanged(boolean adjusting){
        updateActions();if(adjusting)return;
        int view=table.getSelectedRow(),current=view<0?-1:table.convertRowIndexToModel(view);
        if(current==activeModelRow)return;
        int previous=activeModelRow;activeModelRow=current;
        if(previous>=0)queueAutoSave(previous);
    }
    private void queueAutoSave(int row){
        autoSaveRows.add(row);if(autoSaveScheduled)return;autoSaveScheduled=true;
        SwingUtilities.invokeLater(()->{autoSaveScheduled=false;flushAutoSave();});
    }
    private void flushAutoSave(){
        if(saving||!canWrite()||autoSaveRows.isEmpty())return;
        int row=autoSaveRows.iterator().next();List<QueryEditSupport.RowChange> changes=model.changesForRow(row);
        if(changes.isEmpty()){autoSaveRows.remove(row);flushAutoSave();return;}
        if(!finishEditing())return;
        com.nexodb.db.GridWriteReview.Batch batch;
        try {
            batch = writeReview.batch(target, changes, true);
        } catch (SQLException error) {
            autoSaveRows.remove(row);
            handleWriteError(error);
            return;
        }
        start();UiLanguage.text(status,UiLanguage.key("Guardando la fila anterior…"));
        new SwingWorker<QueryEditSupport.BatchSaved,Void>(){
            protected QueryEditSupport.BatchSaved doInBackground()throws Exception{return batch.execute();}
            protected void done(){
                try{QueryEditSupport.BatchSaved saved=get();pendingCommit|=saved.pendingCommit();acceptUpdates(saved.rows());UiLanguage.text(status,UiLanguage.key(saved.pendingCommit()?"Fila aplicada · pendiente de Commit":"Fila guardada automáticamente"));changed.accept(tr(saved.pendingCommit()?"Fila aplicada · pendiente de Commit":"Fila guardada automáticamente"));}
                catch(Exception error){UiLanguage.text(status,UiLanguage.key("No se pudo guardar la fila; el cambio continúa pendiente."));handleWriteError(error);}
                finally{autoSaveRows.remove(row);end();SwingUtilities.invokeLater(()->flushAutoSave());}
            }
        }.execute();
    }
    private record CellCursor(int row,int column){}
    private void acceptUpdates(List<QueryEditSupport.RowChange> saved){
        CellCursor cursor=currentCursor();
        Point position=scroll.getViewport().getViewPosition();
        model.accept(saved);
        if(!cursor.equals(currentCursor()))restoreCursor(cursor);
        scroll.getViewport().setViewPosition(position);
    }
    private CellCursor currentCursor(){int row=table.getSelectedRow(),column=table.getSelectedColumn();return new CellCursor(row<0?-1:table.convertRowIndexToModel(row),column<0?-1:table.convertColumnIndexToModel(column));}
    private void restoreCursor(CellCursor cursor){
        if(cursor==null||cursor.row()<0||cursor.column()<0||cursor.row()>=model.getRowCount()||cursor.column()>=model.getColumnCount())return;
        int row=table.convertRowIndexToView(cursor.row()),column=table.convertColumnIndexToView(cursor.column());if(row<0||column<0)return;
        table.setRowSelectionInterval(row,row);table.setColumnSelectionInterval(column,column);
    }
    private void toggle(){
        if(federated!=null){edit.setSelected(false);editFederatedRow();return;}
        writeReview = null;
        if(!edit.isSelected()){finishEditing();updateActions();return;}
        if(!LicenseGate.ensure(this)){edit.setSelected(false);updateActions();return;}
        var selected = target;
        try {
            var review = GridWriteReview.prepare(origin, selected, namespace);
            boolean accepted = confirm.test("Habilitar edición de datos", origin.profile().name() + "\n"
                    + selected.qualifiedTable() + "\n" + tr("Podrás modificar, agregar o marcar filas para eliminar. Las filas modificadas se guardan al pasar a otra fila; Guardar aplica los demás cambios pendientes. ¿Habilitar edición?"));
            if (!accepted || !available || target != selected || !edit.isSelected()) {
                edit.setSelected(false);
                updateActions();
                return;
            }
            review.enable();
            writeReview = review;
            writeEnabled.run();
            setHint(model.definition());
            updateActions();
        } catch (SQLException error) {
            handleWriteError(error);
            edit.setSelected(false);
            updateActions();
        }
    }
    private boolean canWrite(){return available&&!saving&&!stale&&writeReview!=null&&target!=null&&!origin.profile().readOnly()&&edit.isSelected();}
    private boolean canEditFederatedRow() {
        int selected=table.getSelectedRow();
        if(federatedPage==null||selected<0||!available||saving||disposed||stale)return false;
        int row=table.convertRowIndexToModel(selected);
        return row<federatedPage.sources().size()&&federatedPage.sources().get(row).editable()
                &&federatedPage.sources().get(row).target().columns().stream().anyMatch(QueryEditSupport.Column::writable);
    }
    private void editFederatedRow() {
        if(!LicenseGate.ensure(this)||!canEditFederatedRow())return;
        int row=table.convertRowIndexToModel(table.getSelectedRow());
        var page=federatedPage;
        var source=page.sources().get(row);
        var values=FederatedRowEditor.request(this,source,page.result().columns());
        if(values==null||values.isEmpty()||page!=federatedPage||!canEditFederatedRow())return;
        if(!confirm.test("Guardar cambios en la base",source.branch().session().profile().name()+"\n"+source.target().qualifiedTable()+"\n"
                +tr("Se actualizará el registro seleccionado en esta conexión. ¿Guardar?")))return;
        if(page!=federatedPage||!source.editable())return;
        start();UiLanguage.text(status,UiLanguage.key("Guardando cambios…"));
        new SwingWorker<QueryEditSupport.BatchSaved,Void>(){
            protected QueryEditSupport.BatchSaved doInBackground()throws Exception{
                var review=GridWriteReview.prepare(source.branch().session(),source.target(),source.namespace());
                review.enable();
                return review.batch(source.target(),List.of(new QueryEditSupport.RowChange(row,source.original(),values)),false).execute();
            }
            protected void done(){
                try{
                    var saved=get();
                    if(disposed)return;
                    var updated=new java.util.ArrayList<>(source.original());
                    saved.rows().get(0).values().forEach(updated::set);
                    List<Object> current=java.util.Collections.unmodifiableList(updated);
                    var allRows=new java.util.ArrayList<>(page.result().rows());allRows.set(row,current);
                    var sources=new java.util.ArrayList<>(page.sources());
                    sources.set(row,new FederatedQuery.RowSource(source.branch(),source.target(),current,source.namespace()));
                    var fresh=page.result().withRows(allRows,page.result().truncated());
                    federatedPage=new FederatedQuery.Page(fresh,sources,page.total());
                    var cursor=currentCursor();var position=scroll.getViewport().getViewPosition();
                    replaceResult(fresh,null);restoreCursor(cursor);scroll.getViewport().setViewPosition(position);
                    String message=saved.pendingCommit()?tr("Cambio pendiente de Commit en %s",source.branch().session().profile().name())
                            :tr("Cambio guardado en %s",source.branch().session().profile().name());
                    UiLanguage.text(status,UiLanguage.key(message));changed.accept(message);
                }catch(Exception error){if(!disposed)handleWriteError(error);}
                finally{end();}
            }
        }.execute();
    }
    private boolean canEditSelectedCell(){int row=table.getSelectedRow(),column=table.getSelectedColumn();int modelRow=row<0?-1:table.convertRowIndexToModel(row);return canWrite()&&row>=0&&column>=0&&(modelRow>=0&&model.isNewRow(modelRow)||!target.keys().isEmpty())&&!model.isDeleted(modelRow)&&target.columns().get(table.convertColumnIndexToModel(column)).writable();}
    private boolean enableEditing(){return canWrite();}
    private boolean hasReference(int column){return references.stream().anyMatch(r->r.contains(column));}
    private void loadReferences(){
        int generation=++referenceGeneration;references=List.of();if(sql.isBlank()||origin==null||!origin.isOpen())return;
        QueryResult definition=model.definition();
        new SwingWorker<List<ForeignKeyLookup.Reference>,Void>(){
            protected List<ForeignKeyLookup.Reference> doInBackground()throws Exception{try(JdbcSession.ReadLease lease=origin.borrowReadOnly(5_000)){prepareReadContext(lease.session());return ForeignKeyLookup.describe(lease.session().connection(),definition);}}
            protected void done(){if(generation!=referenceGeneration||model.definition()!=definition)return;try{references=get();}catch(Exception unavailable){UiLanguage.tooltip(referenceButton,UiLanguage.key("No se pudieron leer las claves foráneas. Comprueba los permisos de metadatos."));}table.getTableHeader().repaint();table.repaint();updateActions();}
        }.execute();
    }
    private void loadEnumEditors(){
        int generation=++enumGeneration;
        for(int column=0;column<table.getColumnModel().getColumnCount();column++)table.getColumnModel().getColumn(column).setCellEditor(null);
        if(origin==null||!origin.isOpen()||target==null||(target.type()!=com.nexodb.model.DatabaseType.MYSQL&&target.type()!=com.nexodb.model.DatabaseType.MARIADB))return;
        QueryEditSupport.Target requested=target;
        new SwingWorker<Map<Integer,List<String>>,Void>(){
            protected Map<Integer,List<String>> doInBackground()throws Exception{
                String database=requested.table().schema();if(database==null||database.isBlank())database=requested.table().catalog();
                if(database==null||database.isBlank())return Map.of();
                Map<String,String> types=new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                try(JdbcSession.ReadLease lease=origin.borrowReadOnly(5_000)){
                    try(var statement=lease.session().connection().prepareStatement("SELECT COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")){
                        statement.setString(1,database);statement.setString(2,requested.table().name());
                        try(var rows=statement.executeQuery()){while(rows.next())types.put(rows.getString(1),rows.getString(2));}
                    }
                }
                Map<Integer,List<String>> choices=new LinkedHashMap<>();
                for(int column=0;column<requested.columns().size();column++){
                    List<String> values=enumChoices(types.get(requested.columns().get(column).sourceName()));if(!values.isEmpty())choices.put(column,values);
                }
                return choices;
            }
            protected void done(){
                if(generation!=enumGeneration||target!=requested)return;
                try{
                    for(var entry:get().entrySet())if(entry.getKey()<table.getColumnModel().getColumnCount()){
                        JComboBox<Object> choices=new JComboBox<>();choices.addItem(QueryEditSupport.DefaultValue.INSTANCE);entry.getValue().forEach(choices::addItem);
                        table.getColumnModel().getColumn(entry.getKey()).setCellEditor(new DefaultCellEditor(choices));
                    }
                }catch(Exception ignored){}
            }
        }.execute();
    }
    static List<String> enumChoices(String columnType){
        if(columnType==null)return List.of();String value=columnType.trim();
        if(value.length()<7||!value.regionMatches(true,0,"enum(",0,5)||value.charAt(value.length()-1)!=')')return List.of();
        try{return MysqlTableDesign.enumValues(value.substring(5,value.length()-1),false);}catch(IllegalArgumentException error){return List.of();}
    }
    private void openReference(int viewRow,int viewColumn){
        if(viewRow<0||viewColumn<0)return;int row=table.convertRowIndexToModel(viewRow),column=table.convertColumnIndexToModel(viewColumn);if(finishEditing())openReferenceModel(row,column);
    }
    private void openReferenceModel(int row,int column){
        if(!available||saving||row<0||row>=model.getRowCount())return;
        List<ForeignKeyLookup.Reference> matches=references.stream().filter(r->r.contains(column)).toList();if(matches.isEmpty())return;
        ForeignKeyLookup.Reference reference=matches.stream().filter(ForeignKeyLookup.Reference::complete).findFirst().orElse(matches.get(0));
        boolean writable=canWrite()&&!model.isDeleted(row)&&reference.complete()&&reference.parts().stream().allMatch(p->model.isCellEditable(row,p.column()));
        List<Object> values=new java.util.ArrayList<>();for(int i=0;i<model.getColumnCount();i++)values.add(model.getValueAt(row,i));
        Map<Integer,Object> chosen=new ForeignKeyLookupDialog(SwingUtilities.getWindowAncestor(this),origin,reference,values,column,writable).showSelection();
        if(chosen==null||!writable||!canWrite()||!confirm.test("Cambiar referencia",reference.childTable()+" → "+reference.parentTable()+"\n"+tr("Se actualizarán juntas las columnas de esta relación en el borrador. Pulsa Guardar para aplicar a la base. ¿Continuar?")))return;
        model.setReference(row,chosen);
    }
    private void editSelectedCell(){openOrEditCell(table.getSelectedRow(),table.getSelectedColumn(),null);}
    private void openOrEditCell(int row,int column,EventObject event){
        if(row<0||column<0)return;int modelRow=table.convertRowIndexToModel(row),modelColumn=table.convertColumnIndexToModel(column);
        if(federated!=null){table.changeSelection(row,column,false,false);if(canEditFederatedRow()){editFederatedRow();return;}}
        ResultCellEditorDialog.Kind kind=ResultCellEditorDialog.kind(model.jdbcType(modelColumn),model.getValueAt(modelRow,modelColumn));
        if(kind==ResultCellEditorDialog.Kind.PLAIN){editCell(row,column,event);return;}
        if(!finishEditing())return;table.changeSelection(row,column,false,false);
        boolean editable=canWrite()&&!model.isDeleted(modelRow)&&model.isCellEditable(modelRow,modelColumn);
        ResultCellEditorDialog.Outcome outcome=ResultCellEditorDialog.show(this,model.getColumnName(modelColumn),model.getValueAt(modelRow,modelColumn),model.jdbcType(modelColumn),editable);
        if(outcome.accepted()&&editable)model.setValueAt(outcome.value(),modelRow,modelColumn);
    }
    private void editCell(int row,int column,EventObject event){
        int modelRow=row<0?-1:table.convertRowIndexToModel(row);if(row<0||column<0||!canWrite()||modelRow<0||(!model.isNewRow(modelRow)&&target.keys().isEmpty())||!target.columns().get(table.convertColumnIndexToModel(column)).writable()||model.isDeleted(modelRow)||!enableEditing())return;
        if(table.isEditing()&&table.getEditingRow()==row&&table.getEditingColumn()==column)return;
        if(!finishEditing())return;
        table.changeSelection(row,column,false,false);
        if(table.editCellAt(row,column,event)){Component editor=table.getEditorComponent();JTextField field=editor instanceof JTextField text?text:editor instanceof JPanel panel&&panel.getComponentCount()>0&&panel.getComponent(0) instanceof JTextField text?text:null;if(field!=null){field.requestFocusInWindow();field.selectAll();}}
    }
    private void setSelectionValue(Object value){if(!canEditSelectedCell()||!finishEditing()||!enableEditing())return;if(!confirm.test("Cambiar valores seleccionados",target.qualifiedTable()+"\n"+tr("Se asignará %s a las celdas seleccionadas. La fila se guardará al cambiar de fila o al pulsar Guardar. ¿Continuar?",value==null?"NULL":value==QueryEditSupport.DefaultValue.INSTANCE?"DEFAULT":value.toString().isEmpty()?tr("cadena vacía"):value.toString())))return;model.setValues(grid.selectedRows(),grid.selectedColumns(),value);}
    private void pasteSelectionValue(String value){
        if(!canEditSelectedCell()||!finishEditing())return;
        int row=table.getSelectedRow(),column=table.getSelectedColumn();if(row<0||column<0)return;
        model.setValueAt(value,table.convertRowIndexToModel(row),table.convertColumnIndexToModel(column));
        changed.accept(tr("Valor pegado en la celda. Pulsa Guardar o cambia de fila para aplicarlo."));
    }
    private void requestDiscard(){if(!hasChanges()||confirm.test("Descartar cambios",tr("Se perderán %s cambios pendientes del resultado. Los datos de la base no se modificarán. ¿Descartar?",model.changeCount())))discardChanges();}
    void discardChanges(){cancelEditing();grid.clearChecked();model.discard();setHint(model.definition());}
    private void insertRow(boolean duplicate){
        if(!finishEditing()||!enableEditing())return;
        if(!confirm.test(duplicate?"Duplicar fila":"Agregar fila",target.qualifiedTable()+"\n"+tr(duplicate?"Se duplicará la fila seleccionada en el resultado. Se insertará al pulsar Guardar. ¿Continuar?":"Se agregará una fila al resultado. Se insertará al pulsar Guardar. ¿Continuar?")))return;
        int selected=table.getSelectedRow();if(duplicate&&selected<0)return;
        int row=model.insertRow(duplicate?table.convertRowIndexToModel(selected):null);grid.clearChecked();
        if(row>=0){int view=table.convertRowIndexToView(row);if(view>=0){table.setRowSelectionInterval(view,view);int column=0;while(column<table.getColumnCount()&&!model.isCellEditable(row,table.convertColumnIndexToModel(column)))column++;if(column<table.getColumnCount()){table.setColumnSelectionInterval(column,column);table.scrollRectToVisible(table.getCellRect(view,column,true));editCell(view,column,null);}}}
    }
    private void deleteRows(){if(!finishEditing()||!enableEditing())return;List<Integer> rows=grid.selectedRows();if(target.keys().isEmpty()&&rows.stream().anyMatch(row->!model.isNewRow(row))){UiLanguage.text(status,UiLanguage.key("La tabla no tiene clave primaria; solo puedes eliminar filas nuevas antes de guardarlas."));return;}if(rows.isEmpty()||!confirm.test("Marcar filas para eliminar",tr("Se marcarán %s filas para eliminar de %s. La eliminación se aplicará al pulsar Guardar. ¿Continuar?",rows.size(),target.qualifiedTable())))return;grid.clearChecked();model.deleteRows(rows);UiLanguage.text(status,UiLanguage.key("Filas marcadas para eliminar. Pulsa Guardar para aplicar o Cancelar para deshacer."));}
    private record SaveOutcome(QueryEditSupport.BatchSaved saved,QueryResult fresh,Exception refreshError){}
    private void save(){
        if(!LicenseGate.ensure(this))return;
        if(!available||saving||stale||!finishEditing())return;
        List<QueryEditSupport.RowChange> changes=model.changes();if(changes.isEmpty())return;
        if (!canWrite()) return;
        var selectedTarget = target;
        var approvedEditing = writeReview;
        com.nexodb.db.GridWriteReview.Batch batch;
        try { batch = approvedEditing.batch(selectedTarget, changes, false); }
        catch (SQLException error) { handleWriteError(error); return; }
        long deletes=changes.stream().filter(row->row.kind()==QueryEditSupport.ChangeKind.DELETE).count();
        long inserts=changes.stream().filter(row->row.kind()==QueryEditSupport.ChangeKind.INSERT).count();
        if(!confirm.test("Guardar cambios en la base",origin.profile().name()+"\n"+selectedTarget.qualifiedTable()+"\n"
                +tr("Se aplicarán %s actualizaciones, %s inserciones y %s eliminaciones. ¿Guardar en la base de datos?",
                        changes.size()-deletes-inserts,inserts,deletes)))return;
        if (!canWrite() || target != selectedTarget || writeReview != approvedEditing || !changes.equals(model.changes())) {
            UiLanguage.text(status, UiLanguage.key("Cambió el borrador de la cuadrícula. Pulsa Guardar para revisarlo otra vez."));
            return;
        }
        boolean refresh=changes.stream().anyMatch(row->row.kind()!=QueryEditSupport.ChangeKind.UPDATE||row.values().containsValue(QueryEditSupport.DefaultValue.INSTANCE));
        boolean keepEditing=edit.isSelected();
        start();UiLanguage.text(status,UiLanguage.key("Guardando cambios…"));
        new SwingWorker<SaveOutcome,Void>() {
            protected SaveOutcome doInBackground()throws Exception{
                var saved = batch.execute();
                if (refresh) {
                    try {
                        var fresh = inResultContext(() -> pagingRequested
                                ? executeViewPage(pageSize,pageOffset).result() : origin.executeEditable(sql,rowLimit.getAsInt()));
                        return new SaveOutcome(saved, fresh, null);
                    } catch (Exception error) {
                        return new SaveOutcome(saved, null, error);
                    }
                }
                return new SaveOutcome(saved, null, null);
            }
            protected void done(){
                try {
                    SaveOutcome outcome=get();QueryEditSupport.BatchSaved saved=outcome.saved();pendingCommit|=saved.pendingCommit();
                    if(outcome.fresh()!=null){resetTotal();resetPagingState();long renderStarted=System.nanoTime();replaceResult(outcome.fresh(),keepEditing?approvedEditing:null);estimatedRows=pageOffset+outcome.fresh().rows().size()+(outcome.fresh().truncated()?1:0);if(!outcome.fresh().truncated())totalRows=pageOffset+outcome.fresh().rows().size();resize.accept(table);setRenderMillis((System.nanoTime()-renderStarted)/1_000_000L);pageCache.put(new PageKey(pageOffset,pageSize),outcome.fresh());scheduleCount();loadReferences();}
                    else if(outcome.refreshError()!=null){grid.clearChecked();model.discard();stale=true;edit.setSelected(false);UiLanguage.text(status,UiLanguage.key("Los cambios se guardaron, pero no se pudo recargar el resultado. Pulsa Recargar."));showError(outcome.refreshError(),"No se pudo recargar el resultado");return;}
                    else acceptUpdates(saved.rows());
                    UiLanguage.text(status,UiLanguage.key(saved.pendingCommit()?"Cambio aplicado · pendiente de Commit":"Cambio guardado"));
                    changed.accept(tr(saved.pendingCommit()?"Cambio aplicado · pendiente de Commit":"Cambio guardado"));
                }catch(Exception error){UiLanguage.text(status,UiLanguage.key("No se guardaron los cambios. Puedes corregirlos o descartarlos."));handleWriteError(error);}
                finally{end();}
            }
        }.execute();
    }
    private void reload(){reloadResult(false,(fresh,error)->{if(error!=null&&!isCancellation(error))showError(error,"Error al ejecutar la consulta");});}
    void reloadForReport(java.util.function.BiConsumer<QueryResult,Throwable> completion){reloadResult(true,completion);}
    private void reloadResult(boolean report,java.util.function.BiConsumer<QueryResult,Throwable> completion){
        if(federated!=null){loadFederatedPage(pageOffset,pageSize,true,completion);return;}
        if(!available||saving||disposed||!replayable){completion.accept(null,new IllegalStateException(tr("El resultado no está disponible para actualizarse.")));return;}
        if(!confirmDiscard()){completion.accept(null,new java.util.concurrent.CancellationException(tr("Actualización cancelada.")));return;}
        GridWriteReview approval = canWrite() ? writeReview : null;
        if(pageable){resetTotal();resetPagingState();}
        String replay=target==null?sql:QueryEditSupport.qualifiedSelect(sql,target);
        String sourceSql = viewSql;
        List<Object> parameters = List.copyOf(viewParameters);
        long offset=pageOffset;int size=pageSize,generation=++reloadGeneration;
        List<QueryPaging.Order> order=seekOrder();PageAnchor anchor=offset==0?new PageAnchor(order,List.of()):pageAnchors.get(new PageKey(offset,size));
        startLocal();UiLanguage.text(status,UiLanguage.key("Recargando en una conexión auxiliar…"));
        BackgroundOperations.Operation operation=BackgroundOperations.create(report?BackgroundOperations.Kind.REPORT:BackgroundOperations.Kind.RELOAD,tr(report?"Actualizar reporte":"Recargar resultado"),origin.profile().name(),()->{SwingWorker<ReloadedResult,Void> active=reloadWorker;if(active!=null)active.cancel(true);cancelLease(reloadLease);},report?null:()->SwingUtilities.invokeLater(this::reload));reloadOperation=operation;
        reloadWorker=new SwingWorker<>() {
            protected ReloadedResult doInBackground() throws Exception {
                operation.awaitTurn();
                LoadedPage loaded;
                try (JdbcSession.ReadLease lease=origin.borrowReadOnly(15_000)) {
                    reloadLease=lease;
                    JdbcSession reader=lease.session();
                    prepareReadContext(reader);
                    if (approval != null) reader.invalidateEditMetadata();
                    if (!pageable) loaded = new LoadedPage(reader.executeEditable(replay,rowLimit.getAsInt()), false);
                    else if (approval == null) loaded = executePage(reader,sourceSql,parameters,size,offset,order,anchor);
                    else loaded = reloadEditablePage(reader,sourceSql,parameters,size,offset);
                } finally {
                    reloadLease=null;
                }
                return new ReloadedResult(loaded, approval != null && approval.isCurrent() ? approval : null);
            }
            protected void done(){
                if(generation!=reloadGeneration||disposed)return;
                try{
                    ReloadedResult reloaded=get();
                    QueryResult fresh=reloaded.page().result();
                    operation.complete(fresh.rows().size()+tr(" filas"));
                    if (pageable) {
                        showPage(fresh, offset, size, reloaded.page().keyset(), reloaded.approval());
                    } else {
                        long renderStarted = System.nanoTime();
                        replaceResult(fresh, reloaded.approval());
                        stale = false;
                        resize.accept(table);
                        setHint(fresh);
                        setRenderMillis((System.nanoTime() - renderStarted) / 1_000_000L);
                        loadReferences();
                    }
                    completion.accept(fresh,null);
                }
                catch(Exception error){Throwable cause=root(error);if(isCancellation(cause))operation.cancelled(tr("Actualización cancelada"));else operation.fail(cause);completion.accept(null,cause);}finally{reloadWorker=null;reloadOperation=null;endLocal();}
            }
        };reloadWorker.execute();
    }
    private LoadedPage reloadEditablePage(JdbcSession reader, String sourceSql,
                                          List<Object> parameters, int size, long offset) throws SQLException {
        if (sourceSql.equals(sql)) return new LoadedPage(reader.executePage(sql, size, offset), false);
        QueryResult fresh = reader.executePage(sourceSql, parameters, size, offset);
        // The filtered query can lose JDBC origins through its derived table.
        QueryResult source = reader.executeEditable(sql, 1);
        if (fresh.columns().equals(source.columns()) && fresh.jdbcTypes().equals(source.jdbcTypes())
                && fresh.hiddenColumns() == source.hiddenColumns()) {
            fresh = fresh.withContext(source.editing(), source.origins());
        }
        return new LoadedPage(fresh, false);
    }
    private static boolean isCancellation(Throwable error){while(error!=null){if(error instanceof java.util.concurrent.CancellationException)return true;error=error.getCause();}return false;}
    private static Throwable root(Throwable error){while(error.getCause()!=null)error=error.getCause();return error;}
    private static void cancelLease(JdbcSession.ReadLease lease){if(lease!=null)try{lease.session().cancel();}catch(java.sql.SQLException ignored){}}
    private void start(){saving=true;updateActions();busy.accept(true);}
    private void end(){saving=false;busy.accept(false);updateActions();schedulePrefetch();}
    private void startLocal(){saving=true;updateActions();}
    private void endLocal(){saving=false;updateActions();schedulePrefetch();}
    private boolean canUseContext() {
        if (sql.isBlank()) return true;
        var active = JdbcDatabaseContext.Namespace.capture(origin.connection());
        return namespace.equals(active) || canSwitchFrom(active);
    }

    private boolean canSwitchFrom(JdbcDatabaseContext.Namespace active) {
        return JdbcDatabaseContext.supportsUse(catalogType) && !namespace.catalog().isBlank()
                && !active.catalog().isBlank() && !namespace.catalog().equals(active.catalog());
    }

    private void prepareReadContext(JdbcSession reader) throws SQLException {
        var connection = reader.connection();
        var active = JdbcDatabaseContext.Namespace.capture(connection);
        if (JdbcDatabaseContext.supportsUse(catalogType)) {
            JdbcDatabaseContext.ensure(connection, catalogType, namespace.catalog());
        } else if (namespace.catalog().equals(active.catalog()) && !namespace.schema().isBlank()
                && !namespace.schema().equals(active.schema())) {
            connection.setSchema(namespace.schema());
        }
        requireResultContext(reader);
    }

    private void requireResultContext(JdbcSession session) throws SQLException {
        if (!namespace.equals(JdbcDatabaseContext.Namespace.capture(session.connection()))) {
            throw new SQLException(tr("No se pudo seleccionar la base o el esquema de este resultado."));
        }
    }

    @FunctionalInterface
    private interface ResultWork<T> { T run() throws SQLException; }

    private <T> T inResultContext(ResultWork<T> work) throws SQLException {
        var connection = origin.connection();
        synchronized (connection) {
            var previous = JdbcDatabaseContext.Namespace.capture(connection);
            boolean switched = canSwitchFrom(previous);
            try {
                if (switched) JdbcDatabaseContext.ensure(connection, catalogType, namespace.catalog());
                requireResultContext(origin);
                return work.run();
            } finally {
                if (switched) JdbcDatabaseContext.ensure(connection, catalogType, previous.catalog());
            }
        }
    }
    private void handleWriteError(Throwable error){
        Throwable failure = error instanceof java.util.concurrent.ExecutionException ? error.getCause() : error;
        if (failure instanceof GridWriteReview.StaleApproval
                || failure instanceof QueryEditSupport.WriteFailure) {
            autoSaveRows.clear();
            writeReview = null;
            cancelEditing();
            edit.setSelected(false);
            if (failure instanceof QueryEditSupport.WriteFailure uncertain) {
                stale = true;
                if (uncertain.outcome() == QueryEditSupport.WriteOutcome.APPLIED_SESSION_RESET_FAILED) model.discard();
            }
            updateActions();
            UiLanguage.text(status, UiLanguage.caption(failure.getMessage()));
            return;
        }
        Throwable cause=root(error);String message=Objects.toString(cause.getMessage(),cause.toString());String normalized=message.toLowerCase(java.util.Locale.ROOT);boolean permission=normalized.contains("denied")||normalized.contains("permission")||normalized.contains("privilege")||normalized.contains("not authorized")||normalized.contains("solo lectura")||normalized.contains("read-only")||normalized.contains("read only");if(permission){cancelEditing();edit.setSelected(false);model.setEditable(false);updateActions();UiLanguage.text(status,UiLanguage.key("No tienes permisos para modificar esta tabla. El cambio queda pendiente; puedes descartarlo."));long now=System.currentTimeMillis();if(!message.equals(lastWriteFailure)||now-lastWriteFailureAt>10_000){lastWriteFailure=message;lastWriteFailureAt=now;JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("El servidor rechazó el cambio por permisos insuficientes. Se desactivó la edición para evitar reintentos automáticos. Puedes descartar el cambio pendiente o solicitar permisos de escritura."),tr("Permisos insuficientes"),JOptionPane.WARNING_MESSAGE);}return;}showError(error,"No se pudo actualizar la fila");}
    private void showError(Throwable error,String title){while(error.getCause()!=null)error=error.getCause();JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr(title),JOptionPane.ERROR_MESSAGE);}
    private record ReferenceHeaderIcon(Icon base,Icon key) implements Icon{
        public int getIconWidth(){return key.getIconWidth()+(base==null?0:4+base.getIconWidth());}public int getIconHeight(){return Math.max(key.getIconHeight(),base==null?0:base.getIconHeight());}
        public void paintIcon(Component c,Graphics g,int x,int y){key.paintIcon(c,g,x,y);if(base!=null)base.paintIcon(c,g,x+key.getIconWidth()+4,y);}
    }
    private final class CellRenderer extends DefaultTableCellRenderer {
        private boolean arrow,reference;
        public Component getTableCellRendererComponent(JTable grid,Object value,boolean selected,boolean focus,int row,int column){
            int index=grid.convertRowIndexToModel(row);boolean marked=QueryResultPanel.this.grid!=null&&QueryResultPanel.this.grid.isMarked(index);
            super.getTableCellRendererComponent(grid,value,selected||marked,focus,row,column);
            Font font=grid.getFont().deriveFont(value==null||value==QueryEditSupport.DefaultValue.INSTANCE?Font.ITALIC:Font.PLAIN);
            if(model.isDeleted(index))font=font.deriveFont(java.util.Map.of(TextAttribute.STRIKETHROUGH,TextAttribute.STRIKETHROUGH_ON));setFont(font);
            int modelColumn=grid.convertColumnIndexToModel(column);boolean automatic=value==QueryEditSupport.DefaultValue.INSTANCE&&model.isNewRow(index)&&target!=null&&modelColumn<target.columns().size()&&target.columns().get(modelColumn).autoIncrement();
            setHorizontalAlignment(isNumericType(model.jdbcType(modelColumn)) || value instanceof Number
                    ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setText(value==null?"(NULL)":automatic?"(AUTO)":String.valueOf(value));
            boolean dirty=model.isChanged(index,grid.convertColumnIndexToModel(column)),dark=com.formdev.flatlaf.FlatLaf.isLafDark();
            if(!selected&&!marked){Color background=UIManager.getColor("Table.background");setBackground(model.isDeleted(index)?(dark?new Color(85,34,34):new Color(255,221,221)):model.isNewRow(index)?(dark?new Color(25,69,49):new Color(222,247,230)):dirty?(dark?new Color(83,67,22):new Color(255,243,190)):background);setForeground(UIManager.getColor("Table.foreground"));}
            arrow=row==grid.getSelectedRow()&&column==grid.getSelectedColumn();reference=arrow&&hasReference(grid.convertColumnIndexToModel(column));if(arrow)setBorder(BorderFactory.createCompoundBorder(getBorder(),BorderFactory.createEmptyBorder(0,0,0,reference?44:18)));
            boolean specialized=ResultCellEditorDialog.kind(model.jdbcType(grid.convertColumnIndexToModel(column)),value)!=ResultCellEditorDialog.Kind.PLAIN;
            setToolTipText(model.isDeleted(index)?tr("Fila pendiente de eliminar"):automatic?tr("MySQL generará este identificador automáticamente al guardar."):dirty?tr("Cambio sin guardar"):arrow?tr(specialized?"Doble clic para abrir el editor completo.":"Doble clic para editar; clic en ▾ para abrir el menú."):null);return this;
        }
        protected void paintComponent(Graphics graphics){super.paintComponent(graphics);if(arrow){graphics.setColor(getForeground());int x=getWidth()-12,y=getHeight()/2;graphics.drawLine(x-3,y-1,x,y+2);graphics.drawLine(x,y+2,x+3,y-1);if(reference)graphics.drawString("…",getWidth()-36,y+4);}}
    }

    static boolean isNumericType(int jdbcType) {
        return switch (jdbcType) {
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT, java.sql.Types.INTEGER,
                 java.sql.Types.BIGINT, java.sql.Types.DECIMAL, java.sql.Types.NUMERIC,
                 java.sql.Types.REAL, java.sql.Types.FLOAT, java.sql.Types.DOUBLE -> true;
            default -> false;
        };
    }
}
