package opencode.core.filesystem;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Scope;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import opencode.core.State;

/**
 * Port of filesystem/location-watcher-policy.ts (namespace {@code LocationWatcherPolicy}). Holds the ignore list that
 * location watchers honour. Edits go through {@link State} transforms; observers are notified with the latest list.
 *
 * <p>STUB:makeLocationNode. The upstream {@code node} (AppNode registration) is not ported; {@link #layer()} builds
 * the service directly.
 */
public final class LocationWatcherPolicy {
    private LocationWatcherPolicy() {}

    /** Upstream {@code Editor}. */
    public interface Editor {
        void add(List<String> ignore);

        List<String> list();
    }

    /** Upstream {@code Interface}: a transformable state plus {@code current} and {@code observe}. */
    public interface Interface extends State.Transformable<Editor> {
        List<String> current();

        /** Registers a listener for the scope's lifetime; the registration's dispose removes it early. */
        Effect<State.Registration, Object> observe(Function<List<String>, Effect<?, ?>> listener);
    }

    /** Upstream {@code Service} tag (id {@code @opencode/LocationWatcherPolicy}). */
    public static final Context.Service<Interface> Service = Context.Service.of("@opencode/LocationWatcherPolicy", Interface.class);

    private static final class Data {
        final List<String> ignore = new ArrayList<>();
    }

    /** Builds the service. Listeners are notified after each batch with the latest policy. */
    public static Layer<Interface> layer() {
        return Layer.succeed(Service, new Impl());
    }

    private static final class Impl implements Interface {
        private final Set<Function<List<String>, Effect<?, ?>>> listeners = new LinkedHashSet<>();
        private final State.Interface<Data, Editor> state;

        Impl() {
            // Read per listener: a reentrant transform inside an earlier listener must reach later ones.
            this.state = State.create(new State.Options<Data, Editor>(
                    "location-watcher-policy",
                    Data::new,
                    d -> new Editor() {
                        @Override
                        public void add(List<String> ignore) {
                            d.ignore.addAll(ignore);
                        }

                        @Override
                        public List<String> list() {
                            return d.ignore;
                        }
                    },
                    (Data d) -> Effect.fn(() -> {
                        for (Function<List<String>, Effect<?, ?>> l : new ArrayList<>(listeners)) {
                            Eff.await((Effect<?, Object>) l.apply(current()));
                        }
                        return null;
                    })));
        }

        @Override
        public Effect<State.Registration, Object> transform(State.TransformCallback<Editor> transform) {
            return state.transform(transform);
        }

        @Override
        public Effect<Void, Object> reload() {
            return state.reload();
        }

        @Override
        public List<String> current() {
            return state.get().ignore;
        }

        @Override
        public Effect<State.Registration, Object> observe(Function<List<String>, Effect<?, ?>> listener) {
            return Effect.fn(() -> {
                Scope scope = Eff.await(Effect.<Scope, Object>service(Scope.TAG));
                boolean[] active = {true};
                Effect<Void, Object> dispose = Effect.sync(() -> {
                    if (active[0]) {
                        active[0] = false;
                        listeners.remove(listener);
                    }
                    return null;
                });
                listeners.add(listener);
                Eff.await(scope.addFinalizerEffect(dispose));
                return new State.Registration(dispose);
            });
        }
    }
}
