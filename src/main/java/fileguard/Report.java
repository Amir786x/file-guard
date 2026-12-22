package fileguard;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Writes the result of a check as a web page that prints cleanly, with fingerprints that others can confirm. */
public final class Report {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss z", Locale.UK);
    private static final String STYLE = """
            body{max-width:1000px;margin:40px auto;padding:0 20px;color:#1d2421;font:16px/1.55 "Segoe UI",system-ui,sans-serif}
            h1{margin:0;font-size:28px}h2{margin:36px 0 10px;font-size:20px}.soft{color:#59645f}
            table{width:100%;border-collapse:collapse;font-size:14px}tr{break-inside:avoid}
            th,td{text-align:left;vertical-align:top;padding:7px 14px 7px 0;border-bottom:1px solid #e1e6e2;overflow-wrap:anywhere}
            th{color:#59645f;white-space:nowrap}code{font:12px/1.5 Consolas,monospace}.bad{color:#a3182b;font-weight:600}
            """;

    private Report() {
    }

    public static String write(String folder, boolean sealed, Snapshot before, Snapshot after, List<Change> changes, ZoneId zone) {
        var page = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">")
                .append("<title>File integrity report</title><style>").append(STYLE).append("</style></head><body>")
                .append("<h1>File integrity report</h1><p class=\"soft\">Made by file-guard</p><table>");
        row(page, "Folder", folder);
        row(page, "Snapshot taken", time(before.takenAt(), zone) + ", " + count(before.files().size(), "file"));
        row(page, "Checked", time(after.takenAt(), zone) + ", " + count(after.files().size(), "file"));
        row(page, "Snapshot sealed", sealed ? "Yes, and the seal was correct" : "No. It could have been replaced");
        row(page, "Left out", before.ignored().isEmpty() ? "Nothing" : String.join(", ", before.ignored()));
        row(page, "Result", changes.isEmpty() ? "Nothing has changed" : count(changes.size(), "change") + " found");
        page.append("</table>");
        if (!changes.isEmpty()) {
            page.append("<h2>Changes</h2><table><tr><th>What happened</th><th>File</th><th>Details</th><th>SHA-256 before and after</th></tr>");
            for (Change change : changes) {
                page.append("<tr><td").append(change.type() == ChangeType.SUSPICIOUS ? " class=\"bad\">" : ">")
                        .append(change.type()).append("</td><td>").append(escape(change.path())).append("</td><td>")
                        .append(escape(change.detail())).append("</td><td><code>").append(print(before, change.path()))
                        .append("<br>").append(print(after, change.path())).append("</code></td></tr>");
            }
            page.append("</table>");
        }
        page.append("<h2>How this was checked</h2><p>Every file was read in full and turned into a SHA-256 fingerprint. "
                + "Changing even one byte of a file gives a different fingerprint. Anyone with the same files can repeat "
                + "this with another tool and should get the same answers.</p></body></html>");
        return page.toString();
    }

    /** The format used by the sha256sum command, so other tools can check the same files. */
    public static String fingerprints(Snapshot snapshot) {
        var text = new StringBuilder();
        for (FileRecord file : snapshot.files().values()) {
            boolean odd = file.path().matches("(?s).*[\\\\\n\r].*");
            text.append(odd ? "\\" : "").append(file.sha256()).append("  ").append(odd ? file.path().replace("\\", "\\\\")
                    .replace("\n", "\\n").replace("\r", "\\r") : file.path()).append('\n');
        }
        return text.toString();
    }

    private static void row(StringBuilder page, String name, String value) {
        page.append("<tr><th>").append(name).append("</th><td>").append(escape(value)).append("</td></tr>");
    }

    private static String print(Snapshot snapshot, String path) {
        FileRecord file = snapshot.files().get(path);
        return file == null ? "not there" : file.sha256();
    }

    private static String count(int number, String thing) {
        return String.format(Locale.UK, "%,d %s", number, number == 1 ? thing : thing + "s");
    }

    private static String time(Instant time, ZoneId zone) {
        return TIME.withZone(zone).format(time);
    }

    /** File names can contain code, so none of it may run in the report. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
