import java.io.*;

/** One frame of our wire protocol. Every message (chat, file, join...) uses the same layout. */
public final class Packet {
    public static final byte JOIN = 1, OK = 2, REJECT = 3, TEXT = 4, FILE = 5, USERS = 6, SYS = 7;
    public static final int MAX_DATA = 50 * 1024 * 1024; // 50 MB file limit

    public final byte type;
    public final String sender;
    public final String text;   // chat text / file name / room code / user list
    public final byte[] data;   // file bytes (empty otherwise)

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
