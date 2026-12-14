import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * UDP broadcast discovery so the joiner only needs the ROOM CODE (no IP typing).
 * Joiner broadcasts "LANCHAT?|code"; the host with that code answers "LANCHAT!|tcpPort".
 */
public final class Discovery {
    public static final int PORT = 45454;

    /** Host side: answer discovery requests for this room code until the socket is closed. */
    public static DatagramSocket startResponder(String code, int tcpPort) {
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(PORT));
            Thread t = new Thread(() -> {
                byte[] buf = new byte[256];
                while (!s.isClosed()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        s.receive(p);
                        String m = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                        if (m.equals("LANCHAT?|" + code)) {
                            byte[] r = ("LANCHAT!|" + tcpPort).getBytes(StandardCharsets.UTF_8);
                            s.send(new DatagramPacket(r, r.length, p.getAddress(), p.getPort()));
                        }
                    } catch (IOException e) { if (s.isClosed()) break; }
                }
            }, "discovery-responder");
            t.setDaemon(true);
            t.start();
            return s;
        } catch (IOException e) {
            System.err.println("Discovery responder not started: " + e.getMessage());
            return null;
        }
    }

    /** Joiner side: returns host address+port, or null if nobody answered. */
    public static InetSocketAddress find(String code, int timeoutMs) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            s.setSoTimeout(400);
            byte[] msg = ("LANCHAT?|" + code).getBytes(StandardCharsets.UTF_8);
            byte[] buf = new byte[256];
            long end = System.currentTimeMillis() + timeoutMs, lastSend = 0;
            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis();
                if (now - lastSend > 1000) {
                    for (InetAddress a : broadcastAddresses()) {
                        try { s.send(new DatagramPacket(msg, msg.length, a, PORT)); } catch (IOException ignored) {}
                    }
                    lastSend = now;
                }
                try {
                    DatagramPacket r = new DatagramPacket(buf, buf.length);
                    s.receive(r);
                    String t = new String(r.getData(), 0, r.getLength(), StandardCharsets.UTF_8);
                    if (t.startsWith("LANCHAT!|"))
                        return new InetSocketAddress(r.getAddress(), Integer.parseInt(t.substring(9)));
                } catch (SocketTimeoutException ignored) {}
            }
        } catch (IOException e) { /* fall through */ }
        return null;
    }

    private static List<InetAddress> broadcastAddresses() {
        List<InetAddress> list = new ArrayList<>();
        try {
            list.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses())
                    if (ia.getBroadcast() != null) list.add(ia.getBroadcast());
            }
        } catch (IOException ignored) {}
        return list;
    }

    /** All local IPv4 addresses, shown to the host so others can join manually if needed. */
    public static List<String> localAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address) out.add(a.getHostAddress());
            }
        } catch (IOException ignored) {}
        return out;
    }
}
