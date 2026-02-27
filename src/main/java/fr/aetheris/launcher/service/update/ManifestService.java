package fr.aetheris.launcher.service.update;

import java.io.InputStream;
import java.util.Properties;

public class ManifestService {

    public ManifestInfo readManifest() {
        try (InputStream in = getClass().getResourceAsStream("/manifest.properties")) {
            if (in == null) {
                return null;
            }
            Properties properties = new Properties();
            properties.load(in);
            String version = properties.getProperty("launcher.version", "0.0.0");
            String url = properties.getProperty("launcher.updateUrl", "");
            return new ManifestInfo(version, url);
        } catch (Exception e) {
            return null;
        }
    }

    public String readNews() {
        try (InputStream in = getClass().getResourceAsStream("/news.txt")) {
            if (in == null) {
                return "Aucune news disponible.";
            }
            return new String(in.readAllBytes());
        } catch (Exception e) {
            return "Erreur lecture news.";
        }
    }

    public record ManifestInfo(String launcherVersion, String updateUrl) {
    }
}
