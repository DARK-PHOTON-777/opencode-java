package opencode.ai;

import effect4j.Effect;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.route.Auth;
import opencode.ai.route.Client.CompactionOperations;
import opencode.ai.route.Protocol;
import opencode.ai.route.transport.HttpTransport;
import opencode.ai.route.transport.Index.Transport;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options.Capabilities;
import opencode.ai.schema.Options.RequestOptions;

/**
 * Upstream {@code export * as Api from "./api.js"}.
 *
 * <p>Type-level machinery (KindMap, the {@code LanguageApi<Name, Options, Compact>} generics, {@code Public<A>}) is erased:
 * the runtime shape is one record per API kind with the upstream field names. TS interface inheritance (HostSettings,
 * Connection, LanguagePatch, ...) is flattened into the records. An option, base URL or compatibility value is fixed or a
 * {@link ByModel} function of the model ID.
 */
public final class Api {
    private Api() {}

    /** The model kinds an API can serve (upstream {@code Kind}, the keys of {@code KindMap}). */
    public enum Kind {
        LANGUAGE("language"), IMAGE("image"), SPEECH("speech"), TRANSCRIPTION("transcription"),
        VIDEO("video"), DECISION("decision"), EMBEDDING("embedding");

        private final String value;

        Kind(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    /** The {@code CachePolicy} string forms of the API's automatic prompt-cache placement. */
    public static final String CACHE_AUTO = "auto";
    public static final String CACHE_GATEWAY = "gateway";
    public static final String CACHE_QWEN = "qwen";
    public static final String CACHE_NONE = "none";

    /** A value that is fixed or computed from the model ID (upstream {@code (modelID: string) => T | undefined}). */
    @FunctionalInterface
    public interface ByModel<T> {
        T apply(String modelID);
    }

    /** The host facts a model's API shows (upstream {@code Host}). */
    public record Host(String baseURL, String metadataKey) {}

    /** The compaction a language API's models support (upstream {@code CompactionCapability}). */
    public record CompactionCapability(Boolean endpoint, Boolean trigger) {}

    /** The capability a set of compaction operations gives (upstream {@code CapabilityOf}); null when none. */
    public static CompactionCapability capabilityOf(CompactionOperations compact) {
        if (compact == null) return null;
        return new CompactionCapability(compact.endpoint() != null ? Boolean.TRUE : null,
                compact.trigger() != null ? Boolean.TRUE : null);
    }

    /** Where and how one host serves an API (upstream {@code Connection}). */
    public record Connection(Object baseURL, Map<String, String> query, String metadataKey,
                             Auth.Authentication auth) {}

    /** What {@code with} sets on a language API (upstream {@code LanguagePatch}). */
    public record LanguagePatch(Object baseURL, Map<String, String> query, String metadataKey,
                                Auth.Authentication auth, Object options, Capabilities capabilities,
                                Object compatibility, String cachePolicy) {}

    /** What {@code with} sets on a media API; headers merge over the API's (upstream {@code MediaPatch}). */
    public record MediaPatch(Object baseURL, Map<String, String> query, String metadataKey,
                             Auth.Authentication auth, Map<String, String> headers) {}

    /** What {@code with} sets on a decision API (upstream {@code DecisionPatch}). */
    public record DecisionPatch(Object baseURL, Map<String, String> query, String metadataKey,
                                Auth.Authentication auth, Map<String, String> headers, Object compatibility) {}

    /** What {@code with} sets on an embedding API (upstream {@code EmbeddingPatch}). */
    public record EmbeddingPatch(Object baseURL, Map<String, String> query, String metadataKey,
                                 Auth.Authentication auth, Map<String, String> headers, Object maxValues) {}

    /** Any built-in API record (upstream {@code Api.Any}). */
    public sealed interface Any permits Http, Media, Decision, Embedding {
        String name();

        String kind();
    }

    /**
     * A built-in HTTP request format (upstream {@code Http}): a language API. {@code protocol} is the route's
     * {@link Protocol.Definition}; {@code transport} is the route transport.
     */
    public record Http(String name, String kind, Protocol.Definition<?, ?, ?, ?> protocol, Object path,
                       Function<Object, Map<String, String>> headers, Transport<?, ?, ?> transport,
                       Capabilities capabilities, String cachePolicy, CompactionOperations compact,
                       Object baseURL, Map<String, String> query, String metadataKey, Auth.Authentication auth,
                       Object options, Object compatibility) implements Any {

        /** A copy with {@code patch} applied (upstream {@code withLanguage}). */
        public Http with(LanguagePatch patch) {
            return new Http(name, kind, protocol, path, headers, transport,
                    mergeCapabilities(capabilities, patch.capabilities()),
                    or(patch.cachePolicy(), cachePolicy), compact,
                    or(patch.baseURL(), baseURL), or(patch.query(), query), or(patch.metadataKey(), metadataKey),
                    or(patch.auth(), auth),
                    mergeOptions(options, patch.options()),
                    mergeCompatibility(compatibility, patch.compatibility()));
        }
    }

    /** A built-in media API (upstream {@code Media}). */
    public record Media(String name, String kind, Object protocol, Object path, Object baseURL,
                        Map<String, String> query, String metadataKey, Auth.Authentication auth,
                        Map<String, String> headers) implements Any {

        /** A copy with {@code patch} applied (upstream {@code withMedia}). */
        public Media with(MediaPatch patch) {
            return new Media(name, kind, protocol, path, or(patch.baseURL(), baseURL), or(patch.query(), query),
                    or(patch.metadataKey(), metadataKey), or(patch.auth(), auth),
                    mergeHeaders(headers, patch.headers()));
        }
    }

    /** A built-in decision API: a JSON request and response on one path (upstream {@code Decision}). */
    public record Decision(String name, String kind, Object protocol, Object path, Object baseURL,
                           Map<String, String> query, String metadataKey, Auth.Authentication auth,
                           Map<String, String> headers, Object compatibility) implements Any {

        /** A copy with {@code patch} applied (upstream {@code withMedia} over a decision record). */
        public Decision with(DecisionPatch patch) {
            return new Decision(name, kind, protocol, path, or(patch.baseURL(), baseURL),
                    or(patch.query(), query), or(patch.metadataKey(), metadataKey), or(patch.auth(), auth),
                    mergeHeaders(headers, patch.headers()), or(patch.compatibility(), compatibility));
        }
    }

    /** A built-in embedding API: a JSON request and response on one path (upstream {@code Embedding}). */
    public record Embedding(String name, String kind, Object protocol, Object path, Object baseURL,
                            Map<String, String> query, String metadataKey, Auth.Authentication auth,
                            Map<String, String> headers, Object maxValues) implements Any {

        /** A copy with {@code patch} applied (upstream {@code withMedia} over an embedding record). */
        public Embedding with(EmbeddingPatch patch) {
            return new Embedding(name, kind, protocol, path, or(patch.baseURL(), baseURL),
                    or(patch.query(), query), or(patch.metadataKey(), metadataKey), or(patch.auth(), auth),
                    mergeHeaders(headers, patch.headers()), or(patch.maxValues(), maxValues));
        }
    }

    /**
     * An API as a model shows it (upstream {@code View}): name, kind, the resolved base URL and metadata key, {@code with}
     * (applies a patch to the record behind it) and the record itself (upstream {@code API_INTERNAL}).
     */
    public record View(String name, String kind, String baseURL, String metadataKey,
                       Function<Object, View> with, Any record) {}

    /** Input of {@link #http(HttpInput)}: a language API (upstream {@code HttpInput}; framing or transport, not both). */
    public record HttpInput(String name, Protocol.Definition<?, ?, ?, ?> protocol, Object path,
                            Function<Object, Map<String, String>> headers, Capabilities capabilities,
                            String cachePolicy, CompactionOperations compact, Transport<?, ?, ?> transport,
                            opencode.ai.route.Framing.Definition<?> framing) {}

    /** Input of {@link #http(MediaInput)}: a media API (upstream {@code MediaInput}). */
    public record MediaInput(String name, String kind, Object protocol, Object path, Map<String, String> headers) {}

    /** Input of {@link #http(DecisionInput)}: a decision API (upstream {@code DecisionInput}). */
    public record DecisionInput(String name, Object protocol, Object path, Map<String, String> headers,
                                Object compatibility) {}

    /** Input of {@link #http(EmbeddingInput)}: an embedding API (upstream {@code EmbeddingInput}). */
    public record EmbeddingInput(String name, Object protocol, Object path, Map<String, String> headers) {}

    /** A built-in HTTP language API (upstream {@code http} overload for {@code kind: "language"}). */
    public static Http http(HttpInput input) {
        Transport<?, ?, ?> transport = input.transport() != null ? input.transport()
                : HttpTransport.httpJson(new HttpTransport.HttpJsonInput<>(input.framing()));
        return new Http(input.name(), "language", input.protocol(), input.path(), input.headers(), transport,
                input.capabilities(), input.cachePolicy(), input.compact(), null, null, null, null, null, null);
    }

    /** A built-in media API (upstream {@code http} overload for image, speech, transcription and video). */
    public static Media http(MediaInput input) {
        return new Media(input.name(), input.kind(), input.protocol(), input.path(), null, null, null, null,
                input.headers());
    }

    /** A built-in decision API (upstream {@code http} overload for {@code kind: "decision"}). */
    public static Decision http(DecisionInput input) {
        return new Decision(input.name(), "decision", input.protocol(), input.path(), null, null, null, null,
                input.headers(), input.compatibility());
    }

    /** A built-in embedding API (upstream {@code http} overload for {@code kind: "embedding"}). */
    public static Embedding http(EmbeddingInput input) {
        return new Embedding(input.name(), "embedding", input.protocol(), input.path(), null, null, null, null,
                input.headers(), null);
    }

    /** Upstream {@code byModel}: a per-API default for a model with this ID. */
    @SuppressWarnings("unchecked")
    public static <A> A byModel(Object value, String modelID) {
        if (value instanceof ByModel<?> f) return (A) f.apply(modelID);
        return (A) value;
    }

    /** Upstream {@code baseURL}: the base URL a model with this ID is served at. */
    public static Object baseURL(Object value, String modelID) {
        if (value == null || value instanceof String || value instanceof Effect<?, ?>) return value;
        return byModel(value, modelID);
    }

    /** Upstream {@code maxValues}: most values one request may carry for a model. */
    public static Integer maxValues(Object value, String modelID) {
        return byModel(value, modelID);
    }

    /**
     * Upstream {@code make}: an API from one function that turns a request into events (a custom API). The custom
     * protocol and transport are built by {@link ApiInternal}.
     */
    public static Http make(String name, StreamFunction stream) {
        String host = URLEncoder.encode(name, StandardCharsets.UTF_8);
        return new Http(name, "language", ApiInternal.customProtocol(name), "/", null,
                ApiInternal.customTransport(name, stream), null, null, null,
                "https://" + host + ".local", null, null, null, null, null);
    }

    /** Options a custom stream receives (upstream {@code CustomStreamOptions}): {@code execute} sends one HTTP request. */
    public record CustomStreamOptions(Function<Object, Effect<Object, opencode.ai.schema.Errors.AIError>> execute,
                                      Object http) {}

    /** The custom API's stream function (upstream {@code StreamFunction}): a request in, a stream of events out. */
    @FunctionalInterface
    public interface StreamFunction {
        effect4j.Stream<Object, opencode.ai.schema.Errors.AIError> apply(
                opencode.ai.schema.Messages.LLMRequest request, Object model, CustomStreamOptions options);
    }

    /** Upstream {@code view}: the API as a model shows it, with its base URL resolved for this model ID. */
    public static View view(Any api, String modelID) {
        Object resolved = baseURL(baseURLOf(api), modelID);
        String shownBase = ApiInternal.resolveNow(resolved);
        Any record = withResolvedBase(api, shownBase);
        return new View(api.name(), api.kind(), shownBase, metadataKeyOf(api),
                patch -> view(applyPatch(record, patch), modelID), record);
    }

    /** Upstream {@code mergeCompatibility}: merges compatibility fixed values or per-model functions. */
    static Object mergeCompatibility(Object base, Object next) {
        if (base == null) return next;
        if (next == null) return base;
        if (!(base instanceof ByModel) && !(next instanceof ByModel)) return mergeMaps(base, next);
        return (ByModel<Object>) modelID -> mergeMaps(byModel(base, modelID), byModel(next, modelID));
    }

    /** Upstream {@code mergeOptions}: merges request options fixed values or per-model functions. */
    static Object mergeOptions(Object base, Object next) {
        if (base == null) return next;
        if (next == null) return base;
        if (!(base instanceof ByModel) && !(next instanceof ByModel)) {
            return Options.mergeRequestOptions((RequestOptions) base, (RequestOptions) next);
        }
        return (ByModel<Object>) modelID -> Options.mergeRequestOptions(
                (RequestOptions) byModel(base, modelID), (RequestOptions) byModel(next, modelID));
    }

    /**
     * Upstream {@code mergeCapabilities} (schema port). Pending the schema port's field-wise merge: a patch that sets
     * capabilities replaces the API's; a missing patch keeps the API's.
     */
    static Capabilities mergeCapabilities(Capabilities base, Capabilities next) {
        return next != null ? next : base;
    }

    /** Upstream headers merge: {@code next} entries win; a missing side keeps the other. */
    static Map<String, String> mergeHeaders(Map<String, String> base, Map<String, String> next) {
        if (base == null || next == null) return next != null ? next : base;
        Map<String, String> out = new LinkedHashMap<>(base);
        out.putAll(next);
        return out;
    }

    private static Object baseURLOf(Any api) {
        return switch (api) {
            case Http h -> h.baseURL();
            case Media m -> m.baseURL();
            case Decision d -> d.baseURL();
            case Embedding e -> e.baseURL();
        };
    }

    private static String metadataKeyOf(Any api) {
        return switch (api) {
            case Http h -> h.metadataKey();
            case Media m -> m.metadataKey();
            case Decision d -> d.metadataKey();
            case Embedding e -> e.metadataKey();
        };
    }

    /** The record with its base URL set to the resolved value (upstream {@code { ...api, baseURL }}). */
    private static Any withResolvedBase(Any api, String baseURL) {
        return switch (api) {
            case Http h -> new Http(h.name(), h.kind(), h.protocol(), h.path(), h.headers(), h.transport(),
                    h.capabilities(), h.cachePolicy(), h.compact(), baseURL, h.query(), h.metadataKey(), h.auth(),
                    h.options(), h.compatibility());
            case Media m -> new Media(m.name(), m.kind(), m.protocol(), m.path(), baseURL, m.query(),
                    m.metadataKey(), m.auth(), m.headers());
            case Decision d -> new Decision(d.name(), d.kind(), d.protocol(), d.path(), baseURL, d.query(),
                    d.metadataKey(), d.auth(), d.headers(), d.compatibility());
            case Embedding e -> new Embedding(e.name(), e.kind(), e.protocol(), e.path(), baseURL, e.query(),
                    e.metadataKey(), e.auth(), e.headers(), e.maxValues());
        };
    }

    private static Any applyPatch(Any record, Object patch) {
        return switch (record) {
            case Http h -> h.with((LanguagePatch) patch);
            case Media m -> m.with((MediaPatch) patch);
            case Decision d -> d.with((DecisionPatch) patch);
            case Embedding e -> e.with((EmbeddingPatch) patch);
        };
    }

    @SuppressWarnings("unchecked")
    private static Object mergeMaps(Object base, Object next) {
        if (base == null) return next;
        if (next == null) return base;
        if (base instanceof Map<?, ?> b && next instanceof Map<?, ?> n) {
            Map<Object, Object> out = new LinkedHashMap<>((Map<Object, Object>) b);
            out.putAll((Map<Object, Object>) n);
            return out;
        }
        return next;
    }

    /** Spread semantics of {@code { ...base, ...patch }}: a patch value that is set wins. */
    private static <T> T or(T patchValue, T base) {
        return patchValue != null ? patchValue : base;
    }
}
