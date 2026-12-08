package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.PostgresAdministration;
import com.nexodb.db.PostgresAdministration.Action;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.GridLayout;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

import static com.nexodb.util.I18n.tr;

final class PostgresAdministrationDialog extends CenteredDialog {
    private final JdbcSession origin;
    private final JLabel status = new JLabel(" ");
    private final JButton refresh = UiLanguage.button("Actualizar");
    private final JButton run = UiLanguage.button("Revisar operación…");
    private final JComboBox<Action> action = new JComboBox<>(Action.values());
    private final DefaultTableModel memberships = model("Miembro", "Rol", "Administración");
    private final DefaultTableModel policies = model("Esquema", "Tabla", "Política", "Roles", "Operación", "Filtro");
    private final DefaultTableModel publications = model("Publicación", "Propietario", "Todas las tablas", "Acciones", "Tabla");
    private final DefaultTableModel tables = model("Esquema", "Tabla", "Propietario", "Seguridad por fila");
    private PostgresAdministration.Inventory inventory;
    private boolean busy;

    PostgresAdministrationDialog(Component owner, JdbcSession origin) {
        super(DialogPosition.owner(owner), tr("Administrar PostgreSQL"), Dialog.ModalityType.APPLICATION_MODAL);
        this.origin = origin;
        var toolbar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        toolbar.add(refresh);
        toolbar.add(action);
        toolbar.add(run);
        action.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, tr(title((Action) value)), index, selected, focus);
            }
        });
        refresh.addActionListener(event -> load());
        run.addActionListener(event -> review());
        var tabs = new JTabbedPane();
        tabs.addTab(tr("Membresías de roles"), grid(memberships));
        tabs.addTab(tr("Políticas por fila"), grid(policies));
        tabs.addTab(tr("Publicaciones"), grid(publications));
        tabs.addTab(tr("Tablas y mantenimiento"), grid(tables));
        status.putClientProperty("html.disable", true);
        status.addPropertyChangeListener("text", event -> status.setToolTipText(status.getText()));
        add(toolbar, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(840, 470);
        load();
    }

    private void load() {
        work(() -> PostgresAdministration.inspect(origin), value -> {
            inventory = value;
            for (var model : java.util.List.of(memberships, policies, publications, tables)) model.setRowCount(0);
            for (var item : value.memberships()) memberships.addRow(new Object[]{item.member(), item.role(), yes(item.admin())});
            for (var item : value.policies()) policies.addRow(new Object[]{item.schema(), item.table(), item.name(),
                    item.roles(), item.command(), item.predicate()});
            for (var item : value.publications()) publications.addRow(new Object[]{item.name(), item.owner(),
                    yes(item.allTables()), item.actions(), item.table()});
            for (var item : value.tables()) tables.addRow(new Object[]{item.schema(), item.name(), item.owner(), yes(item.rowSecurity())});
            status.setText(value.scope().database() + " · " + value.scope().role());
        });
    }

    private void review() {
        if (inventory == null) return;
        var selected = (Action) action.getSelectedItem();
        if (selected == null) return;
        var fields = new JPanel(new GridLayout(0, 2, 8, 5));
        var table = new JComboBox<>(inventory.tables().toArray(PostgresAdministration.Table[]::new));
        var role = new JComboBox<>(inventory.roles().toArray(String[]::new));
        var member = new JComboBox<>(inventory.roles().toArray(String[]::new));
        var name = new JTextField(24);
        var predicate = new JTextArea(4, 24);
        switch (selected) {
            case GRANT_ROLE, REVOKE_ROLE -> {
                row(fields, "Rol", role);
                row(fields, "Miembro", member);
            }
            case CREATE_POLICY -> {
                if (!inventory.roles().contains("PUBLIC")) role.addItem("PUBLIC");
                row(fields, "Tabla", table);
                row(fields, "Nombre de política", name);
                row(fields, "Rol", role);
                row(fields, "Expresión USING", new JScrollPane(predicate));
            }
            case CREATE_PUBLICATION -> {
                row(fields, "Tabla", table);
                row(fields, "Nombre de publicación", name);
            }
            case ENABLE_RLS, DISABLE_RLS, VACUUM_ANALYZE -> row(fields, "Tabla", table);
        }
        if (JOptionPane.showConfirmDialog(this, fields, tr(title(selected)), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        try {
            var request = new PostgresAdministration.Request(selected, (PostgresAdministration.Table) table.getSelectedItem(),
                    name.getText().trim(), (String) role.getSelectedItem(), (String) member.getSelectedItem(), predicate.getText());
            var reviewed = PostgresAdministration.review(inventory, request);
            if (!Confirmations.ask(this, title(selected), reviewed.scope().database() + " · " + reviewed.scope().role()
                    + "\n\n" + reviewed.sql())) return;
            work(() -> { PostgresAdministration.apply(origin, reviewed); return null; }, ignored -> load());
        } catch (IllegalArgumentException error) { status.setText(error.getMessage()); }
    }

    private <T> void work(Callable<T> operation, Consumer<T> complete) {
        if (busy) return;
        busy = true;
        buttons();
        status.setText(tr("Consultando PostgreSQL…"));
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return operation.call(); }
            @Override protected void done() {
                busy = false;
                if (!isDisplayable()) return;
                try { complete.accept(get()); }
                catch (ExecutionException error) { status.setText(error.getCause().getMessage()); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                buttons();
            }
        }.execute();
    }

    private void buttons() {
        refresh.setEnabled(!busy);
        run.setEnabled(!busy && inventory != null && !origin.profile().readOnly());
    }

    private static DefaultTableModel model(String... titles) {
        return new DefaultTableModel(java.util.Arrays.stream(titles).map(com.nexodb.util.I18n::tr).toArray(), 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
    }

    private static JScrollPane grid(DefaultTableModel model) {
        var table = new JTable(model);
        table.setAutoCreateRowSorter(true);
        return new JScrollPane(table);
    }

    private static void row(JPanel form, String label, Component field) {
        form.add(new JLabel(tr(label)));
        form.add(field);
    }

    private static String yes(boolean value) { return tr(value ? "Sí" : "No"); }

    private static String title(Action action) { return action == null ? "" : switch (action) {
        case GRANT_ROLE -> "Conceder rol";
        case REVOKE_ROLE -> "Revocar rol";
        case CREATE_POLICY -> "Crear política de lectura";
        case ENABLE_RLS -> "Habilitar seguridad por fila";
        case DISABLE_RLS -> "Deshabilitar seguridad por fila";
        case CREATE_PUBLICATION -> "Crear publicación";
        case VACUUM_ANALYZE -> "Ejecutar VACUUM ANALYZE";
    }; }
}
