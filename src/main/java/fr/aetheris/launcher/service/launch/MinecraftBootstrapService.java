package fr.aetheris.launcher.service.launch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MinecraftBootstrapService {
    private static final int MIN_SUPPORTED_MINOR = 18;
    private static final String MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String RESOURCES_BASE = "https://resources.download.minecraft.net";
    private static final String LAUNCHER_NAME = "AetherisLauncher";
    private static final String LAUNCHER_VERSION = "1.0.0";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    public LaunchPlan prepareLaunch(LaunchRequest request) {
        return prepareLaunch(request, ProgressListener.noop());
    }

    public LaunchPlan prepareLaunch(LaunchRequest request, ProgressListener progressListener) {
        try {
            reportProgress(progressListener, 0.0, "Initialisation");
            Path gameDir = request.gameDir().toAbsolutePath();
            Path versionsDir = gameDir.resolve("versions");
            Path librariesDir = gameDir.resolve("libraries");
            Path assetsDir = gameDir.resolve("assets");
            Files.createDirectories(versionsDir);
            Files.createDirectories(librariesDir);
            Files.createDirectories(assetsDir.resolve("indexes"));
            Files.createDirectories(assetsDir.resolve("objects"));
            reportProgress(progressListener, 0.05, "Recuperation du manifest");

            JsonNode manifest = fetchJson(URI.create(MANIFEST_URL));
            String versionId = resolveVersionId(manifest, request.versionSelector());
            String versionUrl = resolveVersionUrl(manifest, versionId);
            reportProgress(progressListener, 0.12, "Chargement de la version " + versionId);

            JsonNode versionJson = fetchJson(URI.create(versionUrl));
            Path versionDir = versionsDir.resolve(versionId);
            Files.createDirectories(versionDir);
            Path versionJsonPath = versionDir.resolve(versionId + ".json");
            Files.writeString(versionJsonPath, versionJson.toPrettyString(), StandardCharsets.UTF_8);

            String clientUrl = versionJson.path("downloads").path("client").path("url").asText("");
            if (clientUrl.isBlank()) {
                throw new IllegalStateException("client download url missing");
            }
            reportProgress(progressListener, 0.18, "Telechargement du client Minecraft");
            Path clientJar = versionDir.resolve(versionId + ".jar");
            downloadTo(URI.create(clientUrl), clientJar);

            List<Path> classpathJars = new ArrayList<>();
            classpathJars.add(clientJar);

            Path nativesDir = versionDir.resolve("natives");
            Files.createDirectories(nativesDir);
            downloadLibraries(versionJson.path("libraries"), librariesDir, nativesDir, classpathJars, progressListener, 0.25, 0.72);
            String assetIndexId = downloadAssets(versionJson.path("assetIndex"), assetsDir, progressListener, 0.72, 0.95);

            reportProgress(progressListener, 0.97, "Preparation du lancement");
            Map<String, String> vars = buildVars(request, gameDir, librariesDir, assetsDir, assetIndexId, versionId, classpathJars, nativesDir);
            List<String> command = buildCommand(versionJson, vars, request.serverHost(), request.serverPort());
            reportProgress(progressListener, 1.0, "Pret");

            return new LaunchPlan(command);
        } catch (Exception e) {
            throw new RuntimeException("Minecraft bootstrap failed: " + e.getMessage(), e);
        }
    }

    private void downloadLibraries(
            JsonNode libs,
            Path librariesDir,
            Path nativesDir,
            List<Path> classpathJars,
            ProgressListener progressListener,
            double startProgress,
            double endProgress
    ) throws IOException, InterruptedException {
        if (!libs.isArray()) {
            reportProgress(progressListener, endProgress, "Libraries");
            return;
        }
        int total = 0;
        for (JsonNode lib : libs) {
            if (!isLibraryAllowed(lib)) {
                continue;
            }
            JsonNode artifact = lib.path("downloads").path("artifact");
            if (artifact.has("path") && artifact.has("url")) {
                total++;
            }
            String nativesKey = nativesClassifierForCurrentOs(lib);
            if (!nativesKey.isBlank()) {
                JsonNode classifierNode = lib.path("downloads").path("classifiers").path(nativesKey);
                if (classifierNode.has("path") && classifierNode.has("url")) {
                    total++;
                }
            }
        }
        int done = 0;
        reportProgress(progressListener, startProgress, "Telechargement des libraries");
        for (JsonNode lib : libs) {
            if (!isLibraryAllowed(lib)) {
                continue;
            }
            JsonNode artifact = lib.path("downloads").path("artifact");
            if (artifact.has("path") && artifact.has("url")) {
                Path target = librariesDir.resolve(artifact.path("path").asText());
                downloadTo(URI.create(artifact.path("url").asText()), target);
                classpathJars.add(target);
                done++;
                reportProgress(progressListener, scaledProgress(startProgress, endProgress, done, total), "Libraries " + done + "/" + total);
            }

            String nativesKey = nativesClassifierForCurrentOs(lib);
            if (!nativesKey.isBlank()) {
                JsonNode classifierNode = lib.path("downloads").path("classifiers").path(nativesKey);
                if (classifierNode.has("path") && classifierNode.has("url")) {
                    Path nativeJar = librariesDir.resolve(classifierNode.path("path").asText());
                    downloadTo(URI.create(classifierNode.path("url").asText()), nativeJar);
                    extractNatives(nativeJar, nativesDir);
                    done++;
                    reportProgress(progressListener, scaledProgress(startProgress, endProgress, done, total), "Libraries " + done + "/" + total);
                }
            }
        }
        reportProgress(progressListener, endProgress, "Libraries terminees");
    }

    private String downloadAssets(
            JsonNode assetIndex,
            Path assetsDir,
            ProgressListener progressListener,
            double startProgress,
            double endProgress
    ) throws IOException, InterruptedException {
        String id = assetIndex.path("id").asText("");
        String url = assetIndex.path("url").asText("");
        if (id.isBlank() || url.isBlank()) {
            throw new IllegalStateException("asset index missing");
        }
        reportProgress(progressListener, startProgress, "Telechargement de l'index assets");
        Path indexPath = assetsDir.resolve("indexes").resolve(id + ".json");
        downloadTo(URI.create(url), indexPath);
        JsonNode indexJson = mapper.readTree(Files.readString(indexPath));
        JsonNode objects = indexJson.path("objects");
        if (!objects.isObject()) {
            reportProgress(progressListener, endProgress, "Assets");
            return id;
        }
        int total = Math.max(1, objects.size());
        int done = 0;
        Iterator<String> names = objects.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            JsonNode entry = objects.path(name);
            String hash = entry.path("hash").asText("");
            if (hash.length() < 2) {
                done++;
                reportProgress(progressListener, scaledProgress(startProgress, endProgress, done, total), "Assets " + done + "/" + total);
                continue;
            }
            String prefix = hash.substring(0, 2);
            URI objUrl = URI.create(RESOURCES_BASE + "/" + prefix + "/" + hash);
            Path objPath = assetsDir.resolve("objects").resolve(prefix).resolve(hash);
            downloadTo(objUrl, objPath);
            done++;
            reportProgress(progressListener, scaledProgress(startProgress, endProgress, done, total), "Assets " + done + "/" + total);
        }
        reportProgress(progressListener, endProgress, "Assets termines");
        return id;
    }

    private List<String> buildCommand(JsonNode versionJson, Map<String, String> vars, String serverHost, int serverPort) {
        List<String> cmd = new ArrayList<>();
        Map<String, Boolean> features = launchFeatures();
        cmd.add(resolveJavaCommand(vars.get("java_path")));

        JsonNode jvmArgs = versionJson.path("arguments").path("jvm");
        if (jvmArgs.isArray()) {
            for (String arg : collectArgs(jvmArgs, features)) {
                cmd.add(replaceVars(arg, vars));
            }
        } else {
            cmd.add("-Djava.library.path=" + vars.get("natives_directory"));
            cmd.add("-cp");
            cmd.add(vars.get("classpath"));
        }

        cmd.add(versionJson.path("mainClass").asText("net.minecraft.client.main.Main"));

        JsonNode gameArgs = versionJson.path("arguments").path("game");
        if (gameArgs.isArray()) {
            for (String arg : collectArgs(gameArgs, features)) {
                cmd.add(replaceVars(arg, vars));
            }
        } else {
            String legacy = versionJson.path("minecraftArguments").asText("");
            if (!legacy.isBlank()) {
                for (String token : legacy.split(" ")) {
                    if (!token.isBlank()) {
                        cmd.add(replaceVars(token, vars));
                    }
                }
            }
        }

        cmd.add("--server");
        cmd.add(serverHost);
        cmd.add("--port");
        cmd.add(String.valueOf(serverPort));
        return cmd;
    }

    private Map<String, Boolean> launchFeatures() {
        Map<String, Boolean> features = new HashMap<>();
        features.put("is_demo_user", false);
        features.put("has_custom_resolution", false);
        features.put("has_quick_plays_support", false);
        features.put("is_quick_play_singleplayer", false);
        features.put("is_quick_play_multiplayer", false);
        features.put("is_quick_play_realms", false);
        return features;
    }

    private List<String> collectArgs(JsonNode argsNode, Map<String, Boolean> features) {
        List<String> out = new ArrayList<>();
        for (JsonNode node : argsNode) {
            if (node.isTextual()) {
                out.add(node.asText());
                continue;
            }
            if (!node.isObject()) {
                continue;
            }
            if (!isRulesAllowed(node.path("rules"), features)) {
                continue;
            }
            JsonNode valueNode = node.path("value");
            if (valueNode.isTextual()) {
                out.add(valueNode.asText());
            } else if (valueNode.isArray()) {
                for (JsonNode v : valueNode) {
                    if (v.isTextual()) {
                        out.add(v.asText());
                    }
                }
            }
        }
        return out;
    }

    private Map<String, String> buildVars(
            LaunchRequest req,
            Path gameDir,
            Path librariesDir,
            Path assetsDir,
            String assetIndex,
            String versionId,
            List<Path> classpathJars,
            Path nativesDir
    ) {
        Map<String, String> vars = new HashMap<>();
        String username = req.username().isBlank() ? "Player" : req.username();
        String uuid = UUID.nameUUIDFromBytes(username.getBytes(StandardCharsets.UTF_8)).toString();

        String classpath = classpathJars.stream()
                .map(Path::toString)
                .reduce((a, b) -> a + System.getProperty("path.separator") + b)
                .orElse("");

        vars.put("java_path", req.javaPath());
        vars.put("natives_directory", nativesDir.toString());
        vars.put("launcher_name", LAUNCHER_NAME);
        vars.put("launcher_version", LAUNCHER_VERSION);
        vars.put("classpath", classpath);
        vars.put("library_directory", librariesDir.toString());
        vars.put("classpath_separator", System.getProperty("path.separator"));
        vars.put("version_name", versionId);
        vars.put("auth_player_name", username);
        vars.put("game_directory", gameDir.toString());
        vars.put("assets_root", assetsDir.toString());
        vars.put("assets_index_name", assetIndex);
        vars.put("auth_uuid", uuid);
        vars.put("auth_access_token", req.accessToken().isBlank() ? "0" : req.accessToken());
        vars.put("user_type", req.accessToken().isBlank() ? "legacy" : "msa");
        vars.put("version_type", "release");
        vars.put("clientid", "");
        vars.put("auth_xuid", "0");
        vars.put("user_properties", "{}");
        return vars;
    }

    private String replaceVars(String arg, Map<String, String> vars) {
        String out = arg;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("${" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    private void reportProgress(ProgressListener listener, double progress, String message) {
        if (listener == null) {
            return;
        }
        double safe = Math.max(0.0, Math.min(1.0, progress));
        listener.onProgress(safe, message == null ? "" : message);
    }

    private double scaledProgress(double start, double end, int done, int total) {
        if (total <= 0) {
            return end;
        }
        double ratio = Math.max(0.0, Math.min(1.0, (double) done / (double) total));
        return start + ((end - start) * ratio);
    }

    private JsonNode fetchJson(URI uri) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(25))
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode() + " for " + uri);
        }
        return mapper.readTree(response.body());
    }

    private void downloadTo(URI uri, Path target) throws IOException, InterruptedException {
        if (Files.exists(target) && Files.size(target) > 0) {
            return;
        }
        Files.createDirectories(target.getParent());
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode() + " for " + uri);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (InputStream in = response.body()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private void extractNatives(Path nativeJar, Path nativesDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(nativeJar))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (name.startsWith("META-INF/") || !isNativeFile(name)) {
                    continue;
                }
                Path out = nativesDir.resolve(Path.of(name).getFileName().toString());
                Files.createDirectories(out.getParent());
                Files.copy(zis, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private boolean isNativeFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".dll") || lower.endsWith(".so") || lower.endsWith(".dylib");
    }

    private String resolveVersionId(JsonNode manifest, String selector) {
        if (selector == null || selector.isBlank() || "latest-release".equalsIgnoreCase(selector)) {
            String version = resolveLatestReleaseAtLeast(manifest, MIN_SUPPORTED_MINOR);
            if (version.isBlank()) {
                throw new IllegalStateException("No release version found for 1." + MIN_SUPPORTED_MINOR + "+");
            }
            return version;
        }
        if ("latest-snapshot".equalsIgnoreCase(selector)) {
            return manifest.path("latest").path("snapshot").asText("");
        }
        if (!isAtLeastSupportedVersion(selector)) {
            throw new IllegalArgumentException("Unsupported Minecraft version: " + selector + " (minimum 1." + MIN_SUPPORTED_MINOR + "+)");
        }
        return selector;
    }

    private String resolveLatestReleaseAtLeast(JsonNode manifest, int minMinor) {
        JsonNode versions = manifest.path("versions");
        if (!versions.isArray()) {
            return "";
        }
        for (JsonNode node : versions) {
            if (!"release".equalsIgnoreCase(node.path("type").asText(""))) {
                continue;
            }
            String id = node.path("id").asText("");
            if (isAtLeastSupportedVersion(id, minMinor)) {
                return id;
            }
        }
        return "";
    }

    private boolean isAtLeastSupportedVersion(String versionId) {
        return isAtLeastSupportedVersion(versionId, MIN_SUPPORTED_MINOR);
    }

    private boolean isAtLeastSupportedVersion(String versionId, int minMinor) {
        int minor = parseMinor(versionId);
        return minor >= minMinor;
    }

    private int parseMinor(String versionId) {
        if (versionId == null) {
            return -1;
        }
        String value = versionId.trim();
        if (!value.startsWith("1.")) {
            return -1;
        }
        int index = 2;
        StringBuilder digits = new StringBuilder();
        while (index < value.length() && Character.isDigit(value.charAt(index))) {
            digits.append(value.charAt(index));
            index++;
        }
        if (digits.isEmpty()) {
            return -1;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private String resolveVersionUrl(JsonNode manifest, String versionId) {
        JsonNode versions = manifest.path("versions");
        for (JsonNode node : versions) {
            if (versionId.equals(node.path("id").asText())) {
                return node.path("url").asText("");
            }
        }
        throw new IllegalArgumentException("Version not found: " + versionId);
    }

    private boolean isLibraryAllowed(JsonNode lib) {
        return isRulesAllowed(lib.path("rules"), launchFeatures());
    }

    private boolean isRulesAllowed(JsonNode rulesNode, Map<String, Boolean> features) {
        if (!rulesNode.isArray() || rulesNode.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (JsonNode rule : rulesNode) {
            String action = rule.path("action").asText("allow");
            if (ruleMatches(rule, features)) {
                allowed = "allow".equals(action);
            }
        }
        return allowed;
    }

    private boolean ruleMatches(JsonNode rule, Map<String, Boolean> features) {
        JsonNode os = rule.path("os");
        if (os.isObject()) {
            String osName = os.path("name").asText("");
            if (!osName.isBlank() && !currentOsName().equals(osName)) {
                return false;
            }
        }

        JsonNode featureRules = rule.path("features");
        if (featureRules.isObject()) {
            Iterator<String> names = featureRules.fieldNames();
            while (names.hasNext()) {
                String featureName = names.next();
                JsonNode expectedValueNode = featureRules.path(featureName);
                boolean expected = expectedValueNode.isBoolean()
                        ? expectedValueNode.asBoolean()
                        : Boolean.parseBoolean(expectedValueNode.asText("false"));
                boolean actual = features != null && Boolean.TRUE.equals(features.get(featureName));
                if (actual != expected) {
                    return false;
                }
            }
        }

        return true;
    }

    private String nativesClassifierForCurrentOs(JsonNode lib) {
        JsonNode natives = lib.path("natives");
        if (!natives.isObject()) {
            return "";
        }
        String key = natives.path(currentOsName()).asText("");
        if (key.isBlank()) {
            return "";
        }
        return key.replace("${arch}", System.getProperty("os.arch").contains("64") ? "64" : "32");
    }

    private String currentOsName() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac")) {
            return "osx";
        }
        return "linux";
    }

    private String resolveJavaCommand(String javaPath) {
        if (javaPath != null && !javaPath.isBlank()) {
            Path configured = Path.of(javaPath);
            if (!Files.exists(configured)) {
                throw new IllegalStateException("Java introuvable: " + configured);
            }
            return javaPath;
        }
        String javaHome = System.getProperty("java.home", "");
        if (!javaHome.isBlank()) {
            String exe = currentOsName().equals("windows") ? "javaw.exe" : "java";
            Path candidate = Path.of(javaHome, "bin", exe);
            if (Files.exists(candidate)) {
                return candidate.toString();
            }
            Path fallback = Path.of(javaHome, "bin", currentOsName().equals("windows") ? "java.exe" : "java");
            if (Files.exists(fallback)) {
                return fallback.toString();
            }
        }
        String fromPath = findJavaInPath();
        if (!fromPath.isBlank()) {
            return fromPath;
        }
        throw new IllegalStateException("Aucun Java detecte. Configure Java dans Settings > JVM / Java.");
    }

    private String findJavaInPath() {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) {
            return "";
        }
        String[] entries = pathEnv.split(java.io.File.pathSeparator);
        String[] names = currentOsName().equals("windows")
                ? new String[]{"javaw.exe", "java.exe"}
                : new String[]{"java"};
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            for (String name : names) {
                try {
                    Path candidate = Path.of(entry, name);
                    if (Files.isRegularFile(candidate)) {
                        return candidate.toString();
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return "";
    }

    public Process launch(LaunchPlan plan, Path workDir) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(plan.command());
        pb.directory(workDir.toFile());
        pb.inheritIO();
        return pb.start();
    }

    public record LaunchRequest(
            String username,
            String accessToken,
            Path gameDir,
            String versionSelector,
            String javaPath,
            String serverHost,
            int serverPort
    ) {
    }

    public record LaunchPlan(List<String> command) {
    }

    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(double progress, String message);

        static ProgressListener noop() {
            return (progress, message) -> {
            };
        }
    }
}
