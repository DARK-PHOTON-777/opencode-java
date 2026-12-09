package opencode.ai.protocols.utils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Upstream namespace {@code GoogleADC} (export * as GoogleADC from "./google-adc.js").
 * stub:google-auth-library -- there is no JVM equivalent wired in; {@link #loadClient} throws.
 * The CLOUDSDK_CONFIG well-known-file lookup that upstream overrides is ported as {@link #wellKnownFile}.
 */
public final class GoogleADC {
    private GoogleADC() {}

    public static final String SCOPE = "https://www.googleapis.com/auth/cloud-platform";

    /** A Google Application Default Credentials client for Vertex AI, reading CLOUDSDK_CONFIG like gcloud. */
    public static Object loadClient(String project) {
        throw new UnsupportedOperationException("stub:google-auth-library");
    }

    public static Object loadClient() {
        return loadClient(null);
    }

    /** The CLOUDSDK_CONFIG-based ADC file (null env/blank: empty; file missing: empty). */
    public static Optional<Path> wellKnownFile(String config, String home) {
        if (config == null || config.isEmpty()) return Optional.empty();
        String directory = config.equals("~")
                ? home
                : config.startsWith("~/") ? Path.of(home, config.substring(2)).toString() : config;
        Path file = Path.of(directory, "application_default_credentials.json");
        return Files.exists(file) ? Optional.of(file) : Optional.empty();
    }

    public static Optional<Path> wellKnownFile() {
        return wellKnownFile(System.getenv("CLOUDSDK_CONFIG"), System.getProperty("user.home"));
    }
}
