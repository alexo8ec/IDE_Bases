package com.nexodb.ui;

import com.nexodb.db.TableCopyService;
import com.nexodb.db.RelatedMigrationRecipe;
import com.nexodb.db.RelatedRowTransfer;
import com.nexodb.db.RelatedTableMigration;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.RelatedTablePlan;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.TransferCompatibilityPolicy;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.nio.file.Path;
import java.sql.Statement;

/** Exercises replacement through an isolated H2 staging table. */
public final class TableCopyStagingTest {
    public static void main(String[] args) throws Exception {
        if (args.length == 4 && "--postgres".equals(args[0])) {
            verifyPostgresMigration(Integer.parseInt(args[1]), Path.of(args[2]).toRealPath(), Path.of(args[3]).toRealPath());
            return;
        }
        if (args.length == 3 && ("--mariadb".equals(args[0]) || "--mariadb-batch".equals(args[0]))) {
            verifyMariaDb(Integer.parseInt(args[1]), Path.of(args[2]).toRealPath(), "--mariadb-batch".equals(args[0]));
            return;
        }
        if (args.length == 3 && "--mysql".equals(args[0])) {
            verifyMysql(Integer.parseInt(args[1]), Path.of(args[2]).toRealPath());
            return;
        }
        ConnectionProfile sourceProfile = profile("stage-source");
        ConnectionProfile targetProfile = profile("stage-target");
        try (JdbcSession source = JdbcSession.open(sourceProfile, new char[0]);
             JdbcSession target = JdbcSession.open(targetProfile, new char[0])) {
            try (Statement sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT CHECK(qty >= 0))");
                sql.execute("CREATE UNIQUE INDEX ux_items_label ON items(label DESC)");
                sql.execute("CREATE INDEX ix_items_qty ON items(qty DESC, id ASC)");
                sql.execute("INSERT INTO items VALUES (1, 'nuevo', 10), (2, 'otro', 20)");
            }
            try (Statement sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT)");
                sql.execute("INSERT INTO items VALUES (9, 'anterior', 99)");
            }
            var table = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "ITEMS", "");
            var request = replacement("ITEMS");
            var changed = TableCopyService.review(source, table, target, request, false);
            expectSqlError(() -> changed.execute("otra tabla"), "confirmación");
            try (var concurrent = target.openAuxiliary(false); var sql = concurrent.connection().createStatement()) {
                sql.execute("CREATE INDEX reviewed_drift ON PUBLIC.ITEMS(qty)");
            }
            expectSqlError(() -> changed.execute(changed.target()), "cambió desde la revisión");
            assertOriginal(target);

            var affected = TableCopyService.review(source, table, target, replacement("APPEARED"), false);
            try (var sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE PUBLIC.APPEARED(ID INT PRIMARY KEY)");
                sql.execute("INSERT INTO PUBLIC.APPEARED VALUES (71)");
            }
            expectSqlError(() -> affected.execute(affected.target()), "cambió desde la revisión");
            try (var sql = target.connection().createStatement(); var rows = sql.executeQuery("SELECT ID FROM PUBLIC.APPEARED")) {
                if (!rows.next() || rows.getInt(1) != 71 || rows.next()) throw new AssertionError("Changed target was overwritten");
            }

            verifyStagingDrift(source, table, target);
            assertOriginal(target);

            var reviewed = TableCopyService.review(source, table, target, request, false);
            target.setAutoCommit(false);
            expectSqlError(() -> reviewed.execute(reviewed.target()), "transacción");
            target.rollback();
            target.setAutoCommit(true);
            var approved = TableCopyService.review(source, table, target, request, false);
            var report = approved.execute(approved.target());
            expectSqlError(() -> approved.execute(approved.target()), "solo se puede usar una vez");
            if (!report.warnings().stream().anyMatch(value -> value.contains("staging")))
                throw new AssertionError("No se informó el reemplazo protegido por staging");
            try (var indexes = target.connection().getMetaData().getIndexInfo(null, "PUBLIC", "ITEMS", false, true)) {
                boolean uniqueLabel = false, orderedQuantity = false;
                while (indexes.next()) {
                    String column = indexes.getString("COLUMN_NAME");
                    uniqueLabel |= "LABEL".equals(column) && !indexes.getBoolean("NON_UNIQUE");
                    orderedQuantity |= "QTY".equals(column) && "D".equals(indexes.getString("ASC_OR_DESC"));
                }
                if (!uniqueLabel || !orderedQuantity) throw new AssertionError("No se conservaron los índices copiados");
            }
            try (Statement sql = target.connection().createStatement(); var rows = sql.executeQuery("SELECT id,label,qty FROM PUBLIC.ITEMS ORDER BY id")) {
                if (!rows.next() || rows.getInt(1) != 1 || !"nuevo".equals(rows.getString(2)) || rows.getInt(3) != 10)
                    throw new AssertionError("La primera fila no llegó al destino");
                if (!rows.next() || rows.getInt(1) != 2 || !"otro".equals(rows.getString(2)) || rows.getInt(3) != 20)
                    throw new AssertionError("La segunda fila no llegó al destino");
                if (rows.next()) throw new AssertionError("El destino conserva filas antiguas");
            }
            try (var sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO ITEMS VALUES(8,'negativo',-1)"), "Check constraint");
            }
            source.setAutoCommit(false);
            source.execute("INSERT INTO PUBLIC.ITEMS VALUES (3, 'pendiente', 30)", 1);
            try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = source.openAuxiliary(false)) {
                expectSqlError(() -> TableCopyService.review(reader, table, writer, replacement("ITEMS"), false),
                        "misma tabla");
                var review = TableCopyService.review(source, table, source, new TableCopyService.Request("PUBLIC", "ITEMS_COPY",
                        true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT), true);
                var duplicate = review.execute(review.target());
                if (duplicate.inserted() != 2 || source.getAutoCommit()) {
                    throw new AssertionError("La copia debe leer solo filas confirmadas y preservar la transacción de la consulta");
                }
            }
            source.rollback();
            source.setAutoCommit(true);
            if (source.execute("SELECT * FROM PUBLIC.ITEMS", 5).rows().size() != 2
                    || source.execute("SELECT * FROM PUBLIC.ITEMS_COPY", 5).rows().size() != 2) {
                throw new AssertionError("La copia debe sobrevivir al rollback de la consulta original");
            }
            Path sqliteDriver = sqliteDriver();
            if (java.nio.file.Files.isRegularFile(sqliteDriver)) {
                verifyCrossEngine(source, table, sqliteDriver);
                verifySqliteIndexDefinitions(sqliteDriver);
            }
            verifyReferences(source, target);
        }
        verifyRelatedMigration();
        try (JdbcSession reader = JdbcSession.open(profile("batch-source"), new char[0]);
             JdbcSession writer = JdbcSession.open(profile("batch-target"), new char[0])) {
            verifyBatchCopy(reader, writer, "PUBLIC", "PUBLIC");
        }
        verifyReusableTask();
        System.out.println("TableCopyStagingTest: OK (revisión de destino, reemplazo H2, cambios durante staging y duplicado aislado)");
    }

    private static TableCopyService.Request replacement(String name) {
        return new TableCopyService.Request("PUBLIC", name, true, true, true, false, TransferCompatibilityPolicy.Mode.STRICT);
    }

    private static void assertOriginal(JdbcSession target) throws Exception {
        try (var statement = target.connection().createStatement();
             var rows = statement.executeQuery("SELECT ID FROM PUBLIC.ITEMS")) {
            if (!rows.next() || rows.getInt(1) != 9 || rows.next())
                throw new AssertionError("The original destination was replaced or modified");
        }
    }

    /** Change the destination from a second session once the copy has created its staging table. */
    private static void verifyStagingDrift(JdbcSession source, SchemaItem item, JdbcSession target) throws Exception {
        try (var concurrent = target.openAuxiliary(false)) {
            var changed = new java.util.concurrent.atomic.AtomicBoolean();
            var physical = target.connection();
            var proxy = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(
                    TableCopyStagingTest.class.getClassLoader(), new Class<?>[]{java.sql.Connection.class},
                    (owner, method, args) -> {
                        if (method.getName().equals("close")) return null;
                        Object result = invoke(physical, method, args);
                        if (!(result instanceof Statement statement) || !method.getName().equals("createStatement")) return result;
                        return java.lang.reflect.Proxy.newProxyInstance(TableCopyStagingTest.class.getClassLoader(),
                                new Class<?>[]{Statement.class}, (self, operation, parameters) -> {
                                    Object output = invoke(statement, operation, parameters);
                                    if (operation.getName().equals("executeUpdate") && parameters != null
                                            && parameters[0] instanceof String ddl && ddl.startsWith("CREATE TABLE")
                                            && ddl.contains("__adisdb_stage_") && changed.compareAndSet(false, true)) {
                                        try (var ddlSession = concurrent.connection().createStatement()) {
                                            ddlSession.execute("CREATE INDEX late_review_drift ON PUBLIC.ITEMS(label)");
                                        }
                                    }
                                    return output;
                                });
                    });
            var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, java.sql.Connection.class,
                    java.net.URLClassLoader.class);
            constructor.setAccessible(true);
            try (var wrapped = constructor.newInstance(target.profile(), proxy, null)) {
                var review = TableCopyService.review(source, item, wrapped, replacement("ITEMS"), false);
                expectSqlError(() -> review.execute(review.target()), "cambió desde la revisión");
            }
            if (!changed.get()) throw new AssertionError("The concurrent change did not run during staging");
            try (var sql = target.connection().createStatement();
                 var rows = sql.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC'")) {
                while (rows.next()) {
                    String name = rows.getString(1).toLowerCase(java.util.Locale.ROOT);
                    if (name.contains("__adisdb_stage_") || name.contains("__adisdb_backup_"))
                        throw new AssertionError("The refused replacement left a staging table: " + name);
                }
            }
        }
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static void verifyReusableTask() throws Exception {
        try (JdbcSession source = JdbcSession.open(profile("reusable-source"), new char[0]);
             JdbcSession target = JdbcSession.open(profile("reusable-target"), new char[0])) {
            try (var sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE customer(id INT PRIMARY KEY, label VARCHAR(80), payload VARBINARY(8))");
                sql.execute("CREATE TABLE invoice(id INT PRIMARY KEY, customer INT REFERENCES customer(id))");
                sql.execute("INSERT INTO customer VALUES(1,'Igual',X'01'),(2,'Cambio',X'02'),(3,'Nuevo',X'03')");
                sql.execute("INSERT INTO invoice VALUES(11,1),(13,3)");
            }
            try (var sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE customer(code INT PRIMARY KEY, name VARCHAR(80), payload VARBINARY(8))");
                sql.execute("CREATE TABLE invoice(id INT PRIMARY KEY, customer INT REFERENCES customer(code))");
                sql.execute("INSERT INTO customer VALUES(1,'Igual',X'01'),(2,'Cambio',X'ff'),(4,'Original',X'04')");
                sql.execute("INSERT INTO invoice VALUES(11,1)");
            }
            var seed = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "INVOICE", "");
            try (JdbcSession reader = source.openAuxiliary(true); JdbcSession comparer = target.openAuxiliary(true)) {
                RelatedTableMigration.startSourceSnapshot(reader);
                var plan = RelatedTablePlan.read(reader, seed, false);
                var mappings = RelatedRowTransfer.columnsToReview(reader, comparer, "PUBLIC", plan, java.util.List.of())
                        .stream().map(column -> new RelatedRowTransfer.ColumnMapping(column.table(), column.source(),
                                column.table().name().equals("CUSTOMER") ? switch (column.source()) {
                                    case "ID" -> "CODE";
                                    case "LABEL" -> "NAME";
                                    default -> column.target();
                                } : column.target())).toList();
                var recipe = new RelatedMigrationRecipe(source.profile().id(), RelatedMigrationRecipe.asTable(seed),
                        target.profile().id(), "PUBLIC", false, RelatedMigrationRecipe.Mode.RESUME, mappings);
                Path file = java.nio.file.Files.createTempFile("adisdb-task-", ".json");
                try {
                    recipe.save(file);
                    if (!recipe.equals(RelatedMigrationRecipe.load(file))) throw new AssertionError("El archivo cambió la tarea");
                    java.nio.file.Files.writeString(file, "{\"format\":\"invalid\"}");
                    try { RelatedMigrationRecipe.load(file); throw new AssertionError("Se aceptó una tarea inválida"); }
                    catch (java.io.IOException expected) { /* The versioned file format is mandatory. */ }
                } finally {
                    java.nio.file.Files.deleteIfExists(file);
                }
                var compared = RelatedRowTransfer.run(reader, comparer, "PUBLIC", plan, mappings, false, () -> false, msg -> {});
                var customer = compared.get(0);
                if (customer.matching() != 1 || customer.missing() != 1 || customer.different() != 1
                        || customer.extra() != 1 || customer.inserted() != 0) throw new AssertionError(customer);
                try (JdbcSession writer = target.openAuxiliary(false)) {
                    var cancel = new java.util.concurrent.atomic.AtomicBoolean();
                    expectSqlError(() -> RelatedRowTransfer.run(reader, writer, "PUBLIC", plan, mappings, true,
                            cancel::get, msg -> { if (msg.endsWith("INVOICE")) cancel.set(true); }), "cancelada");
                }
                try (JdbcSession writer = target.openAuxiliary(false)) {
                    var applied = RelatedRowTransfer.run(reader, writer, "PUBLIC", plan, mappings, true, () -> false, msg -> {});
                    if (applied.stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum() != 2)
                        throw new AssertionError("La cancelación dejó escrituras parciales: " + applied);
                }
                try (JdbcSession writer = target.openAuxiliary(false)) {
                    var repeated = RelatedRowTransfer.run(reader, writer, "PUBLIC", plan, mappings, true, () -> false, msg -> {});
                    if (repeated.stream().anyMatch(item -> item.inserted() > 0) || repeated.get(0).different() != 1)
                        throw new AssertionError("La repetición no es idempotente: " + repeated);
                }
            }
        }
        System.out.println("TableCopyStagingTest: OK (tarea guardada, mapeo, comparación por fila y reanudación)");
    }

    private static void verifyPostgresMigration(int port, Path root, Path driver) throws Exception {
        var engine = DatabaseType.POSTGRESQL;
        var profile = new ConnectionProfile("migration-pg", "PostgreSQL de prueba", engine, "127.0.0.1", port,
                "postgres", "qa", engine.buildUrl("127.0.0.1", port, "postgres") + "?sslmode=disable",
                engine.driverClass(), driver.toString(), false);
        char[] password = System.getenv("ADISDB_NATIVE_QA_PASSWORD").toCharArray();
        try (JdbcSession postgres = JdbcSession.open(profile, password);
             JdbcSession h2 = JdbcSession.open(profile("migration-h2-pg"), new char[0])) {
            try (var sql = postgres.connection().createStatement();
                 var result = sql.executeQuery("SELECT current_setting('data_directory'), current_setting('server_version')")) {
                if (!result.next() || port <= 1024 || !Path.of(result.getString(1)).toRealPath().equals(root.resolve("data").toRealPath()))
                    throw new IllegalStateException("El servidor no pertenece al laboratorio PostgreSQL.");
                System.out.println("PostgreSQL " + result.getString(2));
            }
            var alternate = new ConnectionProfile("migration-pg-alternate", "PostgreSQL de prueba alternativo",
                    engine, "127.0.0.1", port, "postgres", "qa", profile.jdbcUrl() + "&ApplicationName=copy-review",
                    engine.driverClass(), driver.toString(), false);
            try (JdbcSession secondProfile = JdbcSession.open(alternate, password)) {
                verifyPostgresReplacement(postgres, secondProfile);
            }
            try (var sql = h2.connection().createStatement()) {
                sql.execute("CREATE TABLE parent(id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY)");
                sql.execute("CREATE TABLE child(id INTEGER PRIMARY KEY, parent_id BIGINT REFERENCES parent(id), received DATE, label VARCHAR(80))");
                sql.execute("INSERT INTO parent(id) VALUES(8)");
                sql.execute("INSERT INTO child VALUES(2,8,DATE '2026-12-04','Árbol')");
            }
            var child = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "CHILD", "");
            try (JdbcSession reader = h2.openAuxiliary(true); JdbcSession writer = postgres.openAuxiliary(false)) {
                RelatedTableMigration.startSourceSnapshot(reader);
                var plan = RelatedTablePlan.read(reader, child, false);
                var report = RelatedTableMigration.run(reader, writer, "public", plan, () -> false, message -> {});
                if (report.tables() != 2 || report.rows() != 2 || report.keys() != 1) throw new AssertionError(report);
            }
            try (var sql = postgres.connection().createStatement()) {
                try (var rows = sql.executeQuery("SELECT \"RECEIVED\", \"LABEL\" FROM public.\"CHILD\"")) {
                    if (!rows.next() || !rows.getDate(1).toString().equals("2026-12-04") || !rows.getString(2).equals("Árbol"))
                        throw new AssertionError("Fecha o Unicode alterados");
                }
                try (var rows = sql.executeQuery("INSERT INTO public.\"PARENT\" DEFAULT VALUES RETURNING \"ID\"")) {
                    if (!rows.next() || rows.getLong(1) != 9) throw new AssertionError("La identidad no se reanudó en 9");
                }
                expectSqlError(() -> sql.execute("INSERT INTO public.\"CHILD\" (\"ID\",\"PARENT_ID\") VALUES(3,99)"), "foreign key");
            }
            try (var sql = h2.connection().createStatement()) {
                sql.execute("INSERT INTO child VALUES(4,8,DATE '2026-12-05','Fila nueva')");
            }
            try (JdbcSession reader = h2.openAuxiliary(true); JdbcSession writer = postgres.openAuxiliary(false)) {
                RelatedTableMigration.startSourceSnapshot(reader);
                var plan = RelatedTablePlan.read(reader, child, false);
                var result = RelatedRowTransfer.run(reader, writer, "public", plan, java.util.List.of(),
                        true, () -> false, message -> {});
                if (result.stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum() != 1
                        || result.stream().mapToLong(RelatedRowTransfer.Comparison::different).sum() != 0)
                    throw new AssertionError("Reanudación H2 → PostgreSQL: " + result);
            }
            try (JdbcSession reader = postgres.openAuxiliary(true);
                 JdbcSession roundTrip = JdbcSession.open(profile("migration-pg-h2"), new char[0])) {
                RelatedTableMigration.startSourceSnapshot(reader);
                var seed = new SchemaItem(SchemaItem.Kind.TABLE, "postgres", "public", "CHILD", "");
                var plan = RelatedTablePlan.read(reader, seed, false);
                var report = RelatedTableMigration.run(reader, roundTrip, "PUBLIC", plan, () -> false, message -> {});
                if (report.tables() != 2 || report.rows() != 4 || report.keys() != 1) throw new AssertionError(report);
            }
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
        System.out.println("TableCopyStagingTest: OK (H2 → PostgreSQL → H2, fecha, identidad, clave foránea y reanudación)");
    }

    private static void verifyPostgresReplacement(JdbcSession postgres, JdbcSession secondProfile) throws Exception {
        String table = "t".repeat(63);
        String destination = "copy_target." + table;
        try (var setup = postgres.connection().createStatement();
             JdbcSession reader = postgres.openAuxiliary(true);
             JdbcSession writer = secondProfile.openAuxiliary(false);
             JdbcSession concurrent = postgres.openAuxiliary(false);
             var competingSql = concurrent.connection().createStatement()) {
            setup.execute("CREATE SCHEMA copy_origin");
            setup.execute("CREATE SCHEMA copy_target");
            setup.execute("CREATE TABLE copy_origin.sample(id INT PRIMARY KEY, label VARCHAR(20))");
            setup.execute("CREATE TABLE " + destination + "(id INT PRIMARY KEY, label VARCHAR(20))");
            setup.execute("INSERT INTO copy_origin.sample VALUES(1,'nuevo')");
            setup.execute("INSERT INTO " + destination + " VALUES(9,'original')");
            var source = new SchemaItem(SchemaItem.Kind.TABLE, "postgres", "copy_origin", "sample", "");
            var request = new TableCopyService.Request("copy_target", table, true, true, true, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            var sameTable = new TableCopyService.Request("copy_origin", "sample", true, true, true, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            expectSqlError(() -> TableCopyService.review(reader, source, writer, sameTable, false), "misma tabla");

            var busy = TableCopyService.review(reader, source, writer, request, false);
            concurrent.connection().setAutoCommit(false);
            try {
                competingSql.execute("LOCK TABLE " + destination + " IN ROW SHARE MODE");
                expectSqlState(() -> busy.execute(busy.target()), "55P03");
            } finally {
                concurrent.connection().rollback();
                concurrent.connection().setAutoCommit(true);
            }
            assertPostgresReplacementState(setup, writer, destination, "original");

            setup.execute("CREATE VIEW copy_target.dependent AS SELECT id FROM " + destination);
            var dependent = TableCopyService.review(reader, source, writer, request, false);
            expectSqlState(() -> dependent.execute(dependent.target()), "2BP01");
            assertPostgresReplacementState(setup, writer, destination, "original");
            if (!"9".equals(scalar(setup, "SELECT id FROM copy_target.dependent")))
                throw new AssertionError("El objeto dependiente cambió tras revertir el reemplazo");
            setup.execute("DROP VIEW copy_target.dependent");

            var approved = TableCopyService.review(reader, source, writer, request, false);
            if (approved.execute(approved.target()).inserted() != 1)
                throw new AssertionError("La copia aprobada no transfirió la fila");
            assertPostgresReplacementState(setup, writer, destination, "nuevo");
        }
        System.out.println("TableCopyStagingTest: OK (reemplazo PostgreSQL, bloqueo, reversión y nombre de 63 caracteres)");
    }

    private static void assertPostgresReplacementState(Statement sql, JdbcSession writer,
                                                       String destination, String expectedLabel) throws Exception {
        if (!writer.connection().getAutoCommit() || !expectedLabel.equals(scalar(sql, "SELECT label FROM " + destination))
                || !"1".equals(scalar(sql, "SELECT count(*) FROM pg_tables WHERE schemaname = 'copy_target'"))) {
            throw new AssertionError("Estado del destino incorrecto o tablas provisionales sin limpiar");
        }
    }

    private static void expectSqlState(ThrowingSql action, String state) throws Exception {
        try {
            action.run();
            throw new AssertionError("Se esperaba SQLSTATE " + state);
        } catch (java.sql.SQLException expected) {
            if (!state.equals(expected.getSQLState())) throw expected;
        }
    }

    private static void verifyRelatedMigration() throws Exception {
        var sourceProfile = profile("migration-source");
        var targetProfile = profile("migration-target");
        try (JdbcSession source = JdbcSession.open(sourceProfile, new char[0]);
             JdbcSession target = JdbcSession.open(targetProfile, new char[0])) {
            try (Statement sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE tenant(a INT, b INT, PRIMARY KEY(a,b))");
                sql.execute("CREATE TABLE invoice(id INT PRIMARY KEY, a INT, b INT,"
                        + " FOREIGN KEY(a,b) REFERENCES tenant(a,b) ON DELETE CASCADE)");
                sql.execute("CREATE TABLE line(id INT PRIMARY KEY, invoice INT REFERENCES invoice(id))");
                sql.execute("CREATE TABLE unrelated(id INT PRIMARY KEY, a INT, b INT, FOREIGN KEY(a,b) REFERENCES tenant(a,b))");
                sql.execute("ALTER TABLE invoice ADD COLUMN first_line INT REFERENCES line(id)");
                sql.execute("INSERT INTO tenant VALUES(1,2)");
                sql.execute("INSERT INTO invoice VALUES(7,1,2,NULL)");
                sql.execute("INSERT INTO line VALUES(11,7)");
                sql.execute("UPDATE invoice SET first_line=11");
            }
            var seed = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "INVOICE", "");
            try (JdbcSession reader = source.openAuxiliary(true)) {
                RelatedTableMigration.startSourceSnapshot(reader);
                var plan = RelatedTablePlan.read(reader, seed, true);
                if (plan.tables().size() != 3 || plan.keys().size() != 3
                        || plan.tables().stream().anyMatch(table -> table.name().equals("UNRELATED"))) {
                    throw new AssertionError("El plan debe incluir el ciclo y la clave compuesta: " + plan);
                }
                var cancellation = new java.util.concurrent.atomic.AtomicBoolean();
                try (JdbcSession writer = target.openAuxiliary(false)) {
                    expectSqlError(() -> RelatedTableMigration.run(reader, writer, "PUBLIC", plan,
                            cancellation::get, message -> { if (message.contains("Copiando")) cancellation.set(true); }),
                            "cancelada");
                }
                try (JdbcSession writer = target.openAuxiliary(false)) {
                    var report = RelatedTableMigration.run(reader, writer, "PUBLIC", plan, () -> false, message -> {});
                    if (report.rows() != 3 || report.tables() != 3 || report.keys() != 3)
                        throw new AssertionError("Resultado inesperado: " + report);
                }
                try (var sql = target.connection().createStatement()) {
                    expectSqlError(() -> sql.execute("INSERT INTO invoice VALUES(8,2,1,NULL)"), "referential");
                    expectSqlError(() -> sql.execute("INSERT INTO line VALUES(12,9)"), "referential");
                    try (var rows = sql.executeQuery("SELECT first_line FROM invoice")) {
                        if (!rows.next() || rows.getInt(1) != 11 || rows.next())
                            throw new AssertionError("Se perdieron datos del ciclo");
                    }
                }
                expectSqlError(() -> RelatedTableMigration.verifyDestination(target, "PUBLIC", plan), "Ya existe");
                Path driver = sqliteDriver();
                if (java.nio.file.Files.isRegularFile(driver)) verifyRelatedSqlite(reader, plan, driver);
            }
        }
        System.out.println("TableCopyStagingTest: OK (migración de relaciones, ciclo, cancelación y destino existente)");
    }

    private static void verifyRelatedSqlite(JdbcSession source, RelatedTablePlan plan, Path driver) throws Exception {
        Path file = java.nio.file.Files.createTempFile("adisdb-related-", ".sqlite");
        try (JdbcSession target = JdbcSession.open(sqlite(file, driver), new char[0])) {
            try (JdbcSession writer = target.openAuxiliary(false)) {
                var report = RelatedTableMigration.run(source, writer, "main", plan, () -> false, message -> {});
                if (report.rows() != 3 || report.keys() != 3) throw new AssertionError("Resultado SQLite: " + report);
            }
            try (var sql = target.connection().createStatement()) {
                sql.execute("PRAGMA foreign_keys=ON");
                expectSqlError(() -> sql.execute("INSERT INTO line VALUES(18,99)"), "FOREIGN KEY");
                try (var rows = sql.executeQuery("SELECT first_line FROM invoice")) {
                    if (!rows.next() || rows.getInt(1) != 11) throw new AssertionError("Se perdió el ciclo en SQLite");
                }
            }
            var seed = new SchemaItem(SchemaItem.Kind.TABLE, null, "main", "INVOICE", "");
            try (JdbcSession reader = target.openAuxiliary(true)) {
                RelatedTableMigration.startSourceSnapshot(reader);
                RelatedTablePlan reverse = RelatedTablePlan.read(reader, seed, true);
                if (reverse.tables().size() != 3 || reverse.keys().size() != 3)
                    throw new AssertionError("No se reconocieron las claves SQLite: " + reverse);
                try (JdbcSession roundTrip = JdbcSession.open(profile("migration-roundtrip"), new char[0])) {
                    var report = RelatedTableMigration.run(reader, roundTrip, "PUBLIC", reverse, () -> false, message -> {});
                    if (report.rows() != 3 || report.keys() != 3) throw new AssertionError("Resultado H2: " + report);
                }
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
        System.out.println("TableCopyStagingTest: OK (migración H2 → SQLite → H2)");
    }

    private static void verifyReferences(JdbcSession source, JdbcSession target) throws Exception {
        try (var sql = source.connection().createStatement()) {
            sql.execute("CREATE TABLE parent_pair(a INT, b INT, PRIMARY KEY(a,b))");
            sql.execute("CREATE TABLE linked(id INT PRIMARY KEY, a INT, b INT, "
                    + "CONSTRAINT linked_parent FOREIGN KEY(a,b) REFERENCES parent_pair(a,b) ON DELETE CASCADE)");
            sql.execute("INSERT INTO parent_pair VALUES(1,2)");
            sql.execute("INSERT INTO linked VALUES(9,1,2)");
        }
        try (var sql = target.connection().createStatement()) {
            sql.execute("CREATE TABLE parent_pair(a INT, b INT, PRIMARY KEY(a,b))");
            sql.execute("INSERT INTO parent_pair VALUES(1,2)");
        }
        var item = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "LINKED", "");
        TableCopyService.copyTable(source, item, target, "PUBLIC", "LINKED_COPY", true, true, false, false,
                TransferCompatibilityPolicy.Mode.STRICT);
        try (var sql = target.connection().createStatement()) {
            expectSqlError(() -> sql.execute("INSERT INTO linked_copy VALUES(10,2,1)"), "referential");
            sql.execute("CREATE TABLE inbound(id INT PRIMARY KEY, link INT REFERENCES linked_copy(id))");
            sql.execute("INSERT INTO inbound VALUES(1,9)");
            expectSqlError(() -> TableCopyService.copyTable(source, item, target, "PUBLIC", "LINKED_COPY",
                    true, true, true, false, TransferCompatibilityPolicy.Mode.STRICT), "INBOUND");
            try (var rows = sql.executeQuery("SELECT link FROM inbound")) {
                if (!rows.next() || rows.getInt(1) != 9) throw new AssertionError("Se perdió la relación entrante");
            }
            sql.execute("DROP TABLE inbound");
            sql.execute("DELETE FROM parent_pair WHERE a=1 AND b=2");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM linked_copy")) {
                if (!rows.next() || rows.getInt(1) != 0) throw new AssertionError("Se perdió la eliminación en cascada");
            }
        }
        System.out.println("TableCopyStagingTest: OK (referencia compuesta, cascada y protección de relaciones entrantes)");
    }

    private static void verifySqliteIndexDefinitions(Path driver) throws Exception {
        Path src = java.nio.file.Files.createTempFile("adisdb-index-src-", ".sqlite");
        Path dst = java.nio.file.Files.createTempFile("adisdb-index-dst-", ".sqlite");
        try (JdbcSession source = JdbcSession.open(sqlite(src, driver), new char[0]);
             JdbcSession target = JdbcSession.open(sqlite(dst, driver), new char[0])) {
            try (var sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE [old name](id INTEGER PRIMARY KEY, label TEXT CHECK(instr(label, ')')=0), "
                        + "active INTEGER, CHECK(active IN (0,1)))");
                sql.execute("CREATE UNIQUE INDEX [odd index] ON [old name](lower(label)) WHERE active = 1");
                sql.execute("INSERT INTO [old name] VALUES (1, 'X', 1), (2, 'x', 0)");
            }
            var item = new SchemaItem(SchemaItem.Kind.TABLE, null, "main", "old name", "");
            TableCopyService.copyTable(source, item, target, "main", "new name", true, true, false, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            try (var sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (3, 'x', 1)"), "UNIQUE");
                sql.execute("INSERT INTO [new name] VALUES (3, 'X', 0)");
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (4, 'X', 2)"), "CHECK");
                expectSqlError(() -> sql.execute("INSERT INTO [new name] VALUES (4, ')', 0)"), "CHECK");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(src);
            java.nio.file.Files.deleteIfExists(dst);
        }
        System.out.println("TableCopyStagingTest: OK (SQLite → SQLite: índice funcional, parcial y único)");
    }

    private static ConnectionProfile sqlite(Path file, Path driver) {
        return new ConnectionProfile(file.toString(), "SQLite de prueba", DatabaseType.SQLITE, "", 0,
                file.toString(), "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), false);
    }

    private static void verifyBatchCopy(JdbcSession source, JdbcSession target, String from, String to) throws Exception {
        boolean mysql = source.profile().type() == DatabaseType.MARIADB || source.profile().type() == DatabaseType.MYSQL;
        String parent = mysql ? "batch_catalog" : "BATCH_CATALOG";
        String child = mysql ? "batch_assets" : "BATCH_ASSETS";
        String note = mysql ? "batch_notes" : "BATCH_NOTES";
        String extras = mysql ? "batch_extras" : "BATCH_EXTRAS";
        String engine = mysql ? " ENGINE=InnoDB" : "";
        String parentDdl = "CREATE TABLE " + parent
                + "(tenant INT, kind INT, label VARCHAR(20), PRIMARY KEY(tenant,kind))" + engine;
        String childDdl = "CREATE TABLE " + child + "(id INT PRIMARY KEY,tenant INT,kind INT";
        String foreignKey = ", FOREIGN KEY (tenant,kind) REFERENCES " + parent + "(tenant,kind) ON DELETE CASCADE";
        String noteDdl = "CREATE TABLE " + note + "(id INT PRIMARY KEY)";
        String extrasDdl = "CREATE TABLE " + extras + "(id INT PRIMARY KEY, tenant INT, kind INT" + foreignKey + ")" + engine;
        var seed = new SchemaItem(SchemaItem.Kind.TABLE, mysql ? from : null, mysql ? null : from, child, "");
        var independent = new SchemaItem(SchemaItem.Kind.TABLE, seed.catalog(), seed.schema(), note, "");
        var lateKey = new SchemaItem(SchemaItem.Kind.TABLE, seed.catalog(), seed.schema(), extras, "");
        var seeds = java.util.List.of(seed, independent);
        var strict = TransferCompatibilityPolicy.Mode.STRICT;
        try (var origin = source.connection().createStatement(); var destination = target.connection().createStatement()) {
            origin.execute(parentDdl);
            String temporal = mysql ? ", updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)" : "";
            origin.execute(childDdl + temporal + foreignKey + ")" + engine);
            origin.execute(noteDdl + engine);
            origin.execute(extrasDdl);
            origin.execute("INSERT INTO " + parent + " VALUES (7,1,'source'),(7,2,'new')");
            origin.execute("INSERT INTO " + child + "(id,tenant,kind) VALUES(11,7,1),(12,7,2)");
            origin.execute("INSERT INTO " + note + " VALUES(21)");
            origin.execute("INSERT INTO " + extras + " VALUES(31,7,2)");
            destination.execute(parentDdl);
            destination.execute("INSERT INTO " + parent + " VALUES(7,1,'keep')");

            var beforeOriginChange = RelatedTableMigration.reviewCopy(source, target, to, seeds, true, strict);
            origin.execute("ALTER TABLE " + note + " ADD detail INT");
            try (var writer = target.openAuxiliary(false)) {
                expectSqlError(() -> RelatedTableMigration.runCopy(source, writer, seeds, beforeOriginChange, () -> false, m -> {}),
                        "cambiaron");
            }
            origin.execute("ALTER TABLE " + note + " DROP COLUMN detail");
            var beforeDestinationChange = RelatedTableMigration.reviewCopy(source, target, to, seeds, true, strict);
            destination.execute("ALTER TABLE " + parent + " ADD detail INT");
            try (var writer = target.openAuxiliary(false)) {
                expectSqlError(() -> RelatedTableMigration.runCopy(source, writer, seeds, beforeDestinationChange, () -> false, m -> {}),
                        "cambiaron");
            }
            destination.execute("ALTER TABLE " + parent + " DROP COLUMN detail");
            var reviewed = RelatedTableMigration.reviewCopy(source, target, to, seeds, true, strict);
            if (reviewed.existing().size() != 1 || reviewed.newTables().size() != 2 || reviewed.missingKeys().size() != 1)
                throw new AssertionError(reviewed);
            destination.execute(noteDdl + engine);
            try (var writer = target.openAuxiliary(false)) {
                expectSqlError(() -> RelatedTableMigration.runCopy(source, writer, seeds, reviewed, () -> false, m -> {}),
                        "cambiaron");
            }
            destination.execute("DROP TABLE " + note);
            try (var writer = target.openAuxiliary(false)) {
                var result = RelatedTableMigration.runCopy(source, writer, seeds, reviewed, () -> false, m -> {});
                if (result.tables() != 2 || result.rows() != 4 || result.keys() != 1) throw new AssertionError(result);
            }
            if (!"keep".equals(scalar(destination, "SELECT label FROM " + parent + " WHERE kind=1")))
                throw new AssertionError("Se reemplazó una fila anterior");
            expectSqlError(() -> destination.execute("INSERT INTO " + child + "(id,tenant,kind) VALUES(13,7,99)"), "foreign key");
            if (mysql && !com.nexodb.db.MysqlTableDesign.ddl(target.connection(), to, child)
                    .toLowerCase(java.util.Locale.ROOT).contains("on update current_timestamp(6)"))
                throw new AssertionError("Se perdió ON UPDATE de updated_at");

            destination.execute("CREATE TABLE " + extras + "(id INT PRIMARY KEY,tenant INT,kind INT)" + engine);
            var more = java.util.List.of(seed, independent, lateKey);
            var retry = RelatedTableMigration.reviewCopy(source, target, to, more, true, strict);
            if (retry.newTables().size() != 0 || retry.missingKeys().size() != 1
                    || !retry.missingKeys().get(0).child().name().equals(extras)) throw new AssertionError(retry);
            try (var writer = target.openAuxiliary(false)) {
                var result = RelatedTableMigration.runCopy(source, writer, more, retry, () -> false, m -> {});
                if (result.rows() != 1 || result.tables() != 0 || result.keys() != 2) throw new AssertionError(result);
            }
            expectSqlError(() -> destination.execute("INSERT INTO " + extras + " VALUES(32,7,99)"), "foreign key");
            var again = RelatedTableMigration.reviewCopy(source, target, to, more, true, strict);
            if (!again.missingKeys().isEmpty()) throw new AssertionError("Se repetirían las restricciones: " + again);
            try (var writer = target.openAuxiliary(false)) {
                var result = RelatedTableMigration.runCopy(source, writer, more, again, () -> false, m -> {});
                if (result.rows() != 0 || result.tables() != 0) throw new AssertionError(result);
            }

            String provisional = mysql ? "batch_new" : "BATCH_NEW";
            origin.execute("CREATE TABLE " + provisional + "(id INT PRIMARY KEY)" + engine);
            origin.execute("INSERT INTO " + provisional + " VALUES(91)");
            origin.execute("INSERT INTO " + parent + " VALUES(7,3,'valid'),(7,4,'invalid')");
            destination.execute("ALTER TABLE " + parent + " ADD CONSTRAINT batch_valid CHECK(label <> 'invalid')");
            var invalid = java.util.List.of(seed, new SchemaItem(SchemaItem.Kind.TABLE, seed.catalog(), seed.schema(), provisional, ""));
            var mustFail = RelatedTableMigration.reviewCopy(source, target, to, invalid, true, strict);
            try (var writer = target.openAuxiliary(false)) {
                expectSqlError(() -> RelatedTableMigration.runCopy(source, writer, invalid, mustFail, () -> false, m -> {}),
                        "batch_valid");
            }
            if (!"2".equals(scalar(destination, "SELECT count(*) FROM " + parent))
                    || TableCopyService.tableExists(target, to, provisional))
                throw new AssertionError("La copia fallida dejó tablas o filas nuevas");

            String lateParent = mysql ? "batch_late_parent" : "BATCH_LATE_PARENT";
            String priorChild = mysql ? "batch_prior_child" : "BATCH_PRIOR_CHILD";
            String priorDdl = "CREATE TABLE " + priorChild + "(id INT PRIMARY KEY, parent_id INT";
            origin.execute("CREATE TABLE " + lateParent + "(id INT PRIMARY KEY)" + engine);
            origin.execute(priorDdl + ", FOREIGN KEY (parent_id) REFERENCES " + lateParent + "(id))" + engine);
            origin.execute("INSERT INTO " + lateParent + " VALUES(4)");
            origin.execute("INSERT INTO " + priorChild + " VALUES(5,4)");
            destination.execute(priorDdl + ")" + engine);
            destination.execute("INSERT INTO " + priorChild + " VALUES(5,4)");
            var dependencies = java.util.List.of(new SchemaItem(SchemaItem.Kind.TABLE, seed.catalog(), seed.schema(), priorChild, ""));
            var lateParentPlan = RelatedTableMigration.reviewCopy(source, target, to, dependencies, true, strict);
            try (var writer = target.openAuxiliary(false)) {
                var result = RelatedTableMigration.runCopy(source, writer, dependencies, lateParentPlan, () -> false, m -> {});
                if (result.rows() != 1 || result.tables() != 1 || result.keys() != 1) throw new AssertionError(result);
            }
            expectSqlError(() -> destination.execute("INSERT INTO " + priorChild + " VALUES(6,99)"), "foreign key");
        }
        System.out.println("TableCopyStagingTest: OK (selección múltiple, padre existente, clave compuesta y copia repetida)");
    }

    private static void verifyMariaDb(int port, Path expectedDirectory, boolean batchOnly) throws Exception {
        if (port <= 1024 || port == 3306) throw new IllegalArgumentException("Usa el puerto aislado de pruebas");
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String from = "adisdb_from_" + suffix, to = "adisdb_to_" + suffix;
        try (JdbcSession admin = JdbcSession.open(mariaDb(port, ""), new char[0]);
             var sql = admin.connection().createStatement()) {
            try (var rows = sql.executeQuery("SELECT @@datadir, VERSION()")) {
                if (!rows.next() || !Path.of(rows.getString(1)).toRealPath().equals(expectedDirectory)) {
                    throw new IllegalStateException("El servidor no pertenece a la instancia aislada.");
                }
                System.out.println("MariaDB aislada " + rows.getString(2));
            }
            sql.execute("CREATE DATABASE " + from);
            try {
                sql.execute("CREATE DATABASE " + to);
                try (JdbcSession source = JdbcSession.open(mariaDb(port, from), new char[0]);
                     JdbcSession target = JdbcSession.open(mariaDb(port, to), new char[0]);
                     var original = source.connection().createStatement();
                     var copied = target.connection().createStatement()) {
                    verifyBatchCopy(source, target, from, to);
                    if (batchOnly) return;
                    original.execute("CREATE TABLE notes(id INT PRIMARY KEY,label VARCHAR(40) NOT NULL, UNIQUE KEY ux_label(label(3))) ENGINE=InnoDB");
                    original.execute("INSERT INTO notes VALUES (1,'abc-first')");
                    TableCopyService.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "notes", ""),
                            target, to, "notes", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO notes VALUES(2,'abc-second')"), "Duplicate");
                    copied.execute("INSERT INTO notes VALUES(2,'xyz')");
                    original.execute("CREATE TABLE limits(id INT PRIMARY KEY, qty INT CHECK(qty>=0))");
                    TableCopyService.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "limits", ""),
                            target, to, "limits", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO limits VALUES(1,-1)"), "CONSTRAINT");
                    original.execute("CREATE TABLE child(id INT PRIMARY KEY, note INT, "
                            + "CONSTRAINT fk_child_note FOREIGN KEY(note) REFERENCES notes(id) ON DELETE CASCADE) ENGINE=InnoDB");
                    original.execute("INSERT INTO child VALUES (1,1)");
                    TableCopyService.copyTable(source, new SchemaItem(SchemaItem.Kind.TABLE, from, null, "child", ""),
                            target, to, "child", true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
                    expectSqlError(() -> copied.execute("INSERT INTO child VALUES(2,9)"), "foreign key");

                    original.execute("CREATE PROCEDURE count_notes() SELECT COUNT(*) FROM `" + from + "`.`notes`");
                    var routine = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_notes", "");
                    var definition = com.nexodb.db.StoredObjectService.read(source, routine);
                    String draft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            routine.kind(), definition.sql(), from, to, routine.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(draft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_notes()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("La rutina consultó la base de origen");
                    }
                    original.execute("CREATE PROCEDURE count_dynamic() BEGIN PREPARE s FROM 'SELECT COUNT(*) FROM "
                            + from + ".notes'; EXECUTE s; DEALLOCATE PREPARE s; END");
                    var dynamic = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_dynamic", "");
                    var dynamicDefinition = com.nexodb.db.StoredObjectService.read(source, dynamic);
                    String dynamicDraft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            dynamic.kind(), dynamicDefinition.sql(), from, to, dynamic.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(dynamicDraft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_dynamic()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("El SQL dinámico consultó la base de origen");
                    }
                    original.execute("CREATE PROCEDURE count_immediate() BEGIN EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM "
                            + from + ".notes'; END");
                    var immediate = new SchemaItem(SchemaItem.Kind.PROCEDURE, from, null, "count_immediate", "");
                    var immediateDefinition = com.nexodb.db.StoredObjectService.read(source, immediate);
                    String immediateDraft = com.nexodb.db.RoutineTransfer.draft(DatabaseType.MARIADB, DatabaseType.MARIADB,
                            immediate.kind(), immediateDefinition.sql(), from, to, immediate.name());
                    for (String statement : com.nexodb.util.SqlText.executionStatements(immediateDraft, DatabaseType.MARIADB)) {
                        copied.execute(statement);
                    }
                    try (var rows = copied.executeQuery("CALL count_immediate()")) {
                        if (!rows.next() || rows.getInt(1) != 2) throw new AssertionError("EXECUTE IMMEDIATE consultó el origen");
                    }
                    original.execute("CREATE TABLE migration_parent(a INT, b INT, PRIMARY KEY(a,b)) ENGINE=InnoDB");
                    original.execute("CREATE TABLE migration_child(id INT PRIMARY KEY, a INT, b INT,"
                            + " FOREIGN KEY(a,b) REFERENCES migration_parent(a,b) ON DELETE CASCADE) ENGINE=InnoDB");
                    original.execute("INSERT INTO migration_parent VALUES(3,7)");
                    original.execute("INSERT INTO migration_child VALUES(42,3,7)");
                    try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = target.openAuxiliary(false)) {
                        RelatedTableMigration.startSourceSnapshot(reader);
                        var seed = new SchemaItem(SchemaItem.Kind.TABLE, from, null, "migration_child", "");
                        var plan = RelatedTablePlan.read(reader, seed, false);
                        var report = RelatedTableMigration.run(reader, writer, to, plan, () -> false, message -> {});
                        if (report.tables() != 2 || report.rows() != 2 || report.keys() != 1) throw new AssertionError(report);
                    }
                    expectSqlError(() -> copied.execute("INSERT INTO migration_child VALUES(43,7,3)"), "foreign key");
                    try (var rows = copied.executeQuery("SELECT a,b FROM migration_child WHERE id=42")) {
                        if (!rows.next() || rows.getInt(1) != 3 || rows.getInt(2) != 7) throw new AssertionError("Faltan datos migrados.");
                    }
                    verifyTemporalCopy(source, target, from, to);
                } finally {
                    sql.execute("DROP DATABASE " + to);
                }
            } finally {
                sql.execute("DROP DATABASE " + from);
            }
        }
        System.out.println("TableCopyStagingTest: OK (MariaDB → MariaDB: prefijo único, relación y dependencia de rutina)");
    }

    private static ConnectionProfile mariaDb(int port, String database) {
        return new ConnectionProfile("lab-" + database, "MariaDB de prueba", DatabaseType.MARIADB, "127.0.0.1",
                port, database, "root", DatabaseType.MARIADB.buildUrl("127.0.0.1", port, database),
                "org.mariadb.jdbc.Driver", Path.of("build/drivers/mariadb-java-client-4.0.0.jar").toAbsolutePath().toString(), false);
    }

    private static void verifyMysql(int port, Path expectedDirectory) throws Exception {
        if (port <= 1024 || port == 3306) throw new IllegalArgumentException("Usa el puerto aislado de pruebas");
        String password = System.getenv("ADISDB_QA_MYSQL_PASSWORD");
        if (password == null || password.isBlank()) throw new IllegalArgumentException("Falta la contraseña del laboratorio temporal.");
        try (JdbcSession admin = JdbcSession.open(mysql(port, ""), password.toCharArray());
             var sql = admin.connection().createStatement()) {
            if (!Path.of(scalar(sql, "SELECT @@datadir")).toRealPath().equals(expectedDirectory)
                    || scalar(sql, "SELECT VERSION()").contains("MariaDB")) {
                throw new IllegalStateException("Se requiere una instancia aislada de MySQL Community.");
            }
            System.out.println("MySQL aislado " + scalar(sql, "SELECT VERSION()"));
            sql.execute("CREATE DATABASE adisdb_from");
            sql.execute("CREATE DATABASE adisdb_to");
            try (JdbcSession source = JdbcSession.open(mysql(port, "adisdb_from"), password.toCharArray());
                 JdbcSession target = JdbcSession.open(mysql(port, "adisdb_to"), password.toCharArray())) {
                verifyTemporalCopy(source, target, "adisdb_from", "adisdb_to");
                verifyBatchCopy(source, target, "adisdb_from", "adisdb_to");
            } finally {
                sql.execute("DROP DATABASE adisdb_to");
                sql.execute("DROP DATABASE adisdb_from");
            }
        }
    }

    private static ConnectionProfile mysql(int port, String database) {
        String url = DatabaseType.MYSQL.buildUrl("127.0.0.1", port, database) + "?sslMode=REQUIRED";
        return new ConnectionProfile("mysql-lab-" + database, "MySQL de prueba", DatabaseType.MYSQL, "127.0.0.1",
                port, database, "adisdb_fixture", url, "com.mysql.cj.jdbc.Driver",
                Path.of("build/drivers/mysql-connector-j-26.10.0.jar").toAbsolutePath().toString(), false);
    }

    private static void verifyTemporalCopy(JdbcSession source, JdbcSession target, String from, String to) throws Exception {
        try (var original = source.connection().createStatement(); var copied = target.connection().createStatement()) {
            original.execute("SET SESSION time_zone='+05:00'");
            copied.execute("SET SESSION time_zone='+05:00'");
            original.execute("CREATE TABLE audit_times (id INT PRIMARY KEY, label VARCHAR(10),"
                    + " created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),"
                    + " updated_at DATETIME(6) NOT NULL DEFAULT '2200-01-02 10:00:00.123456' ON UPDATE CURRENT_TIMESTAMP(6),"
                    + " reviewed_at TIMESTAMP(6) NULL DEFAULT NULL)");
            original.execute("INSERT INTO audit_times (id,label) VALUES(1,'original')");
            original.execute("INSERT INTO audit_times (id,label,reviewed_at) VALUES(2,'original','2025-09-18 04:03:02.654321')");
            var item = new SchemaItem(SchemaItem.Kind.TABLE, from, null, "audit_times", "");
            // The desktop passes the same session when both databases belong to the selected connection.
            var report = TableCopyService.copyTable(source, item, source, to, "audit_times", true, true,
                    false, true, TransferCompatibilityPolicy.Mode.STRICT);
            if (report.inserted() != 2 || !report.warnings().isEmpty()) throw new AssertionError(report);
            String ddl = com.nexodb.db.MysqlTableDesign.ddl(target.connection(), to, "audit_times")
                    .toLowerCase(java.util.Locale.ROOT);
            if (!ddl.contains("`updated_at` datetime(6) not null default '2200-01-02 10:00:00.123456' on update current_timestamp(6)")
                    || !ddl.contains("`reviewed_at` timestamp(6) null default null")) throw new AssertionError(ddl);
            try (var rows = copied.executeQuery("SELECT CAST(updated_at AS CHAR), reviewed_at FROM audit_times WHERE id=1")) {
                if (!rows.next() || !"2200-01-02 10:00:00.123456".equals(rows.getString(1)) || rows.getString(2) != null) {
                    throw new AssertionError("Se perdió la fecha, la precisión o el valor NULL.");
                }
            }
            String instant = "SELECT UNIX_TIMESTAMP(reviewed_at) FROM audit_times WHERE id=2";
            if (!scalar(original, instant).equals(scalar(copied, instant))) {
                throw new AssertionError("La sesión auxiliar cambió el instante de TIMESTAMP.");
            }
            copied.execute("UPDATE audit_times SET label='edited' WHERE id=1");
            try (var rows = copied.executeQuery("SELECT updated_at > '2000-01-01' AND updated_at < '2200-01-02' FROM audit_times WHERE id=1")) {
                if (!rows.next() || !rows.getBoolean(1)) throw new AssertionError("Se perdió ON UPDATE CURRENT_TIMESTAMP.");
            }

            original.execute("SET SESSION sql_mode='STRICT_TRANS_TABLES'");
            original.execute("CREATE TABLE legacy_times(id INT PRIMARY KEY,"
                    + " updated_at DATETIME NOT NULL DEFAULT '0000-00-00 00:00:00')");
            original.execute("INSERT INTO legacy_times(id) VALUES(1)");
            copied.execute("SET SESSION sql_mode='TRADITIONAL'");
            String mode = scalar(copied, "SELECT @@SESSION.sql_mode");
            expectSqlError(() -> copied.execute("CREATE TABLE legacy_baseline("
                    + " updated_at DATETIME NOT NULL DEFAULT '0000-00-00 00:00:00')"), "updated_at");
            var legacy = new SchemaItem(SchemaItem.Kind.TABLE, from, null, "legacy_times", "");
            var preserved = TableCopyService.copyTable(source, legacy, target, to, "legacy_times", true, true,
                    false, true, TransferCompatibilityPolicy.Mode.STRICT);
            if (preserved.inserted() != 1 || preserved.warnings().isEmpty()
                    || !mode.equals(scalar(copied, "SELECT @@SESSION.sql_mode"))
                    || !"0000-00-00 00:00:00".equals(scalar(copied, "SELECT CAST(updated_at AS CHAR) FROM legacy_times"))) {
                throw new AssertionError("Se perdió la fecha cero o se modificó el modo SQL de la sesión de destino.");
            }
            if (!com.nexodb.db.MysqlTableDesign.ddl(target.connection(), to, "legacy_times")
                    .contains("DEFAULT '0000-00-00 00:00:00'")) throw new AssertionError("Se perdió el DEFAULT de fecha cero.");
            expectSqlError(() -> copied.execute("INSERT INTO legacy_times VALUES(2,'0000-00-00 00:00:00')"), "updated_at");
        }
        System.out.println("TableCopyStagingTest: OK (DATETIME(6), ON UPDATE, NULL, fecha cero y modo SQL aislado)");
    }

    private static String scalar(java.sql.Statement statement, String query) throws Exception {
        try (var rows = statement.executeQuery(query)) {
            if (!rows.next()) throw new AssertionError(query);
            return rows.getString(1);
        }
    }

    private static void expectSqlError(ThrowingSql action, String message) throws Exception {
        try {
            action.run();
            throw new AssertionError("Se esperaba un error SQL: " + message);
        } catch (java.sql.SQLException expected) {
            if (!expected.getMessage().toLowerCase(java.util.Locale.ROOT).contains(message.toLowerCase(java.util.Locale.ROOT))) throw expected;
        }
    }

    private interface ThrowingSql { void run() throws Exception; }

    private static void verifyCrossEngine(JdbcSession source, SchemaItem table, Path driver) throws Exception {
        Path file = java.nio.file.Files.createTempFile("adisdb-index-copy-", ".sqlite");
        var profile = new ConnectionProfile("stage-sqlite", "stage-sqlite", DatabaseType.SQLITE,
                "", 0, file.toString(), "", "jdbc:sqlite:" + file, "org.sqlite.JDBC", driver.toString(), false);
        try (JdbcSession target = JdbcSession.open(profile, new char[0])) {
            TableCopyService.copyTable(source, table, target, "main", "items", true, true, false, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            try (Statement sql = target.connection().createStatement()) {
                expectSqlError(() -> sql.execute("INSERT INTO items VALUES(88,'negativo',-1)"), "CHECK");
                try {
                    sql.executeUpdate("INSERT INTO items VALUES (99, 'nuevo', 5)");
                    throw new AssertionError("SQLite aceptó un valor duplicado tras la copia");
                } catch (java.sql.SQLException expected) {
                    if (!expected.getMessage().contains("UNIQUE constraint failed")) throw expected;
                }
            }
            System.out.println("TableCopyStagingTest: OK (H2 → SQLite, unicidad conservada)");
        } finally {
            java.nio.file.Files.delete(file);
        }
    }

    private static ConnectionProfile profile(String id) {
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "mem:" + id + ";DB_CLOSE_DELAY=-1", "sa",
                "jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1", "org.h2.Driver", Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
    }

    private static Path sqliteDriver() {
        return Path.of(System.getProperty("adisdb.sqlite.driver", "build/sqlite-test.jar")).toAbsolutePath();
    }
}
