package com.nexodb.ui;

import com.nexodb.db.TlsCertificateAuthority;
import javax.net.ssl.SSLContext;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import static com.nexodb.util.I18n.tr;

final class TlsAuthorityPicker extends JPanel {
    private final JCheckBox tls;
    private final JLabel name = new JLabel();
    private final JButton reset = UiLanguage.button("Usar confianza predeterminada");
    private final Runnable changed;
    private SSLContext authority;

    TlsAuthorityPicker(JCheckBox tls, Runnable changed) {
        super(new BorderLayout(6, 0));
        this.tls = tls;
        this.changed = changed;
        var select = UiLanguage.button("Elegir CA…");
        var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
        buttons.add(select);
        buttons.add(reset);
        add(name, BorderLayout.CENTER);
        add(buttons, BorderLayout.EAST);
        name.setText(tr("Autoridad TLS predeterminada"));
        select.setEnabled(tls.isSelected());
        reset.setVisible(false);
        tls.addItemListener(event -> {
            select.setEnabled(tls.isSelected());
            reset.setEnabled(tls.isSelected());
        });
        select.addActionListener(event -> {
            var chooser = new JFileChooser();
            chooser.setFileFilter(new FileNameExtensionFilter(tr("Certificados X.509"), "pem", "crt", "cer", "der"));
            if (chooser.showOpenDialog(DialogPosition.owner(this)) != JFileChooser.APPROVE_OPTION) return;
            var path = chooser.getSelectedFile().toPath();
            try {
                load(path);
            } catch (Exception error) {
                JOptionPane.showMessageDialog(DialogPosition.owner(this), error.getLocalizedMessage(),
                        tr("No se pudo cargar la autoridad TLS"), JOptionPane.ERROR_MESSAGE);
            }
        });
        reset.addActionListener(event -> {
            authority = null;
            name.setText(tr("Autoridad TLS predeterminada"));
            reset.setVisible(false);
            changed.run();
        });
    }

    void load(Path path) throws Exception {
        authority = TlsCertificateAuthority.from(path);
        name.setText(tr("CA TLS: %s", path.getFileName()));
        reset.setVisible(true);
        changed.run();
    }

    SSLContext context() { return tls.isSelected() ? authority : null; }
}
