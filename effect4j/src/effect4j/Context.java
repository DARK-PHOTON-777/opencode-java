package effect4j;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

/// Immutable typed map from service tag to instance (copy-on-write).
public final class Context {

    /// Service tag; identity-based equality.
    public static final class Tag<S> {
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

        @Override
        public String toString() {
            return "Tag(" + id + ")";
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

    @SuppressWarnings("unchecked") // the map is only populated via add(Tag<S>, S)
    public <S> S get(Tag<S> tag) {
        Object v = services.get(tag);
        if (v == null) throw new NoSuchElementException("Service not found: " + tag);
        return (S) v;
    }

    /// Returns the service or null when absent.
    @SuppressWarnings("unchecked")
    public <S> S getOption(Tag<S> tag) {
        return (S) services.get(tag);
    }

    @Override
    public String toString() {
        return "Context" + services.keySet();
    }
}
