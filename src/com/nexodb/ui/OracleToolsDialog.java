package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.OracleContainer;
import com.nexodb.db.OracleDataPump;
import com.nexodb.reporting.ui.WrapLayout;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

/** Oracle administration tasks tied to the connection selected when the dialog opened. */
final class OracleToolsDialog extends JDialog {
    private final JdbcSession origin;
    private final OracleDebugPanel debug;
    private final JLabel context = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final DefaultTableModel databases = new DefaultTableModel(new Object[]{
            "PDB", "CON_ID", tr("Estado"), tr("Restringida")}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable list = new JTable(databases);
    private final JButton open = UiLanguage.button("Abrir lectura/escritura");
    private final JButton openRead = UiLanguage.button("Abrir solo lectura");
    private final JButton close = UiLanguage.button("Cerrar PDB…");
    private final JComboBox<OracleDataPump.Directory> directories = new JComboBox<>();
    private final JTextField source = new JTextField(16);
    private final JTextField table = new JTextField(16);
    private final JTextField dump = new JTextField(22);
    private final JButton export = UiLanguage.button("Exportar tabla…");
    private final JButton restore = UiLanguage.button("Importar tabla…");
    private final JButton progress = UiLanguage.button("Consultar trabajo");
    private final JTextArea log = new JTextArea(10, 55);
    private OracleContainer.Inventory inventory;
    private OracleDataPump.Environment environment;
    private OracleDataPump.Job job;
    private int progressChecks;
    private boolean running;

    OracleToolsDialog(Component owner, JdbcSession origin) {
        super(DialogPosition.owner(owner), tr("Herramientas Oracle"), ModalityType.MODELESS);
        this.origin = origin;
        debug = new OracleDebugPanel(origin);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        var body = new JPanel(new BorderLayout(8, 8));
        body.setBorder(new EmptyBorder(12, 12, 12, 12));
        var header = new JPanel(new BorderLayout(8, 0));
        context.putClientProperty("html.disable", true);
        status.putClientProperty("html.disable", true);
        header.add(context, BorderLayout.CENTER);
        refresh.addActionListener(event -> refresh());
        header.add(refresh, BorderLayout.EAST);
        var tabs = new JTabbedPane();
        tabs.addTab(tr("Bases conectables (PDB)"), pdbPanel());
        tabs.addTab("Data Pump", pumpPanel());
        tabs.addTab(tr("Depuración PL/SQL"), debug);
        body.add(header, BorderLayout.NORTH);
        body.add(tabs, BorderLayout.CENTER);
        body.add(status, BorderLayout.SOUTH);
        setContentPane(body);
        setSize(790, 475);
        setLocationRelativeTo(DialogPosition.owner(owner));
        refresh();
    }

    @Override public void dispose() {
        debug.disposePanel();
        super.dispose();
    }

    private JPanel pdbPanel() {
        var panel = new JPanel(new BorderLayout(6, 6));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setRowHeight(24);
        list.getSelectionModel().addListSelectionListener(event -> updateActions());
        panel.add(new JScrollPane(list));
        var actions = new JPanel(new WrapLayout());
        open.addActionListener(event -> change(OracleContainer.Action.OPEN_READ_WRITE));
        openRead.addActionListener(event -> change(OracleContainer.Action.OPEN_READ_ONLY));
        close.addActionListener(event -> change(OracleContainer.Action.CLOSE));
        actions.add(open);
        actions.add(openRead);
        actions.add(close);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel pumpPanel() {
        var panel = new JPanel(new BorderLayout(6, 6));
        var fields = new JPanel(new GridLayout(4, 2, 6, 4));
        directories.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> view, Object value, int index,
                                                                    boolean selected, boolean focus) {
                String caption = value instanceof OracleDataPump.Directory dir ? dir.name() + " · " + dir.path() : "";
                var label = (JLabel) super.getListCellRendererComponent(view, caption, index, selected, focus);
                label.putClientProperty("html.disable", true);
                return label;
            }
        });
        fields.add(new JLabel(tr("Directorio en el servidor")));
        fields.add(directories);
        fields.add(new JLabel(tr("Esquema de origen")));
        fields.add(source);
        fields.add(new JLabel(tr("Tabla de origen")));
        fields.add(table);
        fields.add(new JLabel(tr("Archivo .dmp")));
        fields.add(dump);
        panel.add(fields, BorderLayout.NORTH);
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        panel.add(new JScrollPane(log));
        var actions = new JPanel(new WrapLayout());
        directories.addActionListener(event -> updateActions());
        export.addActionListener(event -> pump(OracleDataPump.Operation.EXPORT));
        restore.addActionListener(event -> pump(OracleDataPump.Operation.IMPORT));
        progress.addActionListener(event -> { progressChecks = 0; checkJob(); });
        actions.add(export);
        actions.add(restore);
        actions.add(progress);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private void refresh() {
        run(tr("Leyendo contexto de Oracle…"), () -> OracleContainer.inspect(origin), observed -> {
            inventory = observed;
            databases.setRowCount(0);
            for (var pdb : inventory.databases())
                databases.addRow(new Object[]{pdb.name(), pdb.id(), pdb.openMode(), pdb.restricted()});
            var connected = inventory.context();
            context.setText(connected.database() + " · " + connected.container() + " · "
                    + connected.service() + " · " + connected.user());
            status.setText(inventory.visibilityLimited() ? tr("La cuenta requiere permiso de lectura sobre V$PDBS.")
                    : connected.root() ? tr("Selecciona la PDB que deseas administrar.")
                    : tr("Conectado a la PDB. La apertura y el cierre se gestionan desde CDB$ROOT."));
            if (!connected.root()) readDirectories();
            else {
                environment = null;
                directories.removeAllItems();
            }
        });
    }

    private void readDirectories() {
        run(tr("Leyendo directorios de Data Pump…"), () -> OracleDataPump.inspect(origin), observed -> {
            environment = observed;
            var previous = directories.getSelectedItem();
            directories.setModel(new DefaultComboBoxModel<>(observed.directories().toArray(OracleDataPump.Directory[]::new)));
            if (observed.directories().contains(previous)) directories.setSelectedItem(previous);
            if (source.getText().isBlank()) source.setText(observed.context().user());
            status.setText(observed.directories().isEmpty() ? tr("La cuenta no ve directorios de Data Pump.")
                    : tr("Selecciona un directorio y una tabla. Los archivos se guardan en el servidor."));
        });
    }

    private OracleContainer.Pdb selected() {
        int row = list.getSelectedRow();
        return row < 0 || inventory == null ? null : inventory.databases().get(list.convertRowIndexToModel(row));
    }

    private void change(OracleContainer.Action action) {
        var pdb = selected();
        if (running || pdb == null || !LicenseGate.ensure(this)) return;
        var permission = OracleContainer.review(inventory, pdb, action);
        String impact = action == OracleContainer.Action.CLOSE ? tr("El cierre inmediato termina sesiones y revierte transacciones pendientes.") : "";
        String answer = JOptionPane.showInputDialog(this, context.getText() + "\n" + permission.sql() + "\n" + impact
                + "\n" + tr("Para confirmar, escribe el nombre exacto de la PDB"));
        if (!pdb.name().equals(answer)) return;
        run(tr("Cambiando el estado de la PDB…"), () -> OracleContainer.apply(origin, permission), result -> refresh());
    }

    private void pump(OracleDataPump.Operation operation) {
        if (running || environment == null || !LicenseGate.ensure(this)) return;
        try {
            var pending = OracleDataPump.review(environment, (OracleDataPump.Directory) directories.getSelectedItem(),
                    operation, source.getText().strip(), table.getText().strip(), dump.getText().strip());
            String action = operation == OracleDataPump.Operation.EXPORT ? tr("Exportar tabla") : tr("Importar tabla");
            if (!Confirmations.ask(this, action, context.getText() + "\n"
                    + pending.sourceOwner() + "." + pending.table() + " → "
                    + (operation == OracleDataPump.Operation.EXPORT ? pending.directory().name() + "/" + pending.dump()
                        : pending.targetOwner() + "." + pending.table()) + "\n"
                    + tr("Ubicación en el servidor") + " · " + pending.directory().name() + "/" + pending.dump())) return;
            run(tr("Iniciando Data Pump…"), () -> OracleDataPump.start(origin, pending), started -> {
                job = started;
                progressChecks = 0;
                log.setText(job.name() + "\n" + job.logFile());
                checkJob();
            });
        } catch (IllegalArgumentException error) {
            status.setText(error.getMessage());
        }
    }

    private void checkJob() {
        var observed = job;
        if (running || observed == null) return;
        run(tr("Consultando Data Pump…"), () -> OracleDataPump.status(origin, observed), result -> {
            log.setText(observed.name() + "\n" + observed.logFile() + "\n" + result.log());
            log.setCaretPosition(log.getDocument().getLength());
            status.setText(result.successful() ? tr("Oracle confirmó que el trabajo terminó correctamente.") : result.state());
            if (!result.terminal() && ++progressChecks < 48) {
                var timer = new Timer(2500, event -> { if (isShowing() && job == observed) checkJob(); });
                timer.setRepeats(false);
                timer.start();
            }
        });
    }

    private void updateActions() {
        boolean idle = !running && origin.isOpen();
        var pdb = selected();
        open.setEnabled(idle && pdb != null && OracleContainer.Action.OPEN_READ_WRITE.accepts(pdb));
        openRead.setEnabled(idle && pdb != null && OracleContainer.Action.OPEN_READ_ONLY.accepts(pdb));
        close.setEnabled(idle && pdb != null && OracleContainer.Action.CLOSE.accepts(pdb));
        export.setEnabled(idle && environment != null && directories.getSelectedItem() != null);
        restore.setEnabled(export.isEnabled());
        progress.setEnabled(idle && job != null);
        refresh.setEnabled(idle);
    }

    private <T> void run(String message, Callable<T> work, Consumer<T> completed) {
        if (running || !origin.isOpen()) return;
        status.setText(message);
        running = true;
        updateActions();
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return work.call(); }
            @Override protected void done() {
                running = false;
                try { if (isDisplayable()) completed.accept(get()); }
                catch (ExecutionException failure) { status.setText(failure.getCause().getMessage()); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                finally { updateActions(); }
            }
        }.execute();
    }
}
