import javax.swing.filechooser.FileFilter;
import java.io.File;

public class MediaFileFilter extends FileFilter {
    private static final String[] EXTENSIONS = {
        "mp4", "avi", "mkv", "mov", "wmv", "flv", "webm",
        "mp3", "wav", "flac", "aac", "ogg", "m4a"
    };

    @Override
    public boolean accept(File file) {
        if (file.isDirectory()) {
            return true;
        }

        String fileName = file.getName().toLowerCase();
        for (String extension : EXTENSIONS) {
            if (fileName.endsWith("." + extension)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String getDescription() {
        return "Media Files (*.mp4, *.avi, *.mkv, *.mp3, etc.)";
    }
}