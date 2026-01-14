import java.net.*;
import java.util.function.BiConsumer;

public class DiscoveryListener {
    
    private final int port;
    private final BiConsumer<DiscoveryMessage, InetAddress> messageHandler;
    private DatagramSocket socket;
    private volatile boolean running = false;
    
    public DiscoveryListener(int port, BiConsumer<DiscoveryMessage, InetAddress> handler) {
        this.port = port;
        this.messageHandler = handler;
    }
    
    public void start() {
        if (running) {
            return;
        }

        running = true;

        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            socket.setBroadcast(true);

            System.out.println("[DiscoveryListener] Listening on UDP port " + port);

            byte[] buffer = new byte[65507];

            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    socket.receive(packet);

                    DiscoveryMessage msg = DiscoveryMessage.deserialize(
                        packet.getData()
                    );

                    InetAddress sender = packet.getAddress();

                    new Thread(() -> messageHandler.accept(msg, sender)).start();

                } catch (SocketException e) {
                    if (running) {
                        System.err.println("[DiscoveryListener] Socket error: " + e.getMessage());
                    }
                    break;
                } catch (Exception e) {
                    if (running) {
                        System.err.println("[DiscoveryListener] Error processing packet: " + e.getMessage());
                    }
                }
            }

        } catch (Exception e) {
            System.err.println("[DiscoveryListener] Failed to start: " + e.getMessage());
        } finally {
            cleanup();
        }
    }

    
    public void stop() {
        running = false;
        cleanup();
    }
    
    private void cleanup() {
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        System.out.println("[DiscoveryListener] Stopped");
    }
}