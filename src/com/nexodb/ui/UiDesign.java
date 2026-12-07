package com.nexodb.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.nexodb.util.I18n;
import javax.swing.*;
import javax.swing.plaf.basic.BasicSplitPaneDivider;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.*;

/** Consistent semantic action icons and toolbar spacing, independent of the selected language. */
public final class UiDesign {
    static JPanel controlGroup(int gap, Component... controls) {
        JPanel group = new JPanel(new FlowLayout(FlowLayout.LEADING, gap, 0));
        group.setOpaque(false);
        for (Component control : controls) group.add(control);
        return group;
    }
    private static final String PRIMARY = "adisdb-primary";
    private UiDesign(){}

    static void primaryAction(JButton button, IconFactory.Kind icon) {
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, null);
        button.putClientProperty(FlatClientProperties.STYLE_CLASS, PRIMARY);
        if (icon != null) button.setIcon(IconFactory.of(icon, 17, Color.WHITE));
    }

    static JButton tabClose(String caption) {
        JButton button = new JButton(new Icon() {
            @Override public int getIconWidth() { return 12; }
            @Override public int getIconHeight() { return 12; }
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {
                IconFactory.of(IconFactory.Kind.CANCEL, 12, ThemeManager.muted()).paintIcon(c, g, x, y);
            }
        });
        button.setFocusable(false);
        button.setMargin(new Insets(2, 3, 2, 3));
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, "toolBarButton");
        UiLanguage.tooltip(button, UiLanguage.key(caption));
        return button;
    }
    public static IconFactory.Kind icon(String caption){
        String s=I18n.source(caption).toLowerCase(java.util.Locale.ROOT);
        if(s.contains("deshacer"))return IconFactory.Kind.UNDO;if(s.contains("rehacer"))return IconFactory.Kind.REDO;
        if(s.contains("eliminar"))return IconFactory.Kind.DELETE;if(s.contains("cerrar")||s.contains("quitar")||s.contains("cancelar"))return IconFactory.Kind.CANCEL;
        if(s.contains("guardar"))return IconFactory.Kind.SAVE;if(s.contains("abrir"))return s.contains("datos")?IconFactory.Kind.TABLE:IconFactory.Kind.FOLDER;
        if(s.contains("importar"))return IconFactory.Kind.IMPORT;if(s.contains("exportar"))return IconFactory.Kind.EXPORT;
        if(s.contains("respaldo"))return IconFactory.Kind.BACKUP;if(s.contains("historial"))return IconFactory.Kind.HISTORY;
        if(s.contains("editar")||s.contains("modificar")||s.contains("renombrar"))return IconFactory.Kind.EDIT;
        if(s.contains("copiar")||s.contains("duplicar"))return IconFactory.Kind.COPY;if(s.contains("filtrar"))return IconFactory.Kind.FILTER;
        if(s.contains("actualizar")||s.contains("recargar")||s.contains("reconstruir"))return IconFactory.Kind.REFRESH;
        if(s.contains("ejecutar"))return IconFactory.Kind.PLAY;if(s.contains("buscar"))return IconFactory.Kind.SEARCH;
        if(s.contains("conectar"))return s.contains("desconectar")?IconFactory.Kind.DISCONNECT:IconFactory.Kind.CONNECT;
        if(s.contains("comparar")||s.contains("comparación")||s.contains("sincronizar"))return IconFactory.Kind.COMPARE;
        if(s.contains("diseñador")||s.contains("diagrama"))return IconFactory.Kind.DIAGRAM;
        if(s.contains("clave foránea")||s.contains("relación")||s.contains("relaciones")||s.contains("índice"))return IconFactory.Kind.KEY;
        if(s.contains("nueva")||s.contains("nuevo")||s.contains("agregar"))return IconFactory.Kind.ADD;
        if(s.contains("herramientas"))return IconFactory.Kind.TOOLS;if(s.contains("preferencias")||s.contains("configura"))return IconFactory.Kind.SETTINGS;
        if(s.equals("archivo"))return IconFactory.Kind.FOLDER;if(s.contains("ayuda"))return IconFactory.Kind.INFO;if(s.equals("consulta"))return IconFactory.Kind.SQL;
        return null;
    }
    public static void enhance(Component component){
        if(component instanceof JSplitPane split) styleSplitPane(split);
        if(component instanceof JMenuBar bar){
            bar.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0,0,1,0,ThemeManager.seam()),
                    BorderFactory.createEmptyBorder(1,6,1,6)));
        }
        if(component instanceof JToolBar toolbar){
            toolbar.setFloatable(false);
            if (!Boolean.TRUE.equals(toolbar.getClientProperty("adisdb.compactToolbar"))) {
                toolbar.setOpaque(true);
                toolbar.setBackground(ThemeManager.chrome());
                toolbar.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0,0,1,0,ThemeManager.seam()),
                        BorderFactory.createEmptyBorder(4,7,4,7)));
            }
        }
        if(component instanceof AbstractButton button&&!(button instanceof JCheckBox)&&!(button instanceof JRadioButton)&&button.getText()!=null){
            if (button.getIcon() == null) {
                var kind = icon(button.getText());
                if (kind != null) button.setIcon(IconFactory.of(kind, 17));
            }
            button.setIconTextGap(7);
            if(button instanceof JMenu)button.setMargin(new Insets(4,8,4,8));
            else if (button.getParent() instanceof JToolBar toolbar
                    && !Boolean.TRUE.equals(toolbar.getClientProperty("adisdb.compactToolbar"))) {
                if (!PRIMARY.equals(button.getClientProperty(FlatClientProperties.STYLE_CLASS)))
                    button.putClientProperty(FlatClientProperties.BUTTON_TYPE, "toolBarButton");
                button.setMargin(new Insets(4,8,4,8));
                if(button.getToolTipText()==null&&!button.getText().isBlank())UiLanguage.tooltip(button,UiLanguage.key(I18n.source(button.getText())));
            }
        }
        if(component instanceof JMenu menu)for(Component child:menu.getMenuComponents())enhance(child);else if(component instanceof Container container)for(Component child:container.getComponents())enhance(child);
        if(component instanceof JFrame frame&&frame.getJMenuBar()!=null)enhance(frame.getJMenuBar());
    }

    /**
     * Applies the common AdisDB split-pane treatment. The divider remains wide
     * enough to grab with the mouse, but its fill and borders are intentionally
     * quiet so it does not compete with the editor or object explorer.
     */
    private static void styleSplitPane(JSplitPane split) {
        // Four pixels keeps the grab target usable while matching the compact
        // Git workspace splitters instead of leaving a heavy seam beside the
        // object explorer.
        split.setDividerSize(4);
        split.setContinuousLayout(true);
        split.setBorder(null);
        split.setOpaque(false);
        Component divider = null;
        if (split.getUI() instanceof BasicSplitPaneUI ui) divider = ui.getDivider();
        if (divider == null && split.getComponentCount() > 2) divider = split.getComponent(2);
        boolean horizontal = split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT;
        var border = horizontal ? BorderFactory.createMatteBorder(0, 1, 0, 0, ThemeManager.seam())
                : BorderFactory.createMatteBorder(1, 0, 0, 0, ThemeManager.seam());
        if (divider instanceof BasicSplitPaneDivider basic) {
            basic.setBackground(ThemeManager.workspace());
            basic.setBorder(border);
            basic.setCursor(Cursor.getPredefinedCursor(split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT
                    ? Cursor.E_RESIZE_CURSOR : Cursor.S_RESIZE_CURSOR));
        } else if (divider instanceof JComponent component) {
            component.setBackground(ThemeManager.workspace());
            component.setBorder(border);
        }
    }
}
