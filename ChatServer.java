import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Runs on the machine that CREATES the room. One thread per connected client. */
public class ChatServer {
    private final String code;
    private ServerSocket serverSocket;
    private DatagramSocket discovery;
    private final Map<String, Handler> clients = new ConcurrentHashMap<>();   // name -> handler
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r); t.setDaemon(true); return t; });
    private volatile boolean running = true;

    public ChatServer(String code) throws IOException {
        this.code = code;
        try { serverSocket = new ServerSocket(5050); }
        catch (IOException e) { serverSocket = new ServerSocket(0); }  // 5050 busy -> any free port
    }

    public int getPort() { return serverSocket.getLocalPort(); }

    public void start() {
        discovery = Discovery.startResponder(code, getPort());
        pool.execute(this::acceptLoop);
    }

    public void stop() {
        running = false;
        try { serverSocket.close(); } catch (IOException ignored) {}
        if (discovery != null) discovery.close();
        for (Handler h : clients.values()) h.close();
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                pool.execute(new Handler(s));
            } catch (IOException e) { if (!running) break; }
        }
    }

    private void broadcast(Packet p, Handler except) {
        for (Handler h : clients.values()) if (h != except) h.send(p);
    }

    private void broadcastUsers() {
        broadcast(new Packet(Packet.USERS, "", String.join("\n", new TreeSet<>(clients.keySet()))), null);
    }

    private class Handler implements Runnable {
        private final Socket socket;
        private DataInputStream in;
        private DataOutputStream out;
        private String name;
        private final Set<String> rejectedFiles = new HashSet<>();   // only touched by this handler's thread

        Handler(Socket s) { socket = s; }

        /** synchronized: chat packets and file chunks from different threads must not interleave mid-packet. */
        synchronized void send(Packet p) {
            try { p.write(out); } catch (IOException e) { close(); }
        }

        void close() { try { socket.close(); } catch (IOException ignored) {} }

        @Override public void run() {
            try {
                in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16));
                out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 1 << 16));
                socket.setSoTimeout(10_000);                       // must JOIN within 10 s
                Packet join = Packet.read(in);
                socket.setSoTimeout(0);
                if (join.type != Packet.JOIN || !code.equals(join.text)) {
                    send(new Packet(Packet.REJECT, "", "Wrong room code"));
                    close(); return;
                }
                name = uniqueName(join.sender.isBlank() ? "guest" : join.sender.trim());
                clients.put(name, this);
                send(new Packet(Packet.OK, name, ""));
                broadcast(new Packet(Packet.SYS, "", name + " joined the room"), null);
                broadcastUsers();

                while (true) {
                    Packet p = Packet.read(in);
                    switch (p.type) {
                        case Packet.TEXT -> broadcast(new Packet(Packet.TEXT, name, p.text), null);
                        case Packet.FILE_START -> {
                            // text = id|size|filename
                            String[] parts = p.text.split("\\|", 3);
                            long size = -1;
                            try { size = Long.parseLong(parts[1]); } catch (Exception ignored) {}
                            if (size < 0 || size > Packet.MAX_FILE) {
                                rejectedFiles.add(parts[0]);
                                send(new Packet(Packet.SYS, "", "File rejected (limit is 5 GB)"));
                            } else {
                                broadcast(new Packet(Packet.FILE_START, name, p.text), this);
                            }
                        }
                        case Packet.FILE_CHUNK -> {       // relayed straight through: server keeps no file in memory
                            if (!rejectedFiles.contains(p.text))
                                broadcast(new Packet(Packet.FILE_CHUNK, name, p.text, p.data), this);
                        }
                        case Packet.FILE_END -> {
                            if (!rejectedFiles.remove(p.text))
                                broadcast(new Packet(Packet.FILE_END, name, p.text), this);
                        }
                        default -> {}
                    }
                }
            } catch (IOException e) {
                // client left or connection dropped
            } finally {
                if (name != null && clients.remove(name, this)) {
                    broadcast(new Packet(Packet.SYS, "", name + " left the room"), null);
                    broadcastUsers();
                }
                close();
            }
        }

        private String uniqueName(String base) {
            String n = base; int i = 2;
            while (clients.containsKey(n)) n = base + "(" + i++ + ")";
            return n;
        }
    }
}
