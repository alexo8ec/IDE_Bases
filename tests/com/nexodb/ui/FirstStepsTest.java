package com.nexodb.ui;

import com.nexodb.db.ComparisonAndSymbolsTest;
import com.nexodb.db.MigrationApprovalService;
import com.nexodb.db.MigrationReviewReport;
import com.nexodb.db.SandboxProviders;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.AdisDbCli;
import com.nexodb.util.ConnectionProfileImport;
import com.nexodb.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class FirstStepsTest {
    private static final long WINDOW_TIMEOUT = Long.getLong("adisdb.test.windowTimeoutSeconds", 8);

    public static void main(String[] args) throws Exception {
        Thread.currentThread().setUncaughtExceptionHandler((thread, failure) -> {
            failure.printStackTrace();
            System.exit(1);
        });
        System.setProperty("java.util.prefs.PreferencesFactory", ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        Path folder = Files.createTempDirectory("adisdb-first-steps-test-");
        System.setProperty("nexodb.settingsFile", folder.resolve("settings.properties").toString());
        System.setProperty("nexodb.disableDraftPersistence", "true");
        System.setProperty("adisdb.sqlite.driver", Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar"))
                .toAbsolutePath().toString());
        I18n.initialize("es");
        verifyImport(folder);
        verifyDemoAndReport(folder);
        if (args.length > 0 && "--window".equals(args[0])) verifyWindow();
        System.out.println("FirstStepsTest: OK (temporary SQLite, replayable Markdown, stale approval and sanitized profile import)");
        System.exit(0);
    }

    private static void verifyDemoAndReport(Path folder) throws Exception {
        require(Arrays.equals(FirstStepsDemo.compare(), new int[]{1, 0}), "Unexpected example difference");
        Path artifact = Files.createDirectory(folder.resolve("example"));
        FirstStepsDemo.writeArtifact(artifact);
        var factory = SandboxProviders.sqliteFile("report-fixture");
        var run = MigrationReviewReport.run(DatabaseType.SQLITE, factory, artifact, () -> false, null);
        require(run.evidence().success() && run.evidence().recovered(), "Example did not verify and recover");
        require(run.markdown().contains("CREATE TABLE seguimiento") && run.markdown().contains("| 1 | 1 | Correcta |")
                && run.markdown().contains("--cli migration sandbox SQLITE .") && !run.markdown().contains(folder.toString()),
                "The report lost SQL, verification, replay, or leaked the local path");
        var output = new ByteArrayOutputStream();
        try (var stream = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            require(AdisDbCli.run(new String[]{"migration", "sandbox", "SQLITE", artifact.toString()}, stream, stream) == 0,
                    "CLI rehearsal failed: " + output);
        }
        require(output.toString(StandardCharsets.UTF_8).contains(run.hash()), "CLI used a different artifact");
        Files.writeString(artifact.resolve("verify.sql"), "SELECT 2;");
        try {
            MigrationApprovalService.write(artifact, run.evidence(), run.hash());
            throw new AssertionError("A changed artifact was approved");
        } catch (IllegalArgumentException expected) {
            require(!Files.exists(artifact.resolve("approval.json")), "Stale approval escaped");
        }
    }

    private static void verifyImport(Path folder) throws Exception {
        Path file = folder.resolve("exports.json");
        Files.writeString(file, """
                {"Servers":{"1":{"Name":"Postgres","Host":"localhost","MaintenanceDB":"inventario",
                "Port":5433,"Username":"reader","ConnectionParameters":{"sslmode":"verify-full"},"Password":"secret"},
                "2":{"Name":"External command","Host":"localhost","PasswordExecCommand":"ignored"}}}
                """);
        var pg = ConnectionProfileImport.read(file);
        require(pg.profiles().size() == 1 && pg.skipped() == 1, "Unexpected pgAdmin selection");
        var profile = pg.profiles().get(0);
        require(profile.readOnly() && profile.port() == 5433 && profile.username().equals("reader")
                && profile.jdbcUrl().endsWith("/inventario?sslmode=verify-full") && !profile.toString().contains("secret"),
                "Invalid pgAdmin profile");
        Files.writeString(file, """
                {"connections":{"a":{"name":"MySQL","provider":"mysql","driver":"mysql8","configuration":{
                "host":"127.0.0.1","database":"sample","port":"3306","url":"jdbc:mysql://127.0.0.1:3306/sample","password":"ignored"}},
                "b":{"provider":"mysql","configuration":{"host":"localhost","use-url":true,"url":"jdbc:mysql://other/db"}}}}
                """);
        var mysql = ConnectionProfileImport.read(file);
        require(mysql.profiles().size() == 1 && mysql.skipped() == 1
                && mysql.profiles().get(0).jdbcUrl().equals("jdbc:mysql://127.0.0.1:3306/sample?sslMode=VERIFY_IDENTITY"),
                "DBeaver import accepted an unsafe URL or lost basic settings");
    }

    private static void verifyWindow() throws Exception {
        MainFrame frame = edt(() -> {
            var window = new MainFrame(true);
            window.setVisible(true);
            return window;
        });
        try {
            verifyPreset("Conectar MySQL…", DatabaseType.MYSQL);
            verifyPreset("Conectar PostgreSQL…", DatabaseType.POSTGRESQL);
            JButton example = waitFor(frame, "Probar con una base de ejemplo");
            edt(() -> { SwingUtilities.invokeLater(example::doClick); return null; });
            clickWhenReady("Ensayar el cambio");
            clickWhenReady("Ver informe…");
            waitFor(null, "Copiar Markdown");
            System.out.println("FirstStepsTest: OK (first-launch page, MySQL/PostgreSQL presets, example and report window)");
        } finally {
            edt(() -> {
                for (Window window : Window.getWindows()) if (window instanceof JDialog) window.dispose();
                var tasks = MainFrame.class.getDeclaredField("scheduledTasks");
                tasks.setAccessible(true);
                ((com.nexodb.db.ScheduledTasks) tasks.get(frame)).close();
                frame.dispose();
                return null;
            });
        }
    }

    private static void verifyPreset(String label, DatabaseType expected) throws Exception {
        clickWhenReady(label);
        JButton connect = waitFor(null, "Guardar y conectar");
        edt(() -> {
            var dialog = (ConnectionDialog) SwingUtilities.getWindowAncestor(connect);
            var field = ConnectionDialog.class.getDeclaredField("type");
            field.setAccessible(true);
            try {
                require(((JComboBox<?>) field.get(dialog)).getSelectedItem() == expected, "Wrong connection preset");
            } finally {
                dialog.dispose();
            }
            return null;
        });
    }

    private static void clickWhenReady(String label) throws Exception {
        JButton button = waitFor(null, label);
        edt(() -> { SwingUtilities.invokeLater(button::doClick); return null; });
    }

    private static JButton waitFor(Container owner, String label) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(30, WINDOW_TIMEOUT));
        while (System.nanoTime() < end) {
            JButton button = edt(() -> {
                if (owner != null) return find(owner, label);
                for (Window window : Window.getWindows()) if (window.isShowing()) {
                    JButton match = find(window, label);
                    if (match != null) return match;
                }
                return null;
            });
            if (button != null) return button;
            Thread.sleep(80);
        }
        throw new AssertionError("Timed out waiting for " + label);
    }

    private static JButton find(Container container, String label) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button && button.isShowing() && button.isEnabled()
                    && label.equals(button.getText())) return button;
            if (component instanceof Container child) {
                JButton match = find(child, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> T edt(Callable<T> callback) throws Exception {
        var task = new FutureTask<>(callback);
        SwingUtilities.invokeLater(task);
        try {
            return task.get(WINDOW_TIMEOUT, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException timeout) {
            Thread.getAllStackTraces().forEach((thread, stack) -> {
                if (thread.getName().startsWith("AWT-EventQueue-")) {
                    System.err.println(thread.getName() + " · " + thread.getState());
                    for (StackTraceElement frame : stack) System.err.println("  " + frame);
                }
            });
            throw timeout;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
