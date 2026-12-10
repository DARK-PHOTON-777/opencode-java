package opencode.ai.protocols.utils;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import opencode.ai.protocols.OpenResponses;
import opencode.ai.route.Protocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Tools.ToolResultValue;

/*
 * Port of opencode/packages/ai/src/protocols/utils/responses-hosted-tools.ts (`export * as ResponsesHostedTools`).
 *
 * Representation notes:
 * - {@code Item} (the hosted-tool output item) is the raw output item as a Map keyed by its wire names (type, id,
 *   action, queries, result, output_format, error, ...).
 * - Upstream {@code Effect}-returning helpers are direct style: they return values and throw {@code Eff.Failed} for
 *   typed failures. The protocol boundary ({@link #stream}) returns an {@code Effect}.
 * - Upstream {@code Definition.result} is an {@code Effect}; here it is a function that may throw {@code Eff.Failed}.
 */
public final class ResponsesHostedTools {
    private ResponsesHostedTools() {}

    /** Upstream {@code Definition}: the tool name and input for a completed hosted item, and an optional result. */
    public record Definition(
            String name,
            Function<Map<String, Object>, Object> input,
            Function<Map<String, Object>, ToolResultValue> result) {}

    /** Upstream {@code common}: hosted tools that several Responses providers report with the same item shape. */
    public static final Map<String, Definition> COMMON = commonDefinitions();

    private static Map<String, Definition> commonDefinitions() {
        Map<String, Definition> out = new LinkedHashMap<>();
        out.put("web_search_call", new Definition("web_search",
                item -> orEmptyObject(item.get("action")), null));
        out.put("file_search_call", new Definition("file_search",
                item -> obj("queries", orEmptyList(item.get("queries"))), null));
        out.put("code_interpreter_call", new Definition("code_interpreter",
                item -> obj("code", item.get("code"), "container_id", item.get("container_id")), null));
        out.put("mcp_call", new Definition("mcp",
                item -> obj("server_label", item.get("server_label"), "name", item.get("name"),
                        "arguments", item.get("arguments")), null));
        return out;
    }

    /** Upstream {@code isItem}: whether the output item is one of the hosted tools. */
    public static boolean isItem(Map<String, Object> item, Map<String, Definition> tools) {
        return item.get("type") instanceof String type && tools.containsKey(type);
    }

    /**
     * Upstream {@code override}: sees each normalized event first. It returns the step it handled, or null when the
     * event is not its own. It may throw {@code Eff.Failed}.
     */
    @FunctionalInterface
    public interface Override {
        OpenResponses.StepResult apply(OpenResponses.ParserState state, Map<String, Object> event);
    }

    /**
     * Upstream {@code stream}: the Responses stream that turns completed hosted tool items into a provider-executed tool
     * call and result. {@code override} may be null.
     */
    public static Protocol.ProtocolStream<Object, Rec, OpenResponses.ParserState> stream(
            OpenResponses.ProviderAdapter adapter, Map<String, Definition> tools, Override override) {
        BiFunction<OpenResponses.ParserState, Rec, Effect<Protocol.Step<OpenResponses.ParserState>, AIError>> step =
                (state, input) -> Eff.<Protocol.Step<OpenResponses.ParserState>, AIError>fn(() -> {
                    Map<String, Object> event = OpenResponses.normalize(state, input);
                    OpenResponses.StepResult handled = override == null ? null : override.apply(state, event);
                    if (handled != null) return toStep(handled);
                    if ("response.output_item.done".equals(event.get("type"))
                            && event.get("item") instanceof Map<?, ?> item
                            && isItem(castMap(item), tools)) {
                        return toStep(onDone(state, castMap(item), tools));
                    }
                    return toStep(OpenResponses.step(state, event));
                });
        return new Protocol.ProtocolStream<>(
                // Upstream `OpenResponses.protocol.stream.event`: frames are JSON text, decoded by `jsonEvent`.
                Protocol.jsonEvent(OpenResponses.Event),
                request -> OpenResponses.initial(request, adapter),
                step,
                input -> OpenResponses.terminal(input),
                null);
    }

    /**
     * Upstream {@code onDone}: a completed hosted tool item becomes a provider-executed tool call and its result.
     */
    public static OpenResponses.StepResult onDone(
            OpenResponses.ParserState state, Map<String, Object> item, Map<String, Definition> tools) {
        Definition tool = tools.get(item.get("type"));
        if (tool == null) return new OpenResponses.StepResult(state, List.of());
        Map<String, Object> metadata = obj("itemId", item.get("id"));
        Map<String, Map<String, Object>> nativeMeta = OpenResponses.nativeMetadata(state, metadata);
        String itemId = item.get("id") == null ? null : String.valueOf(item.get("id"));
        List<StreamEvent> events = new ArrayList<>();
        events.add(StreamEvent.toolCall(itemId, tool.name(), null, tool.input().apply(item), Boolean.TRUE, nativeMeta));
        events.add(StreamEvent.toolResult(itemId, tool.name(), null,
                tool.result() != null ? tool.result().apply(item) : fallbackResult(item),
                null, Boolean.TRUE, nativeMeta));
        OpenResponses.ParserState next = state.copy();
        next.lifecycle = opencode.ai.protocols.utils.Lifecycle.start(state.lifecycle);
        return new OpenResponses.StepResult(next, events);
    }

    /** Upstream default result: an error value when the item carries one, otherwise the item as JSON. */
    static ToolResultValue fallbackResult(Map<String, Object> item) {
        Object error = item.get("error");
        return error != null ? new ToolResultValue("error", error) : new ToolResultValue("json", item);
    }

    private static Protocol.Step<OpenResponses.ParserState> toStep(OpenResponses.StepResult result) {
        return new Protocol.Step<>(result.state(), result.events());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private static Object orEmptyObject(Object value) {
        return value == null ? new LinkedHashMap<String, Object>() : value;
    }

    private static List<Object> orEmptyList(Object value) {
        if (value == null) return List.of();
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) value;
        return list;
    }

    /** A JSON object from key/value pairs. Null values are kept, as JSON null. */
    static Map<String, Object> obj(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }
}
