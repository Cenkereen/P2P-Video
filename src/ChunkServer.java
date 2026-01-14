import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class ChunkServer {

    private static final int CHUNK_SIZE = 256 * 1024;
    private static final long REINDEX_INTERVAL = 30000;

    private final int port;
    private File rootFolder;
    private File bufferFolder;
    private final Consumer<String> logger;

    private final Map<String, File> fileIndex = new ConcurrentHashMap<>();
    private final AtomicLong lastIndexTime = new AtomicLong(0);

    private ServerSocket serverSocket;
    private volatile boolean running;


    public ChunkServer(int port, File rootFolder, File bufferFolder, Consumer<String> logger) {
        this.port = port;
        this.rootFolder = rootFolder;
        this.bufferFolder = bufferFolder;
        this.logger = logger;
    }


    public void start() {
        if (running) return;
        running = true;

        try {
            indexFiles();

            serverSocket = new ServerSocket(port);
            serverSocket.setReuseAddress(true);
            log("Started on port " + port);
            log("Root folder: " + rootFolder.getAbsolutePath());
            log("Buffer folder: " + bufferFolder.getAbsolutePath());

            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    
                    Thread t = new Thread(() -> handleClient(socket));
                    t.setDaemon(true);
                    t.start();
                    
                } catch (SocketException e) {
                    if (running) {
                        log("Socket exception: " + e.getMessage());
                    }
                    break;
                } catch (IOException e) {
                    if (running) {
                        log("Accept error: " + e.getMessage());
                    }
                }
            }

        } catch (IOException e) {
            if (running) {
                log("Startup failed: " + e.getMessage());
            }
        } finally {
            cleanup();
        }
    }


    private void indexFiles() {
        long now = System.currentTimeMillis();
        long lastIndex = lastIndexTime.get();
        
        if (lastIndex > 0 && (now - lastIndex) < REINDEX_INTERVAL) {
            return;
        }
        
        log("Starting file indexing...");
        fileIndex.clear();

        indexFolder(rootFolder, "Root");
        
        indexFolder(bufferFolder, "Buffer");

        lastIndexTime.set(now);
        log("✓ Index complete: " + fileIndex.size() + " file(s) total");
        
        if (!fileIndex.isEmpty()) {
            log("Indexed file hashes:");
            for (Map.Entry<String, File> entry : fileIndex.entrySet()) {
                log("  " + entry.getValue().getName() + " -> " + entry.getKey().substring(0, 16) + "...");
            }
        }
    }
    
    private void indexFolder(File folder, String folderName) {
        if (!folder.exists() || !folder.isDirectory()) {
            log("⚠ Invalid " + folderName + " folder: " + folder.getAbsolutePath());
            return;
        }

        File[] files = folder.listFiles((dir, name) -> {
            String n = name.toLowerCase();
            return n.endsWith(".mp4") || n.endsWith(".mkv")
                || n.endsWith(".avi") || n.endsWith(".mov");
        });

        if (files == null || files.length == 0) {
            log("⚠ No video files in " + folderName + ": " + folder.getAbsolutePath());
            return;
        }

        int indexed = 0;
        for (File file : files) {
            try {
                String hash = computeFileHash(file);
                fileIndex.put(hash, file);
                log("Indexed [" + folderName + "]: " + file.getName() + 
                    " | " + hash.substring(0, 8) + "...");
                indexed++;
            } catch (Exception e) {
                log("Index failed [" + folderName + "]: " + file.getName() + 
                    " - " + e.getMessage());
            }
        }
        
        log("✓ " + folderName + " folder: " + indexed + " file(s) indexed");
    }
    
    public void setRootFolder(File folder) {
        this.rootFolder = folder;
        log("Root folder changed to: " + folder.getAbsolutePath());
        lastIndexTime.set(0);
        indexFiles();
    }
    
    public void setBufferFolder(File folder) {
        this.bufferFolder = folder;
        log("Buffer folder changed to: " + folder.getAbsolutePath());
        lastIndexTime.set(0);
        indexFiles();
    }
    
    public void forceReindex() {
        log("Forcing immediate re-index...");
        lastIndexTime.set(0);
        indexFiles();
    }

    private void handleClient(Socket socket) {
        String clientIp = socket.getInetAddress().getHostAddress();

        try (
            DataInputStream in = new DataInputStream(
                new BufferedInputStream(socket.getInputStream())
            );
            DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(socket.getOutputStream())
            )
        ) {
            long now = System.currentTimeMillis();
            if (now - lastIndexTime.get() > REINDEX_INTERVAL) {
                log("Auto-reindexing files...");
                indexFiles();
            }
            
            int length = in.readInt();
            if (length <= 0 || length > 64 * 1024) {
                throw new IOException("Invalid request size: " + length);
            }

            byte[] data = new byte[length];
            in.readFully(data);

            ChunkRequest request = ChunkRequest.deserialize(data, length);
            String hash = request.getFileHash();
            int chunkIndex = request.getChunkIndex();

            log("← Request from " + clientIp +
                " | hash=" + hash.substring(0, 8) + "..." +
                " | chunk=" + chunkIndex);

            File file = fileIndex.get(hash);

            if (file == null) {
                out.writeBoolean(false);
                out.writeUTF("File not found");
                out.flush();

                log("HASH NOT FOUND: " + hash.substring(0, 8) + "...");
                log("   Available hashes: " + 
                    (fileIndex.isEmpty() ? "NONE" : fileIndex.keySet().stream()
                        .map(h -> h.substring(0, 8) + "...")
                        .reduce((a, b) -> a + ", " + b).orElse("")));
                return;
            }
            
            if (!file.exists()) {
                log("⚠ File disappeared: " + file.getName());
                fileIndex.remove(hash);
                out.writeBoolean(false);
                out.writeUTF("File no longer available");
                out.flush();
                return;
            }

            byte[] chunk = readChunk(file, chunkIndex);
            if (chunk == null) {
                out.writeBoolean(false);
                out.writeUTF("Invalid chunk index");
                out.flush();
                log("❌ Invalid chunk index: " + chunkIndex);
                return;
            }

            out.writeBoolean(true);
            out.writeInt(chunk.length);
            out.write(chunk);
            out.flush();

            log("✓ Sent chunk " + chunkIndex +
                " (" + chunk.length + " bytes) to " + clientIp);

        } catch (EOFException e) {
            log("Client disconnected: " + clientIp);
        } catch (Exception e) {
            log("Client error (" + clientIp + "): " + e.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {}
        }
    }

    private byte[] readChunk(File file, int index) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long offset = (long) index * CHUNK_SIZE;

            if (offset >= file.length()) {
                return null;
            }

            raf.seek(offset);
            int size = (int) Math.min(CHUNK_SIZE, file.length() - offset);
            byte[] buffer = new byte[size];
            raf.readFully(buffer);
            return buffer;
        }
    }

    private String computeFileHash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");

        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
        }

        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public void stop() {
        running = false;
        cleanup();
    }

    private void cleanup() {
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException ignored) {}

        log("Stopped");
    }

    private void log(String msg) {
        if (logger != null) {
            logger.accept("[ChunkServer] " + msg);
        }
    }
}