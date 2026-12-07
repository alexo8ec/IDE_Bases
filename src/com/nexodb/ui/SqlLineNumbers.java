package com.nexodb.ui;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

final class SqlLineNumbers extends JComponent {
    private final SqlEditorPane editor;
    SqlLineNumbers(SqlEditorPane editor){
        this.editor=editor;
        setFont(editor.getFont());
        editor.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){refresh();}
            public void removeUpdate(DocumentEvent e){refresh();}
            public void changedUpdate(DocumentEvent e){refresh();}
        });
        editor.addCaretListener(e->repaint());
        editor.addPropertyChangeListener("sqlErrors",e->repaint());
        editor.addPropertyChangeListener("sqlPalette", e -> repaint());
        editor.addPropertyChangeListener("font",e->{setFont(editor.getFont());refresh();});
        editor.addComponentListener(new ComponentAdapter(){public void componentResized(ComponentEvent e){refresh();}});
        refresh();
    }
    // The row-header viewport must scroll through the same document height as the editor.
    @Override public Dimension getPreferredSize(){
        int digits=Math.max(3,Integer.toString(editor.getDocument().getDefaultRootElement().getElementCount()).length());
        return new Dimension(digits*getFontMetrics(getFont()).charWidth('0')+14,editor.getPreferredSize().height);
    }
    private void refresh(){revalidate();repaint();}
    protected void paintComponent(Graphics graphics){
        graphics.setColor(ThemeManager.editorGutter());graphics.fillRect(0,0,getWidth(),getHeight());graphics.setFont(getFont());
        graphics.setColor(ThemeManager.editorSeam());graphics.drawLine(getWidth()-1,0,getWidth()-1,getHeight());
        var root=editor.getDocument().getDefaultRootElement();Rectangle clip=graphics.getClipBounds();int current=root.getElementIndex(editor.getCaretPosition());
        int first=root.getElementIndex(editor.viewToModel2D(new Point(0,clip.y)));int last=root.getElementIndex(editor.viewToModel2D(new Point(0,clip.y+clip.height)));
        for(int line=Math.max(0,first);line<=last;line++)try{var bounds=editor.modelToView2D(root.getElement(line).getStartOffset());if(bounds==null)continue;
            String value = Integer.toString(line + 1);
            boolean error = editor.errorLines().containsKey(line + 1);
            int top = (int) bounds.getY();
            if (line == current) {
                graphics.setColor(ThemeManager.editorColor(0xE4E8FB, 0x353750));
                graphics.fillRect(0, top, getWidth() - 1, (int) Math.ceil(bounds.getHeight()));
            }
            graphics.setColor(error ? ThemeManager.editorColor(0xB82D43, 0xFF8295)
                    : line == current ? ThemeManager.editorColor(0x4A46B6, 0xB5AAFF)
                    : ThemeManager.editorColor(0x4D5C75, 0xB1B8D1));
            if (error) graphics.fillOval(2, top + 5, 6, 6);
            graphics.drawString(value, getWidth() - 8 - graphics.getFontMetrics().stringWidth(value),
                    top + graphics.getFontMetrics().getAscent());
        }catch(javax.swing.text.BadLocationException ignored){}
    }
}
