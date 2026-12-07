package com.nexodb.ui;

import com.nexodb.db.*;
import com.nexodb.util.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.*;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Live server-side sessions and blockers. SQL text stays hidden unless explicitly enabled. */
final class ServerMonitorPanel extends JPanel {
    private record MonitorRead(ServerActivity.Snapshot activity, ServerHealth.Replication replication,
                               ServerActivity.ControlScope scope) {}
    private final JdbcSession origin;
    private final DefaultTableModel model=new DefaultTableModel(new Object[]{tr("Sesión"),tr("Usuario"),tr("Base"),tr("Estado"),tr("Duración"),tr("Bloqueada por"),tr("Objeto / espera"),tr("Transacción"),tr("SQL")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final JTable table=new JTable(model);private final JLabel status=new JLabel(" ");
    private final DefaultTableModel deadlockModel=new DefaultTableModel(new Object[]{tr("Tipo"),tr("Sesiones implicadas"),tr("Recomendación")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final DefaultTableModel replicationModel=new DefaultTableModel(new Object[]{tr("Rol"),tr("Estado"),tr("Origen / destino"),tr("Retraso (s)"),tr("Recibido"),tr("Aplicado")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final DefaultTableModel historyModel=new DefaultTableModel(new Object[]{tr("Fecha y hora"),tr("Sesiones"),tr("Activas"),tr("Inactivas"),tr("Bloqueadas"),tr("Transacciones"),tr("Deadlocks"),tr("Réplicas"),tr("Retraso máx."),tr("Replicación")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final JTable deadlockTable=new JTable(deadlockModel),replicationTable=new JTable(replicationModel),historyTable=new JTable(historyModel);private final JLabel replicationNotice=new JLabel(" ");private final ServerMonitorHistory history=ServerMonitorHistory.configured();
    private final QueryProfiler profiler=new QueryProfiler();private final DefaultTableModel profilerModel=new DefaultTableModel(new Object[]{tr("Huella SQL (sin valores)"),tr("Muestras"),tr("Tiempo acumulado"),tr("Promedio"),tr("Máximo"),tr("Bloqueos")},0){public boolean isCellEditable(int r,int c){return false;}};private final JTable profilerTable=new JTable(profilerModel);private final JButton clearProfiler=UiLanguage.button("Limpiar perfil");
    private final JTextField search=new JTextField(14);private final JComboBox<String> view=new JComboBox<>(new String[]{"Todas","Activas","Inactivas","Bloqueadas","Lentas"});private final JSpinner slowSeconds=new JSpinner(new SpinnerNumberModel(30,1,86_400,5));private final JTextArea details=new JTextArea(5,40);
    private final JCheckBox showSql=UiLanguage.text(new JCheckBox(),UiLanguage.key("Mostrar texto SQL")),automatic=UiLanguage.text(new JCheckBox(),UiLanguage.key("Actualización automática"));
    private final JSpinner interval=new JSpinner(new SpinnerNumberModel(5,2,300,1)),limit=new JSpinner(new SpinnerNumberModel(500,10,5000,10));
    private final JButton refresh=UiLanguage.button("Actualizar"),cancel=UiLanguage.button("Cancelar consulta"),terminate=UiLanguage.button("Cerrar sesión"),clearHistory=UiLanguage.button("Limpiar historial");
    private final javax.swing.Timer timer=new javax.swing.Timer(5_000,e->refresh());private SwingWorker<MonitorRead,Void> worker;private BackgroundOperations.Operation operation;private volatile JdbcSession.ReadLease monitorLease;private List<ServerActivity.Session> rows=List.of(),visibleRows=List.of();private ServerHealth.Replication replication=new ServerHealth.Replication(List.of(),"");private boolean disposed;
    private ServerActivity.ControlScope controlScope;
    private boolean controlling;
    ServerMonitorPanel(JdbcSession origin){
        super(new BorderLayout(6,6));this.origin=origin;setName("server-monitor");setBorder(new EmptyBorder(8,8,8,8));
        JPanel north=new JPanel(new BorderLayout());JToolBar bar=new JToolBar();bar.setFloatable(false);refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH,16));bar.add(refresh);bar.add(cancel);bar.add(terminate);bar.addSeparator();bar.add(showSql);bar.addSeparator();bar.add(automatic);bar.add(new JLabel(tr("Cada (s): ")));bar.add(interval);bar.addSeparator();bar.add(new JLabel(tr("Máx. sesiones: ")));bar.add(limit);north.add(bar);JToolBar filters=new JToolBar();filters.setFloatable(false);filters.add(new JLabel(tr("Buscar: ")));UiLanguage.placeholder(search,"Usuario, base, sesión, estado u objeto");search.setMaximumSize(new Dimension(230,28));filters.add(search);filters.addSeparator();filters.add(new JLabel(tr("Mostrar: ")));filters.add(view);filters.addSeparator();filters.add(new JLabel(tr("Lenta desde (s): ")));filters.add(slowSeconds);north.add(filters,BorderLayout.SOUTH);add(north,BorderLayout.NORTH);
        table.setName("server-activity-table");table.setAutoCreateRowSorter(true);table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);table.setRowHeight(25);table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);for(int i=0;i<table.getColumnCount();i++)table.getColumnModel().getColumn(i).setPreferredWidth(i==8?380:i==6||i==7?180:120);details.setName("server-session-detail");details.setEditable(false);details.setLineWrap(true);details.setWrapStyleWord(true);details.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));details.setBorder(new EmptyBorder(8,8,8,8));JSplitPane split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(table),new JScrollPane(details));split.setResizeWeight(.82);split.setDividerLocation(430);
        JTabbedPane tabs=new JTabbedPane();tabs.addTab(tr("Sesiones"),split);deadlockTable.setName("server-deadlock-table");deadlockTable.setAutoCreateRowSorter(true);deadlockTable.setFillsViewportHeight(true);tabs.addTab(tr("Bloqueos y deadlocks"),new JScrollPane(deadlockTable));replicationTable.setName("server-replication-table");replicationTable.setAutoCreateRowSorter(true);replicationTable.setFillsViewportHeight(true);JPanel replicationPanel=new JPanel(new BorderLayout(4,4));replicationNotice.setBorder(new EmptyBorder(5,5,5,5));replicationPanel.add(replicationNotice,BorderLayout.NORTH);replicationPanel.add(new JScrollPane(replicationTable));tabs.addTab(tr("Replicación"),replicationPanel);profilerTable.setAutoCreateRowSorter(true);profilerTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);profilerTable.getColumnModel().getColumn(0).setPreferredWidth(620);JPanel profilerPanel=new JPanel(new BorderLayout(4,4));JToolBar profilerBar=new JToolBar();profilerBar.setFloatable(false);profilerBar.add(new JLabel(tr("Acumula huellas anónimas mientras actualizas el monitor; no conserva SQL ni valores literales.  ")));profilerBar.add(Box.createHorizontalGlue());profilerBar.add(clearProfiler);profilerPanel.add(profilerBar,BorderLayout.NORTH);profilerPanel.add(new JScrollPane(profilerTable));tabs.addTab(tr("Perfilador"),profilerPanel);historyTable.setName("server-history-table");historyTable.setAutoCreateRowSorter(true);historyTable.setFillsViewportHeight(true);JPanel historyPanel=new JPanel(new BorderLayout(4,4));JToolBar historyBar=new JToolBar();historyBar.setFloatable(false);historyBar.add(new JLabel(tr("Resumen local de los últimos 7 días; no guarda SQL, usuarios ni datos.  ")));historyBar.add(Box.createHorizontalGlue());historyBar.add(clearHistory);historyPanel.add(historyBar,BorderLayout.NORTH);historyPanel.add(new JScrollPane(historyTable));tabs.addTab(tr("Historial"),historyPanel);add(tabs);
        status.setBorder(new EmptyBorder(4,4,2,4));add(status,BorderLayout.SOUTH);refresh.addActionListener(e->refresh());showSql.addActionListener(e->render());automatic.addActionListener(e->{if(automatic.isSelected())timer.restart();else timer.stop();});interval.addChangeListener(e->{timer.setDelay((Integer)interval.getValue()*1000);if(timer.isRunning())timer.restart();});table.getSelectionModel().addListSelectionListener(e->{actions();showDetails();});cancel.addActionListener(e->control(false));terminate.addActionListener(e->control(true));clearProfiler.addActionListener(e->{profiler.clear();renderProfiler();});clearHistory.addActionListener(e->{if(Confirmations.ask(this,tr("Limpiar historial"),tr("Se eliminarán solamente los resúmenes locales de este perfil. ¿Continuar?"))){history.clear(origin.profile().name());renderHistory();}});view.addActionListener(e->render());slowSeconds.addChangeListener(e->render());search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){private void changed(){render();}public void insertUpdate(javax.swing.event.DocumentEvent e){changed();}public void removeUpdate(javax.swing.event.DocumentEvent e){changed();}public void changedUpdate(javax.swing.event.DocumentEvent e){changed();}});actions();renderHistory();
        if(!ServerActivity.supported(origin.profile().type())){status.setText(tr("El monitor no está disponible para este motor."));refresh.setEnabled(false);automatic.setEnabled(false);}else refresh();
    }
    JdbcSession origin(){return origin;}
    void disposePanel(){disposed=true;timer.stop();if(operation!=null)operation.requestCancel();else if(worker!=null)worker.cancel(true);}
    private void refresh(){
        if(disposed||controlling||worker!=null||!origin.isOpen())return;int maximum=(Integer)limit.getValue();BackgroundOperations.Operation active=BackgroundOperations.create(BackgroundOperations.Kind.RELOAD,tr("Monitor del servidor"),origin.profile().name(),()->{SwingWorker<?,?> current=worker;if(current!=null)current.cancel(true);JdbcSession.ReadLease lease=monitorLease;if(lease!=null)try{lease.session().cancel();}catch(Exception ignored){}},this::refresh);operation=active;controlScope=null;refresh.setEnabled(false);status.setText(tr("Leyendo sesiones y bloqueos…"));
        worker=new SwingWorker<>(){protected MonitorRead doInBackground()throws Exception{active.awaitTurn();ServerActivity.ControlScope scope=ServerActivity.controlScope(origin);try(JdbcSession.ReadLease lease=origin.borrowReadOnly(10_000)){monitorLease=lease;ServerActivity.Snapshot activity=ServerActivity.read(lease.session(),maximum);ServerHealth.Replication health=isCancelled()?new ServerHealth.Replication(List.of(),tr("Lectura cancelada")):ServerHealth.readReplication(lease.session());return new MonitorRead(activity,health,scope);}finally{monitorLease=null;}}
            protected void done(){try{if(isCancelled()){active.cancelled(tr("Monitor cancelado"));return;}MonitorRead read=get();ServerActivity.Snapshot snapshot=read.activity();replication=read.replication();controlScope=read.scope();active.complete(snapshot.sessions().size()+tr(" sesiones"));rows=snapshot.sessions();render();List<ServerHealth.Deadlock> deadlocks=ServerHealth.deadlocks(rows);renderHealth(deadlocks);recordHistory(deadlocks);renderHistory();long blocked=rows.stream().filter(row->!row.blockedBy().isBlank()).count(),prolonged=rows.stream().filter(row->!row.blockedBy().isBlank()&&row.seconds()>=30).count(),transactions=rows.stream().filter(row->!row.transaction().isBlank()).count();boolean saturated=rows.size()>=maximum;status.setForeground(prolonged>0||saturated||!deadlocks.isEmpty()?new Color(190,75,25):UIManager.getColor("Label.foreground"));status.setText(rows.size()+tr(" sesiones · ")+blocked+tr(" bloqueadas · ")+transactions+tr(" transacciones abiertas")+(deadlocks.isEmpty()?"":tr(" · ALERTA: ")+deadlocks.size()+tr(" deadlock(s) detectado(s)"))+(prolonged>0?tr(" · ")+prolonged+tr(" bloqueos prolongados"):"")+(saturated?tr(" · posible saturación o límite alcanzado"):"")+" · "+snapshot.elapsedMillis()+" ms"+(snapshot.notice().isBlank()?"":" · "+snapshot.notice()));}
                catch(Exception failure){Throwable cause=root(failure);active.fail(cause);status.setForeground(new Color(190,75,25));status.setText(tr("No se pudo leer la actividad. La cuenta puede no tener permisos de monitorización: ")+Objects.toString(cause.getMessage(),cause.getClass().getSimpleName()));rows=List.of();render();}finally{if(!rows.isEmpty()){profiler.sample(rows);renderProfiler();}worker=null;operation=null;refresh.setEnabled(!disposed&&origin.isOpen());actions();if(automatic.isSelected()&&!disposed)timer.restart();}}
        };actions();worker.execute();
    }
    private void render(){String needle=search.getText().trim().toLowerCase(Locale.ROOT),mode=Objects.toString(view.getSelectedItem(),"Todas");long threshold=((Number)slowSeconds.getValue()).longValue();visibleRows=rows.stream().filter(row->{String haystack=(row.id()+" "+row.user()+" "+row.database()+" "+row.state()+" "+row.blockedBy()+" "+row.object()+" "+row.transaction()).toLowerCase(Locale.ROOT);if(!needle.isBlank()&&!haystack.contains(needle))return false;return switch(mode){case "Activas"->!row.query().isBlank()||row.state().toLowerCase(Locale.ROOT).contains("active")||row.state().toLowerCase(Locale.ROOT).contains("run");case "Inactivas"->row.query().isBlank()||row.state().toLowerCase(Locale.ROOT).contains("idle")||row.state().toLowerCase(Locale.ROOT).contains("sleep");case "Bloqueadas"->!row.blockedBy().isBlank();case "Lentas"->row.seconds()>=threshold;default->true;};}).toList();model.setRowCount(0);for(ServerActivity.Session row:visibleRows)model.addRow(new Object[]{row.id(),row.user(),row.database(),row.state(),duration(row.seconds()),row.blockedBy(),row.object(),row.transaction(),showSql.isSelected()?row.query():row.query().isBlank()?"":"(oculto)"});actions();showDetails();}
    private void actions() {
        ServerActivity.Session selected = selected();
        var type = origin.profile().type();
        boolean ready = !disposed && !controlling && worker == null && controlScope != null
                && origin.isOpen() && writableOrigin();
        cancel.setEnabled(ready && controlScope.canControl(selected, false));
        terminate.setEnabled(ready && controlScope.canControl(selected, true));
        cancel.setToolTipText(type == com.nexodb.model.DatabaseType.SQLSERVER
                ? tr("El monitor de SQL Server solo puede cerrar la sesión seleccionada.")
                : selected != null && selected.queryKey().isBlank()
                    ? tr("El servidor no expuso un identificador verificable para esta consulta.")
                    : tr("Cancela la consulta activa identificada por el servidor."));
    }

    private boolean writableOrigin() {
        try { return !origin.profile().readOnly() && !origin.getReadOnly(); }
        catch (java.sql.SQLException unavailable) { return false; }
    }
    private ServerActivity.Session selected(){int selected=table.getSelectedRow();if(selected<0)return null;int index=table.convertRowIndexToModel(selected);return index<visibleRows.size()?visibleRows.get(index):null;}
    private void showDetails(){ServerActivity.Session row=selected();if(row==null){details.setText(tr("Selecciona una sesión para ver el diagnóstico. El SQL permanece oculto hasta activar Mostrar texto SQL."));return;}String risk=!row.blockedBy().isBlank()?tr("Bloqueada por la sesión ")+row.blockedBy():row.seconds()>=((Number)slowSeconds.getValue()).longValue()?tr("Consulta o sesión lenta según el umbral configurado."):tr("Sin alerta detectada.");String sql=showSql.isSelected()?row.query():row.query().isBlank()?tr("Sin consulta activa"):tr("SQL oculto por seguridad");details.setText(tr("Sesión: ")+row.id()+"    "+tr("Usuario: ")+row.user()+"    "+tr("Base: ")+row.database()+"\n"+tr("Estado: ")+row.state()+"    "+tr("Duración: ")+duration(row.seconds())+"\n"+tr("Transacción: ")+(row.transaction().isBlank()?tr("No detectada"):row.transaction())+"\n"+tr("Diagnóstico: ")+risk+"\n\n"+sql);details.setCaretPosition(0);}
    private void renderHealth(List<ServerHealth.Deadlock> deadlocks){
        deadlockModel.setRowCount(0);for(ServerHealth.Deadlock cycle:deadlocks)deadlockModel.addRow(new Object[]{tr("Deadlock / ciclo"),String.join(" → ",cycle.sessions())+" → "+cycle.sessions().get(0),tr("Revisa y finaliza la transacción menos crítica; luego reduce el tiempo de sus transacciones.")});
        for(ServerActivity.Session row:rows)if(!row.blockedBy().isBlank())deadlockModel.addRow(new Object[]{row.seconds()>=30?tr("Bloqueo prolongado"):tr("Espera"),row.id()+" ← "+row.blockedBy()+(row.object().isBlank()?"":" · "+row.object()),tr("Revisa primero la sesión bloqueadora ")+row.blockedBy()+"."});
        if(deadlockModel.getRowCount()==0)deadlockModel.addRow(new Object[]{tr("Sin bloqueos"),"—",tr("No se detectaron esperas entre las sesiones visibles.")});
        replicationModel.setRowCount(0);for(ServerHealth.Replica replica:replication.replicas())replicationModel.addRow(new Object[]{replica.role(),replica.state(),replica.source(),replica.lagSeconds(),replica.received(),replica.applied()});replicationNotice.setText(replication.notice().isBlank()?replication.replicas().size()+tr(" réplica(s) visible(s)."):replication.notice());replicationNotice.setForeground(replication.notice().toLowerCase(Locale.ROOT).contains("no puede")?new Color(190,75,25):UIManager.getColor("Label.foreground"));
    }
    private void recordHistory(List<ServerHealth.Deadlock> deadlocks){
        int active=(int)rows.stream().filter(row->isActive(row)).count(),idle=rows.size()-active,blocked=(int)rows.stream().filter(row->!row.blockedBy().isBlank()).count(),transactions=(int)rows.stream().filter(row->!row.transaction().isBlank()).count();long longest=rows.stream().mapToLong(ServerActivity.Session::seconds).max().orElse(0),lag=replication.replicas().stream().mapToLong(ServerHealth.Replica::lagSeconds).max().orElse(0);String replicationState=replication.replicas().isEmpty()?(replication.notice().isBlank()?tr("Sin información"):tr("Informativo")):replication.replicas().stream().anyMatch(item->item.state().toLowerCase(Locale.ROOT).contains("revisar"))?tr("Revisar"):tr("En línea");history.record(new ServerMonitorHistory.Entry(java.time.Instant.now(),origin.profile().name(),rows.size(),active,idle,blocked,transactions,longest,deadlocks.size(),replication.replicas().size(),lag,replicationState));
    }
    private void renderHistory(){
        historyModel.setRowCount(0);java.time.format.DateTimeFormatter format=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneId.systemDefault());List<ServerMonitorHistory.Entry> entries=history.entries(origin.profile().name());for(int i=entries.size()-1;i>=0;i--){ServerMonitorHistory.Entry entry=entries.get(i);historyModel.addRow(new Object[]{format.format(entry.time()),entry.sessions(),entry.active(),entry.idle(),entry.blocked(),entry.transactions(),entry.deadlocks(),entry.replicas(),duration(entry.maximumLagSeconds()),entry.replicationState()});}
    }
    private void renderProfiler(){profilerModel.setRowCount(0);for(QueryProfiler.Metric metric:profiler.metrics())profilerModel.addRow(new Object[]{metric.fingerprint(),metric.samples(),duration(metric.activeSeconds()),duration(metric.averageSeconds()),duration(metric.maximumSeconds()),metric.blockedSamples()});}
    private static boolean isActive(ServerActivity.Session row){String state=row.state().toLowerCase(Locale.ROOT);return !row.query().isBlank()||state.contains("active")||state.contains("run")||state.contains("execut");}
    private void control(boolean close) {
        ServerActivity.Session selected = selected();
        if (controlling || controlScope == null || !controlScope.canControl(selected, close)) return;
        var review = controlScope.review(selected, close);
        String detail = origin.profile().name() + " · " + selected.database() + "\n"
                + tr("Sesión: ") + selected.id() + " · " + selected.user() + "\n\n"
                + tr(close ? "Cerrar esta sesión interrumpe sus consultas y puede revertir su transacción. ¿Continuar?"
                           : "¿Cancelar la consulta activa de esta sesión?");
        controlling = true;
        actions();
        if (!Confirmations.ask(this, close ? "Cerrar sesión" : "Cancelar consulta", detail)) {
            controlling = false;
            actions();
            return;
        }
        refresh.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws java.sql.SQLException {
                review.execute();
                return null;
            }
            @Override protected void done() {
                controlling = false;
                controlScope = null;
                refresh.setEnabled(!disposed && origin.isOpen());
                actions();
                if (disposed) return;
                try {
                    get();
                    status.setText(tr(close ? "Solicitud de cierre aceptada." : "Solicitud de cancelación aceptada."));
                    SwingUtilities.invokeLater(ServerMonitorPanel.this::refresh);
                } catch (Exception error) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    status.setText(Objects.toString(cause.getMessage(), cause.getClass().getSimpleName()));
                }
            }
        }.execute();
    }
    private static String duration(long seconds){return seconds<60?seconds+" s":seconds<3600?(seconds/60)+" min "+(seconds%60)+" s":(seconds/3600)+" h "+((seconds%3600)/60)+" min";}
    private static Throwable root(Throwable error){while(error.getCause()!=null)error=error.getCause();return error;}
}
