package effect4j.stream;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// A consumer of stream elements. `start()` makes a fresh Folder per run (and per transduce round).
/// Folder methods may throw `Eff.Failed` to fail with a typed error.
public interface Sink<In, Out, E> {
    Folder<In, Out> start();

    interface Folder<In, Out> {
        /// Feeds one element; returns true when the sink is finished and wants no more input.
        boolean offer(In a);

        /// The sink's result (called at end of input or after offer returned true).
        Out done();
    }

    static boolean isSink(Object o) {
        return o instanceof Sink;
    }

    static <A, E> Sink<A, List<A>, E> collectAll() {
        return () -> new Folder<>() {
            final List<A> out = new ArrayList<>();

            public boolean offer(A a) {
                out.add(a);
                return false;
            }

            public List<A> done() {
                return out;
            }
        };
    }

    static <A, E> Sink<A, Void, E> forEach(Consumer<A> f) {
        return () -> new Folder<>() {
            public boolean offer(A a) {
                f.accept(a);
                return false;
            }

            public Void done() {
                return null;
            }
        };
    }

    static <A, E> Sink<A, Void, E> drain() {
        return forEach(a -> {});
    }

    static <A, S, E> Sink<A, S, E> fold(Supplier<S> init, BiFunction<S, A, S> f) {
        return () -> new Folder<>() {
            S s = init.get();

            public boolean offer(A a) {
                s = f.apply(s, a);
                return false;
            }

            public S done() {
                return s;
            }
        };
    }

    /// Takes up to n elements per round (useful with transduce to chunk a stream).
    static <A, E> Sink<A, List<A>, E> take(int n) {
        return () -> new Folder<>() {
            final List<A> out = new ArrayList<>();

            public boolean offer(A a) {
                out.add(a);
                return out.size() >= n;
            }

            public List<A> done() {
                return out;
            }
        };
    }
}
