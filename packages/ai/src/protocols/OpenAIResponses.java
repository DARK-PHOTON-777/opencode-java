package opencode.ai.protocols;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import opencode.ai.Api;
import opencode.ai.CachePolicy;
import opencode.ai.EffortUpdates;
import opencode.ai.Model;
import opencode.ai.ToolUpdates;
import opencode.ai.protocols.OpenAIFreeform.Custom;
import opencode.ai.protocols.utils.Cache;
import opencode.ai.protocols.utils.OpenResponsesOptions;
import opencode.ai.protocols.utils.ResponsesCheckpoint;
import opencode.ai.protocols.utils.ResponsesCompaction;
import opencode.ai.protocols.utils.ResponsesHostedTools;
import opencode.ai.route.Client;
import opencode.ai.route.Protocol;
import opencode.ai.route.transport.HttpTransport;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Options.Capabilities;
import opencode.ai.schema.Tools.ToolChanges;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolNamespace;
import opencode.ai.schema.Tools.ToolResultValue;

/*
 * Port of opencode/packages/ai/src/protocols/openai-responses.ts (`export * as OpenAIResponses`).
 *
 * OpenAI Responses over the reusable WebSocket channel, with `/responses/compact` and in-band compaction. The request
 * body is a JSON object (Map), as the Responses protocol builds it.
 *
 * Representation notes:
 * - Upstream `type OpenAIResponsesBody` is the Map returned by {@link #fromRequest}; `reasoning`, `tools` and
 *   `tool_choice` carry the OpenAI extensions (`mode`, `context`, `image_generation`, `namespace`, `additional_tools`).
 * - Upstream `undefined` fields are omitted from the map (never put as null).
 * - Upstream `Schema` validators that gate hosted tool items are reproduced with the Schema combinators where the
 *   Java Schema supports them; image tool options are checked by {@link #isImageGenerationTool}.
 * - Upstream `Effect`-returning helpers are direct style (CONVENTIONS): failures throw {@code Eff.Failed}.
 */
public final class OpenAIResponses {
    private OpenAIResponses() {}

    static final String ADAPTER = "openai-responses";
    static final String NAME = "OpenAI Responses";
    static final String WEBSOCKET_PROTOCOL_HEADER = "responses_websockets=2026-02-06";
    static final long WEBSOCKET_ROTATE_AFTER_MS = 55L * 60 * 1000;
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = OpenResponses.PATH;

    /** Upstream {@code ContextManagement}: automatic compaction edits. */
    public static final Schema<List<Rec>> ContextManagement = Schema.array(Schema.struct(
            "type", Schema.literal("compaction"),
            "compactThreshold", Schema.optional(Schema.integer().check(Schema.isGreaterThan(0)))));

    /** Upstream {@code ReasoningMode}: a known string (any string is accepted at runtime). */
    public static final Schema<String> ReasoningMode = Schema.string();

    /** Upstream {@code ReasoningContext}: a known string (any string is accepted at runtime). */
    public static final Schema<String> ReasoningContext = Schema.string();

    /** Upstream {@code OpenAIResponsesImageGenerationTool} (the image_generation tool options, native key `openai`). */
    private static final Set<String> IMAGE_ACTION = Set.of("auto", "generate", "edit");
    private static final Set<String> IMAGE_BACKGROUND = Set.of("auto", "opaque", "transparent");
    private static final Set<String> IMAGE_FIDELITY = Set.of("low", "high");
    private static final Set<String> IMAGE_FORMAT = Set.of("png", "jpeg", "webp");
    private static final Set<String> IMAGE_QUALITY = Set.of("auto", "low", "medium", "high");
    private static final Pattern IMAGE_SIZE = Pattern.compile("^(\\d+)x(\\d+)$");

    /** Upstream {@code OpenAIResponsesHostedToolItem}: the hosted output items that can be replayed. */
    private static final Schema<Object> HOSTED_TOOL_ITEM = Schema.union(
            Schema.structWithRest(Schema.struct(
                    "type", Schema.tag("computer_call"),
                    "id", Schema.string(),
                    "status", Schema.optional(Schema.string()),
                    "call_id", Schema.optional(Schema.string()),
                    "action", Schema.optional(Schema.nullOr(Schema.jsonObject())),
                    "pending_safety_checks", Schema.optional(Schema.array(Schema.jsonObject()))),
                    List.of(Schema.record(Schema.string(), Schema.unknown()))),
            Schema.structWithRest(Schema.struct(
                    "type", Schema.tag("web_search_preview_call"),
                    "id", Schema.string(),
                    "status", Schema.optional(Schema.string()),
                    "action", Schema.optional(Schema.nullOr(Schema.jsonObject()))),
                    List.of(Schema.record(Schema.string(), Schema.unknown()))),
            Schema.structWithRest(Schema.struct(
                    "type", Schema.tag("image_generation_call"),
                    "id", Schema.string(),
                    "status", Schema.optional(Schema.string()),
                    "result", Schema.optional(Schema.nullOr(Schema.string())),
                    "output_format", Schema.optional(Schema.literals("png", "jpeg", "webp")),
                    "revised_prompt", Schema.optional(Schema.nullOr(Schema.string()))),
                    List.of(Schema.record(Schema.string(), Schema.unknown()))));

    /** Base adapter: the Responses protocol's identity and the replay check for hosted tool items. */
    static final OpenResponses.ProviderAdapter ADAPTER_BASE = new OpenResponses.ProviderAdapter(
            ADAPTER, NAME, null, null,
            item -> Schema.is(HOSTED_TOOL_ITEM, item) ? castMap(item) : null,
            null);

    // ---------------------------------------------------------------------------------------------------------------
    // Effort updates and tool updates
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream {@code nativeOptions} of a request: the request's native bag as a map (empty when absent). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> nativeOf(LLMRequest request) {
        Map<?, ?> bag = request.native_();
        return bag == null ? Map.of() : (Map<String, Object>) bag;
    }

    /** Upstream {@code contextManagement} of a request, or null. */
    static Object contextManagement(LLMRequest request) {
        return nativeOf(request).get("contextManagement");
    }

    /**
     * Upstream {@code supportsEffortUpdates}: GPT-6 and later default to {@code configuration_update} support, except in
     * {@code reasoning.mode: "pro"} or alongside automatic {@code context_management} compaction.
     */
    static boolean supportsEffortUpdates(LLMRequest request) {
        if (contextManagement(request) != null) return false;
        if ("pro".equals(nativeOf(request).get("reasoningMode"))) return false;
        if (overlayOf(request) != null && overlayOf(request).get("reasoning") instanceof Map<?, ?> reasoning
                && "pro".equals(reasoning.get("mode"))) {
            return false;
        }
        Model model = (Model) request.model();
        Boolean override = updatesOverride(model);
        if (override != null) return override;
        java.util.regex.Matcher match = Pattern.compile("(?:^|/)gpt-(\\d+)(?:\\.\\d+)?(?:-|$)",
                Pattern.CASE_INSENSITIVE).matcher(model.id());
        return match.find() && Integer.parseInt(match.group(1)) >= 6;
    }

    /** The model's {@code reasoning.updates} capability, when it declares one. */
    static Boolean updatesOverride(Model model) {
        Object language = model.language();
        if (!(language instanceof Model.LanguageFields fields)) return null;
        if (!(fields.capabilities() instanceof Capabilities caps) || caps.reasoning() == null) return null;
        return caps.reasoning().updates();
    }

    /** The request's HTTP body overlay (upstream {@code request.http?.body}), or null. */
    static Map<String, Object> overlayOf(LLMRequest request) {
        return request.http() == null ? null : request.http().body();
    }

    /** Whether the tool is a hosted (provider-executed) tool: a tool with native options. */
    static boolean isHostedTool(ToolEntry tool) {
        return tool instanceof ToolDefinition definition && definition.native_() != null;
    }

    /**
     * Upstream {@code declaresInPlace}: automatic compaction drops developer messages, removal notices included, while the
     * tools stay declared, so tool changes fold alongside it.
     */
    static boolean declaresInPlace(LLMRequest request) {
        return contextManagement(request) == null && ToolUpdates.toolUpdateKinds(request).contains("add");
    }

    /** Upstream {@code toolUpdates}: the changes this protocol can send in place. */
    static final ToolUpdates.ToolUpdateEncoding TOOL_UPDATES = new ToolUpdates.ToolUpdateEncoding(
            List.of("add", "remove", "replace"),
            (BiPredicate<LLMRequest, Integer>) (request, index) -> declaresInPlace(request),
            tool -> !isHostedTool(tool));

    // ---------------------------------------------------------------------------------------------------------------
    // Tools
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream {@code nativeImageToolInput}: the native `openai` options of an image generation tool, or null. */
    static Map<String, Object> nativeImageToolInput(ToolDefinition tool) {
        Object native_ = tool.native_() == null ? null : tool.native_().get("openai");
        if (native_ instanceof Map<?, ?> map && "image_generation".equals(map.get("type"))) return castMap(map);
        return null;
    }

    /** Upstream {@code nativeImageTool}: the image generation options when they are valid, or null. */
    static Map<String, Object> nativeImageTool(ToolDefinition tool) {
        Map<String, Object> native_ = nativeImageToolInput(tool);
        return native_ != null && isImageGenerationTool(native_) ? native_ : null;
    }

    /** Upstream {@code OpenAIResponsesImageGenerationTool} schema, as a check on the native options map. */
    static boolean isImageGenerationTool(Map<String, Object> tool) {
        if (!"image_generation".equals(tool.get("type"))) return false;
        return oneOf(tool.get("action"), IMAGE_ACTION, true)
                && oneOf(tool.get("background"), IMAGE_BACKGROUND, true)
                && oneOf(tool.get("input_fidelity"), IMAGE_FIDELITY, true)
                && integerBetween(tool.get("output_compression"), 0, 100, true)
                && oneOf(tool.get("output_format"), IMAGE_FORMAT, true)
                && integerBetween(tool.get("partial_images"), 0, null, true)
                && oneOf(tool.get("quality"), IMAGE_QUALITY, true)
                && validSize(tool.get("size"), true);
    }

    /** An absent key is valid; a present key must be a string from the set. */
    static boolean oneOf(Object value, Set<String> allowed, boolean optional) {
        if (value == null) return optional;
        return value instanceof String s && allowed.contains(s);
    }

    static boolean integerBetween(Object value, int minimum, Integer maximum, boolean optional) {
        if (value == null) return optional;
        if (!(value instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) return false;
        double v = n.doubleValue();
        return v >= minimum && (maximum == null || v <= maximum);
    }

    /** {@code auto} or {@code {width}x{height}} with positive integers. */
    static boolean validSize(Object value, boolean optional) {
        if (value == null) return optional;
        if (!(value instanceof String size)) return false;
        if (size.equals("auto")) return true;
        java.util.regex.Matcher match = IMAGE_SIZE.matcher(size);
        if (!match.matches()) return false;
        return Long.parseLong(match.group(1)) > 0 && Long.parseLong(match.group(2)) > 0;
    }

    /** Upstream {@code lowerTool}: one function, custom or hosted-image tool as the wire shape. */
    static Map<String, Object> lowerTool(ToolDefinition tool, Map<String, Custom> custom) {
        Map<String, Object> native_ = nativeImageToolInput(tool);
        if (native_ != null) {
            if (isImageGenerationTool(native_)) return native_;
            throw new Eff.Failed(Shared.invalidRequest("OpenAI Responses image generation tool options are invalid"));
        }
        Custom definition = custom.get(tool.name());
        if (definition != null) return OpenResponses.lowerCustomTool(tool, definition);
        return OpenResponses.lowerTool(NAME, tool);
    }

    /**
     * Upstream {@code lowerToolEntry}. Native namespaces hold only function tools, so deeper levels flatten into the leaf
     * names the same way non-native protocols flatten the whole tree.
     */
    static Map<String, Object> lowerToolEntry(ToolEntry tool, Map<String, Custom> custom) {
        if (tool instanceof ToolDefinition definition) return lowerTool(definition, custom);
        ToolNamespace namespace = (ToolNamespace) tool;
        // OpenAI requires a namespace description; fall back to a generic one so a missing description never blocks.
        List<Map<String, Object>> leaves = new ArrayList<>();
        for (ToolDefinition leaf : ToolUpdates.flattenTools(namespace.tools())) {
            leaves.add(OpenResponses.lowerTool(NAME, leaf));
        }
        return obj(
                "type", "namespace",
                "name", namespace.name(),
                "description", namespace.description() != null ? namespace.description()
                        : "Tools in the " + namespace.name() + " namespace.",
                "tools", leaves);
    }

    static Map<String, Object> developer(String content) {
        return obj("type", "message", "role", "developer", "content", content);
    }

    static String incrementalNotice(Set<String> unavailable) {
        List<String> lines = new ArrayList<>();
        lines.add("Tool update: the tools below are added to the ones you already have. Earlier tools stay available "
                + "unless marked unavailable, and a tool declared again replaces its earlier definition.");
        if (!unavailable.isEmpty()) lines.add("Still unavailable: " + String.join(", ", unavailable) + ".");
        return String.join("\n", lines);
    }

    static String removalNotice(List<String> names) {
        return "These tools are no longer available. Do not call them: " + String.join(", ", names) + ".";
    }

    /**
     * Upstream {@code toolChangeLowering}: lowers one request's tool updates, in message order. Every
     * {@code additional_tools} item after the first is preceded by a hint that it adds to the tools declared before it,
     * naming tools removed and not declared again since.
     */
    static Function<ToolChanges, List<Map<String, Object>>> toolChangeLowering(
            boolean declaredInPlace, Map<String, Custom> custom) {
        boolean[] declared = {declaredInPlace};
        Set<String> unavailable = new LinkedHashSet<>();
        return changes -> {
            for (ToolEntry tool : changes.add()) unavailable.remove(tool.name());
            List<Map<String, Object>> out = new ArrayList<>();
            if (declared[0] && !changes.add().isEmpty()) {
                out.add(developer(incrementalNotice(unavailable)));
            }
            if (!changes.add().isEmpty()) {
                List<Map<String, Object>> lowered = new ArrayList<>();
                for (ToolEntry tool : changes.add()) lowered.add(lowerToolEntry(tool, custom));
                out.add(obj("type", "additional_tools", "role", "developer", "tools", lowered));
            }
            declared[0] = declared[0] || !changes.add().isEmpty();
            unavailable.addAll(changes.remove());
            if (!changes.remove().isEmpty()) out.add(developer(removalNotice(changes.remove())));
            return out;
        };
    }

    /** The leading declaration of a request: the tools in {@code head}, and the top-level {@code tools} (or null). */
    record Layout(List<Map<String, Object>> head, List<Map<String, Object>> tools) {}

    /** Upstream {@code lowerToolLayout}: top-level {@code tools}, or a leading {@code additional_tools} item. */
    static Layout lowerToolLayout(LLMRequest request, Map<String, Custom> custom) {
        List<ToolEntry> declared = declaresInPlace(request)
                ? request.tools().stream().filter(tool -> !isHostedTool(tool)).toList() : List.of();
        List<ToolEntry> top = declared.isEmpty() ? request.tools()
                : request.tools().stream().filter(OpenAIResponses::isHostedTool).toList();
        List<Map<String, Object>> head = new ArrayList<>();
        if (!declared.isEmpty()) {
            List<Map<String, Object>> lowered = new ArrayList<>();
            for (ToolEntry tool : declared) lowered.add(lowerToolEntry(tool, custom));
            head.add(obj("type", "additional_tools", "role", "developer", "tools", lowered));
        }
        List<Map<String, Object>> tools = null;
        if (!top.isEmpty()) {
            tools = new ArrayList<>();
            for (ToolEntry tool : top) tools.add(lowerToolEntry(tool, custom));
        }
        return new Layout(head, tools);
    }

    /** Upstream {@code lowerToolChoice}: a forced image tool becomes the image generation choice. */
    static Object lowerToolChoice(ToolChoice toolChoice, List<ToolEntry> tools, Map<String, Custom> custom) {
        if (toolChoice instanceof ToolChoice.Forced forced) {
            String name = forced.name();
            boolean image = tools.stream().anyMatch(tool -> tool instanceof ToolDefinition definition
                    && name.equals(definition.name()) && nativeImageTool(definition) != null);
            return image ? obj("type", "image_generation") : OpenResponses.namedTool(name, custom);
        }
        return ((ToolChoice.Mode) toolChoice).type();
    }

    /** The resolved options with the reasoning effort replaced (upstream {@code options.withReasoningEffort}). */
    static OpenResponsesOptions.Resolved withReasoningEffort(OpenResponsesOptions.Resolved options, String effort) {
        return new OpenResponsesOptions.Resolved(options.store(), options.metadata(), options.safetyIdentifier(),
                options.streamOptions(), options.topLogprobs(), effort, options.reasoningSummary(), options.include(),
                options.textVerbosity(), options.serviceTier(), options.truncation(), options.allowedTools(),
                options.maxToolCalls(), options.parallelToolCalls());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Request
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream {@code fromRequest}: the Responses request body for one LLM request. */
    public static Map<String, Object> fromRequest(LLMRequest request) {
        Object management = null;
        if (contextManagement(request) != null) {
            try {
                management = Schema.decodeUnknownSync(ContextManagement, contextManagement(request));
            } catch (RuntimeException cause) {
                throw new Eff.Failed(Shared.invalidRequest(String.valueOf(cause.getMessage()), cause));
            }
        }
        OpenResponsesOptions.Resolved options = OpenResponsesOptions.resolve(request);
        Object reasoningMode = nativeOf(request).get("reasoningMode") instanceof String s ? s : null;
        Object reasoningContext = nativeOf(request).get("reasoningContext") instanceof String s ? s : null;
        EffortUpdates.Resolved updates = EffortUpdates.resolveEffortUpdates(request, options.reasoningEffort());
        Map<String, Object> generation = OpenResponses.lowerGeneration(request,
                withReasoningEffort(options, updates.effort()));
        Map<String, Custom> custom = OpenAIFreeform.tools(request);
        Layout layout = lowerToolLayout(request, custom);
        OpenResponses.ProviderAdapter adapter = new OpenResponses.ProviderAdapter(ADAPTER, NAME, null, null,
                ADAPTER_BASE.restoreHostedToolItem(),
                toolChangeLowering(!layout.head().isEmpty(), custom));
        Map<String, Object> conversation = OpenResponses.lowerConversation(updates.request(), adapter);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", conversation.get("model"));
        List<Object> input = new ArrayList<>(layout.head());
        input.addAll((List<?>) conversation.get("input"));
        out.put("input", input);
        out.putAll(generation);
        out.putAll(Cache.openAIRequestTTL(CachePolicy.requestTTL(request)));
        Object generatedReasoning = generation.get("reasoning");
        if (generatedReasoning != null || reasoningMode != null || reasoningContext != null) {
            Map<String, Object> reasoning = new LinkedHashMap<>();
            if (generatedReasoning instanceof Map<?, ?> gr) reasoning.putAll(castMap(gr));
            putIfNonNull(reasoning, "mode", reasoningMode);
            putIfNonNull(reasoning, "context", reasoningContext);
            out.put("reasoning", reasoning);
        }
        if (management instanceof List<?> edits) {
            List<Map<String, Object>> lowered = new ArrayList<>();
            for (Object edit : edits) {
                Map<String, Object> rec = castMap((Map<?, ?>) edit);
                Map<String, Object> entry = obj("type", rec.get("type"));
                putIfNonNull(entry, "compact_threshold", rec.get("compactThreshold"));
                lowered.add(entry);
            }
            out.put("context_management", lowered);
        }
        putIfNonNull(out, "tools", layout.tools());
        if (!(request.tools().isEmpty() && !ToolUpdates.addsTools(request))) {
            Map<String, Object> allowed = OpenResponses.allowedToolChoice(options, custom);
            if (allowed != null) {
                out.put("tool_choice", allowed);
            } else if (request.toolChoice() != null) {
                out.put("tool_choice", lowerToolChoice(request.toolChoice(), request.tools(), custom));
            }
        }
        return out;
    }

    /** Upstream {@code checkpointBody.from}: a trigger request, the full history plus a compaction trigger item. */
    static Map<String, Object> checkpointBody(LLMRequest request) {
        Map<String, Object> overlay = overlayOf(request);
        // Complete history is required for stateless replay and SSE recovery. Raw input overrides bypass that contract.
        if (overlay != null && (overlay.get("input") != null || overlay.get("previous_response_id") != null
                || overlay.get("conversation") != null)) {
            throw new Eff.Failed(Shared.invalidRequest(
                    "Trigger compaction requires complete canonical history, not an input or continuation override"));
        }
        if (overlay != null && overlay.get("stream") != null && !Boolean.TRUE.equals(overlay.get("stream"))) {
            throw new Eff.Failed(Shared.invalidRequest("Trigger compaction requires a streamed response"));
        }
        Map<String, Object> native_ = fromRequest(request);
        Map<String, Object> out = new LinkedHashMap<>(native_);
        List<Object> input = new ArrayList<>((List<?>) native_.get("input"));
        input.add(obj("type", "compaction_trigger"));
        out.put("input", input);
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Hosted tool results
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream {@code hostedToolResult}: a generated image becomes file content, a failure an error, otherwise JSON. */
    static ToolResultValue hostedToolResult(Map<String, Object> item) {
        Object error = item.get("error");
        boolean isError = error != null;
        if ("image_generation_call".equals(item.get("type")) && item.get("result") instanceof String result
                && !result.isEmpty()) {
            try {
                Base64.getDecoder().decode(result);
            } catch (IllegalArgumentException cause) {
                throw new Eff.Failed(Shared.eventError(ADAPTER, "OpenAI Responses returned invalid image base64", null, cause));
            }
            String format = item.get("output_format") instanceof String f ? f : "png";
            return new ToolResultValue("content", List.of(obj(
                    "type", "file",
                    "uri", "data:image/" + format + ";base64," + result,
                    "mime", "image/" + format)));
        }
        return isError ? new ToolResultValue("error", error) : new ToolResultValue("json", item);
    }

    /** Upstream {@code HOSTED_TOOLS}: the hosted tools this protocol names, with its image generation result. */
    static final Map<String, ResponsesHostedTools.Definition> HOSTED_TOOLS = hostedTools();

    private static Map<String, ResponsesHostedTools.Definition> hostedTools() {
        Map<String, ResponsesHostedTools.Definition> out = new LinkedHashMap<>(ResponsesHostedTools.COMMON);
        out.put("web_search_preview_call", new ResponsesHostedTools.Definition("web_search_preview",
                item -> item.get("action") != null ? item.get("action") : Map.of(), null));
        out.put("computer_call", new ResponsesHostedTools.Definition("computer_use",
                item -> item.get("action") != null ? item.get("action") : Map.of(), null));
        out.put("image_generation_call", new ResponsesHostedTools.Definition("image_generation",
                item -> Map.of(), OpenAIResponses::hostedToolResult));
        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Protocol, transports and API
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream {@code protocol}: the Responses protocol, reasoning-delta routing and effort/tool update support. */
    public static final Protocol.Definition<Map<String, Object>, Object, Rec, OpenResponses.ParserState> PROTOCOL =
            Protocol.make(new Protocol.Definition<>(
                    ADAPTER,
                    (LLMRequest request) -> Eff.fn(() -> fromRequest(request)),
                    ResponsesHostedTools.stream(ADAPTER_BASE, HOSTED_TOOLS, OpenAIResponses::reasoningDelta),
                    OpenAIResponses::supportsEffortUpdates,
                    TOOL_UPDATES,
                    Boolean.TRUE,
                    null));

    /** Upstream {@code stream} override: a reasoning text delta is routed by its item ID. */
    static OpenResponses.StepResult reasoningDelta(OpenResponses.ParserState state, Map<String, Object> event) {
        if (!"response.reasoning_text.delta".equals(event.get("type"))) return null;
        if (!(event.get("item_id") instanceof String itemID)) {
            throw new Eff.Failed(Shared.eventError(ADAPTER, event.get("type") + " is missing item_id", null, null));
        }
        return OpenResponses.onReasoningDelta(state, event, itemID);
    }

    /** Upstream {@code httpTransport}: the Responses request over HTTP SSE. */
    public static final HttpTransport.HttpJsonTransport<Map<String, Object>, String> httpTransport =
            HttpTransport.sseJsonWith();

    /** Upstream {@code transport}: the WebSocket channel with the HTTP SSE fallback, for the Responses endpoint. */
    public static final Transport<Map<String, Object>, OpenResponsesChannel.Prepared, String> transport =
            OpenResponsesChannel.transport(new OpenResponsesChannel.Options(
                    ADAPTER,
                    NAME,
                    WEBSOCKET_ROTATE_AFTER_MS,
                    null,
                    null,
                    headers -> {
                        Map<String, String> out = OpenResponsesChannel.without(headers, "openai-beta");
                        String existing = headers.get("openai-beta");
                        out.put("openai-beta", existing != null ? existing : WEBSOCKET_PROTOCOL_HEADER);
                        return out;
                    },
                    null));

    /** Upstream {@code channelTransport}: the channel transport, as the route transport. */
    public static final Transport<Map<String, Object>, OpenResponsesChannel.Prepared, String> channelTransport = transport;

    /** Upstream {@code compact}: the endpoint compaction and the trigger checkpoint. */
    static final Client.CompactionOperations COMPACT = new Client.CompactionOperations(
            ResponsesCompaction.make(ADAPTER_BASE, request -> {
                Map<String, Custom> custom = OpenAIFreeform.tools(request);
                List<Map<String, Object>> out = new ArrayList<>();
                for (ToolEntry tool : request.tools()) out.add(lowerToolEntry(tool, custom));
                return out;
            }),
            ResponsesCheckpoint.make((LLMRequest request) -> Eff.fn(() -> checkpointBody(request))));

    /** Upstream {@code api}: OpenAI Responses over the reusable WebSocket channel, with compaction. */
    public static final Api.Http api = Api.http(new Api.HttpInput(
            "responses", PROTOCOL, PATH, null, null, null, COMPACT, transport, null));

    // ---------------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------------

    static void putIfNonNull(Map<String, Object> target, String key, Object value) {
        if (value != null) target.put(key, value);
    }

    /** A JSON object from key/value pairs, keeping the given key order. */
    static Map<String, Object> obj(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    static Map<String, Object> castMap(Object value) {
        return castMap((Map<?, ?>) value);
    }
}
