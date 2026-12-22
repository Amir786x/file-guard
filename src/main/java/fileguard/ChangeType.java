package fileguard;

public enum ChangeType {
    SUSPICIOUS("Suspicious"),
    CHANGED("Changed"),
    DELETED("Deleted"),
    ADDED("Added"),
    MOVED("Moved"),
    UNREADABLE("Could not read");

    private final String label;

    ChangeType(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
