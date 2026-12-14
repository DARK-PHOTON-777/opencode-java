package opencode.ai.lib;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.Eff;
import effect4j.Stream;
import java.util.List;
import opencode.ai.AIService;
import opencode.ai.route.Client;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.LLMRequest;

/**
 * Port of {@code ai/test/lib/response.ts}: the {@code AI} service's stream and collected response, for tests that assert what
 * a protocol emitted.
 */
public final class Response {
    private Response() {}

    /** Upstream {@code protocolStream(request, options)}: exactly the events the request's protocol emitted, unfolded. */
    public static Stream<StreamEvent, AIError> protocolStream(LLMRequest request, Client.StreamOptions options) {
        return Stream.unwrap(AIService.TAG.use(ai -> Effect.<Stream<StreamEvent, AIError>, AIError>succeed(
                ai.stream().apply(request, options))));
    }

    /** Upstream {@code generateResponse(request, options)}: one call, folded into an {@code LLMResponse}. */
    public static Effect<LLMResponse, AIError> generateResponse(LLMRequest request, Client.StreamOptions options) {
        return Eff.fn(() -> {
            List<StreamEvent> events = Eff.await(Stream.runCollect(protocolStream(request, options)));
            LLMResponse response = LLMResponse.fromEvents(events);
            if (response != null) return response;
            throw new IllegalStateException("The stream ended without a finish event");
        });
    }

    /** Upstream {@code expectUsage(response)}: input and output tokens are reported, and there is one finish event. */
    public static void expectUsage(LLMResponse response) {
        Usage usage = response.usage();
        expect(usage == null ? null : usage.inputTokens()).toBeGreaterThan(0);
        expect(usage == null ? null : usage.outputTokens()).toBeGreaterThan(0);
        expect(response.events().stream().filter(event -> event instanceof opencode.ai.schema.Events.Finish).count())
                .toBe(1L);
    }
}
