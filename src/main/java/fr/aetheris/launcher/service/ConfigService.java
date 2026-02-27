package fr.aetheris.launcher.service;

import fr.aetheris.launcher.model.LauncherConfig;
import fr.aetheris.launcher.model.ServerEntry;
import fr.aetheris.launcher.model.ServerType;
import fr.aetheris.launcher.util.Ints;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public class ConfigService {
    private final Path configPath;

    public ConfigService(Path configPath) {
        this.configPath = configPath;
    }

    public LauncherConfig load() {
        if (!Files.exists(configPath)) {
            return LauncherConfig.defaults();
        }

        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(configPath)) {
            properties.load(in);
        } catch (IOException e) {
            return LauncherConfig.defaults();
        }

        String username = properties.getProperty("username", "Player");
        String selectedServerId = properties.getProperty("server.selected", "local");
        int minRam = Ints.parseOrDefault(properties.getProperty("settings.ram.minMb", "2048"), 2048);
        int maxRam = Ints.parseOrDefault(properties.getProperty("settings.ram.maxMb", "4096"), 4096);
        String jvmArgs = properties.getProperty("settings.jvm.args", "-XX:+UseG1GC");
        String javaPath = properties.getProperty("settings.java.path", "");
        String gameFolderPath = properties.getProperty("settings.game.folder", "");
        String skinPath = properties.getProperty("settings.skin.path", "");
        int windowWidth = Ints.parseOrDefault(properties.getProperty("settings.window.width", "1366"), 1366);
        int windowHeight = Ints.parseOrDefault(properties.getProperty("settings.window.height", "768"), 768);
        boolean fullScreen = Boolean.parseBoolean(properties.getProperty("settings.window.fullScreen", "false"));
        int count = Ints.parseOrDefault(properties.getProperty("servers.count", "0"), 0);

        List<ServerEntry> servers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String prefix = "servers." + i + ".";
            String id = properties.getProperty(prefix + "id");
            String name = properties.getProperty(prefix + "name");
            String host = properties.getProperty(prefix + "host");
            int port = Ints.parseOrDefault(properties.getProperty(prefix + "port", "25565"), 25565);
            String typeRaw = properties.getProperty(prefix + "type", ServerType.DIRECT.name());
            if (id == null || name == null || host == null) {
                continue;
            }
            ServerType type = parseType(typeRaw);
            servers.add(new ServerEntry(id, name, host, port, type));
        }

        if (servers.isEmpty()) {
            return LauncherConfig.defaults();
        }
        return new LauncherConfig(
                username,
                selectedServerId,
                List.copyOf(servers),
                clamp(minRam, 512, 32768),
                clamp(maxRam, 512, 32768),
                jvmArgs,
                javaPath,
                gameFolderPath,
                skinPath,
                clamp(windowWidth, 900, 3840),
                clamp(windowHeight, 600, 2160),
                fullScreen
        );
    }

    public void save(LauncherConfig config) {
        Properties properties = new Properties();
        properties.setProperty("username", config.username());
        properties.setProperty("server.selected", config.selectedServerId());
        properties.setProperty("settings.ram.minMb", String.valueOf(config.minRamMb()));
        properties.setProperty("settings.ram.maxMb", String.valueOf(config.maxRamMb()));
        properties.setProperty("settings.jvm.args", config.jvmArgs());
        properties.setProperty("settings.java.path", config.javaPath());
        properties.setProperty("settings.game.folder", config.gameFolderPath());
        properties.setProperty("settings.skin.path", config.skinPath());
        properties.setProperty("settings.window.width", String.valueOf(config.windowWidth()));
        properties.setProperty("settings.window.height", String.valueOf(config.windowHeight()));
        properties.setProperty("settings.window.fullScreen", String.valueOf(config.fullScreen()));
        properties.setProperty("servers.count", String.valueOf(config.servers().size()));
        for (int i = 0; i < config.servers().size(); i++) {
            ServerEntry entry = config.servers().get(i);
            String prefix = "servers." + i + ".";
            properties.setProperty(prefix + "id", entry.id());
            properties.setProperty(prefix + "name", entry.name());
            properties.setProperty(prefix + "host", entry.host());
            properties.setProperty(prefix + "port", String.valueOf(entry.port()));
            properties.setProperty(prefix + "type", entry.type().name());
        }

        try {
            Path parent = configPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(configPath)) {
                properties.store(out, "Aetheris Launcher Config");
            }
        } catch (IOException e) {
            throw new RuntimeException("Impossible de sauvegarder la configuration", e);
        }
    }

    private static ServerType parseType(String value) {
        try {
            return ServerType.valueOf(value.toUpperCase());
        } catch (Exception ignored) {
            return ServerType.DIRECT;
        }
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }
}
