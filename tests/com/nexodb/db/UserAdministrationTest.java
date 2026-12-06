package com.nexodb.db;

import com.nexodb.model.*;
import com.nexodb.util.AuditLog;
import com.nexodb.util.I18n;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

public final class UserAdministrationTest {
    public static void main(String[] args) throws Exception {
        for (DatabaseType type : DatabaseType.values()) {
            Connection c = mock("NO_BACKSLASH_ESCAPES"); UserAdministration admin = new UserAdministration(c,type);
            if (!admin.supported()) continue;
            UserAdministration.Account account = new UserAdministration.Account("report\"x]';--", type == DatabaseType.SQLSERVER ? "SQL_LOGIN" : "local'host", "");
            if((type==DatabaseType.ORACLE || type==DatabaseType.H2) && !admin.newAccount("report_user","").name().equals("REPORT_USER"))throw new AssertionError("Native account name normalization");
            String sql = admin.createSql(account,"xY9'\\ñ!"), changed = admin.passwordSql(account,"xY9'\\ñ!");
            if (sql.contains("CASCADE") || changed.isBlank() || !admin.dropSql(account).startsWith("DROP ")) throw new AssertionError(type);
            if(type == DatabaseType.MYSQL || type == DatabaseType.MARIADB) {
                if(!sql.contains("'xY9''\\ñ!'"))throw new AssertionError("MySQL SQL mode changed password");
                UserAdministration escaped = new UserAdministration(mock(""),type);
                if(!escaped.createSql(account,"a\\b").contains("'a\\\\b'"))throw new AssertionError("MySQL escaping");
            }
            if(type==DatabaseType.POSTGRESQL && !sql.startsWith("CREATE ROLE \"report\"\"x]';--\" LOGIN PASSWORD E'"))throw new AssertionError(sql);
            if(type==DatabaseType.SQLSERVER && admin.canChangePassword(new UserAdministration.Account("domain\\user","WINDOWS_LOGIN","")))throw new AssertionError("Windows password");
            try { admin.grantSql(account,"PUBLIC",List.of("ALL PRIVILEGES; DROP DATABASE x")); throw new AssertionError("Unsafe privilege"); } catch(IllegalArgumentException expected){}
            if(admin.dropSql(account).contains("CASCADE"))throw new AssertionError("Cascading deletion");
        }
        if(UserAdministration.detect("PostgreSQL")!=DatabaseType.POSTGRESQL || UserAdministration.detect("SQLite")!=DatabaseType.SQLITE)throw new AssertionError("JDBC detection");
        testMysqlPrivilegeEditor();
        Path driver=Path.of("build/h2-test.jar").toAbsolutePath();
        if(java.nio.file.Files.exists(driver)) {
            verifyWriteReview(driver);
            ConnectionProfile profile=new ConnectionProfile("users-test","Users test",DatabaseType.H2,"",0,"mem:users","sa","jdbc:h2:mem:users;DB_CLOSE_DELAY=-1","org.h2.Driver",driver.toString(),false);
            try(java.net.URLClassLoader loader=new java.net.URLClassLoader(new java.net.URL[]{driver.toUri().toURL()})) {
                Driver h2=(Driver)Class.forName("org.h2.Driver",true,loader).getDeclaredConstructor().newInstance();
                Properties root=new Properties();root.setProperty("user","sa");root.setProperty("password","");
                try(Connection c=ManagedConnection.wrap(h2.connect(profile.jdbcUrl(),root),()->h2.connect(profile.jdbcUrl(),root),()->{})) {
                UserAdministration admin=new UserAdministration(c,DatabaseType.H2);
                UserAdministration.Account account=new UserAdministration.Account("TEST_USER","USER","");
                execute(c,admin.createSql(account,"A'\\ñ9-password"));
                if(admin.accounts().stream().noneMatch(a->a.name().equals("TEST_USER")))throw new AssertionError("Created user missing");
                try(Statement s=c.createStatement()){s.execute("CREATE TABLE sample(id INT)"); s.execute("INSERT INTO sample VALUES(1)");}
                for(String grant:admin.grantSql(account,"PUBLIC",List.of("SELECT")))execute(c,grant);
                if(!admin.grants(account).contains("SELECT"))throw new AssertionError("Grants missing");
                execute(c,admin.passwordSql(account,"New'\\ñ9-password"));
                // H2 named memory databases belong to a classloader. Reuse the driver's
                // loader to exercise authentication against this exact fixture database.
                Properties options=new Properties();options.setProperty("user","test_user");options.setProperty("password","New'\\ñ9-password");
                try(Connection user=h2.connect("jdbc:h2:mem:users",options)) {
                    try(Statement s=user.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM sample")){r.next();if(r.getInt(1)!=1)throw new AssertionError("User SELECT");}
                    try{execute(user,"DELETE FROM sample");throw new AssertionError("Unexpected write permission");}catch(SQLException expected){}
                }
                execute(c,admin.dropSql(account));
                if(admin.accounts().stream().anyMatch(a->a.name().equals("TEST_USER")))throw new AssertionError("Delete user failed");
                if(ManagedConnection.hasActiveTransaction(c))throw new AssertionError();
                c.setAutoCommit(false);if(!ManagedConnection.hasActiveTransaction(c))throw new AssertionError();c.rollback();c.setAutoCommit(true);
                execute(c,"BEGIN");if(!ManagedConnection.hasActiveTransaction(c))throw new AssertionError("SQL BEGIN guard");execute(c,"ROLLBACK");
                }
            }
        }
        System.out.println("UserAdministrationTest: OK (six dialects, grant reconciliation, H2 account lifecycle, reviewed scope, read-only session, partial failure and private audit)");
    }

    private static void verifyWriteReview(Path driver) throws Exception {
        I18n.initialize("es");
        Path audit = Files.createTempDirectory("adisdb-users-audit-");
        String settings = System.setProperty("nexodb.settingsFile", audit.resolve("settings.properties").toString());
        String disabled = System.clearProperty("nexodb.disableDraftPersistence");
        var profile = new ConnectionProfile("account-review", "Account review QA", DatabaseType.H2, "", 0,
                "mem:account_review", "sa", "jdbc:h2:mem:account_review", "org.h2.Driver", driver.toString(), false);
        var account = new UserAdministration.Account("QA_USER", "USER", "");
        String name = account.name(), secret = "temporary-secret-for-review-135";
        try (var session = JdbcSession.open(profile, new char[0])) {
            var connection = session.connection();
            var admin = new UserAdministration(connection, DatabaseType.H2);
            execute(connection, "CREATE SCHEMA SECONDARY");
            var scope = UserAdministrationWriteReview.capture(session, admin);
            var create = scope.review(name, true, () -> List.of(admin.createSql(account, secret)));
            reject(() -> create.execute("OTHER_USER"), "contexto");
            connection.setSchema("SECONDARY");
            reject(() -> create.execute(name), "contexto");
            connection.setSchema("PUBLIC");
            session.setReadOnly(true);
            reject(() -> create.execute(name), "solo lectura");
            if (!session.getReadOnly() || admin.accounts().stream().anyMatch(a -> a.name().equals(name))) {
                throw new AssertionError("Account review bypassed read-only mode");
            }
            session.setReadOnly(false);
            create.execute(name);
            reject(() -> create.execute(name), "contexto");
            if (admin.accounts().stream().noneMatch(a -> a.name().equals(name))) throw new AssertionError("Account not created");

            var stale = UserAdministrationWriteReview.capture(session, admin)
                    .review(name, false, () -> List.of(admin.dropSql(account)));
            session.setAutoCommit(false);
            session.rollback();
            session.setAutoCommit(true);
            reject(() -> stale.execute(name), "contexto");

            var partial = UserAdministrationWriteReview.capture(session, admin)
                    .review(name, false, () -> List.of(admin.dropSql(account), "INVALID ACCOUNT SQL"));
            reject(() -> partial.execute(name), "Sentencias aplicadas: 1");
            if (admin.accounts().stream().anyMatch(a -> a.name().equals(name))) throw new AssertionError("DDL was rolled back unexpectedly");
            var rejectedSecret = UserAdministrationWriteReview.capture(session, admin)
                    .review(name, true, () -> List.of("INVALID SECRET " + secret));
            SQLException error = reject(() -> rejectedSecret.execute(name), "El servidor rechazó");
            if (error.getCause() != null || error.getMessage().contains(secret)) throw new AssertionError("Incorrect credential redaction");

            var entries = AuditLog.configured().entries();
            if (entries.stream().noneMatch(entry -> entry.action().equals("USER_ADMIN") && entry.outcome().equals("PARTIAL"))
                    || Files.readString(audit.resolve("audit-log.properties")).contains(secret)) {
                throw new AssertionError("Missing partial result or credential disclosed in audit");
            }
        } finally {
            restore("nexodb.settingsFile", settings);
            restore("nexodb.disableDraftPersistence", disabled);
            Files.deleteIfExists(audit.resolve("audit-log.properties"));
            Files.deleteIfExists(audit);
        }
    }

    @FunctionalInterface
    private interface AccountChange { void execute() throws SQLException; }

    private static SQLException reject(AccountChange operation, String expected) throws SQLException {
        try {
            operation.execute();
        } catch (SQLException error) {
            if (!error.getMessage().contains(expected)) throw error;
            return error;
        }
        throw new AssertionError("Unblocked administration review");
    }

    private static void restore(String key, String previous) {
        if (previous == null) System.clearProperty(key);
        else System.setProperty(key, previous);
    }
    private static void testMysqlPrivilegeEditor()throws Exception{
        Connection c=mysqlMock(List.of(
                "GRANT SELECT, INSERT ON `medical`.* TO `operator`@`%`",
                "GRANT CREATE USER ON *.* TO `operator`@`%` WITH GRANT OPTION"));
        UserAdministration admin=new UserAdministration(c,DatabaseType.MYSQL);UserAdministration.Account account=new UserAdministration.Account("operator","%","");
        UserAdministration.PermissionSnapshot snapshot=admin.permissionSnapshot(account);
        UserAdministration.PrivilegeScope database=snapshot.scopes().stream().filter(s->s.name().equals("medical")).findFirst().orElseThrow();
        UserAdministration.PrivilegeScope global=snapshot.scopes().stream().filter(UserAdministration.PrivilegeScope::global).findFirst().orElseThrow();
        UserAdministration.PrivilegeState state=snapshot.states().get(database);
        if(!state.direct().equals(new LinkedHashSet<>(List.of("SELECT","INSERT")))||!state.inheritedGrantOption())throw new AssertionError(state);
        if(!snapshot.capabilities().managesAccounts()||!snapshot.capabilities().delegatesGlobally()||snapshot.capabilities().allGlobal())throw new AssertionError(snapshot.capabilities());
        List<String> databaseSql=admin.updatePrivilegeSql(account,database,List.of("SELECT","UPDATE"),false,state);
        if(!databaseSql.equals(List.of("REVOKE INSERT ON `medical`.* FROM 'operator'@'%'", "GRANT UPDATE ON `medical`.* TO 'operator'@'%'")))throw new AssertionError(databaseSql);
        List<String> globalSql=admin.updatePrivilegeSql(account,global,List.of(),false,snapshot.states().get(global));
        if(!globalSql.equals(List.of("REVOKE CREATE USER ON *.* FROM 'operator'@'%'", "REVOKE GRANT OPTION ON *.* FROM 'operator'@'%'")))throw new AssertionError(globalSql);
        if(!admin.administratorSql(account).equals(List.of("GRANT ALL PRIVILEGES ON *.* TO 'operator'@'%' WITH GRANT OPTION")))throw new AssertionError("Administrator preset");
        UserAdministration.PermissionSnapshot patterned=new UserAdministration(mysqlMock(List.of("GRANT ALL PRIVILEGES ON `%`.* TO `operator`@`%`")),DatabaseType.MARIADB).permissionSnapshot(account);
        UserAdministration.PrivilegeScope pattern=patterned.scopes().stream().filter(s->s.name().equals("%")).findFirst().orElseThrow();
        UserAdministration.PrivilegeState inherited=patterned.states().get(patterned.scopes().stream().filter(s->s.name().equals("medical")).findFirst().orElseThrow());
        if(!patterned.capabilities().databasePatterns().contains("`%`.*")||!inherited.inherited().contains("SELECT")||!patterned.states().get(pattern).direct().contains("TRIGGER"))throw new AssertionError(patterned);
    }
    private static void execute(Connection c,String sql)throws SQLException {try(Statement s=c.createStatement()){s.execute(sql);}}
    private static Connection mock(String mode) {
        return (Connection) Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{Connection.class},(p,m,a)->switch(m.getName()){
            case "getCatalog" -> "current_db";
            case "getMetaData" -> Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{DatabaseMetaData.class},(p2,m2,a2)->m2.getName().equals("getDatabaseProductName")?"Unknown":null);
            case "createStatement" -> Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{Statement.class},(p2,m2,a2)->m2.getName().equals("executeQuery")?Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{ResultSet.class},(p3,m3,a3)->switch(m3.getName()){case "next"->true;case "getString"->mode;default->null;}):null);
            default -> null;
        });
    }
    private static Connection mysqlMock(List<String> grants){
        return (Connection)Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{Connection.class},(p,m,a)->switch(m.getName()){
            case "getCatalog"->"medical";
            case "getMetaData"->Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{DatabaseMetaData.class},(p2,m2,a2)->switch(m2.getName()){
                case "getDatabaseProductName"->"MySQL";case "getCatalogs"->rows(List.of("medical"));default->null;});
            case "createStatement"->Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{Statement.class},(p2,m2,a2)->m2.getName().equals("executeQuery")?rows(String.valueOf(a2[0]).startsWith("SELECT @@SESSION.sql_mode")?List.of(""):grants):null);
            default->null;
        });
    }
    private static ResultSet rows(List<String> values){
        int[] index={-1};return (ResultSet)Proxy.newProxyInstance(UserAdministrationTest.class.getClassLoader(),new Class[]{ResultSet.class},(p,m,a)->switch(m.getName()){
            case "next"->++index[0]<values.size();case "getString"->values.get(index[0]);case "close"->null;default->null;});
    }
}
