package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.SchemaObjectLister;
import com.nexodb.db.SqlProjectSymbols;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.GitProjectAutomation;
import com.nexodb.util.SqlFiles;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.*;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.nio.file.*;
import java.net.URI;
import java.sql.SQLException;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Local SQL project workspace with safe file editing and command-based Git integration. */
public final class SqlProjectPanel extends JPanel {
    private record ProjectNode(Path relative,boolean directory,String state){@Override public String toString(){if(relative==null)return "";Path name=relative.getFileName();return name==null?relative.toString():name.toString();}}
    private final SqlProjectService project;private final Consumer<Path> queryOpener;
    private final java.util.function.Supplier<JdbcSession> catalogSession;
    private final java.util.function.BiConsumer<JdbcSession, SchemaItem> catalogOpener;
    private final DefaultMutableTreeNode rootNode=new DefaultMutableTreeNode();private final DefaultTreeModel treeModel=new DefaultTreeModel(rootNode);private final JTree tree=new JTree(treeModel);
    private final SqlEditorPane editor=new SqlEditorPane();private final JTextArea diff=new JTextArea();private final GitHistoryPanel history;private final JTabbedPane details=new JTabbedPane();
    private final JTextArea consoleOutput=new JTextArea(),unifiedChanges=new JTextArea();private final JTextField consoleInput=new JTextField();
    private final JLabel status=new JLabel(" "),branch=new JLabel(),remote=new JLabel(),filePath=new JLabel("Ningún archivo abierto");private final JButton save=button("Guardar"),openQuery=button("Abrir en consulta"),refresh=button("Actualizar"),stage=button("Preparar"),unstage=button("Quitar de preparados"),fileHistory=button("Historial");
    private Path current;private String diskHash="";private boolean loading,dirty,busy;private JDialog githubDeviceDialog;

    public SqlProjectPanel(SqlProjectService project,Consumer<Path> queryOpener){
        this(project, queryOpener, () -> null, (session, item) -> {});
    }

    SqlProjectPanel(SqlProjectService project, Consumer<Path> queryOpener,
                    java.util.function.Supplier<JdbcSession> catalogSession,
                    java.util.function.BiConsumer<JdbcSession, SchemaItem> catalogOpener) {
        super(new BorderLayout(6,6));
        this.catalogSession = catalogSession;
        this.catalogOpener = catalogOpener;
        this.project=project;this.queryOpener=queryOpener;this.history=new GitHistoryPanel(project::commitDetails,project::commitChanges,project::commitPatch,project::fileAtCommit);setBorder(new EmptyBorder(8,8,8,8));
        JToolBar files=new JToolBar();files.setFloatable(false);files.add(new JLabel(project.name()+"   "));files.add(button("Nuevo SQL",this::newSql));files.add(button("Nueva carpeta",this::newFolder));files.add(button("Renombrar",this::rename));files.add(button("Eliminar",this::delete));files.add(refresh);files.addSeparator();files.add(save);files.add(openQuery);files.add(button("Automatización…",this::automation));add(files,BorderLayout.NORTH);
        tree.setRootVisible(true);tree.setShowsRootHandles(true);tree.setCellRenderer(new Renderer());tree.addTreeSelectionListener(e->selectionChanged());tree.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)openSelected();}});
        editor.getDocument().addDocumentListener(new DocumentListener(){private void changed(){if(!loading){dirty=true;updateActions();}}public void insertUpdate(DocumentEvent e){changed();}public void removeUpdate(DocumentEvent e){changed();}public void changedUpdate(DocumentEvent e){}});
        int shortcut=GraphicsEnvironment.isHeadless()?KeyEvent.CTRL_DOWN_MASK:Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();editor.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_S,shortcut),"save-project-sql");editor.getActionMap().put("save-project-sql",new AbstractAction(){public void actionPerformed(ActionEvent e){save();}});
        diff.setEditable(false);diff.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));unifiedChanges.setEditable(false);unifiedChanges.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));JButton code=button("Código",()->details.setSelectedIndex(0));fileHistory.addActionListener(e->loadFileHistory());JToolBar fileBar=new JToolBar();fileBar.setFloatable(false);filePath.setFont(filePath.getFont().deriveFont(Font.BOLD));fileBar.add(filePath);fileBar.add(Box.createHorizontalGlue());fileBar.add(code);fileBar.add(symbolsButton());fileBar.add(fileHistory);JPanel sqlView=new JPanel(new BorderLayout());sqlView.add(fileBar,BorderLayout.NORTH);sqlView.add(new JScrollPane(editor));details.addTab("SQL",sqlView);details.addTab(tr("Cambios Git"),new JScrollPane(diff));details.addTab(tr("Cambios base + archivos"),new JScrollPane(unifiedChanges));details.addTab(tr("Historial Git"),history);details.addTab(tr("Consola Git"),gitConsole());JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JScrollPane(tree),details);split.setDividerLocation(285);split.setResizeWeight(.18);add(split);
        bindSymbolAction(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0), SymbolAction.DEFINITION);
        bindSymbolAction(KeyStroke.getKeyStroke(KeyEvent.VK_F12, KeyEvent.SHIFT_DOWN_MASK), SymbolAction.USES);
        bindSymbolAction(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), SymbolAction.RENAME);
        remote.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));remote.setToolTipText(tr("Ver cuenta y conexión de GitHub"));remote.addMouseListener(new MouseAdapter(){@Override public void mouseClicked(MouseEvent e){showGithubConnection();}});
        JToolBar git=new JToolBar();git.setFloatable(false);git.add(new JLabel("Git: "));git.add(branch);git.add(new JLabel("   GitHub: "));git.add(remote);git.addSeparator();git.add(button("Inicializar Git",this::initGit));git.add(stage);git.add(unstage);git.add(button("Preparar todo",this::stageAll));git.add(button("Commit…",this::commit));git.add(button("Identidad Git…",this::identity));git.add(button("Ver historial",this::loadHistory));git.add(button("Historial del archivo",this::loadFileHistory));git.add(button("Consola Git",()->details.setSelectedIndex(4)));JToolBar online=new JToolBar();online.setFloatable(false);online.add(button("Conectar GitHub…",this::connectGithub));online.add(button("Repositorio…",this::configureRemote));online.add(button("Ramas…",this::manageBranches));online.add(button("Traer",this::pull));online.add(button("Enviar",this::push));online.add(button("Sincronizar",this::sync));online.add(button("Revisar fusión…",this::reviewMerge));online.add(button("Resolver conflictos…",this::resolveConflicts));JPanel bars=new JPanel(new GridLayout(0,1));bars.add(git);bars.add(online);JPanel footer=new JPanel(new BorderLayout(6,4));footer.add(bars,BorderLayout.NORTH);footer.add(status);add(footer,BorderLayout.SOUTH);
        refresh.addActionListener(e->refresh());save.addActionListener(e->save());openQuery.addActionListener(e->openInQuery());stage.addActionListener(e->gitForSelected(true));unstage.addActionListener(e->gitForSelected(false));refresh();
    }
    public Path root(){return project.root();}
    /** Writes a SQL file into this project; callers keep the editor-to-file mapping. */
    String writeProjectFile(Path relative,String text)throws IOException{if(busy)throw new IOException(tr("Espera a que termine la operación Git antes de guardar consultas en el proyecto."));return project.write(relative,text);}
    public String projectName(){return project.name();}
    public void importSql(Path relative,String sql){if(busy){status.setText(tr("Esperando a que termine la operación Git para guardar la definición…"));javax.swing.Timer wait=new javax.swing.Timer(150,null);wait.addActionListener(e->{if(!busy){((javax.swing.Timer)e.getSource()).stop();importSql(relative,sql);}});wait.start();return;}try{Path target=project.root().resolve(relative).normalize();if(Files.exists(target)&&!Confirmations.ask(this,"Actualizar definición en Git",relative+"\n"+tr("El archivo ya existe. ¿Reemplazarlo con la definición actual del servidor?")))return;if(Objects.equals(current,relative)&&!leaveCurrent())return;project.write(relative,sql);status.setText(tr("Definición agregada al proyecto: ")+relative);refresh();}catch(Exception error){showError(error);}}
    public boolean canClose(){if(!dirty)return true;Object[] options={tr("Guardar"),tr("Descartar"),tr("Cancelar")};int answer=JOptionPane.showOptionDialog(DialogPosition.owner(this),tr("Hay cambios sin guardar en ")+current+".",tr("Cerrar proyecto SQL"),JOptionPane.DEFAULT_OPTION,JOptionPane.WARNING_MESSAGE,null,options,options[0]);if(answer==0)return save();return answer==1;}
    private static JButton button(String text){return UiLanguage.text(new JButton(tr(text)),UiLanguage.key(text));}
    private static JButton button(String text,Runnable action){JButton button=button(text);button.addActionListener(e->action.run());return button;}
    private JComponent gitConsole(){consoleOutput.setEditable(false);consoleOutput.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));consoleOutput.setText("Consola Git segura del proyecto. Ejemplos:\n  git status\n  git diff\n  git add archivo.sql\n  git commit -m \"resolver conflicto\"\n  git merge --abort\n\nNo ejecuta comandos del sistema ni permite reset --hard o clean.\n");JButton run=button("Ejecutar",this::runConsoleCommand),clear=button("Limpiar",()->consoleOutput.setText(""));JComboBox<String> examples=new JComboBox<>(new String[]{tr("Comandos frecuentes…"),"git status","git diff","git log --oneline --decorate -20","git merge --abort","git rebase --abort","git add --all"});examples.addActionListener(e->{if(examples.getSelectedIndex()>0)consoleInput.setText(Objects.toString(examples.getSelectedItem(),""));});consoleInput.addActionListener(e->runConsoleCommand());JPanel command=new JPanel(new BorderLayout(6,0));command.setBorder(new EmptyBorder(6,6,6,6));command.add(new JLabel("git>"),BorderLayout.WEST);command.add(consoleInput);JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));actions.add(examples);actions.add(run);actions.add(clear);command.add(actions,BorderLayout.EAST);JPanel panel=new JPanel(new BorderLayout());panel.add(command,BorderLayout.NORTH);panel.add(new JScrollPane(consoleOutput));return panel;}
    private void updateActions(){boolean file=current!=null&&!busy;save.setEnabled(file&&dirty);openQuery.setEnabled(file);fileHistory.setEnabled(file&&project.isGitRepository());ProjectNode selected=selected();boolean selection=selected!=null&&selected.relative()!=null&&!selected.relative().toString().isBlank();stage.setEnabled(selection&&project.isGitRepository());unstage.setEnabled(selection&&project.isGitRepository());editor.setEditable(file&&!busy);}
    private ProjectNode selected(){TreePath path=tree.getSelectionPath();if(path==null)return null;Object value=((DefaultMutableTreeNode)path.getLastPathComponent()).getUserObject();return value instanceof ProjectNode node?node:null;}
    private void selectionChanged(){ProjectNode node=selected();if(node!=null&&!node.directory())load(node.relative());}
    private void openSelected(){ProjectNode node=selected();if(node!=null&&!node.directory())load(node.relative());}
    private boolean leaveCurrent(){if(!dirty)return true;int answer=JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("Guardar los cambios de ")+current+"?",tr("Proyecto SQL"),JOptionPane.YES_NO_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE);if(answer==JOptionPane.CANCEL_OPTION||answer==JOptionPane.CLOSED_OPTION)return false;return answer!=JOptionPane.YES_OPTION||save();}
    private void load(Path relative) {
        if (Objects.equals(relative, current) || !leaveCurrent()) return;
        setBusy(true, tr("Abriendo ") + relative + "…");
        new SwingWorker<SqlFiles.Loaded, Void>() {
            @Override protected SqlFiles.Loaded doInBackground() throws IOException {
                if (relative.toString().toLowerCase(Locale.ROOT).endsWith(".sql")) return project.read(relative);
                Path file = project.root().resolve(relative);
                return new SqlFiles.Loaded(file, project.readProjectFile(relative), SqlFiles.diskHash(file));
            }

            @Override protected void done() {
                try {
                    showFile(relative, get());
                    status.setText(tr("Archivo abierto: ") + current);
                } catch (Exception error) {
                    showError(rootCause(error));
                } finally {
                    setBusy(false, null);
                    updateActions();
                }
            }
        }.execute();
    }

    private void showFile(Path relative, SqlFiles.Loaded file) {
        current = relative;
        diskHash = file.diskHash();
        filePath.setText(current.toString());
        filePath.setToolTipText(file.path().toString());
        loading = true;
        try {
            editor.setDialect(projectDialect(catalogSession.get()));
            editor.restoreText(file.text());
            editor.setCaretPosition(0);
        } finally {
            loading = false;
        }
        dirty = false;
        details.setSelectedIndex(0);
    }
    private boolean save(){if(current==null||busy)return false;try{Path target=project.root().resolve(current);if(!diskHash.isBlank()&&Files.exists(target)&&!SqlFiles.diskHash(target).equals(diskHash)){int answer=JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("El archivo cambió fuera de AdisDB. ¿Sobrescribirlo con el contenido del editor?"),tr("Conflicto de archivo"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE);if(answer!=JOptionPane.YES_OPTION)return false;}diskHash=project.writeProjectFile(current,editor.getText());dirty=false;status.setText(tr("Guardado: ")+current);updateActions();refresh();return true;}catch(Exception error){showError(error);return false;}}
    private void openInQuery(){if(current==null||dirty&&!save())return;queryOpener.accept(project.root().resolve(current));}
    private void refresh(){setBusy(true,tr("Leyendo proyecto y estado Git…"));new SwingWorker<List<SqlProjectService.Entry>,Void>(){private String url,account;protected List<SqlProjectService.Entry> doInBackground()throws Exception{List<SqlProjectService.Entry> entries=project.entries();url=project.remoteUrl();account=project.isGitRepository()?project.githubAccounts():"";return entries;}protected void done(){try{List<SqlProjectService.Entry> entries=get();rebuild(entries);branch.setText(project.isGitRepository()?Objects.toString(project.branch(),tr("sin rama")):tr("no inicializado"));remote.setText(url.isBlank()?(githubAuthenticated(account)?tr("cuenta conectada"):tr("sin repositorio")):shortRemote(url));remote.setToolTipText(url.isBlank()?account:url);if(current!=null&&project.isGitRepository())loadDiff(current);updateUnifiedChanges(entries);status.setText(entries.size()+tr(" elementos · ")+project.root());}catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}}}.execute();}
    private void updateUnifiedChanges(List<SqlProjectService.Entry> entries){StringBuilder text=new StringBuilder("CAMBIOS UNIFICADOS · ARCHIVOS + BASE\n\n");Map<String,String> states=project.gitStatuses();long changed=states.size();text.append("Archivos Git con cambios: ").append(changed).append("\n");states.forEach((path,state)->text.append("  ").append(state).append("  ").append(path).append('\n'));long migrations=entries.stream().filter(e->!e.directory()&&e.relative().toString().replace('\\','/').startsWith("migrations/")).count(),seeds=entries.stream().filter(e->!e.directory()&&e.relative().toString().replace('\\','/').startsWith("seeds/")).count();text.append("\nActivos del proyecto\n  Migraciones: ").append(migrations).append("\n  Seeds: ").append(seeds).append("\n  Rollback: ").append(entries.stream().filter(e->!e.directory()&&e.relative().toString().toLowerCase(Locale.ROOT).contains(".down.sql")).count()).append("\n\nLa comparación de catálogo se ejecuta desde Comparación → Comparar esquemas. Revisa el script antes de guardarlo en migrations/.\n");unifiedChanges.setText(text.toString());unifiedChanges.setCaretPosition(0);}
    private void rebuild(List<SqlProjectService.Entry> entries){rootNode.removeAllChildren();rootNode.setUserObject(new ProjectNode(Path.of(""),true,""));Map<Path,DefaultMutableTreeNode> nodes=new HashMap<>();nodes.put(Path.of(""),rootNode);for(SqlProjectService.Entry entry:entries){Path relative=entry.relative(),parent=relative.getParent()==null?Path.of(""):relative.getParent();DefaultMutableTreeNode parentNode=ensureDirectory(parent,nodes);DefaultMutableTreeNode node=nodes.get(relative);if(node==null){node=new DefaultMutableTreeNode(new ProjectNode(relative,entry.directory(),entry.gitStatus()));nodes.put(relative,node);parentNode.add(node);}else node.setUserObject(new ProjectNode(relative,entry.directory(),entry.gitStatus()));}treeModel.reload();for(int i=0;i<tree.getRowCount();i++)tree.expandRow(i);selectCurrent();}
    private DefaultMutableTreeNode ensureDirectory(Path path,Map<Path,DefaultMutableTreeNode> nodes){DefaultMutableTreeNode existing=nodes.get(path);if(existing!=null)return existing;Path parent=path.getParent()==null?Path.of(""):path.getParent();DefaultMutableTreeNode node=new DefaultMutableTreeNode(new ProjectNode(path,true,""));ensureDirectory(parent,nodes).add(node);nodes.put(path,node);return node;}
    private void selectCurrent(){if(current==null)return;Enumeration<?> all=rootNode.depthFirstEnumeration();while(all.hasMoreElements()){DefaultMutableTreeNode node=(DefaultMutableTreeNode)all.nextElement();if(node.getUserObject() instanceof ProjectNode value&&current.equals(value.relative())){tree.setSelectionPath(new TreePath(node.getPath()));return;}}}
    private Path folderForNew(){ProjectNode node=selected();if(node==null||node.relative()==null)return Path.of("");return node.directory()?node.relative():Objects.requireNonNullElse(node.relative().getParent(),Path.of(""));}
    private enum SymbolAction { DEFINITION, USES, RENAME }

    private JButton symbolsButton() {
        var button = button("Símbolos SQL…");
        var menu = new JPopupMenu();
        for (var selection : SymbolAction.values()) {
            var item = new JMenuItem(tr(switch (selection) {
                case DEFINITION -> "Ir a definición";
                case USES -> "Buscar usos";
                case RENAME -> "Renombrar símbolo…";
            }));
            item.addActionListener(e -> symbolAtCaret(selection));
            menu.add(item);
        }
        menu.addSeparator();
        var search = new JMenuItem(tr("Buscar por nombre…"));
        search.addActionListener(e -> findSymbols());
        menu.add(search);
        button.addActionListener(e -> menu.show(button, 0, button.getHeight()));
        return button;
    }

    private void bindSymbolAction(KeyStroke key, SymbolAction action) {
        editor.getInputMap().put(key, action.name());
        editor.getActionMap().put(action.name(), new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { symbolAtCaret(action); }
        });
    }

    private static DatabaseType projectDialect(JdbcSession session) {
        return session == null ? DatabaseType.POSTGRESQL : session.profile().type();
    }

    private void symbolAtCaret(SymbolAction action) {
        if (current == null || busy) return;
        if (dirty) {
            status.setText(tr("Guarda el archivo actual antes de buscar símbolos."));
            return;
        }
        var path = current;
        String hash = diskHash;
        int caret = editor.getCaretPosition();
        var active = catalogSession.get();
        DatabaseType dialect = projectDialect(active);
        setBusy(true, tr("Indexando símbolos SQL…"));
        new SwingWorker<SqlProjectSymbols.Index, Void>() {
            private CatalogScope scope;
            private List<SchemaItem> relations = List.of();
            private List<SqlProjectSymbols.Hit> routineUses;
            private boolean catalogError;

            @Override protected SqlProjectSymbols.Index doInBackground() throws Exception {
                var index = SqlProjectSymbols.index(project, dialect);
                var hit = index.at(path, caret);
                if (action != SymbolAction.RENAME && SqlProjectSymbols.canReviewRoutine(active, hit)
                        && active.profile().type() == DatabaseType.POSTGRESQL) {
                    routineUses = index.routineUses(hit, active);
                    return index;
                }
                if (action != SymbolAction.DEFINITION || hit == null || hit.kind() != SqlProjectSymbols.Kind.RELATION
                        || active == null || !active.supportsReadOnlySibling()
                        || index.uses(hit).stream().anyMatch(SqlProjectSymbols.Hit::declaration)) return index;
                try {
                    scope = CatalogScope.capture(active);
                    try (var reader = active.openAuxiliary(true)) {
                        relations = SchemaObjectLister.findRelation(reader, hit.identifiers());
                    }
                } catch (SQLException failure) {
                    catalogError = true;
                }
                return index;
            }

            @Override protected void done() {
                setBusy(false, null);
                try {
                    var index = get();
                    if (!Objects.equals(path, current) || !hash.equals(diskHash) || dirty) return;
                    var saved = index.documents().get(path);
                    if (saved == null || !hash.equals(saved.diskHash()))
                        throw new IOException(tr("El archivo cambió. Vuelve a abrirlo para buscar el símbolo."));
                    var selected = index.at(path, caret);
                    if (selected == null) {
                        status.setText(tr("No se pudo resolver el símbolo en el cursor."));
                        return;
                    }
                    if (routineUses != null && catalogSession.get() != active) {
                        status.setText(tr("Cambió la conexión activa. Vuelve a buscar el símbolo."));
                        return;
                    }
                    var uses = routineUses == null ? index.uses(selected) : routineUses;
                    switch (action) {
                        case DEFINITION -> {
                            var definitions = uses.stream().filter(SqlProjectSymbols.Hit::declaration).toList();
                            if (definitions.size() == 1) openSymbol(index, definitions.get(0));
                            else if (definitions.isEmpty()) {
                                if (!hash.equals(SqlFiles.diskHash(project.root().resolve(path))))
                                    throw new IOException(tr("El archivo cambió. Vuelve a buscar el símbolo."));
                                if (catalogError) status.setText(tr("No se pudo consultar el catálogo activo."));
                                else if (relations.size() == 1) openCatalog(scope, relations.get(0));
                                else if (relations.size() > 1) chooseSymbol(relations.stream()
                                        .map(item -> new SymbolMatch(null, item)).toList(), index, dialect, scope, null);
                                else status.setText(tr(routineUses == null
                                        ? "Definición sin resolver. Califica la tabla o vista y verifica el acceso al catálogo activo."
                                        : "La firma existe en el catálogo. Agrega su declaración al proyecto para navegar al archivo."));
                            } else chooseSymbol(definitions.stream().map(hit -> new SymbolMatch(hit, null)).toList(),
                                    index, dialect, null, null);
                        }
                        case USES -> chooseSymbol(uses.stream().map(hit -> new SymbolMatch(hit, null)).toList(),
                                index, dialect, null, null);
                        case RENAME -> askRename(index, selected, dialect, active);
                    }
                } catch (Exception failure) {
                    showError(rootCause(failure));
                }
            }
        }.execute();
    }

    private record CatalogScope(JdbcSession session, String database, String schema) {
        static CatalogScope capture(JdbcSession session) throws SQLException {
            var connection = session.connection();
            return new CatalogScope(session, connection.getCatalog(), connection.getSchema());
        }
    }

    private void openCatalog(CatalogScope scope, SchemaItem item) {
        try {
            if (scope != null && scope.session() == catalogSession.get() && scope.session().isOpen()
                    && scope.equals(CatalogScope.capture(scope.session()))) {
                catalogOpener.accept(scope.session(), item);
                return;
            }
        } catch (SQLException ignored) { }
        status.setText(tr("Cambió la conexión o el catálogo. Vuelve a buscar el símbolo."));
    }

    private record SymbolMatch(SqlProjectSymbols.Hit hit, SchemaItem item) {
        @Override public String toString() {
            return hit != null ? hit.toString() : item.qualifiedName() + " · " + tr("Catálogo");
        }
    }

    private void findSymbols() {
        if (busy || dirty) {
            status.setText(tr("Guarda el archivo actual antes de buscar símbolos."));
            return;
        }
        var active = catalogSession.get();
        var terms = new JTextField(editor.getSelectedText(), 26);
        var dialects = new JComboBox<>(DatabaseType.values());
        dialects.setSelectedItem(projectDialect(active));
        var form = new JPanel(new GridLayout(0, 2, 6, 6));
        form.add(new JLabel(tr("Nombre del símbolo")));
        form.add(terms);
        form.add(new JLabel(tr("Dialecto")));
        form.add(dialects);
        if (JOptionPane.showConfirmDialog(this, form, tr("Buscar en proyecto y catálogo"),
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION || terms.getText().isBlank()) return;
        String term = terms.getText().trim().toLowerCase(Locale.ROOT);
        var dialect = (DatabaseType) dialects.getSelectedItem();
        setBusy(true, tr("Indexando símbolos SQL…"));
        new SwingWorker<List<SymbolMatch>, Void>() {
            private SqlProjectSymbols.Index index;
            private CatalogScope scope;
            private String catalogError;

            @Override protected List<SymbolMatch> doInBackground() throws Exception {
                index = SqlProjectSymbols.index(project, dialect);
                var matches = new ArrayList<SymbolMatch>();
                index.hits().stream().filter(hit -> hit.name().toLowerCase(Locale.ROOT).contains(term)).limit(400)
                        .forEach(hit -> matches.add(new SymbolMatch(hit, null)));
                if (active != null && active.profile().type() == dialect && active.supportsReadOnlySibling()) {
                    try {
                        scope = CatalogScope.capture(active);
                        try (var reader = active.openAuxiliary(true)) {
                            String catalog = reader.connection().getCatalog(), schema = reader.connection().getSchema();
                            for (boolean views : new boolean[]{false, true}) {
                                SchemaObjectLister.list(reader, catalog, schema, views).stream()
                                        .map(item -> new SchemaItem(views ? SchemaItem.Kind.VIEW : SchemaItem.Kind.TABLE,
                                                item.catalog(), item.schema(), item.name(), item.remarks()))
                                        .filter(item -> item.qualifiedName().toLowerCase(Locale.ROOT).contains(term)).limit(100)
                                        .forEach(item -> matches.add(new SymbolMatch(null, item)));
                            }
                        }
                    } catch (Exception failure) { catalogError = failure.getMessage(); }
                }
                return matches;
            }

            @Override protected void done() {
                setBusy(false, null);
                try { chooseSymbol(get(), index, dialect, scope, catalogError); }
                catch (Exception failure) { showError(rootCause(failure)); }
            }
        }.execute();
    }

    private void chooseSymbol(List<SymbolMatch> matches, SqlProjectSymbols.Index index, DatabaseType dialect,
                              CatalogScope scope, String catalogError) throws IOException {
        var list = new JList<>(matches.toArray(SymbolMatch[]::new));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        if (!matches.isEmpty()) list.setSelectedIndex(0);
        var scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(665, 310));
        var panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel(catalogError == null ? tr("Coincidencias en archivos y catálogo activo")
                : tr("Catálogo no disponible") + " · " + catalogError), BorderLayout.NORTH);
        panel.add(scroll);
        Object[] actions = {tr("Ir al resultado"), tr("Vista previa de renombrado"), tr("Cerrar")};
        int choice = JOptionPane.showOptionDialog(this, panel, tr("Símbolos SQL"),
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, actions, actions[0]);
        var selected = list.getSelectedValue();
        if (selected == null || choice < 0 || choice > 1) return;
        if (choice == 0) {
            if (selected.hit() == null) openCatalog(scope, selected.item());
            else openSymbol(index, selected.hit());
        } else if (selected.hit() != null) {
            askRename(index, selected.hit(), dialect, catalogSession.get());
        }
    }

    private void openSymbol(SqlProjectSymbols.Index index, SqlProjectSymbols.Hit hit) throws IOException {
        var decoded = project.read(hit.file());
        if (!decoded.diskHash().equals(index.documents().get(hit.file()).diskHash())
                || (Objects.equals(current, hit.file()) && (!decoded.diskHash().equals(diskHash) || dirty)))
            throw new IOException(tr("El archivo cambió. Vuelve a buscar el símbolo."));
        if (!Objects.equals(current, hit.file())) {
            if (!leaveCurrent()) return;
            showFile(hit.file(), decoded);
            selectCurrent();
            updateActions();
        }
        details.setSelectedIndex(0);
        editor.select(hit.start(), hit.end());
        editor.requestFocusInWindow();
    }

    private void askRename(SqlProjectSymbols.Index index, SqlProjectSymbols.Hit hit, DatabaseType dialect, JdbcSession active) {
        if (busy || dirty) return;
        String name = JOptionPane.showInputDialog(this, tr("Nuevo nombre del objeto SQL"));
        if (name == null || name.isBlank()) return;
        setBusy(true, tr("Preparando la vista previa del renombrado…"));
        new SwingWorker<SqlProjectSymbols.RenamePlan, Void>() {
            @Override protected SqlProjectSymbols.RenamePlan doInBackground() throws Exception {
                return SqlProjectSymbols.canReviewRoutine(active, hit) ? index.prepareRoutineRename(hit, name.trim(), active)
                        : index.prepareRename(hit, name.trim(), dialect);
            }

            @Override protected void done() {
                setBusy(false, null);
                try { previewRename(get()); }
                catch (Exception failure) { showError(rootCause(failure)); }
            }
        }.execute();
    }

    private void previewRename(SqlProjectSymbols.RenamePlan plan) {
        var edits = plan.edits();
        if (edits.isEmpty()) return;
        var selected = new JComboBox<>(edits.stream().map(SqlProjectSymbols.Edit::file).toArray(Path[]::new));
        var before = new JTextArea(18, 37);
        var after = new JTextArea(18, 37);
        for (var view : List.of(before, after)) {
            view.setEditable(false);
            view.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        }
        Runnable update = () -> {
            var edit = edits.get(selected.getSelectedIndex());
            before.setText(edit.before());
            after.setText(edit.after());
            int at = 0;
            while (at < Math.min(edit.before().length(), edit.after().length())
                    && edit.before().charAt(at) == edit.after().charAt(at)) at++;
            before.setCaretPosition(at);
            after.setCaretPosition(at);
        };
        selected.addActionListener(e -> update.run());
        update.run();
        var preview = new JPanel(new BorderLayout(0, 6));
        var header = new JPanel(new BorderLayout(6, 0));
        header.add(new JLabel(tr("Archivos SQL afectados") + " · " + edits.size()), BorderLayout.NORTH);
        header.add(selected, BorderLayout.SOUTH);
        preview.add(header, BorderLayout.NORTH);
        preview.add(new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(before), new JScrollPane(after)));
        if (!plan.catalogSql().isBlank()) {
            var catalog = new JPanel(new BorderLayout(0, 3));
            var sql = new JTextArea(plan.catalogSql(), 3, 60);
            sql.setEditable(false);
            sql.setFont(before.getFont());
            catalog.add(new JLabel(tr("SQL para revisar en el servidor. Aplicar guarda los archivos del proyecto.")), BorderLayout.NORTH);
            if (plan.retirementSql().isBlank()) {
                catalog.add(new JScrollPane(sql));
            } else {
                var tabs = new JTabbedPane();
                tabs.addTab(tr("Instalar el nombre nuevo"), new JScrollPane(sql));
                var retire = new JTextArea(plan.retirementSql(), 3, 60);
                retire.setEditable(false);
                retire.setFont(before.getFont());
                tabs.addTab(tr("Retirar el nombre anterior"), new JScrollPane(retire));
                catalog.add(tabs);
                var saveScripts = button("Guardar scripts…", () -> exportFunctionMigration(plan));
                var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
                actions.add(saveScripts);
                catalog.add(actions, BorderLayout.SOUTH);
            }
            preview.add(catalog, BorderLayout.SOUTH);
        } else if (plan.catalogVerified()) {
            preview.add(new JLabel(tr("Función verificada en el catálogo. Aplicar guarda los archivos del proyecto.")),
                    BorderLayout.SOUTH);
        }
        if (JOptionPane.showConfirmDialog(this, preview, tr("Revisar original a la izquierda y cambio a la derecha"),
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        Path displayed = current;
        var active = catalogSession.get();
        setBusy(true, tr("Guardando el renombrado…"));
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception { SqlProjectSymbols.apply(project, plan, active); return null; }
            @Override protected void done() {
                setBusy(false, null);
                try {
                    get();
                    if (displayed != null && edits.stream().anyMatch(edit -> edit.file().equals(displayed))) {
                        current = null;
                        load(displayed);
                    } else refresh();
                } catch (Exception failure) {
                    var cause = rootCause(failure);
                    String detail = cause.getMessage();
                    for (Throwable restore : cause.getSuppressed()) detail += "\n" + restore.getMessage();
                    showError(new IOException(detail, cause));
                }
            }
        }.execute();
    }

    private void exportFunctionMigration(SqlProjectSymbols.RenamePlan plan) {
        var chooser = new JFileChooser(project.root().toFile());
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(tr("Paquete ZIP de migración"), "zip"));
        chooser.setSelectedFile(project.root().resolve("function-rename.zip").toFile());
        if (chooser.showSaveDialog(DialogPosition.owner(this)) != JFileChooser.APPROVE_OPTION) return;
        Path destination = chooser.getSelectedFile().toPath();
        if (!destination.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            destination = destination.resolveSibling(destination.getFileName() + ".zip");
        }
        if (Files.exists(destination) && !Confirmations.ask(this, "Guardar scripts…", tr("¿Reemplazar el archivo existente?"))) return;
        try {
            plan.exportFunctionMigration(destination);
        } catch (IOException error) {
            showError(error);
        }
    }

    private void newSql(){if(!LicenseGate.ensure(this))return;String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre del nuevo archivo SQL:"),"consulta.sql");if(name==null)return;try{Path created=project.createSql(folderForNew().resolve(name));refresh();load(created);}catch(Exception error){showError(error);}}
    private void newFolder(){if(!LicenseGate.ensure(this))return;String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre de la nueva carpeta:"),"scripts");if(name==null)return;try{project.createFolder(folderForNew().resolve(name));refresh();}catch(Exception error){showError(error);}}
    private void automation(){
        JPanel panel=new JPanel(new GridLayout(0,1,6,6));panel.setBorder(new EmptyBorder(10,10,10,10));
        JCheckBox ignore=new JCheckBox("Crear o actualizar .gitignore",true),attributes=new JCheckBox("Configurar Git LFS (.gitattributes)",true),ci=new JCheckBox("Crear validación CI/CD para GitHub Actions",true),template=new JCheckBox("Crear plantilla de proyecto por motor",true),snapshot=new JCheckBox("Guardar snapshot seguro del espacio de trabajo",false),scan=new JCheckBox("Buscar secretos antes de escribir",true);
        panel.add(new JLabel("Activos seguros y revisables (no se hace commit ni push automáticamente)."));panel.add(ignore);panel.add(attributes);panel.add(ci);panel.add(template);panel.add(snapshot);panel.add(scan);
        if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),panel,"Automatización del proyecto Git",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{
            if(scan.isSelected()){List<GitProjectAutomation.Finding> findings=GitProjectAutomation.scan(project.root());if(!findings.isEmpty()){StringBuilder message=new StringBuilder("Se detectaron posibles secretos:\n");findings.stream().limit(12).forEach(f->message.append("• ").append(f.path()).append(":").append(f.line()).append("\n"));JOptionPane.showMessageDialog(DialogPosition.owner(this),message,"Protección de secretos",JOptionPane.WARNING_MESSAGE);return;}}
            if(ignore.isSelected())project.writeProjectFile(Path.of(".gitignore"),GitProjectAutomation.gitignore());
            if(attributes.isSelected()){project.writeProjectFile(Path.of(".gitattributes"),GitProjectAutomation.gitattributes());if(project.isGitRepository()&&project.gitLfsAvailable()&&JOptionPane.showConfirmDialog(DialogPosition.owner(this),"Git LFS está disponible. ¿Activarlo solo para este repositorio?", "Git LFS",JOptionPane.YES_NO_OPTION,JOptionPane.QUESTION_MESSAGE)==JOptionPane.YES_OPTION){SqlProjectService.GitResult lfs=project.configureGitLfs();if(!lfs.ok())throw new IOException(lfs.output());}}
            if(ci.isSelected()){project.createFolder(Path.of(".github","workflows"));project.writeProjectFile(Path.of(".github","workflows","adisdb.yml"),GitProjectAutomation.ciWorkflow());}
            if(template.isSelected()){for(String folder:List.of("schema/tables","schema/views","schema/materialized_views","schema/indexes","schema/procedures","schema/functions","schema/triggers","schema/sequences","schema/packages","schema/types","migrations","seeds/development","seeds/testing","seeds/reference_data","snapshots","reports","tests","environments"))project.createFolder(Path.of(folder));project.writeProjectFile(Path.of("adisdb.yml"),"version: 1\nengine: auto\nproject: "+project.name()+"\n\n# No guardes contraseñas aquí; usa secretos del entorno.\n");project.writeProjectFile(Path.of("PLANTILLA_PROYECTO.md"),GitProjectAutomation.engineTemplate("SQL / motor conectado"));}
            if(snapshot.isSelected()){project.createFolder(Path.of("snapshots"));List<String> files=project.entries().stream().filter(e->!e.directory()).map(e->e.relative().toString().replace('\\','/')).toList();project.writeProjectFile(Path.of("snapshots","workspace-snapshot.json"),GitProjectAutomation.snapshot(project.name(),files,project.branch()));}
            refresh();status.setText("Automatización Git preparada. Revisa Cambios Git antes de crear el commit.");
        }catch(Exception error){showError(rootCause(error));}
    }
    private void rename(){ProjectNode node=selected();if(node==null||node.relative()==null||node.relative().toString().isBlank()||!leaveCurrent())return;String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nuevo nombre:"),node.relative().getFileName());if(name==null)return;try{Path old=node.relative(),renamed=project.rename(old,name);if(old.equals(current)){current=renamed;diskHash=SqlFiles.diskHash(project.root().resolve(renamed));}refresh();}catch(Exception error){showError(error);}}
    private void delete(){ProjectNode node=selected();if(node==null||node.relative()==null||node.relative().toString().isBlank())return;if(node.relative().equals(current)&&!leaveCurrent())return;if(!Confirmations.ask(this,"Eliminar del proyecto",node.relative()+"\n"+tr("Esta acción elimina el archivo local. Git podrá recuperarlo si ya tenía un commit. ¿Continuar?")))return;try{project.delete(node.relative());if(node.relative().equals(current)){current=null;filePath.setText(tr("Ningún archivo abierto"));filePath.setToolTipText(null);diskHash="";dirty=false;loading=true;editor.restoreText("");loading=false;}refresh();updateActions();}catch(Exception error){showError(error);}}
    private void initGit(){if(!LicenseGate.ensure(this))return;runGit(tr("Inicializando Git…"),project::initGit,true);}
    private void stashSave(){if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}String message=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Descripción opcional del guardado temporal:"),"AdisDB");if(message==null)return;runGit(tr("Guardando cambios temporalmente…"),()->project.stashSave(message),true);}
    private void stashPop(){if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}runGit(tr("Restaurando cambios guardados…"),project::stashPop,true);}
    private void newBranch(){if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}String name=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Nombre de la nueva rama:"),project.branch().isBlank()?"feature/consulta":"feature/");if(name==null||name.isBlank())return;runGit(tr("Creando rama…"),()->project.createBranch(name,true),true);}
    private void manageBranches(){
        if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}
        setBusy(true,tr("Leyendo ramas Git…"));
        new SwingWorker<List<String>,Void>(){
            protected List<String> doInBackground()throws Exception{if(!project.remoteUrl().isBlank()){try{project.fetch();}catch(Exception ignored){/* conserva las referencias locales si GitHub no responde */}}return project.branches();}
            protected void done(){
                try{
                    List<String> values=get();JList<String> list=new JList<>(values.toArray(String[]::new));list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);if(!values.isEmpty())list.setSelectedValue(project.branch(),true);
                    JButton checkout=button("Cambiar a rama"),create=button("Nueva rama"),remove=button("Eliminar rama"),close=button("Cerrar");
                    JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(create);buttons.add(checkout);buttons.add(remove);buttons.add(close);
                    JPanel panel=new JPanel(new BorderLayout(8,8));panel.setBorder(new EmptyBorder(10,10,10,10));panel.add(new JScrollPane(list),BorderLayout.CENTER);panel.add(buttons,BorderLayout.SOUTH);
                    JDialog dialog=new CenteredDialog(SwingUtilities.getWindowAncestor(SqlProjectPanel.this),tr("Administrar ramas Git"),Dialog.ModalityType.APPLICATION_MODAL);dialog.setContentPane(panel);dialog.setSize(520,430);dialog.setLocationRelativeTo(SqlProjectPanel.this);
                    create.addActionListener(e->{String name=JOptionPane.showInputDialog(dialog,tr("Nombre de la nueva rama:"),"feature/");if(name==null||name.isBlank())return;try{SqlProjectService.GitResult result=project.createBranch(name,true);if(!result.ok())throw new IOException(result.output());dialog.dispose();refresh();}catch(Exception error){showError(rootCause(error));}});
                    checkout.addActionListener(e->{String name=list.getSelectedValue();if(name==null||name.equals(project.branch()))return;try{SqlProjectService.GitResult result=project.checkoutBranch(name);if(!result.ok())throw new IOException(result.output());dialog.dispose();refresh();}catch(Exception error){showError(rootCause(error));}});
                    remove.addActionListener(e->{String name=list.getSelectedValue();if(name==null||name.equals(project.branch()))return;if(!Confirmations.ask(dialog,"Eliminar rama",name+"\n"+tr("¿Eliminar esta rama local?")))return;try{SqlProjectService.GitResult result=project.deleteBranch(name);if(!result.ok())throw new IOException(result.output());dialog.dispose();refresh();}catch(Exception error){showError(rootCause(error));}});
                    close.addActionListener(e->dialog.dispose());dialog.setVisible(true);
                }catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}
            }
        }.execute();
    }
    private void gitForSelected(boolean add){ProjectNode node=selected();if(node==null||node.relative()==null||node.relative().toString().isBlank())return;runGit(add?tr("Preparando cambio…"):tr("Quitando de preparados…"),()->add?project.stage(node.relative()):project.unstage(node.relative()),true);}
    private boolean secretsOk(){try{List<GitProjectAutomation.Finding> findings=GitProjectAutomation.scan(project.root());if(findings.isEmpty())return true;StringBuilder message=new StringBuilder("Posibles secretos detectados:\n");findings.stream().limit(12).forEach(f->message.append("• ").append(f.path()).append(":").append(f.line()).append("\n"));return JOptionPane.showConfirmDialog(DialogPosition.owner(this),message+"\n¿Continuar de todos modos?", "Protección de secretos",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION;}catch(Exception error){return true;}}
    private void stageAll(){if(!secretsOk())return;runGit(tr("Preparando cambios…"),project::stageAll,true);}
    private void commit(){if(!LicenseGate.ensure(this)||!secretsOk())return;String message=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Mensaje del commit:"));if(message==null)return;runGit(tr("Creando commit…"),()->{SqlProjectService.GitResult staged=project.stageAll();return staged.ok()?project.commit(message):staged;},true);}
    private void identity(){JTextField name=new JTextField(),email=new JTextField();JPanel form=new JPanel(new GridLayout(0,2,8,8));form.add(new JLabel(tr("Nombre")));form.add(name);form.add(new JLabel(tr("Correo")));form.add(email);if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),form,tr("Identidad Git del proyecto"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;runGit(tr("Guardando identidad Git…"),()->project.configureIdentity(name.getText(),email.getText()),false);}
    private void connectGithub(){
        if(!LicenseGate.ensure(this))return;
        if(!project.githubCliAvailable()){
            runGit(tr("Preparando GitHub CLI dentro de AdisDB…"),project::installGithubCli,true,result->{
                if(result.ok()&&project.githubCliAvailable())authenticateGithub();
                else if(result.ok())JOptionPane.showMessageDialog(DialogPosition.owner(this),result.output(),tr("GitHub CLI"),JOptionPane.INFORMATION_MESSAGE);
                else showError(new IllegalStateException(result.output().isBlank()?tr("No se pudo preparar GitHub CLI."):result.output()));
            });
            return;
        }
        authenticateGithub();
    }
    private void authenticateGithub(){
        if(!Confirmations.ask(this,"Conectar cuenta GitHub",tr("Se abrirá el inicio de sesión seguro de GitHub. AdisDB no verá ni guardará tu contraseña o token. ¿Continuar?")))return;
        // La autenticación se ejecuta en segundo plano y después se vuelve a leer el estado.
        // Antes se dejaba el panel en “sin repositorio” porque no se refrescaba la cuenta.
        setBusy(true,tr("Esperando autenticación de GitHub en el navegador…"));
        new SwingWorker<SqlProjectService.GitResult,Void>(){
            protected SqlProjectService.GitResult doInBackground()throws Exception{return project.githubLogin(code->SwingUtilities.invokeLater(()->showGithubDeviceCode(code)));}
            protected void done(){
                closeGithubDeviceCode();
                try{
                    SqlProjectService.GitResult result=get();
                    if(!result.ok()){showError(new IOException(result.output()));return;}
                    refresh();
                    Object[] options={tr("Crear repositorio GitHub…"),tr("Configurar repositorio existente…"),tr("Más tarde")};
                    int answer=JOptionPane.showOptionDialog(DialogPosition.owner(SqlProjectPanel.this),tr("La cuenta GitHub quedó conectada. Ahora puedes crear un repositorio remoto o asociar este proyecto a uno existente."),tr("GitHub conectado"),JOptionPane.DEFAULT_OPTION,JOptionPane.INFORMATION_MESSAGE,null,options,options[0]);
                    if(answer==0)gitCreateGithubAction();else if(answer==1)configureRemote();
                }catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}
            }
        }.execute();
    }
    private void showGithubDeviceCode(String code){
        closeGithubDeviceCode();
        JLabel title=new JLabel(tr("Código de autorización de GitHub"));title.setFont(title.getFont().deriveFont(Font.BOLD,15f));
        JLabel note=new JLabel("<html>El navegador ya está abierto. Escribe este código en GitHub<br>para autorizar AdisDB. No compartas este código.</html>");
        JTextField value=new JTextField(code);value.setEditable(false);value.setHorizontalAlignment(JTextField.CENTER);value.setFont(new Font(Font.MONOSPACED,Font.BOLD,24));
        JButton copy=button("Copiar código");copy.addActionListener(e->{Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(code),null);copy.setText(tr("Código copiado"));});
        JButton close=button("Ocultar",this::closeGithubDeviceCode);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT));actions.add(copy);actions.add(close);
        JPanel content=new JPanel(new BorderLayout(10,12));content.setBorder(new EmptyBorder(16,18,12,18));content.add(title,BorderLayout.NORTH);content.add(note,BorderLayout.CENTER);content.add(value,BorderLayout.SOUTH);
        JPanel root=new JPanel(new BorderLayout());root.add(content,BorderLayout.CENTER);root.add(actions,BorderLayout.SOUTH);
        githubDeviceDialog=new JDialog(SwingUtilities.getWindowAncestor(this),tr("Autenticación de GitHub"));githubDeviceDialog.setContentPane(root);githubDeviceDialog.setModal(false);githubDeviceDialog.setAlwaysOnTop(true);githubDeviceDialog.pack();githubDeviceDialog.setLocationRelativeTo(this);githubDeviceDialog.setVisible(true);
    }
    private void closeGithubDeviceCode(){if(githubDeviceDialog!=null){githubDeviceDialog.dispose();githubDeviceDialog=null;}}
    private void showGithubConnection(){
        setBusy(true,tr("Consultando la conexión de GitHub…"));
        new SwingWorker<String,Void>(){
            protected String doInBackground(){return project.githubConnectionSummary();}
            protected void done(){
                try{
                    StringBuilder message=new StringBuilder(get());
                    message.append("\n\nRepositorio local: ").append(project.root());
                    String remoteUrl=project.remoteUrl();
                    message.append("\nRemoto origin: ").append(remoteUrl.isBlank()?tr("No configurado"):remoteUrl);
                    message.append("\nRama actual: ").append(project.branch().isBlank()?tr("Sin rama"):project.branch());
                    JTextArea area=new JTextArea(message.toString(),10,62);area.setEditable(false);area.setOpaque(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setBorder(new EmptyBorder(4,4,4,4));
                    JOptionPane.showMessageDialog(DialogPosition.owner(SqlProjectPanel.this),area,tr("Cuenta y conexión de GitHub"),JOptionPane.INFORMATION_MESSAGE);
                }catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}
            }
        }.execute();
    }
    private void configureRemote(){if(!LicenseGate.ensure(this))return;if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}JTextField url=new JTextField(project.remoteUrl(),34),target=new JTextField(project.branch().isBlank()?"main":project.branch(),14);JPanel form=new JPanel(new GridLayout(0,2,8,8));form.add(new JLabel(tr("URL del repositorio")));form.add(url);form.add(new JLabel(tr("Rama")));form.add(target);JTextArea note=new JTextArea(project.githubAccounts());note.setEditable(false);note.setOpaque(false);note.setRows(3);note.setLineWrap(true);note.setWrapStyleWord(true);form.add(new JLabel(tr("Cuenta GitHub")));form.add(note);if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),form,tr("Configurar repositorio GitHub"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;runGit(tr("Configurando repositorio remoto…"),()->project.configureRemote(url.getText(),target.getText()),true);}
    private void pull(){if(!readyForNetwork())return;runGit(tr("Descargando cambios de GitHub…"),project::pull,true);}
    private void push(){if(!readyForNetwork())return;runGit(tr("Enviando commits a GitHub…"),project::push,true);}
    private void sync(){if(!readyForNetwork())return;runGit(tr("Sincronizando con GitHub…"),project::sync,true);}
    private void reviewMerge(){
        if(!readyForNetwork())return;
        setBusy(true,tr("Leyendo ramas disponibles…"));
        new SwingWorker<List<String>,Void>(){
            protected List<String> doInBackground()throws Exception{project.fetch();return project.branches();}
            protected void done(){
                try{
                    String currentBranch=project.branch();
                    List<String> available=get().stream().filter(value->!value.equals(currentBranch)).toList();
                    if(available.isEmpty()){status.setText(tr("No hay otra rama para revisar."));return;}
                    JComboBox<String> choices=new JComboBox<>(available.toArray(String[]::new));
                    JTextArea preview=new JTextArea(22,100);preview.setEditable(false);preview.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));preview.setText(tr("Selecciona una rama y pulsa Vista previa."));
                    JButton show=new JButton(tr("Vista previa")),merge=new JButton(tr("Fusionar rama"));
                    JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT));actions.add(show);actions.add(merge);
                    JPanel panel=new JPanel(new BorderLayout(8,8));panel.setBorder(new EmptyBorder(10,10,10,10));
                    JPanel top=new JPanel(new BorderLayout(8,0));top.add(new JLabel(tr("Rama a revisar:")),BorderLayout.WEST);top.add(choices);panel.add(top,BorderLayout.NORTH);panel.add(new JScrollPane(preview),BorderLayout.CENTER);panel.add(actions,BorderLayout.SOUTH);
                    JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(SqlProjectPanel.this),tr("Revisión antes de fusionar"),Dialog.ModalityType.APPLICATION_MODAL);
                    show.addActionListener(e->{String branch=Objects.toString(choices.getSelectedItem(),"");try{preview.setText(project.mergePreview(branch));preview.setCaretPosition(0);}catch(Exception error){preview.setText(rootCause(error).getMessage());}});
                    merge.addActionListener(e->{String branch=Objects.toString(choices.getSelectedItem(),"");if(!Confirmations.ask(dialog,tr("Fusionar rama"),branch+"\n"+tr("Se creará un commit de fusión si no hay conflictos. ¿Continuar?")))return;dialog.dispose();runGit(tr("Fusionando ")+branch+"…",()->project.merge(branch),true);});
                    dialog.setContentPane(panel);dialog.setSize(980,650);dialog.setLocationRelativeTo(SqlProjectPanel.this);dialog.setVisible(true);
                }catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}
            }
        }.execute();
    }
    private void resolveConflicts(){
        if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}
        setBusy(true,tr("Buscando conflictos…"));
        new SwingWorker<List<String>,Void>(){
            protected List<String> doInBackground()throws Exception{return project.conflictPaths();}
            protected void done(){
                try{
                    List<String> paths=new ArrayList<>(get());
                    if(paths.isEmpty()){status.setText(project.mergeInProgress()?tr("La fusión está activa, pero no hay archivos con conflicto."):tr("No hay conflictos pendientes."));return;}
                    JList<String> files=new JList<>(paths.toArray(String[]::new));JTextArea conflictEditor=new JTextArea(24,90);conflictEditor.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));
                    JButton load=new JButton(tr("Cargar")),mark=new JButton(tr("Guardar y marcar resuelto")),abort=new JButton(tr("Cancelar fusión"));JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT));actions.add(load);actions.add(mark);actions.add(abort);
                    JPanel panel=new JPanel(new BorderLayout(8,8));panel.setBorder(new EmptyBorder(10,10,10,10));panel.add(new JScrollPane(files),BorderLayout.WEST);panel.add(new JScrollPane(conflictEditor),BorderLayout.CENTER);panel.add(actions,BorderLayout.SOUTH);
                    JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(SqlProjectPanel.this),tr("Resolver conflictos Git"),Dialog.ModalityType.APPLICATION_MODAL);
                    Runnable loadText=()->{String path=files.getSelectedValue();if(path==null)return;try{conflictEditor.setText(project.conflictText(Path.of(path)));conflictEditor.setCaretPosition(0);}catch(Exception error){conflictEditor.setText(rootCause(error).getMessage());}};
                    files.addListSelectionListener(e->{if(!e.getValueIsAdjusting())loadText.run();});load.addActionListener(e->loadText.run());
                    mark.addActionListener(e->{String path=files.getSelectedValue();if(path==null)return;try{SqlProjectService.GitResult result=project.resolveConflict(Path.of(path),conflictEditor.getText());if(!result.ok())throw new IOException(result.output());paths.remove(path);files.setListData(paths.toArray(String[]::new));if(paths.isEmpty()){dialog.dispose();status.setText(tr("Conflictos resueltos y preparados. Ahora crea el commit de fusión."));refresh();}}catch(Exception error){showError(rootCause(error));}});
                    abort.addActionListener(e->{try{project.abortMerge();dialog.dispose();refresh();}catch(Exception error){showError(rootCause(error));}});
                    dialog.setContentPane(panel);dialog.setSize(1050,700);dialog.setLocationRelativeTo(SqlProjectPanel.this);files.setSelectedIndex(0);dialog.setVisible(true);
                }catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}
            }
        }.execute();
    }
    private boolean readyForNetwork(){if(!LicenseGate.ensure(this)||!project.isGitRepository())return false;if(dirty&&!save())return false;if(project.remoteUrl().isBlank()){status.setText(tr("Configura primero el repositorio remoto."));return false;}return true;}
    private void loadDiff(Path relative){if(!project.isGitRepository())return;runText(tr("Leyendo diferencias…"),()->project.diff(relative),text->{diff.setText(text.isBlank()?tr("Sin cambios para este archivo."):text);diff.setCaretPosition(0);});}
    private void loadHistory(){loadHistory(null);}
    private void loadFileHistory(){if(current==null){status.setText(tr("Abre o selecciona un archivo SQL para ver su historial completo."));return;}loadHistory(current);}
    private void loadHistory(Path file){if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}String label=file==null?tr("Historial completo del proyecto"):tr("Historial completo del archivo · ")+file;setBusy(true,file==null?tr("Construyendo historial visual de ramas y fusiones…"):tr("Buscando todas las versiones del archivo…"));new SwingWorker<List<SqlProjectService.GitGraphLine>,Void>(){protected List<SqlProjectService.GitGraphLine> doInBackground()throws Exception{return project.historyGraph(file);}protected void done(){try{history.setFocusPath(file==null?"":file.toString());history.setScope(label);history.setHistory(get());details.setSelectedIndex(2);status.setText(file==null?tr("Historial completo del proyecto actualizado."):tr("Historial completo del archivo actualizado: ")+file);}catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}}}.execute();}
    private void runConsoleCommand(){if(busy)return;if(!project.isGitRepository()){status.setText(tr("Inicializa Git primero."));return;}String command=consoleInput.getText().trim();if(command.isBlank())return;details.setSelectedIndex(4);consoleOutput.append("\n$ "+command+"\n");consoleInput.selectAll();setBusy(true,tr("Ejecutando comando Git del proyecto…"));new SwingWorker<SqlProjectService.GitResult,Void>(){protected SqlProjectService.GitResult doInBackground()throws Exception{return project.runConsole(command);}protected void done(){try{SqlProjectService.GitResult result=get();consoleOutput.append((result.output().isBlank()?"(sin salida)":result.output())+"\n");consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());status.setText(result.ok()?tr("Comando Git completado."):tr("Git devolvió un error; revisa la consola."));}catch(Exception error){Throwable cause=rootCause(error);consoleOutput.append("ERROR: "+cause.getMessage()+"\n");status.setText(cause.getMessage());}finally{setBusy(false,null);refresh();}}}.execute();}
    private void runGit(String message,Callable<SqlProjectService.GitResult> work,boolean reload){runGit(message,work,reload,null);}
    private void runGit(String message,Callable<SqlProjectService.GitResult> work,boolean reload,Consumer<SqlProjectService.GitResult> after){setBusy(true,message);new SwingWorker<SqlProjectService.GitResult,Void>(){protected SqlProjectService.GitResult doInBackground()throws Exception{return work.call();}protected void done(){boolean refreshAfter=false;try{SqlProjectService.GitResult result=get();status.setText(result.output().isBlank()?(result.ok()?tr("Operación Git completada."):tr("Git no completó la operación.")):result.output());if(!result.ok())JOptionPane.showMessageDialog(DialogPosition.owner(SqlProjectPanel.this),result.output(),tr("Git"),JOptionPane.WARNING_MESSAGE);if(after!=null)after.accept(result);refreshAfter=reload;}catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);if(refreshAfter)refresh();}}}.execute();}
    private void runText(String message,Callable<String> work,Consumer<String> done){setBusy(true,message);new SwingWorker<String,Void>(){protected String doInBackground()throws Exception{return work.call();}protected void done(){try{done.accept(get());}catch(Exception error){showError(rootCause(error));}finally{setBusy(false,null);}}}.execute();}
    private void setBusy(boolean value,String message){busy=value;if(message!=null)status.setText(message);tree.setEnabled(!value);refresh.setEnabled(!value);updateActions();}
    private void showError(Throwable error){status.setText(error.getMessage());JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Proyecto SQL"),JOptionPane.ERROR_MESSAGE);}
    private static Throwable rootCause(Throwable error){Throwable result=error;while(result.getCause()!=null&&result.getCause()!=result)result=result.getCause();return result;}
    private static boolean githubAuthenticated(String value){String text=Objects.toString(value,"").toLowerCase(Locale.ROOT);return !text.isBlank()&&!text.contains("sin cuentas")&&!text.contains("no se encontró")&&!text.contains("no se pudo")&&!text.contains("not logged")&&!text.contains("not authenticated");}
    private static String shortRemote(String url){String value=url.replace("https://github.com/","").replace("git@github.com:","");if(value.endsWith(".git"))value=value.substring(0,value.length()-4);return value.length()>34?value.substring(0,31)+"…":value;}
    private final class Renderer extends DefaultTreeCellRenderer{public Component getTreeCellRendererComponent(JTree tree,Object value,boolean selected,boolean expanded,boolean leaf,int row,boolean focus){JLabel label=(JLabel)super.getTreeCellRendererComponent(tree,value,selected,expanded,leaf,row,focus);Object user=((DefaultMutableTreeNode)value).getUserObject();if(user instanceof ProjectNode node){String state=node.state(),caption=node.relative()!=null&&node.relative().toString().isBlank()?project.name():node.toString();label.setText(caption+(state.isBlank()?"":"   ["+state+"]"));label.setIcon(IconFactory.of(node.directory()?IconFactory.Kind.FOLDER:IconFactory.Kind.SQL,16));if(!selected&&!state.isBlank())label.setForeground(state.contains("?")?ThemeManager.color(0xB45309,0xFBBF24):ThemeManager.color(0xB91C1C,0xFCA5A5));}return label;}}

    // Public command surface used by the main Git menu, equivalent to SSMS/Visual Studio.
    public void gitInitAction(){initGit();}
    public void gitCommitAction(){commit();}
    public void gitStashSaveAction(){stashSave();}
    public void gitStashPopAction(){stashPop();}
    public void gitPullAction(){pull();}
    public void gitPushAction(){push();}
    public void gitSyncAction(){sync();}
    public void gitNewBranchAction(){newBranch();}
    public void gitManageBranchesAction(){manageBranches();}
    public void gitHistoryAction(){loadHistory();}
    public void gitFileHistoryAction(){loadFileHistory();}
    public void gitReviewMergeAction(){reviewMerge();}
    public void gitResolveConflictsAction(){resolveConflicts();}
    public void gitIdentityAction(){identity();}
    public void gitGithubLoginAction(){connectGithub();}
    public void gitCreateGithubAction(){
        if(!LicenseGate.ensure(this))return;
        if(!project.isGitRepository()){
            if(!Confirmations.ask(this,tr("Inicializar Git"),tr("Este proyecto todavía no tiene un repositorio local. ¿Inicializarlo ahora?")))return;
            runGit(tr("Inicializando repositorio Git local…"),project::initGit,true,result->{if(result.ok())gitCreateGithubAction();});
            return;
        }
        JTextField name=new JTextField(project.name(),28),description=new JTextField("");
        JComboBox<String> visibility=new JComboBox<>(new String[]{"private","public","internal"});
        JCheckBox push=new JCheckBox(tr("Enviar el commit actual al crear el repositorio"),true);
        JTextArea account=new JTextArea(tr("Consultando cuenta GitHub…"));account.setEditable(false);account.setOpaque(false);account.setLineWrap(true);account.setWrapStyleWord(true);account.setRows(3);
        JPanel local=new JPanel(new GridBagLayout());GridBagConstraints c=new GridBagConstraints();c.insets=new Insets(5,7,5,7);c.fill=GridBagConstraints.HORIZONTAL;c.weightx=1;
        int row=0;
        c.gridx=0;c.gridy=row;c.weightx=0;local.add(new JLabel(tr("Ruta local")),c);c.gridx=1;c.weightx=1;local.add(new JLabel(project.root().toString()),c);row++;
        c.gridx=0;c.gridy=row;c.weightx=0;local.add(new JLabel(tr("Cuenta GitHub")),c);c.gridx=1;c.weightx=1;local.add(new JScrollPane(account),c);row++;
        c.gridx=0;c.gridy=row;c.weightx=0;local.add(new JLabel(tr("Nombre del repositorio")),c);c.gridx=1;c.weightx=1;local.add(name,c);row++;
        c.gridx=0;c.gridy=row;c.weightx=0;local.add(new JLabel(tr("Descripción")),c);c.gridx=1;c.weightx=1;local.add(description,c);row++;
        c.gridx=0;c.gridy=row;c.weightx=0;local.add(new JLabel(tr("Visibilidad")),c);c.gridx=1;c.weightx=1;local.add(visibility,c);row++;
        c.gridx=1;c.gridy=row;c.weightx=1;local.add(push,c);
        JLabel hint=new JLabel("<html><b>GitHub</b><br>La cuenta se autentica en el navegador. Este paso crea el remoto <i>origin</i> y, opcionalmente, envía el commit actual.</html>");hint.setBorder(new EmptyBorder(4,4,10,4));
        JPanel body=new JPanel(new BorderLayout(8,8));body.setBorder(new EmptyBorder(10,10,5,10));body.add(hint,BorderLayout.NORTH);body.add(local,BorderLayout.CENTER);
        JButton create=new JButton(tr("Crear y enviar los cambios"),IconFactory.of(IconFactory.Kind.CONNECT,16));JButton remoteButton=new JButton(tr("Usar repositorio existente"),IconFactory.of(IconFactory.Kind.FOLDER,16));JButton cancel=new JButton(tr("Cancelar"));
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,7,5));actions.add(remoteButton);actions.add(cancel);actions.add(create);
        JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(this),tr("Crear un repositorio Git"),Dialog.ModalityType.APPLICATION_MODAL);dialog.setLayout(new BorderLayout());dialog.add(body,BorderLayout.CENTER);dialog.add(actions,BorderLayout.SOUTH);
        remoteButton.addActionListener(e->{dialog.dispose();configureRemote();});cancel.addActionListener(e->dialog.dispose());
        create.addActionListener(e->{
            if(name.getText().trim().isBlank()){name.requestFocusInWindow();return;}
            if(!project.githubCliAvailable()){
                dialog.dispose();
                runGit(tr("Preparando GitHub CLI dentro de AdisDB…"),project::installGithubCli,true,result->{
                    if(result.ok()&&project.githubCliAvailable())gitCreateGithubAction();
                    else if(result.ok())JOptionPane.showMessageDialog(DialogPosition.owner(this),result.output(),tr("GitHub CLI"),JOptionPane.INFORMATION_MESSAGE);
                    else showError(new IllegalStateException(result.output().isBlank()?tr("No se pudo instalar GitHub CLI. Puedes usar «Configurar repositorio existente» sin salir de AdisDB."):result.output()));
                });
                return;
            }
            dialog.dispose();
            runGit(tr("Creando repositorio remoto en GitHub…"),()->project.githubCreateRepository(name.getText(),Objects.toString(visibility.getSelectedItem(),"private"),description.getText(),push.isSelected()),true);
        });
        // El botón de creación usa gh, que genera el remoto y evita pedir la contraseña a AdisDB.
        dialog.setSize(680,470);dialog.setLocationRelativeTo(this);dialog.setVisible(true);
        new SwingWorker<String,Void>(){protected String doInBackground(){return project.githubAccounts();}protected void done(){try{account.setText(get());}catch(Exception ignored){account.setText(tr("No se pudo consultar la cuenta GitHub."));}}}.execute();
    }
    public void gitRemoteAction(){configureRemote();}
    public void gitConsoleAction(){details.setSelectedIndex(4);}
    public void gitAutomationAction(){automation();}
    public boolean gitRepository(){return project.isGitRepository();}
}
