package com.nexodb.ui;

import javax.swing.SwingUtilities;
import javax.swing.Action;
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;

public final class SqlOccurrenceEditingTest {
    public static void main(String[] args) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = new SqlEditorPane();
            editor.restoreText("old old older old");
            editor.setCaretPosition(1);
            Action select = editor.getActionMap().get(editor.getInputMap().get(KeyStroke.getKeyStroke("control D")));
            if (select == null) throw new AssertionError("Ctrl+D is not bound");
            select.actionPerformed(new ActionEvent(editor, 0, ""));
            select.actionPerformed(new ActionEvent(editor, 0, ""));
            select.actionPerformed(new ActionEvent(editor, 0, ""));
            editor.replaceSelection("n");
            require(editor.documentText().equals("n n older n"), "First replacement: " + editor.documentText());
            editor.replaceSelection("ew");
            require(editor.documentText().equals("new new older new"), "Continued typing: " + editor.documentText());
            editor.undoEdit();
            require(editor.documentText().equals("n n older n"), "Undo of all carets");
            editor.redoEdit();
            require(editor.documentText().equals("new new older new"), "Redo of all carets");
            editor.restoreText("x.y x.y x.y");
            editor.select(4, 7);
            select.actionPerformed(new ActionEvent(editor, 0, ""));
            select.actionPerformed(new ActionEvent(editor, 0, ""));
            editor.replaceSelection("field.thing");
            require(editor.documentText().equals("field.thing field.thing field.thing"), "Wrap to first occurrence");
            editor.clearOccurrenceSelections();
            editor.replaceSelection("!");
            require(editor.documentText().equals("field.thing! field.thing field.thing"), "Editing one caret after Escape: " + editor.documentText());
            editor.restoreText("ab ab ab");
            editor.setCaretPosition(0);
            editor.selectNextOccurrence();
            editor.selectNextOccurrence();
            editor.replaceSelection("z");
            require(editor.documentText().equals("z z ab"), "Only selected occurrences change");
            try { editor.getDocument().remove(editor.getCaretPosition() - 1, 1); }
            catch (javax.swing.text.BadLocationException error) { throw new AssertionError(error); }
            require(editor.documentText().equals("  ab"), "Backspace at multiple carets: " + editor.documentText());
        });
        System.out.println("SqlOccurrenceEditingTest: OK");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
