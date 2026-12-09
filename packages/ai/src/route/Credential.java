package opencode.ai.route;

import effect4j.Effect;
import java.util.List;
import java.util.Map;
import opencode.ai.AuthSource;
import opencode.ai.Secret;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.AuthenticationError;

/** Upstream {@code ai/src/route/credential.ts}. */
public final class Credential {
    private Credential() {}

    /**
     * The auth a request sends: the call's own key, else the model's source, sent as the API's key header says
     * (`Authorization: Bearer` when the API names none). {@code source} is the model's {@link AuthSource.Source}.
     */
    public static Auth.Authentication resolve(Auth.Authentication api, Object source, Object key) {
        Auth.ApiKey format = api != null && Auth.isApiKey(api) ? (Auth.ApiKey) api : Auth.apiKey(List.of(), null, null, null);
        if (key != null) return keyed(format, key instanceof String s ? Secret.make(s) : key);
        if (source instanceof AuthSource.Custom custom) {
            var handler = AuthSource.handlerOf(custom);
            return handler != null ? handler : failing("A custom auth source needs the handler its provider made");
        }
        if (source instanceof AuthSource.None) return Auth.none;
        if (source instanceof AuthSource.Key k) return keyed(format, k.key());
        return Auth.fromAuthentication(withEnv(format, ((AuthSource.Env) source).vars()), null);
    }

    /** The same API key format, reading its key from {@code env}. */
    private static Auth.ApiKey withEnv(Auth.ApiKey format, List<String> env) {
        return new Auth.ApiKey(format.type(), env, format.header(), format.prefix(), format.authToken());
    }

    // A key that went through JSON comes back as the "<redacted>" string, not a `Secret`.
    private static Auth.Authentication keyed(Auth.ApiKey format, Object key) {
        if (!(key instanceof Secret secret) || Secret.isPlaceholder(secret))
            return failing("The API key is the \"<redacted>\" placeholder a printed key leaves");
        return Auth.fromAuthentication(withEnv(format, List.of()), Secret.value(secret));
    }

    private static Auth.Authentication failing(String message) {
        return Auth.custom(input -> Effect.<Map<String, String>, Object>fail(
                new AIError(new AuthenticationError(message, null, null, null))));
    }
}
