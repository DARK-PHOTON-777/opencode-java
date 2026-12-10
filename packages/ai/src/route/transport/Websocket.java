package opencode.ai.route.transport;

import effect4j.Cause;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Queue;
import effect4j.Stream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import opencode.ai.route.transport.WebsocketChannel.ChannelCreate;
import opencode.ai.route.transport.WebsocketChannel.ChannelObservation;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecution;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecutor;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExchange;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.AIErrorReason;
import opencode.ai.schema.Errors.AnswerCutOffError;
import opencode.ai.schema.Errors.AuthenticationError;
import opencode.ai.schema.Errors.ContentPolicyError;
import opencode.ai.schema.Errors.HttpContext;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Errors.InvalidRequestError;
import opencode.ai.schema.Errors.JobIncompleteError;
import opencode.ai.schema.Errors.ProviderInternalError;
import opencode.ai.schema.Errors.QuotaExceededError;
import opencode.ai.schema.Errors.RateLimitError;
import opencode.ai.schema.Errors.TimeoutError;
import opencode.ai.schema.Errors.TransportError;
import opencode.ai.schema.Errors.UnknownProviderError;
import opencode.ai.schema.Errors.UnsupportedOperationError;

/**
 * Upstream {@code ai/src/route/transport/websocket.ts} ({@code WebSocketTransport} object plus its helpers).
 *
 * <p>The Effect {@code Socket.WebSocketConstructor} service is {@link #WEBSOCKET_CONSTRUCTOR}. The browser-style socket
 * is {@link WebSocketLike}; {@code globalThis.WebSocket} states are {@link #OPEN}, {@link #CLOSING} and {@link #CLOSED}.
 * Event listeners run on the socket's delivery thread and feed an effect4j {@link Queue}.
 *
 * <p>Gaps: {@code waitOpen} does not observe an abort signal (effect4j has no AbortSignal), so an interrupted
 * handshake is left to the socket to finish. Messages are {@code String} or {@code byte[]}.
 */
public final class Websocket {
    private Websocket() {}

    public static final int OPEN = 1;
    public static final int CLOSING = 2;
    public static final int CLOSED = 3;

    /** Maximum message size: TS {@code MAX_FRAME_BYTES}. */
    public static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;

    /** TS {@code WebSocketRequest}. */
    public record WebSocketRequest(String url, Map<String, String> headers) {}

    /** TS {@code WebSocketConnection}. {@code http} is null when absent; messages are {@code String} or {@code byte[]}. */
    public interface WebSocketConnection {
        HttpContext http();

        Effect<Void, AIError> sendText(String message);

        Stream<Object, AIError> messages();

        Effect<Void, Object> close();
    }

    /** TS {@code WebSocketConnector}. */
    public interface WebSocketConnector {
        Effect<WebSocketConnection, AIError> open(WebSocketRequest input);
    }

    // ------------------------------------------------------------------ effect/socket shim

    /** Marker for failures that carry a system code, such as {@code ECONNREFUSED}. */
    public interface SystemCode {
        String code();
    }

    /** A socket event: {@code type}, plus {@code data} (message), {@code code}/{@code reason} (close), {@code error}. */
    public record WebSocketEvent(String type, Object data, Integer code, String reason, Object error, String message) {}

    /** The browser-style WebSocket surface used by this transport (TS {@code Socket.WebSocketLike}). */
    public interface WebSocketLike {
        int readyState();

        void send(String message);

        void close(int code, String reason);

        void addEventListener(String type, Consumer<WebSocketEvent> listener, boolean once);

        void removeEventListener(String type, Consumer<WebSocketEvent> listener);
    }

    /** TS {@code Socket.WebSocketConstructor}: builds a socket for a URL and headers. */
    public interface WebSocketConstructor {
        WebSocketLike construct(String url, Map<String, String> headers);
    }

    /** The effect service that provides the socket constructor (TS {@code Socket.WebSocketConstructor} tag). */
    public static final Context.Key<WebSocketConstructor> WEBSOCKET_CONSTRUCTOR =
            new Context.Key<>("effect/socket/WebSocketConstructor", WebSocketConstructor.class);

    // ------------------------------------------------------------------ helpers

    /** TS {@code transportError}: a transport-level {@link AIError}. */
    static AIError transportError(String message, String operation, String url, String code, String phase,
            String delivery, String body, Throwable cause) {
        return new AIError(new TransportError(message, body, null, cause, "websocket", operation, code, url,
                phase, delivery, null, null));
    }

    /** TS {@code annotateTransportError}: sets phase and delivery on transport failures; others pass through. */
    static AIError annotateTransportError(AIError error, String phase, String delivery) {
        if (error.reason() instanceof TransportError t) {
            return new AIError(new TransportError(t.message(), t.body(), t.http(), t.cause(), t.transport(),
                    t.operation(), t.code(), t.url(), phase, delivery, t.recovery(), t.timeout()));
        }
        return error;
    }

    /** TS {@code {...error.reason, http: error.reason.http ?? http}}: fills in HTTP context when the reason has none. */
    static AIError withHttp(AIError error, HttpContext http) {
        if (error.reason().http() != null) return error;
        return new AIError(copyReason(error.reason(), http, null), error.partial());
    }

    /** Sets the body of a failure (TS {@code body: frame}). */
    static AIError withBody(AIError error, String body) {
        return new AIError(copyReason(error.reason(), error.reason().http(), body), error.partial());
    }

    /** Copies a reason with a new HTTP context and body; a null argument keeps the reason's own value for http, and sets body only when non-null. */
    private static AIErrorReason copyReason(AIErrorReason r, HttpContext http, String body) {
        String b = body != null ? body : r.body();
        return switch (r) {
            case InvalidRequestError x -> new InvalidRequestError(x.message(), b, http, x.cause(), x.parameter(), x.classification());
            case UnsupportedOperationError x -> new UnsupportedOperationError(x.message(), b, http, x.cause(), x.operation(), x.provider(), x.route());
            case AuthenticationError x -> new AuthenticationError(x.message(), b, http, x.cause());
            case RateLimitError x -> new RateLimitError(x.message(), b, http, x.cause(), x.retryAfterMs(), x.rateLimit());
            case QuotaExceededError x -> new QuotaExceededError(x.message(), b, http, x.cause(), x.retryAfterMs());
            case ContentPolicyError x -> new ContentPolicyError(x.message(), b, http, x.cause());
            case ProviderInternalError x -> new ProviderInternalError(x.message(), b, http, x.cause(), x.retryAfterMs());
            case TransportError x -> new TransportError(x.message(), b, http, x.cause(), x.transport(), x.operation(), x.code(), x.url(), x.phase(), x.delivery(), x.recovery(), x.timeout());
            case InvalidProviderOutputError x -> new InvalidProviderOutputError(x.message(), b, http, x.cause(), x.classification(), x.route());
            case UnknownProviderError x -> new UnknownProviderError(x.message(), b, http, x.cause());
            case TimeoutError x -> new TimeoutError(x.message(), b, http, x.cause(), x.timeoutMs());
            case AnswerCutOffError x -> new AnswerCutOffError(x.message(), b, http, x.cause(), x.stop(), x.partial(), x.raw(), x.detail(), x.maxTokens());
            case JobIncompleteError x -> new JobIncompleteError(x.message(), b, http, x.cause(), x.state(), x.jobId());
        };
    }

    /** TS {@code eventMessage}. */
    static String eventMessage(WebSocketEvent event) {
        if (event.message() != null) return event.message();
        return event.type() != null ? event.type() : "error";
    }

    /** TS {@code systemCode}: the system error code carried by the cause, when it has one. */
    static String systemCode(Object cause) {
        return cause instanceof SystemCode s ? s.code() : null;
    }

    /** TS {@code binaryMessage}: binary payloads as bytes, or null when the payload is not binary. */
    static byte[] binaryMessage(Object data) {
        if (data instanceof byte[] b) return b;
        if (data instanceof ByteBuffer buf) {
            byte[] out = new byte[buf.remaining()];
            buf.duplicate().get(out);
            return out;
        }
        return null;
    }

    /** TS {@code waitOpen}: resolves on open, fails on error or close. Blocks the (virtual) fiber thread. */
    static Effect<Void, AIError> waitOpen(WebSocketLike ws, WebSocketRequest input) {
        return ctx -> {
            if (ws.readyState() == OPEN) return Exit.succeed(null);
            if (ws.readyState() == CLOSING || ws.readyState() == CLOSED) {
                return Exit.fail(transportError("WebSocket closed before opening (state " + ws.readyState() + ")",
                        "request", input.url(), "closed", "connect", "not-sent", null, null));
            }
            CompletableFuture<Void> opened = new CompletableFuture<>();
            Consumer<WebSocketEvent>[] holder = new Consumer[3];
            Runnable cleanup = () -> {
                ws.removeEventListener("open", holder[0]);
                ws.removeEventListener("error", holder[1]);
                ws.removeEventListener("close", holder[2]);
            };
            holder[0] = event -> opened.complete(null);
            holder[1] = event -> {
                Object cause = event.error() != null ? event.error() : event;
                opened.completeExceptionally(new AIErrorBox(transportError("Failed to open WebSocket: " + eventMessage(event),
                        "request", input.url(), systemCode(cause), "connect", "not-sent", null, asThrowable(cause))));
            };
            holder[2] = event -> opened.completeExceptionally(new AIErrorBox(transportError(
                    "WebSocket closed before opening with code " + event.code(), "request", input.url(),
                    String.valueOf(event.code()), "connect", "not-sent", event.reason(), asThrowable(event))));
            ws.addEventListener("open", holder[0], true);
            ws.addEventListener("error", holder[1], true);
            ws.addEventListener("close", holder[2], true);
            try {
                opened.get();
                cleanup.run();
                return Exit.succeed(null);
            } catch (java.util.concurrent.ExecutionException e) {
                cleanup.run();
                return Exit.fail(((AIErrorBox) e.getCause()).error());
            } catch (InterruptedException e) {
                cleanup.run();
                Thread.currentThread().interrupt();
                return Exit.fail(transportError("WebSocket open interrupted", "request", input.url(), null,
                        "connect", "not-sent", null, e));
            }
        };
    }

    /** Carries an {@link AIError} through a {@link CompletableFuture}. */
    private static final class AIErrorBox extends RuntimeException {
        private final AIError error;

        AIErrorBox(AIError error) {
            super(error.getMessage(), error.getCause());
            this.error = error;
        }

        AIError error() {
            return error;
        }
    }

    private static Throwable asThrowable(Object cause) {
        return cause instanceof Throwable t ? t : null;
    }

    /** TS {@code toWebSocketUrl}: https to wss, http to ws; other protocols fail with {@code invalid-url}. */
    public static Effect<String, AIError> toWebSocketUrl(String value) {
        return Effect.tryCatch(() -> {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if ("https".equalsIgnoreCase(scheme)) return "wss" + value.substring(scheme.length());
            if ("http".equalsIgnoreCase(scheme)) return "ws" + value.substring(scheme.length());
            throw new IllegalArgumentException("Unsupported WebSocket URL protocol " + scheme + ":");
        }, error -> transportError(error instanceof IllegalArgumentException ? error.getMessage() : "Invalid WebSocket URL",
                "request", value, "invalid-url", "prepare", "not-sent", null, error));
    }

    /** TS {@code open}: constructs a socket from the {@link #WEBSOCKET_CONSTRUCTOR} service and waits for it to open. */
    public static Effect<WebSocketConnection, AIError> open(WebSocketRequest input) {
        return Effect.gen(() -> {
            WebSocketConstructor constructor = Eff.await(Effect.service(WEBSOCKET_CONSTRUCTOR));
            WebSocketLike ws;
            try {
                ws = constructor.construct(input.url(), input.headers());
            } catch (RuntimeException error) {
                throw new Eff.Failed(transportError(error.getMessage() != null ? error.getMessage()
                        : "Failed to construct WebSocket", "request", input.url(), null, "connect", "not-sent", null, error));
            }
            return Eff.await(fromWebSocket(ws, input));
        });
    }

    /** TS {@code fromWebSocket}: wraps an open socket as a {@link WebSocketConnection}; frames flow through a queue. */
    public static Effect<WebSocketConnection, AIError> fromWebSocket(WebSocketLike ws, WebSocketRequest input) {
        return Effect.gen(() -> {
            Eff.await(waitOpen(ws, input));
            // The socket pushes frames synchronously and cannot be paused, so the queue absorbs whole read buffers.
            Queue<Object, AIError> messages = Queue.unboundedUnsafe();

            Consumer<WebSocketEvent>[] onMessage = new Consumer[1];
            Consumer<WebSocketEvent> onError;
            Consumer<WebSocketEvent> onClose;

            // The TS closure over `rejectOversized` and `offer`.
            java.util.function.Predicate<Object> rejectOversized = message -> {
                long size = message instanceof String s ? s.getBytes(StandardCharsets.UTF_8).length : ((byte[]) message).length;
                if (size <= MAX_FRAME_BYTES) return false;
                String body = message instanceof String s ? s : new String((byte[]) message, StandardCharsets.UTF_8);
                Queue.failCauseUnsafe(messages, Cause.fail(transportError("WebSocket message exceeds the 16 MiB limit",
                        "read", input.url(), "message-too-large", "receive", null, body, null)));
                if (ws.readyState() == OPEN) ws.close(1009, "Message too large");
                return true;
            };
            Consumer<Object> offer = message -> {
                if (rejectOversized.test(message)) return;
                Queue.offerUnsafe(messages, message);
            };

            onMessage[0] = event -> {
                if (event.data() instanceof String s) {
                    offer.accept(s);
                    return;
                }
                byte[] binary = binaryMessage(event.data());
                if (binary != null) {
                    offer.accept(binary);
                    return;
                }
                Queue.failCauseUnsafe(messages, Cause.fail(transportError("Unsupported WebSocket message payload",
                        "read", input.url(), "message", "receive", null, null, asThrowable(event))));
            };
            onError = event -> Queue.failCauseUnsafe(messages, Cause.fail(transportError(
                    "WebSocket error: " + eventMessage(event), "read", input.url(), "message", "receive", null, null,
                    asThrowable(event.error() != null ? event.error() : event))));
            onClose = event -> Queue.failCauseUnsafe(messages, Cause.fail(transportError(
                    "WebSocket closed with code " + event.code(), "read", input.url(), String.valueOf(event.code()),
                    "close", null, event.reason(), asThrowable(event))));

            ws.addEventListener("message", onMessage[0], false);
            ws.addEventListener("error", onError, false);
            ws.addEventListener("close", onClose, false);

            return new WebSocketConnection() {
                @Override
                public HttpContext http() {
                    return null;
                }

                @Override
                public Effect<Void, AIError> sendText(String message) {
                    return Effect.sync(() -> {
                        if (ws.readyState() != OPEN) {
                            throw new Eff.Failed(transportError("WebSocket is not open (state " + ws.readyState() + ")",
                                    "write", input.url(), null, "send", "not-sent", null, null));
                        }
                        try {
                            ws.send(message);
                            return null;
                        } catch (RuntimeException error) {
                            throw new Eff.Failed(transportError(error.getMessage() != null ? error.getMessage()
                                    : "Failed to send WebSocket message", "write", input.url(), null, "send",
                                    "not-sent", null, error));
                        }
                    });
                }

                @Override
                public Stream<Object, AIError> messages() {
                    return Stream.fromQueue(messages);
                }

                @Override
                public Effect<Void, Object> close() {
                    return Effect.sync(() -> {
                        ws.removeEventListener("message", onMessage[0]);
                        ws.removeEventListener("error", onError);
                        ws.removeEventListener("close", onClose);
                        Queue.shutdownUnsafe(messages);
                        if (ws.readyState() != CLOSED && ws.readyState() != CLOSING) ws.close(1000, "");
                        return null;
                    });
                }
            };
        });
    }

    /** TS {@code messageText}: text payloads pass through; bytes are decoded as UTF-8. */
    public static String messageText(Object message) {
        return message instanceof byte[] b ? new String(b, StandardCharsets.UTF_8) : (String) message;
    }

    /** TS {@code observationFrame}: frames for frame/completed/incomplete; failures for the rest. */
    static Effect<String, AIError> observationFrame(ChannelObservation observation) {
        return switch (observation) {
            case ChannelObservation.Frame f -> Effect.succeed(f.frame());
            case ChannelObservation.Completed c -> Effect.succeed(c.frame());
            case ChannelObservation.Incomplete i -> Effect.succeed(i.frame());
            case ChannelObservation.ProviderFailure p -> Effect.fail(p.error());
            case ChannelObservation.Rejected r -> Effect.fail(r.error());
        };
    }

    /** TS {@code observationTerminal}: every observation except a plain frame ends the stream. */
    static boolean observationTerminal(ChannelObservation observation) {
        return !(observation instanceof ChannelObservation.Frame);
    }

    /** TS {@code makeDirect}: a channel executor that opens a fresh connection per exchange. */
    public static WebSocketChannelExecutor makeDirect(WebSocketConnector connector) {
        return exchange -> Effect.gen(() -> {
            WebSocketConnection connection = Eff.await(Effect.acquireRelease(
                    connector.open(new WebSocketRequest(exchange.connect().url(), exchange.connect().headers()))
                            .mapError(error -> annotateTransportError(error, "connect", "not-sent")),
                    (c, exit) -> c.close()));
            ChannelCreate create = Eff.await(exchange.driver().create(null));
            Eff.await(connection.sendText(create.message()).mapError(error -> withHttp(error, connection.http())));
            AtomicBoolean observed = new AtomicBoolean(false);
            Stream<String, AIError> frames = Stream.map(connection.messages(), message -> {
                observed.set(true);
                return messageText(message);
            });
            frames = Stream.mapError(frames, error -> annotateTransportError(error,
                    error.reason() instanceof TransportError t && "close".equals(t.phase()) ? "close" : "receive",
                    observed.get() ? "accepted" : "ambiguous"));
            Stream<ChannelObservation, AIError> observations = Stream.mapEffect(frames, frame ->
                    exchange.driver().observe(create, frame)
                            .mapError(error -> withBody(error, frame))
                            .map(observation -> switch (observation) {
                                case ChannelObservation.ProviderFailure p ->
                                        new ChannelObservation.ProviderFailure(withBody(p.error(), frame));
                                case ChannelObservation.Rejected r ->
                                        new ChannelObservation.Rejected(withBody(r.error(), frame), r.recovery());
                                default -> observation;
                            }));
            Stream<ChannelObservation, AIError> terminal = Stream.takeUntil(observations, Websocket::observationTerminal);
            Stream<String, AIError> decoded = Stream.mapEffect(terminal, Websocket::observationFrame);
            Stream<String, AIError> out = Stream.mapError(decoded, error -> withHttp(error, connection.http()));
            return new WebSocketChannelExecution(out, connection.http(), Effect.void_());
        });
    }

    /** TS {@code direct}: {@link #makeDirect} over the socket constructor from the {@link #WEBSOCKET_CONSTRUCTOR} service. */
    public static Effect<WebSocketChannelExecutor, AIError> direct() {
        return Effect.gen(() -> {
            WebSocketConstructor constructor = Eff.await(Effect.service(WEBSOCKET_CONSTRUCTOR));
            return makeDirect(new WebSocketConnector() {
                @Override
                public Effect<WebSocketConnection, AIError> open(WebSocketRequest input) {
                    return Websocket.open(input).provideService(WEBSOCKET_CONSTRUCTOR, constructor);
                }
            });
        });
    }

    /** TS {@code export const WebSocketTransport = {direct, makeDirect, open, fromWebSocket, messageText, toWebSocketUrl}}. */
    public static final class WebSocketTransport {
        private WebSocketTransport() {}

        public static Effect<WebSocketChannelExecutor, AIError> direct() {
            return Websocket.direct();
        }

        public static WebSocketChannelExecutor makeDirect(WebSocketConnector connector) {
            return Websocket.makeDirect(connector);
        }

        public static Effect<WebSocketConnection, AIError> open(WebSocketRequest input) {
            return Websocket.open(input);
        }

        public static Effect<WebSocketConnection, AIError> fromWebSocket(WebSocketLike ws, WebSocketRequest input) {
            return Websocket.fromWebSocket(ws, input);
        }

        public static String messageText(Object message) {
            return Websocket.messageText(message);
        }

        public static Effect<String, AIError> toWebSocketUrl(String value) {
            return Websocket.toWebSocketUrl(value);
        }
    }
}
