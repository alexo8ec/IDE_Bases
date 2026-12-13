package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.QueryResult;
import com.nexodb.db.SchemaItem;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.model.AuthenticationMode;
import com.nexodb.model.SshConfig;
import com.nexodb.util.I18n;
import java.awt.image.BufferedImage;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class QueryEngineToolbarWindowTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory",
                com.nexodb.db.ComparisonAndSymbolsTest.MemoryPreferences.class.getName());
        var fixture = args.length == 3 ? Path.of(args[1])
                : args.length == 5 ? Path.of(args[4]) : Files.createTempDirectory("adisdb-query-scope-");
        System.setProperty("nexodb.settingsFile", fixture.resolve("settings-toolbar.properties").toString());
        System.setProperty("nexodb.disableDraftPersistence", "true");
        I18n.initialize("es");
        ThemeManager.select("dark");
        if (args.length == 5 && "sqlserver".equals(args[0])) sqlServer(args[1], args[2], args[3], fixture);
        else if (args.length == 5 && "mysql".equals(args[0])) mysql(args[1], args[3], fixture);
        else if (args.length == 5 && "oracle".equals(args[0])) oracle(args[1], args[2], args[3], fixture);
        else if (args.length == 3 && fixture.getFileName().toString().startsWith("adisdb-maria-editor-"))
            maria(args[0], fixture, args[2]);
        else if (args.length == 3) postgres(args[0], fixture, args[2]);
        else local(fixture);
        System.exit(0);
    }

    private static void local(Path fixture) throws Exception {
        var h2 = new ConnectionProfile("toolbar-h2", "H2 de prueba", DatabaseType.H2, "", 0, "mem:scope", "sa",
                "jdbc:h2:mem:scope", "org.h2.Driver",
                Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
        Path sqlitePath = fixture.resolve("scope-fixture.sqlite");
        String sqliteUrl = "jdbc:sqlite:" + sqlitePath;
        Class.forName("org.sqlite.JDBC");
        try (var seed = DriverManager.getConnection(sqliteUrl); var sql = seed.createStatement()) {
            sql.execute("CREATE TABLE counters(n integer)");
            sql.execute("INSERT INTO counters VALUES (74)");
        }
        var sqlite = new ConnectionProfile("toolbar-sqlite", "SQLite de prueba", DatabaseType.SQLITE, "", 0,
                sqlitePath.toString(), "", sqliteUrl, "org.sqlite.JDBC",
                Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar"))
                        .toAbsolutePath().toString(), false);
        try (var session = JdbcSession.open(h2, new char[0]); var file = JdbcSession.open(sqlite, new char[0])) {
            session.execute("CREATE TABLE counters(n integer)", 10);
            session.execute("INSERT INTO counters VALUES (41)", 10);
            session.execute("CREATE SCHEMA \"Otro\" AUTHORIZATION SA", 10);
            session.execute("CREATE TABLE \"Otro\".counters(n integer)", 10);
            session.execute("INSERT INTO \"Otro\".counters VALUES (96)", 10);
            var frame = window();
            try {
                verify(frame, session, "H2", "Esquema:", "PUBLIC", true, null, "SELECT n FROM counters", 41);
                verify(frame, session, "H2", "Esquema:", "Otro", true, "Otro", "SELECT n FROM counters", 96);
                verify(frame, file, "SQLite", "Archivo:", "main", false, null, "SELECT n FROM counters", 74);
                verifyEngineDiagnostic(field(frame, "queryPanel", QueryPanel.class), false);
                verify(frame, session, "H2", "Esquema:", "Otro", true, null, "SELECT n FROM counters", 96);
            } finally { close(frame); }
        }
        System.out.println("QueryEngineToolbarWindowTest: OK (H2 schema switching, case-sensitive H2 names, SQLite file and error navigation)");
    }

    private static void postgres(String port, Path fixture, String driver) throws Exception {
        if (!fixture.getFileName().toString().startsWith("adisdb-pg128-")
                || !Files.isRegularFile(fixture.resolve("data/PG_VERSION"))) {
            throw new AssertionError("A disposable PostgreSQL fixture is required");
        }
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert="
                + URLEncoder.encode(fixture.resolve("server.crt").toString(), StandardCharsets.UTF_8);
        var profile = new ConnectionProfile("toolbar-postgres", "PostgreSQL de prueba", DatabaseType.POSTGRESQL,
                "localhost", Integer.parseInt(port), "postgres", "qa", url, DatabaseType.POSTGRESQL.driverClass(), driver, false);
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, password)) {
            try (var sql = session.connection().createStatement();
                 var rows = sql.executeQuery("SHOW data_directory")) {
                require(rows.next() && Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")),
                        "Refusing a server outside the disposable fixture");
            }
            try (var statement = session.connection().createStatement()) {
                statement.execute("CREATE DATABASE \"OtherDB\"");
            }
            var frame = window();
            try {
                edt(() -> {
                    java.util.Map<String, JdbcSession> sessions = field(frame, "sessions", java.util.Map.class);
                    sessions.put(profile.id(), session);
                    return null;
                });
                verify(frame, session, "PostgreSQL", "Base:", "postgres", true, null, "SELECT 61", 61);
                var panel = field(frame, "queryPanel", QueryPanel.class);
                var selector = field(panel, "database", JComboBox.class);
                withFixturePassword(password, () -> selector.setSelectedItem("OtherDB"));
                await(() -> edt(() -> "OtherDB".equals(panel.activeDatabase()) && selector.isEnabled()));
                withFixturePassword(password, () -> {
                    require(panel.openNewQuery("USE postgres;\nSELECT CASE WHEN current_database()='postgres' THEN 71 ELSE -1 END;"),
                            "Could not open the PostgreSQL directive");
                    panel.executeCurrent();
                });
                await(() -> edt(() -> {
                    var result = field(panel, "currentResult", QueryResult.class);
                    var tabs = field(panel, "outputTabs", JTabbedPane.class);
                    boolean labeled = java.util.stream.IntStream.range(0, tabs.getTabCount())
                            .anyMatch(index -> tabs.getTitleAt(index).startsWith("postgres · "));
                    return "postgres".equals(panel.activeDatabase()) && result != null && !result.rows().isEmpty()
                            && Integer.valueOf(71).equals(result.rows().get(0).get(0)) && labeled;
                }));
                var tree = field(frame, "objectTree", JTree.class);
                await(() -> edt(() -> databaseRow(tree, "OtherDB") >= 0));
                withFixturePassword(password, () -> {
                    int row = databaseRow(tree, "OtherDB");
                    var bounds = tree.getRowBounds(row);
                    tree.dispatchEvent(new java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_CLICKED,
                            System.currentTimeMillis(), 0, bounds.x + 4, bounds.y + bounds.height/2, 1, false, 1));
                });
                await(() -> edt(() -> "OtherDB".equals(panel.activeDatabase()) && selector.isEnabled()));
                verifyEngineDiagnostic(panel, true);
            } finally {
                JdbcSession last = field(frame, "session", JdbcSession.class);
                if (last != null && last != session) last.close();
                close(frame);
            }
        } finally { Arrays.fill(password, '\0'); }
        System.out.println("QueryEngineToolbarWindowTest: OK (real PostgreSQL TLS, database selection, USE, explorer click and Unicode error position)");
    }

    private static void verifyEngineDiagnostic(QueryPanel panel, boolean precise) throws Exception {
        String script = "SELECT 1;\nSELECT '🧪' AS tag, missing_column;";
        var pane = edt(() -> {
            require(panel.openNewQuery(script), "Could not open the diagnostic query");
            panel.executeCurrent();
            return panel.currentProjectQuery().pane();
        });
        var output = field(panel, "outputTabs", JTabbedPane.class);
        await(() -> edt(() -> find(output, SqlErrorPanel.class) != null));
        edt(() -> {
            var error = find(output, SqlErrorPanel.class);
            var bar = ((java.awt.BorderLayout) error.getLayout()).getLayoutComponent(java.awt.BorderLayout.NORTH);
            var go = find((JPanel) bar, JButton.class);
            require(go != null && "sql-error-locate".equals(go.getName()), "The error has no locator");
            String label = precise ? "Ir a la línea del error" : "Ir a la sentencia";
            require(label.equals(go.getText()), "Unexpected precision in the error locator");
            pane.setCaretPosition(0);
            go.doClick(0);
            int expected = precise ? script.indexOf("missing_column") : script.indexOf("SELECT", 1);
            require(pane.getCaretPosition() == expected, "The locator lost the expected SQL position");
            pane.getDocument().insertString(0, "-- Revisión\n", null);
            pane.setCaretPosition(0);
            go.doClick(0);
            require(pane.getCaretPosition() == 0, "The diagnostic jumped to a stale position");
            return null;
        });
    }

    private static int databaseRow(JTree tree, String expected) {
        for (int i = 0; i < tree.getRowCount(); i++) {
            var component = tree.getPathForRow(i).getLastPathComponent();
            if (component instanceof javax.swing.tree.DefaultMutableTreeNode node
                    && node.getUserObject() instanceof SchemaItem item
                    && item.kind() == SchemaItem.Kind.SCHEMA && expected.equals(item.name())) return i;
        }
        return -1;
    }

    private static void withFixturePassword(char[] password, Runnable operation) throws Exception {
        edt(() -> {
            var timer = new Timer(120, event -> {
                for (var window : java.awt.Window.getWindows()) {
                    if (window instanceof JDialog dialog && dialog.isShowing() && "Cambiar base PostgreSQL".equals(dialog.getTitle())) {
                        var pane = find(dialog, JOptionPane.class);
                        var field = find(dialog, JPasswordField.class);
                        if (pane != null && field != null) {
                            ((Timer) event.getSource()).stop();
                            field.setText(new String(password));
                            pane.setValue(JOptionPane.OK_OPTION);
                        }
                    }
                }
            });
            timer.start();
            try { operation.run(); } finally { timer.stop(); }
            return null;
        });
    }

    private static <T extends java.awt.Component> T find(java.awt.Container container, Class<T> type) {
        for (var item : container.getComponents()) {
            if (type.isInstance(item)) return type.cast(item);
            if (item instanceof java.awt.Container nested) {
                T child = find(nested, type);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static void sqlServer(String port, String token, String driver, Path fixture) throws Exception {
        int number = Integer.parseInt(port);
        require(number > 1024 && number != 1433 && token.matches("[0-9a-f]{32}")
                && fixture.getFileName().toString().startsWith("AdisDBDiagram"), "A disposable SQL Server fixture is required");
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("toolbar-sqlserver", "SQL Server de prueba", DatabaseType.SQLSERVER,
                "127.0.0.1", number, "master", "", url, DatabaseType.SQLSERVER.driverClass(), driver,
                AuthenticationMode.WINDOWS, SshConfig.disabled(), false);
        try (var session = JdbcSession.open(profile, new char[0])) {
            try (var statement = session.connection().createStatement();
                 var marker = statement.executeQuery("SELECT token FROM dbo.adisdb_checkpoint_marker")) {
                require(marker.next() && token.equals(marker.getString(1)), "Refusing a server outside the disposable fixture");
            }
            var frame = window();
            try {
                verify(frame, session, "SQL Server", "Base:", "adisdb_diagram", true,
                        "adisdb_diagram", "SELECT CASE WHEN DB_NAME()='adisdb_diagram' THEN 31 ELSE -1 END", 31);
                verifyEngineDiagnostic(field(frame, "queryPanel", QueryPanel.class), false);
            } finally { close(frame); }
        }
        System.out.println("QueryEngineToolbarWindowTest: OK (real SQL Server LocalDB, selected catalog, execution scope and error navigation)");
    }

    private static void maria(String port, Path fixture, String driver) throws Exception {
        var profile = new ConnectionProfile("toolbar-maria", "MariaDB de prueba", DatabaseType.MARIADB,
                "127.0.0.1", Integer.parseInt(port), "", "root", "jdbc:mariadb://127.0.0.1:" + port + "/?sslMode=disable",
                DatabaseType.MARIADB.driverClass(), driver, false);
        char[] password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, password)) {
            try (var statement = session.connection().createStatement()) {
                try (var rows = statement.executeQuery("SELECT @@datadir")) {
                    require(rows.next() && Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")),
                            "Refusing a server outside the disposable fixture");
                }
                statement.execute("CREATE DATABASE adisdb_toolbar_fixture");
            }
            var frame = window();
            try {
                verify(frame, session, "MariaDB", "Base:", "adisdb_toolbar_fixture", true, "adisdb_toolbar_fixture",
                        "SELECT CASE WHEN DATABASE()='adisdb_toolbar_fixture' THEN 82 ELSE -1 END", 82);
                verifyEngineDiagnostic(field(frame, "queryPanel", QueryPanel.class), false);
            } finally { close(frame); }
        } finally { Arrays.fill(password, '\0'); }
        System.out.println("QueryEngineToolbarWindowTest: OK (real MariaDB, selected catalog, execution scope and error navigation)");
    }

    private static void mysql(String port, String driver, Path fixture) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-mysql-qa-"),
                "A disposable MySQL fixture is required");
        var profile = new ConnectionProfile("toolbar-mysql", "MySQL de prueba", DatabaseType.MYSQL,
                "127.0.0.1", Integer.parseInt(port), "", "adisdb_lab",
                "jdbc:mysql://127.0.0.1:" + port + "/?sslMode=REQUIRED&connectionTimeZone=UTC",
                DatabaseType.MYSQL.driverClass(), driver, false);
        char[] password = System.getenv("ADISDB_QA_MYSQL_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, password)) {
            try (var statement = session.connection().createStatement();
                 var rows = statement.executeQuery("SELECT @@datadir")) {
                require(rows.next() && Files.isSameFile(Path.of(rows.getString(1)), fixture.resolve("data")),
                        "Refusing a server outside the disposable fixture");
            }
            var frame = window();
            try {
                verify(frame, session, "MySQL", "Base:", "adisdb_lab", true, "adisdb_lab",
                        "SELECT CASE WHEN DATABASE()='adisdb_lab' THEN 88 ELSE -1 END", 88);
                verifyEngineDiagnostic(field(frame, "queryPanel", QueryPanel.class), false);
            } finally { close(frame); }
        } finally { Arrays.fill(password, '\0'); }
        System.out.println("QueryEngineToolbarWindowTest: OK (real MySQL, restricted role, selected catalog, execution scope and error navigation)");
    }

    private static void oracle(String port, String token, String driver, Path fixture) throws Exception {
        require(fixture.getFileName().toString().startsWith("adisdb-oracle-qa-") && token.matches("[0-9a-f]{32}"),
                "A disposable Oracle fixture is required");
        var profile = new ConnectionProfile("toolbar-oracle", "Oracle de prueba", DatabaseType.ORACLE,
                "127.0.0.1", Integer.parseInt(port), "FREEPDB1", "ADISDB_TOOLBAR",
                "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1", DatabaseType.ORACLE.driverClass(), driver, false);
        char[] password = System.getenv("ADISDB_QA_ORACLE_PASSWORD").toCharArray();
        try (var session = JdbcSession.open(profile, password)) {
            try (var statement = session.connection().createStatement();
                 var marker = statement.executeQuery("SELECT token FROM TOOLBAR_FIXTURE_MARKER")) {
                require(marker.next() && token.equals(marker.getString(1)), "Refusing a server outside the disposable fixture");
            }
            var frame = window();
            try {
                verify(frame, session, "Oracle", "Esquema:", "ADISDB_TOOLBAR", true, null, "SELECT n FROM counters", 21);
                verify(frame, session, "Oracle", "Esquema:", "ADISDB_SCOPE_OTHER", true,
                        "ADISDB_SCOPE_OTHER", "SELECT n FROM counters", 97);
                require("ADISDB_SCOPE_OTHER".equals(session.connection().getSchema()), "The Oracle schema cache did not follow the server");
            } finally { close(frame); }
        } finally { Arrays.fill(password, '\0'); }
        System.out.println("QueryEngineToolbarWindowTest: OK (real Oracle Free, selected schema, schema cache and restricted SELECT)");
    }

    private static MainFrame window() throws Exception {
        return edt(() -> {
            var frame = new MainFrame();
            frame.setSize(1450, 850);
            frame.setVisible(true);
            return frame;
        });
    }

    private static void close(MainFrame frame) throws Exception {
        edt(() -> {
            field(frame, "scheduledTasks", com.nexodb.db.ScheduledTasks.class).close();
            frame.dispose();
            return null;
        });
    }

    private static void verify(MainFrame frame, JdbcSession session, String name, String scope, String namespace,
                               boolean canSwitch, String requested, String sql, int expected) throws Exception {
        var panel = field(frame, "queryPanel", QueryPanel.class);
        var label = field(panel, "databaseLabel", JLabel.class);
        var badge = field(panel, "engineBadge", JLabel.class);
        var database = field(panel, "database", JComboBox.class);
        var fixed = field(panel, "namespaceValue", JLabel.class);
        var execute = field(panel, "execute", JButton.class);
        edt(() -> {
            var activate = MainFrame.class.getDeclaredMethod("activateSession", JdbcSession.class);
            activate.setAccessible(true);
            activate.invoke(frame, session);
            return null;
        });
        await(() -> edt(() -> database.getItemCount() > 1 && database.isEnabled() == canSwitch));
        edt(() -> {
            if (requested != null) panel.selectDatabase(requested);
            require(name.equals(badge.getText()) && badge.getIcon() != null && scope.equals(label.getText().trim()), "Wrong engine or scope label");
            require(namespace.equals(panel.activeDatabase()), "Wrong scope: " + panel.activeDatabase());
            require(canSwitch == database.isVisible() && canSwitch != fixed.isVisible(),
                    "The displayed namespace does not reflect whether it can be changed");
            require(SwingUtilities.isDescendingFrom(badge, frame.getContentPane())
                    && !SwingUtilities.isDescendingFrom(badge, panel), "Engine badge moved inside the editor");
            require(panel.openNewQuery(sql), "The query tab could not be created");
            execute.doClick(0);
            return null;
        });
        await(() -> edt(() -> {
            var result = field(panel, "currentResult", QueryResult.class);
            return result != null && !result.rows().isEmpty() && ((Number) result.rows().get(0).get(0)).intValue() == expected;
        }));
        String directory = System.getProperty("adisdb.qa.toolbarPreview");
        if (directory != null) edt(() -> {
            var panelView = frame.getRootPane();
            int width = panelView.getWidth(), height = Math.min(panelView.getHeight(), 420);
            var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try { panelView.printAll(graphics); } finally { graphics.dispose(); }
            ImageIO.write(image, "png", Path.of(directory, name.replace(' ', '-')
                    + "-" + namespace.replaceAll("[^a-zA-Z0-9_-]", "_") + ".png").toFile());
            return null;
        });
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<>(task);
        SwingUtilities.invokeLater(future);
        return future.get(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 25), TimeUnit.SECONDS);
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.getInteger("adisdb.test.windowTimeoutSeconds", 25));
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(40);
        }
        throw new AssertionError("The expected query scope or result did not arrive");
    }

    private static void require(boolean condition, String failure) {
        if (!condition) throw new AssertionError(failure);
    }
}
