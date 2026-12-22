package fileguard;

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
                    changes.add(new Change(ChangeType.CHANGED, old.path(), describe(old, now)));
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
            changes.add(new Change(ChangeType.ADDED, file.path(), before.couldNotRead(file.path())
                    ? "Could not be read last time" : size(file.size())));
        }
        for (String path : after.unreadable()) {
            changes.add(new Change(ChangeType.UNREADABLE, path, "Locked, or you do not have permission"));
        }
        changes.sort(Comparator.comparing(Change::type).thenComparing(Change::path));
        return changes;
    }

    private static String describe(FileRecord old, FileRecord now) {
        return old.size() == now.size()
                ? "Same size, different contents"
                : size(old.size()) + " to " + size(now.size());
    }

    private static String size(long bytes) {
        if (bytes < 1024) {
            return bytes == 1 ? "1 byte" : bytes + " bytes";
        }
        double kilobytes = bytes / 1024.0;
        return kilobytes < 1024 ? "%.1f KB".formatted(kilobytes) : "%.1f MB".formatted(kilobytes / 1024);
    }
}
