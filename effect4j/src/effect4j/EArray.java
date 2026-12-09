package effect4j;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/// Effect `Array` module (named EArray to avoid clashing with java.lang.reflect.Array).
public final class EArray {
    private EArray() {}

    public static <A> List<A> fromIterable(Iterable<A> it) {
        if (it instanceof List<A> l) return l;
        List<A> out = new ArrayList<>();
        it.forEach(out::add);
        return out;
    }

    /// Keeps first occurrences, using equals.
    public static <A> List<A> dedupe(Iterable<A> it) {
        return new ArrayList<>(new LinkedHashSet<>(fromIterable(it)));
    }

    public static <A> List<A> dedupeWith(Iterable<A> it, BiPredicate<A, A> eq) {
        List<A> out = new ArrayList<>();
        outer:
        for (A a : it) {
            for (A b : out) if (eq.test(a, b)) continue outer;
            out.add(a);
        }
        return out;
    }

    public static <A> List<A> takeWhile(Iterable<A> it, Predicate<A> p) {
        List<A> out = new ArrayList<>();
        for (A a : it) {
            if (!p.test(a)) break;
            out.add(a);
        }
        return out;
    }

    public static <A, B> List<B> filterMap(Iterable<A> it, Function<A, Option<B>> f) {
        List<B> out = new ArrayList<>();
        for (A a : it) if (f.apply(a) instanceof Option.Some<B> s) out.add(s.value());
        return out;
    }

    public static <A, B> List<B> map(Iterable<A> it, Function<A, B> f) {
        List<B> out = new ArrayList<>();
        for (A a : it) out.add(f.apply(a));
        return out;
    }

    public static <A> boolean isReadonlyArrayNonEmpty(List<A> l) {
        return !l.isEmpty();
    }

    public static <A> boolean isNonEmptyReadonlyArray(List<A> l) {
        return !l.isEmpty();
    }
}
