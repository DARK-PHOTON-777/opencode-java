package opencode.ai;

import java.util.List;
import opencode.ai.route.Auth;

/**
 * Upstream {@code auth-source.ts}: where a provider's credential comes from, as plain data.
 *
 * <p>The TS union {@code env | key | none | custom} is a sealed interface. A custom source keeps its signing, OAuth or
 * bearer handler inside the record (upstream symbol key {@code HANDLER}), so it is reachable through
 * {@link #handlerOf(AuthSource)} only.
 */
public final class AuthSource {
    private AuthSource() {}

    /** Upstream {@code AuthSource} union. */
    public sealed interface Source permits Env, Key, None, Custom {
        String type();
    }

    /** Environment variables are read when a request is sent. */
    public record Env(List<String> vars) implements Source {
        @Override
        public String type() {
            return "env";
        }
    }

    /** A key held directly. */
    public record Key(Secret key) implements Source {
        @Override
        public String type() {
            return "key";
        }
    }

    /** No credential is needed. */
    public record None() implements Source {
        @Override
        public String type() {
            return "none";
        }
    }

    /** A handler the provider owns: Bedrock SigV4, Vertex access tokens and OAuth, bearer tokens. */
    public record Custom(Auth.Definition handler) implements Source {
        @Override
        public String type() {
            return "custom";
        }
    }

    /** A source whose handler signs or authorizes each request itself (upstream {@code custom}). */
    public static Source custom(Auth.Definition handler) {
        return new Custom(handler);
    }

    /** The handler behind a custom source, or null (upstream {@code handlerOf}). */
    public static Auth.Definition handlerOf(Source source) {
        return source instanceof Custom c ? c.handler() : null;
    }

    /** What an API's own auth implies without a key: its environment variables, or its handler (upstream {@code sourceOf}). */
    public static Source sourceOf(Object auth) {
        if (auth == null) return new None();
        if (auth instanceof Auth.ApiKey key) return new Env(key.env());
        return custom((Auth.Definition) auth);
    }
}
