package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.nio.file.Path;
import java.util.function.Predicate;
import javax.swing.*;

public final class DiagramToolbarTest {
    public static void main(String[] args) throws Exception {
        var profile = new ConnectionProfile("diagram-toolbar", "Perfil de laboratorio", DatabaseType.H2,
                "", 0, "PUBLIC", "sa", "jdbc:h2:mem:diagram-toolbar", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            SwingUtilities.invokeAndWait(() -> {
                for (boolean dark : new boolean[]{false, true}) {
                    if (dark) FlatDarkLaf.setup(); else FlatLightLaf.setup();
                    verify(session, true);
                    verify(session, false);
                }
            });
        }
        System.out.println("DiagramToolbarTest: OK (scale " + System.getProperty("flatlaf.uiScale", "default")
                + ", light/dark, narrow/wide, diagram and visual query, keyboard-accessible export)");
    }

    private static void verify(JdbcSession session, boolean designer) {
        var panel = new VisualDatabasePanel(session, "PUBLIC", designer, sql -> {}, item -> {});
        JFrame frame = GraphicsEnvironment.isHeadless() ? null : new JFrame("AdisDB · Layout de prueba");
        if (frame != null) {
            frame.add(panel);
            frame.setSize(1430, 700);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        }
        try {
            var bar = (JComponent) find(panel, child -> "visualDatabaseActions".equals(child.getName()) || child instanceof JToolBar);
            if (bar == null) throw new AssertionError("Missing command bar");
            for (int width : new int[]{1430, 710, 930, 1430}) {
                if (frame == null) {
                    panel.setSize(width, 700);
                    layout(panel);
                } else {
                    frame.setSize(width, 700);
                    frame.validate();
                }
                for (Component command : bar.getComponents()) {
                    if (!(command instanceof AbstractButton || command instanceof JPanel || command instanceof JComboBox<?>)) continue;
                    var visible = new Rectangle(0, 0, bar.getWidth(), bar.getHeight());
                    if (!visible.contains(command.getBounds())) {
                        throw new AssertionError("Clipped command at " + width + ": " + command.getBounds()
                                + " outside " + visible + " · " + ((JComponent) command).getUIClassID());
                    }
                }
            }
            if (!designer) return;
            var formats = (JButton) find(bar, child -> "diagramExportFormats".equals(child.getName()));
            if (formats == null || formats.getIcon() == null || !formats.isFocusable()
                    || formats.getAccessibleContext().getAccessibleName().isBlank()) throw new AssertionError("Inaccessible export menu");
            var menu = formats.getComponentPopupMenu();
            if (menu == null || menu.getComponentCount() != 4) throw new AssertionError("Export choices unavailable");
            if (frame != null) {
                formats.doClick(0);
                if (!menu.isShowing()) throw new AssertionError("Export menu could not open");
                menu.setVisible(false);
            }
        } finally {
            panel.disposePanel();
            if (frame != null) frame.dispose();
        }
    }

    private static void layout(Container component) {
        component.doLayout();
        for (Component child : component.getComponents()) if (child instanceof Container nested) layout(nested);
    }

    private static Component find(Container parent, Predicate<Component> matches) {
        for (Component child : parent.getComponents()) {
            if (matches.test(child)) return child;
            if (child instanceof Container nested) {
                Component found = find(nested, matches);
                if (found != null) return found;
            }
        }
        return null;
    }
}
