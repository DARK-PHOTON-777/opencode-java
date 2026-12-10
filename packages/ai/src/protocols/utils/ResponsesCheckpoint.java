package opencode.ai.protocols.utils;

import effect4j.Eff;
import effect4j.Stream;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import opencode.ai.Api;
import opencode.ai.ApiInternal;
import opencode.ai.Model;
import opencode.ai.protocols.OpenResponses;
import opencode.ai.protocols.Shared;
import opencode.ai.route.Client;
import opencode.ai.route.ExecutorService;
import opencode.ai.route.Protocol;
import opencode.ai.route.transport.Index.TransportRuntime;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.CompactionCheckpointResponse;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Messages.CompactionPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.route.Client.TriggerCompactOperation;

/*
 * Port of opencode/packages/ai/src/protocols/utils/responses-checkpoint.ts (`export * as ResponsesCheckpoint`).
 *
 * Collects a trigger response (a streamed Responses call with a compaction trigger) before acknowledging transport
 * completion. No generation output escapes: only the compaction checkpoint and the response ID are returned.
 */
public final class ResponsesCheckpoint {
    private ResponsesCheckpoint() {}

    /**
     * Upstream {@code State}: the parser pieces the normalizer needs, the checkpoints collected so far (keyed by
     * compaction item ID, in arrival order) and the response ID. Records are replaced, never mutated.
     */
    record State(OpenResponses.ParserState parser, Map<String, CompactionPart> checkpoints, String responseID) {}

    /** Upstream {@code onOutputItem}: records a completed compaction item as a checkpoint. */
    static State onOutputItem(State state, Map<String, Object> input) {
        Map<String, Object> event = OpenResponses.normalize(state.parser(), input);
        if (!(event.get("item") instanceof Map<?, ?> rawItem)) return state;
        Map<String, Object> item = castMap(rawItem);
        Integer outputIndex = event.get("output_index") instanceof Number n ? n.intValue() : null;
        String itemId = (String) item.get("id");
        OpenResponses.ParserState parser = state.parser();
        if (outputIndex != null && !Objects.equals(state.parser().outputItems.get(outputIndex), itemId)) {
            parser = state.parser().copy();
            parser.outputItems = new HashMap<>(state.parser().outputItems);
            parser.outputItems.put(outputIndex, itemId);
        }
        State next = parser == state.parser() ? state : new State(parser, state.checkpoints(), state.responseID());
        if ("response.output_item.added".equals(event.get("type")) || !"compaction".equals(item.get("type"))) {
            return next;
        }
        if (outputIndex != null) {
            for (Map.Entry<Integer, String> slot : state.parser().outputItems.entrySet()) {
                if (Objects.equals(slot.getValue(), itemId) && !slot.getKey().equals(outputIndex)) {
                    throw new Eff.Failed(Shared.eventError(parser.id, "Compaction checkpoint appeared in multiple output slots",
                            null, null));
                }
            }
        }
        String encrypted = (String) item.get("encrypted_content");
        if (encrypted == null || encrypted.isEmpty()) {
            throw new Eff.Failed(Shared.eventError(parser.id, "Compaction output is missing its encrypted content", null, null));
        }
        CompactionPart previous = state.checkpoints().get(itemId);
        if (previous != null && !encrypted.equals(previous.encrypted())) {
            throw new Eff.Failed(Shared.eventError(parser.id, "Compaction output changed after completion", null, null));
        }
        if (previous != null) return next;
        Map<String, CompactionPart> checkpoints = new LinkedHashMap<>(next.checkpoints());
        checkpoints.put(itemId, CompactionPart.make(parser.provider, itemId, encrypted, null, false));
        return new State(next.parser(), checkpoints, next.responseID());
    }

    /**
     * Upstream {@code make}: the trigger operation for a route body. The route's protocol is replaced by one that collects
     * the checkpoint from the stream, and the request runs through the route's transport.
     */
    public static <Body> TriggerCompactOperation make(Protocol.ProtocolBody<Body> body) {
        return (LLMRequest request, ExecutorService.Interface executor,
                Client.TriggerCompactOptions options) -> Eff.fn(() -> {
            Model model = (Model) request.model();
            Model.LanguageFields fields = model.language();
            Api.Http source = (Api.Http) ApiInternal.internal(fields.api());
            Checkpoint collected = new Checkpoint();
            // Upstream `initial`: the collector's parser carries only the route name, the provider and empty output slots.
            Protocol.ProtocolStream<Object, Rec, State> stream = new Protocol.ProtocolStream<>(
                    Protocol.jsonEvent(OpenResponses.Event),
                    req -> {
                        OpenResponses.ParserState parser = OpenResponses.initial(req, collectorAdapter(source));
                        parser.id = source.name();
                        parser.provider = ((Model) req.model()).provider();
                        parser.outputItems = new HashMap<>();
                        return new State(parser, Map.of(), null);
                    },
                    (state, input) -> Eff.<Protocol.Step<State>, AIError>fn(() -> step(state, input, source, model, collected)),
                    OpenResponses::terminal,
                    null);
            Protocol.Definition<Body, Object, Rec, State> protocol = Protocol.make(
                    new Protocol.Definition<>(source.protocol().id(), body, stream, null, null, null, null));
            Api.Http api = withProtocol(source, protocol);
            Object native_ = Eff.await(body.from(request));
            Client.StreamOptions streamOptions = new Client.StreamOptions(options.http(), options.webSocket());
            Object prepared = Eff.await(Client.prepareTransport(api, native_, request, streamOptions));
            Stream<StreamEvent, AIError> drained = Client.streamPrepared(api, prepared, request,
                    new TransportRuntime(executor), streamOptions);
            Eff.await(drained.runDrain());
            if (collected.result == null) {
                throw new Eff.Failed(Shared.eventError(source.name(),
                        "Compaction response ended without a checkpoint", null, null));
            }
            return collected.result;
        });
    }

    /** The result slot of one trigger call (upstream {@code let result}). */
    static final class Checkpoint {
        CompactionCheckpointResponse result;
    }

    /** One step of the trigger stream (upstream {@code step}). */
    static Protocol.Step<State> step(State state, Rec input, Api.Http source, Model model, Checkpoint collected) {
        Map<String, Object> event = input;
        Map<String, Object> response = event.get("response") instanceof Map<?, ?> r ? castMap(r) : null;
        String eventResponseID = response != null && response.get("id") instanceof String id && !id.isEmpty() ? id : null;
        if (eventResponseID != null && state.responseID() != null && !eventResponseID.equals(state.responseID())) {
            throw new Eff.Failed(Shared.eventError(source.name(), "Compaction response ID changed during execution", null, null));
        }
        String type = (String) event.get("type");
        if ("response.created".equals(type)) {
            return new Protocol.Step<>(new State(state.parser(), state.checkpoints(), eventResponseID), List.of());
        }
        if ("error".equals(type) || "response.failed".equals(type)) {
            throw new Eff.Failed(OpenResponses.providerFailure(event, "Compaction request failed"));
        }
        if ("response.incomplete".equals(type)) {
            throw new Eff.Failed(Shared.eventError(source.name(), "Compaction response was incomplete", null, null));
        }
        if ("response.output_item.added".equals(type) || "response.output_item.done".equals(type)) {
            return new Protocol.Step<>(onOutputItem(state, event), List.of());
        }
        if (!"response.completed".equals(type)) return new Protocol.Step<>(state, List.of());
        if (eventResponseID == null || eventResponseID.trim().isEmpty()) {
            throw new Eff.Failed(Shared.eventError(source.name(), "Compaction response is missing its response ID", null, null));
        }
        if (response.get("status") != null && !"completed".equals(response.get("status"))) {
            throw new Eff.Failed(Shared.eventError(source.name(), "Compaction response did not complete successfully", null, null));
        }
        State next = state;
        if (response.get("output") instanceof List<?> output) {
            for (int index = 0; index < output.size(); index++) {
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("type", "response.output_item.done");
                done.put("output_index", index);
                done.put("item", output.get(index));
                next = onOutputItem(next, done);
            }
        }
        List<CompactionPart> checkpoints = new ArrayList<>(next.checkpoints().values());
        if (checkpoints.size() != 1) {
            throw new Eff.Failed(Shared.eventError(source.name(),
                    "Compaction response must contain exactly one checkpoint", null, null));
        }
        collected.result = new CompactionCheckpointResponse(checkpoints.get(0), eventResponseID,
                OpenResponses.mapUsage(castMapOrNull(response.get("usage")), OpenResponses.metadataKey(model)));
        return new Protocol.Step<>(next, List.of(new opencode.ai.schema.Events.Finish("stop", null, null, null, null, null)));
    }

    /** The collector's protocol adapter: the route's name, with no request lowering hooks. */
    static OpenResponses.ProviderAdapter collectorAdapter(Api.Http source) {
        return new OpenResponses.ProviderAdapter(source.name(), source.name(), null, null, null, null);
    }

    static Api.Http withProtocol(Api.Http source, Protocol.Definition<?, ?, ?, ?> protocol) {
        return new Api.Http(source.name(), source.kind(), protocol, source.path(), source.headers(), source.transport(),
                source.capabilities(), source.cachePolicy(), source.compact(), source.baseURL(), source.query(),
                source.metadataKey(), source.auth(), source.options(), source.compatibility());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMapOrNull(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }
}
