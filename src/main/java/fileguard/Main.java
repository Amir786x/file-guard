package fileguard;

import com.formdev.flatlaf.FlatLightLaf;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Run with nothing to open the window, or use the command line:
 *   snapshot FOLDER [LEAVE OUT]     remember how the folder looks now
 *   check FOLDER [REPORT.html]      list what has changed since then
 *   watch FOLDER                    keep listing changes as they happen
 * To use a sealed snapshot, put its password in the environment variable FILE_GUARD_PASSWORD.
 */
public class Main {
    static final String HELP = "Use: snapshot FOLDER [LEAVE OUT]   or   check FOLDER [REPORT.html]   or   watch FOLDER";

    public static void main(String[] args) {
        if (args.length == 0) {
            FlatLightLaf.setup();
            SwingUtilities.invokeLater(() -> new GuardWindow(SnapshotStore.standard()).setVisible(true));
        } else {
            String password = System.getenv("FILE_GUARD_PASSWORD");
            System.exit(run(args, SnapshotStore.standard(), password == null ? null : password.toCharArray()));
        }
    }

    /** Returns 0 if all is well, 1 if something changed and 2 if there was a problem. */
    static int run(String[] args, SnapshotStore store, char[] password) {
        if (args.length < 2 || args.length > 3 || !List.of("snapshot", "check", "watch").contains(args[0])) {
            System.err.println(HELP);
            return 2;
        }
        try {
            Path folder = Path.of(args[1]);
            if (!Files.isDirectory(folder)) {
                System.err.println("That folder does not exist: " + folder);
                return 2;
            }
            if (args[0].equals("snapshot")) {
                List<String> ignored = args.length == 3 ? patterns(args[2]) : List.of();
                Snapshot now = new FolderScanner(store.home(), ignored).scan(folder, count -> { });
                store.save(folder, now, password);
                System.out.println((password == null ? "Snapshot saved: " : "Sealed snapshot saved: ") + now.files().size() + " files.");
                return 0;
            }
            Optional<Snapshot> before = store.load(folder, password);
            if (before.isEmpty()) {
                System.err.println("Take a snapshot of this folder first.");
                return 2;
            }
            var scanner = new FolderScanner(store.home(), before.get().ignored());
            if (args[0].equals("watch")) {
                return watch(folder, before.get(), scanner);
            }
            Snapshot now = scanner.scan(folder, count -> { });
            List<Change> changes = new SnapshotComparer().compare(before.get(), now);
            changes.forEach(Main::print);
            System.out.println(changes.isEmpty() ? "No changes." : "Changes found: " + changes.size());
            if (args.length == 3) {
                Files.writeString(Path.of(args[2]), Report.write(folder.toString(), password != null, before.get(), now,
                        changes, ZoneId.systemDefault()));
            }
            return changes.isEmpty() ? 0 : 1;
        } catch (IOException | RuntimeException e) {
            System.err.println("Problem: " + e.getMessage());
            return 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    private static int watch(Path folder, Snapshot before, FolderScanner scanner) throws IOException, InterruptedException {
        try (var watch = new LiveWatch(folder, before, scanner)) {
            System.out.println("Watching. Press Ctrl and C to stop.");
            watch.catchUp().forEach(Main::print);
            while (true) {
                watch.next(1000).forEach(Main::print);
            }
        }
    }

    /** Splits a list such as "*.tmp, node_modules". */
    static List<String> patterns(String text) {
        return Arrays.stream(text.split(",")).map(String::strip).filter(pattern -> !pattern.isEmpty()).toList();
    }

    private static void print(Change change) {
        System.out.printf("%-15s %s (%s)%n", change.type(), clean(change.path()), clean(change.detail()));
    }

    /** File names are untrusted, so control characters are removed before printing. */
    private static String clean(String text) {
        return text.replaceAll("\\p{Cntrl}", "?");
    }
}
