public class StreamInfo {
    private final String videoName;
    private final String sourceIP;
    private final int chunkNumber;
    private final double progress;
    private final String status;
    
    public StreamInfo(String videoName, String sourceIP, int chunkNumber, 
                     double progress, String status) {
        this.videoName = videoName;
        this.sourceIP = sourceIP;
        this.chunkNumber = chunkNumber;
        this.progress = progress;
        this.status = status;
    }
    
    public String getVideoName() { return videoName; }
    public String getSourceIP() { return sourceIP; }
    public int getChunkNumber() { return chunkNumber; }
    public double getProgress() { return progress; }
    public String getStatus() { return status; }
}
