package fileguard;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/** Saves and loads snapshots. They are kept outside the folder being checked. */
public class SnapshotStore {
    private static final String HEADER = "file-guard 1";
    private final Path home;

    public SnapshotStore(Path home) {
        this.home = home;
    }

    public static SnapshotStore standard() {
        return new SnapshotStore(Path.of(System.getProperty("user.home"), ".file-guard"));
    }

    public Path home() {
        return home;
    }

    public void save(Path folder, Snapshot snapshot) throws IOException {
        var text = new StringBuilder(HEADER).append('\n')
                .append(encode(folder.toRealPath().toString())).append('\n')
                .append(snapshot.takenAt()).append('\n');
        for (FileRecord file : snapshot.files().values()) {
            text.append(file.sha256()).append(' ').append(file.size()).append(' ')
                    .append(encode(file.path())).append('\n');
        }
        for (String path : snapshot.unreadable()) {
            text.append("unreadable 0 ").append(encode(path)).append('\n');
        }
        // The last line is a fingerprint of everything above it, to catch damage.
        text.append(checksum(text.toString())).append('\n');

        // Write a new file, then swap it in, so a crash cannot leave half a snapshot.
        Files.createDirectories(home);
        Path target = fileFor(folder);
        Path temporary = Files.createTempFile(home, "new", ".tmp");
        try {
            Files.writeString(temporary, text);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Returns empty if no snapshot has been taken of this folder yet. */
    public Optional<Snapshot> load(Path folder) throws IOException {
        Path source = fileFor(folder);
        if (!Files.exists(source)) {
            return Optional.empty();
        }
        String text = Files.readString(source);
        int lastLine = text.lastIndexOf('\n', text.length() - 2) + 1;
        String body = text.substring(0, lastLine);
        if (!text.substring(lastLine).strip().equals(checksum(body))) {
            throw new IOException("The saved snapshot is damaged or has been edited.");
        }
        try {
            List<String> lines = body.lines().toList();
            if (!lines.get(0).equals(HEADER)) {
                throw new IOException("The snapshot was made by a different version.");
            }
            var files = new TreeMap<String, FileRecord>();
            var unreadable = new TreeSet<String>();
            for (String line : lines.subList(3, lines.size())) {
                String[] parts = line.split(" ");
                String path = URLDecoder.decode(parts[2], StandardCharsets.UTF_8);
                if (parts[0].equals("unreadable")) {
                    unreadable.add(path);
                } else {
                    files.put(path, new FileRecord(path, Long.parseLong(parts[1]), parts[0]));
                }
            }
            return Optional.of(new Snapshot(Instant.parse(lines.get(2)), files, unreadable));
        } catch (RuntimeException e) {
            throw new IOException("The saved snapshot could not be read.", e);
        }
    }

    private Path fileFor(Path folder) throws IOException {
        byte[] name = folder.toRealPath().toString().getBytes(StandardCharsets.UTF_8);
        return home.resolve(Hasher.hash(name).substring(0, 24) + ".snapshot");
    }

    private static String checksum(String text) {
        return Hasher.hash(text.getBytes(StandardCharsets.UTF_8));
    }

    /** File names can contain spaces and even new lines, so they are encoded. */
    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }
}
