package com.nexodb.ui;

import com.nexodb.util.BackgroundOperations;
import com.nexodb.util.BackgroundOperations.Snapshot;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static com.nexodb.util.I18n.tr;

/** Central, non-sensitive view of current and recent background work. */
final class BackgroundOperationsPanel extends JPanel {
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private final OperationsModel model=new OperationsModel();
    private final JTable table=new JTable(model);
    private final JButton cancel=UiLanguage.text(new JButton(tr("Cancelar"),IconFactory.of(IconFactory.Kind.STOP,16)),UiLanguage.key("Cancelar"));
    private final JButton retry=UiLanguage.text(new JButton(tr("Reintentar"),IconFactory.of(IconFactory.Kind.REFRESH,16)),UiLanguage.key("Reintentar"));
    private final JButton clear=UiLanguage.text(new JButton(tr("Limpiar finalizadas"),IconFactory.of(IconFactory.Kind.DELETE,16)),UiLanguage.key("Limpiar finalizadas"));
    private final JLabel summary=new JLabel();
    private final Timer timer=new Timer(500,e->refresh());
    private final BackgroundOperations.Listener listener=this::refresh;
    private boolean disposed;

    BackgroundOperationsPanel(){
        super(new BorderLayout(8,8));setName("background-operations");setBorder(new EmptyBorder(10,10,10,10));
        JButton limits=UiLanguage.text(new JButton(tr("Límites de ejecución"),
                IconFactory.of(IconFactory.Kind.SETTINGS,16)),UiLanguage.key("Límites de ejecución"));
        limits.setName("operations-limits");
        limits.addActionListener(event->editLimits());
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEADING,4,3));
        actions.add(cancel);
        actions.add(retry);
        actions.add(clear);
        actions.add(limits);
        add(new JScrollPane(actions,ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED),BorderLayout.NORTH);
        table.setName("operations-table");table.setAutoCreateRowSorter(true);table.setRowHeight(27);table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);table.getSelectionModel().addListSelectionListener(e->updateActions());
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getColumnModel().getColumn(0).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(102);
        table.getColumnModel().getColumn(3).setPreferredWidth(150);
        table.getColumnModel().getColumn(4).setPreferredWidth(115);
        table.getColumnModel().getColumn(8).setPreferredWidth(260);
        add(new JScrollPane(table),BorderLayout.CENTER);
        summary.setName("operations-summary");
        JTextArea privacy=new JTextArea(tr("El historial permanece solo durante esta sesión y no almacena SQL, parámetros, resultados ni credenciales."));
        privacy.setLineWrap(true);
        privacy.setWrapStyleWord(true);
        privacy.setEditable(false);
        privacy.setOpaque(false);
        privacy.setBorder(null);
        privacy.setFont(summary.getFont());
        JPanel footer=new JPanel(new BorderLayout(0,4));
        footer.add(summary,BorderLayout.NORTH);
        footer.add(privacy,BorderLayout.CENTER);
        add(footer,BorderLayout.SOUTH);
        cancel.addActionListener(e->{Snapshot selected=selected();if(selected!=null)BackgroundOperations.cancel(selected.id());});
        retry.addActionListener(e->{Snapshot selected=selected();if(selected!=null)BackgroundOperations.retry(selected.id());});
        clear.addActionListener(e->BackgroundOperations.clearFinished());
        BackgroundOperations.addListener(listener);timer.start();refresh();
    }
    void disposePanel(){disposed=true;timer.stop();BackgroundOperations.removeListener(listener);}

    private void editLimits() {
        JSpinner concurrency=new JSpinner(new SpinnerNumberModel(BackgroundOperations.maxConcurrent(),1,8,1));
        JSpinner perConnection=new JSpinner(new SpinnerNumberModel(BackgroundOperations.maxPerConnection(),1,4,1));
        JSpinner timeout=new JSpinner(new SpinnerNumberModel(BackgroundOperations.timeoutSeconds(),5,3600,5));
        JCheckBox adaptive=new JCheckBox(tr("Ajuste adaptativo"),BackgroundOperations.adaptiveEnabled());
        JPanel fields=new JPanel(new GridLayout(0,2,8,6));
        addLimit(fields,"Máx. simultáneas: ",concurrency);
        addLimit(fields,"Por conexión: ",perConnection);
        addLimit(fields,"Tiempo máximo (s): ",timeout);
        JPanel content=new JPanel(new BorderLayout(0,8));
        content.add(fields,BorderLayout.CENTER);
        content.add(adaptive,BorderLayout.SOUTH);
        Object[] options={tr("Aplicar límites"),tr("Cancelar")};
        int result=JOptionPane.showOptionDialog(DialogPosition.owner(this),content,tr("Límites de ejecución"),
                JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,null,options,options[0]);
        if(result!=JOptionPane.OK_OPTION)return;
        try {
            concurrency.commitEdit();
            perConnection.commitEdit();
            timeout.commitEdit();
            BackgroundOperations.configure((Integer)concurrency.getValue(),(Integer)perConnection.getValue(),
                    (Integer)timeout.getValue(),adaptive.isSelected());
            refresh();
        } catch(java.text.ParseException invalid) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Introduce un número válido."),
                    tr("Límites de ejecución"),JOptionPane.WARNING_MESSAGE);
        } catch(IllegalStateException error) {
            JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),
                    tr("Límites de ejecución"),JOptionPane.WARNING_MESSAGE);
        }
    }

    private static void addLimit(JPanel fields,String key,JSpinner spinner) {
        JLabel label=new JLabel(tr(key));
        label.setLabelFor(spinner);
        fields.add(label);
        fields.add(spinner);
    }
    private void refresh(){
        if(!SwingUtilities.isEventDispatchThread()){SwingUtilities.invokeLater(this::refresh);return;}
        if(disposed)return;
        Snapshot selected=selected();
        List<Snapshot> rows=BackgroundOperations.snapshots();
        model.replace(rows);
        if(selected!=null && (selected()==null || selected().id()!=selected.id())) {
            for(int row=0;row<rows.size();row++) {
                if(rows.get(row).id()==selected.id()) {
                    int view=table.convertRowIndexToView(row);
                    if(view>=0)table.setRowSelectionInterval(view,view);
                    break;
                }
            }
        }
        long active=rows.stream().filter(Snapshot::active).count();
        long queued=rows.stream().filter(item->item.state()==BackgroundOperations.State.QUEUED).count();
        summary.setText(tr("Activas: ")+active+tr(" · En espera: ")+queued
                +tr(" · Límite efectivo: ")+BackgroundOperations.effectiveMaxConcurrent()
                +tr(" · Historial: ")+(rows.size()-active));
        updateActions();
    }
    private Snapshot selected(){int row=table.getSelectedRow();if(row<0)return null;int modelRow=table.convertRowIndexToModel(row);return modelRow>=0&&modelRow<model.rows.size()?model.rows.get(modelRow):null;}
    private void updateActions(){Snapshot item=selected();cancel.setEnabled(item!=null&&item.canCancel());retry.setEnabled(item!=null&&item.canRetry());clear.setEnabled(model.rows.stream().anyMatch(row->!row.active()));}

    private static final class OperationsModel extends AbstractTableModel {
        private final String[] columns={"Tarea","Tipo","Prioridad","Conexión","Estado","Inicio","Duración","Progreso","Detalle"};
        private List<Snapshot> rows=List.of();

        void replace(List<Snapshot> next) {
            boolean sameRows=rows.size()==next.size();
            for(int row=0;sameRows&&row<rows.size();row++)sameRows=rows.get(row).id()==next.get(row).id();
            rows=next;
            if(!sameRows)fireTableDataChanged();
            else if(!rows.isEmpty())fireTableRowsUpdated(0,rows.size()-1);
        }

        @Override public int getRowCount(){return rows.size();}
        @Override public int getColumnCount(){return columns.length;}
        @Override public String getColumnName(int column){return tr(columns[column]);}
        @Override public Object getValueAt(int row,int column) {
            Snapshot item=rows.get(row);
            return switch(column) {
                case 0->item.label();
                case 1->kind(item);
                case 2->priority(item);
                case 3->item.connection();
                case 4->state(item)+(item.queuePosition()>0?" · #"+item.queuePosition():"");
                case 5->TIME.format(item.queuedAt());
                case 6->duration(item.elapsedMillis());
                case 7->item.progress()<0?"—":item.progress()+"%";
                default->item.detail();
            };
        }
    }
    private static String duration(long millis){long seconds=millis/1000;return seconds<60?seconds+" s":String.format("%d:%02d",seconds/60,seconds%60);}
    private static String kind(Snapshot item){return tr(switch(item.kind()){case QUERY->"Consulta";case COUNT->"Conteo";case EXPORT->"Exportación";case REPORT->"Reporte";case MIGRATION->"Migración";case RELOAD->"Recarga";case PREFETCH->"Precarga";case CONNECTION->"Conexión";});}
    private static String priority(Snapshot item){return tr(switch(item.priority()){case INTERACTIVE->"Interactiva";case BACKGROUND->"Segundo plano";case SPECULATIVE->"Especulativa";});}
    private static String state(Snapshot item){return tr(switch(item.state()){case QUEUED->"En espera";case RUNNING->"Ejecutando…";case COMPLETED->"Completada";case CANCELLED->"Cancelada";case FAILED->"Fallida";case TIMED_OUT->"Tiempo agotado";});}
}
