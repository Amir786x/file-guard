package fileguard;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Saves and loads snapshots. They are kept outside the folder being checked.
 *
 * Each file is text. The last line proves nothing above it was changed: a SHA-256 fingerprint,
 * or for a sealed snapshot, a seal that only someone with the password can make.
 */
public class SnapshotStore {
    private static final String HEADER = "file-guard 2";
    private static final String OLD_HEADER = "file-guard 1";
    private static final String SEALED = "sealed ";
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

    /** @param password seals the snapshot, or null to leave it unsealed */
    public void save(Path folder, Snapshot snapshot, char[] password) throws IOException {
        String salt = password == null ? "" : Seal.newSalt();
        var text = new StringBuilder(HEADER).append('\n')
                .append(password == null ? "open" : SEALED + salt).append('\n')
                .append(encode(folder.toRealPath().toString())).append('\n')
                .append(snapshot.takenAt()).append('\n');
        for (String pattern : snapshot.ignored()) {
            text.append("ignored ").append(encode(pattern)).append('\n');
        }
        for (FileRecord file : snapshot.files().values()) {
            text.append(file.sha256()).append(' ').append(file.size()).append(' ').append(encode(file.path())).append(' ')
                    .append(file.modified()).append(' ').append(encode(file.disguise())).append('\n');
        }
        for (String path : snapshot.unreadable()) {
            text.append("unreadable 0 ").append(encode(path)).append('\n');
        }
        text.append(proof(text.toString(), salt, password)).append('\n');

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

    public boolean exists(Path folder) throws IOException {
        return Files.exists(fileFor(folder));
    }

    /** True if the snapshot of this folder needs a password before it can be trusted. */
    public boolean isSealed(Path folder) throws IOException {
        Path source = fileFor(folder);
        if (!Files.exists(source)) {
            return false;
        }
        try (var lines = Files.lines(source)) {
            return lines.skip(1).findFirst().orElse("").startsWith(SEALED);
        }
    }

    /**
     * Returns empty if no snapshot has been taken of this folder yet.
     *
     * @param password needed for a sealed snapshot, otherwise null
     */
    public Optional<Snapshot> load(Path folder, char[] password) throws IOException {
        Path source = fileFor(folder);
        if (!Files.exists(source)) {
            return Optional.empty();
        }
        String text = Files.readString(source);
        int lastLine = text.lastIndexOf('\n', text.length() - 2) + 1;
        String body = text.substring(0, lastLine);
        List<String> lines = body.lines().toList();
        boolean sealed = lines.size() > 1 && lines.get(1).startsWith(SEALED);
        if (sealed && password == null) {
            throw new IOException("This snapshot is sealed. Enter its password.");
        }
        if (!sealed && password != null) {
            throw new IOException("This snapshot is not sealed. If you sealed it, someone has replaced it.");
        }
        String expected = proof(body, sealed ? lines.get(1).substring(SEALED.length()) : "", password);
        if (!same(text.substring(lastLine).strip(), expected)) {
            throw new IOException(sealed ? "Wrong password, or the snapshot has been changed."
                    : "The saved snapshot is damaged or has been edited.");
        }
        try {
            return Optional.of(read(lines));
        } catch (RuntimeException e) {
            throw new IOException("The saved snapshot could not be read.", e);
        }
    }

    private static Snapshot read(List<String> lines) throws IOException {
        boolean old = lines.get(0).equals(OLD_HEADER); // version 1 had no line about seals, and no dates
        if (!old && !lines.get(0).equals(HEADER)) {
            throw new IOException("The snapshot was made by a different version.");
        }
        int start = old ? 2 : 3;
        var ignored = new ArrayList<String>();
        var files = new TreeMap<String, FileRecord>();
        var unreadable = new TreeSet<String>();
        for (String line : lines.subList(start + 1, lines.size())) {
            String[] parts = line.split(" ", -1);
            if (parts[0].equals("ignored")) {
                ignored.add(decode(parts[1]));
            } else if (parts[0].equals("unreadable")) {
                unreadable.add(decode(parts[2]));
            } else {
                String path = decode(parts[2]);
                files.put(path, new FileRecord(path, Long.parseLong(parts[1]), old ? Instant.EPOCH : Instant.parse(parts[3]),
                        old ? "" : decode(parts[4]), parts[0]));
            }
        }
        return new Snapshot(Instant.parse(lines.get(start)), List.copyOf(ignored), files, unreadable);
    }

    private Path fileFor(Path folder) throws IOException {
        byte[] name = folder.toRealPath().toString().getBytes(StandardCharsets.UTF_8);
        return home.resolve(Hasher.hash(name).substring(0, 24) + ".snapshot");
    }

    private static String proof(String text, String salt, char[] password) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return password == null ? Hasher.hash(bytes) : Seal.make(bytes, salt, password);
    }

    /** Takes the same time wherever the difference is, so the answer gives nothing away. */
    private static boolean same(String one, String two) {
        return MessageDigest.isEqual(one.getBytes(StandardCharsets.UTF_8), two.getBytes(StandardCharsets.UTF_8));
    }

    /** File names can contain spaces and even new lines, so they are encoded. */
    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String decode(String text) {
        return URLDecoder.decode(text, StandardCharsets.UTF_8);
    }
}
