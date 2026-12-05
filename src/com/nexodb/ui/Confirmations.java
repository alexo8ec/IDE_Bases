package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;
import javax.swing.*;
import java.awt.*;

/** Mutating commands explain their effect and default to No. Read operations do not use this prompt. */
public final class Confirmations {
    private Confirmations(){}
    public static boolean ask(Component owner,String title,String detail){
        if(GraphicsEnvironment.isHeadless())return false;
        Object[] options={tr("Sí"),tr("No")};return JOptionPane.showOptionDialog(DialogPosition.owner(owner),details(detail),tr(title),JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE,null,options,options[1])==0;
    }

    static String requestTarget(Component owner, String title, String detail, String target) {
        if (GraphicsEnvironment.isHeadless()) return null;
        var field = new JTextField(28);
        var label = new JLabel(tr("Escribe el nombre del destino para confirmar") + " · " + target);
        label.setLabelFor(field);
        var form = new JPanel(new BorderLayout(0, 4));
        form.add(label, BorderLayout.NORTH);
        form.add(field, BorderLayout.CENTER);
        var confirm = new JButton(tr("Confirmar operación"));
        confirm.setEnabled(false);
        var cancel = new JButton(tr("Cancelar"));
        var pane = new JOptionPane(new Object[]{details(detail), form}, JOptionPane.WARNING_MESSAGE,
                JOptionPane.DEFAULT_OPTION, null, new Object[]{confirm, cancel}, cancel);
        var dialog = pane.createDialog(DialogPosition.owner(owner), tr(title));
        try {
            field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                private void update() { confirm.setEnabled(target.equals(field.getText())); }
                @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { update(); }
                @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { update(); }
                @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { update(); }
            });
            confirm.addActionListener(event -> pane.setValue(confirm));
            cancel.addActionListener(event -> pane.setValue(cancel));
            dialog.getRootPane().setDefaultButton(cancel);
            SwingUtilities.invokeLater(field::requestFocusInWindow);
            dialog.setVisible(true);
            return pane.getValue() == confirm ? field.getText() : null;
        } finally {
            dialog.dispose();
        }
    }

    private static JScrollPane details(String message) {
        var text = new JTextArea(message);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setColumns(65);
        text.setRows(Math.min(15, Math.max(4, message.split("\n", -1).length + 1)));
        text.setOpaque(false);
        text.setCaretPosition(0);
        return new JScrollPane(text);
    }

}
