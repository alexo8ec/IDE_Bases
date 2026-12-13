package com.nexodb.ui;

import com.nexodb.db.MongoNativeClient;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.reporting.ui.WrapLayout;
import com.nexodb.util.Json;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.net.ssl.SSLContext;
import java.awt.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import static com.nexodb.util.I18n.tr;

/** Dedicated native Redis and MongoDB browser; credentials live only in this panel. */
final class NativeDataExplorerPanel extends JPanel {
 private final JTextField mongoHost = new JTextField("localhost", 18), mongoUser = new JTextField(12),
         mongoAuth = new JTextField("admin", 9), mongoDatabase = new JTextField(12), mongoCollection = new JTextField(12),
         mongoDrivers = new JTextField(28), mongoFilter = new JTextField("{}", 14),
         mongoProjection = new JTextField("{}", 10), mongoSort = new JTextField("{}", 10),
         mongoPipeline = new JTextField("[]", 24);
 private final JSpinner mongoPort = new JSpinner(new SpinnerNumberModel(27017, 1, 65535, 1)),
         mongoLimit = new JSpinner(new SpinnerNumberModel(100, 1, 1000, 25));
 private final JPasswordField mongoPassword = new JPasswordField(14);
 private final JCheckBox mongoTls = new JCheckBox("TLS");
 private final JTextArea mongoOutput = new JTextArea();
 private final JButton mongoCancel = UiLanguage.button("Cancelar lectura");
 private SwingWorker<?, Void> worker;
 private MongoRead activeRead;
 private final boolean mongoReadOnly;
 private final JTabbedPane mongoModes = new JTabbedPane();
 private final JLabel mongoPlanSummary = new JLabel();
 private final TlsAuthorityPicker mongoAuthority = new TlsAuthorityPicker(mongoTls, () -> mongoPlanSummary.setVisible(false));
 private final MongoPipelinePanel pipelineBuilder = new MongoPipelinePanel();

 NativeDataExplorerPanel() { this(null); }

 NativeDataExplorerPanel(ConnectionProfile profile) {
     super(new BorderLayout());
     mongoReadOnly = profile != null && profile.readOnly();
     setBorder(new EmptyBorder(8, 8, 8, 8));
     JTabbedPane tabs = new JTabbedPane();
     tabs.addTab("Redis", new RedisExplorerPanel());
     tabs.addTab("MongoDB", mongo());
     add(tabs);
     if (profile != null) {
         mongoHost.setText(profile.host());
         if (profile.port() > 0) mongoPort.setValue(profile.port());
         mongoUser.setText(profile.username());
         mongoDatabase.setText(profile.database());
         tabs.setSelectedIndex(1);
     }
 }

 private JPanel mongo() {
     JPanel panel = new JPanel(new BorderLayout(5, 5));
     JPanel form = new JPanel(new GridBagLayout());
     JToolBar first = mongoToolbar();
     first.add(new JLabel("Host: ")); first.add(mongoHost);
     first.add(new JLabel(" Puerto: ")); first.add(mongoPort);
     first.add(mongoTls);
     JToolBar identity = mongoToolbar();
     identity.add(new JLabel("Usuario: ")); identity.add(mongoUser);
     identity.add(new JLabel(" Clave: ")); identity.add(mongoPassword);
     identity.add(new JLabel(" Auth DB: ")); identity.add(mongoAuth);
     JToolBar second = mongoToolbar();
     second.add(new JLabel(" Base: ")); second.add(mongoDatabase);
     second.add(new JLabel(" Colección: ")); second.add(mongoCollection);
     second.add(new JLabel(" Máx.: ")); second.add(mongoLimit);
     var third = new JPanel(new BorderLayout(8, 0));
     var driverLabel = new JLabel(tr("Carpeta del controlador oficial: "));
     driverLabel.setLabelFor(mongoDrivers);
     third.add(driverLabel, BorderLayout.WEST);
     third.add(mongoDrivers, BorderLayout.CENTER);
     JButton browse = new JButton(IconFactory.of(IconFactory.Kind.FOLDER, 16));
     UiLanguage.tooltip(browse, UiLanguage.key("Seleccionar carpeta"));
     third.add(browse, BorderLayout.EAST);
     JButton listDb = new JButton(tr("Bases")), listCollections = new JButton(tr("Colecciones"));
     JButton find = new JButton(tr("Documentos")), indexes = new JButton(tr("Índices"));
     JButton explain = UiLanguage.button("Ver plan de consulta");
     explain.setIcon(IconFactory.of(IconFactory.Kind.DIAGRAM, 16));
     JCheckBox metrics = new JCheckBox(tr("Medir ejecución"));
     UiLanguage.tooltip(metrics, UiLanguage.key("MongoDB ejecuta la lectura y devuelve métricas del plan."));
     var reads = new JPanel(new WrapLayout());
     for (JButton button : List.of(listDb, listCollections, find, indexes, explain)) reads.add(button);
     reads.add(metrics);
     mongoCancel.setEnabled(false);
     mongoCancel.addActionListener(e -> cancelMongoRead());
     reads.add(mongoCancel);
     JToolBar fourth = mongoToolbar();
     fourth.add(new JLabel("Filtro MQL: ")); fourth.add(mongoFilter);
     fourth.add(new JLabel("Proyección: ")); fourth.add(mongoProjection);
     fourth.add(new JLabel("Orden: ")); fourth.add(mongoSort);
     JToolBar fifth = mongoToolbar();
     fifth.add(new JLabel("Pipeline: ")); fifth.add(mongoPipeline);
     JButton aggregate = new JButton(tr("Agregación"));
     fifth.add(aggregate);
     JButton build = UiLanguage.button("Construir agregación…");
     fifth.add(build);
     build.addActionListener(e -> showPipelineBuilder(aggregate));
     JToolBar changes = mongoToolbar();
     JButton edit = UiLanguage.button("Editar documento…");
     edit.setIcon(IconFactory.of(IconFactory.Kind.EDIT, 16));
     edit.setEnabled(!mongoReadOnly);
     if (mongoReadOnly) UiLanguage.tooltip(edit, UiLanguage.key("La conexión es de solo lectura."));
     edit.addActionListener(e -> editMongoDocument(edit));
     changes.add(edit);
     JButton empty = UiLanguage.button("Vaciar colección…"), drop = UiLanguage.button("Eliminar colección…");
     for (JButton button : List.of(empty, drop)) {
         button.setIcon(IconFactory.of(IconFactory.Kind.DELETE, 16));
         button.setEnabled(!mongoReadOnly);
         if (mongoReadOnly) UiLanguage.tooltip(button, UiLanguage.key("La conexión es de solo lectura."));
         changes.add(button);
     }
     var connectionFields = new JPanel(new GridLayout(0, 1, 3, 3));
     for (JComponent row : List.of(first, identity, third, mongoAuthority)) connectionFields.add(row);
     var settings = new JPanel(new BorderLayout(0, 8));
     settings.setBorder(new EmptyBorder(8, 8, 8, 8));
     settings.add(connectionFields, BorderLayout.NORTH);
     var rowConstraints = new GridBagConstraints();
     rowConstraints.gridx = 0;
     rowConstraints.gridy = GridBagConstraints.RELATIVE;
     rowConstraints.weightx = 1;
     rowConstraints.fill = GridBagConstraints.HORIZONTAL;
     for (JComponent row : List.of(second, fourth, reads, fifth, changes)) form.add(row, rowConstraints);
     rowConstraints.weighty = 1;
     form.add(Box.createVerticalGlue(), rowConstraints);
     browse.addActionListener(e -> {
         JFileChooser chooser = new JFileChooser();
         chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
         if (chooser.showOpenDialog(DialogPosition.owner(this)) == JFileChooser.APPROVE_OPTION) {
             mongoDrivers.setText(chooser.getSelectedFile().getAbsolutePath());
         }
     });
     listDb.addActionListener(e -> mongo(listDb, "databases"));
     listCollections.addActionListener(e -> mongo(listCollections, "collections"));
     find.addActionListener(e -> mongo(find, "find"));
     indexes.addActionListener(e -> mongo(indexes, "indexes"));
     explain.addActionListener(e -> mongo(explain, metrics.isSelected() ? "explainMetrics" : "explain"));
     aggregate.addActionListener(e -> mongo(aggregate, "aggregate"));
     empty.addActionListener(e -> changeMongoCollection(empty, false));
     drop.addActionListener(e -> changeMongoCollection(drop, true));
     mongoOutput.setEditable(false);
     mongoOutput.setOpaque(false);
     mongoOutput.getAccessibleContext().setAccessibleName(tr("Resultados de MongoDB"));
     mongoOutput.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
     var query = new JPanel(new BorderLayout(0, 8));
     query.setBorder(new EmptyBorder(8, 8, 8, 8));
     var result = new JPanel(new BorderLayout(0, 6));
     mongoPlanSummary.setVisible(false);
     result.add(mongoPlanSummary, BorderLayout.NORTH);
     result.add(new JScrollPane(mongoOutput), BorderLayout.CENTER);
     var controls = new JScrollPane(form);
     controls.setBorder(BorderFactory.createEmptyBorder());
     controls.setMinimumSize(new Dimension(0, 70));
     result.setMinimumSize(new Dimension(0, 110));
     var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, controls, result);
     split.setDividerLocation(250);
     split.setResizeWeight(0);
     query.add(split, BorderLayout.CENTER);
     mongoModes.setName("mongo-mode-tabs");
     UiLanguage.addTab(mongoModes, "Consulta", IconFactory.of(IconFactory.Kind.SQL, 16), query);
     UiLanguage.addTab(mongoModes, "Conexión", IconFactory.of(IconFactory.Kind.CONNECT, 16), settings);
     mongoModes.setSelectedComponent(settings);
     panel.add(mongoModes, BorderLayout.CENTER);
     return panel;
 }

 private static JToolBar mongoToolbar() {
     JToolBar toolbar = new JToolBar();
     toolbar.setFloatable(false);
     return toolbar;
 }

 void selectMongoCollection(String database, String collection) {
     if (database != null && !database.isBlank()) mongoDatabase.setText(database);
     mongoCollection.setText(collection);
     mongoPlanSummary.setVisible(false);
     if (!mongoDrivers.getText().isBlank()) mongoModes.setSelectedIndex(0);
     mongoOutput.setText(tr("Para administrar esta colección, indica el servidor MongoDB nativo y la carpeta de su controlador."));
 }

 private void changeMongoCollection(JButton source, boolean drop) {
     if (mongoReadOnly || worker != null || !LicenseGate.ensure(this)) return;
     String title = drop ? "Eliminar colección…" : "Vaciar colección…";
     MongoTarget target = mongoTarget();
     if (target.host().isBlank() || target.database().isBlank() || target.collection().isBlank() || target.drivers().isBlank()) {
         JOptionPane.showMessageDialog(DialogPosition.owner(this),
                 tr("Indica el servidor, la base, la colección y la carpeta del controlador MongoDB."), tr(title), JOptionPane.WARNING_MESSAGE);
         return;
     }
     String effect = drop ? tr("Se eliminarán la colección, todos sus documentos y sus índices.")
             : tr("Se borrarán todos los documentos. Se conservarán la colección y sus índices.");
     String detail = target.description() + "\n\n" + effect
             + "\n" + tr("La operación se confirma de inmediato. ¿Continuar?");
     if (!Confirmations.ask(this, title, detail)) return;
     mongoPlanSummary.setVisible(false);
     mongoOutput.setText(drop ? tr("Eliminando colección…") : tr("Vaciando colección…"));
     runMongo(source, false, target, (client, cancelled) -> {
         if (drop) {
             client.dropCollection(target.database(), target.collection());
             return tr("Colección eliminada.");
         }
         return tr("Documentos eliminados: %d", client.emptyCollection(target.database(), target.collection()));
     }, mongoOutput::setText);
 }
 private void showPipelineBuilder(JButton aggregate) {
     if (worker != null) return;
     String execute = tr("Ejecutar agregación");
     String use = tr("Usar pipeline");
     int answer = JOptionPane.showOptionDialog(DialogPosition.owner(this), pipelineBuilder, tr("Agregación por etapas"),
             JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null,
             new Object[]{execute, use, tr("Cancelar")}, use);
     if ((answer == 0 || answer == 1) && pipelineBuilder.hasStages()) {
         mongoPipeline.setText(pipelineBuilder.pipeline());
         if (answer == 0) mongo(aggregate, "aggregate");
     }
 }

 private void editMongoDocument(JButton source) {
     if (mongoReadOnly || worker != null || !LicenseGate.ensure(this)) return;
     MongoTarget target = mongoTarget();
     if (target.host().isBlank() || target.database().isBlank() || target.collection().isBlank() || target.drivers().isBlank()) {
         JOptionPane.showMessageDialog(DialogPosition.owner(this),
                 tr("Indica el servidor, la base, la colección y la carpeta del controlador MongoDB."),
                 tr("Editar documento"), JOptionPane.WARNING_MESSAGE);
         return;
     }
     String id = JOptionPane.showInputDialog(DialogPosition.owner(this),
             tr("Escribe el valor de _id en JSON extendido. Puedes copiarlo del resultado de Documentos."),
             tr("Cargar documento para revisión"), JOptionPane.QUESTION_MESSAGE);
     if (id == null || id.isBlank()) return;
     runMongo(source, true, target, (client, cancelled) -> client.documentForReview(target.database(), target.collection(),
             id, cancelled), original -> reviewMongoDocument(source, target, original));
 }

 private void reviewMongoDocument(JButton source, MongoTarget target, String original) {
     if (!mongoTarget().equals(target)) {
         mongoOutput.setText(tr("Cambió la conexión o la colección. Vuelve a cargar el documento."));
         return;
     }
     var before = reviewEditor(original, false, "Documento actual");
     var after = reviewEditor(original, true, "Documento propuesto");
     var panes = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, labeledReview(before, "Documento actual"),
             labeledReview(after, "Documento propuesto"));
     panes.setResizeWeight(.5);
     var content = new JPanel(new BorderLayout(0, 8));
     content.add(new JLabel(target.description()), BorderLayout.NORTH);
     content.add(panes);
     var status = new JLabel(tr("Se reemplazará un documento si coincide con la versión revisada."));
     content.add(status, BorderLayout.SOUTH);
     String apply = tr("Aplicar reemplazo");
     String cancel = tr("Cancelar");
     while (JOptionPane.showOptionDialog(DialogPosition.owner(this), content, tr("Revisar reemplazo del documento"),
             JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, new Object[]{apply, cancel}, cancel) == 0) {
         String edited = after.getText();
         try {
             var editedFields = Json.object(edited);
             if (!Objects.equals(Json.object(original).get("_id"), editedFields.get("_id"))) {
                 status.setText(tr("Conserva el valor y el tipo BSON de _id."));
                 continue;
             }
         } catch (IllegalArgumentException invalid) {
             status.setText(tr("El documento propuesto debe ser un objeto JSON extendido válido."));
             continue;
         }
         if (original.equals(edited)) return;
         runMongo(source, false, target, (client, cancelled) -> client.replaceReviewed(target.database(), target.collection(),
                 original, edited), replaced -> {
             mongoPlanSummary.setVisible(false);
             mongoOutput.setText(replaced ? tr("Documento guardado en %s", target.description()) + "\n\n" + edited
                     : tr("El documento cambió o ya no existe. Vuelve a cargarlo antes de guardar."));
             mongoOutput.setCaretPosition(0);
         });
         return;
     }
 }

 private static JTextArea reviewEditor(String json, boolean editable, String name) {
     var editor = new JTextArea(json, 14, 30);
     editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
     editor.setEditable(editable);
     editor.setCaretPosition(0);
     editor.getAccessibleContext().setAccessibleName(tr(name));
     return editor;
 }

 private static JPanel labeledReview(JTextArea editor, String title) {
     JPanel panel = new JPanel(new BorderLayout(0, 4));
     JLabel label = new JLabel(tr(title));
     label.setLabelFor(editor);
     panel.add(label, BorderLayout.NORTH);
     panel.add(new JScrollPane(editor));
     return panel;
 }

 private MongoTarget mongoTarget() {
     return new MongoTarget(mongoHost.getText().trim(), (Integer) mongoPort.getValue(), mongoUser.getText().trim(),
             mongoAuth.getText().trim(), mongoTls.isSelected(), mongoDrivers.getText().trim(),
             mongoDatabase.getText().trim(), mongoCollection.getText().trim(), mongoAuthority.context());
 }

 private void mongo(JButton source, String action) {
     if (worker != null) return;
     MongoTarget target = mongoTarget();
     String filter = mongoFilter.getText();
     String projection = mongoProjection.getText();
     String sort = mongoSort.getText();
     String pipeline = mongoPipeline.getText();
     int limit = (Integer) mongoLimit.getValue();
     String database = target.database(), collection = target.collection();
     runMongo(source, true, target, (client, cancelled) -> switch (action) {
         case "databases" -> MongoReadResult.documents(client.databases(500, cancelled));
         case "collections" -> MongoReadResult.documents(client.collections(database, 5000, cancelled));
         case "indexes" -> MongoReadResult.documents(client.indexes(database, collection, limit, cancelled));
         case "aggregate" -> MongoReadResult.documents(client.aggregate(database, collection, pipeline, limit, cancelled));
         case "explain", "explainMetrics" -> MongoReadResult.plan(client.explainFind(database, collection,
                 filter, projection, sort, 0, limit, "explainMetrics".equals(action), cancelled));
         default -> MongoReadResult.documents(client.find(database, collection, filter, projection, sort, 0, limit, cancelled));
     }, value -> {
         if (!target.equals(mongoTarget())) return;
         mongoOutput.setText(value.text());
         mongoOutput.setCaretPosition(0);
         mongoPlanSummary.setText(value.summary());
         mongoPlanSummary.setToolTipText(value.summary());
         mongoPlanSummary.setVisible(!value.summary().isBlank());
     });
 }

 private <T> void runMongo(JButton source, boolean cancellable, MongoTarget target, MongoAction<T> task, Consumer<T> done) {
     if (worker != null) return;
     MongoRead read = cancellable ? new MongoRead() : null;
     activeRead = read;
     char[] password = mongoPassword.getPassword();
     run(source, read, () -> {
         try {
             if (read != null) read.begin();
             if (target.drivers().isBlank()) throw new IllegalArgumentException("Selecciona la carpeta del controlador MongoDB.");
             String uri = MongoNativeClient.buildUri(target.host(), target.port(), target.user(), password, target.auth(), target.tls());
             try (var client = new MongoNativeClient(Path.of(target.drivers()), uri, target.authority())) {
                 if (read != null) read.connected(client);
                 return task.execute(client, read == null ? () -> false : read::cancelled);
             }
         } finally {
             if (read != null) read.finish();
             Arrays.fill(password, '\0');
         }
     }, done);
 }

 private record MongoTarget(String host, int port, String user, String auth, boolean tls, String drivers,
                            String database, String collection, SSLContext authority) {
     String description() { return host + ":" + port + " · " + database + "." + collection + " · " + user + (tls ? " · TLS" : ""); }
 }

 @FunctionalInterface private interface MongoAction<T> {
     T execute(MongoNativeClient client, BooleanSupplier cancelled) throws Exception;
 }

 private void cancelMongoRead() {
     MongoRead read = activeRead;
     if (read == null || read.cancelled()) return;
     mongoCancel.setEnabled(false);
     mongoOutput.setText(tr("Cancelando lectura de MongoDB…"));
     read.cancel();
 }

 @Override public void removeNotify() {
     cancelMongoRead();
     super.removeNotify();
 }

 private static final class MongoRead {
     private volatile boolean cancelled;
     private Thread thread;
     private MongoNativeClient client;

     boolean cancelled() { return cancelled; }

     synchronized void begin() throws InterruptedException {
         if (cancelled) throw new InterruptedException();
         thread = Thread.currentThread();
     }

     synchronized void connected(MongoNativeClient current) throws InterruptedException {
         if (cancelled) throw new InterruptedException();
         client = current;
     }

     synchronized void finish() {
         thread = null;
         client = null;
         if (cancelled) Thread.interrupted();
     }

     void cancel() {
         MongoNativeClient connection;
         synchronized (this) {
             cancelled = true;
             connection = client;
             if (thread != null) thread.interrupt();
         }
         if (connection != null) {
             var closer = new Thread(connection::close, "adisdb-mongo-read-close");
             closer.setDaemon(true);
             closer.start();
         }
     }
 }

 private record MongoReadResult(String text, String summary) {
     static MongoReadResult documents(List<String> documents) {
         return new MongoReadResult(String.join("\n", documents), "");
     }
     static MongoReadResult plan(MongoNativeClient.Explanation plan) {
         var summary = new StringJoiner(" · ");
         if (!plan.stages().isEmpty()) summary.add(tr("Operadores: %s", String.join(", ", plan.stages())));
         if (plan.returned() != null) summary.add(tr("Devueltos: %s", plan.returned()));
         if (plan.documentsExamined() != null) summary.add(tr("Documentos examinados: %s", plan.documentsExamined()));
         if (plan.keysExamined() != null) summary.add(tr("Claves examinadas: %s", plan.keysExamined()));
         return new MongoReadResult(plan.json(), summary.toString());
     }
 }
 private <T> void run(JButton source, MongoRead read, Callable<T> task, Consumer<T> result) {
     if (worker != null) return;
     mongoCancel.setEnabled(read != null);
     source.setEnabled(false);
     worker = new SwingWorker<T, Void>() {
         @Override protected T doInBackground() throws Exception { return task.call(); }
         @Override protected void done() {
             worker = null;
             activeRead = null;
             source.setEnabled(true);
             mongoCancel.setEnabled(false);
             if (read != null && read.cancelled()) {
                 mongoPlanSummary.setVisible(false);
                 mongoOutput.setText(tr("Lectura cancelada."));
                 return;
             }
             try {
                 result.accept(get());
             } catch (Exception error) {
                 JOptionPane.showMessageDialog(DialogPosition.owner(NativeDataExplorerPanel.this), message(error),
                         tr("Explorador NoSQL"), JOptionPane.ERROR_MESSAGE);
             }
         }
     };
     worker.execute();
 }

 private static String message(Throwable error) {
     while (error.getCause() != null) error = error.getCause();
     return Objects.toString(error.getMessage(), error.getClass().getSimpleName());
 }
}
