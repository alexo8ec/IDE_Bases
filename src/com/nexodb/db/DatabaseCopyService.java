package com.nexodb.db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.function.Consumer;

/** Copies to a new MySQL/MariaDB database through isolated sessions. */
public final class DatabaseCopyService {
    public record Report(int objects, long rows) {}

    private DatabaseCopyService() {}

    public static Report copy(JdbcSession source, String database, JdbcSession target, String destination,
                              Consumer<String> progress) throws Exception {
        if (!SqlBackupService.supported(source.profile().type()) || !SqlBackupService.supported(target.profile().type())
                || !ExplorerSql.userDatabase(database) || !ExplorerSql.userDatabase(destination)) {
            throw new IllegalArgumentException("La copia requiere dos bases de usuario de MySQL o MariaDB.");
        }
        var control = new SqlTransferControl();
        Path dump = Files.createTempFile("adisdb-copy-", ".sql");
        try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = target.openAuxiliary(false)) {
            var objects = SqlBackupService.objects(reader.connection(), database);
            String create = destinationDefinition(reader, database, destination);
            long rows = 0;
            SqlImportService.Analysis reviewed = null;
            if (!objects.isEmpty()) {
                var options = new SqlBackupService.Options(SqlBackupService.Mode.STRUCTURE_AND_DATA, false, false, true, true, true, true);
                rows = SqlBackupService.write(reader.connection(), source.profile().type(), database, objects, options, dump,
                        control, info -> progress.accept(info.object() + " · " + info.rows())).rows();
                reviewed = SqlImportService.analyze(dump, control);
                if (reviewed.databases().size() > 1) {
                    throw new SQLException("La copia contiene referencias a varias bases. Revisa un respaldo SQL antes de restaurarlo.");
                }
            }
            // An existing destination must fail before any restore statement runs.
            writer.execute(create, Integer.MAX_VALUE);
            if (reviewed != null) SqlImportService.restore(writer.connection(), reviewed,
                    new SqlImportService.Options(destination, false, false, true), control,
                    info -> progress.accept(info.completed() + " / " + info.total()));
            return new Report(objects.size(), rows);
        } finally {
            Files.deleteIfExists(dump);
        }
    }

    private static String destinationDefinition(JdbcSession reader, String database, String destination) throws SQLException {
        try (var query = reader.connection().prepareStatement(
                "SELECT DEFAULT_CHARACTER_SET_NAME,DEFAULT_COLLATION_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME=?")) {
            query.setString(1, database);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new SQLException("No se encontró la base de origen.");
                String charset = SqlBackupService.quote(rows.getString(1));
                String collation = SqlBackupService.quote(rows.getString(2));
                return "CREATE DATABASE " + SqlBackupService.quote(destination) + " CHARACTER SET " + charset + " COLLATE " + collation;
            }
        }
    }
}
