public class ChunkResponse {
    private final String fileHash;
    private final int chunkIndex;
    private final byte[] data;
    private final boolean success;

    public ChunkResponse(String fileHash, int chunkIndex, byte[] data, boolean success) {
        this.fileHash = fileHash;
        this.chunkIndex = chunkIndex;
        this.data = data;
        this.success = success;
    }

    public String getFileHash() { 
        return fileHash; 
    }
    
    public int getChunkIndex() { 
        return chunkIndex; 
    }
    
    public byte[] getData() { 
        return data; 
    }
    
    public boolean isSuccess() { 
        return success; 
    }
}