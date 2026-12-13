package com.nexodb.db;

import static com.nexodb.util.I18n.tr;
import com.nexodb.model.*;
import java.net.URI;
import java.nio.file.*;
import java.io.InputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.sql.*;
import java.lang.reflect.*;

/** Opens existing local SQLite files in place. A misspelled path never creates a database. */
public final class SQLiteSupport {
    private static final Pattern WINDOWS_FILE_ID = Pattern.compile("(?i)\\b0x[0-9a-f]{16,32}\\b");

    private SQLiteSupport() {}

    static Path checkpointFile(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("PRAGMA database_list")) {
            while (rows.next()) {
                String file = rows.getString("file");
                if ("main".equals(rows.getString("name")) && file != null && !file.isBlank()) {
                    return Path.of(file).toRealPath();
                }
            }
        } catch (java.io.IOException | InvalidPathException error) {
            throw new SQLException(tr("No se pudo comprobar la ruta del archivo SQLite."), error);
        }
        throw new SQLException(tr("La copia por lotes requiere un archivo SQLite existente."));
    }

    /** A path can point to a different file after a restore or atomic replacement. */
    static List<String> fileIdentity(String file) throws SQLException {
        if (file.isBlank()) return List.of(""); // In-memory SQLite has no file identity.
        try {
            Path real = Path.of(file).toRealPath();
            var attributes = Files.readAttributes(real, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) throw new IOException("SQLite requires a regular file");
            Object key = attributes.fileKey();
            if (key == null && java.io.File.separatorChar == '\\') {
                Object volume = Files.getFileStore(real).getAttribute("volume:vsn");
                if (volume == null) throw new IOException("Windows did not provide a volume identifier");
                return List.of(real.toString(), volume.toString(), windowsFileId(real));
            }
            if (key == null) throw new IOException("The file system did not provide a file identifier");
            return List.of(real.toString(), key.toString());
        } catch (IOException | InvalidPathException | UnsupportedOperationException failure) {
            throw accessDenied("comprobar la identidad del archivo", failure);
        }
    }

    private static String windowsFileId(Path file) throws IOException {
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null || systemRoot.isBlank()) throw new IOException("Windows system directory unavailable");
        Path fsutil = Path.of(systemRoot, "System32", "fsutil.exe");
        Process process = new ProcessBuilder(fsutil.toString(), "file", "queryfileid", file.toString())
                .redirectErrorStream(true).start();
        try (InputStream output = process.getInputStream()) {
            if (!process.waitFor(3, TimeUnit.SECONDS)) throw new IOException("File identity query timed out");
            String result = new String(output.readNBytes(2048), StandardCharsets.ISO_8859_1).replace("\0", "");
            var identifier = WINDOWS_FILE_ID.matcher(result);
            if (process.exitValue() != 0 || !identifier.find()) throw new IOException("Windows did not provide a file identifier");
            return identifier.group().toLowerCase(java.util.Locale.ROOT);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("File identity query interrupted", stopped);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    static void requireWritableFile(JdbcSession session) throws SQLException {
        Connection connection = session.connection();
        if (session.profile().readOnly() || session.getReadOnly()
                || !"0".equals(StoredObjectService.scalar(connection, "PRAGMA query_only")))
            throw accessDenied("escritura habilitada", null);
        Path file;
        try {
            file = checkpointFile(connection);
        } catch (SQLException failure) {
            throw accessDenied("un archivo de destino accesible", failure);
        }
        // Opening an existing file for writing without CREATE or TRUNCATE checks OS access.
        // This leaves SQLite's data and transaction state untouched.
        try (var ignored = FileChannel.open(file, StandardOpenOption.WRITE)) {
            return;
        } catch (IOException failure) {
            throw accessDenied("escritura del archivo de destino", failure);
        }
    }

    private static SQLException accessDenied(String requirement, Throwable cause) {
        var denied = new ScheduledMigrationAccess.Denied(requirement, "SQLite · main");
        if (cause != null) denied.initCause(cause);
        return denied;
    }
    /** Xerial cannot switch JDBC read-only after a SELECT. Enforce it with SQLite's
     * connection-local query_only pragma, while preserving the file opening mode. */
    static Connection wrap(Connection nativeConnection, boolean fileReadOnly) throws SQLException {
        final boolean[] readOnly = {nativeConnection.isReadOnly()};
        return (Connection) Proxy.newProxyInstance(SQLiteSupport.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("isReadOnly")) return readOnly[0];
            if (name.equals("setReadOnly")) {
                boolean requested = (Boolean) args[0];
                if (fileReadOnly && !requested) throw new SQLException(tr("Esta conexión abre el archivo SQLite en solo lectura. Edita el perfil para permitir escritura."));
                if (requested == readOnly[0]) return null;
                if (!nativeConnection.getAutoCommit()) throw new SQLException(tr("Finaliza la transacción antes de cambiar el modo de lectura."));
                try (Statement s = nativeConnection.createStatement()) { s.execute(requested ? "PRAGMA query_only=ON" : "PRAGMA query_only=OFF"); }
                readOnly[0] = requested; return null;
            }
            try { return method.invoke(nativeConnection, args); }
            catch (InvocationTargetException error) { throw error.getCause(); }
        });
    }
    public static ConnectionProfile prepare(ConnectionProfile profile) throws Exception {
        if (profile.type() != DatabaseType.SQLITE) return profile;
        String url = profile.jdbcUrl();
        String location = url.startsWith("jdbc:sqlite:") ? url.substring("jdbc:sqlite:".length()) : profile.database();
        if (location.isBlank()) throw new IllegalArgumentException(tr("Selecciona un archivo SQLite existente."));
        if (location.equals(":memory:")) return profile;
        Path file;
        try {
            // Ignore URL options here; the application controls the opening mode below.
            if (location.startsWith("file:")) {
                int query = location.indexOf('?');
                file = Path.of(URI.create(query < 0 ? location : location.substring(0,query)));
            } else file = Path.of(location);
        } catch (IllegalArgumentException error) { throw new IllegalArgumentException(tr("La ruta del archivo SQLite no es válida.")); }
        file = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) throw new IllegalArgumentException(tr("No se encontró un archivo SQLite legible en la ruta indicada.") + "\n" + file);
        if (Files.size(file) > 0) try (InputStream input = Files.newInputStream(file)) {
            if (!Arrays.equals(input.readNBytes(16), "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII))) throw new IllegalArgumentException(tr("El archivo no tiene formato SQLite o está cifrado. Selecciona el archivo principal, no un archivo WAL o SHM."));
        }
        String canonical = "jdbc:sqlite:" + file.toUri().toASCIIString() + (profile.readOnly() ? "?mode=ro" : "?mode=rw");
        return new ConnectionProfile(profile.id(), profile.name(), DatabaseType.SQLITE, "", 0, file.toString(), "", canonical,
                profile.driverClass(), profile.driverJar(), AuthenticationMode.DATABASE, profile.ssh(), profile.readOnly());
    }
}
