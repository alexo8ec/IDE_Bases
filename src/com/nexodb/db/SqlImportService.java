package com.nexodb.db;

import java.io.*;
import com.nexodb.model.DatabaseType;
import com.nexodb.util.SqlFiles;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import java.util.function.Consumer;

import static com.nexodb.util.I18n.tr;

/** Reviews and executes SQL files without invoking a shell or mysql client commands. */
public final class SqlImportService {
    private static final String NATIVE_BACKUP_HEADER = "-- AdisDB SQL backup";
    public record Analysis(Path file,String sha256,long bytes,long statements,long destructive,Set<String> databases,String preview) {}
    public record Options(String target,boolean createDatabase,boolean preserveDatabaseNames,boolean omitDefiner) {}
    public record Progress(long completed,long total,int line) {}
    public record Report(long executed,long skipped) {}
    @FunctionalInterface
    interface Preparation { void run() throws Exception; }
    public static final class ImportFailure extends Exception {
        private final long completed;private final int line;
        ImportFailure(long completed,int line,Throwable cause){super(cause.getMessage(),cause);this.completed=completed;this.line=line;}
        public long completed(){return completed;}public int line(){return line;}
    }
    private SqlImportService() {}
    public static Analysis analyze(Path file,SqlTransferControl control)throws Exception {
        return analyze(file, null, control);
    }

    public static Analysis analyze(Path file, DatabaseType type, SqlTransferControl control)throws Exception {
        file=file.toAbsolutePath();long statements=0,destructive=0;Set<String> databases=new LinkedHashSet<>();
        StringBuilder preview=new StringBuilder();MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(file), digest);
             var decoded = SqlFiles.decodedReader(input)) {
            boolean checkBackupTables = readSourceHeader(decoded, databases)
                    && (type == null || SqlBackupService.supported(type));
            BackupTables backupTables = checkBackupTables ? new BackupTables() : null;
            try (var reader = new SqlScriptReader(decoded, type)) {
                for (var statement = reader.next(); statement != null; statement = reader.next()) {
                    control.check();
                    statements++;
                    String sql = statement.sql();
                    if (SqlScriptTools.destructive(sql)) destructive++;
                    if (type == null || SqlBackupService.supported(type)) {
                        String database = SqlScriptTools.databaseDirective(sql);
                        if (database != null) databases.add(database);
                        databases.addAll(SqlScriptTools.referencedDatabases(sql));
                    }
                    if (backupTables != null) backupTables.accept(statement);
                    if (preview.length() < 12_000) {
                        preview.append("-- Línea ").append(statement.line()).append('\n');
                        preview.append(sql, 0, Math.min(sql.length(), Math.max(0, 12_000 - preview.length())))
                                .append(";\n\n");
                    }
                }
            }
            if (backupTables != null) {
                backupTables.validate();
                preview.insert(0, "-- " + tr("Tablas creadas: %s | Tablas con INSERT: %s | Sentencias INSERT: %s",
                        backupTables.created.size(), backupTables.inserts.size(), backupTables.batches) + "\n\n");
            }
        }
        return new Analysis(file,HexFormat.of().formatHex(digest.digest()),Files.size(file),statements,destructive,Collections.unmodifiableSet(databases),preview.toString());
    }

    private static boolean readSourceHeader(BufferedReader input, Set<String> databases) throws IOException {
        // The header and preview must come from the same bytes as the digest.
        char[] header = new char[64 * 1024];
        input.mark(header.length + 1);
        int count = 0;
        while (count < header.length) {
            int read = input.read(header, count, header.length - count);
            if (read < 0) break;
            count += read;
        }
        input.reset();
        String rawHeader = new String(header, 0, count);
        if (rawHeader.startsWith("\uFEFF")) rawHeader = rawHeader.substring(1);
        for (String line : rawHeader.split("\\R", 21)) {
            if (!line.startsWith("-- NEXODB-DATABASE: ")) continue;
            try {
                databases.add(new String(Base64.getDecoder().decode(line.substring(20).trim()), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException error) {
                throw new IOException("Identificador de base no válido en el respaldo.", error);
            }
        }
        return rawHeader.startsWith(NATIVE_BACKUP_HEADER);
    }

    /** Checks an AdisDB dump submitted from a query tab, before preparing any writes. */
    public static void validateEditorBackup(String sql, DatabaseType type) throws IOException {
        if (!SqlBackupService.supported(type)) return;
        int header = sql.startsWith("\uFEFF") ? 1 : 0;
        while (header < sql.length() && Character.isWhitespace(sql.charAt(header))) header++;
        if (!sql.startsWith(NATIVE_BACKUP_HEADER, header)) return;
        var tables = new BackupTables();
        try (var reader = new SqlScriptReader(new StringReader(sql), type)) {
            for (var statement = reader.next(); statement != null; statement = reader.next()) {
                if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                tables.accept(statement);
            }
        }
        tables.validate();
    }

    private static final class BackupTables {
        private final Map<String, Integer> dropped = new LinkedHashMap<>();
        private long batches;
        private final Map<String, Integer> created = new LinkedHashMap<>();
        private final Map<String, Integer> inserts = new LinkedHashMap<>();

        void accept(SqlScriptReader.Statement statement) {
            String table = SqlScriptTools.createdMysqlTable(statement.sql());
            if (table != null) created.putIfAbsent(table, statement.line());
            else {
                String target = SqlScriptTools.insertedMysqlTable(statement.sql());
                if (target != null) {
                    batches++;
                    inserts.putIfAbsent(target, statement.line());
                } else {
                    String removed = SqlScriptTools.droppedMysqlTable(statement.sql());
                    if (removed != null) dropped.putIfAbsent(removed, statement.line());
                }
            }
        }

        void validate() throws IOException {
            if (created.isEmpty() && dropped.isEmpty()) return; // Data-only backup.
            for (var insert : inserts.entrySet()) {
                if (!created.containsKey(insert.getKey())) {
                    if (created.size() == 1) {
                        var table = created.entrySet().iterator().next();
                        throw new IOException(tr("Respaldo incoherente. La línea %s crea %s, pero la línea %s inserta datos en %s. Genera un respaldo nuevo desde la base de origen.",
                                table.getValue(), SqlBackupService.quote(table.getKey()),
                                insert.getValue(), SqlBackupService.quote(insert.getKey())));
                    }
                    throw new IOException(tr("Respaldo incoherente. La línea %s inserta datos en %s, pero el archivo no crea esa tabla. Recupera el respaldo original o genéralo de nuevo.",
                            insert.getValue(), SqlBackupService.quote(insert.getKey())));
                }
            }
            for (var drop : dropped.entrySet()) {
                if (!created.containsKey(drop.getKey())) {
                    throw new IOException(tr("Respaldo incompleto. La línea %s elimina %s y falta su CREATE TABLE. No se ejecutó el archivo.",
                            drop.getValue(), SqlBackupService.quote(drop.getKey())));
                }
            }
        }
    }

    public static Report restore(Connection connection,Analysis analysis,Options options,SqlTransferControl control,Consumer<Progress> progress)throws Exception {
        return restore(connection, analysis, options, control, progress, null, () -> {
            if (options.createDatabase())
                execute(connection, "CREATE DATABASE IF NOT EXISTS " + SqlBackupService.quote(options.target())
                        + " CHARACTER SET utf8mb4", control);
            if (!options.target().isBlank()) connection.setCatalog(options.target());
        });
    }

    static Report restoreScheduled(JdbcSession session, Analysis analysis, String target,
                                   SqlTransferControl control, boolean verifiedBackup, Preparation beforeWrite) throws Exception {
        DatabaseType type = session.profile().type();
        if (verifiedBackup && PortableBackupService.supported(type)) {
            JdbcDatabaseContext.selectTaskTarget(session, target);
            return PortableBackupService.restore(session.connection(), type, analysis, control,
                    progress -> {}, item -> {}, beforeWrite);
        }
        // Database-name remapping is specific to MySQL-compatible imports.
        var options = new Options(target, false, !SqlBackupService.supported(type), false);
        return restore(session.connection(), analysis, options, control, progress -> {}, type, () -> {
            JdbcDatabaseContext.selectTaskTarget(session, target);
            beforeWrite.run();
        });
    }

    private static Report restore(Connection connection, Analysis analysis, Options options,
                                  SqlTransferControl control, Consumer<Progress> progress,
                                  DatabaseType type, Preparation prepare) throws Exception {
        if(!connection.getAutoCommit())throw new SQLException("La importación requiere una conexión independiente sin transacciones pendientes.");
        if(!options.preserveDatabaseNames()&&analysis.databases().size()>1)throw new IllegalArgumentException("El archivo contiene varias bases. Impórtalas respetando sus nombres originales o usa un archivo de una sola base.");
        if(!options.preserveDatabaseNames())SqlBackupService.quote(options.target());
        long completed=0,skipped=0;int line=1;
        // Materialize the exact reviewed bytes before executing the first statement.
        try(var channel = openReviewedFile(analysis, control)){
            prepare.run();
            connection.setAutoCommit(false);
            try (var reader = new SqlScriptReader(SqlFiles.decodedReader(Channels.newInputStream(channel)), type)) {
                SqlScriptReader.Statement statement;while((statement=reader.next())!=null){
                    control.check();line=statement.line();String sql=statement.sql();
                    if(!options.preserveDatabaseNames()&&SqlScriptTools.databaseDirective(sql)!=null){skipped++;continue;}
                    if(!options.preserveDatabaseNames()){
                        // A DROP DATABASE cannot be redirected safely to the target database.
                        var tokens=SqlScriptTools.tokens(sql);
                        if(tokens.size()>1&&tokens.get(0).is("DROP")&&(tokens.get(1).is("DATABASE")||tokens.get(1).is("SCHEMA")))throw new SQLException("DROP DATABASE no se permite al restaurar dentro de una base seleccionada.");
                        sql=SqlScriptTools.remap(sql,analysis.databases(),options.target());
                    }
                    if(options.omitDefiner())sql=SqlScriptTools.withoutDefiner(sql);
                    execute(connection,sql,control);completed++;progress.accept(new Progress(completed+skipped,analysis.statements(),line));
                }
                control.check();connection.commit();return new Report(completed,skipped);
            }catch(Exception error){try{connection.rollback();}catch(SQLException rollback){error.addSuppressed(rollback);}if(error instanceof java.util.concurrent.CancellationException)throw error;throw new ImportFailure(completed,line,error);}
        }
    }
    static java.nio.channels.FileChannel openReviewedFile(Analysis analysis, SqlTransferControl control) throws Exception {
        control.check();
        var snapshot = Files.createTempFile("adisdb-reviewed-", ".sql");
        java.nio.channels.FileChannel copy = null;
        try {
            copy = java.nio.channels.FileChannel.open(snapshot, StandardOpenOption.READ,
                    StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
            var digest = MessageDigest.getInstance("SHA-256");
            long bytes = 0;
            try (var input = Files.newInputStream(analysis.file())) {
                var buffer = java.nio.ByteBuffer.allocate(64 * 1024);
                for (int read; (read = input.read(buffer.array())) != -1;) {
                    control.check();
                    bytes += read;
                    if (bytes > analysis.bytes()) throw changedFile();
                    digest.update(buffer.array(), 0, read);
                    buffer.clear().limit(read);
                    while (buffer.hasRemaining()) copy.write(buffer);
                }
            }
            if (bytes != analysis.bytes() || !HexFormat.of().formatHex(digest.digest()).equals(analysis.sha256())) {
                throw changedFile();
            }
            control.check();
            return copy.position(0);
        } catch (Exception error) {
            try {
                if (copy != null) copy.close();
                else Files.deleteIfExists(snapshot);
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }

    private static IOException changedFile() {
        return new IOException("El archivo SQL cambió después de revisarlo. Vuelve a abrirlo antes de importar.");
    }

    private static void execute(Connection connection,String sql,SqlTransferControl control)throws SQLException {
        control.check();try(Statement statement=connection.createStatement()){
            control.active(statement);boolean rows=statement.execute(sql);
            // Consume all results so stored routine calls do not leave the connection out of sync.
            while(true){if(rows)try(ResultSet result=statement.getResultSet()){while(result.next())control.check();}else if(statement.getUpdateCount()==-1)break;rows=statement.getMoreResults();}
        }finally{control.active(null);}
    }
}
