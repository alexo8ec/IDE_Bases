package com.nexodb.ui;

import com.nexodb.util.AppSettings;
import com.nexodb.util.I18n;
import javax.swing.*;
import java.awt.*;
import static com.nexodb.util.I18n.tr;

final class PreferencesDialog {
    private record Option(String id, String label) { public String toString() { return tr(label); } }
    private PreferencesDialog() {}
    static void show(Window owner) {
        JComboBox<Option> language = new JComboBox<>(new Option[]{new Option("es", "Español"),
                new Option("en", "English"), new Option("system", "Según el sistema")});
        JComboBox<Option> theme = new JComboBox<>(new Option[]{new Option("system", "Según el sistema"),
                new Option("light", "Claro"), new Option("dark", "Oscuro")});
        select(language, AppSettings.get("language", "es"));
        select(theme, ThemeManager.preference());
        String previousTheme = ThemeManager.preference();
        JPanel fields = new JPanel(new GridLayout(0, 2, 12, 12));
        fields.add(UiLanguage.text(new JLabel(tr("Idioma")), UiLanguage.key("Idioma"))); fields.add(language);
        fields.add(UiLanguage.text(new JLabel(tr("Apariencia")), UiLanguage.key("Apariencia"))); fields.add(theme);
        JPanel content = new JPanel(new BorderLayout(12, 18));
        content.add(fields, BorderLayout.CENTER);
        content.add(UiLanguage.text(new JLabel(tr("El idioma se aplica al guardar; el cambio de tema solicitará reiniciar AdisDB.")), UiLanguage.key("El idioma se aplica al guardar; el cambio de tema solicitará reiniciar AdisDB.")), BorderLayout.SOUTH);
        if (JOptionPane.showConfirmDialog(DialogPosition.owner(owner), content, tr("Preferencias"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                String selectedTheme = ((Option) theme.getSelectedItem()).id();
                String selectedLanguage = ((Option) language.getSelectedItem()).id();
                AppSettings.put("language", selectedLanguage);
                UiLanguage.change(selectedLanguage);
                if (!previousTheme.equals(selectedTheme) && owner instanceof MainFrame frame) {
                    int restart = JOptionPane.showConfirmDialog(DialogPosition.owner(owner),
                            tr("El tema cambió. ¿Reiniciar AdisDB ahora para aplicar todos los estilos correctamente?"),
                            tr("Reiniciar AdisDB"), JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
                    if (restart == JOptionPane.YES_OPTION) {
                        ThemeManager.saveForRestart(selectedTheme);
                        SwingUtilities.invokeLater(frame::restartApplication);
                    }
                }
            } catch (IllegalStateException error) {
                JOptionPane.showMessageDialog(DialogPosition.owner(owner), error.getMessage(), tr("Preferencias"), JOptionPane.WARNING_MESSAGE);
            }
        }
    }
    static void apply(String language, String theme, Component... roots) {
        AppSettings.put("language", language);
        ThemeManager.select(theme);
        UiLanguage.change(language, roots);
    }
    private static void select(JComboBox<Option> box, String id) {
        for (int i = 0; i < box.getItemCount(); i++) if (box.getItemAt(i).id().equals(id)) box.setSelectedIndex(i);
    }
}
