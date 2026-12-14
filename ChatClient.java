import java.io.*;
import java.net.*;
import java.nio.file.Files;

/** Client side connection. A background thread reads incoming packets. */
public class ChatClient {
    public interface Listener { void onPacket(Packet p); void onClosed(); }

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final String name;

    private ChatClient(Socket s, DataInputStream in, DataOutputStream out, String name) {
        this.socket = s; this.in = in; this.out = out; this.name = name;
    }

    public String getName() { return name; }

    public static ChatClient connect(String host, int port, String name, String code) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 5000);
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
        new Packet(Packet.JOIN, name, code).write(out);
        Packet reply = Packet.read(in);
        if (reply.type != Packet.OK) { s.close(); throw new IOException(reply.text); }
        return new ChatClient(s, in, out, reply.sender);
    }

    public void startReading(Listener l) {
        Thread t = new Thread(() -> {
            try {
                while (true) l.onPacket(Packet.read(in));
            } catch (IOException e) {
                l.onClosed();
            }
        }, "client-reader");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void sendText(String text) throws IOException {
        new Packet(Packet.TEXT, name, text).write(out);
    }

    public synchronized void sendFile(File f) throws IOException {
        if (f.length() > Packet.MAX_DATA) throw new IOException("File is larger than 50 MB");
        new Packet(Packet.FILE, name, f.getName(), Files.readAllBytes(f.toPath())).write(out);
    }

    public void close() { try { socket.close(); } catch (IOException ignored) {} }
}
