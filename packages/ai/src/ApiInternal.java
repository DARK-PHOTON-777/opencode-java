package opencode.ai;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Schema;
import effect4j.Stream;
import java.util.List;
import opencode.ai.Api.StreamFunction;
import opencode.ai.route.Protocol;
import opencode.ai.route.Protocol.ProtocolBody;
import opencode.ai.route.Protocol.ProtocolStream;
import opencode.ai.route.Protocol.Step;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.route.transport.Index.TransportExecuteOptions;
import opencode.ai.route.transport.Index.TransportExecution;
import opencode.ai.route.transport.Index.TransportPrepareInput;
import opencode.ai.route.transport.Index.TransportRuntime;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Messages.LLMRequest;

/**
 * Upstream {@code api-internal.ts}.
 *
 * <p>The TS module keeps the API record behind a package-private symbol. The Java port keeps it as the
 * {@link Api.View#record()} component; {@link #internal(Object)} is the only reader. Views and records are both accepted,
 * matching the TS overloads.
 */
public final class ApiInternal {
    private ApiInternal() {}

    /** The record behind a model's API, or the record itself for an API used as built (upstream {@code internal}). */
    public static Api.Any internal(Object api) {
        if (api instanceof Api.View view) return view.record();
        if (api instanceof Api.Any record) return record;
        throw new IllegalStateException("The API was not built by Api.http or Api.make");
    }

    /**
     * Runs a settings effect now against the environment as it is: the default provider keeps the environment it first
     * read, so a fresh one is used. Throws the effect's error (upstream {@code readNow}).
     */
    public static <A, E> A readNow(Effect<A, E> effect) {
        return Eff.await(effect);
    }

    /** The base URL resolved now: a fixed string, or an effect read against the environment. */
    static String resolveNow(Object resolved) {
        if (resolved instanceof Effect<?, ?> effect) return String.valueOf(readNow(effect));
        return (String) resolved;
    }

    /** A custom stream's event, wrapped so the text runtime decodes it as itself (upstream {@code Emitted}). */
    public record Emitted(Object event) {}

    private static final Schema<Object> EMITTED = Schema.declare(value -> value instanceof Emitted, "Emitted");

    /** Upstream {@code customProtocol}: a custom API's request passes through whole (namespaces, sanitizer "none"). */
    static Protocol.Definition<Object, Object, Object, Object> customProtocol(String name) {
        ProtocolBody<Object> body = request -> Effect.succeed(request);
        ProtocolStream<Object, Object, Object> stream = new ProtocolStream<>(
                EMITTED,
                request -> null,
                (state, frame) -> Effect.succeed(new Protocol.Step<>(state, List.of((StreamEvent) ((Emitted) frame).event()))),
                null,
                null);
        return new Protocol.Definition<>(name, body, stream, null, null, true, "none");
    }

    /**
     * Upstream {@code customTransport}: the stream function's events, wrapped as {@link Emitted}. The stream's HTTP
     * {@code execute} needs the route executor, which the executor batch has not wired yet, so it dies when called.
     */
    static Transport<Object, Object, Emitted> customTransport(String name, Object streamFunction) {
        StreamFunction stream = (StreamFunction) streamFunction;
        return new Transport<>() {
            @Override
            public String id() {
                return name;
            }

            @Override
            public Effect<Object, AIError> prepare(TransportPrepareInput<Object> input) {
                return Effect.succeed(input.middleware());
            }

            @Override
            public Effect<TransportExecution<Emitted>, AIError> execute(
                    Object prepared, LLMRequest request, TransportRuntime runtime, TransportExecuteOptions options) {
                Api.CustomStreamOptions streamOptions = new Api.CustomStreamOptions(
                        sent -> Effect.die(new UnsupportedOperationException(
                                "runtime: custom API execute needs the route executor")),
                        prepared);
                Stream<Emitted, AIError> frames = Stream.map(
                        stream.apply(request, request.model(), streamOptions), Emitted::new);
                return Effect.succeed(new TransportExecution<>(frames, null, null, null, null));
            }
        };
    }
}
