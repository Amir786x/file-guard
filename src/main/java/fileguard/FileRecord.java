package fileguard;

/** What we remember about one file. The path is relative to the chosen folder. */
public record FileRecord(String path, long size, String sha256) {
}
