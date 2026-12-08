package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.OraclePlsqlDebug;
import com.nexodb.reporting.ui.WrapLayout;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

/** Oracle source review and interactive, transaction-isolated procedure stepping. */
final class OracleDebugPanel extends JPanel {
    private final JdbcSession origin;
    private final JTextField name = new JTextField(15);
    private final JTextField variable = new JTextField(12);
    private final JTextArea source = new JTextArea(16, 58);
    private final JLabel status = new JLabel(" ");
    private final JButton start = UiLanguage.button("Revisar procedimiento…");
    private final JButton into = UiLanguage.button("Entrar");
    private final JButton step = UiLanguage.button("Paso siguiente");
    private final JButton resume = UiLanguage.button("Continuar");
    private final JButton abort = UiLanguage.button("Detener");
    private final JButton inspect = UiLanguage.button("Leer variable");
    private OraclePlsqlDebug live;
    private boolean busy, disposed;

    OracleDebugPanel(JdbcSession origin) {
        super(new BorderLayout(7, 7));
        this.origin = origin;
        source.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        source.setEditable(false);
        status.putClientProperty("html.disable", true);
        add(new JScrollPane(source));
        var controls = new JPanel(new WrapLayout());
        controls.add(new JLabel(tr("Procedimiento")));
        controls.add(name);
        controls.add(start);
        controls.add(into);
        controls.add(step);
        controls.add(resume);
        controls.add(abort);
        add(controls, BorderLayout.NORTH);
        var bottom = new JPanel(new BorderLayout(3, 3));
        var watching = new JPanel(new WrapLayout());
        watching.add(new JLabel(tr("Variable local")));
        watching.add(variable);
        watching.add(inspect);
        bottom.add(watching, BorderLayout.NORTH);
        bottom.add(status);
        add(bottom, BorderLayout.SOUTH);

        start.addActionListener(event -> review());
        into.addActionListener(event -> move(OraclePlsqlDebug.Move.STEP_INTO));
        step.addActionListener(event -> move(OraclePlsqlDebug.Move.STEP_OVER));
        resume.addActionListener(event -> move(OraclePlsqlDebug.Move.RESUME));
        abort.addActionListener(event -> move(OraclePlsqlDebug.Move.ABORT));
        inspect.addActionListener(event -> {
            var active = live;
            String selected = variable.getText().strip();
            run(() -> active.readValue(selected), value -> status.setText(selected + " = " + (value.isNull() ? "NULL" : value.value())));
        });
        status.setText(tr("Procedimientos propios sin argumentos, compilados con DEBUG."));
        actions();
    }

    private void review() {
        if (busy || disposed || !LicenseGate.ensure(this)) return;
        String procedure = name.getText().strip();
        run(() -> OraclePlsqlDebug.review(origin, procedure), reviewed -> {
            source.setText(reviewed.source());
            source.setCaretPosition(0);
            if (Confirmations.ask(this, "Depurar Oracle",
                    reviewed.context().container() + " · " + reviewed.context().user() + "." + reviewed.procedure()
                            + "\n" + tr("Se ejecutará el procedimiento en una sesión auxiliar. AdisDB revierte la transacción pendiente al cerrar. Los COMMIT propios, el DDL y las transacciones autónomas pueden persistir."))) {
                run(() -> OraclePlsqlDebug.start(origin, reviewed), active -> {
                    live = active;
                    position(active.position());
                });
            }
        });
    }

    private void move(OraclePlsqlDebug.Move action) {
        var active = live;
        if (active == null) return;
        run(() -> {
            var position = active.move(action);
            if (position.finished()) active.close();
            return position;
        }, next -> {
            if (next.finished()) live = null;
            position(next);
        });
    }

    private void position(OraclePlsqlDebug.Position current) {
        if (current.finished()) {
            status.setText(tr("Depuración finalizada."));
            return;
        }
        String selected = name.getText().strip();
        if (selected.equals(current.unit()) && current.line() > 0 && current.line() <= source.getLineCount()) {
            try { source.select(source.getLineStartOffset(current.line() - 1), source.getLineEndOffset(current.line() - 1)); }
            catch (javax.swing.text.BadLocationException ignored) { }
        }
        status.setText(current.owner() + "." + current.unit() + " · " + tr("Línea") + " " + current.line()
                + " · " + tr("Profundidad") + " " + current.depth());
    }

    void disposePanel() {
        if (disposed) return;
        disposed = true;
        if (!busy && live != null) release(live);
    }

    private void actions() {
        boolean ready = !busy && !disposed && origin.isOpen();
        start.setEnabled(ready && live == null);
        name.setEnabled(start.isEnabled());
        into.setEnabled(ready && live != null);
        step.setEnabled(into.isEnabled());
        resume.setEnabled(into.isEnabled());
        abort.setEnabled(!busy && !disposed && live != null);
        inspect.setEnabled(into.isEnabled() && live.position().line() > 0);
    }

    private <T> void run(Callable<T> task, Consumer<T> completed) {
        if (busy || disposed) return;
        busy = true;
        actions();
        status.setText(tr("Consultando el depurador de Oracle…"));
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                busy = false;
                try {
                    T value = get();
                    if (!disposed) completed.accept(value);
                    else if (value instanceof OraclePlsqlDebug detached) release(detached);
                } catch (ExecutionException error) {
                    status.setText(error.getCause().getMessage());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    if (disposed && live != null) release(live);
                    actions();
                }
            }
        }.execute();
    }

    private static void release(OraclePlsqlDebug active) {
        Thread thread = new Thread(() -> {
            try { active.close(); }
            catch (Exception error) { java.util.logging.Logger.getLogger(OracleDebugPanel.class.getName())
                    .warning("Oracle debug cleanup: " + error.getClass().getSimpleName()); }
        }, "adisdb-oracle-debug-cleanup");
        thread.setDaemon(true);
        thread.start();
    }
}
