package opencode.core.v1.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Port of v1/config/provider-options.ts (namespace {@code ConfigProviderOptionsV1}). Upstream {@code Options} is a
 * {@code Readonly<Record<string, unknown>>}; here it is any {@code Map<String, Object>}. Absent upstream values are
 * {@code null}.
 */
public final class ProviderOptions {
    private ProviderOptions() {}

    /** Upstream {@code ProviderResult}. {@code headers}/{@code body} are null when undefined upstream. */
    public record ProviderResult(Map<String, Object> settings, Map<String, String> headers, Map<String, Object> body) {}

    /** Upstream {@code compatibleModel} result. {@code body} is null when no unread option remains. */
    public record CompatibleModel(Map<String, Object> settings, Map<String, Object> body) {}

    // Model options read before the request is built; v1's `@ai-sdk/openai-compatible` sent every other one verbatim
    // in the request body.
    private static final Set<String> COMPATIBLE_KEYS = Set.of(
            "apiKey", "baseURL", "headers", "body", "extraBody", "timeout", "chunkTimeout", "headerTimeout",
            "disabled", "reasoningEffort", "textVerbosity", "user", "strictJsonSchema");

    /** Upstream {@code provider(options)}: splits headers and body overlays from package settings. */
    public static ProviderResult provider(Map<String, Object> options) {
        Object headers = options.get("headers");
        Object body = options.get("body");
        Map<String, Object> settings = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : options.entrySet()) {
            if (!e.getKey().equals("headers") && !e.getKey().equals("body")) settings.put(e.getKey(), e.getValue());
        }
        Map<String, String> headerOverlay = null;
        if (headers instanceof Map<?, ?> h) {
            headerOverlay = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : h.entrySet()) {
                if (e.getValue() instanceof String s) headerOverlay.put(String.valueOf(e.getKey()), s);
            }
        }
        Map<String, Object> bodyOverlay = body instanceof Map<?, ?> b ? copy(b) : null;
        return new ProviderResult(settings, headerOverlay, bodyOverlay);
    }

    /** Upstream {@code model(options)}: a shallow copy. */
    public static Map<String, Object> model(Map<String, Object> options) {
        return new LinkedHashMap<>(options);
    }

    /** Upstream {@code compatibleModel(options)}. */
    public static CompatibleModel compatibleModel(Map<String, Object> options) {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> settings = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : options.entrySet()) {
            (COMPATIBLE_KEYS.contains(e.getKey()) ? settings : body).put(e.getKey(), e.getValue());
        }
        return new CompatibleModel(settings, body.isEmpty() ? null : body);
    }

    private static Map<String, Object> copy(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        return out;
    }
}
