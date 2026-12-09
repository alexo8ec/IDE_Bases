package com.nexodb.ui;

import com.nexodb.util.SqlFiles;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

final class LargeSqlFilePanel extends JPanel {
    private final SqlFiles.Large file;
    private final JTextArea text = new JTextArea();
    private final JLabel status = new JLabel(" ");
    private final JButton previous = new JButton(tr("Anterior"));
    private final JButton next = new JButton(tr("Siguiente"));
    private final JButton go = new JButton(tr("Ir a página"));
    private final JSpinner pageNumber;
    private long current = -1;
    private boolean loading;

    LargeSqlFilePanel(SqlFiles.Large file, Consumer<Path> restore) {
        super(new BorderLayout(8, 8));
        this.file = file;
        setBorder(new EmptyBorder(10, 12, 10, 12));
        JLabel heading = new JLabel(tr("Archivo SQL · Solo lectura · %.1f MiB", file.bytes() / (1024.0 * 1024.0)));
        heading.setToolTipText(file.path().toString());
        add(heading, BorderLayout.NORTH);

        text.setEditable(false);
        text.setLineWrap(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, text.getFont().getSize()));
        text.getAccessibleContext().setAccessibleName(tr("Contenido del archivo SQL"));
        add(new JScrollPane(text), BorderLayout.CENTER);

        Long firstPage = 1L;
        Long finalPage = file.pages();
        pageNumber = new JSpinner(new SpinnerNumberModel(firstPage, firstPage, finalPage, firstPage));
        ((JSpinner.DefaultEditor) pageNumber.getEditor()).getTextField().setColumns(8);
        pageNumber.getAccessibleContext().setAccessibleName(tr("Página"));
        previous.addActionListener(event -> load(current - 1));
        next.addActionListener(event -> load(current + 1));
        go.addActionListener(event -> {
            try {
                pageNumber.commitEdit();
                load(((Number) pageNumber.getValue()).longValue() - 1);
            } catch (java.text.ParseException error) {
                status.setText(tr("Escribe un número de página válido."));
            }
        });
        JButton importSql = new JButton(tr("Importar / restaurar SQL…"), IconFactory.of(IconFactory.Kind.DATABASE, 16));
        importSql.addActionListener(event -> restore.accept(file.path()));
        JPanel navigation = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        navigation.add(previous);
        navigation.add(next);
        navigation.add(pageNumber);
        navigation.add(go);
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.add(navigation, BorderLayout.WEST);
        actions.add(importSql, BorderLayout.EAST);
        JPanel footer = new JPanel(new BorderLayout(4, 6));
        footer.add(status, BorderLayout.NORTH);
        footer.add(actions, BorderLayout.SOUTH);
        add(footer, BorderLayout.SOUTH);
        load(0);
    }

    SqlFiles.Large file() { return file; }

    private void load(long index) {
        if (loading || index < 0 || index >= file.pages()) return;
        loading = true;
        status.setText(tr("Leyendo página %s…", index + 1));
        updateNavigation();
        new SwingWorker<SqlFiles.Page, Void>() {
            @Override protected SqlFiles.Page doInBackground() throws Exception { return file.readPage(index); }

            @Override protected void done() {
                try {
                    SqlFiles.Page page = get();
                    text.setText(page.text());
                    text.setCaretPosition(0);
                    current = index;
                    pageNumber.setValue(index + 1);
                    status.setText(tr("Página %s de %s · Bytes %s–%s", index + 1, file.pages(), page.start() + 1, page.end()));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    status.setText(tr("Lectura interrumpida."));
                } catch (ExecutionException error) {
                    Throwable cause = error.getCause();
                    String detail = cause instanceof CharacterCodingException
                            ? tr("El archivo contiene texto que no se pudo decodificar como %s.", file.charset().name())
                            : java.util.Objects.toString(cause.getMessage(), cause.getClass().getSimpleName());
                    status.setText(tr("No se pudo leer la página %s. %s", index + 1, detail));
                } finally {
                    loading = false;
                    updateNavigation();
                }
            }
        }.execute();
    }

    private void updateNavigation() {
        previous.setEnabled(!loading && current > 0);
        next.setEnabled(!loading && current + 1 < file.pages());
        pageNumber.setEnabled(!loading);
        go.setEnabled(!loading);
    }
}
