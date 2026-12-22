package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import com.formdev.flatlaf.util.UIScale;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.FederatedQuery;
import com.nexodb.db.JdbcDatabaseContext;
import com.nexodb.db.QueryResult;
import com.nexodb.db.QueryPaging;
import com.nexodb.db.SqlColumnCompletion;
import com.nexodb.db.SqlJoinCompletion;
import com.nexodb.db.SqlTableAliases;
import com.nexodb.db.SqlExecutionPolicy;
import com.nexodb.db.SqlBackupService;
import com.nexodb.db.SqlImportService;
import com.nexodb.db.SqlWriteReview;
import com.nexodb.db.SqlSemanticInspection;
import com.nexodb.db.SqlRoutineSignatures;
import com.nexodb.model.DatabaseType;
import com.nexodb.reporting.ui.ReportDesignerPanel;
import com.nexodb.util.DataExporter;
import com.nexodb.util.SqlText;
import com.nexodb.util.SqlDraftStore;
import com.nexodb.util.SqlVocabulary;
import com.nexodb.util.SqlFiles;
import com.nexodb.util.QueryHistoryStore;
import com.nexodb.util.BackgroundOperations;
import com.nexodb.util.SqlSnippetStore;
import com.nexodb.util.SqlRefactor;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.TableColumn;
import javax.swing.text.DefaultEditorKit;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.nio.file.*;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

public final class QueryPanel extends JPanel {
    /** A query tab that can be persisted as a project file without copying text manually. */
    record ProjectQuery(SqlEditorPane pane, Path path, String title, String text, String diskHash) {}
    private Set<String> sqlKeywords = SqlVocabulary.base();
    private static final String SELECT_DATABASE = "Seleccione una base…";
    private static final String RESULT_PROPERTY = "nexodb.queryResult";
    private static final Pattern TABLE_NAME_PATTERN = Pattern.compile(
            "(?is)\\b(?:FROM|UPDATE|INTO|TABLE)\\s+((?:[`\"\\w$-]+\\.)?[`\"\\w$-]+)");
    private SqlEditorPane editor;
    private Supplier<List<JdbcSession>> queryConnections = () -> this.session == null ? List.of() : List.of(this.session);
    void setQueryConnections(Supplier<List<JdbcSession>> connections) { queryConnections = connections; }
    private SwingWorker<SqlRoutineSignatures.Resolution, Void> routineSignatureWorker;
    private final JTabbedPane queryTabs;
    private final boolean workspaceMode;
    private final CardLayout editorCards = new CardLayout();
    private final JPanel editorPages = new JPanel(editorCards);
    private final List<SqlEditorPane> queryEditors = new ArrayList<>();
    private static final class DocumentState {
        JdbcSession requiredSession;
        String requiredDatabase;
        Path path;
        String savedHash="",diskHash="",title="";
        boolean readOnly = true;
        boolean limitRows = true;
        int maxRows = 1000;
        int number;
        final JLabel label=new JLabel();
        SqlEditorSearchPanel editorView;
        JComponent tab;
        SwingWorker<SqlSemanticInspection.Report, Void> inspection;
        final QueryOutput output=new QueryOutput();

        void cancelInspection() {
            var pending = inspection;
            inspection = null;
            if (pending != null) pending.cancel(true);
        }
    }
    private static final class QueryOutput {
        final JTextArea messages = new JTextArea();
        final JScrollPane messagesScroll = new JScrollPane(messages);
        final JTabbedPane tabs = new JTabbedPane();

        QueryOutput() {
            messages.setEditable(false);
            messages.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            messages.setLineWrap(true);
            messages.setWrapStyleWord(true);
            var popup = messagesMenu(messages);
            messages.setComponentPopupMenu(popup);
            messagesScroll.setComponentPopupMenu(popup);
            messagesScroll.getViewport().setInheritsPopupMenu(true);
            UiLanguage.addTab(tabs, new Object[]{UiLanguage.key("Mensajes")}, IconFactory.of(IconFactory.Kind.INFO, 16), messagesScroll);
            tabs.putClientProperty("JTabbedPane.tabType", "card");
        }

        void clearResults() {
            for (int index = tabs.getTabCount() - 1; index >= 0; index--) {
                Component component = tabs.getComponentAt(index);
                if (component == messagesScroll) continue;
                if (component instanceof QueryResultPanel panel) panel.disposePanel();
                tabs.removeTabAt(index);
            }
        }
    }
    private final java.util.Map<SqlEditorPane,DocumentState> documents=new java.util.IdentityHashMap<>();
    private Consumer<String> toolHandler=name->{};
    private Consumer<SqlFiles.Large> largeSqlFileHandler = file -> {};
    private Consumer<Boolean> workspaceVisibility = visible -> {};
    private final JButton newQueryButton=new JButton(IconFactory.of(IconFactory.Kind.NEW_TAB,17));
    private final JButton openSqlButton=new JButton(IconFactory.of(IconFactory.Kind.FOLDER,17));
    private final JButton saveSqlButton=new JButton(IconFactory.of(IconFactory.Kind.SAVE,17));
    private final JButton undoButton=new JButton(IconFactory.of(IconFactory.Kind.UNDO,17)),redoButton=new JButton(IconFactory.of(IconFactory.Kind.REDO,17));
    private boolean fileBusy;
    private final QueryHistoryStore history=QueryHistoryStore.configured();
    private int activeQuery;
    private int querySequence;
    private boolean changingQuery;
    private final CardLayout outputLayout = new CardLayout();
    private final JPanel outputHost = new JPanel(outputLayout);
    private JTextArea messages;
    private JScrollPane messagesScroll;
    private JTabbedPane outputTabs;
    private final JSpinner maxRows = new JSpinner(new SpinnerNumberModel(1000, 1, 100000, 100));
    private final JCheckBox limitRows=UiLanguage.text(new JCheckBox("",true),UiLanguage.key("Limitar filas"));
    private final JCheckBox readOnly=UiLanguage.text(new JCheckBox("",true),UiLanguage.key("Solo lectura"));
    private java.util.function.BiPredicate<String,String> confirm=(title,message)->Confirmations.ask(this,title,message);
    private final JCheckBox autoCommit = new JCheckBox("Auto-commit", true);
    private final JButton execute = UiLanguage.text(new JButton(tr("Ejecutar")), UiLanguage.key("Ejecutar"));
    private final JButton cancel = UiLanguage.text(new JButton(tr("Cancelar")), UiLanguage.key("Cancelar"));
    private JButton formatButton, findButton;
    private final JButton commit = new JButton("Commit");
    private final JButton rollback = new JButton("Rollback");
    private final JButton export = UiLanguage.text(new JButton(tr("Exportar…")), UiLanguage.key("Exportar…"));
    private final JButton report = UiLanguage.text(new JButton(),UiLanguage.key("Reporte…"));
    private final JLabel state = UiLanguage.text(new JLabel(tr("Sin conexión")), UiLanguage.key("Sin conexión"));
    private final JLabel engineBadge = new JLabel();
    private final JLabel databaseLabel = new JLabel();
    private final JLabel namespaceValue = new JLabel() {
        @Override public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            return new Dimension(Math.min(size.width, database.getPreferredSize().width), size.height);
        }
    };
    private final JPanel namespaceViews = new JPanel(new CardLayout());
    private DatabaseType toolbarType = DatabaseType.GENERIC;
    private boolean transactionsSupported;
    private long databaseLoadGeneration;
    private final JComboBox<String> database = new JComboBox<>();
    private final JProgressBar progress = new SmoothProgressBar();
    private JSplitPane querySplit;
    private JPanel editorHost;
    private JSplitPane editorSplit;
    private SqlEditorPane splitPreview;
    private boolean editorSplitVisible;
    private final JButton splitEditorButton = UiLanguage.text(new JButton(), UiLanguage.key("Dividir editor"));
    private final JButton expandResults = UiLanguage.text(new JButton(), UiLanguage.key("Expandir resultados"));
    private boolean resultsExpanded;
    private JPanel connectionStatusBar;
    private JPanel commandBar;
    private JLabel editorPosition;
    private JPanel connectionStatusTrailing;
    private JLabel applicationStatusLabel;
    private final JPopupMenu completionPopup = new JPopupMenu();
    private final DefaultListModel<String> completionModel = new DefaultListModel<>();
    private final JList<String> completionList = new JList<>(completionModel);
    private final JScrollPane completionScroll = new JScrollPane(completionList);
    private final javax.swing.Timer completionTimer;
    private final Set<String> completionWords = new LinkedHashSet<>();
    private final Set<String> tableWords = new LinkedHashSet<>();
    private final Consumer<String> statusConsumer;
    private final Consumer<Boolean> busyConsumer;
    private Consumer<String> databaseChangeConsumer = name -> {};
    private java.util.function.BiConsumer<String,Runnable> postgresDatabaseSwitch;
    private boolean restoringPostgresSelection;
    private String requestedDatabase="";
    private JdbcSession session;
    private QueryResult currentResult;
    private SwingWorker<List<StatementOutcome>, String> worker;
    private SwingWorker<SqlWriteReview, Void> writeReviewWorker;
    private BackgroundOperations.Operation queryOperation;
    private JdbcSession.QueryCancellation queryCancellation;
    private boolean savingResult;
    private boolean queryRunning;
    private int externalBusy;
    private SqlColumnCompletion columnCompletion;
    private SqlJoinCompletion joinCompletion;
    private final java.util.Map<String,String> joinInsertions=new java.util.LinkedHashMap<>();
    private final java.util.Map<String,SqlColumnCompletion.Suggestion> columnInsertions=new java.util.LinkedHashMap<>();
    private SwingWorker<List<SqlColumnCompletion.Suggestion>,Void> columnWorker;
    private final Set<String> columnWords = new LinkedHashSet<>();
    private long completionGeneration, completionCatalogGeneration;
    private boolean loadingDatabaseScope;
    private DeferredCompletion deferredCompletion;

    private record DeferredCompletion(SqlEditorPane editor, String text, int caret, boolean forced) {}
    private QueryResultPanel.ColumnEditor columnEditor;
    private final SqlDraftStore drafts;
    private final javax.swing.Timer draftTimer;
    private final java.util.concurrent.ExecutorService draftWriter;
    private boolean restoringDraft, draftDirty, disposed;

    public QueryPanel(Consumer<String> statusConsumer, Consumer<Boolean> busyConsumer) {
        this(statusConsumer,busyConsumer,SqlDraftStore.configured());
    }
    QueryPanel(Consumer<String> statusConsumer, Consumer<Boolean> busyConsumer, SqlDraftStore drafts) {
        this(statusConsumer, busyConsumer, drafts, null);
    }

    QueryPanel(Consumer<String> statusConsumer, Consumer<Boolean> busyConsumer, SqlDraftStore drafts, JTabbedPane workspaceTabs) {
        super(new BorderLayout());
        workspaceMode = workspaceTabs != null;
        queryTabs = workspaceMode ? workspaceTabs : new SafeTabbedPane();
        this.statusConsumer = statusConsumer;
        this.busyConsumer = busyConsumer;
        this.drafts=drafts;
        draftWriter=drafts==null?null:java.util.concurrent.Executors.newSingleThreadExecutor(task->{Thread thread=new Thread(task,"nexodb-sql-draft");thread.setDaemon(true);return thread;});
        draftTimer=new javax.swing.Timer(700,event->saveDraftAsync());draftTimer.setRepeats(false);
        this.completionTimer = new javax.swing.Timer(180, e -> showCompletions(false));
        completionTimer.setRepeats(false);
        addSqlKeywords();
        setBorder(new EmptyBorder(0, 7, 5, 7));
        configureCompletionPopup();
        add(buildToolbar(), BorderLayout.NORTH);
        JPanel queries=new JPanel(new BorderLayout());editorHost=new JPanel(new BorderLayout());editorHost.add(editorBody(),BorderLayout.CENTER);queries.add(editorHost,BorderLayout.CENTER);
        // Wrapping avoids the JDK scroll-tab lifecycle race when the theme
        // is rebuilt while a detached query workspace is being previewed.
        if (!workspaceMode) queryTabs.setTabLayoutPolicy(JTabbedPane.WRAP_TAB_LAYOUT);
        queryTabs.putClientProperty("JTabbedPane.tabType", "card");
        UiLanguage.tooltip(newQueryButton,UiLanguage.key("Crear consulta o abrir una herramienta"));newQueryButton.setFocusable(false);newQueryButton.setMargin(new Insets(3,10,3,10));
        newQueryButton.addActionListener(event->newQueryMenu().show(newQueryButton,0,newQueryButton.getHeight()));
        JPanel tabActions=new JPanel(new FlowLayout(FlowLayout.LEFT,3,0));tabActions.setOpaque(false);tabActions.add(newQueryButton);queryTabs.putClientProperty("JTabbedPane.trailingComponent",tabActions);
        queryTabs.addChangeListener(event->changeQuery());
        querySplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, queries, outputHost) {
            @Override public void doLayout() {
                if (outputTabs != null && outputTabs.getSelectedComponent() instanceof QueryResultPanel result) {
                    int tabHeight = outputTabs.getFontMetrics(outputTabs.getFont()).getHeight()
                            + com.formdev.flatlaf.util.UIScale.scale(18);
                    int available = getHeight() - getInsets().bottom - getDividerSize();
                    int editorMinimum = com.formdev.flatlaf.util.UIScale.scale(105);
                    int maximum = Math.max(editorMinimum, available - result.minimumGridHeight() - tabHeight);
                    if (available > editorMinimum && getDividerLocation() > maximum) setDividerLocation(maximum);
                }
                super.doLayout();
            }
        };
        querySplit.setResizeWeight(0.55);
        querySplit.setDividerLocation(350);
        add(querySplit, BorderLayout.CENTER);
        add(buildConnectionStatusBar(), BorderLayout.SOUTH);
        restoringDraft=true;changingQuery=true;
        try {
            if(drafts!=null)drafts.loadWorkspace().ifPresent(workspace->{
                for(SqlDraftStore.Draft draft:workspace.tabs()){
                    String text=withoutStartupHeader(draft.text());SqlEditorPane pane=addQuery(text);
                    DocumentState info=documents.get(pane);if(!draft.path().isBlank())try{info.path=Path.of(draft.path());}catch(InvalidPathException ignored){}
                    info.savedHash=draft.savedHash();info.diskHash=draft.diskHash();info.title=draft.title();refreshTitle(pane);
                    pane.setCaretPosition(Math.max(0,Math.min(text.length(),draft.caret()-(draft.text().length()-text.length()))));
                }
                activeQuery=workspace.activeTab();
            });
        }catch(Exception error){statusConsumer.accept(tr("No se pudo recuperar el borrador SQL."));}
        finally{if(queryEditors.isEmpty())addQuery("");editor=queryEditors.get(activeQuery);showActiveQuery();changingQuery=false;restoringDraft=false;}
        showQueryOutput();
    }

    /** Releases query workers, result-grid prefetches and draft persistence when the panel leaves the UI. */
    public void disposePanel() {
        if (disposed) return;
        disposed = true;
        deferredCompletion = null;
        completionTimer.stop();
        draftTimer.stop();
        if (routineSignatureWorker != null) routineSignatureWorker.cancel(true);
        if (columnWorker != null && !columnWorker.isDone()) columnWorker.cancel(true);
        documents.values().forEach(DocumentState::cancelInspection);
        if (queryOperation != null) queryOperation.requestCancel();
        else if (worker != null && !worker.isDone()) worker.cancel(true);
        resultPanels().toList().forEach(QueryResultPanel::disposePanel);
        if (draftWriter != null) draftWriter.shutdownNow();
    }

    @Override public void removeNotify() {
        disposePanel();
        super.removeNotify();
    }

    private static String withoutStartupHeader(String text){
        for(String brand:List.of("AdisDB","NexoDB Studio"))for(String help:List.of("-- Selecciona una consulta o coloca el cursor dentro de ella y presiona Ctrl+Enter.","-- Select a query or place the cursor inside it and press Ctrl+Enter.")){
            String prefix="-- "+brand+"\n"+help+"\n\n";
            if(text.startsWith(prefix))return text.substring(prefix.length());
            prefix=prefix.replace("\n","\r\n");if(text.startsWith(prefix))return text.substring(prefix.length());
        }
        return text;
    }
    private SqlEditorPane addQuery(String sql){
        SqlEditorPane pane=new SqlEditorPane();configureEditor(pane);pane.setKeywords(sqlKeywords);pane.setDialect(session==null?com.nexodb.model.DatabaseType.GENERIC:session.profile().type());pane.restoreText(sql);
        queryEditors.add(pane);int number=++querySequence;
        DocumentState info=new DocumentState();info.number=number;documents.put(pane,info);
        outputHost.add(info.output.tabs, Integer.toString(number));
        info.output.tabs.addChangeListener(event -> {
            if (event.getSource() == outputTabs) updateSelectedResult();
        });
        info.editorView = editorViewWithFileDrop(pane);
        info.tab = workspaceMode ? new JPanel(new BorderLayout()) : info.editorView;
        if (workspaceMode) editorPages.add(info.editorView, Integer.toString(number));
        UiLanguage.addTab(queryTabs, new Object[]{UiLanguage.key("Consulta"), " ", number},
                IconFactory.of(IconFactory.Kind.SQL, 14), info.tab);
        JPanel label=new JPanel(new FlowLayout(FlowLayout.LEFT,3,0));label.setOpaque(false);
        info.label.setIcon(IconFactory.of(IconFactory.Kind.SQL, 13));
        info.label.setIconTextGap(5);
        label.add(info.label);
        JButton close = UiDesign.tabClose("Cerrar consulta");
        close.addActionListener(event -> closeQuery(pane));
        label.add(close);
        queryTabs.setTabComponentAt(queryTabs.indexOfComponent(info.tab), label);
        pane.getDocument().addDocumentListener(new DocumentListener(){private void changed(){refreshTitle(pane);scheduleDraft();if(pane==QueryPanel.this.editor){syncSplitPreview();updateActions();}}public void insertUpdate(DocumentEvent e){changed();}public void removeUpdate(DocumentEvent e){changed();}public void changedUpdate(DocumentEvent e){}});
        pane.onUndoStateChanged(this::updateEditorActions);
        pane.addCaretListener(event -> {
            scheduleDraft();
            if (pane == editor) updateEditorPosition();
        });
        refreshTitle(pane);
        return pane;
    }
    private boolean canChangeQuery(){return !fileBusy&&!savingResult&&!queryRunning&&externalBusy==0&&finishResultEditing()&&!savingResult;}
    private JComponent editorBody() {
        return workspaceMode ? editorPages : queryTabs;
    }

    private SqlEditorPane selectedQueryEditor() {
        Component selected = queryTabs.getSelectedComponent();
        for (SqlEditorPane pane : queryEditors) {
            if (documents.get(pane).tab == selected) return pane;
        }
        return null;
    }

    boolean workspaceQuerySelected() {
        return workspaceMode && selectedQueryEditor() != null;
    }

    private void placeActiveEditor() {
        if (!workspaceMode) return;
        DocumentState document = documents.get(editor);
        editorCards.show(editorPages, Integer.toString(document.number));
        if (getParent() == document.tab) return;
        Container previous = getParent();
        // Both pages live in the same window. A lightweight move keeps the result
        // components displayable and preserves their prefetches and edit state.
        document.tab.setComponentZOrder(this, 0);
        if (previous != null) {
            previous.revalidate();
            previous.repaint();
        }
        document.tab.revalidate();
        document.tab.repaint();
    }

    void showActiveQuery() {
        placeActiveEditor();
        queryTabs.setSelectedComponent(documents.get(editor).tab);
    }

    private void selectQuery(SqlEditorPane pane) {
        queryTabs.setSelectedComponent(documents.get(pane).tab);
    }

    private void changeQuery() {
        if (changingQuery) return;
        SqlEditorPane selected = selectedQueryEditor();
        if (selected == null || selected == editor) return;
        if (!canChangeQuery()) {
            changingQuery = true;
            try { showActiveQuery(); } finally { changingQuery = false; }
            return;
        }
        saveQueryOptions();
        editor = selected;
        activeQuery = queryEditors.indexOf(selected);
        placeActiveEditor();
        dismissCompletions();
        syncSplitPreview();
        restoreQueryOptions();
        showQueryOutput();
        scheduleDraft();
        updateEditorActions();
        editor.requestFocusInWindow();
    }
    private void closeQuery(SqlEditorPane pane){
        if(!canChangeQuery())return;
        if(isDirty(pane)){
            int answer=JOptionPane.showOptionDialog(DialogPosition.owner(this),tr("¿Guardar los cambios de esta consulta en un archivo SQL antes de cerrarla?"),tr("Cerrar consulta"),JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,new String[]{tr("Guardar"),tr("No guardar"),tr("Cancelar")},tr("Guardar"));
            if(answer==0){saveSql(pane,false,()->removeQuery(pane));return;}if(answer!=1)return;
        }
        removeQuery(pane);
    }
    private void removeQuery(SqlEditorPane pane){
        int index=queryEditors.indexOf(pane);if(index<0||!canChangeQuery())return;
        DocumentState closing = documents.get(pane);
        if (!resultPanels(closing.output.tabs).allMatch(QueryResultPanel::mayDiscardChanges)) return;
        boolean lastWorkspaceTab = workspaceMode && queryTabs.getTabCount() == 1;
        closing.cancelInspection();
        saveQueryOptions();
        boolean queryVisible = selectedQueryEditor() != null;
        changingQuery = true;
        try {
            queryEditors.remove(index);
            documents.remove(pane);
            if (queryEditors.isEmpty()) addQuery("");
            activeQuery = pane == editor ? Math.min(index, queryEditors.size() - 1) : queryEditors.indexOf(editor);
            editor = queryEditors.get(activeQuery);
            placeActiveEditor();
            if (queryVisible) showActiveQuery();
            queryTabs.remove(closing.tab);
            if (workspaceMode) editorPages.remove(closing.editorView);
        } finally {
            changingQuery = false;
        }
        restoreQueryOptions();
        syncSplitPreview();
        showQueryOutput();
        closing.output.clearResults();
        outputHost.remove(closing.output.tabs);
        scheduleDraft();
        if (lastWorkspaceTab) workspaceVisibility.accept(false);
    }
    private void scheduleDraft(){if(drafts!=null&&!restoringDraft){draftDirty=true;draftTimer.restart();}}
    private SqlDraftStore.Workspace draftSnapshot(){return new SqlDraftStore.Workspace(queryEditors.stream().map(pane->{DocumentState d=documents.get(pane);return new SqlDraftStore.Draft(pane.getText(),pane.getCaretPosition(),d.path==null?"":d.path.toString(),d.savedHash,d.diskHash,d.title);}).toList(),activeQuery);}
    private void saveDraftAsync(){
        if(drafts==null||!draftDirty)return;SqlDraftStore.Workspace snapshot=draftSnapshot();draftDirty=false;
        draftWriter.submit(()->{try{drafts.saveWorkspace(snapshot);}catch(Exception error){SwingUtilities.invokeLater(()->{draftDirty=true;statusConsumer.accept(tr("No se pudieron guardar automáticamente las consultas."));});}});
    }
    public boolean saveDraftBeforeClose(){
        if(fileBusy){statusConsumer.accept(tr("Espera a que termine la operación del archivo SQL."));return false;}
        draftTimer.stop();if(drafts==null)return true;SqlDraftStore.Workspace snapshot=draftSnapshot();
        try{draftWriter.submit(()->{drafts.saveWorkspace(snapshot);return null;}).get(5,java.util.concurrent.TimeUnit.SECONDS);draftDirty=false;return true;}
        catch(Exception error){return JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("No se pudo guardar el texto de las consultas. ¿Salir sin guardar el borrador?"),tr("Consultas sin guardar"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION;}
    }

    public void setSession(JdbcSession session) {
        setSession(session, true);
    }

    void detachInterruptedSession() {
        setSession(null, false);
    }

    private void setSession(JdbcSession session, boolean finishEditing) {
        boolean keepPostgresReadOnly = readOnly.isSelected() && this.session != null && session != null
                && this.session.profile().type() == DatabaseType.POSTGRESQL
                && this.session.profile().id().equals(session.profile().id());
        if (finishEditing && this.session != session) for (int i=0;i<outputTabs.getTabCount();i++)
            if(outputTabs.getComponentAt(i) instanceof QueryResultPanel panel && panel.isShowing()) panel.finishEditing();
        this.session = session;
        loadingDatabaseScope = session != null;
        deferredCompletion = null;
        databaseLoadGeneration++;
        toolbarType = session == null ? DatabaseType.GENERIC : session.profile().type();
        transactionsSupported = false;
        refreshToolbarScope();
        requestedDatabase="";
        readOnly.setSelected(session == null || session.profile().readOnly() || keepPostgresReadOnly);
        sqlKeywords=SqlVocabulary.base();for(SqlEditorPane pane:queryEditors){pane.setKeywords(sqlKeywords);pane.setDialect(session==null?com.nexodb.model.DatabaseType.GENERIC:session.profile().type());}if(splitPreview!=null){splitPreview.setKeywords(sqlKeywords);splitPreview.setDialect(session==null?DatabaseType.GENERIC:session.profile().type());syncSplitPreview();}
        completionGeneration++;completionCatalogGeneration++;
        if(columnWorker!=null)columnWorker.cancel(true);
        columnCompletion=session==null?null:new SqlColumnCompletion(session);
        joinCompletion=session==null?null:new SqlJoinCompletion(session);joinInsertions.clear();
        columnWords.clear();columnInsertions.clear();tableWords.clear();completionWords.clear();addSqlKeywords();completionPopup.setVisible(false);
        if (session == null) {
            UiLanguage.text(state, UiLanguage.key("Sin conexión"));
            database.removeAllItems();
        } else {
            UiLanguage.text(state, session.profile().name(), session.profile().readOnly() ? UiLanguage.key(" · solo lectura") : "");
            try { autoCommit.setSelected(session.getAutoCommit()); } catch (SQLException ignored) {}
            loadDatabases();
        }
        updateActions();
    }

    public void insertSql(String sql) {
        openNewQuery(sql);
    }

    /** Generated SQL always receives an independent buffer and is never executed here. */
    public boolean openNewQuery(String sql){
        if(!canChangeQuery())return false;
        saveQueryOptions();
        changingQuery=true;
        try{editor=addQuery(sql);activeQuery=queryEditors.size()-1;showActiveQuery();editor.setCaretPosition(0);syncSplitPreview();}
        finally{changingQuery=false;}
        restoreQueryOptions();
        dismissCompletions();showQueryOutput();scheduleDraft();updateEditorActions();
        workspaceVisibility.accept(true);
        editor.requestFocusInWindow();
        return true;
    }

    void setWorkspaceVisibilityHandler(Consumer<Boolean> handler) {
        workspaceVisibility = handler;
    }

    boolean openScopedQuery(String sql, JdbcSession origin) {
        return openScopedQuery(sql, origin, null);
    }

    boolean openScopedQuery(String sql, JdbcSession origin, String requiredDatabase) {
        if (!openNewQuery(sql)) return false;
        DocumentState document = documents.get(editor);
        document.requiredSession = origin;
        document.requiredDatabase = requiredDatabase;
        return true;
    }

    public void runSql(String sql) {
        if(openNewQuery(sql))executeSql();
    }

    public void executeCurrent() { executeSql(); }
    public void cancelCurrent() { dismissCompletionOrCancelSql(); }
    void setColumnEditor(QueryResultPanel.ColumnEditor editor){columnEditor=editor;}

    public void selectDatabase(String name) {
        if (name == null || name.isBlank() || session == null) return;
        requestedDatabase=name;
        selectRequestedDatabase();
    }

    private boolean selectRequestedDatabase(){
        if(requestedDatabase.isBlank()||session==null||database.getItemCount()<2)return false;
        if (fixedCatalog()) {
            requestedDatabase = "";
            return false;
        }
        if (!database.isEnabled()) return false;
        for (int i = 1; i < database.getItemCount(); i++) {
            if (usesSchemas() ? requestedDatabase.equals(database.getItemAt(i))
                    : requestedDatabase.equalsIgnoreCase(database.getItemAt(i))) {
                database.setSelectedIndex(i);
                requestedDatabase="";
                return true;
            }
        }
        database.addItem(requestedDatabase);
        database.setSelectedItem(requestedDatabase);
        requestedDatabase="";
        return true;
    }

    public String activeDatabase() {
        if (session != null && toolbarType == DatabaseType.POSTGRESQL) {
            try { return Objects.toString(session.connection().getCatalog(), session.profile().database()); }
            catch (SQLException unavailable) { return session.profile().database(); }
        }
        Object selected = database.getSelectedItem();
        return selected == null || SELECT_DATABASE.equals(selected.toString()) ? "" : selected.toString();
    }

    public void setDatabaseChangeConsumer(Consumer<String> consumer) {
        databaseChangeConsumer = consumer == null ? name -> {} : consumer;
    }

    void setPostgresDatabaseSwitch(java.util.function.BiConsumer<String,Runnable> switcher) {
        postgresDatabaseSwitch = switcher;
    }

    boolean canSwitchPostgresDatabase() {
        return canChangeQuery() && !hasPendingResultChanges();
    }

    public void setToolHandler(Consumer<String> handler){toolHandler=handler;}
    void setLargeSqlFileHandler(Consumer<SqlFiles.Large> handler) { largeSqlFileHandler = handler; }
    public String currentSql(){return editor==null?"":editor.getText();}
    public String analysisSql(){return editor==null?"":SqlText.selectedOrAll(editor);}
    public void setExternalBusy(boolean busy){externalBusy=Math.max(0,externalBusy+(busy?1:-1));updateActions();}
    public String aiContext(){
        String context="Motor: "+(session==null?"por especificar":session.profile().type())+"\nBase / esquema: "+activeDatabase()+"\nTablas conocidas (lista parcial):\n"+String.join("\n",tableWords.stream().limit(150).toList());
        if(currentResult!=null)context+="\nColumnas del resultado activo: "+String.join(", ",currentResult.columns());
        return context;
    }
    /** Snapshots ordered with the active result first; reporting never receives a database connection. */
    public List<com.nexodb.reporting.ReportData> reportSources(){
        return reportSources(outputTabs);
    }

    record ReportSource(Supplier<List<com.nexodb.reporting.ReportData>> snapshots, ReportDesignerPanel.SourceRefresher refresh) {}

    ReportSource currentReportSource() {
        JTabbedPane source = outputTabs;
        return new ReportSource(() -> reportSources(source), (name, completion) -> refreshReportSource(source, name, completion));
    }

    private List<com.nexodb.reporting.ReportData> reportSources(JTabbedPane source) {
        List<com.nexodb.reporting.ReportData> sources=new ArrayList<>();
        for(int i=0;i<source.getTabCount();i++)if(source.getComponentAt(i) instanceof QueryResultPanel grid){
            var data=reportData(source.getTitleAt(i),grid);
            if(source.getSelectedIndex()==i)sources.add(0,data);else sources.add(data);
        }
        return List.copyOf(sources);
    }
    private com.nexodb.reporting.ReportData reportData(String title,QueryResultPanel grid){QueryResult result=grid.result();return new com.nexodb.reporting.ReportData(title+(grid.hasChanges()?" · borrador":""),result.columns(),result.rows(),result.truncated());}
    private void refreshReportSource(JTabbedPane source,String sourceName,java.util.function.BiConsumer<com.nexodb.reporting.ReportData,Throwable> completion){
        String requested=java.util.Objects.toString(sourceName,"").replace(" · borrador","");
        for(int i=0;i<source.getTabCount();i++)if(source.getComponentAt(i) instanceof QueryResultPanel grid&&source.getTitleAt(i).equals(requested)){
            grid.reloadForReport((fresh,error)->{int current=source.indexOfComponent(grid);completion.accept(error==null&&current>=0?reportData(source.getTitleAt(current),grid):null,error);});return;
        }
        completion.accept(null,new IllegalStateException(tr("El resultado original ya no está disponible. Ejecuta nuevamente la consulta.")));
    }
    public JdbcSession currentSession(){return session;}
    public void undoCurrent(){if(editor!=null&&!fileBusy)editor.undoEdit();}
    public void redoCurrent(){if(editor!=null&&!fileBusy)editor.redoEdit();}
    public void showSnippetLibrary(){
        SqlSnippetStore store=SqlSnippetStore.configured();java.util.List<SqlSnippetStore.Snippet> snippets=new ArrayList<>(store.list());DefaultListModel<SqlSnippetStore.Snippet> model=new DefaultListModel<>();snippets.forEach(model::addElement);JList<SqlSnippetStore.Snippet> list=new JList<>(model);list.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object value,int index,boolean selected,boolean focus){super.getListCellRendererComponent(l,value,index,selected,focus);var item=(SqlSnippetStore.Snippet)value;setText(item.name()+(item.builtIn()?" · incluido":""));return this;}});JTextField name=new JTextField();SqlEditorPane sql=new SqlEditorPane();sql.setPreferredSize(new Dimension(580,260));
        Runnable select=()->{var item=list.getSelectedValue();name.setText(item==null?"":item.name());sql.restoreText(item==null?"":item.sql());name.setEditable(item==null||!item.builtIn());sql.setEditable(item==null||!item.builtIn());};list.addListSelectionListener(e->{if(!e.getValueIsAdjusting())select.run();});if(!snippets.isEmpty())list.setSelectedIndex(0);
        JButton add=new JButton(tr("Nuevo")),save=new JButton(tr("Guardar")),remove=new JButton(tr("Eliminar")),insert=new JButton(tr("Insertar")),close=new JButton(tr("Cerrar"));JDialog dialog=new CenteredDialog(SwingUtilities.getWindowAncestor(this),tr("Fragmentos SQL"),Dialog.ModalityType.APPLICATION_MODAL);add.addActionListener(e->{name.setText("");sql.restoreText("");name.setEditable(true);sql.setEditable(true);list.clearSelection();name.requestFocusInWindow();});save.addActionListener(e->{try{String n=name.getText().trim();if(n.isBlank()||sql.getText().isBlank())throw new IllegalArgumentException(tr("Escribe un nombre y el SQL."));var selected=list.getSelectedValue();if(selected!=null&&!selected.builtIn())snippets.remove(selected);snippets.removeIf(s->!s.builtIn()&&s.name().equalsIgnoreCase(n));var item=new SqlSnippetStore.Snippet(n,sql.getText(),false);snippets.add(item);store.save(snippets);model.clear();snippets.forEach(model::addElement);list.setSelectedValue(item,true);}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(dialog),error.getMessage(),tr("Fragmentos SQL"),JOptionPane.ERROR_MESSAGE);}});remove.addActionListener(e->{var selected=list.getSelectedValue();if(selected==null||selected.builtIn())return;snippets.remove(selected);try{store.save(snippets);model.removeElement(selected);}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(dialog),error.getMessage());}});insert.addActionListener(e->{var selected=list.getSelectedValue();if(selected==null)return;insertSnippet(selected.sql());dialog.dispose();});close.addActionListener(e->dialog.dispose());
        JPanel fields=new JPanel(new BorderLayout(4,4));fields.add(name,BorderLayout.NORTH);fields.add(new JScrollPane(sql),BorderLayout.CENTER);JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(add);buttons.add(save);buttons.add(remove);buttons.add(insert);buttons.add(close);JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JScrollPane(list),fields);split.setDividerLocation(210);dialog.add(split);dialog.add(buttons,BorderLayout.SOUTH);dialog.pack();dialog.setVisible(true);
    }
    private void insertSnippet(String text){if(editor==null)return;String selected=editor.getSelectedText();if(selected!=null&&!selected.isBlank())text=text.replace("${seleccion}",selected);editor.replaceSelection(text);int marker=editor.getText().indexOf("${",Math.max(0,editor.getCaretPosition()-text.length()));if(marker>=0){int end=editor.getText().indexOf('}',marker);if(end>marker)editor.select(marker,end+1);}editor.requestFocusInWindow();}
    public void renameIdentifier(){if(editor==null)return;String old=editor.getSelectedText();if(old==null||old.isBlank()){try{int at=editor.getCaretPosition(),start=javax.swing.text.Utilities.getWordStart(editor,at),end=javax.swing.text.Utilities.getWordEnd(editor,at);old=editor.getText(start,end-start);}catch(Exception ignored){old="";}}if(old.isBlank())return;String replacement=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nuevo nombre para ")+old+":",old);if(replacement==null||replacement.equals(old))return;try{String changed=SqlRefactor.renameIdentifier(editor.getText(),old,replacement.trim());int caret=editor.getCaretPosition();editor.editAtomically(()->{editor.selectAll();editor.replaceSelection(changed);editor.setCaretPosition(Math.min(caret,changed.length()));});}catch(IllegalArgumentException error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Renombrar identificador"),JOptionPane.ERROR_MESSAGE);}}
    private void updateEditorActions(){undoButton.setEnabled(editor!=null&&!fileBusy&&editor.canUndoEdit());redoButton.setEnabled(editor!=null&&!fileBusy&&editor.canRedoEdit());saveSqlButton.setEnabled(editor!=null&&!fileBusy);openSqlButton.setEnabled(!fileBusy);}
    boolean isDirty(SqlEditorPane pane){DocumentState info=documents.get(pane);return info!=null&&(info.savedHash.isEmpty()?!pane.getText().isEmpty():!SqlFiles.hash(pane.getText()).equals(info.savedHash));}
    private void refreshTitle(SqlEditorPane pane){
        DocumentState d=documents.get(pane);if(d==null)return;String mark=isDirty(pane)?" *":"";
        String name=d.path!=null?d.path.getFileName().toString():d.title;
        if(name.isBlank())UiLanguage.text(d.label,UiLanguage.key("Consulta")," ",d.number,mark);else UiLanguage.text(d.label,name,mark);
        int index=queryTabs.indexOfComponent(d.tab);if(index>=0){queryTabs.setTitleAt(index,d.label.getText());queryTabs.setToolTipTextAt(index,d.path==null?d.label.getText():d.path.toString());}
        updateEditorActions();
    }
    private static JMenuItem menuItem(JPopupMenu menu,String caption,IconFactory.Kind icon,String key,Runnable action){
        JMenuItem item=UiLanguage.text(new JMenuItem(tr(caption),IconFactory.of(icon,16)),UiLanguage.key(caption));if(key!=null)item.setAccelerator(KeyStroke.getKeyStroke(key));item.addActionListener(e->action.run());menu.add(item);return item;
    }
    private static JPopupMenu messagesMenu(JTextArea area) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copy = menuItem(menu, "Copiar selección", IconFactory.Kind.SQL, null, area::copy);
        JMenuItem selectAll = menuItem(menu, "Seleccionar todo", IconFactory.Kind.TABLE, null, area::selectAll);
        menu.addSeparator();
        JMenuItem clear = menuItem(menu, "Limpiar mensajes", IconFactory.Kind.DELETE, null, () -> area.setText(""));
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent event) {
                boolean hasMessages = area.getDocument().getLength() > 0;
                copy.setEnabled(area.getSelectionStart() != area.getSelectionEnd());
                selectAll.setEnabled(hasMessages);
                clear.setEnabled(hasMessages);
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent event) {}
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent event) {}
        });
        return menu;
    }
    JPopupMenu newQueryMenu(){
        JPopupMenu menu=new JPopupMenu();
        menuItem(menu,"Nueva consulta",IconFactory.Kind.ADD,"control T",()->openNewQuery(""));
        menuItem(menu,"Abrir archivo SQL…",IconFactory.Kind.FOLDER,"control O",this::openSqlFile);
        menu.addSeparator();
        menuItem(menu,"Constructor visual de consultas",IconFactory.Kind.TABLE,"control K",()->toolHandler.accept("builder"));
        menuItem(menu,"Diseñador de esquemas",IconFactory.Kind.SCHEMA,"control alt D",()->toolHandler.accept("designer"));
        menuItem(menu,"Buscar datos",IconFactory.Kind.SEARCH,"control shift D",()->toolHandler.accept("search"));
        menuItem(menu,"Diseñador de reportes",IconFactory.Kind.TABLE,null,()->toolHandler.accept("reports"));
        menuItem(menu,"Asistente de IA",IconFactory.Kind.SQL,null,()->toolHandler.accept("ai"));
        menuItem(menu,"Plan de ejecución",IconFactory.Kind.DIAGRAM,null,()->toolHandler.accept("plan"));
        menu.addSeparator();menuItem(menu,"Historial SQL",IconFactory.Kind.SQL,"control shift H",this::showHistory);return menu;
    }
    private JPopupMenu editorMenu(SqlEditorPane pane){
        JPopupMenu menu=new JPopupMenu();
        JMenuItem undo=menuItem(menu,"Deshacer",IconFactory.Kind.ROLLBACK,"control Z",pane::undoEdit),redo=menuItem(menu,"Rehacer",IconFactory.Kind.REFRESH,"control Y",pane::redoEdit);
        menu.addSeparator();menuItem(menu,"Cortar",IconFactory.Kind.EDIT,"control X",pane::cut);menuItem(menu,"Copiar",IconFactory.Kind.SQL,"control C",pane::copy);menuItem(menu,"Pegar",IconFactory.Kind.FOLDER,"control V",pane::paste);menuItem(menu,"Seleccionar todo",IconFactory.Kind.TABLE,"control A",pane::selectAll);
        menu.addSeparator();menuItem(menu,"Guardar consulta SQL…",IconFactory.Kind.SAVE,"control S",()->saveSql(pane,false,()->{}));
        menuItem(menu,"Seleccionar siguiente coincidencia",IconFactory.Kind.SEARCH,"control D",pane::selectNextOccurrence);
        menuItem(menu,"Insertar fragmento SQL…",IconFactory.Kind.ADD,"control J",this::showSnippetLibrary);
        menuItem(menu,"Firma de función…",IconFactory.Kind.INFO,"control shift SPACE",this::showRoutineSignature);
        menuItem(menu,"Renombrar identificador…",IconFactory.Kind.EDIT,"control alt R",this::renameIdentifier);
        JMenuItem inspect = menuItem(menu, "Inspeccionar SQL…", IconFactory.Kind.SEARCH, null, () -> inspectSql(pane));
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener(){public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e){inspect.setEnabled(!pane.getText().isBlank());undo.setEnabled(!fileBusy&&pane.canUndoEdit());redo.setEnabled(!fileBusy&&pane.canRedoEdit());}public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e){}public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e){}});return menu;
    }
    private void showRoutineSignature() {
        var origin = session;
        var pane = editor;
        if (origin == null || pane == null || !origin.supportsReadOnlySibling()) {
            statusConsumer.accept(tr("Conecta una base de datos para leer firmas."));
            return;
        }
        String sql = pane.documentText();
        if (sql.length() > 128_000) {
            statusConsumer.accept(tr("El documento supera el límite de análisis de firmas."));
            return;
        }
        int caret = pane.getCaretPosition();
        String database = activeDatabase();
        if (routineSignatureWorker != null) routineSignatureWorker.cancel(true);
        statusConsumer.accept(tr("Leyendo firmas del catálogo…"));
        routineSignatureWorker = new SwingWorker<>() {
            @Override protected SqlRoutineSignatures.Resolution doInBackground() throws Exception {
                try (var reader = origin.openAuxiliary(true)) {
                    if (!database.isBlank()) JdbcDatabaseContext.selectTaskTarget(reader, database);
                    return SqlRoutineSignatures.resolve(origin, reader, sql, caret);
                }
            }

            @Override protected void done() {
                if (routineSignatureWorker != this || isCancelled() || disposed) return;
                routineSignatureWorker = null;
                if (session != origin || editor != pane || !database.equals(activeDatabase())
                        || !sql.equals(pane.documentText()) || caret != pane.getCaretPosition()) {
                    statusConsumer.accept(tr("Cambió la consulta. Vuelve a buscar la firma."));
                    return;
                }
                try {
                    var answer = get();
                    statusConsumer.accept(tr("Lectura de firmas terminada."));
                    showRoutineSignatures(answer);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException failure) {
                    statusConsumer.accept(java.util.Objects.toString(failure.getCause().getMessage(),
                            tr("No se pudo consultar la firma.")));
                }
            }
        };
        routineSignatureWorker.execute();
    }

    private void showRoutineSignatures(SqlRoutineSignatures.Resolution answer) {
        String title = tr("Firmas del catálogo");
        if (answer.signatures().isEmpty()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("El catálogo no devolvió firmas de esta función."),
                    title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String[] headings = {tr("Firma"), tr("Tipo de retorno"), tr("Resolución")};
        var signatures = answer.signatures();
        var exact = answer.exact();
        var compatible = answer.compatible();
        var polymorphic = answer.polymorphic();
        var table = new JTable(new javax.swing.table.AbstractTableModel() {
            @Override public int getRowCount() { return signatures.size(); }
            @Override public int getColumnCount() { return headings.length; }
            @Override public String getColumnName(int column) { return headings[column]; }
            @Override public Object getValueAt(int row, int column) {
                var signature = signatures.get(row);
                return switch (column) {
                    case 0 -> signature.declaration();
                    case 1 -> signature.result();
                    default -> signature.equals(exact) ? tr("Coincidencia exacta")
                            : signature.equals(compatible) ? tr("Conversión implícita")
                            : signature.equals(polymorphic) ? tr("Tipo polimórfico resuelto") : tr("Candidata");
                };
            }
        });
        table.getAccessibleContext().setAccessibleName(title);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        GraphicsConfiguration display = getGraphicsConfiguration();
        int width = UIScale.scale(490);
        if (display != null) {
            Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(display);
            width = Math.min(width, Math.max(120, display.getBounds().width - insets.left - insets.right - UIScale.scale(84)));
        }
        var metrics = table.getFontMetrics(table.getFont());
        int outcomeWidth = Math.max(metrics.stringWidth(tr("Coincidencia exacta")),
                Math.max(metrics.stringWidth(tr("Conversión implícita")),
                        metrics.stringWidth(tr("Tipo polimórfico resuelto")))) + UIScale.scale(16);
        int returnWidth = UIScale.scale(104);
        table.getColumnModel().getColumn(0).setPreferredWidth(Math.max(UIScale.scale(126),
                width - outcomeWidth - returnWidth - UIScale.scale(16)));
        table.getColumnModel().getColumn(1).setPreferredWidth(returnWidth);
        table.getColumnModel().getColumn(2).setPreferredWidth(outcomeWidth);
        table.setPreferredScrollableViewportSize(new Dimension(width,
                Math.max(UIScale.scale(54), Math.min(UIScale.scale(128), table.getRowHeight() * signatures.size()))));
        var details = new JTextArea(4, 0);
        details.getAccessibleContext().setAccessibleName(tr("Detalles de la firma"));
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        table.getSelectionModel().addListSelectionListener(event -> {
            int row = table.getSelectedRow();
            if (event.getValueIsAdjusting() || row < 0) return;
            var signature = signatures.get(row);
            var text = new StringBuilder(signature.label());
            for (var parameter : signature.parameters()) {
                if (!parameter.optional() && !parameter.variadic()) continue;
                text.append('\n').append(parameter.name().isBlank() ? parameter.position() : parameter.name());
                text.append(" · ").append(tr(parameter.variadic() ? "Variádico" : "Valor predeterminado"));
            }
            details.setText(text.toString());
            details.setCaretPosition(0);
        });
        int selection = exact != null ? signatures.indexOf(exact)
                : compatible != null ? signatures.indexOf(compatible)
                : polymorphic != null ? signatures.indexOf(polymorphic) : 0;
        table.setRowSelectionInterval(selection, selection);
        table.scrollRectToVisible(table.getCellRect(selection, 0, true));

        String inferred = answer.arguments().isEmpty() ? tr("Sin argumentos") : String.join(", ", answer.arguments());
        String heading = tr("Tipos inferidos") + " · " + inferred;
        if (exact == null && compatible == null && polymorphic == null) heading += " · " + tr("Sin coincidencia inequívoca");
        var label = new JLabel(heading);
        label.setPreferredSize(new Dimension(width, label.getPreferredSize().height));
        label.setToolTipText(heading);
        label.getAccessibleContext().setAccessibleDescription(heading);
        var content = new JPanel(new BorderLayout(6, 8));
        content.add(label, BorderLayout.NORTH);
        content.add(new JScrollPane(table));
        content.add(new JScrollPane(details), BorderLayout.SOUTH);
        JOptionPane.showMessageDialog(DialogPosition.owner(this), content, title, JOptionPane.INFORMATION_MESSAGE);
    }

    private void inspectSql(SqlEditorPane pane) {
        inspectSql(pane, true);
    }

    private void inspectSql(SqlEditorPane pane, boolean allowSelection) {
        DocumentState state = documents.get(pane);
        if (disposed || state == null) return;
        String original = pane.documentText();
        var inspectedDocument = pane.getDocument();
        long revision = pane.textRevision();
        String selection = allowSelection ? pane.getSelectedText() : null;
        boolean selected = selection != null && !selection.isBlank();
        String script = selected ? selection : original;
        int start = selected ? pane.getSelectionStart() : 0;
        int line = pane.getDocument().getDefaultRootElement().getElementIndex(start) + 1;
        JdbcSession active = session;
        var dialect = active == null ? DatabaseType.GENERIC : active.profile().type();
        String database = activeDatabase();
        java.util.function.BooleanSupplier current = () -> !disposed && documents.get(pane) == state
                && pane.getDocument() == inspectedDocument && pane.textRevision() == revision
                && active == session && database.equals(activeDatabase());
        state.cancelInspection();
        statusConsumer.accept(tr("Inspeccionando SQL…"));
        state.inspection = new SwingWorker<>() {
            @Override protected SqlSemanticInspection.Report doInBackground() throws Exception {
                if (dialect == DatabaseType.MYSQL || dialect == DatabaseType.MARIADB) {
                    return SqlSemanticInspection.report(script, dialect, line, active, database);
                }
                if (active != null) {
                    try (var reader = active.borrowReadOnly(4_000)) {
                        var metadataSession = reader.session();
                        String catalog = metadataSession.connection().getCatalog();
                        return SqlSemanticInspection.reportInEditorContext(script, dialect, line, active, metadataSession,
                                database.isBlank() ? java.util.Objects.toString(catalog, "") : database);
                    } catch (SQLException unavailable) {
                        // Local checks remain available while metadata is unavailable.
                    }
                }
                return SqlSemanticInspection.report(script, dialect, line, null, database);
            }

            @Override protected void done() {
                if (this != state.inspection || isCancelled()) return;
                state.inspection = null;
                if (!current.getAsBoolean()) {
                    if (pane == selectedQueryEditor()) {
                        statusConsumer.accept(tr("Cambió el SQL o su conexión. Ejecuta la inspección nuevamente."));
                    }
                    return;
                }
                try {
                    var report = get();
                    if (pane == selectedQueryEditor()) statusConsumer.accept(tr("Inspección SQL terminada."));
                    showSqlInspection(pane, start, report, current, "");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException error) {
                    String failure = tr("No se pudo analizar el script SQL.");
                    if (pane == selectedQueryEditor()) statusConsumer.accept(failure);
                    showSqlInspection(pane, start, new SqlSemanticInspection.Report(List.of(), List.of()), current, failure);
                }
            }
        };
        state.inspection.execute();
    }

    private void showSqlInspection(SqlEditorPane pane, int start, SqlSemanticInspection.Report result,
                                   java.util.function.BooleanSupplier current, String failure) {
        QueryOutput output = documents.get(pane).output;
        for (int index = output.tabs.getTabCount() - 1; index >= 0; index--) {
            if (output.tabs.getComponentAt(index) instanceof SqlInspectionPanel) output.tabs.removeTabAt(index);
        }
        var report = new SqlInspectionPanel(pane, start, result, current,
                () -> inspectSql(pane, false), output.tabs::remove, failure);
        UiLanguage.addTab(output.tabs, new Object[]{UiLanguage.key("Inspección SQL")},
                IconFactory.of(IconFactory.Kind.SEARCH, 16), report);
        output.tabs.setSelectedComponent(report);
        if (pane == selectedQueryEditor()) report.focusFindings();
    }

    public void renameCurrentQuery(){DocumentState d=documents.get(editor);String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre de la consulta:"),d.title);if(name!=null&&!name.isBlank()){d.title=name.trim();refreshTitle(editor);scheduleDraft();}}
    private JFileChooser sqlChooser(){JFileChooser chooser=new JFileChooser();chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(tr("Archivo SQL"),"sql"));DocumentState d=documents.get(editor);if(d!=null&&d.path!=null)chooser.setSelectedFile(d.path.toFile());return chooser;}
    public void openSqlFile(){if(!canChangeQuery())return;JFileChooser chooser=sqlChooser();if(chooser.showOpenDialog(DialogPosition.owner(this))==JFileChooser.APPROVE_OPTION)openSqlPath(chooser.getSelectedFile().toPath());}
    private SqlEditorSearchPanel editorViewWithFileDrop(SqlEditorPane pane) {
        var view = new SqlEditorSearchPanel(pane);
        acceptSqlFilesOn(view, () -> {});
        acceptSqlFilesOn(pane, () -> {});
        return view;
    }

    void acceptSqlFilesOn(JComponent surface, Runnable showWorkspace) {
        surface.setTransferHandler(new SqlFileTransferHandler(surface.getTransferHandler(), paths -> {
            if (disposed || !canChangeQuery()) {
                statusConsumer.accept(tr("Espera a que termine la operación actual para abrir archivos SQL."));
                return false;
            }
            showWorkspace.run();
            openNextSqlFile(paths.iterator());
            return true;
        }));
    }

    void openSqlPath(Path path) {
        openNextSqlFile(List.of(path).iterator());
    }

    private void openNextSqlFile(java.util.Iterator<Path> paths) {
        if (disposed || !paths.hasNext()) return;
        Path path = paths.next();
        fileOperation(() -> SqlFiles.open(path), opened -> {
            if (opened instanceof SqlFiles.Large large) {
                largeSqlFileHandler.accept(large);
            } else if (opened instanceof SqlFiles.Loaded loaded && openSqlLoaded(loaded)) {
                statusConsumer.accept(tr("Archivo SQL abierto: ") + loaded.path());
            }
        }, () -> openNextSqlFile(paths));
    }
    boolean openSqlLoaded(SqlFiles.Loaded loaded){
        for(SqlEditorPane pane:queryEditors){DocumentState d=documents.get(pane);if(loaded.path().equals(d.path)){selectQuery(pane);workspaceVisibility.accept(true);return true;}}
        if(!openNewQuery(loaded.text()))return false;DocumentState d=documents.get(editor);d.path=loaded.path();d.savedHash=SqlFiles.hash(editor.getText());d.diskHash=loaded.diskHash();refreshTitle(editor);scheduleDraft();return true;
    }
    public void saveSqlFile(boolean saveAs){if(editor!=null)saveSql(editor,saveAs,()->{});}
    List<ProjectQuery> projectQueries(){
        return queryEditors.stream().map(pane->{DocumentState state=documents.get(pane);return new ProjectQuery(pane,state.path,state.title,pane.getText(),state.diskHash);}).toList();
    }
    ProjectQuery currentProjectQuery(){
        if(editor==null)return null;DocumentState state=documents.get(editor);return new ProjectQuery(editor,state.path,state.title,editor.getText(),state.diskHash);
    }
    private void saveSql(SqlEditorPane pane,boolean saveAs,Runnable after){
        if(fileBusy)return;DocumentState d=documents.get(pane);Path target=d.path;
        if(saveAs||target==null){JFileChooser chooser=sqlChooser();chooser.setSelectedFile(new File(d.path!=null?d.path.toString():(d.title.isBlank()?"consulta":d.title)+".sql"));if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;target=SqlFiles.withExtension(chooser.getSelectedFile().toPath()).toAbsolutePath();
            if(Files.exists(target)&&JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("¿Reemplazar el archivo existente?")+"\n"+target,tr("Guardar SQL"),JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;
        }
        Path destination=target;String text=pane.getText();boolean check=d.path!=null&&d.path.equals(destination)&&!d.diskHash.isEmpty();String expected=d.diskHash;
        if(!confirm.test("Guardar archivo SQL",tr("Se guardará el texto de esta pestaña en el archivo indicado. ¿Continuar?")+"\n"+destination))return;
        pane.setEditable(false);
        fileOperation(()->{if(check&&(!Files.exists(destination)||!SqlFiles.diskHash(destination).equals(expected)))throw new java.io.IOException(tr("El archivo cambió fuera de AdisDB. Usa Guardar como para conservar tus cambios sin sobrescribirlo."));return SqlFiles.write(destination,text);},hash->{markSaved(pane,destination,text,hash);statusConsumer.accept(tr("Consulta guardada: ")+destination);if(!isDirty(pane))after.run();},()->pane.setEditable(true));
    }
    void markSaved(SqlEditorPane pane,Path path,String text,String diskHash){DocumentState d=documents.get(pane);d.path=path.toAbsolutePath();d.savedHash=SqlFiles.hash(text);d.diskHash=diskHash;refreshTitle(pane);scheduleDraft();}
    private <T> void fileOperation(java.util.concurrent.Callable<T> operation,Consumer<T> success){fileOperation(operation,success,()->{});}
    private <T> void fileOperation(java.util.concurrent.Callable<T> operation,Consumer<T> success,Runnable finished){
        if (fileBusy || disposed) return;
        fileBusy = true;
        updateEditorActions();
        busyConsumer.accept(true);
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception {
                return operation.call();
            }

            @Override protected void done() {
                fileBusy = false;
                try {
                    if (!disposed) success.accept(get());
                } catch (Exception error) {
                    JOptionPane.showMessageDialog(DialogPosition.owner(QueryPanel.this),
                            rootCause(error).getMessage(), tr("Archivo SQL"), JOptionPane.ERROR_MESSAGE);
                } finally {
                    busyConsumer.accept(false);
                    updateEditorActions();
                    finished.run();
                }
            }
        }.execute();
    }
    public void showHistory(){
        var entries=history.entries();javax.swing.table.DefaultTableModel model=new javax.swing.table.DefaultTableModel(new Object[]{tr("Fecha"),tr("Conexión"),tr("Base"),"ms",tr("Filas"),tr("Estado")},0){public boolean isCellEditable(int r,int c){return false;}};
        for(var entry:entries)model.addRow(new Object[]{java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.systemDefault()).format(entry.time()),entry.connection(),entry.database(),entry.millis(),entry.rows(),entry.error().isEmpty()?"OK":entry.error()});
        JTable table=new JTable(model);table.setAutoCreateRowSorter(true);SqlEditorPane sql=new SqlEditorPane();sql.setEditable(false);JTextField filter=new JTextField();UiLanguage.placeholder(filter,"Filtrar historial…");
        filter.getDocument().addDocumentListener(new DocumentListener(){void update(){@SuppressWarnings("unchecked") var sorter=(javax.swing.table.TableRowSorter<javax.swing.table.DefaultTableModel>)table.getRowSorter();sorter.setRowFilter(filter.getText().isBlank()?null:RowFilter.regexFilter("(?iu)"+Pattern.quote(filter.getText())));}public void insertUpdate(DocumentEvent e){update();}public void removeUpdate(DocumentEvent e){update();}public void changedUpdate(DocumentEvent e){}});
        table.getSelectionModel().addListSelectionListener(e->{int row=table.getSelectedRow();if(row>=0)sql.restoreText(entries.get(table.convertRowIndexToModel(row)).sql());});
        JDialog dialog=new CenteredDialog(SwingUtilities.getWindowAncestor(this),tr("Historial SQL"),Dialog.ModalityType.MODELESS);JPanel content=new JPanel(new BorderLayout(8,8));content.setBorder(new EmptyBorder(12,12,12,12));content.add(filter,BorderLayout.NORTH);JSplitPane split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(table),new JScrollPane(sql));split.setResizeWeight(.55);content.add(split);
        JButton reuse=new JButton(tr("Abrir en una consulta nueva")),clear=new JButton(tr("Limpiar historial"));JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT));actions.add(clear);actions.add(reuse);content.add(actions,BorderLayout.SOUTH);
        reuse.addActionListener(e->{if(!sql.getText().isBlank()&&openNewQuery(sql.getText()))dialog.dispose();});clear.addActionListener(e->{if(JOptionPane.showConfirmDialog(DialogPosition.owner(dialog),tr("¿Borrar el historial local de consultas?"),tr("Historial SQL"),JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)try{history.clear();dialog.dispose();}catch(Exception error){statusConsumer.accept(error.getMessage());}});
        dialog.setContentPane(content);dialog.setSize(1000,650);dialog.setVisible(true);
    }

    private void configureEditor(SqlEditorPane editor) {
        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        editor.setMargin(new Insets(12, 14, 12, 14));
        editor.setTabSize(4);
        editor.setLineWrap(false);
        editor.setFocusTraversalKeysEnabled(false);
        UiLanguage.tooltip(editor,UiLanguage.key("Ejecutar selección o todas las sentencias (F5 o Ctrl+Enter)"));
        InputMap input = editor.getInputMap(JComponent.WHEN_FOCUSED);
        ActionMap actions = editor.getActionMap();
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_N,KeyEvent.CTRL_DOWN_MASK),"new-query");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_T,KeyEvent.CTRL_DOWN_MASK),"new-query");
        actions.put("new-query",new AbstractAction(){@Override public void actionPerformed(ActionEvent e){openNewQuery("");}});
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.CTRL_DOWN_MASK), "execute-sql");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "execute-sql");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel-sql");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK),"save-sql");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK),"save-sql-as");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_O,KeyEvent.CTRL_DOWN_MASK),"open-sql");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_E,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK),"export-csv");
        actions.put("save-sql",new AbstractAction(){public void actionPerformed(ActionEvent e){saveSqlFile(false);}});
        actions.put("save-sql-as",new AbstractAction(){public void actionPerformed(ActionEvent e){saveSqlFile(true);}});
        actions.put("open-sql",new AbstractAction(){public void actionPerformed(ActionEvent e){openSqlFile();}});
        editor.setComponentPopupMenu(editorMenu(editor));
        actions.put("execute-sql", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { executeSql(); }});
        actions.put("cancel-sql", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { if (!editor.clearOccurrenceSelections()) dismissCompletionOrCancelSql(); }});
        actions.put("export-csv", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { exportData(); }});
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, KeyEvent.CTRL_DOWN_MASK), "show-completions");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, KeyEvent.CTRL_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK), "show-routine-signature");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "completion-down");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "completion-up");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "completion-enter");
        input.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "completion-tab");
        actions.put("show-completions", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { showCompletions(true); }});
        actions.put("show-routine-signature", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { showRoutineSignature(); }
        });
        actions.put("completion-down", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { completionMove(1, DefaultEditorKit.downAction); }});
        actions.put("completion-up", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { completionMove(-1, DefaultEditorKit.upAction); }});
        actions.put("completion-enter", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { completionAcceptOrDefault(DefaultEditorKit.insertBreakAction); }});
        actions.put("completion-tab", new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { completionAcceptOrDefault(DefaultEditorKit.insertTabAction); }});
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { if(editor==QueryPanel.this.editor)completionTimer.restart(); }
            @Override public void removeUpdate(DocumentEvent e) { if(editor==QueryPanel.this.editor)completionTimer.restart(); }
            @Override public void changedUpdate(DocumentEvent e) {}
        });
    }

    private JTable createResultTable(ResultTableModel model) {
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setCellSelectionEnabled(true);
        table.setRowHeight(26);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.getTableHeader().setReorderingAllowed(true);
        table.getTableHeader().setPreferredSize(new Dimension(0, 30));
        return table;
    }

    JComponent takeCommandBar() {
        remove(commandBar);
        return commandBar;
    }

    private void saveQueryOptions() {
        var state = documents.get(editor);
        if (state == null) return;
        state.readOnly = readOnly.isSelected();
        state.limitRows = limitRows.isSelected();
        state.maxRows = ((Number) maxRows.getValue()).intValue();
    }

    private void restoreQueryOptions() {
        var state = documents.get(editor);
        readOnly.setSelected(state.readOnly || session == null || session.profile().readOnly());
        limitRows.setSelected(state.limitRows);
        maxRows.setValue(state.maxRows);
        maxRows.setEnabled(state.limitRows);
    }

    private JComponent buildToolbar() {
        JPanel toolbar = new JPanel();
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.LINE_AXIS));
        toolbar.setOpaque(false);
        toolbar.setName("sqlCommandGroups");
        styleAction(execute, IconFactory.Kind.PLAY, tr("Ejecutar selección o todas las sentencias (F5 o Ctrl+Enter)"));
        UiDesign.primaryAction(execute, IconFactory.Kind.PLAY);
        styleAction(cancel, IconFactory.Kind.STOP, tr("Cancelar la consulta en ejecución (Esc)"));
        styleAction(commit, IconFactory.Kind.COMMIT, tr("Confirmar la transacción"));
        styleAction(rollback, IconFactory.Kind.ROLLBACK, tr("Revertir la transacción"));
        styleAction(export, IconFactory.Kind.EXPORT, tr("Exportar resultados (Ctrl+Shift+E)"));
        JButton format = formatButton = new JButton();
        styleAction(format, IconFactory.Kind.FORMAT, tr("Formatear SQL (Ctrl+Shift+F)"));
        JButton find = findButton = UiLanguage.button("Buscar en SQL");
        styleAction(find, IconFactory.Kind.SEARCH, tr("Buscar en SQL (Ctrl+F)"));
        styleAction(splitEditorButton, IconFactory.Kind.DIAGRAM, tr("Dividir el editor SQL para comparar la consulta activa"));
        splitEditorButton.addActionListener(event -> toggleEditorSplit());
        find.addActionListener(event -> {
            if (editor != null) documents.get(editor).editorView.openSearch();
        });
        execute.addActionListener(e -> executeSql());
        format.addActionListener(e -> formatSql());
        cancel.addActionListener(e -> cancelSql());
        commit.addActionListener(e -> transaction(true));
        rollback.addActionListener(e -> transaction(false));
        export.addActionListener(e -> exportData());
        report.setIcon(IconFactory.of(IconFactory.Kind.TABLE,17));report.addActionListener(e->toolHandler.accept("reports"));
        autoCommit.addActionListener(e -> changeAutoCommit());
        UiLanguage.tooltip(openSqlButton,UiLanguage.key("Abrir archivo SQL (Ctrl+O)"));openSqlButton.addActionListener(e->openSqlFile());
        UiLanguage.tooltip(saveSqlButton,UiLanguage.key("Guardar consulta SQL (Ctrl+S)"));saveSqlButton.addActionListener(e->saveSqlFile(false));
        UiLanguage.tooltip(undoButton,UiLanguage.key("Deshacer (Ctrl+Z)"));undoButton.addActionListener(e->undoCurrent());
        UiLanguage.tooltip(redoButton,UiLanguage.key("Rehacer (Ctrl+Y)"));redoButton.addActionListener(e->redoCurrent());
        for (JButton button : List.of(openSqlButton, saveSqlButton, undoButton, redoButton)) {
            button.putClientProperty("JButton.buttonType", "toolBarButton");
        }
        JPanel files = inlineCommands(0, openSqlButton, saveSqlButton, undoButton, redoButton);
        var execution = inlineCommands(3, execute, cancel);
        toolbar.add(execution);
        readOnly.addActionListener(e->{
            if(!readOnly.isSelected()&&(session==null||session.profile().readOnly()||!confirm.test("Habilitar cambios",tr("La conexión podrá ejecutar instrucciones que modifican datos o estructura. Cada ejecución de cambios pedirá confirmación. ¿Habilitar cambios?")+"\n"+session.profile().name())))readOnly.setSelected(true);
            if(readOnly.isSelected())for(int i=0;i<outputTabs.getTabCount();i++)if(outputTabs.getComponentAt(i) instanceof QueryResultPanel panel)panel.resetReadOnly();updateActions();
        });
        engineBadge.setName("sql-active-engine");
        databaseLabel.setName("sql-namespace-label");
        refreshToolbarScope();
        namespaceValue.setName("sql-fixed-namespace");
        namespaceValue.setBorder(new EmptyBorder(2, 5, 2, 5));
        namespaceViews.setOpaque(false);
        database.setPrototypeDisplayValue("base_de_datos_XX");
        database.setMaximumSize(new Dimension(175, 30));
        database.setEnabled(false);
        database.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                if ((index == 0 || index == -1 && database.getSelectedIndex() == 0) && SELECT_DATABASE.equals(value)) {
                    label.setText(tr(SELECT_DATABASE));
                }
                return label;
            }
        });
        database.addActionListener(e -> changeDatabase());
        namespaceViews.add(database, "selector");
        namespaceViews.add(namespaceValue, "fixed");
        refreshToolbarScope();
        var scope = inlineCommands(5, databaseLabel, namespaceViews);
        engineBadge.setBorder(new EmptyBorder(0, 6, 0, 7));
        toolbar.add(engineBadge);
        toolbar.add(scope);
        toolbar.add(readOnly);
        limitRows.addActionListener(e->maxRows.setEnabled(limitRows.isSelected()));
        UiLanguage.tooltip(limitRows,UiLanguage.key("Sin marcar: leer todas las filas que devuelva el SQL. Se respeta LIMIT o TOP del texto."));
        var limits = inlineCommands(2, limitRows, maxRows);
        var transactions = inlineCommands(2, autoCommit, commit, rollback);
        toolbar.add(limits);
        toolbar.add(transactions);
        toolbar.add(files);
        expandResults.setText(tr("Expandir resultados"));
        expandResults.setFocusable(false);
        expandResults.setMargin(new Insets(5, 8, 5, 8));
        expandResults.setToolTipText(tr("Dar más espacio a la cuadrícula de resultados"));
        expandResults.addActionListener(e -> toggleResultsSpace());
        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(60, 16));
        progress.setMaximumSize(new Dimension(60, 16));
        progress.setVisible(false);
        toolbar.add(progress);
        JButton more = UiLanguage.button("Más acciones");
        more.setIcon(IconFactory.of(IconFactory.Kind.DOWN, 15));
        more.setHorizontalTextPosition(SwingConstants.LEADING);
        more.putClientProperty("JButton.buttonType", "toolBarButton");
        more.addActionListener(event -> {
            var popup = new JPopupMenu();
            if (session != null) {
                String namespace = toolbarType == DatabaseType.SQLITE ? sqliteFileLabel() : activeDatabase();
                var context = new JMenuItem(engineBadge.getText() + " · " + databaseLabel.getText().trim()
                        + " " + namespace, engineBadge.getIcon());
                context.setEnabled(false);
                popup.add(context);
            }
            addToolbarCommand(popup, "Ejecutar", execute);
            addToolbarCommand(popup, "Cancelar", cancel);
            if (!fixedCatalog()) {
                var base = new JMenuItem(tr(usesSchemas() ? "Seleccionar esquema…" : "Seleccionar base…"));
                base.setEnabled(database.isEnabled());
                base.addActionListener(e -> chooseDatabase());
                popup.add(base);
            }
            var options = new JMenu(tr("Opciones de consulta"));
            var optionItems = options.getPopupMenu();
            addToggleCommand(optionItems, "Solo lectura", readOnly);
            addToggleCommand(optionItems, "Limitar filas", limitRows);
            var maximum = new JMenuItem(tr("Máximo de filas…"));
            maximum.setEnabled(maxRows.isEnabled());
            maximum.addActionListener(e -> changeRowLimit());
            optionItems.add(maximum);
            if (transactionsSupported) {
                optionItems.addSeparator();
                addToggleCommand(optionItems, "Auto-commit", autoCommit);
                addToolbarCommand(optionItems, "Commit", commit);
                addToolbarCommand(optionItems, "Rollback", rollback);
            }
            popup.add(options);
            var edit = new JMenu(tr("Archivo y edición"));
            var editorItems = edit.getPopupMenu();
            addToolbarCommand(editorItems, "Abrir archivo SQL", openSqlButton);
            addToolbarCommand(editorItems, "Guardar consulta SQL", saveSqlButton);
            addToolbarCommand(editorItems, "Deshacer", undoButton);
            addToolbarCommand(editorItems, "Rehacer", redoButton);
            addToolbarCommand(editorItems, "Formatear SQL", format);
            addToolbarCommand(editorItems, "Buscar en SQL", find);
            addToolbarCommand(editorItems, "Dividir editor", splitEditorButton);
            popup.add(edit);
            var output = new JMenu(tr("Resultados"));
            var outputItems = output.getPopupMenu();
            addToolbarCommand(outputItems, "Exportar…", export);
            addToolbarCommand(outputItems, "Reporte…", report);
            addToolbarCommand(outputItems, resultsExpanded ? "Reducir resultados" : "Expandir resultados", expandResults);
            popup.add(output);
            popup.show(more, more.getWidth() - popup.getPreferredSize().width, more.getHeight());
        });
        JPanel actionDock = inlineCommands(0, more);
        List<JComponent> groups = List.of(execution, engineBadge, scope, readOnly, limits, transactions, files);
        int progressHeight = more.getPreferredSize().height;
        JPanel commands = commandBar = new JPanel(new BorderLayout(3, 0)) {
            @Override public Dimension getPreferredSize() {
                Insets insets = getInsets();
                int height = Math.max(execution.getPreferredSize().height, actionDock.getPreferredSize().height);
                return new Dimension(execution.getPreferredSize().width + actionDock.getPreferredSize().width,
                        Math.max(height, progressHeight) + insets.top + insets.bottom);
            }
            @Override public void doLayout() {
                Insets insets = getInsets();
                int available = Math.max(0, getWidth() - insets.left - insets.right
                        - actionDock.getPreferredSize().width - 3);
                if (progress.isVisible()) available -= progress.getPreferredSize().width;
                for (JComponent group : groups) {
                    Dimension preferred = group.getPreferredSize();
                    if (!preferred.equals(group.getMaximumSize())) group.setMaximumSize(preferred);
                    int width = preferred.width;
                    boolean fits = width <= available && (group != transactions || transactionsSupported)
                            && (group != engineBadge || session != null);
                    group.setVisible(fits);
                    if (fits) available -= width;
                }
                super.doLayout();
            }
        };
        commands.setBackground(ThemeManager.chrome());
        commands.setName("sqlCommandBar");
        more.setName("sqlMoreActions");
        commands.add(toolbar, BorderLayout.CENTER);
        commands.add(actionDock, BorderLayout.EAST);
        return commands;
    }

    private void refreshToolbarScope() {
        var type = toolbarType;
        engineBadge.setText(session == null ? "" : type.displayName());
        engineBadge.setIcon(session == null ? null : type == DatabaseType.H2
                ? IconFactory.of(IconFactory.Kind.DATABASE, 16) : IconFactory.database(type, 16));
        engineBadge.setIconTextGap(5);
        engineBadge.getAccessibleContext().setAccessibleName(engineBadge.getText());
        UiLanguage.text(databaseLabel, UiLanguage.key(type == DatabaseType.SQLITE ? "Archivo: "
                : usesSchemas() ? "Esquema: " : "Base: "));
        database.getAccessibleContext().setAccessibleName(databaseLabel.getText().trim());
        boolean file = type == DatabaseType.SQLITE;
        databaseLabel.setLabelFor(file ? namespaceValue : database);
        ((CardLayout) namespaceViews.getLayout()).show(namespaceViews, file ? "fixed" : "selector");
        if (type == DatabaseType.POSTGRESQL) {
            UiLanguage.tooltip(database, UiLanguage.key("Cambiar base PostgreSQL"));
        } else if (type == DatabaseType.SQLITE) {
            UiLanguage.tooltip(namespaceValue, session.profile().database());
        } else {
            namespaceValue.setToolTipText(null);
        }
        refreshFixedNamespaceValue();
    }

    private void refreshFixedNamespaceValue() {
        String name = !fixedCatalog() ? "" : toolbarType == DatabaseType.SQLITE ? sqliteFileLabel() : activeDatabase();
        namespaceValue.setText(name.isBlank() ? " " : name);
        namespaceValue.getAccessibleContext().setAccessibleName(name);
    }

    private boolean usesSchemas() {
        return toolbarType == DatabaseType.H2 || toolbarType == DatabaseType.ORACLE;
    }

    private boolean fixedCatalog() {
        return toolbarType == DatabaseType.POSTGRESQL || toolbarType == DatabaseType.SQLITE;
    }

    private String sqliteFileLabel() {
        String filename = session.profile().database();
        try {
            var name = Path.of(filename).getFileName();
            if (name != null && !name.toString().isBlank()) return name.toString();
        } catch (java.nio.file.InvalidPathException ignored) {
            return session.profile().name();
        }
        return session.profile().name();
    }

    private static JPanel inlineCommands(int gap, JComponent... buttons) {
        var row = new JPanel();
        row.setOpaque(false);
        row.setLayout(new BoxLayout(row, BoxLayout.LINE_AXIS));
        for (JComponent button : buttons) {
            if (gap > 0 && row.getComponentCount() > 0) row.add(Box.createHorizontalStrut(gap));
            button.setAlignmentY(Component.CENTER_ALIGNMENT);
            row.add(button);
        }
        return row;
    }

    private void chooseDatabase() {
        if (!database.isEnabled()) return;
        var choices = new ArrayList<String>();
        for (int i = 1; i < database.getItemCount(); i++) choices.add(database.getItemAt(i));
        Object chosen = JOptionPane.showInputDialog(DialogPosition.owner(this),
                tr(usesSchemas() ? "Selecciona el esquema para esta sesión." : "Selecciona la base para esta sesión."),
                tr(usesSchemas() ? "Esquema" : "Base de datos"), JOptionPane.PLAIN_MESSAGE, null,
                choices.toArray(), database.getSelectedItem());
        if (chosen instanceof String catalog && database.isEnabled() && choices.contains(catalog)) {
            database.setSelectedItem(catalog);
        }
    }

    private void changeRowLimit() {
        var bounds = (SpinnerNumberModel) maxRows.getModel();
        var number = new JSpinner(new SpinnerNumberModel(bounds.getNumber().intValue(),
                ((Number) bounds.getMinimum()).intValue(), ((Number) bounds.getMaximum()).intValue(),
                bounds.getStepSize().intValue()));
        if (JOptionPane.showConfirmDialog(DialogPosition.owner(this), number, tr("Máximo de filas"),
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            try {
                number.commitEdit();
                maxRows.setValue(number.getValue());
            } catch (java.text.ParseException invalid) {
                statusConsumer.accept(tr("Introduce un número de filas válido."));
            }
        }
    }

    private static void addToggleCommand(JPopupMenu menu, String caption, AbstractButton action) {
        var item = new JCheckBoxMenuItem(tr(caption), action.isSelected());
        item.setEnabled(action.isEnabled());
        item.addActionListener(event -> action.doClick(0));
        menu.add(item);
    }

    private static void addToolbarCommand(JPopupMenu menu, String caption, JButton action) {
        JMenuItem item = new JMenuItem(tr(caption), action.getIcon());
        item.setEnabled(action.isEnabled());
        item.addActionListener(event -> action.doClick(0));
        menu.add(item);
    }

    private JComponent buildConnectionStatusBar() {
        JPanel bar = connectionStatusBar = new JPanel(new BorderLayout(8, 0));
        bar.setOpaque(true);
        styleConnectionBar();
        state.setIcon(IconFactory.of(IconFactory.Kind.DATABASE, 15));
        state.setIconTextGap(6);
        state.setBorder(new EmptyBorder(2, 2, 2, 2));
        state.setToolTipText(tr("Conexión y base de datos activas"));
        bar.add(state, BorderLayout.WEST);
        editorPosition = new JLabel("", SwingConstants.RIGHT);
        editorPosition.setForeground(ThemeManager.muted());
        connectionStatusTrailing = new JPanel(new BorderLayout(6, 0));
        connectionStatusTrailing.setOpaque(false);
        connectionStatusTrailing.add(editorPosition, BorderLayout.CENTER);
        bar.add(connectionStatusTrailing, BorderLayout.EAST);
        return bar;
    }

    /** Places application feedback in the existing connection strip. */
    void setApplicationStatusLabel(JLabel label) {
        if (connectionStatusBar == null) return;
        if (applicationStatusLabel != null) connectionStatusBar.remove(applicationStatusLabel);
        applicationStatusLabel = label;
        if (label != null) {
            label.setBorder(new EmptyBorder(2, 10, 2, 2));
            label.setForeground(ThemeManager.muted());
            connectionStatusBar.add(label, BorderLayout.CENTER);
        }
        connectionStatusBar.revalidate();
        connectionStatusBar.repaint();
    }

    /** Adds the notification bell beside the position in the active document. */
    void setStatusAccessory(JComponent accessory) {
        if (connectionStatusTrailing == null) return;
        if (connectionStatusTrailing.getComponentCount() > 0) connectionStatusTrailing.removeAll();
        connectionStatusTrailing.add(editorPosition, BorderLayout.CENTER);
        if (accessory != null) connectionStatusTrailing.add(accessory, BorderLayout.EAST);
        connectionStatusTrailing.revalidate();
        connectionStatusTrailing.repaint();
    }

    void refreshTheme() {
        if (commandBar != null) commandBar.setBackground(ThemeManager.chrome());
        if (connectionStatusBar != null) styleConnectionBar();
        if (editorPosition != null) editorPosition.setForeground(ThemeManager.muted());
        if (applicationStatusLabel != null) applicationStatusLabel.setForeground(ThemeManager.muted());
        revalidate();
        repaint();
    }

    private void styleConnectionBar() {
        connectionStatusBar.setBackground(ThemeManager.chrome());
        connectionStatusBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, ThemeManager.seam()), new EmptyBorder(3, 9, 3, 9)));
    }

    private void updateEditorPosition() {
        if (editorPosition == null || editor == null) return;
        int caret = editor.getCaretPosition();
        var lines = editor.getDocument().getDefaultRootElement();
        int line = lines.getElementIndex(caret);
        int column = caret - lines.getElement(line).getStartOffset();
        UiLanguage.text(editorPosition, UiLanguage.key("Lín"), " ", line + 1, " · ", UiLanguage.key("Col"), " ", column + 1);
    }

    private void toggleResultsSpace() {
        if (querySplit == null) return;
        resultsExpanded = !resultsExpanded;
        querySplit.setResizeWeight(resultsExpanded ? 0.30 : 0.55);
        querySplit.setDividerLocation(resultsExpanded ? 0.30 : 0.55);
        expandResults.setText(tr(resultsExpanded ? "Reducir resultados" : "Expandir resultados"));
        expandResults.setToolTipText(tr(resultsExpanded ? "Restaurar el espacio del editor SQL" : "Dar más espacio a la cuadrícula de resultados"));
    }

    /** Shows a synchronized, read-only reference view beside the active SQL editor. */
    private void toggleEditorSplit() {
        if (editorHost == null) return;
        editorSplitVisible = !editorSplitVisible;
        if (editorSplitVisible) {
            if (splitPreview == null) {
                splitPreview = new SqlEditorPane();
                splitPreview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
                splitPreview.setMargin(new Insets(12, 14, 12, 14));
                splitPreview.setLineWrap(false);
                splitPreview.setEditable(false);
                splitPreview.setKeywords(sqlKeywords);
                splitPreview.setDialect(session == null ? DatabaseType.GENERIC : session.profile().type());
            }
            syncSplitPreview();
            editorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editorBody(), editorViewWithFileDrop(splitPreview));
            editorSplit.setResizeWeight(0.62);
            editorSplit.setDividerLocation(0.62);
            editorHost.removeAll();
            editorHost.add(editorSplit, BorderLayout.CENTER);
            splitEditorButton.setText(tr("Cerrar división"));
            splitEditorButton.setToolTipText(tr("Cerrar la vista dividida del editor SQL"));
        } else {
            editorHost.removeAll();
            editorHost.add(editorBody(), BorderLayout.CENTER);
            splitEditorButton.setText(tr("Dividir editor"));
            splitEditorButton.setToolTipText(tr("Dividir el editor SQL para comparar la consulta activa"));
        }
        editorHost.revalidate();
        editorHost.repaint();
    }

    private void syncSplitPreview() {
        if (!editorSplitVisible || splitPreview == null || editor == null) return;
        int caret = Math.min(splitPreview.getCaretPosition(), editor.getText().length());
        splitPreview.restoreText(editor.getText());
        splitPreview.setKeywords(sqlKeywords);
        splitPreview.setDialect(session == null ? DatabaseType.GENERIC : session.profile().type());
        splitPreview.setCaretPosition(Math.min(caret, splitPreview.getText().length()));
    }

    public boolean isEditorSplit() { return editorSplitVisible; }
    public void setEditorSplit(boolean visible) { if (visible != editorSplitVisible) toggleEditorSplit(); }

    private void formatSql() {
        if (editor != null) editor.formatSql();
    }

    private void styleAction(AbstractButton button, IconFactory.Kind icon, String tooltip) {
        button.setIcon(IconFactory.of(icon, 17));
        button.setIconTextGap(6);
        UiLanguage.tooltip(button, UiLanguage.caption(tooltip));
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(5, 8, 5, 8));
    }

    private void showQueryOutput() {
        updateEditorPosition();
        DocumentState document = documents.get(editor);
        QueryOutput output = document.output;
        if (outputTabs == output.tabs) return;
        if (outputTabs != null) resultPanels(outputTabs).forEach(panel -> panel.setAvailable(session, true));
        outputTabs = output.tabs;
        messages = output.messages;
        messagesScroll = output.messagesScroll;
        if (session == null || session.profile().readOnly()) readOnly.setSelected(true);
        if (session == null || session.profile().readOnly()) resultPanels(outputTabs).forEach(QueryResultPanel::resetReadOnly);
        // A result tab can be detached from the visible CardLayout while the
        // user changes SQL tabs. Mark the newly selected output as available
        // again so its grid keeps its normal actions and selection state.
        resultPanels(outputTabs).forEach(panel -> panel.setAvailable(session, false));
        outputLayout.show(outputHost, Integer.toString(document.number));
        updateSelectedResult();
    }

    private void updateSelectedResult() {
        Component selected = outputTabs.getSelectedComponent();
        currentResult = selected instanceof JComponent component
                ? (QueryResult) component.getClientProperty(RESULT_PROPERTY) : null;
        updateActions();
    }

    private void executeSql() {
        if(!LicenseGate.ensure(this))return;
        if (queryRunning || externalBusy>0 || savingResult || !finishResultEditing() || savingResult
                || !resultPanels(outputTabs).allMatch(QueryResultPanel::mayDiscardChanges)) return;
        if (session == null || !session.isOpen()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this), tr("Conecta primero una base de datos."), tr("Sin conexión"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JdbcSession required = documents.get(editor).requiredSession;
        if (required != null && required != session) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("Vuelve a la conexión donde se preparó esta operación.") + "\n" + required.profile().name(),
                    tr("Consulta SQL"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        String requiredDatabase = documents.get(editor).requiredDatabase;
        if (requiredDatabase != null && !requiredDatabase.equals(activeDatabase())) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),
                    tr("Selecciona la base %s para ejecutar el SQL de este diseñador.", requiredDatabase),
                    tr("Consulta SQL"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        SqlEditorPane executedEditor = editor;
        String executedDocument = editor.documentText();
        int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
        int selectionOffset = start == end ? 0 : start;
        String raw = start == end ? executedDocument : executedDocument.substring(start, end);
        String sql = raw.trim();
        int scriptOffset = selectionOffset + raw.indexOf(sql);
        executedEditor.clearErrors();
        if (sql.isBlank()) return;
        List<String> statements;
        try {
            statements = SqlText.executionStatements(sql, session.profile().type());
        } catch (java.io.IOException error) {
            var diagnostic=com.nexodb.db.SqlDiagnostic.analyze(error,sql,executedDocument,scriptOffset);appendMessage(tr("Error"),diagnostic.display());if(executedEditor.documentText().equals(executedDocument))executedEditor.markError(diagnostic.line(),diagnostic.column(),diagnostic.explanation());addDiagnosticTab("Error",diagnostic,()->locateError(executedEditor,executedDocument,diagnostic));locateError(executedEditor,executedDocument,diagnostic);
            return;
        }
        if (statements.isEmpty()) return;
        try {
            List<FederatedQuery.Plan> plans = new ArrayList<>();
            List<JdbcSession> connections = queryConnections.get();
            for (String statement : statements)
                FederatedQuery.plan(statement, session, activeDatabase(), connections).ifPresent(plans::add);
            if (!plans.isEmpty()) {
                if (statements.size() != 1 || required != null)
                    throw new IllegalArgumentException(tr("Ejecuta la consulta entre conexiones por separado en una pestaña de consulta libre."));
                startFederatedQuery(plans.get(0), executedEditor, executedDocument, sql, scriptOffset);
                return;
            }
        } catch (IllegalArgumentException | java.io.IOException error) {
            appendMessage(tr("Consulta entre conexiones"), error.getMessage());
            outputTabs.setSelectedComponent(messagesScroll);
            statusConsumer.accept(error.getMessage());
            return;
        }
        List<Integer> statementOffsets=new ArrayList<>();int offsetCursor=0;for(String statement:statements){int at=sql.indexOf(statement,offsetCursor);statementOffsets.add(scriptOffset+(at<0?offsetCursor:at));offsetCursor=(at<0?offsetCursor:at)+statement.length();}
        DatabaseType declaredType = session.profile().type();
        DatabaseType editorDialect = declaredType == DatabaseType.GENERIC ? toolbarType : declaredType;
        if (editorDialect == DatabaseType.POSTGRESQL) {
            String selectedDatabase = null;
            for (int i = 0; i < statements.size(); i++) {
                try {
                    String directive = com.nexodb.db.PostgresSupport.editorUseTarget(statements.get(i));
                    if (directive == null) continue;
                    if (i != 0) throw new IllegalArgumentException(tr("En PostgreSQL, pon USE como primera instrucción del bloque que vas a ejecutar."));
                    selectedDatabase = directive;
                } catch (IllegalArgumentException error) {
                    appendMessage(tr("Error"), error.getMessage());
                    outputTabs.setSelectedComponent(messagesScroll);
                    executedEditor.setCaretPosition(Math.min(statementOffsets.get(i), executedDocument.length()));
                    return;
                }
            }
            if (selectedDatabase != null) {
                if (!selectedDatabase.equals(activeDatabase())) {
                    if (required != null || postgresDatabaseSwitch == null) {
                        statusConsumer.accept(tr("Esta consulta requiere la conexión PostgreSQL donde fue preparada."));
                        return;
                    }
                    String destination = selectedDatabase;
                    postgresDatabaseSwitch.accept(destination, () -> {
                        if (editor == executedEditor && executedDocument.equals(executedEditor.documentText())
                                && start == executedEditor.getSelectionStart() && end == executedEditor.getSelectionEnd()
                                && destination.equals(activeDatabase())) executeSql();
                    });
                    return;
                }
                if (statements.size() == 1) {
                    appendMessage(tr("Base PostgreSQL activa"), selectedDatabase);
                    outputTabs.setSelectedComponent(messagesScroll);
                    return;
                }
                statements = List.copyOf(statements.subList(1, statements.size()));
                statementOffsets = List.copyOf(statementOffsets.subList(1, statementOffsets.size()));
            }
        }
        DatabaseType effectiveType = statements.stream().anyMatch(statement -> statement.indexOf('@') >= 0)
                ? session.effectiveType() : editorDialect;
        boolean hasUse = statements.stream().anyMatch(JdbcDatabaseContext::isUseStatement);
        boolean readsOnly = statements.stream().allMatch(statement -> SqlExecutionPolicy.readOnly(statement, effectiveType));
        if(!readsOnly&&(readOnly.isSelected()||session.profile().readOnly())){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("La consulta está en modo Solo lectura. Habilita cambios de forma explícita antes de ejecutar instrucciones de escritura."),tr("Solo lectura"),JOptionPane.INFORMATION_MESSAGE);return;}
        var run = new EditorExecution(session, executedEditor, executedDocument, sql, List.copyOf(statements),
                List.copyOf(statementOffsets), effectiveType, hasUse, readsOnly, activeDatabase(), rowLimit(),
                readOnly.isSelected() || session.profile().readOnly());
        if (readsOnly) {
            startSqlExecution(run, null);
        } else {
            setRunning(true);
            writeReviewWorker = new SwingWorker<>() {
                @Override protected SqlWriteReview doInBackground() throws Exception {
                    DatabaseType dialect = run.type() == DatabaseType.GENERIC ? run.session().effectiveType() : run.type();
                    SqlImportService.validateEditorBackup(raw, dialect);
                    return SqlWriteReview.prepare(run.session(), dialect, run.database(), run.statements());
                }

                @Override protected void done() {
                    boolean launched = false;
                    try {
                        SqlWriteReview review = get();
                        if (!reviewCurrent(run) || !confirm.test("Ejecutar cambios SQL",
                                run.session().profile().name() + " · " + review.target() + "\n"
                                        + tr("Se ejecutarán %s sentencias. Pueden modificar datos o estructura. ¿Continuar?",
                                                run.statements().size()) + "\n\n" + review.preview())) return;
                        if (!reviewCurrent(run)) return;
                        startSqlExecution(run, review);
                        launched = true;
                    } catch (java.util.concurrent.CancellationException cancelled) {
                        return;
                    } catch (Exception error) {
                        appendMessage(tr("Error"), rootCause(error).getMessage());
                        outputTabs.setSelectedComponent(messagesScroll);
                        return;
                    } finally {
                        writeReviewWorker = null;
                        if (!launched) setRunning(false);
                    }
                }
            };
            writeReviewWorker.execute();
        }
    }

    private void startFederatedQuery(FederatedQuery.Plan plan, SqlEditorPane target, String document,
                                     String sql, int scriptOffset) {
        JdbcSession origin = session;
        int limit = rowLimit() == Integer.MAX_VALUE ? 1000 : Math.min(rowLimit(), FederatedQuery.MAX_PAGE_SIZE);
        var pager = new FederatedQuery.Pager(plan);
        var output = documents.get(target).output;
        output.clearResults();
        output.tabs.setSelectedComponent(output.messagesScroll);
        appendMessage(tr("Consulta entre conexiones"), plan.sources());
        var cancellation = new JdbcSession.QueryCancellation();
        queryCancellation = cancellation;
        var operation = BackgroundOperations.create(BackgroundOperations.Kind.QUERY,
                tr("Consulta entre conexiones"), plan.sources(), cancellation::request, null);
        queryOperation = operation;
        worker = new SwingWorker<>() {
            private FederatedQuery.Page initial;
            @Override protected List<StatementOutcome> doInBackground() throws Exception {
                try {
                    operation.awaitTurn();
                    int[] completed = {0};
                    initial = pager.page(0, limit, cancellation, branch -> {
                        operation.progress(completed[0]++ * 100 / plan.branches().size(), branch.session().profile().name());
                        publish(branch.session().profile().name());
                    });
                    return List.of(new StatementOutcome(1, sql, initial.result(), null,
                            new JdbcDatabaseContext.Namespace("", ""), origin.profile().type()));
                } finally {
                    cancellation.awaitCleanup();
                }
            }
            @Override protected void process(List<String> names) {
                if (!disposed) appendMessage(output.messages, tr("Leyendo conexión"), String.join("\n", names));
            }
            @Override protected void done() {
                try {
                    if (disposed) return;
                    if (cancellation.requested() || isCancelled()) {
                        operation.cancelled(tr("Consulta cancelada"));
                        statusConsumer.accept(tr("Consulta cancelada"));
                        return;
                    }
                    QueryResult result = get().get(0).result();
                    addResultTab(tr("Resultado combinado"), result, origin, "", limit,
                            new JdbcDatabaseContext.Namespace("", ""), origin.profile().type()).attachFederated(pager, initial);
                    output.tabs.setSelectedIndex(0);
                    String summary = result.rows().size() + tr(" filas") + " · " + plan.sources();
                    if (result.truncated()) summary += " · " + tr("Hay más páginas.");
                    appendMessage(output.messages, tr("Resultado combinado"), summary);
                    statusConsumer.accept(summary);
                    operation.complete(summary);
                } catch (Exception error) {
                    Throwable cause = rootCause(error);
                    operation.fail(cause);
                    var diagnostic = com.nexodb.db.SqlDiagnostic.analyze(cause, sql, document, scriptOffset);
                    appendMessage(output.messages, tr("Error"), diagnostic.display());
                    addDiagnosticTab("Error", diagnostic, () -> locateError(target, document, diagnostic));
                    output.tabs.setSelectedComponent(output.messagesScroll);
                    statusConsumer.accept(tr("Error al ejecutar la consulta"));
                } finally {
                    queryOperation = null;
                    queryCancellation = null;
                    if (!disposed) setRunning(false);
                }
            }
        };
        setRunning(true);
        worker.execute();
    }

    private boolean reviewCurrent(EditorExecution run) {
        if (session == run.session() && editor == run.editor() && !readOnly.isSelected()
                && run.database().equals(activeDatabase()) && run.document().equals(editor.documentText())) return true;
        statusConsumer.accept(tr("Cambió la sesión, la transacción o el destino. Vuelve a revisar el script SQL."));
        return false;
    }

    private void startSqlExecution(EditorExecution run, SqlWriteReview review) {
        var executingSession = run.session();
        var executedEditor = run.editor();
        var executedDocument = run.document();
        var statements = run.statements();
        var statementOffsets = run.offsets();
        var effectiveType = run.type();
        boolean hasUse = run.hasUse();
        boolean readsOnly = run.readsOnly();
        int limit = run.limit();
        String executionDatabase = run.database();
        var output = documents.get(executedEditor).output;
        output.clearResults();
        var drops = statements.stream().map(sql -> SqlExecutionPolicy.droppedDatabase(sql, effectiveType).orElse("")).toList();
        boolean includesDrop = drops.stream().anyMatch(name -> !name.isBlank());
        if (includesDrop) output.tabs.setSelectedComponent(output.messagesScroll);
        appendMessage(tr("Ejecutando ") + statements.size() + (statements.size() == 1 ? tr(" sentencia") : tr(" sentencias")), preview(run.sql()));
        var cancellation = new JdbcSession.QueryCancellation();
        record DropWait(String name, long started) {}
        var waiting = new java.util.concurrent.atomic.AtomicReference<DropWait>();
        var heartbeat = new Timer(5_000, event -> {
            var active = waiting.get();
            if (!disposed && active != null) {
                long seconds = (System.nanoTime() - active.started()) / 1_000_000_000;
                appendMessage(output.messages, tr("Esperando la respuesta del servidor para DROP DATABASE"),
                        displayObject(active.name()) + " · " + seconds + " s");
            }
        });
        queryCancellation = cancellation;
        BackgroundOperations.Operation operation = BackgroundOperations.create(BackgroundOperations.Kind.QUERY,
                tr("Consulta SQL"), executingSession.profile().name(), () -> {
                    cancellation.request();
                    SwingUtilities.invokeLater(() -> {
                        if (disposed || cancellation != queryCancellation) return;
                        state.setText(tr("Cancelando consulta…"));
                        updateActions();
                    });
                }, null);
        queryOperation = operation;
        worker = new SwingWorker<>() {
            @Override protected List<StatementOutcome> doInBackground() throws Exception {
                try {
                    operation.awaitTurn();
                    if (includesDrop && SqlBackupService.supported(effectiveType)) previewDrops();
                    if (review == null) return executeStatements().value();
                    return review.execute(executingSession, this::executeStatements);
                } finally {
                    cancellation.awaitCleanup();
                }
            }

            private void previewDrops() {
                for (String name : new LinkedHashSet<>(drops)) {
                    if (name.isBlank() || cancellation.requested()) continue;
                    publish(tr("Leyendo tablas y vistas de ") + displayObject(name));
                    try {
                        var visible = SqlBackupService.dropPreview(executingSession, name);
                        var detail = new ArrayList<String>();
                        detail.add(tr("Objetos visibles antes de enviar el borrado") + " · " + displayObject(name));
                        for (var item : visible.stream().limit(100).toList()) {
                            detail.add(tr(item.kind() == SqlBackupService.Kind.VIEW ? "Vista" : "Tabla") + " · " + displayObject(item.name()));
                        }
                        if (visible.size() > 100) detail.add(tr("Se muestran los primeros 100 objetos."));
                        if (visible.isEmpty()) detail.add(tr("El catálogo no devolvió tablas ni vistas visibles."));
                        publish(String.join("\n", detail));
                    } catch (Exception unavailable) {
                        if (!cancellation.requested()) publish(tr("No se pudo leer la lista previa de tablas y vistas.") + " · " + displayObject(name));
                    }
                }
            }

            @Override protected void process(List<String> notices) {
                if (!disposed) appendMessage(output.messages, tr("Eliminación de base"), String.join("\n", notices));
            }

            private SqlWriteReview.Result<List<StatementOutcome>> executeStatements() throws SQLException {
                // The combo box is only a view. Re-assert the catalog on the
                // same JDBC connection immediately before executing so a
                // previous tab/operation cannot leak another database context.
                var connection = executingSession.connection();
                DatabaseType catalogType = effectiveType == DatabaseType.GENERIC && hasUse ? executingSession.effectiveType() : effectiveType;
                JdbcDatabaseContext.ensure(connection, catalogType, executionDatabase);
                executingSession.setReadOnly(run.executeReadOnly());
                String startingCatalog = JdbcDatabaseContext.Namespace.capture(connection).catalog();
                List<StatementOutcome> outcomes = new ArrayList<>();
                int completed = 0;
                boolean failed = false;
                try {
                    for (int i = 0; i < statements.size() && !cancellation.requested(); i++) {
                        int index = i + 1;
                        operation.progress((int)((long)i*100/statements.size()),tr("Sentencia ")+index+tr(" de ")+statements.size());
                        String statement = statements.get(i);
                        String drop = drops.get(i);
                        boolean use = JdbcDatabaseContext.isUseStatement(statement);
                        var namespace = JdbcDatabaseContext.Namespace.capture(connection);
                        long started = System.nanoTime();
                        try {
                            if (!drop.isBlank()) {
                                waiting.set(new DropWait(drop, started));
                                publish(tr("Eliminando base ") + displayObject(drop) + " · "
                                        + tr("El servidor ejecuta el borrado como una sola sentencia."));
                            }
                            int statementLimit = limit == Integer.MAX_VALUE && QueryPaging.supported(statement) ? 1000 : limit;
                            List<QueryResult> results;
                            if (use && JdbcDatabaseContext.applyUse(connection, catalogType, statement)) {
                                results = List.of(QueryResult.update(0, (System.nanoTime()-started)/1_000_000));
                            } else {
                                results = executingSession.executeAllEditable(statement, statementLimit, review, i, cancellation);
                            }
                            if (!drop.isBlank()) publish(tr("El servidor completó DROP DATABASE") + " · " + displayObject(drop));
                            completed++;
                            if (use) namespace = JdbcDatabaseContext.Namespace.capture(connection);
                            for (QueryResult result : results) outcomes.add(new StatementOutcome(index, statement, result, null, namespace, catalogType));
                            long rows = results.stream().mapToLong(result -> result.hasRows() ? result.rows().size() : Math.max(0, result.updateCount())).sum();
                            recordHistory(executingSession, historyDatabase(namespace, executionDatabase), statement, (System.nanoTime()-started)/1_000_000, rows, "");
                        } catch (Exception error) {
                            if (!drop.isBlank() && cancellation.requested()) {
                                publish(tr("Resultado de DROP DATABASE sin confirmar. Actualiza el catálogo antes de repetir.")
                                        + " · " + displayObject(drop));
                            }
                            if (cancellation.requested()) break;
                            failed = true;
                            if (error instanceof JdbcSession.ExecutionException partial) {
                                for (QueryResult result : partial.results()) outcomes.add(new StatementOutcome(index, statement, result, null, namespace, catalogType));
                            }
                            Throwable cause = rootCause(error);
                            outcomes.add(new StatementOutcome(index, statement, null, cause, namespace, catalogType));
                            recordHistory(executingSession, historyDatabase(namespace, executionDatabase), statement, (System.nanoTime()-started)/1_000_000, 0, cause.getMessage());
                            if (use || !readsOnly || SqlExecutionPolicy.sessionVariableAssignment(statement, effectiveType)) break;
                        } finally {
                            if (!drop.isBlank()) waiting.set(null);
                        }
                    }
                } finally {
                    if (hasUse && JdbcDatabaseContext.supportsUse(catalogType) && !startingCatalog.isBlank()) {
                        JdbcDatabaseContext.ensure(connection, catalogType, startingCatalog);
                    }
                }
                return new SqlWriteReview.Result<>(outcomes, completed, failed, cancellation.requested());
            }

            @Override protected void done() {
                try {
                    if (disposed) return;
                    BackgroundOperations.State executionState = operation.snapshot().state();
                    if (cancellation.requested() || isCancelled()
                            || executionState == BackgroundOperations.State.CANCELLED
                            || executionState == BackgroundOperations.State.TIMED_OUT) {
                        operation.cancelled(tr("Consulta cancelada"));
                        statusConsumer.accept(executionState == BackgroundOperations.State.TIMED_OUT
                                ? tr("Tiempo agotado") : tr("Consulta cancelada"));
                        return;
                    }
                    List<StatementOutcome> outcomes = get();
                    int resultTabs = 0;
                    int errors = 0;
                    long totalRows = 0;
                    Runnable firstError=null;
                    for (StatementOutcome outcome : outcomes) {
                        if (outcome.error() != null) {
                            errors++;
                            var diagnostic=com.nexodb.db.SqlDiagnostic.analyze(outcome.error(),outcome.sql(),executedDocument,statementOffsets.get(outcome.index()-1));
                            appendMessage(tr("Error en sentencia ") + outcome.index(), diagnostic.display());Runnable locate=()->locateError(executedEditor,executedDocument,diagnostic);if(executedEditor.documentText().equals(executedDocument))executedEditor.markError(diagnostic.line(),diagnostic.column(),diagnostic.explanation());addDiagnosticTab("Error " + outcome.index(),diagnostic,locate);if(firstError==null)firstError=locate;
                        } else if (outcome.result().hasRows()) {
                            QueryResult result = outcome.result();
                            totalRows += result.rows().size();
                            String name = resultTabName(outcome.sql(), outcome.index());
                            if ((hasUse || outcome.catalogType() == DatabaseType.POSTGRESQL) && !outcome.namespace().catalog().isBlank())
                                name = outcome.namespace().catalog() + " · " + name;
                            addResultTab(name, result, executingSession, outcome.sql(), limit, outcome.namespace(), outcome.catalogType());
                            resultTabs++;
                            boolean virtual = limit == Integer.MAX_VALUE && QueryPaging.supported(outcome.sql());
                            String suffix = result.truncated() ? (virtual?tr(" (carga virtual; desplázate para continuar)"):tr(" (límite alcanzado)")) : "";
                            appendMessage(tr("Resultado ") + outcome.index(), result.rows().size() + tr(" filas") + suffix
                                    + tr(" en ") + result.elapsedMillis() + " ms");
                        } else if (JdbcDatabaseContext.isUseStatement(outcome.sql()) && !outcome.namespace().catalog().isBlank()) {
                            appendMessage(tr("Sentencia ") + outcome.index(), tr("Base activa: ") + outcome.namespace().catalog());
                        } else {
                            QueryResult result = outcome.result();
                            appendMessage(tr("Sentencia ") + outcome.index(), result.updateCount() + tr(" filas afectadas en ")
                                    + result.elapsedMillis() + " ms");
                            if (!SqlExecutionPolicy.sessionVariableAssignment(outcome.sql(), effectiveType)) {
                                addUpdateTab(tr("Sentencia ") + outcome.index(), result.updateCount(), result.elapsedMillis());
                            }
                        }
                    }
                    if (includesDrop && resultTabs == 0 && errors == 0) output.tabs.setSelectedComponent(output.messagesScroll);
                    else if (outputTabs.getTabCount() > 1) outputTabs.setSelectedIndex(0);
                    else outputTabs.setSelectedComponent(messagesScroll);
                    if(firstError!=null)firstError.run();
                    statusConsumer.accept(outcomes.stream().map(StatementOutcome::index).distinct().count() + tr(" sentencias · ") + totalRows + tr(" filas · ") + errors + tr(" errores"));
                    if(errors>0)operation.fail(errors+tr(" errores"));else operation.complete(totalRows+tr(" filas"));
                } catch (Exception ex) {
                    Throwable cause = rootCause(ex);
                    operation.fail(cause);
                    appendMessage("Error", cause.getMessage());
                    outputTabs.setSelectedComponent(messagesScroll);
                    statusConsumer.accept(tr("Error al ejecutar la consulta"));
                }finally{heartbeat.stop();queryOperation=null;queryCancellation=null;if(!disposed)setRunning(false);}
            }
        };
        if (!queryRunning) setRunning(true);
        if (includesDrop) heartbeat.start();
        worker.execute();
    }
    private static String historyDatabase(JdbcDatabaseContext.Namespace namespace, String selected) {
        if (!namespace.catalog().isBlank()) return namespace.catalog();
        return selected.isBlank() ? namespace.schema() : selected;
    }
    private void locateError(SqlEditorPane target,String snapshot,com.nexodb.db.SqlDiagnostic diagnostic){if(!queryEditors.contains(target))return;if(!target.documentText().equals(snapshot)){statusConsumer.accept(tr("El texto cambió desde la ejecución; la posición del error corresponde a la versión ejecutada."));return;}selectQuery(target);target.goToError(diagnostic.line(),diagnostic.column());}
    private void addDiagnosticTab(String title,com.nexodb.db.SqlDiagnostic diagnostic,Runnable locate){int messagesIndex=outputTabs.indexOfComponent(messagesScroll);outputTabs.insertTab(uniqueTabName(title),IconFactory.of(IconFactory.Kind.INFO,16),new SqlErrorPanel(diagnostic,locate),null,Math.max(0,messagesIndex));}

    private void recordHistory(JdbcSession origin,String database,String sql,long millis,long rows,String error){try{history.add(new QueryHistoryStore.Entry(java.time.Instant.now(),origin.profile().name(),database,sql,millis,rows,error==null?"":error));}catch(Exception failure){SwingUtilities.invokeLater(()->statusConsumer.accept(tr("No se pudo guardar el historial SQL.")));}}

    private void dismissCompletionOrCancelSql() {
        boolean completing = completionPopup.isVisible() || !queryRunning
                && (deferredCompletion != null || completionTimer.isRunning() || columnWorker != null && !columnWorker.isDone());
        dismissCompletions();
        if (!completing) cancelSql();
    }

    private void dismissCompletions() {
        deferredCompletion = null;
        completionGeneration++;
        completionTimer.stop();
        if (columnWorker != null) columnWorker.cancel(true);
        completionPopup.setVisible(false);
    }

    private void cancelSql() {
        if (writeReviewWorker != null && !writeReviewWorker.isDone()) {
            writeReviewWorker.cancel(true);
            return;
        }
        if(outputTabs.getSelectedComponent() instanceof QueryResultPanel panel&&panel.canCancel()){panel.cancelOperation();return;}
        if (worker == null || worker.isDone() || session == null) return;
        if(queryOperation!=null){queryOperation.requestCancel();return;}
        try {
            session.cancel();
            worker.cancel(true);
            appendMessage(tr("Cancelada"), tr("La consulta fue cancelada."));
        } catch (SQLException e) {
            appendMessage(tr("Error al cancelar"), e.getMessage());
        }
    }

    private void transaction(boolean doCommit) {
        if (session == null || savingResult || !finishResultEditing() || savingResult) return;
        if(doCommit && hasPendingResultChanges()) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Pulsa Guardar en los resultados antes de hacer Commit."),tr("Cambios pendientes"),JOptionPane.INFORMATION_MESSAGE);return;
        }
        if(!confirm.test(doCommit?"Confirmar transacción":"Revertir transacción",tr(doCommit?"¿Confirmar los cambios pendientes de la transacción en esta conexión?":"¿Revertir los cambios pendientes de la transacción en esta conexión?")+"\n"+session.profile().name()))return;
        try {
            if (doCommit) session.commit(); else session.rollback();
            resultPanels().filter(panel -> panel.origin()==session).forEach(panel -> panel.transactionFinished(!doCommit));
            appendMessage(doCommit ? "Commit" : "Rollback", tr("Transacción completada."));
        } catch (SQLException e) {
            appendMessage("Error", e.getMessage());
        }
    }

    private void changeAutoCommit() {
        if (session == null) return;
        if(savingResult || !finishResultEditing() || savingResult){try{autoCommit.setSelected(session.getAutoCommit());}catch(SQLException ignored){}return;}
        if(!confirm.test("Cambiar Auto-commit",tr(autoCommit.isSelected()?"Al activar Auto-commit se confirman los cambios de la transacción actual. ¿Continuar?":"Los siguientes cambios requerirán Commit o Rollback. ¿Desactivar Auto-commit?"))){autoCommit.setSelected(!autoCommit.isSelected());return;}
        try {
            session.setAutoCommit(autoCommit.isSelected());
            if(autoCommit.isSelected())resultPanels().filter(panel -> panel.origin()==session).forEach(panel -> panel.transactionFinished(false));
        } catch (SQLException e) {
            autoCommit.setSelected(!autoCommit.isSelected());
            appendMessage("Error", e.getMessage());
        }
        updateActions();
    }

    private void exportData() {
        if(outputTabs.getSelectedComponent() instanceof QueryResultPanel panel){panel.exportData();return;}
        if (currentResult == null || !currentResult.hasRows()) return;
        String tableName = outputTabs.getTitleAt(outputTabs.getSelectedIndex());
        ExportChooser.Request request = ExportChooser.choose(this, tableName);
        if (request == null) return;
        QueryResult result = currentResult;
        export.setEnabled(false);
        progress.setVisible(true);
        busyConsumer.accept(true);
        statusConsumer.accept(tr("Exportando ") + tableName + "…");
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                DataExporter.write(result, request.path(), request.format(), tableName);
                return null;
            }
            @Override protected void done() {
                progress.setVisible(false);
                busyConsumer.accept(false);
                updateActions();
                try {
                    get();
                    statusConsumer.accept(request.format() + tr(" exportado: ") + request.path().getFileName());
                } catch (Exception error) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    JOptionPane.showMessageDialog(DialogPosition.owner(QueryPanel.this), cause.getMessage(), tr("No se pudo exportar"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private QueryResultPanel addResultTab(String requestedName, QueryResult result, JdbcSession origin, String sql, int limit,
                              JdbcDatabaseContext.Namespace namespace, DatabaseType catalogType) {
        long renderStarted=System.nanoTime();
        ResultTableModel model = new ResultTableModel();
        model.setResult(result);
        JTable resultTable = createResultTable(model);
        resizeColumns(resultTable);
        QueryResultPanel panel = new QueryResultPanel(origin,result,model,resultTable,sql,limit,namespace,catalogType, saving -> {
            savingResult=saving;progress.setVisible(saving);busyConsumer.accept(saving);updateActions();
        },statusConsumer,this::resizeColumns);
        panel.putClientProperty(RESULT_PROPERTY, result);
        panel.setColumnEditor(columnEditor);
        panel.setExportAction(this::exportData);
        panel.compareLoadedAction(() -> compareLoaded(panel), () -> panel.canCompareLoaded()
                && resultPanels().anyMatch(other -> other != panel && other.canCompareLoaded()));
        panel.setWriteEnabled(()->readOnly.setSelected(false));panel.setRowLimit(this::rowLimit);
        panel.setRenderMillis((System.nanoTime()-renderStarted)/1_000_000L);
        int messagesIndex = outputTabs.indexOfComponent(messagesScroll);
        outputTabs.insertTab(uniqueTabName(requestedName), IconFactory.of(IconFactory.Kind.TABLE, 16),
                panel, (namespace.catalog().isBlank() ? "" : namespace.catalog() + " · ") + result.rows().size() + tr(" filas"), Math.max(0, messagesIndex));
        return panel;
    }

    private void addUpdateTab(String requestedName, int count, long elapsed) {
        JLabel label = new JLabel("<html><div style='text-align:center'><b>" + count
                + tr(" filas afectadas</b><br>Completado en ") + elapsed + " ms</div></html>", JLabel.CENTER);
        label.setBorder(new EmptyBorder(30, 30, 30, 30));
        JScrollPane panel = new JScrollPane(label);
        int messagesIndex = outputTabs.indexOfComponent(messagesScroll);
        outputTabs.insertTab(uniqueTabName(requestedName), IconFactory.of(IconFactory.Kind.INFO, 16),
                panel, null, Math.max(0, messagesIndex));
    }

    private record LoadedChoice(String label, QueryResultPanel panel) {
        @Override public String toString() { return label; }

        MappedComparisonDialog.Loaded capture() {
            return new MappedComparisonDialog.Loaded(label, panel.comparisonResult());
        }
    }

    private void compareLoaded(QueryResultPanel origin) {
        var choices = new ArrayList<LoadedChoice>();
        LoadedChoice source = null;
        for (var pane : queryEditors) {
            var document = documents.get(pane);
            var tabs = document.output.tabs;
            for (int i = 0; i < tabs.getTabCount(); i++) {
                if (!(tabs.getComponentAt(i) instanceof QueryResultPanel panel) || !panel.canCompareLoaded()) continue;
                var item = new LoadedChoice(document.title + " · " + tabs.getTitleAt(i), panel);
                if (panel == origin) source = item;
                else choices.add(item);
            }
        }
        if (source == null || choices.isEmpty()) return;
        var options = choices.toArray(LoadedChoice[]::new);
        var owner = SwingUtilities.getWindowAncestor(this);
        var selected = (LoadedChoice) JOptionPane.showInputDialog(owner, tr("Elige otro resultado cargado."),
                tr("Comparar resultados cargados"), JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (selected != null && origin.canCompareLoaded() && selected.panel().canCompareLoaded()) {
            new MappedComparisonDialog(owner, source.capture(), selected.capture()).setVisible(true);
        }
    }

    private void addMessageTab(String requestedName, String message) {
        JTextArea text = new JTextArea(message == null ? tr("Error desconocido") : message);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        text.setMargin(new Insets(12, 14, 12, 14));
        JScrollPane panel = new JScrollPane(text);
        int messagesIndex = outputTabs.indexOfComponent(messagesScroll);
        outputTabs.insertTab(uniqueTabName(requestedName), IconFactory.of(IconFactory.Kind.CANCEL, 16),
                panel, null, Math.max(0, messagesIndex));
    }

    private String uniqueTabName(String requested) {
        String base = requested == null || requested.isBlank() ? tr("Resultado") : requested;
        String candidate = base;
        int suffix = 2;
        while (tabExists(candidate)) candidate = base + " (" + suffix++ + ")";
        return candidate;
    }

    private boolean tabExists(String name) {
        for (int i = 0; i < outputTabs.getTabCount(); i++) if (name.equalsIgnoreCase(outputTabs.getTitleAt(i))) return true;
        return false;
    }

    private static String resultTabName(String sql, int index) {
        Matcher matcher = TABLE_NAME_PATTERN.matcher(sql);
        if (!matcher.find()) return tr("Resultado ") + index;
        String name = matcher.group(1);
        int dot = name.lastIndexOf('.');
        if (dot >= 0) name = name.substring(dot + 1);
        name = name.replace("`", "").replace("\"", "");
        return name.isBlank() ? tr("Resultado ") + index : name;
    }

    private void resizeColumns(JTable table) {
        for (int i = 0; i < table.getColumnCount(); i++) {
            TableColumn column = table.getColumnModel().getColumn(i);
            int preferred = Math.max(90, Math.min(360, table.getColumnName(i).length() * 10 + 30));
            int sample = Math.min(table.getRowCount(), 30);
            for (int row = 0; row < sample; row++) {
                Object value = table.getValueAt(row, i);
                if (value != null) preferred = Math.max(preferred, Math.min(360, value.toString().length() * 8 + 24));
            }
            column.setPreferredWidth(preferred);
        }
    }

    private void setRunning(boolean running) {
        queryRunning=running;
        execute.setEnabled(!running && session != null);
        cancel.setEnabled(running);
        state.setText(running ? tr("Ejecutando…") : session == null ? tr("Sin conexión") : session.profile().name());
        progress.setVisible(running);
        busyConsumer.accept(running);
        updateActions();
    }

    private void updateActions() {
        if (outputTabs.getSelectedComponent() instanceof SqlInspectionPanel inspection) inspection.refreshValidity();
        boolean connected = session != null && session.isOpen();
        boolean running = savingResult || queryRunning || externalBusy>0;
        boolean hasSql = editor != null && !editor.getText().isBlank();
        execute.setEnabled(connected && hasSql && !running);
        if (formatButton != null) formatButton.setEnabled(hasSql && !running);
        if (findButton != null) findButton.setEnabled(hasSql);
        splitEditorButton.setEnabled(hasSql && !running);
        saveSqlButton.setEnabled(editor != null && hasSql && !fileBusy);
        boolean resultCancelable=outputTabs.getSelectedComponent() instanceof QueryResultPanel panel&&panel.canCancel();
        boolean queryCancelable=queryRunning&&!savingResult&&(queryCancellation==null||!queryCancellation.requested());
        cancel.setEnabled(connected&&(queryCancelable||resultCancelable));
        boolean manual = connected && transactionsSupported && !autoCommit.isSelected();
        commit.setEnabled(manual && !running);
        rollback.setEnabled(manual && !running);
        autoCommit.setEnabled(connected && transactionsSupported && !running);
        readOnly.setEnabled(connected&&!running&&!session.profile().readOnly());
        export.setEnabled(currentResult != null && currentResult.hasRows());
        report.setEnabled(currentResult!=null&&currentResult.hasRows()&&!running);
        boolean postgres = toolbarType == DatabaseType.POSTGRESQL;
        database.setEnabled(connected && !running && toolbarType != DatabaseType.SQLITE
                && database.getItemCount() > 1 && (!postgres || postgresDatabaseSwitch != null));
        for(int i=0;i<outputTabs.getTabCount();i++)if(outputTabs.getComponentAt(i) instanceof QueryResultPanel panel)panel.setAvailable(session,running);
    }
    private int rowLimit(){return limitRows.isSelected()?((Number)maxRows.getValue()).intValue():Integer.MAX_VALUE;}

    private boolean finishResultEditing() {
        for(int i=0;i<outputTabs.getTabCount();i++)if(outputTabs.getComponentAt(i) instanceof QueryResultPanel panel && !panel.finishEditing())return false;
        return true;
    }

    private boolean hasPendingResultChanges(){
        return resultPanels().anyMatch(panel -> panel.origin()==session && panel.hasChanges());
    }

    public boolean confirmDiscardResults(){
        return !savingResult && resultPanels().allMatch(QueryResultPanel::mayDiscardChanges);
    }

    boolean confirmDiscardResults(JdbcSession origin) {
        if (savingResult) return false;
        List<QueryResultPanel> panels = resultPanels().filter(panel -> panel.origin() == origin).toList();
        if (!panels.stream().allMatch(QueryResultPanel::mayDiscardChanges)) return false;
        panels.stream().filter(QueryResultPanel::hasChanges).forEach(QueryResultPanel::discardChanges);
        return true;
    }

    private Stream<QueryResultPanel> resultPanels() {
        return queryEditors.stream().map(documents::get).flatMap(document -> resultPanels(document.output.tabs));
    }

    private static Stream<QueryResultPanel> resultPanels(JTabbedPane tabs) {
        return Stream.of(tabs.getComponents()).filter(QueryResultPanel.class::isInstance).map(QueryResultPanel.class::cast);
    }

    private void loadDatabases() {
        database.removeAllItems();
        database.setEnabled(false);
        refreshFixedNamespaceValue();
        JdbcSession target = session;
        long generation = databaseLoadGeneration;
        new SwingWorker<List<String>, Void>() {
            private Set<String> vocabulary=SqlVocabulary.base();
            private boolean transactional;
            private String initialSchema;
            private DatabaseType detected = target.profile().type();
            @Override protected List<String> doInBackground() throws Exception {
                var connection = target.connection();
                var meta = connection.getMetaData();
                vocabulary=SqlVocabulary.forDatabase(meta);
                try { transactional = meta.supportsTransactions(); } catch (SQLException ignored) {}
                detected = target.effectiveType();
                var type = detected;
                if (type == DatabaseType.SQLITE) return List.of("main");
                if (type == DatabaseType.POSTGRESQL) {
                    var names = new LinkedHashSet<String>();
                    names.add(Objects.toString(connection.getCatalog(), target.profile().database()));
                    try { names.addAll(com.nexodb.db.PostgresSupport.databases(connection)); }
                    catch (SQLException unavailable) { /* Keep the current database when discovery is denied. */ }
                    return names.stream().filter(name -> !name.isBlank()).toList();
                }
                List<String> names = new ArrayList<>();
                if (type == DatabaseType.H2 || type == DatabaseType.ORACLE) {
                    initialSchema = type == DatabaseType.ORACLE
                            ? JdbcDatabaseContext.oracleSchema(connection) : connection.getSchema();
                } else {
                    try (ResultSet rs = meta.getCatalogs()) {
                        while (rs.next()) {
                            String name = rs.getString("TABLE_CAT");
                            if (name != null && !name.isBlank()) names.add(name);
                        }
                    }
                }
                if (names.isEmpty()) {
                    try (ResultSet rs = meta.getSchemas()) {
                        while (rs.next()) {
                            String name = rs.getString("TABLE_SCHEM");
                            if (name != null && !name.isBlank()) names.add(name);
                        }
                    }
                }
                if (initialSchema != null && !initialSchema.isBlank()) names.add(initialSchema);
                names.sort(String.CASE_INSENSITIVE_ORDER);
                return names.stream().distinct().toList();
            }

            @Override protected void done() {
                if (disposed || session != target || generation != databaseLoadGeneration) return;
                try {
                    applyDatabaseScope();
                } finally {
                    loadingDatabaseScope = false;
                    resumeDeferredCompletion();
                }
            }

            private void applyDatabaseScope() {
                toolbarType = detected;
                refreshToolbarScope();
                sqlKeywords = vocabulary;
                for (SqlEditorPane pane : queryEditors) {
                    pane.setKeywords(sqlKeywords);
                    pane.setDialect(toolbarType);
                }
                if (splitPreview != null) {
                    splitPreview.setKeywords(sqlKeywords);
                    splitPreview.setDialect(toolbarType);
                }
                addSqlKeywords();
                transactionsSupported = transactional;
                try {
                    if (detected != DatabaseType.POSTGRESQL) database.addItem(SELECT_DATABASE);
                    for (String name : get()) database.addItem(name);
                    int first = detected == DatabaseType.POSTGRESQL ? 0 : 1;
                    for (int i = first; i < database.getItemCount(); i++) completionWords.add(database.getItemAt(i));
                    if (fixedCatalog() && database.getItemCount() > first) database.setSelectedIndex(first);
                    else if (requestedDatabase.isBlank()) {
                        if (initialSchema != null && !initialSchema.isBlank()) database.setSelectedItem(initialSchema);
                        else database.setSelectedIndex(0);
                    }
                    if (!fixedCatalog() && !usesSchemas()) try { target.connection().setCatalog(null); } catch (SQLException ignored) {}
                    state.setText(session.profile().name());
                } catch (Exception ignored) {
                }
                updateActions();
                boolean requested=selectRequestedDatabase();
                // Selecting an item programmatically does not reliably fire a
                // JComboBox event when it is already selected. Apply it
                // explicitly so the JDBC catalog follows the visible choice.
                if (requested || fixedCatalog() || usesSchemas()) changeDatabase();
                refreshFixedNamespaceValue();
            }
        }.execute();
    }

    private void changeDatabase() {
        if (session == null || database.getSelectedItem() == null || (!database.isEnabled() && !fixedCatalog())) return;
        String selected = database.getSelectedItem().toString();
        if (toolbarType == DatabaseType.POSTGRESQL) {
            if (restoringPostgresSelection || SELECT_DATABASE.equals(selected)) return;
            String current = activeDatabase();
            if (!selected.equals(current)) {
                restoringPostgresSelection = true;
                try { database.setSelectedItem(current); } finally { restoringPostgresSelection = false; }
                if (database.isEnabled() && postgresDatabaseSwitch != null) postgresDatabaseSwitch.accept(selected, () -> {});
                return;
            }
        }
        if (SELECT_DATABASE.equals(selected)) {
            try { session.connection().setCatalog(null); } catch (SQLException ignored) {}
            state.setText(session.profile().name());
            statusConsumer.accept(tr("Selecciona una base de datos"));
            databaseChangeConsumer.accept("");
            updateActions();
            return;
        }
        try {
            if (session.profile().type() == com.nexodb.model.DatabaseType.SQLITE) {
                // “main” is the file opened by this connection, not a JDBC
                // catalog that can be switched with setCatalog().
                state.setText(session.profile().name() + " · " + selected);
                statusConsumer.accept(tr("Base activa: ") + selected);
                loadCompletionObjects(selected);
                databaseChangeConsumer.accept(selected);
                updateActions();
                return;
            }
            JdbcDatabaseContext.ensure(session.connection(), toolbarType, selected);
            state.setText(session.profile().name() + " · " + selected);
            statusConsumer.accept(tr("Base activa: ") + selected);
            loadCompletionObjects(selected);
            databaseChangeConsumer.accept(selected);
            updateActions();
        } catch (SQLException error) {
            appendMessage(tr("No se pudo seleccionar la base"), error.getMessage());
        }
    }

    private void configureCompletionPopup() {
        completionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        completionList.setVisibleRowCount(10);
        completionList.setFixedCellHeight(24);
        completionList.setFocusable(false);
        completionList.setRequestFocusEnabled(false);
        completionList.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                label.setIcon(IconFactory.of(columnWords.contains(String.valueOf(value)) ? IconFactory.Kind.COLUMN : isKeyword(String.valueOf(value)) ? IconFactory.Kind.SQL : IconFactory.Kind.TABLE, 15));
                label.setBorder(new EmptyBorder(2, 5, 2, 8));
                return label;
            }
        });
        completionList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int index = completionList.locationToIndex(e.getPoint());
                if (index >= 0 && completionList.getCellBounds(index, index).contains(e.getPoint())) {
                    completionList.setSelectedIndex(index);
                    acceptCompletion();
                }
            }
        });
        completionScroll.setFocusable(false);
        completionScroll.setRequestFocusEnabled(false);
        completionScroll.getViewport().setFocusable(false);
        completionScroll.setPreferredSize(new Dimension(330, 245));
        completionPopup.setFocusable(false);
        completionPopup.setRequestFocusEnabled(false);
        completionPopup.setLightWeightPopupEnabled(true);
        completionPopup.setBorder(UIManager.getBorder("PopupMenu.border"));
        completionPopup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {}
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {}
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { dismissCompletions(); }
        });
        completionPopup.add(completionScroll);
    }

    private void addSqlKeywords() {
        completionWords.addAll(sqlKeywords);
    }

    public void refreshCompletions(){
        if(columnCompletion!=null)columnCompletion.clear();
        if(!activeDatabase().isBlank())loadCompletionObjects(activeDatabase());
    }

    private void loadCompletionObjects(String selectedDatabase) {
        if (session == null || selectedDatabase == null || selectedDatabase.isBlank()) return;
        JdbcSession target = session;
        long request=++completionCatalogGeneration;
        completionGeneration++;columnWords.clear();columnInsertions.clear();tableWords.clear();completionWords.clear();addSqlKeywords();
        for(int i=1;i<database.getItemCount();i++)completionWords.add(database.getItemAt(i));
        if(columnCompletion!=null)columnCompletion.clear();
        boolean postgres = target.profile().type() == com.nexodb.model.DatabaseType.POSTGRESQL;
        busyConsumer.accept(true);
        new SwingWorker<List<String>, Void>() {
            @Override protected List<String> doInBackground() throws Exception {
                List<String> names = new ArrayList<>();
                boolean catalog = target.profile().type() == com.nexodb.model.DatabaseType.MYSQL
                        || target.profile().type() == com.nexodb.model.DatabaseType.MARIADB
                        || target.profile().type() == com.nexodb.model.DatabaseType.SQLSERVER || postgres;
                try (ResultSet rs = target.connection().getMetaData().getTables(
                        catalog ? selectedDatabase : null, catalog ? null : selectedDatabase, "%", new String[]{"TABLE", "VIEW"})) {
                    while (rs.next()) {
                        String name = rs.getString("TABLE_NAME");
                        names.add(name);
                        if (postgres) {
                            String schema = rs.getString("TABLE_SCHEM");
                            if (schema != null && !schema.isBlank()) names.add(schema + "." + name);
                        }
                    }
                }
                names.sort(String.CASE_INSENSITIVE_ORDER);
                return names;
            }

            @Override protected void done() {
                try {
                    if (session != target || request!=completionCatalogGeneration || !selectedDatabase.equals(activeDatabase())) return;
                    for (String name : get()) {
                        completionWords.add(name);tableWords.add(name);
                        if (!postgres) { completionWords.add(selectedDatabase + "." + name);tableWords.add(selectedDatabase + "." + name); }
                    }
                } catch (Exception ignored) {
                } finally {
                    busyConsumer.accept(false);
                }
            }
        }.execute();
    }

    private void resumeDeferredCompletion() {
        DeferredCompletion request = deferredCompletion;
        deferredCompletion = null;
        if (request != null && editor == request.editor() && editor.isFocusOwner()
                && editor.getCaretPosition() == request.caret() && completionText().equals(request.text())) {
            showCompletions(request.forced());
        }
    }

    private void showCompletions(boolean forced) {
        if (disposed || !editor.isFocusOwner()) return;
        if (editor.hasOccurrenceSelections()) { dismissCompletions(); return; }
        if (forced) completionTimer.stop();
        String text = completionText();
        int caret = editor.getCaretPosition();
        if (caret < 0 || caret > text.length()) {
            dismissCompletions();
            return;
        }
        String token = completionToken(text, caret);
        int tail = completionTail(token);
        String prefix = token.substring(tail);
        final String filterPrefix = prefix.replace("`", "").replace("\"", "").replace("[", "").toLowerCase(Locale.ROOT);
        String beforeCaret = text.substring(0, caret);
        boolean joinPosition=SqlJoinCompletion.atJoin(beforeCaret);
        var dialect = session == null ? DatabaseType.GENERIC : session.profile().type();
        if (!SqlColumnCompletion.inCode(beforeCaret, dialect) || !forced && !joinPosition && filterPrefix.length() < 2 && tail == 0) {
            dismissCompletions();
            return;
        }
        boolean tablePosition=Pattern.compile("(?is)\\b(?:FROM|JOIN|UPDATE|INTO)\\s+[^\\s,()]*$").matcher(beforeCaret).find();
        boolean qualified=tail>0&&!tablePosition;
        columnWords.clear();columnInsertions.clear();joinInsertions.clear();renderCompletions(filterPrefix,List.of(),qualified,tablePosition);
        var slice = SqlText.statementSlice(text, caret, dialect);
        if (tablePosition) {
            for (String cte : SqlColumnCompletion.cteNames(slice.text(), slice.caret(), dialect)) {
                if (cte.toLowerCase(Locale.ROOT).startsWith(filterPrefix)) {
                    completionModel.removeElement(cte);
                    completionModel.add(0, cte);
                    columnInsertions.put(cte, new SqlColumnCompletion.Suggestion(cte, cte, cte, "", ""));
                }
            }
            if (completionModel.isEmpty()) completionPopup.setVisible(false); else showCompletionList();
        }
        if (loadingDatabaseScope) {
            // Selecting the initial JDBC scope clears completion caches and invalidates in-flight workers.
            deferredCompletion = new DeferredCompletion(editor, text, caret, forced);
            return;
        }
        if(joinPosition&&joinCompletion!=null){
            long request=++completionGeneration;JdbcSession target=session;SqlJoinCompletion provider=joinCompletion;String db=activeDatabase();
            new SwingWorker<List<SqlJoinCompletion.Suggestion>,Void>(){protected List<SqlJoinCompletion.Suggestion> doInBackground()throws Exception{return provider.suggestions(text,caret,db);}protected void done(){if(request!=completionGeneration||session!=target||caret!=editor.getCaretPosition()||!text.equals(completionText())||!editor.isFocusOwner())return;try{List<String> fallback=new ArrayList<>();for(int i=0;i<completionModel.size();i++)fallback.add(completionModel.get(i));var suggestions=get();if(suggestions.isEmpty())return;completionModel.clear();joinInsertions.clear();for(var suggestion:suggestions){joinInsertions.put(suggestion.label(),suggestion.insertion());completionModel.addElement(suggestion.label());}for(String value:fallback)if(completionModel.size()<60)completionModel.addElement(value);showCompletionList();}catch(Exception ignored){}}}.execute();return;
        }
        if(tablePosition||columnCompletion==null)return;
        long request=++completionGeneration;
        if(columnWorker!=null)columnWorker.cancel(true);
        JdbcSession target=session;SqlColumnCompletion provider=columnCompletion;
        String db=activeDatabase();
        String qualifier=qualified?token.substring(0,tail-1):"";
        List<String> known=List.copyOf(completionWords);
        columnWorker=new SwingWorker<>(){
            protected List<SqlColumnCompletion.Suggestion> doInBackground()throws Exception{return provider.suggestions(slice.text(),slice.caret(),qualifier,db,known);}
            protected void done(){
                if(isCancelled()||request!=completionGeneration||session!=target||caret!=editor.getCaretPosition()||!text.equals(completionText())||!editor.isFocusOwner())return;
                try{List<SqlColumnCompletion.Suggestion> suggestions=get();List<String> labels=suggestions.stream().map(SqlColumnCompletion.Suggestion::label).toList();columnWords.clear();columnWords.addAll(labels);columnInsertions.clear();for(var suggestion:suggestions)columnInsertions.put(suggestion.label(),suggestion);renderCompletions(filterPrefix,labels,qualified,false);}catch(Exception ignored){}
            }
        };
        columnWorker.execute();
    }

    private void renderCompletions(String filterPrefix,List<String> columns,boolean qualified,boolean tablePosition) {
        completionModel.clear();
        Set<String> matches=new LinkedHashSet<>();
        columns.stream().filter(value->filterPrefix.isEmpty()||value.toLowerCase(Locale.ROOT).startsWith(filterPrefix)).sorted(String.CASE_INSENSITIVE_ORDER).forEach(matches::add);
        if (tablePosition) {
            rankedTableMatches(filterPrefix, 60).forEach(matches::add);
        } else if(!qualified)completionWords.stream()
                .filter(value -> filterPrefix.isEmpty() || value.toLowerCase(Locale.ROOT).startsWith(filterPrefix))
                .sorted((a, b) -> {
                    boolean ak = isKeyword(a), bk = isKeyword(b);
                    if (ak != bk) return ak ? -1 : 1;
                    return a.compareToIgnoreCase(b);
                }).limit(60).forEach(matches::add);
        for (String match : matches.stream().limit(60).toList()) completionModel.addElement(match);
        if (completionModel.isEmpty()) { completionPopup.setVisible(false); return; }
        showCompletionList();
    }

    /**
     * Keeps only the best table matches while scanning the catalog. Sorting the
     * complete catalog on every keystroke can block Swing on large databases.
     */
    private List<String> rankedTableMatches(String filter, int limit) {
        Comparator<String> order = completionOrder(filter);
        PriorityQueue<String> best = new PriorityQueue<>(Math.max(1, limit), order.reversed());
        for (String value : tableWords) {
            if (!completionMatches(value, filter, true)) continue;
            if (best.size() < limit) best.offer(value);
            else if (order.compare(value, best.peek()) < 0) { best.poll(); best.offer(value); }
        }
        List<String> matches = new ArrayList<>(best);
        matches.sort(order);
        return matches;
    }

    private static boolean completionMatches(String value, String filter, boolean allowContains) {
        if (filter == null || filter.isEmpty()) return true;
        String candidate = value == null ? "" : value.toLowerCase(Locale.ROOT);
        String query = filter.toLowerCase(Locale.ROOT);
        return allowContains ? candidate.contains(query) : candidate.startsWith(query);
    }

    private static Comparator<String> completionOrder(String filter) {
        String query = filter == null ? "" : filter.toLowerCase(Locale.ROOT);
        return (left, right) -> {
            int leftRank = matchRank(left, query);
            int rightRank = matchRank(right, query);
            if (leftRank != rightRank) return Integer.compare(leftRank, rightRank);
            int leftIndex = matchIndex(left, query);
            int rightIndex = matchIndex(right, query);
            if (leftIndex != rightIndex) return Integer.compare(leftIndex, rightIndex);
            return left.compareToIgnoreCase(right);
        };
    }

    private static int matchRank(String value, String query) {
        if (query.isEmpty()) return 0;
        String candidate = value == null ? "" : value.toLowerCase(Locale.ROOT);
        return candidate.startsWith(query) ? 0 : 1;
    }

    private static int matchIndex(String value, String query) {
        if (query.isEmpty()) return 0;
        String candidate = value == null ? "" : value.toLowerCase(Locale.ROOT);
        int index = candidate.indexOf(query);
        return index < 0 ? Integer.MAX_VALUE : index;
    }

    private void showCompletionList(){
        completionList.setSelectedIndex(0);
        int visibleRows = Math.max(1, Math.min(10, completionModel.size()));
        completionScroll.setPreferredSize(new Dimension(joinInsertions.isEmpty()?330:Math.min(780,Math.max(420,editor.getWidth()-30)), visibleRows * completionList.getFixedCellHeight() + 5));
        completionPopup.setPopupSize(completionScroll.getPreferredSize());
        try {
            Rectangle2D caret = editor.modelToView2D(editor.getCaretPosition());
            completionPopup.show(editor, (int) caret.getX(), (int) (caret.getY() + caret.getHeight()));
            SwingUtilities.invokeLater(editor::requestFocusInWindow);
        } catch (Exception ignored) {
            completionPopup.setVisible(false);
        }
    }

    private String completionText() {
        // Caret and edit offsets refer to the document, while getText() may export CRLF.
        try { return editor.getDocument().getText(0, editor.getDocument().getLength()); }
        catch (javax.swing.text.BadLocationException error) { throw new IllegalStateException(error); }
    }

    static String completionToken(String text, int caret) {
        int start = caret;
        while (start > 0) {
            char c = text.charAt(start - 1);
            if ((c == '"' || c == '`' || c == ']') && (start == caret || text.charAt(start) == '.')) {
                int open = openingIdentifierQuote(text, start - 1, c);
                if (open >= 0) {
                    start = open;
                    continue;
                }
            }
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '.' || c == '`'
                    || c == '"' || c == '[' || c == ']')) break;
            start--;
        }
        return text.substring(start, caret);
    }

    private static int openingIdentifierQuote(String text, int end, char closer) {
        char opener = closer == ']' ? '[' : closer;
        for (int i = end - 1, limit = Math.max(0, end - 512); i >= limit; i--) {
            if (text.charAt(i) == '\n' || text.charAt(i) == '\r') break;
            if (i > limit && text.charAt(i) == closer && text.charAt(i - 1) == closer) {
                i--;
            } else if (text.charAt(i) == opener) return i;
        }
        return -1;
    }

    private static int completionTail(String token) {
        int tail = 0;
        char closer = 0;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (closer != 0) {
                if (c == closer && i + 1 < token.length() && token.charAt(i + 1) == closer) i++;
                else if (c == closer) closer = 0;
            } else if (c == '.') tail = i + 1;
            else if (c == '"' || c == '`' || c == '[') closer = c == '[' ? ']' : c;
        }
        return tail;
    }

    private void completionMove(int direction, String defaultAction) {
        if (!completionPopup.isVisible()) { invokeEditorAction(defaultAction); return; }
        int next = Math.max(0, Math.min(completionModel.size() - 1, completionList.getSelectedIndex() + direction));
        completionList.setSelectedIndex(next);
        completionList.ensureIndexIsVisible(next);
    }

    private void completionAcceptOrDefault(String defaultAction) {
        if (completionPopup.isVisible() && completionList.getSelectedValue() != null) acceptCompletion();
        else invokeEditorAction(defaultAction);
    }

    private void invokeEditorAction(String name) {
        Action action = editor.getActionMap().get(name);
        if (action == null) {
            for (Action candidate : editor.getActions()) {
                if (name.equals(candidate.getValue(Action.NAME))) { action = candidate; break; }
            }
        }
        if (action != null) action.actionPerformed(new ActionEvent(editor, ActionEvent.ACTION_PERFORMED, name));
    }

    private void acceptCompletion() {
        String selected = completionList.getSelectedValue();
        if (selected == null) return;
        String text = completionText();
        int caret = editor.getCaretPosition();
        if (caret < 0 || caret > text.length()) {
            dismissCompletions();
            return;
        }
        String token = completionToken(text, caret);
        if(joinInsertions.containsKey(selected)){replaceCompletion(caret-token.length(),caret,joinInsertions.get(selected));return;}
        if(tableWords.contains(selected) && !columnInsertions.containsKey(selected)){
            String quote=session!=null&&(session.profile().type()==com.nexodb.model.DatabaseType.MYSQL||session.profile().type()==com.nexodb.model.DatabaseType.MARIADB)?"`":"\"";
            var edit=SqlTableAliases.complete(text,caret,selected,quote);
            if(edit!=null){replaceCompletion(edit.start(),edit.end(),edit.insertion());return;}
        }
        int tail = completionTail(token);
        int replaceLength = token.length() - tail;
        var column = columnInsertions.get(selected);
        String insertion = column != null ? column.insertion()
                : selected.contains(".") && tail > 0 ? selected.substring(selected.lastIndexOf('.') + 1) : selected;
        String typed = token.substring(tail);
        if (column != null) {
            String field = column.column();
            if (!field.matches("[\\p{L}_$][\\p{L}\\p{N}_$]*") || sqlKeywords.contains(field.toUpperCase(Locale.ROOT))
                    || columnCompletion != null && columnCompletion.needsCaseQuoting(field) || typed.startsWith("`") || typed.startsWith("\"") || typed.startsWith("[")) {
                String identifier = columnCompletion == null ? "\"" + field.replace("\"", "\"\"") + "\"" : columnCompletion.identifier(field);
                insertion = insertion.substring(0, insertion.length() - field.length()) + identifier;
            }
        }
        replaceCompletion(caret-replaceLength,caret,insertion);
    }

    private void replaceCompletion(int start, int end, String insertion) {
        editor.editAtomically(() -> {
            try {
                editor.getDocument().remove(start,end-start);
                editor.getDocument().insertString(start,insertion,null);
                editor.setCaretPosition(start+insertion.length());
            } catch (javax.swing.text.BadLocationException error) {
                throw new IllegalStateException(error);
            }
        });
        dismissCompletions();
        editor.requestFocusInWindow();
    }

    private boolean isKeyword(String value) { return value != null && sqlKeywords.contains(value.toUpperCase(Locale.ROOT)); }

    private record EditorExecution(JdbcSession session, SqlEditorPane editor, String document, String sql,
                                   List<String> statements, List<Integer> offsets, DatabaseType type, boolean hasUse,
                                   boolean readsOnly, String database, int limit, boolean executeReadOnly) {}

    private record StatementOutcome(int index, String sql, QueryResult result, Throwable error,
                                    JdbcDatabaseContext.Namespace namespace, DatabaseType catalogType) {}

    private void appendMessage(String title, String text) {
        appendMessage(messages, title, text);
    }

    Consumer<String> maintenanceMessages(String title, String scope) {
        var output = documents.get(editor).output;
        output.tabs.setSelectedComponent(output.messagesScroll);
        appendMessage(output.messages, title, displayObject(scope));
        return detail -> {
            if (!disposed) appendMessage(output.messages, title, detail);
        };
    }

    private static String displayObject(String name) {
        return name.replace('\r', ' ').replace('\n', ' ');
    }

    private static void appendMessage(JTextArea messages, String title, String text) {
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        messages.append("[" + time + "] " + title + "\n" + (text == null ? "" : text) + "\n\n");
        messages.setCaretPosition(messages.getDocument().getLength());
    }

    private static String preview(String sql) {
        String singleLine = sql.replaceAll("\\s+", " ").trim();
        return singleLine.length() > 240 ? singleLine.substring(0, 240) + "…" : singleLine;
    }

    private static Throwable rootCause(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause;
    }
}
