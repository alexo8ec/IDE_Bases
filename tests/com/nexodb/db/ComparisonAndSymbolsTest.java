package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.SqlProjectService;
import com.nexodb.util.SqlFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class ComparisonAndSymbolsTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.util.prefs.PreferencesFactory", MemoryPreferences.class.getName());
        Path directory = Files.createTempDirectory("adisdb-compare-symbols-");
        try {
            verifyIndex(Files.createDirectory(directory.resolve("project")));
            verifySemanticProject(Files.createDirectory(directory.resolve("semantic")));
            verifyDynamicRename(Files.createDirectory(directory.resolve("dynamic")));
            verifySqlServerDynamicRename(Files.createDirectory(directory.resolve("dynamic-sqlserver")));
            verifySqlServerTableFunctions(Files.createDirectory(directory.resolve("tvf-sqlserver")));
            verifyOracleDynamicRename(Files.createDirectory(directory.resolve("dynamic-oracle")));
            verifyComparison(directory);
            System.out.println("ComparisonAndSymbolsTest: OK (table/query mapping, columns, scheduling, redaction, guarded rename)");
        } finally {
            try (var files = Files.walk(directory)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static void verifyDynamicRename(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "Dynamic reference checks");
        Path definition = Path.of("definition.sql");
        Path body = Path.of("body.sql");
        String table = "CREATE TABLE sales.invoice (id int);";
        project.write(definition, table);
        var type = DatabaseType.POSTGRESQL;
        project.write(body, """
                CREATE PROCEDURE sales.maintenance() LANGUAGE plpgsql AS $proc$
                BEGIN
                    EXECUTE $sql$SELECT * FROM sales.invoice$sql$;
                END
                $proc$;
                """);
        var literal = SqlProjectSymbols.index(project, type);
        expectRenameRejected(() -> literal.prepareRename(literal.at(definition, table.indexOf("invoice")), "bill", type));
        project.write(body, """
                DO LANGUAGE plpgsql $proc$
                BEGIN
                    EXECUTE format('SELECT * FROM %I.%I', 'sales', 'in' || 'voice');
                END
                $proc$;
                """);
        var computed = SqlProjectSymbols.index(project, type);
        expectRenameRejected(() -> computed.prepareRename(computed.at(definition, table.indexOf("invoice")), "bill", type));
        project.write(body, """
                DO $proc$
                BEGIN
                    -- EXECUTE is a comment here.
                    EXECUTE 'SELECT 1' INTO v;
                END
                $proc$;
                """);
        var independent = SqlProjectSymbols.index(project, type);
        var plan = independent.prepareRename(independent.at(definition, table.indexOf("invoice")), "bill", type);
        equal(List.of(definition), plan.edits().stream().map(SqlProjectSymbols.Edit::file).toList());
        equal(table, project.read(definition).text());
    }

    private static void verifySqlServerTableFunctions(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "Table-valued functions");
        String usage = "SELECT v.n FROM sales.items(1) AS v JOIN sales.stock(NOLOCK) AS s ON s.id = v.n;";
        Path file = Path.of("query.sql");
        project.write(file, usage);
        var index = SqlProjectSymbols.index(project, DatabaseType.SQLSERVER);
        equal(SqlProjectSymbols.Kind.FUNCTION, index.at(file, usage.indexOf("items")).kind());
        if (index.hits().stream().anyMatch(hit -> hit.kind() == SqlProjectSymbols.Kind.FUNCTION
                && hit.identifiers().equals(List.of("sales", "stock"))))
            throw new AssertionError("A SQL Server table hint was indexed as a function");
    }

    private static void verifySqlServerDynamicRename(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "T-SQL dynamic reference checks");
        Path definition = Path.of("definition.sql"), body = Path.of("body.sql");
        String table = "CREATE TABLE sales.invoice (id int);";
        project.write(definition, table);
        var type = DatabaseType.SQLSERVER;
        for (String dynamic : List.of(
                "DECLARE @statement nvarchar(max) = N'SELECT ' + N'1'; EXEC sys.sp_executesql @stmt = @statement;",
                "EXEC(N'SELECT * FROM sales.invoice');",
                "EXEC sys.sp_executesql @stmt=N'SELECT * FROM sales.invoice';",
                "EXEC(N'SELECT 1') AT another_server;",
                "EXEC(N'EXEC(N''SELECT 1'')');")) {
            project.write(body, "-- dynamic.sql\n" + dynamic);
            var index = SqlProjectSymbols.index(project, type);
            expectRenameRejected(() -> index.prepareRename(index.at(definition, table.indexOf("invoice")), "bill", type));
        }
        project.write(body, """
                -- EXEC(N'...') in a comment.
                EXEC(N'SELECT 1');
                EXEC sys.sp_executesql @stmt = N'SELECT @value', @params=N'@value int', @value=1;
                """);
        var index = SqlProjectSymbols.index(project, type);
        var plan = index.prepareRename(index.at(definition, table.indexOf("invoice")), "bill", type);
        equal(List.of(definition), plan.edits().stream().map(SqlProjectSymbols.Edit::file).toList());
        equal(table, project.read(definition).text());
    }

    private static void verifyOracleDynamicRename(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "PL/SQL dynamic reference checks");
        Path definition = Path.of("definition.sql"), body = Path.of("body.sql");
        String table = "CREATE TABLE sales.invoice (id int);";
        project.write(definition, table);
        var type = DatabaseType.ORACLE;
        for (String command : List.of(
                "EXECUTE IMMEDIATE statement_text;",
                "EXECUTE IMMEDIATE 'SELECT * FROM sales.' || 'invoice';",
                "OPEN result_cursor FOR statement_text;",
                "OPEN result_cursor FOR 'SELECT * FROM sales.invoice';",
                "DBMS_SQL.PARSE(handle, statement_text, DBMS_SQL.NATIVE);")) {
            project.write(body, "BEGIN\n    " + command + "\nEND;\n/\n");
            var index = SqlProjectSymbols.index(project, type);
            try {
                index.prepareRename(index.at(definition, table.indexOf("invoice")), "bill", type);
                throw new AssertionError("Oracle rename accepted an opaque dynamic command: " + command);
            } catch (java.io.IOException expected) {
                if (!expected.getMessage().contains("body.sql:2")) throw expected;
            }
        }
        project.write(body, "BEGIN\n EXECUTE IMMEDIATE 'SELECT 1 FROM DUAL' INTO value;\nEND;\n/\n");
        var index = SqlProjectSymbols.index(project, type);
        var plan = index.prepareRename(index.at(definition, table.indexOf("invoice")), "bill", type);
        equal(List.of(definition), plan.edits().stream().map(SqlProjectSymbols.Edit::file).toList());
        equal(table, project.read(definition).text());
    }

    private static void verifyComparison(Path directory) throws Exception {
        com.nexodb.util.I18n.initialize("es");
        var source = profile(directory, "source");
        var target = profile(directory, "target");
        try (var left = JdbcSession.open(source, new char[0]); var right = JdbcSession.open(target, new char[0])) {
            left.execute("CREATE TABLE CLIENTS(ID INT PRIMARY KEY, LABEL VARCHAR(35), AMOUNT DECIMAL(8,2))", 1);
            left.execute("INSERT INTO CLIENTS VALUES(1,'Before',10.25),(2,'Absent',9)", 1);
            right.execute("CREATE TABLE CUSTOMERS(CODE INT PRIMARY KEY, NAME VARCHAR(35), BALANCE DECIMAL(10,4))", 1);
            right.execute("INSERT INTO CUSTOMERS VALUES(1,'After',10.25),(3,'Extra',7)", 1);
        }
        var leftSide = new DataComparison.Source(source.id(), "PUBLIC", "", "CLIENTS", "");
        var rightSide = new DataComparison.Source(target.id(), "PUBLIC", "", "",
                "SELECT CODE AS K, NAME AS VALUE_TEXT, BALANCE AS VALUE_NUM FROM CUSTOMERS ORDER BY CODE DESC");
        var columns = List.of(new DataComparison.Column("ID", "K", true),
                new DataComparison.Column("LABEL", "VALUE_TEXT", false), new DataComparison.Column("AMOUNT", "VALUE_NUM", false));
        var recipe = new DataComparison.Recipe(leftSide, rightSide, columns, 20, false);
        var filteredSource = new DataComparison.Source(leftSide.profile(), "PUBLIC", "", "",
                "SELECT ID, LABEL, AMOUNT FROM CLIENTS WHERE ID=2 AND 'secret-filter'='secret-filter'");
        var partialRecipe = new DataComparison.Recipe(filteredSource, rightSide, columns, 1, true);
        Path file = directory.resolve("compare.json");
        recipe.save(file);
        equal(recipe, DataComparison.load(file));
        var storeProfiles = new com.nexodb.util.ProfileStore();
        storeProfiles.save(source);
        storeProfiles.save(target);
        var output = new java.io.ByteArrayOutputStream();
        var errors = new java.io.ByteArrayOutputStream();
        int exit = com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString()},
                new java.io.PrintStream(output), new java.io.PrintStream(errors));
        if (exit != 0) throw new AssertionError(errors.toString(java.nio.charset.StandardCharsets.UTF_8));
        equal(true, output.toString(java.nio.charset.StandardCharsets.UTF_8).contains("VALUE_TEXT"));
        Path cliHtml = directory.resolve("cli-compare.html");
        equal(0, com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString(), "--html", cliHtml.toString()},
                new java.io.PrintStream(output), new java.io.PrintStream(errors)));
        checkHtml(cliHtml, "Comparación completa", "VALUE_TEXT");
        equal(2, com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString(), "--html", file.toString()},
                new java.io.PrintStream(output), new java.io.PrintStream(errors)));
        equal(2, com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString(), "--rows", "1"},
                new java.io.PrintStream(output), new java.io.PrintStream(errors)));
        Path audit = directory.resolve("strict.jsonl");
        output.reset();
        equal(3, com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString(), "--fail-on-difference",
                "--audit", audit.toString()}, new java.io.PrintStream(output), new java.io.PrintStream(errors)));
        var lines = Files.readAllLines(audit);
        equal(2, lines.size());
        equal("DIFFERENT", com.nexodb.util.Json.object(lines.get(1)).get("outcome"));
        equal(false, lines.get(1).contains("SELECT CODE") || lines.get(1).contains("Before"));
        equal(recipe, DataComparison.load(file));


        try (var left = JdbcSession.open(DataComparison.readOnly(source), new char[0]);
             var right = JdbcSession.open(DataComparison.readOnly(target), new char[0])) {
            var result = DataComparison.compare(recipe, left, right, new SqlTransferControl());
            equal(1, result.changed());
            equal(1, result.additional());
            equal(1, result.missing());
            var changed = result.differences().stream().filter(row -> row.state().equals("Modificada")).toList();
            equal(1, changed.size());
            equal("Before", changed.get(0).sourceValue());
            equal("After", changed.get(0).targetValue());
            equal("VALUE_TEXT", changed.get(0).targetColumn());
            equal(List.of(new DataComparison.ColumnDifference("LABEL", "VALUE_TEXT", 1)), result.changedColumns());
            if (result.report(false).contains("Before") || !result.report(true).contains("Before"))
                throw new AssertionError("Report redaction changed");
            var limited = DataComparison.compare(new DataComparison.Recipe(leftSide, rightSide, columns, 1, false),
                    left, right, new SqlTransferControl());
            equal(true, limited.partial());
            equal(0, limited.missing());
            equal(0, limited.additional());
            equal(true, limited.sourcePartial());
            equal(true, limited.targetPartial());
            verifyAsymmetricReport(directory, partialRecipe, left, right);
            var invalid = new DataComparison.Source(target.id(), "PUBLIC", "", "", "SELECT * FROM CUSTOMERS; DELETE FROM CUSTOMERS");
            try {
                DataComparison.compare(new DataComparison.Recipe(leftSide, invalid, columns, 20, false),
                        left, right, new SqlTransferControl());
                throw new AssertionError("Multiple statements were accepted");
            } catch (java.io.IOException expected) {}
        }
        var profiles = Map.of(source.id(), source, target.id(), target);
        verifyAsymmetricAutomation(directory, partialRecipe, profiles);
        var store = directory.resolve("tasks.properties");
        var task = new ScheduledTasks.Task("compare", "Compare", source.id(), "PUBLIC", ScheduledTasks.Kind.COMPARISON,
                file.toString(), SqlFiles.diskHash(file), directory.toString(), 0, Instant.now().minusSeconds(1), true, 0);
        try (var scheduler = new ScheduledTasks(store, profiles::get, id -> new char[0], ignored -> {}, false)) {
            scheduler.putComparison(task);
        }
        try (var scheduler = new ScheduledTasks(store, profiles::get, id -> new char[0], ignored -> {}, false)) {
            equal(1, scheduler.runDue());
            equal(true, scheduler.awaitIdle(Duration.ofSeconds(15)));
            var state = scheduler.state(task.id());
            if (!state.status().startsWith("Comparación completa")) throw new AssertionError(state);
            var report = Files.readString(Path.of(state.output()));
            equal(false, report.contains("Before"));
            equal(true, report.contains("VALUE_TEXT"));
            checkHtml(DataComparison.htmlCompanion(Path.of(state.output())), "Comparación completa", "VALUE_TEXT");
            recipe.save(file);
            scheduler.enable(task.id(), true);
            Files.writeString(file, recipe.text() + "\n");
            equal(true, scheduler.runNow(task.id()));
            equal(true, scheduler.awaitIdle(Duration.ofSeconds(15)));
            equal(true, scheduler.state(task.id()).status().contains("receta de comparación cambió"));
        }
    }

    private static void verifyAsymmetricReport(Path directory, DataComparison.Recipe options, JdbcSession left, JdbcSession right)
            throws Exception {
        var result = DataComparison.compare(options, left, right, new SqlTransferControl());
        equal(false, result.sourcePartial());
        equal(true, result.targetPartial());
        equal(0, result.missing());
        equal(1, result.additional());
        var counts = com.nexodb.util.Json.object(result.report(false));
        equal(Boolean.FALSE, counts.get("sourcePartial"));
        equal(Boolean.TRUE, counts.get("targetPartial"));
        Path report = directory.resolve("partial.html");
        result.writeHtml(options, report);
        checkHtml(report, "Comparación parcial", "sin determinar", "al menos 1", "lectura completa", "límite alcanzado");
    }

    private static void verifyAsymmetricAutomation(Path directory, DataComparison.Recipe options, Map<String, ConnectionProfile> profiles)
            throws Exception {
        Path file = directory.resolve("partial.json");
        options.save(file);
        Path html = directory.resolve("cli-partial.html");
        var output = new java.io.ByteArrayOutputStream();
        var errors = new java.io.ByteArrayOutputStream();
        int code = com.nexodb.tools.AdisDbCli.run(new String[]{"compare", file.toString(), "--html", html.toString()},
                new java.io.PrintStream(output), new java.io.PrintStream(errors));
        if (code != 4) throw new AssertionError("Expected partial exit code, received " + code + ": " + errors);
        checkHtml(html, "Comparación parcial", "sin determinar");
        var task = new ScheduledTasks.Task("cmp-partial", "Partial comparison", options.source().profile(), "PUBLIC",
                ScheduledTasks.Kind.COMPARISON, file.toString(), SqlFiles.diskHash(file), directory.toString(), 0,
                Instant.now().plusSeconds(120), false, 0);
        try (var scheduler = new ScheduledTasks(directory.resolve("partial-task.properties"), profiles::get,
                id -> new char[0], ignored -> {}, false)) {
            scheduler.putComparison(task);
            var run = scheduler.runWithResult(task.id()).get(15, java.util.concurrent.TimeUnit.SECONDS);
            equal(ScheduledTasks.RunOutcome.INCOMPLETE, run.outcome());
            checkHtml(DataComparison.htmlCompanion(Path.of(run.artifact())), "Comparación parcial", "al menos 1");
        }
    }

    private static void checkHtml(Path path, String... expected) throws Exception {
        String html = Files.readString(path);
        for (String value : expected) if (!html.contains(value)) throw new AssertionError("HTML missing " + value);
        for (String hidden : List.of("Before", "After", "secret-filter", "SELECT CODE", "Absent", "<td>Extra</td>")) {
            if (html.contains(hidden)) throw new AssertionError("HTML leaked a value or raw SQL");
        }
    }

    private static void verifyIndex(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "Symbols");
        Path declarations = Path.of("tables.sql");
        Path references = Path.of("views.sql");
        project.write(declarations, "CREATE TABLE sales.clients (id INTEGER);\nCREATE TABLE archive.clients (id INTEGER);\n");
        project.write(references, "CREATE VIEW sales.active AS SELECT c.id FROM sales.clients c;\n"
                + "SELECT * FROM archive.clients;\nSELECT 'sales.clients';\n-- sales.clients\n");
        var type = DatabaseType.POSTGRESQL;
        var index = SqlProjectSymbols.index(project, type);
        var selection = index.hits().stream().filter(hit -> hit.declaration() && hit.name().equals("sales.clients")).findFirst().orElseThrow();
        var changes = index.rename(selection, "customers", type);
        equal(2, changes.size());
        project.write(references, project.read(references).text() + "-- edited externally\n");
        try {
            SqlProjectSymbols.apply(project, changes);
            throw new AssertionError("Stale rename preview was accepted");
        } catch (java.io.IOException expected) {}
        equal(true, project.read(declarations).text().contains("sales.clients"));
        index = SqlProjectSymbols.index(project, type);
        var updated = index.hits().stream().filter(hit -> hit.declaration() && hit.name().equals("sales.clients")).findFirst().orElseThrow();
        SqlProjectSymbols.apply(project, index.rename(updated, "customers", type));
        String text = project.read(references).text();
        equal(true, text.contains("FROM sales.\"customers\" c"));
        equal(true, text.contains("archive.clients"));
        equal(true, text.contains("'sales.clients'"));
        equal(true, text.contains("-- sales.clients"));
        project.write(declarations, "CREATE TABLE sales.\"quoted\" (id INT);");
        project.write(references, "SELECT * FROM sales.quoted;");
        index = SqlProjectSymbols.index(project, type);
        var quoted = index.hits().stream().filter(SqlProjectSymbols.Hit::declaration).findFirst().orElseThrow();
        SqlProjectSymbols.apply(project, index.rename(quoted, "CamelCase", type));
        equal(true, project.read(declarations).text().contains("sales.\"CamelCase\""));
        equal(true, project.read(references).text().contains("sales.\"CamelCase\""));

    }

    private static void verifySemanticProject(Path directory) throws Exception {
        var project = SqlProjectService.create(directory, "Semantic symbols");
        var schema = Path.of("tables.sql");
        var routines = Path.of("programs.sql");
        var query = Path.of("queries.sql");
        var newFile = Path.of("external.sql");
        var type = DatabaseType.POSTGRESQL;
        project.write(schema, "CREATE TABLE sales.clients (id int, amount numeric(10,2));\n"
                + "CREATE TABLE archive.clients (id int, amount numeric(10,2));\n");
        project.write(routines, "CREATE FUNCTION sales.calc(value int) RETURNS int LANGUAGE sql AS $$ SELECT value $$;\n"
                + "CREATE FUNCTION archive.calc(value int) RETURNS int LANGUAGE sql AS $$ SELECT value $$;\n"
                + "CREATE PROCEDURE sales.refresh() LANGUAGE sql AS $$ SELECT 1 $$;\n");
        String sql = "SELECT c.amount, a.amount, sales.calc(c.id), archive.calc(a.id) "
                + "FROM sales.clients c JOIN archive.clients a ON c.id=a.id "
                + "WHERE EXISTS (SELECT a.amount FROM sales.clients a WHERE a.id=c.id);\nCALL sales.refresh();";
        project.write(query, sql);
        var index = SqlProjectSymbols.index(project, type);
        var amount = index.at(query, sql.indexOf("c.amount") + 3);
        equal(SqlProjectSymbols.Kind.COLUMN, amount.kind());
        equal("sales.clients.amount", amount.name());
        equal(3, index.uses(amount).size());
        equal(schema, index.uses(amount).get(0).file());

        var rename = index.prepareRename(amount, "gross", type);
        project.write(newFile, "-- A new file arrived while the preview was open");
        expectRenameRejected(() -> SqlProjectSymbols.apply(project, rename));
        equal(sql, project.read(query).text());
        Files.delete(directory.resolve(newFile));

        var before = SqlProjectSymbols.index(project, type);
        var current = before.at(query, sql.indexOf("c.amount") + 3);
        SqlProjectSymbols.apply(project, before.prepareRename(current, "gross", type));
        String after = project.read(query).text();
        equal(true, after.contains("SELECT c.\"gross\", a.amount"));
        equal(true, after.contains("EXISTS (SELECT a.\"gross\" FROM sales.clients a"));
        equal(true, project.read(schema).text().contains("archive.clients (id int, amount"));
        var indexed = SqlProjectSymbols.index(project, type);
        var call = indexed.at(query, after.indexOf("sales.calc") + 7);
        equal(SqlProjectSymbols.Kind.FUNCTION, call.kind());
        equal(2, indexed.uses(call).size());
        var procedure = indexed.at(query, after.indexOf("sales.refresh") + 8);
        equal(SqlProjectSymbols.Kind.PROCEDURE, procedure.kind());
        equal(2, indexed.uses(procedure).size());
        SqlProjectSymbols.apply(project, indexed.prepareRename(call, "calculate", type));
        var renamed = project.read(query).text();
        equal(true, renamed.contains("sales.\"calculate\"(c.id)"));
        equal(true, renamed.contains("archive.calc(a.id)"));

        project.write(newFile, "SELECT gross FROM sales.clients;");
        var blocked = SqlProjectSymbols.index(project, type);
        var qualified = blocked.at(query, renamed.indexOf("c.\"gross\"") + 3);
        expectRenameRejected(() -> blocked.prepareRename(qualified, "net", type));
        project.write(newFile, "CREATE VIEW sales.snapshot AS SELECT * FROM sales.clients;");
        var wildcard = SqlProjectSymbols.index(project, type);
        expectRenameRejected(() -> wildcard.prepareRename(wildcard.at(query, qualified.start()), "net", type));
        project.write(newFile, "CREATE FUNCTION sales.calculate(value text) RETURNS text LANGUAGE sql AS $$ SELECT value $$;");
        var overloaded = SqlProjectSymbols.index(project, type);
        var renamedCall = overloaded.at(query, renamed.indexOf("sales.\"calculate\"") + 8);
        expectRenameRejected(() -> overloaded.prepareRename(renamedCall, "replacement", type));
    }

    @FunctionalInterface private interface FileChange { void run() throws Exception; }

    private static void expectRenameRejected(FileChange operation) throws Exception {
        try {
            operation.run();
            throw new AssertionError("Unsafe project rename was accepted");
        } catch (java.io.IOException expected) {}
    }

    private static ConnectionProfile profile(Path directory, String name) {
        String driver = Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString();
        return new ConnectionProfile(name, name, DatabaseType.H2, "", 0, "PUBLIC", "sa",
                "jdbc:h2:file:" + directory.resolve(name).toAbsolutePath(), "org.h2.Driver", driver, false);
    }

    public static final class MemoryPreferences implements java.util.prefs.PreferencesFactory {
        private final java.util.prefs.Preferences root = new PreferencesNode(null, "");
        @Override public java.util.prefs.Preferences userRoot() { return root; }
        @Override public java.util.prefs.Preferences systemRoot() { return root; }
    }

    private static final class PreferencesNode extends java.util.prefs.AbstractPreferences {
        private final Map<String, String> values = new java.util.HashMap<>();
        private final Map<String, PreferencesNode> children = new java.util.HashMap<>();

        PreferencesNode(PreferencesNode parent, String name) { super(parent, name); }
        @Override protected void putSpi(String key, String value) { values.put(key, value); }
        @Override protected String getSpi(String key) { return values.get(key); }
        @Override protected void removeSpi(String key) { values.remove(key); }
        @Override protected void removeNodeSpi() { ((PreferencesNode) parent()).children.remove(name()); }
        @Override protected String[] keysSpi() { return values.keySet().toArray(String[]::new); }
        @Override protected String[] childrenNamesSpi() { return children.keySet().toArray(String[]::new); }
        @Override protected PreferencesNode childSpi(String name) {
            return children.computeIfAbsent(name, child -> new PreferencesNode(this, child));
        }
        @Override protected void syncSpi() {}
        @Override protected void flushSpi() {}
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}

