package fileguard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileGuardTest {
    @TempDir
    Path temp;
    Path folder;
    SnapshotStore store;

    @BeforeEach
    void makeFolder() throws IOException {
        folder = Files.createDirectories(temp.resolve("files"));
        store = new SnapshotStore(temp.resolve("store"));
        write("notes.txt", "hello");
        write("work/plan.txt", "the plan");
    }

    void write(String name, String text) throws IOException {
        Path file = folder.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    Snapshot scan() throws IOException {
        return new FolderScanner(store.home(), List.of()).scan(folder, count -> { });
    }

    List<Change> changesSince(Snapshot before) throws IOException {
        return new SnapshotComparer().compare(before, scan());
    }

    @Test
    void hashMatchesTheKnownAnswer() throws IOException {
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                Hasher.hash(folder.resolve("notes.txt")));
    }

    @Test
    void nothingChanged() throws IOException {
        assertTrue(changesSince(scan()).isEmpty());
    }

    @Test
    void changedContentsAreFoundEvenWhenTheSizeIsTheSame() throws IOException {
        Snapshot before = scan();
        write("notes.txt", "jello");
        assertEquals(List.of(new Change(ChangeType.CHANGED, "notes.txt", "Same size, different contents")),
                changesSince(before));
    }

    @Test
    void addedAndDeletedFilesAreFound() throws IOException {
        Snapshot before = scan();
        Files.delete(folder.resolve("notes.txt"));
        write("new.txt", "something else");
        assertEquals(List.of(ChangeType.DELETED, ChangeType.ADDED),
                changesSince(before).stream().map(Change::type).toList());
    }

    @Test
    void movedFilesAreNotReportedAsDeleted() throws IOException {
        Snapshot before = scan();
        Files.move(folder.resolve("notes.txt"), folder.resolve("work/renamed.txt"));
        assertEquals(List.of(new Change(ChangeType.MOVED, "notes.txt", "Now at work/renamed.txt")),
                changesSince(before));
    }

    @Test
    void unreadableFoldersAreNotReportedAsDeleted() throws IOException {
        Snapshot before = scan();
        var files = new TreeMap<>(before.files());
        files.remove("work/plan.txt");
        var after = new Snapshot(Instant.now(), List.of(), files, new TreeSet<>(List.of("work")));
        assertEquals(List.of(ChangeType.UNREADABLE),
                new SnapshotComparer().compare(before, after).stream().map(Change::type).toList());
    }

    @Test
    void savedSnapshotsLoadBackTheSame() throws IOException {
        write("a name with spaces & \u00e9.txt", "x");
        Snapshot before = scan();
        store.save(folder, before, null);
        assertEquals(before, store.load(folder, null).orElseThrow());
    }

    @Test
    void noSnapshotGivesAnEmptyAnswer() throws IOException {
        assertTrue(store.load(folder, null).isEmpty());
    }

    @Test
    void editedSnapshotsAreRefused() throws IOException {
        store.save(folder, scan(), null);
        Path saved;
        try (var list = Files.list(store.home())) {
            saved = list.findFirst().orElseThrow();
        }
        Files.writeString(saved, Files.readString(saved).replace("notes", "other"));
        assertThrows(IOException.class, () -> store.load(folder, null));
        Files.writeString(saved, "");
        assertThrows(IOException.class, () -> store.load(folder, null));
    }

    @Test
    void itsOwnDataIsLeftOut() throws IOException {
        store = new SnapshotStore(folder.toRealPath().resolve(".file-guard"));
        store.save(folder, scan(), null);
        assertTrue(scan().files().keySet().stream().noneMatch(path -> path.contains(".file-guard")));
    }

    @Test
    void commandLineAnswers() throws IOException {
        assertEquals(2, Main.run(new String[]{"check", folder.toString()}, store, null));
        assertEquals(0, Main.run(new String[]{"snapshot", folder.toString()}, store, null));
        assertEquals(0, Main.run(new String[]{"check", folder.toString()}, store, null));
        write("notes.txt", "changed");
        assertEquals(1, Main.run(new String[]{"check", folder.toString()}, store, null));
        assertEquals(2, Main.run(new String[]{"check", "no-such-folder"}, store, null));
        assertEquals(2, Main.run(new String[]{"rubbish"}, store, null));
    }
}
