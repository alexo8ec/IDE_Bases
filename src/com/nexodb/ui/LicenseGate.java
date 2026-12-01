package com.nexodb.ui;

import static com.nexodb.util.I18n.tr;
import com.nexodb.licensing.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.*;
import java.time.*;

/** Activated by the application entry point; library/component tests do not start an application. */
public final class LicenseGate {
    private static volatile boolean application;
    private LicenseGate(){}
    public static boolean start(){application=true;return ensure(null);}
    public static boolean licensed(){if(!application)return true;return access(null,false);}
    public static boolean ensure(Component owner){if(!application)return true;return access(owner,true);}
    public static boolean show(Component owner){
        try {
            LicenseManager manager=LicenseManager.configured();
            Instant now=Instant.now();
            try {
                var license=manager.installed(now);
                manager.record(license,now);
                return showInstalled(owner,license,now);
            } catch(Exception ignored) {
                var trial=manager.trial(now);
                String reason=trial.active()
                        ? tr("Período de prueba activo: ")+trial.daysRemaining()+tr(" días restantes.")
                        : tr("El período de prueba de 15 días terminó. Activa una licencia para continuar.");
                return activate(owner,reason);
            }
        } catch(Exception error) { return activate(owner,error.getMessage()); }
    }

    /** Shows the current license as information first; replacement remains an explicit action. */
    private static boolean showInstalled(Component owner,LicenseCodec.License license,Instant now){
        java.time.format.DateTimeFormatter format=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
        String expiry=license.unlimited()?tr("Ilimitada"):format.format(license.expires());
        String remaining=license.unlimited()?tr("Sin vencimiento"):
                tr("Quedan ")+Math.max(0,Duration.between(now,license.expires()).toDays())+tr(" días");
        JTextArea details=new JTextArea(
                tr("Cliente: ")+license.customer()+"\n"+
                tr("Identificador: ")+license.id()+"\n"+
                tr("Emitida: ")+format.format(license.issued())+"\n"+
                tr("Inicio: ")+format.format(license.starts())+"\n"+
                tr("Vigencia: ")+expiry+"\n"+
                tr("Estado: ")+remaining);
        details.setEditable(false); details.setOpaque(false); details.setBorder(new EmptyBorder(6,6,6,6));
        JPanel content=new JPanel(new BorderLayout(8,8));
        content.add(new JLabel(tr("Licencia activa"),IconFactory.of(IconFactory.Kind.KEY,24),JLabel.LEADING),BorderLayout.NORTH);
        content.add(details,BorderLayout.CENTER);
        int answer=JOptionPane.showOptionDialog(DialogPosition.owner(owner),content,tr("Licencia de AdisDB"),
                JOptionPane.DEFAULT_OPTION,JOptionPane.INFORMATION_MESSAGE,null,
                new Object[]{tr("Cargar otra licencia…"),tr("Cerrar")},tr("Cerrar"));
        if(answer==0){
            String reason=tr("La licencia actual se conservará hasta confirmar una licencia nueva.");
            return activate(owner,reason);
        }
        return true;
    }
    private static boolean access(Component owner,boolean prompt){
        try{LicenseManager manager=LicenseManager.configured();Instant now=Instant.now();try{var license=manager.installed(now);manager.record(license,now);return true;}catch(Exception licenseError){var trial=manager.trial(now);if(trial.active())return true;String reason=tr("El período de prueba de 15 días terminó. Activa una licencia para continuar.");return prompt&&activate(owner,reason);}}
        catch(Exception error){return prompt&&activate(owner,error.getMessage());}
    }
    private static boolean activate(Component owner,String reason){
        if(GraphicsEnvironment.isHeadless())return false;JTextArea token=new JTextArea(7,65);token.setLineWrap(true);token.setWrapStyleWord(true);JLabel status=new JLabel(reason);JPanel content=new JPanel(new BorderLayout(8,10));JPanel top=new JPanel(new GridLayout(0,1,4,6));top.add(new JLabel(tr("Carga tu archivo .nexolicense o pega la clave completa.")));top.add(new JLabel(tr("Cada instalación dispone de 15 días de prueba. Las actualizaciones no reinician ese período.")));top.add(new JLabel(tr("Las licencias son transferibles y pueden tener vencimiento o ser ilimitadas.")));content.add(top,BorderLayout.NORTH);content.add(new JScrollPane(token));JPanel bottom=new JPanel(new BorderLayout(8,6));JButton browse=new JButton(tr("Cargar licencia…"));bottom.add(browse,BorderLayout.WEST);bottom.add(status,BorderLayout.SOUTH);content.add(bottom,BorderLayout.SOUTH);
        browse.addActionListener(e->{JFileChooser chooser=new JFileChooser();chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("AdisDB license","nexolicense"));if(chooser.showOpenDialog(DialogPosition.owner(content))==JFileChooser.APPROVE_OPTION)try{Path file=chooser.getSelectedFile().toPath();if(Files.size(file)>32768)throw new IllegalArgumentException(tr("Archivo de licencia no válido."));token.setText(Files.readString(file));}catch(Exception error){status.setText(error.getMessage());}});
        while(true){int answer=JOptionPane.showOptionDialog(DialogPosition.owner(owner),content,tr("Activar AdisDB"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,IconFactory.of(IconFactory.Kind.KEY,32),new String[]{tr("Activar"),tr("Cancelar")},tr("Activar"));if(answer!=0)return false;
            try{LicenseManager manager=LicenseManager.configured();var license=manager.verify(token.getText(),Instant.now());String duration=license.unlimited()?tr("Ilimitada"):license.expires().atZone(ZoneId.systemDefault()).toLocalDate().toString();if(!Confirmations.ask(owner,"Activar licencia",license.customer()+"\n"+license.id()+"\n"+tr("Vigencia: ")+duration+"\n"+tr("¿Guardar y activar esta licencia en este equipo?")))continue;manager.activate(token.getText(),Instant.now());JOptionPane.showMessageDialog(DialogPosition.owner(owner),tr("Licencia activada.")+"\n"+license.customer()+"\n"+duration);return true;}catch(Exception error){status.setText(error.getMessage());}
        }
    }
}
