package com.nexodb.ui;

import com.formdev.flatlaf.*;
import com.nexodb.model.*;
import com.nexodb.util.I18n;
import com.nexodb.util.SecretStore;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;

public final class ConnectionFeedbackTest {
    public static void main(String[] args)throws Exception {
        verifySavedCredentials();
        if (SecretStore.backendName().equals("Windows DPAPI")) verifyEditingUnavailableCredential();
        verifyInterruptedCatalog();
        verifyMissingPassword();
        I18n.initialize("en");
        SwingUtilities.invokeAndWait(()->{
            try {
                ConnectionProfile profile=new ConnectionProfile("test","Test server",DatabaseType.MYSQL,"localhost",3306,"db1","demo_user","jdbc:test?password=DO_NOT_DISPLAY","","",true);
                for(boolean dark:new boolean[]{false,true}){
                    if(dark)FlatDarkLaf.setup();else FlatLightLaf.setup();
                    JPanel panel=ConnectionTestFeedback.success(profile,"MySQL 8","db1",125);
                    String visible=text(panel);
                    if(!visible.contains("Connection successful!")||!visible.contains("demo_user")||visible.contains("DO_NOT_DISPLAY")||visible.contains("jdbc:test"))throw new AssertionError(visible);
                    Path folder=Path.of("build/previews");Files.createDirectories(folder);
                    panel.setSize(570,320);layout(panel);BufferedImage image=new BufferedImage(570,320,BufferedImage.TYPE_INT_RGB);
                    Graphics2D graphics=image.createGraphics();panel.printAll(graphics);graphics.dispose();
                    ImageIO.write(image,"png",folder.resolve(dark?"connection-test-dark.png":"connection-test-light.png").toFile());
                }
                FlatLightLaf.setup();
            }catch(Exception error){throw new RuntimeException(error);}
        });
        String sshMessage = ConnectionDialog.connectionFailureMessage(
                new java.util.concurrent.ExecutionException(
                        new IllegalStateException("No se pudo contactar el servidor SSH bastion.example:22.",
                                new java.net.ConnectException("Connection refused: getsockopt"))));
        if (!sshMessage.contains("servidor SSH") || sshMessage.contains("getsockopt")) {
            throw new AssertionError("El diagnóstico SSH perdió el mensaje útil: " + sshMessage);
        }
        I18n.initialize("es");System.out.println("ConnectionFeedbackTest: OK (credential recovery, both themes, no password/URL)");
    }

    private static void verifyEditingUnavailableCredential() throws Exception {
        Path folder = Files.createTempDirectory("adisdb-credential-edit-");
        Path vault = folder.resolve("secrets.dat");
        var store = new SecretStore(vault);
        // Invalid protected data simulates an entry that exists but cannot be read by this process.
        String contents = "profile=invalid!\nssh=another-entry\n";
        try {
            Files.writeString(vault, contents);
            if (store.presence("profile") != SecretStore.Presence.UNREADABLE) throw new AssertionError("Expected unreadable");
            MainFrame.formCredential("profile", new char[0], true, false, true, false, store);
            MainFrame.formCredential("profile", new char[0], false, false, true, false, store);
            if (!Files.readString(vault).equals(contents)) throw new AssertionError("Saving the form altered a protected entry");
            if (MainFrame.formCredential("profile", new char[0], true, false, true, true, store) != null) {
                throw new AssertionError("Opening JDBC should wait for the missing password");
            }
            MainFrame.formCredential("profile", new char[0], false, true, true, false, store);
            if (store.has("profile") || !store.has("ssh")) throw new AssertionError("Explicit removal affected the wrong entry");
        } finally {
            Files.deleteIfExists(vault);
            Files.delete(folder);
        }
    }

    private static void verifyMissingPassword() {
        I18n.initialize("es");
        var denied = new java.sql.SQLException("Access denied for user 'fixture'@'localhost' (using password: NO)", "28000", 1045);
        var failure = new java.util.concurrent.ExecutionException(new IllegalStateException("Conexión rechazada", denied));
        if (!ConnectionDialog.missingDatabasePassword(failure)
                || !ConnectionDialog.connectionFailureMessage(failure).contains("no recibió una contraseña")
                || ConnectionDialog.connectionFailureMessage(failure).contains("fixture")) {
            throw new AssertionError("Expected a useful password prompt without the server's identity details");
        }
        var wrongPassword = new java.sql.SQLException("Access denied for user 'fixture'@'localhost' (using password: YES)", "28000", 1045);
        var offline = new java.sql.SQLException("Connection refused", "08001");
        if (ConnectionDialog.missingDatabasePassword(wrongPassword) || ConnectionDialog.missingDatabasePassword(offline)) {
            throw new AssertionError("Only a server rejection of an empty password should trigger the retry");
        }
        var localized = new java.sql.SQLException("Acceso denegado", "28000", 1045);
        if (!ConnectionDialog.mysqlRejectedBlankPassword(localized) || ConnectionDialog.mysqlRejectedBlankPassword(offline)) {
            throw new AssertionError("The MySQL blank password retry must recognize the native code regardless of language");
        }
    }

    private static void verifyInterruptedCatalog() throws Exception {
        var refusal = new java.net.ConnectException("Connection refused: getsockopt");
        var wrapped = new java.sql.SQLException("No se pudo abrir una conexión auxiliar.", "08001", refusal);
        var alive = testConnection(true);
        var gone = testConnection(false);
        try {
            CatalogConnectionFailure.read(gone, () -> { throw wrapped; });
            throw new AssertionError("La pérdida debe marcar la sesión afectada");
        } catch (CatalogConnectionFailure expected) {
            if (expected.getCause() != wrapped) throw new AssertionError(expected);
        }
        try {
            CatalogConnectionFailure.read(alive, () -> { throw wrapped; });
            throw new AssertionError("La lectura auxiliar debe conservar su propio diagnóstico");
        } catch (java.sql.SQLException expected) {
            if (expected != wrapped) throw new AssertionError(expected);
        }
        if (!"activo".equals(CatalogConnectionFailure.read(alive, () -> "activo")))
            throw new AssertionError("La otra sesión debe continuar");
        if (CatalogConnectionFailure.isTransportFailure(new java.sql.SQLException("permission denied", "42501"))
                || !CatalogConnectionFailure.isTransportFailure(new java.sql.SQLException("session closed", "57P05")))
            throw new AssertionError("Se confundió un permiso con una sesión cerrada");
    }

    private static java.sql.Connection testConnection(boolean valid) {
        return (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(ConnectionFeedbackTest.class.getClassLoader(),
                new Class<?>[]{java.sql.Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isClosed" -> false;
                    case "isValid" -> valid;
                    default -> throw new AssertionError(method.getName());
                });
    }

    private static void verifySavedCredentials() throws Exception {
        var ssh = new SshConfig(true, "localhost", 22, "fixture", SshConfig.Authentication.PASSWORD,
                "", "", false, 0, 10, 30);
        var profile = new ConnectionProfile("fixture", "Stored profile", DatabaseType.MYSQL, "localhost", 3306,
                "", "", "", "", "", AuthenticationMode.DATABASE, ssh, true);
        String sshId = SshConfig.secretId(profile.id());
        var databaseFailure = MainFrame.readConnectionCredentials(profile, id -> {
            if (id.equals(profile.id())) throw new java.io.IOException("The test vault denied access");
            if (id.equals(sshId)) return new char[]{'s'};
            throw new AssertionError(id);
        });
        if (!databaseFailure.unreadable() || databaseFailure.database() != null
                || !java.util.Arrays.equals(new char[]{'s'}, databaseFailure.ssh())) {
            throw new AssertionError("Database failure must preserve the valid SSH credential");
        }
        var sshFailure = MainFrame.readConnectionCredentials(profile, id -> {
            if (id.equals(sshId)) throw new java.io.IOException("The test vault denied access");
            return new char[]{'d'};
        });
        if (!sshFailure.unreadable() || sshFailure.ssh() != null
                || !java.util.Arrays.equals(new char[]{'d'}, sshFailure.database())) {
            throw new AssertionError("SSH failure must preserve the valid database credential");
        }
        var empty = MainFrame.readConnectionCredentials(profile, id -> id.equals(sshId) ? null : new char[0]);
        if (empty.unreadable() || empty.database() == null || empty.database().length != 0 || empty.ssh() != null) {
            throw new AssertionError("An explicitly empty password must differ from a missing credential");
        }
        var integrated = new ConnectionProfile("windows", "Integrated", DatabaseType.MARIADB, "", 3306,
                "", "", "", "", "", AuthenticationMode.WINDOWS, true);
        MainFrame.readConnectionCredentials(integrated, id -> { throw new AssertionError("Integrated authentication needs no password lookup"); });
    }
    private static String text(Component component){
        String value=component instanceof JLabel label?label.getText():component instanceof JTextComponent input?input.getText():"";
        if(component instanceof Container parent)for(Component child:parent.getComponents())value+="\n"+text(child);
        return value;
    }
    private static void layout(Container parent){parent.doLayout();for(Component child:parent.getComponents())if(child instanceof Container nested)layout(nested);}
}
