package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Versioned, checksum-protected SQL migrations for relational engines. */
public final class MigrationService {
    public static final String HISTORY_TABLE = "adisdb_schema_history";
    private static final Pattern FILE = Pattern.compile("^V([0-9][0-9A-Za-z._-]*)__([A-Za-z0-9][A-Za-z0-9._-]*)\\.sql$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIRECTORY = Pattern.compile("^V?([0-9]+(?:[._-][0-9A-Za-z]+)*?)(?:__|_)([A-Za-z0-9][A-Za-z0-9._-]*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEPENDENCY = Pattern.compile("(?im)^\\s*--\\s*(?:depends|depends-on)\\s*:\\s*(.+?)\\s*$");

    public enum Status { PENDING, APPLIED, CHANGED, FAILED }
    public record Migration(String version,String description,Path file,String script,String checksum,List<String> dependencies,Path rollbackFile) {
        public Migration(String version,String description,Path file,String script,String checksum) {
            this(version,description,file,script,checksum,List.of(),null);
        }
    }
    public record History(int rank,String version,String description,String script,String checksum,String installedBy,Instant installedOn,long executionMs,boolean success) {}
    public record Plan(Migration migration,Status status,History history,String detail) {}
    public record Result(int applied,long executionMs,List<String> versions) {}
    public enum Severity { ERROR, WARNING }
    public record ValidationIssue(Severity severity,String version,String message) {}
    public record Validation(List<ValidationIssue> issues,boolean executable,String summary) {}
    public record RollbackResult(String version,long executionMs,String script) {}

    public static final class PartialPromotionException extends SQLException {
        private PartialPromotionException(Exception cause) {
            super(cause.getMessage(), cause instanceof SQLException sql ? sql.getSQLState() : null,
                    cause instanceof SQLException sql ? sql.getErrorCode() : 0, cause);
        }
    }

    private MigrationService() {}

    public static boolean supported(DatabaseType type) {
        return type != null && type != DatabaseType.MONGODB && type != DatabaseType.GENERIC;
    }

    public static List<Migration> discover(Path folder) throws Exception {
        Path root = folder.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new IOException("La carpeta de migraciones no existe: " + root);
        List<Migration> result = new ArrayList<>();
        Set<String> versions = new HashSet<>();
        try (Stream<Path> files = Files.list(root)) {
            for (Path entry : files.sorted().toList()) {
                if (Files.isRegularFile(entry)) {
                    String name = entry.getFileName().toString();
                    String lowerName = name.toLowerCase(Locale.ROOT);
                    // Auxiliary rollback/verification/metadata files belong to a
                    // migration artifact and must never be discovered as a second up migration.
                    if (lowerName.endsWith(".down.sql") || lowerName.endsWith(".verify.sql")
                            || lowerName.endsWith(".metadata.json")) continue;
                    Matcher match = FILE.matcher(name);
                    if (match.matches()) add(result, versions, root, entry, match.group(1), match.group(2),
                            root.resolve(entry.getFileName().toString().replaceFirst("(?i)\\.sql$", ".down.sql")));
                } else if (Files.isDirectory(entry)) {
                    Matcher match = DIRECTORY.matcher(entry.getFileName().toString());
                    Path up = entry.resolve("up.sql");
                    if (match.matches() && Files.isRegularFile(up))
                        add(result, versions, root, up, match.group(1), match.group(2), entry.resolve("down.sql"));
                }
            }
        }
        result.sort(Comparator.comparing(Migration::version,MigrationService::compareVersions));
        return List.copyOf(result);
    }

    private static void add(List<Migration> result, Set<String> versions, Path root, Path file,
                            String version, String rawDescription, Path rollbackPath) throws Exception {
        if (!versions.add(version.toLowerCase(Locale.ROOT))) throw new IOException("Versión de migración duplicada: " + version);
        byte[] bytes = Files.readAllBytes(file);
        try {
            if (bytes.length > 32 * 1024 * 1024) throw new IOException("La migración supera 32 MB: " + file.getFileName());
            String script = new String(bytes, StandardCharsets.UTF_8);
            List<String> dependencies = dependencies(script);
            Path rollback = Files.isRegularFile(rollbackPath) ? rollbackPath : null;
            String description = rawDescription.replace('_',' ').replace('-',' ').trim();
            String relative = root.relativize(file).toString().replace('\\','/');
            result.add(new Migration(version,description,file,relative,hex(bytes),dependencies,rollback));
        } finally { Arrays.fill(bytes,(byte)0); }
    }

    /** Validates order, declared dependencies, checksum drift and reversibility before execution. */
    public static Validation validate(List<Plan> plan) {
        Map<String,Migration> migrations = new LinkedHashMap<>();
        Map<String,Integer> positions = new HashMap<>();
        List<ValidationIssue> issues = new ArrayList<>();
        for (int i=0;i<plan.size();i++) {
            Plan item=plan.get(i);
            if (item.migration()!=null) {
                String key=item.migration().version().toLowerCase(Locale.ROOT);
                migrations.put(key,item.migration()); positions.put(key,i);
            }
            if (item.status()==Status.CHANGED || item.status()==Status.FAILED)
                issues.add(new ValidationIssue(Severity.ERROR,item.migration()==null?item.history().version():item.migration().version(),item.detail()));
        }
        for (Migration migration:migrations.values()) {
            for (String dependency:migration.dependencies()) {
                String key=dependency.toLowerCase(Locale.ROOT);
                if (!migrations.containsKey(key)) {
                    issues.add(new ValidationIssue(Severity.ERROR,migration.version(),"Dependencia inexistente: "+dependency));
                } else if (positions.get(key)>positions.get(migration.version().toLowerCase(Locale.ROOT))) {
                    issues.add(new ValidationIssue(Severity.ERROR,migration.version(),"La dependencia "+dependency+" debe ejecutarse antes."));
                }
            }
            if (migration.rollbackFile()==null)
                issues.add(new ValidationIssue(Severity.WARNING,migration.version(),"No tiene archivo reversible (.down.sql); solo se podrá aplicar hacia adelante."));
        }
        detectCycles(migrations,issues);
        long errors=issues.stream().filter(i->i.severity()==Severity.ERROR).count();
        long warnings=issues.stream().filter(i->i.severity()==Severity.WARNING).count();
        String summary=errors==0?(warnings==0?"Plan válido y reversible":"Plan ejecutable con "+warnings+" advertencia(s)"):errors+" error(es) bloquean la ejecución";
        return new Validation(List.copyOf(issues),errors==0,summary);
    }

    public static Validation validate(Connection connection,DatabaseType type,Path folder) throws Exception {
        return validate(plan(connection,type,folder));
    }

    public static List<History> history(Connection connection,DatabaseType type) throws SQLException {
        ensureHistory(connection,type);
        List<History> result = new ArrayList<>();
        try (Statement statement=connection.createStatement();ResultSet rows=statement.executeQuery(
                "SELECT installed_rank,version,description,script,checksum,installed_by,installed_on,execution_ms,success FROM "+quote(type,HISTORY_TABLE)+" ORDER BY installed_rank")) {
            while(rows.next()) {
                Timestamp installed=rows.getTimestamp(7);
                result.add(new History(rows.getInt(1),rows.getString(2),rows.getString(3),rows.getString(4),rows.getString(5),rows.getString(6),installed==null?null:installed.toInstant(),rows.getLong(8),rows.getBoolean(9)));
            }
        }
        return List.copyOf(result);
    }

    public static List<Plan> plan(Connection connection,DatabaseType type,Path folder) throws Exception {
        List<Migration> migrations=discover(folder);Map<String,History> applied=new LinkedHashMap<>();
        for(History row:history(connection,type))applied.put(row.version().toLowerCase(Locale.ROOT),row);
        List<Plan> result=new ArrayList<>();
        for(Migration migration:migrations){History row=applied.remove(migration.version().toLowerCase(Locale.ROOT));Status status;String detail;
            String approvalError = MigrationApprovalService.validateForDeployment(migration.file().getParent(), type);
            if(row==null){if(approvalError!=null){status=Status.FAILED;detail="Aprobación requerida: "+approvalError;}else{status=Status.PENDING;detail="Pendiente";}}
            else if(!row.success()){status=Status.FAILED;detail="La ejecución anterior falló";}
            else if(!row.checksum().equalsIgnoreCase(migration.checksum())){status=Status.CHANGED;detail="El archivo cambió después de aplicarse";}
            else if(approvalError!=null){status=Status.FAILED;detail="Aprobación inválida: "+approvalError;}
            else{status=Status.APPLIED;detail="Aplicada";}
            result.add(new Plan(migration,status,row,detail));
        }
        for(History row:applied.values())result.add(new Plan(null,row.success()?Status.APPLIED:Status.FAILED,row,"La migración aplicada ya no existe en la carpeta"));
        return List.copyOf(result);
    }

    public static Result migrate(Connection connection,DatabaseType type,Path folder,BooleanSupplier cancelled) throws Exception {
        return migrate(connection, type, folder, cancelled, false);
    }

    public static Result promote(Connection connection, DatabaseType type, Path folder, BooleanSupplier cancelled) throws Exception {
        return migrate(connection, type, folder, cancelled, true);
    }

    private static Result migrate(Connection connection, DatabaseType type, Path folder, BooleanSupplier cancelled,
                                  boolean verify) throws Exception {
        if(!supported(type))throw new IllegalArgumentException("Las migraciones versionadas requieren un motor SQL relacional reconocido.");
        if(!connection.getAutoCommit())throw new SQLException("Finaliza la transacción actual antes de ejecutar migraciones.");
        List<Plan> plan=plan(connection,type,folder);
        Validation validation=validate(plan);
        if(!validation.executable())throw new SQLException(validation.issues().stream().filter(i->i.severity()==Severity.ERROR).map(ValidationIssue::message).collect(java.util.stream.Collectors.joining("; ")));
        List<Migration> pending=plan.stream().filter(item->item.status()==Status.PENDING).map(Plan::migration).toList();
        int rank=history(connection,type).stream().mapToInt(History::rank).max().orElse(0);List<String> applied=new ArrayList<>();long totalStart=System.nanoTime();
        for(Migration migration:pending){if(cancelled.getAsBoolean())throw new CancellationException("Migración cancelada antes de "+migration.script());long start=System.nanoTime();boolean transactional=transactionalDdl(type);boolean original=connection.getAutoCommit();
            if (transactional) connection.setAutoCommit(false);
            boolean resolved = !transactional;
            boolean executed = false;
            Exception failure = null;
            try (Reader input = Files.newBufferedReader(migration.file(), StandardCharsets.UTF_8);
                 SqlScriptReader reader = new SqlScriptReader(input, type)) {
                SqlScriptReader.Statement item;
                while ((item = reader.next()) != null) {
                    if (cancelled.getAsBoolean()) throw new CancellationException("Migración cancelada en la línea " + item.line());
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(item.sql());
                        executed = true;
                        consume(statement, cancelled);
                    }
                }
                if (verify) MigrationSandboxService.verifyAssertions(connection, type,
                        migration.file().resolveSibling("verify.sql"), cancelled);
                insertHistory(connection, type, ++rank, migration, millis(start), true);
                if (transactional) connection.commit();
                resolved = true;
                applied.add(migration.version());
            } catch (Exception error) {
                failure = error;
                if (transactional) {
                    try {
                        connection.rollback();
                        resolved = true;
                    } catch (SQLException rollback) {
                        error.addSuppressed(rollback);
                        ManagedConnection.requireReconnect(connection);
                    }
                }
                if (resolved) {
                    try { insertHistory(connection, type, ++rank, migration, millis(start), false); }
                    catch (SQLException record) { error.addSuppressed(record); }
                }
                if (verify && !transactional && executed) throw new PartialPromotionException(error);
                throw error;
            } finally {
                if (transactional && resolved) {
                    try { connection.setAutoCommit(original); }
                    catch (SQLException reset) {
                        if (failure == null) throw reset;
                        failure.addSuppressed(reset);
                    }
                }
            }
        }
        return new Result(applied.size(),millis(totalStart),List.copyOf(applied));
    }

    /** Executes the selected migration's companion .down.sql and removes its history row. */
    public static RollbackResult rollback(Connection connection,DatabaseType type,Path folder,String version,BooleanSupplier cancelled) throws Exception {
        if(!supported(type))throw new IllegalArgumentException("Las migraciones reversibles requieren un motor SQL relacional reconocido.");
        if(!connection.getAutoCommit())throw new SQLException("Finaliza la transacción actual antes de revertir una migración.");
        Migration migration=discover(folder).stream().filter(item->item.version().equalsIgnoreCase(version)).findFirst().orElseThrow(()->new SQLException("No existe la migración "+version));
        if(migration.rollbackFile()==null)throw new SQLException("La migración "+version+" no tiene archivo .down.sql.");
        boolean transactional=transactionalDdl(type), original=connection.getAutoCommit(); long start=System.nanoTime();
        if(transactional)connection.setAutoCommit(false);
        try(Reader input=Files.newBufferedReader(migration.rollbackFile(),StandardCharsets.UTF_8);SqlScriptReader reader=new SqlScriptReader(input,type)){
            SqlScriptReader.Statement item;while((item=reader.next())!=null){if(cancelled.getAsBoolean())throw new CancellationException("Reversión cancelada en la línea "+item.line());try(Statement statement=connection.createStatement()){statement.execute(item.sql());consume(statement,cancelled);}}
            try(PreparedStatement delete=connection.prepareStatement("DELETE FROM "+quote(type,HISTORY_TABLE)+" WHERE version=?")){delete.setString(1,migration.version());delete.executeUpdate();}
            if(transactional)connection.commit();
            return new RollbackResult(migration.version(),millis(start),migration.rollbackFile().getFileName().toString());
        } catch(Exception error){if(transactional)try{connection.rollback();}catch(SQLException rollback){error.addSuppressed(rollback);}throw error;
        } finally {if(transactional)connection.setAutoCommit(original);}
    }

    private static void ensureHistory(Connection connection,DatabaseType type)throws SQLException{
        if(tableExists(connection,type))return;
        String booleanType=type==DatabaseType.ORACLE?"NUMBER(1)":type==DatabaseType.SQLSERVER?"BIT":"BOOLEAN";
        String installedOn = type == DatabaseType.SQLSERVER ? "DATETIME2(3)" : "TIMESTAMP";
        String sql="CREATE TABLE "+quote(type,HISTORY_TABLE)+" (installed_rank INTEGER NOT NULL PRIMARY KEY, version VARCHAR(100) NOT NULL, description VARCHAR(500) NOT NULL, script VARCHAR(1000) NOT NULL, checksum VARCHAR(64) NOT NULL, installed_by VARCHAR(200), installed_on "+installedOn+" DEFAULT CURRENT_TIMESTAMP, execution_ms BIGINT NOT NULL, success "+booleanType+" NOT NULL)";
        if(type==DatabaseType.ORACLE)sql=sql.replace("execution_ms BIGINT","execution_ms NUMBER(19)");
        try(Statement statement=connection.createStatement()){statement.execute(sql);}catch(SQLException error){if(!tableExists(connection,type))throw error;}
    }

    private static boolean tableExists(Connection connection, DatabaseType type)throws SQLException{
        if (type == DatabaseType.SQLSERVER) {
            // Resolve the same unqualified identifier used when reading and writing the history.
            try (var statement = connection.prepareStatement("SELECT OBJECT_ID(?, 'U')")) {
                statement.setString(1, quote(type, HISTORY_TABLE));
                try (var rows = statement.executeQuery()) {
                    return rows.next() && rows.getObject(1) != null;
                }
            }
        }
        DatabaseMetaData meta=connection.getMetaData();for(String name:List.of(HISTORY_TABLE,HISTORY_TABLE.toUpperCase(Locale.ROOT))){try(ResultSet tables=meta.getTables(connection.getCatalog(),null,name,new String[]{"TABLE"})){if(tables.next())return true;}}return false;
    }

    private static void insertHistory(Connection connection,DatabaseType type,int rank,Migration migration,long elapsed,boolean success)throws SQLException{
        String sql="INSERT INTO "+quote(type,HISTORY_TABLE)+" (installed_rank,version,description,script,checksum,installed_by,execution_ms,success) VALUES (?,?,?,?,?,?,?,?)";
        try(PreparedStatement statement=connection.prepareStatement(sql)){statement.setInt(1,rank);statement.setString(2,migration.version());statement.setString(3,migration.description());statement.setString(4,migration.script());statement.setString(5,migration.checksum());statement.setString(6,Objects.toString(connection.getMetaData().getUserName(),""));statement.setLong(7,elapsed);statement.setBoolean(8,success);statement.executeUpdate();}
    }

    private static void consume(Statement statement,BooleanSupplier cancelled)throws SQLException{
        boolean rows=statement.getResultSet()!=null;while(true){if(cancelled.getAsBoolean())throw new CancellationException();if(rows)try(ResultSet result=statement.getResultSet()){while(result.next())if(cancelled.getAsBoolean())throw new CancellationException();}else if(statement.getUpdateCount()==-1)break;rows=statement.getMoreResults();}
    }

    private static boolean transactionalDdl(DatabaseType type){return type==DatabaseType.POSTGRESQL||type==DatabaseType.SQLSERVER||type==DatabaseType.H2||type==DatabaseType.SQLITE;}
    private static String quote(DatabaseType type,String name){return switch(type){case MYSQL,MARIADB->"`"+name.replace("`","``")+"`";case SQLSERVER->"["+name.replace("]","]]")+"]";default->"\""+name.replace("\"","\"\"")+"\"";};}
    private static long millis(long start){return Math.max(0,(System.nanoTime()-start)/1_000_000L);}
    private static List<String> dependencies(String script){Matcher matcher=DEPENDENCY.matcher(script);LinkedHashSet<String> values=new LinkedHashSet<>();while(matcher.find())for(String value:matcher.group(1).split("[,\\s]+")){String clean=value.trim();if(clean.matches("(?i)^V[0-9].*"))clean=clean.substring(1);if(!clean.isBlank())values.add(clean);}return List.copyOf(values);}
    private static void detectCycles(Map<String,Migration> migrations,List<ValidationIssue> issues){Set<String> visiting=new HashSet<>(),visited=new HashSet<>();for(String version:migrations.keySet())detectCycle(version,migrations,visiting,visited,issues);}
    private static void detectCycle(String version,Map<String,Migration> migrations,Set<String> visiting,Set<String> visited,List<ValidationIssue> issues){if(visited.contains(version))return;if(!visiting.add(version)){issues.add(new ValidationIssue(Severity.ERROR,version,"Dependencias circulares detectadas"));return;}Migration migration=migrations.get(version);if(migration!=null)for(String dependency:migration.dependencies())if(migrations.containsKey(dependency.toLowerCase(Locale.ROOT)))detectCycle(dependency.toLowerCase(Locale.ROOT),migrations,visiting,visited,issues);visiting.remove(version);visited.add(version);}
    private static String hex(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static int compareVersions(String left,String right){String[] a=left.split("[._-]"),b=right.split("[._-]");for(int i=0;i<Math.max(a.length,b.length);i++){String x=i<a.length?a[i]:"0",y=i<b.length?b[i]:"0";int c;if(x.matches("\\d+")&&y.matches("\\d+"))c=new java.math.BigInteger(x).compareTo(new java.math.BigInteger(y));else c=x.compareToIgnoreCase(y);if(c!=0)return c;}return left.compareToIgnoreCase(right);}
}
