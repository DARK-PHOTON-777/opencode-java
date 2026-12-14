package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Layer;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.ProviderError;
import opencode.ai.schema.Options.ClientTls;
import opencode.ai.schema.Options;
import opencode.ai.route.ExecutorService.BodyTimeoutError;
import opencode.ai.route.ExecutorService.HttpOperation;
import opencode.ai.route.ExecutorService.Interface;

/**
 * Upstream {@code ai/src/route/executor.ts}, exported as the namespace {@code RequestExecutor}. Typed failures are
 * thrown as {@link Eff.Failed} inside direct-style bodies, and surface as {@code Exit.fail}.
 */
public final class Executor {
    private Executor() {}

    /** Re-exports of {@link ExecutorService} (the TS module re-exports them). */
    public static final Context.Service<Interface> Service = ExecutorService.Service;
    public static final Context.Reference<Http.Middleware> CurrentMiddleware = ExecutorService.CurrentMiddleware;
    public static final Context.Reference<Http.Middleware> ClientMiddleware = ExecutorService.ClientMiddleware;
    public static final Context.Reference<ClientTls> CurrentTls = ExecutorService.CurrentTls;
    public static final Context.Reference<Object> CurrentTimeout = ExecutorService.CurrentTimeout;

    /** The HttpClient in context, read by {@link #current()}. */
    public static final Context.Service<Http.Client> HttpClientService =
            Context.Service.of("@opencode/AI/HttpClient", Http.Client.class);

    /** Read-retry and header-timeout defaults (milliseconds). */
    public static final long DEFAULT_HTTP_TIMEOUT_MS = (long) Options.DEFAULT_HTTP_TIMEOUT_MS;
    public static final long DEFAULT_CHUNK_TIMEOUT_MS = (long) Options.DEFAULT_CHUNK_TIMEOUT_MS;

    private static final int MAX_BODY_CHARS = 2000;
    private static final Pattern OPENAI_LIMIT = Pattern.compile("^x-ratelimit-limit-(.+)$");
    private static final Pattern OPENAI_REMAINING = Pattern.compile("^x-ratelimit-remaining-(.+)$");
    private static final Pattern OPENAI_RESET = Pattern.compile("^x-ratelimit-reset-(.+)$");
    private static final Pattern ANTHROPIC = Pattern.compile("^anthropic-ratelimit-(.+)-(limit|remaining|reset)$");
    private static final Pattern HTML_START = Pattern.compile("^<(?:!doctype|html)", Pattern.CASE_INSENSITIVE);
    /** Status codes with no body to re-wrap. */
    private static final Set<Integer> NO_BODY = Set.of(101, 204, 205, 304);

    private static Map<String, String> normalizedHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<>();
        headers.forEach((k, v) -> out.put(k.toLowerCase(Locale.ROOT), v));
        return out;
    }

    /** Upstream {@code clampRetryAfterMs}: capped at {@code Number.MAX_SAFE_INTEGER}. */
    private static long clampRetryAfterMs(double millis) {
        return (long) Math.min(9007199254740991L, Math.max(0, Math.ceil(millis)));
    }

    /** The retry gap a response asks for (`retry-after-ms`, then `retry-after` as seconds or an HTTP date), or null. */
    static Long retryAfterMs(Map<String, String> headers) {
        String ms = headers.get("retry-after-ms");
        if (ms != null) {
            try {
                return clampRetryAfterMs(Double.parseDouble(ms));
            } catch (NumberFormatException ignored) {
                // fall through to retry-after
            }
        }
        String value = headers.get("retry-after");
        if (value == null || value.isEmpty()) return null;
        try {
            return clampRetryAfterMs(Double.parseDouble(value) * 1000);
        } catch (NumberFormatException ignored) {
            // not seconds: try an HTTP date
        }
        try {
            ZonedDateTime date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
            return clampRetryAfterMs(date.toInstant().toEpochMilli() - System.currentTimeMillis());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Rate-limit diagnostics from OpenAI-style and Anthropic-style headers, or null when there are none. */
    static HttpRateLimitDetails rateLimitDetails(Map<String, String> headers, Long retryAfter) {
        Map<String, String> limit = new LinkedHashMap<>();
        Map<String, String> remaining = new LinkedHashMap<>();
        Map<String, String> reset = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            Matcher m;
            if ((m = OPENAI_LIMIT.matcher(name)).matches()) put(limit, m.group(1), value);
            else if ((m = OPENAI_REMAINING.matcher(name)).matches()) put(remaining, m.group(1), value);
            else if ((m = OPENAI_RESET.matcher(name)).matches()) put(reset, m.group(1), value);
            else if ((m = ANTHROPIC.matcher(name)).matches()) {
                switch (m.group(2)) {
                    case "limit" -> put(limit, m.group(1), value);
                    case "remaining" -> put(remaining, m.group(1), value);
                    default -> put(reset, m.group(1), value);
                }
            }
        });
        if (retryAfter == null && limit.isEmpty() && remaining.isEmpty() && reset.isEmpty()) return null;
        return new HttpRateLimitDetails(retryAfter,
                limit.isEmpty() ? null : limit,
                remaining.isEmpty() ? null : remaining,
                reset.isEmpty() ? null : reset);
    }

    private static void put(Map<String, String> target, String key, String value) {
        if (!key.isEmpty()) target.put(key, value);
    }

    /** Scheme, host, port and path of a URL, without the query. */
    static String requestTarget(String url) {
        try {
            URI uri = URI.create(url);
            if (uri.getScheme() == null || uri.getHost() == null) return url.split("[?#]")[0];
            int port = uri.getPort();
            return uri.getScheme() + "://" + uri.getHost() + (port == -1 ? "" : ":" + port)
                    + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (IllegalArgumentException e) {
            return url.split("[?#]")[0];
        }
    }

    /** Without a recognized message, shows the raw body so the provider's explanation is never dropped. */
    static String providerMessage(Http.Request request, int status, String body) {
        String fallback = "Provider request failed with HTTP " + status;
        String text = body == null ? "" : body.trim();
        String message = ProviderError.providerErrorMessage(text);
        if (message != null && !message.isEmpty()) return message;
        // Gateway and proxy HTML error pages are markup, not an explanation.
        if (text.isEmpty() || HTML_START.matcher(text).find())
            return fallback + " (" + request.method() + " " + requestTarget(request.url()) + ")";
        return fallback + ": " + (text.length() > MAX_BODY_CHARS ? text.substring(0, MAX_BODY_CHARS) + "…" : text);
    }

    /** Input of {@link #httpFailure}. */
    public record FailureInput(String message, String url, Integer status, Object data,
            Map<String, String> responseHeaders, String responseBody, Object cause) {}

    /** Preserve HTTP diagnostics for executor and externally captured failures alike. */
    public static AIError httpFailure(FailureInput input) {
        Map<String, String> headers = normalizedHeaders(
                input.responseHeaders() == null ? Map.of() : input.responseHeaders());
        Long retryAfter = retryAfterMs(headers);
        HttpRateLimitDetails rateLimit = rateLimitDetails(headers, retryAfter);
        HttpContext http = input.status() == null || input.url() == null ? null
                : new HttpContext(input.url(), input.status(), headers);
        ProviderError.ProviderFailure failure = new ProviderError.ProviderFailure(input.message())
                .status(input.status())
                .data(input.data())
                .rawBody(input.responseBody())
                .retryAfterMs(retryAfter)
                .rateLimit(rateLimit)
                .cause(MediaProtocol.causeOf(input.cause()))
                .http(http);
        return new AIError(ProviderError.classifyProviderFailure(failure));
    }

    /** A configured millisecond limit; {@code false} (disabled) and non-numeric values read as unbounded. */
    static Long millis(Object value) {
        return value instanceof Number n ? n.longValue() : null;
    }

    /** Runs a call with a time limit (null means unbounded). On expiry the call is abandoned. */
    static <T> T withLimit(Long millis, Call<T> call, String timeoutMessage, String scope) throws Exception {
        if (millis == null) return call.run();
        // The call runs on a worker thread, so it carries the caller's context (middleware, services) with it.
        Context ctx = Eff.current();
        CompletableFuture<T> future = CompletableFuture.supplyAsync(() -> {
            try {
                return Eff.withContext(ctx, call::run);
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, LIMIT_EXECUTOR);
        try {
            return future.get(millis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception ex) throw ex;
            throw e;
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new LimitElapsed(timeoutMessage, scope);
        }
    }

    /** Workers for {@link #withLimit}; never closed, so an abandoned (stalled) call cannot block its caller. */
    private static final java.util.concurrent.ExecutorService LIMIT_EXECUTOR =
            Executors.newVirtualThreadPerTaskExecutor();

    /** A call guarded by a time limit. */
    @FunctionalInterface
    interface Call<T> {
        T run() throws Exception;
    }

    /** A limit elapsed; {@code scope} is "headers", "total" or "chunk". */
    static final class LimitElapsed extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final String scope;

        LimitElapsed(String message, String scope) {
            super(message);
            this.scope = scope;
        }
    }

    private static AIError timeoutError(String url, HttpOperation operation, String message, String timeout,
            HttpContext http) {
        return new AIError(new TransportError(message, null, http, null,
                "http", operation.wire(), "Timeout", url, null, null, null, timeout));
    }

    /** Status classification: a response with status at or above 400 becomes a typed failure. */
    static Http.Response statusError(Http.Response response) {
        if (response.status() < 400) return response;
        String body = null;
        Object cause = null;
        try {
            body = response.text();
        } catch (IOException e) {
            // Upstream keeps the failed read's root cause on the status error.
            cause = ExecutorService.rootCause(e);
        }
        throw new Eff.Failed(httpFailure(new FailureInput(
                providerMessage(response.request(), response.status(), body),
                response.request().url(),
                response.status(),
                null,
                ExecutorService.headerDetails(response.headers()),
                body,
                cause)));
    }

    /**
     * Body reader that enforces the chunk and whole-request limits, so every way of reading it fails cleanly once it
     * stalls. Each read of {@link Http.Response#stream()} is limited on its own; every read failure is wrapped in a
     * {@link ExecutorService.BodyReadFailure} so {@code rootCause} finds the native failure beneath it.
     */
    private static Http.Response withBodyTimeouts(Http.Response raw, long chunkMs, Long deadlineMs) {
        if (NO_BODY.contains(raw.status()) || (chunkMs <= 0 && deadlineMs == null)) return raw;
        return new Http.Response() {
            @Override public int status() { return raw.status(); }
            @Override public Map<String, String> headers() { return raw.headers(); }
            @Override public Http.Request request() { return raw.request(); }

            @Override public String text() throws IOException {
                return new String(bytes(), java.nio.charset.StandardCharsets.UTF_8);
            }

            @Override public byte[] bytes() throws IOException {
                try (InputStream in = stream()) {
                    return in.readAllBytes();
                }
            }

            @Override public InputStream stream() throws IOException {
                InputStream source = raw.stream();
                return new InputStream() {
                    @Override public int read() throws IOException {
                        byte[] one = new byte[1];
                        int n = read(one, 0, 1);
                        return n <= 0 ? -1 : one[0] & 0xff;
                    }

                    @Override public int read(byte[] buffer, int off, int len) throws IOException {
                        Integer n = limited(() -> source.read(buffer, off, len));
                        return n;
                    }

                    @Override public void close() throws IOException {
                        source.close();
                    }
                };
            }

            /** One read, limited by the chunk limit and the remaining whole-request budget. */
            private <T> T limited(IOCall<T> read) throws IOException {
                long budget = deadlineMs == null ? chunkMs : Math.min(chunkMs > 0 ? chunkMs : Long.MAX_VALUE,
                        Math.max(0, deadlineMs - System.currentTimeMillis()));
                try {
                    return withLimit(budget, read::run,
                            "Timed out waiting for response data", deadlineMs == null ? "chunk" : "total");
                } catch (LimitElapsed e) {
                    throw new ExecutorService.BodyReadFailure(new BodyTimeoutError(e.scope));
                } catch (Exception e) {
                    throw new ExecutorService.BodyReadFailure(e);
                }
            }
        };
    }

    @FunctionalInterface
    private interface IOCall<T> {
        T run() throws Exception;
    }

    /** The executor over {@code http}. */
    public static Interface make(Http.Client http) {
        return (request, middleware) -> Eff.fn(() -> {
            Context ctx = Eff.current();
            // Client middleware wraps scoped middleware, which wraps the call's own middleware.
            Http.Middleware composed = ExecutorService.composeMiddleware(ctx.getOption(ClientMiddleware),
                    ExecutorService.composeMiddleware(ctx.getOption(CurrentMiddleware), middleware));
            Object timeout = ctx.getOption(CurrentTimeout);
            // Upstream clears the scoped middleware and timeouts while the request runs, so a request a middleware
            // makes itself is not wrapped again and starts with default timeouts.
            Context inner = ctx.omit(CurrentMiddleware, CurrentTimeout);
            return Eff.withContext(inner, () -> executeOnce(http, request, composed, timeout));
        });
    }

    /** Sends {@code request} once: timeouts, transport, body limits and status classification. */
    private static Http.Response executeOnce(Http.Client http, Http.Request request, Http.Middleware middleware,
            Object timeoutSetting) {
        long started = System.currentTimeMillis();
        Options.TimeoutConfig timeout = Options.timeoutConfig(timeoutSetting);
        Long headers = timeout.headers() == null ? Long.valueOf(DEFAULT_HTTP_TIMEOUT_MS) : millis(timeout.headers());
        Long total = millis(timeout.total());
        // The request that was actually sent: a middleware may have rewritten it.
        java.util.concurrent.atomic.AtomicReference<Http.Request> sent =
                new java.util.concurrent.atomic.AtomicReference<>(request);
        Http.Response raw;
        try {
            raw = withLimit(headers, () -> sendThrough(http, sent, request, middleware),
                    "Timed out waiting for response headers", "headers");
        } catch (LimitElapsed e) {
            throw new Eff.Failed(timeoutError(request.url(), HttpOperation.REQUEST, e.getMessage(), e.scope, null));
        } catch (Exception e) {
            throw new Eff.Failed(ExecutorService.httpError(e, sent.get(), HttpOperation.REQUEST, null));
        }
        Long deadline = total == null ? null : started + total;
        Long chunkMs = timeout.chunk() == null ? Long.valueOf(DEFAULT_CHUNK_TIMEOUT_MS) : millis(timeout.chunk());
        long chunk = chunkMs == null ? 0 : chunkMs;
        return statusError(withBodyTimeouts(raw, chunk, deadline));
    }

    private static Http.Response sendThrough(Http.Client http, java.util.concurrent.atomic.AtomicReference<Http.Request> sent,
            Http.Request request, Http.Middleware composed) throws Exception {
        Http.Handler send = r -> {
            sent.set(r);
            return http.execute(r);
        };
        if (composed == null) return send.apply(request);
        return composed.apply(request, send);
    }

    /** The executor over the HttpClient in context. */
    public static Interface current() {
        return make(Eff.current().get(HttpClientService));
    }

    /** Layer providing the executor over an HttpClient in context. */
    public static Layer<Interface> layer() {
        return Layer.effect(Service, Effect.sync(Executor::current));
    }

    /** Context carrying the HttpClient. */
    public static Context httpContext(Http.Client http) {
        return Context.make(HttpClientService, http);
    }

    /** The default HttpClient layer: upstream's fetch-backed client, here {@link effect4j.JdkHttpClient}. */
    public static Layer<Http.Client> fetchHttp() {
        return Layer.succeed(HttpClientService, new effect4j.JdkHttpClient());
    }

    /** {@code fetchHttp} sending through a caller-supplied fetch: runtime-specific. */
    public static Layer<Http.Client> fetchHttpWith(Object fetch) {
        throw new UnsupportedOperationException("runtime: fetch");
    }

    /** Sends through {@code execute}, presenting {@code tls} on each request. */
    public static Interface withTls(Interface execute, ClientTls tls) {
        if (tls == null) return execute;
        return (request, middleware) -> execute.execute(request, middleware).provideService(CurrentTls, tls);
    }

    /** Sends through {@code execute} with {@code timeout} applied to the request and its response body. */
    public static Interface withTimeout(Interface execute, Object timeout) {
        if (timeout == null) return execute;
        return (request, middleware) -> execute.execute(request, middleware).provideService(CurrentTimeout, timeout);
    }

    /**
     * Per-call middleware that sends through {@code fetch} instead of the executor's HTTP client. Executor middleware
     * and {@code middleware} still wrap the call, and status classification still applies.
     */
    public static Http.Middleware withFetch(java.util.function.Function<Http.Request, Http.Response> fetch,
            Http.Middleware middleware) {
        if (fetch == null) return middleware;
        Http.Handler send = fetch::apply;
        return middleware == null ? (request, next) -> send.apply(request)
                : (request, next) -> middleware.apply(request, send);
    }
}
