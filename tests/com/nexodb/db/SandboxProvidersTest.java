package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Verifies provider selection without starting containers. */
public final class SandboxProvidersTest {
    private static final int CRASH_BATCH_SIZE = 250;
    private enum FailurePoint { BATCH_WRITTEN, BEFORE_COMMIT, AFTER_COMMIT }

    private record CrashScenario(int rows, int batch, FailurePoint point) {
        static CrashScenario configured(boolean network) {
            int rows = Integer.getInteger("adisdb.test.checkpoint.rows", 301);
            int batch = Integer.getInteger("adisdb.test.checkpoint.batch", 1);
            boolean beforeCommit = Boolean.getBoolean("adisdb.test.checkpoint.beforeCommit");
            boolean batchWritten = Boolean.getBoolean("adisdb.test.checkpoint.batchWritten");
            require(rows >= 301 && rows <= 50_000 && batch >= 1 && batch <= rows / CRASH_BATCH_SIZE
                            && !(beforeCommit && batchWritten) && !(network && (beforeCommit || batchWritten)),
                    "Invalid checkpoint volume or failure point");
            return new CrashScenario(rows, batch, batchWritten ? FailurePoint.BATCH_WRITTEN
                    : beforeCommit ? FailurePoint.BEFORE_COMMIT : FailurePoint.AFTER_COMMIT);
        }

        int acknowledged() { return (batch - 1) * CRASH_BATCH_SIZE; }
        int committed() { return acknowledged() + (point == FailurePoint.AFTER_COMMIT ? CRASH_BATCH_SIZE : 0); }
        int pending() { return point == FailurePoint.BATCH_WRITTEN ? 0 : CRASH_BATCH_SIZE; }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 4 && "--local-sqlserver".equals(args[0])) {
            verifyLocalSqlServerRestore(args[1], args[2], Path.of(args[3]).toRealPath());
            return;
        }
        if (args.length == 5 && "--sqlserver-crash-fixture".equals(args[0])) {
            verifySqlServerFixtureAbruptExit(Integer.parseInt(args[1]), args[2], Path.of(args[3]).toRealPath(), Path.of(args[4]));
            return;
        }
        if (args.length == 5 && "--oracle-crash-fixture".equals(args[0])) {
            verifyOracleFixtureAbruptExit(Integer.parseInt(args[1]), args[2], Path.of(args[3]).toRealPath(), Path.of(args[4]));
            return;
        }
        if (args.length == 5 && ("--mariadb-crash-fixture".equals(args[0]) || "--mysql-crash-fixture".equals(args[0]))) {
            var type = "--mysql-crash-fixture".equals(args[0]) ? DatabaseType.MYSQL : DatabaseType.MARIADB;
            verifyMysqlFamilyFixtureAbruptExit(type, Integer.parseInt(args[1]), Path.of(args[2]).toRealPath(),
                    Path.of(args[3]).toRealPath(), Path.of(args[4]));
            return;
        }
        if (args.length == 5 && "--postgres-crash-fixture".equals(args[0])) {
            verifyPostgresFixtureAbruptExit(Integer.parseInt(args[1]), Path.of(args[2]).toRealPath(),
                    Path.of(args[3]).toRealPath(), Path.of(args[4]));
            return;
        }
        if (args.length == 2 && "--embedded-crash-fixture".equals(args[0])) {
            verifyEmbeddedAbruptExit(Path.of(args[1]).toRealPath());
            return;
        }
        if (args.length == 2 && args[0].equals("--crash-writer")) {
            crashWriter(Path.of(args[1]));
            return;
        }
        if (args.length == 2 && args[0].equals("--docker")) {
            verifyDockerLifecycle(DatabaseType.valueOf(args[1]));
            return;
        }
        require(SandboxProviders.dockerCompose(DatabaseType.MYSQL) != null, "MySQL provider missing");
        require(Files.isRegularFile(Path.of(crashDriver(DatabaseType.MYSQL))), "Bundled MySQL crash driver missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MARIADB) != null, "MariaDB provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.POSTGRESQL) != null, "PostgreSQL provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.SQLSERVER) != null, "SQL Server provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.ORACLE) != null, "Oracle provider missing");
        require(SandboxProviders.sqliteFile("test") != null, "SQLite provider missing");
        require(SandboxProviders.dockerCompose(DatabaseType.MONGODB) == null, "MongoDB must not accept SQL migrations");
        require(SandboxProviders.parsePublishedPort("127.0.0.1:49152\r\n") == 49152, "Compose port was not parsed");
        for (String invalid : new String[]{"0.0.0.0:3306", "127.0.0.1:0", "127.0.0.1:65536",
                "127.0.0.1:49152\n127.0.0.1:49153"}) {
            try {
                SandboxProviders.parsePublishedPort(invalid);
                throw new AssertionError("Invalid Compose endpoint accepted");
            } catch (java.io.IOException expected) { }
        }
        verifySqliteLifecycle();
        verifySqliteRollback();
        verifySqlitePromotion();
        Path checkpoints = Files.createTempDirectory("adisdb-sqlite-checkpoints-");
        try (var target = SandboxProviders.sqliteFile("sqlite-checkpoints").open()) {
            verifyCheckpointCopy(target, checkpoints);
        } finally {
            try (var paths = Files.walk(checkpoints)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        Path temporaryLabs = Files.createTempDirectory("adisdb-provider-test-");
        String previous = System.getProperty("adisdb.labs.dir");
        try {
            System.setProperty("adisdb.labs.dir", temporaryLabs.toString());
            Path prepared = SandboxProviders.prepareLabsForTesting();
            String compose = Files.readString(prepared.resolve("docker-compose.yml"));
            require(compose.lines().filter(line -> line.strip().equals("host_ip: 127.0.0.1")).count() == 6,
                    "Every bundled service should listen on loopback");
            require(!compose.contains("published:"), "The bundled template should let Docker allocate host ports");
            require(Files.isRegularFile(prepared.resolve(".env")), "Lab credentials were not generated");
            require(Files.readString(prepared.resolve(".env")).contains("MYSQL_PASSWORD="), "Generated credentials are incomplete");
        } finally {
            if (previous == null) System.clearProperty("adisdb.labs.dir"); else System.setProperty("adisdb.labs.dir", previous);
            try (var files = Files.walk(temporaryLabs)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
        System.out.println("SandboxProvidersTest: OK (real-engine provider selection)");
    }

    private static void verifyDockerLifecycle(DatabaseType type) throws Exception {
        Path root = Files.createTempDirectory("adisdb-docker-test-");
        System.setProperty("adisdb.labs.dir", root.resolve("labs").toString());
        try {
            Path artifact = Files.createDirectory(root.resolve("migration"));
            Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE adisdb_probe(id INTEGER PRIMARY KEY);");
            Files.writeString(artifact.resolve("verify.sql"), "SELECT COUNT(*) FROM adisdb_probe;");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE adisdb_probe;");
            if (type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER) {
                String schema = type == DatabaseType.POSTGRESQL ? "public" : "dbo";
                String translated = RoutineTransfer.draft(DatabaseType.MYSQL, type, SchemaItem.Kind.FUNCTION,
                        "CREATE FUNCTION scale(value INT) RETURNS INT DETERMINISTIC NO SQL RETURN value * 2 + 1",
                        schema, "adisdb_probe_scale");
                Files.writeString(artifact.resolve("up.sql"), translated + "\nCREATE TABLE adisdb_probe(id INTEGER PRIMARY KEY);");
                Files.writeString(artifact.resolve("verify.sql"), "SELECT 1 WHERE " + schema + ".adisdb_probe_scale(3) = 7;");
                String signature = type == DatabaseType.POSTGRESQL ? "(INTEGER)" : "";
                Files.writeString(artifact.resolve("down.sql"), "DROP TABLE adisdb_probe;\nDROP FUNCTION "
                        + schema + ".adisdb_probe_scale" + signature + ";");
            }
            var factory = SandboxProviders.dockerCompose(type);
            require(factory != null, "Docker provider missing for " + type);
            var lifecycleFactory = type == DatabaseType.ORACLE ? oracleWithDefault(factory) : factory;
            var evidence = MigrationSandboxService.run(type, lifecycleFactory, artifact, () -> false);
            require(evidence.success() && evidence.recovered(), "The native migration failed: " + evidence);
            Files.writeString(artifact.resolve("verify.sql"), "SELECT id FROM adisdb_probe WHERE 1=0;");
            var rejected = MigrationSandboxService.run(type, lifecycleFactory, artifact, () -> false);
            require(!rejected.success() && !rejected.verifyPassed() && rejected.recovered(),
                    "Empty verification should fail and roll back: " + rejected);
            if (type == DatabaseType.POSTGRESQL || type == DatabaseType.SQLSERVER) {
                try (var target = factory.open()) {
                    verifyNativeTransfer(type, target.connection());
                    if (type == DatabaseType.POSTGRESQL) {
                        require(target.isolated() && target.isolationEvidence().validFor(target.identity()),
                                "PostgreSQL diagram tests require a disposable target");
                        NativePostgresDiagramForeignKeysTest.verify(target.connection());
                    }
                    if (type == DatabaseType.SQLSERVER) {
                        verifySqlServerRestore(target.connection(), root);
                        verifyCheckpointCopy(target, root.resolve("sqlserver-checkpoints"));
                        NativeCheckpointLoadTest.verify(target, root.resolve("sqlserver-checkpoint-load"));
                        verifyAbruptExit(target, Files.createDirectory(root.resolve("sqlserver-process")), root);

                    }
                }
            }
            if (type == DatabaseType.ORACLE) verifyOracleRestore(factory, root);
            if (type == DatabaseType.MYSQL) {
                try (var target = factory.open()) {
                    verifyAbruptExit(target, Files.createDirectory(root.resolve("mysql-process")), root);
                }
            }
            System.out.println("Native sandbox verified: " + type + " · " + evidence.productVersion());
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static SchemaItem crashSeed(java.util.Properties data) {
        String child = upperCaseFixtureNames(DatabaseType.valueOf(data.getProperty("type"))) ? "CRASH_CHILD" : "crash_child";
        return new RelatedTablePlan.Table("main", null, child).item();
    }

    private static boolean upperCaseFixtureNames(DatabaseType type) {
        return type == DatabaseType.ORACLE || type == DatabaseType.H2;
    }

    private static void verifyAbruptExit(MigrationSandboxService.SandboxTarget sandbox, Path directory, Path root)
            throws Exception {
        boolean sqlServer = sandbox.type() == DatabaseType.SQLSERVER;
        var connection = sandbox.connection();
        String driverUrl = connection.getMetaData().getURL();
        var endpoint = java.util.regex.Pattern.compile("127\\.0\\.0\\.1:(\\d+)").matcher(driverUrl);
        require(endpoint.find(), "The disposable database must listen on loopback");
        String port = endpoint.group(1);
        String database = sqlServer ? "adisdb_crash_qa" : "adisdb_lab";
        String passwordKey = sqlServer ? "MSSQL_SA_PASSWORD" : "MYSQL_PASSWORD";
        String password = Files.readAllLines(root.resolve("labs/.env")).stream()
                .filter(line -> line.startsWith(passwordKey + "="))
                .map(line -> line.substring(passwordKey.length() + 1)).findFirst().orElseThrow();
        var data = new java.util.Properties();
        data.setProperty("type", sandbox.type().name());
        data.setProperty("port", port);
        data.setProperty("database", database);
        data.setProperty("driver", crashDriver(sandbox.type()));
        data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
        verifyAbruptExit(connection, directory, data, password, sqlServer);
    }

    private static void verifySqlServerFixtureAbruptExit(int port, String marker, Path driver, Path directory)
            throws Exception {
        require(port > 1024 && port <= 65535 && port != 1433 && marker.matches("[0-9a-f]{32}"),
                "Invalid SQL Server crash fixture");
        String password = System.getenv("MSSQL_SA_PASSWORD");
        require(password != null && !password.isBlank(), "Missing SQL Server fixture credential");
        var type = DatabaseType.SQLSERVER;
        String url = "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=master;encrypt=false;loginTimeout=8";
        var profile = new ConnectionProfile("crash-fixture", "Crash fixture", type, "127.0.0.1", port, "master",
                "sa", url, type.driverClass(), driver.toString(), false);
        try (var owner = JdbcSession.open(profile, password.toCharArray())) {
            var connection = owner.connection();
            require(marker.equals(StoredObjectService.scalar(connection, "SELECT token FROM dbo.adisdb_checkpoint_marker"))
                            && StoredObjectService.scalar(connection, "SELECT SERVERPROPERTY('Edition')").startsWith("Developer"),
                    "The isolated SQL Server Developer fixture was not verified");
            var data = new java.util.Properties();
            data.setProperty("type", type.name());
            data.setProperty("port", Integer.toString(writerPort(port, directory.toAbsolutePath().getParent(), data)));
            data.setProperty("database", "adisdb_crash_qa");
            data.setProperty("driver", driver.toString());
            data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
            System.out.println("Verified SQL Server Developer fixture · " + connection.getMetaData().getDatabaseProductVersion()
                    + " · JDBC " + connection.getMetaData().getDriverVersion());
            verifyAbruptExit(connection, Files.createDirectory(directory), data, password, true);
        }
    }

    static void verifyMysqlFixtureAbruptExit(JdbcSession session, Path fixture, Path directory, char[] password)
            throws Exception {
        var profile = session.profile();
        require(profile.type() == DatabaseType.MYSQL && "127.0.0.1".equals(profile.host())
                        && profile.port() > 1023 && profile.port() != 3306 && profile.port() != 3307
                        && fixture.getFileName().toString().startsWith("adisdb-maria-editor-"),
                "Process interruption requires a disposable MySQL instance");
        require(Files.isSameFile(fixture.resolve("data"), Path.of(StoredObjectService.scalar(session.connection(),
                        "SELECT @@datadir"))), "Refusing a MySQL process outside the fixture");
        var data = new java.util.Properties();
        data.setProperty("type", DatabaseType.MYSQL.name());
        data.setProperty("port", Integer.toString(profile.port()));
        data.setProperty("database", "adisdb_sync");
        data.setProperty("user", profile.username());
        data.setProperty("jdbcUrl", "jdbc:mysql://127.0.0.1:" + profile.port() + "/adisdb_sync?sslMode=REQUIRED");
        data.setProperty("driver", profile.driverJar());
        data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
        verifyAbruptExit(session.connection(), directory, data, new String(password), false);
    }

    private static void verifyOracleFixtureAbruptExit(int port, String marker, Path driver, Path directory)
            throws Exception {
        require(port > 1024 && port <= 65535 && port != 1521 && marker.matches("[0-9a-f]{32}"),
                "Invalid Oracle crash fixture");
        String ownerPassword = System.getenv("ADISDB_CHECKPOINT_OWNER_PASSWORD");
        String writerPassword = System.getenv("ADISDB_CHECKPOINT_WRITER_PASSWORD");
        require(ownerPassword != null && !ownerPassword.isBlank() && writerPassword != null
                && !writerPassword.isBlank() && !ownerPassword.equals(writerPassword), "Missing separate Oracle fixture credentials");
        var data = new java.util.Properties();
        data.setProperty("type", DatabaseType.ORACLE.name());
        data.setProperty("port", Integer.toString(port));
        data.setProperty("database", "ADISDB_CHECKPOINT_OWNER");
        data.setProperty("user", "ADISDB_CHECKPOINT_OWNER");
        data.setProperty("driver", driver.toString());
        data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
        try (var owner = JdbcSession.open(crashTarget(data), ownerPassword.toCharArray())) {
            var connection = owner.connection();
            String version = connection.getMetaData().getDatabaseProductVersion();
            require(version.contains("23.26.4") && version.contains("Oracle AI Database 26ai Free")
                            && "FREEPDB1".equals(StoredObjectService.scalar(connection, "SELECT SYS_CONTEXT('USERENV','CON_NAME') FROM dual"))
                            && marker.equals(StoredObjectService.scalar(connection, "SELECT token FROM CHECKPOINT_FIXTURE_MARKER")),
                    "The isolated Oracle Free 23.26.4 fixture was not verified");
            System.out.println("Verified Oracle PDB fixture · " + version.replace('\n', ' ')
                    + " · JDBC " + connection.getMetaData().getDriverVersion());
            data.setProperty("port", Integer.toString(writerPort(port, directory.toAbsolutePath().getParent(), data)));
            data.setProperty("user", "ADISDB_CHECKPOINT_WRITER");
            verifyAbruptExit(connection, Files.createDirectory(directory), data, writerPassword, false);
        }
    }

    private static void verifyEmbeddedAbruptExit(Path h2Driver) throws Exception {
        Path root = Files.createTempDirectory("adisdb-embedded-crash-");
        try {
            String sqliteDriver = crashDriver(DatabaseType.SQLITE);
            for (var type : List.of(DatabaseType.H2, DatabaseType.SQLITE)) {
                Path directory = Files.createDirectory(root.resolve(type.name()));
                Path file = directory.resolve("target.sqlite");
                boolean sqlite = type == DatabaseType.SQLITE;
                String namespace = sqlite ? "main" : "PUBLIC";
                if (sqlite) Files.createFile(file);
                var data = new java.util.Properties();
                data.setProperty("type", type.name());
                data.setProperty("port", "0");
                data.setProperty("database", namespace);
                data.setProperty("sessionDatabase", sqlite ? file.toString() : namespace);
                data.setProperty("user", sqlite ? "" : "sa");
                data.setProperty("jdbcUrl", sqlite ? "jdbc:sqlite:" + file
                        : "jdbc:h2:file:" + directory.resolve("target").toString().replace('\\', '/') + ";WRITE_DELAY=0");
                data.setProperty("driver", sqlite ? sqliteDriver : h2Driver.toString());
                data.setProperty("sqliteDriver", sqliteDriver);
                try (var owner = JdbcSession.open(crashTarget(data), new char[0])) {
                    System.out.println("Verified " + type + " temporary file · " + owner.connection().getMetaData().getDatabaseProductVersion()
                            + " · JDBC " + owner.connection().getMetaData().getDriverVersion());
                    verifyAbruptExit(owner.connection(), directory, data, "", false);
                }
            }
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void verifyAbruptExit(java.sql.Connection connection, Path directory, java.util.Properties data,
                                         String password, boolean createDatabase) throws Exception {
        DatabaseType type = DatabaseType.valueOf(data.getProperty("type"));
        boolean sqlServer = type == DatabaseType.SQLSERVER;
        boolean oracle = type == DatabaseType.ORACLE;
        boolean mysqlFamily = type == DatabaseType.MYSQL || type == DatabaseType.MARIADB;
        boolean restrictedMysql = type == DatabaseType.MARIADB || Boolean.parseBoolean(data.getProperty("restrictedMysql"));
        boolean postgres = type == DatabaseType.POSTGRESQL;
        boolean network = data.containsKey("cutMarker");
        boolean concurrentWrite = type != DatabaseType.H2 && type != DatabaseType.SQLITE;
        var scenario = CrashScenario.configured(network);
        data.setProperty("crashBatch", Integer.toString(scenario.batch()));
        data.setProperty("failurePoint", scenario.point().name());
        String database = data.getProperty("database");
        String sessionDatabase = data.getProperty("sessionDatabase", database);
        data.setProperty("marker", java.util.UUID.randomUUID().toString());
        var source = crashSource(directory, data, true);
        Files.createFile(directory.resolve("source.sqlite"));
        String writerPassword = password;
        String parentTable = upperCaseFixtureNames(type) ? "CRASH_PARENT" : "crash_parent";
        String childTable = crashSeed(data).name();
        try (var sql = connection.createStatement();
             JdbcSession seed = JdbcSession.open(crashSource(directory, data, false), new char[0]); var origin = seed.connection().createStatement()) {
            if (createDatabase) sql.execute("CREATE DATABASE " + database);
            if (sqlServer || mysqlFamily) connection.setCatalog(database);
            String prefix = sqlServer ? "dbo." : "";
            sql.execute("CREATE TABLE " + prefix + "ADISDB_CRASH_MARKER (TOKEN VARCHAR(36) NOT NULL)");
            try (var marker = connection.prepareStatement("INSERT INTO " + prefix + "ADISDB_CRASH_MARKER VALUES (?)")) {
                marker.setString(1, data.getProperty("marker"));
                marker.executeUpdate();
            }
            for (var target : List.of(sql, origin)) {
                String schema = target == sql ? prefix : "";
                target.execute("CREATE TABLE " + schema + parentTable + " (TENANT INT, ID INT, PRIMARY KEY(TENANT,ID))");
                target.execute("CREATE TABLE " + schema + childTable + " (TENANT INT, ID INT, PID INT, PRIMARY KEY(TENANT,ID), "
                        + "CHECK (ID > 0), FOREIGN KEY(TENANT,PID) REFERENCES " + schema + parentTable + "(TENANT,ID))");
                target.execute("CREATE INDEX ix_crash_child_parent ON " + schema + childTable + "(TENANT,PID)");
            }
            String rows = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<" + scenario.rows() + ") ";
            origin.execute(rows + "INSERT INTO " + parentTable + " SELECT i%3,i FROM n");
            origin.execute(rows + "INSERT INTO " + childTable + " SELECT i%3,i,i FROM n");
            if (sqlServer) {
                writerPassword = "QA1!" + java.util.UUID.randomUUID();
                sql.execute("CREATE LOGIN adisdb_crash_writer WITH PASSWORD = '" + writerPassword + "'");
                sql.execute("CREATE USER adisdb_crash_writer FOR LOGIN adisdb_crash_writer WITH DEFAULT_SCHEMA = dbo");
                sql.execute("GRANT SELECT ON dbo.ADISDB_CRASH_MARKER TO adisdb_crash_writer");
                sql.execute("GRANT SELECT, INSERT ON dbo.crash_parent TO adisdb_crash_writer");
                sql.execute("GRANT SELECT, INSERT ON dbo.crash_child TO adisdb_crash_writer");
                data.setProperty("user", "adisdb_crash_writer");
            }
            if (oracle) {
                sql.execute("GRANT SELECT ON ADISDB_CRASH_MARKER TO ADISDB_CHECKPOINT_WRITER");
                sql.execute("GRANT SELECT, INSERT ON crash_parent TO ADISDB_CHECKPOINT_WRITER");
                sql.execute("GRANT SELECT, INSERT ON crash_child TO ADISDB_CHECKPOINT_WRITER");
            }
            if (restrictedMysql) {
                writerPassword = java.util.UUID.randomUUID().toString();
                sql.execute("CREATE USER 'adisdb_crash_writer'@'127.0.0.1' IDENTIFIED BY '" + writerPassword + "'");
                sql.execute("GRANT SELECT ON " + database + ".ADISDB_CRASH_MARKER TO 'adisdb_crash_writer'@'127.0.0.1'");
                for (String table : List.of(parentTable, childTable))
                    sql.execute("GRANT SELECT, INSERT ON " + database + "." + table + " TO 'adisdb_crash_writer'@'127.0.0.1'");
                data.setProperty("user", "adisdb_crash_writer");
            }
            if (postgres) {
                writerPassword = java.util.UUID.randomUUID().toString();
                sql.execute("CREATE ROLE adisdb_crash_writer LOGIN NOINHERIT PASSWORD '" + writerPassword + "'");
                sql.execute("GRANT SELECT ON public.ADISDB_CRASH_MARKER TO adisdb_crash_writer");
                sql.execute("GRANT SELECT, INSERT ON public.crash_parent, public.crash_child TO adisdb_crash_writer");
                data.setProperty("user", "adisdb_crash_writer");
            }
        }
        com.nexodb.util.AtomicProperties.write(directory.resolve("fixture.properties"), data);
        var target = crashTarget(data);
        if (postgres) {
            try (var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                var session = writer.connection();
                require("off".equals(StoredObjectService.scalar(session, "SHOW is_superuser"))
                                && "f".equals(StoredObjectService.scalar(session,
                                        "SELECT has_schema_privilege(current_user, 'public', 'CREATE')"))
                                && "5".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM "
                                        + "information_schema.role_table_grants WHERE grantee=current_user AND table_schema='public' "
                                        + "AND privilege_type IN ('SELECT','INSERT') AND is_grantable='NO'")),
                        "The PostgreSQL writer has permissions outside the synthetic tables");
                verifyPostgresColumnCase(connection, source, writer, data);
            }
        }
        if (restrictedMysql) {
            try (var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                var privileges = " FROM information_schema.";
                require("0".equals(StoredObjectService.scalar(writer.connection(),
                                "SELECT COUNT(*)" + privileges + "USER_PRIVILEGES WHERE PRIVILEGE_TYPE <> 'USAGE'"))
                                && "0".equals(StoredObjectService.scalar(writer.connection(),
                                        "SELECT COUNT(*)" + privileges + "SCHEMA_PRIVILEGES"))
                                && "5".equals(StoredObjectService.scalar(writer.connection(),
                                        "SELECT COUNT(*)" + privileges + "TABLE_PRIVILEGES"))
                                && "5".equals(StoredObjectService.scalar(writer.connection(),
                                        "SELECT COUNT(*)" + privileges + "TABLE_PRIVILEGES WHERE TABLE_SCHEMA='" + database
                                                + "' AND PRIVILEGE_TYPE IN ('SELECT','INSERT') AND IS_GRANTABLE='NO'")),
                        "The MySQL/MariaDB writer has permissions outside the synthetic tables");
            }
        }
        if (sqlServer) {
            try (var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                require("0".equals(StoredObjectService.scalar(writer.connection(), "SELECT IS_SRVROLEMEMBER('sysadmin')"))
                                && "0".equals(StoredObjectService.scalar(writer.connection(),
                                        "SELECT HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'CREATE TABLE')")),
                        "The SQL Server writer has administrative permissions");
            }
        }
        if (oracle) {
            try (var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                var session = writer.connection();
                require("ADISDB_CHECKPOINT_WRITER".equals(StoredObjectService.scalar(session, "SELECT USER FROM dual"))
                                && "1".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM SESSION_PRIVS WHERE PRIVILEGE='CREATE SESSION'"))
                                && "0".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM SESSION_PRIVS WHERE PRIVILEGE<>'CREATE SESSION'"))
                                && "0".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM USER_ROLE_PRIVS"))
                                && "5".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM USER_TAB_PRIVS_RECD "
                                        + "WHERE OWNER='ADISDB_CHECKPOINT_OWNER'"))
                                && "0".equals(StoredObjectService.scalar(session, "SELECT COUNT(*) FROM USER_TAB_PRIVS_RECD "
                                        + "WHERE OWNER='ADISDB_CHECKPOINT_OWNER' AND (GRANTABLE<>'NO' OR NOT ("
                                        + "(TABLE_NAME='ADISDB_CRASH_MARKER' AND PRIVILEGE='SELECT') OR "
                                        + "(TABLE_NAME IN ('CRASH_PARENT','CRASH_CHILD') AND PRIVILEGE IN ('SELECT','INSERT'))))")),
                        "The Oracle writer has permissions outside the synthetic tables");
            }
        }
        if (type == DatabaseType.H2 || type == DatabaseType.SQLITE) connection.close();
        String launcher = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new ProcessBuilder(launcher, "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                "-cp", System.getProperty("java.class.path"),
                SandboxProvidersTest.class.getName(), "--crash-writer", directory.toString()).inheritIO();
        command.environment().remove("MSSQL_SA_PASSWORD");
        command.environment().remove("SQLCMDPASSWORD");
        command.environment().remove("ADISDB_CHECKPOINT_OWNER_PASSWORD");
        command.environment().remove("ADISDB_CHECKPOINT_WRITER_PASSWORD");
        command.environment().remove("ORACLE_PASSWORD");
        command.environment().remove("ADISDB_MARIA_EDITOR_PASSWORD");
        command.environment().remove("ADISDB_NATIVE_QA_PASSWORD");
        command.environment().put("ADISDB_LAB_CRASH_PASSWORD", writerPassword);
        Process child = command.start();
        try {
            require(child.waitFor(120, java.util.concurrent.TimeUnit.SECONDS), "The interrupted writer did not exit");
            require(child.exitValue() == (network ? 0 : 73), "Unexpected child exit code " + child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
        Path checkpoint;
        try (var files = Files.list(directory.resolve("journal"))) {
            checkpoint = files.filter(file -> file.toString().endsWith(".properties")).findFirst().orElseThrow();
        }
        var pending = com.nexodb.util.AtomicProperties.read(checkpoint);
        require((network ? "FAILED" : "RUNNING").equals(pending.getProperty("result"))
                        && Integer.toString(scenario.pending()).equals(pending.getProperty("0.pendingCommit", "0"))
                        && Integer.toString(scenario.acknowledged()).equals(pending.getProperty("0.confirmed"))
                        && (!network || pending.getProperty("sqlState", "").startsWith("08")),
                "The commit did not leave the expected pending checkpoint");
        boolean stress = Boolean.getBoolean("adisdb.test.checkpoint.concurrentStress");
        if (stress) {
            require(network && (postgres || mysqlFamily), "Stress requires a disposable PostgreSQL or MySQL-family TCP fixture");
            verifyBlockedRetry(connection, source, target, writerPassword, data, directory, scenario);
        }
        long recoveryStarted = System.nanoTime();
        var lookups = new LookupSamples();
        try (var pressure = stress ? new RecoveryReadPressure(target, writerPassword, postgres) : null) {
            try (var reader = JdbcSession.open(source, new char[0]); var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                JdbcDatabaseContext.selectTaskTarget(writer, sessionDatabase);
                require(Integer.toString(scenario.committed()).equals(
                        StoredObjectService.scalar(writer.connection(), "SELECT COUNT(*) FROM crash_parent")),
                        "The actual committed rows do not match the failure point");
                require("0".equals(StoredObjectService.scalar(writer.connection(), "SELECT COUNT(*) FROM crash_child")),
                        "Child rows were written before the process exited");
                var plan = RelatedTablePlan.read(reader, crashSeed(data), false);
                var otherWriter = new AtomicBoolean();
                var destination = lookups.measure(writer);
                var result = RelatedRowTransfer.runCheckpointed(reader, destination, database, plan, List.of(),
                        directory.resolve("journal"), () -> false, message -> {
                            if (concurrentWrite && message.startsWith(com.nexodb.util.I18n.tr("Lote confirmado"))
                                    && otherWriter.compareAndSet(false, true)) {
                                try (var concurrent = connection.createStatement()) {
                                    concurrent.executeUpdate("INSERT INTO crash_parent(TENANT,ID) VALUES(99,900)");
                                } catch (java.sql.SQLException failed) { throw new IllegalStateException(failed); }
                            }
                        });
                require(checkpoint.equals(result.file()), "The reopened transfer selected another checkpoint");
                require(!result.incomplete() && result.tables().stream().mapToLong(RelatedRowTransfer.Comparison::inserted).sum()
                                == scenario.rows() * 2L - scenario.committed(),
                        "The reopened transfer recovered the wrong number of rows");
                if (concurrentWrite) {
                    require(otherWriter.get() && result.tables().stream().mapToLong(RelatedRowTransfer.Comparison::extra).sum() == 1
                                    && "1".equals(StoredObjectService.scalar(writer.connection(),
                                            "SELECT COUNT(*) FROM crash_parent WHERE TENANT=99 AND ID=900")),
                            "The independent writer's row was not preserved and reported");
                }
                require(Integer.toString(scenario.rows()).equals(StoredObjectService.scalar(writer.connection(),
                        "SELECT COUNT(*) FROM crash_child c JOIN crash_parent p ON c.TENANT=p.TENANT AND c.PID=p.ID")),
                        "The recovered composite relationships are incomplete");
            }
            var recovered = com.nexodb.util.AtomicProperties.read(checkpoint);
            require("COMPLETE".equals(recovered.getProperty("result"))
                            && Integer.toString(scenario.pending()).equals(recovered.getProperty("0.unacknowledged")),
                    "The reopened transfer did not reconcile the unacknowledged commit");
            try (var reader = JdbcSession.open(source, new char[0]); var writer = JdbcSession.open(target, writerPassword.toCharArray())) {
                JdbcDatabaseContext.selectTaskTarget(writer, sessionDatabase);
                var replay = RelatedRowTransfer.runCheckpointed(reader, lookups.measure(writer), database,
                        RelatedTablePlan.read(reader, crashSeed(data), false), List.of(),
                        directory.resolve("journal"), () -> false, ignored -> {});
                require(!replay.incomplete()
                                && replay.tables().stream().allMatch(table -> table.inserted() == 0 && table.matching() == scenario.rows()),
                        "Repeating reconciliation did not preserve every row exactly once");
                verifyCrashConstraints(writer.connection());
            }
            if (Boolean.getBoolean("adisdb.test.checkpoint.requireGrouped")) {
                require(lookups.grouped > 0 && lookups.times.size() <= scenario.rows() * 2L / 5,
                        "The recovery fell back to looking up each key separately");
            }
            if (Boolean.getBoolean("adisdb.test.checkpoint.requireCompact"))
                require(lookups.compactInserts > 0 && lookups.jdbcInsertBatches == 0,
                        "The recovery did not use a single INSERT per group");
            System.out.printf(java.util.Locale.ROOT,
                    "%s %s · batch %d %s · %d committed, %d resumed, %d relations, zero duplicate inserts on replay"
                            + " · %.2f s recovery and replay · heap pool peaks %d MiB · %d key lookups, %d grouped, lookup p95 %.2f ms"
                            + " · %d multi-row inserts, %d JDBC insert batches%n",
                    network ? "Native TCP recovery with concurrent write:" : "Native process recovery:",
                    type, scenario.batch(), scenario.point(), scenario.committed(), scenario.rows() * 2L - scenario.committed(),
                    scenario.rows(), (System.nanoTime() - recoveryStarted) / 1_000_000_000.0,
                    java.lang.management.ManagementFactory.getMemoryPoolMXBeans().stream()
                            .filter(pool -> pool.getType() == java.lang.management.MemoryType.HEAP)
                            .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum() / (1024 * 1024),
                    lookups.times.size(), lookups.grouped, lookups.p95Millis(), lookups.compactInserts, lookups.jdbcInsertBatches);
        }
    }

    private static final class RecoveryReadPressure implements AutoCloseable {
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final java.util.concurrent.FutureTask<List<Long>> task;
        private final Thread thread;

        RecoveryReadPressure(ConnectionProfile target, String password, boolean postgres) {
            task = new java.util.concurrent.FutureTask<>(() -> {
                var timings = new java.util.ArrayList<Long>();
                try (var reader = JdbcSession.open(ScheduledMigration.access(target, true), password.toCharArray())) {
                    while (running.get()) {
                        long start = System.nanoTime();
                        try (var statement = reader.connection().createStatement()) {
                            statement.setQueryTimeout(5);
                            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM crash_parent")) {
                                require(rows.next() && rows.getLong(1) >= 0, "Concurrent count failed");
                            }
                        }
                        timings.add(System.nanoTime() - start);
                        if (timings.size() % 8 == 1) {
                            try (var tables = reader.connection().getMetaData().getTables(
                                    reader.connection().getCatalog(), postgres ? "public" : null,
                                    "crash_parent", new String[]{"TABLE"})) {
                                require(tables.next(), "Catalog lost the source of the concurrent query");
                            }
                        }
                        Thread.sleep(500);
                    }
                }
                return timings;
            });
            thread = new Thread(task, "checkpoint-concurrent-catalog-and-query");
            thread.setDaemon(true);
            thread.start();
        }

        @Override public void close() throws Exception {
            running.set(false);
            List<Long> times;
            try {
                times = task.get(8, java.util.concurrent.TimeUnit.SECONDS);
            } finally {
                if (!task.isDone()) thread.interrupt();
            }
            require(times.size() >= 20, "The recovery did not sustain at least 20 concurrent query samples");
            times.sort(Long::compareTo);
            System.out.printf(java.util.Locale.ROOT,
                    "Recovery load: %d concurrent queries with periodic catalog reads · query p95 %.2f ms%n",
                    times.size(), times.get((int) Math.ceil(times.size() * .95) - 1) / 1_000_000.0);
        }
    }

    private static void verifyBlockedRetry(java.sql.Connection locker, ConnectionProfile source, ConnectionProfile target,
                                            String password, java.util.Properties data, Path directory, CrashScenario scenario)
            throws Exception {
        boolean postgres = target.type() == DatabaseType.POSTGRESQL;
        var times = new java.util.ArrayList<Long>();
        var cancellations = new java.util.ArrayList<Long>();
        try (var observer = JdbcSession.open(target, password.toCharArray())) {
            if (postgres) locker.setAutoCommit(false);
            try (var lock = locker.createStatement()) {
                lock.execute(postgres ? "LOCK TABLE crash_parent IN SHARE MODE" : "LOCK TABLES crash_parent READ");
                for (int attempt = 0; attempt < 2; attempt++) {
                    var started = new java.util.concurrent.CountDownLatch(1);
                    var cancelled = new SqlTransferControl();
                    var worker = new java.util.concurrent.FutureTask<Void>(() -> {
                        try (var reader = JdbcSession.open(source, new char[0]);
                             var writer = JdbcSession.open(target, password.toCharArray())) {
                            var watched = new LookupSamples(started).measure(writer);
                            var plan = RelatedTablePlan.read(reader, crashSeed(data), false);
                            try {
                                RelatedRowTransfer.runCheckpointed(reader, watched, data.getProperty("database"), plan,
                                        List.of(), directory.resolve("journal"), cancelled, ignored -> {});
                                throw new AssertionError("A blocked transfer finished without cancellation");
                            } catch (java.sql.SQLException failure) {
                                require(cancelled.cancelled() && failure.getMessage().contains("Registro de avance"),
                                        "Unexpected error during the blocked retry: " + failure.getMessage());
                            }
                        }
                        return null;
                    });
                    var thread = new Thread(worker, "checkpoint-blocked-retry");
                    thread.setDaemon(true);
                    thread.start();
                    try {
                        require(started.await(20, java.util.concurrent.TimeUnit.SECONDS), "The retry did not reach an INSERT");
                        for (int query = 0; query < 20; query++) {
                            long start = System.nanoTime();
                            try (var read = observer.connection().createStatement()) {
                                read.setQueryTimeout(5);
                                try (var rows = read.executeQuery("SELECT COUNT(*) FROM crash_parent")) {
                                    require(rows.next() && rows.getInt(1) == scenario.committed(), "A cancelled retry changed confirmed rows");
                                }
                            }
                            times.add(System.nanoTime() - start);
                        }
                        boolean tableVisible = false;
                        try (var tables = observer.connection().getMetaData().getTables(
                                observer.connection().getCatalog(), postgres ? "public" : null, "crash_parent",
                                new String[]{"TABLE"})) {
                            while (tables.next()) tableVisible |= "crash_parent".equals(tables.getString("TABLE_NAME"));
                        }
                        require(tableVisible && !worker.isDone(), "Catalog read failed or the write lock did not block the retry");
                        long start = System.nanoTime();
                        cancelled.cancelInBackground();
                        worker.get(8, java.util.concurrent.TimeUnit.SECONDS);
                        cancellations.add(System.nanoTime() - start);
                    } finally {
                        if (!worker.isDone()) cancelled.cancelInBackground();
                    }
                    try (var reports = Files.list(directory.resolve("journal"))) {
                        var report = reports.filter(path -> path.toString().endsWith(".properties")).findFirst().orElseThrow();
                        var stopped = com.nexodb.util.AtomicProperties.read(report);
                        require("CANCELLED".equals(stopped.getProperty("result"))
                                        && Integer.toString(scenario.acknowledged()).equals(stopped.getProperty("0.confirmed"))
                                        && Integer.toString(scenario.pending()).equals(stopped.getProperty("0.unacknowledged")),
                                "Cancellation lost the confirmed or unacknowledged batch");
                    }
                }
            } finally {
                if (postgres) {
                    locker.rollback();
                    locker.setAutoCommit(true);
                } else {
                    try (var unlock = locker.createStatement()) { unlock.execute("UNLOCK TABLES"); }
                }
            }
        }
        times.sort(Long::compareTo);
        System.out.printf(java.util.Locale.ROOT,
                "%s combined stress: two blocked retries cancelled, catalog read while blocked, 40 concurrent queries"
                        + " · query p95 %.2f ms · cancellation %.2f / %.2f ms%n",
                target.type(), times.get(37) / 1_000_000.0, cancellations.get(0) / 1_000_000.0, cancellations.get(1) / 1_000_000.0);
    }

    private static final class LookupSamples {
        private final java.util.ArrayList<Long> times = new java.util.ArrayList<>();
        private int grouped;
        private int compactInserts;
        private int jdbcInsertBatches;
        private final java.util.concurrent.CountDownLatch insertStarted;

        private LookupSamples() { this(null); }
        private LookupSamples(java.util.concurrent.CountDownLatch insertStarted) { this.insertStarted = insertStarted; }

        JdbcSession measure(JdbcSession original) throws Exception {
            var connection = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{java.sql.Connection.class}, (proxy, method, arguments) -> {
                        Object result = invoke(original.connection(), method, arguments);
                        if (result instanceof java.sql.PreparedStatement statement && method.getName().equals("prepareStatement")
                                && arguments[0] instanceof String sql && sql.toUpperCase(java.util.Locale.ROOT).contains("CRASH_")) {
                            if (sql.startsWith("SELECT ") && sql.contains("=?"))
                                return measure(statement, sql.contains(" UNION ALL "));
                            if (sql.startsWith("INSERT ")) return measureInsert(statement, sql.contains("), ("));
                        }
                        return result;
                    });
            var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, java.sql.Connection.class,
                    java.net.URLClassLoader.class);
            constructor.setAccessible(true);
            return constructor.newInstance(original.endpointProfile(), connection, null);
        }

        private java.sql.PreparedStatement measure(java.sql.PreparedStatement statement, boolean batch) {
            return (java.sql.PreparedStatement) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{java.sql.PreparedStatement.class}, (proxy, method, arguments) -> {
                        if (!method.getName().equals("executeQuery")) return invoke(statement, method, arguments);
                        long start = System.nanoTime();
                        Object result = invoke(statement, method, arguments);
                        times.add(System.nanoTime() - start);
                        if (batch) grouped++;
                        return result;
                    });
        }

        private java.sql.PreparedStatement measureInsert(java.sql.PreparedStatement statement, boolean compact) {
            return (java.sql.PreparedStatement) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{java.sql.PreparedStatement.class}, (proxy, method, arguments) -> {
                        if (insertStarted != null && (method.getName().equals("executeUpdate") || method.getName().equals("executeBatch")))
                            insertStarted.countDown();
                        Object result = invoke(statement, method, arguments);
                        if (compact && method.getName().equals("executeUpdate")) compactInserts++;
                        if (method.getName().equals("executeBatch")) jdbcInsertBatches++;
                        return result;
                    });
        }

        private double p95Millis() {
            if (times.isEmpty()) return 0;
            times.sort(Long::compareTo);
            return times.get((int) Math.ceil(times.size() * .95) - 1) / 1_000_000.0;
        }

        private static Object invoke(Object receiver, java.lang.reflect.Method method, Object[] arguments) throws Throwable {
            try { return method.invoke(receiver, arguments); }
            catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
        }
    }

    private static void verifyCrashConstraints(java.sql.Connection connection) throws java.sql.SQLException {
        connection.setAutoCommit(true);
        try (var sql = connection.createStatement()) {
            for (String values : List.of("(0,-1,3)", "(0,50001,50001)")) {
                try {
                    sql.executeUpdate("INSERT INTO crash_child(TENANT, ID, PID) VALUES " + values);
                    throw new AssertionError("The recovered table accepted an invalid CHECK or foreign key");
                } catch (java.sql.SQLException expected) {
                    String state = expected.getSQLState();
                    require((state != null && state.startsWith("23")) || expected.getErrorCode() == 19
                                    || expected.getErrorCode() == 3819 || expected.getErrorCode() == 4025,
                            "Expected a data integrity error, got " + state + " / " + expected.getErrorCode());
                }
            }
        }
    }

    private static void verifyPostgresColumnCase(java.sql.Connection admin, ConnectionProfile source,
                                                 JdbcSession writer, java.util.Properties data) throws Exception {
        try (var reader = JdbcSession.open(source, new char[0]); var ddl = admin.createStatement()) {
            var plan = RelatedTablePlan.read(reader, crashSeed(data), false);
            var automatic = RelatedRowTransfer.columnsToReview(reader, writer, "public", plan, List.of());
            require(automatic.stream().filter(column -> column.source().equals("TENANT") && column.target().equals("tenant"))
                    .count() == 2, "PostgreSQL column folding was lost");

            ddl.execute("ALTER TABLE public.crash_parent ADD COLUMN \"Tenant\" INT");
            try {
                RelatedRowTransfer.reviewedColumns(reader, writer, "public", plan, List.of(), RelatedMigrationRecipe.Mode.CHECKPOINTED);
                throw new AssertionError("Accepted ambiguous PostgreSQL column names");
            } catch (java.sql.SQLException rejected) {
                require(rejected.getMessage().contains(com.nexodb.util.I18n.tr("Selecciona una columna de destino con su nombre exacto")),
                        rejected.getMessage());
            }
            RelatedRowTransfer.reviewedColumns(reader, writer, "public", plan, automatic, RelatedMigrationRecipe.Mode.CHECKPOINTED);
            require("0".equals(StoredObjectService.scalar(writer.connection(), "SELECT COUNT(*) FROM public.crash_parent")),
                    "Review modified the destination");
            ddl.execute("ALTER TABLE public.crash_parent DROP COLUMN \"Tenant\"");
        }
    }

    private static String crashDriver(DatabaseType type) throws Exception {
        String key = "adisdb.test." + type.name().toLowerCase(java.util.Locale.ROOT) + ".driver";
        String override = System.getProperty(key, "");
        if (!override.isBlank()) return Path.of(override).toRealPath().toString();
        var profile = new ConnectionProfile("lab-driver", "lab-driver", type, "", 0, "", "", "", "", "", false);
        var available = JdbcSession.resolveDriver(profile);
        return (available == null ? DriverDownloadService.ensureDownloaded(type, null) : available)
                .toPath().toRealPath().toString();
    }

    private static void crashWriter(Path directory) throws Exception {
        var data = com.nexodb.util.AtomicProperties.read(directory.resolve("fixture.properties"));
        var source = crashSource(directory, data, true);
        var target = crashTarget(data);
        Path cutMarker = data.containsKey("cutMarker") ? Path.of(data.getProperty("cutMarker")) : null;
        int interruptedBatch = Integer.parseInt(data.getProperty("crashBatch", "1"));
        var point = FailurePoint.valueOf(data.getProperty("failurePoint"));
        var commits = new java.util.concurrent.atomic.AtomicInteger();
        try (var reader = JdbcSession.open(source, new char[0]);
             var owner = JdbcSession.open(target, System.getenv("ADISDB_LAB_CRASH_PASSWORD").toCharArray());
             var pin = ManagedConnection.pin(owner.connection())) {
            if (target.type() == DatabaseType.ORACLE)
                JdbcDatabaseContext.selectTaskTarget(owner, data.getProperty("database"));
            require(data.getProperty("marker").equals(StoredObjectService.scalar(owner.connection(),
                    "SELECT TOKEN FROM ADISDB_CRASH_MARKER")), "The writer did not verify the disposable target");
            var proxy = (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(SandboxProvidersTest.class.getClassLoader(),
                    new Class<?>[]{java.sql.Connection.class}, (instance, method, arguments) -> {
                        try {
                            boolean interrupt = method.getName().equals("commit") && commits.incrementAndGet() == interruptedBatch;
                            if (interrupt && point == FailurePoint.BEFORE_COMMIT) Runtime.getRuntime().halt(73);
                            if (interrupt && cutMarker != null) Files.createFile(cutMarker);
                            Object result = method.invoke(owner.connection(), arguments);
                            if (interrupt && cutMarker == null) Runtime.getRuntime().halt(73);
                            if (point == FailurePoint.BATCH_WRITTEN
                                    && result instanceof java.sql.PreparedStatement statement
                                    && method.getName().equals("prepareStatement") && ((String) arguments[0]).startsWith("INSERT ")) {
                                return haltAfterBatch(statement, () -> commits.get() == interruptedBatch - 1);
                            }
                            return result;
                        } catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                    });
            var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, java.sql.Connection.class,
                    java.net.URLClassLoader.class);
            constructor.setAccessible(true);
            try (var destination = constructor.newInstance(owner.endpointProfile(), proxy, null)) {
                RelatedRowTransfer.runCheckpointed(reader, destination, data.getProperty("database"),
                        RelatedTablePlan.read(reader, crashSeed(data), false), List.of(), directory.resolve("journal"),
                        () -> false, ignored -> {});
                throw new AssertionError("The writer did not stop at the requested boundary");
            } catch (java.sql.SQLException interrupted) {
                if (cutMarker == null || Files.exists(cutMarker) || interrupted.getSQLState() == null
                        || !interrupted.getSQLState().startsWith("08")) throw interrupted;
                System.out.println("JDBC confirmed a broken connection · " + interrupted.getSQLState());
            }
        }
    }

    private static java.sql.PreparedStatement haltAfterBatch(java.sql.PreparedStatement statement,
                                                              java.util.function.BooleanSupplier interrupt) {
        return (java.sql.PreparedStatement) java.lang.reflect.Proxy.newProxyInstance(SandboxProvidersTest.class.getClassLoader(),
                new Class<?>[]{java.sql.PreparedStatement.class}, (instance, method, arguments) -> {
                    try {
                        Object result = method.invoke(statement, arguments);
                        if ((method.getName().equals("executeBatch") || method.getName().equals("executeUpdate"))
                                && interrupt.getAsBoolean())
                            Runtime.getRuntime().halt(73);
                        return result;
                    } catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                });
    }

    private static ConnectionProfile crashSource(Path directory, java.util.Properties data, boolean readOnly) {
        Path file = directory.resolve("source.sqlite");
        return new ConnectionProfile("crash-source", "crash-source", DatabaseType.SQLITE, "", 0, file.toString(), "",
                "jdbc:sqlite:" + file, DatabaseType.SQLITE.driverClass(), data.getProperty("sqliteDriver"), readOnly);
    }

    private static ConnectionProfile crashTarget(java.util.Properties data) {
        var type = DatabaseType.valueOf(data.getProperty("type"));
        boolean sqlServer = type == DatabaseType.SQLSERVER;
        int port = Integer.parseInt(data.getProperty("port"));
        String db = data.getProperty("database");
        String url = switch (type) {
            case SQLSERVER -> "jdbc:sqlserver://127.0.0.1:" + port + ";databaseName=" + db
                    + ";encrypt=false;trustServerCertificate=true"
                    + (data.containsKey("cutMarker") ? ";connectRetryCount=0" : "");
            case ORACLE -> "jdbc:oracle:thin:@//127.0.0.1:" + port + "/FREEPDB1";
            case MARIADB -> "jdbc:mariadb://127.0.0.1:" + port + "/" + db + "?sslMode=disable";
            default -> "jdbc:mysql://127.0.0.1:" + port + "/" + db + "?useSSL=false&allowPublicKeyRetrieval=true";
        };
        return new ConnectionProfile("crash-target", "crash-target", type, "127.0.0.1", port, data.getProperty("sessionDatabase", db),
                data.getProperty("user", sqlServer ? "sa" : "adisdb_lab"), data.getProperty("jdbcUrl", url),
                type.driverClass(), data.getProperty("driver"), false);
    }

    private static void verifyMysqlFamilyFixtureAbruptExit(DatabaseType type, int port, Path lab, Path driver,
                                                           Path directory) throws Exception {
        require(port > 1024 && port <= 65535 && port != 3306 && port != 3307
                        && lab.getFileName().toString().startsWith("adisdb-maria-editor-"),
                "Expected disposable MySQL/MariaDB fixture");
        String password = System.getenv("ADISDB_MARIA_EDITOR_PASSWORD");
        require(password != null && !password.isBlank(), "Missing MySQL/MariaDB fixture credential");
        boolean mysql = type == DatabaseType.MYSQL;
        String protocol = mysql ? "jdbc:mysql://" : "jdbc:mariadb://";
        String tls = mysql ? "?sslMode=REQUIRED" : "?sslMode=disable";
        String url = protocol + "127.0.0.1:" + port + "/" + tls;
        var profile = new ConnectionProfile("mysql-family-fixture", "MySQL/MariaDB crash fixture", type, "127.0.0.1", port,
                "", mysql ? "adisdb_fixture" : "root", url, type.driverClass(), driver.toString(), false);
        try (var owner = JdbcSession.open(profile, password.toCharArray())) {
            var connection = owner.connection();
            require(Files.isSameFile(lab.resolve("data"), Path.of(StoredObjectService.scalar(connection, "SELECT @@datadir")))
                    && StoredObjectService.scalar(connection, "SELECT VERSION()").contains("MariaDB") != mysql,
                    "The isolated MySQL/MariaDB instance was not verified");
            var data = new java.util.Properties();
            data.setProperty("type", type.name());
            int writerPort = writerPort(port, lab, data);
            data.setProperty("port", Integer.toString(writerPort));
            data.setProperty("database", "adisdb_crash_qa");
            boolean rewrite = mysql && Boolean.getBoolean("adisdb.test.checkpoint.mysqlRewrite");
            data.setProperty("jdbcUrl", protocol + "127.0.0.1:" + writerPort + "/adisdb_crash_qa" + tls
                    + (rewrite ? "&rewriteBatchedStatements=true" : ""));
            data.setProperty("restrictedMysql", "true");
            data.setProperty("driver", driver.toString());
            data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
            System.out.println("Verified " + type + " fixture · " + connection.getMetaData().getDatabaseProductVersion()
                    + " · JDBC " + connection.getMetaData().getDriverVersion()
                    + (rewrite ? " · rewriteBatchedStatements=true" : ""));
            verifyAbruptExit(connection, Files.createDirectory(directory), data, "", true);
        }
    }

    private static void verifyPostgresFixtureAbruptExit(int port, Path lab, Path driver, Path directory) throws Exception {
        require(port > 1024 && port <= 65535 && port != 5432 && lab.getFileName().toString().startsWith("adisdb-pg128-"),
                "Expected disposable PostgreSQL fixture");
        String certificate = java.net.URLEncoder.encode(lab.resolve("server.crt").toString(),
                java.nio.charset.StandardCharsets.UTF_8);
        String url = "jdbc:postgresql://localhost:" + port + "/postgres?sslmode=verify-full&sslrootcert=" + certificate;
        String password = System.getenv("ADISDB_NATIVE_QA_PASSWORD");
        require(password != null && !password.isBlank(), "Missing PostgreSQL fixture credential");
        var type = DatabaseType.POSTGRESQL;
        var profile = new ConnectionProfile("postgres-fixture", "PostgreSQL crash fixture", type, "localhost", port,
                "postgres", "qa", url, type.driverClass(), driver.toString(), false);
        try (var owner = JdbcSession.open(profile, password.toCharArray())) {
            var connection = owner.connection();
            require(Files.isSameFile(lab.resolve("data"), Path.of(StoredObjectService.scalar(connection, "SHOW data_directory"))),
                    "The isolated PostgreSQL instance was not verified");
            var data = new java.util.Properties();
            data.setProperty("type", type.name());
            int writerPort = writerPort(port, lab, data);
            data.setProperty("port", Integer.toString(writerPort));
            data.setProperty("database", "public");
            data.setProperty("sessionDatabase", "postgres");
            data.setProperty("driver", driver.toString());
            data.setProperty("jdbcUrl", "jdbc:postgresql://localhost:" + writerPort
                    + "/postgres?sslmode=verify-full&sslrootcert=" + certificate);
            data.setProperty("sqliteDriver", crashDriver(DatabaseType.SQLITE));
            System.out.println("Verified PostgreSQL fixture · " + connection.getMetaData().getDatabaseProductVersion()
                    + " · JDBC " + connection.getMetaData().getDriverVersion());
            verifyAbruptExit(connection, Files.createDirectory(directory), data, "", false);
        }
    }

    private static int writerPort(int directPort, Path lab, java.util.Properties data) {
        int relay = Integer.getInteger("adisdb.test.checkpoint.relayPort", 0);
        if (relay == 0) return directPort;
        require(relay > 1024 && relay <= 65535 && relay != directPort, "Expected a separate loopback relay");
        data.setProperty("cutMarker", lab.resolve("drop-commit-reply").toString());
        return relay;
    }

    private static void verifyCheckpointCopy(MigrationSandboxService.SandboxTarget destination, Path journal) throws Exception {
        var type = destination.type();
        var connection = destination.connection();
        String namespace = switch (type) {
            case SQLITE -> "main";
            case ORACLE -> JdbcDatabaseContext.oracleSchema(connection);
            case SQLSERVER -> "adisdb_checkpoint";
            default -> throw new AssertionError("Unexpected checkpoint target " + type);
        };
        String prefix = type == DatabaseType.SQLSERVER ? "[adisdb_checkpoint].[dbo]." : "";
        String idType = switch (type) {
            case SQLSERVER -> "INT IDENTITY(1,1)";
            case ORACLE -> "NUMBER(10) GENERATED BY DEFAULT AS IDENTITY";
            default -> "INTEGER";
        };
        try (var origin = SandboxProviders.sqliteFile("checkpoint-source").open()) {
            try (var sql = origin.connection().createStatement()) {
                sql.execute("PRAGMA foreign_keys = OFF");
                sql.execute("CREATE TABLE CHECKPOINT_PARENT(TENANT INTEGER NOT NULL, ID INTEGER NOT NULL, PRIMARY KEY(TENANT,ID))");
                sql.execute("CREATE TABLE CHECKPOINT_CHILD(TENANT INTEGER NOT NULL, ID INTEGER NOT NULL, PARENT_ID INTEGER NOT NULL,"
                        + " PRIMARY KEY(TENANT,ID), FOREIGN KEY(TENANT,PARENT_ID) REFERENCES CHECKPOINT_PARENT)");
                String rows = "WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<301) ";
                sql.execute(rows + "INSERT INTO CHECKPOINT_PARENT SELECT n/150,n%150 FROM seq");
                sql.execute(rows + "INSERT INTO CHECKPOINT_CHILD SELECT n/150,n%150,n%150 FROM seq");
            }
            String originalCatalog = connection.getCatalog();
            if (type == DatabaseType.SQLSERVER) {
                try (var sql = connection.createStatement()) { sql.execute("CREATE DATABASE [adisdb_checkpoint]"); }
                connection.setCatalog(namespace);
            }
            try (var sql = connection.createStatement()) {
                String owner = type == DatabaseType.SQLSERVER ? "dbo." : "";
                sql.execute("CREATE TABLE " + owner + "CHECKPOINT_PARENT(TENANT INT NOT NULL, ID " + idType
                        + (type == DatabaseType.SQLITE ? " NOT NULL" : "") + ", PRIMARY KEY(TENANT,ID))");
                sql.execute("CREATE TABLE " + owner + "CHECKPOINT_CHILD(TENANT INT NOT NULL, ID INT NOT NULL, PARENT_ID INT NOT NULL,"
                        + " PRIMARY KEY(TENANT,ID), CONSTRAINT CHECKPOINT_FK FOREIGN KEY(TENANT,PARENT_ID) REFERENCES "
                        + owner + "CHECKPOINT_PARENT(TENANT,ID))");
            } finally {
                if (type == DatabaseType.SQLSERVER) connection.setCatalog(originalCatalog);
            }
            var seed = new SchemaItem(SchemaItem.Kind.TABLE, "main", null, "CHECKPOINT_CHILD", "");
            var stop = new AtomicBoolean();
            try (var reader = checkpointSession(origin, true); var writer = checkpointSession(destination, false)) {
                var plan = RelatedTablePlan.read(reader, seed, false);
                verifyDisabledCheckpointKey(destination, reader, writer, namespace, plan, prefix);
                if (type == DatabaseType.SQLITE) {
                    try (var sameFile = checkpointSession(origin, false)) {
                        try {
                            RelatedRowTransfer.validateCheckpoints(reader, sameFile, namespace, plan);
                            throw new AssertionError("The source file was accepted as the target");
                        } catch (java.sql.SQLException expected) {
                            require(expected.getMessage().contains("archivos SQLite distintos"), expected.toString());
                        }
                    }
                }
                try {
                    RelatedRowTransfer.runCheckpointed(reader, writer, namespace, plan, List.of(), journal, stop::get,
                            message -> { if (message.startsWith("Lote confirmado")) stop.set(true); });
                    throw new AssertionError("Expected an interruption after the first parent batch");
                } catch (java.sql.SQLException cancelled) {
                    require(stop.get(), cancelled.toString());
                }
            }
            require("250".equals(StoredObjectService.scalar(connection, "SELECT COUNT(*) FROM " + prefix + "CHECKPOINT_PARENT")),
                    "The first parent batch did not survive");
            try (var sql = origin.connection().createStatement()) {
                sql.execute("INSERT INTO CHECKPOINT_CHILD VALUES(99,99,99)");
            }
            try (var reader = checkpointSession(origin, true); var writer = checkpointSession(destination, false)) {
                try {
                    RelatedRowTransfer.runCheckpointed(reader, writer, namespace, RelatedTablePlan.read(reader, seed, false),
                            List.of(), journal, () -> false, ignored -> {});
                    throw new AssertionError("The destination accepted an orphan");
                } catch (java.sql.SQLException rejected) {
                    require(rejected.getCause() instanceof java.sql.SQLException cause
                            && (cause.getErrorCode() == 19 || cause.getErrorCode() == 547 || cause.getErrorCode() == 2291
                            || (cause.getSQLState() != null && cause.getSQLState().startsWith("23"))), rejected.toString());
                }
            }
            try (var sql = origin.connection().createStatement()) {
                sql.execute("DELETE FROM CHECKPOINT_CHILD WHERE TENANT=99");
            }
            try (var reader = checkpointSession(origin, true); var writer = checkpointSession(destination, false)) {
                var recovered = RelatedRowTransfer.runCheckpointed(reader, writer, namespace, RelatedTablePlan.read(reader, seed, false),
                        List.of(), journal, () -> false, ignored -> {});
                require(!recovered.incomplete() && recovered.tables().stream().allMatch(table -> table.matching() == 301),
                        "The recovered rows were not equivalent");
                var state = com.nexodb.util.AtomicProperties.read(recovered.file());
                require("301".equals(state.getProperty("0.confirmed")) && "301".equals(state.getProperty("1.confirmed")),
                        "The confirmed batches were lost or repeated");
            }
        }
        System.out.println("Native checkpoint recovery: " + type + " · 602 matching rows, composite FK enforced");
    }

    private static void verifyDisabledCheckpointKey(MigrationSandboxService.SandboxTarget destination,
                                                     JdbcSession reader, JdbcSession writer, String namespace,
                                                     RelatedTablePlan plan, String prefix) throws Exception {
        var type = destination.type();
        if (type == DatabaseType.SQLITE) return;
        String alter = "ALTER TABLE " + prefix + "CHECKPOINT_CHILD ";
        String disable = type == DatabaseType.SQLSERVER ? "NOCHECK" : "DISABLE";
        String enable = type == DatabaseType.SQLSERVER ? "WITH CHECK CHECK" : "ENABLE VALIDATE";
        try (var sql = destination.connection().createStatement()) {
            sql.execute(alter + disable + " CONSTRAINT CHECKPOINT_FK");
            try {
                RelatedRowTransfer.validateCheckpoints(reader, writer, namespace, plan);
                throw new AssertionError("A disabled foreign key was accepted");
            } catch (java.sql.SQLException rejected) {
                require(rejected.getMessage().contains("deshabilitadas"), rejected.toString());
            } finally {
                sql.execute(alter + enable + " CONSTRAINT CHECKPOINT_FK");
            }
        }
    }

    static JdbcSession checkpointSession(MigrationSandboxService.SandboxTarget sandbox, boolean readOnly) throws Exception {
        var connection = sandbox.connection();
        var profile = new ConnectionProfile(sandbox.identity(), sandbox.identity(), sandbox.type(), "127.0.0.1", 0,
                java.util.Objects.toString(connection.getCatalog(), ""), "", connection.getMetaData().getURL(),
                sandbox.type().driverClass(), "", readOnly);
        var constructor = JdbcSession.class.getDeclaredConstructor(ConnectionProfile.class, java.sql.Connection.class,
                java.net.URLClassLoader.class);
        constructor.setAccessible(true);
        return constructor.newInstance(profile, ManagedConnection.openSibling(connection, readOnly), null);
    }

    private static MigrationSandboxService.SandboxFactory oracleWithDefault(MigrationSandboxService.SandboxFactory factory) {
        return () -> {
            var target = factory.open();
            try (var sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE ADISDB_BASELINE (ID NUMBER(10) DEFAULT 7 NOT NULL)");
                return target;
            } catch (Exception error) {
                try (target) {
                    throw error;
                }
            }
        };
    }

    private static void verifyOracleRestore(MigrationSandboxService.SandboxFactory factory, Path root) throws Exception {
        Path backup = root.resolve("oracle-backup.sql");
        try (var origin = factory.open()) {
            var connection = origin.connection();
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE TABLE ADISDB_BACKUP_PROBE (ID NUMBER(10) PRIMARY KEY, LABEL VARCHAR2(80) DEFAULT 'pendiente', PAYLOAD RAW(16))");
                sql.execute("INSERT INTO ADISDB_BACKUP_PROBE VALUES(9,'Réplicá ñ',HEXTORAW('00FF'))");
            }
            var selected = PortableBackupService.objects(connection, "").stream()
                    .filter(object -> "ADISDB_BACKUP_PROBE".equals(object.name())).toList();
            var exported = PortableBackupService.write(connection, DatabaseType.ORACLE, "", selected,
                    new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, false, true, true),
                    backup, new SqlTransferControl(), ignored -> {});
            require(exported.rows() == 1, "Oracle backup should export exactly one row");
        }
        try (var destination = factory.open()) {
            var connection = destination.connection();
            var reviewed = SqlImportService.analyze(backup, DatabaseType.ORACLE, new SqlTransferControl());
            PortableBackupService.restore(connection, DatabaseType.ORACLE, reviewed, new SqlTransferControl(), ignored -> {});
            try (var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("SELECT DATA_TYPE, DATA_LENGTH FROM USER_TAB_COLUMNS "
                        + "WHERE TABLE_NAME='ADISDB_BACKUP_PROBE' AND COLUMN_NAME='PAYLOAD'")) {
                    require(rows.next() && "RAW".equals(rows.getString(1)) && rows.getInt(2) == 16 && !rows.next(),
                            "Oracle RAW length was not preserved");
                }
                try (var rows = sql.executeQuery("SELECT ID,LABEL,RAWTOHEX(PAYLOAD) FROM ADISDB_BACKUP_PROBE")) {
                    require(rows.next() && rows.getInt(1) == 9 && "Réplicá ñ".equals(rows.getString(2))
                            && "00FF".equals(rows.getString(3)) && !rows.next(), "Oracle restored data differs");
                }
                expectConstraintFailure(sql, "INSERT INTO ADISDB_BACKUP_PROBE(ID) VALUES(9)");
                sql.executeUpdate("INSERT INTO ADISDB_BACKUP_PROBE(ID) VALUES(10)");
                try (var rows = sql.executeQuery("SELECT LABEL FROM ADISDB_BACKUP_PROBE WHERE ID=10")) {
                    require(rows.next() && "pendiente".equals(rows.getString(1)), "Oracle column default was lost");
                }
            }
            verifyCheckpointCopy(destination, root.resolve("oracle-checkpoints"));
            NativeCheckpointLoadTest.verify(destination, root.resolve("oracle-checkpoint-load"));
        }
    }

    static void verifyNativeTransfer(DatabaseType type, java.sql.Connection connection) throws Exception {
        boolean postgres = type == DatabaseType.POSTGRESQL;
        String schema = postgres ? "public" : "dbo";
        String catalog = connection.getCatalog();
        String scope = postgres ? schema : catalog;
        var source = new SchemaItem(SchemaItem.Kind.TABLE, catalog, schema, "transfer_source", "");
        try (var statement = connection.createStatement()) {
            if (!postgres) statement.execute(IndexTransfer.SQL_SERVER_INDEX_OPTIONS);
            statement.execute("CREATE TABLE " + schema + ".transfer_source("
                    + "id INTEGER PRIMARY KEY, label VARCHAR(30), included INTEGER, active INTEGER CHECK(active IN (0,1)))");
            statement.execute(postgres
                    ? "CREATE UNIQUE INDEX transfer_special ON public.transfer_source(lower(label)) INCLUDE (included) WHERE active=1"
                    : "CREATE UNIQUE NONCLUSTERED INDEX transfer_special ON dbo.transfer_source(label DESC) INCLUDE (included) WHERE active=1");
            var definition = CheckTransfer.read(connection, type, source, connection, type, postgres ? "\"" : "[",
                    java.util.Map.of("active", true), TransferCompatibilityPolicy.Mode.STRICT);
            require(definition.clauses().size() == 1, "Native CHECK not detected");
            statement.execute("CREATE TABLE " + schema + ".transfer_copy("
                    + "id INTEGER PRIMARY KEY, label VARCHAR(30), included INTEGER, active INTEGER,"
                    + definition.clauses().get(0) + ")");
            var warnings = IndexTransfer.create(connection, type, source, connection, type, scope, "transfer_copy",
                    java.util.List.of("id"), java.util.Set.of("id", "label", "included", "active"),
                    TransferCompatibilityPolicy.Mode.STRICT);
            require(warnings.isEmpty(), "Unexpected native transfer warning: " + warnings);
            statement.execute("INSERT INTO " + schema + ".transfer_copy VALUES(1,'Same',9,1)");
            statement.execute("INSERT INTO " + schema + ".transfer_copy VALUES(2,'Same',9,0)");
            expectConstraintFailure(statement, "INSERT INTO " + schema + ".transfer_copy VALUES(3,'Same',9,2)");
            expectConstraintFailure(statement, "INSERT INTO " + schema + ".transfer_copy VALUES(3,'"
                    + (postgres ? "same" : "Same") + "',9,1)");
            String query = postgres
                    ? "SELECT COUNT(*) FROM pg_indexes WHERE tablename='transfer_copy' AND indexdef LIKE '%INCLUDE%'"
                    : "SELECT COUNT(*) FROM sys.index_columns WHERE object_id=OBJECT_ID('dbo.transfer_copy') AND is_included_column=1";
            try (var rows = statement.executeQuery(query)) {
                require(rows.next() && rows.getInt(1) == 1, "Included column not transferred");
            }
        }
    }

    private static void expectConstraintFailure(java.sql.Statement statement, String sql) throws Exception {
        try {
            statement.execute(sql);
        } catch (java.sql.SQLException error) {
            if (error.getSQLState() != null && error.getSQLState().startsWith("23")) return;
            throw error;
        }
        throw new AssertionError("La copia aceptó datos que violan su restricción o índice.");
    }

    private static void verifySqlServerRestore(java.sql.Connection connection, Path root) throws Exception {
        verifySqlServerRestore(connection, root, "adisdb_restore_probe", true);
    }

    private static void verifyLocalSqlServerRestore(String origin, String destination, Path root) throws Exception {
        require(origin.matches("adisdb_qa_[a-f0-9]{12}_source")
                && destination.equals(origin.replace("_source", "_target")), "SQL Server fixture names are invalid");
        String settings = ";integratedSecurity=true;authenticationScheme=NativeAuthentication;"
                + "encrypt=true;trustServerCertificate=true;loginTimeout=5";
        try (var source = java.sql.DriverManager.getConnection("jdbc:sqlserver://127.0.0.1:1433;databaseName=" + origin + settings);
             var target = java.sql.DriverManager.getConnection("jdbc:sqlserver://127.0.0.1:1433;databaseName=" + destination + settings)) {
            requireSqlServerFixture(source, origin);
            requireSqlServerFixture(target, destination);
            System.out.println("SQL Server " + source.getMetaData().getDatabaseProductVersion());
            verifyNativeTransfer(DatabaseType.SQLSERVER, source);
            verifySqlServerRestore(source, root, destination, false);
        }
        System.out.println("SQL Server JDBC backup and restore: OK");
    }

    private static void requireSqlServerFixture(java.sql.Connection connection, String database) throws Exception {
        require(database.equals(connection.getCatalog()), "Unexpected SQL Server database");
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT token FROM dbo.adisdb_disposable_fixture")) {
            require(rows.next() && database.equals(rows.getString(1)) && !rows.next(),
                    "SQL Server database is missing its disposable fixture marker");
        }
    }

    private static void verifySqlServerRestore(java.sql.Connection connection, Path root, String destination,
                                                boolean createDestination) throws Exception {
        String origin = connection.getCatalog();
        Path backup = root.resolve("sqlserver-backup.sql");
        try (var statement = connection.createStatement()) {
            if (createDestination) statement.execute("CREATE DATABASE [" + destination + "]");
            statement.execute("CREATE TABLE [dbo].[restore_sample](id INT IDENTITY(1,1) PRIMARY KEY,"
                    + "label NVARCHAR(80), data VARBINARY(MAX), qty INT CHECK(qty>=0))");
            statement.execute("CREATE UNIQUE INDEX [restore_filter] ON [dbo].[restore_sample](label) INCLUDE(qty) WHERE qty>0");
            statement.execute("INSERT INTO [dbo].[restore_sample](label,data,qty) VALUES(N'Réplica ñ',0x00FF,4)");
        }
        var selected = PortableBackupService.objects(connection, origin).stream()
                .filter(object -> object.name().equals("restore_sample")).toList();
        PortableBackupService.write(connection, DatabaseType.SQLSERVER, origin, selected,
                new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, false, true, true),
                backup, new SqlTransferControl(), ignored -> {});
        connection.setCatalog(destination);
        try {
            var reviewed = SqlImportService.analyze(backup, DatabaseType.SQLSERVER, new SqlTransferControl());
            PortableBackupService.restore(connection, DatabaseType.SQLSERVER, reviewed, new SqlTransferControl(), ignored -> {});
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT label,data,qty FROM [dbo].[restore_sample] WHERE id=1")) {
                require(rows.next() && rows.getString(1).equals("Réplica ñ")
                        && java.util.Arrays.equals(rows.getBytes(2), new byte[]{0,-1}) && rows.getInt(3) == 4,
                        "Restored SQL Server row differs");
            }
            try (var statement = connection.createStatement()) {
                expectConstraintFailure(statement, "INSERT INTO [dbo].[restore_sample](qty) VALUES(-1)");
                expectConstraintFailure(statement, "INSERT INTO [dbo].[restore_sample](label,qty) VALUES(N'Réplica ñ',1)");
                statement.execute("INSERT INTO [dbo].[restore_sample](label,qty) VALUES(N'Réplica ñ',0)");
            }
        } finally {
            connection.setCatalog(origin);
        }
    }

    private static void verifySqlitePromotion() throws Exception {
        Path root = Files.createTempDirectory("adisdb-promotion-test-");
        try {
            Path migrations = Files.createDirectory(root.resolve("migrations"));
            Path artifact = Files.createDirectory(migrations.resolve("V1__probe"));
            Files.writeString(artifact.resolve("up.sql"), "CREATE TABLE promoted_probe(id INTEGER PRIMARY KEY);");
            Files.writeString(artifact.resolve("verify.sql"), "SELECT COUNT(*) FROM promoted_probe;");
            Files.writeString(artifact.resolve("down.sql"), "DROP TABLE promoted_probe;");
            Files.writeString(artifact.resolve("metadata.json"), "{\"engine\":\"SQLITE\",\"requiresApproval\":true}");
            var provider = SandboxProviders.sqliteFile("promotion-test");
            var evidence = MigrationSandboxService.run(DatabaseType.SQLITE, provider, artifact, () -> false);
            require(evidence.success(), "Fixture sandbox failed: " + evidence.errors());
            MigrationApprovalService.write(artifact, evidence);
            Path database = Files.createFile(root.resolve("promotion.sqlite")).toRealPath();
            String rejected = promote(migrations, database, "staging", "APLICAR", null, 1);
            require(rejected.contains("debe coincidir"), "Wrong environment accepted: " + rejected);
            String missing = promote(migrations, database, "laboratorio", "APLICAR", null, 1);
            require(missing.contains("confirma su huella"), "The promotion should require a review: " + missing);
            String preview = promote(migrations, database, "laboratorio", null, null, 0);
            String previewJson = preview.lines().filter(line -> line.startsWith("{")).findFirst().orElseThrow();
            String review = (String) com.nexodb.util.Json.object(previewJson).get("review");
            String applied = promote(migrations, database, "laboratorio", "APLICAR", review, 0);
            require(applied.contains("\"applied\":1"), "Nothing applied: " + applied);
            String repeated = promote(migrations, database, "laboratorio", "APLICAR", review, 0);
            require(repeated.contains("\"applied\":0"), "Migration was reapplied: " + repeated);
            Files.writeString(artifact.resolve("verify.sql"), "SELECT 2;");
            String changed = promote(migrations, database, "laboratorio", "APLICAR", review, 1);
            require(changed.contains("cambió después de ser aprobado"), "Wrong rejection: " + changed);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static String promote(Path migrations, Path database, String environment,
                                  String confirmation, String review, int expectedExit) throws Exception {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new java.util.ArrayList<>(List.of(javaExecutable, "-Dfile.encoding=UTF-8", "-Dnexodb.disableDraftPersistence=true",
                "-Dadisdb.sqlite.driver=" + System.getProperty("adisdb.sqlite.driver", ""),
                "-cp", System.getProperty("java.class.path"), "com.nexodb.App", "--cli", "migration",
                confirmation == null ? "review-target" : "promote", "SQLITE", migrations.toString(), environment, database.toString()));
        if (confirmation != null) command.add(confirmation);
        if (review != null) command.add(review);
        var process = new ProcessBuilder(command).redirectErrorStream(true);
        process.environment().put("ADISDB_PROMOTION_DATABASE", database.toString());
        process.environment().put("ADISDB_PROMOTION_ENVIRONMENT", "laboratorio");
        var running = process.start();
        if (!running.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
            running.destroyForcibly();
            throw new AssertionError("Promotion CLI did not finish");
        }
        String output = new String(running.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        require(running.exitValue() == expectedExit, "Unexpected promotion exit: " + output);
        return output;
    }

    private static void verifySqliteLifecycle() throws Exception {
        MigrationSandboxService.SandboxTarget target = SandboxProviders.sqliteFile("sqlite-regression").open();
        try {
            require(target.isolated() && !target.connection().isClosed(),
                    "SQLite sandbox did not open an isolated connection");
            try (var statement = target.connection().createStatement(); var rows = statement.executeQuery("SELECT 1")) {
                require(rows.next() && rows.getInt(1) == 1, "SQLite sandbox did not execute a query");
            }
        } finally {
            target.close();
        }
        require(target.connection().isClosed(), "SQLite sandbox connection remained open");
    }

    private static void verifySqliteRollback() throws Exception {
        Path artifact = Files.createTempDirectory("adisdb-sqlite-migration-");
        try {
            MigrationArtifactService.Artifact files = MigrationArtifactService.write(artifact, "1", "sqlite_lab",
                    "CREATE TABLE lab_item(id INTEGER PRIMARY KEY);", "DROP TABLE lab_item;",
                    DatabaseType.SQLITE, "fixture");
            var evidence = MigrationSandboxService.run(DatabaseType.SQLITE, SandboxProviders.sqliteFile("sqlite-rollback"),
                    files.up().getParent(), () -> false);
            require(evidence.success() && evidence.recovered(), "SQLite sandbox rollback failed: " + evidence.errors());
        } finally {
            try (var files = Files.walk(artifact)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
