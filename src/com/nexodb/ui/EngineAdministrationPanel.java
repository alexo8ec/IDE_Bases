package com.nexodb.ui;

import com.nexodb.db.EngineAdministration;
import com.nexodb.db.JdbcSession;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.Objects;
import static com.nexodb.util.I18n.tr;

/** Engine-specific, read-only administration overview. */
final class EngineAdministrationPanel extends JPanel {
    private final JdbcSession origin;
    private final JLabel engineLabel=new JLabel();
    private final JLabel versionLabel=new JLabel(" ");
    private final JLabel status=new JLabel(" ");
    private final DefaultTableModel model=new DefaultTableModel(new Object[]{tr("Capacidad"),tr("Estado"),tr("Detalle")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final JTable table=new JTable(model);
    private final JTextArea notices=new JTextArea(4,40);
    private final JButton refresh=UiLanguage.button("Actualizar");
    private SwingWorker<EngineAdministration.Report,Void> worker;
    private volatile JdbcSession.ReadLease lease;
    private boolean disposed;

    EngineAdministrationPanel(JdbcSession origin,Runnable openQueryStore,Runnable openPostgresLocks){
        super(new BorderLayout(8,8)); this.origin=Objects.requireNonNull(origin); setName("engine-administration"); setBorder(new EmptyBorder(10,10,10,10));
        JPanel header=new JPanel(new BorderLayout(8,2));
        engineLabel.setFont(engineLabel.getFont().deriveFont(Font.BOLD,16f));
        header.add(engineLabel,BorderLayout.WEST); header.add(versionLabel,BorderLayout.CENTER);
        refresh.setIcon(IconFactory.of(IconFactory.Kind.REFRESH,16)); refresh.addActionListener(e->load());
        var actions=new JPanel(new FlowLayout(FlowLayout.TRAILING,6,0));
        if(origin.profile().type()==com.nexodb.model.DatabaseType.SQLSERVER){
            var store=new JButton("Query Store",IconFactory.of(IconFactory.Kind.HISTORY,16));
            store.addActionListener(event->openQueryStore.run());
            actions.add(store);
            var agent = new JButton("SQL Server Agent", IconFactory.of(IconFactory.Kind.SETTINGS, 16));
            agent.addActionListener(event -> new SqlServerAgentDialog(this, origin).setVisible(true));
            actions.add(agent);
        }
        if (origin.profile().type() == com.nexodb.model.DatabaseType.POSTGRESQL) {
            var locks = UiLanguage.button("Bloqueos");
            locks.setIcon(IconFactory.of(IconFactory.Kind.LOCK, 16));
            locks.addActionListener(event -> openPostgresLocks.run());
            actions.add(locks);
            var tools = UiLanguage.button("Administrar PostgreSQL…");
            tools.setIcon(IconFactory.of(IconFactory.Kind.DATABASE, 16));
            tools.addActionListener(event -> new PostgresAdministrationDialog(this, origin).setVisible(true));
            actions.add(tools);
        }
        if (origin.profile().type() == com.nexodb.model.DatabaseType.ORACLE) {
            var tools = UiLanguage.button("Herramientas Oracle…");
            tools.setIcon(IconFactory.of(IconFactory.Kind.DATABASE, 16));
            tools.addActionListener(event -> new OracleToolsDialog(this, origin).setVisible(true));
            actions.add(tools);
        }
        if (origin.profile().type() == com.nexodb.model.DatabaseType.MYSQL
                || origin.profile().type() == com.nexodb.model.DatabaseType.MARIADB) {
            var performance = UiLanguage.button("Rendimiento de consultas…");
            performance.setIcon(IconFactory.of(IconFactory.Kind.HISTORY, 16));
            performance.addActionListener(event -> new MysqlStatementPerformanceDialog(this, origin).setVisible(true));
            actions.add(performance);
        }
        actions.add(refresh);header.add(actions,BorderLayout.EAST);
        add(header,BorderLayout.NORTH);
        table.setName("engine-administration-capabilities"); table.setAutoCreateRowSorter(true); table.setFillsViewportHeight(true); table.setRowHeight(25); table.getColumnModel().getColumn(0).setPreferredWidth(220); table.getColumnModel().getColumn(1).setPreferredWidth(130); table.getColumnModel().getColumn(2).setPreferredWidth(620);
        add(new JScrollPane(table),BorderLayout.CENTER);
        JPanel bottom=new JPanel(new BorderLayout(4,4)); notices.setEditable(false); notices.setLineWrap(true); notices.setWrapStyleWord(true); notices.setBorder(new EmptyBorder(7,7,7,7)); bottom.add(new JLabel(tr("Notas de seguridad")),BorderLayout.NORTH); bottom.add(new JScrollPane(notices),BorderLayout.CENTER); bottom.add(status,BorderLayout.SOUTH); add(bottom,BorderLayout.SOUTH);
        load();
    }
    JdbcSession origin(){return origin;}
    void disposePanel(){disposed=true; if(worker!=null)worker.cancel(true); JdbcSession.ReadLease current=lease; if(current!=null)try{current.session().cancel();}catch(Exception ignored){} }
    private void load(){
        if(disposed||worker!=null&&!worker.isDone()||!origin.isOpen())return; refresh.setEnabled(false); status.setText(tr("Consultando capacidades del motor en conexión auxiliar…"));
        worker=new SwingWorker<>(){
            protected EngineAdministration.Report doInBackground() throws Exception { try(JdbcSession.ReadLease read=origin.borrowReadOnly(10_000)){lease=read; return EngineAdministration.inspect(read.session());} finally {lease=null;} }
            protected void done(){ try { if(isCancelled())return; EngineAdministration.Report report=get(); engineLabel.setText(tr("Administración específica · ")+report.engine().displayName()); versionLabel.setText(tr("Versión: ")+report.version()); model.setRowCount(0); for(var capability:report.capabilities()) model.addRow(new Object[]{capability.name(),capability.available()?tr("Disponible"):tr("Informativo"),capability.detail()}); notices.setText(String.join("\n",report.notices())); status.setText(report.capabilities().stream().filter(EngineAdministration.Capability::available).count()+tr(" capacidades disponibles · lectura en ")+report.elapsedMillis()+" ms"); }
                catch(Exception error){ Throwable cause=error; while(cause.getCause()!=null)cause=cause.getCause(); status.setText(tr("No se pudo consultar el motor: ")+Objects.toString(cause.getMessage(),cause.getClass().getSimpleName())); }
                finally {worker=null; refresh.setEnabled(!disposed&&origin.isOpen());}
            }
        }; worker.execute();
    }
}
