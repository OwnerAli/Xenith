package me.ogali.xenithlibrary.files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class EntryStoreTest {
    private static final Logger LOGGER = Logger.getAnonymousLogger();

    static {
        LOGGER.setLevel(Level.OFF);
    }

    enum Hand {MAIN_HAND}

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve("actions.yml");
    }

    private EntryStore open() throws IOException {
        return new EntryStore(file(), LOGGER);
    }

    private Map<String, Object> reopen() throws IOException {
        EntryStore store = open();
        store.close();
        return store.all();
    }

    @Test
    void closeWaitsUntilEverythingIsOnDisk() throws IOException {
        EntryStore store = open();
        for (int i = 0; i < 2000; i++) store.put("a" + i, Map.of("message", "&aHi §b" + i + " ✔: 'x' # y\nz"));
        for (int i = 0; i < 2000; i += 2) store.remove("a" + i);
        store.close();

        assertEquals(store.all(), reopen());
        assertEquals(1000, reopen().size());
    }

    @Test
    void savesInTheBackgroundWithoutClosing() throws Exception {
        EntryStore store = open();
        store.put("a", Map.of("chance", 5.0));
        for (int i = 0; i < 200 && !Files.exists(file()); i++) Thread.sleep(20);
        assertTrue(Files.readString(file()).contains("chance: 5.0"));
        store.close();
    }

    @Test
    void parallelChangesAreAllKept() throws Exception {
        EntryStore store = open();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int owner = t;
            threads.add(Thread.ofPlatform().start(() -> {
                for (int i = 0; i < 200; i++) store.put(owner + "-" + i, Map.of("n", i));
            }));
        }
        for (Thread thread : threads) thread.join();
        store.close();
        assertEquals(1600, reopen().size());
    }

    @Test
    void laterChangesToAPutValueAreNotSaved() throws IOException {
        List<String> ids = new ArrayList<>(List.of("one"));
        EntryStore store = open();
        store.put("a", Map.of("actions", ids));
        ids.add("two");
        store.close();
        assertEquals(Map.of("a", Map.of("actions", List.of("one"))), reopen());
    }

    @Test
    void readsEnumTagsFromOlderVersionsAndWritesPlainNames() throws IOException {
        Files.writeString(file(), """
                sharp:
                  type: TOOL_NAME
                  hand: !!me.ogali.xenithlibrary.conditions.domain.HandSlot 'OFF_HAND'
                """);
        EntryStore store = open();
        assertEquals(Map.of("type", "TOOL_NAME", "hand", "OFF_HAND"), store.all().get("sharp"));
        store.put("other", Map.of("hand", Hand.MAIN_HAND));
        store.close();
        assertFalse(Files.readString(file()).contains("!!"));
        assertEquals(Map.of("hand", "MAIN_HAND"), reopen().get("other"));
    }

    @Test
    void readsFilesSavedByNotepadWithAByteOrderMark() throws IOException {
        Files.writeString(file(), "\uFEFFa:\r\n  type: WORLD\r\n");
        assertEquals(Map.of("a", Map.of("type", "WORLD")), reopen());
    }

    @Test
    void emptiedFileIsRestoredFromBackup() throws IOException {
        EntryStore store = open();
        store.put("a", Map.of("n", 1));
        store.close();
        store = open();
        store.put("b", Map.of("n", 2));
        store.close(); // the backup now holds "a"

        Files.writeString(file(), "");
        assertEquals(Map.of("a", Map.of("n", 1)), reopen());
        assertTrue(Files.readString(file()).contains("a:"));
    }

    @Test
    void damagedFileIsKeptAside() throws IOException {
        Files.writeString(file(), "a: [1, 2\nb: }");
        EntryStore store = open();
        store.put("new", Map.of("n", 1));
        store.close();

        try (Stream<Path> files = Files.list(dir)) {
            Path aside = files.filter(f -> f.getFileName().toString().contains(".damaged-")).findFirst().orElseThrow();
            assertEquals("a: [1, 2\nb: }", Files.readString(aside));
        }
        assertEquals(1, reopen().size());
    }

    @Test
    void deletingEverythingDoesNotBringTheBackupBack() throws IOException {
        EntryStore store = open();
        store.put("a", Map.of("n", 1));
        store.close();
        store = open();
        store.remove("a");
        store.close();
        assertTrue(reopen().isEmpty());
    }

    @Test
    void failedWriteKeepsTheOldFileAndIsRetriedOnClose() throws Exception {
        EntryStore store = open();
        store.put("a", Map.of("n", 1));
        store.close();
        String before = Files.readString(file());

        store = open();
        Path blocker = Files.createDirectory(dir.resolve("actions.yml.tmp"));
        store.put("b", Map.of("n", 2));
        Thread.sleep(200);
        assertEquals(before, Files.readString(file()));

        Files.delete(blocker);
        store.close();
        assertEquals(2, reopen().size());
    }

    @Test
    void unchangedStoreDoesNotTouchTheFile() throws IOException {
        String text = "# my notes\na:\n  type: WORLD\n";
        Files.writeString(file(), text);
        EntryStore store = open();
        store.put("a", Map.of("type", "WORLD"));
        store.close();
        assertEquals(text, Files.readString(file()));
    }
}
