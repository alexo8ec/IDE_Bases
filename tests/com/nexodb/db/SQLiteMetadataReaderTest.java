package com.nexodb.db;

import com.nexodb.model.ConnectionProfile;
import com.nexodb.model.DatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Statement;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Properties;

/** Verifies SQLite's native table_xinfo path preserves generated/hidden columns. */
public final class SQLiteMetadataReaderTest {
    public static void main(String[] args) throws Exception {
        Path root = Path.of("build/sqlite-metadata-test").toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("generated.sqlite");
        Path driver = Path.of("build/sqlite-test.jar").toAbsolutePath();
        if (!Files.isRegularFile(driver)) throw new AssertionError("Falta el controlador SQLite de prueba");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{driver.toUri().toURL()})) {
            var sqlite = (java.sql.Driver) Class.forName("org.sqlite.JDBC", true, loader).getDeclaredConstructor().newInstance();
            try (var connection = sqlite.connect("jdbc:sqlite:" + file, new Properties())) {
                // Opening once creates a valid SQLite header; the application
                // intentionally refuses to create missing files itself.
            }
        }
        ConnectionProfile profile = SQLiteConnectionTest.profile(file, driver, false);
        try (JdbcSession session = JdbcSession.open(profile, new char[0])) {
            try (Statement statement = session.connection().createStatement()) {
                statement.execute("DROP TABLE IF EXISTS generated");
                statement.execute("CREATE TABLE generated (id INTEGER PRIMARY KEY, raw TEXT, normalized TEXT GENERATED ALWAYS AS (lower(raw)) STORED)");
                statement.execute("DROP TRIGGER IF EXISTS generated_trigger");
                statement.execute("CREATE TRIGGER generated_trigger AFTER INSERT ON generated BEGIN SELECT 1; END");
            }
            var schema = SchemaMetadataReader.read(session, "");
            var table = schema.objects().get("table:generated");
            if (table == null) throw new AssertionError("No se leyó la tabla SQLite");
            var generated = table.columns().get("normalized");
            if (generated == null || !generated.generated() || generated.hidden())
                throw new AssertionError("table_xinfo no conservó la columna generada como visible");
            if (!table.columns().containsKey("id") || !table.columns().containsKey("raw"))
                throw new AssertionError("table_xinfo omitió columnas ordinarias");
            var triggers = SchemaObjectLister.listSqliteTriggers(session, "main");
            if (triggers.stream().noneMatch(trigger -> "generated_trigger".equals(trigger.name())
                    && trigger.remarks().toLowerCase(java.util.Locale.ROOT).contains("generated")))
                throw new AssertionError("sqlite_master no devolvió el trigger creado en el archivo de prueba");
        }
        System.out.println("SQLiteMetadataReaderTest: OK (table_xinfo y triggers nativos conservan metadatos visibles)");
    }
}
