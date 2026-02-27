package fr.aetheris.launcher.util;

public final class Ints {
    private Ints() {
    }

    public static int parseOrDefault(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
