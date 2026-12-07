package com.nexodb.ui;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.InputEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.TransferHandler;

/** Routes file drops to SQL documents and leaves text transfers with the editor. */
final class SqlFileTransferHandler extends TransferHandler {
    private final TransferHandler textTransfers;
    private final Predicate<List<Path>> open;

    SqlFileTransferHandler(TransferHandler textTransfers, Predicate<List<Path>> open) {
        this.textTransfers = textTransfers;
        this.open = open;
    }

    @Override public boolean canImport(TransferSupport support) {
        if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            if (support.isDrop()) {
                if ((support.getSourceDropActions() & COPY) == 0) return false;
                support.setDropAction(COPY);
            }
            return true;
        }
        return textTransfers != null && textTransfers.canImport(support);
    }

    @Override public boolean importData(TransferSupport support) {
        if (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            return textTransfers != null && textTransfers.importData(support);
        }
        if (!canImport(support)) return false;
        try {
            Object value = support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
            if (!(value instanceof List<?> files)) return false;
            List<Path> scripts = files.stream().filter(File.class::isInstance).map(File.class::cast)
                    .filter(file -> file.getName().toLowerCase(Locale.ROOT).endsWith(".sql"))
                    .map(File::toPath).distinct().toList();
            return !scripts.isEmpty() && open.test(scripts);
        } catch (UnsupportedFlavorException | IOException error) {
            return false;
        }
    }

    @Override public boolean canImport(JComponent component, DataFlavor[] flavors) {
        for (DataFlavor flavor : flavors) if (DataFlavor.javaFileListFlavor.equals(flavor)) return true;
        return textTransfers != null && textTransfers.canImport(component, flavors);
    }

    @Override public boolean importData(JComponent component, Transferable data) {
        return importData(new TransferSupport(component, data));
    }

    @Override public int getSourceActions(JComponent component) {
        return textTransfers == null ? NONE : textTransfers.getSourceActions(component);
    }

    @Override public void exportToClipboard(JComponent component, Clipboard clipboard, int action) {
        if (textTransfers != null) textTransfers.exportToClipboard(component, clipboard, action);
    }

    @Override public void exportAsDrag(JComponent component, InputEvent event, int action) {
        if (textTransfers != null) textTransfers.exportAsDrag(component, event, action);
    }

    @Override public Icon getVisualRepresentation(Transferable data) {
        return textTransfers == null ? null : textTransfers.getVisualRepresentation(data);
    }
}

