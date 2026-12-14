# LAN Chat & File Sharing (Java Swing)

Concepts used: Basics of Java ,Swing, TCP + UDP sockets, multithreading, JDBC (SQLite), collections.

## Run
    javac -d out *.java
    java -cp out LoginFrame
With chat history (JDBC): download sqlite-jdbc jar from https://github.com/xerial/sqlite-jdbc/releases then
    java -cp "out:sqlite-jdbc-3.x.jar" LoginFrame        (Windows: use ; instead of :)
Without the jar the app still works, only history is disabled.

## Use
1. Person A: enter name + a code (e.g. CLASS42) -> "Create room".
2. Everyone else: enter name + the same code -> "Join room". The room is found automatically.
3. Chat, and use "Send file..." - received files go to ~/LanChatDownloads.
If auto-discovery fails (some hotspots / Bluetooth PAN), type the host's IP (shown at the top of the host's window) in "Host IP".
Allow Java through the firewall: TCP 5050 and UDP 45454.
"# AKChatBox_Java" 
