package fileguard;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntConsumer;

/** Walks through a folder and fingerprints every file in it. */
public class FolderScanner {
    private final Path skip;

    /** @param skip a folder to leave out, which is where file-guard keeps its own data */
    public FolderScanner(Path skip) {
        this.skip = skip.toAbsolutePath().normalize();
    }

    /** @param progress is told how many files have been checked so far */
    public Snapshot scan(Path folder, IntConsumer progress) throws IOException {
        Path root = folder.toRealPath();
        var files = new TreeMap<String, FileRecord>();
        var unreadable = new TreeSet<String>();

        // walkFileTree does not follow shortcuts (symbolic links), so it cannot loop forever.
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes info) {
                return dir.equals(skip) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes info) {
                if (info.isRegularFile()) {
                    String path = relative(file);
                    try {
                        files.put(path, new FileRecord(path, info.size(), Hasher.hash(file)));
                    } catch (IOException e) {
                        unreadable.add(path);
                    }
                    progress.accept(files.size());
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (file.equals(root)) {
                    throw e;
                }
                unreadable.add(relative(file));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                if (e != null && !dir.equals(root)) {
                    unreadable.add(relative(dir));
                }
                return FileVisitResult.CONTINUE;
            }

            private String relative(Path path) {
                return root.relativize(path).toString().replace('\\', '/');
            }
        });
        return new Snapshot(Instant.now(), files, unreadable);
    }
}
