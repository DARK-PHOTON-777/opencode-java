package effect4j;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Supplier;

/// Immutable typed map from service key to instance (copy-on-write).
public final class Context {

    /// Service tag; identity-based equality.
    public static class Tag<S> {
        private final String id;
        private final Class<S> type;

        public Tag(String id, Class<S> type) {
            this.id = id;
            this.type = type;
        }

        public static <S> Tag<S> of(String id, Class<S> type) {
            return new Tag<>(id, type);
        }

        public String id() {
            return id;
        }

        public Class<S> type() {
            return type;
        }

        /// `yield* Tag`: the service from the running context (dies if missing).
        public <E> Effect<S, E> asEffect() {
            return ctx -> {
                try {
                    return Exit.succeed(ctx.get(this));
                } catch (NoSuchElementException e) {
                    return Exit.die(e);
                }
            };
        }

        /// `Tag.use(fn)`
        public <A, E> Effect<A, E> use(java.util.function.Function<S, Effect<A, E>> f) {
            return ctx -> {
                S s;
                try {
                    s = ctx.get(this);
                } catch (NoSuchElementException e) {
                    return Exit.die(e);
                }
                return f.apply(s).runExit(ctx);
            };
        }

        /// Layer providing this service.
        public Layer<S> layer(Effect<S, ?> build) {
            return Layer.effect(this, build);
        }

        @Override
        public String toString() {
            return "Tag(" + id + ")";
        }
    }

    /// `Context.Service`: keyed by its string id (two Services with the same id are the same key).
    public static class Service<S> extends Tag<S> {
        public Service(String id, Class<S> type) {
            super(id, type);
        }

        public static <S> Service<S> of(String id, Class<S> type) {
            return new Service<>(id, type);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Service<?> s && Objects.equals(id(), s.id());
        }

        @Override
        public int hashCode() {
            return Objects.hash("service", id());
        }

        @Override
        public String toString() {
            return "Service(" + id() + ")";
        }
    }

    /// Per-package alias used by the port conventions (`Context.Key<T>`).
    public static class Key<S> extends Service<S> {
        public Key(String id, Class<S> type) {
            super(id, type);
        }
    }

    /// `Context.Reference`: a service with a default value, so `get` never fails.
    public static final class Reference<S> extends Service<S> {
        private final Supplier<S> defaultValue;
        private volatile S cached;
        private volatile boolean computed;

        public Reference(String id, Class<S> type, Supplier<S> defaultValue) {
            super(id, type);
            this.defaultValue = defaultValue;
        }

        public static <S> Reference<S> of(String id, Class<S> type, Supplier<S> defaultValue) {
            return new Reference<>(id, type, defaultValue);
        }

        public S defaultValue() {
            if (!computed) {
                synchronized (this) {
                    if (!computed) {
                        cached = defaultValue.get();
                        computed = true;
                    }
                }
            }
            return cached;
        }

        @Override
        public String toString() {
            return "Reference(" + id() + ")";
        }
    }

    private static final Context EMPTY = new Context(Map.of());

    private final Map<Tag<?>, Object> services;

    private Context(Map<Tag<?>, Object> services) {
        this.services = services;
    }

    public static Context empty() {
        return EMPTY;
    }

    public static <S> Context make(Tag<S> tag, S value) {
        return EMPTY.add(tag, value);
    }

    public <S> Context add(Tag<S> tag, S value) {
        Map<Tag<?>, Object> copy = new HashMap<>(services);
        copy.put(tag, value);
        return new Context(Map.copyOf(copy));
    }

    /// Entries of `other` win over this context's entries.
    public Context merge(Context other) {
        if (other.services.isEmpty()) return this;
        if (services.isEmpty()) return other;
        Map<Tag<?>, Object> copy = new HashMap<>(services);
        copy.putAll(other.services);
        return new Context(Map.copyOf(copy));
    }

    public static Context merge(Context a, Context b) {
        return a.merge(b);
    }

    /// Keeps only the given tags.
    public Context pick(Tag<?>... tags) {
        Map<Tag<?>, Object> out = new HashMap<>();
        for (Tag<?> t : tags) {
            if (services.containsKey(t)) out.put(t, services.get(t));
        }
        return new Context(Map.copyOf(out));
    }

    /// Drops the given tags.
    public Context omit(Tag<?>... tags) {
        Map<Tag<?>, Object> copy = new HashMap<>(services);
        for (Tag<?> t : tags) copy.remove(t);
        return new Context(Map.copyOf(copy));
    }

    public boolean has(Tag<?> tag) {
        return services.containsKey(tag);
    }

    public int size() {
        return services.size();
    }

    /// Throws NoSuchElementException when absent (References fall back to their default).
    @SuppressWarnings("unchecked") // the map is only populated via add(Tag<S>, S)
    public <S> S get(Tag<S> tag) {
        Object v = services.get(tag);
        if (v != null) return (S) v;
        if (tag instanceof Reference<S> r) return r.defaultValue();
        throw new NoSuchElementException("Service not found: " + tag);
    }

    /// Returns the service or null when absent (References fall back to their default).
    @SuppressWarnings("unchecked")
    public <S> S getOption(Tag<S> tag) {
        Object v = services.get(tag);
        if (v != null) return (S) v;
        if (tag instanceof Reference<S> r) return r.defaultValue();
        return null;
    }

    /// Option-returning variant of getOption.
    public <S> Option<S> getOptional(Tag<S> tag) {
        return Option.fromNullable(getOption(tag));
    }

    @Override
    public String toString() {
        return "Context" + services.keySet();
    }
}
