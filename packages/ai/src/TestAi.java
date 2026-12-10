package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import opencode.ai.route.Client;
import opencode.ai.schema.Errors.AIError;

/**
 * Port of {@code ai/src/test-ai.ts}: a full {@link AIService.Interface} from the parts a test provides. Any operation
 * the test does not provide dies with a "not implemented in this test" defect, so an unexpected call shows up instead
 * of reaching a provider. The media groups are all unimplemented here; only the text operations can be supplied.
 */
public final class TestAi {
    private TestAi() {}

    /** A full {@code AI} service from text operations. Upstream {@code make(implementation)} with text parts only. */
    public static AIService.Interface make(Client.StreamMethod stream, Client.GenerateMethod generate, Client.CompactMethod compact) {
        return new AIService.Interface(
                new Client.TextOperations(
                        compact != null ? compact : (request, options) -> effect("compact"),
                        stream != null ? stream : (request, options) -> stream("stream"),
                        generate != null ? generate : (request, options) -> effect("generate")),
                media("image"),
                media("video"),
                media("speech"),
                media("transcription"),
                new opencode.ai.DecisionClient.Interface() {
                    public Effect<opencode.ai.Decision.DecisionResponse, AIError> generate(
                            opencode.ai.Decision.DecisionRequest request) {
                        return effect("decision.generate");
                    }
                },
                new opencode.ai.EmbeddingClient.Interface() {
                    public Effect<opencode.ai.Embedding.EmbeddingResponse, AIError> generate(
                            opencode.ai.Embedding.EmbeddingRequest request) {
                        return effect("embedding.generate");
                    }
                });
    }

    /** Every media group is unimplemented in a text-only test. */
    @SuppressWarnings("unchecked")
    static <Req extends MediaClient.ModelRequest<Req>, Event, Response> MediaClient.Interface<Req, Event, Response> media(
            String modality) {
        return new MediaClient.Interface<>() {
            public Effect<Response, AIError> generate(Req request, Generation.AwaitOptions options) {
                return effect(modality + ".generate");
            }

            public Stream<Object, AIError> stream(Req request, Generation.AwaitOptions options) {
                return TestAi.stream(modality + ".stream");
            }

            public Effect<Generation.Job, AIError> start(Req request) {
                return effect(modality + ".start");
            }

            public Effect<Generation.Status, AIError> status(Model model, String id, Generation.JobOptions options) {
                return effect(modality + ".status");
            }

            public Effect<Response, AIError> result(Model model, String id, Generation.JobOptions options) {
                return effect(modality + ".result");
            }

            public Effect<Void, AIError> cancel(Model model, String id, Generation.JobOptions options) {
                return effect(modality + ".cancel");
            }
        };
    }

    static IllegalStateException notImplemented(String operation) {
        return new IllegalStateException("AI." + operation + " is not implemented in this test");
    }

    static <A> Effect<A, AIError> effect(String operation) {
        return Effect.die(notImplemented(operation));
    }

    static <A> Stream<A, AIError> stream(String operation) {
        return Stream.die(notImplemented(operation));
    }
}
