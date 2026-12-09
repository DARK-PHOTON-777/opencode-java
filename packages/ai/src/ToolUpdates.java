package opencode.ai;

// Port of ai/src/tool-updates.ts.
// A request's top-level `tools` is shorthand for a leading `Message.tools({ add: tools })`: tool state is one
// ordered list of declarations, that leading one and then each marker in message order. Folding the whole list
// gives the tools a route without in-place changes sends. A protocol that can send some changes in place keeps
// them where they are, so the leading declaration, and the prompt cache behind it, stays fixed.

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.SystemMessage;
import opencode.ai.schema.Tools.ToolChanges;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolEntry;
import opencode.ai.schema.Tools.ToolNamespace;

public final class ToolUpdates {
    private ToolUpdates() {}

    /** `Capabilities["tools"]["updates"]` element: "add" | "replace" | "remove". */
    public static final String ADD = "add";
    public static final String REPLACE = "replace";
    public static final String REMOVE = "remove";

    /** What a protocol can send in place of a `Message.tools(...)` marker; the model's `tools.updates` narrows it. */
    public record ToolUpdateEncoding(
            /** The changes the protocol can send in place. */
            List<String> kinds,
            /** Whether the marker at this message index can be sent where it is (null: anywhere). */
            BiPredicate<LLMRequest, Integer> placeable,
            /** Whether a tool can be added or removed in place (null: every tool). */
            Predicate<ToolEntry> declarable) {}

    /** The tool changes of a marker, or null when the message is not a marker. */
    public static ToolChanges toolsUpdate(Message message) {
        return message instanceof SystemMessage s ? s.tools() : null;
    }

    /** Whether any marker adds a tool, so a request without top-level tools still declares some. */
    public static boolean addsTools(LLMRequest request) {
        for (Message message : request.messages()) {
            ToolChanges changes = toolsUpdate(message);
            if (changes != null && !changes.add().isEmpty()) return true;
        }
        return false;
    }

    /** The changes this route sends in place: the model's `tools.updates` that the protocol's encoding covers. */
    public static List<String> toolUpdateKinds(LLMRequest request) {
        ToolUpdateEncoding encoding = encodingOf((Model) request.model());
        List<String> updates = updatesOf(request);
        List<String> out = new ArrayList<>();
        for (String kind : updates) {
            if (encoding != null && encoding.kinds().contains(kind)) out.add(kind);
        }
        return out;
    }

    private static List<String> updatesOf(LLMRequest request) {
        Options.Capabilities capabilities = capabilitiesOf((Model) request.model());
        if (capabilities == null || capabilities.tools() == null || capabilities.tools().updates() == null) return List.of();
        return capabilities.tools().updates();
    }

    /** The model's language capabilities, or null when it has none. */
    static Options.Capabilities capabilitiesOf(Model model) {
        Object language = model.fields() == null ? null : model.fields().get("language");
        return language instanceof Model.LanguageFields fields && fields.capabilities() instanceof Options.Capabilities caps
                ? caps : null;
    }

    /**
     * The tool-change encoding of the model's API protocol. Only an HTTP language API carries one here; other APIs
     * send no tool changes in place.
     */
    static ToolUpdateEncoding encodingOf(Model model) {
        Object language = model.fields() == null ? null : model.fields().get("language");
        if (!(language instanceof Model.LanguageFields fields)) return null;
        return ApiInternal.internal(fields.api()) instanceof Api.Http http && http.protocol() != null
                ? http.protocol().toolUpdates() : null;
    }

    /** Apply one change to tool entries: removals first, then additions replace a same-named tool in place or append. */
    public static <Item extends ToolEntry> List<Item> foldTools(List<Item> tools, List<Item> add, List<String> remove) {
        return foldTools(tools, add, remove, ToolEntry::name);
    }

    /**
     * {@link #foldTools} over any items that name themselves through {@code name}, such as a {@code Tool} or a tool entry
     * input in a message's tool changes.
     */
    public static <Item> List<Item> foldTools(List<Item> tools, List<Item> add, List<String> remove,
            java.util.function.Function<Item, String> name) {
        Map<String, Item> added = new LinkedHashMap<>();
        for (Item tool : add) added.put(name.apply(tool), tool);
        List<Item> kept = new ArrayList<>();
        for (Item tool : tools) {
            if (remove.contains(name.apply(tool))) continue;
            kept.add(added.getOrDefault(name.apply(tool), tool));
        }
        Set<String> names = new LinkedHashSet<>();
        for (Item tool : kept) names.add(name.apply(tool));
        List<Item> out = new ArrayList<>(kept);
        for (Map.Entry<String, Item> entry : added.entrySet()) {
            if (!names.contains(entry.getKey())) out.add(entry.getValue());
        }
        return out;
    }

    /**
     * Fold the declarations up to the last one this route can't send in place into the leading one (the request's
     * `tools`), and keep later markers in place, trimmed to their effective changes.
     */
    public static LLMRequest planToolUpdates(LLMRequest request) {
        return plan(request, toolUpdateKinds(request));
    }

    /** Fold every marker into the top-level tools, as a route without in-place tool changes sends them. */
    public static LLMRequest foldToolUpdates(LLMRequest request) {
        return plan(request, List.of());
    }

    private record PlanStep(int index, boolean sendNative, List<ToolEntry> tools, ToolChanges changes) {}

    private record State(List<ToolEntry> tools, Set<String> declared, List<PlanStep> steps) {}

    private static LLMRequest plan(LLMRequest request, List<String> supported) {
        List<Integer> markers = new ArrayList<>();
        for (int i = 0; i < request.messages().size(); i++) {
            ToolChanges changes = toolsUpdate(request.messages().get(i));
            if (changes != null) markers.add(i);
        }
        if (markers.isEmpty()) return request;
        ToolUpdateEncoding encoding = encodingOf((Model) request.model());
        Predicate<ToolEntry> declarable = tool -> encoding == null || encoding.declarable() == null
                || encoding.declarable().test(tool);
        int firstTurn = -1;
        for (int i = 0; i < request.messages().size(); i++) {
            if (!(request.messages().get(i) instanceof SystemMessage)) {
                firstTurn = i;
                break;
            }
        }
        Set<String> initialDeclared = new LinkedHashSet<>();
        for (ToolEntry tool : request.tools()) initialDeclared.add(tool.name());
        State state = new State(request.tools(), initialDeclared, new ArrayList<>());
        for (int index : markers) {
            ToolChanges change = toolsUpdate(request.messages().get(index));
            List<String> added = change.add().stream().map(ToolEntry::name).toList();
            List<ToolEntry> removed = new ArrayList<>();
            for (ToolEntry tool : state.tools()) {
                if (change.remove().contains(tool.name()) && !added.contains(tool.name())) removed.add(tool);
            }
            List<ToolEntry> tools = foldTools(state.tools(), change.add(), change.remove());
            List<String> kinds = new ArrayList<>();
            if (!removed.isEmpty() || !withdrawnTools(state.tools(), tools).isEmpty()) kinds.add(REMOVE);
            for (String name : added) kinds.add(state.declared().contains(name) ? REPLACE : ADD);
            boolean sendNative = firstTurn != -1
                    && index > firstTurn
                    && kinds.stream().allMatch(supported::contains)
                    && allDeclarable(change.add(), removed, declarable)
                    && (encoding == null || encoding.placeable() == null || encoding.placeable().test(request, index));
            List<String> removedNames = removed.stream().map(ToolEntry::name).toList();
            ToolChanges effective = new ToolChanges(change.add(), removedNames);
            Set<String> declared = new LinkedHashSet<>(state.declared());
            declared.addAll(added);
            List<PlanStep> steps = new ArrayList<>(state.steps());
            steps.add(new PlanStep(index, sendNative, tools, effective));
            state = new State(tools, declared, steps);
        }
        List<PlanStep> steps = state.steps();
        int cut = -1;
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (!steps.get(i).sendNative()) {
                cut = i;
                break;
            }
        }
        Map<Integer, ToolChanges> kept = new LinkedHashMap<>();
        for (PlanStep step : steps.subList(cut + 1, steps.size())) kept.put(step.index(), step.changes());
        List<ToolEntry> topTools = cut == -1 ? request.tools() : steps.get(cut).tools();
        List<Message> messages = new ArrayList<>();
        for (int index = 0; index < request.messages().size(); index++) {
            Message message = request.messages().get(index);
            if (!(message instanceof SystemMessage s) || s.tools() == null) {
                messages.add(message);
                continue;
            }
            ToolChanges tools = kept.get(index);
            if (tools != null && (!tools.add().isEmpty() || !tools.remove().isEmpty())) {
                messages.add(new SystemMessage(s.id(), s.role(), s.content(), tools));
                continue;
            }
            if (s.content().isEmpty()) continue;
            messages.add(new SystemMessage(s.id(), "system", s.content(), null));
        }
        return withToolsAndMessages(request, topTools, messages);
    }

    private static boolean allDeclarable(List<ToolEntry> add, List<ToolEntry> removed, Predicate<ToolEntry> declarable) {
        for (ToolEntry t : add) if (!declarable.test(t)) return false;
        for (ToolEntry t : removed) if (!declarable.test(t)) return false;
        return true;
    }

    /** Copy of `request` with new `tools` and `messages` (upstream `{ ...request, tools, messages }`). */
    static LLMRequest withToolsAndMessages(LLMRequest request, List<ToolEntry> tools, List<Message> messages) {
        return new LLMRequest(request.model(), request.native_(), request.http(), request.apiKey(), request.generation(),
                request.system(), messages, tools, request.toolChoice(), request.cache(), request.affinity(),
                request.includeRaw());
    }

    /**
     * Lower namespaces to flat definitions for protocols without a native namespace construct. Leaf names join their
     * namespace path with `_` because `.` is not broadly accepted in provider tool names. A no-op on tools
     * `flattenRequest` already flattened; adapters call it to type their tools.
     */
    public static List<ToolDefinition> flattenTools(List<ToolEntry> tools) {
        return flattenTools(tools, List.of());
    }

    public static List<ToolDefinition> flattenTools(List<ToolEntry> tools, List<String> path) {
        List<ToolDefinition> flat = new ArrayList<>();
        for (ToolEntry tool : tools) {
            if (tool instanceof ToolNamespace ns) {
                List<String> next = new ArrayList<>(path);
                next.add(ns.name());
                flat.addAll(flattenTools(ns.tools(), next));
            } else if (path.isEmpty()) {
                flat.add((ToolDefinition) tool);
            } else {
                List<String> joined = new ArrayList<>(path);
                joined.add(tool.name());
                flat.add(renamed((ToolDefinition) tool, String.join("_", joined)));
            }
        }
        // JS `new Map(entries)`: first insertion position, last value.
        Map<String, ToolDefinition> byName = new LinkedHashMap<>();
        for (ToolDefinition tool : flat) byName.put(tool.name(), tool);
        return new ArrayList<>(byName.values());
    }

    private static ToolDefinition renamed(ToolDefinition tool, String name) {
        return new ToolDefinition(tool.type(), name, tool.description(), tool.inputSchema(), tool.outputSchema(),
                tool.freeform(), tool.cache(), tool.native_());
    }

    /** Flattened names of the tools in `before` that `after` no longer has, including tools a redefined namespace drops. */
    public static List<String> withdrawnTools(List<ToolEntry> before, List<ToolEntry> after) {
        Set<String> kept = new LinkedHashSet<>(toolNames(after));
        List<String> out = new ArrayList<>();
        for (String name : toolNames(before)) if (!kept.contains(name)) out.add(name);
        return out;
    }

    private static List<String> toolNames(List<ToolEntry> tools) {
        return flattenTools(tools).stream().map(ToolDefinition::name).toList();
    }

    /** Rewrite the tools each marker adds, keeping the request identity when there are no markers. */
    public static LLMRequest mapToolUpdates(LLMRequest request, UnaryOperator<List<ToolEntry>> f) {
        boolean any = request.messages().stream().anyMatch(m -> toolsUpdate(m) != null);
        if (!any) return request;
        List<Message> messages = new ArrayList<>();
        for (Message message : request.messages()) {
            if (message instanceof SystemMessage s && s.tools() != null)
                messages.add(new SystemMessage(s.id(), s.role(), s.content(),
                        new ToolChanges(f.apply(s.tools().add()), s.tools().remove())));
            else messages.add(message);
        }
        return withToolsAndMessages(request, request.tools(), messages);
    }
}
