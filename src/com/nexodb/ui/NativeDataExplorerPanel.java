package com.nexodb.ui;

import com.nexodb.db.*;import javax.swing.*;import javax.swing.border.EmptyBorder;import javax.swing.table.DefaultTableModel;import java.awt.*;import java.nio.file.Path;import java.util.*;import static com.nexodb.util.I18n.tr;

/** Dedicated native Redis and MongoDB browser; credentials live only in this panel. */
final class NativeDataExplorerPanel extends JPanel {
 private final JTextField redisHost=new JTextField("localhost",18),redisUser=new JTextField(12);private final JSpinner redisPort=new JSpinner(new SpinnerNumberModel(6379,1,65535,1)),redisLimit=new JSpinner(new SpinnerNumberModel(200,1,5000,50));private final JPasswordField redisPassword=new JPasswordField(14);private final JCheckBox redisTls=new JCheckBox("TLS");private final DefaultTableModel redisModel=model(new Object[]{tr("Clave"),tr("Tipo"),"TTL",tr("Vista previa")});
 private final JTextField mongoHost=new JTextField("localhost",18),mongoUser=new JTextField(12),mongoAuth=new JTextField("admin",9),mongoDatabase=new JTextField(12),mongoCollection=new JTextField(12),mongoDrivers=new JTextField(28),mongoFilter=new JTextField("{}",18),mongoProjection=new JTextField("{}",15),mongoSort=new JTextField("{}",15),mongoPipeline=new JTextField("[]",24);private final JSpinner mongoPort=new JSpinner(new SpinnerNumberModel(27017,1,65535,1)),mongoLimit=new JSpinner(new SpinnerNumberModel(100,1,1000,25));private final JPasswordField mongoPassword=new JPasswordField(14);private final JCheckBox mongoTls=new JCheckBox("TLS");private final JTextArea mongoOutput=new JTextArea();private SwingWorker<?,Void> worker;
 private final boolean mongoReadOnly;
 NativeDataExplorerPanel(){this(null);}
 NativeDataExplorerPanel(com.nexodb.model.ConnectionProfile profile){super(new BorderLayout());mongoReadOnly=profile!=null&&profile.readOnly();setBorder(new EmptyBorder(8,8,8,8));JTabbedPane tabs=new JTabbedPane();tabs.addTab("Redis",redis());tabs.addTab("MongoDB",mongo());add(tabs);if(profile!=null){mongoHost.setText(profile.host());if(profile.port()>0)mongoPort.setValue(profile.port());mongoUser.setText(profile.username());mongoDatabase.setText(profile.database());tabs.setSelectedIndex(1);}}
 private JPanel redis(){JPanel panel=new JPanel(new BorderLayout(5,5));JToolBar bar=new JToolBar();bar.setFloatable(false);bar.add(new JLabel("Host: "));bar.add(redisHost);bar.add(new JLabel(" Puerto: "));bar.add(redisPort);bar.add(new JLabel(" Usuario: "));bar.add(redisUser);bar.add(new JLabel(" Clave: "));bar.add(redisPassword);bar.add(redisTls);bar.add(new JLabel(" Máx.: "));bar.add(redisLimit);JButton load=new JButton(tr("Conectar y explorar"));bar.add(load);JTable table=new JTable(redisModel);table.setAutoCreateRowSorter(true);table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);table.getColumnModel().getColumn(0).setPreferredWidth(300);table.getColumnModel().getColumn(3).setPreferredWidth(500);load.addActionListener(e->run(load,()->{try(RedisNativeClient client=new RedisNativeClient(redisHost.getText().trim(),(Integer)redisPort.getValue(),redisTls.isSelected(),redisUser.getText().trim(),redisPassword.getPassword())){if(!"PONG".equalsIgnoreCase(client.ping()))throw new IllegalStateException("Redis no respondió PONG.");return client.scan((Integer)redisLimit.getValue());}},value->{redisModel.setRowCount(0);for(var key:(java.util.List<RedisNativeClient.Key>)value)redisModel.addRow(new Object[]{key.name(),key.type(),key.ttl(),key.preview()});}));panel.add(bar,BorderLayout.NORTH);panel.add(new JScrollPane(table));return panel;}
 private JPanel mongo() {
     JPanel panel = new JPanel(new BorderLayout(5, 5));
     JPanel form = new JPanel(new GridLayout(0, 1, 3, 3));
     JToolBar first = mongoToolbar();
     first.add(new JLabel("Host: ")); first.add(mongoHost);
     first.add(new JLabel(" Puerto: ")); first.add(mongoPort);
     first.add(new JLabel(" Usuario: ")); first.add(mongoUser);
     first.add(new JLabel(" Clave: ")); first.add(mongoPassword);
     first.add(mongoTls);
     JToolBar second = mongoToolbar();
     second.add(new JLabel("Auth DB: ")); second.add(mongoAuth);
     second.add(new JLabel(" Base: ")); second.add(mongoDatabase);
     second.add(new JLabel(" Colección: ")); second.add(mongoCollection);
     second.add(new JLabel(" Máx.: ")); second.add(mongoLimit);
     JToolBar third = mongoToolbar();
     third.add(new JLabel(tr("Carpeta del controlador oficial: "))); third.add(mongoDrivers);
     JButton browse = new JButton(IconFactory.of(IconFactory.Kind.FOLDER, 16));
     UiLanguage.tooltip(browse, UiLanguage.key("Seleccionar carpeta"));
     third.add(browse);
     JButton listDb = new JButton(tr("Bases")), listCollections = new JButton(tr("Colecciones"));
     JButton find = new JButton(tr("Documentos")), indexes = new JButton(tr("Índices"));
     for (JButton button : java.util.List.of(listDb, listCollections, find, indexes)) third.add(button);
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
     for (JToolBar toolbar : java.util.List.of(first, second, third, fourth, fifth, changes)) form.add(toolbar);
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
     aggregate.addActionListener(e -> mongo(aggregate, "aggregate"));
     empty.addActionListener(e -> changeMongoCollection(empty, false));
     drop.addActionListener(e -> changeMongoCollection(drop, true));
     mongoOutput.setEditable(false);
     mongoOutput.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
     panel.add(form, BorderLayout.NORTH);
     panel.add(new JScrollPane(mongoOutput));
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
 private void mongo(JButton source,String action){run(source,()->{char[] pass=mongoPassword.getPassword();try{String uri=MongoNativeClient.buildUri(mongoHost.getText(),(Integer)mongoPort.getValue(),mongoUser.getText(),pass,mongoAuth.getText(),mongoTls.isSelected());try(MongoNativeClient client=new MongoNativeClient(Path.of(mongoDrivers.getText()),uri)){String database=required(mongoDatabase,"base"),collection=required(mongoCollection,"colección");return switch(action){case "databases"->client.databases();case "collections"->client.collections(database);case "indexes"->client.indexes(database,collection,(Integer)mongoLimit.getValue(),()->false);case "aggregate"->client.aggregate(database,collection,mongoPipeline.getText(),(Integer)mongoLimit.getValue(),()->false);default->client.find(database,collection,mongoFilter.getText(),mongoProjection.getText(),mongoSort.getText(),0,(Integer)mongoLimit.getValue(),()->false);};}}finally{Arrays.fill(pass,'\0');}},value->mongoOutput.setText(String.join("\n",(java.util.List<String>)value)));}
 private <T> void run(JButton button,java.util.concurrent.Callable<T> task,java.util.function.Consumer<T> done){if(worker!=null)return;button.setEnabled(false);worker=new SwingWorker<T,Void>(){protected T doInBackground()throws Exception{return task.call();}protected void done(){try{done.accept(get());}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(NativeDataExplorerPanel.this),message(error),tr("Explorador NoSQL"),JOptionPane.ERROR_MESSAGE);}finally{button.setEnabled(true);worker=null;}}};worker.execute();}
 private static DefaultTableModel model(Object[] columns){return new DefaultTableModel(columns,0){public boolean isCellEditable(int r,int c){return false;}};}private static String required(JTextField field,String label){String value=field.getText().trim();if(value.isBlank())throw new IllegalArgumentException("Indica "+label+".");return value;}private static String message(Throwable error){while(error.getCause()!=null)error=error.getCause();return Objects.toString(error.getMessage(),error.getClass().getSimpleName());}
}
