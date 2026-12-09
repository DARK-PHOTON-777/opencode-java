package opencode.ai.protocols;

import effect4j.Eff;
import effect4j.Option;
import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import opencode.ai.Api;
import opencode.ai.EffortUpdates;
import opencode.ai.Media;
import opencode.ai.ProviderError;
import opencode.ai.ToolUpdates;
import opencode.ai.protocols.Shared;
import opencode.ai.protocols.OpenAIFreeform;
import opencode.ai.route.Protocol;
import opencode.ai.route.transport.HttpTransport;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Options;
import opencode.ai.utils.Json;
import opencode.ai.protocols.utils.Lifecycle;
import opencode.ai.protocols.utils.OpenResponsesOptions;
import opencode.ai.protocols.utils.ToolStream;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.ProviderInternalError;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Events.Cost;
import opencode.ai.schema.Messages.SystemPart;
import opencode.ai.schema.Messages.UserMessage;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Events.ReasoningStart;
import opencode.schema.Tool.TextContent;
import opencode.schema.Tool.FileContent;
import opencode.ai.schema.Messages.EffortPart;
import opencode.ai.schema.Messages.CompactionPart;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Events.TextResponse;
import opencode.ai.schema.Options.Capabilities;
import opencode.ai.schema.Events.ToolInputStart;
import opencode.ai.schema.Events.ReasoningStart;
import opencode.ai.schema.Events.ReasoningEnd;
import opencode.ai.protocols.utils.ToolStream.AppendOutcome;
import opencode.ai.protocols.utils.ToolStream.FinishResult;
import opencode.ai.protocols.utils.ToolStream.PendingTool;
import opencode.ai.Model;
import opencode.ai.schema.Tools.ToolChanges;
import opencode.ai.schema.Tools.ToolDefinition;

/*
 * Port of opencode/packages/ai/src/protocols/open-responses.ts (the provider-neutral Open Responses protocol).
 *
 * Representation notes (faithful transpile, JSON key names kept):
 * - Wire frames, stream items, response/usage objects and request bodies are JSON objects, so they are
 *   Map<String,Object> (decoded frames are effect4j Rec). Upstream `type X = { ... }` shapes are documented on
 *   their factory methods rather than as records.
 * - Upstream `undefined` vs `null` is kept where JSON output or the tests can tell them apart: Java `null` is
 *   "undefined" (absent key) and {@link #JSON_NULL} is an explicit JSON null inside tri-state fields.
 * - Effect-returning upstream functions are direct style (CONVENTIONS): they return values and signal typed
 *   failures by throwing {@code new Eff.Failed(error)}.
 * - Sibling APIs assumed (not yet on disk when this was written): Shared (protocols/shared.ts),
 *   OpenAIFreeform, utils.Lifecycle, utils.ToolStream, utils.OpenResponsesOptions, EffortUpdates, ToolUpdates,
 *   ProviderError, Api, route.Protocol, route.transport.Http, Media, schema.Index, opencode.schema.Tool.
 */
public final class OpenResponses {
    private OpenResponses() {}

    private static final String ADAPTER = "open-responses";
    private static final String NAME = "Open Responses";
    public static final String PATH = "/responses";

    /** Explicit JSON null inside tri-state fields (Java null means "undefined"). */
    public static final Object JSON_NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    // =============================================================================
    // Request Body
    // =============================================================================

    /** Upstream `OpenResponsesInputText`: `{type:"input_text", text}`. */
    public static final Schema<Rec> OpenResponsesInputText =
            Schema.struct("type", Schema.tag("input_text"), "text", Schema.string());
    /** Upstream `OpenResponsesInputImage`. */
    public static final Schema<Rec> OpenResponsesInputImage = Schema.struct(
            "type", Schema.tag("input_image"),
            "image_url", Schema.string(),
            "detail", Schema.optional(Schema.string()));
    /** Upstream `OpenResponsesInputFile`. */
    public static final Schema<Rec> OpenResponsesInputFile = Schema.struct(
            "type", Schema.tag("input_file"),
            "filename", Schema.optional(Schema.string()),
            "detail", Schema.optional(Schema.string()),
            "file_data", Schema.optional(Schema.string()),
            "file_url", Schema.optional(Schema.string()));

    /** Upstream `MediaInput` union member `{type:"input_video", video_url}` is built inline; this is the input_video shape. */
    public static Map<String, Object> inputVideo(String videoUrl) {
        return m("type", "input_video", "video_url", videoUrl);
    }

    /** Upstream `OpenResponsesOutputText`. */
    public static final Schema<Rec> OpenResponsesOutputText =
            Schema.struct("type", Schema.tag("output_text"), "text", Schema.string());

    /** Upstream `MessagePhase = NullOr(Literals(["commentary","final_answer"]))`. */
    public static final Schema<Object> MessagePhase = Schema.nullOr(Schema.literals("commentary", "final_answer"));

    /** Upstream `MessageMetadata`: `{itemId?, status?, phase?}`. */
    public static final Schema<Rec> MessageMetadata = Schema.struct(
            "itemId", Schema.optional(Schema.string()),
            "status", Schema.optional(Schema.string()),
            "phase", Schema.optional(MessagePhase));

    private static final Schema<Rec> OpenResponsesReasoningSummaryText =
            Schema.struct("type", Schema.tag("summary_text"), "text", Schema.string());

    /** Upstream `OpenResponsesReasoningItem`. */
    public static final Schema<Rec> OpenResponsesReasoningItem = Schema.struct(
            "type", Schema.tag("reasoning"),
            "id", Schema.optionalKey(Schema.string()),
            "summary", Schema.array(OpenResponsesReasoningSummaryText),
            "encrypted_content", Schema.optional(Schema.nullOr(Schema.string())));

    /** Upstream `CompactionItem`. */
    public static final Schema<Rec> CompactionItem = Schema.struct(
            "type", Schema.literal("compaction"),
            "id", Schema.optional(Schema.nullOr(Schema.string())),
            "encrypted_content", Schema.string());

    /** Upstream `HostedToolItem` union: the four hosted-tool call shapes (id is required on each). */
    public static final List<String> HOSTED_TOOL_TYPES =
            List.of("web_search_call", "file_search_call", "code_interpreter_call", "mcp_call");

    /** Upstream `ConfigurationUpdate` (only the OpenAI extension accepts it). */
    public static Map<String, Object> configurationUpdate(Object effort) {
        return m("type", "configuration_update", "reasoning", m("effort", effort));
    }

    /**
     * Upstream `Tool` (function). Keys: type, name, description, parameters, strict.
     * Built as a Map so it serializes to the wire shape directly.
     */
    public static Map<String, Object> functionTool(String name, String description, Object parameters, Boolean strict) {
        return m("type", "function", "name", name, "description", description, "parameters", parameters, "strict", strict);
    }

    /** Upstream `ToolChoice` named-tool value `{type, name}`. */
    public static Map<String, Object> namedTool(String name, Map<String, OpenAIFreeform.Custom> custom) {
        return m("type", custom.containsKey(name) ? "custom" : "function", "name", name);
    }

    /** Upstream `OpenResponsesUsage` (lenient numbers, see Shared.lenient). Stored as a Rec. */
    public static final Schema<Rec> OpenResponsesUsage = Schema.struct(
            "input_tokens", Schema.number(),
            "input_tokens_details", Schema.optional(Schema.nullOr(Schema.struct(
                    "cached_tokens", Schema.number(),
                    "cache_write_tokens", Schema.number()))),
            "output_tokens", Schema.number(),
            "output_tokens_details", Schema.optional(Schema.nullOr(Schema.struct(
                    "reasoning_tokens", Schema.number()))),
            "total_tokens", Schema.number());

    // The spec requires `id` on every output item; see upstream comment. Decoded as optional here.
    /** Upstream `StreamItem` (a Rec with `type` and the optional typed fields; other keys are preserved). */
    public static final Schema<Rec> StreamItem = Schema.struct(
            "type", Schema.string(),
            "id", Schema.optional(Schema.nullOr(Schema.string())),
            "call_id", Schema.optional(Schema.nullOr(Schema.string())),
            "name", Schema.optional(Schema.nullOr(Schema.string())),
            "namespace", Schema.optional(Schema.nullOr(Schema.string())),
            "arguments", Schema.optional(Schema.nullOr(Schema.string())),
            "encrypted_content", Schema.optional(Schema.nullOr(Schema.string())));

    /** Upstream `Event` (a typed frame; untyped frames are read by Shared.withUntypedFrames). */
    public static final Schema<Rec> Event = Schema.struct(
            "type", Schema.string(),
            "delta", Schema.optional(Schema.nullOr(Schema.string())),
            "arguments", Schema.optional(Schema.nullOr(Schema.string())),
            "text", Schema.optional(Schema.nullOr(Schema.string())),
            "item_id", Schema.optional(Schema.string()),
            "output_index", Schema.optional(Schema.nullOr(Schema.number())),
            "summary_index", Schema.optional(Schema.nullOr(Schema.number())),
            "item", Schema.optional(Schema.nullOr(StreamItem)),
            "response", Schema.optional(Schema.nullOr(Schema.struct(
                    "id", Schema.optional(Schema.nullOr(Schema.string())),
                    "service_tier", Schema.optional(Schema.nullOr(Schema.string())),
                    "incomplete_details", Schema.optional(Schema.nullOr(Schema.struct(
                            "reason", Schema.optional(Schema.nullOr(Schema.string()))))),
                    "output", Schema.optional(Schema.nullOr(Schema.array(StreamItem))),
                    "usage", Schema.optional(Schema.nullOr(OpenResponsesUsage)),
                    "error", Schema.optional(Schema.unknown())))),
            "code", Schema.optional(Schema.unknown()),
            "message", Schema.optional(Schema.unknown()),
            "error", Schema.optional(Schema.unknown()),
            "status", Schema.optional(Schema.unknown()),
            "status_code", Schema.optional(Schema.unknown()));

    /** Decodes one JSON frame (SSE or WebSocket). Untyped frames are classified by Shared.withUntypedFrames. */
    public static Map<String, Object> decodeChannelEvent(String json) {
        Object decoded = Json.decodeJson(json);
        if (!(decoded instanceof Map<?, ?> frame)) throw new Eff.Failed("Expected a JSON object frame");
        @SuppressWarnings("unchecked")
        Map<String, Object> typed = (Map<String, Object>) frame;
        return withUntypedFrames(typed);
    }

    /**
     * Frames without a string {@code type} are classified by their payload: an {@code error} member makes it an
     * error frame. Other untyped frames pass through unchanged. (Shared has no withUntypedFrames yet.)
     */
    static Map<String, Object> withUntypedFrames(Map<String, Object> frame) {
        if (frame.get("type") instanceof String) return frame;
        if (!frame.containsKey("error")) return frame;
        Map<String, Object> out = new LinkedHashMap<>(frame);
        out.put("type", "error");
        return out;
    }

    // =============================================================================
    // Adapter
    // =============================================================================

    /** Upstream `ProviderAdapter.lowerMedia` input: `{part, media, request}`. */
    public record LowerMediaInput(MediaPart part, Media.Inline media, LLMRequest request) {}

    /** Functional form of upstream `lowerMedia?` (null means "not provided"). */
    @FunctionalInterface
    public interface LowerMedia {
        Map<String, Object> apply(LowerMediaInput input);
    }

    /**
     * Upstream `ProviderAdapter`. Optional hooks are nullable functions, mirroring `?.` checks.
     * {@code nativeTool} returns the hosted tool; {@code lowerToolChanges} returns input items.
     */
    public record ProviderAdapter(
            String id,
            String name,
            Function<Map<String, Object>, Map<String, Object>> nativeTool,
            LowerMedia lowerMedia,
            Function<Object, Map<String, Object>> restoreHostedToolItem,
            Function<ToolChanges, List<Map<String, Object>>> lowerToolChanges) {}

    private static final ProviderAdapter BASE_ADAPTER = new ProviderAdapter(ADAPTER, NAME, null, null, null, null);

    // =============================================================================
    // Stream parser state
    // =============================================================================

    /** One reasoning item during streaming. summaryParts is keyed by summary_index (ascending, like JS object keys). */
    public static final class ReasoningStreamItem {
        /** String, null, or absent (null). */
        public final Object encryptedContent;
        public final TreeMap<Integer, String> summaryParts;
        public final Set<Integer> deltaIndexes;

        public ReasoningStreamItem(Object encryptedContent, TreeMap<Integer, String> summaryParts, Set<Integer> deltaIndexes) {
            this.encryptedContent = encryptedContent;
            this.summaryParts = summaryParts;
            this.deltaIndexes = deltaIndexes;
        }

        ReasoningStreamItem withSummaryParts(TreeMap<Integer, String> parts) {
            return new ReasoningStreamItem(encryptedContent, parts, deltaIndexes);
        }

        ReasoningStreamItem withDeltaIndexes(Set<Integer> indexes) {
            return new ReasoningStreamItem(encryptedContent, summaryParts, indexes);
        }
    }

    /** Open message: id and tri-state phase (null undefined, JSON_NULL, or the phase string). */
    public record MessageRef(String id, Object phase) {}

    /**
     * Upstream `ParserState`. Mutable fields are replaced (copy-on-write) by the step functions, so every
     * upstream `{...state, x}` spread becomes {@link #copy()} followed by field assignment.
     */
    public static final class ParserState {
        public String provider;
        public Set<String> completedCompactions;
        public String id;
        public String name;
        public String metadataKey;
        public Map<String, PendingTool> tools;
        public Map<String, OpenAIFreeform.Custom> custom;
        public boolean hasFunctionCall;
        public Lifecycle.State lifecycle;
        public Map<Integer, String> outputItems;
        public MessageRef message;
        public Map<String, ReasoningStreamItem> reasoningItems;

        public ParserState copy() {
            ParserState next = new ParserState();
            next.provider = provider;
            next.completedCompactions = completedCompactions;
            next.id = id;
            next.name = name;
            next.metadataKey = metadataKey;
            next.tools = tools;
            next.custom = custom;
            next.hasFunctionCall = hasFunctionCall;
            next.lifecycle = lifecycle;
            next.outputItems = outputItems;
            next.message = message;
            next.reasoningItems = reasoningItems;
            return next;
        }
    }

    /** Upstream `StepResult` tuple `readonly [ParserState, ReadonlyArray<StreamEvent>]`. */
    public record StepResult(ParserState state, List<StreamEvent> events) {}

    private static final List<StreamEvent> NO_EVENTS = List.of();

    private static StepResult noop(ParserState state) {
        return new StepResult(state, NO_EVENTS);
    }

    private static final Map<String, String> ITEM_ID_PREFIX = Map.of(
            "message", "msg",
            "reasoning", "rs",
            "function_call", "fc",
            "custom_tool_call", "ctc",
            "compaction", "cmp");

    private static final Set<String> TERMINAL_TYPES =
            Set.of("error", "response.completed", "response.incomplete", "response.failed");

    // =============================================================================
    // Small helpers
    // =============================================================================

    /** Builds an insertion-ordered object; null values are kept (JS explicit null). */
    public static Map<String, Object> m(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    private static void putIfNonNull(Map<String, Object> target, String key, Object value) {
        if (value != null) target.put(key, value);
    }

    private static Object get(Map<String, ?> source, String key) {
        return source == null ? null : source.get(key);
    }

    private static String str(Map<String, ?> source, String key) {
        Object v = get(source, key);
        return v instanceof String s ? s : null;
    }

    private static Double num(Map<String, ?> source, String key) {
        Object v = get(source, key);
        return v instanceof Number n ? n.doubleValue() : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Map<String, ?> source, String key) {
        Object v = get(source, key);
        return v instanceof Map<?, ?> ? (Map<String, Object>) v : null;
    }

    private static List<?> list(Map<String, ?> source, String key) {
        Object v = get(source, key);
        return v instanceof List<?> l ? l : null;
    }

    private static boolean nonEmpty(String s) {
        return s != null && !s.isEmpty();
    }

    private static boolean isMissing(Map<String, ?> source, String key) {
        return source == null || !source.containsKey(key);
    }

    /** Upstream `messagePhase`: a valid phase, explicit null (JSON_NULL), or undefined (null). */
    static Object messagePhase(Object value) {
        if (value == null) return null;
        if (value == JSON_NULL) return JSON_NULL;
        if ("commentary".equals(value) || "final_answer".equals(value)) return value;
        return null;
    }

    /** Reads a tri-state phase from a decoded object: absent, explicit null, or a valid phase. */
    private static Object phaseOf(Map<String, ?> source, String key) {
        if (source == null || !source.containsKey(key)) return null;
        Object v = source.get(key);
        return v == null ? JSON_NULL : messagePhase(v);
    }

    private static Object untri(Object value) {
        return value == JSON_NULL ? null : value;
    }

    private static Object phaseValue(Object phase) {
        return untri(phase);
    }

    private static String asText(Object value) {
        if (value instanceof String s) return s.isEmpty() ? null : s;
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return d == Math.rint(d) && !Double.isInfinite(d) ? String.valueOf((long) d) : String.valueOf(d);
        }
        return null;
    }

    private static RuntimeException eventError(String id, String message) {
        return new Eff.Failed(Shared.eventError(id, message, null, null));
    }

    // =============================================================================
    // Request Lowering
    // =============================================================================

    /** Upstream `lowerTool` (Effect). Throws invalidRequest for provider-native tools. */
    public static Map<String, Object> lowerTool(String protocolName, ToolDefinition tool) {
        if (tool.native_() != null)
            throw new Eff.Failed(Shared.invalidRequest(protocolName + " does not support provider-native tool " + tool.name()));
        return functionTool(tool.name(), tool.description(), tool.inputSchema(), false);
    }

    /** Upstream `lowerCustomTool`. */
    public static Map<String, Object> lowerCustomTool(ToolDefinition tool, OpenAIFreeform.Custom custom) {
        OpenAIFreeform.Grammar grammar = OpenAIFreeform.grammar(custom);
        Map<String, Object> format;
        if (grammar != null) {
            format = m("type", "grammar", "syntax", grammar.syntax(), "definition", grammar.definition());
        } else {
            format = m("type", "text");
        }
        return m(
                "type", "custom",
                "name", tool.name(),
                "description", OpenAIFreeform.description(tool, custom),
                "format", format);
    }

    /** Upstream `lowerTools`. */
    public static List<Map<String, Object>> lowerTools(
            List<ToolDefinition> tools, ProviderAdapter adapter, Map<String, OpenAIFreeform.Custom> custom) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ToolDefinition tool : tools) {
            if (tool.native_() != null && adapter.nativeTool() != null) {
                out.add(adapter.nativeTool().apply(tool.native_()));
                continue;
            }
            OpenAIFreeform.Custom definition = custom.get(tool.name());
            out.add(definition != null ? lowerCustomTool(tool, definition) : lowerTool(adapter.name(), tool));
        }
        return out;
    }

    /** Upstream `lowerToolChoice`: "auto" | "none" | "required" | named tool. */
    public static Object lowerToolChoice(ToolChoice toolChoice, Map<String, OpenAIFreeform.Custom> custom) {
        if (toolChoice instanceof ToolChoice.Forced forced) return namedTool(forced.name(), custom);
        return switch (toolChoice.type()) {
            case "auto" -> "auto";
            case "none" -> "none";
            case "required" -> "required";
            default -> throw new IllegalArgumentException("Invalid ToolChoice mode: " + toolChoice.type());
        };
    }

    /** Messages.LLMRequest keeps generation knobs in a nested record that may be absent. */
    static Options.GenerationOptionsFields genOf(LLMRequest request) {
        return request.generation() != null ? request.generation()
                : new Options.GenerationOptionsFields(null, null, null, null, null, null, null, null);
    }

    /** Upstream `toolChoice.disableParallelToolUse`, read from whichever ToolChoice variant is set. */
    static Boolean disableParallel(ToolChoice toolChoice) {
        if (toolChoice instanceof ToolChoice.Forced forced) return forced.disableParallelToolUse();
        if (toolChoice instanceof ToolChoice.Mode mode) return mode.disableParallelToolUse();
        return null;
    }

    /** Server-issued item ids need a nonempty prefix and suffix. */
    private static String itemID(Map<String, ?> native_, String metadataKey) {
        Map<String, Object> metadata = obj(native_, metadataKey);
        if (metadata == null) return null;
        String itemId = str(metadata, "itemId");
        if (itemId == null) return null;
        int separator = itemId.indexOf('_');
        return separator > 0 && separator < itemId.length() - 1 ? itemId : null;
    }

    /** A call replays as the type its tool is declared with now. */
    private static Map<String, Object> lowerToolCall(ToolCallPart part, String metadataKey, OpenAIFreeform.Custom custom) {
        String id = OpenAIFreeform.keepsItemID(part.native_(), metadataKey, custom != null)
                ? itemID(part.native_(), metadataKey)
                : null;
        Map<String, Object> out = new LinkedHashMap<>();
        if (custom != null) {
            out.put("type", "custom_tool_call");
            putIfNonNull(out, "id", id);
            out.put("call_id", part.id());
            out.put("name", part.name());
            out.put("input", OpenAIFreeform.toRaw(custom, part.input(), header(part.native_(), metadataKey)));
            out.put("status", "completed");
            return out;
        }
        out.put("type", "function_call");
        putIfNonNull(out, "id", id);
        out.put("call_id", part.id());
        out.put("name", part.name());
        putIfNonNull(out, "namespace", part.namespace());
        out.put("arguments", Shared.encodeJson(part.input() == null ? m() : part.input()));
        // Responses returns calls as completed; replaying them the same way keeps continuation prefixes matching.
        out.put("status", "completed");
        return out;
    }

    private static String header(Map<String, ?> native_, String metadataKey) {
        Map<String, Object> metadata = obj(native_, metadataKey);
        return metadata != null && metadata.get("header") instanceof String h ? h : null;
    }

    /** Mutable counterpart of the reasoning input item (upstream OpenResponsesReasoningInput). */
    private static Map<String, Object> lowerReasoning(ReasoningPart part, String metadataKey) {
        Map<String, Object> metadata = obj(part.native_(), metadataKey);
        if (metadata == null) return null;
        String id = itemID(part.native_(), metadataKey);
        // Tri-state: null (absent), JSON_NULL (explicit null), or the string.
        Object encrypted = null;
        Object raw = metadata.get("reasoningEncryptedContent");
        if (raw instanceof String s) encrypted = s;
        else if (raw == null && metadata.containsKey("reasoningEncryptedContent")) encrypted = JSON_NULL;
        boolean encryptedFalsy = encrypted == null || encrypted == JSON_NULL || "".equals(encrypted);
        if (part.text().isEmpty() && encryptedFalsy) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "reasoning");
        putIfNonNull(out, "id", id);
        List<Map<String, Object>> summary = new ArrayList<>();
        if (!part.text().isEmpty()) summary.add(m("type", "summary_text", "text", part.text()));
        out.put("summary", summary);
        if (encrypted != null) out.put("encrypted_content", untri(encrypted));
        return out;
    }

    private static Object decodeImageDetail(Object raw) {
        return Schema.decodeUnknownSync(Schema.optional(Schema.string()), raw);
    }

    private static Map<String, Object> decodeMessageMetadata(Object raw) {
        return Schema.decodeUnknownSync(MessageMetadata, raw);
    }

    /** Upstream `lowerMedia` (Effect). */
    private static Map<String, Object> lowerMedia(MediaPart part, LLMRequest request, ProviderAdapter adapter) {
        Media.Inline media = part.media().inline();
        if (adapter.lowerMedia() != null) {
            Map<String, Object> providerMedia = adapter.lowerMedia().apply(new LowerMediaInput(part, media, request));
            if (providerMedia != null) return providerMedia;
        }
        Object rawDetail = get(obj(part.native_(), metadataKey(modelOf(request))), "detail");
        Object detail = rawDetail == null ? null : decodeImageDetail(rawDetail);
        String mime = part.media().mediaType().toLowerCase(java.util.Locale.ROOT);
        String url = Shared.mediaUrl(part.media());
        String location = url != null ? url : Eff.await(Shared.requireInlineMedia(adapter.name(), part.media())).dataUrl();
        if (!"image".equals(part.media().kind())) {
            if ("video".equals(part.media().kind())) return m("type", "input_video", "video_url", location);
            if (url != null) {
                Map<String, Object> out = m("type", "input_file", "file_url", url);
                putIfNonNull(out, "detail", detail);
                return out;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "input_file");
            out.put("filename", part.filename() != null ? part.filename()
                    : ("application/pdf".equals(mime) ? "document.pdf" : "file"));
            putIfNonNull(out, "detail", detail);
            out.put("file_data", location);
            return out;
        }
        Map<String, Object> out = m("type", "input_image", "image_url", location);
        putIfNonNull(out, "detail", detail);
        return out;
    }

    private static Map<String, Object> lowerUserContent(ContentPart part, LLMRequest request, ProviderAdapter adapter) {
        if (part instanceof TextPart text) return m("type", "input_text", "text", text.text());
        return lowerMedia((MediaPart) part, request, adapter);
    }

    /** Tool results may carry structured text, images, and files; media stays provider-native content. */
    private static Map<String, Object> lowerToolResultContentItem(Object item, LLMRequest request, ProviderAdapter adapter) {
        if (item instanceof TextContent text) return m("type", "input_text", "text", text.text());
        if (item instanceof FileContent file) {
            Map<String, Object> media = Shared.toolFileMedia(file.uri(), file.mime(), file.name());
            MediaPart part = new MediaPart("media", (Media.Asset) media.get("media"), file.name(), null, null);
            return lowerMedia(part, request, adapter);
        }
        throw new Eff.Failed(Shared.invalidRequest("Unsupported tool result content: " + item));
    }

    /** Upstream `lowerToolResultOutput`: plain string for text/json/error, otherwise provider content items. */
    private static Object lowerToolResultOutput(ToolResultPart part, LLMRequest request, ProviderAdapter adapter) {
        if (!"content".equals(part.result().type())) return Shared.toolResultText(resultMap(part));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : (List<?>) part.result().value()) out.add(lowerToolResultContentItem(item, request, adapter));
        return out;
    }

    /** The {type, value} view of a tool result that Shared.toolResultText reads. */
    static Map<String, Object> resultMap(ToolResultPart part) {
        return m("type", part.result().type(), "value", part.result().value());
    }

    private static final String DEFAULT_EFFORT = "medium";

    /** Meta's Muse models reject a commentary message replayed while a call is waiting for it. */
    private static boolean rejectsPendingCommentary(LLMRequest request) {
        return "meta".equals(modelOf(request).provider()) || java.util.regex.Pattern
                .compile("(?:^|/)muse-", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(modelOf(request).id())
                .find();
    }

    /** Groups consecutive text parts with the same item id and phase, then flushes them as assistant messages. */
    private static void flushText(
            List<Map<String, Object>> input,
            List<TextPart> content,
            MessageRef metadata,
            boolean calledTool,
            boolean pendingCommentaryRejected,
            String key) {
        if (content.isEmpty()) return;
        List<Object[]> groups = new ArrayList<>(); // {id, phase, List<TextPart>}
        for (TextPart part : content) {
            Object partPhase = phaseOf(obj(part.native_(), key), "phase");
            String id = itemID(part.native_(), key) != null ? itemID(part.native_(), key) : (metadata == null ? null : metadata.id());
            Object declared = partPhase == null ? (metadata == null ? null : metadata.phase()) : partPhase;
            Object phase = calledTool && "commentary".equals(declared) && pendingCommentaryRejected ? null : declared;
            Object[] group = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (group != null && Objects.equals(group[0], id) && Objects.equals(group[1], phase)) {
                @SuppressWarnings("unchecked")
                List<TextPart> parts = (List<TextPart>) group[2];
                parts.add(part);
            } else {
                List<TextPart> parts = new ArrayList<>();
                parts.add(part);
                groups.add(new Object[] {id, phase, parts});
            }
        }
        for (Object[] group : groups) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "message");
            putIfNonNull(out, "id", group[0]);
            out.put("role", "assistant");
            // Replayed text is a finished input item, even if generation was cut short.
            out.put("status", "completed");
            List<Map<String, Object>> parts = new ArrayList<>();
            @SuppressWarnings("unchecked")
            List<TextPart> texts = (List<TextPart>) group[2];
            for (TextPart t : texts) parts.add(m("type", "output_text", "text", t.text()));
            out.put("content", parts);
            if (group[1] != null) out.put("phase", phaseValue(group[1]));
            input.add(out);
        }
        content.clear();
    }

    /** Upstream `lowerMessages`. */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> lowerMessages(LLMRequest request, ProviderAdapter adapter) {
        List<Map<String, Object>> input = new ArrayList<>();
        String key = metadataKey(modelOf(request));
        Map<String, OpenAIFreeform.Custom> custom = OpenAIFreeform.tools(request);
        boolean pendingCommentaryRejected = rejectsPendingCommentary(request);

        for (Message message : request.messages()) {
            Map<String, Map<String, Object>> messageNative = message instanceof UserMessage u ? u.native_()
                    : message instanceof AssistantMessage a ? a.native_() : null;
            Map<String, Object> rawMetadata =
                    "user".equals(message.role()) || "assistant".equals(message.role()) ? obj(messageNative, key) : null;
            Map<String, Object> metadata = rawMetadata == null ? null : decodeMessageMetadata(rawMetadata);
            MessageRef metaRef = metadata == null ? null
                    : new MessageRef(str(metadata, "itemId"), phaseOf(metadata, "phase"));
            String metaStatus = metadata == null ? null : str(metadata, "status");

            if ("system".equals(message.role())) {
                EffortPart update = EffortUpdates.effortUpdate(message);
                if (update != null) {
                    // Consecutive updates are rejected, so a newer one replaces its predecessor.
                    if (!input.isEmpty() && "configuration_update".equals(input.get(input.size() - 1).get("type")))
                        input.remove(input.size() - 1);
                    input.add(configurationUpdate(update.effort() != null ? update.effort() : DEFAULT_EFFORT));
                    continue;
                }
                // Planning folds every marker on routes whose protocol has no `toolUpdates`.
                ToolChanges tools = ToolUpdates.toolsUpdate(message);
                if (tools != null && adapter.lowerToolChanges() != null) {
                    input.addAll(adapter.lowerToolChanges().apply(tools));
                    if (message.content().isEmpty()) continue;
                }
                List<Map<String, Object>> systemParts = new ArrayList<>();
                for (ContentPart part : message.content())
                    systemParts.add(part instanceof TextPart text ? m("type", "text", "text", text.text()) : m("type", part.type()));
                List<String> systemTexts = new ArrayList<>();
                for (Map<String, Object> part : Eff.await(Shared.systemUpdateText(adapter.name(), m("content", systemParts))))
                    systemTexts.add(String.valueOf(part.get("text")));
                input.add(m(
                        "type", "message",
                        "role", "developer",
                        "content", Shared.joinText(systemTexts)));
                continue;
            }

            if ("user".equals(message.role())) {
                List<Map<String, Object>> content = new ArrayList<>();
                for (ContentPart part : message.content()) content.add(lowerUserContent(part, request, adapter));
                if (!content.isEmpty()) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("type", "message");
                    out.put("role", "user");
                    out.put("content", content);
                    putIfNonNull(out, "id", metaRef == null ? null : metaRef.id());
                    putIfNonNull(out, "status", metaStatus);
                    input.add(out);
                }
                continue;
            }

            if ("assistant".equals(message.role())) {
                List<TextPart> content = new ArrayList<>();
                Map<String, Map<String, Object>> reasoningItems = new HashMap<>();
                Set<String> hostedToolItems = new HashSet<>();
                boolean[] calledTool = {false};
                for (ContentPart part : message.content()) {
                    if (part instanceof CompactionPart compaction) {
                        flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                        if (!Objects.equals(compaction.provider(), modelOf(request).provider()) || compaction.encrypted() == null)
                            throw new Eff.Failed(Shared.invalidRequest(
                                    "Compaction state must be replayed to its originating provider and API"));
                        input.add(m("type", "compaction", "id", compaction.id(), "encrypted_content", compaction.encrypted()));
                        continue;
                    }
                    if (part instanceof TextPart text) {
                        content.add(text);
                        continue;
                    }
                    if (part instanceof ReasoningPart reasoningPart) {
                        flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                        Map<String, Object> reasoning = lowerReasoning(reasoningPart, key);
                        if (reasoning == null) continue;
                        String rid = (String) reasoning.get("id");
                        Map<String, Object> existing = rid == null ? null : reasoningItems.get(rid);
                        if (existing != null) {
                            @SuppressWarnings("unchecked")
                            List<Object> summary = (List<Object>) existing.get("summary");
                            @SuppressWarnings("unchecked")
                            List<Object> incoming = (List<Object>) reasoning.get("summary");
                            summary.addAll(incoming);
                            if (reasoning.get("encrypted_content") instanceof String es) existing.put("encrypted_content", es);
                            continue;
                        }
                        if (rid != null) reasoningItems.put(rid, reasoning);
                        input.add(reasoning);
                        continue;
                    }
                    if (part instanceof ToolCallPart call) {
                        flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                        if (Boolean.TRUE.equals(call.providerExecuted())) continue;
                        input.add(lowerToolCall(call, key, customTool(custom, call.name(), call.namespace())));
                        calledTool[0] = true;
                        continue;
                    }
                    if (part instanceof ToolResultPart result && Boolean.TRUE.equals(result.providerExecuted())) {
                        flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                        String id = itemID(result.native_(), key);
                        Map<String, Object> hosted = null;
                        if ("json".equals(result.result().type())) {
                            Object value = result.result().value();
                            hosted = isHostedToolItem(value) ? (Map<String, Object>) value
                                    : (adapter.restoreHostedToolItem() == null ? null
                                            : adapter.restoreHostedToolItem().apply(value));
                        }
                        if (id != null && hosted != null && id.equals(hosted.get("id"))) {
                            if (!hostedToolItems.contains(id)) {
                                input.add(hosted);
                                hostedToolItems.add(id);
                            }
                            continue;
                        }
                        List<Object> items = "content".equals(result.result().type())
                                ? (List<Object>) result.result().value()
                                : List.of(new TextContent(Shared.toolResultText(resultMap(result))));
                        List<Map<String, Object>> mapped = new ArrayList<>();
                        for (Object item : items) mapped.add(lowerToolResultContentItem(item, request, adapter));
                        input.add(m("type", "message", "role", "user", "content", mapped));
                        continue;
                    }
                    if (part instanceof MediaPart media) {
                        flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                        // Responses has no assistant-authored image item; replay generated media as user input.
                        input.add(m("type", "message", "role", "user",
                                "content", List.of(lowerMedia(media, request, adapter))));
                        continue;
                    }
                    throw new Eff.Failed(Shared.unsupportedContent(
                            adapter.name(), "assistant", List.of("text", "reasoning", "tool-call", "tool-result", "media")));
                }
                flushText(input, content, metaRef, calledTool[0], pendingCommentaryRejected, key);
                continue;
            }

            for (ContentPart item : message.content()) {
                ToolResultPart part = (ToolResultPart) item;
                input.add(m(
                        "type", customTool(custom, part.name(), part.namespace()) != null
                                ? "custom_tool_call_output" : "function_call_output",
                        "call_id", part.id(),
                        "output", lowerToolResultOutput(part, request, adapter)));
            }
        }
        return input;
    }

    private static OpenAIFreeform.Custom customTool(Map<String, OpenAIFreeform.Custom> custom, String name, String namespace) {
        return namespace == null ? custom.get(name) : null;
    }

    /** Structural check for the hosted tool item union (type tag plus required string id). */
    private static boolean isHostedToolItem(Object value) {
        if (!(value instanceof Map<?, ?> item)) return false;
        return item.get("type") instanceof String type && HOSTED_TOOL_TYPES.contains(type)
                && item.get("id") instanceof String;
    }

    /**
     * Upstream `lowerConversation`. The system prompt leads input as a developer message: GPT-6.2 models never
     * cache top-level `instructions`.
     */
    public static Map<String, Object> lowerConversation(LLMRequest request, ProviderAdapter adapter) {
        String system = Shared.joinText(request.system() == null ? List.of()
                : request.system().stream().map(SystemPart::text).toList());
        List<Map<String, Object>> input = new ArrayList<>();
        if (nonEmpty(system)) input.add(m("type", "message", "role", "developer", "content", system));
        input.addAll(lowerMessages(request, adapter));
        return m("model", modelOf(request).id(), "input", input);
    }

    /** Upstream `lowerGeneration`. */
    public static Map<String, Object> lowerGeneration(LLMRequest request) {
        return lowerGeneration(request, OpenResponsesOptions.resolve(request));
    }

    public static Map<String, Object> lowerGeneration(LLMRequest request, OpenResponsesOptions.Resolved options) {
        String cacheKey = Shared.promptCacheKey(m("cache", request.cache(), "affinity", request.affinity()),
                modelMap(modelOf(request)));
        Boolean parallelToolCalls = resolveParallelToolCalls(request, options);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stream", true);
        Options.GenerationOptionsFields gen = genOf(request);
        putIfNonNull(out, "max_output_tokens", gen.maxTokens());
        putIfNonNull(out, "temperature", gen.temperature());
        putIfNonNull(out, "top_p", gen.topP());
        putIfNonNull(out, "presence_penalty", gen.presencePenalty());
        putIfNonNull(out, "frequency_penalty", gen.frequencyPenalty());
        if (options.store() != null) out.put("store", options.store());
        if (options.metadata() != null) out.put("metadata", options.metadata());
        if (options.safetyIdentifier() != null) out.put("safety_identifier", options.safetyIdentifier());
        if (options.streamOptions() != null && options.streamOptions().includeObfuscation() != null)
            out.put("stream_options", m("include_obfuscation", options.streamOptions().includeObfuscation()));
        if (options.topLogprobs() != null) out.put("top_logprobs", options.topLogprobs());
        if (nonEmpty(cacheKey)) out.put("prompt_cache_key", cacheKey);
        if (options.include() != null) out.put("include", options.include());
        if (options.reasoningEffort() != null || options.reasoningSummary() != null)
            out.put("reasoning", m("effort", options.reasoningEffort(), "summary", options.reasoningSummary()));
        if (options.textVerbosity() != null) out.put("text", m("verbosity", options.textVerbosity()));
        if (options.serviceTier() != null) out.put("service_tier", options.serviceTier());
        if (options.maxToolCalls() != null) out.put("max_tool_calls", options.maxToolCalls());
        if (parallelToolCalls != null) out.put("parallel_tool_calls", parallelToolCalls);
        if (options.truncation() != null) out.put("truncation", options.truncation());
        return out;
    }

    /** Upstream `resolveParallelToolCalls`. */
    public static Boolean resolveParallelToolCalls(LLMRequest request) {
        return resolveParallelToolCalls(request, OpenResponsesOptions.resolve(request));
    }

    public static Boolean resolveParallelToolCalls(LLMRequest request, OpenResponsesOptions.Resolved options) {
        Boolean configured = options.parallelToolCalls();
        if (configured != null) return configured;
        Boolean disabled = request.toolChoice() == null ? null : disableParallel(request.toolChoice());
        return disabled == null ? null : !disabled;
    }

    /** Upstream `allowedToolChoice`. */
    public static Map<String, Object> allowedToolChoice(
            OpenResponsesOptions.Resolved options, Map<String, OpenAIFreeform.Custom> custom) {
        OpenResponsesOptions.AllowedTools allowed = options.allowedTools();
        if (allowed == null) return null;
        List<Map<String, Object>> tools = new ArrayList<>();
        for (String name : allowed.toolNames()) tools.add(namedTool(name, custom));
        return m("type", "allowed_tools", "mode", allowed.mode(), "tools", tools);
    }

    /**
     * Upstream `fromRequestWithAdapter`. Expects tool namespaces already flattened, as `protocol.body.from` passes it.
     */
    public static Map<String, Object> fromRequestWithAdapter(LLMRequest request, ProviderAdapter adapter) {
        List<ToolDefinition> definitions = ToolUpdates.flattenTools(request.tools());
        OpenResponsesOptions.Resolved options = OpenResponsesOptions.resolve(request);
        Map<String, OpenAIFreeform.Custom> custom = OpenAIFreeform.tools(request);
        EffortUpdates.Resolved updates = EffortUpdates.resolveEffortUpdates(request, options.reasoningEffort());
        Map<String, Object> out = new LinkedHashMap<>(lowerConversation(updates.request(), adapter));
        out.putAll(lowerGeneration(request, withReasoningEffort(options, updates.effort())));
        out.put("tools", definitions.isEmpty() ? null : lowerTools(definitions, adapter, custom));
        Map<String, Object> allowed = allowedToolChoice(options, custom);
        Object toolChoice = allowed != null ? allowed
                : (request.toolChoice() != null ? lowerToolChoice(request.toolChoice(), custom) : null);
        putIfNonNull(out, "tool_choice", toolChoice);
        return out;
    }

    /** Upstream `options.withReasoningEffort`: the resolved options with the reasoning effort replaced. */
    static OpenResponsesOptions.Resolved withReasoningEffort(OpenResponsesOptions.Resolved options, String effort) {
        return new OpenResponsesOptions.Resolved(options.store(), options.metadata(), options.safetyIdentifier(),
                options.streamOptions(), options.topLogprobs(), effort, options.reasoningSummary(), options.include(),
                options.textVerbosity(), options.serviceTier(), options.truncation(), options.allowedTools(),
                options.maxToolCalls(), options.parallelToolCalls());
    }

    /** Upstream `fromRequest`. */
    public static Map<String, Object> fromRequest(LLMRequest request) {
        return fromRequestWithAdapter(request, BASE_ADAPTER);
    }

    // =============================================================================
    // Stream Parsing
    // =============================================================================

    /**
     * Upstream `mapUsage`. Responses APIs report inclusive totals with cached-read/cache-write and reasoning
     * subsets; pass the totals through and derive the non-cached breakdown.
     */
    public static Usage mapUsage(Map<String, Object> usage, String metadataKey, Object... frames) {
        if (usage == null) return null;
        Map<String, Object> inputDetails = obj(usage, "input_tokens_details");
        Map<String, Object> outputDetails = obj(usage, "output_tokens_details");
        Integer cached = toInt(num(inputDetails, "cached_tokens"));
        Integer cacheWrite = toInt(num(inputDetails, "cache_write_tokens"));
        Integer reasoning = toInt(num(outputDetails, "reasoning_tokens"));
        Integer inputTokens = toInt(num(usage, "input_tokens"));
        Integer outputTokens = toInt(num(usage, "output_tokens"));
        Integer nonCached = Shared.subtractTokens(inputTokens, Shared.sumTokens(cached, cacheWrite));
        Integer total = Shared.totalTokens(inputTokens, outputTokens, toInt(num(usage, "total_tokens")));
        Map<String, Object> billing = Shared.reportedBilling(usage, frames);
        Cost cost = billing.get("cost") instanceof Map<?, ?> c
                ? new Cost(((Number) c.get("usd")).doubleValue(), (String) c.get("source"))
                : null;
        Map<String, Map<String, Object>> nativeUsage = new LinkedHashMap<>();
        nativeUsage.put(metadataKey, usage);
        return new Usage(null, toDouble(inputTokens), toDouble(outputTokens), toDouble(nonCached), toDouble(cached),
                toDouble(cacheWrite), toDouble(reasoning), toDouble(total), null, null, null, null, null, cost,
                nativeUsage);
    }

    private static Integer toInt(Double value) {
        return value == null ? null : (int) Math.round(value);
    }

    private static Double toDouble(Integer value) {
        return value == null ? null : value.doubleValue();
    }

    /** Upstream `decodeContentFilters`: an array of filter objects, or empty when the shape does not decode. */
    private static List<Map<String, Object>> decodeContentFilters(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!(raw instanceof List<?> items)) return out;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> filter)) return new ArrayList<>();
            Object sourceType = filter.get("source_type");
            Object blocked = filter.get("blocked");
            if (sourceType != null && !(sourceType instanceof String)) return new ArrayList<>();
            if (blocked != null && !(blocked instanceof Boolean)) return new ArrayList<>();
            Object rawRules = filter.get("content_filter_raw");
            if (rawRules != null) {
                if (!(rawRules instanceof List<?> rules)) return new ArrayList<>();
                for (Object rule : rules) {
                    if (!(rule instanceof Map<?, ?> r)) return new ArrayList<>();
                    if (r.get("action") != null && !(r.get("action") instanceof String)) return new ArrayList<>();
                    if (r.get("label") != null && !(r.get("label") instanceof String)) return new ArrayList<>();
                }
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> copy = (Map<String, Object>) filter;
            out.add(copy);
        }
        return out;
    }

    private static String contentFilterCategory(Object raw) {
        List<Map<String, Object>> blocked = new ArrayList<>();
        for (Map<String, Object> filter : decodeContentFilters(raw)) {
            if (Boolean.TRUE.equals(filter.get("blocked"))) blocked.add(filter);
        }
        Map<String, Object> filter = null;
        for (Map<String, Object> item : blocked) {
            if ("completion".equals(item.get("source_type"))) {
                filter = item;
                break;
            }
        }
        if (filter == null && !blocked.isEmpty()) filter = blocked.get(0);
        if (filter == null) return null;
        Object rules = filter.get("content_filter_raw");
        if (rules instanceof List<?> ruleList) {
            for (Object rule : ruleList) {
                if (rule instanceof Map<?, ?> r && "BLOCK".equals(r.get("action")) && Boolean.TRUE.equals(r.get("result"))) {
                    Object label = r.get("label");
                    if (label instanceof String s) return s;
                }
            }
        }
        return Shared.contentFilterCategory(filter.get("content_filter_results"));
    }

    /**
     * Upstream `mapFinishReason`. The incomplete reason is read tri-state: undefined (null), explicit JSON null
     * (JSON_NULL), or the string.
     */
    private static String mapFinishReason(Map<String, Object> event, boolean hasFunctionCall) {
        Object reason = incompleteReason(event);
        if (reason == null) {
            if (hasFunctionCall) return "tool-calls";
            if ("response.incomplete".equals(event.get("type"))) return "unknown";
            return "stop";
        }
        if ("max_output_tokens".equals(reason)) return "length";
        if ("content_filter".equals(reason)) return "content-filter";
        return hasFunctionCall ? "tool-calls" : "unknown";
    }

    /** `event.response?.incomplete_details?.reason` as tri-state (null undefined, JSON_NULL, or string). */
    private static Object incompleteReason(Map<String, Object> event) {
        Map<String, Object> response = obj(event, "response");
        Map<String, Object> details = obj(response, "incomplete_details");
        if (details == null || !details.containsKey("reason")) return null;
        Object reason = details.get("reason");
        return reason == null ? JSON_NULL : reason;
    }

    /** The request's model. Messages.LLMRequest carries it as Object; the resolved route always supplies a Model. */
    static Model modelOf(LLMRequest request) {
        return (Model) request.model();
    }

    /** The language-kind fields of a model (api, capabilities), or null when the model carries none. */
    static Model.LanguageFields languageFields(Model model) {
        return model.fields() != null && model.fields().get("language") instanceof Model.LanguageFields lf ? lf : null;
    }

    /** The model as the {capabilities: {cache: {affinity}}} shape Shared.promptCacheKey reads. */
    static Map<String, Object> modelMap(Model model) {
        Model.LanguageFields fields = languageFields(model);
        Object cache = fields != null && fields.capabilities() instanceof Capabilities caps ? caps.cache() : null;
        Object affinity = cache instanceof Capabilities.CacheCapability cc ? cc.affinity() : null;
        return m("capabilities", m("cache", m("affinity", affinity)));
    }

    /** Upstream `metadataKey`. */
    public static String metadataKey(Model model) {
        Model.LanguageFields fields = languageFields(model);
        String key = fields != null && fields.api() instanceof Api.Http http ? http.metadataKey() : null;
        return key != null ? key : "openresponses";
    }

    /** Upstream `nativeMetadata`. */
    public static Map<String, Map<String, Object>> nativeMetadata(ParserState state, Map<String, Object> metadata) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        out.put(state.metadataKey, metadata);
        return out;
    }

    private static StepResult onOutputTextDelta(ParserState state, Map<String, Object> event, String id) {
        String delta = str(event, "delta");
        if (!nonEmpty(delta) || state.message == null || !id.equals(state.message.id())) return noop(state);
        List<StreamEvent> events = new ArrayList<>();
        Object phase = state.message.phase();
        Map<String, Object> inner = m("itemId", id);
        if (phase != null) inner.put("phase", phaseValue(phase));
        Map<String, Map<String, Object>> metadata = nativeMetadata(state, inner);
        Lifecycle.State lifecycle = Lifecycle.textStart(state.lifecycle, events, id, metadata);
        ParserState next = state.copy();
        next.lifecycle = Lifecycle.textDelta(lifecycle, events, id, delta, metadata);
        return new StepResult(next, events);
    }

    private static StepResult onOutputTextDone(ParserState state, Map<String, Object> event, String id) {
        if (state.message != null && id.equals(state.message.id())) {
            if (state.lifecycle.text().contains(id) || str(event, "text") == null) return noop(state);
            Map<String, Object> withDelta = new LinkedHashMap<>(event);
            withDelta.put("delta", str(event, "text"));
            return onOutputTextDelta(state, withDelta, id);
        }
        List<StreamEvent> events = new ArrayList<>();
        ParserState next = state.copy();
        next.lifecycle = Lifecycle.textEnd(state.lifecycle, events, id, null, null);
        return new StepResult(next, events);
    }

    /** Upstream `decodeMessagePart`: output_text or refusal, else null. */
    private static Map<String, Object> decodeMessagePart(Object part) {
        if (!(part instanceof Map<?, ?> p)) return null;
        if ("output_text".equals(p.get("type")) && p.get("text") instanceof String) return castMap(p);
        if ("refusal".equals(p.get("type")) && p.get("refusal") instanceof String) return castMap(p);
        return null;
    }

    private static Map<String, Object> decodeSummaryPart(Object part) {
        if (part instanceof Map<?, ?> p && "summary_text".equals(p.get("type")) && p.get("text") instanceof String)
            return castMap(p);
        return null;
    }

    private static Map<String, Object> decodeReasoningPart(Object part) {
        if (part instanceof Map<?, ?> p && "reasoning_text".equals(p.get("type")) && p.get("text") instanceof String)
            return castMap(p);
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> p) {
        return (Map<String, Object>) p;
    }

    private static String joinReasoningText(List<String> parts) {
        boolean any = false;
        for (String part : parts) if (part != null && !part.isEmpty()) any = true;
        if (!any) return null;
        List<String> kept = new ArrayList<>();
        for (String part : parts) if (part != null) kept.add(part);
        return String.join("\n\n", kept);
    }

    private static String outputItemID(ParserState state, Map<String, Object> event) {
        Integer index = intOf(event, "output_index");
        String fromSlot = index == null ? null : state.outputItems.get(index);
        return fromSlot != null ? fromSlot : str(event, "item_id");
    }

    private static Integer intOf(Map<String, ?> source, String key) {
        Object v = get(source, key);
        return v instanceof Number n ? n.intValue() : null;
    }

    /**
     * Upstream `resolveItem`: the item adopts the id already open in its output slot, else keeps its id, else a
     * locally minted one.
     */
    private static Map<String, Object> resolveItem(ParserState state, Map<String, Object> item, Integer index) {
        Map<String, Object> out = new LinkedHashMap<>(item);
        String slot = index == null ? null : state.outputItems.get(index);
        String type = str(item, "type");
        String prefix = type == null ? "item" : ITEM_ID_PREFIX.getOrDefault(type, "item");
        String id = slot != null ? slot : str(item, "id");
        if (id == null) id = prefix + "_" + java.util.UUID.randomUUID().toString().replace("-", "");
        out.put("id", id);
        return out;
    }

    /** Upstream `normalize`: registered output slots are authoritative for item_id routing. */
    public static Map<String, Object> normalize(ParserState state, Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>(input);
        if (input.get("item_id") != null) out.put("item_id", outputItemID(state, input));
        Map<String, Object> item = obj(input, "item");
        if (item != null) out.put("item", resolveItem(state, item, intOf(input, "output_index")));
        return out;
    }

    private static StepResult startReasoningSummaryPart(ParserState state, String itemID, int index) {
        ReasoningStreamItem item = state.reasoningItems.get(itemID);
        if (item == null || index == 0 || item.summaryParts.containsKey(index)) return noop(state);

        List<StreamEvent> events = new ArrayList<>();
        Lifecycle.State lifecycle = state.lifecycle;
        for (Map.Entry<Integer, String> entry : item.summaryParts.entrySet()) {
            if ("concluded".equals(entry.getValue())) continue;
            lifecycle = Lifecycle.reasoningEnd(
                    lifecycle, events, itemID + ":" + entry.getKey(),
                    nativeMetadata(state, m("itemId", itemID)), null);
        }
        lifecycle = Lifecycle.reasoningStart(
                lifecycle, events, itemID + ":" + index,
                nativeMetadata(state, m("itemId", itemID, "reasoningEncryptedContent", item.encryptedContent)));

        TreeMap<Integer, String> parts = new TreeMap<>();
        for (Map.Entry<Integer, String> entry : item.summaryParts.entrySet()) {
            parts.put(entry.getKey(), "concluded".equals(entry.getValue()) ? entry.getValue() : "concluded");
        }
        parts.put(index, "active");

        Map<String, ReasoningStreamItem> reasoningItems = new LinkedHashMap<>(state.reasoningItems);
        reasoningItems.put(itemID, item.withSummaryParts(parts));
        ParserState next = state.copy();
        next.lifecycle = lifecycle;
        next.reasoningItems = reasoningItems;
        return new StepResult(next, events);
    }

    /** Upstream `onReasoningDelta`. */
    public static StepResult onReasoningDelta(ParserState state, Map<String, Object> event, String itemID) {
        ReasoningStreamItem item = state.reasoningItems.get(itemID);
        String delta = str(event, "delta");
        if (!nonEmpty(delta) || item == null) return noop(state);
        int index = intOf(event, "summary_index") != null ? intOf(event, "summary_index") : 0;
        if ("concluded".equals(item.summaryParts.get(index))) return noop(state);
        StepResult started = startReasoningSummaryPart(state, itemID, index);
        ReasoningStreamItem current = started.state().reasoningItems.get(itemID);
        if (current == null) return started;
        List<StreamEvent> events = new ArrayList<>(started.events());
        Set<Integer> deltaIndexes = new LinkedHashSet<>(current.deltaIndexes);
        deltaIndexes.add(index);
        ParserState next = started.state().copy();
        next.lifecycle = Lifecycle.reasoningDelta(started.state().lifecycle, events, itemID + ":" + index, delta,
                nativeMetadata(started.state(), m("itemId", itemID, "reasoningEncryptedContent", current.encryptedContent)));
        Map<String, ReasoningStreamItem> reasoningItems = new LinkedHashMap<>(started.state().reasoningItems);
        reasoningItems.put(itemID, current.withDeltaIndexes(deltaIndexes));
        next.reasoningItems = reasoningItems;
        return new StepResult(next, events);
    }

    /** Upstream `onReasoningDone`: reconcile a final text only when that summary index streamed no delta. */
    public static StepResult onReasoningDone(ParserState state, Map<String, Object> event, String itemID) {
        ReasoningStreamItem item = state.reasoningItems.get(itemID);
        String text = str(event, "text");
        if (item == null || text == null) return noop(state);
        int index = intOf(event, "summary_index") != null ? intOf(event, "summary_index") : 0;
        if (item.deltaIndexes.contains(index)) return noop(state);
        Map<String, Object> withDelta = new LinkedHashMap<>(event);
        withDelta.put("delta", text);
        return onReasoningDelta(state, withDelta, itemID);
    }

    private static Map<String, Map<String, Object>> reasoningMetadata(ParserState state, Map<String, Object> item) {
        return nativeMetadata(state, m(
                "itemId", str(item, "id"),
                "reasoningEncryptedContent", str(item, "encrypted_content")));
    }

    /** Upstream `onOutputItemAdded`. */
    private static StepResult onOutputItemAdded(ParserState state, Map<String, Object> event) {
        Map<String, Object> item = obj(event, "item");
        if (item == null) return noop(state);
        String type = str(item, "type");
        String itemId = str(item, "id");
        if ("message".equals(type)) {
            Object phase = phaseOf(item, "phase");
            // A new message closes earlier messages, including ones that never streamed.
            List<StreamEvent> events = new ArrayList<>();
            Lifecycle.State lifecycle = state.lifecycle;
            List<String> open = new ArrayList<>(state.lifecycle.text());
            for (String id : open) {
                if (id.equals(itemId)) continue;
                Map<String, Object> inner = m("itemId", id);
                if (state.message != null && id.equals(state.message.id()) && state.message.phase() != null)
                    inner.put("phase", phaseValue(state.message.phase()));
                lifecycle = Lifecycle.textEnd(lifecycle, events, id, nativeMetadata(state, inner), null);
            }
            Object nextPhase = phase == null && state.message != null && itemId.equals(state.message.id())
                    ? state.message.phase() : phase;
            ParserState next = state.copy();
            next.lifecycle = lifecycle;
            next.message = new MessageRef(itemId, nextPhase);
            return new StepResult(next, events);
        }
        if ("reasoning".equals(type)) {
            if (state.reasoningItems.containsKey(itemId)) return noop(state);
            List<StreamEvent> events = new ArrayList<>();
            Lifecycle.State lifecycle = Lifecycle.reasoningStart(
                    state.lifecycle, events, itemId + ":0", reasoningMetadata(state, item));
            TreeMap<Integer, String> parts = new TreeMap<>();
            parts.put(0, "active");
            Map<String, ReasoningStreamItem> reasoningItems = new LinkedHashMap<>(state.reasoningItems);
            reasoningItems.put(itemId, new ReasoningStreamItem(str(item, "encrypted_content"), parts, new HashSet<>()));
            ParserState next = state.copy();
            next.lifecycle = lifecycle;
            next.reasoningItems = reasoningItems;
            return new StepResult(next, events);
        }
        String callId = str(item, "call_id");
        if ((!"function_call".equals(type) && !"custom_tool_call".equals(type)) || !nonEmpty(callId)) return noop(state);
        if (state.tools.containsKey(itemId)) return noop(state);
        boolean custom = "custom_tool_call".equals(type);
        Map<String, Map<String, Object>> metadata = nativeMetadata(state, OpenAIFreeform.metadata(itemId, custom));
        List<StreamEvent> events = new ArrayList<>();
        Lifecycle.State lifecycle = Lifecycle.start(state.lifecycle);
        String name = str(item, "name") != null ? str(item, "name") : "";
        String namespace = str(item, "namespace");
        Map<String, PendingTool> tools = ToolStream.start(state.tools, itemId, new PendingTool(
                callId, name, namespace, custom ? "" : (str(item, "arguments") != null ? str(item, "arguments") : ""), null, metadata));
        AppendOutcome<String> opened = custom
                ? ToolStream.append(tools, itemId, OpenAIFreeform.streamStart(state.custom.get(name), rawInput(item)))
                : null;
        events.add(new ToolInputStart(callId, name, namespace, null, metadata));
        if (opened != null) events.addAll(opened.events());
        ParserState next = state.copy();
        next.lifecycle = lifecycle;
        next.tools = opened != null ? opened.tools() : tools;
        return new StepResult(next, events);
    }

    private static String rawInput(Map<String, Object> item) {
        Object input = item.get("input");
        return input instanceof String s ? s : "";
    }

    private static StepResult onReasoningSummaryPartAdded(ParserState state, Map<String, Object> event) {
        String itemId = str(event, "item_id");
        Integer index = intOf(event, "summary_index");
        if (itemId == null || index == null) return noop(state);
        return startReasoningSummaryPart(state, itemId, index);
    }

    private static StepResult onReasoningSummaryPartDone(ParserState state, Map<String, Object> event) {
        String itemId = str(event, "item_id");
        Integer index = intOf(event, "summary_index");
        if (itemId == null || index == null) return noop(state);
        ReasoningStreamItem item = state.reasoningItems.get(itemId);
        if (item == null) return noop(state);
        if (!"active".equals(item.summaryParts.get(index))) return noop(state);
        TreeMap<Integer, String> parts = new TreeMap<>(item.summaryParts);
        parts.put(index, "can-conclude");
        Map<String, ReasoningStreamItem> reasoningItems = new LinkedHashMap<>(state.reasoningItems);
        reasoningItems.put(itemId, item.withSummaryParts(parts));
        ParserState next = state.copy();
        next.reasoningItems = reasoningItems;
        return new StepResult(next, NO_EVENTS);
    }

    /** Upstream `onFunctionCallArgumentsDelta`. Failures from ToolStream are thrown as Eff.Failed. */
    private static StepResult onFunctionCallArgumentsDelta(ParserState state, Map<String, Object> event) {
        String itemId = str(event, "item_id");
        if (itemId == null) return noop(state);
        PendingTool tool = state.tools.get(itemId);
        if (tool == null) return noop(state);
        boolean done = "response.function_call_arguments.done".equals(event.get("type"));
        String finalArgs = done ? str(event, "arguments") : null;
        if (done && finalArgs == null) return noop(state);
        if (finalArgs != null && !finalArgs.startsWith(tool.input())) {
            ParserState next = state.copy();
            next.tools = ToolStream.start(state.tools, itemId, new PendingTool(
                    tool.id(), tool.name(), tool.namespace(), finalArgs, tool.providerExecuted(), tool.native_()));
            return new StepResult(next, NO_EVENTS);
        }
        String delta = finalArgs == null ? str(event, "delta") : finalArgs.substring(tool.input().length());
        if (!nonEmpty(delta)) return noop(state);
        Object appended = ToolStream.appendExisting(
                state.id, state.tools, itemId, delta, state.name + " tool argument delta is missing its tool call");
        if (appended instanceof AIError error) throw new Eff.Failed(error);
        @SuppressWarnings("unchecked")
        AppendOutcome<String> result = (AppendOutcome<String>) appended;
        List<StreamEvent> events = new ArrayList<>();
        Lifecycle.State lifecycle = result.events().isEmpty() ? state.lifecycle : Lifecycle.start(state.lifecycle);
        events.addAll(result.events());
        ParserState next = state.copy();
        next.lifecycle = lifecycle;
        next.tools = result.tools();
        return new StepResult(next, events);
    }

    /** Upstream `onOutputItemDone`. */
    private static StepResult onOutputItemDone(ParserState state, Map<String, Object> item) {
        if (item == null) return noop(state);
        String type = str(item, "type");
        String itemId = str(item, "id");

        if ("compaction".equals(type)) {
            if (!(item.get("encrypted_content") instanceof String encrypted))
                throw eventError(state.id, "Compaction output is missing its encrypted content");
            if (state.completedCompactions.contains(itemId)) return noop(state);
            List<StreamEvent> events = new ArrayList<>();
            Lifecycle.State lifecycle = Lifecycle.start(state.lifecycle);
            events.add(StreamEvent.compaction(CompactionPart.make(state.provider, itemId, encrypted, null, false)));
            Set<String> completed = new LinkedHashSet<>(state.completedCompactions);
            completed.add(itemId);
            ParserState next = state.copy();
            next.lifecycle = lifecycle;
            next.completedCompactions = completed;
            return new StepResult(next, events);
        }

        if ("message".equals(type)) {
            boolean active = state.message != null && itemId.equals(state.message.id());
            Object itemPhase = phaseOf(item, "phase");
            Object phase = itemPhase == null && active ? state.message.phase() : itemPhase;
            List<?> parts = item.get("content") instanceof List<?> l ? l : List.of();
            List<String> content = new ArrayList<>();
            for (Object part : parts) {
                Map<String, Object> decoded = decodeMessagePart(part);
                if (decoded == null) continue;
                content.add("output_text".equals(decoded.get("type")) ? (String) decoded.get("text") : (String) decoded.get("refusal"));
            }
            String text = content.isEmpty() ? null : String.join("", content);
            Map<String, Object> inner = m("itemId", itemId);
            if (phase != null) inner.put("phase", phaseValue(phase));
            Map<String, Map<String, Object>> metadata = nativeMetadata(state, inner);
            List<StreamEvent> events = new ArrayList<>();
            Lifecycle.State lifecycle = nonEmpty(text)
                    ? Lifecycle.textStart(state.lifecycle, events, itemId, metadata)
                    : state.lifecycle;
            ParserState next = state.copy();
            next.lifecycle = Lifecycle.textEnd(lifecycle, events, itemId, metadata, text);
            next.message = active ? null : state.message;
            return new StepResult(next, events);
        }

        if ("function_call".equals(type) || "custom_tool_call".equals(type)) {
            String callId = str(item, "call_id");
            String name = str(item, "name");
            if (!nonEmpty(callId) || !nonEmpty(name)) return noop(state);
            boolean custom = "custom_tool_call".equals(type);
            Map<String, Map<String, Object>> metadata = nativeMetadata(state, OpenAIFreeform.metadata(itemId, custom));
            boolean registered = state.tools.containsKey(itemId);
            Map<String, PendingTool> started = registered
                    ? state.tools
                    : ToolStream.start(state.tools, itemId, new PendingTool(callId, name, str(item, "namespace"), "", null, metadata));
            // A custom call's final raw text sets its input, so it finishes without an override.
            OpenAIFreeform.Closed<String> closed = custom
                    ? OpenAIFreeform.close(started, List.of(itemId), state.custom, state.metadataKey, rawInput(item))
                    : null;
            FinishResult<String> result = Eff.await(ToolStream.finish(
                    state.id, closed != null ? closed.tools() : started, itemId, custom ? null : str(item, "arguments")));
            List<StreamEvent> finished = new ArrayList<>();
            if (closed != null) finished.addAll(closed.events());
            finished.addAll(result.events());
            // A done-only call never streamed a start event, so open its lifecycle here.
            List<StreamEvent> resultEvents = new ArrayList<>();
            if (registered || finished.isEmpty()) {
                resultEvents.addAll(finished);
            } else {
                resultEvents.add(new ToolInputStart(callId, name, str(item, "namespace"), null, metadata));
                resultEvents.addAll(finished);
            }
            Lifecycle.State lifecycle = resultEvents.isEmpty() ? state.lifecycle : Lifecycle.start(state.lifecycle);
            boolean sawCall = false;
            for (StreamEvent event : resultEvents) {
                if ("tool-call".equals(event.type()) || "tool-input-error".equals(event.type())) sawCall = true;
            }
            ParserState next = state.copy();
            next.lifecycle = lifecycle;
            next.hasFunctionCall = sawCall || state.hasFunctionCall;
            next.tools = result.tools();
            return new StepResult(next, resultEvents);
        }

        if ("reasoning".equals(type)) {
            Map<String, Map<String, Object>> metadata = reasoningMetadata(state, item);
            List<String> summary = new ArrayList<>();
            if (item.get("summary") instanceof List<?> summaryParts) {
                for (Object part : summaryParts) {
                    Map<String, Object> decoded = decodeSummaryPart(part);
                    // Keep missing entries so the array still matches the provider's summary indexes.
                    summary.add(decoded == null ? null : (String) decoded.get("text"));
                }
            }
            List<String> content = new ArrayList<>();
            if (item.get("content") instanceof List<?> reasoningParts) {
                for (Object part : reasoningParts) {
                    Map<String, Object> decoded = decodeReasoningPart(part);
                    if (decoded != null) content.add((String) decoded.get("text"));
                }
            }
            String itemText = joinReasoningText(summary);
            if (itemText == null) itemText = joinReasoningText(content);
            List<StreamEvent> events = new ArrayList<>();
            ReasoningStreamItem reasoningItem = state.reasoningItems.get(itemId);
            if (reasoningItem != null) {
                Lifecycle.State lifecycle = state.lifecycle;
                int fragmentCount = reasoningItem.summaryParts.size();
                for (Map.Entry<Integer, String> fragment : reasoningItem.summaryParts.entrySet()) {
                    if ("concluded".equals(fragment.getValue())) continue;
                    // Do not repeat earlier summaries that were already emitted as separate fragments.
                    String finalText = fragmentCount == 1 ? itemText
                            : (fragment.getKey() < summary.size() ? summary.get(fragment.getKey()) : null);
                    lifecycle = Lifecycle.reasoningEnd(lifecycle, events, itemId + ":" + fragment.getKey(), metadata,
                            nonEmpty(finalText) ? finalText : null);
                }
                Map<String, ReasoningStreamItem> reasoningItems = new LinkedHashMap<>(state.reasoningItems);
                reasoningItems.remove(itemId);
                ParserState next = state.copy();
                next.lifecycle = lifecycle;
                next.reasoningItems = reasoningItems;
                return new StepResult(next, events);
            }
            Lifecycle.State lifecycle = Lifecycle.start(state.lifecycle);
            events.add(new ReasoningStart(itemId, metadata));
            events.add(new ReasoningEnd(itemId, itemText, metadata));
            ParserState next = state.copy();
            next.lifecycle = lifecycle;
            return new StepResult(next, events);
        }

        return noop(state);
    }

    /** Upstream `onResponseFinish`. */
    private static StepResult onResponseFinish(ParserState state, Map<String, Object> event) {
        ParserState current = state;
        List<StreamEvent> events = new ArrayList<>();
        if ("response.completed".equals(event.get("type"))) {
            Map<String, Object> response = obj(event, "response");
            List<?> output = response != null && response.get("output") instanceof List<?> l ? l : List.of();
            // An output item's array position is its output index.
            for (int index = 0; index < output.size(); index++) {
                Map<String, Object> item = resolveItem(state, castMap((Map<?, ?>) output.get(index)), index);
                String itemId = str(item, "id");
                String type = str(item, "type");
                // Terminal recovery cannot insert a checkpoint before already-emitted content.
                if ("compaction".equals(type) && state.lifecycle.started() && !state.completedCompactions.contains(itemId))
                    throw eventError(state.id, "Cannot recover a compaction checkpoint after output has been emitted");
                boolean recoverable = "compaction".equals(type)
                        || (("function_call".equals(type) || "custom_tool_call".equals(type))
                                && current.tools.containsKey(itemId));
                if (!recoverable) continue;
                StepResult emitted = onOutputItemDone(current, item);
                current = emitted.state();
                events.addAll(emitted.events());
            }
            // Some compatible providers omit output_item.done even after completing the response.
            List<String> customKeys = new ArrayList<>();
            for (String key : current.tools.keySet()) {
                Map<String, Object> nativeMeta = obj(current.tools.get(key).native_(), current.metadataKey);
                if (nativeMeta != null && Boolean.TRUE.equals(nativeMeta.get("custom"))) customKeys.add(key);
            }
            OpenAIFreeform.Closed<String> open = OpenAIFreeform.close(current.tools, customKeys, current.custom, current.metadataKey, null);
            events.addAll(open.events());
            FinishResult<String> pending = Eff.await(ToolStream.finishAll(current.id, open.tools()));
            boolean sawCall = false;
            for (StreamEvent e : pending.events()) {
                if ("tool-call".equals(e.type()) || "tool-input-error".equals(e.type())) sawCall = true;
            }
            current = current.copy();
            current.tools = pending.tools();
            current.hasFunctionCall = current.hasFunctionCall || sawCall;
            events.addAll(pending.events());
        }
        String reason = mapFinishReason(event, current.hasFunctionCall);
        Map<String, Object> response = obj(event, "response");
        Object rawReason = untri(incompleteReason(event));
        String detail = "content-filter".equals(reason)
                ? contentFilterCategory(response == null ? null : response.get("content_filters"))
                : null;
        Usage usage = mapUsage(response == null ? null : obj(response, "usage"), current.metadataKey, event, response);
        String responseId = response == null ? null : str(response, "id");
        String serviceTier = response == null ? null : str(response, "service_tier");
        Map<String, Map<String, Object>> nativeMeta = nonEmpty(responseId) || nonEmpty(serviceTier)
                ? nativeMetadata(current, m("responseId", responseId, "serviceTier", serviceTier))
                : null;
        FinishDetails details = new FinishDetails(reason, detail, rawReason instanceof String raw ? raw : null);
        ParserState next = current.copy();
        next.lifecycle = Lifecycle.finish(current.lifecycle, events, details, usage, nativeMeta);
        return new StepResult(next, events);
    }

    /** Error code and message from wherever the frame put them; top-level fields win over nested ones. */
    public record ErrorDetail(String message, String code) {}

    public static ErrorDetail errorDetail(Map<String, Object> event) {
        Object raw = event.get("error");
        if (raw == null) {
            Map<String, Object> response = obj(event, "response");
            raw = response == null ? null : response.get("error");
        }
        Map<String, Object> nested = null;
        if (raw instanceof String s) nested = m("message", s);
        else if (raw instanceof Map<?, ?> r) nested = castMap(r);
        String message = asText(event.get("message"));
        if (message == null) message = nested == null ? null : asText(nested.get("message"));
        String code = asText(event.get("code"));
        if (code == null) code = nested == null ? null : asText(nested.get("code"));
        return new ErrorDetail(message, code);
    }

    /**
     * Upstream `providerFailure`. Prefixes the code when both are present, falls back to the raw frame when
     * neither decodes, and returns the AIError carrying the classified reason.
     */
    public static AIError providerFailure(Map<String, Object> event, String fallback) {
        return providerFailure(event, fallback, String.valueOf(Shared.encodeJson(event)));
    }

    public static AIError providerFailure(Map<String, Object> event, String fallback, String body) {
        ErrorDetail detail = errorDetail(event);
        String summary = detail.message() != null && detail.code() != null
                ? detail.code() + ": " + detail.message()
                : (detail.message() != null ? detail.message() : detail.code());
        String message = summary != null ? summary : ("{}".equals(body) ? fallback : body);
        Integer status = null;
        if (event.get("status") instanceof Number n) status = n.intValue();
        else if (event.get("status_code") instanceof Number n2) status = n2.intValue();
        boolean bareError = "error".equals(event.get("type"))
                && isMissing(event, "error")
                && isMissing(event, "response")
                && summary == null
                && status == null;
        Errors.AIErrorReason reason = bareError
                ? new ProviderInternalError(message, body, null, null, null)
                : ProviderError.classifyProviderFailure(
                        new ProviderError.ProviderFailure(message).status(status).rawBody(body));
        return new AIError(reason);
    }

    /** Upstream `terminal`. */
    public static boolean terminal(Map<String, Object> event) {
        return event.get("type") instanceof String type && TERMINAL_TYPES.contains(type);
    }

    /**
     * Upstream `step`. Callers pass events through {@link #normalize} first. Failures are thrown as Eff.Failed.
     */
    public static StepResult step(ParserState state, Map<String, Object> event) {
        String type = str(event, "type");
        if ("response.output_text.delta".equals(type) || "response.output_text.done".equals(type)) {
            String itemId = str(event, "item_id");
            if (itemId == null) throw eventError(state.id, type + " is missing item_id");
            return "response.output_text.delta".equals(type)
                    ? onOutputTextDelta(state, event, itemId)
                    : onOutputTextDone(state, event, itemId);
        }
        if ("response.refusal.delta".equals(type) || "response.refusal.done".equals(type)) {
            boolean delta = "response.refusal.delta".equals(type);
            Object value = delta ? event.get("delta") : event.get("refusal");
            String itemId = str(event, "item_id");
            if (itemId == null || !(value instanceof String text)) throw eventError(state.id, type + " is malformed");
            return delta
                    ? onOutputTextDelta(state, event, itemId)
                    : onOutputTextDone(state, withField(event, "text", text), itemId);
        }
        if ("response.reasoning.delta".equals(type) || "response.reasoning_summary_text.delta".equals(type)) {
            String itemId = str(event, "item_id");
            if (itemId == null) throw eventError(state.id, type + " is missing item_id");
            return onReasoningDelta(state, event, itemId);
        }
        if ("response.reasoning.done".equals(type)
                || "response.reasoning_summary_text.done".equals(type)
                || "response.reasoning_text.done".equals(type)) {
            String itemId = str(event, "item_id");
            if (itemId == null) throw eventError(state.id, type + " is missing item_id");
            return onReasoningDone(state, event, itemId);
        }
        if ("response.reasoning_summary_part.added".equals(type)) {
            if (str(event, "item_id") == null) throw eventError(state.id, type + " is missing item_id");
            return onReasoningSummaryPartAdded(state, event);
        }
        if ("response.reasoning_summary_part.done".equals(type)) {
            if (str(event, "item_id") == null) throw eventError(state.id, type + " is missing item_id");
            return onReasoningSummaryPartDone(state, event);
        }
        if ("response.output_item.added".equals(type)) {
            Map<String, Object> item = obj(event, "item");
            if (item != null && "reasoning".equals(str(item, "type"))
                    && !state.reasoningItems.containsKey(str(item, "id"))
                    && !state.lifecycle.reasoning().isEmpty())
                throw eventError(state.id, type + " started reasoning before the previous item ended");
            ParserState withSlot = state;
            Integer index = intOf(event, "output_index");
            if (index != null && item != null) {
                withSlot = state.copy();
                Map<Integer, String> slots = new HashMap<>(state.outputItems);
                slots.put(index, str(item, "id"));
                withSlot.outputItems = slots;
            }
            return onOutputItemAdded(withSlot, event);
        }
        if ("response.function_call_arguments.delta".equals(type) || "response.function_call_arguments.done".equals(type)) {
            if (str(event, "item_id") == null) throw eventError(state.id, type + " is missing item_id");
            return onFunctionCallArgumentsDelta(state, event);
        }
        if ("response.custom_tool_call_input.delta".equals(type)) {
            if (str(event, "item_id") == null) throw eventError(state.id, type + " is missing item_id");
            Map<String, Object> rewritten = new LinkedHashMap<>(event);
            rewritten.put("type", "response.function_call_arguments.delta");
            rewritten.put("delta", OpenAIFreeform.streamDelta(str(event, "delta") != null ? str(event, "delta") : ""));
            return onFunctionCallArgumentsDelta(state, rewritten);
        }
        if ("response.output_item.done".equals(type)) return onOutputItemDone(state, obj(event, "item"));
        if ("response.completed".equals(type) || "response.incomplete".equals(type)) return onResponseFinish(state, event);
        if ("response.failed".equals(type)) throw new Eff.Failed(providerFailure(event, state.name + " response failed"));
        if ("error".equals(type)) throw new Eff.Failed(providerFailure(event, state.name + " stream error"));
        return noop(state);
    }

    private static Map<String, Object> withField(Map<String, Object> event, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(event);
        copy.put(key, value);
        return copy;
    }

    // =============================================================================
    // Protocol
    // =============================================================================

    /** Upstream `initial`. */
    public static ParserState initial(LLMRequest request, ProviderAdapter adapter) {
        ParserState state = new ParserState();
        state.provider = modelOf(request).provider();
        state.completedCompactions = new LinkedHashSet<>();
        state.id = adapter.id();
        state.name = adapter.name();
        state.metadataKey = metadataKey(modelOf(request));
        state.hasFunctionCall = false;
        state.tools = ToolStream.empty();
        state.custom = OpenAIFreeform.tools(request);
        state.lifecycle = Lifecycle.initial();
        state.outputItems = new HashMap<>();
        state.message = null;
        state.reasoningItems = new LinkedHashMap<>();
        return state;
    }

    public static ParserState initial(LLMRequest request) {
        return initial(request, BASE_ADAPTER);
    }

    /** Upstream `supportsEffortUpdates`: only models that opt in get configuration_update. */
    public static boolean supportsEffortUpdates(LLMRequest request) {
        Model.LanguageFields fields = languageFields(modelOf(request));
        if (!(fields != null && fields.capabilities() instanceof Capabilities caps)) return false;
        return caps.reasoning() != null && Boolean.TRUE.equals(caps.reasoning().updates());
    }

    /** Upstream `protocol`. Not every Open Responses server accepts configuration_update, so only opted-in models get it. */
    public static final Protocol.Definition<Map<String, Object>, Map<String, Object>, Rec, ParserState> PROTOCOL =
            Protocol.make(new Protocol.Definition<>(
                    ADAPTER,
                    request -> Eff.fn(() -> fromRequest(request)),
                    new Protocol.ProtocolStream<>(
                            Event,
                            OpenResponses::initial,
                            (ParserState state, Rec event) -> Eff.fn(() -> {
                                StepResult result = step(state, normalize(state, event));
                                return new Protocol.Step<>(result.state(), result.events());
                            }),
                            OpenResponses::terminal,
                            null),
                    OpenResponses::supportsEffortUpdates,
                    null,
                    null,
                    null));

    /** Upstream `httpTransport`. */
    public static final HttpTransport.HttpJsonTransport<Map<String, Object>, String> HTTP_TRANSPORT =
            HttpTransport.sseJsonWith();

    /** Upstream `api`: the provider-neutral Responses baseline that Responses-compatible hosts serve. */
    public static final Api.Http API = Api.http(new Api.HttpInput(
            "responses", PROTOCOL, PATH, null, null, null, null, HTTP_TRANSPORT, null));

}
