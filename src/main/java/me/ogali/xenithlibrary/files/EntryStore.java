package me.ogali.xenithlibrary.files;

import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps the entries of one yml file in memory and writes changes to disk on its own thread.
 * <ul>
 *     <li>The map here is the full content of the file, including entries that nobody could
 *     turn into an action or condition. An entry leaves the file only through {@link #remove}.</li>
 *     <li>Values are copied when they are put, so the writer never sees a live object.</li>
 *     <li>All writes happen one at a time, on one thread. Changes made during a write
 *     are covered by a single following write.</li>
 *     <li>A write goes to a temporary file that then replaces the real one, so a crash
 *     leaves either the old file or the new one. The previous file is kept as ".bak".</li>
 *     <li>{@link #close} blocks until everything is on disk.</li>
 * </ul>
 */
public final class EntryStore {
    private static final long RETRY_SECONDS = 5;
    private static final int CLOSE_ATTEMPTS = 5;
    private static final long CLOSE_TIMEOUT_SECONDS = 30;

    private final Path file;
    private final Path backup;
    private final Path temp;
    private final Logger logger;
    private final ScheduledThreadPoolExecutor writer;

    // Guarded by "this". The values are private copies that never change.
    private final Map<String, Object> entries = new LinkedHashMap<>();
    private long version;
    private boolean writeQueued;
    private boolean closed;

    // Written on the writer thread, and by close() once that thread has ended
    private volatile long savedVersion;
    private boolean failureReported;

    /**
     * Opens the store and reads the file. Damaged content is moved aside, never overwritten.
     *
     * @throws IOException if the file exists but can't be read or moved aside
     */
    public EntryStore(Path file, Logger logger) throws IOException {
        this.file = file;
        this.backup = file.resolveSibling(file.getFileName() + ".bak");
        this.temp = file.resolveSibling(file.getFileName() + ".tmp");
        this.logger = logger;

        Files.createDirectories(file.toAbsolutePath().getParent());
        load();

        this.writer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "Xenith-save-" + file.getFileName());
            thread.setDaemon(true);
            return thread;
        });
        // close() writes whatever is left itself, so it doesn't wait for queued tasks
        writer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        if (version > 0) queueWrite();
    }

    /**
     * Returns a copy of all entries, which the caller may change freely.
     */
    public synchronized Map<String, Object> all() {
        return YamlCodec.plainMap(entries);
    }

    public synchronized boolean contains(String id) {
        return entries.containsKey(id);
    }

    /**
     * Adds or replaces an entry and queues a write if that changed anything.
     */
    public synchronized void put(String id, Object value) {
        Object copy = YamlCodec.plain(value);
        if (entries.containsKey(id) && Objects.equals(entries.get(id), copy)) return;
        requireOpen();
        entries.put(id, copy);
        version++;
        queueWrite();
    }

    public synchronized void remove(String id) {
        if (!entries.containsKey(id)) return;
        requireOpen();
        entries.remove(id);
        version++;
        queueWrite();
    }

    /**
     * Writes everything that is still unsaved and waits for it.
     */
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        writer.shutdown(); // lets a running write finish and drops queued ones
        try {
            if (!writer.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                logger.severe("Gave up waiting for " + file + " to be written.");
                return;
            }
            for (int attempt = 1; !writeIfChanged(); attempt++) {
                if (attempt == CLOSE_ATTEMPTS) {
                    logger.severe("The latest changes to " + file + " could not be saved.");
                    return;
                }
                Thread.sleep(200);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.severe("Interrupted while saving " + file + "; the latest changes may be missing.");
        }
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException(file.getFileName() + " is already closed");
    }

    private synchronized void queueWrite() {
        if (writeQueued || closed) return;
        writeQueued = true;
        writer.execute(this::runWrite);
    }

    private void runWrite() {
        synchronized (this) {
            writeQueued = false;
        }
        if (writeIfChanged()) return;

        synchronized (this) {
            if (writeQueued || closed) return;
            writeQueued = true;
            writer.schedule(this::runWrite, RETRY_SECONDS, TimeUnit.SECONDS);
        }
    }

    /**
     * @return false if there was something to write and it failed
     */
    private boolean writeIfChanged() {
        Map<String, Object> snapshot;
        long snapshotVersion;
        synchronized (this) {
            if (version == savedVersion) return true;
            snapshot = new LinkedHashMap<>(entries);
            snapshotVersion = version;
        }
        try {
            write(YamlCodec.dump(snapshot));
            savedVersion = snapshotVersion;
            if (failureReported) logger.info("Saved " + file + " after an earlier failure.");
            failureReported = false;
            return true;
        } catch (IOException | RuntimeException e) {
            if (!failureReported) {
                logger.log(Level.SEVERE, "Failed to save " + file + ". The old file is untouched; retrying.", e);
            }
            failureReported = true;
            return false;
        }
    }

    private void write(String text) throws IOException {
        writeAndSync(temp, text.getBytes(StandardCharsets.UTF_8));
        if (Files.exists(file) && Files.size(file) > 0) {
            Path backupTemp = backup.resolveSibling(backup.getFileName() + ".tmp");
            Files.copy(file, backupTemp, StandardCopyOption.REPLACE_EXISTING);
            replace(backupTemp, backup);
        }
        replace(temp, file);
    }

    private static void writeAndSync(Path target, byte[] bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(target, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    private static void replace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // -------------------------------------------------------------------------
    // Loading
    // -------------------------------------------------------------------------

    private void load() throws IOException {
        if (!Files.exists(file)) return;

        // We never write an empty file, so one that has a backup was cut short.
        boolean cutShort = Files.size(file) == 0 && Files.exists(backup);
        if (!cutShort) {
            try {
                entries.putAll(YamlCodec.parse(Files.readString(file)));
                return;
            } catch (YAMLException | CharacterCodingException e) {
                logger.log(Level.SEVERE, file + " is damaged and can't be read.", e);
            }
        }

        Path aside = file.resolveSibling(file.getFileName() + ".damaged-" + System.currentTimeMillis());
        Files.move(file, aside);
        logger.severe("Moved the damaged " + file.getFileName() + " to " + aside.getFileName() + ".");
        restoreBackup();
    }

    private void restoreBackup() throws IOException {
        if (!Files.exists(backup)) {
            logger.severe("There is no backup of " + file.getFileName() + ", so it starts empty.");
            return;
        }
        try {
            entries.putAll(YamlCodec.parse(Files.readString(backup)));
            version++; // write the restored entries back
            logger.warning("Restored " + entries.size() + " entries from " + backup.getFileName()
                    + ". The very last change may be missing.");
        } catch (YAMLException | CharacterCodingException e) {
            logger.log(Level.SEVERE, backup + " can't be read either, so " + file.getFileName() + " starts empty.", e);
        }
    }
}
