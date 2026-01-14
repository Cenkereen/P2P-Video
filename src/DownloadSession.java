import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public class DownloadSession {
    
    private static final int CHUNK_SIZE = 256 * 1024;
    private static final int MAX_CONCURRENT_DOWNLOADS = 3;
    private static final int CHUNK_TIMEOUT = 15000;
    private static final int MAX_RETRIES = 3;
    private static final int RETRY_DELAY_MS = 2000;
    
    private static final int INITIAL_BUFFER_CHUNKS = 10;
    private static final double PLAYBACK_START_THRESHOLD = 0.15;

    private final VideoInfo video;
    private final File outputFolder;
    private final Consumer<String> logger;
    private final Runnable streamTableUpdater;
    private final Runnable bufferStatusUpdater;
    private final Consumer<File> onPlaybackReady;
    
    private final int totalChunks;
    private final Map<Integer, ChunkDownloadInfo> chunks = new ConcurrentHashMap<>();
    private final Set<Integer> downloadedChunks = ConcurrentHashMap.newKeySet();
    private final Set<Integer> inProgressChunks = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Integer> chunkRetries = new ConcurrentHashMap<>();
    private ExecutorService downloadExecutor;
    
    private File tempFile;
    private RandomAccessFile outputFile;
    private volatile boolean cancelled = false;
    private volatile boolean playbackStarted = false;
    
    public DownloadSession(VideoInfo video, File outputFolder,
                          Consumer<String> logger,
                          Runnable streamTableUpdater,
                          Runnable bufferStatusUpdater) {
        this(video, outputFolder, logger, streamTableUpdater, bufferStatusUpdater, null);
    }
    
    public DownloadSession(VideoInfo video, File outputFolder,
                          Consumer<String> logger,
                          Runnable streamTableUpdater,
                          Runnable bufferStatusUpdater,
                          Consumer<File> onPlaybackReady) {
        this.video = video;
        this.outputFolder = outputFolder;
        this.logger = logger;
        this.streamTableUpdater = streamTableUpdater;
        this.bufferStatusUpdater = bufferStatusUpdater;
        this.onPlaybackReady = onPlaybackReady;
        
        this.totalChunks = video.getTotalChunks();
    }
    
    public File download() throws Exception {
        downloadExecutor = Executors.newFixedThreadPool(MAX_CONCURRENT_DOWNLOADS, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            t.setName("ChunkDownload-" + t.getId());
            return t;
        });
        
        log("Starting download: " + video.getFileName() + 
            " (" + totalChunks + " chunks from " + video.getSources().size() + " sources)");
        
        tempFile = new File(outputFolder, video.getFileName() + ".part");
        
        try {
            outputFile = new RandomAccessFile(tempFile, "rw");
            outputFile.setLength(video.getFileSize());
            
            log("Buffering initial chunks for playback...");
            int bufferChunks = Math.min(INITIAL_BUFFER_CHUNKS, totalChunks);
            
            for (int i = 0; i < bufferChunks; i++) {
                if (cancelled) break;
                downloadChunkWithRetry(i);
                checkAndStartPlayback();
            }
            
            List<Future<?>> futures = new ArrayList<>();
            
            for (int i = bufferChunks; i < totalChunks; i++) {
                final int chunkIndex = i;
                
                Future<?> future = downloadExecutor.submit(() -> {
                    if (cancelled) return;
                    downloadChunkWithRetry(chunkIndex);
                });
                
                futures.add(future);
            }
            
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (CancellationException e) {
                } catch (Exception e) {
                    if (!cancelled) {
                        log("Chunk download task failed: " + e.getMessage());
                    }
                }
            }
            
            if (cancelled) {
                throw new IOException("Download cancelled");
            }
            
            if (downloadedChunks.size() != totalChunks) {
                Set<Integer> failedChunks = new HashSet<>();
                for (int i = 0; i < totalChunks; i++) {
                    if (!downloadedChunks.contains(i)) {
                        failedChunks.add(i);
                    }
                }
                log("ERROR: Missing chunks: " + failedChunks);
                throw new IOException("Incomplete download: " + downloadedChunks.size() + 
                    "/" + totalChunks + " chunks. Failed: " + failedChunks);
            }
            
            outputFile.close();
            outputFile = null;
            
            log("Verifying file hash...");
            String computedHash = computeFileHash(tempFile);
            
            if (!computedHash.equals(video.getFileHash())) {
                tempFile.delete();
                throw new IOException("Hash verification failed!");
            }
            
            log("✓ Hash verified!");
            
            File finalFile = new File(outputFolder, video.getFileName());
            if (finalFile.exists()) {
                finalFile.delete();
            }
            
            if (!tempFile.renameTo(finalFile)) {
                throw new IOException("Failed to rename file");
            }
            
            log("Download completed: " + finalFile.getAbsolutePath());
            return finalFile;
            
        } finally {
            cleanupResources();
        }
    }
    
    private void cleanupResources() {
        log("Cleaning up download resources...");
        
        if (downloadExecutor != null) {
            downloadExecutor.shutdownNow();
            try {
                if (!downloadExecutor.awaitTermination(3, TimeUnit.SECONDS)) {
                    log("WARNING: Download executor did not terminate in time");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            downloadExecutor = null;
        }
        
        if (outputFile != null) {
            try {
                outputFile.close();
            } catch (IOException e) {
                log("Error closing file: " + e.getMessage());
            }
            outputFile = null;
        }
        
        if (cancelled && tempFile != null && tempFile.exists()) {
            tempFile.delete();
            log("Deleted temporary file");
        }
        
        log("Cleanup complete");
    }
    
    private void checkAndStartPlayback() {
        if (playbackStarted || onPlaybackReady == null) {
            return;
        }
        
        int downloadedCount = downloadedChunks.size();
        double progress = (double) downloadedCount / totalChunks;
        
        boolean hasEnoughBuffer = downloadedCount >= INITIAL_BUFFER_CHUNKS;
        boolean reachedThreshold = progress >= PLAYBACK_START_THRESHOLD;
        
        if (hasEnoughBuffer || reachedThreshold) {
            playbackStarted = true;
            
            boolean sequentialStart = true;
            for (int i = 0; i < Math.min(INITIAL_BUFFER_CHUNKS, totalChunks); i++) {
                if (!downloadedChunks.contains(i)) {
                    sequentialStart = false;
                    break;
                }
            }
            
            if (sequentialStart) {
                log("✓ Buffer ready! Starting playback (" + downloadedCount + "/" + totalChunks + " chunks)");
                
                try {
                    if (outputFile != null) {
                        outputFile.getFD().sync();
                    }
                } catch (IOException e) {
                    log("Warning: Could not sync file: " + e.getMessage());
                }
                
                onPlaybackReady.accept(tempFile);
            }
        }
    }
    
    private void downloadChunkWithRetry(int chunkIndex) {
        int attempts = 0;
        
        while (attempts < MAX_RETRIES && !cancelled) {
            try {
                if (downloadChunk(chunkIndex)) {
                    checkAndStartPlayback();
                    return;
                }
                
                attempts++;
                chunkRetries.put(chunkIndex, attempts);
                
                if (attempts < MAX_RETRIES) {
                    log("Retry " + attempts + "/" + MAX_RETRIES + " for chunk " + chunkIndex);
                    Thread.sleep(RETRY_DELAY_MS);
                }
                
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                attempts++;
                chunkRetries.put(chunkIndex, attempts);
                log("Error downloading chunk " + chunkIndex + " (attempt " + attempts + "): " + e.getMessage());
                
                if (attempts < MAX_RETRIES) {
                    try {
                        Thread.sleep(RETRY_DELAY_MS);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        
        if (!downloadedChunks.contains(chunkIndex) && !cancelled) {
            log("FAILED: Chunk " + chunkIndex + " after " + attempts + " attempts");
        }
    }
    
    private boolean downloadChunk(int chunkIndex) {
        if (downloadedChunks.contains(chunkIndex)) {
            return true;
        }
        
        if (!inProgressChunks.add(chunkIndex)) {
            return false;
        }
        
        try {
            List<String> sources = new ArrayList<>(video.getSources());
            
            if (sources.isEmpty()) {
                log("ERROR: No sources for chunk " + chunkIndex);
                return false;
            }
            
            Collections.shuffle(sources);
            
            for (String source : sources) {
                if (cancelled) break;
                
                try {
                    String[] parts = source.split(":");
                    String ip = parts[0];
                    int port = Integer.parseInt(parts[1]);
                    
                    ChunkDownloadInfo info = new ChunkDownloadInfo(
                        video.getFileName(),
                        source,
                        chunkIndex
                    );
                    chunks.put(chunkIndex, info);
                    updateUI();
                    
                    byte[] chunkData = requestChunkFromPeer(ip, port, chunkIndex);
                    
                    if (chunkData != null) {
                        writeChunk(chunkIndex, chunkData);
                        downloadedChunks.add(chunkIndex);
                        
                        info.setStatus("Completed");
                        info.setProgress(100.0);
                        updateUI();
                        
                        log("✓ Chunk " + chunkIndex + " from " + source + 
                            " (" + downloadedChunks.size() + "/" + totalChunks + ")");
                        
                        return true;
                    }
                    
                } catch (Exception e) {
                    log("Failed chunk " + chunkIndex + " from " + source + ": " + e.getMessage());
                }
            }
            
            return false;
            
        } finally {
            inProgressChunks.remove(chunkIndex);
        }
    }
    
    private byte[] requestChunkFromPeer(String peerIP, int port, int chunkIndex) throws Exception {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(peerIP, port), CHUNK_TIMEOUT);
            socket.setSoTimeout(CHUNK_TIMEOUT);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            
            DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(socket.getOutputStream())
            );
            DataInputStream in = new DataInputStream(
                new BufferedInputStream(socket.getInputStream())
            );
            
            ChunkRequest request = new ChunkRequest(video.getFileHash(), chunkIndex);
            byte[] requestData = request.serialize();
            
            out.writeInt(requestData.length);
            out.write(requestData);
            out.flush();
            
            boolean success = in.readBoolean();
            
            if (!success) {
                String error = in.readUTF();
                log("Peer " + peerIP + " rejected chunk " + chunkIndex + ": " + error);
                return null;
            }
            
            int dataLength = in.readInt();
            
            if (dataLength <= 0 || dataLength > CHUNK_SIZE * 2) {
                log("Invalid chunk size from peer: " + dataLength);
                return null;
            }
            
            byte[] chunkData = new byte[dataLength];
            in.readFully(chunkData);
            
            return chunkData;
            
        } catch (SocketTimeoutException e) {
            log("Timeout requesting chunk " + chunkIndex + " from " + peerIP);
            throw e;
        } catch (ConnectException e) {
            log("Connection refused to " + peerIP + ":" + port);
            throw e;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException e) {
                }
            }
        }
    }
    
    private synchronized void writeChunk(int chunkIndex, byte[] data) throws IOException {
        if (outputFile == null) {
            throw new IOException("Output file is closed");
        }
        long offset = (long) chunkIndex * CHUNK_SIZE;
        outputFile.seek(offset);
        outputFile.write(data);
        
        if (chunkIndex % 5 == 0) {
            outputFile.getFD().sync();
        }
    }
    
    private String computeFileHash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                digest.update(buffer, 0, n);
            }
        }
        
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
    
    public void cancel() {
        cancelled = true;
        log("Cancelling download: " + video.getFileName());
        cleanupResources();
    }
    
    public List<StreamInfo> getStreamInfo() {
        List<StreamInfo> list = new ArrayList<>();
        
        for (ChunkDownloadInfo info : chunks.values()) {
            list.add(new StreamInfo(
                info.getVideoName(),
                info.getSourceIP(),
                info.getChunkIndex(),
                info.getProgress(),
                info.getStatus()
            ));
        }
        
        return list;
    }
    
    public int getOverallProgress() {
        if (totalChunks == 0) return 0;
        return (downloadedChunks.size() * 100) / totalChunks;
    }
    
    private void updateUI() {
        if (streamTableUpdater != null) {
            streamTableUpdater.run();
        }
        if (bufferStatusUpdater != null) {
            bufferStatusUpdater.run();
        }
    }
    
    private void log(String msg) {
        if (logger != null) {
            logger.accept("[Download] " + msg);
        }
    }
    
    private static class ChunkDownloadInfo {
        private final String videoName;
        private final String sourceIP;
        private final int chunkIndex;
        private double progress;
        private String status;
        
        public ChunkDownloadInfo(String videoName, String sourceIP, int chunkIndex) {
            this.videoName = videoName;
            this.sourceIP = sourceIP;
            this.chunkIndex = chunkIndex;
            this.progress = 0.0;
            this.status = "Downloading";
        }
        
        public String getVideoName() { return videoName; }
        public String getSourceIP() { return sourceIP; }
        public int getChunkIndex() { return chunkIndex; }
        public double getProgress() { return progress; }
        public String getStatus() { return status; }
        
        public void setProgress(double progress) {
            this.progress = progress;
        }
        
        public void setStatus(String status) {
            this.status = status;
        }
    }
}