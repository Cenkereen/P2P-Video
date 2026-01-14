public class ChunkRequest {
    private final String fileHash;
    private final int chunkIndex;

    public ChunkRequest(String fileHash, int chunkIndex) {
        this.fileHash = fileHash;
        this.chunkIndex = chunkIndex;
    }

    public String getFileHash() { 
        return fileHash; 
    }
    
    public int getChunkIndex() { 
        return chunkIndex; 
    }

    public byte[] serialize() {
        String msg = fileHash + "|" + chunkIndex;
        return msg.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    public static ChunkRequest deserialize(byte[] data, int length) {
        String str = new String(data, 0, length, java.nio.charset.StandardCharsets.UTF_8);
        String[] parts = str.split("\\|");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid chunk request format");
        }
        return new ChunkRequest(parts[0], Integer.parseInt(parts[1]));
    }
}