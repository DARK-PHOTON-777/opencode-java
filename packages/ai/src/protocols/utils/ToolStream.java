package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/tool-stream.ts (`export * as ToolStream`).
//
// Sparse parser state keyed by the provider's stream-local tool identifier. This key is not the final tool-call id
// (`call_...`). It is the id/index the provider uses while streaming a partial call: OpenAI Chat / Anthropic / Bedrock
// use numeric content indexes, while OpenAI Responses uses string `item_id`s.
//
// Upstream `appendOrStart` / `append` / `appendExisting` return `AppendOutcome | AIError`; the Java side returns
// `Object` holding either an `AppendOutcome` or an `AIError`, and `isError` tests which.

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.protocols.Shared;
import opencode.ai.protocols.utils.PartialJson;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.StreamEvent;

public final class ToolStream {
    private ToolStream() {}

    /**
     * One pending streamed tool call. Providers emit the tool identity and JSON argument text across separate chunks;
     * `input` is the raw JSON string collected so far, not the parsed object. `providerExecuted` and `native` are
     * optional (null).
     */
    public record PendingTool(
            String id,
            String name,
            String namespace,
            String input,
            Boolean providerExecuted,
            Map<String, Map<String, Object>> native_) {}

    /** Result of adding argument text to one pending tool call. */
    public record AppendOutcome<K>(Map<K, PendingTool> tools, PendingTool tool, List<StreamEvent> events) {}

    /** Result of finalizing pending tool calls. */
    public record FinishResult<K>(Map<K, PendingTool> tools, List<StreamEvent> events) {}

    /** Create empty accumulator state for one provider stream. */
    public static <K> Map<K, PendingTool> empty() {
        return new LinkedHashMap<>();
    }

    private static <K> Map<K, PendingTool> withTool(Map<K, PendingTool> tools, K key, PendingTool tool) {
        Map<K, PendingTool> next = new LinkedHashMap<>(tools);
        next.put(key, tool);
        return next;
    }

    private static <K> Map<K, PendingTool> withoutTool(Map<K, PendingTool> tools, K key) {
        Map<K, PendingTool> next = new LinkedHashMap<>(tools);
        next.remove(key);
        return next;
    }

    /**
     * Values in JS `Object.values` order: integer-like keys ascending first, then the others in insertion order.
     */
    static <K> List<PendingTool> orderedValues(Map<K, PendingTool> tools) {
        List<Map.Entry<K, PendingTool>> numeric = new ArrayList<>();
        List<PendingTool> rest = new ArrayList<>();
        for (Map.Entry<K, PendingTool> e : tools.entrySet()) {
            if (e.getValue() == null) continue;
            if (integerKey(e.getKey()) != null) numeric.add(e);
            else rest.add(e.getValue());
        }
        numeric.sort((a, b) -> Long.compare(integerKey(a.getKey()), integerKey(b.getKey())));
        List<PendingTool> out = new ArrayList<>();
        for (Map.Entry<K, PendingTool> e : numeric) out.add(e.getValue());
        out.addAll(rest);
        return out;
    }

    private static Long integerKey(Object key) {
        if (key instanceof Integer || key instanceof Long) return ((Number) key).longValue();
        if (key instanceof String s && s.matches("0|[1-9][0-9]*")) return Long.parseLong(s);
        return null;
    }

    private static StreamEvent inputStart(PendingTool tool) {
        return StreamEvent.toolInputStart(tool.id(), tool.name(), tool.namespace(),
                Boolean.TRUE.equals(tool.providerExecuted()) ? Boolean.TRUE : null, tool.native_());
    }

    private static StreamEvent inputDelta(PendingTool tool, String text) {
        return StreamEvent.toolInputDelta(tool.id(), tool.name(), tool.namespace(), text, partialInput(tool.input()));
    }

    /** Partial parse of the accumulated raw JSON; an unparsable value defaults to an empty object. */
    private static Object partialInput(String raw) {
        try {
            return PartialJson.parse(raw);
        } catch (RuntimeException ex) {
            return new LinkedHashMap<String, Object>();
        }
    }

    private static Effect<StreamEvent, AIError> toolCall(String route, PendingTool tool, String inputOverride) {
        String raw = inputOverride != null ? inputOverride : tool.input();
        return Shared.parseToolInput(route, tool.name(), raw)
                .map(input -> (StreamEvent) StreamEvent.toolCall(tool.id(), tool.name(), tool.namespace(), input,
                        Boolean.TRUE.equals(tool.providerExecuted()) ? Boolean.TRUE : null, tool.native_()))
                .catchAll(error -> Boolean.TRUE.equals(tool.providerExecuted())
                        ? Effect.<StreamEvent, AIError>fail(error)
                        : Effect.<StreamEvent, AIError>succeed(
                                StreamEvent.toolInputError(tool.id(), tool.name(), tool.namespace(), raw)));
    }

    private static List<StreamEvent> finishEvents(PendingTool tool, StreamEvent event) {
        List<StreamEvent> out = new ArrayList<>();
        out.add(StreamEvent.toolInputEnd(tool.id(), tool.name(), tool.namespace(), tool.native_()));
        out.add(event);
        return out;
    }

    /** Store the updated tool and produce the optional public delta event. */
    private static <K> AppendOutcome<K> appendTool(Map<K, PendingTool> tools, K key, PendingTool tool, String text) {
        List<StreamEvent> events = new ArrayList<>();
        if (tools.get(key) == null) events.add(inputStart(tool));
        if (text.length() > 0) events.add(inputDelta(tool, text));
        return new AppendOutcome<>(withTool(tools, key, tool), tool, events);
    }

    public static boolean isError(Object result) {
        return result instanceof AIError;
    }

    /**
     * Register a tool call whose start event arrived before any argument deltas. Used by Anthropic
     * `content_block_start`, Bedrock `contentBlockStart`, and OpenAI Responses `response.output_item.added`.
     * A null `input` means "".
     */
    public static <K> Map<K, PendingTool> start(Map<K, PendingTool> tools, K key, PendingTool tool) {
        String input = tool.input() == null ? "" : tool.input();
        return withTool(tools, key, new PendingTool(tool.id(), tool.name(), tool.namespace(), input,
                tool.providerExecuted(), tool.native_()));
    }

    /**
     * Append a streamed argument delta, starting the tool if this provider encodes identity on the first delta
     * instead of a separate start event. OpenAI Chat has this shape: `tool_calls[].index` is the stream key, and
     * `id` / `name` may only appear on the first delta for that index.
     * Returns an {@link AppendOutcome} or an {@link AIError}.
     */
    public static <K> Object appendOrStart(String route, Map<K, PendingTool> tools, K key, Delta delta,
            String missingToolMessage) {
        PendingTool current = tools.get(key);
        String id = current != null ? current.id() : delta.id();
        String name = current != null ? current.name() : delta.name();
        if (id == null || id.isEmpty() || name == null || name.isEmpty())
            return Shared.eventError(route, missingToolMessage, null, null);
        Map<String, Map<String, Object>> native_ = current != null && current.native_() != null ? current.native_() : delta.native_();
        PendingTool tool = new PendingTool(
                id,
                name,
                current != null ? current.namespace() : null,
                (current != null ? current.input() : "") + delta.text(),
                current != null ? current.providerExecuted() : null,
                native_);
        if (current != null && delta.text().isEmpty() && current.id().equals(id) && current.name().equals(name))
            return new AppendOutcome<>(tools, current, List.of());
        return appendTool(tools, key, tool, delta.text());
    }

    /** Argument delta for {@link #appendOrStart}; `id`, `name` and `native_` may be null. */
    public record Delta(String id, String name, String text, Map<String, Map<String, Object>> native_) {}

    /**
     * Append argument text to a started tool. Returns null when no tool is open under `key`, for protocols that ignore
     * deltas without a matching block.
     */
    public static <K> AppendOutcome<K> append(Map<K, PendingTool> tools, K key, String text) {
        PendingTool current = tools.get(key);
        if (current == null) return null;
        if (text.isEmpty()) return new AppendOutcome<>(tools, current, List.of());
        return appendTool(tools, key, new PendingTool(current.id(), current.name(), current.namespace(),
                current.input() + text, current.providerExecuted(), current.native_()), text);
    }

    /**
     * Append argument text to a tool that must already have been started. Returns an {@link AppendOutcome} or an
     * {@link AIError} when the provider skipped the tool start.
     */
    public static <K> Object appendExisting(String route, Map<K, PendingTool> tools, K key, String text,
            String missingToolMessage) {
        AppendOutcome<K> outcome = append(tools, key, text);
        return outcome != null ? outcome : Shared.eventError(route, missingToolMessage, null, null);
    }

    /**
     * Finalize one pending tool call: parse the accumulated raw JSON, remove it from state, and reject malformed local
     * arguments without repairing them. Missing keys are a no-op. Pass `input` when the provider sends an
     * authoritative final input string (the final value wins).
     */
    public static <K> Effect<FinishResult<K>, AIError> finish(String route, Map<K, PendingTool> tools, K key,
            String input) {
        return Eff.fn(() -> {
            PendingTool tool = tools.get(key);
            if (tool == null) return new FinishResult<K>(tools, List.of());
            StreamEvent event = Eff.await(toolCall(route, tool, input));
            return new FinishResult<K>(withoutTool(tools, key), finishEvents(tool, event));
        });
    }

    public static <K> Effect<FinishResult<K>, AIError> finish(String route, Map<K, PendingTool> tools, K key) {
        return finish(route, tools, key, null);
    }

    /**
     * Finalize every pending tool call at once. OpenAI Chat has this shape: it does not emit per-tool stop events, so
     * all accumulated calls finish independently when the choice receives a terminal `finish_reason`.
     */
    public static <K> Effect<FinishResult<K>, AIError> finishAll(String route, Map<K, PendingTool> tools) {
        return Eff.fn(() -> {
            List<PendingTool> pending = orderedValues(tools);
            List<StreamEvent> events = new ArrayList<>();
            for (PendingTool tool : pending) {
                StreamEvent event = Eff.await(toolCall(route, tool, null));
                events.addAll(finishEvents(tool, event));
            }
            return new FinishResult<K>(empty(), events);
        });
    }
}
