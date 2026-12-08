package com.nexodb.ui;

import com.nexodb.tools.SqlProjectService;
import com.nexodb.util.AppSettings;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.nio.file.Path;
import static com.nexodb.util.I18n.tr;

/** Preferences for appearance/language. Git settings are opened from the Git menu. */
final class PreferencesDialog {
    private record Option(String id,String label){public String toString(){return tr(label);}}
    private PreferencesDialog(){}
    static void show(Window owner){
        JDialog dialog = new JDialog(owner, tr("Idioma y apariencia"), Dialog.ModalityType.APPLICATION_MODAL);
        JPanel general = generalPage();
        dialog.add(general, BorderLayout.CENTER);
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        footer.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ThemeManager.seam()));
        JButton cancel = new JButton(tr("Cancelar")), ok = new JButton(tr("Aceptar"));
        footer.add(cancel);
        footer.add(ok);
        dialog.add(footer, BorderLayout.SOUTH);
        dialog.getRootPane().setDefaultButton(ok);
        cancel.addActionListener(e -> dialog.dispose());
        ok.addActionListener(e -> {
            String shell = selected(general, "theme", ThemeManager.preference());
            String editor = selected(general, "editor.theme", ThemeManager.editorPreference());
            String language = selected(general, "language", AppSettings.get("language", "es"));
            String zoom = selected(general, "ui.zoom", ThemeManager.interfaceZoomPreference());
            boolean zoomChanged = !zoom.equals(ThemeManager.interfaceZoomPreference());
            if (zoomChanged) ThemeManager.saveInterfaceZoom(zoom);
            AppSettings.put("language", language);
            UiLanguage.change(language);
            ThemeManager.selectEditorTheme(editor);
            dialog.dispose();
            boolean themeChanged = !ThemeManager.preference().equals(shell);
            if ((themeChanged || zoomChanged) && owner instanceof MainFrame frame) {
                if (themeChanged) ThemeManager.saveForRestart(shell);
                int restart = JOptionPane.showConfirmDialog(DialogPosition.owner(owner),
                        tr("¿Reiniciar AdisDB ahora para aplicar los cambios de apariencia?"),
                        tr("Reiniciar AdisDB"), JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
                if (restart == JOptionPane.YES_OPTION) {
                    SwingUtilities.invokeLater(frame::restartApplication);
                }
            }
        });
        dialog.setMinimumSize(new Dimension(470, 320));
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }
    static void showGit(Window owner){
        JDialog dialog=new JDialog(owner,tr("Configuración de Git"),Dialog.ModalityType.APPLICATION_MODAL);dialog.setLayout(new BorderLayout());
        JPanel header=new JPanel(new BorderLayout(8,0));header.setBorder(new EmptyBorder(8,10,8,10));JTextField search=new JTextField();search.putClientProperty("JTextField.placeholderText",tr("Buscar configuración"));header.add(search,BorderLayout.WEST);header.add(new JLabel(tr("Configura Git para este usuario.")),BorderLayout.CENTER);dialog.add(header,BorderLayout.NORTH);
        JPanel git=gitPage();dialog.add(new JScrollPane(git),BorderLayout.CENTER);
        JPanel footer=new JPanel(new FlowLayout(FlowLayout.RIGHT,8,8));JButton cancel=new JButton(tr("Cancelar")),ok=new JButton(tr("Aceptar"));footer.add(cancel);footer.add(ok);dialog.add(footer,BorderLayout.SOUTH);cancel.addActionListener(e->dialog.dispose());ok.addActionListener(e->{try{saveGit(git);dialog.dispose();}catch(Exception error){JOptionPane.showMessageDialog(DialogPosition.owner(owner),error.getMessage(),tr("Configuración de Git"),JOptionPane.WARNING_MESSAGE);}});dialog.setMinimumSize(new Dimension(760,520));dialog.setSize(900,620);dialog.setLocationRelativeTo(owner);dialog.setVisible(true);
    }
    private static JPanel generalPage() {
        JPanel page = page(tr("Entorno"), tr("Idioma y apariencia"));
        addRow(page, "Idioma", combo("language", new Option[]{new Option("es", "Español"),
                new Option("en", "English"), new Option("system", "Según el sistema")}, AppSettings.get("language", "es")), 2);
        addRow(page, "Tema de la aplicación", combo("theme", new Option[]{new Option("system", "Según el sistema"),
                new Option("light", "Claro"), new Option("dark", "Oscuro")}, ThemeManager.preference()), 3);
        addRow(page, "Tema del editor SQL", combo("editor.theme", new Option[]{new Option("workspace", "Tema de la aplicación"),
                new Option("light", "Claro"), new Option("dark", "Oscuro")}, ThemeManager.editorPreference()), 4);
        addRow(page, "Zoom de la aplicación", combo("ui.zoom", new Option[]{
                new Option(ThemeManager.DEFAULT_ZOOM, "Predeterminado"), new Option("80", "80%"), new Option("85", "85%"),
                new Option("90", "90%"), new Option("100", "100%"), new Option("110", "110%"),
                new Option("125", "125%"), new Option("150", "150%")}, ThemeManager.interfaceZoomPreference()), 5);
        return page;
    }
    private static JPanel gitPage(){JPanel page=page(tr("Todas las configuraciones > Control de código fuente > Configuración de Git"),tr("Configuración global de Git"));JTextField location=text("git.defaultLocation",AppSettings.get("git.defaultLocation",Path.of(System.getProperty("user.home","."),"source","repos").toString()));JButton browse=new JButton();browse.setIcon(IconFactory.of(IconFactory.Kind.FOLDER,15));browse.setToolTipText(tr("Seleccionar carpeta de repositorios"));browse.addActionListener(e->{JFileChooser chooser=new JFileChooser(location.getText());chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);if(chooser.showOpenDialog(page)==JFileChooser.APPROVE_OPTION)location.setText(chooser.getSelectedFile().toPath().toString());});JPanel path=new JPanel(new BorderLayout(4,0));path.add(location,BorderLayout.CENTER);path.add(browse,BorderLayout.EAST);addRow(page,tr("Ubicación predeterminada"),path,2);addRow(page,tr("Nombre de usuario Git"),text("git.userName",AppSettings.get("git.userName","")),3);addRow(page,tr("Correo electrónico Git"),text("git.userEmail",AppSettings.get("git.userEmail","")),4);addRow(page,tr("Rama predeterminada"),text("git.defaultBranch",AppSettings.get("git.defaultBranch","main")),5);addCheck(page,tr("Activar automáticamente varios repositorios"),"git.autoActivate",true,6);addCheck(page,tr("Cerrar espacios que no sean Git al abrir un repositorio"),"git.closeNonGit",true,7);addCheck(page,tr("Aplicar commit a los cambios después de merge"),"git.commitAfterMerge",true,8);addCheck(page,tr("Permitir push --force-with-lease"),"git.forceWithLease",false,9);addCheck(page,tr("Abrir el explorador al abrir un repositorio Git"),"git.openExplorer",true,10);addCheck(page,tr("Cargar automáticamente el proyecto al abrir un repositorio"),"git.autoLoadProject",true,11);addCheck(page,tr("Restaurar la ventana Git al reiniciar"),"git.restoreWindow",false,12);page.putClientProperty("git.location",location);return page;}
    private static JPanel page(String title,String subtitle){JPanel page=new JPanel(new GridBagLayout());page.setBorder(new EmptyBorder(20,34,20,34));JLabel heading=new JLabel(title);heading.setFont(heading.getFont().deriveFont(Font.BOLD,18f));page.add(heading,gbc(0,0,2));JLabel note=new JLabel(subtitle);note.setForeground(ThemeManager.color(0x526575,0xA8B4C2));page.add(note,gbc(0,1,2));return page;}
    private static JLabel label(String text){return new JLabel(tr(text));}
    private static JTextField text(String key,String value){JTextField field=new JTextField(value,28);field.putClientProperty("adisdb.key",key);return field;}
    private static JComboBox<Option> combo(String key,Option[] values,String selected){JComboBox<Option> box=new JComboBox<>(values);for(int i=0;i<values.length;i++)if(values[i].id().equals(selected))box.setSelectedIndex(i);box.putClientProperty("adisdb.key",key);return box;}
    private static void addRow(JPanel page,String caption,JComponent input,int row){page.add(label(caption),gbc(0,row));page.add(input,gbc(1,row));}
    private static void addCheck(JPanel page,String caption,String key,boolean defaultValue,int row){JCheckBox check=new JCheckBox(tr(caption),Boolean.parseBoolean(AppSettings.get(key,Boolean.toString(defaultValue))));check.putClientProperty("adisdb.key",key);page.add(check,gbc(0,row,2));}
    private static GridBagConstraints gbc(int x,int y){return gbc(x,y,1);}private static GridBagConstraints gbc(int x,int y,int width){GridBagConstraints g=new GridBagConstraints();g.gridx=x;g.gridy=y;g.gridwidth=width;g.insets=new Insets(7,0,7,14);g.anchor=GridBagConstraints.WEST;g.fill=x==1?GridBagConstraints.HORIZONTAL:GridBagConstraints.NONE;g.weightx=x==1?1:0;return g;}
    private static String selected(JPanel page,String key,String fallback){for(Component component:page.getComponents())if(component instanceof JComponent c&&key.equals(c.getClientProperty("adisdb.key"))){if(c instanceof JComboBox<?> box&&box.getSelectedItem() instanceof Option option)return option.id();if(c instanceof JTextField field)return field.getText();}return fallback;}
    private static void saveGit(JPanel page)throws Exception{for(Component component:page.getComponents())if(component instanceof JComponent c){Object key=c.getClientProperty("adisdb.key");if(!(key instanceof String name))continue;if(c instanceof JCheckBox check)AppSettings.put(name,Boolean.toString(check.isSelected()));else if(c instanceof JTextField field)AppSettings.put(name,field.getText().trim());}Object location=page.getClientProperty("git.location");if(location instanceof JTextField field)AppSettings.put("git.defaultLocation",field.getText().trim());String user=AppSettings.get("git.userName","").trim(),email=AppSettings.get("git.userEmail","").trim();if(!user.isBlank()&&!email.isBlank()){SqlProjectService.GitResult result=SqlProjectService.configureGlobalIdentity(user,email);if(!result.ok())throw new IllegalStateException(result.output());}}
    static void apply(String language,String theme,Component... roots){AppSettings.put("language",language);ThemeManager.select(theme);UiLanguage.change(language,roots);}
}
