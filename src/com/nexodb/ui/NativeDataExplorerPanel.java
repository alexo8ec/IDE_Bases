package com.nexodb.ui;

import com.nexodb.db.*;import javax.swing.*;import javax.swing.border.EmptyBorder;import javax.swing.table.DefaultTableModel;import java.awt.*;import java.nio.file.Path;import java.util.*;import static com.nexodb.util.I18n.tr;

/** Dedicated native Redis and MongoDB browser; credentials live only in this panel. */
final class NativeDataExplorerPanel extends JPanel {
 private final JTextField redisHost=new JTextField("localhost",18),redisUser=new JTextField(12);private final JSpinner redisPort=new JSpinner(new SpinnerNumberModel(6379,1,65535,1)),redisLimit=new JSpinner(new SpinnerNumberModel(200,1,5000,50));private final JPasswordField redisPassword=new JPasswordField(14);private final JCheckBox redisTls=new JCheckBox("TLS");private final DefaultTableModel redisModel=model(new Object[]{tr("Clave"),tr("Tipo"),"TTL",tr("Vista previa")});
 private final JTextField mongoHost=new JTextField("localhost",18),mongoUser=new JTextField(12),mongoAuth=new JTextField("admin",9),mongoDatabase=new JTextField(12),mongoCollection=new JTextField(12),mongoDrivers=new JTextField(28),mongoFilter=new JTextField("{}",14),mongoProjection=new JTextField("{}",10),mongoSort=new JTextField("{}",10),mongoPipeline=new JTextField("[]",24);private final JSpinner mongoPort=new JSpinner(new SpinnerNumberModel(27017,1,65535,1)),mongoLimit=new JSpinner(new SpinnerNumberModel(100,1,1000,25));private final JPasswordField mongoPassword=new JPasswordField(14);private final JCheckBox mongoTls=new JCheckBox("TLS");private final JTextArea mongoOutput=new JTextArea();private SwingWorker<?,Void> worker;
 private final boolean mongoReadOnly;
 private final JTabbedPane mongoModes = new JTabbedPane();
 private final JLabel mongoPlanSummary = new JLabel();
 NativeDataExplorerPanel(){this(null);}
 NativeDataExplorerPanel(com.nexodb.model.ConnectionProfile profile){super(new BorderLayout());mongoReadOnly=profile!=null&&profile.readOnly();setBorder(new EmptyBorder(8,8,8,8));JTabbedPane tabs=new JTabbedPane();tabs.addTab("Redis",redis());tabs.addTab("MongoDB",mongo());add(tabs);if(profile!=null){mongoHost.setText(profile.host());if(profile.port()>0)mongoPort.setValue(profile.port());mongoUser.setText(profile.username());mongoDatabase.setText(profile.database());tabs.setSelectedIndex(1);}}
 private JPanel redis(){JPanel panel=new JPanel(new BorderLayout(5,5));JToolBar bar=new JToolBar();bar.setFloatable(false);bar.add(new JLabel("Host: "));bar.add(redisHost);bar.add(new JLabel(" Puerto: "));bar.add(redisPort);bar.add(new JLabel(" Usuario: "));bar.add(redisUser);bar.add(new JLabel(" Clave: "));bar.add(redisPassword);bar.add(redisTls);bar.add(new JLabel(" Máx.: "));bar.add(redisLimit);JButton load=new JButton(tr("Conectar y explorar"));bar.add(load);JTable table=new JTable(redisModel);table.setAutoCreateRowSorter(true);table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);table.getColumnModel().getColumn(0).setPreferredWidth(300);table.getColumnModel().getColumn(3).setPreferredWidth(500);load.addActionListener(e->run(load,()->{try(RedisNativeClient client=new RedisNativeClient(redisHost.getText().trim(),(Integer)redisPort.getValue(),redisTls.isSelected(),redisUser.getText().trim(),redisPassword.getPassword())){if(!"PONG".equalsIgnoreCase(client.ping()))throw new IllegalStateException("Redis no respondió PONG.");return client.scan((Integer)redisLimit.getValue());}},value->{redisModel.setRowCount(0);for(var key:(java.util.List<RedisNativeClient.Key>)value)redisModel.addRow(new Object[]{key.name(),key.type(),key.ttl(),key.preview()});}));panel.add(bar,BorderLayout.NORTH);panel.add(new JScrollPane(table));return panel;}
 private JPanel mongo() {
     JPanel panel = new JPanel(new BorderLayout(5, 5));
     JPanel form = new JPanel(new GridLayout(0, 1, 3, 3));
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
     var reads = new JPanel(new com.nexodb.reporting.ui.WrapLayout());
     for (JButton button : java.util.List.of(listDb, listCollections, find, indexes, explain)) reads.add(button);
     reads.add(metrics);
     JToolBar fourth = mongoToolbar();
     fourth.add(new JLabel("Filtro MQL: ")); fourth.add(mongoFilter);
     fourth.add(new JLabel("Proyección: ")); fourth.add(mongoProjection);
     fourth.add(new JLabel("Orden: ")); fourth.add(mongoSort);
     JToolBar fifth = mongoToolbar();
     fifth.add(new JLabel("Pipeline: ")); fifth.add(mongoPipeline);
     JButton aggregate = new JButton(tr("Agregación"));
     fifth.add(aggregate);
     JToolBar changes = mongoToolbar();
     JButton empty = UiLanguage.button("Vaciar colección…"), drop = UiLanguage.button("Eliminar colección…");
     for (JButton button : java.util.List.of(empty, drop)) {
         button.setIcon(IconFactory.of(IconFactory.Kind.DELETE, 16));
         button.setEnabled(!mongoReadOnly);
         if (mongoReadOnly) UiLanguage.tooltip(button, UiLanguage.key("La conexión es de solo lectura."));
         changes.add(button);
     }
     var connectionFields = new JPanel(new GridLayout(0, 1, 3, 3));
     for (JComponent row : java.util.List.of(first, identity, third)) connectionFields.add(row);
     var settings = new JPanel(new BorderLayout(0, 8));
     settings.setBorder(new EmptyBorder(8, 8, 8, 8));
     settings.add(connectionFields, BorderLayout.NORTH);
     for (JComponent row : java.util.List.of(second, fourth, reads, fifth, changes)) form.add(row);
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
     query.add(form, BorderLayout.NORTH);
     var result = new JPanel(new BorderLayout(0, 6));
     mongoPlanSummary.setVisible(false);
     result.add(mongoPlanSummary, BorderLayout.NORTH);
     result.add(new JScrollPane(mongoOutput), BorderLayout.CENTER);
     query.add(result, BorderLayout.CENTER);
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
     String host = mongoHost.getText().trim();
     int port = (Integer)mongoPort.getValue();
     String database = mongoDatabase.getText();
     String collection = mongoCollection.getText();
     String driverFolder = mongoDrivers.getText().trim();
     if (host.isBlank() || database.isBlank() || collection.isBlank() || driverFolder.isBlank()) {
         JOptionPane.showMessageDialog(DialogPosition.owner(this),
                 tr("Indica el servidor, la base, la colección y la carpeta del controlador MongoDB."), tr(title), JOptionPane.WARNING_MESSAGE);
         return;
     }
     String username = mongoUser.getText();
     String authDatabase = mongoAuth.getText();
     boolean tls = mongoTls.isSelected();
     String effect = drop ? tr("Se eliminarán la colección, todos sus documentos y sus índices.")
             : tr("Se borrarán todos los documentos. Se conservarán la colección y sus índices.");
     String detail = host + ":" + port + "\n" + tr("Base de datos") + " · " + database
             + "\n" + tr("Colección") + " · " + collection + "\n\n" + effect
             + "\n" + tr("La operación se confirma de inmediato. ¿Continuar?");
     if (!Confirmations.ask(this, title, detail)) return;
     char[] password = mongoPassword.getPassword();
     mongoPlanSummary.setVisible(false);
     mongoOutput.setText(drop ? tr("Eliminando colección…") : tr("Vaciando colección…"));
     run(source, () -> {
         try {
             String uri = MongoNativeClient.buildUri(host, port, username, password, authDatabase, tls);
             try (MongoNativeClient client = new MongoNativeClient(Path.of(driverFolder), uri)) {
                 if (drop) {
                     client.dropCollection(database, collection);
                     return tr("Colección eliminada.");
                 }
                 return tr("Documentos eliminados: %d", client.emptyCollection(database, collection));
             }
         } finally {
             Arrays.fill(password, '\0');
         }
     }, mongoOutput::setText);
 }
 private void mongo(JButton source, String action) {
     if (worker != null) return;
     String host = mongoHost.getText();
     int port = (Integer) mongoPort.getValue();
     String user = mongoUser.getText();
     String auth = mongoAuth.getText();
     boolean tls = mongoTls.isSelected();
     String drivers = mongoDrivers.getText().trim();
     String database = mongoDatabase.getText();
     String collection = mongoCollection.getText();
     String filter = mongoFilter.getText();
     String projection = mongoProjection.getText();
     String sort = mongoSort.getText();
     String pipeline = mongoPipeline.getText();
     int limit = (Integer) mongoLimit.getValue();
     char[] password = mongoPassword.getPassword();
     run(source, () -> {
         try {
             String uri = MongoNativeClient.buildUri(host, port, user, password, auth, tls);
             try (var client = new MongoNativeClient(Path.of(drivers), uri)) {
                 return switch (action) {
                     case "databases" -> MongoReadResult.documents(client.databases());
                     case "collections" -> MongoReadResult.documents(client.collections(database));
                     case "indexes" -> MongoReadResult.documents(client.indexes(database, collection, limit, () -> false));
                     case "aggregate" -> MongoReadResult.documents(client.aggregate(database, collection, pipeline, limit, () -> false));
                     case "explain", "explainMetrics" -> MongoReadResult.plan(client.explainFind(database, collection,
                             filter, projection, sort, 0, limit, "explainMetrics".equals(action), () -> false));
                     default -> MongoReadResult.documents(client.find(database, collection, filter, projection, sort, 0, limit, () -> false));
                 };
             }
         } finally {
             Arrays.fill(password, '\0');
         }
     }, value -> {
         mongoOutput.setText(value.text());
         mongoOutput.setCaretPosition(0);
         mongoPlanSummary.setText(value.summary());
         mongoPlanSummary.setToolTipText(value.summary());
         mongoPlanSummary.setVisible(!value.summary().isBlank());
     });
 }
 private record MongoReadResult(String text, String summary) {
     static MongoReadResult documents(java.util.List<String> documents) {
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
 private <T> void run(JButton button,java.util.concurrent.Callable<T> task,java.util.function.Consumer<T> done){if(worker!=null)return;button.setEnabled(false);worker=new SwingWorker<T,Void>(){protected T doInBackground()throws Exception{return task.call();}protected void done(){try{done.accept(get());}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(NativeDataExplorerPanel.this),message(error),tr("Explorador NoSQL"),JOptionPane.ERROR_MESSAGE);}finally{button.setEnabled(true);worker=null;}}};worker.execute();}
 private static DefaultTableModel model(Object[] columns){return new DefaultTableModel(columns,0){public boolean isCellEditable(int r,int c){return false;}};}private static String message(Throwable error){while(error.getCause()!=null)error=error.getCause();return Objects.toString(error.getMessage(),error.getClass().getSimpleName());}
}
