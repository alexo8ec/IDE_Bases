package com.nexodb.ui;

import com.formdev.flatlaf.util.UIScale;
import com.nexodb.db.JdbcSession;
import com.nexodb.db.JdbcDatabaseContext;
import com.nexodb.reporting.ui.WrapLayout;
import com.nexodb.db.MigrationSandboxService;
import com.nexodb.db.SandboxProviders;
import com.nexodb.db.MetadataCatalog;
import com.nexodb.db.PostgresSupport;
import com.nexodb.db.SchemaMetadataReader;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.tools.SchemaRepositoryReader;
import com.nexodb.tools.ThreeWaySchemaDiff;
import com.nexodb.util.BackgroundOperations;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

import static com.nexodb.util.I18n.tr;

/** Database DevOps view: live catalog versus reviewable project assets. */
public final class DatabaseDevOpsPanel extends JPanel {
    private record Change(String key,String type,String name,String status,String risk,String detail,String file,String script) {}
    private final JdbcSession session;private final String database;private final SqlProjectService project;private final Consumer<String> openSql;private final MigrationSandboxService.SandboxFactory sandboxFactory;private Path lastArtifactFolder;
    private final DevOpsTableModel model = new DevOpsTableModel(true, "Seleccionar", "Objeto", "Estado", "Riesgo", "Detalle");
    private final JButton compareButton = UiLanguage.button("Comparar ahora");
    private final String sqlServerSchema;
    private final JLabel contextLabel = new JLabel();
    private String contextBase;
    private String reviewedNamespace = "";
    private boolean disposed;
    private final JTable table=new JTable(model);private final JTextArea preview=new JTextArea();private final ThreeWayReviewPanel threeWayPanel=new ThreeWayReviewPanel();private final JLabel status=new JLabel(" "),progressText=new JLabel(),selectionHint=new JLabel(),baseLabel=new JLabel(),repoLabel=new JLabel(),diffLabel=new JLabel(),modifiedLabel=new JLabel(),newLabel=new JLabel(),riskLabel=new JLabel();private final JProgressBar progress=new JProgressBar();private final JButton cancelComparison=UiLanguage.button("Cancelar");private final List<Change> changes=new ArrayList<>();private volatile ComparisonWorker comparisonWorker;
    public DatabaseDevOpsPanel(JdbcSession session,String database,SqlProjectService project,Consumer<String> openSql){this(session,database,project,openSql,null);}
    public DatabaseDevOpsPanel(JdbcSession session, String database, SqlProjectService project,
                                Consumer<String> openSql, MigrationSandboxService.SandboxFactory sandboxFactory) {
        this(session, database, null, project, openSql, sandboxFactory);
    }
    public DatabaseDevOpsPanel(JdbcSession session, String database, String sqlServerSchema,
                                SqlProjectService project, Consumer<String> openSql) {
        this(session, database, sqlServerSchema, project, openSql, null);
    }
    private DatabaseDevOpsPanel(JdbcSession session, String database, String sqlServerSchema,
                                 SqlProjectService project, Consumer<String> openSql,
                                 MigrationSandboxService.SandboxFactory sandboxFactory) {
        super(new BorderLayout(10, 10));
        this.session = session;
        this.database = Objects.toString(database, "");
        this.sqlServerSchema = sqlServerSchema;
        this.project = project;
        this.openSql = openSql;
        this.sandboxFactory = sandboxFactory != null ? sandboxFactory : defaultSandboxFactory(session);
        setBorder(new EmptyBorder(12, 14, 12, 14));
        build();
        refresh();
    }
    private static MigrationSandboxService.SandboxFactory defaultSandboxFactory(JdbcSession session){
        com.nexodb.model.DatabaseType type=session.profile().type();
        if(type==com.nexodb.model.DatabaseType.H2)return SandboxProviders.h2InMemory("h2-lab");
        if(type==com.nexodb.model.DatabaseType.SQLITE)return SandboxProviders.sqliteFile("sqlite-lab");
        return SandboxProviders.dockerCompose(type);
    }
    public JdbcSession origin(){return session;} public String database(){return database;} public Path projectRoot(){return project.root();}
    String sqlServerSchema() { return sqlServerSchema; }
    void disposePanel() {
        disposed = true;
        cancelComparison();
    }
    private void build(){
        threeWayPanel.setResolutionChanged(this::showPreview);
        var header = new JPanel(new BorderLayout(10, 6));
        var title = new JLabel("Database DevOps");
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.15f));
        header.add(title, BorderLayout.WEST);

        String branch = project.branch();
        contextBase = session.profile().type().name() + " · " + database
                + "  |  " + project.name() + (branch.isBlank() ? "" : " · " + branch);
        contextLabel.setText(contextBase);
        contextLabel.setToolTipText(contextBase);
        header.add(contextLabel, BorderLayout.SOUTH);

        compareButton.addActionListener(event -> refresh(true));
        header.add(compareButton, BorderLayout.EAST);
        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(UIScale.scale(170), UIScale.scale(8)));
        progress.setVisible(false);
        cancelComparison.setVisible(false);
        cancelComparison.addActionListener(event -> cancelComparison());
        var loading = new JPanel(new BorderLayout(8, 0));
        loading.add(progressText, BorderLayout.WEST);
        loading.add(progress, BorderLayout.CENTER);
        loading.add(cancelComparison, BorderLayout.EAST);
        var north = new JPanel(new BorderLayout(0, 6));
        north.add(header, BorderLayout.NORTH);
        north.add(loading, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        var cards = new JPanel(new GridLayout(2, 4, 8, 8));
        cards.add(card("Base conectada", session.profile().host() + ":" + session.profile().port() + "\n" + database));
        cards.add(card("Repositorio", project.root().getFileName() + "\n" + branch));
        cards.add(metric(diffLabel, "Diferencias"));
        cards.add(metric(modifiedLabel, "Modificados"));
        cards.add(metric(newLabel, "Nuevos"));
        cards.add(metric(riskLabel, "Riesgo alto"));
        cards.add(metric(baseLabel, "Objetos base"));
        cards.add(metric(repoLabel, "Archivos repo"));
        table.getColumnModel().getColumn(1).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer(){
            public Component getTableCellRendererComponent(JTable view,Object value,boolean selected,boolean focused,int row,int column){
                super.getTableCellRendererComponent(view,value,selected,focused,row,column);
                int modelRow=view.convertRowIndexToModel(row);
                Change change=modelRow>=0&&modelRow<changes.size()?changes.get(modelRow):null;
                setText(Objects.toString(value,""));setIcon(change==null?null:objectIcon(change.type()));setIconTextGap(7);setHorizontalAlignment(SwingConstants.LEFT);
                return this;
            }
        });
        var center = new ReviewWorkspace();
        center.add(cards, BorderLayout.NORTH);
        table.setRowHeight(UIScale.scale(26));
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setMinWidth(UIScale.scale(86));
        table.getColumnModel().getColumn(0).setMaxWidth(UIScale.scale(86));
        table.getColumnModel().getColumn(1).setPreferredWidth(UIScale.scale(170));
        table.getColumnModel().getColumn(2).setPreferredWidth(UIScale.scale(92));
        table.getColumnModel().getColumn(3).setPreferredWidth(UIScale.scale(72));
        table.setFillsViewportHeight(true);
        table.setToolTipText("Marca los cambios para diseñar la migración. Selecciona una fila para ver su SQL.");
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showPreview();
        });
        model.addTableModelListener(event -> updateSelectionHint());

        var tableTitle = new JLabel("Cambios detectados");
        tableTitle.setFont(tableTitle.getFont().deriveFont(Font.BOLD));
        var tableScroll = new JScrollPane(table);
        var tableArea = new JPanel(new BorderLayout(0, 6));
        tableArea.add(tableTitle, BorderLayout.NORTH);
        tableArea.add(tableScroll, BorderLayout.CENTER);
        int topMinimum = tableTitle.getPreferredSize().height + table.getTableHeader().getPreferredSize().height
                + table.getRowHeight() * 3 + UIScale.scale(10);
        tableArea.setMinimumSize(new Dimension(0, topMinimum));
        tableArea.setPreferredSize(new Dimension(0, topMinimum + 2 * table.getRowHeight()));

        var tabs = new JTabbedPane();
        preview.setText("Selecciona un objeto para ver la migración propuesta.");
        tabs.addTab("Migración", new JScrollPane(preview));
        var rollback = new JTextArea();
        rollback.setEditable(false);
        tabs.addTab("Rollback", new JScrollPane(rollback));
        tabs.addTab("Tres vías", threeWayPanel);
        int reviewHeight = threeWayPanel.getMinimumSize().height + tabs.getFontMetrics(tabs.getFont()).getHeight()
                + UIScale.scale(14);
        tabs.setMinimumSize(new Dimension(0, reviewHeight));
        tabs.setPreferredSize(new Dimension(0, reviewHeight + UIScale.scale(40)));

        var workArea = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableArea, tabs);
        workArea.setResizeWeight(.44);
        workArea.setDividerSize(UIScale.scale(8));
        workArea.setContinuousLayout(true);
        workArea.setBorder(null);
        workArea.setToolTipText("Arrastra el separador para ajustar el espacio de la lista y la revisión.");
        center.add(workArea, BorderLayout.CENTER);

        var workspaceScroll = new JScrollPane(center, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        workspaceScroll.setBorder(null);
        add(workspaceScroll, BorderLayout.CENTER);
        add(reviewActions(), BorderLayout.SOUTH);
        table.putClientProperty("rollbackArea", rollback);
    }

    private JPanel reviewActions() {
        var messages = new JPanel(new GridLayout(0, 1, 0, 2));
        messages.add(selectionHint);
        messages.add(status);
        status.putClientProperty("html.disable", true);
        status.addPropertyChangeListener("text", change -> status.setToolTipText("Estado · " + status.getText()));

        var buttons = new JPanel(new WrapLayout());
        var copy = UiLanguage.button("Copiar SQL");
        copy.addActionListener(event -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(preview.getText()), null);
            status.setText("SQL copiado al portapapeles.");
        });
        var design = UiLanguage.button("Diseñar migración");
        UiDesign.primaryAction(design, IconFactory.Kind.EDIT);
        design.addActionListener(event -> designMigrationV2());
        var sandbox = UiLanguage.button("Validar sandbox");
        sandbox.addActionListener(event -> MigrationSandboxDialog.show(this, session.profile().type(),
                lastArtifactFolder, sandboxFactory, evidence -> {
                    String result = evidence.success() ? "Sandbox aprobado" : "Sandbox no aprobado";
                    status.setText(result + " · revisa la evidencia antes de aplicar cambios.");
                }, approval -> status.setText("Aprobación de sandbox creada · revisa el artefacto antes de aplicar cambios.")));
        buttons.add(copy);
        buttons.add(design);
        buttons.add(sandbox);

        var footer = new JPanel(new BorderLayout(0, 6));
        footer.add(messages, BorderLayout.NORTH);
        footer.add(buttons, BorderLayout.CENTER);
        return footer;
    }

    private JPanel card(String title, String value) {
        var card = new JPanel(new BorderLayout(3, 3));
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(65, 75, 88)),
                new EmptyBorder(8, 10, 8, 10)));
        var heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        card.add(heading, BorderLayout.NORTH);
        JPanel content = new JPanel(new GridLayout(0, 1));
        for (String line : value.split("\n")) {
            JLabel label = new JLabel();
            label.putClientProperty("html.disable", true);
            label.setText(line);
            label.setToolTipText(title + " · " + line);
            content.add(label);
        }
        card.add(content, BorderLayout.CENTER);
        return card;
    }

    private static final class ReviewWorkspace extends JPanel implements Scrollable {
        ReviewWorkspace() { super(new BorderLayout(8, 8)); }

        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle viewport, int orientation, int direction) {
            return UIScale.scale(22);
        }
        @Override public int getScrollableBlockIncrement(Rectangle viewport, int orientation, int direction) {
            return Math.max(UIScale.scale(22), viewport.height - UIScale.scale(22));
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof JViewport viewport && viewport.getHeight() >= getPreferredSize().height;
        }
    }
    private JPanel metric(JLabel value,String title){JPanel p=card(title,"0");p.remove(1);value.setFont(value.getFont().deriveFont(Font.BOLD,value.getFont().getSize2D()*1.4f));p.add(value,BorderLayout.CENTER);return p;}
    private void refresh(){refresh(false);}
    private void refresh(boolean force) {
        if (disposed || comparisonWorker != null) return;
        if (force) MetadataCatalog.invalidate(session, database);
        setLoading(true, "Preparando comparación…");
        comparisonWorker = new ComparisonWorker(force);
        comparisonWorker.execute();
    }

    private void cancelComparison() {
        ComparisonWorker current = comparisonWorker;
        if (current != null) current.operation.requestCancel();
    }

    private record Comparison(List<Change> changes, MetadataCatalog.Snapshot catalog,
                              List<SchemaRepositoryReader.Entry> repository, List<SchemaRepositoryReader.Entry> local,
                              ThreeWaySchemaDiff.Result threeWay, String warning, String namespace) {}
    private record Progress(int percent, String message) {}
    private record CatalogUser(String user, String login) {}

    private final class ComparisonWorker extends SwingWorker<Comparison, Progress> {
        private final Object readerLock = new Object();
        private final BackgroundOperations.Operation operation = BackgroundOperations.create(
                BackgroundOperations.Kind.RELOAD, "Comparar esquema DevOps", session.profile().name(),
                this::requestCancellation, null, BackgroundOperations.timeoutSeconds());
        private JdbcSession.ReadLease reader;
        private volatile boolean cancellationRequested;
        private final boolean force;

        private ComparisonWorker(boolean force) { this.force = force; }

        @Override protected Comparison doInBackground() throws Exception {
            operation.awaitTurn(BackgroundOperations.timeoutSeconds() * 1000L);
            checkCancellation();
            JdbcSession readerSession = session;
            String warning = "";
            try {
                try {
                    JdbcSession.ReadLease auxiliary = session.borrowReadOnly(2_000);
                    synchronized (readerLock) { reader = auxiliary; }
                    readerSession = auxiliary.session();
                } catch (Exception failure) {
                    checkCancellation();
                    if (session.supportsReadOnlySibling()) {
                        throw new java.sql.SQLTimeoutException("No se pudo abrir una conexión auxiliar para leer el catálogo. La conexión principal se mantiene libre.", "HYT00", failure);
                    }
                    warning = "La lectura auxiliar no estuvo disponible; se usó la sesión actual en segundo plano.";
                }
                checkCancellation();
                String namespace = sqlServerSchema == null ? database : sqlServerSchema;
                boolean postgres = session.profile().type() == DatabaseType.POSTGRESQL;
                if (postgres) {
                    String active = PostgresSupport.visualSchema(session.connection(), database, null);
                    namespace = PostgresSupport.visualSchema(readerSession.connection(), database, active);
                }
                CatalogUser user = postgres || sqlServerSchema != null ? readUser(session, postgres) : null;
                if (user != null && readerSession != session && !user.equals(readUser(readerSession, postgres))) {
                    throw new java.sql.SQLException(tr(postgres ? "La lectura auxiliar no comparte el rol activo de PostgreSQL."
                            : "La lectura auxiliar no comparte el usuario activo de SQL Server."));
                }
                report(-1, "Leyendo catálogo de la base…");
                MetadataCatalog.Snapshot snapshot;
                if (sqlServerSchema != null) {
                    snapshot = MetadataCatalog.readSqlServerSchema(readerSession, database, sqlServerSchema,
                            MetadataCatalog.ReadOptions.adaptive());
                } else {
                    if (force) MetadataCatalog.invalidate(readerSession, namespace);
                    snapshot = com.nexodb.db.DatabaseAdapters.forSession(readerSession)
                            .readCachedCatalog(namespace, null, MetadataCatalog.ReadOptions.adaptive());
                }
                checkCancellation();
                Comparison result = compare(snapshot, warning, namespace);
                checkCancellation();
                boolean userChanged = user != null && !user.equals(readUser(session, postgres));
                boolean postgresSchemaChanged = postgres
                        && !namespace.equals(PostgresSupport.visualSchema(session.connection(), database, null));
                if (userChanged || postgresSchemaChanged) {
                    throw new java.sql.SQLException(tr("El rol o el esquema activo cambió durante la comparación. Vuelve a comparar."));
                }
                return result;
            } finally {
                JdbcSession.ReadLease current;
                synchronized (readerLock) {
                    current = reader;
                    reader = null;
                }
                if (current != null) current.close();
            }
        }

        private CatalogUser readUser(JdbcSession scope, boolean postgres) throws java.sql.SQLException {
            var connection = scope.connection();
            synchronized (connection) {
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery(postgres ? "SELECT current_user, session_user"
                             : "SELECT USER_NAME(), SUSER_SNAME()")) {
                    if (rows.next()) return new CatalogUser(rows.getString(1), rows.getString(2));
                    throw new java.sql.SQLException(tr("No se pudo identificar el usuario activo."));
                }
            }
        }

        private void requestCancellation() {
            cancellationRequested = true;
            CompletableFuture.runAsync(() -> {
                synchronized (readerLock) {
                    if (reader != null) {
                        try { reader.session().close(); }
                        catch (Exception ignored) { /* The comparison still releases its lease when the driver returns. */ }
                    }
                }
            });
            SwingUtilities.invokeLater(() -> {
                if (!disposed && comparisonWorker == this) {
                    cancelComparison.setEnabled(false);
                    progressText.setText("Cancelando lectura…");
                    status.setText("Cancelando lectura; se conservaron los resultados anteriores.");
                }
            });
        }

        private void checkCancellation() {
            if (cancellationRequested || Thread.currentThread().isInterrupted()) {
                throw new CancellationException("Lectura de catálogo cancelada.");
            }
        }

        private void report(int percent, String message) {
            operation.progress(percent, message);
            if (!cancellationRequested) publish(new Progress(percent, message));
        }

        @Override protected void process(List<Progress> updates) {
            if (disposed || comparisonWorker != this || cancellationRequested) return;
            Progress latest = updates.get(updates.size() - 1);
            progress.setIndeterminate(latest.percent() < 0);
            if (latest.percent() >= 0) progress.setValue(latest.percent());
            progressText.setText(latest.message());
        }

        @Override protected void done() {
            if (comparisonWorker != this) return;
            try {
                if (disposed) return;
                Comparison result = get();
                String reviewed = result.changes().size() == 1 ? "1 objeto revisado"
                        : result.changes().size() + " objetos revisados";
                operation.complete(reviewed);
                if (operation.snapshot().state() != BackgroundOperations.State.COMPLETED) {
                    showCancelled();
                    return;
                }
                if (session.profile().type() == DatabaseType.POSTGRESQL || sqlServerSchema != null) {
                    if (!reviewedNamespace.equals(result.namespace())) lastArtifactFolder = null;
                    reviewedNamespace = result.namespace();
                    String caption = contextBase + " · " + tr("Esquema") + " " + reviewedNamespace;
                    contextLabel.setText(caption);
                    contextLabel.setToolTipText(caption);
                }
                changes.clear();
                changes.addAll(result.changes());
                render();
                threeWayPanel.setData(result.catalog(), result.repository(), result.local(), result.threeWay());
                String note = result.catalog().warnings().isEmpty() ? "" : " · " + result.catalog().warnings().get(0);
                String coverage = coverageNote(result.catalog());
                if (!coverage.isBlank()) note += " · " + coverage;
                if (!result.warning().isBlank()) note += " · " + result.warning();
                setLoading(false, reviewed);
                status.setText(reviewed + " · marca cambios para diseñar una migración." + note);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                showCancelled();
            } catch (CancellationException cancelled) {
                showCancelled();
            } catch (ExecutionException failed) {
                Throwable cause = failed.getCause();
                if (cancellationRequested || cause instanceof CancellationException || operation.snapshot().timedOut()) {
                    showCancelled();
                } else {
                    operation.fail(cause);
                    setLoading(false, "No se pudo completar la comparación");
                    status.setText(cause.getMessage());
                    JOptionPane.showMessageDialog(DialogPosition.owner(DatabaseDevOpsPanel.this),
                            cause.getMessage(), "Database DevOps", JOptionPane.ERROR_MESSAGE);
                }
            } finally {
                comparisonWorker = null;
            }
        }

        private void showCancelled() {
            operation.cancelled("Lectura cancelada");
            boolean timedOut = operation.snapshot().timedOut();
            setLoading(false, timedOut ? "Tiempo agotado" : "Lectura cancelada");
            status.setText(timedOut
                    ? "La lectura del catálogo superó el tiempo máximo; se conservaron los resultados anteriores."
                    : "Lectura cancelada; se conservaron los resultados anteriores.");
        }

        private Comparison compare(MetadataCatalog.Snapshot snapshot, String warning, String namespace) throws Exception {
            report(25, "Catálogo leído · preparando repositorio…");
            DatabaseType dialect = session.profile().type();
            String schema = sqlServerSchema != null || dialect == DatabaseType.POSTGRESQL ? namespace : null;
            var local = SchemaRepositoryReader.read(project, dialect, database, schema);
            checkCancellation();
            report(40, "Repositorio local leído…");

            List<SchemaRepositoryReader.Entry> repository = List.of();
            ThreeWaySchemaDiff.Result threeWay = null;
            if (project.isGitRepository()) {
                try {
                    report(50, "Leyendo esquema comprometido (HEAD)…");
                    repository = SchemaRepositoryReader.readAtRevision(project, "HEAD", dialect, database, schema);
                    checkCancellation();
                    threeWay = ThreeWaySchemaDiff.compare(snapshot, repository, local);
                    if (!threeWay.warnings().isEmpty()) warning = threeWay.warnings().get(0);
                    report(60, "Comparación de tres vías preparada…");
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (Exception failure) {
                    checkCancellation();
                    warning = "No se pudo leer el esquema comprometido: " + failure.getMessage();
                }
            }

            Map<String, Change> byName = new TreeMap<>();
            int total = Math.max(1, snapshot.schema().objects().size());
            int processed = 0;
            for (SchemaMetadataReader.DbObject object : snapshot.schema().objects().values()) {
                checkCancellation();
                String key = SchemaMetadataReader.key(object.type(), object.name());
                byName.put(key, new Change(key, object.type(), object.name(), "Solo base", "Alto",
                        "Existe en la base pero no en el repositorio.", "", ""));
                if (++processed % 25 == 0) report(60 + processed * 15 / total, "Comparando objetos de la base…");
            }

            Map<String, ThreeWaySchemaDiff.Change> differences = threeWay == null ? Map.of() : threeWay.byKey();
            int repoTotal = Math.max(1, local.size());
            processed = 0;
            for (SchemaRepositoryReader.Entry entry : local) {
                checkCancellation();
                String key = SchemaMetadataReader.key(entry.type(), entry.name());
                Change existing = byName.get(key);
                Change candidate = existing == null
                        ? new Change(key, entry.type(), entry.name(), "Solo repositorio", "Bajo",
                                "Existe en el repositorio y aún no en la base.", entry.path().toString().replace('\\', '/'), entry.script())
                        : compareExisting(existing, snapshot.schema().objects().get(key), entry, snapshot);
                byName.put(key, annotateThreeWay(candidate, differences.get(key)));
                if (++processed % 25 == 0) report(75 + processed * 15 / repoTotal, "Comparando objetos del repositorio…");
            }
            for (ThreeWaySchemaDiff.Change difference : differences.values()) {
                checkCancellation();
                byName.putIfAbsent(difference.key(), new Change(difference.key(), difference.type(), difference.name(),
                        "Conflicto", "Alto", difference.detail(), "", ""));
            }
            checkCancellation();
            report(100, "Comparación preparada");
            return new Comparison(List.copyOf(byName.values()), snapshot, repository, local, threeWay, warning, namespace);
        }
    }

    private static Change annotateThreeWay(Change change, ThreeWaySchemaDiff.Change difference) {
        if (difference == null || difference.status() == ThreeWaySchemaDiff.Status.IN_SYNC) return change;
        String detail = change.detail() + " · 3 vías: " + difference.detail();
        boolean conflict = difference.status() == ThreeWaySchemaDiff.Status.CONFLICT;
        return new Change(change.key(), change.type(), change.name(), conflict ? "Conflicto" : change.status(),
                conflict ? "Alto" : change.risk(), detail, change.file(), change.script());
    }

    private Change compareExisting(Change existing,SchemaMetadataReader.DbObject base,SchemaRepositoryReader.Entry repository,MetadataCatalog.Snapshot snapshot){if(!"TABLE".equals(existing.type())||base==null||repository.columns().isEmpty())return new Change(existing.key(),existing.type(),existing.name(),"Modificado","Medio","Definición presente en base y repositorio; revisa el DDL.",repository.path().toString().replace('\\','/'),repository.script());Map<String,SchemaMetadataReader.ColumnDef> left=base.columns(),right=repository.columns();Set<String> changed=new TreeSet<>();if(!(left.size()==right.size()&&left.keySet().equals(right.keySet())&&left.entrySet().stream().allMatch(entry->sameColumn(entry.getValue(),right.get(entry.getKey()))))){changed.addAll(left.keySet());changed.addAll(right.keySet());changed.removeIf(key->left.containsKey(key)&&right.containsKey(key)&&sameColumn(left.get(key),right.get(key)));}String tableKey=SchemaMetadataReader.key("TABLE",existing.name());if(snapshot.relationsComplete()){if(!samePrimary(snapshot.relations().primaryKeys().getOrDefault(tableKey,List.of()),repository.primaryKeys()))changed.add("claves primarias");if(!sameForeign(snapshot.relations().foreignKeys().getOrDefault(tableKey,List.of()),repository.foreignKeys()))changed.add("claves foráneas");if(!sameIndexes(snapshot.relations().indexes().getOrDefault(tableKey,List.of()),repository.indexes()))changed.add("índices");}if(changed.isEmpty()&&!snapshot.relationsComplete())return new Change(existing.key(),existing.type(),existing.name(),"No verificado","Medio","Columnas equivalentes; claves e índices no fueron inspeccionados en este catálogo.",repository.path().toString().replace('\\','/'),repository.script());if(changed.isEmpty())return new Change(existing.key(),existing.type(),existing.name(),"Sin cambios","Bajo","Columnas, claves, índices y valores predeterminados equivalentes.",repository.path().toString().replace('\\','/'),repository.script());return new Change(existing.key(),existing.type(),existing.name(),"Modificado","Medio","Diferencias: "+String.join(", ",changed),repository.path().toString().replace('\\','/'),repository.script());}
    private boolean sameColumn(SchemaMetadataReader.ColumnDef left,SchemaMetadataReader.ColumnDef right){if(left==null||right==null)return false;return left.type().equalsIgnoreCase(right.type())&&left.size()==right.size()&&left.decimals()==right.decimals()&&left.nullable()==right.nullable()&&left.generated()==right.generated()&&left.hidden()==right.hidden()&&Objects.equals(normalizeAuto(left.autoIncrement()),normalizeAuto(right.autoIncrement()))&&normalizeDefault(left.defaultValue()).equals(normalizeDefault(right.defaultValue()));}
    private static String normalizeAuto(String value){return Objects.toString(value,"").trim().toLowerCase(Locale.ROOT);}
    private static String normalizeDefault(String value){String normalized=Objects.toString(value,"").trim().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);while(normalized.length()>1&&normalized.startsWith("(")&&normalized.endsWith(")")){int depth=0;boolean wraps=true;for(int i=0;i<normalized.length();i++){char c=normalized.charAt(i);if(c=='(')depth++;else if(c==')')depth--;if(depth==0&&i<normalized.length()-1){wraps=false;break;}}if(!wraps)break;normalized=normalized.substring(1,normalized.length()-1).trim();}if(normalized.matches("current_timestamp\\s*\\(\\s*\\)"))return "current_timestamp()";if(normalized.matches("current_timestamp"))return "current_timestamp()";return normalized;}
    private static boolean samePrimary(List<MetadataCatalog.PrimaryKey> left,List<MetadataCatalog.PrimaryKey> right){return left.size()==right.size()&&left.stream().allMatch(value->right.stream().anyMatch(other->value.name().equalsIgnoreCase(other.name())&&value.sequence()==other.sequence()&&value.column().equalsIgnoreCase(other.column())));}
    private static boolean sameForeign(List<MetadataCatalog.ForeignKey> left,List<MetadataCatalog.ForeignKey> right){return left.size()==right.size()&&left.stream().allMatch(value->right.stream().anyMatch(other->value.name().equalsIgnoreCase(other.name())&&value.sequence()==other.sequence()&&value.column().equalsIgnoreCase(other.column())&&value.referencedTable().equalsIgnoreCase(other.referencedTable())&&value.referencedColumn().equalsIgnoreCase(other.referencedColumn())));}
    private static boolean sameIndexes(List<MetadataCatalog.Index> left,List<MetadataCatalog.Index> right){return left.size()==right.size()&&left.stream().allMatch(value->right.stream().anyMatch(other->value.name().equalsIgnoreCase(other.name())&&value.sequence()==other.sequence()&&value.column().equalsIgnoreCase(other.column())&&value.unique()==other.unique()));}
    private void render() {
        var rows = new ArrayList<Object[]>(changes.size());
        int modified = 0;
        int newObjects = 0;
        int highRisk = 0;
        int differences = 0;
        int baseObjects = 0;
        int repositoryFiles = 0;
        for (Change change : changes) {
            String state = change.status();
            boolean checked = state.equals("Modificado") || state.equals("Solo repositorio");
            rows.add(new Object[]{checked, change.name(), state, change.risk(), change.detail()});
            if (state.equals("Modificado")) modified++;
            if (state.equals("Solo repositorio")) newObjects++;
            else baseObjects++;
            if (change.risk().equals("Alto")) highRisk++;
            if (!state.equals("Sin cambios")) differences++;
            if (!change.file().isBlank()) repositoryFiles++;
        }
        model.replaceRows(rows);
        diffLabel.setText(Integer.toString(differences));
        modifiedLabel.setText(Integer.toString(modified));
        newLabel.setText(Integer.toString(newObjects));
        riskLabel.setText(Integer.toString(highRisk));
        baseLabel.setText(Integer.toString(baseObjects));
        repoLabel.setText(Integer.toString(repositoryFiles));
        if (model.getRowCount() > 0 && table.getSelectedRow() < 0) table.setRowSelectionInterval(0, 0);
        showPreview();
    }
    private static String coverageNote(MetadataCatalog.Snapshot snapshot){if(snapshot==null||snapshot.coverage().isEmpty())return "";List<String> incomplete=new ArrayList<>();snapshot.coverage().forEach((area,coverage)->{if(coverage.state()!=MetadataCatalog.CatalogState.COMPLETE)incomplete.add(area+"="+coverage.state());});return incomplete.isEmpty()?"":"Cobertura no completa: "+String.join(", ",incomplete);}
    private void setLoading(boolean loading, String message) {
        compareButton.setEnabled(!loading);
        progress.setVisible(loading);
        progressText.setVisible(loading);
        cancelComparison.setVisible(loading);
        cancelComparison.setEnabled(loading);
        progress.setIndeterminate(loading);
        if (loading) {
            progress.setValue(0);
            status.setText(message);
        }
        progressText.setText(message);
    }
    private void updateSelectionHint(){int count=0;for(int i=0;i<model.getRowCount();i++)if(Boolean.TRUE.equals(model.getValueAt(i,0)))count++;selectionHint.setText(count==0?"Sin cambios seleccionados":""+count+" cambios seleccionados · listos para diseñar");}
    private void showPreview(){int row=table.getSelectedRow();if(row<0){preview.setText("Selecciona un objeto para ver la migración propuesta.");return;}Change c=changes.get(table.convertRowIndexToModel(row));StringBuilder up=new StringBuilder();if(c.status().equals("Sin cambios"))up.append("-- No se detectaron diferencias estructurales en las columnas normalizadas.\n");else up.append(migrationScript(c));preview.setText(up.toString());preview.setCaretPosition(0);JTextArea rollback=(JTextArea)table.getClientProperty("rollbackArea");if(rollback!=null)rollback.setText(rollbackFor(c));}
    private String rollbackFor(Change c){if(c.status().equals("Solo repositorio"))return "-- Rollback revisable: el objeto no existía en la base al comparar.\n-- DROP "+c.type()+" "+c.name()+";\n";if(c.status().equals("Solo base"))return "-- El objeto solo existe en la base; no se genera DROP.\n";return "-- Rollback de "+c.type()+" "+c.name()+" requiere comparar la definición aplicada.\n";}
    private String verifyFor(Change c){String name=escape(c.name());if(!c.type().equals("TABLE")&&!c.type().equals("VIEW"))return "-- Verificación pendiente para "+c.type()+" "+c.name()+".\n";String kind=c.type().equals("TABLE")?"TABLE":"VIEW";return switch(session.profile().type()){case SQLITE->"SELECT 1 AS objeto_existe FROM sqlite_master WHERE type='"+kind.toLowerCase(Locale.ROOT)+"' AND name='"+name+"';\n";case SQLSERVER -> sqlServerVerification(c.name(), name, kind);case ORACLE->"SELECT 1 AS objeto_existe FROM user_"+kind.toLowerCase(Locale.ROOT)+"s WHERE object_name='"+name.toUpperCase(Locale.ROOT)+"';\n";case POSTGRESQL -> "SELECT 1 AS objeto_existe FROM information_schema.tables WHERE table_schema="
                        + postgresLiteral(reviewedNamespace) + " AND table_type="
                        + postgresLiteral(kind.equals("TABLE") ? "BASE TABLE" : "VIEW")
                        + " AND table_name=" + postgresLiteral(c.name()) + ";\n";default->"SELECT 1 AS objeto_existe FROM INFORMATION_SCHEMA."+kind+"S WHERE TABLE_NAME='"+name+"';\n";};}
    private String sqlServerVerification(String objectName, String escapedName, String kind) {
        if (sqlServerSchema == null) {
            return "SELECT 1 AS objeto_existe WHERE OBJECT_ID(N'" + escapedName + "') IS NOT NULL;\n";
        }
        String qualified = JdbcDatabaseContext.quote(sqlServerSchema, DatabaseType.SQLSERVER) + "."
                + JdbcDatabaseContext.quote(objectName, DatabaseType.SQLSERVER);
        String objectType = kind.equals("TABLE") ? "U" : "V";
        return "IF OBJECT_ID(N'" + qualified.replace("'", "''") + "', N'" + objectType
                + "') IS NULL THROW 50001, N'No existe el objeto en el esquema revisado.', 1;\n";
    }

    private static String postgresLiteral(String value) {
        return "E'" + value.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    private boolean isReviewedSchemaActive() throws java.sql.SQLException {
        if (session.profile().type() != DatabaseType.POSTGRESQL) return true;
        String active = session.connection().getSchema();
        if (!reviewedNamespace.isBlank() && reviewedNamespace.equals(active)) return true;
        status.setText(tr("El esquema activo cambió. Vuelve a comparar antes de diseñar la migración."));
        return false;
    }

    private void designMigration(){List<Change> selected=new ArrayList<>();for(int i=0;i<model.getRowCount();i++)if(Boolean.TRUE.equals(model.getValueAt(i,0)))selected.add(changes.get(i));if(selected.isEmpty()){JOptionPane.showMessageDialog(DialogPosition.owner(this),"Selecciona al menos un cambio.","Database DevOps",JOptionPane.INFORMATION_MESSAGE);return;}try{String stamp=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));String name=JOptionPane.showInputDialog(DialogPosition.owner(this),"Nombre de la migración:","sincronizar_esquema");if(name==null||name.isBlank())return;String safe=name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_+|_+$","");Path folder=Path.of("migrations",stamp+"_"+safe);StringBuilder up=new StringBuilder("-- AdisDB Database DevOps · ").append(session.profile().type()).append("\n");StringBuilder down=new StringBuilder("-- Rollback generado para revisión\n");for(Change c:selected){up.append("\n-- ").append(c.status()).append(" ").append(c.type()).append(' ').append(c.name()).append("\n").append(c.script().isBlank()?"-- Revisar DDL en la base conectada.\n":c.script()).append('\n');down.append(rollbackFor(c)).append('\n');}project.createFolder(folder);project.writeProjectFile(folder.resolve("up.sql"),up.toString());project.writeProjectFile(folder.resolve("down.sql"),down.toString());project.writeProjectFile(folder.resolve("verify.sql"),"-- Consulta de verificación para "+database+"\nSELECT 1;\n");project.writeProjectFile(folder.resolve("metadata.json"),"{\n  \"engine\": \""+session.profile().type()+"\",\n  \"database\": \""+escape(database)+"\",\n  \"objects\": "+selected.size()+"\n}\n");openSql.accept(up.toString());status.setText("Migración diseñada en "+folder); }catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),"Database DevOps",JOptionPane.ERROR_MESSAGE);}}
        private void designMigrationV2(){List<Change> selected=new ArrayList<>();for(int i=0;i<model.getRowCount();i++)if(Boolean.TRUE.equals(model.getValueAt(i,0))&&isDesignable(changes.get(i)))selected.add(changes.get(i));if(selected.isEmpty()){JOptionPane.showMessageDialog(DialogPosition.owner(this),"Selecciona un cambio sin resolver o resuelve primero los conflictos en la pestaña Tres vías.","Database DevOps",JOptionPane.INFORMATION_MESSAGE);return;}try{String stamp=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));String name=JOptionPane.showInputDialog(DialogPosition.owner(this),"Nombre de la migración:","sincronizar_esquema");if(name==null||name.isBlank()||!isReviewedSchemaActive())return;String safe=name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_+|_+$","");Path folder=Path.of("migrations",stamp+"_"+safe);StringBuilder up=new StringBuilder("-- AdisDB Database DevOps · ").append(session.profile().type()).append("\n");StringBuilder down=new StringBuilder("-- Rollback generado para revisión\n");StringBuilder verify=new StringBuilder("-- Verificación para ").append(database).append("\n");for(Change c:selected){up.append("\n-- ").append(c.status()).append(' ').append(c.type()).append(' ').append(c.name()).append('\n').append(migrationScript(c)).append('\n');down.append(rollbackFor(c)).append('\n');verify.append(verifyFor(c)).append('\n');}project.createFolder(folder);project.writeProjectFile(folder.resolve("up.sql"),up.toString());project.writeProjectFile(folder.resolve("down.sql"),down.toString());project.writeProjectFile(folder.resolve("verify.sql"),verify.toString());project.writeProjectFile(folder.resolve("metadata.json"),"{\n  \"format\": \"adisdb-migration-v1\",\n  \"source\": \"database-devops\",\n  \"requiresApproval\": true,\n  \"engine\": \""+session.profile().type()+"\",\n  \"database\": \""+escape(database)+"\",\n  \"objects\": "+selected.size()+",\n  \"threeWayResolutions\": "+resolutionMetadata(selected)+"\n}\n");lastArtifactFolder=folder.toAbsolutePath().normalize();openSql.accept(up.toString());status.setText("Migración diseñada en "+folder+" · ejecuta y aprueba el sandbox antes de aplicar cambios."); }catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),"Database DevOps",JOptionPane.ERROR_MESSAGE);}}
    private boolean isDesignable(Change change){if(change.status().equals("Sin cambios"))return false;if(!change.status().equals("Conflicto"))return true;return threeWayPanel.isResolved(change.key());}
    private String migrationScript(Change change){ThreeWayReviewPanel.Resolution resolution=threeWayPanel.resolutionFor(change.key());if(resolution==ThreeWayReviewPanel.Resolution.BASE)return "-- Resolución explícita: conservar la base conectada.\n-- No se genera DDL para este objeto.\n";if(resolution==ThreeWayReviewPanel.Resolution.REPOSITORY||resolution==ThreeWayReviewPanel.Resolution.LOCAL){String selected=threeWayPanel.sourceScript(change.key(),resolution);if(!selected.isBlank())return "-- Resolución explícita: "+resolution.name().toLowerCase(Locale.ROOT)+".\n"+selected;}return change.script().isBlank()?"-- Revisar DDL en la base conectada.\n":change.script();}
    private String resolutionMetadata(List<Change> selected){StringBuilder value=new StringBuilder("[");boolean first=true;for(Change change:selected){ThreeWayReviewPanel.Resolution resolution=threeWayPanel.resolutionFor(change.key());if(resolution==ThreeWayReviewPanel.Resolution.UNRESOLVED)continue;if(!first)value.append(",");first=false;value.append("{\"object\":\"").append(escape(change.key())).append("\",\"source\":\"").append(resolution.name()).append("\"}");}return value.append("]").toString();}
    private static String typeFromFolder(String folder){return switch(folder.toLowerCase(Locale.ROOT)){case "tables"->"TABLE";case "views","materialized_views"->"VIEW";case "procedures"->"PROCEDURE";case "functions"->"FUNCTION";case "triggers"->"TRIGGER";case "sequences"->"SEQUENCE";case "packages"->"PACKAGE";case "types"->"TYPE";default->"";};}
    private static Icon objectIcon(String type){return IconFactory.of(switch(Objects.toString(type,"").toUpperCase(Locale.ROOT)){case "TABLE"->IconFactory.Kind.TABLE;case "VIEW"->IconFactory.Kind.VIEW;case "INDEX"->IconFactory.Kind.KEY;case "PROCEDURE"->IconFactory.Kind.PROCEDURE;case "FUNCTION"->IconFactory.Kind.FUNCTION;case "TRIGGER"->IconFactory.Kind.TRIGGER;case "EVENT"->IconFactory.Kind.EVENT;case "SEQUENCE"->IconFactory.Kind.HISTORY;case "PACKAGE"->IconFactory.Kind.TOOLS;case "TYPE"->IconFactory.Kind.COLUMN;default->IconFactory.Kind.OBJECTS;},16);}
    private static String escape(String value){return Objects.toString(value,"").replace("\\","\\\\").replace("\"","\\\"");}
}
