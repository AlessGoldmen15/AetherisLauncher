package fr.aetheris.launcher.service.launch;

import java.awt.Desktop;
import java.net.URI;

public class MinecraftLaunchService {
    public boolean launchWithDirectConnect(String host, int port) {
        try {
            if (!Desktop.isDesktopSupported()) {
                return false;
            }
            Desktop.getDesktop().browse(new URI("minecraft://connect/" + host + ":" + port));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
