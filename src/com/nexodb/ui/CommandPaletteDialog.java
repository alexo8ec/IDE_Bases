package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.Collator;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** Keyboard-first search for workspace actions. */
final class CommandPaletteDialog extends JDialog {
    record Command(String group, String label, String detail, IconFactory.Kind icon, Runnable action) {
        @Override public String toString() { return label; }
    }

    private record Searchable(Command command, String label, String group, String detail, String text) {
        Searchable(Command command) {
            this(command, normalize(command.label()), normalize(command.group()), normalize(command.detail()),
                    normalize(command.label() + " " + command.group() + " " + command.detail()));
        }

        int rank(String query, String[] words) {
            if (query.isEmpty()) return 0;
            if (label.equals(query) || detail.equals(query)) return 0;
            if (label.startsWith(query)) return 1;
            if (contains(label, words)) return 2;
            if (contains(group, words)) return 3;
            return 4;
        }
    }

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private final JTextField search = new JTextField();
    private final DefaultListModel<Command> model = new DefaultListModel<>();
    private final JList<Command> results = new JList<>(model);
    private final CardLayout view = new CardLayout();
    private final JPanel body = new JPanel(view);
    private final JLabel count = new JLabel();
    private final List<Searchable> index;
    private final Collator alphabet = Collator.getInstance(com.nexodb.util.I18n.locale());

    static void show(Window owner, List<Command> commands) {
        if (owner != null) {
            for (Window window : owner.getOwnedWindows()) {
                if (window instanceof CommandPaletteDialog palette && palette.isShowing()) {
                    palette.toFront();
                    palette.search.requestFocusInWindow();
                    return;
                }
            }
        }
        var palette = new CommandPaletteDialog(owner, commands);
        palette.setVisible(true);
        SwingUtilities.invokeLater(palette.search::requestFocusInWindow);
    }

    private CommandPaletteDialog(Window owner, List<Command> commands) {
        super(owner, tr("Centro de comandos"), Dialog.ModalityType.MODELESS);
        index = commands.stream().map(Searchable::new).toList();
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        applyScreenSize(getGraphicsConfiguration());

        var content = new JPanel(new BorderLayout(0, 9));
        content.setBorder(new EmptyBorder(12, 12, 10, 12));
        search.getAccessibleContext().setAccessibleName(tr("Buscar comandos"));
        UiLanguage.placeholder(search, "Busca una acción, herramienta o acceso directo…");
        search.putClientProperty("JTextField.leadingIcon", IconFactory.of(IconFactory.Kind.SEARCH, 17));
        content.add(search, BorderLayout.NORTH);

        results.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        results.setCellRenderer(new Renderer());
        results.getAccessibleContext().setAccessibleName(tr("Comandos disponibles"));
        var scroller = new JScrollPane(results);
        scroller.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) {
                if (results.getSelectedIndex() >= 0) results.ensureIndexIsVisible(results.getSelectedIndex());
            }
        });
        body.add(scroller, "results");
        body.add(new JLabel(tr("No se encontraron comandos"), SwingConstants.CENTER), "empty");
        content.add(body, BorderLayout.CENTER);

        var footer = new JPanel(new BorderLayout(0, 2));
        var help = new JLabel(tr("Flechas · Enter · Esc"));
        help.setToolTipText(tr("Flechas para elegir · Enter para ejecutar · Esc para cerrar"));
        help.getAccessibleContext().setAccessibleDescription(help.getToolTipText());
        help.setForeground(ThemeManager.muted());
        footer.add(help, BorderLayout.PAGE_START);
        count.setHorizontalAlignment(SwingConstants.TRAILING);
        footer.add(count, BorderLayout.PAGE_END);
        content.add(footer, BorderLayout.SOUTH);
        setContentPane(content);
        setLocationRelativeTo(owner);

        search.addActionListener(event -> execute());
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { filter(); }
            @Override public void removeUpdate(DocumentEvent event) { filter(); }
            @Override public void changedUpdate(DocumentEvent event) { filter(); }
        });
        results.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(event)) return;
                int row = results.locationToIndex(event.getPoint());
                if (row >= 0 && results.getCellBounds(row, row).contains(event.getPoint())) {
                    results.setSelectedIndex(row);
                    execute();
                }
            }
        });
        bind(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_UP, "previous", () -> move(-1));
        bind(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_DOWN, "next", () -> move(1));
        bind(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_PAGE_UP, "page-up", () -> move(-pageRows()));
        bind(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_PAGE_DOWN, "page-down", () -> move(pageRows()));
        bind(results, JComponent.WHEN_FOCUSED, KeyEvent.VK_ENTER, "execute", this::execute);
        bind(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW, KeyEvent.VK_ESCAPE, "close", this::dispose);
        filter();
    }

    private void applyScreenSize(GraphicsConfiguration graphics) {
        var monitor = graphics.getBounds();
        var insets = Toolkit.getDefaultToolkit().getScreenInsets(graphics);
        int availableWidth = monitor.width - insets.left - insets.right;
        int availableHeight = monitor.height - insets.top - insets.bottom;
        setMinimumSize(new Dimension(Math.min(480, availableWidth), Math.min(315, availableHeight)));
        setSize(Math.min(700, availableWidth), Math.min(455, availableHeight));
    }

    private void filter() {
        String query = normalize(search.getText()).strip();
        String[] words = query.isEmpty() ? new String[0] : query.split("\\s+");
        var matches = index.stream()
                .filter(entry -> contains(entry.text(), words))
                .sorted(Comparator.comparingInt((Searchable entry) -> entry.rank(query, words))
                        .thenComparing(entry -> entry.command().group(), alphabet)
                        .thenComparing(entry -> entry.command().label(), alphabet))
                .map(Searchable::command).toList();
        model.clear();
        model.addAll(matches);
        view.show(body, matches.isEmpty() ? "empty" : "results");
        count.setText(tr("Resultados: %s", matches.size()));
        if (!model.isEmpty()) {
            results.setSelectedIndex(0);
            results.ensureIndexIsVisible(0);
        }
    }

    private static boolean contains(String field, String[] words) {
        return Arrays.stream(words).allMatch(field::contains);
    }

    private static String normalize(String text) {
        return MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)).replaceAll("");
    }

    private int pageRows() {
        return Math.max(1, results.getLastVisibleIndex() - results.getFirstVisibleIndex() + 1);
    }

    private void move(int count) {
        if (model.isEmpty()) return;
        int row = Math.max(0, Math.min(model.size() - 1, results.getSelectedIndex() + count));
        results.setSelectedIndex(row);
        results.ensureIndexIsVisible(row);
    }

    private void execute() {
        Command command = results.getSelectedValue();
        if (command == null || !isShowing()) return;
        dispose();
        SwingUtilities.invokeLater(command.action());
    }

    private static void bind(JComponent target, int scope, int key, String name, Runnable action) {
        String binding = "command-palette." + name;
        target.getInputMap(scope).put(KeyStroke.getKeyStroke(key, 0), binding);
        target.getActionMap().put(binding, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { action.run(); }
        });
    }

    private static final class Renderer extends JPanel implements ListCellRenderer<Command> {
        private final JLabel icon = new JLabel();
        private final JLabel title = new JLabel();
        private final JLabel caption = new JLabel();

        Renderer() {
            super(new BorderLayout(10, 0));
            setBorder(new EmptyBorder(3, 9, 3, 9));
            icon.setHorizontalAlignment(SwingConstants.CENTER);
            add(icon, BorderLayout.LINE_START);
            var text = new JPanel(new BorderLayout(0, 1));
            text.setOpaque(false);
            text.add(title, BorderLayout.NORTH);
            text.add(caption, BorderLayout.SOUTH);
            add(text, BorderLayout.CENTER);
        }

        @Override public Component getListCellRendererComponent(JList<? extends Command> list, Command command,
                                                                int index, boolean selected, boolean focus) {
            var foreground = selected ? list.getSelectionForeground() : list.getForeground();
            setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            title.setForeground(foreground);
            title.setFont(list.getFont().deriveFont(Font.BOLD));
            caption.setForeground(selected ? foreground : ThemeManager.muted());
            caption.setFont(list.getFont());
            title.putClientProperty("html.disable", Boolean.TRUE);
            caption.putClientProperty("html.disable", Boolean.TRUE);
            title.setText(command.label());
            caption.setText(command.detail().isBlank() ? command.group() : command.group() + " · " + command.detail());
            icon.setIcon(IconFactory.of(command.icon(), 18));
            return this;
        }
    }

}
