import uk.co.caprica.vlcj.factory.MediaPlayerFactory;
import uk.co.caprica.vlcj.player.base.MediaPlayer;
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer;
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat;
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback;
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback;
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.List;

public class P2PStreamingApp {

    private static final int SHARED_DISCOVERY_PORT = 5000;
    private static final int DEFAULT_CHUNK_PORT = 5005;

    private JFrame frame;
    private VideoPanel videoPanel;
    private MediaPlayerFactory factory;
    private EmbeddedMediaPlayer mediaPlayer;
    private P2PNetworkManager networkManager;
    private File rootFolder;
    private File bufferFolder;
    private ControlPanel controlPanel;
    private StatusBar statusBar;
    
    private JTextField searchField;
    private JList<String> videoList;
    private DefaultListModel<String> videoListModel;
    private JTable activeStreamsTable;
    private DefaultTableModel streamTableModel;
    private JTextArea eventLog;
    private JLabel statusLabel;
    private JProgressBar bufferProgress;
    private int chunkServerPort;
    
    private JMenuItem connectItem;
    private JMenuItem disconnectItem;
    private boolean isConnected = false;

    public P2PStreamingApp(int chunkServerPort) {
        this.chunkServerPort = chunkServerPort;
        
        rootFolder = null;
        bufferFolder = null;

        frame = new JFrame("P2P Video Streaming - Port " + chunkServerPort);
        frame.setLayout(new BorderLayout());
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        createMenuBar();
        createTopPanel();
        createMainContent();
        createBottomPanel();

        frame.setSize(1300, 850);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        SwingUtilities.invokeLater(() -> {
            initPlayer();
            statusLabel.setText("Status: DISCONNECTED");
            log("Application started. Click Stream → Connect to Network");
        });
    }

    private void createMenuBar() {
        JMenuBar bar = new JMenuBar();
        JMenu streamMenu = new JMenu("Stream");
        
        connectItem = new JMenuItem("Connect to Network");
        connectItem.addActionListener(e -> connectToNetwork());
        
        disconnectItem = new JMenuItem("Disconnect from Network");
        disconnectItem.addActionListener(e -> disconnectFromNetwork());
        disconnectItem.setEnabled(false);
        
        JMenuItem addPeerItem = new JMenuItem("Add Peer Manually...");
        addPeerItem.addActionListener(e -> addPeerManually());
        
        JMenuItem setRootItem = new JMenuItem("Set Root Video Folder...");
        setRootItem.addActionListener(e -> setRootFolder());
        
        JMenuItem setBufferItem = new JMenuItem("Set Buffer Folder...");
        setBufferItem.addActionListener(e -> setBufferFolder());
        
        JMenuItem refreshItem = new JMenuItem("Refresh Video List");
        refreshItem.addActionListener(e -> refreshVideoList());
        
        JMenuItem downloadItem = new JMenuItem("Download Selected");
        downloadItem.addActionListener(e -> downloadSelected());
        
        JMenuItem exitItem = new JMenuItem("Exit");
        exitItem.addActionListener(e -> shutdown());
        
        streamMenu.add(connectItem);
        streamMenu.add(disconnectItem);
        streamMenu.add(addPeerItem);
        streamMenu.addSeparator();
        streamMenu.add(setRootItem);
        streamMenu.add(setBufferItem);
        streamMenu.addSeparator();
        streamMenu.add(refreshItem);
        streamMenu.add(downloadItem);
        streamMenu.addSeparator();
        streamMenu.add(exitItem);

        JMenu helpMenu = new JMenu("Help");
        JMenuItem aboutItem = new JMenuItem("About");
        aboutItem.addActionListener(e -> showAboutDialog());
        helpMenu.add(aboutItem);

        bar.add(streamMenu);
        bar.add(helpMenu);
        frame.setJMenuBar(bar);
    }

    private void createTopPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        
        statusLabel = new JLabel("Status: INITIALIZING");
        statusLabel.setFont(new Font("Arial", Font.BOLD, 12));
        
        bufferProgress = new JProgressBar(0, 100);
        bufferProgress.setStringPainted(true);
        bufferProgress.setPreferredSize(new Dimension(200, 20));
        
        JPanel leftPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        leftPanel.add(statusLabel);
        
        JPanel rightPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        rightPanel.add(new JLabel("Global Buffer Status: "));
        rightPanel.add(bufferProgress);
        
        panel.add(leftPanel, BorderLayout.WEST);
        panel.add(rightPanel, BorderLayout.EAST);
        frame.add(panel, BorderLayout.NORTH);
    }

    private void createMainContent() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setDividerLocation(550);

        JPanel left = new JPanel(new BorderLayout(5, 5));
        left.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 5));

        searchField = new JTextField();
        JButton searchBtn = new JButton("Search");
        searchBtn.addActionListener(e -> searchVideos());

        JPanel searchPanel = new JPanel(new BorderLayout(5, 5));
        searchPanel.setBorder(BorderFactory.createTitledBorder("Search"));
        searchPanel.add(searchField, BorderLayout.CENTER);
        searchPanel.add(searchBtn, BorderLayout.EAST);

        videoListModel = new DefaultListModel<>();
        videoList = new JList<>(videoListModel);
        videoList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JButton downloadBtn = new JButton("Download & Play");
        downloadBtn.addActionListener(e -> downloadSelected());

        JPanel listPanel = new JPanel(new BorderLayout(5, 5));
        listPanel.setBorder(BorderFactory.createTitledBorder("Available Videos on Network"));
        listPanel.add(new JScrollPane(videoList), BorderLayout.CENTER);
        listPanel.add(downloadBtn, BorderLayout.SOUTH);

        left.add(searchPanel, BorderLayout.NORTH);
        left.add(listPanel, BorderLayout.CENTER);

        JPanel right = new JPanel(new BorderLayout(5, 5));
        right.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 10));

        String[] cols = {"Video", "Source", "Chunk", "Progress", "Status"};
        streamTableModel = new DefaultTableModel(cols, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        activeStreamsTable = new JTable(streamTableModel);

        JPanel streamsPanel = new JPanel(new BorderLayout());
        streamsPanel.setBorder(BorderFactory.createTitledBorder("Active Streams"));
        streamsPanel.add(new JScrollPane(activeStreamsTable));
        streamsPanel.setPreferredSize(new Dimension(0, 150));

        videoPanel = new VideoPanel();
        JPanel videoContainer = new JPanel(new BorderLayout());
        videoContainer.add(videoPanel, BorderLayout.CENTER);

        right.add(streamsPanel, BorderLayout.NORTH);
        right.add(videoContainer, BorderLayout.CENTER);

        split.setLeftComponent(left);
        split.setRightComponent(right);
        frame.add(split, BorderLayout.CENTER);
    }

    private void createBottomPanel() {
        eventLog = new JTextArea();
        eventLog.setEditable(false);
        eventLog.setFont(new Font("Monospaced", Font.PLAIN, 11));

        JPanel logPanel = new JPanel(new BorderLayout());
        logPanel.setBorder(BorderFactory.createTitledBorder("Event Log"));
        logPanel.setPreferredSize(new Dimension(0, 140));
        logPanel.add(new JScrollPane(eventLog));

        JPanel bottom = new JPanel(new BorderLayout());
        statusBar = new StatusBar();
        bottom.add(statusBar, BorderLayout.NORTH);
        bottom.add(logPanel, BorderLayout.CENTER);
        frame.add(bottom, BorderLayout.SOUTH);
    }

    private void initPlayer() {
        factory = new MediaPlayerFactory("--no-video-title-show", "--quiet");
        mediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer();

        mediaPlayer.videoSurface().set(
            factory.videoSurfaces().newVideoSurface(
                new VideoBufferFormatCallback(),
                new VideoRenderCallback(),
                true
            )
        );

        controlPanel = new ControlPanel(mediaPlayer, statusBar, frame, this::log);
        
        Component right = ((JSplitPane) frame.getContentPane().getComponent(1))
                .getRightComponent();
        JPanel videoContainer = (JPanel) ((JPanel) right).getComponent(1);
        videoContainer.add(controlPanel, BorderLayout.SOUTH);

        frame.revalidate();
        frame.repaint();
    }

    private void connectToNetwork() {
        if (rootFolder == null || bufferFolder == null) {
            JOptionPane.showMessageDialog(
                frame,
                "You need to configure folders before connecting.\n\n" +
                "Use Stream menu to set:\n" +
                "• Root Video Folder (videos to share)\n" +
                "• Buffer Folder (for downloads)",
                "Folders Not Configured",
                JOptionPane.WARNING_MESSAGE
            );
            log("Connection failed - folders not configured");
            return;
        }
        
        initP2PNetwork();
    }
    
    private void disconnectFromNetwork() {
        if (!isConnected) {
            log("Not connected to network");
            return;
        }
        
        try {
            statusLabel.setText("Status: DISCONNECTING...");
            log("Disconnecting from P2P network...");
            
            if (networkManager != null) {
                networkManager.shutdown();
                networkManager = null;
            }
            
            videoListModel.clear();
            streamTableModel.setRowCount(0);
            bufferProgress.setValue(0);
            
            isConnected = false;
            connectItem.setEnabled(true);
            disconnectItem.setEnabled(false);
            
            statusLabel.setText("Status: DISCONNECTED");
            log("✓ Disconnected from P2P network");
            
        } catch (Exception e) {
            log("ERROR: Error during disconnect: " + e.getMessage());
        }
    }
    
    private void initP2PNetwork() {
        try {
            networkManager = new P2PNetworkManager(
                rootFolder,
                bufferFolder,
                this::log,
                this::updateVideoList,
                this::updateStreamTable,
                this::updateBufferStatus,
                SHARED_DISCOVERY_PORT,
                chunkServerPort
            );
            
            networkManager.start();
            
            isConnected = true;
            connectItem.setEnabled(false);
            disconnectItem.setEnabled(true);
            
            statusLabel.setText("Status: CONNECTED (Port: " + chunkServerPort + ")");
            log("✓ P2P Network started - Discovery: " + SHARED_DISCOVERY_PORT + 
                ", Chunk: " + chunkServerPort);
            log("Root: " + rootFolder.getAbsolutePath());
            log("Buffer: " + bufferFolder.getAbsolutePath());
            
        } catch (Exception e) {
            log("ERROR: Failed to start P2P network: " + e.getMessage());
            e.printStackTrace();
            statusLabel.setText("Status: ERROR");
            
            isConnected = false;
            connectItem.setEnabled(true);
            disconnectItem.setEnabled(false);
            
            JOptionPane.showMessageDialog(frame,
                "Failed to start P2P network: " + e.getMessage(),
                "Network Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void setRootFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select Root Video Folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        
        if (rootFolder != null) {
            chooser.setCurrentDirectory(rootFolder);
        }
        
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            rootFolder = chooser.getSelectedFile();
            if (!rootFolder.exists()) {
                rootFolder.mkdirs();
            }
            
            if (networkManager != null) {
                networkManager.updateRootFolder(rootFolder);
            }
            
            log("Root folder: " + rootFolder.getAbsolutePath());
        }
    }
    
    private void setBufferFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select Buffer Folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        
        if (bufferFolder != null) {
            chooser.setCurrentDirectory(bufferFolder);
        }
        
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            bufferFolder = chooser.getSelectedFile();
            if (!bufferFolder.exists()) {
                bufferFolder.mkdirs();
            }
            
            if (networkManager != null) {
                networkManager.updateBufferFolder(bufferFolder);
            }
            
            log("Buffer folder: " + bufferFolder.getAbsolutePath());
        }
    }

    private void searchVideos() {
        if (!isConnected) {
            JOptionPane.showMessageDialog(frame,
                "Please connect to the network first",
                "Not Connected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        String query = searchField.getText().trim();
        if (networkManager != null) {
            networkManager.searchVideos(query);
        }
    }

    private void refreshVideoList() {
        if (!isConnected) {
            JOptionPane.showMessageDialog(frame,
                "Please connect to the network first",
                "Not Connected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        if (networkManager != null) {
            networkManager.searchVideos("");
        }
    }

    private void downloadSelected() {
        if (!isConnected) {
            JOptionPane.showMessageDialog(frame,
                "Please connect to the network first",
                "Not Connected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        String selected = videoList.getSelectedValue();
        if (selected == null) {
            JOptionPane.showMessageDialog(frame,
                "Please select a video to download",
                "No Selection", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        SwingUtilities.invokeLater(() -> {
            streamTableModel.setRowCount(0);
        });
        
        if (networkManager != null) {
            networkManager.requestVideo(selected, this::playVideoFile);
            log("Starting download: " + selected);
        }
    }
    
    private void playVideoFile(File videoFile) {
        if (mediaPlayer != null && videoFile.exists()) {
            SwingUtilities.invokeLater(() -> {
                try {
                    mediaPlayer.media().play(videoFile.getAbsolutePath());
                    log("▶ Now playing: " + videoFile.getName());
                } catch (Exception e) {
                    log("ERROR: Failed to play video: " + e.getMessage());
                }
            });
        }
    }

    private void addPeerManually() {
        if (!isConnected) {
            JOptionPane.showMessageDialog(frame,
                "Please connect to the network first",
                "Not Connected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        JPanel panel = new JPanel(new GridLayout(3, 2, 5, 5));
        
        String defaultIP = "";
        String myIP = getLocalIP();
        
        if (myIP.startsWith("10.5.")) {
            defaultIP = "192.168.64.3";
        } else if (myIP.startsWith("192.168.64.")) {
            defaultIP = "10.5.172.151";
        }
        
        JTextField ipField = new JTextField(defaultIP);
        JTextField discoveryPortField = new JTextField(String.valueOf(SHARED_DISCOVERY_PORT));
        JTextField chunkPortField = new JTextField("5002");
        
        panel.add(new JLabel("Peer IP Address:"));
        panel.add(ipField);
        panel.add(new JLabel("Discovery Port:"));
        panel.add(discoveryPortField);
        panel.add(new JLabel("Chunk Server Port:"));
        panel.add(chunkPortField);
        
        int result = JOptionPane.showConfirmDialog(
            frame, 
            panel, 
            "Add Peer Manually", 
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE
        );
        
        if (result == JOptionPane.OK_OPTION) {
            try {
                String peerIP = ipField.getText().trim();
                int discoveryPort = Integer.parseInt(discoveryPortField.getText().trim());
                int chunkPort = Integer.parseInt(chunkPortField.getText().trim());
                
                if (peerIP.isEmpty()) {
                    JOptionPane.showMessageDialog(frame, 
                        "Please enter a peer IP address!", 
                        "Error", 
                        JOptionPane.ERROR_MESSAGE);
                    return;
                }
                
                if (networkManager != null) {
                    networkManager.connectToPeer(peerIP, discoveryPort, chunkPort);
                    log("✓ Connecting to peer: " + peerIP + ":" + chunkPort);
                }
            } catch (NumberFormatException e) {
                JOptionPane.showMessageDialog(frame, 
                    "Invalid port number!", 
                    "Error", 
                    JOptionPane.ERROR_MESSAGE);
            }
        }
    }
    
    private String getLocalIP() {
        try {
            return java.net.InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "unknown";
        }
    }

    private void updateVideoList(List<VideoInfo> videos) {
        SwingUtilities.invokeLater(() -> {
            videoListModel.clear();
            for (VideoInfo video : videos) {
                String entry = String.format("%s (%d sources, %.1f MB)",
                    video.getFileName(),
                    video.getSources().size(),
                    video.getFileSize() / (1024.0 * 1024.0)
                );
                videoListModel.addElement(entry);
            }
        });
    }

    private void updateStreamTable(List<StreamInfo> streams) {
        SwingUtilities.invokeLater(() -> {
            streamTableModel.setRowCount(0);
            for (StreamInfo stream : streams) {
                streamTableModel.addRow(new Object[] {
                    stream.getVideoName(),
                    stream.getSourceIP(),
                    stream.getChunkNumber(),
                    String.format("%.1f%%", stream.getProgress()),
                    stream.getStatus()
                });
            }
        });
    }

    private void updateBufferStatus(int progress) {
        SwingUtilities.invokeLater(() -> {
            bufferProgress.setValue(progress);
        });
    }

    private class VideoPanel extends JPanel {
        private BufferedImage image;

        VideoPanel() {
            setBackground(Color.BLACK);
        }

        void updateImage(BufferedImage img) {
            image = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (image != null) {
                g.drawImage(image, 0, 0, getWidth(), getHeight(), null);
            }
        }
    }

    private class VideoBufferFormatCallback implements BufferFormatCallback {
        @Override
        public BufferFormat getBufferFormat(int w, int h) {
            return new RV32BufferFormat(w, h);
        }
        
        @Override 
        public void allocatedBuffers(ByteBuffer[] buffers) {}
    }

    private class VideoRenderCallback implements RenderCallback {
        private BufferedImage img;

        @Override
        public void display(MediaPlayer mp, ByteBuffer[] buffers, BufferFormat fmt) {
            int w = fmt.getWidth(), h = fmt.getHeight();
            if (img == null || img.getWidth() != w || img.getHeight() != h) {
                img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            }
            int[] data = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
            buffers[0].asIntBuffer().get(data);
            buffers[0].rewind();
            SwingUtilities.invokeLater(() -> videoPanel.updateImage(img));
        }
    }

    private void log(String msg) {
        SwingUtilities.invokeLater(() -> {
            eventLog.append(msg + "\n");
            eventLog.setCaretPosition(eventLog.getDocument().getLength());
        });
    }

    private void showAboutDialog() {
        JDialog dialog = new JDialog(frame, "About", true);
        dialog.setLayout(new BorderLayout());

        JLabel label = new JLabel(
            "<html><center><b>P2P Video Streaming</b><br/><br/>" +
            "CENK EREN<br/>20220702032<br/><br/>" +
            "Discovery: " + SHARED_DISCOVERY_PORT + " | Chunk: " + chunkServerPort +
            "</center></html>", SwingConstants.CENTER
        );
        label.setFont(new Font("Arial", Font.PLAIN, 14));
        label.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));

        dialog.add(label, BorderLayout.CENTER);

        JButton okButton = new JButton("OK");
        okButton.addActionListener(e -> dialog.dispose());

        JPanel btnPanel = new JPanel();
        btnPanel.add(okButton);
        dialog.add(btnPanel, BorderLayout.SOUTH);

        dialog.setSize(350, 250);
        dialog.setLocationRelativeTo(frame);
        dialog.setResizable(false);
        dialog.setVisible(true);
    }

    private void shutdown() {
        if (isConnected && networkManager != null) {
            networkManager.shutdown();
        }
        if (mediaPlayer != null) {
            mediaPlayer.controls().stop();
            mediaPlayer.release();
        }
        if (factory != null) {
            factory.release();
        }
        System.exit(0);
    }

    public static void main(String[] args) {
        System.setProperty("jna.library.path", "/Applications/VLC.app/Contents/MacOS/lib");
        
        int chunkPort = DEFAULT_CHUNK_PORT;
        if (args.length >= 1) {
            try {
                chunkPort = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("Invalid port. Using default: " + DEFAULT_CHUNK_PORT);
            }
        }
        
        final int finalChunkPort = chunkPort;
        SwingUtilities.invokeLater(() -> new P2PStreamingApp(finalChunkPort));
    }
}