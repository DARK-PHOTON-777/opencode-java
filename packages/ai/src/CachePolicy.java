package opencode.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.SystemMessage;
import opencode.ai.schema.Messages.SystemPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolMessage;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.UserMessage;
import opencode.ai.schema.Options.CacheHint;
import opencode.ai.schema.Options.CachePolicyObject;
import opencode.ai.schema.Options.LanguageModelCompatibility;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolNamespace;

import static opencode.ai.EffortUpdates.effortUpdate;
import static opencode.ai.ToolUpdates.toolsUpdate;

/**
 * Upstream {@code cache-policy.ts}.
 *
 * <p>Applies an {@code LLMRequest.cache} policy by injecting {@link CacheHint}s onto the parts the policy designates. Runs
 * once at compile time, before the per-protocol body builder. The default {@code "auto"} shape places breakpoints at the
 * last tool definition, the first and last distinct system parts, and the conversation tail. Manual cache hints on
 * individual parts are preserved and count against the four-breakpoint budget; auto only fills remaining slots.
 */
public final class CachePolicy {
    private CachePolicy() {}

    /** The resolved placements: tools and system booleans, and the messages strategy (false, a strategy name or a tail). */
    public record Policy(Boolean tools, Boolean system, Object messages) {}

    /** {@code messages: { tail: n }} of a resolved policy. */
    public record Tail(int tail) {}

    private static final Policy AUTO = new Policy(true, true, new Tail(1));
    private static final Policy NONE = new Policy(null, null, null);
    private static final Policy QWEN = new Policy(null, true, new Tail(1));
    private static final int BREAKPOINT_CAP = 4;

    /** Mutable count of breakpoints still available. */
    private static final class Budget {
        int remaining;

        Budget(int remaining) {
            this.remaining = remaining;
        }
    }

    /**
     * Resolution rules, given the route's automatic placements: undefined means auto; "auto" the automatic placements;
     * "none" no auto placement; the object form replaces each key that is set (upstream {@code resolve}).
     */
    static Policy resolve(Policy auto, Object policy) {
        if ("none".equals(policy)) return NONE;
        if (!(policy instanceof CachePolicyObject object)) return auto;
        return new Policy(
                object.tools() != null ? object.tools() : auto.tools(),
                object.system() != null ? object.system() : auto.system(),
                object.messages() != null ? messagesOf(object.messages()) : auto.messages());
    }

    /** The messages strategy of a policy object: a strategy name, false, or {@code { tail: n }} as a {@link Tail}. */
    private static Object messagesOf(Object messages) {
        if (messages instanceof Map<?, ?> tail && tail.get("tail") instanceof Number n) return new Tail(n.intValue());
        return messages;
    }

    /** The requested cache lifetime, for routes that send it as a request-level option (upstream {@code requestTTL}). */
    public static String requestTTL(LLMRequest request) {
        return request.cache() instanceof CachePolicyObject object ? object.ttl() : null;
    }

    /** OpenRouter and Vercel AI Gateway upstreams other than Anthropic and Alibaba Qwen cache without breakpoints. */
    static Policy gatewayPolicy(String modelID) {
        // `~anthropic/claude-sonnet-latest` style IDs are OpenRouter aliases for the latest model in a family.
        String id = modelID.startsWith("~") ? modelID.substring(1) : modelID;
        if (id.startsWith("anthropic/")) return AUTO;
        if (id.startsWith("qwen/") || id.startsWith("alibaba/qwen")) return QWEN;
        return NONE;
    }

    static CacheHint makeHint(String ttl) {
        return new CacheHint("ephemeral", ttl);
    }

    // ------------------------------------------------------------------
    // cacheable parts: the parts that carry a `cache` field
    // ------------------------------------------------------------------

    /** Whether a part can carry a cache marker: compaction and effort markers cannot. */
    static boolean isCacheablePart(ContentPart part) {
        return !Set.of("compaction", "effort").contains(part.type());
    }

    /** The cache marker a content part carries, or null. */
    static CacheHint cacheOf(ContentPart part) {
        return switch (part) {
            case TextPart t -> t.cache();
            case MediaPart m -> m.cache();
            case ToolCallPart c -> c.cache();
            case ToolResultPart r -> r.cache();
            case ReasoningPart r -> r.cache();
            default -> null;
        };
    }

    /** The part with {@code hint} set as its cache marker (upstream {@code { ...part, cache: hint }}). */
    static ContentPart withCache(ContentPart part, CacheHint hint) {
        return switch (part) {
            case TextPart t -> new TextPart(t.type(), t.text(), hint, t.native_());
            case MediaPart m -> new MediaPart(m.type(), m.media(), m.filename(), hint, m.native_());
            case ToolCallPart c -> new ToolCallPart(c.type(), c.id(), c.name(), c.namespace(), c.input(),
                    c.providerExecuted(), hint, c.native_());
            case ToolResultPart r -> new ToolResultPart(r.type(), r.id(), r.name(), r.namespace(), r.result(),
                    r.providerExecuted(), hint, r.native_());
            case ReasoningPart r -> new ReasoningPart(r.type(), r.text(), r.encrypted(), hint, r.native_());
            default -> part;
        };
    }

    /** The message with {@code content} replaced, keeping its role, id and metadata (upstream {@code cachePartAt}). */
    static Message withContent(Message message, List<ContentPart> content) {
        return switch (message) {
            case SystemMessage s -> new SystemMessage(s.id(), s.role(), content, s.tools());
            case UserMessage u -> new UserMessage(u.id(), u.role(), content, u.native_());
            case AssistantMessage a -> new AssistantMessage(a.id(), a.role(), content, a.native_());
            case ToolMessage t -> {
                List<ToolResultPart> results = new ArrayList<>(content.size());
                for (ContentPart part : content) results.add((ToolResultPart) part);
                yield new ToolMessage(t.id(), t.role(), results);
            }
        };
    }

    /** The request with its tools, system and messages replaced (upstream {@code { ...request, tools, system, messages }}). */
    static LLMRequest withParts(LLMRequest request, List<ToolEntry> tools, List<SystemPart> system,
                                List<Message> messages) {
        return new LLMRequest(request.model(), request.native_(), request.http(), request.apiKey(),
                request.generation(), system, messages, tools, request.toolChoice(), request.cache(),
                request.affinity(), request.includeRaw());
    }

    // ------------------------------------------------------------------
    // placement
    // ------------------------------------------------------------------

    private static List<ToolEntry> markLastTool(List<ToolEntry> tools, CacheHint hint, Budget budget) {
        if (tools.isEmpty()) return tools;
        ToolEntry target = tools.get(tools.size() - 1);
        if (target instanceof ToolNamespace namespace) {
            List<ToolEntry> nested = markLastTool(namespace.tools(), hint, budget);
            if (nested == namespace.tools()) return tools;
            List<ToolEntry> out = new ArrayList<>(tools.subList(0, tools.size() - 1));
            out.add(new ToolNamespace(namespace.type(), namespace.name(), namespace.description(), nested));
            return out;
        }
        ToolDefinition definition = (ToolDefinition) target;
        if (definition.cache() != null || budget.remaining == 0) return tools;
        budget.remaining -= 1;
        List<ToolEntry> out = new ArrayList<>(tools.subList(0, tools.size() - 1));
        out.add(new ToolDefinition(definition.type(), definition.name(), definition.description(),
                definition.inputSchema(), definition.outputSchema(), definition.freeform(), hint, definition.native_()));
        return out;
    }

    private static int countToolHints(List<ToolEntry> tools) {
        int count = 0;
        for (ToolEntry tool : tools) {
            if (tool instanceof ToolNamespace namespace) count += countToolHints(namespace.tools());
            else if (((ToolDefinition) tool).cache() != null) count += 1;
        }
        return count;
    }

    private static List<SystemPart> markSystemBoundaries(List<SystemPart> system, CacheHint hint, Budget budget) {
        if (system.isEmpty()) return system;
        boolean changed = false;
        List<SystemPart> next = new ArrayList<>(system.size());
        for (int index = 0; index < system.size(); index++) {
            SystemPart part = system.get(index);
            boolean boundary = index == 0 || index == system.size() - 1;
            if (!boundary || part.cache() != null || budget.remaining == 0) {
                next.add(part);
                continue;
            }
            budget.remaining -= 1;
            changed = true;
            next.add(new SystemPart(part.type(), part.text(), hint, part.metadata()));
        }
        return changed ? next : system;
    }

    private static int lastIndexOfRole(List<Message> messages, String role) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (role.equals(messages.get(i).role())) return i;
        }
        return -1;
    }

    /**
     * Marks the last text part of {@code messages[index]}; if no text part exists, the last cacheable content part, which
     * is the breakpoint position in tool-result-only messages too (upstream {@code markMessageAt}).
     */
    private static List<Message> markMessageAt(List<Message> messages, int index, CacheHint hint, Budget budget) {
        if (index < 0 || index >= messages.size()) return messages;
        Message target = messages.get(index);
        List<ContentPart> content = new ArrayList<>(target.content());
        if (content.isEmpty()) return messages;
        int markAt = -1;
        for (int i = content.size() - 1; i >= 0; i--) {
            if ("text".equals(content.get(i).type())) {
                markAt = i;
                break;
            }
        }
        if (markAt < 0) {
            for (int i = content.size() - 1; i >= 0; i--) {
                if (isCacheablePart(content.get(i))) {
                    markAt = i;
                    break;
                }
            }
        }
        if (markAt < 0) return messages;
        ContentPart existing = content.get(markAt);
        if (!isCacheablePart(existing) || cacheOf(existing) != null || budget.remaining == 0) return messages;
        budget.remaining -= 1;
        content.set(markAt, withCache(existing, hint));
        // Single pass over `messages`, substituting the one updated entry (upstream avoids `.map()` here).
        List<Message> result = new ArrayList<>(messages);
        result.set(index, withContent(target, content));
        return result;
    }

    private static boolean isMarker(Message message) {
        return effortUpdate(message) != null || toolsUpdate(message) != null;
    }

    private static List<Message> markMessages(List<Message> messages, Object strategy, CacheHint hint, Budget budget) {
        if (messages.isEmpty()) return messages;
        if ("latest-user-message".equals(strategy)) {
            return markMessageAt(messages, lastIndexOfRole(messages, "user"), hint, budget);
        }
        if ("latest-assistant".equals(strategy)) {
            return markMessageAt(messages, lastIndexOfRole(messages, "assistant"), hint, budget);
        }
        if (!(strategy instanceof Tail tail)) return messages;
        int start = messages.size();
        int remaining = tail.tail();
        while (remaining > 0 && start > 0) {
            start -= 1;
            if (!isMarker(messages.get(start))) remaining -= 1;
        }
        List<Message> next = messages;
        for (int i = start; i < messages.size(); i++) {
            if (!isMarker(messages.get(i))) next = markMessageAt(next, i, hint, budget);
        }
        return next;
    }

    private static int countHints(LLMRequest request) {
        int count = countToolHints(request.tools());
        for (SystemPart part : request.system()) {
            if (part.cache() != null) count += 1;
        }
        for (Message message : request.messages()) {
            for (ContentPart part : message.content()) {
                if (isCacheablePart(part) && cacheOf(part) != null) count += 1;
            }
        }
        return count;
    }

    /** Whether the messages strategy is on: anything but undefined or false. */
    private static boolean messagesPlaced(Policy policy) {
        return policy.messages() != null && !Boolean.FALSE.equals(policy.messages());
    }

    private static boolean placesMarkers(Policy policy) {
        return Boolean.TRUE.equals(policy.tools()) || Boolean.TRUE.equals(policy.system()) || messagesPlaced(policy);
    }

    /** Applies the request's cache policy (upstream {@code applyCachePolicy}). */
    public static LLMRequest applyCachePolicy(LLMRequest request) {
        Policy policy = selectPolicy(request);
        if (!placesMarkers(policy)) return request;
        CacheHint hint = makeHint(requestTTL(request));
        Budget budget = new Budget(Math.max(0, BREAKPOINT_CAP - countHints(request)));
        List<ToolEntry> tools = Boolean.TRUE.equals(policy.tools())
                ? markLastTool(request.tools(), hint, budget) : request.tools();
        List<SystemPart> system = Boolean.TRUE.equals(policy.system())
                ? markSystemBoundaries(request.system(), hint, budget) : request.system();
        List<Message> messages = messagesPlaced(policy)
                ? markMessages(request.messages(), policy.messages(), hint, budget) : request.messages();

        if (tools == request.tools() && system == request.system() && messages == request.messages()) return request;
        return withParts(request, tools, system, messages);
    }

    /** Whether the cache policy places inline markers, which then carry the requested lifetime (upstream {@code placesMarkers}). */
    public static boolean placesMarkers(LLMRequest request) {
        return placesMarkers(selectPolicy(request));
    }

    /**
     * A declared cache format overrides the API's cache policy and its model-ID heuristics. APIs whose wire format ignores
     * inline cache markers set no policy, so the whole pass is skipped for them (upstream {@code selectPolicy}).
     */
    static Policy selectPolicy(LLMRequest request) {
        Model model = (Model) request.model();
        String format = cacheFormatOf(model);
        Api.Any api = ApiInternal.internal(model.fields().get("api"));
        String placement = api instanceof Api.Http http ? http.cachePolicy() : null;
        if ("alibaba".equals(format)) {
            Policy resolved = resolve(QWEN, request.cache());
            return new Policy(false, resolved.system(), resolved.messages());
        }
        if ("anthropic".equals(format)) return resolve(AUTO, request.cache());
        if (placement == null || "none".equals(placement)) return NONE;
        if ("gateway".equals(placement)) return resolve(gatewayPolicy(model.id()), request.cache());
        if ("qwen".equals(placement)) {
            return resolve(model.id().toLowerCase().startsWith("qwen") ? QWEN : NONE, request.cache());
        }
        return resolve(AUTO, request.cache());
    }

    /** The model's declared cache format, from its compatibility (upstream {@code request.model.compatibility?.cacheFormat}). */
    private static String cacheFormatOf(Model model) {
        Object compatibility = model.fields().get("compatibility");
        if (compatibility instanceof LanguageModelCompatibility c) return c.cacheFormat();
        if (compatibility instanceof Map<?, ?> m && m.get("cacheFormat") instanceof String s) return s;
        return null;
    }
}
