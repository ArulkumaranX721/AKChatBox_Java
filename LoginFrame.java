import javax.swing.*;
import java.awt.*;
import java.net.InetSocketAddress;

/** Start screen: asks for name + room code, then creates or joins a room. */
public class LoginFrame extends JFrame {
    private final JTextField nameField = new JTextField(System.getProperty("user.name"), 16);
    private final JTextField codeField = new JTextField(16);
    private final JTextField ipField = new JTextField(16);
    private final JLabel status = new JLabel(" ");
    private final JButton createBtn = new JButton("Create room");
    private final JButton joinBtn = new JButton("Join room");
    private final Database db = new Database();

    public LoginFrame() {
        super("LAN Chat & File Sharing");
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 5, 5, 5); c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 0, "Your name:", nameField);
        addRow(form, c, 1, "Room code:", codeField);
        addRow(form, c, 2, "Host IP (optional):", ipField);
        ipField.setToolTipText("Only needed if automatic discovery fails (e.g. Bluetooth PAN, some hotspots)");

        JPanel btns = new JPanel();
        btns.add(createBtn); btns.add(joinBtn);
        c.gridx = 0; c.gridy = 3; c.gridwidth = 2; c.anchor = GridBagConstraints.CENTER;
        form.add(btns, c);
        c.gridy = 4; form.add(status, c);

        add(form);
        pack();
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        getRootPane().setDefaultButton(joinBtn);

        createBtn.addActionListener(e -> createRoom());
        joinBtn.addActionListener(e -> joinRoom());
    }

    private void addRow(JPanel p, GridBagConstraints c, int row, String label, JComponent f) {
        c.gridy = row; c.gridx = 0; c.gridwidth = 1; p.add(new JLabel(label), c);
        c.gridx = 1; p.add(f, c);
    }

    private boolean valid() {
        if (nameField.getText().isBlank() || codeField.getText().isBlank()) {
            JOptionPane.showMessageDialog(this, "Enter your name and a room code."); return false;
        }
        return true;
    }

    private void createRoom() {
        if (!valid()) return;
        String code = codeField.getText().trim(), name = nameField.getText().trim();
        try {
            ChatServer server = new ChatServer(code);
            server.start();
            ChatClient client = ChatClient.connect("127.0.0.1", server.getPort(), name, code);
            new ChatFrame(client, code, server, db).setVisible(true);
            dispose();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Could not create room: " + ex.getMessage());
        }
    }

    private void joinRoom() {
        if (!valid()) return;
        String code = codeField.getText().trim(), name = nameField.getText().trim(), ip = ipField.getText().trim();
        setBusy(true, "Searching for room \"" + code + "\" on the network...");
        new SwingWorker<ChatClient, Void>() {                 // network work off the Swing thread
            @Override protected ChatClient doInBackground() throws Exception {
                String host; int port = 5050;
                if (!ip.isEmpty()) {
                    if (ip.contains(":")) { host = ip.substring(0, ip.indexOf(':')); port = Integer.parseInt(ip.substring(ip.indexOf(':') + 1)); }
                    else host = ip;
                } else {
                    InetSocketAddress a = Discovery.find(code, 4000);
                    if (a == null) throw new Exception("No room with this code found. Check the code / Wi-Fi, "
                            + "or type the host's IP address.");
                    host = a.getAddress().getHostAddress(); port = a.getPort();
                }
                return ChatClient.connect(host, port, name, code);
            }
            @Override protected void done() {
                try {
                    ChatClient client = get();
                    new ChatFrame(client, code, null, db).setVisible(true);
                    dispose();
                } catch (Exception ex) {
                    Throwable t = ex.getCause() != null ? ex.getCause() : ex;
                    setBusy(false, " ");
                    JOptionPane.showMessageDialog(LoginFrame.this, t.getMessage());
                }
            }
        }.execute();
    }

    private void setBusy(boolean b, String msg) {
        createBtn.setEnabled(!b); joinBtn.setEnabled(!b); status.setText(msg);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new LoginFrame().setVisible(true));
    }
}
