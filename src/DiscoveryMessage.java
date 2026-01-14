import java.io.*;
import java.util.*;

public class DiscoveryMessage {
    
    public enum Type {
        ANNOUNCE,
        REQUEST,
        RESPONSE
    }
    
    private final Type type;
    private final String peerId;
    private final int ttl;
    private final List<VideoInfo> videoCatalog;
    private int chunkServerPort = 50001;
    
    public DiscoveryMessage(Type type, String peerId, int ttl, List<VideoInfo> videoCatalog) {
        this.type = type;
        this.peerId = peerId;
        this.ttl = ttl;
        this.videoCatalog = videoCatalog != null ? videoCatalog : new ArrayList<>();
    }
    
    public DiscoveryMessage(Type type, String peerId, int ttl, List<VideoInfo> videoCatalog, int chunkServerPort) {
        this.type = type;
        this.peerId = peerId;
        this.ttl = ttl;
        this.videoCatalog = videoCatalog != null ? videoCatalog : new ArrayList<>();
        this.chunkServerPort = chunkServerPort;
    }
    
    public Type getType() { return type; }
    public String getPeerId() { return peerId; }
    public int getTtl() { return ttl; }
    public List<VideoInfo> getVideoCatalog() { return videoCatalog; }
    public int getChunkServerPort() { return chunkServerPort; }
    
    public byte[] serialize() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        
        dos.writeUTF(type.name());
        dos.writeUTF(peerId);
        dos.writeInt(ttl);
        dos.writeInt(chunkServerPort);
        
        dos.writeInt(videoCatalog.size());
        for (VideoInfo video : videoCatalog) {
            dos.writeUTF(video.getFileName());
            dos.writeUTF(video.getFileHash());
            dos.writeLong(video.getFileSize());
        }
        
        dos.flush();
        return baos.toByteArray();
    }
    
    public static DiscoveryMessage deserialize(byte[] data) throws IOException {
        ByteArrayInputStream bais = new ByteArrayInputStream(data);
        DataInputStream dis = new DataInputStream(bais);
        
        Type type = Type.valueOf(dis.readUTF());
        String peerId = dis.readUTF();
        int ttl = dis.readInt();
        int chunkServerPort = dis.readInt();
        
        int catalogSize = dis.readInt();
        List<VideoInfo> catalog = new ArrayList<>();
        
        for (int i = 0; i < catalogSize; i++) {
            String fileName = dis.readUTF();
            String fileHash = dis.readUTF();
            long fileSize = dis.readLong();

            VideoInfo video = new VideoInfo(fileName, fileHash, fileSize, "", chunkServerPort);
            catalog.add(video);
        }
        
        return new DiscoveryMessage(type, peerId, ttl, catalog, chunkServerPort);
    }
    
    public String serializeToString() {
        StringBuilder sb = new StringBuilder();
        sb.append(type.name()).append("|");
        sb.append(peerId).append("|");
        sb.append(ttl).append("|");
        sb.append(chunkServerPort).append("|");
        sb.append(videoCatalog.size());
        
        for (VideoInfo video : videoCatalog) {
            sb.append("|").append(video.getFileName());
            sb.append("|").append(video.getFileHash());
            sb.append("|").append(video.getFileSize());
        }
        
        return sb.toString();
    }
    
    public static DiscoveryMessage deserializeFromString(String data) {
        String[] parts = data.split("\\|");
        int idx = 0;
        
        Type type = Type.valueOf(parts[idx++]);
        String peerId = parts[idx++];
        int ttl = Integer.parseInt(parts[idx++]);
        int chunkServerPort = Integer.parseInt(parts[idx++]);
        int catalogSize = Integer.parseInt(parts[idx++]);
        
        List<VideoInfo> catalog = new ArrayList<>();
        for (int i = 0; i < catalogSize && idx + 2 < parts.length; i++) {
            String fileName = parts[idx++];
            String fileHash = parts[idx++];
            long fileSize = Long.parseLong(parts[idx++]);
            
            VideoInfo video = new VideoInfo(fileName, fileHash, fileSize, "", chunkServerPort);
            catalog.add(video);
        }
        
        return new DiscoveryMessage(type, peerId, ttl, catalog, chunkServerPort);
    }
    
    @Override
    public String toString() {
        return "DiscoveryMessage{" +
                "type=" + type +
                ", peerId='" + peerId + '\'' +
                ", ttl=" + ttl +
                ", port=" + chunkServerPort +
                ", videos=" + videoCatalog.size() +
                '}';
    }
}