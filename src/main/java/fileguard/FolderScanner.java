package fileguard;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.regex.PatternSyntaxException;

/** Walks through a folder and fingerprints every file in it. */
public class FolderScanner {
    private final Path skip;
    private final List<String> ignored;
    private final List<PathMatcher> patterns = new ArrayList<>();

    /**
     * @param skip    a folder to leave out, which is where file-guard keeps its own data
     * @param ignored patterns for files or folders to leave out, such as "*.tmp" or "node_modules"
     */
    public FolderScanner(Path skip, List<String> ignored) throws IOException {
        this.skip = skip.toAbsolutePath().normalize();
        this.ignored = List.copyOf(ignored);
        for (String pattern : ignored) {
            try {
                patterns.add(FileSystems.getDefault().getPathMatcher("glob:" + pattern));
            } catch (PatternSyntaxException e) {
                throw new IOException("\"" + pattern + "\" is not a pattern that can be left out.", e);
            }
        }
    }

    public List<String> ignored() {
        return ignored;
    }

    /** @param progress is told how many files have been checked so far, from several threads */
    public Snapshot scan(Path folder, IntConsumer progress) throws IOException {
        Path root = folder.toRealPath();
        var found = new ArrayList<Path>();
        var unreadable = new ConcurrentSkipListSet<String>();
        findFiles(root, root, found, unreadable);

        // Fingerprinting is the slow part, so it is shared between all the processor's cores.
        var files = new ConcurrentSkipListMap<String, FileRecord>();
        var count = new AtomicInteger();
        found.parallelStream().forEach(file -> {
            String path = relative(root, file);
            try {
                files.put(path, record(root, file));
            } catch (IOException e) {
                unreadable.add(path);
            }
            progress.accept(count.incrementAndGet());
        });
        return new Snapshot(Instant.now(), ignored, new TreeMap<>(files), new TreeSet<>(unreadable));
    }

    /** Looks at one file. */
    static FileRecord record(Path root, Path file) throws IOException {
        BasicFileAttributes info = Files.readAttributes(file, BasicFileAttributes.class);
        String path = relative(root, file);
        byte[] start;
        try (InputStream input = Files.newInputStream(file)) {
            start = input.readNBytes(FileType.BYTES);
        }
        return new FileRecord(path, info.size(), info.lastModifiedTime().toInstant(), FileType.disguise(path, start),
                Hasher.hash(file));
    }

    /** True if this file or folder should be left out. */
    boolean leaveOut(Path path) {
        return path.startsWith(skip) || patterns.stream().anyMatch(pattern -> pattern.matches(path.getFileName()));
    }

    static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private void findFiles(Path root, Path folder, List<Path> found, Set<String> unreadable) throws IOException {
        // walkFileTree does not follow shortcuts (symbolic links), so it cannot loop forever.
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes info) {
                return !dir.equals(root) && leaveOut(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes info) {
                if (info.isRegularFile() && !leaveOut(file)) {
                    found.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (file.equals(root)) {
                    throw e;
                }
                unreadable.add(relative(root, file));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                if (e != null && !dir.equals(root)) {
                    unreadable.add(relative(root, dir));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
