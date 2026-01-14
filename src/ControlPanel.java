import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.util.function.Consumer;

public class ControlPanel extends JPanel {

    private final EmbeddedMediaPlayer mediaPlayer;
    private final StatusBar statusBar;
    private final JFrame parentFrame;
    private final Consumer<String> eventLogger;

    private String lastMediaPath;

    public ControlPanel(EmbeddedMediaPlayer mediaPlayer,
                        StatusBar statusBar,
                        JFrame parentFrame,
                        Consumer<String> eventLogger) {

        this.mediaPlayer = mediaPlayer;
        this.statusBar = statusBar;
        this.parentFrame = parentFrame;
        this.eventLogger = eventLogger;

        initUI();
    }

    private void initUI() {
        setLayout(new FlowLayout(FlowLayout.CENTER, 8, 5));

        JButton openBtn  = new JButton("Open");
        JButton playBtn  = new JButton("Play");
        JButton pauseBtn = new JButton("Pause");
        JButton stopBtn  = new JButton("Stop");

        JSlider volumeSlider = new JSlider(0, 100, 50);
        volumeSlider.setPreferredSize(new Dimension(110, 22));

        openBtn.addActionListener(e -> openFile());
        playBtn.addActionListener(e -> play());
        pauseBtn.addActionListener(e -> pause());
        stopBtn.addActionListener(e -> stop());

        volumeSlider.addChangeListener(e -> {
            int v = volumeSlider.getValue();
            mediaPlayer.audio().setVolume(v);
            log("Volume set to " + v);
        });

        add(openBtn);
        add(playBtn);
        add(pauseBtn);
        add(stopBtn);
        add(new JLabel("Volume"));
        add(volumeSlider);
    }

    private void openFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select Media File");
        chooser.setFileFilter(new MediaFileFilter());

        if (chooser.showOpenDialog(parentFrame) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            lastMediaPath = file.getAbsolutePath();

            mediaPlayer.media().play(lastMediaPath);

            statusBar.setStatus("Playing: " + file.getName());
            log("Opened media: " + lastMediaPath);
        }
    }

    private void play() {
        if (mediaPlayer.status().isPlaying()) {
            log("Play ignored (already playing)");
            return;
        }

        if (mediaPlayer.status().isPlayable()) {
            mediaPlayer.controls().play();
            log("Playback resumed");
        } else if (lastMediaPath != null) {
            mediaPlayer.media().play(lastMediaPath);
            log("Playback restarted");
        } else {
            log("Play ignored (no media loaded)");
            return;
        }

        statusBar.setStatus("Playing");
    }

    private void pause() {
        if (mediaPlayer.status().isPlaying()) {
            mediaPlayer.controls().pause();
            statusBar.setStatus("Paused");
            log("Playback paused");
        }
    }

    private void stop() {
        mediaPlayer.controls().stop();
        statusBar.setStatus("Stopped");
        log("Playback stopped");
    }

    private void log(String msg) {
        if (eventLogger != null) {
            eventLogger.accept("[ControlPanel] " + msg);
        }
    }
}
