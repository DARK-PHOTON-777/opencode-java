package opencode.ai.protocols;

/*
 * Port of opencode/packages/ai/src/protocols/openai-chat.ts (`export * as OpenAIChat`).
 *
 * Wire shapes are kept as Jackson ObjectNode trees (the JSON keys are upstream's, verbatim), so the request body
 * and the streamed event decoding do not need a typed mirror of every provider field. Mutable per-stream state
 * (ParserState) replaces the upstream immutable snapshots; the only observable snapshot (reasoning details at
 * finish time) is copied explicitly in finishEvents, as upstream does.
 *
 * Dependencies on sibling batches (same-path Java names, not yet on disk when this was written):
 *   protocols/Shared (ProviderShared), protocols/OpenAIFreeform, protocols/utils/{Cache,Lifecycle,ToolStream,
 *   OpenResponsesOptions}, protocols/OpenResponses (resolveParallelToolCalls), ProviderError (classifyProviderFailure),
 *   CachePolicy (placesMarkers, requestTTL), route/{Framing,Protocol,transport/HttpTransport,Api}, schema/*.
 */

import com.fasterxml.jackson.core.type.TypeReference;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Schema;
import opencode.ai.ApiInternal;
import opencode.ai.Media;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import opencode.ai.protocols.utils.Cache;
import opencode.ai.protocols.utils.Lifecycle;
import opencode.ai.protocols.utils.OpenResponsesOptions;
import opencode.ai.protocols.utils.ToolStream;
import opencode.ai.CachePolicy;
import opencode.ai.Model;
import opencode.ai.ProviderError;
import opencode.ai.ToolUpdates;
import opencode.ai.protocols.utils.ToolStream.PendingTool;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.Api;
import opencode.ai.route.Framing;
import opencode.ai.route.Protocol;
import opencode.ai.schema.*;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.SystemMessage;
import opencode.ai.schema.Messages.SystemPart;
import opencode.ai.schema.Messages.UserMessage;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ToolMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Events.FinishDetails;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolResultValue;
import opencode.ai.schema.Options.CacheHint;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.UnknownProviderError;
import opencode.ai.schema.Errors.ProviderInternalError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;

/** Chat Completions protocol: request lowering, streaming state machine and the OpenAI Chat route. */
public final class OpenAIChat {
    private OpenAIChat() {}

    static final String ADAPTER = "openai-chat";
    static final Set<String> RESERVED_REASONING_FIELDS = Set.of("role", "content", "refusal", "tool_calls");
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = "/chat/completions";
    static final ObjectMapper MAPPER = new ObjectMapper();
    static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    // ---- typed accessors: the schema is typed (Model.fields, LLMRequest.generation); Shared's helpers take maps ----
    static Model modelOf(LLMRequest request) {
        return (Model) request.model();
    }

    static Model.LanguageFields languageOf(Model model) {
        return model.language();
    }

    static Options.LanguageModelCompatibility compatibilityOf(Model model) {
        Model.LanguageFields l = languageOf(model);
        Object c = l != null ? l.compatibility() : model.fields() == null ? null : model.fields().get("compatibility");
        return c instanceof Options.LanguageModelCompatibility lc ? lc : null;
    }

    static Options.Capabilities capabilitiesOf(Model model) {
        Model.LanguageFields l = languageOf(model);
        return l != null && l.capabilities() instanceof Options.Capabilities c ? c : null;
    }

    static Api.Http apiOf(Model model) {
        Model.LanguageFields l = languageOf(model);
        // A model stores its API as a view (upstream model.api is the API record with the model's base URL shown).
        return l != null && l.api() != null && ApiInternal.internal(l.api()) instanceof Api.Http h ? h : null;
    }

    static String metadataKeyOf(Model model) {
        Api.Http api = apiOf(model);
        return api != null && api.metadataKey() != null ? api.metadataKey() : model.provider();
    }

    static String baseURLOf(Model model) {
        Api.Http api = apiOf(model);
        return api != null && api.baseURL() instanceof String s ? s : null;
    }

    static Options.GenerationOptionsFields genOf(LLMRequest request) {
        return request.generation() != null ? request.generation()
                : new Options.GenerationOptionsFields(null, null, null, null, null, null, null, null);
    }

    static Map<String, Map<String, Object>> nativeMap(Object value) {
        return value == null ? null : MAPPER.convertValue(value, new TypeReference<Map<String, Map<String, Object>>>() {});
    }

    /** Native metadata of a content part, keyed by the provider's metadata key. */
    static Map<String, Map<String, Object>> nativeOf(ContentPart part) {
        if (part instanceof TextPart t) return t.native_();
        if (part instanceof ReasoningPart r) return r.native_();
        if (part instanceof ToolCallPart c) return c.native_();
        if (part instanceof MediaPart m) return m.native_();
        if (part instanceof ToolResultPart r) return r.native_();
        return null;
    }

    static JsonNode nativeField(ContentPart part, String metadataKey, String field) {
        Map<String, Map<String, Object>> native_ = nativeOf(part);
        Map<String, Object> entry = native_ == null || metadataKey == null ? null : native_.get(metadataKey);
        Object v = entry == null ? null : entry.get(field);
        return v == null ? null : MAPPER.valueToTree(v);
    }

    static String inlineDataUrl(Media.Asset media) {
        return Eff.await(Shared.requireInlineMedia("OpenAI Chat", media)).dataUrl();
    }

    /** Native metadata as a `native` map, the shape the lifecycle helpers take. */
    static Map<String, Map<String, Object>> nativeFor(String metadataKey, String field, Object value) {
        return Map.of(metadataKey, Map.of(field, value));
    }

    // =========================================================================
    // Request body
    // =========================================================================
    /** Upstream `OpenAIChatCacheControl` = { type: "ephemeral", ttl? }. */
    public static ObjectNode cacheControl(String ttl) {
        ObjectNode n = JSON.objectNode().put("type", "ephemeral");
        if (ttl != null) n.put("ttl", ttl);
        return n;
    }

    /** Ordered Gemini `extra_content.google.thought_signature` shape (upstream `ExtraContent`). */
    static Optional<ObjectNode> decodeExtraContent(JsonNode value) {
        if (value == null || !value.isObject()) return Optional.empty();
        JsonNode google = value.get("google");
        if (google == null || !google.isObject()) return Optional.empty();
        JsonNode sig = google.get("thought_signature");
        if (sig == null || !sig.isTextual()) return Optional.empty();
        return Optional.of((ObjectNode) value.deepCopy());
    }

    /** Options accepted by fromRequest (upstream LoweringOptions). */
    public record LoweringOptions(
            java.util.function.Function<CacheHint, ObjectNode> cacheControl,
            java.util.function.UnaryOperator<String> toolCallID,
            AssistantProjector assistant) {
        public LoweringOptions() {
            this(null, null, null);
        }
    }

    @FunctionalInterface
    public interface AssistantProjector {
        ObjectNode apply(AssistantMessage source, ObjectNode message);
    }

    /** Per-message lowering options (upstream MessageLoweringOptions). */
    record MessageLowering(
            LoweringOptions base,
            String metadataKey,
            boolean requireAssistantContent,
            Map<String, OpenAIFreeform.Custom> custom) {}

    static java.util.function.Function<CacheHint, ObjectNode> cacheOf(LoweringOptions o) {
        return o == null ? null : o.cacheControl();
    }

    static ObjectNode cacheFor(LoweringOptions o, CacheHint hint) {
        var fn = cacheOf(o);
        return fn == null ? null : fn.apply(hint);
    }

    static String callId(LoweringOptions o, String id) {
        if (o == null || o.toolCallID() == null) return id;
        return o.toolCallID().apply(id);
    }

    /** Upstream lowerTool. */
    static ObjectNode lowerTool(ToolDefinition tool, LoweringOptions options, boolean supportsStrictMode, OpenAIFreeform.Custom custom) {
        ObjectNode out = JSON.objectNode();
        if (custom != null) {
            OpenAIFreeform.Grammar grammar = OpenAIFreeform.grammar(custom);
            out.put("type", "custom");
            ObjectNode c = out.putObject("custom");
            c.put("name", tool.name());
            c.put("description", OpenAIFreeform.description(tool, custom));
            if (grammar != null) {
                ObjectNode f = c.putObject("format");
                f.put("type", "grammar");
                ObjectNode g = f.putObject("grammar");
                g.put("syntax", grammar.syntax());
                g.put("definition", grammar.definition());
            } else {
                c.putObject("format").put("type", "text");
            }
        } else {
            out.put("type", "function");
            ObjectNode f = out.putObject("function");
            f.put("name", tool.name());
            f.put("description", tool.description());
            f.set("parameters", MAPPER.valueToTree(tool.inputSchema()));
            if (supportsStrictMode) f.put("strict", false);
        }
        ObjectNode cc = cacheFor(options, tool.cache());
        if (cc != null) out.set("cache_control", cc);
        return out;
    }

    /** Upstream lowerToolChoice (ProviderShared.matchToolChoice). */
    static JsonNode lowerToolChoice(ToolChoice toolChoice, Map<String, OpenAIFreeform.Custom> custom) {
        if (!(toolChoice instanceof ToolChoice.Forced forced)) return JSON.textNode(toolChoice.type());
        String name = forced.name();
        ObjectNode n = JSON.objectNode();
        if (custom.containsKey(name)) {
            n.put("type", "custom");
            n.putObject("custom").put("name", name);
        } else {
            n.put("type", "function");
            n.putObject("function").put("name", name);
        }
        return n;
    }

    /** A call replays as the type its tool is declared with in this request. */
    static ObjectNode lowerToolCall(ToolCallPart part, MessageLowering options) {
        OpenAIFreeform.Custom custom = options.custom().get(part.name());
        ObjectNode out = JSON.objectNode();
        out.put("id", callId(options.base(), part.id()));
        if (custom != null) {
            out.put("type", "custom");
            ObjectNode c = out.putObject("custom");
            c.put("name", part.name());
            JsonNode header = nativeField(part, options.metadataKey(), "header");
            c.put("input", OpenAIFreeform.toRaw(custom, part.input(), header != null && header.isTextual() ? header.asText() : null));
            return out;
        }
        out.put("type", "function");
        ObjectNode f = out.putObject("function");
        f.put("name", part.name());
        f.put("arguments", Shared.encodeJson(part.input() == null ? JSON.objectNode() : part.input()));
        decodeExtraContent(nativeField(part, options.metadataKey(), "extraContent"))
                .ifPresent(v -> out.set("extra_content", v));
        return out;
    }

    /** Upstream lowerMedia. */
    static ObjectNode lowerMedia(Media.Asset media, String filename) {
        ObjectNode out = JSON.objectNode();
        // Chat Completions accepts PDFs, and no other documents, as inline `file` parts; file URLs are not supported.
        if (media.mediaType().toLowerCase().equals("application/pdf")) {
            out.put("type", "file");
            ObjectNode file = out.putObject("file");
            file.put("filename", filename == null ? "document.pdf" : filename);
            file.put("file_data", inlineDataUrl(media));
            return out;
        }
        if (!media.kind().name().equalsIgnoreCase("image") && !media.kind().name().equalsIgnoreCase("video"))
            throw new Eff.Failed(Shared.invalidRequest("OpenAI Chat does not support media type " + media.mediaType()));
        String mediaUrl = Shared.mediaUrl(media);
        String url = mediaUrl != null ? mediaUrl : inlineDataUrl(media);
        if (media.kind().name().equalsIgnoreCase("video")) {
            out.put("type", "video_url");
            out.putObject("video_url").put("url", url);
        } else {
            out.put("type", "image_url");
            out.putObject("image_url").put("url", url);
        }
        return out;
    }

    static Optional<String> reasoningField(ReasoningPart part, String metadataKey) {
        JsonNode field = nativeField(part, metadataKey, "reasoningField");
        return field != null && field.isTextual() ? Optional.of(field.asText()) : Optional.empty();
    }

    /** Upstream reasoningDetails: undefined (null) unless some part carries structured details. */
    static List<JsonNode> reasoningDetails(List<ReasoningPart> parts, String metadataKey) {
        List<JsonNode> observed = new ArrayList<>();
        boolean any = false;
        for (ReasoningPart part : parts) {
            JsonNode details = nativeField(part, metadataKey, "reasoningDetails");
            if (details != null && details.isArray()) {
                any = true;
                details.forEach(observed::add);
            }
        }
        if (!any) return null;
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode d : knownReasoningDetails(observed)) out.add(lowerReasoningDetail(d));
        return out;
    }

    /** Kimi rejects its stream-only `index` on requests. */
    static JsonNode lowerReasoningDetail(JsonNode detail) {
        String type = detail.get("type").asText();
        if (type.equals("summary")) return JSON.objectNode().put("type", type).put("summary", detail.get("summary").asText());
        if (type.equals("encrypted")) return JSON.objectNode().put("type", type).put("encrypted", detail.get("encrypted").asText());
        return detail;
    }

    /** Latest reasoning_opaque across segments (interleaved reasoning sends one per segment). */
    static String reasoningOpaque(List<ReasoningPart> parts, String metadataKey) {
        String found = null;
        for (ReasoningPart part : parts) {
            JsonNode v = nativeField(part, metadataKey, "reasoningOpaque");
            if (v != null && v.isTextual()) found = v.asText();
        }
        return found;
    }

    static boolean isKimiDetail(JsonNode detail) {
        String t = detail.get("type").asText();
        return t.equals("summary") || t.equals("encrypted");
    }

    /** Upstream lowerUserMessage. */
    static ObjectNode lowerUserMessage(UserMessage message, LoweringOptions options) {
        List<ObjectNode> content = new ArrayList<>();
        for (ContentPart part : message.content()) {
            if (part instanceof TextPart t) {
                ObjectNode n = JSON.objectNode().put("type", "text").put("text", t.text());
                ObjectNode cc = cacheFor(options, t.cache());
                if (cc != null) n.set("cache_control", cc);
                content.add(n);
            } else if (part instanceof MediaPart m) {
                content.add(lowerMedia(m.media(), m.filename()));
            }
        }
        boolean allPlainText = content.stream().allMatch(p -> p.get("type").asText().equals("text") && !p.has("cache_control"));
        ObjectNode out = JSON.objectNode().put("role", "user");
        if (allPlainText) {
            StringBuilder sb = new StringBuilder();
            for (ObjectNode p : content) sb.append(p.get("text").asText());
            out.put("content", sb.toString());
        } else {
            ArrayNode arr = out.putArray("content");
            content.forEach(arr::add);
        }
        return out;
    }

    /** Upstream lowerAssistantMessage. */
    static ObjectNode lowerAssistantMessage(AssistantMessage message, String configuredField, boolean requireReasoning, MessageLowering options) {
        List<ObjectNode> content = new ArrayList<>();
        List<ReasoningPart> reasoning = new ArrayList<>();
        List<ObjectNode> toolCalls = new ArrayList<>();
        for (ContentPart part : message.content()) {
            if (!List.of("text", "reasoning", "tool-call").contains(part.type()))
                throw new Eff.Failed(Shared.unsupportedContent("OpenAI Chat", "assistant", List.of("text", "reasoning", "tool-call")));
            if (part instanceof TextPart t) {
                ObjectNode n = JSON.objectNode().put("type", "text").put("text", t.text());
                ObjectNode cc = cacheFor(options.base(), t.cache());
                if (cc != null) n.set("cache_control", cc);
                content.add(n);
            } else if (part instanceof ReasoningPart r) {
                reasoning.add(r);
            } else if (part instanceof ToolCallPart tc) {
                toolCalls.add(lowerToolCall(tc, options));
            }
        }
        StringBuilder text = new StringBuilder();
        for (ReasoningPart r : reasoning) text.append(r.text());
        List<JsonNode> details = reasoningDetails(reasoning, options.metadataKey());
        String observedField = null;
        for (ReasoningPart r : reasoning) {
            Optional<String> f = reasoningField(r, options.metadataKey());
            if (f.isPresent()) { observedField = f.get(); break; }
        }
        boolean fullyStructured = reasoning.stream().allMatch(r -> {
            JsonNode d = nativeField(r, options.metadataKey(), "reasoningDetails");
            return d != null && d.isArray();
        });
        String field;
        if (configuredField != null && (requireReasoning || !reasoning.isEmpty())) field = configuredField;
        else if (reasoning.isEmpty()) field = requireReasoning ? "reasoning_content" : null;
        else if (observedField != null) field = observedField;
        else if (!fullyStructured || requireReasoning) field = "reasoning_content";
        // Kimi always expects `reasoning_content` on replayed assistant messages, even when thinking arrived only
        // through structured details.
        else if (details != null && details.stream().anyMatch(OpenAIChat::isKimiDetail)) field = "reasoning_content";
        else field = null;

        String opaque = reasoningOpaque(reasoning, options.metadataKey());
        String reasoningText;
        if (reasoning.isEmpty() || (opaque != null && text.length() == 0)) reasoningText = requireReasoning ? "" : null;
        else reasoningText = text.toString();

        // A model that declares a different reasoning field reads reasoning there, so structured details and opaque
        // values from earlier turns must not be replayed.
        boolean replaysStructured = configuredField == null || configuredField.equals("reasoning_details");
        ObjectNode result = JSON.objectNode().put("role", "assistant");
        if (content.stream().anyMatch(p -> p.has("cache_control"))) {
            ArrayNode arr = result.putArray("content");
            content.forEach(arr::add);
        } else if (content.isEmpty() && !toolCalls.isEmpty()) {
            if (options.requireAssistantContent()) result.put("content", "");
            else result.putNull("content");
        } else {
            StringBuilder joined = new StringBuilder();
            for (ObjectNode p : content) joined.append(p.get("text").asText());
            result.put("content", joined.toString());
        }
        if (!toolCalls.isEmpty()) {
            ArrayNode arr = result.putArray("tool_calls");
            toolCalls.forEach(arr::add);
        }
        if (details != null && replaysStructured) {
            ArrayNode arr = result.putArray("reasoning_details");
            details.forEach(arr::add);
        }
        if (opaque != null && replaysStructured) result.put("reasoning_opaque", opaque);

        // `reasoning_details` is the structured list itself, so scalar text must not be written over it.
        if (field == null || reasoningText == null || field.equals("reasoning_details")) return result;
        result.put(field, reasoningText);
        return result;
    }

    /** Result of lowering tool messages: the tool messages plus attachments to be emitted as a user message. */
    record LoweredTools(List<ObjectNode> messages, List<ObjectNode> attachments) {}

    /** Upstream lowerToolMessages. */
    static LoweredTools lowerToolMessages(ToolMessage message, LoweringOptions options) {
        List<ObjectNode> messages = new ArrayList<>();
        List<ObjectNode> attachments = new ArrayList<>();
        for (ToolResultPart part : message.content()) {
            ToolResultValue result = part.result();
            if (!"content".equals(result.type())) {
                Map<String, Object> resultMap = new LinkedHashMap<>();
                resultMap.put("type", result.type());
                resultMap.put("value", result.value());
                messages.add(toolMessage(callId(options, part.id()), Shared.toolResultText(resultMap), cacheFor(options, part.cache())));
                continue;
            }
            List<?> content = (List<?>) result.value();
            StringBuilder text = new StringBuilder();
            boolean first = true;
            for (Object item : content) {
                if (!(item instanceof Map<?, ?> tc) || !"text".equals(tc.get("type"))) continue;
                if (!first) text.append('\n');
                text.append(String.valueOf(tc.get("text")));
                first = false;
            }
            messages.add(toolMessage(callId(options, part.id()), text.toString(), cacheFor(options, part.cache())));
            for (Object item : content) {
                if (item instanceof Map<?, ?> fc && "file".equals(fc.get("type"))) {
                    Map<?, ?> media = Shared.toolFileMedia(String.valueOf(fc.get("uri")), String.valueOf(fc.get("mime")),
                            fc.get("name") == null ? null : String.valueOf(fc.get("name")));
                    attachments.add(lowerMedia((Media.Asset) media.get("media"), (String) media.get("filename")));
                }
            }
        }
        return new LoweredTools(messages, attachments);
    }

    /** Chat cache breakpoints belong on text content parts, not on the message itself. */
    static ObjectNode toolMessage(String toolCallID, String text, ObjectNode cacheControl) {
        ObjectNode out = JSON.objectNode().put("role", "tool").put("tool_call_id", toolCallID);
        if (cacheControl == null) {
            out.put("content", text);
        } else {
            ArrayNode arr = out.putArray("content");
            arr.addObject().put("type", "text").put("text", text).set("cache_control", cacheControl);
        }
        return out;
    }

    static List<ObjectNode> lowerMessage(Message message, String reasoningField, boolean requireReasoning, MessageLowering options) {
        if (message instanceof UserMessage u) return List.of(lowerUserMessage(u, options.base()));
        AssistantMessage a = (AssistantMessage) message;
        ObjectNode lowered = lowerAssistantMessage(a, reasoningField, requireReasoning, options);
        ObjectNode projected = options.base().assistant() == null ? null : options.base().assistant().apply(a, lowered);
        return List.of(projected != null ? projected : lowered);
    }

    /** Upstream lowerMessages (the system and attachment ordering rules are kept as written). */
    static List<ObjectNode> lowerMessages(LLMRequest request, LoweringOptions options, Map<String, OpenAIFreeform.Custom> custom) {
        List<ObjectNode> messages = new ArrayList<>();
        if (!request.system().isEmpty()) {
            boolean anyCache = request.system().stream().anyMatch(p -> p.cache() != null);
            ObjectNode sys = JSON.objectNode().put("role", "system");
            if (anyCache && cacheOf(options) != null) {
                ArrayNode arr = sys.putArray("content");
                for (SystemPart p : request.system()) {
                    arr.addObject().put("type", "text").put("text", p.text())
                            .set("cache_control", cacheFor(options, p.cache()));
                }
            } else {
                sys.put("content", Shared.joinText(request.system().stream().map(SystemPart::text).toList()));
            }
            messages.add(sys);
        }
        Model model = modelOf(request);
        Options.LanguageModelCompatibility compat = compatibilityOf(model);
        String modelID = model.id().toLowerCase();
        String baseURL = baseURLOf(model);
        boolean requireReasoning = compat != null && compat.requireReasoning() != null
                ? compat.requireReasoning()
                : (compat != null && compat.reasoningField() != null)
                        || model.provider().equals("deepseek")
                        || (baseURL != null && baseURL.toLowerCase().contains("deepseek.com"))
                        || modelID.contains("deepseek");
        String reasoningField = compat == null ? null : compat.reasoningField();
        boolean mistral = List.of("mistral", "devstral", "codestral", "pixtral", "mixtral").stream().anyMatch(modelID::contains);
        String metadataKey = metadataKeyOf(model);
        boolean requireAssistantContent = compat != null && Boolean.TRUE.equals(compat.requireAssistantContent());
        java.util.function.UnaryOperator<String> toolCallID = id -> {
            if (mistral) {
                String s = id.replaceAll("[^a-zA-Z0-9]", "");
                s = s.length() > 9 ? s.substring(0, 9) : s;
                return s.length() >= 9 ? s : String.format("%-9s", s).replace(' ', '0');
            }
            if (modelID.contains("claude")) return id.replaceAll("[^a-zA-Z0-9_-]", "_");
            if (modelOf(request).provider().equals("openai") || modelOf(request).provider().equals("azure") || modelID.startsWith("openai/"))
                return id.length() > 40 ? id.substring(0, 40) : id;
            return id;
        };
        LoweringOptions base = new LoweringOptions(options.cacheControl(), toolCallID, options.assistant());
        MessageLowering lowering = new MessageLowering(base, metadataKey, requireAssistantContent, custom);
        return lowerMessagesWith(request, lowering, messages, requireReasoning, reasoningField, mistral);
    }

    static List<ObjectNode> lowerMessagesWith(LLMRequest request, MessageLowering lowering, List<ObjectNode> messages,
            boolean requireReasoning, String reasoningField, boolean mistral) {
        Boolean declaredAfterTool = compatibilityOf(modelOf(request)) == null
                ? null : compatibilityOf(modelOf(request)).requireAssistantAfterTool();
        boolean requireAssistantAfterTool = declaredAfterTool != null ? declaredAfterTool : mistral;
        List<ObjectNode> pendingAttachments = new ArrayList<>();
        for (Message message : request.messages()) {
            if (message instanceof UserMessage) bridgeTools(messages, requireAssistantAfterTool);
            if (message instanceof SystemMessage su) {
                List<String> texts = su.content().stream()
                        .filter(p -> p instanceof TextPart).map(p -> ((TextPart) p).text()).toList();
                CacheHint hint = su.content().stream().filter(p -> p instanceof TextPart)
                        .map(p -> ((TextPart) p).cache()).filter(c -> c != null).findFirst().orElse(null);
                SystemPart part = new SystemPart("text", Shared.wrapSystemUpdate(texts), hint, null);
                ObjectNode cacheControl = cacheFor(lowering.base(), part.cache());
                if (!pendingAttachments.isEmpty()) {
                    ObjectNode u = JSON.objectNode().put("role", "user");
                    ArrayNode arr = u.putArray("content");
                    pendingAttachments.forEach(arr::add);
                    pendingAttachments.clear();
                    arr.addObject().put("type", "text").put("text", part.text()).set("cache_control", cacheControl);
                    messages.add(u);
                    continue;
                }
                ObjectNode previous = messages.isEmpty() ? null : messages.get(messages.size() - 1);
                boolean prevUser = previous != null && previous.get("role").asText().equals("user");
                if (prevUser && previous.get("content").isTextual()) {
                    String prevText = previous.get("content").asText();
                    ObjectNode u = JSON.objectNode().put("role", "user");
                    if (cacheControl != null) {
                        ArrayNode arr = u.putArray("content");
                        arr.addObject().put("type", "text").put("text", prevText);
                        arr.addObject().put("type", "text").put("text", part.text()).set("cache_control", cacheControl);
                    } else {
                        u.put("content", prevText + "\n" + part.text());
                    }
                    messages.set(messages.size() - 1, u);
                } else if (prevUser && previous.get("content").isArray()) {
                    ObjectNode u = JSON.objectNode().put("role", "user");
                    ArrayNode arr = u.putArray("content");
                    previous.get("content").forEach(arr::add);
                    arr.addObject().put("type", "text").put("text", part.text()).set("cache_control", cacheControl);
                    messages.set(messages.size() - 1, u);
                } else {
                    ObjectNode u = JSON.objectNode().put("role", "user");
                    if (cacheControl != null) {
                        u.putArray("content").addObject().put("type", "text").put("text", part.text()).set("cache_control", cacheControl);
                    } else {
                        u.put("content", part.text());
                    }
                    messages.add(u);
                }
                continue;
            }
            if (message instanceof AssistantMessage am
                    && am.content().stream().allMatch(p -> p instanceof TextPart t && t.text().trim().isEmpty())) {
                continue;
            }
            if (message instanceof ToolMessage tm) {
                LoweredTools lowered = lowerToolMessages(tm, lowering.base());
                messages.addAll(lowered.messages());
                pendingAttachments.addAll(lowered.attachments());
                continue;
            }
            flushAttachments(messages, pendingAttachments, requireAssistantAfterTool);
            messages.addAll(lowerMessage(message, reasoningField, requireReasoning, lowering));
        }
        flushAttachments(messages, pendingAttachments, requireAssistantAfterTool);
        return messages;
    }

    static void bridgeTools(List<ObjectNode> messages, boolean requireAssistantAfterTool) {
        if (requireAssistantAfterTool && !messages.isEmpty() && messages.get(messages.size() - 1).get("role").asText().equals("tool"))
            messages.add(JSON.objectNode().put("role", "assistant").put("content", "Done."));
    }

    static void flushAttachments(List<ObjectNode> messages, List<ObjectNode> pendingAttachments, boolean requireAssistantAfterTool) {
        if (pendingAttachments.isEmpty()) return;
        bridgeTools(messages, requireAssistantAfterTool);
        ObjectNode u = JSON.objectNode().put("role", "user");
        ArrayNode arr = u.putArray("content");
        pendingAttachments.forEach(arr::add);
        pendingAttachments.clear();
        messages.add(u);
    }

    /**
     * Anthropic via LiteLLM and Amazon Bedrock require `tools` to be present whenever the conversation history contains
     * tool calls/results. Send an explicit empty array when we have history but no active tools.
     */
    static boolean hasToolHistory(List<Message> messages) {
        for (Message m : messages) {
            if (m instanceof ToolMessage) return true;
            if (m instanceof AssistantMessage a && a.content().stream().anyMatch(p -> p instanceof ToolCallPart)) return true;
        }
        return false;
    }

    /**
     * Derive `max_tokens` vs `max_completion_tokens` from provider/baseURL when explicit `compatibility.maxTokensField`
     * is not set. DeepSeek, Moonshot AI, Together AI, ZAI, Nvidia, Cerebras, Chutes, etc. still require `max_tokens`.
     */
    static String detectMaxTokensField(String provider, String baseURL) {
        String p = provider.toLowerCase();
        String url = (baseURL == null ? "" : baseURL).toLowerCase();
        if (p.equals("deepseek") || url.contains("deepseek.com")
                || p.equals("moonshotai") || url.contains("api.moonshot.ai")
                || p.equals("togetherai") || url.contains("api.together.")
                || p.equals("zai") || p.equals("zai-coding-plan") || p.equals("zhipuai") || p.equals("zhipuai-coding-plan")
                || url.contains("api.z.ai") || url.contains("open.bigmodel.cn")
                || p.equals("nvidia") || url.contains("integrate.api.nvidia.com")
                || p.equals("cerebras") || url.contains("cerebras.ai")
                || url.contains("llm.chutes.ai") || p.equals("chutes")
                || p.equals("cloudflare-ai-gateway") || url.contains("gateway.ai.cloudflare.com")
                || p.equals("cloudflare-workers-ai") || url.contains("api.cloudflare.com")) {
            return "max_tokens";
        }
        return "max_completion_tokens";
    }

    /**
     * `store` defaults to false on OpenAI and Azure, but org-level logging can still store requests that omit it, so
     * send an explicit `store: false` there. Strict OpenAI-style APIs reject the field, so omit it everywhere else.
     */
    static boolean detectSupportsStore(String provider, String baseURL) {
        String p = provider.toLowerCase();
        String url = (baseURL == null ? "" : baseURL).toLowerCase();
        return p.equals("openai") || p.equals("azure") || url.contains("api.openai.com") || url.contains(".openai.azure.com")
                || url.contains(".cognitiveservices.azure.com") || url.contains(".services.ai.azure.com");
    }

    static boolean detectSupportsStrictMode(String provider, String baseURL) {
        String p = provider.toLowerCase();
        String url = (baseURL == null ? "" : baseURL).toLowerCase();
        boolean isMoonshot = p.equals("moonshotai") || p.equals("moonshotai-cn") || url.contains("api.moonshot.");
        boolean isTogether = p.equals("togetherai") || p.equals("together") || url.contains("api.together.");
        boolean isCloudflareAiGateway = p.equals("cloudflare-ai-gateway") || url.contains("gateway.ai.cloudflare.com");
        boolean isNvidia = p.equals("nvidia") || url.contains("integrate.api.nvidia.com");
        return !isMoonshot && !isTogether && !isCloudflareAiGateway && !isNvidia;
    }

    static boolean detectZaiToolStream(String provider, String baseURL, String modelID) {
        String p = provider.toLowerCase();
        String url = (baseURL == null ? "" : baseURL).toLowerCase();
        boolean isZai = p.equals("zai") || p.equals("zai-coding-plan") || p.equals("zhipuai") || p.equals("zhipuai-coding-plan")
                || url.contains("api.z.ai") || url.contains("open.bigmodel.cn");
        if (!isZai) return false;
        String id = modelID.toLowerCase();
        return !(id.equals("glm-4.5") || id.equals("glm-4.5-air") || id.equals("glm-4.5-flash") || id.equals("glm-4.5v"));
    }

    /** Upstream lowerOptions: the request-level options that only some hosts accept. */
    static ObjectNode lowerOptions(LLMRequest request, boolean supportsStore, boolean hasActiveTools) {
        OpenResponsesOptions.Resolved options = OpenResponsesOptions.resolve(request);
        // OpenAI rejects `parallel_tool_calls` unless tools are present.
        Optional<Boolean> parallelToolCalls = hasActiveTools
                ? Optional.ofNullable(OpenResponses.resolveParallelToolCalls(request, options))
                : Optional.empty();
        // Default off: strict providers 400 on unknown body fields, so only send the key where compatibility explicitly
        // allows it. Header-based affinity (x-session-affinity, x-grok-conv-id, ...) is unaffected.
        Map<String, Object> modelMap = modelMapOf(modelOf(request));
        Map<String, Object> requestMap = new java.util.HashMap<>();
        requestMap.put("cache", request.cache());
        requestMap.put("affinity", request.affinity());
        Optional<String> cacheKey = Boolean.TRUE.equals(Shared.acceptsAffinity(modelMap))
                ? Optional.ofNullable(Shared.promptCacheKey(requestMap, modelMap))
                : Optional.empty();
        ObjectNode out = JSON.objectNode();
        if (supportsStore) out.put("store", Boolean.TRUE.equals(options.store()));
        cacheKey.ifPresent(k -> out.put("prompt_cache_key", k));
        // Inline markers carry the lifetime when the policy places them.
        if (!CachePolicy.placesMarkers(request))
            Cache.openAIRequestTTL(CachePolicy.requestTTL(request)).forEach((k, v) -> out.set(k, MAPPER.valueToTree(v)));
        if (options.reasoningEffort() != null) out.put("reasoning_effort", options.reasoningEffort());
        if (options.textVerbosity() != null) out.put("verbosity", options.textVerbosity());
        if (options.serviceTier() != null) out.put("service_tier", options.serviceTier());
        parallelToolCalls.ifPresent(v -> out.put("parallel_tool_calls", v));
        if (options.metadata() != null) {
            ObjectNode meta = out.putObject("metadata");
            options.metadata().forEach(meta::put);
        }
        if (options.safetyIdentifier() != null) out.put("safety_identifier", options.safetyIdentifier());
        return out;
    }

    /** The model as the shared helpers read it: `{ capabilities: { cache } }`, empty when unset. */
    static Map<String, Object> modelMapOf(Model model) {
        Options.Capabilities caps = capabilitiesOf(model);
        if (caps == null || caps.cache() == null) return Map.of();
        Map<String, Object> cache = MAPPER.convertValue(caps.cache(), new TypeReference<Map<String, Object>>() {});
        return Map.of("capabilities", Map.of("cache", cache));
    }

    /**
     * Expects tool namespaces already flattened, as `protocol.body.from` passes it; otherwise run
     * `Shared.flattenRequest` first. Returns the provider body only; endpoint, auth, framing and HTTP execution are
     * composed by the text runtime.
     */
    public static ObjectNode fromRequest(LLMRequest request, LoweringOptions options) {
        if (options == null) options = new LoweringOptions();
        Options.LanguageModelCompatibility declared = compatibilityOf(modelOf(request));
        String reasoningField = declared == null ? null : declared.reasoningField();
        if (reasoningField != null && RESERVED_REASONING_FIELDS.contains(reasoningField))
            throw new Eff.Failed(Shared.invalidRequest("OpenAI Chat reasoning field conflicts with reserved field " + reasoningField));
        List<ToolDefinition> definitions = ToolUpdates.flattenTools(request.tools());
        Model model = modelOf(request);
        Options.LanguageModelCompatibility compat = compatibilityOf(model);
        Options.Capabilities caps = capabilitiesOf(model);
        String provider = model.provider();
        String baseURL = baseURLOf(model);
        String detectedMaxTokensField = detectMaxTokensField(provider, baseURL);
        String maxTokensField = compat != null && compat.maxTokensField() != null ? compat.maxTokensField() : detectedMaxTokensField;
        boolean supportsStore = caps != null && caps.store() != null ? caps.store() : detectSupportsStore(provider, baseURL);
        Boolean strictCap = caps != null && caps.tools() != null ? caps.tools().strict() : null;
        boolean supportsStrictMode = strictCap != null ? strictCap : detectSupportsStrictMode(provider, baseURL);
        boolean zaiToolStream = compat != null && compat.zaiToolStream() != null
                ? compat.zaiToolStream()
                : detectZaiToolStream(provider, baseURL, model.id());
        boolean hasHistory = hasToolHistory(request.messages());
        boolean hasActiveTools = !definitions.isEmpty();
        Map<String, OpenAIFreeform.Custom> custom = OpenAIFreeform.tools(request);
        LoweringOptions lowering = new LoweringOptions(
                options.cacheControl() != null ? options.cacheControl() : declaredCacheControl(request),
                options.toolCallID(),
                options.assistant());

        ObjectNode body = JSON.objectNode();
        body.put("model", model.id());
        ArrayNode messages = body.putArray("messages");
        lowerMessages(request, lowering, custom).forEach(messages::add);
        if (definitions.isEmpty()) {
            if (hasHistory) body.putArray("tools");
        } else {
            ArrayNode tools = body.putArray("tools");
            for (ToolDefinition tool : definitions) tools.add(lowerTool(tool, lowering, supportsStrictMode, custom.get(tool.name())));
        }
        if (hasActiveTools && request.toolChoice() != null) body.set("tool_choice", lowerToolChoice(request.toolChoice(), custom));
        body.put("stream", true);
        if (caps == null || caps.streamUsage() == null || caps.streamUsage()) {
            body.putObject("stream_options").put("include_usage", true);
        }
        if (zaiToolStream && hasActiveTools) body.put("tool_stream", true);
        Options.GenerationOptionsFields gen = genOf(request);
        Optional<Integer> maxTokens = Optional.ofNullable(gen.maxTokens()).map(Double::intValue);
        if (maxTokensField.equals("max_completion_tokens")) maxTokens.ifPresent(v -> body.put("max_completion_tokens", v));
        else maxTokens.ifPresent(v -> body.put("max_tokens", v));
        putNumber(body, "temperature", gen.temperature());
        putNumber(body, "top_p", gen.topP());
        putNumber(body, "frequency_penalty", gen.frequencyPenalty());
        putNumber(body, "presence_penalty", gen.presencePenalty());
        putNumber(body, "seed", gen.seed());
        if (gen.stop() != null) {
            ArrayNode stop = body.putArray("stop");
            gen.stop().forEach(stop::add);
        }
        body.setAll(lowerOptions(request, supportsStore, hasActiveTools));
        return body;
    }

    static void putNumber(ObjectNode body, String key, Number value) {
        if (value == null) return;
        if (value instanceof Integer i) body.put(key, i);
        else if (value instanceof Long l) body.put(key, l);
        else body.put(key, value.doubleValue());
    }

    /** Declared cache format adds a marker writer; provider wrappers that pass their own writer keep it. */
    static java.util.function.Function<CacheHint, ObjectNode> declaredCacheControl(LLMRequest request) {
        if (compatibilityOf(modelOf(request)) == null || compatibilityOf(modelOf(request)).cacheFormat() == null) return null;
        java.util.function.Function<CacheHint, Map<String, Object>> cc = Cache.cacheControl();
        return hint -> MAPPER.valueToTree(cc.apply(hint));
    }

    // =========================================================================
    // Stream parsing
    // =========================================================================
    /** Upstream PendingToolDelta. */
    record PendingToolDelta(String id, String name, String input, ObjectNode extraContent) {}

    /**
     * Mutable per-stream parser state (upstream ParserState). Each event updates it in place; upstream returned a new
     * snapshot per event, which is equivalent because the state is owned by a single stream.
     */
    public static final class ParserState {
        final String metadataKey;
        Map<Integer, PendingTool> tools;
        final Map<String, OpenAIFreeform.Custom> custom;
        /** Stream indexes of custom tool calls, whose JSON fragment closes when the call finishes. */
        Set<Integer> customCalls = new LinkedHashSet<>();
        Map<Integer, PendingToolDelta> pendingTools = new LinkedHashMap<>();
        List<StreamEvent> toolCallEvents = new ArrayList<>();
        Usage usage;
        FinishDetails finish;
        Lifecycle.State lifecycle;
        String reasoningField;
        /** A scalar reasoning field has carried text in this stream. */
        boolean reasoningTextObserved;
        List<JsonNode> reasoningDetails = new ArrayList<>();
        boolean reasoningDetailsObserved;
        /** Latest `reasoning_opaque`; interleaved reasoning sends a new one before each tool call. */
        String reasoningOpaque;
        boolean reasoningEmitted;
        Integer latestToolIndex;
        int nextToolIndex;
        final boolean requireFinishReason;

        ParserState(String metadataKey, Map<String, OpenAIFreeform.Custom> custom, String reasoningField, boolean requireFinishReason) {
            this.metadataKey = metadataKey;
            this.tools = ToolStream.empty();
            this.custom = custom;
            this.lifecycle = Lifecycle.initial();
            this.reasoningField = reasoningField;
            this.requireFinishReason = requireFinishReason;
        }
    }

    /** Upstream mapFinishReason; throws AIError for the provider-reported error reasons. */
    static String mapFinishReason(JsonNode event, String reason) {
        switch (reason) {
            case "error":
                throw new Eff.Failed(new AIError(new UnknownProviderError(
                        "Provider reported an error (finish_reason: error)", Shared.encodeJson(event), null, null)));
            case "network_error":
                throw new Eff.Failed(new AIError(new ProviderInternalError(
                        "Provider reported a network error (finish_reason: network_error)", Shared.encodeJson(event),
                        null, null, null)));
            case "stop":
            case "end":
                return "stop";
            // Z.AI stops with this when the prompt plus the generated output fill the context window.
            case "length":
            case "model_context_window_exceeded":
                return "length";
            // Z.AI ends a response its safety review blocked with "sensitive".
            case "content_filter":
            case "sensitive":
                return "content-filter";
            case "function_call":
            case "tool_calls":
                return "tool-calls";
            default:
                return "unknown";
        }
    }

    static Integer intOrNull(JsonNode n, String key) {
        JsonNode v = n == null ? null : n.get(key);
        return v == null || !v.isNumber() ? null : v.asInt();
    }

    static Integer num(JsonNode n, String key) {
        return intOrNull(n, key);
    }

    /** Nested object or null. */
    static JsonNode obj(JsonNode n, String key) {
        JsonNode v = n == null ? null : n.get(key);
        return v == null || v.isNull() ? null : v;
    }

    /**
     * Upstream mapUsage. Providers differ on cache-hit location: OpenAI uses `prompt_tokens_details.cached_tokens`,
     * DeepSeek uses `prompt_cache_hit_tokens`, Zai uses top-level `cached_tokens`, DigitalOcean uses top-level
     * `cache_read_input_tokens` / `cache_created_input_tokens`.
     */
    static Usage mapUsage(JsonNode usage, String metadataKey, JsonNode frame) {
        if (usage == null || usage.isNull()) return null;
        JsonNode promptDetails = obj(usage, "prompt_tokens_details");
        JsonNode completionDetails = obj(usage, "completion_tokens_details");
        Integer input = num(usage, "prompt_tokens");
        Integer completion = num(usage, "completion_tokens");
        Integer cached = firstNonNull(num(promptDetails, "cached_tokens"), num(usage, "prompt_cache_hit_tokens"),
                num(usage, "cached_tokens"), num(usage, "cache_read_input_tokens"));
        Integer cacheWrite = firstNonNull(num(promptDetails, "cache_write_tokens"), num(usage, "cache_created_input_tokens"));
        Integer reasoning = firstNonNull(num(completionDetails, "reasoning_tokens"), num(usage, "reasoning_tokens"));
        Integer total = num(usage, "total_tokens");
        // Copilot's Gemini counts reasoning beside `completion_tokens` rather than inside it; the total tells which.
        Integer output = completion != null && reasoning != null
                && total != null && total.equals(Shared.sumTokens(input, completion, reasoning))
                ? completion + reasoning
                : completion;
        Integer nonCached = Shared.subtractTokens(input, Shared.sumTokens(cached, cacheWrite));
        Object billed = Shared.reportedBilling(MAPPER.convertValue(usage, Object.class),
                MAPPER.convertValue(frame, Object.class)).get("cost");
        Events.Cost cost = billed instanceof Map<?, ?> c && c.get("usd") instanceof Number usd
                ? new Events.Cost(usd.doubleValue(), String.valueOf(c.get("source")))
                : null;
        return new Usage(
                null,
                dbl(input),
                dbl(output),
                dbl(nonCached),
                dbl(cached),
                dbl(cacheWrite),
                dbl(reasoning),
                dbl(Shared.totalTokens(input, output, total)),
                null,
                null,
                null,
                null,
                null,
                cost,
                Map.of(metadataKey, MAPPER.convertValue(usage, new TypeReference<Map<String, Object>>() {})));
    }

    static Double dbl(Integer v) {
        return v == null ? null : v.doubleValue();
    }

    @SafeVarargs
    static <T> T firstNonNull(T... values) {
        for (T v : values) if (v != null) return v;
        return null;
    }

    static Optional<Integer> toolIndexByID(ParserState state, String id) {
        if (id == null || id.isEmpty()) return Optional.empty();
        // Pending entries shadow stream entries, as `{ ...pendingTools, ...tools }` does upstream.
        for (Map.Entry<Integer, PendingToolDelta> e : state.pendingTools.entrySet())
            if (id.equals(e.getValue().id())) return Optional.of(e.getKey());
        for (Map.Entry<Integer, PendingTool> e : state.tools.entrySet())
            if (id.equals(e.getValue().id())) return Optional.of(e.getKey());
        return Optional.empty();
    }

    /** Reasoning text from the first non-empty configured or known scalar field. */
    record ReasoningText(String field, String text) {}

    static ReasoningText reasoningDelta(JsonNode delta, String configuredField) {
        if (delta == null || delta.isNull()) return null;
        Set<String> fields = new LinkedHashSet<>();
        if (configuredField != null) fields.add(configuredField);
        fields.add("reasoning_content");
        fields.add("reasoning");
        fields.add("reasoning_text");
        for (String field : fields) {
            JsonNode text = delta.get(field);
            if (text != null && text.isTextual() && !text.asText().isEmpty()) return new ReasoningText(field, text.asText());
        }
        return null;
    }

    static String detailText(List<JsonNode> details, boolean hideKimiSummary) {
        List<String> text = new ArrayList<>();
        for (JsonNode d : details) {
            String type = d.get("type").asText();
            if (type.equals("reasoning.text")) {
                if (str(d, "text") != null && !str(d, "text").isEmpty()) text.add(str(d, "text"));
            } else if (type.equals("reasoning.summary")) {
                if (str(d, "summary") != null && !str(d, "summary").isEmpty()) text.add(str(d, "summary"));
            } else if (type.equals("summary")) {
                // Kimi streams the full thinking through `reasoning_content` and a separate summary through details; show
                // the summary only when nothing else does.
                if (str(d, "summary") != null && !str(d, "summary").isEmpty() && !hideKimiSummary) text.add(str(d, "summary"));
            }
        }
        return text.isEmpty() ? null : String.join("", text);
    }

    static String str(JsonNode n, String key) {
        // A usage-only chunk has no delta; upstream reads it as `delta?.field`.
        JsonNode v = n == null ? null : n.get(key);
        return v == null || !v.isTextual() ? null : v.asText();
    }

    static void appendReasoningDetails(List<JsonNode> result, List<JsonNode> details) {
        for (JsonNode detail : details) {
            JsonNode previous = result.isEmpty() ? null : result.get(result.size() - 1);
            JsonNode merged = previous == null ? null : mergeReasoningDetails(previous, detail);
            if (merged == null) {
                result.add(detail);
                continue;
            }
            result.set(result.size() - 1, merged);
        }
    }

    /**
     * Consecutive text or summary deltas of the same kind accumulate into one entry; encrypted entries are opaque and
     * never merge. Returns null when the two details do not merge.
     */
    static JsonNode mergeReasoningDetails(JsonNode previous, JsonNode detail) {
        if (conflictingReasoningDetails(previous, detail)) return null;
        String pt = previous.get("type").asText();
        String dt = detail.get("type").asText();
        if (pt.equals("reasoning.text") && dt.equals("reasoning.text")) {
            ObjectNode out = previous.deepCopy();
            copyFields(out, detail);
            out.put("text", nz(str(previous, "text")) + nz(str(detail, "text")));
            mergeDetailIdentity(out, previous, detail);
            return out;
        }
        if (pt.equals("reasoning.summary") && dt.equals("reasoning.summary")) {
            ObjectNode out = previous.deepCopy();
            copyFields(out, detail);
            out.put("summary", nz(str(previous, "summary")) + nz(str(detail, "summary")));
            mergeDetailIdentity(out, previous, detail);
            return out;
        }
        if (pt.equals("summary") && dt.equals("summary")) {
            ObjectNode out = previous.deepCopy();
            copyFields(out, detail);
            out.put("summary", str(previous, "summary") + str(detail, "summary"));
            return out;
        }
        return null;
    }

    static void copyFields(ObjectNode target, JsonNode source) {
        Iterator<Map.Entry<String, JsonNode>> it = source.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            target.set(e.getKey(), e.getValue());
        }
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    /** The first non-empty signature and format win; a later delta may carry the signature for text that streamed earlier. */
    static void mergeDetailIdentity(ObjectNode out, JsonNode previous, JsonNode current) {
        String signature = mergeDetailValue(str(previous, "signature"), str(current, "signature"));
        String format = mergeDetailValue(str(previous, "format"), str(current, "format"));
        if (signature != null) out.put("signature", signature);
        if (format != null) out.put("format", format);
    }

    /** Upstream mergeDetailValue: `previous || current || (previous !== undefined ? previous : current)`. */
    static String mergeDetailValue(String previous, String current) {
        if (previous != null && !previous.isEmpty()) return previous;
        if (current != null && !current.isEmpty()) return current;
        return previous != null ? previous : current;
    }

    static boolean conflictingReasoningDetails(JsonNode previous, JsonNode current) {
        return conflictingDetailValue(previous.get("id"), current.get("id"))
                || conflictingDetailValue(previous.get("index"), current.get("index"))
                || conflictingDetailValue(previous.get("format"), current.get("format"))
                || (str(previous, "signature") != null && str(current, "signature") != null
                        && !str(previous, "signature").isEmpty() && !str(current, "signature").isEmpty()
                        && !str(previous, "signature").equals(str(current, "signature")));
    }

    static boolean conflictingDetailValue(JsonNode previous, JsonNode current) {
        return previous != null && !previous.isNull() && current != null && !current.isNull() && !previous.equals(current);
    }

    static ObjectNode reasoningMetadata(String metadataKey, String field, List<JsonNode> details, String opaque) {
        ObjectNode inner = JSON.objectNode();
        if (field != null) inner.put("reasoningField", field);
        if (details != null) {
            ArrayNode arr = inner.putArray("reasoningDetails");
            details.forEach(arr::add);
        }
        if (opaque != null && !opaque.isEmpty()) inner.put("reasoningOpaque", opaque);
        ObjectNode out = JSON.objectNode();
        out.set(metadataKey, inner);
        return out;
    }

    /**
     * Known reasoning details (upstream ReasoningDetail union). Unknown shapes are dropped at the boundary; known
     * shapes keep every field they arrived with.
     */
    static List<JsonNode> knownReasoningDetails(List<JsonNode> details) {
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode d : details) if (isKnownReasoningDetail(d)) out.add(d);
        return out;
    }

    static boolean isKnownReasoningDetail(JsonNode d) {
        if (d == null || !d.isObject() || !d.get("type").isTextual()) return false;
        String type = d.get("type").asText();
        boolean ok;
        switch (type) {
            case "reasoning.text":
                ok = optionalString(d, "text");
                break;
            case "reasoning.summary":
                ok = optionalString(d, "summary");
                break;
            case "reasoning.encrypted":
                ok = d.has("data") && d.get("data").isTextual();
                break;
            case "summary":
                ok = d.has("summary") && d.get("summary").isTextual() && optionalNumber(d, "index");
                break;
            case "encrypted":
                ok = d.has("encrypted") && d.get("encrypted").isTextual() && optionalNumber(d, "index");
                break;
            default:
                return false;
        }
        if (!ok) return false;
        if (type.startsWith("reasoning.")) {
            return optionalNullableString(d, "id") && optionalString(d, "format")
                    && optionalNumber(d, "index") && optionalNullableString(d, "signature");
        }
        return true;
    }

    static boolean optionalString(JsonNode d, String key) {
        return !d.has(key) || d.get(key).isTextual();
    }

    static boolean optionalNullableString(JsonNode d, String key) {
        return !d.has(key) || d.get(key).isNull() || d.get(key).isTextual();
    }

    static boolean optionalNumber(JsonNode d, String key) {
        return !d.has(key) || d.get(key).isNumber();
    }

    /** Upstream `step`: one decoded chunk. Mutates state and returns the events it produced. */
    static List<StreamEvent> step(ParserState state, JsonNode event) {
        JsonNode error = event.get("error");
        if (error != null && !error.isNull()) {
            String body = Shared.encodeJson(event);
            throw new Eff.Failed(new AIError(ProviderError.classifyProviderFailure(new ProviderError.ProviderFailure(str(error, "message"))
                    .status(error.get("code") != null && error.get("code").isNumber() ? error.get("code").asInt() : null)
                    .rawBody(body))));
        }
        List<StreamEvent> events = new ArrayList<>();
        JsonNode choices = event.get("choices");
        JsonNode choice = choices != null && choices.isArray() && choices.size() > 0 ? choices.get(0) : null;
        // Moonshot (and a few other OpenAI-compatible providers) attach usage to `choice.usage` instead of top-level `usage`.
        Usage usage = mapUsage(obj(event, "usage"), state.metadataKey, event);
        if (usage == null) usage = mapUsage(obj(choice, "usage"), state.metadataKey, event);
        if (usage == null) usage = state.usage;
        JsonNode rawFinish = obj(choice, "finish_reason");
        FinishDetails finish = null;
        if (rawFinish != null) {
            String raw = rawFinish.asText();
            String reason = mapFinishReason(event, raw);
            JsonNode nativeFinish = obj(choice, "native_finish_reason");
            String detail = null;
            if (raw.equals("content_filter")) {
                detail = Shared.contentFilterCategory(obj(obj(choice, "delta"), "copilot_annotations"),
                        obj(choice, "content_filter_results"));
            }
            finish = new FinishDetails(reason, detail, nativeFinish != null ? nativeFinish.asText() : raw);
        } else {
            finish = state.finish;
        }
        JsonNode delta = obj(choice, "delta");
        JsonNode toolDeltas = delta == null ? null : delta.get("tool_calls");
        List<JsonNode> toolList = new ArrayList<>();
        if (toolDeltas != null && toolDeltas.isArray()) toolDeltas.forEach(toolList::add);

        Lifecycle.State lifecycle = state.lifecycle;

        ReasoningText reasoning = reasoningDelta(delta, state.reasoningField);
        if (state.finish != null && toolList.stream().anyMatch(OpenAIChat::hasToolPayload))
            throw new Eff.Failed(Shared.eventError(ADAPTER, "OpenAI Chat received content after the finish reason", Shared.encodeJson(event), null));

        String reasoningField = state.reasoningField != null ? state.reasoningField : (reasoning == null ? null : reasoning.field());
        boolean reasoningTextObserved = state.reasoningTextObserved || reasoning != null;
        List<JsonNode> detailDelta = null;
        JsonNode rawDetails = obj(delta, "reasoning_details");
        if (rawDetails != null && rawDetails.isArray()) {
            List<JsonNode> raw = new ArrayList<>();
            rawDetails.forEach(raw::add);
            detailDelta = knownReasoningDetails(raw);
            appendReasoningDetails(state.reasoningDetails, detailDelta);
        }
        boolean reasoningDetailsObserved = state.reasoningDetailsObserved || detailDelta != null;
        String reasoningOpaque = str(delta, "reasoning_opaque") != null && !str(delta, "reasoning_opaque").isEmpty()
                ? str(delta, "reasoning_opaque")
                : state.reasoningOpaque;
        ObjectNode deltaMetadata = reasoningMetadata(state.metadataKey, reasoningField, null, null);
        String text;
        if (detailDelta != null && !detailDelta.isEmpty()) {
            String dt = detailText(detailDelta, reasoningTextObserved);
            text = dt != null ? dt : (reasoning == null ? null : reasoning.text());
        } else {
            text = reasoning == null ? null : reasoning.text();
        }
        Map<String, Map<String, Object>> deltaNative = nativeMap(deltaMetadata);
        if (text != null) {
            lifecycle = Lifecycle.reasoningDelta(lifecycle, events, "reasoning-0", text, deltaNative);
        } else if ((reasoningDetailsObserved || reasoningOpaque != null)
                && !lifecycle.reasoning().contains("reasoning-0")
                && (truthy(delta, "content") || truthy(delta, "refusal") || !toolList.isEmpty())) {
            lifecycle = Lifecycle.reasoningStart(lifecycle, events, "reasoning-0", deltaNative);
        }
        boolean reasoningEmitted = state.reasoningEmitted || lifecycle.reasoning().contains("reasoning-0");

        // Reasoning is one response-wide channel: it stays open alongside text and refusal output so late reasoning deltas
        // and details join the same block, and `finishEvents` closes it once with the complete metadata.
        if (truthy(delta, "content")) lifecycle = Lifecycle.textDelta(lifecycle, events, "text-0", str(delta, "content"), null);
        if (truthy(delta, "refusal")) lifecycle = Lifecycle.textDelta(lifecycle, events, "text-0", str(delta, "refusal"), null);

        Map<String, OpenAIFreeform.Custom> customMap = state.custom;
        Set<Integer> customCalls = state.customCalls;
        Integer latestToolIndex = state.latestToolIndex;
        int nextToolIndex = state.nextToolIndex;
        Map<Integer, PendingTool> tools = state.tools;
        Map<Integer, PendingToolDelta> pendingTools = state.pendingTools;

        // Compatible providers may omit indexes. Prefer durable identity, then use batch position for parallel deltas or
        // the latest call for sparse chunks.
        for (int position = 0; position < toolList.size(); position++) {
            JsonNode tool = toolList.get(position);
            String toolId = str(tool, "id");
            Optional<Integer> matched = toolIndexByID(state, toolId == null || toolId.isEmpty() ? null : toolId);
            int fallback = toolList.size() > 1 ? position : (latestToolIndex != null ? latestToolIndex : position);
            PendingToolDelta fallbackPending = pendingTools.get(fallback);
            PendingTool fallbackTool = tools.get(fallback);
            String fallbackId = fallbackTool != null ? fallbackTool.id() : (fallbackPending != null ? fallbackPending.id() : null);
            Integer explicit = intOrNull(tool, "index");
            int index;
            if (explicit != null) index = explicit;
            else if (matched.isPresent()) index = matched.get();
            else if (toolId != null && !toolId.isEmpty() && fallbackId != null && !fallbackId.equals(toolId)) index = nextToolIndex;
            else index = fallback;

            PendingTool current = tools.get(index);
            PendingToolDelta pending = pendingTools.get(index);
            String id = current != null && current.id() != null ? current.id()
                    : pending != null && pending.id() != null ? pending.id()
                    : (toolId == null || toolId.isEmpty() ? null : toolId);
            JsonNode fn = obj(tool, "function");
            JsonNode custom = obj(tool, "custom");
            String fnName = fn == null ? null : str(fn, "name");
            String customName = custom == null ? null : str(custom, "name");
            String name = current != null && current.name() != null ? current.name()
                    : pending != null && pending.name() != null ? pending.name()
                    : firstNonEmpty(fnName, customName);
            // Custom calls stream raw text; re-encode it as JSON arguments for the call's field.
            boolean opening = custom != null && !customCalls.contains(index);
            if (opening) {
                customCalls = new LinkedHashSet<>(customCalls);
                customCalls.add(index);
            }
            String raw = custom == null ? "" : nz(str(custom, "input"));
            String fragment;
            if (custom != null) {
                fragment = opening
                        ? OpenAIFreeform.streamStart(customMap.get(name == null ? "" : name), raw)
                        : OpenAIFreeform.streamDelta(raw);
            } else {
                fragment = fn == null ? "" : nz(str(fn, "arguments"));
            }
            String textDelta = (pending != null ? nz(pending.input()) : "") + fragment;
            ObjectNode extraContent = pending != null && pending.extraContent() != null
                    ? pending.extraContent()
                    : decodeExtraContent(tool.get("extra_content")).orElse(null);
            latestToolIndex = index;
            nextToolIndex = Math.max(nextToolIndex, index + 1);
            if (current == null && (id == null || id.isEmpty() || name == null || name.isEmpty())) {
                pendingTools = new LinkedHashMap<>(pendingTools);
                pendingTools.put(index, new PendingToolDelta(
                        id == null || id.isEmpty() ? null : id,
                        name == null || name.isEmpty() ? null : name,
                        textDelta,
                        extraContent));
                continue;
            }
            if (pending != null) {
                pendingTools = new LinkedHashMap<>(pendingTools);
                pendingTools.remove(index);
            }
            Object outcome = ToolStream.appendOrStart(
                    ADAPTER,
                    tools,
                    index,
                    new ToolStream.Delta(
                            id == null || id.isEmpty() ? null : id,
                            name == null || name.isEmpty() ? null : name,
                            textDelta,
                            extraContent == null ? null
                                    : nativeFor(state.metadataKey, "extraContent", MAPPER.convertValue(extraContent, Object.class))),
                    "OpenAI Chat tool call delta is missing id or name");
            if (outcome instanceof AIError err) throw new Eff.Failed(err);
            ToolStream.AppendOutcome<Integer> result = (ToolStream.AppendOutcome<Integer>) outcome;
            tools = result.tools();
            if (!result.events().isEmpty()) lifecycle = Lifecycle.start(lifecycle);
            events.addAll(result.events());
        }

        boolean incompleteTools = finish != null && (finish.reason().equals("content-filter") || finish.reason().equals("length"));
        if (finish != null && !incompleteTools && state.finish == null && !pendingTools.isEmpty())
            throw new Eff.Failed(Shared.eventError(ADAPTER, "OpenAI Chat tool call delta is missing id or name", Shared.encodeJson(event), null));

        // Filtering or truncation terminates the response without confirming pending tool calls.
        FinishTools finished = null;
        if (finish != null && !incompleteTools && state.finish == null && !tools.isEmpty())
            finished = finishTools(state, tools, customCalls);

        state.tools = finished != null ? finished.tools() : tools;
        state.customCalls = customCalls;
        state.pendingTools = pendingTools;
        state.toolCallEvents = finished != null ? finished.events() : state.toolCallEvents;
        state.usage = usage;
        state.finish = state.finish != null ? state.finish : finish;
        state.lifecycle = lifecycle;
        state.reasoningField = reasoningField;
        state.reasoningTextObserved = reasoningTextObserved;
        state.reasoningDetailsObserved = reasoningDetailsObserved;
        state.reasoningOpaque = reasoningOpaque;
        state.reasoningEmitted = reasoningEmitted;
        state.latestToolIndex = latestToolIndex;
        state.nextToolIndex = nextToolIndex;
        return events;
    }

    static boolean truthy(JsonNode delta, String key) {
        if (delta == null) return false;
        JsonNode v = delta.get(key);
        return v != null && v.isTextual() && !v.asText().isEmpty();
    }

    static boolean hasToolPayload(JsonNode tool) {
        return truthy(tool, "id") || truthy(obj(tool, "function"), "name") || truthy(obj(tool, "function"), "arguments")
                || truthy(obj(tool, "custom"), "input");
    }

    static String firstNonEmpty(String a, String b) {
        if (a != null && !a.isEmpty()) return a;
        if (b != null && !b.isEmpty()) return b;
        return null;
    }

    record FinishTools(Map<Integer, PendingTool> tools, List<StreamEvent> events) {}

    /** Custom calls close their JSON fragment before every pending call finishes. */
    static FinishTools finishTools(ParserState state, Map<Integer, PendingTool> tools, Set<Integer> customCalls) {
        OpenAIFreeform.Closed<Integer> closed = OpenAIFreeform.close(tools, customCalls, state.custom, state.metadataKey, null);
        ToolStream.FinishResult<Integer> finished = Effect.runSync(ToolStream.finishAll(ADAPTER, closed.tools()));
        List<StreamEvent> events = new ArrayList<>(closed.events());
        events.addAll(finished.events());
        return new FinishTools(finished.tools(), events);
    }

    /** Upstream finishEvents: called at end of stream (done sentinel or EOF). */
    public static List<StreamEvent> finishEvents(ParserState state) {
        if (state.finish == null && state.requireFinishReason)
            throw new Eff.Failed(new AIError(new InvalidProviderOutputError(
                    "OpenAI Chat stream ended without finish_reason", null, null, null, "incomplete-stream", ADAPTER)));
        List<StreamEvent> events = new ArrayList<>();
        List<StreamEvent> toolCallEvents = state.finish == null && !state.tools.isEmpty()
                ? finishTools(state, state.tools, state.customCalls).events()
                : state.toolCallEvents;
        boolean hasToolCalls = !toolCallEvents.isEmpty();
        FinishDetails finish;
        if (state.finish != null) {
            String reason = state.finish.reason().equals("stop") && hasToolCalls ? "tool-calls" : state.finish.reason();
            finish = new FinishDetails(reason, state.finish.detail(), state.finish.raw());
        } else {
            finish = new FinishDetails(hasToolCalls ? "tool-calls" : "stop", null, null);
        }
        // Snapshot details at publish time so the emitted event never observes later mutation of the accumulated list.
        ObjectNode metadata = reasoningMetadata(
                state.metadataKey,
                state.reasoningField,
                state.reasoningDetailsObserved ? new ArrayList<>(state.reasoningDetails) : null,
                state.reasoningOpaque);
        Lifecycle.State started = state.lifecycle;
        if ((state.reasoningDetailsObserved || state.reasoningOpaque != null) && !state.reasoningEmitted) {
            started = Lifecycle.reasoningStart(started, events, "reasoning-0",
                    nativeMap(reasoningMetadata(state.metadataKey, state.reasoningField, null, null)));
        }
        Lifecycle.State ended = Lifecycle.reasoningEnd(started, events, "reasoning-0", nativeMap(metadata), null);
        Lifecycle.State lifecycle = toolCallEvents.isEmpty() ? ended : Lifecycle.start(ended);
        events.addAll(toolCallEvents);
        Lifecycle.finish(lifecycle, events, finish, state.usage, null);
        return events;
    }

    // =========================================================================
    // Protocol and OpenAI Chat route
    // =========================================================================
    /** Initial parser state for one request (upstream `protocol.stream.initial`). */
    public static ParserState initial(LLMRequest request) {
        Model model = modelOf(request);
        String metadataKey = metadataKeyOf(model);
        Options.LanguageModelCompatibility compat = compatibilityOf(model);
        String reasoningField = compat == null ? null : compat.reasoningField();
        boolean requireFinish = compat == null || compat.requireFinishReason() == null || compat.requireFinishReason();
        return new ParserState(metadataKey, OpenAIFreeform.tools(request), reasoningField, requireFinish);
    }

    /** Upstream `protocol.stream.step`: a DONE sentinel yields no events; other frames decode via {@link #step}. */
    public static List<StreamEvent> stepFrame(ParserState state, String frame) {
        if (frame.equals("[DONE]")) return List.of();
        JsonNode node;
        try {
            node = MAPPER.readTree(frame);
        } catch (java.io.IOException e) {
            // A typed failure (upstream Effect.fail), not a defect: the stream step surfaces it as InvalidProviderOutput.
            throw new Eff.Failed(Shared.eventError(ADAPTER, "OpenAI Chat frame is not valid JSON", frame, e));
        }
        if (!validEvent(node))
            throw new Eff.Failed(Shared.eventError(ADAPTER, "Invalid openai/chat-completions stream event", frame, null));
        return step(state, node);
    }

    /** Upstream {@code OpenAIChatEvent} schema: a field that is present and not null must have its declared type. */
    static boolean validEvent(JsonNode event) {
        return event.isObject()
                && optional(event.get("choices"), n -> n.isArray() && allOf(n, OpenAIChat::validChoice))
                && optional(event.get("usage"), JsonNode::isObject)
                && optional(event.get("error"), n -> n.isObject()
                        && n.get("message") != null && n.get("message").isTextual()
                        && optional(n.get("code"), c -> c.isTextual() || c.isNumber()));
    }

    private static boolean validChoice(JsonNode choice) {
        return choice.isObject()
                && optional(choice.get("delta"), OpenAIChat::validDelta)
                && optional(choice.get("finish_reason"), JsonNode::isTextual)
                && optional(choice.get("native_finish_reason"), JsonNode::isTextual)
                && optional(choice.get("usage"), JsonNode::isObject);
    }

    private static boolean validDelta(JsonNode delta) {
        if (!delta.isObject()) return false;
        for (String key : List.of("content", "refusal", "reasoning_content", "reasoning", "reasoning_text",
                "reasoning_opaque"))
            if (!optional(delta.get(key), JsonNode::isTextual)) return false;
        return optional(delta.get("tool_calls"), n -> n.isArray() && allOf(n, OpenAIChat::validToolCall));
    }

    private static boolean validToolCall(JsonNode call) {
        return call.isObject()
                && optional(call.get("index"), JsonNode::isNumber)
                && optional(call.get("id"), JsonNode::isTextual)
                && optional(call.get("function"), f -> f.isObject()
                        && optional(f.get("name"), JsonNode::isTextual)
                        && optional(f.get("arguments"), JsonNode::isTextual))
                && optional(call.get("custom"), c -> c.isObject()
                        && optional(c.get("name"), JsonNode::isTextual)
                        && optional(c.get("input"), JsonNode::isTextual));
    }

    private static boolean optional(JsonNode node, java.util.function.Predicate<JsonNode> valid) {
        return node == null || node.isNull() || valid.test(node);
    }

    private static boolean allOf(JsonNode array, java.util.function.Predicate<JsonNode> valid) {
        for (JsonNode item : array) if (!valid.test(item)) return false;
        return true;
    }

    /** Upstream `protocol.stream.terminal`. */
    public static boolean terminal(String frame) {
        return frame.equals("[DONE]");
    }

    /** SSE framing with the `[DONE]` sentinel (upstream `Framing.sseWithDone`). */
    public static final Framing.Definition<String> framing = Framing.sseWithDone;

    /** Schema for one transport frame: the SSE data string. */
    static final Schema<String> FRAME = Schema.declare(value -> value instanceof String, "OpenAI Chat frame");

    /** Protocol definition: body lowering, then the stream state machine over SSE frames. */
    public static final Protocol.Definition<ObjectNode, String, String, ParserState> protocol =
            Protocol.make(new Protocol.Definition<>(
                    ADAPTER,
                    request -> Effect.<ObjectNode, AIError>sync(() -> fromRequest(request, null)),
                    new Protocol.ProtocolStream<String, String, ParserState>(
                            FRAME,
                            OpenAIChat::initial,
                            (state, frame) -> Effect.<Protocol.Step<ParserState>, AIError>sync(
                                    () -> new Protocol.Step<>(state, stepFrame(state, frame))),
                            OpenAIChat::terminal,
                            state -> Effect.<List<StreamEvent>, AIError>sync(() -> finishEvents(state))),
                    null,
                    null,
                    null,
                    null));

    /** The Chat Completions API, which any host binds with its own base URL and auth. */
    public static final Api.Http api = Api.http(new Api.HttpInput(
            "chat-completions", protocol, PATH, null, null, null, null, null, framing));
}
