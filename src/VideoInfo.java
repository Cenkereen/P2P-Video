import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class VideoInfo {
    
    private static final int CHUNK_SIZE = 256 * 1024;
    
    private final String fileName;
    private final String fileHash;
    private final long fileSize;
    
    private final Map<String, SourceInfo> sources = new ConcurrentHashMap<>();
    
    private static class SourceInfo {
        final String ip;
        final int port;
        
        SourceInfo(String ip, int port) {
            this.ip = ip;
            this.port = port;
        }
    }
    
    public VideoInfo(String fileName, String fileHash, long fileSize, String initialIp, int initialPort) {
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.fileSize = fileSize;
        
        if (initialIp != null && !initialIp.trim().isEmpty()) {
            addSource(initialIp, initialPort);
        }
    }
    
    public String getFileName() { 
        return fileName; 
    }
    
    public String getFileHash() { 
        return fileHash; 
    }
    
    public long getFileSize() { 
        return fileSize; 
    }
    
    public Set<String> getSources() {
        return new HashSet<>(sources.keySet());
    }
    
    public void addSource(String ip, int port) {
        if (ip != null && !ip.trim().isEmpty() && port > 0) {
            String key = ip + ":" + port;
            sources.put(key, new SourceInfo(ip, port));
        }
    }
    
    public void removeSource(String ip, int port) {
        String key = ip + ":" + port;
        sources.remove(key);
    }
    
    public int getPortForSource(String ipPort) {
        SourceInfo info = sources.get(ipPort);
        return info != null ? info.port : 50001;
    }
    
    public Map<String, Integer> getSourcePorts() {
        Map<String, Integer> result = new HashMap<>();
        for (Map.Entry<String, SourceInfo> entry : sources.entrySet()) {
            result.put(entry.getValue().ip, entry.getValue().port);
        }
        return result;
    }
    
    public int getTotalChunks() {
        return (int) Math.ceil(fileSize / (double) CHUNK_SIZE);
    }
    
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VideoInfo)) return false;
        VideoInfo that = (VideoInfo) o;
        return fileHash.equals(that.fileHash);
    }
    
    @Override
    public int hashCode() {
        return fileHash.hashCode();
    }
    
    @Override
    public String toString() {
        return fileName + " (" + fileSize + " bytes, " + 
               sources.size() + " sources, hash=" + fileHash.substring(0, 8) + "...)";
    }
}