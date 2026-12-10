package opencode.ai.route;

import effect4j.Effect;
import effect4j.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import opencode.ai.ToolUpdates;
import opencode.ai.ToolUpdates.ToolUpdateEncoding;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Messages.LLMRequest;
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

    /** The request with tool namespaces flattened into their function tools (upstream {@code flattenRequest}). */
    static LLMRequest flattenRequest(LLMRequest request) {
        List<ToolEntry> flat = new ArrayList<>(ToolUpdates.flattenTools(request.tools()));
        return new LLMRequest(request.model(), request.native_(), request.http(), request.apiKey(),
                request.generation(), request.system(), request.messages(), flat, request.toolChoice(),
                request.cache(), request.affinity(), request.includeRaw());
    }

    /** TS {@code jsonEvent(schema)} = {@code Schema.fromJsonString(schema)}. */
    public static <S> Schema<S> jsonEvent(Schema<S> schema) {
        return Schema.fromJsonString(schema);
    }
}
