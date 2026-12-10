package opencode.ai.route.transport;

import effect4j.Effect;
import effect4j.Http;
import effect4j.Stream;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.route.Auth;
import opencode.ai.route.Endpoint;
import opencode.ai.route.ExecutorService;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.HttpContext;
import opencode.ai.schema.Messages.LLMRequest;

/**
 * Upstream {@code ai/src/route/transport/index.ts}: the transport contract plus re-exports.
 *
 * <p>Java has no re-export, so the re-exported names live in their own files: {@link HttpTransport},
 * {@code ExecutorService.HttpHandler}/{@code HttpMiddleware}, {@link WebsocketChannel} types and
 * {@link Websocket} types ({@code WebSocketRequest}, {@code WebSocketConnection}, {@code WebSocketConnector},
 * {@code WebSocketTransport}). The TS {@code Scope.Scope} requirement on {@code execute} is carried by the effect
 * scope on the executing thread (no R type parameter in effect4j).
 */
public final class Index {
    private Index() {}

    /** TS {@code TransportRuntime}: the request executor the transport runs requests through. */
    public record TransportRuntime(ExecutorService.Interface http) {}

    /** TS {@code TransportExecuteOptions}. {@code webSocket} is null when absent. */
    public record TransportExecuteOptions(WebsocketChannel.WebSocketChannelExecutor webSocket) {}

    /** TS {@code TransportExecution<Frame>}: the frame stream plus optional HTTP context and per-frame accessors. */
    public record TransportExecution<Frame>(
            Stream<Frame, AIError> frames,
            /** Null when absent. */
            HttpContext http,
            /** Optional per-frame body text; null when absent. */
            Function<Frame, String> body,
            /** Optional per-frame raw payload; null when absent. */
            Function<Frame, Object> raw,
            /** Optional successful-consumption acknowledgement; null for HTTP. */
            Effect<Void, Object> complete) {}

    /** TS {@code TransportPrepareInput<Body>}. Optional members are null when absent. */
    public record TransportPrepareInput<Body>(
            Body body,
            LLMRequest request,
            Endpoint.Resolved<Body, LLMRequest> endpoint,
            Auth.Definition auth,
            Function<Body, String> encodeBody,
            /** TS {@code headers?: ({request}) => Record<string,string>}. */
            Function<LLMRequest, Map<String, String>> headers,
            Http.Middleware middleware,
            WebsocketChannel.WebSocketChannelExecutor webSocket) {}

    /** TS {@code interface Transport<Body, Prepared, Frame>}. */
    public interface Transport<Body, Prepared, Frame> {
        String id();

        Effect<Prepared, AIError> prepare(TransportPrepareInput<Body> input);

        /** {@code options} may be null (TS optional parameter). */
        Effect<TransportExecution<Frame>, AIError> execute(
                Prepared prepared, LLMRequest request, TransportRuntime runtime, TransportExecuteOptions options);
    }
}
