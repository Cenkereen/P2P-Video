import javax.swing.*;
import java.awt.*;
import java.io.File;

public class SettingsDialog extends JDialog {
    
    private JTextField rootFolderField;
    private JTextField bufferFolderField;
    private File selectedRootFolder;
    private File selectedBufferFolder;
    private boolean confirmed = false;
    
    public SettingsDialog(JFrame parent, File currentRoot, File currentBuffer) {
        super(parent, "P2P Settings", true);
        
        this.selectedRootFolder = currentRoot;
        this.selectedBufferFolder = currentBuffer;
        
        initUI();
        
        setSize(550, 220);
        setLocationRelativeTo(parent);
        setResizable(false);
    }
    
    private void initUI() {
        setLayout(new BorderLayout(10, 10));
        
        JPanel mainPanel = new JPanel();
        mainPanel.setLayout(new GridBagLayout());
        mainPanel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
        
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(5, 5, 5, 5);
        gbc.fill = GridBagConstraints.HORIZONTAL;
        
        gbc.gridx = 0; gbc.gridy = 0;
        gbc.weightx = 0.0;
        mainPanel.add(new JLabel("Root Video Folder:"), gbc);
        
        gbc.gridx = 1; gbc.weightx = 1.0;
        rootFolderField = new JTextField(
            selectedRootFolder != null ? selectedRootFolder.getAbsolutePath() : ""
        );
        rootFolderField.setEditable(false);
        mainPanel.add(rootFolderField, gbc);
        
        gbc.gridx = 2; gbc.weightx = 0.0;
        JButton browseRootBtn = new JButton("Browse...");
        browseRootBtn.addActionListener(e -> browseRootFolder());
        mainPanel.add(browseRootBtn, gbc);
        
        gbc.gridx = 0; gbc.gridy = 1;
        gbc.weightx = 0.0;
        mainPanel.add(new JLabel("Buffer Folder:"), gbc);
        
        gbc.gridx = 1; gbc.weightx = 1.0;
        bufferFolderField = new JTextField(
            selectedBufferFolder != null ? selectedBufferFolder.getAbsolutePath() : ""
        );
        bufferFolderField.setEditable(false);
        mainPanel.add(bufferFolderField, gbc);
        
        gbc.gridx = 2; gbc.weightx = 0.0;
        JButton browseBufferBtn = new JButton("Browse...");
        browseBufferBtn.addActionListener(e -> browseBufferFolder());
        mainPanel.add(browseBufferBtn, gbc);
        
        gbc.gridx = 0; gbc.gridy = 2;
        gbc.gridwidth = 3;
        JLabel infoLabel = new JLabel(
            "<html><i>Root folder: videos you share with others<br>" +
            "Buffer folder: where downloaded videos are saved</i></html>"
        );
        infoLabel.setFont(new Font("Arial", Font.PLAIN, 11));
        infoLabel.setForeground(Color.GRAY);
        mainPanel.add(infoLabel, gbc);
        
        add(mainPanel, BorderLayout.CENTER);
        
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        
        JButton okBtn = new JButton("OK");
        JButton cancelBtn = new JButton("Cancel");
        
        okBtn.addActionListener(e -> {
            if (validateFolders()) {
                confirmed = true;
                dispose();
            }
        });
        
        cancelBtn.addActionListener(e -> {
            confirmed = false;
            dispose();
        });
        
        buttonPanel.add(okBtn);
        buttonPanel.add(cancelBtn);
        
        add(buttonPanel, BorderLayout.SOUTH);
    }
    
    private void browseRootFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select Root Video Folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        
        if (selectedRootFolder != null) {
            chooser.setCurrentDirectory(selectedRootFolder);
        }
        
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            selectedRootFolder = chooser.getSelectedFile();
            rootFolderField.setText(selectedRootFolder.getAbsolutePath());
        }
    }
    
    private void browseBufferFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select Buffer Folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        
        if (selectedBufferFolder != null) {
            chooser.setCurrentDirectory(selectedBufferFolder);
        }
        
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            selectedBufferFolder = chooser.getSelectedFile();
            bufferFolderField.setText(selectedBufferFolder.getAbsolutePath());
        }
    }
    
    private boolean validateFolders() {
        if (selectedRootFolder == null || !selectedRootFolder.exists()) {
            JOptionPane.showMessageDialog(
                this,
                "Please select a valid root folder",
                "Invalid Folder",
                JOptionPane.ERROR_MESSAGE
            );
            return false;
        }
        
        if (selectedBufferFolder == null) {
            JOptionPane.showMessageDialog(
                this,
                "Please select a valid buffer folder",
                "Invalid Folder",
                JOptionPane.ERROR_MESSAGE
            );
            return false;
        }
        
        if (!selectedBufferFolder.exists()) {
            selectedBufferFolder.mkdirs();
        }
        
        return true;
    }
    
    public boolean isConfirmed() {
        return confirmed;
    }
    
    public File getRootFolder() {
        return selectedRootFolder;
    }
    
    public File getBufferFolder() {
        return selectedBufferFolder;
    }
}