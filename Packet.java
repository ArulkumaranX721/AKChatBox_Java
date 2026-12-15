import java.io.*;

/** One frame of the wire protocol. Files are sent as START + many small CHUNK packets + END. */
public final class Packet {
    public static final byte JOIN = 1, OK = 2, REJECT = 3, TEXT = 4, FILE_START = 5,
            USERS = 6, SYS = 7, FILE_CHUNK = 8, FILE_END = 9;
    public static final int MAX_DATA = 1024 * 1024;                 // max bytes in one packet (chunks are 64 KB)
    public static final long MAX_FILE = 5L * 1024 * 1024 * 1024;    // 5 GB per file

    public final byte type;
    public final String sender;
    public final String text;   // chat text / room code / file info / user list
    public final byte[] data;   // file chunk bytes (empty otherwise)

    public Packet(byte type, String sender, String text, byte[] data) {
        this.type = type; this.sender = sender; this.text = text; this.data = data;
    }
    public Packet(byte type, String sender, String text) { this(type, sender, text, new byte[0]); }

    public void write(DataOutputStream o) throws IOException {
        o.writeByte(type);
        o.writeUTF(sender);
        o.writeUTF(text);
        o.writeInt(data.length);
        o.write(data);
        o.flush();
    }

    public static Packet read(DataInputStream i) throws IOException {
        byte t = i.readByte();
        String s = i.readUTF();
        String x = i.readUTF();
        int len = i.readInt();
        if (len < 0 || len > MAX_DATA) throw new IOException("Bad packet size: " + len);
        byte[] d = new byte[len];
        i.readFully(d);
        return new Packet(t, s, x, d);
    }
}
