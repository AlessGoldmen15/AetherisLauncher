package fr.aetheris.launcher.service.auth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AuthApiServer {
    private static final Pattern USER_PATTERN = Pattern.compile("\"username\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern PASS_PATTERN = Pattern.compile("\"password\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern REFRESH_PATTERN = Pattern.compile("\"refreshToken\"\\s*:\\s*\"([^\"]*)\"");

    private static final long ACCESS_TOKEN_SECONDS = 15 * 60;
    private static final long REFRESH_TOKEN_SECONDS = 7L * 24L * 60L * 60L;
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long ATTEMPT_WINDOW_SECONDS = 10 * 60;
    private static final long LOCK_SECONDS = 15 * 60;

    private final AuthUserStore userStore;
    private final Map<String, SessionData> accessSessions = new ConcurrentHashMap<>();
    private final Map<String, SessionData> refreshSessions = new ConcurrentHashMap<>();
    private final Map<String, AttemptState> attempts = new ConcurrentHashMap<>();
    private HttpServer server;
    private final int port;

    public AuthApiServer(AuthUserStore userStore, int port) {
        this.userStore = userStore;
        this.port = port;
    }

    public void start() {
        if (server != null) {
            return;
        }
        userStore.ensureSeedUser();
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/auth/login", new LoginHandler());
            server.createContext("/auth/register", new RegisterHandler());
            server.createContext("/auth/refresh", new RefreshHandler());
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.start();
        } catch (IOException e) {
            throw new RuntimeException("Unable to start auth API", e);
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        accessSessions.clear();
        refreshSessions.clear();
        attempts.clear();
    }

    private final class LoginHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                writeJson(exchange, 405, "{\"ok\":false,\"error\":\"METHOD_NOT_ALLOWED\"}");
                return;
            }
            String body = readBody(exchange);
            String username = extract(USER_PATTERN, body);
            String password = extract(PASS_PATTERN, body);

            String key = keyFor(exchange, username);
            String lockError = checkLocked(key);
            if (lockError != null) {
                writeJson(exchange, 429, lockError);
                return;
            }

            if (!userStore.validateCredentials(username, password)) {
                registerFailure(key);
                writeJson(exchange, 401, "{\"ok\":false,\"error\":\"INVALID_CREDENTIALS\"}");
                return;
            }

            clearFailures(key);
            writeJson(exchange, 200, buildSessionResponse(username));
        }
    }

    private final class RegisterHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                writeJson(exchange, 405, "{\"ok\":false,\"error\":\"METHOD_NOT_ALLOWED\"}");
                return;
            }
            String body = readBody(exchange);
            String username = extract(USER_PATTERN, body);
            String password = extract(PASS_PATTERN, body);

            if (!userStore.isValidUsername(username)) {
                writeJson(exchange, 400, "{\"ok\":false,\"error\":\"INVALID_USERNAME\"}");
                return;
            }
            if (!userStore.isValidPassword(password)) {
                writeJson(exchange, 400, "{\"ok\":false,\"error\":\"INVALID_PASSWORD\"}");
                return;
            }
            if (userStore.userExists(username)) {
                writeJson(exchange, 409, "{\"ok\":false,\"error\":\"USER_EXISTS\"}");
                return;
            }
            boolean created = userStore.registerUser(username, password);
            if (!created) {
                writeJson(exchange, 500, "{\"ok\":false,\"error\":\"REGISTER_FAILED\"}");
                return;
            }
            writeJson(exchange, 200, buildSessionResponse(username));
        }
    }

    private final class RefreshHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                writeJson(exchange, 405, "{\"ok\":false,\"error\":\"METHOD_NOT_ALLOWED\"}");
                return;
            }
            String body = readBody(exchange);
            String refreshToken = extract(REFRESH_PATTERN, body);
            if (refreshToken.isBlank()) {
                writeJson(exchange, 401, "{\"ok\":false,\"error\":\"INVALID_REFRESH\"}");
                return;
            }

            cleanupExpiredSessions();
            SessionData session = refreshSessions.get(refreshToken);
            if (session == null || session.expiresAt().isBefore(Instant.now())) {
                writeJson(exchange, 401, "{\"ok\":false,\"error\":\"INVALID_REFRESH\"}");
                return;
            }

            refreshSessions.remove(refreshToken);
            writeJson(exchange, 200, buildSessionResponse(session.username()));
        }
    }

    private String buildSessionResponse(String username) {
        cleanupExpiredSessions();
        String accessToken = UUID.randomUUID().toString();
        String refreshToken = UUID.randomUUID().toString();
        accessSessions.put(accessToken, new SessionData(username, Instant.now().plusSeconds(ACCESS_TOKEN_SECONDS)));
        refreshSessions.put(refreshToken, new SessionData(username, Instant.now().plusSeconds(REFRESH_TOKEN_SECONDS)));
        return "{"
                + "\"ok\":true,"
                + "\"username\":\"" + escape(username) + "\","
                + "\"token\":\"" + accessToken + "\","
                + "\"refreshToken\":\"" + refreshToken + "\","
                + "\"expiresInSeconds\":" + ACCESS_TOKEN_SECONDS
                + "}";
    }

    private void cleanupExpiredSessions() {
        Instant now = Instant.now();
        accessSessions.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        refreshSessions.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        attempts.entrySet().removeIf(e -> e.getValue().canDiscard(now));
    }

    private String keyFor(HttpExchange exchange, String username) {
        String ip = exchange.getRemoteAddress() == null ? "unknown" : exchange.getRemoteAddress().getAddress().getHostAddress();
        String user = username == null || username.isBlank() ? "<none>" : username;
        return ip + "|" + user;
    }

    private String checkLocked(String key) {
        AttemptState state = attempts.get(key);
        if (state == null) {
            return null;
        }
        Instant now = Instant.now();
        if (state.lockedUntil != null && state.lockedUntil.isAfter(now)) {
            return "{\"ok\":false,\"error\":\"RATE_LIMITED\"}";
        }
        return null;
    }

    private void registerFailure(String key) {
        Instant now = Instant.now();
        attempts.compute(key, (k, existing) -> {
            AttemptState state = existing == null ? new AttemptState() : existing;
            if (state.windowStart == null || state.windowStart.plusSeconds(ATTEMPT_WINDOW_SECONDS).isBefore(now)) {
                state.windowStart = now;
                state.fails = 0;
                state.lockedUntil = null;
            }
            state.fails++;
            if (state.fails >= MAX_FAILED_ATTEMPTS) {
                state.lockedUntil = now.plusSeconds(LOCK_SECONDS);
            }
            return state;
        });
    }

    private void clearFailures(String key) {
        attempts.remove(key);
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String extract(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void writeJson(HttpExchange exchange, int statusCode, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private record SessionData(String username, Instant expiresAt) {
    }

    private static final class AttemptState {
        private Instant windowStart;
        private Instant lockedUntil;
        private int fails;

        private boolean canDiscard(Instant now) {
            boolean notLocked = lockedUntil == null || lockedUntil.isBefore(now);
            boolean windowExpired = windowStart == null || windowStart.plusSeconds(ATTEMPT_WINDOW_SECONDS).isBefore(now);
            return notLocked && windowExpired;
        }
    }
}
