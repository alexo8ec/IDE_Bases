package com.nexodb.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

/** A fast, searchable command center inspired by modern IDEs. */
final class CommandPaletteDialog {
    record Command(String group, String label, String detail, IconFactory.Kind icon, Runnable action) {
        String searchText() { return (group + " " + label + " " + detail).toLowerCase(Locale.ROOT); }
        @Override public String toString() { return label; }
    }

    private CommandPaletteDialog() {}

    static void show(Window owner, List<Command> commands) {
        JDialog dialog = new JDialog(owner, tr("Centro de comandos"), Dialog.ModalityType.MODELESS);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setMinimumSize(new Dimension(620, 390));
        dialog.setSize(760, 470);
        dialog.setLayout(new BorderLayout(10, 10));
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(12, 12, 12, 12));

        JTextField search = new JTextField();
        UiLanguage.placeholder(search, "Busca una acción, herramienta o acceso directo…");
        search.putClientProperty("JTextField.leadingIcon", IconFactory.of(IconFactory.Kind.SEARCH, 16));
        content.add(search, BorderLayout.NORTH);

        DefaultListModel<Command> model = new DefaultListModel<>();
        JList<Command> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(46);
        list.setCellRenderer(new Renderer());
        content.add(new JScrollPane(list), BorderLayout.CENTER);

        JLabel hint = UiLanguage.text(new JLabel(tr("Escribe para filtrar · Enter ejecutar · Esc cerrar")), UiLanguage.key("Escribe para filtrar · Enter ejecutar · Esc cerrar"));
        hint.setBorder(new EmptyBorder(2, 4, 0, 4));
        content.add(hint, BorderLayout.SOUTH);
        dialog.add(content, BorderLayout.CENTER);

        Consumer<String> filter = value -> {
            String query = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            List<Command> filtered = new ArrayList<>();
            for (Command command : commands) if (query.isBlank() || command.searchText().contains(query)) filtered.add(command);
            filtered.sort(Comparator.<Command>comparingInt(command -> rank(command, query))
                    .thenComparing(Command::group).thenComparing(Command::label));
            model.clear();
            filtered.forEach(model::addElement);
            if (!model.isEmpty()) list.setSelectedIndex(0);
        };
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filter.accept(search.getText()); }
        });
        Runnable execute = () -> {
            Command command = list.getSelectedValue();
            if (command == null) return;
            dialog.dispose();
            SwingUtilities.invokeLater(command.action());
        };
        search.addActionListener(e -> execute.run());
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { if (e.getClickCount() == 2) execute.run(); }
        });
        JRootPane root = dialog.getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
        root.getActionMap().put("close", new AbstractAction() { public void actionPerformed(java.awt.event.ActionEvent e) { dialog.dispose(); } });
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "execute");
        root.getActionMap().put("execute", new AbstractAction() { public void actionPerformed(java.awt.event.ActionEvent e) { execute.run(); } });
        filter.accept("");
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        SwingUtilities.invokeLater(search::requestFocusInWindow);
    }

    private static int rank(Command command, String query) {
        if (query.isBlank()) return 0;
        String label = command.label().toLowerCase(Locale.ROOT);
        if (label.equals(query)) return 0;
        if (label.startsWith(query)) return 1;
        if (command.group().toLowerCase(Locale.ROOT).startsWith(query)) return 2;
        return 3;
    }

    private static final class Renderer extends DefaultListCellRenderer {
        @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
            if (value instanceof Command command) {
                label.setIcon(IconFactory.of(command.icon(), 17));
                label.setIconTextGap(9);
                String detail = command.detail().isBlank() ? "" : " · " + command.detail();
                label.setText("<html><b>" + escape(command.label()) + "</b><font color='gray'>  " + escape(command.group()) + escape(detail) + "</font></html>");
                label.setBorder(new EmptyBorder(5, 8, 5, 8));
            }
            return label;
        }
        private static String escape(String text) { return Objects.toString(text, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    }
}
