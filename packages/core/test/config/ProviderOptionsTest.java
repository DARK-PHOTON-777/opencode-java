package opencode.core.v1.config;

import static effect4j.test.Expect.expect;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors test/config/provider-options.test.ts (describe ConfigProviderOptionsV1). */
@DisplayName("ConfigProviderOptionsV1")
class ProviderOptionsTest {

    @Test
    @DisplayName("splits provider overlays without changing package settings")
    void splitsProviderOverlays() {
        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("x-test", "1");
        headers.put("invalid", true);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("apiKey", "secret");
        options.put("baseURL", "https://openai.example/v1");
        options.put("organization", "org");
        options.put("headers", headers);
        options.put("body", Map.of("store", true));
        options.put("nested", Map.of("camelCase", true));

        var result = ProviderOptions.provider(options);

        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("apiKey", "secret");
        settings.put("baseURL", "https://openai.example/v1");
        settings.put("organization", "org");
        settings.put("nested", Map.of("camelCase", true));
        expect(result.settings()).toEqual(settings);
        expect(result.headers()).toEqual(Map.of("x-test", "1"));
        expect(result.body()).toEqual(Map.of("store", true));
    }

    @Test
    @DisplayName("moves openai-compatible options the package does not read into the body")
    void movesCompatibleOptions() {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("reasoningEffort", "high");
        options.put("timeout", 1000);
        options.put("allowed_openai_params", java.util.List.of("reasoning_effort"));
        options.put("chat_template_kwargs", Map.of("enable_thinking", true));

        var result = ProviderOptions.compatibleModel(options);

        expect(result.settings()).toEqual(Map.of("reasoningEffort", "high", "timeout", 1000));
        expect(result.body()).toEqual(Map.of(
                "allowed_openai_params", java.util.List.of("reasoning_effort"),
                "chat_template_kwargs", Map.of("enable_thinking", true)));
        var low = ProviderOptions.compatibleModel(Map.of("reasoningEffort", "low"));
        expect(low.settings()).toEqual(Map.of("reasoningEffort", "low"));
        expect(low.body()).toBeNull();
    }

    @Test
    @DisplayName("uses mechanical lowering for custom provider options")
    void usesMechanicalLowering() {
        var result = ProviderOptions.provider(Map.of("enabled", true));
        expect(result.settings()).toEqual(Map.of("enabled", true));
        expect(result.headers()).toBeNull();
        expect(result.body()).toBeNull();
    }
}
