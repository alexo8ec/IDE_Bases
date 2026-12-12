package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.MigrationService;
import com.nexodb.util.AppSettings;
import com.nexodb.util.AuditLog;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import static com.nexodb.util.I18n.tr;

/** Review-first Database DevOps workspace for versioned SQL migrations. */
public final class MigrationPanel extends JPanel {
    private final JdbcSession session;
    private final Consumer<String> openSql;
    private final Supplier<List<JdbcSession>> availableSessions;
    private final JTextField folder=new JTextField(45);
    private final DefaultTableModel model=new DefaultTableModel(new Object[]{tr("Versión"),tr("Descripción"),tr("Estado"),"SHA-256",tr("Archivo")},0){public boolean isCellEditable(int r,int c){return false;}};
    private final JTable table=new JTable(model);
    private final JTextArea preview=new JTextArea();
    private final JLabel status=new JLabel(" ");
    private final JButton apply=UiLanguage.button("Aplicar pendientes"),rollback=UiLanguage.button("Revertir seleccionada"),validate=UiLanguage.button("Validar plan"),cancel=UiLanguage.button("Cancelar"),refresh=UiLanguage.button("Actualizar");
    private volatile boolean cancelled;
    private SwingWorker<?,?> worker;
    private List<MigrationService.Plan> plan=List.of();

    public MigrationPanel(JdbcSession session,Consumer<String> openSql){
        this(session,openSql,JdbcSession::openSessions);
    }

    public MigrationPanel(JdbcSession session,Consumer<String> openSql,Supplier<List<JdbcSession>> availableSessions){
        super(new BorderLayout(8,8));this.session=session;this.openSql=openSql;setBorder(BorderFactory.createEmptyBorder(10,10,10,10));setName("migration-panel");
        this.availableSessions=availableSessions==null?()->List.of(session):availableSessions;
        folder.setText(AppSettings.get("migrations.folder",Path.of(System.getProperty("user.home"),"AdisDB-Migrations").toString()));
        JToolBar tools=new JToolBar();tools.setFloatable(false);tools.add(new JLabel(tr("Carpeta: ")));tools.add(folder);JButton browse=UiLanguage.button("Elegir…"),create=UiLanguage.button("Nueva migración"),open=UiLanguage.button("Abrir SQL");tools.add(browse);tools.add(refresh);tools.add(create);tools.add(open);tools.addSeparator();tools.add(validate);tools.add(apply);tools.add(rollback);tools.add(cancel);add(tools,BorderLayout.NORTH);
        preview.setEditable(false);preview.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));preview.setName("migration-preview");table.setRowHeight(26);table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);table.getSelectionModel().addListSelectionListener(e->showSelected());
        JSplitPane split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(table),new JScrollPane(preview));split.setResizeWeight(.55);split.setDividerLocation(300);add(split);add(status,BorderLayout.SOUTH);
        browse.addActionListener(e->chooseFolder());refresh.addActionListener(e->reload());create.addActionListener(e->createMigration());validate.addActionListener(e->validatePlan());open.addActionListener(e->{MigrationService.Plan selected=selected();if(selected!=null&&selected.migration()!=null)try{openSql.accept(Files.readString(selected.migration().file()));}catch(Exception error){showError(error);}});apply.addActionListener(e->migrate());rollback.addActionListener(e->rollbackSelected());cancel.addActionListener(e->{cancelled=true;if(worker!=null)worker.cancel(true);});cancel.setEnabled(false);rollback.setEnabled(false);reload();
    }

    public JdbcSession origin(){return session;}
    public void disposePanel(){cancelled=true;if(worker!=null)worker.cancel(true);}

    private Path folder(){return Path.of(folder.getText().trim()).toAbsolutePath().normalize();}
    private void chooseFolder(){JFileChooser chooser=new JFileChooser(folder().toFile());chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);if(chooser.showOpenDialog(DialogPosition.owner(this))==JFileChooser.APPROVE_OPTION){folder.setText(chooser.getSelectedFile().getAbsolutePath());reload();}}
    private MigrationService.Plan selected(){int row=table.getSelectedRow();return row<0?null:plan.get(table.convertRowIndexToModel(row));}
    private void showSelected(){MigrationService.Plan item=selected();if(item==null){preview.setText("");rollback.setEnabled(false);return;}StringBuilder text=new StringBuilder();text.append("Estado: ").append(item.detail()).append('\n');if(item.history()!=null)text.append("Aplicada: ").append(item.history().installedOn()).append(" · ").append(item.history().executionMs()).append(" ms · ").append(item.history().installedBy()).append('\n');if(item.migration()!=null){text.append("Reversible: ").append(item.migration().rollbackFile()==null?"No · crea "+item.migration().file().getFileName().toString().replaceFirst("(?i)\\.sql$",".down.sql"):item.migration().rollbackFile().getFileName()).append('\n');try{text.append("\n").append(Files.readString(item.migration().file()));if(item.migration().rollbackFile()!=null)text.append("\n\n-- ROLLBACK (.down.sql)\n").append(Files.readString(item.migration().rollbackFile()));}catch(Exception error){text.append("\n").append(error.getMessage());}}preview.setText(text.toString());preview.setCaretPosition(0);rollback.setEnabled(item.status()==MigrationService.Status.APPLIED&&item.migration()!=null&&item.migration().rollbackFile()!=null);}
    private void reload() { run("", session, null); }

    private void run(String environment, JdbcSession target, String review) {
        if (worker != null && !worker.isDone()) return;
        boolean applying = review != null;
        Path root = folder();
        AppSettings.put("migrations.folder", root.toString());
        cancelled = false;
        busy(true);
        status.setText(tr(applying ? "Aplicando migraciones…" : "Leyendo historial y migraciones…"));
        worker = new SwingWorker<Object, Void>() {
            @Override protected Object doInBackground() throws Exception {
                if (!applying) return MigrationService.plan(session.connection(), session.profile().type(), root);
                if (target == null || !target.isOpen()) {
                    throw new SQLException("La conexión destino ya no está disponible; vuelve a abrirla y revisa el despliegue.");
                }
                return MigrationService.migrate(target.connection(), target.profile().type(), root,
                        () -> cancelled || isCancelled(), environment, review);
            }

            @Override protected void done() {
                try {
                    Object value = get();
                    if (value instanceof MigrationService.Result result) {
                        AuditLog.configured().record("MIGRATION_APPLY", target.profile().name(), root + " · ambiente=" + environment,
                                "OK", result.versions().toString());
                        status.setText(tr("Migraciones aplicadas: ") + result.applied() + " · " + result.executionMs()
                                + " ms · " + environment + " · " + target.profile().name());
                        reloadAfterApply();
                    } else {
                        loadPlan((List<MigrationService.Plan>) value);
                    }
                } catch (Exception error) {
                    Throwable cause = error;
                    while (cause.getCause() != null) cause = cause.getCause();
                    if (applying) {
                        String outcome = cause instanceof CancellationException ? "CANCELLED"
                                : cause instanceof MigrationService.TargetReviewException ? "REVISION_DESTINO" : "FAILED";
                        AuditLog.configured().record("MIGRATION_APPLY", target.profile().name(), root + " · ambiente=" + environment,
                                outcome, cause.getClass().getSimpleName());
                    }
                    if (cause instanceof CancellationException) status.setText(tr("Operación cancelada."));
                    else showError(cause);
                } finally {
                    busy(false);
                }
            }

            private void reloadAfterApply() {
                SwingUtilities.invokeLater(MigrationPanel.this::reload);
            }
        };
        worker.execute();
    }
    private void migrate(){long pending=plan.stream().filter(item->item.status()==MigrationService.Status.PENDING).count();List<MigrationService.Plan> blocked=plan.stream().filter(item->item.status()==MigrationService.Status.FAILED&&item.detail()!=null&&item.detail().toLowerCase(java.util.Locale.ROOT).contains("aprobación")).toList();if(pending==0){if(!blocked.isEmpty()){String detail=blocked.stream().map(item->item.migration()==null?item.detail():item.migration().version()+" · "+item.detail()).collect(java.util.stream.Collectors.joining("\n"));JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("La aplicación está bloqueada hasta validar el sandbox:\n")+detail,tr("Aprobación requerida"),JOptionPane.WARNING_MESSAGE);status.setText(tr("Aprobación requerida antes de aplicar migraciones."));}else JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("No hay migraciones pendientes."));return;}if(!LicenseGate.ensure(this))return;List<MigrationService.Plan> pendingItems=plan.stream().filter(item->item.status()==MigrationService.Status.PENDING).toList();List<JdbcSession> targets;try{targets=new ArrayList<>(availableSessions.get());}catch(Exception ignored){targets=List.of(session);}MigrationDeploymentDialog.Decision decision=MigrationDeploymentDialog.show(this,session,folder(),pendingItems,targets);if(decision.accepted()){JdbcSession target=decision.targetSession()==null?session:decision.targetSession();status.setText(tr("Revalidando el destino antes de ejecutar…")+" "+decision.environment());run(decision.environment(),target,decision.review());}}
    private void validatePlan(){try{MigrationService.Validation validation=MigrationService.validate(plan);StringBuilder text=new StringBuilder(validation.summary()).append("\n\n");if(validation.issues().isEmpty())text.append("No se encontraron problemas de orden ni dependencias.\n");else for(MigrationService.ValidationIssue issue:validation.issues())text.append(issue.severity()).append(" · ").append(issue.version()).append(" · ").append(issue.message()).append('\n');preview.setText(text.toString());preview.setCaretPosition(0);status.setText(validation.summary());}catch(Exception error){showError(error);}}
    private void rollbackSelected(){MigrationService.Plan item=selected();if(item==null||item.migration()==null||item.migration().rollbackFile()==null||item.status()!=MigrationService.Status.APPLIED){JOptionPane.showMessageDialog(DialogPosition.owner(this),tr("Selecciona una migración aplicada que tenga archivo .down.sql."),tr("Reversión segura"),JOptionPane.INFORMATION_MESSAGE);return;}if(!LicenseGate.ensure(this))return;if(JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("Se revertirá ")+item.migration().version()+tr(" en ")+session.profile().name()+". Esta acción ejecutará el archivo .down.sql dentro de una transacción cuando el motor lo permita.",tr("Revertir migración"),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;Path root=folder();cancelled=false;busy(true);status.setText(tr("Revirtiendo migración…"));worker=new SwingWorker<MigrationService.RollbackResult,Void>(){protected MigrationService.RollbackResult doInBackground()throws Exception{return MigrationService.rollback(session.connection(),session.profile().type(),root,item.migration().version(),()->cancelled||isCancelled());}protected void done(){try{MigrationService.RollbackResult result=get();status.setText(tr("Migración revertida: ")+result.version()+" · "+result.executionMs()+" ms");loadPlan(MigrationService.plan(session.connection(),session.profile().type(),root));}catch(Exception error){Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();showError(cause);}finally{busy(false);}}};worker.execute();}
    private void loadPlan(List<MigrationService.Plan> value){plan=value;model.setRowCount(0);for(var item:value){var migration=item.migration();model.addRow(new Object[]{migration==null?item.history().version():migration.version(),migration==null?item.history().description():migration.description(),tr(item.status().name()),migration==null?item.history().checksum():migration.checksum(),migration==null?item.history().script():migration.script()});}if(!value.isEmpty())table.setRowSelectionInterval(0,0);long pending=value.stream().filter(item->item.status()==MigrationService.Status.PENDING).count(),applied=value.stream().filter(item->item.status()==MigrationService.Status.APPLIED).count(),blocked=value.stream().filter(item->item.status()==MigrationService.Status.FAILED).count();status.setText(pending+tr(" pendientes · ")+applied+tr(" aplicadas")+(blocked==0?"":" · "+blocked+tr(" bloqueadas")));}
    private void createMigration(){try{Files.createDirectories(folder());String description=JOptionPane.showInputDialog(DialogPosition.owner(this),tr("Descripción breve de la migración:"),"cambio_esquema");if(description==null)return;String safe=description.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+","_").replaceAll("^_+|_+$","");if(safe.isBlank())throw new IllegalArgumentException(tr("Escribe una descripción válida."));String version=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));Path file=folder().resolve("V"+version+"__"+safe+".sql"),down=folder().resolve("V"+version+"__"+safe+".down.sql");Files.writeString(file,"-- Migración "+version+" · "+description.trim()+"\n-- Revisa y prueba este SQL antes de aplicarlo.\n\n",java.nio.charset.StandardCharsets.UTF_8);Files.writeString(down,"-- Rollback "+version+" · completa las sentencias inversas y revísalas.\n\n",java.nio.charset.StandardCharsets.UTF_8);openSql.accept(Files.readString(file));reload();}catch(Exception error){showError(error);}}
    private void busy(boolean value){refresh.setEnabled(!value);apply.setEnabled(!value);validate.setEnabled(!value);rollback.setEnabled(!value&&selected()!=null&&selected().status()==MigrationService.Status.APPLIED&&selected().migration()!=null&&selected().migration().rollbackFile()!=null);folder.setEnabled(!value);cancel.setEnabled(value);}
    private void showError(Throwable error){status.setText(error.getMessage());JOptionPane.showMessageDialog(DialogPosition.owner(this),error.getMessage(),tr("Migraciones versionadas"),JOptionPane.ERROR_MESSAGE);}
}
