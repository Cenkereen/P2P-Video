import java.net.InetAddress;
import java.util.*;

public class PeerInfo {
    private final String peerId;
    private InetAddress address;
    private long lastSeen;
    private final List<VideoInfo> sharedVideos = new ArrayList<>();
    
    public PeerInfo(String peerId, InetAddress address) {
        this.peerId = peerId;
        this.address = address;
        this.lastSeen = System.currentTimeMillis();
    }
    
    public String getPeerId() { return peerId; }
    public InetAddress getAddress() { return address; }
    public long getLastSeen() { return lastSeen; }
    public List<VideoInfo> getSharedVideos() { return new ArrayList<>(sharedVideos); }
    
    public void setAddress(InetAddress address) {
        this.address = address;
    }
    
    public void setLastSeen(long lastSeen) {
        this.lastSeen = lastSeen;
    }
    
    public void updateVideoCatalog(List<VideoInfo> videos) {
        sharedVideos.clear();
        sharedVideos.addAll(videos);
    }
    
    public boolean isStale(long currentTime, long timeout) {
        return (currentTime - lastSeen) > timeout;
    }
}