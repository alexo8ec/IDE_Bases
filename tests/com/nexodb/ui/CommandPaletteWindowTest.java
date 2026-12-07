package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class CommandPaletteWindowTest {
    public static void main(String[] args) throws Exception {
        if (java.awt.GraphicsEnvironment.isHeadless()) throw new AssertionError("A desktop is required");
        var invoked = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            I18n.initialize("es");
            FlatDarkLaf.setup();
            var frame = new JFrame("AdisDB");
            frame.setSize(780, 470);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            try {
                var commands = List.of(
                        new CommandPaletteDialog.Command("Herramientas", "Ensayar restauración", "Respaldo SQL en una base temporal",
                                IconFactory.Kind.BACKUP, () -> invoked.set(1)),
                        new CommandPaletteDialog.Command("Consulta", "Nueva consulta", "Control+N",
                                IconFactory.Kind.ADD, () -> invoked.set(2)),
                        new CommandPaletteDialog.Command("Consulta", "Cancelar consulta", "Escape",
                                IconFactory.Kind.CANCEL, () -> invoked.set(3))
                );
                CommandPaletteDialog.show(frame, commands);
                var dialog = palette(frame);
                require(dialog != null, "The palette did not open");
                CommandPaletteDialog.show(frame, commands);
                require(java.util.Arrays.stream(frame.getOwnedWindows()).filter(window -> window.isShowing()).count() == 1,
                        "Opening the command center created a second window");

                var search = child(dialog, JTextField.class);
                var results = child(dialog, JList.class);
                require("Buscar comandos".equals(search.getAccessibleContext().getAccessibleName())
                        && "Comandos disponibles".equals(results.getAccessibleContext().getAccessibleName()),
                        "The keyboard entry or the results list lacks an accessible label");
                search.setText("temporal RESTAURACION");
                require(results.getModel().getSize() == 1 && "Ensayar restauración".equals(results.getSelectedValue().toString()),
                        "The search did not match unaccented words across the action and description");

                search.setText("no-existe");
                search.postActionEvent();
                require(dialog.isShowing() && invoked.get() == 0 && !results.isShowing(),
                        "An empty search executed a command or displayed old results");
                search.setText("Control+N");
                require(results.getModel().getSize() == 1 && "Nueva consulta".equals(results.getSelectedValue().toString()),
                        "The shortcut was not searchable");

                search.setText("consulta");
                require(results.getModel().getSize() == 2, "The query commands were not both found");
                invokeKey(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_DOWN);
                require(results.getSelectedIndex() == 1, "Down did not move selection with focus in search");
                invokeKey(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_UP);
                require(results.getSelectedIndex() == 0, "Up did not move selection with focus in search");
                invokeKey(search, JComponent.WHEN_FOCUSED, KeyEvent.VK_PAGE_DOWN);
                require(results.getSelectedIndex() == 1, "Page Down did not reach the other result");
                dialog.setSize(new Dimension(485, 320));
                dialog.validate();
                var shortcutHints = caption(dialog, "Flechas · Enter · Esc");
                require(shortcutHints != null && shortcutHints.getWidth() >= shortcutHints.getPreferredSize().width,
                        "The instructions are clipped in the compact palette");
                var count = caption(dialog, "Resultados: 2");
                require(count != null && count.getWidth() >= count.getPreferredSize().width
                                && count.getY() >= shortcutHints.getY() + shortcutHints.getHeight(),
                        "The result count is clipped or overlaps the shortcut instructions");
                var emptySpace = new MouseEvent(results, MouseEvent.MOUSE_CLICKED, 0, 0, 20,
                        results.getCellBounds(1, 1).y + results.getCellBounds(1, 1).height + 3, 2, false, MouseEvent.BUTTON1);
                results.dispatchEvent(emptySpace);
                require(dialog.isShowing() && invoked.get() == 0, "Double-clicking blank space executed a result");
                if (args.length > 0) capture(dialog, Path.of(args[0]));
                search.postActionEvent();
                require(!dialog.isShowing(), "Enter did not close the palette after selecting a command");
                CommandPaletteDialog.show(frame, commands);
                var reopened = palette(frame);
                invokeKey(reopened.getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW, KeyEvent.VK_ESCAPE);
                require(!reopened.isShowing(), "Escape did not close the palette");
            } finally {
                frame.dispose();
            }
        });
        SwingUtilities.invokeAndWait(() -> require(invoked.get() == 2, "Enter did not execute precisely the selected command"));
        System.out.println("CommandPaletteWindowTest: OK (accent-insensitive terms, shortcuts, keyboard choice, empty selection, one dialog and compact render)");
    }

    private static CommandPaletteDialog palette(JFrame owner) {
        for (var child : owner.getOwnedWindows()) {
            if (child instanceof CommandPaletteDialog dialog && dialog.isShowing()) return dialog;
        }
        return null;
    }

    private static <T extends Component> T child(Container container, Class<T> type) {
        for (Component child : container.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T match = child(nested, type);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static JLabel caption(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel label && text.equals(label.getText())) return label;
            if (child instanceof Container nested) {
                JLabel match = caption(nested, text);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void invokeKey(JComponent target, int scope, int key) {
        Object name = target.getInputMap(scope).get(KeyStroke.getKeyStroke(key, 0));
        var binding = name == null ? null : target.getActionMap().get(name);
        require(binding != null, "Missing keyboard binding: " + key);
        binding.actionPerformed(new ActionEvent(target, ActionEvent.ACTION_PERFORMED, name.toString()));
    }

    private static void capture(JDialog dialog, Path path) {
        var area = dialog.getContentPane();
        var image = new BufferedImage(area.getWidth(), area.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            area.printAll(graphics);
            ImageIO.write(image, "png", path.toFile());
        } catch (java.io.IOException error) {
            throw new AssertionError("Could not capture the command center", error);
        } finally {
            graphics.dispose();
        }
    }

    private static void require(boolean allowed, String detail) {
        if (!allowed) throw new AssertionError(detail);
    }
}
