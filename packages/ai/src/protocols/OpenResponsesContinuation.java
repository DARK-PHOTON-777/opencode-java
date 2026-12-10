package opencode.ai.protocols;

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import opencode.ai.route.transport.WebsocketChannel.ChannelCheckpoint;
import opencode.ai.route.transport.WebsocketChannel.ChannelCreate;
import opencode.ai.route.transport.WebsocketChannel.ChannelObservation;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelDriver;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.TransportError;

/*
 * Port of opencode/packages/ai/src/protocols/open-responses-continuation.ts (`export * as OpenResponsesContinuation`).
 *
 * Representation notes:
 * - The checkpoint value and the request are JSON objects (Map), output items are Maps.
 * - Upstream `undefined` vs `null`: a Java null value is treated as an absent key by nothing here; JSON null and
 *   absent are both compared as "null" by {@link #canonical}, which can only make an incremental send fall back to a
 *   full one, never send a delta against a differing invariant.
 * - Upstream {@code Effect}-returning callbacks are direct style: they return values and throw {@code Eff.Failed}.
 */
public final class OpenResponsesContinuation {
    private OpenResponsesContinuation() {}

    static final String PROTOCOL = "open-responses.websocket.v1";
    static final int VERSION = 1;

    /**
     * Upstream {@code Shape}: fields to send next to {@code previous_response_id} on an incremental step, or null to send
     * the step in full. Whether omitted fields carry over from the continued response is provider behavior.
     */
    @FunctionalInterface
    public interface Shape {
        Map<String, Object> apply(Map<String, Object> request);
    }

    /** Upstream {@code base}: the observer the route runs before continuation bookkeeping. May throw {@code Eff.Failed}. */
    @FunctionalInterface
    public interface Base {
        ChannelObservation apply(ChannelCreate create, String frame, Map<String, Object> event);
    }

    /** Upstream {@code DriverInput}. {@code continuation} is null when the route declares none. */
    public record DriverInput(String id, String name, Map<String, Object> request, Base base, Shape continuation) {}

    /** The checkpoint payload this driver stores (upstream {@code CheckpointValue}). */
    record CheckpointValue(int version, String responseID, Map<String, Object> request, List<Object> output) {}

    static CheckpointValue checkpointValue(ChannelCheckpoint checkpoint) {
        if (checkpoint == null || !PROTOCOL.equals(checkpoint.protocol())) return null;
        if (!(checkpoint.value() instanceof Map<?, ?> value)) return null;
        if (!(value.get("version") instanceof Number version) || version.intValue() != VERSION) return null;
        if (!(value.get("responseID") instanceof String responseID) || responseID.trim().isEmpty()) return null;
        if (!(value.get("request") instanceof Map<?, ?> request) || !(value.get("output") instanceof List<?> output)) {
            return null;
        }
        return new CheckpointValue(VERSION, responseID, castMap(request), new ArrayList<>(output));
    }

    /** Upstream {@code canonical}: a key-sorted JSON text used to compare values structurally. */
    static String canonical(Object value) {
        if (value == null) return "null";
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                out.append(canonical(list.get(i)));
            }
            return out.append(']').toString();
        }
        if (!(value instanceof Map<?, ?> map)) return Shared.encodeJson(value);
        TreeMap<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) sorted.put(String.valueOf(entry.getKey()), entry.getValue());
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : sorted.entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append(Shared.encodeJson(entry.getKey())).append(':').append(canonical(entry.getValue()));
        }
        return out.append('}').toString();
    }

    /** Upstream {@code json}: a string that holds JSON text is read as that JSON; anything else is returned as is. */
    static Object json(Object value) {
        if (!(value instanceof String text)) return value;
        try {
            return Shared.decodeJson(text);
        } catch (RuntimeException notJson) {
            return text;
        }
    }

    /**
     * Upstream {@code comparable}: the part of an input item that decides whether it is the same item as a replayed one.
     */
    static Object comparable(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return value;
        Map<String, Object> item = castMap(raw);
        if ("message".equals(item.get("type")) && "assistant".equals(item.get("role"))) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("role", "assistant");
            // Annotations and logprobs describe the response, not the text replayed in model input.
            Object content = item.get("content");
            if (content instanceof List<?> parts) {
                List<Object> mapped = new ArrayList<>();
                for (Object part : parts) {
                    if (part instanceof Map<?, ?> p && "output_text".equals(p.get("type"))) {
                        mapped.add(obj("type", p.get("type"), "text", p.get("text")));
                    } else {
                        mapped.add(part);
                    }
                }
                out.put("content", mapped);
            } else {
                out.put("content", content);
            }
            if (item.get("phase") != null) out.put("phase", item.get("phase"));
            return out;
        }
        if ("function_call".equals(item.get("type"))) {
            return obj("type", item.get("type"), "call_id", item.get("call_id"), "name", item.get("name"),
                    "arguments", json(item.get("arguments")));
        }
        if ("custom_tool_call".equals(item.get("type"))) {
            return obj("type", item.get("type"), "call_id", item.get("call_id"), "name", item.get("name"),
                    "input", item.get("input"));
        }
        if ("reasoning".equals(item.get("type"))) {
            return obj("type", item.get("type"), "summary", item.get("summary"),
                    "encrypted_content", item.get("encrypted_content"));
        }
        return item;
    }

    /**
     * Upstream {@code invariant}: the request fields that must match the checkpoint for a delta to apply. The budget
     * bounds one response, so its value may change; its presence is chain state.
     */
    static Map<String, Object> invariant(Map<String, Object> request) {
        Map<String, Object> rest = new LinkedHashMap<>(request);
        rest.remove("type");
        rest.remove("input");
        rest.remove("previous_response_id");
        Object maxOutputTokens = rest.remove("max_output_tokens");
        if (maxOutputTokens != null) rest.put("max_output_tokens", Boolean.TRUE);
        return rest;
    }

    /** Upstream {@code incremental}: the input items after the checkpoint's baseline, or null to send the step in full. */
    static List<Object> incremental(Map<String, Object> request, CheckpointValue checkpoint) {
        if (!(request.get("input") instanceof List<?> input)) return null;
        if (!(checkpoint.request().get("input") instanceof List<?> previousInput)) return null;
        if (!canonical(invariant(request)).equals(canonical(invariant(checkpoint.request())))) return null;
        List<Object> baseline = new ArrayList<>(previousInput);
        baseline.addAll(checkpoint.output());
        if (input.size() <= baseline.size()) return null;
        for (int i = 0; i < baseline.size(); i++) {
            if (!canonical(comparable(baseline.get(i))).equals(canonical(comparable(input.get(i))))) return null;
        }
        return new ArrayList<>(input.subList(baseline.size(), input.size()));
    }

    /** Upstream {@code code}: the provider error code of an event, if any. */
    static String code(Map<String, Object> event) {
        return OpenResponses.errorDetail(event).code();
    }

    /** Upstream {@code rejected}: a provider failure as a rejected send, with the recovery the runner should apply. */
    static ChannelObservation rejected(ChannelObservation.ProviderFailure observation, String recovery) {
        AIError error = new AIError(new TransportError(
                observation.error().reason().message(),
                observation.error().reason().body(),
                observation.error().reason().http(),
                observation.error().reason().cause(),
                "websocket",
                "read",
                null,
                null,
                "receive",
                "rejected",
                recovery,
                null));
        return new ChannelObservation.Rejected(error, recovery);
    }

    /** Upstream {@code driver}: a WebSocket channel driver that sends deltas after a checkpoint and checkpoints completions. */
    public static WebSocketChannelDriver driver(DriverInput input) {
        Map<String, Object> request = new LinkedHashMap<>(input.request());
        request.remove("previous_response_id");
        Shape shape = input.continuation() != null ? input.continuation() : fields -> fields;
        List<Map<String, Object>> output = new ArrayList<>();
        return new WebSocketChannelDriver() {
            @Override
            public Effect<ChannelCreate, AIError> create(ChannelCheckpoint checkpoint) {
                return Eff.fn(() -> {
                    output.clear();
                    CheckpointValue previous = checkpointValue(checkpoint);
                    // Ask the route first: diffing the whole history is wasted when it declines the continuation.
                    Map<String, Object> fields = previous != null ? shape.apply(request) : null;
                    List<Object> delta = previous != null && fields != null ? incremental(request, previous) : null;
                    if (previous == null || fields == null || delta == null) {
                        return new ChannelCreate(Shared.encodeJson(request), "full");
                    }
                    Map<String, Object> body = new LinkedHashMap<>(fields);
                    body.put("input", delta);
                    body.put("previous_response_id", previous.responseID());
                    return new ChannelCreate(Shared.encodeJson(body), "incremental");
                });
            }

            @Override
            public Effect<ChannelObservation, AIError> observe(ChannelCreate create, String frame) {
                return Eff.fn(() -> {
                    Map<String, Object> event;
                    try {
                        event = OpenResponses.decodeChannelEvent(frame);
                    } catch (RuntimeException cause) {
                        throw new Eff.Failed(Shared.eventError(input.id(), "Invalid " + input.name() + " WebSocket event",
                                frame, cause));
                    }
                    ChannelObservation observation = input.base().apply(create, frame, event);
                    if ("response.output_item.done".equals(event.get("type"))
                            && event.get("item") instanceof Map<?, ?> item) {
                        output.add(castMap(item));
                    }
                    if (observation instanceof ChannelObservation.ProviderFailure failure) {
                        String rejection = code(event);
                        if ("previous_response_not_found".equals(rejection)) return rejected(failure, "retry-full");
                        if ("websocket_connection_limit_reached".equals(rejection)) {
                            return rejected(failure, "rotate-and-retry-full");
                        }
                        // Only the continuation distinguishes an incremental send from a full one, so an unclassified
                        // invalid request there is retried full; Codex reports a stale previous_response_id that way.
                        if ("incremental".equals(create.mode())
                                && failure.error().reason() instanceof Errors.InvalidRequestError invalid
                                && invalid.classification() == null) {
                            return rejected(failure, "retry-full");
                        }
                    }
                    if (!(observation instanceof ChannelObservation.Completed completed)) return observation;
                    // A trigger installs a different context window. Clear the append baseline, retaining the socket.
                    if (request.get("input") instanceof List<?> inputs && inputs.stream().anyMatch(
                            item -> item instanceof Map<?, ?> m && "compaction_trigger".equals(m.get("type")))) {
                        return observation;
                    }
                    Object response = event.get("response");
                    String responseID = response instanceof Map<?, ?> r && r.get("id") instanceof String id ? id : null;
                    if (responseID == null || responseID.trim().isEmpty()) return observation;
                    return new ChannelObservation.Completed(completed.frame(), new ChannelCheckpoint(PROTOCOL,
                            checkpointPayload(responseID, response)));
                });
            }

            /**
             * Completion can re-encrypt reasoning. Callers replay the item already emitted by output_item.done, so a
             * reasoning item in the completed output is replaced by that emitted item when it has one.
             */
            private Map<String, Object> checkpointPayload(String responseID, Object response) {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("version", VERSION);
                value.put("responseID", responseID);
                value.put("request", request);
                List<Object> completedOutput = response instanceof Map<?, ?> r && r.get("output") instanceof List<?> list
                        ? new ArrayList<>(list) : List.of();
                if (!completedOutput.isEmpty()) {
                    List<Object> replay = new ArrayList<>();
                    for (Object item : completedOutput) {
                        if (item instanceof Map<?, ?> m && "reasoning".equals(m.get("type")) && m.get("id") != null) {
                            Map<String, Object> done = output.stream()
                                    .filter(candidate -> m.get("type").equals(candidate.get("type"))
                                            && m.get("id").equals(candidate.get("id")))
                                    .findFirst().orElse(null);
                            replay.add(done != null ? done : item);
                        } else {
                            replay.add(item);
                        }
                    }
                    value.put("output", replay);
                } else {
                    value.put("output", new ArrayList<>(output));
                }
                return value;
            }
        };
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    static Map<String, Object> obj(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }
}
