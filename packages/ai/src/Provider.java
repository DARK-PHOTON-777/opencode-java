package opencode.ai;

import effect4j.Redacted;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.route.Auth;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.ProviderConfigurationError;
import opencode.ai.schema.Options;
import opencode.ai.schema.Options.RequestOptions;

/**
 * Upstream {@code ai/src/provider.ts} ({@code export * as Provider}).
 *
 * <p>{@link #make} turns plain data ({@link Input}) into a provider factory: {@code settings -> Instance}. An
 * {@link Instance} is the TS {@code Provider} object: its {@code id}, its {@code apis}, its bundled {@code models} and one
 * accessor per kind it serves ({@code model} for language, the kind's name for every other). {@link #entrypoint} is the
 * {@code model(modelID, settings)} a package path exports.
 *
 * <p>The TS type-level machinery (per-kind {@code KindMap}, {@code Accessors}, {@code Settings<Options>} narrowing) is
 * erased. Settings are the flat {@code Map<String, Object>} of {@link ProviderPackage}; an unknown key is a request
 * option. A bad setting throws {@link ProviderConfigurationError} when the model is made, as upstream does.
 *
 * <p>Gaps: the upstream {@code Config} apiKey (an Effect {@code Config} read at send time) has no effect4j counterpart yet,
 * so only strings, {@link Redacted} and {@code false} are accepted. The per-identity env-source cache is not kept; the
 * sources are pure values, so the result is the same.
 */
public final class Provider {
    private Provider() {}

    /** Upstream {@code apiKey = Auth.apiKey}: the key the caller passes, else the first set variable of {@code env}. */
    public static Auth.ApiKey apiKey(List<String> env) {
        return Auth.apiKey(env, null, null, null);
    }

    /** Upstream {@code apiKey(env)} with one variable name. */
    public static Auth.ApiKey apiKey(String env) {
        return Auth.apiKey(env);
    }

    /** Upstream {@code apiKey(env, { header, prefix, authToken })}. */
    public static Auth.ApiKey apiKey(List<String> env, String header, String prefix, Boolean authToken) {
        return Auth.apiKey(env, header, prefix, authToken);
    }

    /**
     * Upstream {@code Definition}: what is known about a model beyond its ID. {@code api} names the API it is reached
     * through (the provider's first for its kind when null). Passed to an accessor, nothing bundled is read.
     */
    public record Definition(
            String api,
            Options.Capabilities capabilities,
            Object compatibility,
            Options.Limits limits,
            Options.Cost cost,
            Options.Modalities modalities) {

        /** The accessor options {@code { api }} alone. */
        public static Definition ofApi(String api) {
            return new Definition(api, null, null, null, null, null);
        }
    }

    /**
     * Upstream {@code Input}. {@code apis} maps each kind's value ({@code language}, {@code image}, ...) to one
     * {@link Api.Any} or a {@code List} of them (the first is the kind's default). {@code catalog} is the bundled models,
     * grouped by the API they default to.
     */
    public record Input(
            String id,
            String name,
            Object baseURL,
            boolean requireBaseURL,
            Auth.Authentication auth,
            String metadataKey,
            Map<String, Object> apis,
            Map<String, Map<String, Definition>> catalog) {}

    /** Builds a model of one kind on one of the provider's APIs. */
    @FunctionalInterface
    interface Accessor {
        Model apply(Api.Kind kind, String modelID, Definition definition);
    }

    /** Upstream {@code Provider} object. Only the accessors for the kinds the provider serves are usable. */
    public static final class Instance {
        private final String id;
        private final Map<String, Object> apis;
        private final List<String> models;
        private final Accessor accessor;

        Instance(String id, Map<String, Object> apis, List<String> models, Accessor accessor) {
            this.id = id;
            this.apis = apis;
            this.models = models;
            this.accessor = accessor;
        }

        /** The provider's ID (upstream {@code id}). */
        public String id() {
            return id;
        }

        /** The APIs the provider serves, by kind (upstream {@code apis}). */
        public Map<String, Object> apis() {
            return apis;
        }

        /** The IDs of the models the provider bundles (upstream {@code models}). */
        public List<String> models() {
            return models;
        }

        /** Every API the provider serves, in kind order (upstream {@code Object.values(apis).flatMap(list)}). */
        public List<Api.Any> apiList() {
            List<Api.Any> out = new ArrayList<>();
            for (Object value : apis.values()) out.addAll(list(value));
            return out;
        }

        /** {@code model(modelID)}: a bundled model on its recommended API, else on the first language API. */
        public Model model(String modelID) {
            return access(Api.Kind.LANGUAGE, modelID, null);
        }

        /** {@code model(modelID, definition)}: a model as {@code definition} defines it. Nothing bundled is read. */
        public Model model(String modelID, Definition definition) {
            return access(Api.Kind.LANGUAGE, modelID, definition);
        }

        /** {@code image(modelID, options?)}. */
        public Model image(String modelID, Definition definition) {
            return access(Api.Kind.IMAGE, modelID, definition);
        }

        /** {@code video(modelID, options?)}. */
        public Model video(String modelID, Definition definition) {
            return access(Api.Kind.VIDEO, modelID, definition);
        }

        /** {@code embedding(modelID, options?)}. */
        public Model embedding(String modelID, Definition definition) {
            return access(Api.Kind.EMBEDDING, modelID, definition);
        }

        /** {@code decision(modelID, options?)}. */
        public Model decision(String modelID, Definition definition) {
            return access(Api.Kind.DECISION, modelID, definition);
        }

        /** {@code speech(modelID, options?)}. */
        public Model speech(String modelID, Definition definition) {
            return access(Api.Kind.SPEECH, modelID, definition);
        }

        /** {@code transcription(modelID, options?)}. */
        public Model transcription(String modelID, Definition definition) {
            return access(Api.Kind.TRANSCRIPTION, modelID, definition);
        }

        Model access(Api.Kind kind, String modelID, Definition definition) {
            if (!apis.containsKey(kind.value())) {
                throw new UnsupportedOperationException(id + " has no " + accessorName(kind) + " accessor");
            }
            return accessor.apply(kind, modelID, definition);
        }
    }

    /** Upstream {@code ACCESSORS}: the accessor name of each kind. */
    static String accessorName(Api.Kind kind) {
        return kind == Api.Kind.LANGUAGE ? "model" : kind.value();
    }

    /**
     * Upstream {@code make(input)(settings)}: the factory from plain data. Making a model reads the settings' base URL
     * and throws on settings that name no valid host; credentials are read when a request is sent.
     */
    public static Function<Map<String, Object>, Instance> make(Input input) {
        return settingsIn -> {
            Map<String, Object> settings = settingsIn == null ? Collections.emptyMap() : settingsIn;
            Function<Auth.Authentication, AuthSource.Source> credential = credential(input, settings);
            Accessor accessor = (kind, modelID, definition) -> {
                Definition resolved = kind == Api.Kind.LANGUAGE && definition == null
                        ? bundled(input.catalog(), modelID)
                        : definition;
                Api.Any api = select(input, kind, resolved == null ? null : resolved.api());
                return bind(input, settings, kind, api, credential.apply(authOf(api, input)), modelID, resolved);
            };
            List<String> models = new ArrayList<>();
            if (input.catalog() != null) {
                for (Map<String, Definition> byID : input.catalog().values()) models.addAll(byID.keySet());
            }
            Map<String, Object> apis = input.apis() == null ? Collections.emptyMap() : input.apis();
            return new Instance(input.id(), apis, models, accessor);
        };
    }

    /**
     * Upstream {@code entrypoint(provider, options?)}: the {@code model(modelID, settings)} a package path exports. The
     * provider is built from the settings and the model is made on the API {@code apiName} names (the first language API
     * when null).
     */
    public static ProviderPackage.Model entrypoint(Function<Map<String, Object>, Instance> provider) {
        return entrypoint(provider, null);
    }

    /** {@link #entrypoint(Function)} naming the API a model is made on. */
    public static ProviderPackage.Model entrypoint(Function<Map<String, Object>, Instance> provider, String apiName) {
        return (modelID, settings) -> {
            Instance built = provider.apply(settings);
            List<Api.Any> apis = built.apiList();
            Api.Any api;
            if (apiName == null) {
                api = apis.stream().filter(item -> item.kind().equals("language")).findFirst()
                        .orElse(apis.isEmpty() ? null : apis.get(0));
            } else {
                api = apis.stream().filter(item -> apiName.equals(item.name())).findFirst().orElse(null);
            }
            // A name outside the provider's APIs is a type error upstream; only untyped callers reach this.
            if (api == null) {
                throw unsupported(built.id(), "model", built.id() + " serves no API named " + apiName);
            }
            return built.access(kindOf(api.kind()), modelID, Definition.ofApi(api.name()));
        };
    }

    // The credential each API's models get from one provider call: the `authToken` or `apiKey` setting, one value shared
    // by every model, else the API's environment variables. An API whose auth is a definition keeps it.
    private static Function<Auth.Authentication, AuthSource.Source> credential(Input input, Map<String, Object> settings) {
        Object token = takesToken(input) ? settings.get("authToken") : null;
        AuthSource.Source bearer = token == null ? null : AuthSource.custom(Auth.bearer(token));
        AuthSource.Source key = keySource(settings.get("apiKey"));
        return auth -> {
            if (bearer != null) return bearer;
            if (auth == null || !Auth.isApiKey(auth)) return AuthSource.sourceOf(auth);
            if (Boolean.FALSE.equals(settings.get("apiKey"))) return new AuthSource.None();
            if (key != null) return key;
            return AuthSource.sourceOf(auth);
        };
    }

    // An empty key reads the environment instead, as no key does.
    private static AuthSource.Source keySource(Object apiKey) {
        String value = null;
        if (apiKey instanceof String s) {
            value = s;
        } else if (Redacted.isRedacted(apiKey)) {
            Object secret = Redacted.value((Redacted<?>) apiKey);
            value = secret == null ? null : secret.toString();
        }
        return value == null || value.isEmpty() ? null : new AuthSource.Key(Secret.make(value));
    }

    private static boolean takesToken(Input input) {
        return input.auth() instanceof Auth.ApiKey key && Boolean.TRUE.equals(key.authToken());
    }

    // Generated data, so it is trusted as a definition without decoding.
    private static Definition bundled(Map<String, Map<String, Definition>> catalog, String modelID) {
        if (catalog == null) return null;
        for (Map.Entry<String, Map<String, Definition>> entry : catalog.entrySet()) {
            Definition found = entry.getValue().get(modelID);
            if (found != null) {
                return new Definition(entry.getKey(), found.capabilities(), found.compatibility(), found.limits(),
                        found.cost(), found.modalities());
            }
        }
        return null;
    }

    // Every accessor picks from its own kind's APIs only, so a model is never built on an API of another kind.
    private static Api.Any select(Input input, Api.Kind kind, String name) {
        List<Api.Any> apis = list(input.apis() == null ? null : input.apis().get(kind.value()));
        Api.Any selected = name == null
                ? (apis.isEmpty() ? null : apis.get(0))
                : apis.stream().filter(api -> name.equals(api.name())).findFirst().orElse(null);
        // A name outside the kind's APIs is a type error upstream; only untyped callers reach this.
        if (selected == null) {
            throw unsupported(input.id(), kind.value(),
                    displayName(input) + " serves no " + kind.value() + " API" + (name == null ? "" : " named " + name));
        }
        return selected;
    }

    private static Auth.Authentication authOf(Api.Any api, Input input) {
        Auth.Authentication own = switch (api) {
            case Api.Http h -> h.auth();
            case Api.Media m -> m.auth();
            case Api.Decision d -> d.auth();
            case Api.Embedding e -> e.auth();
        };
        return own != null ? own : input.auth();
    }

    private static String metadataKeyOf(Api.Any api) {
        return switch (api) {
            case Api.Http h -> h.metadataKey();
            case Api.Media m -> m.metadataKey();
            case Api.Decision d -> d.metadataKey();
            case Api.Embedding e -> e.metadataKey();
        };
    }

    private static Object baseURLOf(Api.Any api) {
        return switch (api) {
            case Api.Http h -> h.baseURL();
            case Api.Media m -> m.baseURL();
            case Api.Decision d -> d.baseURL();
            case Api.Embedding e -> e.baseURL();
        };
    }

    // Package paths pass provider options flat, so every key that isn't a connection setting is one.
    private static final List<String> CONNECTION_KEYS =
            List.of("apiKey", "baseURL", "headers", "body", "native", "providerOptions");

    private static Model bind(
            Input input,
            Map<String, Object> settings,
            Api.Kind kind,
            Api.Any api,
            AuthSource.Source auth,
            String modelID,
            Definition definition) {
        Object apiKey = settings.get("apiKey");
        Object baseURL = settings.get("baseURL");
        Map<String, String> headers = castMap(settings.get("headers"));
        Map<String, Object> body = castMap(settings.get("body"));
        Map<String, Object> named = castMap(settings.get("native"));
        Map<String, Object> earlier = castMap(settings.get("providerOptions"));
        // `providerOptions` is the earlier name for `native`; config files may still set it, so it spreads the same way.
        Map<String, Object> flat = new LinkedHashMap<>(settings);
        CONNECTION_KEYS.forEach(flat::remove);
        // Only a provider that takes an `authToken` reads it; anywhere else it is a provider option like any other key.
        boolean takesToken = takesToken(input);
        Object token = takesToken ? flat.get("authToken") : null;
        Map<String, Object> rest = new LinkedHashMap<>(flat);
        rest.remove("authToken");
        Map<String, Object> nativeOptions = new LinkedHashMap<>(takesToken ? rest : flat);
        if (earlier != null) nativeOptions.putAll(earlier);
        if (named != null) nativeOptions.putAll(named);

        // Connection: upstream returns an Effect for the two failures below, read when the model is made, so they throw here.
        Object connectionBase;
        if (apiKey != null && token != null) {
            throw invalid(input, "apiKey cannot be combined with authToken");
        } else if (input.requireBaseURL()) {
            if (baseURL == null || "".equals(baseURL)) throw invalid(input, "providers require a baseURL");
            connectionBase = baseURL;
        } else {
            Object resolvedBase = baseURL != null ? baseURL : Api.baseURL(baseURLOf(api), modelID);
            connectionBase = resolvedBase != null ? resolvedBase : input.baseURL();
        }
        String metadataKey = metadataKeyOf(api) != null ? metadataKeyOf(api)
                : input.metadataKey() != null ? input.metadataKey() : input.id();
        Auth.Authentication connectionAuth = authOf(api, input);

        // Empty overlays send nothing, so they are left off the model like absent ones.
        boolean httpPresent = !(isEmpty(headers) && isEmpty(body));
        RequestOptions fromSettings = new RequestOptions(
                httpPresent ? nonEmpty(headers) : null,
                null,
                null,
                httpPresent ? nonEmpty(body) : null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                nativeOptions.isEmpty() ? null : nativeOptions);
        Options.TransportOptions transport = httpPresent
                ? new Options.TransportOptions(new Options.HttpOptions(nonEmpty(headers), null, null, nonEmpty(body), null, null))
                : null;
        Map<String, Object> nativeDefaults = nativeOptions.isEmpty() ? null : nativeOptions;

        if (kind == Api.Kind.LANGUAGE) {
            Api.Http language = (Api.Http) api;
            Api.Any connected = patch(language, connectionBase, metadataKey, connectionAuth);
            Map<String, Object> fields = new LinkedHashMap<>();
            // The API's options are a preset under the model's own (upstream LanguageModel.make).
            RequestOptions presetOptions = Api.byModel(language.options(), modelID);
            RequestOptions options = Options.mergeRequestOptions(presetOptions, fromSettings);
            fields.put("api", Api.view(connected, modelID));
            fields.put("options", options);
            // A definition's facts go over what the API sets for every model on this host.
            fields.put("capabilities", definition != null && definition.capabilities() != null
                    ? Options.mergeCapabilities(language.capabilities(), definition.capabilities())
                    : language.capabilities());
            Object byModel = Api.byModel(language.compatibility(), modelID);
            fields.put("compatibility", definition != null && definition.compatibility() != null
                    ? Api.mergeCompatibility(byModel, definition.compatibility())
                    : byModel);
            fields.put("limits", definition == null ? null : definition.limits());
            fields.put("cost", definition == null ? null : definition.cost());
            fields.put("modalities", definition == null ? null : definition.modalities());
            return new Model("language", modelID, input.id(), auth, fields);
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("api", Api.view(patch(api, connectionBase, metadataKey, connectionAuth), modelID));
        fields.put("transport", transport);
        fields.put("native", nativeDefaults);
        if (api instanceof Api.Decision decision) {
            fields.put("compatibility", decision.compatibility() == null
                    ? null
                    : Decision.DecisionModelCompatibility.make(decision.compatibility()));
        }
        return new Model(kind.value(), modelID, input.id(), auth, fields);
    }

    // `api.with(connection)`: the connection sets the base URL, metadata key and auth; everything else is kept.
    private static Api.Any patch(Api.Any api, Object baseURL, String metadataKey, Auth.Authentication auth) {
        return switch (api) {
            case Api.Http h -> h.with(new Api.LanguagePatch(baseURL, null, metadataKey, auth, null, null, null, null));
            case Api.Media m -> m.with(new Api.MediaPatch(baseURL, null, metadataKey, auth, null));
            case Api.Decision d -> d.with(new Api.DecisionPatch(baseURL, null, metadataKey, auth, null, null));
            case Api.Embedding e -> e.with(new Api.EmbeddingPatch(baseURL, null, metadataKey, auth, null, null));
        };
    }

    private static String displayName(Input input) {
        return input.name() != null ? input.name() : input.id();
    }

    private static ProviderConfigurationError invalid(Input input, String message) {
        return new ProviderConfigurationError(input.id(), displayName(input) + " " + message);
    }

    private static AIError unsupported(String provider, String operation, String message) {
        return new AIError(new Errors.UnsupportedOperationError(message, null, null, null, operation, provider, null));
    }

    private static Api.Kind kindOf(String value) {
        for (Api.Kind kind : Api.Kind.values()) {
            if (kind.value().equals(value)) return kind;
        }
        throw new IllegalArgumentException("unknown API kind: " + value);
    }

    @SuppressWarnings("unchecked")
    private static List<Api.Any> list(Object value) {
        if (value == null) return List.of();
        if (value instanceof List<?> items) return (List<Api.Any>) items;
        return List.of((Api.Any) value);
    }

    @SuppressWarnings("unchecked")
    private static <V> Map<String, V> castMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, V>) map : null;
    }

    private static boolean isEmpty(Map<?, ?> record) {
        return record == null || record.isEmpty();
    }

    private static <V> Map<String, V> nonEmpty(Map<String, V> record) {
        return isEmpty(record) ? null : record;
    }
}
