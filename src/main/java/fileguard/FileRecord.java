package fileguard;

import java.time.Instant;

/**
 * What we remember about one file. The path is relative to the chosen folder.
 *
 * @param modified when the file says it was last changed, which can be faked
 * @param disguise what the file really is, if that does not match its name, or ""
 */
public record FileRecord(String path, long size, Instant modified, String disguise, String sha256) {
}
