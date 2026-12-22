package fileguard;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Watches a folder and reports each change as it happens, compared with how the folder was before.
 * Windows and Linux tell us which files were touched, so nothing has to be scanned again.
 */
public class LiveWatch implements Closeable {
    static final int MANY = 20;
    private static final Duration SOON = Duration.ofSeconds(10);
    private final Path root;
    private final FolderScanner scanner;
    private final Map<String, FileRecord> known;
    private final WatchService service;
    private final Map<WatchKey, Path> folders = new HashMap<>();
    private final ArrayDeque<Instant> recent = new ArrayDeque<>();
    private final Instant noted;
    private boolean warned;

    public LiveWatch(Path folder, Snapshot before, FolderScanner scanner) throws IOException {
        root = folder.toRealPath();
        this.scanner = scanner;
        noted = before.takenAt();
        known = new TreeMap<>(before.files());
        service = root.getFileSystem().newWatchService();
        watch(root, new LinkedHashSet<>());
    }

    /** Finds what changed between the snapshot and now. Call it once, before waiting for more. */
    public List<Change> catchUp() throws IOException {
        List<Change> changes = checkEverything();
        recent.clear(); // these happened at unknown times, so they do not count as sudden
        return changes.stream().filter(change -> !change.path().equals("(whole folder)")).toList();
    }

    /** Waits up to the given time for something to happen, then returns what changed. */
    public List<Change> next(long milliseconds) throws IOException, InterruptedException {
        var touched = new LinkedHashSet<Path>();
        boolean missedSome = false;
        try {
            WatchKey key = service.poll(milliseconds, TimeUnit.MILLISECONDS);
            while (key != null) {
                Path folder = folders.get(key);
                for (WatchEvent<?> event : key.pollEvents()) {
                    if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                        missedSome = true;
                    } else if (folder != null) {
                        touched.add(folder.resolve((Path) event.context()));
                    }
                }
                if (!key.reset()) {
                    folders.remove(key); // that folder was deleted
                }
                // One save makes several events close together, so wait a moment and handle them as one.
                key = service.poll(150, TimeUnit.MILLISECONDS);
                if (touched.size() > 5000) {
                    break;
                }
            }
        } catch (ClosedWatchServiceException e) {
            return List.of();
        }
        return missedSome ? checkEverything() : check(touched);
    }

    private List<Change> check(Set<Path> touched) throws IOException {
        var changes = new ArrayList<Change>();
        var waiting = new ArrayDeque<>(touched);
        while (!waiting.isEmpty()) {
            Path path = waiting.poll();
            if (scanner.leaveOut(path)) {
                continue;
            }
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                var inside = new LinkedHashSet<Path>();
                watch(path, inside); // a new folder, which may already have files in it
                inside.stream().filter(file -> !known.containsKey(FolderScanner.relative(root, file))).forEach(waiting::add);
            } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                checkFile(path, changes);
            } else if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                String gone = FolderScanner.relative(root, path);
                known.keySet().removeIf(name -> {
                    boolean lost = name.equals(gone) || name.startsWith(gone + "/");
                    if (lost) {
                        changes.add(new Change(ChangeType.DELETED, name, "Was " + SnapshotComparer.size(known.get(name).size())));
                    }
                    return lost;
                });
            }
        }
        return withWarning(changes);
    }

    private void checkFile(Path path, List<Change> changes) {
        try {
            FileRecord now = FolderScanner.record(root, path);
            FileRecord old = known.put(now.path(), now);
            if (old == null) {
                changes.add(SnapshotComparer.added(now));
            } else if (!old.sha256().equals(now.sha256())) {
                changes.add(SnapshotComparer.changed(old, now, noted));
            }
        } catch (NoSuchFileException e) {
            // It was only there for a moment, like the temporary files many apps make.
        } catch (IOException e) {
            changes.add(new Change(ChangeType.UNREADABLE, FolderScanner.relative(root, path), "In use by another app"));
        }
    }

    /** So much happened that some was missed, so the whole folder is compared instead. */
    private List<Change> checkEverything() throws IOException {
        Snapshot now = scanner.scan(root, count -> { });
        var before = new Snapshot(now.takenAt(), now.ignored(), new TreeMap<>(known), now.unreadable());
        List<Change> changes = new SnapshotComparer().compare(before, now);
        known.clear();
        known.putAll(now.files());
        watch(root, new LinkedHashSet<>());
        return withWarning(new ArrayList<>(changes));
    }

    /** Ransomware changes files far faster than a person can. */
    private List<Change> withWarning(List<Change> changes) {
        Instant now = Instant.now();
        for (Change change : changes) {
            if (change.type() != ChangeType.ADDED && change.type() != ChangeType.UNREADABLE) {
                recent.addLast(now);
            }
        }
        while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(SOON))) {
            recent.removeFirst();
        }
        if (recent.size() < MANY) {
            warned = false;
        } else if (!warned) {
            warned = true;
            changes.add(0, new Change(ChangeType.SUSPICIOUS, "(whole folder)", recent.size()
                    + " files changed or deleted within " + SOON.toSeconds() + " seconds. This is how ransomware behaves"));
        }
        return changes;
    }

    /** Starts watching a folder and every folder inside it. */
    private void watch(Path folder, Set<Path> files) throws IOException {
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes info) throws IOException {
                if (!dir.equals(root) && scanner.leaveOut(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                folders.put(dir.register(service, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE), dir);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes info) {
                files.add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE; // no permission, or it has already gone
            }
        });
    }

    @Override
    public void close() throws IOException {
        service.close();
    }
}
