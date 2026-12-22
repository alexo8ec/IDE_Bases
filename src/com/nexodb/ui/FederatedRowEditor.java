package com.nexodb.ui;

import com.nexodb.db.FederatedQuery;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.*;
import static com.nexodb.util.I18n.tr;

/** Edits one verified row from its own connection, including nullable fields. */
final class FederatedRowEditor {
    private record Field(int column, Object original, JTextArea value, String initialText, JCheckBox isNull) {}
    private FederatedRowEditor() {}

    static Map<Integer,Object> request(Component owner, FederatedQuery.RowSource source, List<String> labels) {
        JPanel form = new JPanel(new GridBagLayout());
        var fields = new ArrayList<Field>();
        for (int i = 0; i < labels.size(); i++) {
            var column = source.target().columns().get(i);
            Object original = source.original().get(i);
            String originalText=Objects.toString(original, "");
            JTextArea value = new JTextArea(originalText, originalText.contains("\n")?3:1, 26);
            value.setLineWrap(true);value.setWrapStyleWord(true);
            JCheckBox isNull = new JCheckBox("NULL", original == null);
            value.setEnabled(column.writable() && original != null);
            isNull.setEnabled(column.writable());
            isNull.addActionListener(event -> value.setEnabled(column.writable() && !isNull.isSelected()));
            var label = new JLabel(labels.get(i));
            label.setLabelFor(value);
            if (!column.writable()) label.setToolTipText(tr("Columna de solo lectura"));
            GridBagConstraints constraints = new GridBagConstraints();
            constraints.gridy = i;constraints.insets = new Insets(4, 5, 4, 5);constraints.anchor = GridBagConstraints.WEST;
            constraints.gridx = 0;form.add(label, constraints);
            constraints.gridx = 1;constraints.weightx = 1;constraints.fill = GridBagConstraints.HORIZONTAL;form.add(new JScrollPane(value), constraints);
            constraints.gridx = 2;constraints.weightx = 0;constraints.fill = GridBagConstraints.NONE;form.add(isNull, constraints);
            if (column.writable()) fields.add(new Field(i, original, value, value.getText(), isNull));
        }
        var content = new JPanel(new BorderLayout(0,8));
        content.add(new JLabel(source.branch().session().profile().name() + " · " + source.target().qualifiedTable()), BorderLayout.NORTH);
        var scroll = new JScrollPane(form);
        scroll.setPreferredSize(new Dimension(590, Math.min(420, Math.max(140, labels.size()*34))));
        content.add(scroll, BorderLayout.CENTER);
        if (JOptionPane.showConfirmDialog(owner, content, tr("Editar registro en origen"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
        Map<Integer,Object> changes = new LinkedHashMap<>();
        for (Field field : fields) {
            Object value = field.isNull().isSelected() ? null : field.value().getText();
            if (field.original() == null ? value != null : value == null || !field.initialText().equals(value))
                changes.put(field.column(), value);
        }
        return changes;
    }
}
