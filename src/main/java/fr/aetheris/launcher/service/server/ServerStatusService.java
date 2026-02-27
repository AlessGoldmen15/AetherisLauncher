package fr.aetheris.launcher.service.server;

import java.net.InetSocketAddress;
import java.net.Socket;

public class ServerStatusService {
    public boolean isOnline(String host, int port, int timeoutMs) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
