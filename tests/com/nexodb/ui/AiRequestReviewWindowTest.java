package com.nexodb.ui;

import com.nexodb.ai.AiConfig;
import com.nexodb.db.JdbcSession;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.AppSettings;
import com.nexodb.util.AuditLog;
import com.nexodb.util.I18n;
import com.sun.net.httpserver.HttpServer;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

public final class AiRequestReviewWindowTest {
    private static final String INSTRUCTION = "Find synthetic fixture customers";
    private static final String SECRET = "fixture-token-not-for-preview";
    private static final String ROW = "fixture-row-not-for-preview";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("adisdb-ai-review-");
        System.setProperty("nexodb.settingsFile", root.resolve("settings.properties").toString());
        System.clearProperty("nexodb.disableDraftPersistence");
        I18n.initialize("es");
        if (Boolean.getBoolean("adisdb.test.applyDefaultZoom")) {
            AppSettings.put("theme", "dark");
            SwingUtilities.invokeAndWait(ThemeManager::initialize);
        } else {
            ThemeManager.select("dark");
        }
        var sent = new AtomicInteger();
        var body = new AtomicReference<String>();
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v1/database-agent/chat", exchange -> {
            sent.incrementAndGet();
            body.set(new String(exchange.getRequestBody().readNBytes(300_001), StandardCharsets.UTF_8));
            byte[] response = "{\"text\":\"Fixture SQL\",\"sql\":\"SELECT 42\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) { output.write(response); }
        });
        provider.createContext("/chat", exchange -> {
            exchange.getRequestBody().readNBytes(300_001);
            byte[] response = """
                    {"choices":[{"finish_reason":"length","message":{"content":"```sql\\nSELECT 99;\\n```"}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) { output.write(response); }
        });
        provider.start();
        try {
            AppSettings.put("ai.provider", "VICKY");
            AppSettings.put("ai.endpoint", "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1/database-agent/chat");
            var profile = new ConnectionProfile("review-fixture", "Review fixture", DatabaseType.H2, "", 0,
                    "mem:review", "sa", "jdbc:h2:mem:review", "org.h2.Driver",
                    Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
            try (var session = JdbcSession.open(profile, new char[0])) {
                session.execute("CREATE TABLE Customers(id INT PRIMARY KEY, label VARCHAR(80))", 1);
                session.execute("INSERT INTO Customers VALUES(1,'" + ROW + "')", 1);
                verify(session, sent, body, root, args.length == 0 ? null : Path.of(args[0]),
                        "http://127.0.0.1:" + provider.getAddress().getPort() + "/chat");
            }
        } finally {
            provider.stop(0);
        }
        System.out.println("AiRequestReviewWindowTest: OK (preview, drift rejection, exact body, bound draft, private audit and truncated reply)");
        System.exit(0);
    }

    private static void verify(JdbcSession session, AtomicInteger sent, AtomicReference<String> body, Path root,
                               Path preview, String compatibleEndpoint) throws Exception {
        var selection = new AtomicReference<>(new AiAssistantPanel.ContextSelection(session, ""));
        var draft = new AtomicReference<String>();
        var draftScope = new AtomicReference<AiAssistantPanel.ContextSelection>();
        var panel = edt(() -> {
            var view = new AiAssistantPanel("", "", (sql, scope) -> {
                draft.set(sql);
                draftScope.set(scope);
            });
            view.setContextResolver(selection::get);
            view.setContextSource(session, "");
            return view;
        });
        var frame = edt(() -> {
            var window = new JFrame("AdisDB AI review test");
            window.add(panel);
            window.setSize(900, 620);
            window.setVisible(true);
            return window;
        });
        try {
            edt(() -> {
                var configure = find(panel, JButton.class, null, "Configurar proveedor");
                if (configure == null) throw new AssertionError("Provider settings entry point missing");
                configure.doClick(0);
                var tabs = field(panel, "inputs", JTabbedPane.class);
                if (!field(panel, "key", JPasswordField.class).isShowing()) {
                    throw new AssertionError("The provider key field is hidden after opening settings");
                }
                tabs.setSelectedIndex(0);
                frame.validate();
                var split = (JSplitPane) SwingUtilities.getAncestorOfClass(JSplitPane.class, tabs);
                split.setDividerLocation(0);
                frame.validate();
                var editor = field(panel, "sql", SqlEditorPane.class);
                var sqlScroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, editor);
                if (sqlScroll.getViewport().getHeight() < editor.getFontMetrics(editor.getFont()).getHeight() * 2) {
                    throw new AssertionError("The initial SQL editor area is too small: " + sqlScroll.getViewport().getSize());
                }
                return null;
            });
            var generate = edt(() -> field(panel, "send", JButton.class));
            await(() -> edt(generate::isEnabled), sent, "loading test metadata");
            SwingUtilities.invokeLater(() -> {
                try {
                    field(panel, "instruction", JTextArea.class).setText(INSTRUCTION);
                    field(panel, "key", JPasswordField.class).setText(SECRET);
                    generate.doClick(0);
                } catch (Exception error) { throw new AssertionError(error); }
            });
            await(() -> edt(AiRequestReviewWindowTest::review) != null, sent, "showing the reviewed request");
            edt(() -> {
                JDialog dialog = review();
                checkedPreview(dialog);
                var usable = DialogPosition.usableBounds(frame.getGraphicsConfiguration());
                if (!usable.contains(dialog.getBounds()))
                    throw new AssertionError("The review dialog " + dialog.getBounds() + " overflows " + usable);
                for (String label : new String[]{"Enviar solicitud", "Cancelar"}) {
                    var button = find(dialog, JButton.class, null, label);
                    if (button == null || !button.isShowing() || button.getVisibleRect().isEmpty())
                        throw new AssertionError("The review action is hidden: " + label);
                }
                if (preview != null) {
                    var image = new BufferedImage(dialog.getWidth(), dialog.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try { dialog.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", preview.toFile());
                }
                press(dialog, "Cancelar");
                return null;
            });
            equal(0, sent.get());

            SwingUtilities.invokeLater(() -> generate.doClick(0));
            await(() -> edt(AiRequestReviewWindowTest::review) != null, sent, "reviewing before the context changes");
            edt(() -> {
                selection.set(new AiAssistantPanel.ContextSelection(null, ""));
                press(review(), "Enviar solicitud");
                return null;
            });
            await(() -> edt(() -> field(panel, "status", JLabel.class).getText().contains("La solicitud cambió")),
                    sent, "rejecting the changed context");
            equal(0, sent.get());

            selection.set(new AiAssistantPanel.ContextSelection(session, ""));
            SwingUtilities.invokeLater(() -> generate.doClick(0));
            await(() -> edt(AiRequestReviewWindowTest::review) != null, sent, "reviewing the refreshed context");
            String approved = edt(() -> {
                String value = checkedPreview(review());
                press(review(), "Enviar solicitud");
                return value.substring(value.indexOf("\n{") + 1);
            });
            await(() -> edt(() -> field(panel, "open", JButton.class).isEnabled()), null, "waiting for the proposal");
            equal(1, sent.get());
            equal(approved, body.get());
            equal(null, draft.get());
            await(() -> edt(() -> field(panel, "reviewNotes", JTextArea.class).getText().contains("Lecturas aparentes: 1")),
                    null, "reviewing the reply locally");
            edt(() -> {
                field(panel, "proposal", SqlEditorPane.class).restoreText("DELETE FROM Customers;");
                return null;
            });
            await(() -> edt(() -> field(panel, "reviewNotes", JTextArea.class).getText().contains("Requieren revisión: 1")),
                    null, "marking the changed draft for review");
            edt(() -> {
                var notes = field(panel, "reviewNotes", JTextArea.class);
                var scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, notes);
                var output = (JTabbedPane) scroll.getParent();
                output.setSelectedComponent(scroll);
                var split = (JSplitPane) SwingUtilities.getAncestorOfClass(JSplitPane.class, output);
                split.setDividerLocation(split.getHeight());
                frame.validate();
                if (!notes.isShowing() || notes.isEditable() || !notes.getText().contains("Línea 1")
                        || notes.getAccessibleContext().getAccessibleName().isBlank()
                        || scroll.getViewport().getHeight() < notes.getFontMetrics(notes.getFont()).getHeight() * 4) {
                    throw new AssertionError("Review is not visible or accessible: showing=" + notes.isShowing()
                            + ", size=" + scroll.getViewport().getSize() + ", text=" + notes.getText());
                }
                String snapshot = System.getenv("ADISDB_QA_AI_SQL_PREVIEW");
                if (snapshot != null) {
                    var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try { panel.printAll(graphics); } finally { graphics.dispose(); }
                    ImageIO.write(image, "png", Path.of(snapshot).toFile());
                }
                return null;
            });
            equal(1, sent.get());
            equal(1, session.execute("SELECT * FROM Customers", 5).rows().size());
            edt(() -> {
                field(panel, "proposal", SqlEditorPane.class).restoreText("");
                if (field(panel, "open", JButton.class).isEnabled()) {
                    throw new AssertionError("A cleared draft could still be opened");
                }
                field(panel, "proposal", SqlEditorPane.class).restoreText("SELECT 42");
                return null;
            });
            selection.set(new AiAssistantPanel.ContextSelection(null, ""));
            edt(() -> { field(panel, "open", JButton.class).doClick(0); return null; });
            equal("SELECT 42", draft.get());
            equal(session, draftScope.get().session());
            var note = AuditLog.configured().entries().stream().filter(entry -> "AI_REQUEST".equals(entry.action()))
                    .findFirst().orElseThrow();
            equal("VICKY", note.scope());
            equal("OK", note.outcome());
            String audit = Files.readString(root.resolve("audit-log.properties"));
            if (audit.contains(INSTRUCTION) || audit.contains("CUSTOMERS") || audit.contains(SECRET)
                    || audit.contains(ROW) || audit.contains("SELECT 42")) {
                throw new AssertionError("Request content leaked into the audit trail");
            }
            selection.set(new AiAssistantPanel.ContextSelection(session, ""));
            draft.set(null);
            edt(() -> {
                field(panel, "provider", JComboBox.class).setSelectedItem(AiConfig.Provider.COMPATIBLE);
                field(panel, "endpoint", JTextField.class).setText(compatibleEndpoint);
                field(panel, "model", JTextField.class).setText("fixture-model");
                field(panel, "key", JPasswordField.class).setText(SECRET);
                return null;
            });
            SwingUtilities.invokeLater(() -> generate.doClick(0));
            await(() -> edt(AiRequestReviewWindowTest::review) != null, null, "reviewing the compatible provider request");
            edt(() -> { press(review(), "Enviar solicitud"); return null; });
            await(() -> edt(() -> field(panel, "diagnostics", JTextArea.class).getText().contains("El SQL no se cargó")),
                    null, "reporting the truncated reply");
            edt(() -> {
                equal("", field(panel, "proposal", SqlEditorPane.class).getText());
                equal(false, field(panel, "open", JButton.class).isEnabled());
                equal(null, draft.get());
                return null;
            });
        } finally {
            edt(() -> {
                if (review() != null) review().dispose();
                panel.dispose();
                frame.dispose();
                return null;
            });
        }
    }

    private static String checkedPreview(JDialog dialog) {
        JTextArea payload = find(dialog, JTextArea.class, "ai-review-payload", null);
        if (payload == null || payload.isEditable()) throw new AssertionError("Missing exact request preview");
        String value = payload.getText();
        if (!value.contains(INSTRUCTION) || !value.contains("CUSTOMERS") || value.contains(SECRET) || value.contains(ROW)) {
            throw new AssertionError("Incorrect request content");
        }
        return value;
    }

    private static void press(JDialog dialog, String title) {
        JButton button = find(dialog, JButton.class, null, title);
        if (button == null) throw new AssertionError("Missing " + title);
        button.doClick(0);
    }

    private static JDialog review() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing()
                    && "Revisar solicitud de IA".equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static <T extends Component> T find(Container root, Class<T> type, String name, String text) {
        for (Component part : root.getComponents()) {
            if (type.isInstance(part) && (name == null || name.equals(part.getName()))
                    && (text == null || part instanceof JButton button && text.equals(button.getText()))) return type.cast(part);
            if (part instanceof Container children) {
                T found = find(children, type, name, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T> T field(Object bean, String field, Class<T> type) throws ReflectiveOperationException {
        var member = bean.getClass().getDeclaredField(field);
        member.setAccessible(true);
        return type.cast(member.get(bean));
    }

    private static <T> T edt(Callable<T> call) throws Exception {
        var result = new FutureTask<>(call);
        SwingUtilities.invokeLater(result);
        return result.get(4, TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition, AtomicInteger sent, String stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (sent != null && sent.get() != 0) throw new AssertionError("Provider contacted before approval");
            if (condition.call()) return;
            Thread.sleep(30);
        }
        throw new AssertionError("Timed out " + stage);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
