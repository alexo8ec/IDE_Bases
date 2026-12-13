package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import com.nexodb.tools.AdisDbCli;
import com.nexodb.util.AuditLog;
import com.nexodb.util.Json;
import com.nexodb.util.SqlFiles;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercises the scheduled migration with separate users in a marked, disposable Oracle PDB. */
public final class NativeOracleScheduledGrantsTest {
    private static final String OWNER = "ADISDB_ORA_ORIGIN";
    private static final String READER = "ADISDB_ORA_READER";
    private static final String TARGET = "ADISDB_ORA_TARGET";
    private static final String WRITER = "ADISDB_ORA_WRITER";
    private static final String CREATOR = "ADISDB_ORA_CREATOR";
    private static final String NO_QUOTA = "ADISDB_ORA_NO_QUOTA";
    private static final String CROSS_ADMIN = "ADISDB_ORA_CROSS_ADMIN";
    private static final String CHILD = "\"Child Detail\"";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        require(port > 1024 && port <= 65535 && port != 1521 && args[1].matches("[0-9a-f]{32}"), "Expected a disposable Oracle PDB");
        var fixture = new Fixture(port, Path.of(args[2]).toRealPath().toString(), Path.of(args[3]).toRealPath());
        try (var origin = fixture.open(OWNER); var target = fixture.open(TARGET)) {
            Connection from = origin.connection(), to = target.connection();
            require(from.getMetaData().getDatabaseProductVersion().contains("23.26.4"), "Unexpected Oracle version");
            for (Connection owner : List.of(from, to)) {
                equal("FREEPDB1", scalar(owner, "SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM dual"));
                equal(args[1], scalar(owner, "SELECT token FROM ADISDB_FIXTURE_MARKER"));
            }
            System.out.println(from.getMetaData().getDatabaseProductVersion().replace('\n', ' ')
                    + " JDBC " + from.getMetaData().getDriverVersion());
            if ("keys".equals(args[4])) {
                verifyUniqueRelationships(fixture, from);
                return;
            }
            if ("cross-probe".equals(args[4])) {
                verifyCrossSchemaControl(fixture, from, to);
                return;
            }
            if ("cross".equals(args[4])) {
                verifyCrossSchemaCreate(fixture, from, to);
                return;
            }
            if ("cross-interactive".equals(args[4])) {
                verifyInteractiveCopy(fixture, from, to);
                verifyInteractiveExisting(fixture, from, to);
                verifyInteractiveMixed(fixture, from, to);
                return;
            }
            prepare(from, to);
            if ("scheduler".equals(args[4])) {
                seed(from, 2);
                seed(to, 1);
                seed(to, 2);
            } else {
                require("all".equals(args[4]), "Unknown Oracle fixture scenario");
                verifyCheckpoints(fixture, to);
                verifyColumnInsert(fixture, from, to);
                verifyCreate(fixture, from);
            }
            verifyPersistedTask(fixture, from, to);
            if ("all".equals(args[4])) verifyUniqueRelationships(fixture, from);
        }
    }

    private static void verifyInteractiveCopy(Fixture fixture, Connection from, Connection to) throws Exception {
        execute(from, "CREATE TABLE COPY_PLAIN(PAYLOAD NUMBER(10))", "INSERT INTO COPY_PLAIN VALUES (5)",
                "GRANT READ ON COPY_PLAIN TO ADISDB_ORA_READ_ROLE");
        var seed = copySeed("COPY_PLAIN");
        try (var admin = fixture.open(CROSS_ADMIN); var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
            schemaGrant(admin.connection(), "CREATE ANY TABLE", true);
            try {
                var reviewed = RelatedTableMigration.reviewCopy(reader, writer, TARGET, seed, true,
                        TransferCompatibilityPolicy.Mode.STRICT);
                RelatedTableMigration.startSourceSnapshot(reader);
                RelatedTableMigration.runCopy(reader, writer, seed, reviewed, () -> false, message -> {});
                throw new AssertionError("Interactive create accepted missing INSERT and DROP");
            } catch (SQLException rejected) {
                String tables = scalar(to, "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME='COPY_PLAIN'");
                System.out.println("ORACLE_INTERACTIVE_PREFLIGHT: state=" + rejected.getSQLState() + " objects=" + tables);
                equal("0", tables);
                equal("42501", rejected.getSQLState());
                require(rejected.getMessage().contains("INSERT ANY TABLE"), rejected.getMessage());
            }
            expectCopyDenied("DROP ANY TABLE", () -> reviewInteractive(fixture, seed, false));
            schemaGrant(admin.connection(), "DROP ANY TABLE", true);
            var scope = reviewInteractive(fixture, seed, false);
            schemaGrant(admin.connection(), "DROP ANY TABLE", false);
            expectCopyDenied("DROP ANY TABLE", () -> applyInteractive(fixture, seed, scope));
            equal("0", scalar(to, "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME='COPY_PLAIN'"));
            schemaGrant(admin.connection(), "DROP ANY TABLE", true);
            var preparations = new AtomicInteger();
            try (var snapshot = fixture.open(READER); var destination = fixture.open(WRITER)) {
                RelatedTableMigration.startSourceSnapshot(snapshot);
                expectCopyDenied("DROP ANY TABLE", () -> RelatedTableMigration.runCopy(snapshot, destination, seed, scope, () -> {
                    if (preparations.getAndIncrement() == 0) {
                        try { schemaGrant(admin.connection(), "DROP ANY TABLE", false); }
                        catch (SQLException failure) { throw new AssertionError(failure); }
                    }
                    return false;
                }, message -> { throw new AssertionError("Copy started after late revoke: " + message); }));
            }
            require(preparations.get() > 0, "Expected revocation during migration preparation");
            equal("0", scalar(to, "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME='COPY_PLAIN'"));
            schemaGrant(admin.connection(), "DROP ANY TABLE", true);
            var result = applyInteractive(fixture, seed, scope);
            equal(1, result.tables());
            equal(0L, result.rows());
            equal(0, count(to, "COPY_PLAIN"));
            schemaGrant(admin.connection(), "CREATE ANY TABLE", false);
            schemaGrant(admin.connection(), "DROP ANY TABLE", false);
            System.out.println("ORACLE_INTERACTIVE_STRUCTURE: late revoke blocked, no INSERT, ALTER or INDEX grant required");
        }
    }

    private static void verifyInteractiveExisting(Fixture fixture, Connection from, Connection to) throws Exception {
        execute(from, "CREATE TABLE COPY_PARENT(ID NUMBER(10) PRIMARY KEY)", "INSERT INTO COPY_PARENT VALUES (1)",
                "INSERT INTO COPY_PARENT VALUES (2)",
                "CREATE TABLE COPY_CHILD(ID NUMBER(10) PRIMARY KEY, PARENT_ID NUMBER(10) REFERENCES COPY_PARENT(ID))",
                "INSERT INTO COPY_CHILD VALUES (10, 1)", "INSERT INTO COPY_CHILD VALUES (20, 2)",
                "GRANT READ ON COPY_PARENT TO ADISDB_ORA_READ_ROLE", "GRANT READ ON COPY_CHILD TO ADISDB_ORA_READ_ROLE");
        execute(to, "CREATE TABLE COPY_PARENT(ID NUMBER(10) PRIMARY KEY)", "INSERT INTO COPY_PARENT VALUES (1)",
                "CREATE TABLE COPY_CHILD(ID NUMBER(10) PRIMARY KEY, PARENT_ID NUMBER(10))",
                "INSERT INTO COPY_CHILD VALUES (10, 1)",
                "GRANT READ ON COPY_PARENT TO " + WRITER, "GRANT READ ON COPY_CHILD TO " + WRITER);
        var seed = copySeed("COPY_CHILD");
        expectCopyDenied("ALTER", () -> reviewInteractive(fixture, seed, false));
        execute(to, "GRANT ALTER ON COPY_CHILD TO " + WRITER);
        var structure = reviewInteractive(fixture, seed, false);
        equal(1, structure.missingKeys().size());
        equal(0L, applyInteractive(fixture, seed, structure).rows());
        execute(to, "REVOKE ALTER ON COPY_CHILD FROM " + WRITER);
        equal(0, reviewInteractive(fixture, seed, false).missingKeys().size());
        execute(to, "GRANT INSERT(ID) ON COPY_PARENT TO " + WRITER,
                "GRANT INSERT(ID, PARENT_ID) ON COPY_CHILD TO " + WRITER);
        var reviewed = reviewInteractive(fixture, seed, true);
        execute(to, "REVOKE INSERT ON COPY_CHILD FROM " + WRITER, "GRANT INSERT(ID) ON COPY_CHILD TO " + WRITER);
        expectCopyDenied("PARENT_ID", () -> applyInteractive(fixture, seed, reviewed));
        equal(1, count(to, "COPY_PARENT"));
        equal(1, count(to, "COPY_CHILD"));
        execute(to, "GRANT INSERT(PARENT_ID) ON COPY_CHILD TO " + WRITER);
        equal(2L, applyInteractive(fixture, seed, reviewed).rows());
        equal(0L, applyInteractive(fixture, seed, reviewed).rows());
        equal("2", scalar(to, "SELECT COUNT(*) FROM COPY_CHILD c JOIN COPY_PARENT p ON p.ID=c.PARENT_ID"));
        equal("1", scalar(to, """
                SELECT COUNT(*) FROM USER_CONSTRAINTS WHERE TABLE_NAME='COPY_CHILD'
                    AND CONSTRAINT_TYPE='R' AND STATUS='ENABLED' AND VALIDATED='VALIDATED'
                """));
        System.out.println("ORACLE_INTERACTIVE_EXISTING: object ALTER, column INSERT, no duplicate rows, validated foreign key");
    }

    private static List<SchemaItem> copySeed(String table) {
        return List.of(new RelatedTablePlan.Table(null, OWNER, table).item());
    }

    private static void verifyInteractiveMixed(Fixture fixture, Connection from, Connection to) throws Exception {
        execute(from, "CREATE TABLE MIXED_PARENT(ID NUMBER(10) PRIMARY KEY, CODE NUMBER(10) UNIQUE)",
                "INSERT INTO MIXED_PARENT VALUES(1, 71)", "INSERT INTO MIXED_PARENT VALUES(2, 72)",
                """
                CREATE TABLE MIXED_CHILD(ID NUMBER(10) PRIMARY KEY, PARENT_CODE NUMBER(10) REFERENCES MIXED_PARENT(CODE),
                    PAYLOAD NUMBER(10))
                """, "CREATE INDEX MIXED_PAYLOAD_IDX ON MIXED_CHILD(PAYLOAD)",
                "INSERT INTO MIXED_CHILD VALUES(10, 71, 4)", "INSERT INTO MIXED_CHILD VALUES(20, 72, 5)",
                "GRANT READ ON MIXED_PARENT TO ADISDB_ORA_READ_ROLE", "GRANT READ ON MIXED_CHILD TO ADISDB_ORA_READ_ROLE");
        execute(to, "CREATE TABLE MIXED_PARENT(ID NUMBER(10) PRIMARY KEY, CODE NUMBER(10) UNIQUE)",
                "INSERT INTO MIXED_PARENT VALUES(1, 71)", "GRANT READ ON MIXED_PARENT TO " + WRITER);
        var seed = copySeed("MIXED_CHILD");
        try (var admin = fixture.open(CROSS_ADMIN)) {
            var privileges = List.of("CREATE ANY TABLE", "INSERT ANY TABLE", "ALTER ANY TABLE", "CREATE ANY INDEX", "DROP ANY TABLE");
            for (String privilege : privileges) schemaGrant(admin.connection(), privilege, true);
            var scope = reviewInteractive(fixture, seed, true);
            equal(1, scope.newTables().size());
            equal(1, scope.existing().size());
            equal(1, scope.missingKeys().size());
            var result = applyInteractive(fixture, seed, scope);
            equal(1, result.tables());
            equal(3L, result.rows());
            for (String privilege : privileges) schemaGrant(admin.connection(), privilege, false);
        }
        equal("2", scalar(to, "SELECT COUNT(*) FROM MIXED_CHILD c JOIN MIXED_PARENT p ON p.CODE=c.PARENT_CODE"));
        equal("1", scalar(to, "SELECT COUNT(*) FROM USER_IND_COLUMNS WHERE TABLE_NAME='MIXED_CHILD' AND COLUMN_NAME='PAYLOAD'"));
        System.out.println("ORACLE_INTERACTIVE_MIXED: existing parent preserved, child and index created, unique reference verified");
    }

    private static RelatedTableMigration.CopyScope reviewInteractive(Fixture fixture, List<SchemaItem> seed, boolean withData)
            throws Exception {
        try (var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
            return RelatedTableMigration.reviewCopy(reader, writer, TARGET, seed, withData, TransferCompatibilityPolicy.Mode.STRICT);
        }
    }

    private static RelatedTableMigration.Report applyInteractive(Fixture fixture, List<SchemaItem> seed,
                                                                  RelatedTableMigration.CopyScope reviewed) throws Exception {
        try (var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
            RelatedTableMigration.startSourceSnapshot(reader);
            return RelatedTableMigration.runCopy(reader, writer, seed, reviewed, () -> false, message -> {});
        }
    }

    private static void expectCopyDenied(String privilege, ThrowingAction action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Interactive copy accepted missing " + privilege);
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
            require(denied.getMessage().contains(privilege), denied.getMessage());
        }
    }

    @FunctionalInterface
    private interface ThrowingAction { void run() throws Exception; }

    private static void verifyCrossSchemaCreate(Fixture fixture, Connection from, Connection to) throws Exception {
        execute(from, "CREATE TABLE CROSS_PARENT(ID NUMBER(10) PRIMARY KEY, CODE NUMBER(10) UNIQUE)",
                """
                CREATE TABLE CROSS_CHILD (
                    ID NUMBER(10) PRIMARY KEY, PARENT_CODE NUMBER(10) REFERENCES CROSS_PARENT(CODE),
                    "Payload Text" VARCHAR2(40))
                """,
                "CREATE INDEX CROSS_PAYLOAD_IDX ON CROSS_CHILD(\"Payload Text\")",
                "INSERT INTO CROSS_PARENT VALUES (1, 77)",
                "INSERT INTO CROSS_CHILD VALUES (2, 77, 'sintetico')",
                "GRANT READ ON CROSS_PARENT TO ADISDB_ORA_READ_ROLE",
                "GRANT READ ON CROSS_CHILD TO ADISDB_ORA_READ_ROLE");
        var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(null, OWNER, "CROSS_CHILD"),
                WRITER, TARGET, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        try (var admin = fixture.open(CROSS_ADMIN)) {
            Connection grants = admin.connection();
            var privileges = List.of("CREATE ANY TABLE", "INSERT ANY TABLE", "ALTER ANY TABLE", "CREATE ANY INDEX", "DROP ANY TABLE");
            for (String privilege : privileges) schemaGrant(grants, privilege, true);
            for (String privilege : privileges) {
                schemaGrant(grants, privilege, false);
                rejectReview(fixture, recipe, privilege);
                requireEmptyCrossDestination(to);
                schemaGrant(grants, privilege, true);
            }
            try (var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
                execute(writer.connection(), "SET ROLE NONE");
                ScheduledMigration.startSourceSnapshot(recipe, reader);
                try {
                    ScheduledMigration.inspect(recipe, reader, writer);
                    throw new AssertionError("Cross-schema review accepted an unobservable quota");
                } catch (SQLException denied) {
                    equal("42501", denied.getSQLState());
                    require(denied.getMessage().contains("verificar la cuota del propietario"), denied.getMessage());
                }
            }
            execute(grants, "ALTER USER " + TARGET + " QUOTA 0 ON USERS");
            rejectReview(fixture, recipe, "cuota del propietario");
            requireEmptyCrossDestination(to);
            execute(grants, "GRANT UNLIMITED TABLESPACE TO " + TARGET);
            fixture.review(recipe);
            execute(grants, "REVOKE UNLIMITED TABLESPACE FROM " + TARGET);
            rejectReview(fixture, recipe, "cuota del propietario");
            execute(grants, "ALTER USER " + TARGET + " QUOTA 24M ON USERS");
            String scope = fixture.review(recipe);
            schemaGrant(grants, "INSERT ANY TABLE", false);
            var starts = new AtomicInteger();
            try {
                fixture.run(recipe, scope, starts);
                throw new AssertionError("Cross-schema copy accepted a revoked grant");
            } catch (ScheduledMigration.ReviewChanged denied) {
                require(denied.getMessage().contains("INSERT ANY TABLE"), denied.getMessage());
            }
            equal(0, starts.get());
            requireEmptyCrossDestination(to);
            schemaGrant(grants, "INSERT ANY TABLE", true);
            verifyCrossCompensation(fixture, recipe, grants, to);
            schemaGrant(grants, "CREATE ANY INDEX", false);
            execute(grants, "GRANT CREATE ANY INDEX ON SCHEMA " + TARGET + " TO ADISDB_ORA_CROSS_ROLE");
            var result = fixture.run(recipe, fixture.review(recipe), new AtomicInteger()).report();
            equal(2L, result.get("inserted"));
            equal(1, result.get("foreignKeys"));
            try {
                fixture.review(recipe);
                throw new AssertionError("The limited writer did not detect an existing destination table");
            } catch (SQLException rejected) {
                require(rejected.getMessage().contains("Ya existe una tabla en el destino"), rejected.getMessage());
            }
            schemaGrant(grants, "ALTER ANY TABLE", false);
            execute(grants, "REVOKE CREATE ANY INDEX ON SCHEMA " + TARGET + " FROM ADISDB_ORA_CROSS_ROLE");
            verifyCrossWithoutIndexes(fixture, from, to);
        }
        equal("1", scalar(to, """
                SELECT COUNT(*) FROM CROSS_CHILD c JOIN CROSS_PARENT p ON p.CODE=c.PARENT_CODE
                """));
        equal("1", scalar(to, """
                SELECT COUNT(*) FROM USER_CONSTRAINTS WHERE TABLE_NAME='CROSS_CHILD'
                    AND CONSTRAINT_TYPE='R' AND STATUS='ENABLED' AND VALIDATED='VALIDATED'
                """));
        equal("1", scalar(to, """
                SELECT COUNT(*) FROM USER_IND_COLUMNS WHERE TABLE_NAME='CROSS_CHILD' AND COLUMN_NAME='Payload Text'
                """));
        System.out.println("ORACLE_CROSS_RESOLVED: scoped grants, owner quota, validated unique reference and destination-owned secondary index");
    }

    private static void verifyCrossWithoutIndexes(Fixture fixture, Connection from, Connection to) throws Exception {
        execute(from, "CREATE TABLE CROSS_PLAIN(PAYLOAD NUMBER(10))", "INSERT INTO CROSS_PLAIN VALUES (5)",
                "GRANT READ ON CROSS_PLAIN TO ADISDB_ORA_READ_ROLE");
        var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(null, OWNER, "CROSS_PLAIN"),
                WRITER, TARGET, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
        String scope;
        try (var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
            ScheduledMigration.startSourceSnapshot(recipe, reader);
            scope = ScheduledMigration.inspect(recipe, reader, writer).scope();
        }
        var result = fixture.run(recipe, scope, new AtomicInteger()).report();
        equal(1L, result.get("inserted"));
        equal(1, count(to, "CROSS_PLAIN"));
        System.out.println("ORACLE_CROSS_PLAIN: no ALTER or INDEX grant required");
    }

    private static void verifyCrossCompensation(Fixture fixture, RelatedMigrationRecipe recipe, Connection grants,
                                                Connection owner) throws Exception {
        String approved = fixture.review(recipe);
        var starts = new AtomicInteger();
        try (var reader = fixture.open(READER); var writer = fixture.open(WRITER)) {
            try {
                ScheduledMigration.run(recipe, reader, writer, approved, fixture.output().resolve("checkpoints"),
                        new SqlTransferControl(), path -> {
                            starts.incrementAndGet();
                            try { schemaGrant(grants, "INSERT ANY TABLE", false); }
                            catch (SQLException failure) { throw new java.io.IOException(failure); }
                        });
                throw new AssertionError("Expected a write failure after review");
            } catch (SQLException failure) {
                equal(41900, failure.getErrorCode());
            }
        }
        equal(1, starts.get());
        requireEmptyCrossDestination(owner);
        equal("0", scalar(owner, """
                SELECT COUNT(*) FROM USER_RECYCLEBIN WHERE ORIGINAL_NAME IN ('CROSS_PARENT','CROSS_CHILD')
                """));
        schemaGrant(grants, "INSERT ANY TABLE", true);
        System.out.println("ORACLE_CROSS_COMPENSATED: late revoke left no tables and no recycle-bin entries");
    }

    private static void requireEmptyCrossDestination(Connection owner) throws SQLException {
        equal("0", scalar(owner, """
                SELECT COUNT(*) FROM USER_TABLES
                WHERE TABLE_NAME IN ('CROSS_PARENT','CROSS_CHILD')
                """));
    }

    private static void verifyCrossSchemaControl(Fixture fixture, Connection from, Connection to) throws Exception {
        try (var admin = fixture.open(CROSS_ADMIN); var writer = fixture.open(WRITER)) {
            Connection grants = admin.connection(), target = writer.connection();
            schemaGrant(grants, "CREATE ANY TABLE", true);
            schemaGrant(grants, "READ ANY TABLE", true);
            int create = oracleOutcome(target, "CREATE TABLE " + TARGET + ".PROBE_PARENT(ID NUMBER PRIMARY KEY)");
            System.out.println("ORACLE_CROSS_CREATE_WITHOUT_INDEX: " + create);
            schemaGrant(grants, "CREATE ANY INDEX", true);
            if (create != 0) execute(target, "CREATE TABLE " + TARGET + ".PROBE_PARENT(ID NUMBER PRIMARY KEY)");
            execute(target, "CREATE TABLE " + TARGET + ".PROBE_CHILD(ID NUMBER PRIMARY KEY,PARENT_ID NUMBER)");
            System.out.println("ORACLE_CROSS_INSERT_WITHOUT_GRANT: " + oracleOutcome(target,
                    "INSERT INTO " + TARGET + ".PROBE_PARENT VALUES (1)"));
            schemaGrant(grants, "INSERT ANY TABLE", true);
            execute(target, "INSERT INTO " + TARGET + ".PROBE_PARENT VALUES (1)");
            execute(target, "INSERT INTO " + TARGET + ".PROBE_CHILD VALUES (1, 1)");
            String addKey = "ALTER TABLE " + TARGET + ".PROBE_CHILD ADD CONSTRAINT PROBE_FK FOREIGN KEY (PARENT_ID) "
                    + "REFERENCES " + TARGET + ".PROBE_PARENT(ID)";
            System.out.println("ORACLE_CROSS_FK_WITHOUT_ALTER: " + oracleOutcome(target, addKey));
            schemaGrant(grants, "ALTER ANY TABLE", true);
            int reference = oracleOutcome(target, addKey);
            System.out.println("ORACLE_CROSS_FK_WITH_ALTER: " + reference);
            if (reference != 0) {
                execute(to, "GRANT REFERENCES ON PROBE_PARENT TO " + WRITER);
                execute(target, addKey);
            }
            int withoutIndexOwner = oracleOutcome(target, "CREATE INDEX PROBE_UNQUALIFIED ON " + TARGET + ".PROBE_CHILD(PARENT_ID)");
            System.out.println("ORACLE_CROSS_INDEX_UNQUALIFIED: " + withoutIndexOwner);
            if (withoutIndexOwner != 0) execute(target, "CREATE INDEX " + TARGET + ".PROBE_QUALIFIED ON " + TARGET + ".PROBE_CHILD(PARENT_ID)");
            System.out.println("ORACLE_CROSS_DROP_WITHOUT_GRANT: " + oracleOutcome(target, "DROP TABLE " + TARGET + ".PROBE_CHILD PURGE"));
            execute(to, "DROP TABLE PROBE_CHILD PURGE", "DROP TABLE PROBE_PARENT PURGE");
            schemaGrant(grants, "INSERT ANY TABLE", false);
            execute(from, "CREATE TABLE CROSS_DATA(ID NUMBER(10) PRIMARY KEY)", "INSERT INTO CROSS_DATA VALUES (1)",
                    "GRANT READ ON CROSS_DATA TO ADISDB_ORA_READ_ROLE");
            var recipe = new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(null, OWNER, "CROSS_DATA"),
                    WRITER, TARGET, false, RelatedMigrationRecipe.Mode.CREATE, List.of());
            String scope;
            try (var reader = fixture.open(READER)) {
                ScheduledMigration.startSourceSnapshot(recipe, reader);
                scope = ScheduledMigration.inspect(recipe, reader, writer).scope();
            }
            var starts = new AtomicInteger();
            try {
                fixture.run(recipe, scope, starts);
                throw new AssertionError("Copy accepted missing INSERT");
            } catch (SQLException stopped) {
                System.out.println("ORACLE_CROSS_BASELINE: starts=" + starts.get() + " objects="
                        + scalar(to, "SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME='CROSS_DATA'")
                        + " state=" + stopped.getSQLState() + " " + stopped.getMessage());
                equal(0, starts.get());
            }
        }
    }

    private static int oracleOutcome(Connection connection, String query) throws SQLException {
        try { execute(connection, query); return 0; }
        catch (SQLException error) {
            System.out.println("Oracle fixture result " + error.getErrorCode() + ": " + error.getMessage().lines().findFirst().orElse(""));
            return error.getErrorCode();
        }
    }

    private static void schemaGrant(Connection admin, String privilege, boolean grant) throws SQLException {
        execute(admin, (grant ? "GRANT " : "REVOKE ") + privilege + " ON SCHEMA " + TARGET
                + (grant ? " TO " : " FROM ") + WRITER);
    }

    private static void verifyUniqueRelationships(Fixture fixture, Connection owner) throws Exception {
        execute(owner, """
                CREATE TABLE "Ref Region" (
                    ID NUMBER(10) PRIMARY KEY, "Region Key" NUMBER(10) NOT NULL, "Code Key" NUMBER(10) NOT NULL,
                    CONSTRAINT "Region Unique" UNIQUE ("Code Key", "Region Key") DEFERRABLE INITIALLY IMMEDIATE)
                """, """
                CREATE TABLE "Ref Item" (
                    ID NUMBER(10) PRIMARY KEY, C1 NUMBER(10), R1 NUMBER(10), C2 NUMBER(10), R2 NUMBER(10),
                    CONSTRAINT "Key Immediate" FOREIGN KEY (C1, R1) REFERENCES "Ref Region"("Code Key", "Region Key")
                        ON DELETE SET NULL DEFERRABLE INITIALLY IMMEDIATE,
                    CONSTRAINT "Key Deferred" FOREIGN KEY (C2, R2) REFERENCES "Ref Region"("Code Key", "Region Key")
                        DEFERRABLE INITIALLY DEFERRED)
                """,
                "INSERT INTO \"Ref Region\" VALUES (1, 27, 41)",
                "INSERT INTO \"Ref Item\" VALUES (1, 41, 27, 41, 27)",
                "GRANT READ ON \"Ref Region\" TO ADISDB_ORA_READ_ROLE",
                "GRANT READ ON \"Ref Item\" TO ADISDB_ORA_READ_ROLE");
        var parent = new RelatedTablePlan.Table(null, OWNER, "Ref Region");
        var child = new RelatedTablePlan.Table(null, OWNER, "Ref Item");
        var pairs = List.of(new ForeignKeyDefinition.ColumnPair("C1", "Code Key"),
                new ForeignKeyDefinition.ColumnPair("R1", "Region Key"));
        var recipe = new RelatedMigrationRecipe(READER, parent, CREATOR, CREATOR, true,
                RelatedMigrationRecipe.Mode.CREATE, List.of());
        String approved;
        try (var reader = fixture.open(READER); var writer = fixture.open(CREATOR)) {
            ScheduledMigration.startSourceSnapshot(recipe, reader);
            var review = ScheduledMigration.inspect(recipe, reader, writer);
            var childPlan = RelatedTablePlan.read(reader, child.item(), false);
            System.out.println("ORACLE_UNIQUE_DISCOVERY: fromParent=" + review.plan().keys().size()
                    + " fromChild=" + childPlan.keys().size());
            equal(List.of(parent, child), review.plan().tables());
            equal(review.plan().keys(), childPlan.keys());
            equal(2, childPlan.keys().size());
            var immediate = childPlan.keys().stream().filter(key -> key.name().equals("Key Immediate")).findFirst().orElseThrow();
            var deferred = childPlan.keys().stream().filter(key -> key.name().equals("Key Deferred")).findFirst().orElseThrow();
            equal(pairs, immediate.columns());
            equal(DatabaseMetaData.importedKeyInitiallyImmediate, immediate.deferrability());
            equal(DatabaseMetaData.importedKeySetNull, immediate.onDelete());
            equal(DatabaseMetaData.importedKeyInitiallyDeferred, deferred.deferrability());
            equal(DatabaseMetaData.importedKeyNoAction, deferred.onUpdate());
            approved = review.scope();
        }
        execute(owner, "ALTER TABLE \"Ref Item\" DISABLE CONSTRAINT \"Key Deferred\"");
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, approved, starts);
            throw new AssertionError("A disabled relationship was accepted");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            require(blocked.getMessage().contains("Key Deferred"), blocked.getMessage());
        }
        equal(0, starts.get());
        try (var writer = fixture.open(CREATOR)) {
            equal("0", scalar(writer.connection(), """
                    SELECT COUNT(*) FROM USER_TABLES WHERE TABLE_NAME IN ('Ref Region', 'Ref Item')
                    """));
        }
        execute(owner, "ALTER TABLE \"Ref Item\" ENABLE VALIDATE CONSTRAINT \"Key Deferred\"");
        var result = fixture.run(recipe, approved, starts).report();
        equal(2L, result.get("inserted"));
        equal(2, result.get("foreignKeys"));
        try (var migrated = fixture.open(CREATOR)) {
            var destination = migrated.connection();
            equal("2", scalar(destination, """
                    SELECT COUNT(*) FROM USER_CONSTRAINTS f JOIN USER_CONSTRAINTS u ON u.CONSTRAINT_NAME = f.R_CONSTRAINT_NAME
                    WHERE f.TABLE_NAME = 'Ref Item' AND f.CONSTRAINT_TYPE = 'R'
                    AND f.STATUS = 'ENABLED' AND f.VALIDATED = 'VALIDATED' AND f.DEFERRABLE = 'DEFERRABLE'
                    AND u.TABLE_NAME = 'Ref Region' AND u.CONSTRAINT_TYPE = 'U'
                    AND u.DEFERRABLE = 'DEFERRABLE' AND u.DEFERRED = 'IMMEDIATE'
                    AND ((f.DEFERRED = 'DEFERRED' AND f.DELETE_RULE = 'NO ACTION')
                         OR (f.DEFERRED = 'IMMEDIATE' AND f.DELETE_RULE = 'SET NULL'))
                    """));
            equal(1, count(destination, "\"Ref Item\""));
        }
        try (var reader = fixture.open(READER); var writer = fixture.open(CREATOR)) {
            var reviewed = RelatedTableMigration.reviewCopy(reader, writer, CREATOR, List.of(child.item()), true,
                    TransferCompatibilityPolicy.Mode.COMPATIBLE);
            require(reviewed.missingKeys().isEmpty(), "Existing foreign keys were not recognized");
            var repeated = RelatedTableMigration.runCopy(reader, writer, List.of(child.item()), reviewed, () -> false, message -> {});
            equal(0L, repeated.rows());
        }
        System.out.println("ORACLE_UNIQUE_COPY: two validated foreign keys, constraints preserved, 0 rows on repeat");
    }

    private static void prepare(Connection from, Connection to) throws SQLException {
        for (Connection owner : List.of(from, to)) {
            execute(owner, "CREATE TABLE PARENT(ID NUMBER(10) PRIMARY KEY)",
                    "CREATE TABLE " + CHILD + "(ID NUMBER(10) PRIMARY KEY, PARENT_ID NUMBER(10) NOT NULL REFERENCES PARENT(ID), "
                            + "\"Payload Value\" VARCHAR2(40) NOT NULL)");
        }
        seed(from, 1);
        execute(from, "CREATE INDEX CHILD_PAYLOAD_IDX ON " + CHILD + "(\"Payload Value\")");
        execute(from, "GRANT READ ON PARENT TO ADISDB_ORA_READ_ROLE", "GRANT READ ON " + CHILD + " TO ADISDB_ORA_READ_ROLE");
        execute(to, "GRANT READ, INSERT ON PARENT TO " + WRITER, "GRANT SELECT, INSERT ON " + CHILD + " TO " + WRITER);
    }

    private static void verifyCheckpoints(Fixture fixture, Connection owner) throws Exception {
        var recipe = recipe(RelatedMigrationRecipe.Mode.CHECKPOINTED, WRITER, TARGET);
        String approved = fixture.review(recipe);
        execute(owner, "REVOKE INSERT ON " + CHILD + " FROM " + WRITER);
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, approved, starts);
            throw new AssertionError("Checkpoint accepted the missing INSERT grant");
        } catch (SQLException blocked) {
            System.out.println("ORACLE_CHECKPOINT_GATE: state=" + blocked.getSQLState() + " starts=" + starts.get()
                    + " parents=" + count(owner, "PARENT") + " children=" + count(owner, CHILD));
            require(blocked instanceof ScheduledMigration.ReviewChanged, blocked.getMessage());
            require(blocked.getMessage().contains("INSERT · \"" + TARGET + "\"." + CHILD), blocked.getMessage());
        }
        equal(0, starts.get());
        equal(0, count(owner, "PARENT"));
        equal(0, count(owner, CHILD));
        rejectReview(fixture, recipe, "INSERT");
        var compare = recipe(RelatedMigrationRecipe.Mode.COMPARE, WRITER, TARGET);
        equal(2L, fixture.run(compare, fixture.review(compare), starts).report().get("missing"));
        equal(0, starts.get());
        execute(owner, "GRANT INSERT ON " + CHILD + " TO " + WRITER);
        equal(2L, fixture.run(recipe, fixture.review(recipe), starts).report().get("inserted"));
        equal(1, relations(owner));
        equal(0L, fixture.run(recipe, fixture.review(recipe), starts).report().get("inserted"));
        System.out.println("ORACLE_CHECKPOINT_RESUME: both rows inserted, relationship verified, 0 on repeat");
    }

    private static void verifyColumnInsert(Fixture fixture, Connection from, Connection to) throws Exception {
        seed(from, 2);
        var recipe = recipe(RelatedMigrationRecipe.Mode.RESUME, WRITER, TARGET);
        execute(to, "REVOKE INSERT ON " + CHILD + " FROM " + WRITER,
                "GRANT INSERT (ID, PARENT_ID) ON " + CHILD + " TO " + WRITER);
        rejectReview(fixture, recipe, "\"Payload Value\"");
        execute(to, "GRANT INSERT (\"Payload Value\") ON " + CHILD + " TO " + WRITER);
        equal(2L, fixture.run(recipe, fixture.review(recipe), new AtomicInteger()).report().get("inserted"));
        equal(2, relations(to));
        String approved = fixture.review(recipe);
        execute(from, "REVOKE READ ON " + CHILD + " FROM ADISDB_ORA_READ_ROLE", "GRANT INSERT ON " + CHILD + " TO " + READER);
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, approved, starts);
            throw new AssertionError("Migration accepted a source that lost READ");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            require(blocked.getMessage().contains("SELECT/READ · \"" + OWNER + "\"." + CHILD), blocked.getMessage());
        }
        equal(0, starts.get());
        execute(from, "REVOKE INSERT ON " + CHILD + " FROM " + READER, "GRANT READ ON " + CHILD + " TO ADISDB_ORA_READ_ROLE");
        System.out.println("ORACLE_COLUMN_GRANTS: column-specific INSERT and source READ revocation verified");
    }

    private static void verifyCreate(Fixture fixture, Connection from) throws Exception {
        var recipe = recipe(RelatedMigrationRecipe.Mode.CREATE, CREATOR, CREATOR);
        String approved = fixture.review(recipe);
        execute(from, "REVOKE CREATE TABLE FROM " + CREATOR);
        var starts = new AtomicInteger();
        try {
            fixture.run(recipe, approved, starts);
            throw new AssertionError("CREATE accepted the revoked system grant");
        } catch (ScheduledMigration.ReviewChanged blocked) {
            require(blocked.getMessage().contains("CREATE TABLE"), blocked.getMessage());
        }
        equal(0, starts.get());
        try (var target = fixture.open(CREATOR)) {
            equal("0", scalar(target.connection(), "SELECT COUNT(*) FROM USER_TABLES"));
        }
        rejectReview(fixture, recipe(RelatedMigrationRecipe.Mode.CREATE, NO_QUOTA, NO_QUOTA), "cuota");
        execute(from, "GRANT CREATE TABLE TO " + CREATOR);
        var result = fixture.run(recipe, fixture.review(recipe), starts).report();
        equal(4L, result.get("inserted"));
        equal(1, result.get("foreignKeys"));
        try (var target = fixture.open(CREATOR)) {
            equal(2, relations(target.connection()));
            equal("1", scalar(target.connection(), """
                    SELECT COUNT(*) FROM USER_CONSTRAINTS
                    WHERE TABLE_NAME = 'Child Detail' AND CONSTRAINT_TYPE = 'R'
                        AND STATUS = 'ENABLED' AND VALIDATED = 'VALIDATED'
                    """));
            equal("1", scalar(target.connection(), """
                    SELECT COUNT(*) FROM USER_IND_COLUMNS
                    WHERE TABLE_NAME = 'Child Detail' AND COLUMN_NAME = 'Payload Value' AND COLUMN_POSITION = 1
                    """));
        }
        System.out.println("ORACLE_CREATE: revoke and zero quota blocked, then copied 4 rows and verified 2 relationships");
    }

    private static void verifyPersistedTask(Fixture fixture, Connection from, Connection to) throws Exception {
        seed(from, 3);
        Path output = fixture.output();
        System.setProperty("nexodb.settingsFile", output.resolve("settings.properties").toString());
        Path recipeFile = output.resolve("migration.json");
        recipe(RelatedMigrationRecipe.Mode.RESUME, WRITER, TARGET).save(recipeFile);
        var task = new ScheduledTasks.Task("oracle-grants", "Oracle grant fixture", READER, TARGET,
                ScheduledTasks.Kind.MIGRATION, recipeFile.toString(), SqlFiles.diskHash(recipeFile),
                output.resolve("reports").toString(), 60, Instant.now().plusSeconds(60), true);
        try (var tasks = fixture.tasks()) {
            fixture.approve(tasks, task);
            execute(to, "REVOKE INSERT ON " + CHILD + " FROM " + WRITER);
            var blocked = runTask(tasks, task);
            equal(ScheduledTasks.RunOutcome.REVIEW_REQUIRED, blocked.outcome());
            equal("", blocked.artifact());
            equal(2, count(to, "PARENT"));
            equal(2, count(to, CHILD));
        }
        var bytes = new ByteArrayOutputStream();
        try (var console = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            equal(1, AdisDbCli.run(new String[]{"task", "run", task.id()}, console, console));
        }
        var status = Json.object(bytes.toString(StandardCharsets.UTF_8));
        equal("REVIEW_REQUIRED", status.get("outcome"));
        require(String.valueOf(status.get("review")).contains("INSERT · \"" + TARGET + "\"." + CHILD),
                "CLI lost the permission and destination");
        require(AuditLog.configured().entries().stream().anyMatch(entry -> entry.action().equals("SCHEDULED_MIGRATION")
                && entry.outcome().equals("REVIEW_INVALIDATED") && entry.scope().equals(TARGET)
                && entry.fingerprint().equals(AuditLog.fingerprint(task.hash()))), "Invalidation was not audited");
        String audit = Files.readString(output.resolve("audit-log.properties"));
        require(!audit.contains(System.getenv(WRITER + "_PASSWORD")) && !audit.contains("sintetico"),
                "Audit included credentials or row data");
        try (var restarted = fixture.tasks()) {
            require(restarted.requiresReview(task.id()) && !restarted.runNow(task.id()), "Restart removed the pause");
            execute(to, "GRANT INSERT ON " + CHILD + " TO " + WRITER);
            fixture.approve(restarted, task);
            equal(2L, runStored(restarted, task));
            equal(0L, runStored(restarted, task));
        }
        equal(3, relations(to));
        System.out.println("ORACLE_SCHEDULER: pause persisted, CLI and audit verified, 2 inserted, 3 relationships, 0 on repeat");
    }

    private static long runStored(ScheduledTasks tasks, ScheduledTasks.Task task) throws Exception {
        var result = runTask(tasks, task);
        equal(ScheduledTasks.RunOutcome.SUCCEEDED, result.outcome());
        return ((Number) Json.object(Files.readString(Path.of(result.artifact()))).get("inserted")).longValue();
    }

    private static ScheduledTasks.RunResult runTask(ScheduledTasks tasks, ScheduledTasks.Task task) throws Exception {
        try {
            return tasks.runWithResult(task.id()).get(90, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            System.out.println("ORACLE_SCHEDULER_STATE: " + tasks.state(task.id()).status());
            Thread.getAllStackTraces().forEach((thread, stack) -> {
                if (thread.getName().startsWith("adisdb") || thread.getName().startsWith("nexodb")) {
                    for (var frame : stack) System.out.println(thread.getName() + ": " + frame);
                }
            });
            throw timeout;
        }
    }

    private static void rejectReview(Fixture fixture, RelatedMigrationRecipe recipe, String reason) throws Exception {
        try {
            fixture.review(recipe);
            throw new AssertionError("Review accepted missing access: " + reason);
        } catch (SQLException denied) {
            equal("42501", denied.getSQLState());
            require(denied.getMessage().contains(reason), denied.getMessage());
        }
    }

    private static RelatedMigrationRecipe recipe(RelatedMigrationRecipe.Mode mode, String writer, String schema) {
        return new RelatedMigrationRecipe(READER, new RelatedTablePlan.Table(null, OWNER, "Child Detail"),
                writer, schema, false, mode, List.of());
    }

    private static void seed(Connection owner, int id) throws SQLException {
        execute(owner, "INSERT INTO PARENT VALUES(" + id + ")", "INSERT INTO " + CHILD + " VALUES(" + id + "," + id + ",'sintetico')");
    }

    private static int count(Connection owner, String table) throws SQLException {
        return Integer.parseInt(scalar(owner, "SELECT COUNT(*) FROM " + table));
    }

    private static int relations(Connection owner) throws SQLException {
        return Integer.parseInt(scalar(owner, "SELECT COUNT(*) FROM " + CHILD + " c JOIN PARENT p ON p.ID=c.PARENT_ID"));
    }

    private static String scalar(Connection connection, String sql) throws SQLException { return StoredObjectService.scalar(connection, sql); }

    private static void execute(Connection connection, String... commands) throws SQLException {
        try (var sql = connection.createStatement()) {
            for (String command : commands) sql.execute(command);
        }
    }

    private static void equal(Object expected, Object actual) { require(Objects.equals(expected, actual), "Expected " + expected + ", got " + actual); }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    private record Fixture(int port, String driver, Path output) {
        ConnectionProfile profile(String user) {
            String uri = "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1";
            return new ConnectionProfile(user, "Oracle grant fixture", DatabaseType.ORACLE, "127.0.0.1", port,
                    "FREEPDB1", user, uri, DatabaseType.ORACLE.driverClass(), driver, user.equals(READER));
        }

        char[] password(String user) {
            String secret = System.getenv(user + "_PASSWORD");
            require(secret != null && secret.matches("QA1[a-f0-9]{32}"), "Missing fixture credential");
            return secret.toCharArray();
        }

        JdbcSession open(String user) throws Exception {
            char[] password = password(user);
            try { return JdbcSession.open(profile(user), password); }
            finally { Arrays.fill(password, '\0'); }
        }

        ScheduledTasks tasks() {
            return new ScheduledTasks(output.resolve("scheduled-tasks.properties"), id -> switch (id) {
                case READER, WRITER -> profile(id);
                default -> null;
            }, id -> switch (id) {
                case READER, WRITER -> password(id);
                default -> null;
            }, message -> {}, false);
        }

        void approve(ScheduledTasks tasks, ScheduledTasks.Task task) throws Exception {
            char[] source = password(READER);
            char[] target = password(WRITER);
            try { tasks.putMigration(task, tasks.reviewMigration(task, source, target)); }
            finally {
                Arrays.fill(source, '\0');
                Arrays.fill(target, '\0');
            }
        }

        String review(RelatedMigrationRecipe recipe) throws Exception {
            try (var reader = open(READER); var writer = open(recipe.destination())) {
                ScheduledMigration.startSourceSnapshot(recipe, reader);
                var result = ScheduledMigration.inspect(recipe, reader, writer);
                equal(2, result.plan().tables().size());
                equal(1, result.plan().keys().size());
                equal(DatabaseMetaData.importedKeyNoAction, result.plan().keys().get(0).onUpdate());
                return result.scope();
            }
        }

        ScheduledMigration.Result run(RelatedMigrationRecipe recipe, String scope, AtomicInteger starts) throws Exception {
            try (var reader = open(READER); var writer = open(recipe.destination())) {
                return ScheduledMigration.run(recipe, reader, writer, scope, output.resolve("checkpoints"),
                        new SqlTransferControl(), path -> starts.incrementAndGet());
            }
        }
    }
}
