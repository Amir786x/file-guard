package fileguard;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

/** The main window. Scanning happens in the background so the window never freezes. */
public class GuardWindow extends JFrame {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault());
    private static final Map<ChangeType, Color> COLOURS = Map.of(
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
    private final ChangeTable table = new ChangeTable();
    private Path folder;
    private boolean hasSnapshot;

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
        check.addActionListener(e -> checkFolder());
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
        folderLabel.setText(chosen.toString());
        table.show(List.of());
        try {
            Optional<Snapshot> saved = store.load(chosen);
            hasSnapshot = saved.isPresent();
            if (hasSnapshot) {
                say("Ready to check", "Snapshot of " + saved.get().files().size() + " files taken "
                        + TIME.format(saved.get().takenAt()) + ".");
            } else {
                say("No snapshot yet", "Take one now, while you trust what is in this folder.");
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

    private void takeSnapshot() {
        if (hasSnapshot && JOptionPane.showConfirmDialog(this,
                "Replace the old snapshot? You will no longer see changes made before now.",
                "Replace snapshot", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        Path target = folder;
        new ScanTask() {
            @Override
            protected Snapshot doInBackground() throws IOException {
                Snapshot now = scan(target);
                store.save(target, now);
                return now;
            }

            @Override
            protected void finished(Snapshot now) {
                hasSnapshot = true;
                table.show(List.of());
                say("Snapshot saved", now.files().size() + " files remembered."
                        + (now.unreadable().isEmpty() ? "" : " Could not read: " + now.unreadable().size() + "."));
            }
        }.start();
    }

    void checkFolder() {
        Path target = folder;
        new ScanTask() {
            private List<Change> changes;
            private Snapshot before;

            @Override
            protected Snapshot doInBackground() throws IOException {
                before = store.load(target).orElseThrow(() -> new IOException("Take a snapshot first."));
                Snapshot now = scan(target);
                changes = new SnapshotComparer().compare(before, now);
                return now;
            }

            @Override
            protected void finished(Snapshot now) {
                table.show(changes);
                String since = now.files().size() + " files compared with the snapshot from "
                        + TIME.format(before.takenAt()) + ".";
                say(changes.isEmpty() ? "Nothing has changed"
                        : changes.size() == 1 ? "1 change found" : changes.size() + " changes found", since);
            }
        }.start();
    }

    private void say(String title, String text) {
        headline.setText(title);
        detail.setText(text);
    }

    private void setBusy(boolean busy) {
        choose.setEnabled(!busy);
        snapshot.setEnabled(!busy && folder != null);
        check.setEnabled(!busy && hasSnapshot);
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

        Snapshot scan(Path target) throws IOException {
            return new FolderScanner(store.home()).scan(target, this::publish);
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
