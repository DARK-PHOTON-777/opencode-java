package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Cause;
import effect4j.Context;
import effect4j.Effect;
import effect4j.Eff;
import effect4j.Stream;
import effect4j.Http;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import opencode.ai.schema.Options.ClientTls;

/**
 * Upstream {@code ai/src/route/executor-service.ts}. The service tag lives in its own leaf module so that the media
 * schema can require the executor without pulling in the full implementation.
 */
public final class ExecutorService {
    private ExecutorService() {}

    /** {@code Interface}: sends a request through the executor, with an optional middleware. */
    public interface Interface {
        Effect<Http.Response, AIError> execute(Http.Request request, Http.Middleware middleware);
    }

    /** {@code RequestExecutorService} context tag. */
    public static final Context.Service<Interface> RequestExecutorService =
            Context.Service.of("@opencode/AI/RequestExecutor", Interface.class);

    /** {@code Service} is an alias of {@link #RequestExecutorService}. */
    public static final Context.Service<Interface> Service = RequestExecutorService;

    /** Client certificate for the request being executed (`CurrentTls`). */
    public static final Context.Reference<ClientTls> CurrentTls =
            Context.Reference.of("@opencode/AI/RequestExecutor/CurrentTls", ClientTls.class, () -> null);

    /** Per-phase HTTP timeouts for requests executed while it is set (`CurrentTimeout`). */
    public static final Context.Reference<Object> CurrentTimeout =
            Context.Reference.of("@opencode/AI/RequestExecutor/CurrentTimeout", Object.class, () -> null);

    /** Middleware for every provider request made while it is set (`CurrentMiddleware`). */
    public static final Context.Reference<Http.Middleware> CurrentMiddleware =
            Context.Reference.of("@opencode/AI/RequestExecutor/CurrentMiddleware", Http.Middleware.class, () -> null);

    /** Middleware for every request made while it is set, provider requests and asset downloads (`ClientMiddleware`). */
    public static final Context.Reference<Http.Middleware> ClientMiddleware =
            Context.Reference.of("@opencode/AI/RequestExecutor/ClientMiddleware", Http.Middleware.class, () -> null);

    /** {@code outer} wraps {@code inner}: it sees the request first and the response last. */
    public static Http.Middleware composeMiddleware(Http.Middleware outer, Http.Middleware inner) {
        if (outer == null) return inner;
        if (inner == null) return outer;
        return (request, handler) -> outer.apply(request, forwarded -> inner.apply(forwarded, handler));
    }

    /**
     * Runs {@code fn} on every provider request {@code self} makes. Inside an outer {@code withMiddleware}, the outer
     * one wraps this one.
     */
    public static <A, E> UnaryOperator<Effect<A, E>> withMiddleware(Http.Middleware fn) {
        return self -> Effect.<Http.Middleware, E>sync(() -> composeMiddleware(Eff.current().get(CurrentMiddleware), fn))
                .flatMap(merged -> self.provideService(CurrentMiddleware, merged));
    }

    /** Header map copied with its names as given. */
    public static Map<String, String> headerDetails(Map<String, String> headers) {
        return new LinkedHashMap<>(headers);
    }

    /** The HttpContext diagnostics for a response. */
    public static HttpContext responseHttp(Http.Response response) {
        return new HttpContext(response.request().url(), response.status(), headerDetails(response.headers()));
    }

    /** Which phase an HTTP error happened in. */
    public enum HttpOperation {
        REQUEST("request"),
        READ("read");

        private final String wire;

        HttpOperation(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /**
     * Walks {@code cause} links to the innermost cause. HTTP hooks re-wrap response bodies, so a read failure can arrive
     * as a transport failure caused by another; the innermost cause carries the native failure.
     */
    public static Object rootCause(Object error) {
        Object current = error;
        while (true) {
            if (current instanceof Http.TransportException t && t.getCause() != null) current = t.getCause();
            else if (current instanceof BodyReadFailure b && b.getCause() != null) current = b.getCause();
            else return current;
        }
    }

    /**
     * A failure while reading a response body, as upstream's DecodeError: the executor's own wrapper around the read's
     * failure. {@link #rootCause} unwraps it, so the failure itself (a native error or a timeout) is what gets reported.
     */
    public static final class BodyReadFailure extends java.io.IOException {
        private static final long serialVersionUID = 1L;

        public BodyReadFailure(Throwable cause) {
            super(cause);
        }
    }

    /**
     * Upstream {@code nativeTransportFailure}: the message and optional string {@code code} of a native failure, with the
     * cause's code used when the failure has none. A non-string code (a DOM exception's numeric code) is not a native
     * failure. Returns null when there is none.
     */
    static NativeFailure nativeTransportFailure(Object error) {
        if (error instanceof NativeFailure n) return n;
        if (!(error instanceof Throwable t) || t.getMessage() == null) return null;
        Object own = rawCode(t);
        if (own != null && !(own instanceof String)) return null;
        if (own != null) return new NativeFailure(t.getMessage(), (String) own, t.getCause());
        if (t.getCause() instanceof Throwable c && c.getMessage() != null && rawCode(c) instanceof String inner)
            return new NativeFailure(c.getMessage(), inner, c.getCause());
        return new NativeFailure(t.getMessage(), null, t.getCause());
    }

    /** The value of a {@code code()} accessor (Node-style error codes), or null when there is none. */
    private static Object rawCode(Object error) {
        try {
            java.lang.reflect.Method m = error.getClass().getMethod("code");
            if (m.getReturnType() == void.class) return null;
            m.setAccessible(true);
            return m.invoke(error);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** One of the executor's body limits elapsed while reading the response; {@code scope} names which. */
    // Upstream extends Cause.TimeoutError; that class is final in effect4j, so the timeout test in httpError
    // checks this type explicitly.
    public static final class BodyTimeoutError extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String scope;

        public BodyTimeoutError(String scope) {
            super(scope.equals("chunk") ? "Timed out waiting for response data"
                    : "Timed out waiting for the response to complete");
            this.scope = scope;
        }

        /** "chunk" or "total". */
        public String scope() {
            return scope;
        }
    }

    /** A native transport failure: message, optional code, optional cause. */
    public record NativeFailure(String message, String code, Object cause) {}

    /**
     * Maps a transport error to a typed {@link AIError} (TransportError). Timeouts, connection loss while reading, and
     * generic transport failures each get their own message and code.
     */
    public static AIError httpError(Object error, Http.Request request, HttpOperation operation, HttpContext http) {
        Object source = rootCause(error);
        NativeFailure nativeFailure = nativeTransportFailure(source);
        String code = nativeFailure == null ? null : nativeFailure.code();
        String detail = code != null && nativeFailure.message() != null && !nativeFailure.message().contains(code)
                ? code + ": " + nativeFailure.message()
                : nativeFailure == null ? null : nativeFailure.message();
        String message = detail != null ? detail
                : error instanceof Throwable t && t.getMessage() != null ? t.getMessage() : null;
        String url = request.url();
        if (error instanceof Cause.TimeoutError || source instanceof Cause.TimeoutError
                || error instanceof BodyTimeoutError || source instanceof BodyTimeoutError) {
            String timeout = source instanceof BodyTimeoutError b ? b.scope() : null;
            return transportError(message != null ? message : "HTTP transport timed out",
                    code != null ? code : "Timeout", timeout, source, http, operation, url);
        }
        // A body read failure is upstream's DecodeError: the raw byte stream decodes nothing, so the failure is a
        // connection lost while reading (provider output parsing fails later, as InvalidProviderOutput).
        if (operation == HttpOperation.READ)
            return transportError(detail != null ? CONNECTION_LOST + ": " + detail : CONNECTION_LOST, code, null,
                    source, http, operation, url);
        if (error instanceof Http.TransportException)
            return transportError(message != null ? message : "HTTP transport failed",
                    code != null ? code : "TransportError", null, source, http, operation, url);
        return transportError(message != null ? message : "HTTP transport failed", code, null, source, http,
                operation, url);
    }

    private static final String CONNECTION_LOST = "Connection lost while reading the response";

    private static AIError transportError(String message, String code, String timeout, Object cause,
            HttpContext http, HttpOperation operation, String url) {
        return new AIError(new TransportError(message, null, http, MediaProtocol.causeOf(cause),
                "http", operation.wire(), code, url, null, null, null, timeout));
    }
    /** The body as a byte stream; read failures map to a TransportError with the response's HTTP context. */
    public static Stream<byte[], AIError> responseStream(Http.Response response) {
        return Stream.fromInputStream(
                () -> {
                    try {
                        return response.stream();
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                },
                error -> httpError(error, response.request(), HttpOperation.READ, responseHttp(response)),
                8192);
    }

    /** The whole body as bytes. */
    public static Effect<byte[], AIError> responseBytes(Http.Response response) {
        return Effect.sync(() -> {
            try {
                return response.bytes();
            } catch (IOException e) {
                throw new Eff.Failed(httpError(e, response.request(), HttpOperation.READ, responseHttp(response)));
            }
        });
    }

    /** The whole body as text. */
    public static Effect<String, AIError> responseText(Http.Response response) {
        return Effect.sync(() -> {
            try {
                return response.text();
            } catch (IOException e) {
                throw new Eff.Failed(httpError(e, response.request(), HttpOperation.READ, responseHttp(response)));
            }
        });
    }
}
