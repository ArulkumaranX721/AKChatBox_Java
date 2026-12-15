import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Client side connection. A background thread reads incoming packets; files are streamed to/from disk. */
public class ChatClient {
    public interface Listener {
        void onPacket(Packet p);                                   // TEXT, SYS, USERS
        void onProgress(String who, String file, long done, long total, boolean sending);
        void onFileReceived(String sender, File file, long size);
        void onClosed();
    }
    public interface Progress { void update(long done, long total); }

    public static final File DOWNLOADS = new File(System.getProperty("user.home"), "AKChatBoxDownloads");
    private static final int CHUNK = 64 * 1024;

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final String name;
    private final AtomicLong ids = new AtomicLong();
    private final Map<String, Incoming> incoming = new HashMap<>();    // touched only by the reader thread

    private static class Incoming {
        String sender, name; long size, got, lastReport; File file; OutputStream out;
    }

    private ChatClient(Socket s, DataInputStream in, DataOutputStream out, String name) {
        this.socket = s; this.in = in; this.out = out; this.name = name;
    }

    public String getName() { return name; }

    public static ChatClient connect(String host, int port, String name, String code) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 5000);
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), CHUNK));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), CHUNK));
        new Packet(Packet.JOIN, name, code).write(out);
        Packet reply = Packet.read(in);
        if (reply.type != Packet.OK) { s.close(); throw new IOException(reply.text); }
        return new ChatClient(s, in, out, reply.sender);
    }

    public void startReading(Listener l) {
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    Packet p = Packet.read(in);
                    switch (p.type) {
                        case Packet.FILE_START -> onStart(p, l);
                        case Packet.FILE_CHUNK -> onChunk(p, l);
                        case Packet.FILE_END -> onEnd(p, l);
                        default -> l.onPacket(p);
                    }
                }
            } catch (IOException e) {
                for (Incoming inc : incoming.values()) discard(inc);     // remove half-received files
                l.onClosed();
            }
        }, "client-reader");
        t.setDaemon(true);
        t.start();
    }

    // ---------------- receiving ----------------
    private void onStart(Packet p, Listener l) {
        String[] parts = p.text.split("\\|", 3);
        if (parts.length < 3) return;
        long size;
        try { size = Long.parseLong(parts[1]); } catch (NumberFormatException e) { return; }
        Incoming inc = new Incoming();
        inc.sender = p.sender; inc.name = parts[2]; inc.size = size;
        DOWNLOADS.mkdirs();
        if (size > DOWNLOADS.getUsableSpace()) {
            l.onPacket(new Packet(Packet.SYS, "", "Not enough disk space to receive " + inc.name));
        } else {
            try {
                inc.file = uniqueFile(inc.name);
                inc.out = new BufferedOutputStream(new FileOutputStream(inc.file), CHUNK);
            } catch (IOException e) {
                l.onPacket(new Packet(Packet.SYS, "", "Cannot save " + inc.name + ": " + e.getMessage()));
            }
        }
        incoming.put(p.sender + "|" + parts[0], inc);
    }

    private void onChunk(Packet p, Listener l) {
        Incoming inc = incoming.get(p.sender + "|" + p.text);
        if (inc == null) return;
        if (inc.out != null) {
            try { inc.out.write(p.data); }
            catch (IOException e) {
                discard(inc);
                l.onPacket(new Packet(Packet.SYS, "", "Disk error while receiving " + inc.name));
            }
        }
        inc.got += p.data.length;
        long now = System.currentTimeMillis();
        if (now - inc.lastReport > 100) {
            inc.lastReport = now;
            l.onProgress(inc.sender, inc.name, inc.got, inc.size, false);
        }
    }

    private void onEnd(Packet p, Listener l) {
        Incoming inc = incoming.remove(p.sender + "|" + p.text);
        if (inc == null) return;
        l.onProgress(inc.sender, inc.name, inc.size, inc.size, false);     // hides the progress bar
        if (inc.out == null) return;
        try {
            inc.out.close();
            l.onFileReceived(inc.sender, inc.file, inc.size);
        } catch (IOException e) {
            l.onPacket(new Packet(Packet.SYS, "", "Could not finish " + inc.name));
        }
    }

    private void discard(Incoming inc) {
        try { if (inc.out != null) inc.out.close(); } catch (IOException ignored) {}
        if (inc.file != null) inc.file.delete();
        inc.out = null; inc.file = null;
    }

    private static File uniqueFile(String fileName) {
        String safe = fileName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (safe.isEmpty()) safe = "file";
        File f = new File(DOWNLOADS, safe);
        int i = 1, dot = safe.lastIndexOf('.');
        while (f.exists()) {
            String n = dot > 0 ? safe.substring(0, dot) + "(" + i + ")" + safe.substring(dot) : safe + "(" + i + ")";
            f = new File(DOWNLOADS, n); i++;
        }
        return f;
    }

    // ---------------- sending ----------------
    private synchronized void send(Packet p) throws IOException { p.write(out); }

    public void sendText(String text) throws IOException { send(new Packet(Packet.TEXT, name, text)); }

    /** Streams the file in 64 KB chunks: memory use stays tiny even for multi-GB files. Chat can interleave. */
    public void sendFile(File f, Progress progress) throws IOException {
        long size = f.length();
        if (size > Packet.MAX_FILE) throw new IOException("File is larger than 5 GB");
        String id = Long.toString(ids.incrementAndGet());
        send(new Packet(Packet.FILE_START, name, id + "|" + size + "|" + f.getName()));
        try (InputStream is = new BufferedInputStream(new FileInputStream(f), CHUNK)) {
            byte[] buf = new byte[CHUNK];
            long done = 0, last = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                send(new Packet(Packet.FILE_CHUNK, name, id, n == buf.length ? buf : Arrays.copyOf(buf, n)));
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 100) { last = now; progress.update(done, size); }
            }
        }
        send(new Packet(Packet.FILE_END, name, id));
        progress.update(size, size);
    }

    public void close() { try { socket.close(); } catch (IOException ignored) {} }
}
