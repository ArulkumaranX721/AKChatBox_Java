import java.sql.*;
import java.util.*;

/**
 * JDBC chat history (local to each machine). Uses SQLite.
 * Needs sqlite-jdbc jar on the classpath; if it is missing the app still works, just without history.
 */
public class Database {
    private Connection con;

    public Database() {
        try {
            java.io.File dir = new java.io.File(System.getProperty("user.home"), ".lanchat");
            dir.mkdirs();
            con = DriverManager.getConnection("jdbc:sqlite:" + new java.io.File(dir, "lanchat.db").getAbsolutePath());
            try (Statement st = con.createStatement()) {
                st.execute("CREATE TABLE IF NOT EXISTS messages(" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT, room TEXT, sender TEXT, " +
                        "body TEXT, sent_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            }
        } catch (SQLException e) {
            con = null;
            System.err.println("History disabled (SQLite driver not found): " + e.getMessage());
        }
    }

    public boolean isEnabled() { return con != null; }

    public synchronized void save(String room, String sender, String body) {
        if (con == null) return;
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO messages(room, sender, body) VALUES(?,?,?)")) {
            ps.setString(1, room); ps.setString(2, sender); ps.setString(3, body);
            ps.executeUpdate();
        } catch (SQLException e) { e.printStackTrace(); }
    }

    public synchronized List<String> history(String room, int limit) {
        List<String> list = new ArrayList<>();
        if (con == null) return list;
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT sender, body, sent_at FROM messages WHERE room=? ORDER BY id DESC LIMIT ?")) {
            ps.setString(1, room); ps.setInt(2, limit);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) list.add(0, "[" + rs.getString(3) + "] " + rs.getString(1) + ": " + rs.getString(2));
        } catch (SQLException e) { e.printStackTrace(); }
        return list;
    }
}
