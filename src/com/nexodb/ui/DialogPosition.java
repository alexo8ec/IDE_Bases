package com.nexodb.ui;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.GraphicsConfiguration;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;

public final class DialogPosition {
    private DialogPosition() {}

    /**
     * Use the visible window as Swing's placement reference. A detached component
     * or a dialog with no visible owner uses Swing's screen-centered fallback.
     */
    public static Window owner(Component invoker) {
        if (invoker == null) return null;
        Window window = invoker instanceof Window owner ? owner : SwingUtilities.getWindowAncestor(invoker);
        while (window != null && !window.isShowing()) {
            window = window.getOwner();
        }
        return window;
    }

    static Rectangle usableBounds(GraphicsConfiguration configuration) {
        Toolkit toolkit = Toolkit.getDefaultToolkit();
        if (configuration == null) return new Rectangle(toolkit.getScreenSize());
        Rectangle bounds = configuration.getBounds();
        var insets = toolkit.getScreenInsets(configuration);
        return new Rectangle(bounds.x + insets.left, bounds.y + insets.top,
                bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
    }

    static Rectangle fitBounds(Rectangle window, Rectangle area) {
        int width = Math.min(window.width, area.width);
        int height = Math.min(window.height, area.height);
        int x = Math.max(area.x, Math.min(window.x, area.x + area.width - width));
        int y = Math.max(area.y, Math.min(window.y, area.y + area.height - height));
        return new Rectangle(x, y, width, height);
    }
}
