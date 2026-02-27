package fr.aetheris.launcher.model.auth;

public record MicrosoftLoginResult(
        boolean ok,
        String username,
        String accessToken,
        String refreshToken,
        String error
) {
}
