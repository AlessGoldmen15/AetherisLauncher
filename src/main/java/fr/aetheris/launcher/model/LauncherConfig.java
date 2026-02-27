package fr.aetheris.launcher.model;

import java.util.List;
import java.nio.file.Path;

public record LauncherConfig(
        String username,
        String selectedServerId,
        List<ServerEntry> servers,
        int minRamMb,
        int maxRamMb,
        String jvmArgs,
        String javaPath,
        String gameFolderPath,
        String skinPath,
        int windowWidth,
        int windowHeight,
        boolean fullScreen
) {
    public static LauncherConfig defaults() {
        ServerEntry local = new ServerEntry("local", "Local Paper", "127.0.0.1", 25565, ServerType.BUNGEECORD);
        String defaultGameFolder = Path.of(System.getProperty("user.dir"), "GameFolder").toString();
        return new LauncherConfig(
                "Player",
                local.id(),
                List.of(local),
                2048,
                4096,
                "-XX:+UseG1GC",
                "",
                defaultGameFolder,
                "",
                1366,
                768,
                false
        );
    }

    public ServerEntry selectedServer() {
        for (ServerEntry server : servers) {
            if (server.id().equals(selectedServerId)) {
                return server;
            }
        }
        return servers.isEmpty() ? null : servers.get(0);
    }

    public LauncherConfig withUsername(String newUsername) {
        return new LauncherConfig(
                newUsername,
                selectedServerId,
                servers,
                minRamMb,
                maxRamMb,
                jvmArgs,
                javaPath,
                gameFolderPath,
                skinPath,
                windowWidth,
                windowHeight,
                fullScreen
        );
    }

    public LauncherConfig withServers(String selectedId, List<ServerEntry> updatedServers) {
        return new LauncherConfig(
                username,
                selectedId,
                updatedServers,
                minRamMb,
                maxRamMb,
                jvmArgs,
                javaPath,
                gameFolderPath,
                skinPath,
                windowWidth,
                windowHeight,
                fullScreen
        );
    }
}
