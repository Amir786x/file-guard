package fileguard;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

/** The main window. Scanning happens in the background so the window never freezes. */
public class GuardWindow extends JFrame {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final Map<ChangeType, Color> COLOURS = Map.of(
            ChangeType.SUSPICIOUS, new Color(0xC4161C),
            ChangeType.CHANGED, new Color(0x8A4B06),
            ChangeType.DELETED, new Color(0xA3182B),
            ChangeType.ADDED, new Color(0x1B6440),
            ChangeType.MOVED, new Color(0x23528A),
            ChangeType.UNREADABLE, new Color(0x59645F));

    private final SnapshotStore store;
    private final JLabel folderLabel = plainLabel("No folder chosen");
    private final JLabel headline = plainLabel("Choose a folder to protect");
    private final JLabel detail = plainLabel("file-guard remembers how it looks, then tells you what changed.");
    private final JButton choose = new JButton("Choose folder...");
    private final JButton snapshot = new JButton("Take snapshot");
    private final JButton check = new JButton("Check for changes");
    private final JButton live = new JButton("Watch live");
    private final JButton report = new JButton("Save report...");
    private final ChangeTable table = new ChangeTable();
    private Path folder;
    private boolean hasSnapshot;
    private LiveTask watching;
    private Checked lastCheck;

    /** Everything a report needs. */
    private record Checked(Path folder, boolean sealed, Snapshot before, Snapshot after, List<Change> changes) {
    }

    public GuardWindow(SnapshotStore store) {
        super("file-guard");
        this.store = store;
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        headline.setFont(headline.getFont().deriveFont(Font.BOLD, 20f));
        var top = new JPanel(new BorderLayout(12, 0));
        top.add(choose, BorderLayout.WEST);
        top.add(folderLabel, BorderLayout.CENTER);

        var status = new JPanel(new BorderLayout(0, 4));
        status.setBorder(BorderFactory.createEmptyBorder(20, 0, 16, 0));
        status.add(headline, BorderLayout.NORTH);
        status.add(detail, BorderLayout.CENTER);

        var header = new JPanel(new BorderLayout());
        header.add(top, BorderLayout.NORTH);
        header.add(status, BorderLayout.CENTER);

        var results = new JTable(table);
        results.setRowHeight(28);
        results.setAutoCreateRowSorter(true);
        results.setDefaultRenderer(Object.class, new ChangeRenderer());
        results.getColumnModel().getColumn(0).setPreferredWidth(110);
        results.getColumnModel().getColumn(1).setPreferredWidth(380);
        results.getColumnModel().getColumn(2).setPreferredWidth(270);

        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setBorder(BorderFactory.createEmptyBorder(16, 0, 0, 0));
        buttons.add(report);
        buttons.add(live);
        buttons.add(snapshot);
        buttons.add(check);

        var content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        content.add(header, BorderLayout.NORTH);
        content.add(new JScrollPane(results), BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(check);

        choose.addActionListener(e -> chooseFolder());
        snapshot.addActionListener(e -> takeSnapshot());
        check.addActionListener(e -> askPassword().ifPresent(this::checkFolder));
        report.addActionListener(e -> saveReport());
        live.addActionListener(e -> {
            if (watching == null) {
                askPassword().ifPresent(this::watchFolder);
            } else {
                watching.stop();
            }
        });
        setBusy(false);
        setSize(840, 560);
        setLocationRelativeTo(null);
    }

    private void chooseFolder() {
        var chooser = new JFileChooser(folder == null ? null : folder.toFile());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openFolder(chooser.getSelectedFile().toPath());
        }
    }

    void openFolder(Path chosen) {
        folder = chosen;
        lastCheck = null;
        folderLabel.setText(chosen.toString());
        table.show(List.of());
        try {
            hasSnapshot = store.exists(chosen);
            if (!hasSnapshot) {
                say("No snapshot yet", "Take one now, while you trust what is in this folder.");
            } else if (store.isSealed(chosen)) {
                say("Ready to check", "This folder has a sealed snapshot. You will be asked for its password.");
            } else {
                Snapshot saved = store.load(chosen, null).orElseThrow();
                say("Ready to check", "Snapshot of " + saved.files().size() + " files taken " + TIME.format(saved.takenAt()) + ".");
            }
        } catch (IOException e) {
            hasSnapshot = false;
            say("The snapshot could not be used", e.getMessage() + " Take a new one if you trust this folder.");
        }
        setBusy(false);
    }

    /** Used by the screenshot tool, so pictures do not show a real folder. */
    void showFolderAs(String name) {
        folderLabel.setText(name);
    }

    /** Returns the password to use, which is empty for an unsealed snapshot, or nothing if the user cancelled. */
    private Optional<char[]> askPassword() {
        try {
            if (!store.isSealed(folder)) {
                return Optional.of(new char[0]);
            }
        } catch (IOException e) {
            say("The snapshot could not be read", String.valueOf(e.getMessage()));
            return Optional.empty();
        }
        var field = new JPasswordField(24);
        int answer = JOptionPane.showConfirmDialog(this, new Object[]{"Password for this snapshot", field},
                "Sealed snapshot", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return answer == JOptionPane.OK_OPTION && field.getPassword().length > 0
                ? Optional.of(field.getPassword()) : Optional.empty();
    }

    private Snapshot load(Path target, char[] password) throws IOException {
        return store.load(target, password.length == 0 ? null : password)
                .orElseThrow(() -> new IOException("Take a snapshot first."));
    }

    private void takeSnapshot() {
        var ignored = new JTextField(30);
        var password = new JPasswordField(30);
        var repeat = new JPasswordField(30);
        int answer = JOptionPane.showConfirmDialog(this, new Object[]{
                hasSnapshot ? "This replaces the old snapshot. You will no longer see changes made before now.\n " : "",
                "Leave out (optional, for example: *.tmp, node_modules)", ignored,
                "Seal with a password (optional, so nobody can tamper with the snapshot)", password,
                "Type the password again", repeat},
                "Take snapshot", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        if (!Arrays.equals(password.getPassword(), repeat.getPassword())) {
            say("The two passwords do not match", "No snapshot was taken. Try again.");
            return;
        }
        char[] seal = password.getPassword().length == 0 ? null : password.getPassword();
        List<String> patterns = Main.patterns(ignored.getText());
        Path target = folder;
        lastCheck = null;
        new ScanTask() {
            @Override
            protected Snapshot doInBackground() throws IOException {
                Snapshot now = scan(target, patterns);
                store.save(target, now, seal);
                return now;
            }

            @Override
            protected void finished(Snapshot now) {
                hasSnapshot = true;
                table.show(List.of());
                long disguised = now.files().values().stream().filter(file -> !file.disguise().isEmpty()).count();
                say("Snapshot saved", now.files().size() + " files remembered."
                        + (disguised == 0 ? "" : " " + disguised + " already have a name that does not match their contents.")
                        + (now.unreadable().isEmpty() ? "" : " Could not read: " + now.unreadable().size() + "."));
            }
        }.start();
    }

    void checkFolder(char[] password) {
        Path target = folder;
        new ScanTask() {
            private List<Change> changes;
            private Snapshot before;

            @Override
            protected Snapshot doInBackground() throws IOException {
                before = load(target, password);
                Snapshot now = scan(target, before.ignored());
                changes = new SnapshotComparer().compare(before, now);
                return now;
            }

            @Override
            protected void finished(Snapshot now) {
                lastCheck = new Checked(target, password.length > 0, before, now, changes);
                table.show(changes);
                String since = now.files().size() + " files compared with the snapshot from "
                        + TIME.format(before.takenAt()) + ".";
                say(changes.isEmpty() ? "Nothing has changed"
                        : changes.size() == 1 ? "1 change found" : changes.size() + " changes found", since);
            }
        }.start();
    }

    private void watchFolder(char[] password) {
        table.show(List.of());
        watching = new LiveTask(folder, password);
        setBusy(false);
        say("Getting ready to watch...", "Checking what the folder looks like now.");
        watching.execute();
    }

    private void saveReport() {
        var chooser = new JFileChooser();
        chooser.setSelectedFile(new File("integrity-report.html"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path target = chooser.getSelectedFile().toPath();
        Path prints = target.resolveSibling(target.getFileName().toString().replaceFirst("\\.html?$", "") + "-sha256.txt");
        if ((Files.exists(target) || Files.exists(prints)) && JOptionPane.showConfirmDialog(this,
                "Replace the report that is already there?", "Save report",
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            Files.writeString(target, Report.write(lastCheck.folder().toString(), lastCheck.sealed(), lastCheck.before(),
                    lastCheck.after(), lastCheck.changes(), ZoneId.systemDefault()));
            Files.writeString(prints, Report.fingerprints(lastCheck.after()));
            say("Report saved", target.getFileName() + ", and every file's fingerprint in " + prints.getFileName() + ".");
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(target.toUri());
            }
        } catch (IOException e) {
            say("The report could not be saved", String.valueOf(e.getMessage()));
        }
    }

    private void say(String title, String text) {
        headline.setText(title);
        detail.setText(text);
    }

    private void setBusy(boolean busy) {
        boolean free = !busy && watching == null;
        choose.setEnabled(free);
        snapshot.setEnabled(free && folder != null);
        check.setEnabled(free && hasSnapshot);
        report.setEnabled(free && lastCheck != null);
        live.setEnabled(!busy && hasSnapshot);
        live.setText(watching == null ? "Watch live" : "Stop watching");
    }

    /** Stops Swing treating a file name such as "<html>..." as a web page. */
    private static JLabel plainLabel(String text) {
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(text);
        return label;
    }

    /** A scan that runs in the background and reports how far it has got. */
    private abstract class ScanTask extends SwingWorker<Snapshot, Integer> {
        void start() {
            setBusy(true);
            say("Checking files...", "This can take a while for a large folder.");
            execute();
        }

        Snapshot scan(Path target, List<String> ignored) throws IOException {
            return new FolderScanner(store.home(), ignored).scan(target, this::publish);
        }

        abstract void finished(Snapshot now);

        @Override
        protected void process(List<Integer> counts) {
            if (!isDone()) {
                detail.setText(counts.get(counts.size() - 1) + " files so far");
            }
        }

        @Override
        protected void done() {
            try {
                finished(get());
            } catch (ExecutionException e) {
                table.show(List.of());
                say("That did not work", String.valueOf(e.getCause().getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            setBusy(false);
        }
    }

    /** Watches the folder until it is stopped, adding each change to the top of the table. */
    private class LiveTask extends SwingWorker<Void, List<Change>> {
        private static final int MOST_SHOWN = 2000;
        private final Path target;
        private final char[] password;
        private volatile LiveWatch watch;
        private volatile boolean stopped;

        LiveTask(Path target, char[] password) {
            this.target = target;
            this.password = password;
        }

        void stop() {
            stopped = true;
            try {
                if (watch != null) {
                    watch.close();
                }
            } catch (IOException e) {
                // It is being thrown away, so there is nothing left to do.
            }
        }

        @Override
        protected Void doInBackground() throws IOException, InterruptedException {
            Snapshot before = load(target, password);
            var scanner = new FolderScanner(store.home(), before.ignored());
            try (var started = new LiveWatch(target, before, scanner)) {
                watch = started;
                // Watching has begun, so anything that changes during this scan is still noticed.
                publish(started.catchUp());
                while (!stopped) {
                    publish(started.next(1000));
                }
            }
            return null;
        }

        @Override
        protected void process(List<List<Change>> batches) {
            if (stopped) {
                return;
            }
            var all = new ArrayList<Change>();
            for (int i = batches.size() - 1; i >= 0; i--) {
                all.addAll(batches.get(i));
            }
            all.addAll(table.changes);
            if (all.size() != table.changes.size() || headline.getText().startsWith("Getting")) {
                table.show(List.copyOf(all.subList(0, Math.min(all.size(), MOST_SHOWN))));
                boolean bad = all.stream().anyMatch(change -> change.type() == ChangeType.SUSPICIOUS);
                say(bad ? "Suspicious change found" : "Watching for changes",
                        (all.isEmpty() ? "Nothing has changed yet." : all.size() + " so far, newest first.")
                                + " Last looked at " + CLOCK.format(Instant.now()) + ".");
                if (bad) {
                    Toolkit.getDefaultToolkit().beep();
                }
            }
        }

        @Override
        protected void done() {
            watching = null;
            try {
                get();
                say("Stopped watching", table.changes.size() + " changes were seen.");
            } catch (ExecutionException e) {
                say("Watching stopped", String.valueOf(e.getCause().getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            setBusy(false);
        }
    }

    private static class ChangeTable extends AbstractTableModel {
        private static final String[] COLUMNS = {"What happened", "File", "Details"};
        private List<Change> changes = List.of();

        void show(List<Change> newChanges) {
            changes = newChanges;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return changes.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            Change change = changes.get(row);
            return switch (column) {
                case 0 -> change.type();
                case 1 -> change.path();
                default -> change.detail();
            };
        }
    }

    private static class ChangeRenderer extends DefaultTableCellRenderer {
        ChangeRenderer() {
            putClientProperty("html.disable", true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, false, row, column);
            setToolTipText(null);
            if (!selected) {
                setForeground(value instanceof ChangeType type ? COLOURS.get(type) : table.getForeground());
            }
            setFont(getFont().deriveFont(value instanceof ChangeType ? Font.BOLD : Font.PLAIN));
            return this;
        }
    }
}
