package fileguard;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/** Finds every difference between an old snapshot and a new one. */
public class SnapshotComparer {

    public List<Change> compare(Snapshot before, Snapshot after) {
        var changes = new ArrayList<Change>();
        var added = new TreeMap<>(after.files());
        added.keySet().removeAll(before.files().keySet());

        for (FileRecord old : before.files().values()) {
            FileRecord now = after.files().get(old.path());
            if (now != null) {
                if (!now.sha256().equals(old.sha256())) {
                    changes.add(changed(old, now, before.takenAt()));
                }
            } else if (!after.couldNotRead(old.path())) {
                // The same contents under a new name means the file was moved or renamed.
                Optional<FileRecord> moved = added.values().stream()
                        .filter(f -> f.size() > 0 && f.sha256().equals(old.sha256()))
                        .findFirst();
                if (moved.isPresent()) {
                    added.remove(moved.get().path());
                    changes.add(new Change(ChangeType.MOVED, old.path(), "Now at " + moved.get().path()));
                } else {
                    changes.add(new Change(ChangeType.DELETED, old.path(), "Was " + size(old.size())));
                }
            }
        }
        for (FileRecord file : added.values()) {
            changes.add(before.couldNotRead(file.path())
                    ? new Change(ChangeType.ADDED, file.path(), "Could not be read last time") : added(file));
        }
        for (String path : after.unreadable()) {
            changes.add(new Change(ChangeType.UNREADABLE, path, "Locked, or you do not have permission"));
        }
        changes.sort(Comparator.comparing(Change::type).thenComparing(Change::path));
        return changes;
    }

    static Change added(FileRecord file) {
        return file.disguise().isEmpty() ? new Change(ChangeType.ADDED, file.path(), size(file.size()))
                : new Change(ChangeType.SUSPICIOUS, file.path(), "New, and really " + file.disguise());
    }

    /** @param noted when the old record was made */
    static Change changed(FileRecord old, FileRecord now, Instant noted) {
        if (!now.disguise().isEmpty() && old.disguise().isEmpty()) {
            return new Change(ChangeType.SUSPICIOUS, old.path(), "Replaced with " + now.disguise());
        }
        // Saving a file always moves its date forward. Tools that hide tampering put the old date back.
        // A file saved within 2 seconds of being noted is left out, as some disks round their times.
        boolean putBack = now.modified().isBefore(old.modified())
                || now.modified().equals(old.modified()) && old.modified().plusSeconds(2).isBefore(noted);
        if (!old.modified().equals(Instant.EPOCH) && putBack) {
            return new Change(ChangeType.SUSPICIOUS, old.path(), "Changed, but its date did not move forward");
        }
        return new Change(ChangeType.CHANGED, old.path(), old.size() == now.size()
                ? "Same size, different contents"
                : size(old.size()) + " to " + size(now.size()));
    }

    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes == 1 ? "1 byte" : bytes + " bytes";
        }
        double kilobytes = bytes / 1024.0;
        return kilobytes < 1024 ? "%.1f KB".formatted(kilobytes) : "%.1f MB".formatted(kilobytes / 1024);
    }
}
