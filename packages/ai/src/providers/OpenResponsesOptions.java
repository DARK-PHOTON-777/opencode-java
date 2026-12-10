package opencode.ai.providers;

import java.util.List;
import java.util.Map;
import opencode.ai.schema.Options.RequestOptions;

/**
 * Upstream {@code ai/src/providers/open-responses-options.ts} ({@code export * as OpenResponsesOptions}).
 *
 * <p>The TS {@code OpenResponsesOptionsInput} type ({@code Options & { [key: string]: unknown }}) is a
 * {@code Map<String, Object>} of request options: the protocol's {@code protocols.utils.OpenResponsesOptions} keys plus any
 * other key. Type-only upstream, so it has no Java declaration.
 */
public final class OpenResponsesOptions {
    private OpenResponsesOptions() {}

    /**
     * Upstream {@code statelessResponses}: Responses hosts run stateless, with nothing stored and reasoning carried forward
     * encrypted.
     */
    public static final RequestOptions statelessResponses = new RequestOptions(
            null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            Map.of("store", false, "include", List.of("reasoning.encrypted_content")));
}
