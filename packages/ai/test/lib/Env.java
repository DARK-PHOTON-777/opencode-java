package opencode.ai.lib;

import effect4j.Effect;
import java.util.HashMap;
import java.util.Map;
import opencode.ai.route.Auth;

/**
 * Port of {@code ai/test/lib/env.ts}: run code with environment overrides, restored afterwards.
 *
 * <p>Upstream mutates {@code process.env}. The JVM cannot change {@code System.getenv}, so the overrides are carried in
 * the {@link Auth#ENV} reference that the route layer's {@code Auth.config} reads. {@link #withProcessEnv} therefore works
 * for effects that read config through {@code Auth}; code that calls {@code System.getenv} directly does not see them.
 * {@link #inProcessEnv} (the synchronous form) is not supported: it dies with {@link UnsupportedOperationException}.
 */
public final class Env {
    private Env() {}

    /**
     * Upstream {@code withProcessEnv(env)(effect)}: the effect reads {@code env} (a {@code null} value removes the
     * variable for the duration) and everything else from the real environment.
     */
    public static <A, E> effect4j.Effect<A, E> withProcessEnv(Map<String, String> env, effect4j.Effect<A, E> effect) {
        Map<String, String> overrides = new HashMap<>(env);
        return Auth.withEnv(new OverlayEnv(overrides), effect);
    }

    /** Upstream {@code inProcessEnv(env, make)}: unsupported on the JVM (see class comment). */
    public static <A> A inProcessEnv(Map<String, String> env, java.util.function.Supplier<A> make) {
        throw new UnsupportedOperationException("runtime: process env is not mutable on the JVM; use withProcessEnv");
    }

    /** {@code System.getenv} with the overrides applied; a key present with a {@code null} value reads as absent. */
    private record OverlayEnv(Map<String, String> overrides) implements Map<String, String> {
        @Override
        public String get(Object name) {
            if (overrides.containsKey(name)) return overrides.get(name);
            return System.getenv(String.valueOf(name));
        }

        @Override public int size() { return System.getenv().size(); }
        @Override public boolean isEmpty() { return size() == 0; }
        @Override public boolean containsKey(Object key) { return get(key) != null; }
        @Override public boolean containsValue(Object value) { throw new UnsupportedOperationException(); }
        @Override public String put(String key, String value) { throw new UnsupportedOperationException(); }
        @Override public String remove(Object key) { throw new UnsupportedOperationException(); }
        @Override public void putAll(Map<? extends String, ? extends String> m) { throw new UnsupportedOperationException(); }
        @Override public void clear() { throw new UnsupportedOperationException(); }
        @Override public java.util.Set<String> keySet() { throw new UnsupportedOperationException(); }
        @Override public java.util.Collection<String> values() { throw new UnsupportedOperationException(); }
        @Override public java.util.Set<Entry<String, String>> entrySet() { throw new UnsupportedOperationException(); }
    }
}
