package fileguard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeaturesTest {
    private static final byte[] PROGRAM = HexFormat.of().parseHex("4d5a90000300000004000000ffff0000");
    @TempDir
    Path temp;
    Path folder;
    SnapshotStore store;

    @BeforeEach
    void makeFolder() throws IOException {
        folder = Files.createDirectories(temp.resolve("files")).toRealPath();
        store = new SnapshotStore(temp.resolve("store"));
        Files.writeString(folder.resolve("notes.txt"), "hello");
    }

    static char[] password() {
        return "a test password".toCharArray();
    }

    FolderScanner scanner(String... ignored) throws IOException {
        return new FolderScanner(store.home(), List.of(ignored));
    }

    Snapshot scan(String... ignored) throws IOException {
        return scanner(ignored).scan(folder, count -> { });
    }

    @Test
    void sealedSnapshotsNeedTheRightPassword() throws IOException {
        Snapshot before = scan();
        store.save(folder, before, password());
        assertTrue(store.isSealed(folder));
        assertEquals(before, store.load(folder, password()).orElseThrow());
        assertThrows(IOException.class, () -> store.load(folder, "wrong".toCharArray()));
        assertThrows(IOException.class, () -> store.load(folder, null));
    }

    @Test
    void aSealedSnapshotCannotBeSwappedForAnUnsealedOne() throws IOException {
        store.save(folder, scan(), password());
        Files.writeString(folder.resolve("notes.txt"), "tampered");
        store.save(folder, scan(), null); // what an attacker without the password could do
        assertThrows(IOException.class, () -> store.load(folder, password()));
    }

    @Test
    void snapshotsFromVersion1StillWork() throws IOException {
        String text = "file-guard 1\nfolder\n2026-12-22T01:00:00Z\n" + Hasher.hash("jello".getBytes()) + " 5 notes.txt\n";
        store.save(folder, scan(), null);
        try (var files = Files.list(store.home())) {
            Files.writeString(files.findFirst().orElseThrow(), text + Hasher.hash(text.getBytes()) + "\n");
        }
        Snapshot old = store.load(folder, null).orElseThrow();
        assertEquals(List.of(new Change(ChangeType.CHANGED, "notes.txt", "Same size, different contents")),
                new SnapshotComparer().compare(old, scan()));
    }

    @Test
    void disguisedFilesAreFound() throws IOException {
        assertEquals("a Windows program", FileType.disguise("photos/holiday.jpg", PROGRAM));
        assertEquals("a Windows program", FileType.disguise("Report.DOCX", PROGRAM));
        assertEquals("", FileType.disguise("plugin.dll", PROGRAM));
        assertEquals("", FileType.disguise("photo.jpg", HexFormat.of().parseHex("89504e470d0a1a0a")));
        assertEquals("", FileType.disguise("setup.EXE", PROGRAM));
        assertEquals("", FileType.disguise("notes.txt", "MZ is my initials".getBytes()));
        assertEquals("a ZIP archive", FileType.disguise("song.mp3", HexFormat.of().parseHex("504b0304")));
        assertEquals("", FileType.disguise("essay.docx", HexFormat.of().parseHex("504b0304")));
        assertEquals("a PDF", FileType.disguise("photo.png", "%PDF-1.7".getBytes()));
        assertEquals("", FileType.disguise("empty.jpg", new byte[0]));

        Snapshot before = scan();
        Files.write(folder.resolve("invoice.pdf"), PROGRAM);
        assertEquals(List.of(new Change(ChangeType.SUSPICIOUS, "invoice.pdf", "New, and really a Windows program")),
                new SnapshotComparer().compare(before, scan()));
    }

    @Test
    void puttingAnOldDateBackIsFound() throws IOException {
        Path file = folder.resolve("notes.txt");
        FileTime old = FileTime.from(Instant.parse("2026-01-05T09:00:00Z"));
        Files.setLastModifiedTime(file, old);
        Snapshot before = scan();
        Files.writeString(file, "jello");
        assertEquals(ChangeType.CHANGED, new SnapshotComparer().compare(before, scan()).get(0).type());
        Files.setLastModifiedTime(file, old);
        assertEquals(ChangeType.SUSPICIOUS, new SnapshotComparer().compare(before, scan()).get(0).type());
    }

    @Test
    void chosenFilesAreLeftOut() throws IOException {
        Files.createDirectories(folder.resolve("node_modules/deep"));
        Files.writeString(folder.resolve("node_modules/deep/a.js"), "x");
        Files.writeString(folder.resolve("a.tmp"), "x");
        Snapshot now = scan("*.tmp", "node_modules");
        assertEquals(1, now.files().size());
        store.save(folder, now, null);
        assertEquals(List.of("*.tmp", "node_modules"), store.load(folder, null).orElseThrow().ignored());
        assertThrows(IOException.class, () -> scanner("[broken"));
    }

    /** Keeps waiting until the change turns up, because computers notice at different speeds. */
    static List<Change> waitFor(LiveWatch watch, Predicate<Change> wanted) throws IOException, InterruptedException {
        var seen = new ArrayList<Change>();
        long end = System.nanoTime() + 20_000_000_000L;
        while (System.nanoTime() < end) {
            seen.addAll(watch.next(200));
            if (seen.stream().anyMatch(wanted)) {
                return seen;
            }
        }
        throw new AssertionError("Not seen. These were: " + seen);
    }

    @Test
    void changesAreSeenLive() throws Exception {
        Snapshot before = scan();
        Files.writeString(folder.resolve("early.txt"), "made before watching began");
        try (var watch = new LiveWatch(folder, before, scanner("*.tmp"))) {
            assertEquals(List.of(ChangeType.ADDED), watch.catchUp().stream().map(Change::type).toList());
            Files.writeString(folder.resolve("notes.txt"), "hello again");
            waitFor(watch, c -> c.type() == ChangeType.CHANGED && c.path().equals("notes.txt"));

            Files.createDirectories(folder.resolve("new/deep"));
            Files.writeString(folder.resolve("new/deep/a.txt"), "one");
            waitFor(watch, c -> c.type() == ChangeType.ADDED && c.path().equals("new/deep/a.txt"));
            Files.writeString(folder.resolve("new/deep/a.txt"), "changed");
            waitFor(watch, c -> c.type() == ChangeType.CHANGED && c.path().equals("new/deep/a.txt"));

            Files.writeString(folder.resolve("ignored.tmp"), "x");
            Files.delete(folder.resolve("notes.txt"));
            List<Change> last = waitFor(watch, c -> c.type() == ChangeType.DELETED && c.path().equals("notes.txt"));
            assertTrue(last.stream().noneMatch(c -> c.path().endsWith(".tmp")));
        }
    }

    @Test
    void manyFastChangesLookLikeRansomware() throws Exception {
        for (int i = 0; i < 40; i++) {
            Files.writeString(folder.resolve("file" + i + ".txt"), "ordinary words " + i);
        }
        try (var watch = new LiveWatch(folder, scan(), scanner())) {
            watch.catchUp();
            Files.writeString(folder.resolve("file0.txt"), "one normal edit");
            assertTrue(waitFor(watch, c -> c.path().equals("file0.txt")).stream().noneMatch(c -> c.type() == ChangeType.SUSPICIOUS));
            for (int i = 0; i < 40; i++) {
                Files.writeString(folder.resolve("file" + i + ".txt"), "scrambled " + i * 7919);
            }
            List<Change> seen = waitFor(watch, c -> c.path().equals("(whole folder)"));
            assertEquals(1, seen.stream().filter(c -> c.path().equals("(whole folder)")).count());
        }
    }

    @Test
    void theReportIsSafeAndHasBothFingerprints() throws IOException {
        Snapshot before = scan();
        Files.writeString(folder.resolve("notes.txt"), "jello");
        Snapshot after = scan();
        String page = Report.write("<script>alert(1)</script>", true, before, after,
                new SnapshotComparer().compare(before, after), ZoneOffset.UTC);
        assertFalse(page.contains("<script"));
        assertTrue(page.contains(Hasher.hash("hello".getBytes())) && page.contains(Hasher.hash("jello".getBytes())));
        assertEquals(Hasher.hash("jello".getBytes()) + "  notes.txt\n", Report.fingerprints(after));
    }

    @Test
    void theCommandLineCanSealAndReport() throws IOException {
        Path page = temp.resolve("report.html");
        assertEquals(0, Main.run(new String[]{"snapshot", folder.toString(), "*.tmp"}, store, password()));
        Files.writeString(folder.resolve("a.tmp"), "x");
        assertEquals(0, Main.run(new String[]{"check", folder.toString()}, store, password()));
        Files.writeString(folder.resolve("b.txt"), "x");
        assertEquals(1, Main.run(new String[]{"check", folder.toString(), page.toString()}, store, password()));
        assertTrue(Files.readString(page).contains("b.txt"));
        assertEquals(2, Main.run(new String[]{"check", folder.toString()}, store, null));
    }
}
