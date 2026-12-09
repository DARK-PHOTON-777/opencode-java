package opencode.ai.schema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import opencode.ai.Media;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.CompactionPart;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Tools.ToolOutput;
import opencode.ai.schema.Tools.ToolResultValue;
import opencode.schema.LLM;

/**
 * Upstream {@code ai/src/schema/events.ts}.
 *
 * <p>Holds the usage model ({@link Usage}), the stream-event union ({@link StreamEvent}; the TS
 * {@code Schema.toTaggedUnion("type")} members are records keyed by {@link StreamEvent#type()}), the completed
 * response ({@link LLMResponse}, with its {@code Output} view as {@link LLMOutput}), and the internal
 * {@link ResponseFold} reducer.
 *
 * <p>Conventions: optional TS fields are nullable; {@code native} is the {@code NativeMetadata} map
 * ({@code Map<String, Map<String, Object>>}); numbers are {@code Double} (usage) or {@code int} (indexes). Upstream
 * {@code Schema.Struct} values are represented by these records; their JSON key names are unchanged. The TS
 * {@code StreamEvent.*} factories are the static methods on {@link StreamEvent}.
 */
public final class Events {
    private Events() {}

    /** Upstream {@code export const FinishReason = LLM.FinishReason} (a string literal union). */
    public static final Object FinishReason = LLM.FinishReason;

    /** Builds an assistant message from its content parts (TS {@code Message.assistant(content)}). */
    static AssistantMessage assistantMessage(List<ContentPart> content) {
        return (AssistantMessage) Message.assistant(content);
    }

    public record ImageMeter(Double tokens, Double images, Double megapixels) {}

    public record AudioMeter(Double tokens, Double seconds) {}

    public record VideoMeter(Double tokens, Double seconds) {}

    public record ImageUsage(ImageMeter input, ImageMeter output) {}

    public record AudioUsage(AudioMeter input, AudioMeter output) {}

    public record VideoUsage(VideoMeter input, VideoMeter output) {}

    public record Experimental(Double inputCharacters, Double planCredits) {}

    /** TS {@code cost}: {@code source} is {@code "provider"} or {@code "estimate"}. */
    public record Cost(double usd, String source) {}

    /**
     * Token usage reported by an LLM provider (TS {@code class Usage}). Inclusive totals: {@code inputTokens} includes
     * cached reads and writes; {@code outputTokens} includes reasoning. The non-overlapping breakdown fields are each
     * independently meaningful. Every field holds only provider-reported values; {@code native} keeps the raw payload.
     */
    public record Usage(
            /** Effective input size of the final message iteration, when reported; not billed totals. */
            Double contextTokens,
            Double inputTokens,
            Double outputTokens,
            Double nonCachedInputTokens,
            Double cacheReadInputTokens,
            Double cacheWriteInputTokens,
            Double reasoningTokens,
            Double totalTokens,
            /** Web searches the provider ran with its built-in search tool for this request. */
            Double webSearches,
            ImageUsage image,
            AudioUsage audio,
            VideoUsage video,
            /** Units whose place in {@code Usage} may still change. */
            Experimental experimental,
            /** What the call cost in USD; null when neither the provider nor the model cost is known. */
            Cost cost,
            Map<String, Map<String, Object>> native_) {

        /**
         * Non-reasoning output tokens: {@code outputTokens} minus {@code reasoningTokens}, clamped to zero. The one place
         * subtraction happens in this contract.
         */
        public static double visibleOutputTokens(Usage usage) {
            double output = usage.outputTokens() == null ? 0 : usage.outputTokens();
            double reasoning = usage.reasoningTokens() == null ? 0 : usage.reasoningTokens();
            return Math.max(0, output - reasoning);
        }

        /** TS {@code Usage.make(input)}: a Usage passes through unchanged. */
        public static Usage make(Usage input) {
            return input;
        }
    }

    /** A replacement context window, not an assistant message to append to prior history. */
    public record CompactionResponse(List<Message> replacement, Usage usage) {}

    /** A checkpoint only; the checkpoint must carry non-empty encrypted compaction content. */
    public record CompactionCheckpointResponse(CompactionPart checkpoint, String responseID, Usage usage) {
        public CompactionCheckpointResponse {
            if (checkpoint == null || checkpoint.encrypted() == null || checkpoint.encrypted().isEmpty()) {
                throw new IllegalArgumentException("A checkpoint response requires encrypted compaction content");
            }
            if (responseID == null || responseID.isBlank()) {
                throw new IllegalArgumentException("responseID must match /\\S/");
            }
        }
    }

    /** TS {@code FinishDetails}: the normalized reason, the provider's detail and raw finish reason. Nullable = undefined. */
    public record FinishDetails(String reason, String detail, String raw) {}

    /** TS {@code TextResponse}: the result of one model call. */
    public record TextResponse(AssistantMessage message, Usage usage, FinishDetails finish) {}

    /**
     * TS {@code type StreamEvent} union. Every member has a {@code type} discriminator and an optional {@code native}
     * payload. {@code CompactionPart} (type {@code compaction}) is also a member; it implements this interface.
     */
    public interface StreamEvent {
        String type();

        /** TS {@code StreamEvent.compaction}: a compaction part as a stream event (see {@link CompactionEvent}). */
        static CompactionEvent compaction(CompactionPart part) {
            return new CompactionEvent(part);
        }

        static StepStart stepStart(int index) {
            return new StepStart(index);
        }

        static TextStart textStart(String id, Map<String, Map<String, Object>> native_) {
            return new TextStart(id, native_);
        }

        static TextDelta textDelta(String id, String text, Map<String, Map<String, Object>> native_) {
            return new TextDelta(id, text, native_);
        }

        static TextEnd textEnd(String id, String text, Map<String, Map<String, Object>> native_) {
            return new TextEnd(id, text, native_);
        }

        static ReasoningStart reasoningStart(String id, Map<String, Map<String, Object>> native_) {
            return new ReasoningStart(id, native_);
        }

        static ReasoningDelta reasoningDelta(String id, String text, Map<String, Map<String, Object>> native_) {
            return new ReasoningDelta(id, text, native_);
        }

        static ReasoningEnd reasoningEnd(String id, String text, Map<String, Map<String, Object>> native_) {
            return new ReasoningEnd(id, text, native_);
        }

        static ToolInputStart toolInputStart(String id, String name, String namespace, Boolean providerExecuted,
                Map<String, Map<String, Object>> native_) {
            return new ToolInputStart(id, name, namespace, providerExecuted, native_);
        }

        static ToolInputDelta toolInputDelta(String id, String name, String namespace, String text, Object input) {
            return new ToolInputDelta(id, name, namespace, text, input);
        }

        static ToolInputEnd toolInputEnd(String id, String name, String namespace,
                Map<String, Map<String, Object>> native_) {
            return new ToolInputEnd(id, name, namespace, native_);
        }

        static ToolInputError toolInputError(String id, String name, String namespace, String raw) {
            return new ToolInputError(id, name, namespace, raw);
        }

        static ToolCall toolCall(String id, String name, String namespace, Object input, Boolean providerExecuted,
                Map<String, Map<String, Object>> native_) {
            return new ToolCall(id, name, namespace, input, providerExecuted, native_);
        }

        static ToolResult toolResult(String id, String name, String namespace, ToolResultValue result,
                ToolOutput output, Boolean providerExecuted, Map<String, Map<String, Object>> native_) {
            return new ToolResult(id, name, namespace, result,
                    output == null ? null : ToolOutput.make(output.structured(), output.content()),
                    providerExecuted, native_);
        }

        static MediaEvent media(Media.Asset media, Map<String, Map<String, Object>> native_) {
            return new MediaEvent(media, native_);
        }

        static StepFinish stepFinish(int index, FinishDetails finish, Usage usage,
                Map<String, Map<String, Object>> native_) {
            return new StepFinish(index, finish.reason(), finish.detail(), finish.raw(),
                    usage == null ? null : Usage.make(usage), native_);
        }

        static Finish finish(FinishDetails finish, Usage usage, AssistantMessage message,
                Map<String, Map<String, Object>> native_) {
            return new Finish(finish.reason(), finish.detail(), finish.raw(),
                    usage == null ? null : Usage.make(usage), message, native_);
        }

        static RawEvent raw(Object data) {
            return new RawEvent(data);
        }
    }

    /**
     * The TS {@code CompactionPart} member of the {@code StreamEvent} union. The Java {@code CompactionPart} is a
     * {@code ContentPart} (sealed in Messages), so it is carried by this wrapper, whose {@code type()} is
     * {@code "compaction"}.
     */
    public record CompactionEvent(CompactionPart part) implements StreamEvent {
        @Override
        public String type() { return "compaction"; }
    }

    public record StepStart(int index) implements StreamEvent {
        @Override
        public String type() { return "step-start"; }
    }

    public record TextStart(String id, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "text-start"; }
    }

    public record TextDelta(String id, String text, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "text-delta"; }
    }

    /** {@code text} is the authoritative complete value; it replaces accumulated deltas when present. */
    public record TextEnd(String id, String text, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "text-end"; }
    }

    public record ReasoningStart(String id, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "reasoning-start"; }
    }

    public record ReasoningDelta(String id, String text, Map<String, Map<String, Object>> native_)
            implements StreamEvent {
        @Override
        public String type() { return "reasoning-delta"; }
    }

    /** {@code text} is the authoritative complete value; it replaces accumulated deltas when present. */
    public record ReasoningEnd(String id, String text, Map<String, Map<String, Object>> native_)
            implements StreamEvent {
        @Override
        public String type() { return "reasoning-end"; }
    }

    public record ToolInputStart(String id, String name, String namespace, Boolean providerExecuted,
            Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "tool-input-start"; }
    }

    /** {@code input} is the best-effort parse of all input fragments received through this delta. */
    public record ToolInputDelta(String id, String name, String namespace, String text, Object input)
            implements StreamEvent {
        @Override
        public String type() { return "tool-input-delta"; }
    }

    public record ToolInputEnd(String id, String name, String namespace, Map<String, Map<String, Object>> native_)
            implements StreamEvent {
        @Override
        public String type() { return "tool-input-end"; }
    }

    /** A local tool call whose final input could not be decoded. */
    public record ToolInputError(String id, String name, String namespace, String raw) implements StreamEvent {
        @Override
        public String type() { return "tool-input-error"; }
    }

    public record ToolCall(String id, String name, String namespace, Object input, Boolean providerExecuted,
            Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "tool-call"; }
    }

    public record ToolResult(String id, String name, String namespace, ToolResultValue result, ToolOutput output,
            Boolean providerExecuted, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "tool-result"; }
    }

    public record StepFinish(int index, String reason, String detail, String raw, Usage usage,
            Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "step-finish"; }
    }

    public record Finish(String reason, String detail, String raw, Usage usage, AssistantMessage message,
            Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "finish"; }
    }

    /** A generated media asset emitted by the model as first-class output rather than a tool result. */
    public record MediaEvent(Media.Asset media, Map<String, Map<String, Object>> native_) implements StreamEvent {
        @Override
        public String type() { return "media"; }
    }

    /** One provider frame as received, emitted before parsed events when the request sets {@code includeRaw}. */
    public record RawEvent(Object data) implements StreamEvent {
        @Override
        public String type() { return "raw"; }
    }

    /** TS {@code type TextResponse}-style fold output: the completed assistant message, usage and finish. */
    public static TextResponse textResponse(AssistantMessage message, Usage usage, FinishDetails finish) {
        return new TextResponse(message, usage, finish);
    }

    // ------------------------------------------------------------------------------------------------ fragments

    /** Joins deltas per fragment; an authoritative end value replaces that fragment's accumulated deltas. */
    private static String joinFragments(List<StreamEvent> events,
            Function<StreamEvent, String[]> delta, Function<StreamEvent, String[]> end) {
        List<String> order = new ArrayList<>();
        Map<String, String> parts = new LinkedHashMap<>();
        for (StreamEvent event : events) {
            String[] d = delta.apply(event);
            if (d != null) {
                if (!parts.containsKey(d[0])) order.add(d[0]);
                parts.put(d[0], parts.getOrDefault(d[0], "") + d[1]);
            }
            String[] e = end.apply(event);
            if (e != null && e[1] != null) {
                if (!parts.containsKey(e[0])) order.add(e[0]);
                parts.put(e[0], e[1]);
            }
        }
        StringBuilder out = new StringBuilder();
        for (String id : order) out.append(parts.get(id));
        return out.toString();
    }

    private static String[] pair(String id, String text) {
        return new String[] {id, text};
    }

    static String responseText(List<StreamEvent> events) {
        return joinFragments(events,
                e -> e instanceof TextDelta d ? pair(d.id(), d.text()) : null,
                e -> e instanceof TextEnd t ? pair(t.id(), t.text()) : null);
    }

    static String responseReasoning(List<StreamEvent> events) {
        return joinFragments(events,
                e -> e instanceof ReasoningDelta d ? pair(d.id(), d.text()) : null,
                e -> e instanceof ReasoningEnd t ? pair(t.id(), t.text()) : null);
    }

    /** The usage carried by a usage-bearing event, or null for events without one. */
    static Usage usageOf(StreamEvent event) {
        if (event instanceof StepFinish s) return s.usage();
        if (event instanceof Finish f) return f.usage();
        return null;
    }

    static Usage responseUsage(List<StreamEvent> events) {
        Usage usage = null;
        for (StreamEvent event : events) {
            Usage u = usageOf(event);
            if (u != null) usage = u;
        }
        return usage;
    }

    // ------------------------------------------------------------------------------------------------ response

    /**
     * TS {@code LLMResponse.Output} ({@code LLMResponse | {events, usage?}}): the view that the {@code LLMResponse}
     * helpers accept. Top-level here because a record cannot implement an interface nested in itself.
     */
    public interface LLMOutput {
        List<StreamEvent> events();

        Usage usage();
    }

    /** The {@code {events, usage?}} branch of TS {@code LLMResponse.Output}. */
    public record EventsOutput(List<StreamEvent> events, Usage usage) implements LLMOutput {}

    /** TS {@code class LLMResponse}: a completed response with its assistant message and the events it came from. */
    public record LLMResponse(AssistantMessage message, List<StreamEvent> events, Usage usage, FinishDetails finish)
            implements LLMOutput {

        /** Concatenated assistant text; each fragment's {@code text-end} value replaces its deltas when present. */
        public String text() {
            return responseText(events);
        }

        /** Concatenated reasoning text. */
        public String reasoning() {
            return responseReasoning(events);
        }

        /** Completed tool calls emitted by the provider. */
        public List<StreamEvent> toolCalls() {
            return events.stream().filter(e -> e instanceof ToolCall).toList();
        }

        /** Assemble a response from a collected event list, or null if it has no terminal finish. */
        public static LLMResponse fromEvents(List<StreamEvent> events) {
            ResponseFold.State state = ResponseFold.empty();
            for (StreamEvent event : events) state = ResponseFold.reduce(state, event);
            return ResponseFold.complete(state);
        }

        /** Concatenate assistant text from a response or collected event list. */
        public static String text(LLMOutput response) {
            return responseText(response.events());
        }

        /** Return response usage, falling back to the latest usage-bearing event. */
        public static Usage usage(LLMOutput response) {
            return response.usage() != null ? response.usage() : responseUsage(response.events());
        }

        /** Return completed tool calls from a response or collected event list. */
        public static List<StreamEvent> toolCalls(LLMOutput response) {
            return response.events().stream().filter(e -> e instanceof ToolCall).toList();
        }

        /** Concatenate reasoning text from a response or collected event list. */
        public static String reasoning(LLMOutput response) {
            return responseReasoning(response.events());
        }
    }

    // ------------------------------------------------------------------------------------------------ fold

    /** Content fragment bookkeeping: index into the message content plus the accumulated text. */
    record ContentAssembly(int contentIndex, String text, Map<String, Map<String, Object>> native_) {}

    /** Tool-input fragment bookkeeping. */
    record ToolInputAssembly(String name, String namespace, String text, Map<String, Map<String, Object>> native_) {}

    /**
     * TS {@code export namespace ResponseFold} (internal fold that assembles one provider attempt). A state has a single
     * owner: {@code reduce} appends to the events buffer in place, so earlier states must not be reused.
     */
    public static final class ResponseFold {
        private ResponseFold() {}

        /** The fold state (TS {@code ResponseState}). Mutated in place by {@link #reduce}. */
        public static final class State {
            final List<StreamEvent> events = new ArrayList<>();
            AssistantMessage message = assistantMessage(List.of());
            Usage usage;
            FinishDetails finish;
            final Map<String, ContentAssembly> textParts = new LinkedHashMap<>();
            final Map<String, ContentAssembly> reasoningParts = new LinkedHashMap<>();
            final Map<String, ToolInputAssembly> toolInputs = new LinkedHashMap<>();

            /** The assistant message folded so far (upstream {@code step.message}); read by {@code Loop.collect}. */
            public AssistantMessage message() {
                return message;
            }

            /** The events folded so far, in order (upstream {@code step.events}). */
            public List<StreamEvent> events() {
                return events;
            }

            /** The usage folded so far (upstream {@code step.usage}). */
            public Usage usage() {
                return usage;
            }
        }

        /** TS {@code ResponseFold.finish}: the finish details of a finish or step-finish event. */
        public static FinishDetails finish(FinishDetails event) {
            return new FinishDetails(event.reason(), event.detail(), event.raw());
        }

        /** Initial state with a fresh events buffer. */
        public static State empty() {
            return new State();
        }

        /** Fold one provider-neutral event into the state. */
        public static State reduce(State state, StreamEvent event) {
            if (event instanceof RawEvent) return state;
            appendEvent(state, event);
            return switch (event) {
                case CompactionEvent c -> appendContent(state, c.part());
                case TextStart e -> ensureContent(state, "text", e.id(), e.native_());
                case TextDelta e -> reduceContentDelta(state, "text", e.id(), e.text(), e.native_());
                case TextEnd e -> reduceContentEnd(state, "text", e.id(), e.text(), e.native_());
                case ReasoningStart e -> ensureContent(state, "reasoning", e.id(), e.native_());
                case ReasoningDelta e -> reduceContentDelta(state, "reasoning", e.id(), e.text(), e.native_());
                case ReasoningEnd e -> reduceContentEnd(state, "reasoning", e.id(), e.text(), e.native_());
                case ToolInputStart e -> reduceToolInputStart(state, e);
                case ToolInputDelta e -> reduceToolInputDelta(state, e);
                case ToolInputEnd e -> reduceToolInputEnd(state, e);
                case ToolInputError e -> {
                    state.toolInputs.remove(e.id());
                    yield state;
                }
                case ToolCall e -> reduceToolCall(state, e);
                case ToolResult e -> appendContent(state, toolResultContent(e));
                case MediaEvent e -> appendContent(state, new Messages.MediaPart("media", e.media(), null, null, e.native_()));
                default -> state;
            };
        }

        /** Return a completed response only after the terminal finish; the response gets its own copy of the events. */
        public static LLMResponse complete(State state) {
            if (state.finish == null) return null;
            return new LLMResponse(state.message, new ArrayList<>(state.events), state.usage, state.finish);
        }

        /** The {@link TextResponse} for a call, as {@code generate} returns it. */
        public static TextResponse result(AssistantMessage message, Usage usage, FinishDetails finish) {
            return new TextResponse(message, usage, finish);
        }

        /** Output that arrived before a failure, or null if only {@code step-start} did; unfinished reports {@code error}. */
        public static TextResponse partial(State state) {
            boolean onlyStepStarts = state.events.stream().allMatch(e -> e instanceof StepStart);
            if (onlyStepStarts) return null;
            FinishDetails finish = state.finish != null ? state.finish : new FinishDetails("error", null, null);
            return result(state.message, state.usage, finish);
        }

        // -------------------------------------------------------------------------------- internals

        private static void appendEvent(State state, StreamEvent event) {
            state.events.add(event);
            if (event instanceof Finish f) {
                state.usage = f.usage() != null ? f.usage() : state.usage;
                state.finish = new FinishDetails(f.reason(), f.detail(), f.raw());
                return;
            }
            Usage u = usageOf(event);
            if (u != null) state.usage = u;
        }

        private static Map<String, ContentAssembly> contentParts(State state, String type) {
            return "text".equals(type) ? state.textParts : state.reasoningParts;
        }

        private static ContentPart contentPart(String type, String text, Map<String, Map<String, Object>> native_) {
            return "text".equals(type)
                    ? new Messages.TextPart("text", text, null, native_)
                    : new Messages.ReasoningPart("reasoning", text, null, null, native_);
        }

        private static void contentWith(State state, List<ContentPart> content) {
            state.message = assistantMessage(content);
        }

        private static State appendContent(State state, ContentPart part) {
            List<ContentPart> content = new ArrayList<>(state.message.content());
            content.add(part);
            contentWith(state, content);
            return state;
        }

        private static State replaceContent(State state, int index, ContentPart part) {
            List<ContentPart> content = new ArrayList<>(state.message.content());
            content.set(index, part);
            contentWith(state, content);
            return state;
        }

        private static State ensureContent(State state, String type, String id,
                Map<String, Map<String, Object>> native_) {
            Map<String, ContentAssembly> parts = contentParts(state, type);
            if (parts.containsKey(id)) return state;
            int index = state.message.content().size();
            appendContent(state, contentPart(type, "", native_));
            parts.put(id, new ContentAssembly(index, "", native_));
            return state;
        }

        private static State reduceContentDelta(State state, String type, String id, String deltaText,
                Map<String, Map<String, Object>> native_) {
            ensureContent(state, type, id, native_);
            Map<String, ContentAssembly> parts = contentParts(state, type);
            ContentAssembly current = parts.get(id);
            if (current == null) return state;
            String text = current.text() + deltaText;
            Map<String, Map<String, Object>> merged = native_ != null ? native_ : current.native_();
            replaceContent(state, current.contentIndex(), contentPart(type, text, merged));
            parts.put(id, new ContentAssembly(current.contentIndex(), text, merged));
            return state;
        }

        private static State reduceContentEnd(State state, String type, String id, String endText,
                Map<String, Map<String, Object>> native_) {
            // An end that carries the final text still counts when no start or delta came before it.
            if (endText != null) ensureContent(state, type, id, native_);
            Map<String, ContentAssembly> parts = contentParts(state, type);
            ContentAssembly current = parts.get(id);
            if (current == null) return state;
            String text = endText != null ? endText : current.text();
            Map<String, Map<String, Object>> merged = native_ != null ? native_ : current.native_();
            replaceContent(state, current.contentIndex(), contentPart(type, text, merged));
            parts.put(id, new ContentAssembly(current.contentIndex(), text, merged));
            return state;
        }

        private static State reduceToolInputStart(State state, ToolInputStart event) {
            state.toolInputs.put(event.id(), new ToolInputAssembly(event.name(), event.namespace(), "", event.native_()));
            return state;
        }

        private static State reduceToolInputDelta(State state, ToolInputDelta event) {
            ToolInputAssembly current = state.toolInputs.getOrDefault(event.id(),
                    new ToolInputAssembly(event.name(), event.namespace(), "", null));
            state.toolInputs.put(event.id(),
                    new ToolInputAssembly(current.name(), current.namespace(), current.text() + event.text(),
                            current.native_()));
            return state;
        }

        private static State reduceToolInputEnd(State state, ToolInputEnd event) {
            ToolInputAssembly current = state.toolInputs.getOrDefault(event.id(),
                    new ToolInputAssembly(event.name(), event.namespace(), "", null));
            state.toolInputs.put(event.id(), new ToolInputAssembly(event.name(), event.namespace(), current.text(),
                    event.native_() != null ? event.native_() : current.native_()));
            return state;
        }

        private static ContentPart toolResultContent(ToolResult event) {
            return new Messages.ToolResultPart("tool-result", event.id(), event.name(), event.namespace(),
                    event.result(), event.providerExecuted(), null, event.native_());
        }

        private static State reduceToolCall(State state, ToolCall event) {
            ContentPart part = new Messages.ToolCallPart("tool-call", event.id(), event.name(), event.namespace(),
                    event.input(), event.providerExecuted(), null, event.native_());
            appendContent(state, part);
            state.toolInputs.remove(event.id());
            return state;
        }
    }
}
