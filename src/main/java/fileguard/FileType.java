package fileguard;

import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Works out what a file really is from its first bytes, which is much harder to hide than its name.
 * Attackers rename programs to look like pictures, and people hide files the same way.
 */
public final class FileType {
    /** How many bytes from the start of a file are needed. */
    public static final int BYTES = 16;

    private record Kind(String name, String start, Set<String> endings) {
    }

    // The start of each kind of file is always the same. These are written in hexadecimal.
    private static final List<Kind> KINDS = List.of(
            new Kind("a Windows program", "4d5a", Set.of()),
            new Kind("a Linux program", "7f454c46", Set.of()),
            new Kind("a JPEG picture", "ffd8ff", Set.of("jpg", "jpeg")),
            new Kind("a PNG picture", "89504e470d0a1a0a", Set.of("png")),
            new Kind("a PDF", "255044462d", Set.of("pdf")),
            new Kind("a ZIP archive", "504b0304", Set.of("docx", "xlsx", "pptx", "zip")), // new Office files are ZIPs
            new Kind("a RAR archive", "526172211a07", Set.of()),
            new Kind("a 7-Zip archive", "377abcaf271c", Set.of()));
    // Only names that promise something harmless are checked. Real programs use hundreds of different
    // endings, so checking every name would raise far too many false alarms.
    private static final Set<String> HARMLESS = Set.of("jpg", "jpeg", "png", "gif", "bmp", "webp", "pdf", "txt", "csv",
            "log", "md", "html", "htm", "xml", "json", "rtf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "mp3", "mp4",
            "wav", "mov", "avi", "zip");
    // Pictures saved under another picture's name are common and harmless.
    private static final Set<String> PICTURES = Set.of("jpg", "jpeg", "png", "gif", "bmp", "webp");

    private FileType() {
    }

    /** Returns what the file really is if its name says something else, or "" if nothing looks wrong. */
    public static String disguise(String path, byte[] start) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        String ending = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
        String hex = HexFormat.of().formatHex(start);
        if (!HARMLESS.contains(ending)) {
            return "";
        }
        for (Kind kind : KINDS) {
            if (hex.startsWith(kind.start())) {
                boolean fine = kind.endings().contains(ending)
                        || kind.name().endsWith("picture") && PICTURES.contains(ending)
                        // Ordinary text can start with the same letters, but never has a zero in it.
                        || kind.name().endsWith("program") && !hex.matches("(?:..)*?00(?:..)*");
                return fine ? "" : kind.name();
            }
        }
        return "";
    }
}
