package com.nexodb.ui;

import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

/**
 * JTabbedPane that avoids a JDK BasicTabbedPaneUI lifecycle race when a
 * scrollable tab layout is rebuilt during a look-and-feel change.
 */
final class SafeTabbedPane extends JTabbedPane {
    private boolean rebuilding;

    @Override public void updateUI() {
        boolean scrollable = getTabLayoutPolicy() == SCROLL_TAB_LAYOUT;
        if (scrollable) setTabLayoutPolicy(WRAP_TAB_LAYOUT);
        rebuilding = true;
        try {
            super.updateUI();
        } finally {
            rebuilding = false;
        }
        if (scrollable) {
            SwingUtilities.invokeLater(() -> {
                if (rebuilding || !isDisplayable()) return;
                setTabLayoutPolicy(SCROLL_TAB_LAYOUT);
            });
        }
    }

    @Override public void removeNotify() {
        if (getTabLayoutPolicy() == SCROLL_TAB_LAYOUT) setTabLayoutPolicy(WRAP_TAB_LAYOUT);
        super.removeNotify();
    }
}
