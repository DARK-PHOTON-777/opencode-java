package opencode.ai.route;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Redacted;
import effect4j.Tagged;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors;

/**
 * Port of route/auth.ts ({@code export * as Auth}): request authentication as composable header definitions.
 *
 * <p>Headers are a {@code Map<String, String>} with lowercase keys (Effect's Headers semantics). Upstream
 * {@code Config} values are read from the environment through {@link #ENV}, a {@link Context.Reference} that defaults
 * to {@code System.getenv}; {@link #withEnv} overrides it for a computation. Credential failures are typed as
 * {@link MissingCredentialError} or an {@code AIError}; the error type is {@code Object} because the upstream union
 * spans both.
 */
public final class Auth {
    private Auth() {}

    /** The environment variables {@link #config} reads, as the current service. */
    @SuppressWarnings("unchecked")
    public static final Context.Reference<Function<String, String>> ENV = Context.Reference.of(
            "opencode.ai.route.Auth.Env",
            (Class<Function<String, String>>) (Class<?>) Function.class,
            () -> System::getenv);

    /** Runs {@code eff} with {@code env} as the environment {@link #config} reads. */
    public static <A, E> Effect<A, E> withEnv(Map<String, String> env, Effect<A, E> eff) {
        return Effect.provideService(eff, ENV, env::get);
    }

    /** Raised when a credential source is empty or unset; tagged {@code MissingCredentialError}. */
    public static final class MissingCredentialError extends RuntimeException implements Tagged {
        private static final long serialVersionUID = 1L;
        private final String source;

        public MissingCredentialError(String source) {
            this(source, "Missing auth credential: " + source);
        }

        public MissingCredentialError(String source, String message) {
            super(message);
            this.source = source;
        }

        public String source() {
            return source;
        }

        @Override
        public String _tag() {
            return "MissingCredentialError";
        }
    }

    /** The request header input an auth definition reads and extends. */
    public record AuthInput(String method, String url, String body, Map<String, String> headers) {}

    /** An environment variable named as a credential source (upstream {@code Config.Redacted(name)}). */
    public record Config(String name) {}

    /** Header map with keys lowercased, as Effect's Headers stores them. */
    static Map<String, String> setAll(Map<String, String> headers, Map<String, String> updates) {
        var out = new LinkedHashMap<>(headers);
        for (var entry : updates.entrySet()) out.put(entry.getKey().toLowerCase(java.util.Locale.ROOT), entry.getValue());
        return out;
    }

    /** A provider's authentication: an {@link ApiKey} or a {@link Definition}. */
    public interface Authentication {}

    /** A credential: an effect that loads a secret, with fallbacks and header renderers. */
    public static final class Credential {
        private final Effect<Redacted<String>, Object> load;

        Credential(Effect<Redacted<String>, Object> load) {
            this.load = load;
        }

        public Effect<Redacted<String>, Object> load() {
            return load;
        }

        public Credential orElse(Credential that) {
            return new Credential(load.catchAll(error -> that.load));
        }

        public Definition bearer() {
            return fromCredential(this, secret -> Map.of("authorization", "Bearer " + secret));
        }

        public Definition header(String name) {
            return fromCredential(this, secret -> Map.of(name, secret));
        }
    }

    /** Authentication for one request: applies headers, or fails. */
    public static final class Definition implements Authentication {
        private final Function<AuthInput, Effect<Map<String, String>, Object>> apply;

        Definition(Function<AuthInput, Effect<Map<String, String>, Object>> apply) {
            this.apply = apply;
        }

        public Effect<Map<String, String>, Object> apply(AuthInput input) {
            return apply.apply(input);
        }

        public Definition andThen(Definition that) {
            return new Definition(input -> apply(input).flatMap(headers -> that.apply(
                    new AuthInput(input.method(), input.url(), input.body(), headers))));
        }

        public Definition orElse(Definition that) {
            return new Definition(input -> apply(input).catchAll(error -> that.apply(input)));
        }
    }

    private static Definition fromCredential(Credential source, Function<String, Map<String, String>> render) {
        return new Definition(input -> source.load().flatMap(secret ->
                Effect.succeed(setAll(input.headers(), render.apply(Redacted.value(secret))))));
    }

    private static Effect<Redacted<String>, Object> secretEffect(Object secret, String source) {
        Redacted<String> redacted = secret instanceof String s ? Redacted.make(s) : castRedacted(secret);
        if (Redacted.value(redacted).isEmpty()) return Effect.fail(new MissingCredentialError(source));
        return Effect.succeed(redacted);
    }

    @SuppressWarnings("unchecked")
    private static Redacted<String> castRedacted(Object secret) {
        return (Redacted<String>) secret;
    }

    private static Credential credentialFromSecret(Object secret, String source) {
        if (secret instanceof Config config) return new Credential(configEffect(config.name()));
        return new Credential(secretEffect(secret, source));
    }

    private static Effect<Redacted<String>, Object> configEffect(String name) {
        return ENV.asEffect().flatMap(env -> {
            String value = env.apply(name);
            if (value == null || value.isEmpty()) return Effect.fail(new MissingCredentialError(name, name + " is not set"));
            return Effect.succeed(Redacted.make(value));
        });
    }

    /** A credential from the first of several sources: a secret, an environment config, or a string. */
    public static Credential optional(Object secret, String source) {
        if (secret == null) return new Credential(Effect.fail(new MissingCredentialError(source)));
        return credentialFromSecret(secret, source);
    }

    public static Credential optional(Object secret) {
        return optional(secret, "optional value");
    }

    /** A credential read from the environment variable {@code name} when a request is sent. */
    public static Credential config(String name) {
        return new Credential(configEffect(name));
    }

    public static Credential effect(Effect<Redacted<String>, Object> load) {
        return new Credential(load);
    }

    /** Leaves the request's headers untouched. */
    public static final Definition none = new Definition(input -> Effect.succeed(input.headers()));

    public static Definition remove(String name) {
        return new Definition(input -> {
            var out = new LinkedHashMap<>(input.headers());
            out.remove(name.toLowerCase(java.util.Locale.ROOT));
            return Effect.succeed(out);
        });
    }

    public static Definition custom(Function<AuthInput, Effect<Map<String, String>, Object>> apply) {
        return new Definition(apply);
    }

    private static Credential credentialInput(Object source) {
        if (source instanceof Credential c) return c;
        return credentialFromSecret(source, "value");
    }

    /** {@code Authorization: Bearer} from a secret, environment config, or credential. */
    public static Definition bearer(Object source) {
        return credentialInput(source).bearer();
    }

    /** {@code header} from a source, or a function from a source to the header definition. */
    public static Definition header(String name, Object source) {
        return credentialInput(source).header(name);
    }

    public static Function<Object, Definition> header(String name) {
        return next -> credentialInput(next).header(name);
    }

    /**
     * API key authentication as plain data: the key the caller passes, else the first of {@code env} that is set, sent
     * as {@code <header>: <prefix><key>}. Read when a request is sent, never when a provider is made. With
     * {@code authToken}, a bearer token setting replaces the key.
     */
    public record ApiKey(String type, List<String> env, String header, String prefix, Boolean authToken)
            implements Authentication {}

    /** {@code Authorization: Bearer} unless {@code header} or {@code prefix} say otherwise. */
    public static ApiKey apiKey(List<String> env, String header, String prefix, Boolean authToken) {
        String h = header == null ? "authorization" : header;
        String p = prefix != null ? prefix : (h.equals("authorization") ? "Bearer " : "");
        return new ApiKey("api-key", env, h, p, authToken);
    }

    public static ApiKey apiKey(String env) {
        return apiKey(List.of(env), null, null, null);
    }

    /** A provider's authentication: API key data, or a definition for anything else (signing, OAuth, ...). */
    public static boolean isApiKey(Object auth) {
        return auth instanceof ApiKey;
    }

    /**
     * The definition for {@code auth} with the caller's key. {@code key} of {@link Boolean#FALSE} sends no credential;
     * an explicit key wins over the environment.
     */
    public static Definition fromAuthentication(Object auth, Object key) {
        if (auth == null) return none;
        if (!(auth instanceof ApiKey api)) return (Definition) auth;
        if (Boolean.FALSE.equals(key)) return none;
        Credential credential = optional(key, "apiKey");
        for (String name : api.env()) credential = credential.orElse(config(name));
        Credential chosen = credential;
        return fromCredential(chosen, secret -> Map.of(api.header(), api.prefix() + secret));
    }

    static AIError toAIError(Object error) {
        if (error instanceof AIError aiError) return aiError;
        String message = error instanceof MissingCredentialError missing
                ? missing.getMessage()
                : "Failed to resolve auth config: " + ((Throwable) error).getMessage();
        return new AIError(new Errors.AuthenticationError(message, null, null, error instanceof Throwable t ? t : null));
    }

    /** Runs an auth definition for one request, failing with {@code AIError} only. */
    public static Function<AuthInput, Effect<Map<String, String>, AIError>> toEffect(Definition input) {
        return authInput -> input.apply(authInput).mapError(Auth::toAIError);
    }
}
