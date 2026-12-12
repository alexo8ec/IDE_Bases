package com.nexodb.ui;

import com.nexodb.db.*;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.function.Consumer;
import com.nexodb.util.StoredObjectFormatStore;
import static com.nexodb.util.I18n.tr;

/** A whole stored-program body is sent as one JDBC statement, without splitting its internal semicolons. */
public final class StoredObjectEditorPanel extends JPanel {
    private final JdbcSession session;private final SchemaItem item;private StoredObjectService.Definition original;
    private final SqlEditorPane editor=new SqlEditorPane();private final JLabel status=new JLabel(" ");
    private final JButton apply=UiLanguage.button("Guardar y aplicar"),format=UiLanguage.button("Formatear SQL"),export=UiLanguage.button("Exportar definición…");
    private String saved;private boolean busy, reloadRequired;private final Consumer<JdbcSession> changed;private final StoredObjectFormatStore formats;private final String formatKey;
    private final JPanel footer=new JPanel(new BorderLayout());
    private java.util.function.BiPredicate<String,String> confirm=(title,text)->Confirmations.ask(this,title,text);
    public StoredObjectEditorPanel(JdbcSession session,SchemaItem item,StoredObjectService.Definition original,Consumer<JdbcSession> changed){
        super(new BorderLayout(6,6));this.session=session;this.item=item;this.original=original;this.changed=changed;formats=StoredObjectFormatStore.configured();formatKey=StoredObjectFormatStore.key(session.profile(),item);
        String serverText=StoredProgramScript.editor(item,original==null?StoredObjectService.template(item):original.sql(),original!=null,session.profile().type());saved=restoreFormat(serverText);
        setName("stored-object-editor:"+formatKey);setBorder(BorderFactory.createEmptyBorder(8,8,8,8));editor.setDialect(session.profile().type());editor.restoreText(saved);editor.setFont(new Font(Font.MONOSPACED,Font.PLAIN,14));
        JPanel top=new JPanel(new BorderLayout(6,6));top.add(new JLabel(item.kind()+" · "+StoredObjectService.qualified(item)),BorderLayout.NORTH);JPanel bar=new JPanel(new FlowLayout(FlowLayout.LEFT));format.setIcon(IconFactory.of(IconFactory.Kind.FORMAT,16));UiLanguage.tooltip(format,UiLanguage.key("Formatear SQL (Ctrl+Shift+F)"));bar.add(apply);bar.add(format);bar.add(export);top.add(bar);JTextArea note=new JTextArea(original==null?tr("Completa la definición y pulsa Guardar y aplicar. Se enviará todo el cuerpo como una única sentencia."):StoredObjectService.replacementNote(session.profile().type(),item.kind()));note.setEditable(false);note.setOpaque(false);note.setLineWrap(true);note.setWrapStyleWord(true);note.setRows(2);top.add(note,BorderLayout.SOUTH);add(top,BorderLayout.NORTH);
        JScrollPane scroll=new JScrollPane(editor);scroll.setRowHeaderView(new SqlLineNumbers(editor));add(scroll);footer.add(status,BorderLayout.NORTH);add(footer,BorderLayout.SOUTH);
        apply.setEnabled(!session.profile().readOnly());apply.addActionListener(e->save());format.addActionListener(e->editor.formatSql());export.addActionListener(e->export());
        editor.getInputMap().put(KeyStroke.getKeyStroke("control S"),"save-object");editor.getActionMap().put("save-object",new AbstractAction(){public void actionPerformed(java.awt.event.ActionEvent e){save();}});
    }
    private void save() {
        if (busy || reloadRequired || !LicenseGate.ensure(this) || !session.isOpen()) return;
        String document = editor.getText();
        var previous = original;
        editor.clearErrors();
        footer.removeAll();
        footer.add(status, BorderLayout.NORTH);
        footer.revalidate();
        StoredProgramScript.Body body;
        try {
            body = StoredProgramScript.body(item, document, previous == null ? "" : previous.sqlMode(), session.profile().type());
        } catch (Exception error) {
            showDiagnostic(error, document, document, 0);
            return;
        }
        setSaving(true);
        new SwingWorker<StoredObjectWriteReview, Void>() {
            @Override protected StoredObjectWriteReview doInBackground() throws Exception {
                return StoredObjectWriteReview.save(session, item, body.sql(), previous);
            }

            @Override protected void done() {
                try {
                    var review = get();
                    String note = previous == null ? "" : StoredObjectService.replacementNote(session.profile().type(), item.kind()) + "\n\n";
                    if (confirm.test("Aplicar definición SQL", session.profile().name() + "\n" + review.target() + "\n\n" + note + document)) {
                        applyReview(review, body, document);
                    } else {
                        setSaving(false);
                    }
                } catch (Exception error) {
                    setSaving(false);
                    showDiagnostic(error.getCause() == null ? error : error.getCause(), body.sql(), document, body.offset());
                }
            }
        }.execute();
    }

    private void applyReview(StoredObjectWriteReview review, StoredProgramScript.Body body, String document) {
        status.setText(tr("Aplicando definición…"));
        new SwingWorker<StoredObjectService.Definition, Void>() {
            @Override protected StoredObjectService.Definition doInBackground() throws Exception {
                review.execute(session, review.target());
                try {
                    return StoredObjectService.read(session, item);
                } catch (java.sql.SQLException unreadable) {
                    // The confirmed write already finished. A failed read must not offer replay.
                    return null;
                }
            }

            @Override protected void done() {
                try {
                    original = get();
                    saved = document;
                    editor.clearErrors();
                    String message = tr("Objeto guardado.");
                    if (original == null) {
                        reloadRequired = true;
                        message = tr("El cambio se aplicó. Vuelve a abrir el objeto para cargar su definición.");
                    } else if (formats != null) {
                        try {
                            formats.save(formatKey, original.hash(), document);
                        } catch (Exception warning) {
                            message = tr("Objeto guardado. No se pudo conservar el formato local.");
                        }
                    }
                    status.setText(message);
                    changed.accept(session);
                } catch (Exception error) {
                    showDiagnostic(error.getCause() == null ? error : error.getCause(), body.sql(), document, body.offset());
                } finally {
                    setSaving(false);
                }
            }
        }.execute();
    }

    private void setSaving(boolean saving) {
        busy = saving;
        apply.setEnabled(!saving && !reloadRequired && !session.profile().readOnly());
        editor.setEditable(!saving);
    }
    private String restoreFormat(String fallback){if(formats==null||original==null)return fallback;try{return formats.load(formatKey,original.hash()).orElse(fallback);}catch(Exception ignored){return fallback;}}
    private void showDiagnostic(Throwable error, String sql, String document, int offset) {
        var diagnostic = SqlDiagnostic.analyze(error, sql, document, offset);
        status.setText(diagnostic.explanation() + (diagnostic.precise() ? " · " + tr("Línea ") + diagnostic.line() : ""));
        if (diagnostic.precise() && document.equals(editor.getText())) {
            editor.markError(diagnostic.line(), diagnostic.column(), diagnostic.explanation());
            editor.goToError(diagnostic.line(), diagnostic.column());
        }
        footer.add(new SqlErrorPanel(diagnostic, () -> {
            if (document.equals(editor.getText())) {
                editor.goToError(diagnostic.line(), diagnostic.column());
            } else {
                status.setText(tr("Cambió la definición SQL. Revisa el error con la nueva versión."));
            }
        }), BorderLayout.CENTER);
        footer.revalidate();
        footer.repaint();
    }
    public void setDraft(String sql){if(original!=null||busy)throw new IllegalStateException("Solo se puede preparar un objeto nuevo.");saved=StoredProgramScript.editor(item,sql,false,session.profile().type());editor.restoreText(saved);}
    void setReplacementDraft(String sql) {
        if (original == null || busy) throw new IllegalStateException("El objeto de destino debe estar cargado.");
        editor.restoreText(StoredProgramScript.editor(item, sql, true, session.profile().type()));
        status.setText(tr("Revisa el borrador antes de aplicar el reemplazo."));
    }
    private void export(){JFileChooser chooser=new JFileChooser();chooser.setSelectedFile(new java.io.File(item.name()+".sql"));if(chooser.showSaveDialog(DialogPosition.owner(this))!=JFileChooser.APPROVE_OPTION)return;Path file=chooser.getSelectedFile().toPath();if(Files.exists(file)&&!confirm.test("Reemplazar archivo",file.toString()))return;try{String text=editor.getText();Files.writeString(file,text.stripLeading().startsWith("DELIMITER")?text:StoredProgramScript.editor(item,text,original!=null,session.profile().type()));status.setText(tr("Definición exportada: ")+file.getFileName());}catch(Exception error){status.setText(error.getMessage());}}
    public boolean canClose(){if(busy){status.setText(tr("Espera a que termine la operación."));return false;}return editor.getText().equals(saved)||JOptionPane.showConfirmDialog(DialogPosition.owner(this),tr("Hay cambios de definición sin aplicar. ¿Descartarlos?"),tr("Cerrar editor"),JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION;}
}
