package fileguard;

import com.formdev.flatlaf.FlatLightLaf;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Run this to make the picture in the README again. Everything in it is made up. */
public class Screenshots {
    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("file-guard");
        Path folder = Files.createDirectories(temp.resolve("evidence"));
        Files.createDirectories(folder.resolve("photos"));
        Files.writeString(folder.resolve("case-notes.txt"), "notes");
        Files.writeString(folder.resolve("config.ini"), "level=1");
        Files.writeString(folder.resolve("access.log"), "log ".repeat(900));
        Files.writeString(folder.resolve("photos/img-001.jpg"), "photo ".repeat(4000));
        var store = new SnapshotStore(temp.resolve("store"));
        store.save(folder, new FolderScanner(store.home(), List.of()).scan(folder, count -> { }), null);
        Files.writeString(folder.resolve("config.ini"), "level=9");
        Files.delete(folder.resolve("access.log"));
        byte[] program = new byte[9_000]; // the start of a Windows program, and nothing else
        program[0] = 'M';
        program[1] = 'Z';
        Files.write(folder.resolve("photos/invoice.jpg"), program);
        Files.writeString(folder.resolve("new-notes.txt"), "tool ".repeat(2000));
        Files.move(folder.resolve("photos/img-001.jpg"), folder.resolve("photos/holiday.jpg"));

        FlatLightLaf.setup();
        var window = new GuardWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            window[0] = new GuardWindow(store);
            window[0].setSize(840, 430);
            window[0].setVisible(true);
            window[0].openFolder(folder);
            window[0].showFolderAs("C:\\Users\\Amir\\Documents\\evidence");
            window[0].checkFolder(new char[0]);
        });
        Thread.sleep(2000);
        save(window[0], "changes");
        System.exit(0);
    }

    private static void save(JFrame window, String name) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var content = window.getContentPane();
            var picture = new BufferedImage(content.getWidth() * 2, content.getHeight() * 2, BufferedImage.TYPE_INT_RGB);
            var brush = picture.createGraphics();
            brush.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            brush.scale(2, 2);
            content.paint(brush);
            brush.dispose();
            try {
                new File("docs").mkdirs();
                ImageIO.write(picture, "png", new File("docs/" + name + ".png"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        System.out.println("Saved docs/" + name + ".png");
    }
}
