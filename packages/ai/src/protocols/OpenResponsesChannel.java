package opencode.ai.protocols;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Stream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import opencode.ai.protocols.OpenResponsesContinuation.Base;
import opencode.ai.protocols.OpenResponsesContinuation.DriverInput;
import opencode.ai.protocols.OpenResponsesContinuation.Shape;
import opencode.ai.route.Framing;
import opencode.ai.route.transport.HttpTransport;
import opencode.ai.route.transport.HttpTransport.HttpPrepared;
import opencode.ai.route.transport.HttpTransport.JsonRequestParts;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.route.transport.Index.TransportExecuteOptions;
import opencode.ai.route.transport.Index.TransportExecution;
import opencode.ai.route.transport.Index.TransportPrepareInput;
import opencode.ai.route.transport.Index.TransportRuntime;
import opencode.ai.route.transport.Websocket;
import opencode.ai.route.transport.WebsocketChannel.ChannelObservation;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelDriver;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExchange;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExchange.Connect;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecution;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.HttpContext;
import opencode.ai.schema.Messages.LLMRequest;

/*
 * Port of opencode/packages/ai/src/protocols/open-responses-channel.ts (`export const OpenResponsesChannel`).
 *
 * The transport sends one Responses request over the reusable WebSocket channel when the executor offers one and the
 * route enables it, and otherwise over HTTP SSE. The HTTP fallback is built from the same final request.
 *
 * Known gap: upstream exposes the execution's `http` as a getter, so an HTTP fallback taken during consumption is
 * reported. Java's TransportExecution takes the HTTP context as a value fixed when execute returns, so the fallback's
 * context is not visible through it.
 */
public final class OpenResponsesChannel {
    private OpenResponsesChannel() {}

    /** Upstream {@code Options}. Null fields are absent. */
    public record Options(
            String id,
            String name,
            Long rotateAfterMs,
            Predicate<String> enabled,
            Function<String, String> url,
            Function<Map<String, String>, Map<String, String>> headers,
            Shape continuation) {}

    /** The WebSocket channel of a prepared request (upstream {@code channel}). */
    public record Channel(String url, Map<String, String> headers, Long rotateAfterMs, WebSocketChannelDriver driver) {}

    /** Upstream {@code Prepared}: the HTTP request, plus the channel when the WebSocket is used. */
    public record Prepared(HttpPrepared<String> http, Channel channel) {}

    /** Upstream {@code observer}: classifies each decoded event and tracks the response ID and terminal state. */
    static Base observer(Options options) {
        ObserverState state = new ObserverState();
        return (create, frame, event) -> {
            if (!(event.get("type") instanceof String type)) {
                throw new Eff.Failed(Shared.eventError(options.id(), "Invalid " + options.name() + " WebSocket event",
                        frame, null));
            }
            if (state.terminal) {
                throw new Eff.Failed(Shared.eventError(options.id(),
                        options.name() + " emitted " + type + " after a terminal event", frame, null));
            }
            if ("error".equals(type)) {
                state.terminal = true;
                return new ChannelObservation.ProviderFailure(
                        OpenResponses.providerFailure(event, options.name() + " stream error", frame));
            }
            String eventResponseID = responseID(event);
            if ("response.failed".equals(type)) {
                state.terminal = true;
                if (state.responseID != null && eventResponseID != null && !eventResponseID.equals(state.responseID)) {
                    throw new Eff.Failed(Shared.eventError(options.id(),
                            options.name() + " response ID changed during execution", frame, null));
                }
                return new ChannelObservation.ProviderFailure(
                        OpenResponses.providerFailure(event, options.name() + " response failed", frame));
            }
            if ("response.created".equals(type)) {
                if (state.responseID != null) {
                    throw new Eff.Failed(Shared.eventError(options.id(),
                            options.name() + " emitted duplicate response.created", frame, null));
                }
                if (eventResponseID == null) {
                    throw new Eff.Failed(Shared.eventError(options.id(),
                            options.name() + " response.created is missing response.id", frame, null));
                }
                state.responseID = eventResponseID;
                return new ChannelObservation.Frame(frame);
            }
            // Keepalives and provider notifications carry no response state and may precede response.created.
            if (!type.startsWith("response.")) return new ChannelObservation.Frame(frame);
            if (state.responseID == null) {
                throw new Eff.Failed(Shared.eventError(options.id(),
                        options.name() + " emitted " + type + " before response.created", frame, null));
            }
            if (eventResponseID != null && !eventResponseID.equals(state.responseID)) {
                throw new Eff.Failed(Shared.eventError(options.id(),
                        options.name() + " response ID changed during execution", frame, null));
            }
            if ("response.completed".equals(type)) {
                state.terminal = true;
                return new ChannelObservation.Completed(frame, null);
            }
            if ("response.incomplete".equals(type)) {
                state.terminal = true;
                return new ChannelObservation.Incomplete(frame);
            }
            return new ChannelObservation.Frame(frame);
        };
    }

    /** Mutable per-response observer state (upstream closure variables {@code responseID} and {@code terminal}). */
    private static final class ObserverState {
        String responseID;
        boolean terminal;
    }

    /** The non-empty {@code response.id} of an event, or null. */
    static String responseID(Map<String, Object> event) {
        if (!(event.get("response") instanceof Map<?, ?> response)) return null;
        return response.get("id") instanceof String id && !id.isEmpty() ? id : null;
    }

    /** Upstream {@code message}: the WebSocket {@code response.create} message for a request body. */
    static Map<String, Object> message(Object body) {
        if (!(body instanceof Map<?, ?> map)) {
            throw new Eff.Failed(Shared.invalidRequest("Open Responses WebSocket body must be a JSON object"));
        }
        Map<String, Object> request = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            if (key.equals("stream") || key.equals("stream_options") || key.equals("background")) continue;
            request.put(key, entry.getValue());
        }
        request.put("type", "response.create");
        return request;
    }

    /** Headers without the named one, compared case-insensitively. */
    static Map<String, String> without(Map<String, String> headers, String name) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (!entry.getKey().equalsIgnoreCase(name)) out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    /** Upstream {@code transport}: the Responses transport with the WebSocket channel and the HTTP SSE fallback. */
    public static <Body> Transport<Body, Prepared, String> transport(Options options) {
        HttpTransport.HttpJsonTransport<Body, String> http = HttpTransport.sseJsonWith();
        return new Transport<>() {
            @Override
            public String id() {
                return http.id();
            }

            @Override
            public Effect<Prepared, AIError> prepare(TransportPrepareInput<Body> input) {
                return Eff.fn(() -> {
                    JsonRequestParts parts = Eff.await(HttpTransport.jsonRequestParts(input));
                    Map<String, String> offered = options.headers() != null
                            ? options.headers().apply(parts.headers()) : parts.headers();
                    Map<String, String> headers = without(offered, "content-length");
                    Channel channel = null;
                    if (input.webSocket() != null && (options.enabled() == null || options.enabled().test(parts.url()))) {
                        Map<String, Object> request = message(parts.jsonBody());
                        String target = options.url() != null ? options.url().apply(parts.url()) : parts.url();
                        String url = Eff.await(Websocket.WebSocketTransport.toWebSocketUrl(target));
                        channel = new Channel(url, headers, options.rotateAfterMs(),
                                OpenResponsesContinuation.driver(new DriverInput(options.id(), options.name(), request,
                                        observer(options), options.continuation())));
                    }
                    if (input.webSocket() != null && channel == null) {
                        Eff.await(Effect.<AIError>logWarning(options.name()
                                + " does not offer WebSocket for this endpoint; using HTTP (" + parts.url() + ")"));
                    }
                    String encoding = input.request().http() == null ? null : input.request().http().encoding();
                    Shared.JsonPostRequest post = Shared.jsonPost(new Shared.JsonPostInput(
                            parts.url(), parts.bodyText(), parts.headers(), encoding));
                    Http.Request request = new Http.Request(post.method(), post.url(), post.headers(), post.body());
                    return new Prepared(new HttpPrepared<>(request, Framing.sse, input.middleware()), channel);
                });
            }

            @Override
            public Effect<TransportExecution<String>, AIError> execute(
                    Prepared prepared, LLMRequest request, TransportRuntime runtime, TransportExecuteOptions options) {
                return Eff.fn(() -> {
                    if (options == null || options.webSocket() == null || prepared.channel() == null) {
                        return Eff.await(http.execute(prepared.http(), request, runtime, null));
                    }
                    Channel channel = prepared.channel();
                    HttpContext[] fallbackHttp = new HttpContext[1];
                    WebSocketChannelExchange exchange = new WebSocketChannelExchange(
                            new Connect(channel.url(), channel.headers(), channel.rotateAfterMs()),
                            () -> Stream.unwrap(http.execute(prepared.http(), request, runtime, null).map(execution -> {
                                fallbackHttp[0] = execution.http();
                                return execution.frames();
                            })),
                            channel.driver());
                    WebSocketChannelExecution execution = Eff.await(options.webSocket().execute(exchange));
                    return new TransportExecution<String>(execution.frames(),
                            fallbackHttp[0] != null ? fallbackHttp[0] : execution.http(), null, null,
                            execution.complete());
                });
            }
        };
    }
}
