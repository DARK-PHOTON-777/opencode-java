package opencode.ai.schema;

import effect4j.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.Media;
import opencode.ai.schema.Options.CacheHint;
import opencode.ai.schema.Options.LanguageModelCompatibility;
import opencode.ai.schema.Tools.ToolChanges;
import opencode.ai.schema.Tools.ToolChangesInput;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolResultValue;

/**
 * Upstream {@code ai/src/schema/messages.ts}. Also re-exports {@link Tools} ({@code export * from "./tools.js"}).
 *
 * Tagged unions become sealed interfaces ({@link ContentPart}, {@link Message}) over records. Each record carries its
 * {@code type} / {@code role} discriminator as a component, so JSON keys match upstream. Constructor helpers such as
 * {@code TextPart.make} are static methods on the record. The deprecated {@code providerMetadata} key is accepted by
 * the {@code *Input} records and by the {@code make} helpers, and always moved to {@code native}, which wins when set.
 * Parts built directly through the canonical record constructor do not carry {@code providerMetadata}.
 * Codec-level {@code Schema} wrappers are not emitted; {@code CompactionPart.make} validates its refine.
 * {@code MediaPart.media} is the sibling {@code opencode.ai.Media.Asset}; media inputs are {@code Media.Input} values.
 */
public final class Messages {
    private Messages() {}

    /** Message role: system, user, assistant or tool. */
    public static final Schema<Object> MessageRole = Schema.literals(List.of("system", "user", "assistant", "tool"));

    /** Upstream {@code withNative}: prefers {@code native}, falling back to the deprecated {@code providerMetadata}. */
    static Map<String, Map<String, Object>> nativeOf(Map<String, Map<String, Object>> nativeValue, Map<String, Map<String, Object>> providerMetadata) {
        return nativeValue != null ? nativeValue : providerMetadata;
    }

    // ---------------------------------------------------------------- parts

    /** System text part. */
    public record SystemPart(String type, String text, CacheHint cache, Map<String, Object> metadata) {
        public static SystemPart make(String text) {
            return new SystemPart("text", text, null, null);
        }

        public static SystemPart make(String text, CacheHint cache, Map<String, Object> metadata) {
            return new SystemPart("text", text, cache, metadata);
        }
    }

    /** Text content part. */
    public record TextPart(String type, String text, CacheHint cache, Map<String, Map<String, Object>> native_) implements ContentPart {
        public static TextPart make(String text) {
            return new TextPart("text", text, null, null);
        }

        public static TextPart make(String text, CacheHint cache, Map<String, Map<String, Object>> nativeValue, Map<String, Map<String, Object>> providerMetadata) {
            return new TextPart("text", text, cache, nativeOf(nativeValue, providerMetadata));
        }
    }

    /** Media content part input: {@code media} may be plain data, with {@code mediaType} naming its type. */
    public record MediaPartInput(
            String type,
            Object media,
            String mediaType,
            String filename,
            CacheHint cache,
            Map<String, Map<String, Object>> native_,
            Map<String, Map<String, Object>> providerMetadata) {}

    /** Media content part. */
    public record MediaPart(
            String type, Media.Asset media, String filename, CacheHint cache, Map<String, Map<String, Object>> native_) implements ContentPart {

        /** Upstream {@code mediaPart(input)}: moves {@code providerMetadata} to {@code native} and normalizes the media. */
        public static MediaPart make(MediaPartInput input) {
            return new MediaPart("media", Media.make(input.media(), input.mediaType()), input.filename(), input.cache(),
                    nativeOf(input.native_(), input.providerMetadata()));
        }

        public static MediaPart make(Object media, String filename, CacheHint cache, Map<String, Map<String, Object>> nativeValue) {
            return make(new MediaPartInput("media", media, null, filename, cache, nativeValue, null));
        }
    }

    /** Tool call input for {@link ToolCallPart#make}. */
    public record ToolCallPartInput(
            String id,
            String name,
            String namespace,
            Object input,
            Boolean providerExecuted,
            CacheHint cache,
            Map<String, Map<String, Object>> native_,
            Map<String, Map<String, Object>> providerMetadata) {}

    /** A model's request to run a tool. */
    public record ToolCallPart(
            String type,
            String id,
            String name,
            String namespace,
            Object input,
            Boolean providerExecuted,
            CacheHint cache,
            Map<String, Map<String, Object>> native_) implements ContentPart {

        public static ToolCallPart make(ToolCallPartInput input) {
            return new ToolCallPart("tool-call", input.id(), input.name(), input.namespace(), input.input(),
                    input.providerExecuted(), input.cache(), nativeOf(input.native_(), input.providerMetadata()));
        }
    }

    /** Tool result input for {@link ToolResultPart#make}; {@code result} is wrapped with {@code resultType} (default json). */
    public record ToolResultPartInput(
            String id,
            String name,
            String namespace,
            Object result,
            String resultType,
            Boolean providerExecuted,
            CacheHint cache,
            Map<String, Map<String, Object>> native_,
            Map<String, Map<String, Object>> providerMetadata) {}

    /** A tool's result, matched to its call by {@code id}. */
    public record ToolResultPart(
            String type,
            String id,
            String name,
            String namespace,
            ToolResultValue result,
            Boolean providerExecuted,
            CacheHint cache,
            Map<String, Map<String, Object>> native_) implements ContentPart {

        public static ToolResultPart make(ToolResultPartInput input) {
            return new ToolResultPart("tool-result", input.id(), input.name(), input.namespace(),
                    ToolResultValue.make(input.result(), input.resultType()), input.providerExecuted(), input.cache(),
                    input.native_() != null ? input.native_() : input.providerMetadata());
        }
    }

    /** Reasoning content part; {@code encrypted} is provider-opaque reasoning. */
    public record ReasoningPart(String type, String text, String encrypted, CacheHint cache, Map<String, Map<String, Object>> native_)
            implements ContentPart {

        public static ReasoningPart make(String text) {
            return new ReasoningPart("reasoning", text, null, null, null);
        }

        public static ReasoningPart make(String text, String encrypted, CacheHint cache, Map<String, Map<String, Object>> nativeValue,
                Map<String, Map<String, Object>> providerMetadata) {
            return new ReasoningPart("reasoning", text, encrypted, cache, nativeOf(nativeValue, providerMetadata));
        }
    }

    /**
     * A provider-generated context checkpoint. Exactly one of {@code encrypted} or the summary {@code text} is given:
     * {@code textSet} records whether {@code text} is present, since a null summary means the provider failed.
     */
    public record CompactionPart(
            String type, String provider, String id, String encrypted, String text, boolean textSet)
            implements ContentPart {

        /** Upstream {@code CompactionPart.make}: throws when neither or both of encrypted/text are given. */
        public static CompactionPart make(String provider, String id, String encrypted, String text, boolean textSet) {
            if ((encrypted != null) == textSet)
                throw new IllegalArgumentException("Compaction requires either encrypted content or a summary");
            return new CompactionPart("compaction", provider, id, encrypted, text, textSet);
        }
    }

    /** Reasoning effort changed here, from {@code previous} to {@code effort}; {@code null} is the model default. */
    public record EffortPart(String type, String effort, String previous) implements ContentPart {
        public static EffortPart make() {
            return new EffortPart("effort", null, null);
        }

        public static EffortPart make(String effort, String previous) {
            return new EffortPart("effort", effort, previous);
        }
    }

    /** Any content part; the {@code type} component is the discriminator. */
    public sealed interface ContentPart
            permits TextPart, MediaPart, ToolCallPart, ToolResultPart, ReasoningPart, CompactionPart, EffortPart {
        String type();
    }

    // ---------------------------------------------------------------- messages

    /** Message: a tagged union on {@code role}. */
    public sealed interface Message permits SystemMessage, UserMessage, AssistantMessage, ToolMessage {
        String role();

        String id();

        List<? extends ContentPart> content();

        /** Concatenated text of a message's text parts. */
        static String text(Message message) {
            StringBuilder out = new StringBuilder();
            for (ContentPart part : message.content()) if (part instanceof TextPart t) out.append(t.text());
            return out.toString();
        }

        /** Concatenated text of an assistant message's reasoning parts. */
        static String reasoning(AssistantMessage message) {
            StringBuilder out = new StringBuilder();
            for (ContentPart part : message.content()) if (part instanceof ReasoningPart r) out.append(r.text());
            return out.toString();
        }

        /** The tool calls in an assistant message, provider-executed ones included. */
        static List<ToolCallPart> toolCalls(AssistantMessage message) {
            List<ToolCallPart> out = new ArrayList<>();
            for (ContentPart part : message.content()) if (part instanceof ToolCallPart c) out.add(c);
            return out;
        }

        /** Upstream {@code Message.make}: a typed message is returned unchanged; an input is normalized. */
        static Message make(Object input) {
            if (input instanceof Message m) return m;
            MessageInput in = (MessageInput) input;
            switch (in.role()) {
                case "system": {
                    ToolChanges tools = in.tools() == null ? null : toolChanges(in.tools());
                    return new SystemMessage(in.id(), "system", contentOf(in.content(), false), tools);
                }
                case "user":
                    return new UserMessage(in.id(), "user", contentWithMedia(in.content()),
                            nativeOf(in.native_(), in.providerMetadata()));
                case "assistant":
                    return new AssistantMessage(in.id(), "assistant", contentWithMedia(in.content()),
                            nativeOf(in.native_(), in.providerMetadata()));
                case "tool":
                    return new ToolMessage(in.id(), "tool", toolContent(in.content()));
                default:
                    throw new IllegalArgumentException("Invalid message role: " + in.role());
            }
        }

        /** Upstream {@code Message.user}: a user message. */
        static Message user(Object content) {
            return make(new MessageInput(null, "user", content, null, null, null));
        }

        /** Upstream {@code Message.assistant}: an assistant message. */
        static Message assistant(Object content) {
            return make(new MessageInput(null, "assistant", content, null, null, null));
        }

        /** Upstream {@code Message.system}: an operator-authored system update. */
        static Message system(Object content) {
            return make(new MessageInput(null, "system", content, null, null, null));
        }

        /** Effort-change system message. */
        static Message effort(String effort, String previous) {
            return make(new MessageInput(null, "system", List.of(EffortPart.make(effort, previous)), null, null, null));
        }

        /** Tool changes system message input, with no content; {@link #make} normalizes it when sent. */
        static MessageInput tools(ToolChangesInput input) {
            return new MessageInput(null, "system", List.of(), input, null, null);
        }

        /** A single tool result as a tool message. */
        static Message tool(Object result) {
            Object part = result instanceof ToolResultPart p ? p : ToolResultPart.make((ToolResultPartInput) result);
            return make(new MessageInput(null, "tool", List.of(part), null, null, null));
        }
    }

    /**
     * Message constructor input (upstream {@code Message.Input} / {@code Message.SystemInput} etc.). {@code content} is a
     * String, a {@link ContentPart}, a {@link MediaPartInput}, or a list of them; {@code tools} is set for system
     * messages with tool changes. Not a {@link Message} until {@link Message#make} normalizes it.
     */
    public record MessageInput(
            String id,
            String role,
            Object content,
            ToolChangesInput tools,
            Map<String, Map<String, Object>> native_,
            Map<String, Map<String, Object>> providerMetadata) {}

    /** System message: operator-authored instruction at a point in the conversation. */
    public record SystemMessage(String id, String role, List<ContentPart> content, ToolChanges tools) implements Message {
        public SystemMessage {
            role = "system";
        }
    }

    /** User message. */
    public record UserMessage(String id, String role, List<ContentPart> content, Map<String, Map<String, Object>> native_) implements Message {
        public UserMessage {
            role = "user";
        }
    }

    /** Assistant message. */
    public record AssistantMessage(String id, String role, List<ContentPart> content, Map<String, Map<String, Object>> native_)
            implements Message {
        public AssistantMessage {
            role = "assistant";
        }
    }

    /** Tool message: results only. */
    public record ToolMessage(String id, String role, List<ToolResultPart> content) implements Message {
        public ToolMessage {
            role = "tool";
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Upstream {@code isParts}: a list rather than a single part. */
    private static boolean isParts(Object input) {
        return input instanceof List<?>;
    }

    /** Normalizes content input into a list of parts; a String becomes a text part. */
    @SuppressWarnings("unchecked")
    static List<ContentPart> content(Object input, boolean allowText) {
        List<ContentPart> out = new ArrayList<>();
        if (input instanceof String s) out.add(TextPart.make(s));
        else if (isParts(input)) out.addAll((List<ContentPart>) input);
        else out.add((ContentPart) input);
        return out;
    }

    private static List<ContentPart> contentOf(Object input, boolean allowText) {
        return content(input, allowText);
    }

    /** Upstream {@code contentWithMedia}: raw media inputs become media parts. */
    @SuppressWarnings("unchecked")
    static List<ContentPart> contentWithMedia(Object input) {
        List<ContentPart> out = new ArrayList<>();
        // A single raw media input is not a ContentPart, so it is taken as is rather than through content().
        List<?> parts = input instanceof MediaPartInput ? List.of(input) : content(input, true);
        for (Object part : parts) {
            if (part instanceof MediaPartInput m) out.add(MediaPart.make(m));
            else if (part instanceof MediaPart m) out.add(MediaPart.make(new MediaPartInput("media", m.media(), null,
                    m.filename(), m.cache(), m.native_(), null)));
            else out.add((ContentPart) part);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<ToolResultPart> toolContent(Object input) {
        List<ToolResultPart> out = new ArrayList<>();
        if (isParts(input)) out.addAll((List<ToolResultPart>) input);
        else out.add((ToolResultPart) input);
        return out;
    }

    /** Upstream {@code toolChanges}: normalizes a {@code ToolChangesInput} into {@link ToolChanges}. */
    static ToolChanges toolChanges(ToolChangesInput input) {
        List<ToolEntry> add = new ArrayList<>();
        if (input.add() != null) for (Object item : input.add()) add.add(ToolEntry.make(item));
        List<String> remove = new ArrayList<>();
        if (input.remove() != null)
            for (Object item : input.remove()) remove.add(item instanceof String s ? s : (String) ((Map<?, ?>) item).get("name"));
        return new ToolChanges(add, remove);
    }

    // ---------------------------------------------------------------- tool choice

    /** How the model may use tools: {@code auto}, {@code none}, {@code required}, or a forced tool by name. */
    public sealed interface ToolChoice permits ToolChoice.Mode, ToolChoice.Forced {
        String type();

        Boolean disableParallelToolUse();

        /** A mode: auto, none or required. */
        record Mode(String type, Boolean disableParallelToolUse) implements ToolChoice {
            public Mode {
                if (!type.equals("auto") && !type.equals("none") && !type.equals("required"))
                    throw new IllegalArgumentException("Invalid ToolChoice mode: " + type);
            }
        }

        /** A forced tool, {@code { type: "tool", name }}. */
        record Forced(String type, String name, Boolean disableParallelToolUse) implements ToolChoice {}

        /** Upstream {@code ToolChoice.Input}: a mode string or a {@link ToolChoice}. */
        static ToolChoice make(Object input) {
            if (input instanceof ToolChoice c) return c;
            return new Mode((String) input, null);
        }
    }

    /**
     * A normalized text request, the plain object {@code ai.request(...)} returns. Upstream {@code LLMRequest}.
     * Generation knobs are the {@link Options.GenerationOptionsFields} components inlined.
     */
    public record LLMRequest(
            Object model,
            Map<String, Map<String, Object>> native_,
            Options.RequestHttpOptions http,
            Object apiKey,
            Options.GenerationOptionsFields generation,
            List<opencode.ai.schema.Messages.SystemPart> system,
            List<Message> messages,
            List<ToolEntry> tools,
            ToolChoice toolChoice,
            Object cache,
            String affinity,
            Boolean includeRaw) {}
}
