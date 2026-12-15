import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Set;

/** Group chat window: WhatsApp-style bubbles, inline image previews, file cards, progress bar. */
public class ChatFrame extends JFrame implements ChatClient.Listener {
    private static final Color BG = new Color(0xECE5DD), MINE = new Color(0xDCF8C6), OTHER = Color.WHITE;
    private static final Set<String> IMG_EXT = Set.of("png", "jpg", "jpeg", "gif", "bmp");
    private static final int THUMB = 300, TEXT_WIDTH = 340, MAX_THUMB_FILE = 40 * 1024 * 1024;

    private final ChatClient client;
    private final String room;
    private final ChatServer server;      // non-null only on the host's machine
    private final Database db;

    private final JPanel messages = new JPanel();
    private final JScrollPane scroll;
    private final DefaultListModel<String> usersModel = new DefaultListModel<>();
    private final JTextField input = new JTextField();
    private final JProgressBar progress = new JProgressBar(0, 100);

    public ChatFrame(ChatClient client, String room, ChatServer server, Database db) {
        super("AKChatBox - room " + room + " - " + client.getName());
        this.client = client; this.room = room; this.server = server; this.db = db;
        ChatClient.DOWNLOADS.mkdirs();

        messages.setLayout(new BoxLayout(messages, BoxLayout.Y_AXIS));
        messages.setOpaque(false);
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(BG);
        holder.add(messages, BorderLayout.NORTH);
        scroll = new JScrollPane(holder);
        scroll.getViewport().setBackground(BG);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        JList<String> usersList = new JList<>(usersModel);
        JScrollPane usersPane = new JScrollPane(usersList);
        usersPane.setBorder(BorderFactory.createTitledBorder("Online"));
        usersPane.setPreferredSize(new Dimension(150, 0));

        JButton send = new JButton("Send");
        JButton attach = new JButton("Attach file / image");
        JButton open = new JButton("Downloads");
        JPanel south = new JPanel(new BorderLayout(5, 5));
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        btns.add(attach); btns.add(open); btns.add(send);
        south.add(input, BorderLayout.CENTER);
        south.add(btns, BorderLayout.EAST);
        progress.setStringPainted(true);
        progress.setVisible(false);
        JPanel bottom = new JPanel(new BorderLayout(5, 5));
        bottom.add(progress, BorderLayout.NORTH);
        bottom.add(south, BorderLayout.CENTER);

        JLabel info = new JLabel();
        if (server != null)
            info.setText("  Hosting - others join with code \"" + room + "\"  |  manual: "
                    + Discovery.localAddresses() + " port " + server.getPort());
        else info.setText("  Connected to room " + room);

        setLayout(new BorderLayout(5, 5));
        add(info, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(usersPane, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        ((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        setSize(820, 600);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        send.addActionListener(e -> sendText());
        input.addActionListener(e -> sendText());
        attach.addActionListener(e -> chooseFiles());
        open.addActionListener(e -> openFile(ChatClient.DOWNLOADS));
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { leave(); }
        });

        // drag & drop files onto the chat area
        TransferHandler th = new TransferHandler() {
            @Override public boolean canImport(TransferSupport s) {
                return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            @SuppressWarnings("unchecked")
            @Override public boolean importData(TransferSupport s) {
                if (!canImport(s)) return false;
                try {
                    List<File> files = (List<File>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    for (File f : files) sendFileAsync(f);
                    return true;
                } catch (Exception e) { return false; }
            }
        };
        holder.setTransferHandler(th); scroll.setTransferHandler(th); setTransferHandler(th);

        for (String h : db.history(room, 50)) addSystem(h);
        if (db.isEnabled()) addSystem("---- earlier messages above ----");
        client.startReading(this);
    }

    // ---------------- sending ----------------
    private void sendText() {
        String t = input.getText().trim();
        if (t.isEmpty()) return;
        input.setText("");
        try { client.sendText(t); } catch (IOException e) { addSystem("Send failed: " + e.getMessage()); }
    }

    private void chooseFiles() {
        JFileChooser fc = new JFileChooser();
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        for (File f : fc.getSelectedFiles()) sendFileAsync(f);
    }

    void sendFileAsync(File f) {
        if (!f.isFile()) { addSystem("Skipped (not a file): " + f.getName()); return; }
        if (f.length() > Packet.MAX_FILE) { addSystem("Too large (max 5 GB): " + f.getName()); return; }
        new Thread(() -> {                                   // never block the Swing thread with I/O
            try {
                client.sendFile(f, (d, t) -> onProgress(client.getName(), f.getName(), d, t, true));
                db.save(room, client.getName(), "[sent file] " + f.getName());
                ImageIcon icon = thumb(f);
                SwingUtilities.invokeLater(() -> addBubble(client.getName(), true, fileContent(f, f.length(), icon)));
            } catch (IOException e) {
                SwingUtilities.invokeLater(() -> addSystem("File send failed: " + e.getMessage()));
            }
        }, "file-sender").start();
    }

    // ---------------- incoming (called from the reader thread) ----------------
    @Override public void onPacket(Packet p) {
        switch (p.type) {
            case Packet.TEXT -> {
                db.save(room, p.sender, p.text);
                SwingUtilities.invokeLater(() ->
                        addBubble(p.sender, p.sender.equals(client.getName()), textLabel(p.text)));
            }
            case Packet.SYS -> SwingUtilities.invokeLater(() -> addSystem(p.text));
            case Packet.USERS -> SwingUtilities.invokeLater(() -> {
                usersModel.clear();
                for (String u : p.text.split("\n")) if (!u.isEmpty()) usersModel.addElement(u);
            });
            default -> {}
        }
    }

    @Override public void onProgress(String who, String file, long done, long total, boolean sending) {
        SwingUtilities.invokeLater(() -> {
            if (done >= total) { progress.setVisible(false); return; }
            int pct = (int) (done * 100 / total);
            progress.setVisible(true);
            progress.setValue(pct);
            progress.setString((sending ? "Sending " : "Receiving ") + file + "   " + pct + "%   ("
                    + human(done) + " / " + human(total) + ")");
        });
    }

    @Override public void onFileReceived(String sender, File file, long size) {
        db.save(room, sender, "[sent file] " + file.getName());
        new Thread(() -> {                                   // decode image off the reader + Swing threads
            ImageIcon icon = thumb(file);
            SwingUtilities.invokeLater(() -> addBubble(sender, false, fileContent(file, size, icon)));
        }, "thumb").start();
    }

    @Override public void onClosed() {
        SwingUtilities.invokeLater(() -> { addSystem("Disconnected from room"); input.setEnabled(false); });
    }

    // ---------------- building the bubbles (EDT only) ----------------
    private void addBubble(String sender, boolean mine, JComponent content) {
        JPanel bubble = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(mine ? MINE : OTHER);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                g2.dispose();
            }
        };
        bubble.setOpaque(false);
        bubble.setLayout(new BoxLayout(bubble, BoxLayout.Y_AXIS));
        bubble.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        if (!mine) {
            JLabel n = new JLabel(sender);
            n.setFont(n.getFont().deriveFont(Font.BOLD, 12f));
            n.setForeground(Color.getHSBColor((Math.abs(sender.hashCode()) % 360) / 360f, 0.65f, 0.55f));
            n.setAlignmentX(0f);
            bubble.add(n);
        }
        content.setAlignmentX(0f);
        bubble.add(content);
        JLabel time = new JLabel(new SimpleDateFormat("HH:mm").format(new Date()));
        time.setFont(time.getFont().deriveFont(10f));
        time.setForeground(Color.GRAY);
        time.setAlignmentX(0f);
        bubble.add(time);

        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        row.add(bubble, mine ? BorderLayout.EAST : BorderLayout.WEST);
        messages.add(row);
        scrollToBottom();
    }

    private void addSystem(String s) {
        JLabel l = new JLabel(s);
        l.setForeground(new Color(0x666666));
        l.setFont(l.getFont().deriveFont(Font.ITALIC, 12f));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 4));
        row.setOpaque(false);
        row.add(l);
        messages.add(row);
        scrollToBottom();
    }

    private void scrollToBottom() {
        messages.revalidate();
        SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(() -> {
            JScrollBar bar = scroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        }));
    }

    private JLabel textLabel(String text) {
        String html = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
        JLabel l = new JLabel("<html>" + html + "</html>");
        l.setForeground(Color.BLACK);
        l.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        if (l.getPreferredSize().width > TEXT_WIDTH)
            l.setText("<html><body style='width:" + TEXT_WIDTH + "px'>" + html + "</body></html>");
        return l;
    }

    /** Image preview (click to open) or a file card with Open / Show-in-folder buttons. */
    private JComponent fileContent(File f, long size, ImageIcon icon) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(f.getName());
        name.setForeground(Color.BLACK);
        JLabel sz = new JLabel(human(size));
        sz.setForeground(Color.GRAY);
        sz.setFont(sz.getFont().deriveFont(11f));
        if (icon != null) {
            JLabel img = new JLabel(icon);
            img.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            img.setToolTipText("Click to open");
            img.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) { showImage(f); }
            });
            img.setAlignmentX(0f);
            p.add(img);
            name.setFont(name.getFont().deriveFont(11f));
            name.setAlignmentX(0f); sz.setAlignmentX(0f);
            p.add(name); p.add(sz);
        } else {
            name.setFont(name.getFont().deriveFont(Font.BOLD, 14f));
            JButton openBtn = new JButton("Open");
            JButton folderBtn = new JButton("Show in folder");
            openBtn.addActionListener(e -> openFile(f));
            folderBtn.addActionListener(e -> openFile(f.getParentFile()));
            JPanel b = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            b.setOpaque(false);
            b.add(openBtn); b.add(folderBtn);
            name.setAlignmentX(0f); sz.setAlignmentX(0f); b.setAlignmentX(0f);
            p.add(name); p.add(sz); p.add(Box.createVerticalStrut(4)); p.add(b);
        }
        return p;
    }

    private void showImage(File f) {
        try {
            BufferedImage img = ImageIO.read(f);
            if (img == null) { openFile(f); return; }
            Dimension scr = Toolkit.getDefaultToolkit().getScreenSize();
            double s = Math.min(1.0, Math.min(scr.width * 0.8 / img.getWidth(), scr.height * 0.75 / img.getHeight()));
            Image shown = s < 1 ? img.getScaledInstance((int) (img.getWidth() * s), (int) (img.getHeight() * s),
                    Image.SCALE_SMOOTH) : img;
            JDialog d = new JDialog(this, f.getName(), false);
            d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
            JButton ext = new JButton("Open in default viewer");
            ext.addActionListener(e -> openFile(f));
            d.add(new JScrollPane(new JLabel(new ImageIcon(shown))), BorderLayout.CENTER);
            d.add(ext, BorderLayout.SOUTH);
            d.pack();
            d.setLocationRelativeTo(this);
            d.setVisible(true);
        } catch (IOException | RuntimeException e) { openFile(f); }
    }

    // ---------------- helpers ----------------
    /** Returns a scaled preview, or null if the file is not a (reasonably sized) image. */
    private static ImageIcon thumb(File f) {
        String n = f.getName().toLowerCase();
        int dot = n.lastIndexOf('.');
        String ext = dot >= 0 ? n.substring(dot + 1) : "";
        if (!IMG_EXT.contains(ext) || f.length() > MAX_THUMB_FILE) return null;
        try {
            BufferedImage img = ImageIO.read(f);
            if (img == null) return null;
            int w = img.getWidth(), h = img.getHeight();
            double s = Math.min(1.0, (double) THUMB / Math.max(w, h));
            if (s >= 1.0) return new ImageIcon(img);
            return new ImageIcon(img.getScaledInstance(Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)),
                    Image.SCALE_SMOOTH));
        } catch (IOException | RuntimeException e) { return null; }
    }

    private void openFile(File f) {
        try { Desktop.getDesktop().open(f); }
        catch (Exception e) { addSystem("Cannot open " + f.getName() + " - find it in " + f.getParent()); }
    }

    static String human(long b) {
        if (b < 1024) return b + " B";
        double v = b; String[] u = {"KB", "MB", "GB", "TB"}; int i = -1;
        do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
        return String.format("%.1f %s", v, u[i]);
    }

    private void leave() {
        client.close();
        if (server != null) server.stop();
        dispose();
        System.exit(0);
    }
}
