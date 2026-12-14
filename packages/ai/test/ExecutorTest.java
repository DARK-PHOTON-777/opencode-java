package opencode.ai.route;

import static opencode.ai.lib.OpenAIChunks.deltaChunk;
import static opencode.ai.lib.Sse.sseRaw;

import effect4j.Exit;
import effect4j.Layer;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import opencode.ai.AIService;
import opencode.ai.Api;
import opencode.ai.Model;
import opencode.ai.Text;
import opencode.ai.Text.LLMRequestInput;
import opencode.ai.protocols.OpenAIChat;
import opencode.ai.route.transport.Websocket;
import opencode.ai.route.transport.Websocket.WebSocketConnection;
import opencode.ai.route.transport.WebsocketChannel.ChannelCheckpoint;
import opencode.ai.route.transport.WebsocketChannel.ChannelCreate;
import opencode.ai.route.transport.WebsocketChannel.ChannelObservation;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelDriver;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExchange;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecution;
import opencode.ai.route.transport.WebsocketChannel.WebSocketChannelExecutor;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Messages.LLMRequest;
import static effect4j.test.Expect.expect;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Eff;
import effect4j.Stream;
import opencode.ai.lib.Http;
import effect4j.test.T;
import java.io.IOException;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import opencode.ai.AI;
import opencode.ai.lib.Effect;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.AIErrorReason;
import opencode.ai.schema.Errors.HttpContext;
import opencode.ai.schema.Errors.TransportError;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Port of packages/ai/test/executor.test.ts. 47 cases, titles verbatim, upstream order: 41 enabled and passing, 6 disabled
 * (the reasons are on each {@code @Disabled}).
 *
 * <p>Deviations, each intentional: upstream {@code expect(error.reason).toBeInstanceOf(Error)} is
 * {@code expect(error.reason()).toBeInstanceOf(AIErrorReason.class)} because Java reasons are records, not Error
 * subclasses; upstream {@code error.cause} (the reason) is {@link AIError#cause()}; a fetch TypeError and an abort
 * DOMException are {@code IOException} subclasses here, and the DOM event objects are the shim's
 * {@code WebSocketEvent} records.
 */
class ExecutorTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Upstream {@code request}: a POST with a query-string secret and bearer header. */
    static final String REQUEST_URL = "https://provider.test/v1/chat?api_key=secret&key=secret&debug=1";
    static final effect4j.Http.Request REQUEST = new effect4j.Http.Request("POST", REQUEST_URL,
            Map.of("authorization", "Bearer secret", "x-safe", "visible"), null);

    /** Upstream {@code secretRequest}. */
    static final String SECRET_REQUEST_URL = "https://provider.test/v1/chat?api_key=query-secret-123&debug=1";
    static final effect4j.Http.Request SECRET_REQUEST = new effect4j.Http.Request("POST", SECRET_REQUEST_URL,
            Map.of("authorization", "Bearer header-secret-456"), null);

    /** Upstream {@code sseRequest}. */
    static final effect4j.Http.Request SSE_REQUEST =
            new effect4j.Http.Request("POST", "https://provider.test/v1/messages", Map.of(), null);

    /** The typed failure of an exit (the socket tests run an effect on another thread). */
    static AIError failedWith(Exit<?, AIError> exit) {
        if (exit instanceof Exit.Failure<?, AIError> failure) return failure.error();
        throw new AssertionError("expected the effect to fail: " + exit);
    }

    /** Upstream {@code expectAIError}: an AIError whose reason is set and whose cause is that reason. */
    static AIError expectAIError(AIError error) {
        expect(error.reason()).toBeInstanceOf(AIErrorReason.class);
        expect(error.cause()).toBe(error.reason());
        return error;
    }

    /** The executor in context (upstream {@code yield* RequestExecutor.Service}). */
    static ExecutorService.Interface executor() {
        return Eff.await(Executor.Service.asEffect());
    }

    /** The typed failure of an effect (upstream {@code Effect.flip}). */
    static AIError failureOf(effect4j.Effect<?, AIError> eff) {
        Exit<?, AIError> exit = T.exit(eff, Eff.current());
        if (exit instanceof Exit.Failure<?, AIError> failure) return failure.error();
        if (exit instanceof Exit.Die<?, AIError> die) throw new AssertionError("defect", die.defect());
        throw new AssertionError("expected the effect to fail: " + exit);
    }

    /** Upstream {@code executor.execute(request).pipe(Effect.flip)}. */
    static AIError sendFailure(effect4j.Http.Request request) {
        return failureOf(executor().execute(request, null));
    }

    /** Runs {@code request} against a fixed response and returns the failure it produces. */
    static AIError failFixed(Object body, Http.Init init, effect4j.Http.Request request) {
        return Effect.testEffect(Http.fixedResponse(body, init)).effect(() -> sendFailure(request));
    }

    static AIError failFixed(Object body, Http.Init init) {
        return failFixed(body, init, REQUEST);
    }

    static String json(Map<String, Object> value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** Upstream {@code fetch}'s TypeError: a failed fetch, carrying its native cause. */
    static final class TypeError extends IOException {
        private static final long serialVersionUID = 1L;

        TypeError(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Upstream DOMException (an abort): a message and a numeric code, which is not a string code. */
    static final class DomException extends IOException {
        private static final long serialVersionUID = 1L;

        DomException(String message) {
            super(message);
        }

        public int code() {
            return 20;
        }
    }

    /** Throws {@code error} on read, like upstream {@code controller.error(error)}. */
    static InputStream failingBody(Exception error) {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                return read(new byte[1], 0, 1);
            }

            @Override
            public int read(byte[] buffer, int off, int len) throws IOException {
                throw rethrow(error);
            }
        };
    }

    /** Yields {@code chunks} in order, then fails with {@code error} (upstream {@code truncatedStream}). */
    static InputStream failingAfter(java.util.List<String> chunks, Exception error) {
        java.io.ByteArrayInputStream bytes =
                new java.io.ByteArrayInputStream(String.join("", chunks).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new InputStream() {
            @Override
            public int read() throws IOException {
                int b = bytes.read();
                if (b >= 0) return b;
                throw rethrow(error);
            }

            @Override
            public int read(byte[] buffer, int off, int len) throws IOException {
                int n = bytes.read(buffer, off, len);
                if (n >= 0) return n;
                throw rethrow(error);
            }
        };
    }

    /**
     * Upstream {@code class TestSocket extends EventTarget}: a browser-style socket the test drives. {@code dispatch}
     * is {@code dispatchEvent}; {@code sendError} is a native send exception; {@code sends} counts send attempts.
     */
    static final class FakeSocket implements Websocket.WebSocketLike {
        int readyState;
        int sends;
        RuntimeException sendError;
        /** Counts listener registrations, so a test can wait until the socket is listened to. */
        final CountDownLatch registered = new CountDownLatch(3);
        private final Map<String, List<Consumer<Websocket.WebSocketEvent>>> listeners = new HashMap<>();

        FakeSocket(int readyState) {
            this.readyState = readyState;
        }

        @Override
        public int readyState() {
            return readyState;
        }

        @Override
        public void send(String message) {
            sends++;
            if (sendError != null) throw sendError;
        }

        @Override
        public void close(int code, String reason) {}

        @Override
        public void addEventListener(String type, Consumer<Websocket.WebSocketEvent> listener, boolean once) {
            listeners.computeIfAbsent(type, key -> new CopyOnWriteArrayList<>()).add(listener);
            registered.countDown();
        }

        @Override
        public void removeEventListener(String type, Consumer<Websocket.WebSocketEvent> listener) {
            List<Consumer<Websocket.WebSocketEvent>> list = listeners.get(type);
            if (list != null) list.remove(listener);
        }

        void dispatch(Websocket.WebSocketEvent event) {
            for (Consumer<Websocket.WebSocketEvent> listener
                    : new ArrayList<>(listeners.getOrDefault(event.type(), List.of()))) {
                listener.accept(event);
            }
        }
    }

    private static RuntimeException rethrow(Exception error) throws IOException {
        if (error instanceof IOException io) throw io;
        throw (RuntimeException) error;
    }

    /** A layer whose only response is the body {@code failingAfter(chunks, error)}. */
    static Layer<Object> truncatedBody(java.util.List<String> chunks, Exception error) {
        return Http.dynamicResponse(input -> input.respond().respond(failingAfter(chunks, error), Http.Init.sse()));
    }

    /** Upstream {@code responseBody(executor, request, middleware)}: the executor's response, as a byte stream. */
    static effect4j.Stream<byte[], AIError> responseBody(ExecutorService.Interface executor, effect4j.Http.Request request,
            effect4j.Http.Middleware middleware) {
        return effect4j.Stream.unwrap(executor.execute(request, middleware).map(ExecutorService::responseStream));
    }

    /** Upstream {@code rewrap}: the same response with its body read through a new stream wrapper. */
    static effect4j.Http.Response rewrapBody(effect4j.Http.Response response) {
        return new effect4j.Http.Response() {
            @Override public int status() { return response.status(); }
            @Override public Map<String, String> headers() { return response.headers(); }
            @Override public effect4j.Http.Request request() { return response.request(); }
            @Override public String text() throws IOException { return new String(bytes(), StandardCharsets.UTF_8); }
            @Override public byte[] bytes() throws IOException { return response.bytes(); }
            @Override public InputStream stream() throws IOException { return new FilterInputStream(response.stream()) {}; }
        };
    }

    @Nested
    @DisplayName("RequestExecutor")
    class RequestExecutorSuite {
        @Test
        @DisplayName("preserves externally captured HTTP errors without inventing response context")
        void preservesExternallyCapturedHTTPErrorsWithoutInventingResponseContext() {
            Effect.effect(() -> {
                Exception cause = new Exception("upstream request failed");
                String body = "{\"error\":{\"message\":\"Rate limited\",\"trace\":\"original\"}}";
                AIError error = Executor.httpFailure(new Executor.FailureInput("Rate limited", REQUEST_URL, 429, null,
                        Map.of("Retry-After", "2", "X-Request-ID", "req_external"), body, cause));

                expect(error.getMessage()).toBe("Rate limited");
                expect(error.reason()._tag()).toBe("RateLimit");
                expect(error.reason()).toMatchObject(Map.of("retryAfterMs", 2000L));
                expect(error.reason().body()).toBe(body);
                expect(error.reason().cause()).toBe(cause);
                expect(error.reason().http()).toEqual(new HttpContext(REQUEST_URL, 429,
                        Map.of("retry-after", "2", "x-request-id", "req_external")));
                expect(Executor.httpFailure(new Executor.FailureInput("No response", REQUEST_URL, null, null, null,
                        null, null)).reason().http()).toBeNull();
                expect(Executor.httpFailure(new Executor.FailureInput("No URL", null, 500, null, null, null, null))
                        .reason().http()).toBeNull();
                AIError huge = Executor.httpFailure(new Executor.FailureInput("Huge retry-after", REQUEST_URL, 429,
                        null, Map.of("Retry-After", "1e20"), null, null));
                expect(huge.reason()._tag()).toBe("RateLimit");
                expect(huge.reason()).toMatchObject(Map.of("retryAfterMs", 9007199254740991L));
                return null;
            });
        }

        @Test
        @DisplayName("classifies AWS modeled errors from every restJson1 identity location")
        void classifiesAWSModeledErrorsFromEveryRestJson1IdentityLocation() {
            Effect.effect(() -> {
                awsCase(Map.of("code", "ThrottlingException"), null);
                awsCase(Map.of("__type", "ThrottlingException"), null);
                awsCase(Map.of("code", "com.amazonaws.bedrock#ThrottlingException:http://internal.amazon.com/coral/"),
                        null);
                awsCase(Map.of(), Map.of("X-Amzn-Errortype", "ThrottlingException:http://internal.amazon.com/coral/"));
                return null;
            });
        }

        /** One item of the upstream loop: the body (plus message) classifies as a rate limit. */
        private static void awsCase(Map<String, ?> bodyFields, Map<String, String> headers) {
            Map<String, Object> body = new LinkedHashMap<String, Object>(bodyFields);
            body.put("message", "Slow down");
            String text = json(body);
            AIError error = Executor.httpFailure(new Executor.FailureInput("Slow down", REQUEST_URL, 400, null,
                    headers, text, null));
            expect(error.reason()._tag()).toBe("RateLimit");
            expect(error.reason().body()).toBe(text);
        }

        @Test
        @DisplayName("retains the original body-read failure on an HTTP status error")
        void retainsTheOriginalBodyReadFailureOnAnHTTPStatusError() {
            IOException cause = new IOException("response body disconnected");
            AIError error = Effect.testEffect(Http.fixedResponse(failingBody(cause),
                    new Http.Init(503, Map.of("x-request-id", "req_failed_body")))).effect(() -> sendFailure(REQUEST));

            expect(error.reason()._tag()).toBe("ProviderInternal");
            expect(error.reason().cause()).toBe(cause);
            expect(error.reason().body()).toBeNull();
            expect(error.reason().http()).toMatchObject(Map.of("status", 503L,
                    "headers", Map.of("x-request-id", "req_failed_body")));
        }

        @Test
        @DisplayName("parses response body failures at the executor seam")
        void parsesResponseBodyFailuresAtTheExecutorSeam() {
            AIError error = Effect.testEffect(Http.fixedResponse(failingBody(
                    new Http.SystemError("ECONNRESET", "disconnected query-secret-123 header-secret-456")),
                    new Http.Init(200, Map.of()))).effect(() ->
                    failureOf(Stream.runDrain(responseBody(executor(), SECRET_REQUEST, null))));

            expectAIError(error);
            expect(error.getMessage()).toBe(
                    "Connection lost while reading the response: ECONNRESET: disconnected query-secret-123 header-secret-456");
            expect(error.reason().http()).toMatchObject(Map.of("status", 200L, "url", SECRET_REQUEST_URL));
            expect(((Http.SystemError) error.reason().cause()).code()).toBe("ECONNRESET");
            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("transport", "http", "operation", "read",
                    "code", "ECONNRESET", "url", SECRET_REQUEST_URL));
        }

        @Test
        @DisplayName("unwraps native transport failure causes")
        void unwrapsNativeTransportFailureCauses() {
            AIError error = Effect.testEffect(Http.fixedResponse(failingBody(
                    new TypeError("fetch failed", new Http.SystemError("ECONNRESET", "socket closed"))),
                    new Http.Init(200, Map.of()))).effect(() ->
                    failureOf(Stream.runDrain(responseBody(executor(), SECRET_REQUEST, null))));

            expectAIError(error);
            expect(error.getMessage()).toBe("Connection lost while reading the response: ECONNRESET: socket closed");
            expect(error.reason().cause()).toBeInstanceOf(TypeError.class);
            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("operation", "read", "code", "ECONNRESET"));
        }

        @Test
        @DisplayName("reports a connection lost mid-stream through middleware that re-wraps the body")
        void reportsAConnectionLostMidStreamThroughMiddlewareThatReWrapsTheBody() {
            List<byte[]> chunks = new ArrayList<>();
            // Session HTTP hooks hand plugins a web Response, so the body is re-wrapped around the original stream.
            effect4j.Http.Middleware rewrap = (input, next) -> rewrapBody(next.apply(input));
            AIError error = Effect.testEffect(truncatedBody(List.of("data: {\"type\":\"ping\"}\n\n"),
                    new TypeError("terminated", new Http.SystemError("ECONNRESET", "other side closed")))).effect(() ->
                    failureOf(Stream.runForEach(responseBody(executor(), SSE_REQUEST, rewrap),
                            chunk -> effect4j.Effect.<Boolean, AIError>sync(() -> chunks.add(chunk)))));

            expectAIError(error);
            expect(new String(chunks.get(0), StandardCharsets.UTF_8)).toBe("data: {\"type\":\"ping\"}\n\n");
            expect(error.getMessage()).toBe("Connection lost while reading the response: ECONNRESET: other side closed");
            expect(error.reason().cause()).toBeInstanceOf(TypeError.class);
            expect(error.reason().http()).toMatchObject(Map.of("status", 200L));
            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("operation", "read", "code", "ECONNRESET"));
            expect(error.isRetryable()).toBeTrue();
        }

        @Test
        @DisplayName("does not report a body read failure without a native cause as a decode error")
        void doesNotReportABodyReadFailureWithoutANativeCauseAsADecodeError() {
            AIError error = Effect.testEffect(truncatedBody(List.of("data: {\"type\":\"ping\"}\n\n"),
                    new DomException("aborted"))).effect(() ->
                    failureOf(Stream.runDrain(responseBody(executor(), SSE_REQUEST, null))));

            expectAIError(error);
            expect(error.getMessage()).toBe("Connection lost while reading the response");
            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("operation", "read"));
            expect(((TransportError) error.reason()).code()).toBeNull();
            expect(error.isRetryable()).toBeTrue();
        }

        @Test
        @DisplayName("preserves middleware error messages")
        void preservesMiddlewareErrorMessages() {
            AIError error = Effect.testEffect(Http.runtimeLayer(Http.noHttp())).effect(() ->
                    failureOf(executor().execute(REQUEST, (input, next) -> {
                        throw new Exception("plugin rejected request");
                    })));

            expectAIError(error);
            expect(error.getMessage()).toBe("plugin rejected request");
            expect(error.reason().cause()).toBeInstanceOf(Exception.class);
            expect(error.reason().http()).toBeNull();
        }

        @Test
        @DisplayName("reports the request sent by middleware")
        void reportsTheRequestSentByMiddleware() {
            String proxy = "https://proxy.test/v1/chat?api_key=proxy-secret";
            AIError error = Effect.testEffect(Http.dynamicResponse(input -> {
                throw new effect4j.Http.TransportException("proxy disconnected",
                        new Http.SystemError("ECONNRESET", "proxy disconnected proxy-secret"));
            })).effect(() -> failureOf(executor().execute(REQUEST, (input, next) ->
                    next.apply(new effect4j.Http.Request("POST", proxy,
                            Map.of("authorization", "Bearer proxy-secret"), input.body())))));

            expectAIError(error);
            expect(error.getMessage()).toBe("ECONNRESET: proxy disconnected proxy-secret");
            expect(error.reason().http()).toBeNull();
            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("url", proxy));
        }

        @Test
        @DisplayName("runs shared middleware outside per-call middleware")
        void runsSharedMiddlewareOutsidePerCallMiddleware() {
            List<String> calls = new ArrayList<>();
            Layer<Object> base = AI.layerWith(Http.handlerLayer(input -> {
                calls.add("handler");
                return input.respond().respond("ok", Http.Init.sse());
            }));
            Layer<Object> shared = AI.middleware((input, next) -> {
                calls.add("outer");
                return next.apply(input);
            }, base);
            Effect.testEffect(shared).effect(() -> {
                ExecutorService.Interface ex = Executor.current();
                Eff.await(ex.execute(REQUEST, (input, next) -> {
                    calls.add("per-call");
                    return next.apply(input);
                }));
                expect(calls).toEqual(List.of("outer", "per-call", "handler"));
                calls.clear();
                Eff.await(ex.execute(REQUEST, null));
                expect(calls).toEqual(List.of("outer", "handler"));
                return null;
            });
        }

        @Test
        @DisplayName("runs scoped middleware between shared and per-call middleware, outer scopes first")
        void runsScopedMiddlewareBetweenSharedAndPerCallMiddlewareOuterScopesFirst() {
            List<String> calls = new ArrayList<>();
            Function<String, effect4j.Http.Middleware> record = name -> (input, next) -> {
                calls.add(name);
                return next.apply(input);
            };
            Layer<Object> base = AI.layerWith(Http.handlerLayer(input -> {
                calls.add("handler");
                return input.respond().respond("ok", Http.Init.sse());
            }));
            Layer<Object> shared = AI.middleware(record.apply("shared"), base);
            Effect.testEffect(shared).effect(() -> {
                ExecutorService.Interface ex = Executor.current();
                Eff.await(AI.<effect4j.Http.Response, AIError>withMiddleware(record.apply("outer")).apply(
                        AI.<effect4j.Http.Response, AIError>withMiddleware(record.apply("inner")).apply(
                                ex.execute(REQUEST, record.apply("per-call")))));
                expect(calls).toEqual(List.of("shared", "outer", "inner", "per-call", "handler"));
                calls.clear();
                // Outside the scope, nothing scoped runs.
                Eff.await(ex.execute(REQUEST, null));
                expect(calls).toEqual(List.of("shared", "handler"));
                return null;
            });
        }

        @Test
        @Disabled("needs: ai/src/providers/openai.ts (the openai provider factory is not ported; the model is built from it)")
        @DisplayName("shows the HttpClient a request's client certificate through AI.CurrentTls")
        void showsTheHttpClientARequestSClientCertificateThroughAICurrentTls() {
            // Not translated: see the @Disabled reason.
        }

        @Test
        @DisplayName("applies scoped middleware to a stream and to requests sent through a per-request fetch")
        void appliesScopedMiddlewareToAStreamAndToRequestsSentThroughAPerRequestFetch() {
            List<String> seen = new ArrayList<>();
            effect4j.Http.Middleware scoped = (input, next) -> {
                seen.add(input.url());
                return next.apply(input);
            };
            Effect.testEffect(Http.runtimeLayer(Http.handlerLayer(input -> input.respond().respond("ok", Http.Init.sse()))))
                    .effect(() -> {
                ExecutorService.Interface ex = executor();
                effect4j.Stream<byte[], AIError> body = effect4j.Stream.unwrap(
                        AI.<effect4j.Http.Response, AIError>withMiddleware(scoped)
                                .apply(ex.execute(REQUEST, null)).map(ExecutorService::responseStream));
                String text = Eff.await(Stream.mkString(Stream.decodeText(body)));
                expect(text).toBe("ok");
                effect4j.Http.Response fetched = Eff.await(AI.<effect4j.Http.Response, AIError>withMiddleware(scoped)
                        .apply(ex.execute(SSE_REQUEST, Executor.withFetch(
                                Http.handlerFetch(input -> input.respond().respond("from fetch", Http.Init.sse())),
                                null))));
                expect(fetched.text()).toBe("from fetch");
                expect(seen).toEqual(List.of(REQUEST_URL, "https://provider.test/v1/messages"));
                return null;
            });
        }

        @Test
        @DisplayName("doesn't wrap a request that scoped middleware sends itself")
        void doesnTWrapARequestThatScopedMiddlewareSendsItself() {
            AtomicInteger wrapped = new AtomicInteger();
            effect4j.Http.Middleware scoped = (input, next) -> {
                wrapped.incrementAndGet();
                // Such as a token refresh made from inside an auth hook.
                Eff.await(executor().execute(SSE_REQUEST, null));
                return next.apply(input);
            };
            Effect.testEffect(Http.runtimeLayer(Http.handlerLayer(input -> input.respond().respond("ok", Http.Init.sse()))))
                    .effect(() -> {
                Eff.await(AI.<effect4j.Http.Response, AIError>withMiddleware(scoped)
                        .apply(executor().execute(REQUEST, null)));
                expect(wrapped.get()).toBe(1);
                return null;
            });
        }

        @Test
        @DisplayName("classifies context overflow responses")
        void classifiesContextOverflowResponses() {
            Effect.effect(() -> {
                AIError error = failFixed(
                        "{\"error\":{\"code\":\"context_length_exceeded\",\"message\":\"prompt too long\"}}",
                        new Http.Init(400, Map.of()));

                expectAIError(error);
                expect(error.reason()).toMatchObject(Map.of("classification", "context-overflow"));
                expect(error.reason()._tag()).toBe("InvalidRequest");
                return null;
            });
        }

        @Test
        @DisplayName("classifies generic HTTP 413 payload errors")
        void classifiesGenericHTTP413PayloadErrors() {
            Effect.effect(() -> {
                AIError error = failFixed("request too large", new Http.Init(413, Map.of()));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("InvalidRequest");
                expect(error.reason()).toMatchObject(Map.of("classification", "payload-too-large"));
                expect(error.reason().http().status()).toBe(413L);
                return null;
            });
        }

        @Test
        @DisplayName("classifies Anthropic request_too_large as payload too large")
        void classifiesAnthropicRequestTooLargeAsPayloadTooLarge() {
            Effect.effect(() -> {
                AIError error = failFixed(
                        "{\"error\":{\"type\":\"request_too_large\",\"message\":\"Request exceeds the maximum size\"}}",
                        new Http.Init(413, Map.of()));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("InvalidRequest");
                expect(error.reason()).toMatchObject(Map.of("classification", "payload-too-large"));
                expect(error.reason().http().status()).toBe(413L);
                return null;
            });
        }

        @Test
        @DisplayName("does not classify ordinary invalid requests as context overflow")
        void doesNotClassifyOrdinaryInvalidRequestsAsContextOverflow() {
            Effect.effect(() -> {
                AIError error = failFixed("invalid parameter", new Http.Init(400, Map.of()));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("InvalidRequest");
                expect(error.reason() instanceof opencode.ai.schema.Errors.InvalidRequestError r
                        ? r.classification() : null).toBeNull();
                expect(error.getMessage()).toBe("Provider request failed with HTTP 400: invalid parameter");
                return null;
            });
        }

        @Test
        @DisplayName("shows unrecognized provider error bodies")
        void showsUnrecognizedProviderErrorBodies() {
            Effect.effect(() -> {
                AIError error = failFixed(
                        "{\"object\":\"error\",\"message\":{\"detail\":[{\"msg\":\"Input should be less than or equal to 1.5\"}]}}",
                        new Http.Init(422, Map.of()));

                expect(error.getMessage()).toBe(
                        "Provider request failed with HTTP 422: {\"object\":\"error\",\"message\":{\"detail\":[{\"msg\":\"Input should be less than or equal to 1.5\"}]}}");
                return null;
            });
        }

        @Test
        @DisplayName("shows messages from common provider error layouts")
        void showsMessagesFromCommonProviderErrorLayouts() {
            Effect.effect(() -> {
                AIError error = failFixed("{\"detail\":\"Invalid API Key\"}", new Http.Init(401, Map.of()));

                expect(error.getMessage()).toBe("Invalid API Key");
                return null;
            });
        }

        @Test
        @DisplayName("truncates long unrecognized provider error bodies")
        void truncatesLongUnrecognizedProviderErrorBodies() {
            Effect.effect(() -> {
                AIError error = failFixed("x".repeat(5000), new Http.Init(400, Map.of()));

                expect(error.getMessage()).toBe("Provider request failed with HTTP 400: " + "x".repeat(2000) + "…");
                expect(error.reason().body()).toHaveLength(5000);
                return null;
            });
        }

        @Test
        @DisplayName("shows the request method and URL without its query for empty error bodies")
        void showsTheRequestMethodAndURLWithoutItsQueryForEmptyErrorBodies() {
            Effect.effect(() -> {
                AIError error = failFixed("", new Http.Init(404, Map.of()),
                        new effect4j.Http.Request("POST", "https://host.test/path?key=secret#fragment", Map.of(), null));

                expect(error.getMessage()).toBe("Provider request failed with HTTP 404 (POST https://host.test/path)");
                expect(error.getMessage()).not.toContain("secret");
                return null;
            });
        }

        @Test
        @DisplayName("keeps provider error bodies without the request URL")
        void keepsProviderErrorBodiesWithoutTheRequestURL() {
            Effect.effect(() -> {
                AIError error = failFixed("{\"code\":\"not_found\"}", new Http.Init(404, Map.of()));

                expect(error.getMessage()).toBe("Provider request failed with HTTP 404: {\"code\":\"not_found\"}");
                return null;
            });
        }

        @Test
        @DisplayName("does not show HTML error pages")
        void doesNotShowHTMLErrorPages() {
            Effect.effect(() -> {
                AIError error = failFixed("<!DOCTYPE html><html><body>Bad Gateway</body></html>",
                        new Http.Init(502, Map.of()));

                expect(error.getMessage()).toBe("Provider request failed with HTTP 502 (POST https://provider.test/v1/chat)");
                expect(error.reason().body()).toContain("Bad Gateway");
                return null;
            });
        }

        @Test
        @DisplayName("preserves structured provider messages from large error bodies")
        void preservesStructuredProviderMessagesFromLargeErrorBodies() {
            Effect.effect(() -> {
                String largeProviderMessage = "Upstream request failed: " + "validation failed; ".repeat(1_000);
                AIError error = failFixed(json(Map.of("model", "test-model",
                        "error", Map.of("type", "invalid_request", "message", largeProviderMessage))),
                        new Http.Init(400, Map.of()));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("InvalidRequest");
                expect(error.getMessage()).toBe(largeProviderMessage);
                expect(error.reason().body()).toContain(largeProviderMessage);
                return null;
            });
        }

        @Test
        @DisplayName("shows the body when structured provider messages are empty")
        void showsTheBodyWhenStructuredProviderMessagesAreEmpty() {
            Effect.effect(() -> {
                AIError error = failFixed("{\"error\":{\"message\":\"  \"}}", new Http.Init(400, Map.of()));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("InvalidRequest");
                expect(error.getMessage()).toBe("Provider request failed with HTTP 400: {\"error\":{\"message\":\"  \"}}");
                return null;
            });
        }

        @Test
        @DisplayName("classifies provider rate limits hidden behind HTTP 400")
        void classifiesProviderRateLimitsHiddenBehindHTTP400() {
            Effect.effect(() -> {
                for (String body : new String[] {
                        "Request rate increased too quickly",
                        "{\"type\":\"error\",\"error\":{\"type\":\"too_many_requests\"}}",
                        "{\"type\":\"error\",\"error\":{\"code\":\"rate_limit_exceeded\"}}"}) {
                    AIError error = failFixed(body, new Http.Init(400, Map.of()));
                    expectAIError(error);
                    expect(error.reason()._tag()).toBe("RateLimit");
                }
                return null;
            });
        }

        @Test
        @DisplayName("does not let server codes override a 4xx rejection")
        void doesNotLetServerCodesOverrideA4xxRejection() {
            Effect.effect(() -> {
                for (String body : new String[] {
                        "{\"code\":\"resource_exhausted\"}",
                        "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Model is unavailable.\"}}"}) {
                    AIError error = failFixed(body, new Http.Init(400, Map.of()));
                    expectAIError(error);
                    expect(error.reason()._tag()).toBe("InvalidRequest");
                }
                return null;
            });
        }

        @Test
        @DisplayName("returns complete diagnostics for rate limits")
        void returnsCompleteDiagnosticsForRateLimits() {
            Effect.effect(() -> {
                AIError error = failFixed("rate limited", new Http.Init(429, Map.of(
                        "retry-after-ms", "0", "x-request-id", "req_123", "x-api-key", "secret")));

                expectAIError(error);
                expect(error.reason()).toMatchObject(Map.of(
                        "retryAfterMs", 0L,
                        "rateLimit", Map.of("retryAfterMs", 0L),
                        "http", Map.of(
                                "url", REQUEST_URL,
                                "status", 429L,
                                "headers", Map.of(
                                        "retry-after-ms", "0",
                                        "x-request-id", "req_123",
                                        "x-api-key", "secret"))));
                expect(error.reason()._tag()).toBe("RateLimit");
                expect(error.reason().body()).toBe("rate limited");
                return null;
            });
        }

        @Test
        @Disabled("needs: effect/http Headers.CurrentRedactedNames (effect4j has no header redaction context)")
        @DisplayName("preserves configured header names in diagnostics")
        void preservesConfiguredHeaderNamesInDiagnostics() {
            // Not translated: see the @Disabled reason.
        }

        @Test
        @DisplayName("extracts OpenAI-style rate-limit diagnostics")
        void extractsOpenAIStyleRateLimitDiagnostics() {
            Effect.effect(() -> {
                AIError error = failFixed("rate limited", new Http.Init(429, Map.of(
                        "retry-after-ms", "0",
                        "x-ratelimit-limit-requests", "500",
                        "x-ratelimit-limit-tokens", "30000",
                        "x-ratelimit-remaining-requests", "499",
                        "x-ratelimit-remaining-tokens", "29900",
                        "x-ratelimit-reset-requests", "1s",
                        "x-ratelimit-reset-tokens", "10s")));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("RateLimit");
                expect(error.reason() instanceof opencode.ai.schema.Errors.RateLimitError r ? r.rateLimit() : null)
                        .toEqual(new opencode.ai.schema.Errors.HttpRateLimitDetails(0L,
                                Map.of("requests", "500", "tokens", "30000"),
                                Map.of("requests", "499", "tokens", "29900"),
                                Map.of("requests", "1s", "tokens", "10s")));
                return null;
            });
        }

        @Test
        @DisplayName("extracts Anthropic-style rate-limit diagnostics")
        void extractsAnthropicStyleRateLimitDiagnostics() {
            Effect.effect(() -> {
                AIError error = failFixed("rate limited", new Http.Init(429, Map.of(
                        "retry-after-ms", "0",
                        "anthropic-ratelimit-requests-limit", "100",
                        "anthropic-ratelimit-requests-remaining", "12",
                        "anthropic-ratelimit-requests-reset", "2026-05-06T12:00:00Z",
                        "anthropic-ratelimit-input-tokens-limit", "10000",
                        "anthropic-ratelimit-input-tokens-remaining", "9000",
                        "anthropic-ratelimit-input-tokens-reset", "2026-05-06T12:00:10Z")));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("RateLimit");
                expect(error.reason() instanceof opencode.ai.schema.Errors.RateLimitError r ? r.rateLimit() : null)
                        .toEqual(new opencode.ai.schema.Errors.HttpRateLimitDetails(0L,
                                Map.of("requests", "100", "input-tokens", "10000"),
                                Map.of("requests", "12", "input-tokens", "9000"),
                                Map.of("requests", "2026-05-06T12:00:00Z", "input-tokens", "2026-05-06T12:00:10Z")));
                return null;
            });
        }

        @Test
        @DisplayName("returns provider status failures without retrying")
        void returnsProviderStatusFailuresWithoutRetrying() {
            Effect.effect(() -> {
                AtomicInteger attempts = new AtomicInteger();
                AIError error = Effect.testEffect(Http.dynamicResponse(input -> {
                    int attempt = attempts.getAndIncrement();
                    return attempt == 0
                            ? input.respond().respond("busy", new Http.Init(503, Map.of("retry-after-ms", "0")))
                            : input.respond().respond("ok", new Http.Init(200, Map.of()));
                })).effect(() -> sendFailure(REQUEST));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("ProviderInternal");
                expect(error.reason().http().status()).toBe(503L);
                expect(attempts.get()).toBe(1);
                return null;
            });
        }

        @Test
        @DisplayName("marks 504 and 529 status responses as provider-internal")
        void marks504And529StatusResponsesAsProviderInternal() {
            Effect.effect(() -> {
                for (int status : new int[] {504, 529}) {
                    AIError error = failFixed("provider failure", new Http.Init(status, Map.of("retry-after-ms", "0")));
                    expectAIError(error);
                    expect(error.reason()._tag()).toBe("ProviderInternal");
                    expect(error.reason().http().status()).toBe((long) status);
                }
                return null;
            });
        }

        @Test
        @DisplayName("preserves large authentication error bodies")
        void preservesLargeAuthenticationErrorBodies() {
            Effect.effect(() -> {
                AtomicInteger attempts = new AtomicInteger();
                AIError error = Effect.testEffect(Http.dynamicResponse(input -> {
                    int attempt = attempts.getAndIncrement();
                    return attempt == 0
                            ? input.respond().respond("x".repeat(20_000), new Http.Init(401, Map.of()))
                            : input.respond().respond("should not retry", new Http.Init(200, Map.of()));
                })).effect(() -> sendFailure(REQUEST));

                expectAIError(error);
                expect(error.reason()._tag()).toBe("Authentication");
                expect(error.reason().body()).toHaveLength(20_000);
                expect(attempts.get()).toBe(1);
                return null;
            });
        }

        @Test
        @DisplayName("preserves response body fields")
        void preservesResponseBodyFields() {
            Effect.effect(() -> {
                String body = "{\"error\":{\"message\":\"bad\",\"key\":\"body-secret\",\"detail\":\"api_key=query-secret\"}}";
                AIError error = failFixed(body, new Http.Init(400, Map.of()));

                expectAIError(error);
                expect(error.reason().body()).toBe(body);
                return null;
            });
        }

        @Test
        @DisplayName("preserves echoed request values in response bodies")
        void preservesEchoedRequestValuesInResponseBodies() {
            Effect.effect(() -> {
                AIError error = failFixed("provider echoed query-secret-123 and authorization header-secret-456",
                        new Http.Init(400, Map.of()), SECRET_REQUEST);

                expectAIError(error);
                expect(error.reason().body()).toBe("provider echoed query-secret-123 and authorization header-secret-456");
                return null;
            });
        }

        @Test
        @DisplayName("does not re-execute after a successful response reaches stream parsing")
        void doesNotReExecuteAfterASuccessfulResponseReachesStreamParsing() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            AtomicInteger attempts = new AtomicInteger();
            Model model = opencode.ai.lib.Model.languageModel("gpt-4o-mini", "openai",
                    OpenAIChat.api.with(new Api.LanguagePatch("https://api.openai.test/v1", null, "openai", null,
                            null, null, null, null)));
            LLMRequest request = Text.request(new LLMRequestInput(model, null, null, null, null, null, null,
                    "Say hello.", null, null, null, null, null, null));
            AIError error = Effect.testEffect(Http.dynamicResponse(input -> {
                attempts.incrementAndGet();
                return input.respond().respond(sseRaw("data: " + json(deltaChunk(
                        Map.<String, Object>of("role", "assistant", "content", "Hello"))), "data: not-json"),
                        new Http.Init(200, Map.of("content-type", "text/event-stream")));
            })).effect(() -> failureOf(AIService.TAG.use(ai -> ai.generate().apply(request, null))));

            expectAIError(error);
            expect(error.reason()._tag()).toBe("InvalidProviderOutput");
            expect(error.reason().body()).toBe("not-json");
            expect(error.reason().cause()).toBeTruthy();
            expect(error.reason().http()).toMatchObject(Map.of("status", 200L,
                    "headers", Map.of("content-type", "text/event-stream")));
            expect(attempts.get()).toBe(1);
                return null;
            })));
        }
    }

    @Nested
    @DisplayName("WebSocket channel execution")
    class WebSocketChannelExecutionSuite {
        @Test
        @Disabled("needs: ai/src/route/transport/websocket.ts close event as cause (Errors.AIErrorReason.cause is a Throwable in Java; a socket CloseEvent is not one)")
        @DisplayName("preserves close reasons and native event causes without fabricated HTTP metadata")
        void preservesCloseReasonsAndNativeEventCausesWithoutFabricatedHTTPMetadata() {
            // Not translated: see the @Disabled reason.
        }

        @Test
        @DisplayName("preserves opening event errors and native send exceptions")
        void preservesOpeningEventErrorsAndNativeSendExceptions() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            RuntimeException cause = new IllegalStateException("native send failed");
            FakeSocket socket = new FakeSocket(0);
            socket.sendError = cause;
            effect4j.Effect<WebSocketConnection, AIError> open = Websocket.WebSocketTransport.fromWebSocket(socket,
                    new Websocket.WebSocketRequest("wss://provider.test/responses", Map.of()));
            CompletableFuture<Exit<WebSocketConnection, AIError>> opening =
                    CompletableFuture.supplyAsync(() -> T.exit(open, Eff.current()));
            socket.registered.await(5, TimeUnit.SECONDS);
            socket.dispatch(new Websocket.WebSocketEvent("error", null, null, null, cause, "handshake rejected"));
            AIError error = failedWith(opening.get(5, TimeUnit.SECONDS));

            expect(error.reason().cause()).toBe(cause);
            expect(error.getMessage()).toContain("handshake rejected");
            expect(error.reason().http()).toBeNull();

            socket.readyState = Websocket.OPEN;
            WebSocketConnection connection = Eff.await(open);
            AIError sent = failureOf(connection.sendText("create"));
            expect(sent.reason().cause()).toBe(cause);
            expect(sent.getMessage()).toBe(cause.getMessage());
            Eff.await(connection.close());
                return null;
            })));
        }

        @Test
        @DisplayName("preserves raw driver failures and known upgrade metadata")
        void preservesRawDriverFailuresAndKnownUpgradeMetadata() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            Exception cause = new Exception("driver validation failed");
            String frame = "{ \"error\": \"failed\", \"trace\": \"original\" }";
            HttpContext http = new HttpContext("https://provider.test/responses", 101, Map.of("upgrade", "websocket"));
            WebSocketChannelExecutor executor = Websocket.WebSocketTransport.makeDirect(input ->
                    effect4j.Effect.succeed(new WebSocketConnection() {
                        @Override public HttpContext http() { return http; }
                        @Override public effect4j.Effect<Void, AIError> sendText(String message) {
                            return effect4j.Effect.void_();
                        }
                        @Override public effect4j.Stream<Object, AIError> messages() {
                            return effect4j.Stream.make((Object) frame);
                        }
                        @Override public effect4j.Effect<Void, Object> close() {
                            return effect4j.Effect.void_();
                        }
                    }));
            WebSocketChannelDriver driver = new WebSocketChannelDriver() {
                @Override public effect4j.Effect<ChannelCreate, AIError> create(ChannelCheckpoint checkpoint) {
                    return effect4j.Effect.succeed(new ChannelCreate("create", "full"));
                }
                @Override public effect4j.Effect<ChannelObservation, AIError> observe(ChannelCreate create, String f) {
                    return effect4j.Effect.succeed(new ChannelObservation.ProviderFailure(new AIError(
                            new InvalidProviderOutputError("Driver failed", "narrowed", null, cause, null, null))));
                }
            };
            WebSocketChannelExchange exchange = new WebSocketChannelExchange(
                    new WebSocketChannelExchange.Connect("wss://provider.test/responses", Map.of(), null),
                    () -> effect4j.Stream.empty(), driver);
            WebSocketChannelExecution execution = Eff.await(executor.execute(exchange));
            AIError error = failureOf(effect4j.Stream.runDrain(execution.frames()));

            expect(error.getMessage()).toBe("Driver failed");
            expect(error.reason().body()).toBe(frame);
            expect(error.reason().cause()).toBe(cause);
            expect(error.reason().http()).toBe(http);
            expect(execution.http()).toBe(http);
                return null;
            })));
        }

        @Test
        @DisplayName("retains diagnostic fields when annotating transport delivery")
        void retainsDiagnosticFieldsWhenAnnotatingTransportDelivery() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            Exception cause = new Exception("connection closed");
            TransportError transport = new TransportError("Socket closed", "server close detail", null, cause,
                    "websocket", "read", null, null, "close", null, "retry-full", null);
            WebSocketChannelExecutor executor = Websocket.WebSocketTransport.makeDirect(input ->
                    effect4j.Effect.succeed(new WebSocketConnection() {
                        @Override public HttpContext http() { return null; }
                        @Override public effect4j.Effect<Void, AIError> sendText(String message) {
                            return effect4j.Effect.void_();
                        }
                        @Override public effect4j.Stream<Object, AIError> messages() {
                            return effect4j.Stream.fail(new AIError(transport));
                        }
                        @Override public effect4j.Effect<Void, Object> close() {
                            return effect4j.Effect.void_();
                        }
                    }));
            WebSocketChannelDriver driver = new WebSocketChannelDriver() {
                @Override public effect4j.Effect<ChannelCreate, AIError> create(ChannelCheckpoint checkpoint) {
                    return effect4j.Effect.succeed(new ChannelCreate("create", "full"));
                }
                @Override public effect4j.Effect<ChannelObservation, AIError> observe(ChannelCreate create, String f) {
                    return effect4j.Effect.succeed(new ChannelObservation.Frame(f));
                }
            };
            WebSocketChannelExecution execution = Eff.await(executor.execute(new WebSocketChannelExchange(
                    new WebSocketChannelExchange.Connect("wss://provider.test/responses", Map.of(), null),
                    () -> effect4j.Stream.empty(), driver)));
            AIError error = failureOf(effect4j.Stream.runDrain(execution.frames()));

            expect(error.getMessage()).toBe("Socket closed");
            expect(error.reason().body()).toBe("server close detail");
            expect(error.reason().cause()).toBe(cause);
            expect(error.reason()).toMatchObject(Map.of("phase", "close", "delivery", "ambiguous",
                    "recovery", "retry-full"));
            expect(error.reason().http()).toBeNull();
                return null;
            })));
        }

        @Test
        @DisplayName("runs a channel driver through the direct executor")
        void runsAChannelDriverThroughTheDirectExecutor() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            AtomicReference<String> sent = new AtomicReference<>("");
            AtomicBoolean closed = new AtomicBoolean(false);
            AtomicInteger observed = new AtomicInteger();
            WebSocketChannelExecutor webSocket = Websocket.WebSocketTransport.makeDirect(input ->
                    effect4j.Effect.succeed(new WebSocketConnection() {
                        @Override public HttpContext http() { return null; }
                        @Override public effect4j.Effect<Void, AIError> sendText(String message) {
                            return effect4j.Effect.sync(() -> {
                                sent.set(message);
                                return null;
                            });
                        }
                        @Override public effect4j.Stream<Object, AIError> messages() {
                            return effect4j.Stream.make((Object) "one", (Object) "done", (Object) "late");
                        }
                        @Override public effect4j.Effect<Void, Object> close() {
                            return effect4j.Effect.sync(() -> {
                                closed.set(true);
                                return null;
                            });
                        }
                    }));
            WebSocketChannelDriver driver = new WebSocketChannelDriver() {
                @Override public effect4j.Effect<ChannelCreate, AIError> create(ChannelCheckpoint checkpoint) {
                    return effect4j.Effect.succeed(new ChannelCreate("create", "full"));
                }
                @Override public effect4j.Effect<ChannelObservation, AIError> observe(ChannelCreate create, String f) {
                    return effect4j.Effect.sync(() -> {
                        observed.incrementAndGet();
                        return "done".equals(f)
                                ? (ChannelObservation) new ChannelObservation.Completed(f, null)
                                : new ChannelObservation.Frame(f);
                    });
                }
            };
            List<String> received = Eff.await(effect4j.Effect.scoped(
                    effect4j.Effect.<List<String>, AIError>gen(() -> {
                        WebSocketChannelExecution execution = Eff.await(webSocket.execute(
                                new WebSocketChannelExchange(new WebSocketChannelExchange.Connect(
                                        "wss://api.openai.test/v1/responses", Map.of(), null),
                                        () -> effect4j.Stream.empty(), driver)));
                        return Eff.await(effect4j.Stream.runCollect(execution.frames()));
                    })));

            expect(received).toEqual(List.of("one", "done"));
            expect(sent.get()).toBe("create");
            expect(observed.get()).toBe(2);
            expect(closed.get()).toBe(true);
                return null;
            })));
        }

        @Test
        @DisplayName("rejects a closed socket before attempting to send")
        void rejectsAClosedSocketBeforeAttemptingToSend() {
            Eff.await(effect4j.Effect.scoped(effect4j.Effect.<Object, AIError>gen(() -> {
            FakeSocket socket = new FakeSocket(Websocket.OPEN);
            WebSocketConnection connection = Eff.await(Websocket.WebSocketTransport.fromWebSocket(socket,
                    new Websocket.WebSocketRequest("wss://api.openai.test/v1/responses", Map.of())));
            socket.readyState = Websocket.CLOSED;

            AIError error = failureOf(connection.sendText("create"));

            expect(error.reason()._tag()).toBe("Transport");
            expect(error.reason()).toMatchObject(Map.of("phase", "send", "delivery", "not-sent"));
            expect(socket.sends).toBe(0);
            Eff.await(connection.close());
                return null;
            })));
        }

        @Test
        @Disabled("needs: ai/src/providers/openai.ts (the openai provider factory is not ported; the request is built from it)")
        @DisplayName("uses HTTP when no per-call WebSocket executor is provided")
        void usesHTTPWhenNoPerCallWebSocketExecutorIsProvided() {
            // Not translated: see the @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/providers/openai.ts (the openai provider factory is not ported; the request is built from it)")
        @DisplayName("commits channel execution only after complete consumption")
        void commitsChannelExecutionOnlyAfterCompleteConsumption() {
            // Not translated: see the @Disabled reason.
        }

        @Test
        @Disabled("needs: ai/src/providers/openai.ts (the openai provider factory is not ported; the request is built from it)")
        @DisplayName("does not commit interrupted channel execution")
        void doesNotCommitInterruptedChannelExecution() {
            // Not translated: see the @Disabled reason.
        }
    }
}
