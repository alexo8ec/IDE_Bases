package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;
import com.nexodb.db.*;
import com.nexodb.model.*;
import com.nexodb.tools.ExternalTaskScheduler;
import com.nexodb.util.SqlFiles;
import com.nexodb.util.SecretStore;
import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

public final class ScheduledTasksPanel extends JPanel {
    private record Frequency(String label,int minutes){@Override public String toString(){return tr(label);}}
    private static final Frequency ONCE=new Frequency("Una vez",0),HOURLY=new Frequency("Cada hora",60),DAILY=new Frequency("Diario",1440),WEEKLY=new Frequency("Semanal",10080),CUSTOM=new Frequency("Personalizado",-1);
    private final ScheduledTasks engine;private final Supplier<List<ConnectionProfile>> profiles;private final Function<String,JdbcSession> activeSessions;private final String defaultProfile,database;private final SecretStore secretStore=new SecretStore();private final ScheduledTaskSecrets taskSecrets=new ScheduledTaskSecrets(secretStore);
    private final ExternalTaskScheduler external;private final JLabel runnerStatus=new JLabel(tr("Comprobando ejecutor externo…"));private JButton installRunner,removeRunner,runRunner,viewResult;
    private List<ScheduledTasks.Task> tasks=List.of();private final DefaultTableModel model=new DefaultTableModel(new Object[]{tr("Nombre"),tr("Tipo"),tr("Base"),tr("Activa"),tr("Próxima ejecución"),tr("Último resultado"),tr("Archivos")},0){public boolean isCellEditable(int r,int c){return false;}};private final JTable table=new JTable(model);
    private final javax.swing.Timer timer=new javax.swing.Timer(2000,e->refresh());
    public ScheduledTasksPanel(ScheduledTasks engine,Supplier<List<ConnectionProfile>> profiles,String defaultProfile,String database){this(engine,profiles,defaultProfile,database,ExternalTaskScheduler.configured(),id->null);}
    public ScheduledTasksPanel(ScheduledTasks engine,Supplier<List<ConnectionProfile>> profiles,String defaultProfile,String database,Function<String,JdbcSession> activeSessions){this(engine,profiles,defaultProfile,database,ExternalTaskScheduler.configured(),activeSessions);}
    ScheduledTasksPanel(ScheduledTasks engine,Supplier<List<ConnectionProfile>> profiles,String defaultProfile,String database,ExternalTaskScheduler external){this(engine,profiles,defaultProfile,database,external,id->null);}
    ScheduledTasksPanel(ScheduledTasks engine,Supplier<List<ConnectionProfile>> profiles,String defaultProfile,String database,ExternalTaskScheduler external,Function<String,JdbcSession> activeSessions){super(new BorderLayout(8,8));this.engine=engine;this.profiles=profiles;this.activeSessions=activeSessions;this.defaultProfile=defaultProfile;this.database=database;this.external=external;setBorder(new javax.swing.border.EmptyBorder(12,12,12,12));
        JPanel top=new JPanel(new BorderLayout(6,8));JPanel notices=new JPanel(new GridLayout(0,1,2,2));notices.add(new JLabel(tr("Las tareas se ejecutan dentro de AdisDB; el ejecutor externo permite continuarlas con la aplicación cerrada y la sesión de Windows iniciada.")));notices.add(runnerStatus);top.add(notices,BorderLayout.NORTH);JPanel bar=new JPanel(new com.nexodb.reporting.ui.WrapLayout());
        addAction(bar,"Nuevo reporte",()->edit(null,ScheduledTasks.Kind.REPORT));addAction(bar,"Nuevo respaldo",()->edit(null,ScheduledTasks.Kind.BACKUP));addAction(bar,"Nuevo script SQL",()->edit(null,ScheduledTasks.Kind.SQL));addAction(bar,"Programar migración…",()->edit(null,ScheduledTasks.Kind.MIGRATION));addAction(bar,"Programar comparación…",()->edit(null,ScheduledTasks.Kind.COMPARISON));addAction(bar,"Programar sincronización…",()->edit(null,ScheduledTasks.Kind.SYNCHRONIZATION));addAction(bar,"Editar",()->{var task=selected();if(task!=null)edit(task,task.kind());});addAction(bar,"Ejecutar ahora",this::runSelected);viewResult=addAction(bar,"Ver resultado",this::showLastResult);addAction(bar,"Activar / pausar",()->{var task=selected();if(task!=null)try{engine.enable(task.id(),!task.enabled());refresh();}catch(Exception error){error(error);}});addAction(bar,"Cancelar",()->{var task=selected();if(task!=null)engine.cancel(task.id());});addAction(bar,"Eliminar",()->{var task=selected();if(task!=null&&JOptionPane.showConfirmDialog(DialogPosition.owner(dialogOwner()),tr("¿Eliminar la tarea?")+"\n"+task.name(),tr("Tareas programadas"),JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)try{engine.delete(task.id());taskSecrets.delete(task.id());if(task.kind()==ScheduledTasks.Kind.MIGRATION||task.kind()==ScheduledTasks.Kind.COMPARISON||task.kind()==ScheduledTasks.Kind.SYNCHRONIZATION)taskSecrets.delete(ScheduledTaskSecrets.destinationKey(task.id()));refresh();}catch(Exception error){error(error);}});addAction(bar,"Verificar respaldo…",this::verifyBackup);installRunner=addAction(bar,"Activar ejecutor externo",()->externalAction(0));removeRunner=addAction(bar,"Desactivar ejecutor externo",()->externalAction(1));runRunner=addAction(bar,"Comprobar ahora",()->externalAction(2));top.add(bar,BorderLayout.SOUTH);add(top,BorderLayout.NORTH);table.setAutoCreateRowSorter(true);table.setRowHeight(28);table.setToolTipText(tr("Doble clic para abrir el resultado completo de la tarea."));table.getSelectionModel().addListSelectionListener(e->updateResultAction());table.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(e.getClickCount()==2&&table.rowAtPoint(e.getPoint())>=0)showLastResult();}});table.getColumnModel().getColumn(5).setPreferredWidth(430);table.getColumnModel().getColumn(6).setPreferredWidth(280);add(new JScrollPane(table));add(new JLabel(tr("Cada respaldo programado incluye un manifiesto SHA-256 y conserva la cantidad configurada de versiones anteriores. Doble clic abre el resultado completo.")),BorderLayout.SOUTH);refresh();refreshExternal();
    }
    public void addNotify(){super.addNotify();timer.start();}public void removeNotify(){timer.stop();super.removeNotify();}
    public void create(ScheduledTasks.Kind kind){edit(null,kind);}
    private Component dialogOwner(){Window owner=SwingUtilities.getWindowAncestor(this);return owner==null?this:owner;}
    private JButton addAction(JPanel bar,String text,Runnable action){JButton button=UiLanguage.text(new JButton(tr(text)),UiLanguage.key(text));button.addActionListener(e->{if(Set.of("Activar / pausar","Cancelar").contains(text)){var task=selected();if(task==null||!Confirmations.ask(dialogOwner(),text,task.name()+" · "+task.database()+"\n"+tr("¿Aplicar esta acción a la tarea seleccionada?")))return;}action.run();});bar.add(button);return button;}
    private ScheduledTasks.Task selected(){int row=table.getSelectedRow();return row<0?null:tasks.get(table.convertRowIndexToModel(row));}
    private void refresh(){var before=selected();engine.reload();tasks=engine.list();model.setRowCount(0);for(var task:tasks){var state=engine.state(task.id());model.addRow(new Object[]{task.name(),tr(kind(task.kind())),task.database(),state.running()?tr("Ejecutando…"):tr(task.enabled()?"Sí":"No"),java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(task.next()),tr(state.status()),state.output()});}if(before!=null)for(int i=0;i<tasks.size();i++)if(tasks.get(i).id().equals(before.id())){int row=table.convertRowIndexToView(i);table.setRowSelectionInterval(row,row);}updateResultAction();}
    private void updateResultAction(){if(viewResult!=null)viewResult.setEnabled(selected()!=null);}
    private void showLastResult(){ScheduledTasks.Task task=selected();if(task==null)return;ScheduledTasks.State state=engine.state(task.id());ConnectionProfile profile=profiles.get().stream().filter(value->value.id().equals(task.profile())).findFirst().orElse(null);String result=Objects.toString(state.status(),"").trim(),artifact=Objects.toString(state.output(),"").trim(),last=state.lastRun()==null?tr("Todavía no se ha ejecutado."):java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(state.lastRun());StringBuilder text=new StringBuilder();text.append(tr("Tarea: ")).append(task.name()).append('\n').append(tr("Tipo: ")).append(tr(kind(task.kind()))).append('\n').append(tr("Conexión: ")).append(profile==null?task.profile():profile.name()+" · "+profile.host()+":"+profile.port()).append('\n').append(tr("Base: ")).append(task.database()).append('\n').append(tr("Última ejecución: ")).append(last).append('\n').append(tr("Próxima ejecución: ")).append(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(task.next())).append("\n\n").append(tr("RESULTADO COMPLETO")).append("\n────────────────────────────────────────\n").append(result.isBlank()?tr("La tarea todavía no tiene un resultado."):result).append("\n\n").append(tr("DIAGNÓSTICO")).append("\n────────────────────────────────────────\n").append(diagnostic(result));if(!artifact.isBlank())text.append("\n\n").append(tr("ARCHIVO O CARPETA GENERADA")).append("\n────────────────────────────────────────\n").append(artifact);JTextArea area=new JTextArea(text.toString(),24,92);area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setCaretPosition(0);JButton copy=new JButton(tr("Copiar todo")),open=new JButton(tr("Abrir ubicación")),close=new JButton(tr("Cerrar"));Path location=artifact.isBlank()?null:Path.of(artifact).toAbsolutePath();open.setEnabled(location!=null&&Files.exists(location)&&Desktop.isDesktopSupported());JDialog dialog=new CenteredDialog(SwingUtilities.getWindowAncestor(this),tr("Resultado de tarea · ")+task.name(),Dialog.ModalityType.APPLICATION_MODAL);copy.addActionListener(e->{Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(area.getText()),null);copy.setText(tr("Copiado"));});open.addActionListener(e->{try{Path target=Files.isDirectory(location)?location:location.getParent();if(target!=null)Desktop.getDesktop().open(target.toFile());}catch(Exception error){error(error);}});close.addActionListener(e->dialog.dispose());JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(copy);buttons.add(open);buttons.add(close);dialog.add(new JScrollPane(area));dialog.add(buttons,BorderLayout.SOUTH);dialog.pack();dialog.setMinimumSize(new Dimension(760,480));dialog.setVisible(true);}
    static String diagnostic(String status){String value=Objects.toString(status,"").trim(),lower=value.toLowerCase(Locale.ROOT);if(value.isBlank())return tr("Sin ejecución registrada. Usa Ejecutar ahora o espera la próxima fecha programada.");if(value.startsWith(ScheduledTasks.MIGRATION_REVIEW_REQUIRED))return reviewText(value);if(value.startsWith(ScheduledTasks.WRITE_REVIEW_REQUIRED))return tr(ScheduledTasks.WRITE_REVIEW_REQUIRED);if(lower.contains("interrumpida al cerrar"))return tr("AdisDB se cerró mientras la conexión del respaldo estaba abierta. La tarea permanece activa y el ejecutor externo la reintentará; si no está instalado, vuelve a abrir AdisDB y actívalo.");if(lower.contains("cancelada"))return tr("La operación fue cancelada desde AdisDB. No es un error de contraseña. Ejecuta nuevamente la tarea y evita cerrar la aplicación mientras trabaja si el ejecutor externo no está activo.");if(lower.contains("using password: no"))return tr("El ejecutor no recibió una contraseña para esta tarea. Edítala una vez, escribe la clave del usuario de la base y guárdala; desde entonces AdisDB conservará una copia cifrada exclusiva de la tarea y la usará automáticamente.");if(lower.contains("access denied"))return tr("El servidor rechazó la credencial usada por esta tarea independiente. Edita la tarea y escribe la contraseña actual del usuario de la base que aparece en el error. No es la contraseña de Windows ni el nombre de la base. AdisDB la verificará contra el servidor antes de guardarla.");if(lower.contains("dll")||lower.contains("unsatisfiedlinkerror")||lower.contains("native library"))return tr("Se detectó una biblioteca nativa o DLL. Conserva el nombre exacto mostrado arriba. Comprueba que corresponda a Windows de 64 bits, que el antivirus no la haya bloqueado y reinstala AdisDB si falta dentro del paquete. El respaldo SQL normal usa JDBC y no debería requerir mysqldump.");if(lower.contains("driver")||lower.contains("classnotfound"))return tr("No se pudo cargar el controlador de la base. Abre la conexión y usa Verificar / descargar driver antes de volver a ejecutar la tarea.");if(lower.contains("password")||lower.contains("contraseña"))return tr("La tarea no dispone de una contraseña válida. Edítala para verificar y guardar su copia cifrada exclusiva.");if(lower.contains("completo")||lower.contains("verified")||lower.contains("verificado"))return tr("La tarea terminó correctamente. Revisa la ruta generada y, para respaldos, puedes usar Verificar respaldo.");return tr("Revisa el mensaje original completo. Si es un error del servidor, valida permisos y conectividad; si menciona un archivo o DLL, comprueba que exista y no esté bloqueado.");}
    private static String kind(ScheduledTasks.Kind kind){return switch(kind){case BACKUP->"Respaldo SQL";case REPORT->"Reporte SQL";case SQL->"Script SQL";case MIGRATION->"Migración de tablas";case COMPARISON->"Comparación de tablas o consultas";case SYNCHRONIZATION->"Sincronización de filas";};}
    static String reviewText(String message) {
        int detail = message.indexOf('\n');
        if (detail < 0) return tr(message);
        String line = message.substring(detail + 1);
        String prefix = "Permiso requerido:";
        if (line.startsWith(prefix)) line = tr(prefix) + line.substring(prefix.length());
        return tr(message.substring(0, detail)) + "\n" + line;
    }

    private void runSelected() {
        var task = selected();
        if (task == null) return;
        if (engine.requiresReview(task.id())) {
            error(new IllegalStateException(reviewText(engine.reviewNotice(task.id()))));
            return;
        }
        if (Confirmations.ask(dialogOwner(), "Tareas programadas", task.name() + "\n" + task.database()
                + "\n" + tr("¿Ejecutar esta tarea ahora?"))) {
            engine.runNow(task.id());
            refresh();
        }
    }

    private void edit(ScheduledTasks.Task previous,ScheduledTasks.Kind kind){
        if (previous != null && engine.requiresReview(previous.id())
                && !Confirmations.ask(dialogOwner(), "Revisar tarea", reviewText(engine.reviewNotice(previous.id())))) return;
        if (kind == ScheduledTasks.Kind.MIGRATION) { editMigration(previous); return; }
        if (kind == ScheduledTasks.Kind.COMPARISON || kind == ScheduledTasks.Kind.SYNCHRONIZATION) { editComparison(previous, kind); return; }
        if(previous!=null&&engine.state(previous.id()).running()){error(new IllegalStateException(tr("Espera a que termine la tarea.")));return;}List<ConnectionProfile> available=profiles.get();if(available.isEmpty()){error(new IllegalStateException(tr("Crea una conexión antes de programar tareas.")));return;}
        JComboBox<ConnectionProfile> connection=new JComboBox<>(available.toArray(ConnectionProfile[]::new));String profile=previous==null?defaultProfile:previous.profile();for(var p:available)if(p.id().equals(profile))connection.setSelectedItem(p);
        String initialDatabase=previous==null?database:previous.database();JTextField name=new JTextField(previous==null?tr(kind(kind)):previous.name());JComboBox<String> base=new JComboBox<>();base.setEditable(true);if(initialDatabase!=null&&!initialDatabase.isBlank())base.addItem(initialDatabase);base.setSelectedItem(initialDatabase);JTextField script=new JTextField(previous==null?"":previous.script()),output=new JTextField(previous==null?Path.of(System.getProperty("user.home"),"AdisDB-Reports").toString():previous.output());JPasswordField password=new JPasswordField();JSpinner retention=new JSpinner(new SpinnerNumberModel(previous==null?7:previous.retention(),0,1000,1));
        JSpinner start=new JSpinner(new SpinnerDateModel(Date.from(previous==null?Instant.now().plusSeconds(60):previous.next()),null,null,Calendar.MINUTE));start.setEditor(new JSpinner.DateEditor(start,"yyyy-MM-dd HH:mm"));int previousMinutes=previous==null?1440:previous.minutes();JSpinner minutes=new JSpinner(new SpinnerNumberModel(previousMinutes,0,525600,1));JComboBox<Frequency> frequency=new JComboBox<>(new Frequency[]{ONCE,HOURLY,DAILY,WEEKLY,CUSTOM});Frequency selectedFrequency=frequency(previousMinutes);frequency.setSelectedItem(selectedFrequency);minutes.setEnabled(selectedFrequency==CUSTOM);frequency.addActionListener(e->minutes.setEnabled(frequency.getSelectedItem()==CUSTOM));JCheckBox authorized=new JCheckBox(tr("Autorizo la ejecución automática de este script SQL en la conexión y base indicadas."));
        JCheckBox rememberExternal=new JCheckBox(tr("Guardar una copia cifrada exclusiva para esta tarea"),taskSecrets.supported());rememberExternal.setEnabled(false);JButton reloadDatabases=new JButton(tr("Actualizar bases"));JLabel databaseStatus=new JLabel(" "),passwordHelp=new JLabel(" ");databaseStatus.setFont(databaseStatus.getFont().deriveFont(databaseStatus.getFont().getSize2D()-1f));passwordHelp.setFont(passwordHelp.getFont().deriveFont(passwordHelp.getFont().getSize2D()-1f));JPanel databaseField=new JPanel(new BorderLayout(6,2));databaseField.add(base,BorderLayout.CENTER);databaseField.add(reloadDatabases,BorderLayout.EAST);databaseField.add(databaseStatus,BorderLayout.SOUTH);long[] catalogRequest={0};Runnable refreshPasswordHelp=()->{ConnectionProfile value=(ConnectionProfile)connection.getSelectedItem();String user=value==null?tr("usuario indicado"):value.username();passwordHelp.setText(tr("Es la contraseña de la base para ")+user+tr("; no es la clave de Windows ni el nombre de la base."));};reloadDatabases.addActionListener(e->loadDatabases(connection,base,password,reloadDatabases,databaseStatus,catalogRequest,true));connection.addActionListener(e->{ConnectionProfile value=(ConnectionProfile)connection.getSelectedItem();if(value!=null){base.setSelectedItem(value.database());refreshPasswordHelp.run();loadDatabases(connection,base,password,reloadDatabases,databaseStatus,catalogRequest,false);}});refreshPasswordHelp.run();
        JPanel form=new JPanel(new GridBagLayout());GridBagConstraints g=new GridBagConstraints();g.insets=new Insets(5,5,5,5);g.fill=GridBagConstraints.HORIZONTAL;int row=0;field(form,g,row++,"Nombre:",name);field(form,g,row++,"Conexión:",connection);field(form,g,row++,"Base / esquema:",databaseField);
        if(kind!=ScheduledTasks.Kind.BACKUP){JPanel file=new JPanel(new BorderLayout(6,0));file.add(script);JButton browse=new JButton();browse.setIcon(IconFactory.of(IconFactory.Kind.FOLDER,15));browse.setToolTipText("Seleccionar archivo SQL");browse.addActionListener(e->{JFileChooser chooser=new JFileChooser();chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("SQL","sql"));if(chooser.showOpenDialog(DialogPosition.owner(form))==JFileChooser.APPROVE_OPTION)script.setText(chooser.getSelectedFile().toString());});file.add(browse,BorderLayout.EAST);field(form,g,row++,"Archivo SQL:",file);}
        JPanel folder=new JPanel(new BorderLayout(6,0));folder.add(output);JButton browse=new JButton();browse.setIcon(IconFactory.of(IconFactory.Kind.FOLDER,15));browse.setToolTipText("Seleccionar carpeta de salida");browse.addActionListener(e->{JFileChooser chooser=new JFileChooser();chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);if(chooser.showSaveDialog(DialogPosition.owner(form))==JFileChooser.APPROVE_OPTION)output.setText(chooser.getSelectedFile().toString());});folder.add(browse,BorderLayout.EAST);field(form,g,row++,"Carpeta de salida:",folder);if(kind==ScheduledTasks.Kind.BACKUP)field(form,g,row++,"Respaldos a conservar (0 = todos):",retention);field(form,g,row++,"Primera ejecución:",start);field(form,g,row++,"Frecuencia:",frequency);field(form,g,row++,"Intervalo personalizado (minutos):",minutes);field(form,g,row++,"Contraseña del usuario de la base:",password);
        g.gridx=0;g.gridy=row++;g.gridwidth=2;form.add(passwordHelp,g);g.gridy=row++;form.add(rememberExternal,g);g.gridy=row++;form.add(new JLabel(tr("Windows cifra esta clave únicamente para la tarea; no se incluye en comandos, registros ni respaldos.")),g);if(kind==ScheduledTasks.Kind.SQL){g.gridy=row++;form.add(authorized,g);g.gridy=row++;form.add(new JLabel(tr("Los cambios DDL pueden permanecer si una sentencia posterior falla.")),g);}form.setPreferredSize(new Dimension(830,kind==ScheduledTasks.Kind.SQL?555:485));loadDatabases(connection,base,password,reloadDatabases,databaseStatus,catalogRequest,false);
        if(JOptionPane.showConfirmDialog(DialogPosition.owner(dialogOwner()),form,tr("Programar tarea: ")+tr(kind(kind)),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;ConnectionProfile selected=(ConnectionProfile)connection.getSelectedItem();char[] secret=password.getPassword();
        if(kind==ScheduledTasks.Kind.SQL&&(!authorized.isSelected()||selected.readOnly())){Arrays.fill(secret,'\0');error(new IllegalArgumentException(tr("Autoriza el script y utiliza una conexión habilitada para escritura.")));return;}if(kind==ScheduledTasks.Kind.BACKUP&&!SqlBackupService.supported(selected.type())){Arrays.fill(secret,'\0');error(new IllegalArgumentException(tr("El respaldo SQL requiere MySQL o MariaDB.")));return;}String previousStatus=previous==null?"":engine.state(previous.id()).status();if(requiresCredentialReentry(previousStatus,secret,selected.authenticationMode())){Arrays.fill(secret,'\0');error(new IllegalArgumentException(tr("El servidor rechazó la contraseña anterior. Escribe nuevamente la contraseña actual del usuario de la base ")+selected.username()+tr(". No uses la clave de Windows ni el nombre de la base.")));return;}
        String title=name.getText().trim(),target=Objects.toString(base.getEditor().getItem(),"").trim(),source=script.getText().trim(),destination=output.getText().trim();Instant date=scheduledInstant((Date)start.getValue());Frequency selectedSchedule=(Frequency)frequency.getSelectedItem();int frequencyMinutes=selectedSchedule==CUSTOM?((Number)minutes.getValue()).intValue():selectedSchedule.minutes();
        new SwingWorker<SqlImportService.Analysis,Void>(){private char[] verified=new char[0];protected SqlImportService.Analysis doInBackground()throws Exception{SqlImportService.Analysis analysis=kind==ScheduledTasks.Kind.BACKUP?null:SqlImportService.analyze(Path.of(source), selected.type(), new SqlTransferControl());verified=credentialForTask(previous,selected,secret);validateTaskConnection(selected,verified,target);return analysis;}protected void done(){try{var analysis=get();if(analysis!=null){JTextArea text=new JTextArea(selected.name()+" · "+selected.host()+":"+selected.port()+" · "+target+"\n"+analysis.statements()+" "+tr("sentencias")+" · "+analysis.destructive()+" "+tr("modifican o eliminan objetos/datos")+"\n\n"+analysis.preview(),15,80);text.setEditable(false);text.setCaretPosition(0);if(JOptionPane.showConfirmDialog(DialogPosition.owner(dialogOwner()),new JScrollPane(text),tr("Revisar el archivo antes de programar"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;}
            if(!LicenseGate.ensure(dialogOwner())||!Confirmations.ask(dialogOwner(),"Guardar tarea programada",title+"\n"+selected.name()+" · "+target+"\n"+date.atZone(ZoneId.systemDefault())+"\n"+tr("Se ejecutará automáticamente con las opciones revisadas; el ejecutor externo puede continuar con AdisDB cerrado. ¿Programar?")))return;
            ScheduledTasks.Task task=new ScheduledTasks.Task(previous==null?UUID.randomUUID().toString():previous.id(),title,selected.id(),target,kind,analysis==null?"":analysis.file().toString(),analysis==null?"":analysis.sha256(),Path.of(destination).toAbsolutePath().toString(),frequencyMinutes,date,true,kind==ScheduledTasks.Kind.BACKUP?((Number)retention.getValue()).intValue():0);if(taskSecrets.supported())taskSecrets.save(task.id(),verified);engine.put(task);engine.credentials(selected.id(),verified);engine.taskCredentials(task.id(),verified);refresh();
        }catch(Exception failure){Throwable cause=failure;while(cause.getCause()!=null)cause=cause.getCause();error(new IllegalStateException(tr("No se pudo verificar el destino o guardar la tarea.")+" "+Objects.toString(cause.getMessage(),cause.toString()),cause));}finally{Arrays.fill(secret,'\0');Arrays.fill(verified,'\0');}}}.execute();
    }
    private void editMigration(ScheduledTasks.Task previous) {
        if (previous != null && engine.state(previous.id()).running()) {
            error(new IllegalStateException(tr("Espera a que termine la tarea.")));
            return;
        }
        JFileChooser picker = new JFileChooser();
        picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(tr("Tarea de migración JSON"), "json"));
        if (previous != null) picker.setSelectedFile(Path.of(previous.script()).toFile());
        if (picker.showOpenDialog(dialogOwner()) != JFileChooser.APPROVE_OPTION) return;
        Path file = picker.getSelectedFile().toPath().toAbsolutePath();
        try {
            var recipe = RelatedMigrationRecipe.load(file);
            List<ConnectionProfile> available = profiles.get();
            var source = profileById(available, recipe.origin());
            var target = profileById(available, recipe.destination());
            if (previous != null && (!previous.profile().equals(source.id())
                    || !engine.migrationDestination(previous.id()).equals(target.id()))) {
                throw new IllegalArgumentException(tr("Crea una nueva tarea para cambiar las conexiones de origen o destino."));
            }
            editMigration(previous, file, recipe, source, target);
        } catch (Exception failure) {
            error(failure);
        }
    }

    private void editMigration(ScheduledTasks.Task previous, Path file, RelatedMigrationRecipe recipe,
                               ConnectionProfile source, ConnectionProfile target) throws Exception {
        JTextField name = new JTextField(previous == null ? recipe.seed().label() : previous.name(), 30);
        JTextField output = new JTextField(previous == null
                ? Path.of(System.getProperty("user.home"), "AdisDB-Reports").toString() : previous.output(), 30);
        JSpinner start = new JSpinner(new SpinnerDateModel(
                Date.from(previous == null ? Instant.now().plusSeconds(60) : previous.next()), null, null, Calendar.MINUTE));
        start.setEditor(new JSpinner.DateEditor(start, "yyyy-MM-dd HH:mm"));
        boolean create = recipe.mode() == RelatedMigrationRecipe.Mode.CREATE;
        int period = create ? 0 : previous == null ? 1440 : previous.minutes();
        JComboBox<Frequency> frequencies = new JComboBox<>(
                create ? new Frequency[]{ONCE} : new Frequency[]{ONCE, HOURLY, DAILY, WEEKLY, CUSTOM});
        frequencies.setSelectedItem(frequency(period));
        JSpinner minutes = new JSpinner(new SpinnerNumberModel(period, 0, 525600, 1));
        minutes.setEnabled(frequencies.getSelectedItem() == CUSTOM);
        frequencies.addActionListener(e -> minutes.setEnabled(frequencies.getSelectedItem() == CUSTOM));
        JPasswordField sourcePassword = new JPasswordField(18);
        JPasswordField targetPassword = new JPasswordField(18);
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints grid = new GridBagConstraints();
        grid.insets = new Insets(5, 6, 5, 6);
        grid.fill = GridBagConstraints.HORIZONTAL;
        field(form, grid, 0, tr("Nombre"), name);
        field(form, grid, 1, tr("Operación"), new JLabel(recipe.mode().toString()));
        field(form, grid, 2, tr("Origen"), new JLabel(source.name() + " · " + recipe.seed().label()));
        field(form, grid, 3, tr("Destino"), new JLabel(target.name() + " · " + recipe.namespace()));
        field(form, grid, 4, tr("Informe"), output);
        field(form, grid, 5, tr("Primera ejecución"), start);
        field(form, grid, 6, tr("Frecuencia"), frequencies);
        if (!create) field(form, grid, 7, tr("Intervalo personalizado en minutos"), minutes);
        field(form, grid, 8, tr("Contraseña de origen"), sourcePassword);
        field(form, grid, 9, tr("Contraseña de destino"), targetPassword);
        var credentialHelp = new JLabel(tr(taskSecrets.supported()
                ? "Los campos vacíos usan las credenciales guardadas cuando están disponibles."
                : "El programador conserva estas credenciales durante la sesión de AdisDB."));
        grid.gridx = 0;
        grid.gridy = 10;
        grid.gridwidth = 2;
        form.add(credentialHelp, grid);
        if (JOptionPane.showConfirmDialog(dialogOwner(), form, tr("Programar migración"),
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        start.commitEdit();
        minutes.commitEdit();
        Frequency selected = (Frequency) frequencies.getSelectedItem();
        int frequencyMinutes = selected == CUSTOM ? ((Number) minutes.getValue()).intValue() : selected.minutes();
        if (selected == CUSTOM && frequencyMinutes == 0)
            throw new IllegalArgumentException(tr("El intervalo personalizado debe ser mayor que cero."));
        String title = name.getText().trim();
        if (title.isBlank() || output.getText().isBlank())
            throw new IllegalArgumentException(tr("Completa el nombre y la carpeta del informe."));
        Instant date = scheduledInstant((Date) start.getValue());
        String id = previous == null ? UUID.randomUUID().toString() : previous.id();
        var task = new ScheduledTasks.Task(id, title, source.id(), recipe.namespace(), ScheduledTasks.Kind.MIGRATION,
                file.toString(), SqlFiles.diskHash(file), Path.of(output.getText().trim()).toAbsolutePath().toString(),
                frequencyMinutes, date, true, 0);
        char[] sourceTyped = sourcePassword.getPassword();
        char[] destinationTyped = targetPassword.getPassword();
        sourcePassword.setText("");
        targetPassword.setText("");
        new SwingWorker<ScheduledTasks.MigrationReview, Void>() {
            private char[] sourceSecret, destinationSecret;

            @Override protected ScheduledTasks.MigrationReview doInBackground() throws Exception {
                sourceSecret = credentialForKey(previous == null ? null : previous.id(), source, sourceTyped);
                destinationSecret = credentialForKey(previous == null ? null : ScheduledTaskSecrets.destinationKey(previous.id()),
                        target, destinationTyped);
                return engine.reviewMigration(task, sourceSecret, destinationSecret);
            }

            @Override protected void done() {
                try {
                    var review = get();
                    String recovery = review.mode() == RelatedMigrationRecipe.Mode.CHECKPOINTED
                            ? tr("Los lotes confirmados permanecen en el destino. Si hay una interrupción, revisa la tarea antes de reanudarla.") + "\n\n"
                            : "";
                    var details = new JTextArea(review.mode() + "\n"
                            + source.name() + " → " + target.name() + " · " + recipe.namespace() + "\n"
                            + date.atZone(ZoneId.systemDefault()) + "\n\n" + recovery + String.join("\n", review.tables()), 12, 58);
                    details.setEditable(false);
                    details.setCaretPosition(0);
                    if (!LicenseGate.ensure(dialogOwner()) || JOptionPane.showConfirmDialog(dialogOwner(),
                            new JScrollPane(details), tr("Confirmar ejecución programada"),
                            JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
                    String destinationKey = ScheduledTaskSecrets.destinationKey(id);
                    if (taskSecrets.supported()) {
                        try {
                            taskSecrets.save(id, sourceSecret);
                            taskSecrets.save(destinationKey, destinationSecret);
                            engine.putMigration(task, review);
                        } catch (Exception failure) {
                            if (previous == null) {
                                taskSecrets.delete(id);
                                taskSecrets.delete(destinationKey);
                            }
                            throw failure;
                        }
                    } else {
                        engine.putMigration(task, review);
                    }
                    engine.taskCredentials(id, sourceSecret);
                    engine.taskCredentials(destinationKey, destinationSecret);
                    refresh();
                } catch (Exception failure) {
                    Throwable cause = failure instanceof java.util.concurrent.ExecutionException
                            ? failure.getCause() : failure;
                    error(cause);
                } finally {
                    for (char[] secret : new char[][]{sourceTyped, destinationTyped, sourceSecret, destinationSecret}) {
                        if (secret != null) Arrays.fill(secret, '\0');
                    }
                }
            }
        }.execute();
    }

    private void editComparison(ScheduledTasks.Task previous, ScheduledTasks.Kind taskKind) {
        boolean synchronize = taskKind == ScheduledTasks.Kind.SYNCHRONIZATION;
        var picker = new JFileChooser();
        if (previous != null) picker.setSelectedFile(Path.of(previous.script()).toFile());
        if (picker.showOpenDialog(dialogOwner()) != JFileChooser.APPROVE_OPTION) return;
        Path path = picker.getSelectedFile().toPath().toAbsolutePath();
        try {
            String hash = com.nexodb.util.SqlFiles.diskHash(path);
            var recipe = com.nexodb.db.DataComparison.load(path, hash);
            var available = profiles.get();
            var source = profileById(available, recipe.source().profile());
            var target = profileById(available, recipe.target().profile());
            String id = previous == null ? UUID.randomUUID().toString() : previous.id();
            String targetKey = ScheduledTaskSecrets.destinationKey(id);
            var name = new JTextField(previous == null ? tr(kind(taskKind)) : previous.name(), 28);
            var report = new JTextField(previous == null
                    ? Path.of(System.getProperty("user.home"), "AdisDB-Reports").toString() : previous.output(), 28);
            var minutes = new JSpinner(new SpinnerNumberModel(previous == null ? 1440 : previous.minutes(), 0, 525600, 1));
            var start = new JSpinner(new SpinnerDateModel(Date.from(previous == null ? Instant.now().plusSeconds(60) : previous.next()),
                    null, null, Calendar.MINUTE));
            start.setEditor(new JSpinner.DateEditor(start, "yyyy-MM-dd HH:mm"));
            var originPassword = new JPasswordField(18);
            var targetPassword = new JPasswordField(18);
            var form = new JPanel(new GridLayout(0, 2, 6, 6));
            form.add(new JLabel(tr("Nombre")));
            form.add(name);
            form.add(new JLabel(tr("Carpeta de informes")));
            form.add(report);
            form.add(new JLabel(tr("Primera ejecución")));
            form.add(start);
            form.add(new JLabel(tr("Intervalo en minutos (0 = una vez)")));
            form.add(minutes);
            form.add(new JLabel(source.name() + " · " + tr("Contraseña de origen")));
            form.add(originPassword);
            form.add(new JLabel(target.name() + " · " + tr("Contraseña de destino")));
            form.add(targetPassword);
            form.add(new JLabel(tr("Guardar valores en el informe")));
            form.add(new JLabel(tr(!synchronize && recipe.includeValues() ? "Sí, según la receta" : "Solo resumen")));
            boolean bidirectional = recipe.synchronization() == com.nexodb.db.DataComparison.SynchronizationMode.PAGED_BOTH_WAYS;
            var approval = new JCheckBox(tr(bidirectional
                    ? "Autorizo escribir en ambas tablas. Los valores de origen prevalecen si coincide la clave."
                    : "Autorizo insertar y actualizar con los valores del origen en cada ejecución."));
            var content = new JPanel(new BorderLayout(0, 8));
            content.add(form);
            if (synchronize) {
                var scope = new JPanel(new GridLayout(0, 1, 0, 4));
                scope.add(new JLabel(source.name() + " · " + recipe.source().database() + "." + recipe.source().table()));
                scope.add(new JLabel((bidirectional ? "↔ " : "→ ") + target.name() + " · " + recipe.target().database() + "." + recipe.target().table()));
                scope.add(new JLabel(tr(bidirectional ? "Las filas exclusivas se copian al otro lado. No se eliminan filas."
                        : "Las filas adicionales del destino se conservan.")));
                scope.add(approval);
                content.add(scope, BorderLayout.SOUTH);
            }
            if (JOptionPane.showConfirmDialog(dialogOwner(), content, tr(synchronize ? "Programar sincronización" : "Programar comparación"),
                    JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            if (synchronize && !approval.isSelected())
                throw new IllegalArgumentException(tr("Autoriza las escrituras programadas antes de guardar."));
            start.commitEdit();
            minutes.commitEdit();
            if (report.getText().isBlank()) throw new IllegalArgumentException(tr("Indica una carpeta para los informes."));
            var task = new ScheduledTasks.Task(id, name.getText().trim(), source.id(), recipe.source().database(),
                    taskKind, path.toString(), hash, Path.of(report.getText()).toAbsolutePath().toString(),
                    (Integer) minutes.getValue(), ((Date) start.getValue()).toInstant(), true, 0);
            char[] left = originPassword.getPassword(), right = targetPassword.getPassword();
            originPassword.setText("");
            targetPassword.setText("");
            new SwingWorker<Void, Void>() {
                @Override protected Void doInBackground() throws Exception {
                    char[] sourceSecret = null, targetSecret = null;
                    try {
                        sourceSecret = credentialForKey(previous == null ? null : id, source, left);
                        targetSecret = credentialForKey(previous == null ? null : targetKey, target, right);
                        ScheduledTasks.SynchronizationReview syncReview = null;
                        if (synchronize) {
                            syncReview = engine.reviewSynchronization(task, sourceSecret, targetSecret);
                        } else {
                            try (var from = JdbcSession.open(DataComparison.readOnly(source), sourceSecret);
                                 var to = JdbcSession.open(DataComparison.readOnly(target), targetSecret)) {
                                JdbcDatabaseContext.selectTaskTarget(from, recipe.source().database());
                                JdbcDatabaseContext.selectTaskTarget(to, recipe.target().database());
                            }
                        }
                        synchronized (engine) {
                            if (synchronize) engine.putSynchronization(task, syncReview);
                            else engine.putComparison(task);
                            if (taskSecrets.supported()) {
                                try {
                                    taskSecrets.save(id, sourceSecret);
                                    taskSecrets.save(targetKey, targetSecret);
                                } catch (Exception failure) {
                                    engine.enable(id, false);
                                    throw failure;
                                }
                            }
                            engine.taskCredentials(id, sourceSecret);
                            engine.taskCredentials(targetKey, targetSecret);
                        }
                    } finally {
                        for (char[] secret : new char[][]{left, right, sourceSecret, targetSecret}) {
                            if (secret != null) Arrays.fill(secret, (char) 0);
                        }
                    }
                    return null;
                }

                @Override protected void done() {
                    try { get(); } catch (Exception failure) { error(failure.getCause() == null ? failure : failure.getCause()); }
                    refresh();
                }
            }.execute();
        } catch (Exception failure) { error(failure); }
    }

    private static ConnectionProfile profileById(List<ConnectionProfile> profiles, String id) {
        return profiles.stream().filter(profile -> profile.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(tr("Falta un perfil de conexión guardado en el archivo de migración.")));
    }

    private char[] credentialForKey(String key, ConnectionProfile profile, char[] typed) throws Exception {
        if (typed.length > 0) return typed.clone();
        if (key != null && taskSecrets.has(key)) {
            char[] stored = taskSecrets.load(key);
            if (stored != null) return stored;
        }
        return credentialForTask(null, profile, typed);
    }

    private char[] credentialForTask(ScheduledTasks.Task previous,ConnectionProfile profile,char[] typed)throws Exception{if(typed.length>0)return typed.clone();if(previous!=null&&taskSecrets.has(previous.id())){char[] stored=taskSecrets.load(previous.id());return stored==null?new char[0]:stored;}if(secretStore.has(profile.id())){char[] stored=secretStore.load(profile.id());return stored==null?new char[0]:stored;}try{return engine.credentials(profile.id());}catch(Exception ignored){return new char[0];}}
    static boolean requiresCredentialReentry(String previousStatus,char[] typed,AuthenticationMode mode){return mode==AuthenticationMode.DATABASE&&typed.length==0&&Objects.toString(previousStatus,"").toLowerCase(Locale.ROOT).contains("access denied");}
    static void validateTaskConnection(ConnectionProfile profile,char[] password,String database)throws Exception{ConnectionProfile isolated=new ConnectionProfile(profile.id(),profile.name(),profile.type(),profile.host(),profile.port(),profile.database(),profile.username(),profile.jdbcUrl(),profile.driverClass(),profile.driverJar(),profile.authenticationMode(),profile.ssh(),true);char[] candidate=password.clone();try(JdbcSession session=JdbcSession.open(isolated,candidate)){JdbcDatabaseContext.selectTaskTarget(session, database);}finally{Arrays.fill(candidate,'\0');}}
    static Instant scheduledInstant(Date value){return value.toInstant().atZone(ZoneId.systemDefault()).withSecond(0).withNano(0).toInstant();}
    private static Frequency frequency(int minutes){for(Frequency value:new Frequency[]{ONCE,HOURLY,DAILY,WEEKLY})if(value.minutes()==minutes)return value;return CUSTOM;}
    private void loadDatabases(JComboBox<ConnectionProfile> connection,JComboBox<String> base,JPasswordField password,JButton reload,JLabel status,long[] generation,boolean reportFailure){ConnectionProfile profile=(ConnectionProfile)connection.getSelectedItem();if(profile==null)return;long request=++generation[0];String current=Objects.toString(base.getEditor().getItem(),"").trim();char[] typed=password.getPassword();reload.setEnabled(false);status.setText(tr("Cargando bases disponibles…"));new SwingWorker<List<String>,Void>(){protected List<String> doInBackground()throws Exception{JdbcSession active=activeSessions.apply(profile.id());if(active!=null&&active.isOpen())try(JdbcSession.ReadLease read=active.borrowReadOnly(10_000)){return databaseNames(profile,read.session().connection());}char[] secret;if(typed.length>0)secret=typed;else if(secretStore.has(profile.id())){char[] stored=secretStore.load(profile.id());secret=stored==null?new char[0]:stored;}else secret=engine.credentials(profile.id());try(JdbcSession session=JdbcSession.open(profile,secret)){return databaseNames(profile,session.connection());}finally{Arrays.fill(secret,'\0');}}protected void done(){if(request!=generation[0])return;reload.setEnabled(true);try{List<String> names=get();DefaultComboBoxModel<String> model=new DefaultComboBoxModel<>(names.toArray(String[]::new));base.setModel(model);base.setEditable(true);String choice=contains(names,current)?current:contains(names,profile.database())?profile.database():names.isEmpty()?current:names.get(0);if(choice!=null&&!choice.isBlank()){if(!contains(names,choice))base.addItem(choice);base.setSelectedItem(choice);}status.setText(names.isEmpty()?tr("No se encontraron bases; puedes escribir el nombre."):names.size()+" "+tr("bases disponibles"));}catch(Exception failure){Throwable cause=failure;while(cause.getCause()!=null)cause=cause.getCause();status.setText(tr("No se pudo cargar la lista; puedes escribir la base."));if(reportFailure)error(cause);}}}.execute();}
    static List<String> databaseNames(ConnectionProfile profile, Connection connection) throws SQLException {
        DatabaseType type = profile.type();
        if (type == DatabaseType.POSTGRESQL) {
            String current = connection.getCatalog();
            return current == null || current.isBlank() ? List.of() : List.of(current);
        }
        if (type == DatabaseType.SQLITE) return List.of("main");
        DatabaseMetaData metadata = connection.getMetaData();
        if (type == DatabaseType.H2) {
            String catalog = connection.getCatalog();
            Set<String> schemas = new TreeSet<>();
            try (var rows = metadata.getSchemas()) {
                while (rows.next()) {
                    String schema = rows.getString("TABLE_SCHEM");
                    if (!"INFORMATION_SCHEMA".equals(schema))
                        add(schemas, Objects.equals(schema, catalog) ? JdbcDatabaseContext.quote(schema, type) : schema);
                }
            }
            Set<String> ordered = new LinkedHashSet<>();
            String active = connection.getSchema();
            add(ordered, Objects.equals(active, catalog) && active != null ? JdbcDatabaseContext.quote(active, type) : active);
            ordered.addAll(schemas);
            return List.copyOf(ordered);
        }
        Set<String> names = new TreeSet<>(type == DatabaseType.ORACLE ? Comparator.naturalOrder() : String.CASE_INSENSITIVE_ORDER);
        if (type != DatabaseType.ORACLE) {
            try (ResultSet rows = metadata.getCatalogs()) {
                while (rows.next()) add(names, rows.getString("TABLE_CAT"));
            }
        }
        if (names.isEmpty()) {
            try (ResultSet rows = metadata.getSchemas()) {
                while (rows.next()) add(names, rows.getString("TABLE_SCHEM"));
            }
        }
        if (type != DatabaseType.ORACLE) add(names, profile.database());
        return List.copyOf(names);
    }
    private static void add(Set<String> target,String value){if(value!=null&&!value.isBlank())target.add(value);}
    private static boolean contains(Collection<String> values,String expected){if(expected==null)return false;for(String value:values)if(value.equalsIgnoreCase(expected))return true;return false;}
    private static void field(JPanel form,GridBagConstraints g,int row,String caption,JComponent input){g.gridwidth=1;g.gridy=row;g.gridx=0;g.weightx=0;form.add(new JLabel(tr(caption)),g);g.gridx=1;g.weightx=1;form.add(input,g);}
    private void refreshExternal(){new SwingWorker<ExternalTaskScheduler.Status,Void>(){protected ExternalTaskScheduler.Status doInBackground(){return external.status();}protected void done(){try{var value=get();runnerStatus.setText(tr(value.detail()));installRunner.setText(tr(value.installed()?"Actualizar ejecutor externo":"Activar ejecutor externo"));installRunner.setEnabled(value.supported());removeRunner.setEnabled(value.supported()&&value.installed());runRunner.setEnabled(value.supported()&&value.installed());}catch(Exception failure){runnerStatus.setText(tr("No se pudo comprobar el ejecutor externo."));installRunner.setEnabled(false);removeRunner.setEnabled(false);runRunner.setEnabled(false);}}}.execute();}
    private void externalAction(int action){if(action!=1&&!LicenseGate.ensure(dialogOwner()))return;String question=action==0?tr("Windows comprobará cada minuto si llegó la hora de una tarea, con tu misma cuenta y sin guardar contraseñas en el comando. ¿Activar?"):action==1?tr("Las tareas volverán a ejecutarse solamente cuando AdisDB esté abierto. ¿Desactivar?"):tr("¿Pedir a Windows que compruebe ahora las tareas vencidas?");if(JOptionPane.showConfirmDialog(DialogPosition.owner(dialogOwner()),question,tr("Ejecutor externo"),JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION)return;installRunner.setEnabled(false);removeRunner.setEnabled(false);runRunner.setEnabled(false);new SwingWorker<ExternalTaskScheduler.Result,Void>(){protected ExternalTaskScheduler.Result doInBackground()throws Exception{return action==0?external.install():action==1?external.uninstall():external.runNow();}protected void done(){try{get();JOptionPane.showMessageDialog(DialogPosition.owner(dialogOwner()),tr(action==0?"Ejecutor externo activado. Las tareas se comprobarán cada minuto.":action==1?"Ejecutor externo desactivado.":"Comprobación iniciada."));}catch(Exception failure){Throwable cause=failure;while(cause.getCause()!=null)cause=cause.getCause();error(cause);}finally{refreshExternal();}}}.execute();}
    private void verifyBackup(){JFileChooser chooser=new JFileChooser();chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Respaldo SQL AdisDB","sql"));if(chooser.showOpenDialog(DialogPosition.owner(dialogOwner()))!=JFileChooser.APPROVE_OPTION)return;Path selected=chooser.getSelectedFile().toPath();new SwingWorker<BackupCatalog.Verification,Void>(){protected BackupCatalog.Verification doInBackground()throws Exception{return BackupCatalog.verify(selected);}protected void done(){try{var value=get();JOptionPane.showMessageDialog(DialogPosition.owner(dialogOwner()),value.detail()+"\n"+tr("Base: ")+value.database()+"\nSHA-256: "+value.sha256()+"\n"+tr("Tamaño: ")+value.size(),tr("Verificar respaldo"),value.valid()?JOptionPane.INFORMATION_MESSAGE:JOptionPane.WARNING_MESSAGE);}catch(Exception failure){Throwable cause=failure;while(cause.getCause()!=null)cause=cause.getCause();error(cause);}}}.execute();}
    private void error(Throwable error){JOptionPane.showMessageDialog(DialogPosition.owner(dialogOwner()),error.getMessage(),tr("Tareas programadas"),JOptionPane.ERROR_MESSAGE);}
}
