package opencode.ai.route;

import effect4j.Effect;
import java.net.URI;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidRequestError;
import opencode.ai.schema.Errors.ProviderConfigurationError;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.schema.*;

/**
 * Upstream {@code ai/src/route/endpoint.ts}, exported as the namespace {@code Endpoint}.
 * Declarative URL construction for one route.
 */
public final class Endpoint {
    private Endpoint() {}

    /** The base URL: a string, or an effect that builds one when a model is made. */
    public sealed interface BaseURL permits BaseURL.Str, BaseURL.Eff {
        record Str(String value) implements BaseURL {}

        record Eff(Effect<String, ProviderConfigurationError> effect) implements BaseURL {}
    }

    /** {@code EndpointInput<Body, Request>}. */
    public record Input<Body, Request>(Request request, Body body) {}

    /** {@code string | ((input) => string)}: a literal path, or a function of the input. */
    public sealed interface PathPart<Body, Request> permits PathPart.Literal, PathPart.Fn {
        record Literal<Body, Request>(String value) implements PathPart<Body, Request> {}

        record Fn<Body, Request>(Function<Input<Body, Request>, String> fn) implements PathPart<Body, Request> {}
    }

    /** {@code Definition<Body, Request>}. {@code baseURL}, {@code query} may be null (absent). */
    public record Definition<Body, Request>(BaseURL baseURL, PathPart<Body, Request> path, Map<String, String> query) {}

    /** {@code Definition} whose base URL is known; only these render. */
    public record Resolved<Body, Request>(String baseURL, PathPart<Body, Request> path, Map<String, String> query) {}

    /** Construct a {@code Definition} from a path string or path function. */
    public static <Body, Request> Definition<Body, Request> path(PathPart<Body, Request> value) {
        return new Definition<>(null, value, null);
    }

    /** {@code path("/literal", { baseURL, query })}. */
    public static <Body, Request> Resolved<Body, Request> path(
            String value, String baseURL, Map<String, String> query) {
        return new Resolved<>(baseURL, new PathPart.Literal<>(value), query);
    }

    /** {@code path(fn, { baseURL })}. */
    public static <Body, Request> Resolved<Body, Request> path(
            Function<Input<Body, Request>, String> fn, String baseURL) {
        return new Resolved<>(baseURL, new PathPart.Fn<>(fn), null);
    }

    /** {@code path(value, options)} with options such as baseURL and query. */
    public static <Body, Request> Definition<Body, Request> path(
            PathPart<Body, Request> value, BaseURL baseURL, Map<String, String> query) {
        return new Definition<>(baseURL, value, query);
    }

    /** {@code endpoint} with its base URL read; bad settings fail as an invalid request. */
    public static <Body, Request> Effect<Resolved<Body, Request>, AIError> resolve(Definition<Body, Request> endpoint) {
        if (endpoint.baseURL() == null) return Effect.succeed(new Resolved<>(null, endpoint.path(), endpoint.query()));
        if (endpoint.baseURL() instanceof BaseURL.Str s)
            return Effect.succeed(new Resolved<>(s.value(), endpoint.path(), endpoint.query()));
        BaseURL.Eff eff = (BaseURL.Eff) endpoint.baseURL();
        return eff.effect().mapError(error ->
                new AIError(new InvalidRequestError(error.getMessage(), null, null, error, null, null))).map(
                baseURL -> new Resolved<>(baseURL, endpoint.path(), endpoint.query()));
    }

    /** Strips trailing slashes. */
    public static String trimBaseUrl(String value) {
        return value.replaceAll("/+$", "");
    }

    private static <Body, Request> String renderPart(PathPart<Body, Request> part, Input<Body, Request> input) {
        return part instanceof PathPart.Fn<Body, Request> f ? f.fn().apply(input) : ((PathPart.Literal<Body, Request>) part).value();
    }

    /** Renders the endpoint URL with its query overlaid (URLSearchParams.set semantics: existing keys keep position). */
    public static <Body, Request> URI render(Resolved<Body, Request> endpoint, Input<Body, Request> input) {
        String base = trimBaseUrl(endpoint.baseURL() == null ? "" : endpoint.baseURL());
        String full = base + renderPart(endpoint.path(), input);
        int q = full.indexOf('?');
        String head = q < 0 ? full : full.substring(0, q);
        Map<String, String> params = new LinkedHashMap<>();
        if (q >= 0) {
            for (String pair : full.substring(q + 1).split("&")) {
                if (pair.isEmpty()) continue;
                String[] kv = pair.split("=", 2);
                params.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            }
        }
        if (endpoint.query() != null) params.putAll(endpoint.query());
        StringBuilder url = new StringBuilder(head);
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            url.append(first ? '?' : '&');
            first = false;
            url.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return URI.create(url.toString());
    }
}
