package opencode.ai.route;

import effect4j.Effect;
import effect4j.Schema;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import opencode.ai.ToolUpdates;
import opencode.ai.ToolUpdates.ToolUpdateEncoding;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.SystemMessage;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolMessage;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Tools.ToolChanges;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolNamespace;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Tools.ToolEntry;

/**
 * Upstream {@code ai/src/route/protocol.ts} ({@code export * as Protocol}).
 *
 * <p>The semantic API contract of one model server family: how a common {@link LLMRequest} becomes a provider-native
 * body and how the streaming response decodes back into common {@link StreamEvent}s. A protocol is not a deployment;
 * URL, headers and auth live in the provider's Api.
 *
 * <p>Type parameters mirror the TS pipeline: {@code Body} provider request body, {@code Frame} one framed response
 * unit, {@code Event} schema-decoded provider event, {@code State} accumulator threaded through {@code step}.
 *
 * <p>The TS {@code interface Protocol} is the nested {@link Definition}; {@code make} and {@code jsonEvent} are the
 * module functions. Optional TS members are nullable here.
 */
public final class Protocol {
    private Protocol() {}

    /** TS {@code interface Protocol<Body, Frame, Event, State>}. */
    public record Definition<Body, Frame, Event, State>(
            String id,
            ProtocolBody<Body> body,
            ProtocolStream<Frame, Event, State> stream,
            /** Whether {@code body.from} lowers {@code Message.effort(...)} markers; null = undefined. */
            Predicate<LLMRequest> supportsEffortUpdates,
            /** Tool changes {@code body.from} can send in place of {@code Message.tools(...)} markers; null = undefined. */
            ToolUpdateEncoding toolUpdates,
            /** Whether {@code body.from} sends tool namespaces natively; null = undefined (treated as false). */
            Boolean namespaces,
            /** Tool schema sanitizer for every model on this protocol; null = undefined. */
            String sanitizer) {}

    /** TS {@code ProtocolBody<Body>}: build the provider-native body from a common request. */
    @FunctionalInterface
    public interface ProtocolBody<Body> {
        Effect<Body, AIError> from(LLMRequest request);
    }

    /** Result of one {@code step}: the next state plus the emitted stream events (TS {@code readonly [State, events]}). */
    public record Step<State>(State state, List<StreamEvent> events) {}

    /** TS {@code ProtocolStream<Frame, Event, State>}. */
    public record ProtocolStream<Frame, Event, State>(
            /** Schema for one decoded streaming event, decoded from a transport frame. */
            Schema<Event> event,
            /** Initial parser state, called once per response with the resolved request. */
            Function<LLMRequest, State> initial,
            /** Translate one event into emitted events plus the next state. */
            BiFunction<State, Event, Effect<Step<State>, AIError>> step,
            /** Optional request-completion signal for transports that do not end naturally; null = undefined. */
            Predicate<Event> terminal,
            /** Optional effectful flush emitted when the framed stream ends; null = undefined. */
            Function<State, Effect<List<StreamEvent>, AIError>> onHalt) {}

    /**
     * TS {@code make}: builds a protocol from its body and stream pieces. When {@code namespaces} is not set, the body
     * receives the flattened request ({@code Shared.flattenRequest}).
     */
    public static <Body, Frame, Event, State> Definition<Body, Frame, Event, State> make(
            Definition<Body, Frame, Event, State> input) {
        if (Boolean.TRUE.equals(input.namespaces())) return input;
        ProtocolBody<Body> inner = input.body();
        ProtocolBody<Body> flattened = request -> inner.from(flattenRequest(request));
        return new Definition<>(
                input.id(),
                flattened,
                input.stream(),
                input.supportsEffortUpdates(),
                input.toolUpdates(),
                input.namespaces(),
                input.sanitizer());
    }

    /**
     * Upstream {@code flattenRequest} (protocols/shared.ts): the request as a protocol without native namespaces sees it.
     * Tools, tool updates, past tool calls and results, and a forced choice all use flattened names. Calls to names no tool
     * declares are sanitized, so providers that reject characters such as {@code .} accept the replay.
     */
    static LLMRequest flattenRequest(LLMRequest request) {
        List<ToolEntry> all = new ArrayList<>(request.tools());
        for (Message message : request.messages()) {
            ToolChanges update = ToolUpdates.toolsUpdate(message);
            if (update != null) all.addAll(update.add());
        }
        Set<String> declared = new HashSet<>();
        for (ToolDefinition tool : ToolUpdates.flattenTools(all)) declared.add(tool.name());

        // A tool update that redefines a namespace drops the tools it leaves out, which only the namespace shows, so name
        // them as explicit removals.
        List<ToolEntry> tools = request.tools();
        List<Message> messages = new ArrayList<>();
        for (Message message : request.messages()) {
            if (message instanceof SystemMessage system && system.tools() != null) {
                ToolChanges changes = system.tools();
                List<ToolEntry> next = ToolUpdates.foldTools(tools, changes.add(), changes.remove());
                List<String> remove = ToolUpdates.withdrawnTools(tools, next);
                tools = next;
                messages.add(new SystemMessage(system.id(), system.role(), system.content(),
                        new ToolChanges(new ArrayList<>(ToolUpdates.flattenTools(changes.add())), remove)));
            } else if (message instanceof AssistantMessage assistant) {
                List<ContentPart> content = new ArrayList<>();
                for (ContentPart part : assistant.content()) {
                    if (part instanceof ToolCallPart call) content.add(flattenCall(call, declared));
                    else if (part instanceof ToolResultPart result) content.add(flattenResult(result, declared));
                    else content.add(part);
                }
                messages.add(new AssistantMessage(assistant.id(), assistant.role(), content, assistant.native_()));
            } else if (message instanceof ToolMessage tool) {
                List<ToolResultPart> content = new ArrayList<>();
                for (ToolResultPart result : tool.content()) content.add(flattenResult(result, declared));
                messages.add(new ToolMessage(tool.id(), tool.role(), content));
            } else {
                messages.add(message);
            }
        }
        return new LLMRequest(request.model(), request.native_(), request.http(), request.apiKey(),
                request.generation(), request.system(), messages,
                new ArrayList<>(ToolUpdates.flattenTools(request.tools())),
                flattenToolChoice(request.toolChoice(), all, declared), request.cache(), request.affinity(),
                request.includeRaw());
    }

    /** Upstream {@code flattenToolName}: the flat name when declared, else the name with unsupported characters replaced. */
    private static String flatName(String namespace, String name, Set<String> declared) {
        String flat = namespace == null ? name : namespace + "_" + name;
        if (declared.contains(flat)) return flat;
        String sanitized = flat.replaceAll("[^a-zA-Z0-9_-]", "_");
        return sanitized.isEmpty() ? "_" : sanitized;
    }

    private static ToolCallPart flattenCall(ToolCallPart part, Set<String> declared) {
        String name = flatName(part.namespace(), part.name(), declared);
        if (name.equals(part.name()) && part.namespace() == null) return part;
        return new ToolCallPart(part.type(), part.id(), name, null, part.input(), part.providerExecuted(), part.cache(),
                part.native_());
    }

    private static ToolResultPart flattenResult(ToolResultPart part, Set<String> declared) {
        String name = flatName(part.namespace(), part.name(), declared);
        if (name.equals(part.name()) && part.namespace() == null) return part;
        return new ToolResultPart(part.type(), part.id(), name, null, part.result(), part.providerExecuted(),
                part.cache(), part.native_());
    }

    /** Upstream {@code flattenToolChoice}: a forced choice naming a namespaced tool by its path points at the flat definition. */
    private static ToolChoice flattenToolChoice(ToolChoice choice, List<ToolEntry> tools, Set<String> declared) {
        if (!(choice instanceof ToolChoice.Forced forced) || declared.contains(forced.name())) return choice;
        String name = namespacedPaths(tools, new ArrayList<>()).get(forced.name());
        return name == null ? choice : new ToolChoice.Forced(forced.type(), name, forced.disableParallelToolUse());
    }

    /** Upstream {@code namespacedPaths}: each namespaced tool's dotted path mapped to the name {@code flattenTools} gives it. */
    private static Map<String, String> namespacedPaths(List<ToolEntry> tools, List<String> path) {
        Map<String, String> out = new LinkedHashMap<>();
        for (ToolEntry tool : tools) {
            if (tool instanceof ToolNamespace ns) {
                List<String> next = new ArrayList<>(path);
                next.add(ns.name());
                out.putAll(namespacedPaths(ns.tools(), next));
            } else if (!path.isEmpty()) {
                List<String> joined = new ArrayList<>(path);
                joined.add(tool.name());
                out.put(String.join(".", joined), String.join("_", joined));
            }
        }
        return out;
    }

    /** TS {@code jsonEvent(schema)} = {@code Schema.fromJsonString(schema)}. */
    public static <S> Schema<S> jsonEvent(Schema<S> schema) {
        return Schema.fromJsonString(schema);
    }
}
