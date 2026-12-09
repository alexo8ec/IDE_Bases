package com.nexodb.ui;

import com.nexodb.util.*;
import javax.swing.*;
import java.lang.reflect.*;
import java.awt.event.*;
import java.nio.file.*;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class SqlDocumentTest {
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("nexodb-documents-");Path sql=SqlFiles.withExtension(root.resolve("mañana"));equal("mañana.sql",sql.getFileName().toString());
        String text="SELECT 'Mañana 😀';\nDECLARE x INT;\n";String disk=SqlFiles.write(sql,text);equal(text,SqlFiles.read(sql).text());equal(disk,SqlFiles.diskHash(sql));
        Path utf16=root.resolve("utf16.sql");byte[] encoded=text.getBytes(StandardCharsets.UTF_16LE);byte[] bytes=new byte[encoded.length+2];bytes[0]=(byte)255;bytes[1]=(byte)254;System.arraycopy(encoded,0,bytes,2,encoded.length);Files.write(utf16,bytes);equal(text,SqlFiles.read(utf16).text());
        Path draftFile=root.resolve("draft.properties");SqlDraftStore drafts=new SqlDraftStore(draftFile);
        SwingUtilities.invokeAndWait(()->{try{
            QueryPanel panel=new QueryPanel(t->{},b->{},drafts);equal(true,panel.openSqlLoaded(SqlFiles.read(sql)));SqlEditorPane first=editor(panel);equal(false,panel.isDirty(first));
            first.append("-- comentario");equal(true,panel.isDirty(first));String changed=first.getText();invoke(first,"highlight");key(first,KeyEvent.VK_Z,KeyEvent.CTRL_DOWN_MASK);equal(text,first.getText());equal(false,panel.isDirty(first));key(first,KeyEvent.VK_Y,KeyEvent.CTRL_DOWN_MASK);equal(changed,first.getText());
            panel.openNewQuery("SELECT 2;\n");SqlEditorPane second=editor(panel);second.append("year(");equal(true,second.getText().endsWith("YEAR("));key(second,KeyEvent.VK_Z,KeyEvent.CTRL_DOWN_MASK);equal("SELECT 2;\n",second.getText());equal(changed,first.getText());
            second.append("declare ");equal(true,second.getText().endsWith("DECLARE "));key(second,KeyEvent.VK_Z,KeyEvent.CTRL_DOWN_MASK);equal("SELECT 2;\n",second.getText());
            second.append("-- branch");equal(false,second.canRedoEdit());
            second.editAtomically(()->{try{second.getDocument().remove(0,6);second.getDocument().insertString(0,"UPDATE",null);}catch(Exception error){throw new RuntimeException(error);}});key(second,KeyEvent.VK_Z,KeyEvent.CTRL_DOWN_MASK);equal("SELECT 2;\n-- branch",second.getText());
            equal("save-sql",second.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_S,KeyEvent.CTRL_DOWN_MASK)));equal("export-csv",second.getInputMap().get(KeyStroke.getKeyStroke(KeyEvent.VK_E,KeyEvent.CTRL_DOWN_MASK|KeyEvent.SHIFT_DOWN_MASK)));
            equal(true,panel.saveDraftBeforeClose());QueryPanel reopened=new QueryPanel(t->{},b->{},drafts);JTabbedPane tabs=field(reopened,"queryTabs",JTabbedPane.class);tabs.setSelectedIndex(1);equal(changed,editor(reopened).getText());equal(true,reopened.isDirty(editor(reopened)));equal(true,tabs.getTitleAt(1).contains("mañana.sql"));
            editor(reopened).undoEdit();equal(changed,editor(reopened).getText());
        }catch(Exception error){throw new RuntimeException(error);}});
        try(var paths=Files.list(root)){equal(true,paths.noneMatch(p->p.toString().endsWith(".tmp")));}
        verifyLargeFile(root, StandardCharsets.UTF_8, "\ufeff", 32767);
        verifyLargeFile(root, StandardCharsets.UTF_16LE, "\ufeff", 16383);
        verifyLargeFile(root, StandardCharsets.UTF_16BE, "\ufeff", 16383);
        System.out.println("SqlDocumentTest: OK (editor round trip, undo/redo, drafts, large-file routing, full paging and multibyte boundaries)");
    }

    private static void verifyLargeFile(Path root, Charset encoding, String bom, int padding) throws Exception {
        Path sql = Files.createTempFile(root, "large-", ".sql");
        try {
            String block = "x".repeat(padding) + "😀ñ";
            try (var writer = Files.newBufferedWriter(sql, encoding)) {
                writer.write(bom);
                for (int i = 0; i < 520; i++) writer.write(block);
                writer.write("\nSELECT 'última página';\n");
            }
            var opened = new AtomicReference<SqlFiles.Large>();
            var openedOnEdt = new CountDownLatch(1);
            var query = new AtomicReference<QueryPanel>();
            SwingUtilities.invokeAndWait(() -> {
                var panel = new QueryPanel(t -> {}, b -> {}, new SqlDraftStore(root.resolve("large-drafts.properties")));
                query.set(panel);
                panel.setLargeSqlFileHandler(file -> {
                    equal(true, SwingUtilities.isEventDispatchThread());
                    opened.set(file);
                    openedOnEdt.countDown();
                });
                panel.openSqlPath(sql);
            });
            equal(true, openedOnEdt.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> equal(1, query.get().projectQueries().size()));
            SqlFiles.Large file = opened.get();
            equal(sql.toRealPath(), file.path());
            equal(encoding, file.charset());
            equal("x".repeat(padding), file.readPage(0).text());
            equal(true, file.readPage(1).text().startsWith("😀ñ"));
            equal(true, file.readPage(file.pages() - 1).text().endsWith("SELECT 'última página';\n"));
            if (encoding.equals(StandardCharsets.UTF_8)) verifyPreviewPanel(file);
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(bom.getBytes(encoding));
            long end = file.bomBytes();
            for (long index = 0; index < file.pages(); index++) {
                SqlFiles.Page page = file.readPage(index);
                equal(end, page.start());
                equal(true, page.end() - page.start() <= 32771);
                digest.update(page.text().getBytes(encoding));
                end = page.end();
            }
            equal(Files.size(sql), end);
            equal(SqlFiles.diskHash(sql), HexFormat.of().formatHex(digest.digest()));
            Files.writeString(sql, "SELECT 1;", StandardOpenOption.APPEND);
            try {
                file.readPage(0);
                throw new AssertionError("A changed file was still displayed using its old size");
            } catch (java.io.IOException expected) {
                equal(true, Files.size(sql) != file.bytes());
            }
        } finally {
            Files.deleteIfExists(sql);
        }
    }

    private static void verifyPreviewPanel(SqlFiles.Large file) throws Exception {
        var panel = new AtomicReference<LargeSqlFilePanel>();
        var first = new CountDownLatch(1);
        var last = new CountDownLatch(1);
        var restoreFile = new AtomicReference<Path>();
        SwingUtilities.invokeAndWait(() -> {
            panel.set(new LargeSqlFilePanel(file, restoreFile::set));
            JTextArea content = field(panel.get(), "text", JTextArea.class);
            equal(false, content.isEditable());
            content.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent event) {
                    if (content.getText().endsWith("SELECT 'última página';\n")) last.countDown();
                    else first.countDown();
                }
                public void removeUpdate(javax.swing.event.DocumentEvent event) { }
                public void changedUpdate(javax.swing.event.DocumentEvent event) { }
            });
        });
        equal(true, first.await(10, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            equal(false, field(panel.get(), "previous", JButton.class).isEnabled());
            field(panel.get(), "pageNumber", JSpinner.class).setValue(file.pages());
            field(panel.get(), "go", JButton.class).doClick(0);
        });
        equal(true, last.await(10, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            equal(false, field(panel.get(), "next", JButton.class).isEnabled());
            var footer = (JPanel) panel.get().getComponent(2);
            var actions = (JPanel) footer.getComponent(1);
            ((JButton) ((java.awt.BorderLayout) actions.getLayout()).getLayoutComponent(java.awt.BorderLayout.EAST)).doClick(0);
        });
        equal(file.path(), restoreFile.get());
    }
    private static void key(SqlEditorPane editor,int key,int mask){Object name=editor.getInputMap().get(KeyStroke.getKeyStroke(key,mask));editor.getActionMap().get(name).actionPerformed(new ActionEvent(editor,0,name.toString()));}
    private static void invoke(Object target,String name)throws Exception{Method m=target.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(target);}
    private static SqlEditorPane editor(QueryPanel p){return field(p,"editor",SqlEditorPane.class);}
    private static <T>T field(Object obj,String name,Class<T> type){try{Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return type.cast(f.get(obj));}catch(Exception error){throw new RuntimeException(error);}}
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected ["+expected+"] got ["+actual+"]");}
}
