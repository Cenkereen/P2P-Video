import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public class P2PNetworkManager {
    
    private static final int INITIAL_TTL = 5;
    private static final int DISCOVERY_INTERVAL = 10000;
    private static final int PEER_TIMEOUT = 120000;
    
    private File rootVideoFolder;
    private File bufferFolder;
    private final Consumer<String> logger;
    private final Consumer<List<VideoInfo>> videoListUpdater;
    private final Consumer<List<StreamInfo>> streamTableUpdater;
    private final Consumer<Integer> bufferStatusUpdater;
    private final int discoveryPort;
    private final int chunkServerPort;
    
    private final Map<String, PeerInfo> discoveredPeers = new ConcurrentHashMap<>();
    private final Map<String, VideoInfo> availableVideos = new ConcurrentHashMap<>();
    private final Map<String, DownloadSession> activeDownloads = new ConcurrentHashMap<>();
    private final Set<String> myVideoHashes = ConcurrentHashMap.newKeySet();
    private final Set<String> knownPeerIPs = ConcurrentHashMap.newKeySet();
    
    private final Map<String, Set<String>> peerToVideos = new ConcurrentHashMap<>();
    
    private DiscoveryListener discoveryListener;
    private ChunkServer chunkServer;
    private ScheduledExecutorService scheduler;
    private ExecutorService downloadExecutor;
    
    private String myPeerId;
    private String myIPAddress;
    private volatile boolean running = false;
    
    public P2PNetworkManager(File rootFolder, File bufferFolder,
                            Consumer<String> logger,
                            Consumer<List<VideoInfo>> videoListUpdater,
                            Consumer<List<StreamInfo>> streamTableUpdater,
                            Consumer<Integer> bufferStatusUpdater,
                            int discoveryPort,
                            int chunkServerPort) {
        this.rootVideoFolder = rootFolder;
        this.bufferFolder = bufferFolder;
        this.logger = logger;
        this.videoListUpdater = videoListUpdater;
        this.streamTableUpdater = streamTableUpdater;
        this.bufferStatusUpdater = bufferStatusUpdater;
        this.discoveryPort = discoveryPort;
        this.chunkServerPort = chunkServerPort;
        
        this.myPeerId = generatePeerId();
        this.myIPAddress = getLocalIPAddress();
    }
    
    public void start() throws IOException {
        if (running) return;
        running = true;
        
        log("IP: " + myIPAddress + " | Peer ID: " + myPeerId);
        log("Discovery Port: " + discoveryPort + " | Chunk Port: " + chunkServerPort);
        
        updateLocalVideoHashCache();
        
        chunkServer = new ChunkServer(chunkServerPort, rootVideoFolder, bufferFolder, this::log);
        new Thread(chunkServer::start, "ChunkServer").start();
        
        discoveryListener = new DiscoveryListener(discoveryPort, this::handleDiscoveryMessage);
        new Thread(discoveryListener::start, "DiscoveryListener").start();
        
        scheduler = Executors.newScheduledThreadPool(2);
        scheduler.scheduleAtFixedRate(this::sendDiscoveryBroadcast, 0, 
            DISCOVERY_INTERVAL, TimeUnit.MILLISECONDS);
        
        scheduler.scheduleAtFixedRate(this::checkPeerTimeouts, 
            PEER_TIMEOUT, PEER_TIMEOUT, TimeUnit.MILLISECONDS);
        
        downloadExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            t.setName("Download-" + t.getId());
            return t;
        });
        
        log("P2P Network started");
    }
    
    public void shutdown() {
        if (!running) return;
        running = false;
        
        log("Shutting down P2P Network...");
        
        for (DownloadSession session : activeDownloads.values()) {
            session.cancel();
        }
        activeDownloads.clear();
        
        if (discoveryListener != null) {
            discoveryListener.stop();
            discoveryListener = null;
        }
        
        if (chunkServer != null) {
            chunkServer.stop();
            chunkServer = null;
        }
        
        if (scheduler != null) {
            scheduler.shutdownNow();
            try {
                scheduler.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            scheduler = null;
        }
        
        if (downloadExecutor != null) {
            downloadExecutor.shutdownNow();
            try {
                downloadExecutor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            downloadExecutor = null;
        }
        
        log("P2P Network shutdown complete");
    }
    
    private void sendDiscoveryBroadcast() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            
            List<VideoInfo> catalog = getLocalVideoCatalog();
            
            DiscoveryMessage msg = new DiscoveryMessage(
                DiscoveryMessage.Type.ANNOUNCE,
                myPeerId,
                INITIAL_TTL,
                catalog,
                chunkServerPort
            );
            
            byte[] data = msg.serialize();
            
            DatagramPacket packet = new DatagramPacket(
                data, data.length,
                InetAddress.getByName("255.255.255.255"),
                discoveryPort
            );
            socket.send(packet);
            
            for (String peerIP : knownPeerIPs) {
                try {
                    DatagramPacket directPacket = new DatagramPacket(
                        data, data.length,
                        InetAddress.getByName(peerIP),
                        discoveryPort
                    );
                    socket.send(directPacket);
                } catch (Exception e) {
                }
            }
            
            log("Broadcast sent: " + catalog.size() + " videos (subnet + " + knownPeerIPs.size() + " direct peers)");
        } catch (Exception e) {
            log("Broadcast error: " + e.getMessage());
        }
    }
    
    private void handleDiscoveryMessage(DiscoveryMessage msg, InetAddress senderAddr) {
        if (msg.getPeerId().equals(myPeerId)) {
            return;
        }
        
        String senderIP = senderAddr.getHostAddress();
        int senderPort = msg.getChunkServerPort();
        String sourceKey = senderIP + ":" + senderPort;
        
        log("Discovery from " + msg.getPeerId() + " at " + sourceKey);
        
        if (!senderIP.equals(myIPAddress) && !isLocalSubnet(senderIP)) {
            if (knownPeerIPs.add(senderIP)) {
                log("Added cross-subnet peer: " + senderIP);
            }
        }
        
        try {
            sendDirectDiscoveryTo(senderIP, discoveryPort);
        } catch (Exception e) {
        }
        
        PeerInfo peer = discoveredPeers.computeIfAbsent(
            msg.getPeerId(),
            id -> new PeerInfo(id, senderAddr)
        );
        peer.setLastSeen(System.currentTimeMillis());
        peer.setAddress(senderAddr);
        
        Set<String> peerVideos = peerToVideos.computeIfAbsent(
            sourceKey, k -> ConcurrentHashMap.newKeySet()
        );
        peerVideos.clear();
        
        boolean videosUpdated = false;
        
        for (VideoInfo video : msg.getVideoCatalog()) {
            String key = video.getFileHash();
            peerVideos.add(key);
            
            if (myVideoHashes.contains(key)) {
                continue;
            }
            
            VideoInfo existing = availableVideos.get(key);
            
            if (existing == null) {
                VideoInfo newVideo = new VideoInfo(
                    video.getFileName(),
                    video.getFileHash(),
                    video.getFileSize(),
                    senderIP,
                    senderPort
                );
                availableVideos.put(key, newVideo);
                log("Added: " + video.getFileName() + " from " + sourceKey);
                videosUpdated = true;
            } else {
                int oldSourceCount = existing.getSources().size();
                existing.addSource(senderIP, senderPort);
                int newSourceCount = existing.getSources().size();
                
                if (newSourceCount > oldSourceCount) {
                    log("Added source: " + video.getFileName() + " now has " + 
                        newSourceCount + " sources");
                    videosUpdated = true;
                }
            }
        }
        
        if (videosUpdated) {
            updateVideoList();
        }
    }
    
    private boolean isLocalSubnet(String ip) {
        String[] myParts = myIPAddress.split("\\.");
        String[] theirParts = ip.split("\\.");
        
        if (myParts.length != 4 || theirParts.length != 4) {
            return false;
        }
        
        return myParts[0].equals(theirParts[0]) && 
               myParts[1].equals(theirParts[1]) && 
               myParts[2].equals(theirParts[2]);
    }
    
    private void checkPeerTimeouts() {
        long now = System.currentTimeMillis();
        Set<String> stalePeerKeys = new HashSet<>();
        
        for (Map.Entry<String, PeerInfo> entry : discoveredPeers.entrySet()) {
            PeerInfo peer = entry.getValue();
            if (now - peer.getLastSeen() > PEER_TIMEOUT) {
                stalePeerKeys.add(entry.getKey());
                log("Peer timeout: " + entry.getKey());
            }
        }
        
        if (!stalePeerKeys.isEmpty()) {
            for (String peerId : stalePeerKeys) {
                discoveredPeers.remove(peerId);
            }
            
            Set<String> staleSourceKeys = new HashSet<>();
            for (Map.Entry<String, Set<String>> entry : peerToVideos.entrySet()) {
                String sourceKey = entry.getKey();
                
                boolean peerActive = discoveredPeers.values().stream()
                    .anyMatch(peer -> {
                        String ip = peer.getAddress().getHostAddress();
                        return sourceKey.startsWith(ip + ":");
                    });
                
                if (!peerActive) {
                    staleSourceKeys.add(sourceKey);
                }
            }
            
            for (String staleSource : staleSourceKeys) {
                Set<String> videoHashes = peerToVideos.remove(staleSource);
                if (videoHashes != null) {
                    String[] parts = staleSource.split(":");
                    String ip = parts[0];
                    int port = Integer.parseInt(parts[1]);
                    
                    for (String videoHash : videoHashes) {
                        VideoInfo video = availableVideos.get(videoHash);
                        if (video != null) {
                            video.removeSource(ip, port);
                            
                            if (video.getSources().isEmpty()) {
                                availableVideos.remove(videoHash);
                                log("Removed video (no sources): " + video.getFileName());
                            } else {
                                log("Removed source from: " + video.getFileName() + 
                                    " (" + video.getSources().size() + " remaining)");
                            }
                        }
                    }
                }
            }
            
            updateVideoList();
        }
    }
    
    public void searchVideos(String query) {
        List<VideoInfo> results = new ArrayList<>();
        
        log("=== SEARCH DEBUG ===");
        log("Available videos in map: " + availableVideos.size());
        log("My video hashes: " + myVideoHashes.size());
        log("Discovered peers: " + discoveredPeers.size());
        
        for (VideoInfo video : availableVideos.values()) {
            if (myVideoHashes.contains(video.getFileHash())) {
                log("Skipping (already have): " + video.getFileName());
                continue;
            }
            
            if (query.isEmpty() || 
                video.getFileName().toLowerCase().contains(query.toLowerCase())) {
                results.add(video);
                log("Adding to results: " + video.getFileName() + " (" + video.getSources().size() + " sources)");
            }
        }
        
        log("Search: '" + query + "' -> " + results.size() + " results");
        log("===================");
        
        videoListUpdater.accept(results);
    }
    
    private void updateLocalVideoHashCache() {
        myVideoHashes.clear();
        scanFolderForHashes(rootVideoFolder, myVideoHashes);
        scanFolderForHashes(bufferFolder, myVideoHashes);
        log("Local video cache updated: " + myVideoHashes.size() + " videos");
    }
    
    private void scanFolderForHashes(File folder, Set<String> hashes) {
        if (!folder.exists() || !folder.isDirectory()) {
            return;
        }
        
        File[] files = folder.listFiles((dir, name) -> {
            String lower = name.toLowerCase();
            return lower.endsWith(".mp4") || lower.endsWith(".avi") || 
                   lower.endsWith(".mkv") || lower.endsWith(".mov");
        });
        
        if (files != null) {
            for (File file : files) {
                try {
                    String hash = computeFileHash(file);
                    hashes.add(hash);
                } catch (Exception e) {
                }
            }
        }
    }
    
    public void requestVideo(String videoName, Consumer<File> onCompleteCallback) {
        VideoInfo video = null;
        for (VideoInfo v : availableVideos.values()) {
            if (v.getFileName().equals(videoName) || videoName.contains(v.getFileName())) {
                video = v;
                break;
            }
        }
        
        if (video == null) {
            log("Video not found: " + videoName);
            return;
        }
        
        if (activeDownloads.containsKey(video.getFileHash())) {
            log("Already downloading: " + videoName);
            return;
        }
        
        if (video.getSources().isEmpty()) {
            log("No sources for: " + videoName);
            return;
        }
        
        final VideoInfo selectedVideo = video;
        
        streamTableUpdater.accept(new ArrayList<>());
        
        DownloadSession session = new DownloadSession(
            selectedVideo,
            bufferFolder,
            this::log,
            this::updateStreamTable,
            this::updateBufferStatus,
            onCompleteCallback
        );
        
        activeDownloads.put(selectedVideo.getFileHash(), session);
        log("Started download session for: " + selectedVideo.getFileName());
        
        downloadExecutor.submit(() -> {
            try {
                log("Downloading: " + selectedVideo.getFileName());
                File outputFile = session.download();
                log("✓ Download complete: " + outputFile.getName());
                
                if (chunkServer != null) {
                    chunkServer.setBufferFolder(bufferFolder);
                }
                
                updateLocalVideoHashCache();
                availableVideos.remove(selectedVideo.getFileHash());
                updateVideoList();
                
                Thread.sleep(500);
                sendDiscoveryBroadcast();
                
            } catch (Exception e) {
                if (!e.getMessage().contains("cancelled")) {
                    log("Download failed: " + selectedVideo.getFileName() + " - " + e.getMessage());
                }
            } finally {
                activeDownloads.remove(selectedVideo.getFileHash());
                log("Cleaned up download session for: " + selectedVideo.getFileName());

                bufferStatusUpdater.accept(0);
            }
        });
    }
    
    public void connectToPeer(String peerIP, int discoveryPort, int chunkPort) {
        try {
            log("Attempting direct connection to peer at " + peerIP + ":" + discoveryPort);
            
            knownPeerIPs.add(peerIP);
            
            sendDirectDiscoveryTo(peerIP, discoveryPort);
            log("Peer connection initiated. Check 'Available Videos' for their catalog.");
            log("This peer will now receive periodic updates.");
            
        } catch (Exception e) {
            log("ERROR: Failed to connect to peer: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private void sendDirectDiscoveryTo(String targetIP, int targetPort) throws Exception {
        DatagramSocket socket = new DatagramSocket();
        socket.setSoTimeout(5000);
        
        List<VideoInfo> catalog = getLocalVideoCatalog();
        
        DiscoveryMessage msg = new DiscoveryMessage(
            DiscoveryMessage.Type.ANNOUNCE,
            myPeerId,
            INITIAL_TTL,
            catalog,
            chunkServerPort
        );
        
        byte[] data = msg.serialize();
        DatagramPacket packet = new DatagramPacket(
            data, data.length,
            InetAddress.getByName(targetIP),
            targetPort
        );
        
        socket.send(packet);
        socket.close();
        
        log("✓ Discovery message sent to " + targetIP + ":" + targetPort + " (" + catalog.size() + " videos)");
    }
    
    private List<VideoInfo> getLocalVideoCatalog() {
        List<VideoInfo> catalog = new ArrayList<>();
        Set<String> seenHashes = new HashSet<>();
        
        scanFolderForCatalog(rootVideoFolder, catalog, seenHashes);
        scanFolderForCatalog(bufferFolder, catalog, seenHashes);
        
        return catalog;
    }
    
    private void scanFolderForCatalog(File folder, List<VideoInfo> catalog, 
                                      Set<String> seenHashes) {
        if (!folder.exists() || !folder.isDirectory()) {
            return;
        }
        
        File[] files = folder.listFiles((dir, name) -> {
            String lower = name.toLowerCase();
            return lower.endsWith(".mp4") || lower.endsWith(".avi") || 
                   lower.endsWith(".mkv") || lower.endsWith(".mov");
        });
        
        if (files != null) {
            for (File file : files) {
                try {
                    String hash = computeFileHash(file);
                    
                    if (seenHashes.contains(hash)) {
                        continue;
                    }
                    seenHashes.add(hash);

                    VideoInfo info = new VideoInfo(
                        file.getName(),
                        hash,
                        file.length(),
                        myIPAddress,
                        chunkServerPort
                    );
                    catalog.add(info);
                } catch (Exception e) {
                    log("Hash error: " + file.getName());
                }
            }
        }
    }
    
    private String computeFileHash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = fis.read(buffer)) > 0) {
                digest.update(buffer, 0, n);
            }
        }
        byte[] hash = digest.digest();
        return bytesToHex(hash);
    }
    
    private String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
    
    private String generatePeerId() {
        return "PEER-" + UUID.randomUUID().toString().substring(0, 8);
    }
    
    public void updateRootFolder(File folder) {
        this.rootVideoFolder = folder;
        
        if (chunkServer != null) {
            chunkServer.setRootFolder(folder);
        }
        
        updateLocalVideoHashCache();
        log("Root folder updated");
        sendDiscoveryBroadcast();
    }
    
    public void updateBufferFolder(File folder) {
        this.bufferFolder = folder;
        
        if (chunkServer != null) {
            chunkServer.setBufferFolder(folder);
        }
        
        updateLocalVideoHashCache();
        log("Buffer folder updated");
        sendDiscoveryBroadcast();
    }
    
    private void updateVideoList() {
        List<VideoInfo> videos = new ArrayList<>(availableVideos.values());
        videoListUpdater.accept(videos);
    }
    
    private void updateStreamTable() {
        List<StreamInfo> streams = new ArrayList<>();
        for (DownloadSession session : activeDownloads.values()) {
            streams.addAll(session.getStreamInfo());
        }
        streamTableUpdater.accept(streams);
    }
    
    private void updateBufferStatus() {
        if (activeDownloads.isEmpty()) {
            bufferStatusUpdater.accept(0);
            return;
        }
        
        int totalProgress = 0;
        for (DownloadSession session : activeDownloads.values()) {
            totalProgress += session.getOverallProgress();
        }
        
        int avgProgress = totalProgress / activeDownloads.size();
        bufferStatusUpdater.accept(avgProgress);
    }
    
    private void log(String msg) {
        logger.accept("[P2P] " + msg);
    }

    private String getLocalIPAddress() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName("8.8.8.8"), 10002);
            return socket.getLocalAddress().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }
}