package fileguard;

/** One difference between two snapshots. */
public record Change(ChangeType type, String path, String detail) {
}
