import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;

/** The group chat window. */
public class ChatFrame extends JFrame implements ChatClient.Listener {
    private final ChatClient client;
    private final String room;
    private final ChatServer server;      // non-null only on the host's machine
    private final Database db;

    private final JTextArea chat = new JTextArea();
    private final DefaultListModel<String> usersModel = new DefaultListModel<>();
    private final JTextField input = new JTextField();
    private final File downloads = new File(System.getProperty("user.home"), "LanChatDownloads");

    public ChatFrame(ChatClient client, String room, ChatServer server, Database db) {
        super("LAN Chat - room " + room + " - " + client.getName());
        this.client = client; this.room = room; this.server = server; this.db = db;
        downloads.mkdirs();

        chat.setEditable(false); chat.setLineWrap(true); chat.setWrapStyleWord(true);
        chat.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        JList<String> usersList = new JList<>(usersModel);
        JScrollPane usersPane = new JScrollPane(usersList);
        usersPane.setBorder(BorderFactory.createTitledBorder("Online"));
        usersPane.setPreferredSize(new Dimension(150, 0));

        JButton send = new JButton("Send");
        JButton attach = new JButton("Send file...");
        JButton open = new JButton("Open downloads");
        JPanel south = new JPanel(new BorderLayout(5, 5));
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        btns.add(attach); btns.add(open); btns.add(send);
        south.add(input, BorderLayout.CENTER);
        south.add(btns, BorderLayout.EAST);

        JLabel info = new JLabel();
        if (server != null)
            info.setText("  Hosting - others join with code \"" + room + "\"  |  manual: "
                    + Discovery.localAddresses() + " port " + server.getPort());
        else info.setText("  Connected to room " + room);

        setLayout(new BorderLayout(5, 5));
        add(info, BorderLayout.NORTH);
        add(new JScrollPane(chat), BorderLayout.CENTER);
        add(usersPane, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);
        ((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        setSize(780, 520);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        send.addActionListener(e -> sendText());
        input.addActionListener(e -> sendText());
        attach.addActionListener(e -> chooseFile());
        open.addActionListener(e -> {
            try { Desktop.getDesktop().open(downloads); } catch (Exception ex) { append("Cannot open folder: " + downloads); }
        });
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { leave(); }
        });

        for (String h : db.history(room, 50)) append(h);
        if (db.isEnabled()) append("---- earlier messages above ----");
        client.startReading(this);
    }

    private void sendText() {
        String t = input.getText().trim();
        if (t.isEmpty()) return;
        input.setText("");
        try { client.sendText(t); } catch (IOException e) { append("Send failed: " + e.getMessage()); }
    }

    private void chooseFile() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        append("Sending " + f.getName() + " ...");
        new Thread(() -> {                                   // never block the Swing thread with I/O
            try {
                client.sendFile(f);
                db.save(room, client.getName(), "[sent file] " + f.getName());
            } catch (IOException e) {
                SwingUtilities.invokeLater(() -> append("File send failed: " + e.getMessage()));
            }
        }, "file-sender").start();
    }

    // ----- incoming (called from the reader thread) -----
    @Override public void onPacket(Packet p) {
        switch (p.type) {
            case Packet.TEXT -> {
                db.save(room, p.sender, p.text);
                SwingUtilities.invokeLater(() -> append(p.sender + ": " + p.text));
            }
            case Packet.SYS -> SwingUtilities.invokeLater(() -> append("* " + p.text));
            case Packet.USERS -> SwingUtilities.invokeLater(() -> {
                usersModel.clear();
                for (String u : p.text.split("\n")) if (!u.isEmpty()) usersModel.addElement(u);
            });
            case Packet.FILE -> {
                try {
                    Path target = uniquePath(p.text);
                    Files.write(target, p.data);
                    db.save(room, p.sender, "[sent file] " + p.text);
                    SwingUtilities.invokeLater(() ->
                            append(p.sender + " sent file: " + p.text + "  (saved to " + target + ")"));
                } catch (IOException e) {
                    SwingUtilities.invokeLater(() -> append("Could not save file " + p.text));
                }
            }
            default -> {}
        }
    }

    @Override public void onClosed() {
        SwingUtilities.invokeLater(() -> {
            append("* Disconnected from room");
            input.setEnabled(false);
        });
    }

    private Path uniquePath(String fileName) {
        String safe = Paths.get(fileName).getFileName().toString();   // block "../" tricks
        Path p = downloads.toPath().resolve(safe);
        int i = 1;
        while (Files.exists(p)) {
            int dot = safe.lastIndexOf('.');
            String n = dot > 0 ? safe.substring(0, dot) + "(" + i + ")" + safe.substring(dot) : safe + "(" + i + ")";
            p = downloads.toPath().resolve(n); i++;
        }
        return p;
    }

    private void append(String s) {
        chat.append(s + "\n");
        chat.setCaretPosition(chat.getDocument().getLength());
    }

    private void leave() {
        client.close();
        if (server != null) server.stop();
        dispose();
        System.exit(0);
    }
}
