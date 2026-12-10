package opencode.ai;

import java.util.Map;

/**
 * Upstream {@code ai/src/provider-package.ts} ({@code export * as ProviderPackage}).
 *
 * <p>Flat, serializable settings for {@code model(modelID, settings)}. Settings are a {@code Map<String, Object>}: the
 * connection keys ({@code baseURL}, {@code headers}, {@code body}, {@code apiKey}, ...) are read by the provider, and every
 * other key is a request option for the route's protocol. The TS {@code Arguments<ProviderSettings>} tuple (settings
 * optional when every key is) is erased: a null settings map means "no settings".
 */
public final class ProviderPackage {
    private ProviderPackage() {}

    /**
     * Upstream {@code Definition}: a provider package's {@code model} export is one {@link Model} function, read by
     * hosts that load package paths.
     */
    public record Definition(Model model) {}

    /**
     * Upstream {@code Model} (a package path's {@code model} export): {@code (modelID, ...settings) => LanguageModel}. The
     * result is a {@link opencode.ai.Model} of kind {@code language}; {@code settings} may be null.
     */
    @FunctionalInterface
    public interface Model {
        opencode.ai.Model apply(String modelID, Map<String, Object> settings);
    }
}
