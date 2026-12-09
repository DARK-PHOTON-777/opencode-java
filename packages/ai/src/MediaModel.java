package opencode.ai;

import effect4j.Effect;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import opencode.ai.route.Auth;
import opencode.ai.route.Credential;
import opencode.ai.route.Endpoint;
import opencode.ai.route.Media.Composition;
import opencode.ai.route.Media.InlineInput;
import opencode.ai.route.Media.QueuedInput;
import opencode.ai.route.Media.StreamInput;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;

/**
 * Port of media-model.ts: how a media, decision or embedding model's route is built.
 *
 * <p>A media model is flat data: its {@code api}, {@code transport} and {@code native} sit beside its kind and IDs, so
 * they are read from {@link Model#fields()}. The route is one of the three route records of {@code route/Media}
 * ({@code InlineRoute}, {@code QueuedRoute}, {@code StreamRoute}); upstream's {@code MediaRoute.AnyRoute} union is
 * returned as {@code Object} for the same reason.
 *
 * <p>Not ported here: {@code jsonRouteOf} (the decision and embedding JSON route, which needs the typed Decision and
 * Embedding API records) and the protocol identity override that upstream applies in {@code routeOf}; the sibling
 * protocol builders take the identity when the API is built (see the status notes).
 */
public final class MediaModel {
    private MediaModel() {}

    /**
     * The route a media model runs on: its API's protocol at the API's path and host, with its auth. Built for each
     * call, never stored on the model.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object routeOf(
            Model model, Function<List<Object>, Effect<Object, AIError>> collect, Object apiKey) {
        Api.Media api = (Api.Media) ApiInternal.internal(model.fields().get("api"));
        Object base = Api.baseURL(api.baseURL(), model.id());
        Endpoint.BaseURL baseURL = base instanceof Endpoint.BaseURL b ? b : new Endpoint.BaseURL.Str(String.valueOf(base));
        var endpoint = new Endpoint.Definition(baseURL, (Endpoint.PathPart) api.path(), api.query());
        Auth.Definition auth = authOf(api.auth(), model, apiKey);
        var query = new LinkedHashMap<String, Object>(api.query() == null ? Map.of() : api.query());
        var composition = new Composition(endpoint, auth, api.headers(), query);
        // The protocol was checked against its requests when the API was built; the model's kind decides which they are.
        Object protocol = api.protocol();
        if (protocol instanceof MediaProtocol.Streamed s) {
            return opencode.ai.route.Media.stream(new StreamInput(composition, s, collect));
        }
        if (protocol instanceof MediaProtocol.Queued q) {
            return opencode.ai.route.Media.queued(new QueuedInput(composition, q));
        }
        return opencode.ai.route.Media.inline(new InlineInput(composition, (MediaProtocol.Inline) protocol));
    }

    /** The API's auth resolved against the model's auth and the caller's key, as a definition. */
    static Auth.Definition authOf(Auth.Authentication api, Model model, Object apiKey) {
        return Auth.fromAuthentication(Credential.resolve(api, (AuthSource) model.auth(), apiKey), null);
    }

    /**
     * Lift a synchronous constructor into a typed {@code InvalidRequest} failure. An {@link AIError} thrown by the
     * constructor (directly, or through {@link Media.Invalid}) passes through unchanged.
     */
    public static <A> Effect<A, AIError> tryRequest(Supplier<A> make) {
        return Effect.tryCatch(make::get, error -> {
            if (error instanceof Media.Invalid invalid) return invalid.error();
            if (error instanceof AIError aiError) return aiError;
            return new AIError(new Errors.InvalidRequestError(
                    error.getMessage() == null ? String.valueOf(error) : error.getMessage(), null, null, error, null, null));
        });
    }

    /**
     * Parse a normalized request on its schema's type side. {@code decode} is the schema's synchronous decoder over the
     * request struct (extended with {@code http} and {@code apiKey}); models and assets are checked as instances.
     * Sibling contract: schema decoding (m10-ai-03 and the schema package).
     */
    public static <T> Function<Supplier<Object>, Effect<T, AIError>> requestParser(Function<Object, T> decode) {
        return normalize -> tryRequest(() -> decode.apply(normalize.get()));
    }
}
