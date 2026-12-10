package opencode.ai.route;

import opencode.ai.schema.Errors.*;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Schema;
import effect4j.Stream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.lang.reflect.Method;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.ai.Generation;
import opencode.ai.Model;
import opencode.ai.schema.Options;
import opencode.ai.ProviderError;
import opencode.ai.schema.Options.HttpOptions;
import opencode.ai.schema.Options.TransportOptions;
import opencode.ai.utils.Json;
import opencode.ai.utils.Sanitize;

/**
 * Upstream {@code ai/src/route/media.ts}, exported as the namespace {@code MediaRoute}. Composes a media protocol with
 * an endpoint and auth into a runnable route: option merging, surrogate sanitizing, unsupported-field rejection, URL
 * and query rendering, auth headers, JSON/multipart/binary encoding, and handing responses back to the protocol.
 *
 * <p>Upstream {@code MediaRequest} is a structural type with {@code model}, {@code http} and {@code native} fields.
 * Here it is the self-typed interface {@link MediaRequest}; request types implement it, and {@link Addressed} (the
 * upstream {@code Request & {mode}} intersection) delegates to its base request.
 */
public final class Media {
    private Media() {}

    /** {@code MediaRequest}: the minimum a media request carries for the route to build a transport request. */
    public interface MediaRequest<R extends MediaRequest<R>> {
        Model model();

        TransportOptions http();

        Map<String, Object> native_();

        /** A copy of this request with its merged transport and native options. */
        R withOverlay(TransportOptions http, Map<String, Object> nativeOptions);

        /** A copy of this request carrying {@code model} (restored after sanitizing). */
        R withModel(Model model);
    }

    /** Upstream {@code Request & { mode }}: a request addressed to a generate or stream response. */
    public record Addressed<R extends MediaRequest<R>>(R base, MediaProtocol.Mode mode)
            implements MediaRequest<Addressed<R>> {
        @Override public Model model() { return base.model(); }
        @Override public TransportOptions http() { return base.http(); }
        @Override public Map<String, Object> native_() { return base.native_(); }
        @Override public Addressed<R> withOverlay(TransportOptions http, Map<String, Object> n) {
            return new Addressed<>(base.withOverlay(http, n), mode);
        }
        @Override public Addressed<R> withModel(Model model) { return new Addressed<>(base.withModel(model), mode); }
    }

    /** What every HTTP exchange of one generation shares (upstream {@code Exchange}). */
    public record Exchange(TransportOptions http) {}

    /** {@code Execute}: the executor's send function. */
    public interface Execute extends ExecutorService.Interface {}

    /** Route composition: an endpoint, auth, and the protocol-required headers and query. */
    public record Composition<R>(
            Endpoint.Definition<MediaProtocol.Body, R> endpoint,
            Auth.Definition auth,
            Map<String, String> headers,
            Map<String, String> query) {}

    /** Inline route: one request, one response. */
    public record InlineRoute<R extends MediaRequest<R>, Response>(
            String kind, String id, String provider, String protocol,
            BiFunction<R, Execute, Effect<Response, AIError>> generate) {}

    /** Queued route: submit, then poll the job by its ID. */
    public record QueuedRoute<R extends MediaRequest<R>, Response>(
            String kind, String id, String provider, String protocol,
            BiFunction<R, Execute, Effect<Generation.Started<Response>, AIError>> start,
            Attach<Response> attach) {}

    /** Attaches to an existing job by ID without reading its status first. */
    @FunctionalInterface
    public interface Attach<Response> {
        Effect<Generation.Route<Response>, AIError> apply(Model model, String id, Execute execute);
    }

    /** Stream route: one request whose response parses into events; generate folds the same stream. */
    public record StreamRoute<R extends MediaRequest<R>, Event, Response>(
            String kind, String id, String provider, String protocol,
            BiFunction<R, Execute, Stream<Event, AIError>> stream,
            BiFunction<R, Execute, Effect<Response, AIError>> generate) {}

    /** {@code InlineInput}. */
    public record InlineInput<R extends MediaRequest<R>, Response>(
            Composition<R> composition, MediaProtocol.Inline<R, Response> protocol) {}

    /** {@code QueuedInput}. */
    public record QueuedInput<R extends MediaRequest<R>, Response, Token>(
            Composition<R> composition, MediaProtocol.Queued<R, Response, Token> protocol) {}

    /** {@code StreamInput}: {@code collect} folds the events into the response. */
    public record StreamInput<R extends MediaRequest<R>, Event, Response, Frame, State>(
            Composition<Addressed<R>> composition,
            MediaProtocol.Streamed<R, Event, Frame, State> protocol,
            Function<List<Event>, Effect<Response, AIError>> collect) {}

    // ---------------------------------------------------------------------
    // Routes
    // ---------------------------------------------------------------------

    /** Composes an inline media protocol with an endpoint and auth into a runnable route. */
    public static <R extends MediaRequest<R>, Response> InlineRoute<R, Response> inline(
            InlineInput<R, Response> input) {
        Transport<R> transport = new Transport<>(input.composition(), input.protocol().id(), input.protocol().provider());
        return new InlineRoute<>("inline", input.protocol().id(), input.protocol().provider(), input.protocol().id(),
                (request, execute) -> Eff.fn(() -> {
                    Transport.Submitted<R> submitted = Eff.await(transport.submit(request,
                            input.protocol().unsupported(), null, input.protocol().bodyFrom(), execute));
                    return Eff.await(input.protocol().decode().decode(submitted.response(), submitted.context()));
                }));
    }

    /** Status and result reads retry transient failures; {@code start} and {@code cancel} never do. */
    static final long READ_RETRY_MAX_DELAY_MS = 30_000L;
    static final int READ_RETRY_MAX_RETRIES = 8;
    private static final Random JITTER = new Random();

    /**
     * Runs a read with the status/result retry policy: exponential gaps from 1s, jittered (0.8x to 1.2x), each capped
     * at 30s, for at most 8 retries. A provider {@code retryAfterMs} on a rate-limit or internal error raises the gap,
     * still capped. Stands in for Effect's {@code Schedule}, which effect4j does not provide.
     */
    static <T> Effect<T, AIError> readRetry(Supplier<Effect<T, AIError>> read) {
        return Eff.fn(() -> {
            for (int attempt = 0; ; attempt++) {
                try {
                    return Eff.await(read.get());
                } catch (Eff.Failed failed) {
                    if (!(failed.error() instanceof AIError error) || !error.isRetryable()
                            || attempt >= READ_RETRY_MAX_RETRIES) throw failed;
                    long gap = (long) (Math.min(READ_RETRY_MAX_DELAY_MS, 1000L << attempt) * (0.8 + 0.4 * JITTER.nextDouble()));
                    Long retryAfter = retryAfterOf(error);
                    if (retryAfter != null) gap = Math.max(gap, retryAfter);
                    try {
                        Thread.sleep(Math.min(gap, READ_RETRY_MAX_DELAY_MS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw failed;
                    }
                }
            }
        });
    }

    private static Long retryAfterOf(AIError error) {
        AIErrorReason reason = error.reason();
        if (reason instanceof RateLimitError r) return r.retryAfterMs();
        if (reason instanceof ProviderInternalError p) return p.retryAfterMs();
        return null;
    }

    /** Input decoded tokens are checked against: a job's token is encoded once at the boundary. */
    public static <R extends MediaRequest<R>, Response, Token> QueuedRoute<R, Response> queued(
            QueuedInput<R, Response, Token> input) {
        MediaProtocol.Queued<R, Response, Token> protocol = input.protocol();
        Transport<R> transport = new Transport<>(input.composition(), protocol.id(), protocol.provider());
        return new QueuedRoute<>("queued", protocol.id(), protocol.provider(), protocol.id(),
                (request, execute) -> Eff.fn(() -> {
                    Transport.Submitted<R> submitted = Eff.await(transport.submit(request, protocol.unsupported(),
                            protocol.start().prepare(), protocol.start().bodyFrom(), execute));
                    MediaProtocol.Started<Token> started = Eff.await(
                            protocol.start().decode().decode(submitted.response(), submitted.context()));
                    String id = String.valueOf(Schema.encodeSync(protocol.token(), started.token()));
                    return new Generation.Started<>(id, started.status(),
                            generationRoute(transport, started.token(), request.model(), submitted.exchange(), execute,
                                    protocol));
                }),
                (model, id, execute) -> Eff.fn(() -> {
                    Token token;
                    try {
                        token = Schema.decodeUnknownSync(protocol.token(), id);
                    } catch (RuntimeException cause) {
                        throw new Eff.Failed(new AIError(new InvalidRequestError(
                                id + " is not a " + protocol.id() + " job ID", null, null, cause, null, null)));
                    }
                    return generationRoute(transport, token, model, transport.exchange(model), execute, protocol);
                }));
    }

    /** The status, result and cancel operations of one job. Only the GET exchange retries. */
    private static <R extends MediaRequest<R>, Token, Response> Generation.Route<Response> generationRoute(
            Transport<R> transport, Token token, Model model, Exchange exchange, Execute execute,
            MediaProtocol.Queued<R, Response, Token> protocol) {
        Function<String, Effect<Http.Response, AIError>> get =
                path -> readRetry(() -> transport.call("GET", path, exchange, execute));
        MediaProtocol.Cancel<Token> cancel = protocol.cancel();
        Effect<Generation.Status, AIError> status = poll(get, token, model, transport, exchange, protocol.status());
        Effect<Response, AIError> result = poll(get, token, model, transport, exchange, protocol.result());
        Effect<Void, AIError> cancelled = cancel == null ? null
                : transport.call(cancel.method(), cancel.path().apply(token), exchange, execute).asVoid();
        return new Generation.Route<Response>() {
            @Override public Effect<Generation.Status, AIError> status() { return status; }
            @Override public Effect<Response, AIError> result() { return result; }
            @Override public Effect<Void, AIError> cancel() { return cancelled; }
        };
    }

    private static <R extends MediaRequest<R>, Token, A> Effect<A, AIError> poll(
            Function<String, Effect<Http.Response, AIError>> get, Token token, Model model, Transport<R> transport,
            Exchange exchange, MediaProtocol.Poll<Token, A> operation) {
        return get.apply(operation.path().apply(token)).flatMap(response ->
                operation.decode().decode(response, new MediaProtocol.PollContext<>(token,
                        new MediaProtocol.PollModel(model.id(), model.provider()),
                        url -> transport.headers(url, exchange).map(headers -> headers == null
                                ? new MediaProtocol.Credentials(Map.of(), null)
                                : new MediaProtocol.Credentials(headers, Eff.current().get(ExecutorService.CurrentMiddleware))))));
    }

    /** Stream route: {@code generate} runs the same stream in generate mode and folds it with {@code collect}. */
    public static <R extends MediaRequest<R>, Event, Response, Frame, State> StreamRoute<R, Event, Response> stream(
            StreamInput<R, Event, Response, Frame, State> input) {
        Transport<Addressed<R>> transport = new Transport<>(input.composition(),
                input.protocol().id(), input.protocol().provider());
        return new StreamRoute<>("stream", input.protocol().id(), input.protocol().provider(), input.protocol().id(),
                (request, execute) -> events(transport, input.protocol(), request, execute, MediaProtocol.Mode.STREAM),
                (request, execute) -> Eff.fn(() -> {
                    List<Event> collected = Eff.await(events(transport, input.protocol(), request, execute,
                            MediaProtocol.Mode.GENERATE).runCollect());
                    return Eff.await(input.collect().apply(collected));
                }));
    }

    private static <R extends MediaRequest<R>, Event, Frame, State> Stream<Event, AIError> events(
            Transport<Addressed<R>> transport, MediaProtocol.Streamed<R, Event, Frame, State> protocol,
            R request, Execute execute, MediaProtocol.Mode mode) {
        return Stream.unwrap(Eff.fn(() -> {
            Transport.Submitted<Addressed<R>> submitted = Eff.await(transport.submit(
                    new Addressed<>(request, mode), protocol.unsupported(), null,
                    protocol.bodyFrom(), execute));
            Http.Response response = submitted.response();
            HttpContext http = ExecutorService.responseHttp(response);
            return Stream.suspend(() -> {
                // Parser state is local to one response, exactly like the text runtime's stream loop.
                Object[] state = {protocol.initial().get()};
                return protocol.frames().apply(ExecutorService.responseStream(response), submitted.context())
                        .mapEffect(frame -> protocol.step().apply(cast(state[0]), frame).map(step -> {
                            state[0] = step.state();
                            return step.events();
                        }))
                        .flatMap(Stream::fromIterable)
                        .concat(Stream.suspend(() -> Stream.fromIterableEffect(protocol.finish().apply(cast(state[0]),
                                new MediaProtocol.ResponseContext<>(submitted.context(), http)))))
                        .mapError(error -> withHttp(error, http));
            });
        }));
    }

    @SuppressWarnings("unchecked")
    private static <S> S cast(Object state) {
        return (S) state;
    }

    // ---------------------------------------------------------------------
    // Transport plumbing shared by every kind
    // ---------------------------------------------------------------------

    /** Transport plumbing for one route: its endpoint, auth and route-level overlays. */
    static final class Transport<R extends MediaRequest<R>> {
        /** One submitted request: its response, decode context and exchange overlay. */
        record Submitted<R>(Http.Response response, MediaProtocol.DecodeContext<R> context, Exchange exchange) {}

        private final Composition<R> composition;
        private final String protocolId;
        private final String provider;

        Transport(Composition<R> composition, String protocolId, String provider) {
            this.composition = composition;
            this.protocolId = protocolId;
            this.provider = provider;
        }

        /** Route and model overlays; {@code submit} additionally merges the request's own. */
        Exchange exchange(Model model) {
            return new Exchange(Options.mergeTransport(routeHttp(), modelTransport(model)));
        }

        private TransportOptions routeHttp() {
            return new TransportOptions(new HttpOptions(composition.headers(), null, composition.query(), null, null, null));
        }

        /**
         * POSTs the protocol body to the route endpoint. Sanitizes after merging so model-level overlays are covered;
         * the model value is restored, not sanitized.
         */
        Effect<Submitted<R>, AIError> submit(
                R request, List<String> unsupported, MediaProtocol.Prepare<R> prepare,
                MediaProtocol.BodyFrom<R> bodyFrom, Execute execute) {
            return Eff.fn(() -> {
                Eff.await(rejectUnsupported(protocolId, provider, request, unsupported));
                TransportOptions http = Options.mergeTransport(routeHttp(), modelTransport(request.model()), request.http());
                HttpOptions options = http.http();
                Map<String, String> headers = options.headers() == null ? Map.of() : options.headers();
                Object timeout = options.timeout();
                R prepared = prepare == null ? request
                        : Eff.await(prepare.apply(request, (path, body) -> Eff.fn(() -> {
                            URI url = Eff.await(baseURL(path));
                            return Eff.await(send("POST", url, headers, body, timeout, http, execute));
                        })));
                R resolved = Sanitize.sanitizeSurrogates(prepared.withOverlay(http, Options.mergeNativeOptions(
                        modelNative(request.model()), request.native_()))).withModel(request.model());
                MediaProtocol.Body body = Eff.await(bodyFrom.from(resolved));
                URI url = withQuery(withQuery(Endpoint.render(Eff.await(Endpoint.resolve(composition.endpoint())),
                        new Endpoint.Input<>(resolved, body)), bodyQuery(body)), options.query());
                Http.Response response = Eff.await(send("POST", url, headers, body, timeout, http, execute));
                return new Submitted<>(response, new MediaProtocol.DecodeContext<>(resolved, body),
                        exchange(request.model()));
            });
        }

        /** The headers a follow-up GET of {@code url} sends: only for URLs on the route's own origin. */
        Effect<Map<String, String>, AIError> headers(String url, Exchange exchange) {
            return Eff.fn(() -> {
                URI base = Eff.await(baseURL(""));
                if (!isSameOrigin(url, base)) return null;
                return Eff.await(Auth.toEffect(composition.auth()).apply(new Auth.AuthInput(
                        "GET", url, "", exchange.http().http().headers())));
            });
        }

        /** A bodiless follow-up call (status, result, cancel) with the same auth and headers as {@code submit}. */
        Effect<Http.Response, AIError> call(String method, String path, Exchange exchange, Execute execute) {
            return Eff.fn(() -> {
                // Provider-issued absolute URLs are used as-is; everything else resolves against the base.
                URI base = path.matches("^https?://.*") ? URI.create(path) : Eff.await(baseURL(path));
                URI url = withQuery(base, exchange.http().http().query());
                if (composition.endpoint().query() != null) url = withQuery(url, composition.endpoint().query());
                return Eff.await(send(method, url, exchange.http().http().headers(), null,
                        exchange.http().http().timeout(), exchange.http(), execute));
            });
        }

        /** The route's base URL, read when a request is sent so settings errors surface then. */
        Effect<URI, AIError> baseURL(String path) {
            return Endpoint.resolve(composition.endpoint()).map(resolved ->
                    URI.create(Endpoint.trimBaseUrl(resolved.baseURL() == null ? "" : resolved.baseURL()) + path));
        }

        private Effect<Http.Response, AIError> send(String method, URI url, Map<String, String> headers, Object body,
                Object timeout, TransportOptions http, Execute execute) {
            return Eff.fn(() -> {
                Encoded encoded = encode(body, headers);
                Map<String, String> authed = Eff.await(Auth.toEffect(composition.auth()).apply(new Auth.AuthInput(
                        method, url.toString(), encoded.text(), encoded.headers())));
                Http.Request outbound = new Http.Request(method, url.toString(), authed, encoded.payload());
                // A TransportOptions carries no fetch override, so the request goes through the executor's own client.
                ExecutorService.Interface sender = Executor.withTimeout(Executor.withTls(execute, http.http().tls()), timeout);
                return Eff.await(sender.execute(outbound, null));
            });
        }
    }

    /** The model's transport settings, from its deployment for its kind; null when it has none. */
    static TransportOptions modelTransport(Model model) {
        Object deployment = model.fields() == null ? null : model.fields().get(model.kind());
        return deployment instanceof Model.Deployment d && d.transport() instanceof TransportOptions t ? t : null;
    }

    /** The model's native options, from its deployment for its kind; null when it has none. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> modelNative(Model model) {
        Object deployment = model.fields() == null ? null : model.fields().get(model.kind());
        return deployment instanceof Model.Deployment d && d.nativeOptions() instanceof Map<?, ?> m
                ? (Map<String, Object>) m : null;
    }

    /** The error with {@code http} attached when it has none; the error's own context is kept otherwise. */
    static AIError withHttp(AIError error, HttpContext http) {
        AIErrorReason r = error.reason();
        if (r.http() != null || http == null) return error;
        AIErrorReason reason = switch (r) {
            case InvalidRequestError x -> new InvalidRequestError(x.message(), x.body(), http, x.cause(), x.parameter(), x.classification());
            case UnsupportedOperationError x -> new UnsupportedOperationError(x.message(), x.body(), http, x.cause(), x.operation(), x.provider(), x.route());
            case AuthenticationError x -> new AuthenticationError(x.message(), x.body(), http, x.cause());
            case RateLimitError x -> new RateLimitError(x.message(), x.body(), http, x.cause(), x.retryAfterMs(), x.rateLimit());
            case QuotaExceededError x -> new QuotaExceededError(x.message(), x.body(), http, x.cause(), x.retryAfterMs());
            case ContentPolicyError x -> new ContentPolicyError(x.message(), x.body(), http, x.cause());
            case ProviderInternalError x -> new ProviderInternalError(x.message(), x.body(), http, x.cause(), x.retryAfterMs());
            case TransportError x -> new TransportError(x.message(), x.body(), http, x.cause(), x.transport(), x.operation(), x.code(), x.url(), x.phase(), x.delivery(), x.recovery(), x.timeout());
            case InvalidProviderOutputError x -> new InvalidProviderOutputError(x.message(), x.body(), http, x.cause(), x.classification(), x.route());
            case UnknownProviderError x -> new UnknownProviderError(x.message(), x.body(), http, x.cause());
            case TimeoutError x -> new TimeoutError(x.message(), x.body(), http, x.cause(), x.timeoutMs());
            case AnswerCutOffError x -> new AnswerCutOffError(x.message(), x.body(), http, x.cause(), x.stop(), x.partial(), x.raw(), x.detail(), x.maxTokens());
            case JobIncompleteError x -> new JobIncompleteError(x.message(), x.body(), http, x.cause(), x.state(), x.jobId());
        };
        return new AIError(reason, error.partial());
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    /** Encoded body text, the headers it sends, and the payload handed to the HTTP client. */
    record Encoded(String text, Map<String, String> headers, Object payload) {}

    /** Serializes a body: JSON as text; binary and multipart are placeholders in the logged text. */
    static Encoded encode(Object body, Map<String, String> headers) {
        if (body == null) return new Encoded("", headers, null);
        if (body instanceof MediaProtocol.Body.Json json) {
            String text = String.valueOf(Json.encodeJson(json.value()));
            Map<String, String> withType = new LinkedHashMap<>(headers);
            withType.put("content-type", "application/json");
            return new Encoded(text, withType, text);
        }
        if (body instanceof MediaProtocol.Body.Binary binary)
            return new Encoded("[" + binary.contentType() + "]", headers, binary.value());
        // The HTTP client sets the multipart boundary; a caller-supplied content-type would corrupt it.
        Map<String, String> withoutType = new LinkedHashMap<>(headers);
        withoutType.remove("content-type");
        return new Encoded("[multipart/form-data]", withoutType, ((MediaProtocol.Body.Multipart) body).value());
    }

    /** The query a body carries (binary and JSON bodies may; multipart never does). */
    static Map<String, ?> bodyQuery(Object body) {
        if (body instanceof MediaProtocol.Body.Json json) return json.query();
        if (body instanceof MediaProtocol.Body.Binary binary) return binary.query();
        return null;
    }

    /** Sets query entries, replacing keys already present; array values repeat the key. */
    static URI withQuery(URI url, Map<String, ?> query) {
        if (query == null || query.isEmpty()) return url;
        Map<String, List<String>> params = new LinkedHashMap<>();
        String base = url.getRawQuery() == null ? "" : url.getRawQuery();
        for (String pair : base.split("&")) {
            if (pair.isEmpty()) continue;
            params.computeIfAbsent(pair.split("=", 2)[0], k -> new ArrayList<>()).add(pair);
        }
        for (Map.Entry<String, ?> e : query.entrySet()) {
            String key = URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8);
            params.remove(key);
            List<String> values = e.getValue() instanceof List<?> l
                    ? l.stream().map(String::valueOf).toList() : List.of(String.valueOf(e.getValue()));
            List<String> pairs = new ArrayList<>();
            for (String v : values) pairs.add(key + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8));
            params.put(key, pairs);
        }
        String joined = String.join("&", params.values().stream().flatMap(List::stream).toList());
        String raw = (url.getRawPath() == null ? "" : url.getRawPath()) + (joined.isEmpty() ? "" : "?" + joined);
        return URI.create(url.getScheme() + "://" + url.getRawAuthority() + raw);
    }

    /** Reads a request field by name, as upstream's {@code request[field]} does, via its record accessor. */
    static Object field(Object request, String name) {
        if (request instanceof Map<?, ?> m) return m.get(name);
        try {
            Method accessor = request.getClass().getMethod(name);
            return accessor.invoke(request);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** Same origin check: scheme, host and port. */
    static boolean isSameOrigin(String url, URI base) {
        try {
            URI other = URI.create(url);
            return other.getScheme() != null && other.getScheme().equals(base.getScheme())
                    && other.getHost() != null && other.getHost().equalsIgnoreCase(base.getHost())
                    && other.getPort() == base.getPort();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Common fields are never silently dropped: a present field the protocol declared unsupported fails typed. {@code
     * false} counts as present because some booleans mean something when false.
     */
    static Effect<Void, AIError> rejectUnsupported(String route, String provider, Object request,
            List<String> unsupported) {
        List<String> present = new ArrayList<>();
        for (String field : unsupported == null ? List.<String>of() : unsupported) {
            Object value = field(request, field);
            if (value instanceof List<?> l ? !l.isEmpty() : value != null) present.add(field);
        }
        if (present.isEmpty()) return Effect.succeed(null);
        return Effect.fail(new AIError(new UnsupportedOperationError(
                provider + "/" + route + " does not support " + String.join(", ", present), null, null, null,
                "media." + present.get(0), provider, route)));
    }
}
