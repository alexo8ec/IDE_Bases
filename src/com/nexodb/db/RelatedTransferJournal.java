package com.nexodb.db;

import com.nexodb.util.AtomicProperties;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.stream.IntStream;

import static com.nexodb.util.I18n.tr;

/** Records acknowledged commits without persisting keys, SQL or row values. */
final class RelatedTransferJournal implements AutoCloseable {
    private final Path report;
    private final FileChannel lease;
    private final FileLock lock;
    private final Properties state;

    private RelatedTransferJournal(Path report, FileChannel lease, FileLock lock, Properties state) {
        this.report = report;
        this.lease = lease;
        this.lock = lock;
        this.state = state;
    }

    static RelatedTransferJournal open(Path folder, String route, String scope, List<String> tables) throws SQLException {
        FileChannel lease = null;
        try {
            Files.createDirectories(folder);
            lease = FileChannel.open(folder.resolve(route + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock lock = lease.tryLock();
            if (lock == null) throw new OverlappingFileLockException();
            Path report = folder.resolve(scope + ".properties");
            Properties state = AtomicProperties.read(report);
            // Older reports used COMPLETE even when final verification found missing keys.
            if ("COMPLETE".equals(state.getProperty("result"))
                    && IntStream.range(0, tables.size()).noneMatch(table -> count(state, table + ".missing") > 0)) {
                state.clear();
            }
            state.setProperty("format", "adisdb-related-transfer-1");
            state.setProperty("result", "RUNNING");
            state.remove("activeTable");
            state.remove("phase");
            state.remove("sqlState");
            for (int i = 0; i < tables.size(); i++) {
                String prefix = i + ".";
                state.setProperty(prefix + "table", tables.get(i));
                state.putIfAbsent(prefix + "confirmed", "0");
                long unacknowledged = count(state, prefix + "unacknowledged") + count(state, prefix + "pendingCommit");
                state.setProperty(prefix + "unacknowledged", Long.toString(unacknowledged));
                state.remove(prefix + "pendingCommit");
                for (String field : List.of("checked", "matching", "missing", "different", "extra")) {
                    state.remove(prefix + field);
                }
            }
            var journal = new RelatedTransferJournal(report, lease, lock, state);
            journal.save();
            return journal;
        } catch (IOException | SQLException | IllegalArgumentException | OverlappingFileLockException error) {
            if (lease != null) try { lease.close(); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            if (error instanceof SQLException failure) throw failure;
            String message = error instanceof OverlappingFileLockException
                    ? tr("Ya hay una migración por lotes activa para estas conexiones y destino.")
                    : tr("No se pudo abrir el registro de avance de la migración.");
            throw new SQLException(message, error);
        }
    }

    void processing(int table, String phase) throws SQLException {
        state.setProperty("activeTable", state.getProperty(table + ".table"));
        state.setProperty("phase", phase);
        save();
    }

    void pending(int table, int size) throws SQLException {
        state.setProperty(table + ".pendingCommit", Integer.toString(size));
        save();
    }

    void confirmed(int table, int size) throws SQLException {
        String key = table + ".confirmed";
        String previous = state.getProperty(key);
        state.setProperty(key, Long.toString(count(state, key) + size));
        state.remove(table + ".pendingCommit");
        try {
            save();
        } catch (SQLException failure) {
            if (previous == null) state.remove(key);
            else state.setProperty(key, previous);
            state.setProperty(table + ".pendingCommit", Integer.toString(size));
            throw failure;
        }
    }

    void reconciled(int table, RelatedRowTransfer.Comparison result) throws SQLException {
        state.setProperty(table + ".checked", "true");
        state.setProperty(table + ".matching", Long.toString(result.matching()));
        state.setProperty(table + ".different", Long.toString(result.different()));
        state.setProperty(table + ".missing", Long.toString(result.missing()));
        state.setProperty(table + ".extra", Long.toString(result.extra()));
        save();
    }

    void stopped(String outcome, SQLException failure) {
        state.setProperty("result", outcome);
        if (failure != null && failure.getSQLState() != null) state.setProperty("sqlState", failure.getSQLState());
        try {
            save();
        } catch (SQLException saveFailure) {
            if (failure != null) failure.addSuppressed(saveFailure);
        }
    }

    void finish(boolean incomplete) throws SQLException {
        state.setProperty("result", incomplete ? "INCOMPLETE" : "COMPLETE");
        state.remove("activeTable");
        state.remove("phase");
        state.remove("sqlState");
        save();
    }

    Path report() { return report; }

    private void save() throws SQLException {
        try {
            persist();
        } catch (IOException failure) {
            throw new SQLException(tr("No se pudo guardar el avance de la migración."), failure);
        }
    }

    private void persist() throws IOException {
        // A Windows reader can briefly deny replacement of the journal. Retry only the file write.
        String destination = report.toAbsolutePath().toString();
        for (int delay = 25; ; delay *= 2) {
            try {
                AtomicProperties.write(report, state);
                return;
            } catch (FileSystemException failure) {
                if (File.separatorChar != '\\' || delay > 200 || !destination.equals(failure.getOtherFile())
                        || !(failure instanceof AccessDeniedException || failure.getClass() == FileSystemException.class)) {
                    throw failure;
                }
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    var stopped = new InterruptedIOException(failure.getMessage());
                    stopped.initCause(failure);
                    throw stopped;
                }
            }
        }
    }

    private static long count(Properties properties, String key) {
        return Long.parseLong(properties.getProperty(key, "0"));
    }

    @Override public void close() throws SQLException {
        try (lease) {
            lock.release();
        } catch (IOException error) {
            throw new SQLException(tr("No se pudo cerrar el registro de avance de la migración."), error);
        }
    }
}
