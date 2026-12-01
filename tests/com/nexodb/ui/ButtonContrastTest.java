package com.nexodb.ui;

import com.nexodb.util.AppSettings;

import javax.swing.UIManager;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;

/** Ensures focused/default dialog buttons retain readable text in both themes. */
public final class ButtonContrastTest {
    public static void main(String[] args) throws Exception {
        Path settings = Files.createTempFile("adisdb-button-theme-", ".properties");
        System.setProperty("nexodb.settingsFile", settings.toString());
        try {
            ThemeManager.select("light");
            assertContrast("light");
            ThemeManager.select("dark");
            assertContrast("dark");
            System.out.println("ButtonContrastTest: OK (foco y estado predeterminado legibles en claro y oscuro)");
        } finally {
            Files.deleteIfExists(settings);
            System.clearProperty("nexodb.settingsFile");
        }
    }

    private static void assertContrast(String theme) {
        Color background = UIManager.getColor("Button.default.focusedBackground");
        Color foreground = UIManager.getColor("Button.default.focusedForeground");
        if (background == null || foreground == null) throw new AssertionError("Faltan colores de foco en " + theme);
        if (contrast(background, foreground) < 4.5) {
            throw new AssertionError("Contraste insuficiente en " + theme + ": " + background + " / " + foreground);
        }
    }

    private static double contrast(Color first, Color second) {
        double a = luminance(first), b = luminance(second);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.03928 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
