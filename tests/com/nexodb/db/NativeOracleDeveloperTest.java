package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class NativeOracleDeveloperTest {
    private static final String OWNER = "ADISDB_CHECKPOINT_OWNER";
    private static final String READER = "ADISDB_CHECKPOINT_WRITER";
    private static final String PDB = "FREEPDB1";
    private static final String DIRECTORY = "ADISDB_DP_QA";
    private static final String TABLE = "ADISDB_DP_ROWS";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String marker = args[1];
        require(port > 1024 && port != 1521 && marker.matches("[0-9a-f]{32}"), "Expected a disposable fixture");
        var driver = Path.of(args[2]).toRealPath().toString();
        var failures = new ArrayList<Throwable>();
        try (var owner = open(port, PDB, OWNER, "ADISDB_CHECKPOINT_OWNER_PASSWORD", driver);
             var reader = open(port, PDB, READER, "ADISDB_CHECKPOINT_WRITER_PASSWORD", driver)) {
            Connection connection = owner.connection();
            require(connection.getMetaData().getDatabaseProductVersion().contains("23.26.4")
                    && PDB.equals(OracleContainer.context(connection).container())
                    && marker.equals(scalar(connection, "SELECT TOKEN FROM CHECKPOINT_FIXTURE_MARKER")),
                    "Unexpected Oracle fixture");
            setup(connection);
            check(failures, () -> verifyPlan(reader, owner));
            check(failures, () -> verifyDataPump(owner, reader));
            check(failures, () -> verifyDebug(owner));
        }
        check(failures, () -> {
            try (var root = open(port, "FREE", "sys as sysdba", "ORACLE_PASSWORD", driver)) {
                verifyPdb(root);
            }
        });
        if (!failures.isEmpty()) {
            var summary = new AssertionError("One or more Oracle Developer checks did not pass");
            failures.forEach(summary::addSuppressed);
            throw summary;
        }
        System.out.println("NativeOracleDeveloperTest: OK (PDB identity and open modes, native plans with restricted user, Data Pump export/remap/import and integrity)");
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }

    private static void check(List<Throwable> failures, Check check) {
        try { check.run(); }
        catch (Exception | AssertionError failure) {
            failures.add(failure);
            failure.printStackTrace();
        }
    }

    private static void setup(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE ADISDB_DP_ROWS (
                      ID NUMBER(12) PRIMARY KEY, PARENT_ID NUMBER(12), TITLE VARCHAR2(80) NOT NULL,
                      CONSTRAINT ADISDB_DP_TREE FOREIGN KEY(PARENT_ID) REFERENCES ADISDB_DP_ROWS(ID),
                      CONSTRAINT ADISDB_DP_VALID CHECK (ID > 0)
                    )
                    """);
            sql.execute("INSERT INTO ADISDB_DP_ROWS VALUES (1, NULL, 'Raíz á')");
            sql.execute("INSERT INTO ADISDB_DP_ROWS VALUES (2, 1, 'Detalle ñ')");
            sql.execute("GRANT SELECT ON ADISDB_DP_ROWS TO " + READER);
            sql.execute("CREATE TABLE ADISDB_PLAN_SIDE_EFFECTS (N NUMBER)");
            sql.execute("""
                    CREATE FUNCTION ADISDB_PLAN_EFFECT RETURN NUMBER IS
                      PRAGMA AUTONOMOUS_TRANSACTION;
                    BEGIN
                      INSERT INTO ADISDB_PLAN_SIDE_EFFECTS VALUES (1);
                      COMMIT;
                      RETURN 1;
                    END;
                    """);
            sql.execute("GRANT EXECUTE ON ADISDB_PLAN_EFFECT TO " + READER);
        }
    }

    private static void verifyPlan(JdbcSession reader, JdbcSession owner) throws Exception {
        var inventory = OracleContainer.inspect(reader);
        require(PDB.equals(inventory.context().container()) && !inventory.context().root()
                && inventory.databases().size() == 1, inventory);
        var plan = QueryPlan.capture(reader,
                "SELECT " + OWNER + ".ADISDB_PLAN_EFFECT() FROM ADISDB_DP_ROWS WHERE ID = 2;",
                false, new QueryPlan.Control(), OWNER);
        require(plan.raw().contains("Plan hash value") && hasEstimatedOperator(plan.root()), plan.raw());
        require("0".equals(scalar(owner.connection(), "SELECT COUNT(*) FROM ADISDB_PLAN_SIDE_EFFECTS")),
                "The estimated plan executed the SELECT");
        require(READER.equals(OracleContainer.context(reader.connection()).schema()), "Plan changed the editor schema");
        try {
            QueryPlan.capture(reader, "SELECT * FROM " + OWNER + ".ADISDB_PLAN_SIDE_EFFECTS",
                    false, new QueryPlan.Control());
            throw new AssertionError("Reader planned an object without SELECT permission");
        } catch (SQLException expected) {
            require(expected.getErrorCode() == 942 || expected.getErrorCode() == 1031, expected);
        }
        System.out.println("Oracle estimated plan: OK (native operators, rollback, effective schema and SELECT grant)");
    }

    private static boolean hasEstimatedOperator(QueryPlan.Node node) {
        return node.attributes().containsKey(PlanDiagnostics.ESTIMATED)
                || node.children().stream().anyMatch(NativeOracleDeveloperTest::hasEstimatedOperator);
    }

    private static void verifyDataPump(JdbcSession owner, JdbcSession reader) throws Exception {
        var source = OracleDataPump.inspect(owner);
        require("/tmp/adisdb-datapump-qa".equals(directory(source).path()), source);
        var exported = OracleDataPump.start(owner, OracleDataPump.review(source, directory(source),
                OracleDataPump.Operation.EXPORT, OWNER, TABLE, "qa_pump.dmp"));
        await(owner, exported);
        var destination = OracleDataPump.inspect(reader);
        var approval = OracleDataPump.review(destination, directory(destination),
                OracleDataPump.Operation.IMPORT, OWNER, TABLE, "qa_pump.dmp");
        try {
            OracleDataPump.start(owner, approval);
            throw new AssertionError("A different Oracle destination accepted the approval");
        } catch (SQLException expected) {
            require(expected.getMessage().contains("destino"), expected);
        }
        await(reader, OracleDataPump.start(reader, approval));
        Connection connection = reader.connection();
        require("Detalle ñ".equals(scalar(connection, "SELECT TITLE FROM ADISDB_DP_ROWS WHERE ID = 2 AND PARENT_ID = 1")),
                "Data Pump did not preserve Unicode or the parent key");
        require("2".equals(scalar(connection, "SELECT COUNT(*) FROM ADISDB_DP_ROWS")), "Unexpected row count");
        require("1".equals(scalar(connection, "SELECT COUNT(*) FROM USER_CONSTRAINTS WHERE TABLE_NAME = 'ADISDB_DP_ROWS' AND CONSTRAINT_TYPE = 'R' AND STATUS = 'ENABLED'")),
                "Data Pump did not preserve the foreign key");
        try {
            OracleDataPump.start(reader, approval);
            throw new AssertionError("Data Pump accepted a second import into an existing table");
        } catch (SQLException expected) { require(expected.getMessage().contains("ya existe"), expected); }
        System.out.println("Oracle Data Pump: OK (limited user, successful export and remapped import, Unicode, rows, FK and rejected repeat)");
    }

    private static OracleDataPump.Directory directory(OracleDataPump.Environment environment) {
        return environment.directories().stream().filter(value -> DIRECTORY.equals(value.name())).findFirst().orElseThrow();
    }

    private static void verifyDebug(JdbcSession owner) throws Exception {
        try (var sql = owner.connection().createStatement()) {
            sql.execute("""
                    CREATE PROCEDURE ADISDB_STEP_QA AS
                      n NUMBER := 11;
                    BEGIN
                      n := n + 2;
                      INSERT INTO ADISDB_PLAN_SIDE_EFFECTS VALUES (n);
                      n := n + 3;
                    END;
                    """);
            sql.execute("ALTER PROCEDURE ADISDB_STEP_QA COMPILE DEBUG");
        }
        var review = OraclePlsqlDebug.review(owner, "ADISDB_STEP_QA");
        boolean variableObserved = false;
        try (var debug = OraclePlsqlDebug.start(owner, review)) {
            for (int index = 0; index < 12 && !debug.position().finished(); index++) {
                var position = debug.move(OraclePlsqlDebug.Move.STEP_INTO);
                System.out.println("Oracle Probe position: " + position);
                if (position.unit().equals("ADISDB_STEP_QA") && position.line() == 5) {
                    require("13".equals(debug.readValue("N").value()), position);
                    variableObserved = true;
                }
            }
            require(variableObserved, "The debugger did not pause at line five with the updated variable");
        }
        require("0".equals(scalar(owner.connection(), "SELECT COUNT(*) FROM ADISDB_PLAN_SIDE_EFFECTS")),
                "The debugging session committed test changes");
        System.out.println("Oracle PL/SQL debugging: OK (native stepping, local variable and rollback)");
    }

    private static void await(JdbcSession session, OracleDataPump.Job job) throws Exception {
        long minutes = Long.getLong("adisdb.qa.datapump.minutes", 6);
        long until = System.nanoTime() + Duration.ofMinutes(minutes).toNanos();
        OracleDataPump.Status last;
        do {
            last = OracleDataPump.status(session, job);
            if (last.terminal()) {
                require(last.successful(), last);
                return;
            }
            TimeUnit.MILLISECONDS.sleep(750);
        } while (System.nanoTime() < until);
        throw new AssertionError(last);
    }

    private static void verifyPdb(JdbcSession root) throws Exception {
        var inventory = OracleContainer.inspect(root);
        require(inventory.context().root(), inventory);
        var seed = inventory.databases().stream().filter(pdb -> pdb.id() == 2).findFirst().orElseThrow();
        require(!OracleContainer.Action.CLOSE.accepts(seed), "The seed was offered as a target");
        var pdb = inventory.databases().stream().filter(item -> PDB.equals(item.name())).findFirst().orElseThrow();
        var review = OracleContainer.review(inventory, pdb, OracleContainer.Action.CLOSE);
        require("MOUNTED".equals(OracleContainer.apply(root, review).openMode()), "PDB did not close");
        try {
            OracleContainer.apply(root, review);
            throw new AssertionError("Oracle accepted the stale open mode from the first approval");
        } catch (SQLException expected) { require(expected.getMessage().contains("estado"), expected); }
        for (var action : List.of(OracleContainer.Action.OPEN_READ_ONLY, OracleContainer.Action.CLOSE,
                OracleContainer.Action.OPEN_READ_WRITE)) {
            var fresh = OracleContainer.inspect(root);
            var selected = fresh.databases().stream().filter(item -> PDB.equals(item.name())).findFirst().orElseThrow();
            OracleContainer.apply(root, OracleContainer.review(fresh, selected, action));
        }
        require(OracleContainer.context(root.connection()).root(), "PDB operations changed the editor container");
        System.out.println("Oracle PDB administration: OK (seed protected, open/read-only/read-write, close and stale approval)");
    }

    static JdbcSession open(int port, String service, String user, String variable, String driver) throws Exception {
        var url = "jdbc:oracle:thin:@//127.0.0.1:" + port + "/" + service;
        var profile = new ConnectionProfile(user + "@" + service, service, DatabaseType.ORACLE, "127.0.0.1",
                port, service, user, url, DatabaseType.ORACLE.driverClass(), driver, false);
        return JdbcSession.open(profile, System.getenv(variable).toCharArray());
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        return StoredObjectService.scalar(connection, sql);
    }

    private static void require(boolean pass, Object detail) {
        if (!pass) throw new AssertionError(detail);
    }
}
