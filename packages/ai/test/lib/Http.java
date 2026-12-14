package opencode.ai.lib;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Layer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import opencode.ai.AI;
import opencode.ai.route.Executor;

/**
 * Port of {@code ai/test/lib/http.ts}: fake HTTP for tests, plugged into the HTTP client the Java AI code really uses.
 *
 * <p>The seam is {@link effect4j.Http.Client}. The executor ({@link Executor}) sends every provider request through
 * {@code Executor.HttpClientService}, and {@code AI.layerWith} builds the {@code AI} service over the same layer, so
 * {@link #runtimeLayer} provides both, like upstream. A {@link Handler} answers in direct style and gets a
 * {@link Responder} to build its response.
 *
 * <p>Deviations from upstream: a handler returns an {@code effect4j.Http.Response} directly instead of an Effect (throwing
 * is a transport failure); a body is a {@code String}, {@code byte[]} or {@code InputStream} instead of a web
 * {@code BodyInit}; {@code settle} needs TestClock and is not ported.
 */
public final class Http {
    private Http() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Upstream {@code ResponseInit}: a status and headers. Header names are lowercased, as the executor reads them. */
    public record Init(int status, Map<String, String> headers) {
        /** Upstream default: 200 with {@code content-type: text/event-stream}. */
        public static Init sse() {
            return new Init(200, Map.of("content-type", "text/event-stream"));
        }

        /** An {@code init} with headers only (status 200). */
        public static Init headers(Map<String, String> headers) {
            return new Init(200, headers);
        }
    }

    /** Upstream {@code respond(body, init)}: builds the response for the request being answered. */
    @FunctionalInterface
    public interface Responder {
        effect4j.Http.Response respond(Object body, Init init);
    }

    /** Upstream {@code HandlerInput}. */
    public record HandlerInput(effect4j.Http.Request request, String text, Responder respond) {}

    /** Upstream {@code Handler}: answers one request. Throwing is a transport failure. */
    @FunctionalInterface
    public interface Handler {
        effect4j.Http.Response apply(HandlerInput input) throws Exception;
    }

    /** Upstream {@code Call}: a recorded request. */
    public record Call(String method, String url, Map<String, String> headers, String body) {}

    /** What {@link #observe} returns: the recorded call, and how many times this method and URL have been seen (1-based). */
    public record Observed(Call call, int nth) {}

    /** Upstream {@code SystemError}: an error carrying a Node-style {@code code}. */
    public static final class SystemError extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;

        public SystemError(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** Upstream {@code observe(calls, input)}: records the request and counts repeats of its method and URL. */
    public static Observed observe(List<Call> calls, HandlerInput input) {
        effect4j.Http.Request request = input.request();
        Call call = new Call(request.method(), request.url(), lowerHeaders(request.headers()), input.text());
        calls.add(call);
        int nth = 0;
        for (Call seen : calls) {
            if (seen.method().equals(call.method()) && seen.url().equals(call.url())) nth++;
        }
        return new Observed(call, nth);
    }

    /** Upstream {@code json(input, value, init)}: a JSON body, with {@code content-type} unless the init sets one. */
    public static effect4j.Http.Response json(HandlerInput input, Object value, Init init) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("content-type", "application/json");
        Init base = init == null ? new Init(200, Map.of()) : init;
        if (base.headers() != null) headers.putAll(lowerHeaders(base.headers()));
        return input.respond().respond(writeJson(value), new Init(base.status(), headers));
    }

    /** Upstream {@code handlerLayer(handler)}: the HttpClient layer that answers requests through {@code handler}. */
    public static Layer<Object> handlerLayer(Handler handler) {
        return cast(Layer.succeed(Executor.HttpClientService, client(handler)));
    }

    /** The {@code effect4j.Http.Client} behind {@link #handlerLayer}. */
    public static effect4j.Http.Client client(Handler handler) {
        return request -> {
            HandlerInput input = new HandlerInput(request, bodyText(request.body()),
                    (body, init) -> response(request, body, init));
            try {
                return handler.apply(input);
            } catch (effect4j.Http.TransportException e) {
                throw e;
            } catch (Exception e) {
                throw new effect4j.Http.TransportException(String.valueOf(e.getMessage()), e);
            }
        };
    }

    /**
     * Upstream {@code handlerFetch(handler)}: a fetch-shaped function, for the executor's {@code withFetch} seam
     * ({@code Executor.withFetch}). A transport failure is rethrown as an {@link IllegalStateException}.
     */
    public static Function<effect4j.Http.Request, effect4j.Http.Response> handlerFetch(Handler handler) {
        effect4j.Http.Client client = client(handler);
        return request -> {
            try {
                return client.execute(request);
            } catch (effect4j.Http.TransportException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        };
    }

    /** Upstream {@code noHttp}: a layer whose HTTP client fails every request (a defect, like {@code Effect.die}). */
    public static Layer<Object> noHttp() {
        return handlerLayer(input -> {
            throw new IllegalStateException("unexpected HTTP request");
        });
    }

    /** Upstream {@code runtimeLayer(layer)}: the request executor and the {@code AI} service, both over {@code layer}. */
    public static Layer<Object> runtimeLayer(Layer<Object> layer) {
        Layer<Object> executorLayer = cast(Executor.layer().provide(layer));
        return Layer.mergeAll(executorLayer, AI.layerWith(layer));
    }

    /** Upstream {@code fixedResponse(body, init)}: the same body for every request. */
    public static Layer<Object> fixedResponse(Object body, Init init) {
        return runtimeLayer(handlerLayer(input -> input.respond().respond(body, init)));
    }

    /** Upstream {@code fixedResponse(body)}: with the default SSE init. */
    public static Layer<Object> fixedResponse(Object body) {
        return fixedResponse(body, Init.sse());
    }

    /** Upstream {@code dynamicResponse(handler)}: a response built per request. */
    public static Layer<Object> dynamicResponse(Handler handler) {
        return runtimeLayer(handlerLayer(handler));
    }

    /**
     * Upstream {@code truncatedStream(chunks, error)}: emits the SSE chunks, then fails the body with {@code error}. A null
     * {@code errorMessage} gives upstream's default {@code connection reset}.
     */
    public static Layer<Object> truncatedStream(List<String> chunks, String errorMessage) {
        String message = errorMessage == null ? "connection reset" : errorMessage;
        return dynamicResponse(input -> input.respond().respond(new TruncatedBody(chunks, message), Init.sse()));
    }

    public static Layer<Object> truncatedStream(List<String> chunks) {
        return truncatedStream(chunks, null);
    }

    /**
     * Upstream {@code scriptedResponses(bodies, init)}: successive bodies, one per request; the last body repeats once the
     * list is used up.
     */
    public static Layer<Object> scriptedResponses(List<?> bodies, Init init) {
        if (bodies.isEmpty()) throw new IllegalArgumentException("scriptedResponses requires at least one body");
        AtomicInteger cursor = new AtomicInteger();
        return dynamicResponse(input -> {
            int index = cursor.getAndIncrement();
            return input.respond().respond(bodies.get(Math.min(index, bodies.size() - 1)), init);
        });
    }

    public static Layer<Object> scriptedResponses(List<?> bodies) {
        return scriptedResponses(bodies, Init.sse());
    }

    // ------------------------------------------------------------------ plumbing

    @SuppressWarnings("unchecked")
    private static <S> Layer<Object> cast(Layer<S> layer) {
        return (Layer<Object>) (Layer<?>) layer;
    }

    /** A response over {@code body}: a String (UTF-8), a byte[] or an InputStream. */
    static effect4j.Http.Response response(effect4j.Http.Request request, Object body, Init init) {
        Init resolved = init == null ? Init.sse() : init;
        Map<String, String> headers = lowerHeaders(resolved.headers());
        InputStream source = openBody(body);
        return new effect4j.Http.Response() {
            private byte[] buffered;

            @Override public int status() { return resolved.status(); }
            @Override public Map<String, String> headers() { return headers; }
            @Override public effect4j.Http.Request request() { return request; }

            @Override
            public String text() throws IOException {
                return new String(bytes(), StandardCharsets.UTF_8);
            }

            @Override
            public synchronized byte[] bytes() throws IOException {
                if (buffered == null) buffered = source.readAllBytes();
                return buffered;
            }

            @Override
            public InputStream stream() {
                return source;
            }
        };
    }

    private static InputStream openBody(Object body) {
        if (body == null) return new ByteArrayInputStream(new byte[0]);
        if (body instanceof String s) return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
        if (body instanceof byte[] bytes) return new ByteArrayInputStream(bytes);
        if (body instanceof InputStream stream) return stream;
        throw new IllegalArgumentException("Unsupported response body: " + body.getClass().getName());
    }

    static String bodyText(Object body) {
        if (body == null) return "";
        if (body instanceof String s) return s;
        if (body instanceof byte[] bytes) return new String(bytes, StandardCharsets.UTF_8);
        throw new IllegalArgumentException("Unsupported request body: " + body.getClass().getName());
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("value is not JSON-serializable", e);
        }
    }

    private static Map<String, String> lowerHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<>();
        if (headers != null) headers.forEach((name, value) -> out.put(name.toLowerCase(Locale.ROOT), value));
        return out;
    }

    /** An InputStream that yields its chunks, then fails with an IOException (upstream {@code controller.error}). */
    static final class TruncatedBody extends InputStream {
        private final List<byte[]> chunks = new ArrayList<>();
        private final String message;
        private int index;
        private int offset;

        TruncatedBody(List<String> chunks, String message) {
            for (String chunk : chunks) this.chunks.add(chunk.getBytes(StandardCharsets.UTF_8));
            this.message = message;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            while (index < chunks.size() && offset >= chunks.get(index).length) {
                index++;
                offset = 0;
            }
            if (index >= chunks.size()) throw new IOException(message);
            byte[] chunk = chunks.get(index);
            int n = Math.min(len, chunk.length - offset);
            System.arraycopy(chunk, offset, buffer, off, n);
            offset += n;
            return n;
        }
    }
}
