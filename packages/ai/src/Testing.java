package opencode.ai;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Stream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.route.Client;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.CompactionCheckpointResponse;
import opencode.ai.schema.Events.CompactionResponse;
import opencode.ai.schema.Events.Cost;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.LLMRequest;

/**
 * Port of {@code ai/src/testing.ts} (the {@code TestLLM} namespace): a scripted model behind the {@code AI} service.
 * Responses are queued with {@link Controls#push}, served in order, and every request is recorded. After the queue is
 * empty the fallback answers, and without one the call dies with "TestLLM has no response for request N".
 *
 * <p>A response is a {@code List<StreamEvent>}, a {@code Stream<StreamEvent, AIError>}, a {@link CompactionResponse}
 * or a {@link CompactionCheckpointResponse}; the TS union is carried as {@link Object}. TS {@code gate} (a latch pausing
 * a call) is not ported: it needs an effect4j {@code Latch}, which the shim does not have yet.
 */
public final class Testing {
    private Testing() {}

    /** The test controls the {@code Test} tag provides (upstream {@code TestInterface}). */
    public interface Controls {
        /** A snapshot of the requests observed at execution time. */
        Effect<List<LLMRequest>, Object> requests();

        Effect<Void, Object> push(Object... responses);

        /** Replaces the fallback without changing queued responses. */
        Effect<Void, Object> always(Object response);

        /** Answers requests after the one-shot queue is exhausted; receives the original request. */
        Effect<Void, Object> serve(Function<LLMRequest, Object> responder);

        /** Waits for request arrivals, not output or completion. */
        Effect<Void, Object> wait(int count);
    }

    /** The {@code Test} context tag ({@code @opencode/ai/TestLLM/Test}). */
    public static final Context.Key<Controls> Test = new Context.Key<>("@opencode/ai/TestLLM/Test", Controls.class);

    /** Upstream {@code LayerOptions}. */
    public record LayerOptions(Function<LLMRequest, LLMRequest> transformRequest, Object fallback) {
        public LayerOptions() {
            this(null, null);
        }
    }

    /** Upstream {@code complete({reason, detail, raw, usage, native}, ...events)}: the events, then their finish. */
    public static List<StreamEvent> complete(FinishDetails finish, Usage usage, StreamEvent... events) {
        List<StreamEvent> out = new ArrayList<>(List.of(events));
        out.add(StreamEvent.finish(finish, usage, null, null));
        return out;
    }

    public static List<StreamEvent> stop(StreamEvent... events) {
        return complete(new FinishDetails("stop", null, null), null, events);
    }

    public static List<StreamEvent> toolCalls(StreamEvent... events) {
        return complete(new FinishDetails("tool-calls", null, null), null, events);
    }

    /** Upstream {@code usage} object literal: {@code Map} keys {@code inputTokens}, {@code outputTokens}, ... */
    public static Usage usage(Map<String, Object> fields) {
        return new Usage(num(fields, "contextTokens"), num(fields, "inputTokens"), num(fields, "outputTokens"),
                num(fields, "nonCachedInputTokens"), num(fields, "cacheReadInputTokens"),
                num(fields, "cacheWriteInputTokens"), num(fields, "reasoningTokens"), num(fields, "totalTokens"),
                num(fields, "webSearches"), null, null, null, null,
                fields.get("cost") instanceof Cost c ? c : null, null);
    }

    private static Double num(Map<String, Object> fields, String key) {
        Object v = fields.get(key);
        return v == null ? null : ((Number) v).doubleValue();
    }

    private static List<StreamEvent> textEvents(String value, String id) {
        return List.of(StreamEvent.textStart(id, null), StreamEvent.textDelta(id, value, null),
                StreamEvent.textEnd(id, null, null));
    }

    public static List<StreamEvent> text(String value, String id) {
        List<StreamEvent> out = new ArrayList<>(textEvents(value, id));
        out.add(StreamEvent.finish(new FinishDetails("stop", null, null), null, null, null));
        return out;
    }

    public static List<StreamEvent> textWithUsage(String value, String id, double inputTokens) {
        List<StreamEvent> out = new ArrayList<>(textEvents(value, id));
        out.add(StreamEvent.finish(new FinishDetails("stop", null, null),
                usage(Map.of("inputTokens", inputTokens, "nonCachedInputTokens", inputTokens)), null, null));
        return out;
    }

    public static List<StreamEvent> toolCall(String id, String name, Object input) {
        return toolCalls(StreamEvent.toolCall(id, name, null, input, null, null));
    }

    /** Upstream {@code failAfter}: the events, then a stream failure. */
    public static Stream<StreamEvent, AIError> failAfter(AIError error, StreamEvent... events) {
        return Stream.concat(Stream.fromIterable(List.of(events)), Stream.fail(error));
    }

    /** Upstream {@code hangAfter}: the events, then a stream that never ends. */
    public static Stream<StreamEvent, AIError> hangAfter(StreamEvent... events) {
        return Stream.concat(Stream.fromIterable(List.of(events)), Stream.never());
    }

    /** The response queue, fallback and request log behind the controls (upstream {@code makeScript}). */
    static final class Script {
        final List<LLMRequest> requests = new ArrayList<>();
        final List<Object> responses = new ArrayList<>();
        Function<LLMRequest, Object> fallback;
        final LayerOptions options;

        Script(LayerOptions options) {
            this.options = options;
            if (options.fallback() != null) fallback = request -> options.fallback();
        }

        /** Records the request and returns the next response, or dies when there is none. */
        synchronized Effect<Object, AIError> take(LLMRequest request) {
            return Effect.suspend(() -> {
                LLMRequest recorded = options.transformRequest() != null ? options.transformRequest().apply(request) : request;
                requests.add(recorded);
                int count = requests.size();
                Object response = !responses.isEmpty() ? responses.remove(0)
                        : fallback != null ? fallback.apply(request) : null;
                if (response == null)
                    return Effect.<Object, AIError>die(new IllegalStateException("TestLLM has no response for request " + count));
                return Effect.<Object, AIError>succeed(response);
            });
        }

        Controls controls() {
            return new Controls() {
                public Effect<List<LLMRequest>, Object> requests() {
                    return Effect.sync(() -> {
                        synchronized (Script.this) {
                            return List.copyOf(requests);
                        }
                    });
                }

                public Effect<Void, Object> push(Object... input) {
                    return Effect.sync(() -> {
                        synchronized (Script.this) {
                            responses.addAll(List.of(input));
                        }
                        return null;
                    });
                }

                public Effect<Void, Object> always(Object response) {
                    return Effect.sync(() -> {
                        synchronized (Script.this) {
                            fallback = request -> response;
                        }
                        return null;
                    });
                }

                public Effect<Void, Object> serve(Function<LLMRequest, Object> responder) {
                    return Effect.sync(() -> {
                        synchronized (Script.this) {
                            fallback = responder;
                        }
                        return null;
                    });
                }

                public Effect<Void, Object> wait(int count) {
                    return Effect.suspend(() -> {
                        synchronized (Script.this) {
                            if (requests.size() >= count) return Effect.succeed(null);
                        }
                        return Effect.<Void, Object>fail(new IllegalStateException("TestLLM.wait: no request arrival"));
                    });
                }
            };
        }
    }

    /** The {@code stream} operation: the response's events, or its stream. */
    static Client.StreamMethod streamOf(Script script) {
        return (request, options) -> Stream.unwrap(script.take(request).map(response -> {
            if (response instanceof CompactionResponse || response instanceof CompactionCheckpointResponse)
                return Stream.<StreamEvent, AIError>die(new IllegalStateException("TestLLM generation requires an event response"));
            if (Stream.isStream(response)) {
                @SuppressWarnings("unchecked")
                Stream<StreamEvent, AIError> s = (Stream<StreamEvent, AIError>) response;
                return s;
            }
            @SuppressWarnings("unchecked")
            List<StreamEvent> events = (List<StreamEvent>) response;
            return Stream.<StreamEvent, AIError>fromIterable(events);
        }));
    }

    /** The {@code compact} operation: only a {@link CompactionResponse} answers it (or a checkpoint, for a trigger). */
    static Client.CompactMethod compactOf(Script script) {
        return (request, options) -> script.take(request).flatMap(response -> {
            if (response instanceof CompactionResponse) return Effect.<Object, AIError>succeed(response);
            return Effect.<Object, AIError>die(new IllegalStateException("TestLLM compaction requires a CompactionResponse"));
        });
    }

    /**
     * Upstream {@code testLayer(options)}: provides the {@code AI} service (text only) and the {@link #Test} controls.
     */
    public static Layer<Object> testLayer(LayerOptions options) {
        return Layer.effectContext(Effect.sync(() -> {
            Script script = new Script(options);
            Client.StreamMethod stream = streamOf(script);
            Client.GenerateMethod generate = Client.generateWith(stream);
            AIService.Interface service = TestAi.make(stream, generate, compactOf(script));
            return Context.make(AI.Service, service).add(Test, script.controls());
        }));
    }

    public static Layer<Object> testLayer() {
        return testLayer(new LayerOptions());
    }
}
