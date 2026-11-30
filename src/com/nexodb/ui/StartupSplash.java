package com.nexodb.ui;

import com.nexodb.util.AppVersion;
import com.nexodb.util.ProductBrand;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/** Professional startup surface shown while AdisDB rebuilds its desktop. */
public final class StartupSplash {
    private StartupSplash() {}

    public static void show(Runnable ready) {
        if (GraphicsEnvironment.isHeadless()) {
            ready.run();
            return;
        }
        StartupPanel panel = new StartupPanel();
        JWindow window = new JWindow();
        window.setContentPane(panel);
        window.pack();
        window.setLocationRelativeTo(null);
        window.setVisible(true);

        String[] messages = {
                "Preparando el entorno de AdisDB…",
                "Recreando el área de trabajo…",
                "Listando conexiones guardadas…",
                "Cargando preferencias e idioma…",
                "Preparando el explorador de objetos…",
                "Área de trabajo lista"
        };
        int[] values = {10, 28, 47, 65, 84, 100};
        Timer stages = new Timer(460, null);
        stages.addActionListener(new AbstractAction() {
            private int index;

            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                if (index < messages.length) {
                    panel.updateStage(messages[index], values[index]);
                    index++;
                    return;
                }
                stages.stop();
                Timer finish = new Timer(260, closeEvent -> {
                    ((Timer) closeEvent.getSource()).stop();
                    window.dispose();
                    ready.run();
                });
                finish.setRepeats(false);
                finish.start();
            }
        });
        stages.setInitialDelay(180);
        stages.start();
    }

    private static final class StartupPanel extends JPanel {
        private final JLabel stage = new JLabel("Iniciando…");
        private final JLabel version = new JLabel(" ");
        private final JProgressBar progress = new JProgressBar(0, 100);
        private final BufferedImage icon;

        StartupPanel() {
            icon = readIcon();
            setOpaque(false);
            setPreferredSize(new Dimension(590, 332));
            setLayout(new BorderLayout());
            setBorder(BorderFactory.createLineBorder(ThemeManager.color(0xB9C9D8, 0x3A4B5C), 1));

            JPanel content = new JPanel(new GridBagLayout());
            content.setOpaque(false);
            content.setBorder(new EmptyBorder(34, 40, 28, 40));
            GridBagConstraints constraints = new GridBagConstraints();
            constraints.gridx = 0;
            constraints.anchor = GridBagConstraints.CENTER;
            constraints.insets = new Insets(0, 0, 10, 0);
            if (icon != null) {
                JLabel logo = new JLabel(new ImageIcon(icon.getScaledInstance(62, 62, Image.SCALE_SMOOTH)));
                constraints.gridy = 0;
                constraints.insets = new Insets(0, 0, 16, 0);
                content.add(logo, constraints);
            }
            JLabel title = new JLabel(ProductBrand.NAME);
            title.setFont(title.getFont().deriveFont(Font.BOLD, 28f));
            title.setForeground(ThemeManager.color(0x17324D, 0xF1F7FF));
            constraints.gridy = 1;
            content.add(title, constraints);

            JLabel subtitle = new JLabel("Suite AdisOne · Cliente profesional de bases de datos");
            subtitle.setForeground(ThemeManager.color(0x526575, 0xB7C9DC));
            constraints.gridy = 2;
            constraints.insets = new Insets(0, 0, 24, 0);
            content.add(subtitle, constraints);

            stage.setForeground(ThemeManager.color(0x25445E, 0xD8E7F5));
            stage.setFont(stage.getFont().deriveFont(Font.PLAIN, 13f));
            constraints.gridy = 3;
            constraints.insets = new Insets(0, 0, 9, 0);
            content.add(stage, constraints);

            progress.setPreferredSize(new Dimension(420, 8));
            progress.setStringPainted(false);
            progress.setBorderPainted(false);
            progress.setOpaque(false);
            constraints.gridy = 4;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            constraints.weightx = 1;
            constraints.insets = new Insets(0, 0, 12, 0);
            content.add(progress, constraints);

            version.setText("Versión " + AppVersion.current());
            version.setForeground(ThemeManager.color(0x708396, 0x849AB0));
            version.setFont(version.getFont().deriveFont(Font.PLAIN, 11f));
            constraints.gridy = 5;
            constraints.fill = GridBagConstraints.NONE;
            constraints.weightx = 0;
            constraints.insets = new Insets(0, 0, 0, 0);
            content.add(version, constraints);
            add(content, BorderLayout.CENTER);
        }

        void updateStage(String text, int value) {
            stage.setText(text);
            progress.setValue(value);
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                Color top = ThemeManager.color(0xF8FBFD, 0x182533);
                Color bottom = ThemeManager.color(0xDCEAF4, 0x101820);
                g.setPaint(new GradientPaint(0, 0, top, getWidth(), getHeight(), bottom));
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(new Color(255, 255, 255, ThemeManager.isDark() ? 8 : 95));
                g.fill(new RoundRectangle2D.Double(22, 18, getWidth() - 44, getHeight() - 36, 18, 18));
            } finally {
                g.dispose();
            }
            super.paintComponent(graphics);
        }

        private static BufferedImage readIcon() {
            try {
                return ImageIO.read(StartupSplash.class.getResource("/com/nexodb/assets/adisdb-icon.png"));
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
