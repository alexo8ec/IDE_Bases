package com.nexodb.ui;

import com.nexodb.reporting.ui.WrapLayout;
import com.nexodb.util.Json;
import javax.swing.*;
import java.awt.*;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import static com.nexodb.util.I18n.tr;

final class MongoPipelinePanel extends JPanel {
    private static final Map<String, String> EXAMPLES = Map.of(
            "$match", "{}", "$project", "{\"_id\": 0}", "$group", "{\"_id\": null, \"total\": {\"$sum\": 1}}",
            "$sort", "{\"_id\": 1}", "$limit", "25", "$skip", "0", "$unwind", "\"$items\"",
            "$count", "\"total\"", "$set", "{}", "$sortByCount", "\"$category\"");
    private final DefaultListModel<Stage> stages = new DefaultListModel<>();
    private final JList<Stage> list = new JList<>(stages);
    private final JComboBox<String> operator = new JComboBox<>(new String[]{
            "$match", "$project", "$group", "$sort", "$limit", "$skip", "$unwind", "$count", "$set", "$sortByCount"
    });
    private final JTextArea argument = new JTextArea("{}", 7, 33);
    private final JLabel status = new JLabel(" ");

    MongoPipelinePanel() {
        super(new BorderLayout(0, 6));
        var toolbar = new JPanel(new WrapLayout());
        JLabel label = new JLabel(tr("Etapa"));
        label.setLabelFor(operator);
        toolbar.add(label);
        toolbar.add(operator);
        button(toolbar, "Añadir etapa", () -> store(false));
        button(toolbar, "Actualizar etapa", () -> store(true));
        button(toolbar, "Quitar etapa", () -> {
            if (list.getSelectedIndex() >= 0) stages.remove(list.getSelectedIndex());
        });
        button(toolbar, "Subir", () -> move(-1));
        button(toolbar, "Bajar", () -> move(1));
        add(toolbar, BorderLayout.NORTH);
        argument.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        argument.getAccessibleContext().setAccessibleName(tr("Argumento JSON de la etapa"));
        list.getAccessibleContext().setAccessibleName(tr("Etapas de agregación"));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var panes = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(list), new JScrollPane(argument));
        panes.setResizeWeight(.30);
        panes.setPreferredSize(new Dimension(620, 200));
        add(panes);
        add(status, BorderLayout.SOUTH);
        operator.addActionListener(e -> argument.setText(EXAMPLES.get(operator.getSelectedItem())));
        list.addListSelectionListener(e -> {
            Stage stage = list.getSelectedValue();
            if (e.getValueIsAdjusting() || stage == null) return;
            operator.setSelectedItem(stage.operator());
            argument.setText(stage.argument());
        });
    }

    String pipeline() {
        return IntStream.range(0, stages.size()).mapToObj(i -> stages.get(i).json())
                .collect(Collectors.joining(",", "[", "]"));
    }

    boolean hasStages() { return !stages.isEmpty(); }

    private void store(boolean replace) {
        int current = list.getSelectedIndex();
        if (replace && current < 0) {
            status.setText(tr("Selecciona la etapa que quieres actualizar."));
            return;
        }
        Stage stage = new Stage((String) operator.getSelectedItem(), argument.getText().strip());
        try {
            if (Json.object(stage.json()).size() != 1 || stage.argument().isBlank()) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            status.setText(tr("Escribe un argumento JSON válido para la etapa."));
            return;
        }
        if (replace) stages.set(current, stage);
        else {
            stages.addElement(stage);
            current = stages.size() - 1;
        }
        list.setSelectedIndex(current);
        status.setText(" ");
    }

    private void move(int step) {
        int index = list.getSelectedIndex(), target = index + step;
        if (index < 0 || target < 0 || target >= stages.size()) return;
        Stage stage = stages.remove(index);
        stages.add(target, stage);
        list.setSelectedIndex(target);
    }

    private static void button(JPanel toolbar, String text, Runnable action) {
        JButton button = UiLanguage.button(text);
        button.addActionListener(e -> action.run());
        toolbar.add(button);
    }

    private record Stage(String operator, String argument) {
        String json() { return "{\"" + operator + "\":" + argument + "}"; }
        @Override public String toString() { return operator; }
    }
}
