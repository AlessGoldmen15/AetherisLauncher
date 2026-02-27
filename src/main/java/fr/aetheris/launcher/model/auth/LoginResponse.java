package fr.aetheris.launcher.model.auth;

public record LoginResponse(
        boolean ok,
        String token,
        String refreshToken,
        String username,
        String error,
        long expiresInSeconds
) {
}
