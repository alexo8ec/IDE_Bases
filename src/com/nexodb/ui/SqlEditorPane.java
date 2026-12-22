package com.nexodb.ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.*;
import javax.swing.undo.*;
import java.awt.event.*;
import java.awt.*;
import com.formdev.flatlaf.util.UIScale;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlFormatter;
import com.nexodb.util.SqlKeywordHelp;
import com.nexodb.util.SqlVocabulary;
import java.util.Locale;
import java.util.Set;

/** Lightweight SQL editor with keyword casing and syntax colors. */
public final class SqlEditorPane extends JTextPane {
    private long textRevision;
    long textRevision() { return textRevision; }
    private final java.util.Map<Integer,String> errors=new java.util.TreeMap<>();private final java.util.List<Object> errorHighlights=new java.util.ArrayList<>();
    public java.util.Map<Integer,String> errorLines(){return java.util.Map.copyOf(errors);}
    String documentText() {
        try { return getDocument().getText(0, getDocument().getLength()); }
        catch (BadLocationException error) { throw new IllegalStateException(error); }
    }
    public void clearErrors(){for(Object tag:errorHighlights)getHighlighter().removeHighlight(tag);errorHighlights.clear();errors.clear();firePropertyChange("sqlErrors",false,true);repaint();}
    public void markError(int line, int column, String message) {
        var root = getDocument().getDefaultRootElement();
        line = Math.max(1, Math.min(line, root.getElementCount()));
        var element = root.getElement(line - 1);
        var painter = new DefaultHighlighter.DefaultHighlightPainter(null) {
            @Override public Color getColor() { return ThemeManager.editorColor(0xFFE0E0, 0x66343D); }
        };
        try {
            errorHighlights.add(getHighlighter().addHighlight(element.getStartOffset(),
                    Math.min(getDocument().getLength(), element.getEndOffset()), painter));
        } catch (BadLocationException ignored) {}
        errors.put(line, message);
        firePropertyChange("sqlErrors", false, true);
        repaint();
    }
    public void goToError(int line,int column){var root=getDocument().getDefaultRootElement();var element=root.getElement(Math.max(0,Math.min(root.getElementCount()-1,line-1)));setCaretPosition(Math.max(element.getStartOffset(),Math.min(getDocument().getLength(),Math.min(element.getEndOffset()-1,element.getStartOffset()+Math.max(0,column-1)))));requestFocusInWindow();try{var rect=modelToView2D(getCaretPosition());if(rect!=null)scrollRectToVisible(rect.getBounds());}catch(BadLocationException ignored){}}
    void goToRange(int start, int end) {
        setCaretPosition(end);
        moveCaretPosition(start);
        requestFocusInWindow();
        try {
            var bounds = modelToView2D(start);
            if (bounds != null) scrollRectToVisible(bounds.getBounds());
        } catch (BadLocationException ignored) {}
    }
    @Override public String getToolTipText(MouseEvent event){
        int at=viewToModel2D(event.getPoint());
        if(at<0)return null;
        String error=errors.get(getDocument().getDefaultRootElement().getElementIndex(at)+1);
        if(error!=null)return error;
        String word=wordAt(at);
        String help=SqlKeywordHelp.tooltip(word,dialect);
        return help==null?super.getToolTipText(event):help;
    }
    private String wordAt(int position){
        String text=getText();
        if(text.isEmpty())return "";
        int at=Math.min(Math.max(0,position),text.length()-1);
        if(!isWord(text.charAt(at))&&at>0&&isWord(text.charAt(at-1)))at--;
        if(!isWord(text.charAt(at)))return "";
        int start=at,end=at+1;
        while(start>0&&isWord(text.charAt(start-1)))start--;
        while(end<text.length()&&isWord(text.charAt(end)))end++;
        return text.substring(start,end);
    }
    private Set<String> keywords = SqlVocabulary.base();
    private DatabaseType dialect = DatabaseType.GENERIC;

    public void setKeywords(Set<String> words) { keywords=Set.copyOf(words);highlightTimer.restart(); }
    public void setDialect(DatabaseType value) { dialect=value==null?DatabaseType.GENERIC:value; }

    private final Style defaultStyle;
    private final Style keywordStyle;
    private final Style stringStyle;
    private final Style commentStyle;
    private final Style numberStyle;
    private final Style identifierStyle;
    private final Timer highlightTimer;
    private boolean highlighting;
    private boolean restoring, replaying;
    private int editDepth;
    private CompoundEdit compound;
    private boolean compoundChanged;
    private final UndoManager undo = new UndoManager();
    private Runnable undoStateChanged=()->{};
    private record Occurrence(int start, int end) {}
    private final java.util.List<Occurrence> occurrences = new java.util.ArrayList<>();
    private final java.util.List<Object> occurrenceHighlights = new java.util.ArrayList<>();
    private String occurrenceText;
    private boolean wholeOccurrence, changingOccurrences;

    public SqlEditorPane() {
        StyledDocument document = getStyledDocument();
        ToolTipManager.sharedInstance().registerComponent(this);
        document.addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { textChanged(); }
            @Override public void removeUpdate(DocumentEvent event) { textChanged(); }
            @Override public void changedUpdate(DocumentEvent event) {}
        });
        defaultStyle = addStyle("default", null);
        StyleConstants.setFontFamily(defaultStyle,Font.MONOSPACED);
        int editorFontSize = Math.round(14 * UIScale.getZoomFactor());
        StyleConstants.setFontSize(defaultStyle, editorFontSize);
        StyleConstants.setBold(defaultStyle, false);
        StyleConstants.setItalic(defaultStyle, false);
        keywordStyle = addStyle("keyword", defaultStyle);
        StyleConstants.setBold(keywordStyle, true);
        stringStyle = addStyle("string", defaultStyle);
        commentStyle = addStyle("comment", defaultStyle);
        StyleConstants.setItalic(commentStyle, true);
        numberStyle = addStyle("number", defaultStyle);
        identifierStyle = addStyle("identifier", defaultStyle);
        ((AbstractDocument) document).setDocumentFilter(new KeywordFilter());
        highlightTimer = new Timer(90, event -> highlight());
        highlightTimer.setRepeats(false);
        document.addDocumentListener(new DocumentListener() {
            private void changed() { if (!highlighting) highlightTimer.restart(); }
            @Override public void insertUpdate(DocumentEvent e) { changed(); }
            @Override public void removeUpdate(DocumentEvent e) { changed(); }
            @Override public void changedUpdate(DocumentEvent e) { changed(); }
        });
        undo.setLimit(1000);
        document.addUndoableEditListener(event->{
            if(highlighting||restoring||replaying||event.getEdit() instanceof DocumentEvent change&&change.getType()==DocumentEvent.EventType.CHANGE)return;
            if(compound!=null){compound.addEdit(event.getEdit());compoundChanged=true;}else{undo.addEdit(event.getEdit());undoStateChanged.run();}
        });
        bindUndo(KeyEvent.CTRL_DOWN_MASK);
        if(!GraphicsEnvironment.isHeadless())bindUndo(Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        bindFormat(KeyEvent.CTRL_DOWN_MASK);
        if(!GraphicsEnvironment.isHeadless())bindFormat(Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        bindOccurrences(KeyEvent.CTRL_DOWN_MASK);
        if (!GraphicsEnvironment.isHeadless()) bindOccurrences(Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        addCaretListener(event -> {
            if (!changingOccurrences && hasOccurrenceSelections()) {
                var primary = occurrences.get(occurrences.size() - 1);
                if (getSelectionStart() != primary.start() || getSelectionEnd() != primary.end())
                    clearOccurrenceSelections();
            }
        });
        addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { clearOccurrenceSelections(); }
        });
        refreshPalette();
    }

    private void bindOccurrences(int mask) {
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_D, mask), "select-next-occurrence");
        getActionMap().put("select-next-occurrence", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { selectNextOccurrence(); }
        });
    }

    boolean hasOccurrenceSelections() { return !occurrences.isEmpty(); }

    boolean clearOccurrenceSelections() {
        if (!hasOccurrenceSelections()) return false;
        occurrences.clear();
        occurrenceText = null;
        removeOccurrenceHighlights();
        return true;
    }

    void selectNextOccurrence() {
        if (!isEditable()) return;
        String value = documentText();
        if (occurrenceText == null) {
            clearOccurrenceSelections();
            int start = getSelectionStart(), end = getSelectionEnd();
            boolean selected = end > start;
            if (!selected) {
                while (start > 0 && isWord(value.charAt(start - 1))) start--;
                while (end < value.length() && isWord(value.charAt(end))) end++;
                if (start == end) return;
            }
            occurrenceText = value.substring(start, end);
            wholeOccurrence = occurrenceText.chars().allMatch(c -> isWord((char)c))
                    && wordBoundary(value, start, end);
            occurrences.add(new Occurrence(start, end));
            if (!selected) {
                selectPrimaryOccurrence();
                return;
            }
        }
        var primary = occurrences.get(occurrences.size() - 1);
        int start = value.indexOf(occurrenceText, primary.end());
        boolean wrapped = false;
        while (true) {
            if (start < 0) {
                if (wrapped) return;
                wrapped = true;
                start = value.indexOf(occurrenceText);
                continue;
            }
            int end = start + occurrenceText.length();
            if (wrapped && start >= primary.end()) return;
            final int matchStart = start;
            if ((!wholeOccurrence || wordBoundary(value, start, end)) && occurrences.stream()
                    .noneMatch(range -> range.start() < end && matchStart < range.end())) {
                occurrences.add(new Occurrence(start, end));
                selectPrimaryOccurrence();
                return;
            }
            start = value.indexOf(occurrenceText, start + 1);
        }
    }

    private static boolean wordBoundary(String text, int start, int end) {
        return (start == 0 || !isWord(text.charAt(start - 1)))
                && (end == text.length() || !isWord(text.charAt(end)));
    }

    private void selectPrimaryOccurrence() {
        var primary = occurrences.get(occurrences.size() - 1);
        changingOccurrences = true;
        try {
            select(primary.start(), primary.end());
            paintOccurrenceHighlights();
            var location = modelToView2D(primary.end());
            if (location != null) scrollRectToVisible(location.getBounds());
        } catch (BadLocationException ignored) {
            clearOccurrenceSelections();
        } finally {
            changingOccurrences = false;
        }
    }

    private void removeOccurrenceHighlights() {
        occurrenceHighlights.forEach(tag -> getHighlighter().removeHighlight(tag));
        occurrenceHighlights.clear();
    }

    private void paintOccurrenceHighlights() throws BadLocationException {
        removeOccurrenceHighlights();
        var selectionPainter = new DefaultHighlighter.DefaultHighlightPainter(null) {
            @Override public Color getColor() { return ThemeManager.editorColor(0xCCDDFB, 0x51547B); }
        };
        Highlighter.HighlightPainter caretPainter = (graphics, start, end, bounds, component) -> {
            try {
                var caret = component.modelToView2D(start);
                if (caret == null) return;
                graphics.setColor(component.getCaretColor());
                graphics.fillRect((int) caret.getX(), (int) caret.getY(), 2, (int) caret.getHeight());
            } catch (BadLocationException ignored) {}
        };
        for (int i = 0; i < occurrences.size() - 1; i++) {
            var range = occurrences.get(i);
            occurrenceHighlights.add(getHighlighter().addHighlight(range.start(), range.end(),
                    range.start() == range.end() ? caretPainter : selectionPainter));
        }
    }

    private boolean editOccurrences(DocumentFilter.FilterBypass fb, int offset, int length, String text,
                                    AttributeSet attrs) throws BadLocationException {
        if (changingOccurrences || !hasOccurrenceSelections()) return false;
        if (occurrences.size() == 1) { clearOccurrenceSelections(); return false; }
        var primary = occurrences.get(occurrences.size() - 1);
        int relative = offset - primary.start();
        int selected = primary.end() - primary.start();
        if (selected > 0 ? relative != 0 || length != selected
                : (relative != 0 && !(text.isEmpty() && relative == -length))) {
            clearOccurrenceSelections();
            return false;
        }
        var sorted = occurrences.stream().sorted(java.util.Comparator.comparingInt(Occurrence::start)).toList();
        int previousEnd = -1;
        for (var range : sorted) {
            int start = range.start() + relative;
            if (start < 0 || start < previousEnd || start + length > fb.getDocument().getLength()) return true;
            previousEnd = start + length;
        }
        changingOccurrences = true;
        try {
            int delta = text.length() - length;
            var updated = new java.util.HashMap<Occurrence, Occurrence>();
            for (int i = sorted.size() - 1; i >= 0; i--) {
                var range = sorted.get(i);
                int start = range.start() + relative;
                fb.replace(start, length, text, attrs);
                int caret = start + text.length() + delta * i;
                updated.put(range, new Occurrence(caret, caret));
            }
            var next = new java.util.LinkedHashSet<Occurrence>();
            for (var range : occurrences) {
                var caret = updated.get(range);
                next.remove(caret);
                next.add(caret);
            }
            occurrences.clear();
            occurrences.addAll(next);
            occurrenceText = null;
            setCaretPosition(occurrences.get(occurrences.size() - 1).end());
            paintOccurrenceHighlights();
            return true;
        } finally {
            changingOccurrences = false;
        }
    }

    private void textChanged() {
        textRevision++;
        clearErrors();
        firePropertyChange("sqlTextRevision", textRevision - 1, textRevision);
    }
    private void bindUndo(int mask){
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Z,mask),"sql-undo");
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Y,mask),"sql-redo");
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Z,mask|KeyEvent.SHIFT_DOWN_MASK),"sql-redo");
        getActionMap().put("sql-undo",new AbstractAction(){public void actionPerformed(ActionEvent e){undoEdit();}});
        getActionMap().put("sql-redo",new AbstractAction(){public void actionPerformed(ActionEvent e){redoEdit();}});
    }
    private void bindFormat(int mask){
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_F,mask|KeyEvent.SHIFT_DOWN_MASK),"format-sql");
        getActionMap().put("format-sql",new AbstractAction(){public void actionPerformed(ActionEvent e){formatSql();}});
    }

    void refreshPalette() {
        Color fg = ThemeManager.editorColor(0x19243A, 0xEBEEF9);
        boolean changed = !fg.equals(StyleConstants.getForeground(defaultStyle));
        StyleConstants.setForeground(defaultStyle, fg);
        StyleConstants.setForeground(keywordStyle, ThemeManager.editorColor(0x443CB1, 0xB8ADFF));
        StyleConstants.setForeground(stringStyle, ThemeManager.editorColor(0x087558, 0x7CD7AE));
        StyleConstants.setForeground(commentStyle, ThemeManager.editorColor(0x596881, 0xA3AAC2));
        StyleConstants.setForeground(numberStyle, ThemeManager.editorColor(0x763CB2, 0xE2B1E6));
        StyleConstants.setForeground(identifierStyle, ThemeManager.editorColor(0x087489, 0x89D8EA));
        setBackground(ThemeManager.editorCanvas());
        setForeground(fg);
        setCaretColor(fg);
        setSelectionColor(ThemeManager.editorColor(0xD9DFFB, 0x45476D));
        setSelectedTextColor(fg);
        // The document has copies of the old run attributes.
        if (changed && getDocument().getLength() > 0) {
            highlightTimer.stop();
            highlight();
        }
        firePropertyChange("sqlPalette", false, true);
        repaint();
    }

    /** Formats the selection when complete, otherwise the whole document, as one undoable edit. */
    public boolean formatSql(){
        if(!isEditable())return false;
        int start=getSelectionStart(),end=getSelectionEnd();boolean selection=end>start;
        String original=selection?getSelectedText():getText();
        String formatted=selection?SqlFormatter.formatSelection(original,dialect):SqlFormatter.format(original,dialect);
        if(formatted==null||formatted.equals(original))return false;
        int replaceStart=selection?start:0,replaceEnd=selection?end:getDocument().getLength();
        editAtomically(()->{
            select(replaceStart,replaceEnd);
            replaceSelection(formatted);
            if(selection)select(replaceStart,replaceStart+formatted.length());
            else setCaretPosition(Math.min(replaceStart+formatted.length(),getDocument().getLength()));
        });
        highlightTimer.restart();
        return true;
    }
    public void onUndoStateChanged(Runnable listener){undoStateChanged=listener==null?()->{}:listener;}
    public boolean canUndoEdit(){return undo.canUndo();}
    public boolean canRedoEdit(){return undo.canRedo();}
    public void undoEdit(){clearOccurrenceSelections();if(undo.canUndo()){replaying=true;try{undo.undo();}finally{replaying=false;highlightTimer.restart();undoStateChanged.run();}}}
    public void redoEdit(){clearOccurrenceSelections();if(undo.canRedo()){replaying=true;try{undo.redo();}finally{replaying=false;highlightTimer.restart();undoStateChanged.run();}}}
    public void editAtomically(Runnable action){beginEdit();try{action.run();}finally{endEdit();}}
    private void beginEdit(){if(editDepth++==0){compound=new CompoundEdit();compoundChanged=false;}}
    private void endEdit(){if(--editDepth==0){compound.end();if(compoundChanged&&!restoring&&!replaying)undo.addEdit(compound);compound=null;undoStateChanged.run();}}

    @Override public void updateUI() {
        super.updateUI();
        if (defaultStyle != null) refreshPalette();
    }

    public void append(String text) {
        try { getDocument().insertString(getDocument().getLength(), text, null); }
        catch (BadLocationException ignored) {}
    }

    public void setTabSize(int columns) {
        int width = Math.max(1, columns) * getFontMetrics(getFont()).charWidth(' ');
        TabStop[] stops = new TabStop[40];
        for (int i = 0; i < stops.length; i++) stops[i] = new TabStop((i + 1) * width);
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setTabSet(attributes, new TabSet(stops));
        getStyledDocument().setParagraphAttributes(0, getDocument().getLength(), attributes, false);
    }

    public void setLineWrap(boolean ignored) { }

    @Override public boolean getScrollableTracksViewportWidth() {
        Container parent = getParent();
        return parent == null || getUI().getPreferredSize(this).width <= parent.getSize().width;
    }

    @Override public void setSize(Dimension size) {
        if (getParent() != null && size.width < getParent().getSize().width) size.width = getParent().getSize().width;
        super.setSize(size);
    }

    private void highlight() {
        String text = getText();
        StyledDocument doc = getStyledDocument();
        highlighting = true;
        try {
            doc.setCharacterAttributes(0, text.length(), defaultStyle, true);
            int i = 0;
            while (i < text.length()) {
                char c = text.charAt(i);
                if ((c == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') || c == '#') {
                    int end = text.indexOf('\n', i); if (end < 0) end = text.length();
                    doc.setCharacterAttributes(i, end - i, commentStyle, true); i = end; continue;
                }
                if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                    int end = text.indexOf("*/", i + 2); end = end < 0 ? text.length() : end + 2;
                    doc.setCharacterAttributes(i, end - i, commentStyle, true); i = end; continue;
                }
                if (c == '\'' || c == '"') {
                    int end = quotedEnd(text, i, c);
                    doc.setCharacterAttributes(i, end - i, stringStyle, true); i = end; continue;
                }
                if (c == '`' || c == '[') {
                    int end = quotedEnd(text, i, c=='['?']':c);
                    doc.setCharacterAttributes(i, end - i, identifierStyle, true); i = end; continue;
                }
                if (Character.isDigit(c)) {
                    int end = i + 1; while (end < text.length() && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '.')) end++;
                    doc.setCharacterAttributes(i, end - i, numberStyle, true); i = end; continue;
                }
                if (isWord(c)) {
                    int end = i + 1; while (end < text.length() && isWord(text.charAt(end))) end++;
                    if (keywords.contains(text.substring(i, end).toUpperCase(Locale.ROOT))) doc.setCharacterAttributes(i, end - i, keywordStyle, true);
                    i = end; continue;
                }
                i++;
            }
        } finally {
            highlighting = false;
        }
    }

    private static int quotedEnd(String text, int start, char quote) {
        int i = start + 1;
        while (i < text.length()) {
            if (text.charAt(i) == '\\') { i += 2; continue; }
            if (text.charAt(i) == quote) {
                if (i + 1 < text.length() && text.charAt(i + 1) == quote) { i += 2; continue; }
                return i + 1;
            }
            i++;
        }
        return text.length();
    }

    private static boolean isWord(char c) { return Character.isLetterOrDigit(c) || c == '_' || c == '$'; }

    public void restoreText(String text){
        clearOccurrenceSelections();
        AbstractDocument document=(AbstractDocument)getDocument();DocumentFilter filter=document.getDocumentFilter();
        restoring=true;try{document.setDocumentFilter(null);setText(text);}finally{document.setDocumentFilter(filter);restoring=false;undo.discardAllEdits();undoStateChanged.run();}
    }

    private final class KeywordFilter extends DocumentFilter {
        @Override public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr) throws BadLocationException {
            beginEdit();try{if (!editOccurrences(fb, offset, 0, string == null ? "" : string, attr)) { fb.insertString(offset, string, attr);normalize(fb, offset + (string == null ? 0 : string.length()), string); }}finally{endEdit();}
        }
        @Override public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
            beginEdit();try{if (!editOccurrences(fb, offset, length, text == null ? "" : text, attrs)) { fb.replace(offset, length, text, attrs);normalize(fb, offset + (text == null ? 0 : text.length()), text); }}finally{endEdit();}
        }
        @Override public void remove(FilterBypass fb,int offset,int length)throws BadLocationException{beginEdit();try{if (!editOccurrences(fb, offset, length, "", null)) fb.remove(offset,length);}finally{endEdit();}}
        private void normalize(FilterBypass fb, int caret, String inserted) throws BadLocationException {
            if (inserted == null || inserted.isEmpty() || isWord(inserted.charAt(inserted.length() - 1))) return;
            Document doc = fb.getDocument();
            String value = doc.getText(0, doc.getLength());
            int end = Math.min(caret, value.length());
            while (end > 0 && !isWord(value.charAt(end - 1))) end--;
            int start = end; while (start > 0 && isWord(value.charAt(start - 1))) start--;
            if (start == end || !isCode(value, start)) return;
            String word = value.substring(start, end);
            String upper = word.toUpperCase(Locale.ROOT);
            if (keywords.contains(upper) && !word.equals(upper)) fb.replace(start, end - start, upper, null);
        }
    }

    private static boolean isCode(String text, int position) {
        boolean single = false, doub = false, backtick = false, bracket = false, line = false, block = false;
        for (int i = 0; i < position; i++) {
            char c = text.charAt(i), next = i + 1 < position ? text.charAt(i + 1) : '\0';
            if (line) { if (c == '\n') line = false; continue; }
            if (block) { if (c == '*' && next == '/') { block = false; i++; } continue; }
            if (single) { if (c == '\\') i++; else if (c == '\'') single = false; continue; }
            if (doub) { if (c == '\\') i++; else if (c == '"') doub = false; continue; }
            if (backtick) { if (c == '`') backtick = false; continue; }
            if (bracket) { if (c == ']') { if(next==']')i++;else bracket=false; } continue; }
            if (c == '-' && next == '-') { line = true; i++; }
            else if (c == '#') line = true;
            else if (c == '/' && next == '*') { block = true; i++; }
            else if (c == '\'') single = true;
            else if (c == '"') doub = true;
            else if (c == '`') backtick = true;
            else if (c == '[') bracket = true;
        }
        return !single && !doub && !backtick && !bracket && !line && !block;
    }
}
