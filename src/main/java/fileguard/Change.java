package fileguard;

/**
 * One difference between two snapshots.
 *
 * @param detail what is different, in words
 */
public record Change(ChangeType type, String path, String detail) {
}
