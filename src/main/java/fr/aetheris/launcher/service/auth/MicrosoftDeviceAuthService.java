package fr.aetheris.launcher.service.auth;

import fr.aetheris.launcher.model.auth.MicrosoftLoginResult;

import java.awt.Desktop;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MicrosoftDeviceAuthService {
    // Create your Azure App Registration and replace this value.
    private static final String CLIENT_ID = "REPLACE_WITH_YOUR_AZURE_CLIENT_ID";
    private static final String DEVICE_CODE_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String TOKEN_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String SCOPE = "XboxLive.signin offline_access User.Read";

    private static final Pattern DEVICE_CODE_PATTERN = Pattern.compile("\"device_code\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern USER_CODE_PATTERN = Pattern.compile("\"user_code\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern VERIFY_URI_PATTERN = Pattern.compile("\"verification_uri\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern VERIFY_URI_COMPLETE_PATTERN = Pattern.compile("\"verification_uri_complete\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern INTERVAL_PATTERN = Pattern.compile("\"interval\"\\s*:\\s*(\\d+)");
    private static final Pattern ACCESS_TOKEN_PATTERN = Pattern.compile("\"access_token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern REFRESH_TOKEN_PATTERN = Pattern.compile("\"refresh_token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ERROR_PATTERN = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern DISPLAY_NAME_PATTERN = Pattern.compile("\"displayName\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern USER_PRINCIPAL_PATTERN = Pattern.compile("\"userPrincipalName\"\\s*:\\s*\"([^\"]+)\"");

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .build();

    public DeviceCodeStart startDeviceCode() {
        if (CLIENT_ID.startsWith("REPLACE_")) {
            return new DeviceCodeStart(false, "", "", "", "", 0, "MISSING_AZURE_CLIENT_ID");
        }
        try {
            String body = "client_id=" + url(CLIENT_ID) + "&scope=" + url(SCOPE);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(DEVICE_CODE_URL))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return new DeviceCodeStart(false, "", "", "", "", 0, "DEVICE_CODE_FAILED");
            }
            String json = response.body();
            String deviceCode = extract(DEVICE_CODE_PATTERN, json, "");
            String userCode = extract(USER_CODE_PATTERN, json, "");
            String verifyUri = extract(VERIFY_URI_PATTERN, json, "");
            String verifyUriComplete = extract(VERIFY_URI_COMPLETE_PATTERN, json, verifyUri);
            int interval = parseInt(extract(INTERVAL_PATTERN, json, "5"), 5);
            if (deviceCode.isBlank() || userCode.isBlank() || verifyUri.isBlank()) {
                return new DeviceCodeStart(false, "", "", "", "", 0, "DEVICE_CODE_INVALID_RESPONSE");
            }
            return new DeviceCodeStart(true, deviceCode, userCode, verifyUri, verifyUriComplete, interval, "");
        } catch (Exception e) {
            return new DeviceCodeStart(false, "", "", "", "", 0, "DEVICE_CODE_EXCEPTION");
        }
    }

    public MicrosoftLoginResult pollForLogin(DeviceCodeStart start) {
        if (!start.ok()) {
            return new MicrosoftLoginResult(false, "", "", "", start.error());
        }
        for (int i = 0; i < 120; i++) {
            try {
                String body =
                        "grant_type=urn:ietf:params:oauth:grant-type:device_code"
                                + "&client_id=" + url(CLIENT_ID)
                                + "&device_code=" + url(start.deviceCode());
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(TOKEN_URL))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                String json = response.body();
                if (response.statusCode() == 200) {
                    String accessToken = extract(ACCESS_TOKEN_PATTERN, json, "");
                    String refreshToken = extract(REFRESH_TOKEN_PATTERN, json, "");
                    if (accessToken.isBlank()) {
                        return new MicrosoftLoginResult(false, "", "", "", "MS_TOKEN_MISSING");
                    }
                    String username = fetchDisplayName(accessToken);
                    if (username.isBlank()) {
                        username = "MicrosoftUser";
                    }
                    return new MicrosoftLoginResult(true, username, accessToken, refreshToken, "");
                }
                String error = extract(ERROR_PATTERN, json, "UNKNOWN_MS_ERROR");
                if ("authorization_pending".equals(error)) {
                    Thread.sleep(Math.max(1, start.intervalSeconds()) * 1000L);
                    continue;
                }
                if ("slow_down".equals(error)) {
                    Thread.sleep((Math.max(1, start.intervalSeconds()) + 2L) * 1000L);
                    continue;
                }
                return new MicrosoftLoginResult(false, "", "", "", error);
            } catch (Exception e) {
                return new MicrosoftLoginResult(false, "", "", "", "MS_POLL_EXCEPTION");
            }
        }
        return new MicrosoftLoginResult(false, "", "", "", "MS_TIMEOUT");
    }

    public void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(new URI(url));
            }
        } catch (Exception ignored) {
        }
    }

    private String fetchDisplayName(String accessToken) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://graph.microsoft.com/v1.0/me"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Bearer " + accessToken)
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return "";
            }
            String json = response.body();
            String display = extract(DISPLAY_NAME_PATTERN, json, "");
            if (!display.isBlank()) {
                return display;
            }
            return extract(USER_PRINCIPAL_PATTERN, json, "");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String url(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String extract(Pattern pattern, String text, String fallback) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public record DeviceCodeStart(
            boolean ok,
            String deviceCode,
            String userCode,
            String verificationUri,
            String verificationUriComplete,
            int intervalSeconds,
            String error
    ) {
    }
}
