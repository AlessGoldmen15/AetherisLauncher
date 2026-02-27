package fr.aetheris.launcher.service.auth;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class AuthUserStore {
    private final Path usersPath;
    private final PasswordHasher hasher;

    public AuthUserStore(Path usersPath, PasswordHasher hasher) {
        this.usersPath = usersPath;
        this.hasher = hasher;
    }

    public void ensureSeedUser() {
        Properties properties = load();
        if (!properties.containsKey("admin")) {
            properties.setProperty("admin", hasher.hashPassword("admin123"));
            save(properties);
        }
    }

    public boolean validateCredentials(String username, String password) {
        if (username == null || password == null || username.isBlank() || password.isBlank()) {
            return false;
        }
        Properties properties = load();
        String hash = properties.getProperty(username);
        if (hash == null) {
            return false;
        }
        return hasher.verifyPassword(password, hash);
    }

    public boolean userExists(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        Properties properties = load();
        return properties.containsKey(username);
    }

    public boolean registerUser(String username, String password) {
        if (!isValidUsername(username) || !isValidPassword(password)) {
            return false;
        }
        Properties properties = load();
        if (properties.containsKey(username)) {
            return false;
        }
        properties.setProperty(username, hasher.hashPassword(password));
        save(properties);
        return true;
    }

    public boolean isValidUsername(String username) {
        return username != null && username.matches("[a-zA-Z0-9_]{3,20}");
    }

    public boolean isValidPassword(String password) {
        return password != null && password.length() >= 6 && password.length() <= 64;
    }

    private Properties load() {
        Properties properties = new Properties();
        if (!Files.exists(usersPath)) {
            return properties;
        }
        try (InputStream in = Files.newInputStream(usersPath)) {
            properties.load(in);
        } catch (IOException ignored) {
        }
        return properties;
    }

    private void save(Properties properties) {
        try {
            Path parent = usersPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(usersPath)) {
                properties.store(out, "Aetheris Auth Users");
            }
        } catch (IOException e) {
            throw new RuntimeException("Unable to save users", e);
        }
    }
}
