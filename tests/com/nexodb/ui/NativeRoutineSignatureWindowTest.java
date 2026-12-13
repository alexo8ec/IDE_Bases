package com.nexodb.ui;

import com.formdev.flatlaf.FlatDarkLaf;
import com.nexodb.db.JdbcSession;
import com.nexodb.util.I18n;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

public final class NativeRoutineSignatureWindowTest {
    private NativeRoutineSignatureWindowTest() {}

    public static void verifyPostgres(JdbcSession session) throws Exception {
        I18n.initialize("en");
        FlatDarkLaf.setup();
        var panel = edt(() -> new QueryPanel(ignored -> {}, ignored -> {}));
        var frame = openEditor(panel, session);
        try {
            await(() -> "postgres".equals(panel.activeDatabase()));
            String sql = "SELECT zero();\nSELECT describe(code => 'A'::primary_app.\"CaseCode\")";
            openSignature(panel, sql, sql.lastIndexOf("describe") + 1);
            int compactWidth = edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                var details = find(dialog, JTextArea.class);
                if (table == null || details == null || table.getRowCount() != 1
                        || !table.getValueAt(0, 0).toString().startsWith("primary_app.describe(")
                        || !"text".equals(table.getValueAt(0, 1))
                        || !"Exact match".equals(table.getValueAt(0, 2))
                        || !details.getText().contains("format · Default value")) {
                    throw new AssertionError("The editor did not render the resolved function and its optional argument");
                }
                int width = dialog.getWidth();
                dialog.dispose();
                return width;
            });
            openSignature(panel, "SELECT pick('unknown')", 8);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                if (table == null || table.getRowCount() < 2) throw new AssertionError("The overload list is missing");
                for (int row = 0; row < table.getRowCount(); row++) {
                    if (!"Candidate".equals(table.getValueAt(row, 2))) {
                        throw new AssertionError("An untyped literal was shown as an exact overload");
                    }
                }
                table.setRowSelectionInterval(1, 1);
                if (!find(dialog, JTextArea.class).getText().startsWith(table.getValueAt(1, 0).toString())) {
                    throw new AssertionError("Selecting an overload did not update the copyable details");
                }
                dialog.dispose();
                return null;
            });
            String arrayCall = "SELECT primary_app.array_choice(ARRAY[1, 2.5])";
            openSignature(panel, arrayCall, arrayCall.indexOf("array_choice") + 1);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                var caption = find(dialog, JLabel.class, label -> label.getText() != null
                        && label.getText().startsWith("Inferred types"));
                if (table == null || table.getRowCount() < 2 || caption == null
                        || !caption.getToolTipText().contains("numeric[]"))
                    throw new AssertionError("The editor did not show the inferred array type and available overloads");
                int exact = 0;
                for (int row = 0; row < table.getRowCount(); row++) {
                    if (!"Exact match".equals(table.getValueAt(row, 2))) continue;
                    exact++;
                    if (!"numeric[]".equals(table.getValueAt(row, 1)))
                        throw new AssertionError("The editor selected a different array overload");
                }
                if (exact != 1) throw new AssertionError("Expected one exact array overload");
                dialog.dispose();
                return null;
            });
            String polymorphicCall = "SELECT pg_catalog.array_append(ARRAY[1], 2147483648)";
            openSignature(panel, polymorphicCall, polymorphicCall.indexOf("array_append") + 1);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                if (table == null || table.getRowCount() != 1 || table.getSelectedRow() != 0
                        || !"bigint[]".equals(table.getValueAt(0, 1))
                        || !"Polymorphic match".equals(table.getValueAt(0, 2)))
                    throw new AssertionError("The editor did not show the bound polymorphic return type");
                dialog.dispose();
                return null;
            });
            openSignature(panel, "SELECT long_signature("
                    + String.join(", ", java.util.Collections.nCopies(14,
                            "NULL::primary_app.very_long_argument_type_for_the_signature_viewport")) + ")", 8);
            edt(() -> {
                var dialog = signatureDialog();
                var details = find(dialog, JTextArea.class);
                var table = find(dialog, JTable.class);
                var caption = find(dialog, JLabel.class, label -> label.getText() != null
                        && label.getText().startsWith("Inferred types"));
                if (dialog.getWidth() > compactWidth || caption == null
                        || !caption.getToolTipText().endsWith("very_long_argument_type_for_the_signature_viewport")
                        || !"Exact match".equals(table.getValueAt(0, 2))
                        || !details.getText().contains("very_long_argument_type_for_the_signature_viewport")) {
                    throw new AssertionError("The long signature stretched the window or lost its full text");
                }
                dialog.dispose();
                return null;
            });
        } finally {
            closeEditor(frame);
        }
        System.out.println("NativePostgresRoutineWindowTest: OK (English dark editor, exact array overload, ambiguous calls, fixed width and copyable details)");
    }

    public static void verifySqlServer(JdbcSession session) throws Exception {
        I18n.initialize("en");
        FlatDarkLaf.setup();
        var panel = edt(() -> new QueryPanel(ignored -> {}, ignored -> {}));
        var frame = openEditor(panel, session);
        try {
            edt(() -> {
                panel.selectDatabase("master");
                return null;
            });
            await(() -> "master".equals(panel.activeDatabase()));
            var sql = "SELECT [adisdb_diagram].[dbo].[routine_catalog_qa](1)";
            openSignature(panel, sql, sql.indexOf("routine_catalog_qa") + 1);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                var details = find(dialog, JTextArea.class);
                if (table == null || details == null || table.getRowCount() != 1
                        || !"bigint".equals(table.getValueAt(0, 1))
                        || !"Exact match".equals(table.getValueAt(0, 2))
                        || !details.getText().startsWith("[adisdb_diagram].[dbo].routine_catalog_qa(")
                        || !"master".equals(panel.activeDatabase())) {
                    throw new AssertionError("The editor did not distinguish the SQL Server database in the signature");
                }
                dialog.dispose();
                return null;
            });
            var spatial = "SELECT [adisdb_diagram].[sales].[qa_geometry](geometry::Point(1, 2, 0))";
            openSignature(panel, spatial, spatial.indexOf("qa_geometry") + 1);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                if (table == null || table.getRowCount() != 1
                        || !"geometry".equals(table.getValueAt(0, 1))
                        || !"Exact match".equals(table.getValueAt(0, 2))
                        || !"master".equals(panel.activeDatabase()))
                    throw new AssertionError("The editor did not resolve the cross-database spatial signature");
                dialog.dispose();
                return null;
            });
            var incomplete = "SELECT [adisdb_diagram].[dbo].[routine_catalog_qa](";
            edt(() -> {
                var pane = openDraft(panel, incomplete, incomplete.length());
                var shortcut = javax.swing.KeyStroke.getKeyStroke("ctrl shift SPACE");
                var actionName = pane.getInputMap().get(shortcut);
                if (actionName == null || pane.getActionMap().get(actionName) == null)
                    throw new AssertionError("Missing function signature shortcut");
                pane.getActionMap().get(actionName).actionPerformed(
                        new java.awt.event.ActionEvent(pane, java.awt.event.ActionEvent.ACTION_PERFORMED, ""));
                return null;
            });
            await(() -> signatureDialog() != null);
            edt(() -> {
                var dialog = signatureDialog();
                var table = find(dialog, JTable.class);
                if (table == null || table.getRowCount() != 1 || "Exact match".equals(table.getValueAt(0, 2)))
                    throw new AssertionError("The shortcut did not show a candidate for the incomplete call");
                dialog.dispose();
                return null;
            });
        } finally {
            closeEditor(frame);
        }
        System.out.println("NativeSqlServerRoutineWindowTest: OK (editor menu, shortcut, incomplete call, English dark theme, qualified signature and unchanged editor database)");
    }

    private static JFrame openEditor(QueryPanel panel, JdbcSession session) throws Exception {
        return edt(() -> {
            var window = new JFrame("Routine fixture");
            window.add(panel);
            window.setSize(850, 520);
            window.setVisible(true);
            panel.setSession(session);
            return window;
        });
    }

    private static void closeEditor(JFrame frame) throws Exception {
        edt(() -> {
            var dialog = signatureDialog();
            if (dialog != null) dialog.dispose();
            frame.dispose();
            return null;
        });
    }

    private static void openSignature(QueryPanel panel, String sql, int caret) throws Exception {
        edt(() -> {
            var pane = openDraft(panel, sql, caret);
            for (var component : pane.getComponentPopupMenu().getComponents()) {
                if (component instanceof JMenuItem item && "Function signature…".equals(item.getText())) {
                    item.doClick(0);
                    return null;
                }
            }
            throw new AssertionError("The editor is missing its localized function signature menu item");
        });
        await(() -> signatureDialog() != null);
    }

    private static SqlEditorPane openDraft(QueryPanel panel, String sql, int caret) throws Exception {
        if (!panel.openNewQuery(sql)) throw new AssertionError("Could not open the SQL draft");
        var field = QueryPanel.class.getDeclaredField("editor");
        field.setAccessible(true);
        var pane = (SqlEditorPane) field.get(panel);
        pane.setCaretPosition(caret);
        return pane;
    }

    private static JDialog signatureDialog() {
        for (var window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isVisible() && "Catalog signatures".equals(dialog.getTitle())) {
                return dialog;
            }
        }
        return null;
    }

    private static <T extends Component> T find(Container container, Class<T> type) {
        return find(container, type, ignored -> true);
    }

    private static <T extends Component> T find(Container container, Class<T> type, java.util.function.Predicate<T> matches) {
        for (var child : container.getComponents()) {
            if (type.isInstance(child) && matches.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container nested) {
                var result = find(nested, type, matches);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (edt(condition)) return;
            Thread.sleep(50);
        }
        throw new AssertionError("The routine signature window did not appear");
    }
}
