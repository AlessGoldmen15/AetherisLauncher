package fr.aetheris.launcher.model;

public record ServerEntry(
        String id,
        String name,
        String host,
        int port,
        ServerType type
) {
    @Override
    public String toString() {
        return name + " (" + host + ":" + port + ")";
    }
}
