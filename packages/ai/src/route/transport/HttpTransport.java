package opencode.ai.route.transport;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Http;
import effect4j.Stream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import opencode.ai.protocols.Shared;
import opencode.ai.route.Auth;
import opencode.ai.route.Endpoint;
import opencode.ai.route.Executor;
import opencode.ai.route.ExecutorService;
import opencode.ai.route.Framing;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.route.transport.Index.TransportExecuteOptions;
import opencode.ai.route.transport.Index.TransportExecution;
import opencode.ai.route.transport.Index.TransportPrepareInput;
import opencode.ai.route.transport.Index.TransportRuntime;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options.ClientTls;

/**
 * Upstream {@code ai/src/route/transport/http.ts} ({@code export * as HttpTransport}).
 *
 * <p>JSON-over-HTTP transport: renders the endpoint, overlays {@code http.body}, applies auth and headers, posts the
 * body, and frames the response with the framing definition. Headers are {@code Map<String, String>}; the request is
 * an {@link effect4j.Http.Request}. The TS {@code HttpJsonTransport} interface is {@link HttpJsonTransport}.
 */
public final class HttpTransport {
    private HttpTransport() {}

    /** TS {@code HttpPrepared<Frame>}. {@code middleware} is null when absent. */
    public record HttpPrepared<Frame>(Http.Request request, Framing.Definition<Frame> framing,
            Http.Middleware middleware) {}

    /** TS {@code HttpJsonInput<_Body, Frame>}. */
    public record HttpJsonInput<Body, Frame>(Framing.Definition<Frame> framing) {}

    /** TS {@code HttpJsonPatch<Body, Frame>} ({@code Partial<HttpJsonInput>}); null fields are absent. */
    public record HttpJsonPatch<Body, Frame>(Framing.Definition<Frame> framing) {}

    /** TS {@code HttpJsonTransport<Body, Frame>}. */
    public interface HttpJsonTransport<Body, Frame> extends Transport<Body, HttpPrepared<Frame>, Frame> {
        HttpJsonTransport<Body, Frame> with(HttpJsonPatch<Body, Frame> patch);
    }

    // TS {@code type JsonRequestInput<Body> = TransportPrepareInput<Body>} is the Index.TransportPrepareInput record.

    /** Result of {@link #jsonRequestParts}: TS {@code {url, jsonBody, bodyText, headers}}. */
    public record JsonRequestParts(String url, Object jsonBody, String bodyText, Map<String, String> headers) {}

    private record BodyWithOverlay(Object jsonBody, String bodyText) {}

    /** TS {@code bodyWithOverlay}: merges {@code http.body} into a JSON object body; fails for non-object bodies. */
    private static <Body> Effect<BodyWithOverlay, AIError> bodyWithOverlay(
            Body body, LLMRequest request, java.util.function.Function<Body, String> encodeBody) {
        return Effect.gen(() -> {
            if (request.http() == null || request.http().body() == null) {
                return new BodyWithOverlay(body, encodeBody.apply(body));
            }
            // Protocols lower to Jackson object nodes as well as maps; both are JSON records upstream.
            Map<String, Object> record = null;
            if (body instanceof Map<?, ?>) {
                @SuppressWarnings("unchecked")
                Map<String, Object> asMap = (Map<String, Object>) body;
                record = asMap;
            } else if (body instanceof com.fasterxml.jackson.databind.node.ObjectNode node) {
                record = new com.fasterxml.jackson.databind.ObjectMapper().convertValue(node,
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            }
            if (record != null) {
                Map<String, Object> overlaid = Options.mergeJsonRecords(record, request.http().body());
                if (overlaid == null) overlaid = Map.of();
                return new BodyWithOverlay(overlaid, Shared.encodeJson(overlaid));
            }
            throw new Eff.Failed(Shared.invalidRequest("http.body can only overlay JSON object request bodies"));
        });
    }

    /** TS {@code jsonRequestParts}: endpoint URL, overlaid body, and the authenticated headers. */
    public static <Body> Effect<JsonRequestParts, AIError> jsonRequestParts(TransportPrepareInput<Body> input) {
        return Effect.gen(() -> {
            URI endpoint = Endpoint.render(input.endpoint(), new Endpoint.Input<>(input.request(), input.body()));
            if (input.request().http() != null && input.request().http().query() != null) {
                endpoint = withSearchParams(endpoint, input.request().http().query());
            }
            String url = endpoint.toString();
            BodyWithOverlay body = Eff.await(bodyWithOverlay(input.body(), input.request(), input.encodeBody()));
            Map<String, String> headers = new LinkedHashMap<>();
            if (input.headers() != null) headers.putAll(input.headers().apply(input.request()));
            if (input.request().http() != null && input.request().http().headers() != null) {
                headers.putAll(input.request().http().headers());
            }
            Map<String, String> authed = Eff.await(Auth.toEffect(input.auth()).apply(
                    new Auth.AuthInput("POST", url, body.bodyText(), headers)));
            return new JsonRequestParts(url, body.jsonBody(), body.bodyText(), authed);
        });
    }

    /** TS {@code httpJson(input)}: a JSON POST transport that frames the response with {@code input.framing}. */
    public static <Body, Frame> HttpJsonTransport<Body, Frame> httpJson(HttpJsonInput<Body, Frame> input) {
        return new HttpJsonTransport<>() {
            @Override
            public String id() {
                return "http-json";
            }

            @Override
            public HttpJsonTransport<Body, Frame> with(HttpJsonPatch<Body, Frame> patch) {
                return httpJson(new HttpJsonInput<>(patch.framing() != null ? patch.framing() : input.framing()));
            }

            @Override
            public Effect<HttpPrepared<Frame>, AIError> prepare(TransportPrepareInput<Body> prepareInput) {
                return Effect.gen(() -> {
                    JsonRequestParts parts = Eff.await(jsonRequestParts(prepareInput));
                    Shared.JsonPostRequest post = Shared.jsonPost(new Shared.JsonPostInput(parts.url(), parts.bodyText(),
                            parts.headers(), prepareInput.request().http() == null ? null
                                    : prepareInput.request().http().encoding()));
                    Http.Request request = new Http.Request(post.method(), post.url(), post.headers(), post.body());
                    return new HttpPrepared<>(request, input.framing(), prepareInput.middleware());
                });
            }

            @Override
            public Effect<TransportExecution<Frame>, AIError> execute(HttpPrepared<Frame> prepared, LLMRequest request,
                    TransportRuntime runtime, TransportExecuteOptions options) {
                return Effect.gen(() -> {
                    ClientTls tls = request.http() == null ? null : request.http().tls();
                    Object timeout = request.http() == null ? null : request.http().timeout();
                    var executor = Executor.withTimeout(Executor.withTls(runtime.http(), tls), timeout);
                    Http.Response response = Eff.await(executor.execute(prepared.request(), prepared.middleware()));
                    return new TransportExecution<Frame>(
                            prepared.framing().frame().apply(ExecutorService.responseStream(response)),
                            ExecutorService.responseHttp(response),
                            prepared.framing().body(),
                            prepared.framing().raw(),
                            null);
                });
            }
        };
    }

    /**
     * TS {@code endpoint.searchParams.set(key, value)} for each query entry: replaces keys already present in the URI query
     * and appends the rest.
     */
    static URI withSearchParams(URI uri, Map<String, String> query) {
        Map<String, String> params = new LinkedHashMap<>();
        String raw = uri.getRawQuery();
        if (raw != null && !raw.isEmpty()) {
            for (String pair : raw.split("&")) {
                int eq = pair.indexOf('=');
                if (eq < 0) params.put(pair, "");
                else params.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        query.forEach((k, v) -> params.put(URLEncoder.encode(k, StandardCharsets.UTF_8), URLEncoder.encode(v, StandardCharsets.UTF_8)));
        StringBuilder out = new StringBuilder();
        params.forEach((k, v) -> {
            if (out.length() > 0) out.append('&');
            out.append(k).append('=').append(v);
        });
        String base = uri.toString();
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        return URI.create(base + "?" + out);
    }

    /** Id of the SSE JSON transport (TS {@code sseJson.id}). */
    public static final String SSE_JSON_ID = "http-json/sse";

    /** TS {@code sseJson.with<Body>()}: an HTTP JSON transport framed as server-sent events. */
    public static <Body> HttpJsonTransport<Body, String> sseJsonWith() {
        return httpJson(new HttpJsonInput<>(Framing.sse));
    }
}
