package fr.aetheris.launcher.config;

import java.nio.file.Path;

public class LauncherPaths {
    private final Path dataDir;

    public LauncherPaths() {
        this.dataDir = Path.of(System.getProperty("user.home"), ".aetheris-launcher");
    }

    public Path configPath() {
        return dataDir.resolve("launcher.properties");
    }

    public Path authUsersPath() {
        return dataDir.resolve("auth-users.properties");
    }
}
