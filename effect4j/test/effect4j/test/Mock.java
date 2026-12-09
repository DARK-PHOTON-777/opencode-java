package effect4j.test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/// bun `mock()` / jest `fn()`. Usable as Supplier/Function/BiFunction/Consumer/Runnable/Callable or via `call(...)`.
public final class Mock implements Supplier<Object>, Function<Object, Object>,
        Consumer<Object>, Runnable, Callable<Object> {

    @FunctionalInterface
    public interface Impl {
        Object apply(Object... args) throws Throwable;
    }

    private final List<List<Object>> calls = new ArrayList<>();
    private final List<Object> results = new ArrayList<>();
    private final Deque<Impl> once = new ArrayDeque<>();
    private Impl impl = args -> null;

    public static Mock fn() {
        return new Mock();
    }

    public static Mock fn(Impl impl) {
        return new Mock().mockImplementation(impl);
    }

    /// `mock(impl)` alias.
    public static Mock mock(Impl impl) {
        return fn(impl);
    }

    public Mock mockImplementation(Impl i) {
        this.impl = i;
        return this;
    }

    public Mock mockImplementationOnce(Impl i) {
        once.add(i);
        return this;
    }

    public Mock mockReturnValue(Object v) {
        return mockImplementation(a -> v);
    }

    public Mock mockReturnValueOnce(Object v) {
        return mockImplementationOnce(a -> v);
    }

    public Mock mockThrow(Throwable t) {
        return mockImplementation(a -> {
            throw t;
        });
    }

    /// `mockResolvedValue`: returns an effect4j Effect succeeding with v.
    public Mock mockResolvedValue(Object v) {
        return mockReturnValue(effect4j.Effect.succeed(v));
    }

    /// `mockRejectedValue`: returns an Effect failing with e.
    public Mock mockRejectedValue(Object e) {
        return mockReturnValue(effect4j.Effect.fail(e));
    }

    public Mock mockClear() {
        calls.clear();
        results.clear();
        return this;
    }

    public Mock mockReset() {
        mockClear();
        once.clear();
        impl = a -> null;
        return this;
    }

    /// `fn.mock.calls`
    public List<List<Object>> calls() {
        return calls;
    }

    /// `fn.mock.results` values (thrown results are recorded as the Throwable).
    public List<Object> results() {
        return results;
    }

    public List<Object> lastCall() {
        return calls.isEmpty() ? null : calls.get(calls.size() - 1);
    }

    public Object call(Object... args) {
        calls.add(Arrays.asList(args));
        Impl i = once.isEmpty() ? impl : once.poll();
        try {
            Object r = i.apply(args);
            results.add(r);
            return r;
        } catch (Throwable t) {
            results.add(t);
            throw T.sneaky(t);
        }
    }

    @Override
    public Object get() {
        return call();
    }

    @Override
    public Object apply(Object a) {
        return call(a);
    }

    public BiFunction<Object, Object, Object> asBiFunction() {
        return this::call;
    }

    @Override
    public void accept(Object a) {
        call(a);
    }

    @Override
    public void run() {
        call();
    }

    @Override
    public Object call() {
        return call(new Object[0]);
    }
}
