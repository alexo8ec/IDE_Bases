package com.nexodb.ui;

import com.nexodb.db.JdbcSession;
import com.nexodb.db.SchemaItem;
import com.nexodb.db.TransferCompatibilityPolicy;
import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;

import java.nio.file.Path;
import java.sql.Statement;

/** Exercises replacement through an isolated H2 staging table. */
public final class TableCopyStagingTest {
    public static void main(String[] args) throws Exception {
        Path driver = Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath();
        ConnectionProfile sourceProfile = profile("stage-source");
        ConnectionProfile targetProfile = profile("stage-target");
        try (JdbcSession source = JdbcSession.open(sourceProfile, new char[0]);
             JdbcSession target = JdbcSession.open(targetProfile, new char[0])) {
            try (Statement sql = source.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT)");
                sql.execute("INSERT INTO items VALUES (1, 'nuevo', 10), (2, 'otro', 20)");
            }
            try (Statement sql = target.connection().createStatement()) {
                sql.execute("CREATE TABLE items(id INT PRIMARY KEY, label VARCHAR(40), qty INT)");
                sql.execute("INSERT INTO items VALUES (9, 'anterior', 99)");
            }
            var table = new SchemaItem(SchemaItem.Kind.TABLE, null, "PUBLIC", "ITEMS", "");
            var report = TableCopyDialog.copyTable(source, table, target, "PUBLIC", "ITEMS", true, true, true, false,
                    TransferCompatibilityPolicy.Mode.STRICT);
            if (!report.warnings().stream().anyMatch(value -> value.contains("staging")))
                throw new AssertionError("No se informó el reemplazo protegido por staging");
            try (Statement sql = target.connection().createStatement(); var rows = sql.executeQuery("SELECT id,label,qty FROM PUBLIC.ITEMS ORDER BY id")) {
                if (!rows.next() || rows.getInt(1) != 1 || !"nuevo".equals(rows.getString(2)) || rows.getInt(3) != 10)
                    throw new AssertionError("La primera fila no llegó al destino");
                if (!rows.next() || rows.getInt(1) != 2 || !"otro".equals(rows.getString(2)) || rows.getInt(3) != 20)
                    throw new AssertionError("La segunda fila no llegó al destino");
                if (rows.next()) throw new AssertionError("El destino conserva filas antiguas");
            }
            source.setAutoCommit(false);
            source.execute("INSERT INTO PUBLIC.ITEMS VALUES (3, 'pendiente', 30)", 1);
            try (JdbcSession reader = source.openAuxiliary(true); JdbcSession writer = source.openAuxiliary(false)) {
                var duplicate = TableCopyDialog.copyTable(reader, table, writer, "PUBLIC", "ITEMS_COPY",
                        true, true, false, false, TransferCompatibilityPolicy.Mode.STRICT);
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
        }
        System.out.println("TableCopyStagingTest: OK (reemplazo H2 y duplicado aislado)");
    }

    private static ConnectionProfile profile(String id) {
        return new ConnectionProfile(id, id, DatabaseType.H2, "", 0, "mem:" + id + ";DB_CLOSE_DELAY=-1", "sa",
                "jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1", "org.h2.Driver", Path.of(System.getProperty("nexodb.test.h2Jar", "build/h2-test.jar")).toAbsolutePath().toString(), false);
    }
}
