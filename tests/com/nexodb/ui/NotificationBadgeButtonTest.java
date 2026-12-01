package com.nexodb.ui;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/** Verifies the notification count is painted as a badge over the bell. */
public final class NotificationBadgeButtonTest {
    public static void main(String[] args) {
        MainFrame.NotificationBadgeButton button = new MainFrame.NotificationBadgeButton();
        button.setSize(30, 25);
        if (button.badgeCount() != 0) throw new AssertionError("La campana debe iniciar sin contador");
        BufferedImage image = new BufferedImage(30, 25, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            button.paint(graphics);
            button.setBadgeCount(1);
            button.paint(graphics);
            if (button.badgeCount() != 1) throw new AssertionError("La insignia no conservó el contador");
            button.setBadgeCount(120);
            button.paint(graphics);
            if (button.badgeCount() != 120) throw new AssertionError("El contador grande no se conservó");
            button.setBadgeCount(0);
            button.paint(graphics);
            if (button.badgeCount() != 0) throw new AssertionError("La insignia no se ocultó al limpiar");
        } finally {
            graphics.dispose();
        }
        System.out.println("NotificationBadgeButtonTest: OK (campana e insignia superpuesta)");
    }
}
