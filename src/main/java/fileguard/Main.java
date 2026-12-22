package fileguard;

import com.formdev.flatlaf.FlatLightLaf;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Run with nothing to open the window, or use the command line:
 *   snapshot FOLDER    remember how the folder looks now
 *   check FOLDER       list what has changed since then
 */
public class Main {

    public static void main(String[] args) {
        if (args.length == 0) {
            FlatLightLaf.setup();
            SwingUtilities.invokeLater(() -> new GuardWindow(SnapshotStore.standard()).setVisible(true));
        } else {
            System.exit(run(args, SnapshotStore.standard()));
        }
    }

    /** Returns 0 if all is well, 1 if something changed and 2 if there was a problem. */
    static int run(String[] args, SnapshotStore store) {
        if (args.length != 2 || !List.of("snapshot", "check").contains(args[0])) {
            System.err.println("Use: snapshot FOLDER   or   check FOLDER");
            return 2;
        }
        try {
            Path folder = Path.of(args[1]);
            if (!Files.isDirectory(folder)) {
                System.err.println("That folder does not exist: " + folder);
                return 2;
            }
            Snapshot now = new FolderScanner(store.home()).scan(folder, count -> { });
            if (args[0].equals("snapshot")) {
                store.save(folder, now);
                System.out.println("Snapshot saved: " + now.files().size() + " files.");
                return 0;
            }
            Optional<Snapshot> before = store.load(folder);
            if (before.isEmpty()) {
                System.err.println("Take a snapshot of this folder first.");
                return 2;
            }
            List<Change> changes = new SnapshotComparer().compare(before.get(), now);
            changes.forEach(c -> System.out.printf("%-15s %s (%s)%n", c.type(), clean(c.path()), clean(c.detail())));
            System.out.println(changes.isEmpty() ? "No changes." : "Changes found: " + changes.size());
            return changes.isEmpty() ? 0 : 1;
        } catch (IOException | RuntimeException e) {
            System.err.println("Problem: " + e.getMessage());
            return 2;
        }
    }

    /** File names are untrusted, so control characters are removed before printing. */
    private static String clean(String text) {
        return text.replaceAll("\\p{Cntrl}", "?");
    }
}
