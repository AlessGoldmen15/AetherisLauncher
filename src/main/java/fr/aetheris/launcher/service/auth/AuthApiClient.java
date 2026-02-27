package fr.aetheris.launcher.service.auth;

import fr.aetheris.launcher.model.auth.LoginResponse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AuthApiClient {
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern REFRESH_PATTERN = Pattern.compile("\"refreshToken\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern USER_PATTERN = Pattern.compile("\"username\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern EXPIRES_PATTERN = Pattern.compile("\"expiresInSeconds\"\\s*:\\s*(\\d+)");
    private static final Pattern ERROR_PATTERN = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]*)\"");

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private final String baseUrl;

    public AuthApiClient(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public LoginResponse login(String username, String password) {
        String payload = "{\"username\":\"" + escape(username) + "\",\"password\":\"" + escape(password) + "\"}";
        return postAuth("/auth/login", payload, username);
    }

    public LoginResponse register(String username, String password) {
        String payload = "{\"username\":\"" + escape(username) + "\",\"password\":\"" + escape(password) + "\"}";
        return postAuth("/auth/register", payload, username);
    }

    public LoginResponse refresh(String refreshToken) {
        String payload = "{\"refreshToken\":\"" + escape(refreshToken) + "\"}";
        return postAuth("/auth/refresh", payload, "");
    }

    private LoginResponse postAuth(String path, String payload, String fallbackUser) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String body = response.body();
            if (response.statusCode() != 200) {
                return new LoginResponse(false, "", "", "", extract(ERROR_PATTERN, body, "AUTH_FAILED"), 0);
            }
            String token = extract(TOKEN_PATTERN, body, "");
            String refreshToken = extract(REFRESH_PATTERN, body, "");
            String user = extract(USER_PATTERN, body, fallbackUser);
            long expires = parseLong(extract(EXPIRES_PATTERN, body, "0"), 0);
            if (token.isBlank()) {
                return new LoginResponse(false, "", "", "", "INVALID_RESPONSE", 0);
            }
            return new LoginResponse(true, token, refreshToken, user, "", expires);
        } catch (Exception e) {
            return new LoginResponse(false, "", "", "", "API_UNREACHABLE", 0);
        }
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String extract(Pattern pattern, String text, String fallback) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
