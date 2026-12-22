package fileguard;

import java.time.Instant;
import java.util.SortedMap;
import java.util.SortedSet;

/** Every file in a folder at one moment, plus anything that could not be read. */
public record Snapshot(Instant takenAt, SortedMap<String, FileRecord> files, SortedSet<String> unreadable) {

    /** True if this path, or a folder above it, could not be read. */
    public boolean couldNotRead(String path) {
        return unreadable.stream().anyMatch(u -> path.equals(u) || path.startsWith(u + "/"));
    }
}
