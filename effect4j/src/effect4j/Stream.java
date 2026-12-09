package effect4j;

import effect4j.stream.Pull;
import effect4j.stream.PullInputStream;
import effect4j.stream.PullIterator;
import effect4j.stream.Pumps;
import effect4j.stream.Sink;
import effect4j.stream.Step;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/// Effect's `Stream<A, E>` on virtual threads. A Stream is a lazy description: running it opens a
/// {@link Pull} (pull-based, blocking, single consumer). Typed errors flow in the E channel (Step.Fail),
/// defects as Step.Die. Resources are released by Pull.close(), which every run* operator calls in a
/// finally; concurrent operators (merge, interruptWhen, debounce, mapEffect with concurrency) use
/// virtual threads + bounded blocking queues and are torn down by interrupting them on close.
/// Both data-first statics (`Stream.map(s, f)`) and pipe-style instance methods (`s.map(f)`) exist.
public final class Stream<A, E> {

    @FunctionalInterface
    public interface Opener<A, E> {
        Pull<A, E> open(Context ctx);
    }

    /// Blocking source of elements (adapter point for Queue / PubSub subscriptions). take() returns
    /// Option.none() when the source is closed/exhausted.
    public interface Source<A> {
        Option<A> take() throws InterruptedException;

        default void close() {}
    }

    /// Result of one paginate step: the elements of the page and the next state (none = finished).
    public record Page<A, S>(List<A> items, Option<S> next) {}

    /// Result of one mapAccum step.
    public record Acc<S, B>(S state, List<B> out) {}

    private final Opener<A, E> opener;

    private Stream(Opener<A, E> opener) {
        this.opener = opener;
    }

    public Pull<A, E> open(Context ctx) {
        return opener.open(ctx);
    }

    public static <A, E> Stream<A, E> fromOpener(Opener<A, E> opener) {
        return new Stream<>(opener);
    }

    public static boolean isStream(Object o) {
        return o instanceof Stream;
    }

    // ------------------------------------------------------------------ internals

    @SuppressWarnings("unchecked")
    private static <A, E> Step<A, E> guard(Supplier<Step<A, E>> s) {
        try {
            return s.get();
        } catch (Eff.Failed f) {
            return Step.fail((E) f.error());
        } catch (Throwable t) {
            return Step.die(t);
        }
    }

    private static <X, E> Step<X, E> toStep(Exit<X, E> ex) {
        return switch (ex) {
            case Exit.Success<X, E> s -> Step.emit(s.value());
            case Exit.Failure<X, E> f -> Step.fail(f.error());
            case Exit.Die<X, E> d -> Step.die(d.defect());
        };
    }

    private static <X, E> Step<X, E> runEff(Effect<X, E> eff, Context ctx) {
        return guard(() -> toStep(eff.runExit(ctx)));
    }

    private static <X, E> Exit<X, E> stepToExit(Step<?, E> s) {
        return switch (s) {
            case Step.Fail<?, E> f -> Exit.fail(f.error());
            case Step.Die<?, E> d -> Exit.die(d.defect());
            default -> throw new IllegalStateException("not terminal failure");
        };
    }

    private abstract static class Wrap<A, B, E, E2> implements Pull<B, E2> {
        final Pull<A, E> up;

        Wrap(Pull<A, E> up) {
            this.up = up;
        }

        @Override
        public void close() {
            up.close();
        }
    }

    private static <A, B, E, E2> Stream<B, E2> via(
            Stream<A, E> self, Function<Pull<A, E>, Pull<B, E2>> f) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = self.open(ctx);
            try {
                return f.apply(up);
            } catch (Throwable t) {
                up.close();
                throw t;
            }
        });
    }

    /// 1-to-many stateful transform used by decodeText, splitLines, mapAccum, flatten...
    private static <A, B, E> Pull<B, E> expand(
            Pull<A, E> up, Function<A, List<B>> onEmit, Supplier<List<B>> onEnd) {
        ArrayDeque<B> out = new ArrayDeque<>();
        return new Wrap<A, B, E, E>(up) {
            boolean ended;

            @Override
            public Step<B, E> pull() {
                while (true) {
                    if (!out.isEmpty()) return Step.emit(out.poll());
                    if (ended) return Step.end();
                    Step<A, E> s = up.pull();
                    switch (s) {
                        case Step.Emit<A, E> e -> {
                            Step<B, E> r = guard(() -> {
                                out.addAll(onEmit.apply(e.value()));
                                return null;
                            });
                            if (r != null) return r;
                        }
                        case Step.End<A, E> e -> {
                            ended = true;
                            Step<B, E> r = guard(() -> {
                                out.addAll(onEnd.get());
                                return null;
                            });
                            if (r != null) return r;
                        }
                        default -> {
                            return Step.retype(s);
                        }
                    }
                }
            }
        };
    }

    // ------------------------------------------------------------------ constructors

    public static <A, E> Stream<A, E> empty() {
        return new Stream<>(ctx -> Step::end);
    }

    public static <A, E> Stream<A, E> succeed(A a) {
        return fromIterable(List.of(a));
    }

    @SafeVarargs
    public static <A, E> Stream<A, E> make(A... as) {
        return fromIterable(Arrays.asList(as));
    }

    public static <A, E> Stream<A, E> fail(E e) {
        return new Stream<>(ctx -> () -> Step.fail(e));
    }

    public static <A, E> Stream<A, E> die(Throwable t) {
        return new Stream<>(ctx -> () -> Step.die(t));
    }

    /// Never emits and never ends; unblocks only when interrupted/closed.
    public static <A, E> Stream<A, E> never() {
        return new Stream<>(ctx -> () -> {
            try {
                Thread.sleep(Long.MAX_VALUE);
                return Step.end();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Step.die(ie);
            }
        });
    }

    public static <A, E> Stream<A, E> fromIterable(Iterable<? extends A> items) {
        return new Stream<>(ctx -> {
            Iterator<? extends A> it = items.iterator();
            return () -> guard(() -> it.hasNext() ? Step.emit(it.next()) : Step.end());
        });
    }

    /// Iterator-backed stream (stand-in for fromAsyncIterable); iterator exceptions become typed failures.
    public static <A, E> Stream<A, E> fromAsyncIterable(Iterable<? extends A> items, Function<Throwable, E> onError) {
        return new Stream<>(ctx -> {
            Iterator<? extends A> it = items.iterator();
            return new Pull<A, E>() {
                public Step<A, E> pull() {
                    try {
                        return it.hasNext() ? Step.emit(it.next()) : Step.end();
                    } catch (Eff.Failed f) {
                        throw f;
                    } catch (Throwable t) {
                        return Step.fail(onError.apply(t));
                    }
                }

                public void close() {
                    if (it instanceof AutoCloseable c) {
                        try {
                            c.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            };
        });
    }

    public static <A, E> Stream<A, E> fromEffect(Effect<A, E> eff) {
        return new Stream<>(ctx -> new Pull<A, E>() {
            boolean done;

            public Step<A, E> pull() {
                if (done) return Step.end();
                done = true;
                return runEff(eff, ctx);
            }
        });
    }

    public static <A, E> Stream<A, E> fromIterableEffect(Effect<? extends Iterable<? extends A>, E> eff) {
        return Stream.<A, E>unwrap(eff.map(it -> Stream.<A, E>fromIterable(it)));
    }

    public static <A, E> Stream<A, E> suspend(Supplier<Stream<A, E>> s) {
        return unwrap(Effect.<Stream<A, E>, E>sync(s));
    }

    /// Flattens an effect producing a stream; the effect runs on first pull, its failure fails the stream.
    public static <A, E> Stream<A, E> unwrap(Effect<Stream<A, E>, E> eff) {
        return new Stream<>(ctx -> new Pull<A, E>() {
            Pull<A, E> inner;
            Step<A, E> failed;

            public Step<A, E> pull() {
                if (failed != null) return failed;
                if (inner == null) {
                    Step<Stream<A, E>, E> r = runEff(eff, ctx);
                    if (r instanceof Step.Emit<Stream<A, E>, E> e) {
                        try {
                            inner = e.value().open(ctx);
                        } catch (Throwable t) {
                            return failed = Step.die(t);
                        }
                    } else {
                        return failed = Step.retype(r);
                    }
                }
                return inner.pull();
            }

            public void close() {
                if (inner != null) inner.close();
            }
        });
    }

    /// A one-element stream holding a resource that is released when the stream finishes or is closed.
    public static <R, E> Stream<R, E> acquireRelease(Effect<R, E> acquire, Function<R, Effect<?, ?>> release) {
        return new Stream<>(ctx -> new Pull<R, E>() {
            int state; // 0 new, 1 acquired, 2 released
            R res;

            public Step<R, E> pull() {
                if (state == 0) {
                    Step<R, E> s = runEff(acquire, ctx);
                    if (s instanceof Step.Emit<R, E> e) {
                        res = e.value();
                        state = 1;
                    } else {
                        state = 2;
                    }
                    return s;
                }
                Step<R, E> fin = releaseNow();
                return fin != null ? fin : Step.end();
            }

            Step<R, E> releaseNow() {
                if (state != 1) return null;
                state = 2;
                Exit<?, ?> ex = guardExit(() -> release.apply(res).runExit(ctx));
                return ex instanceof Exit.Die<?, ?> d ? Step.die(d.defect()) : null;
            }

            public void close() {
                releaseNow();
            }
        });
    }

    private static Exit<?, ?> guardExit(Supplier<Exit<?, ?>> s) {
        try {
            return s.get();
        } catch (Throwable t) {
            return Exit.die(t);
        }
    }

    /// Runs `finalizer` exactly once when the stream ends, fails, or is closed early.
    public static <A, E> Stream<A, E> ensuring(Stream<A, E> self, Effect<?, ?> finalizer) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = self.open(ctx);
            return new Pull<A, E>() {
                boolean done;

                Throwable terminate() {
                    if (done) return null;
                    done = true;
                    up.close();
                    return guardExit(() -> finalizer.runExit(ctx)) instanceof Exit.Die<?, ?> d ? d.defect() : null;
                }

                public Step<A, E> pull() {
                    if (done) return Step.end();
                    Step<A, E> s = up.pull();
                    if (s instanceof Step.Emit) return s;
                    Throwable t = terminate();
                    return t != null && s instanceof Step.End ? Step.die(t) : s;
                }

                public void close() {
                    terminate();
                }
            };
        });
    }

    public static <A, E> Stream<A, E> paginate(Object seed, Function<Object, Effect<Page<A, Object>, E>> f) {
        return Stream.<Object, A, E>paginateS(seed, f);
    }

    public static <S, A, E> Stream<A, E> paginateS(S seed, Function<S, Effect<Page<A, S>, E>> f) {
        return new Stream<>(ctx -> new Pull<A, E>() {
            final ArrayDeque<A> buf = new ArrayDeque<>();
            Option<S> cursor = Option.some(seed);

            public Step<A, E> pull() {
                while (true) {
                    if (!buf.isEmpty()) return Step.emit(buf.poll());
                    if (cursor.isNone()) return Step.end();
                    S s = cursor.getOrNull();
                    Step<Page<A, S>, E> r = guard(() -> runEff(f.apply(s), ctx));
                    if (r instanceof Step.Emit<Page<A, S>, E> e) {
                        buf.addAll(e.value().items());
                        cursor = e.value().next();
                    } else {
                        cursor = Option.none();
                        return Step.retype(r);
                    }
                }
            }
        });
    }

    /// Reads a java.io.InputStream in byte[] chunks; IO errors map through onError. Closed on finish/close.
    public static <E> Stream<byte[], E> fromInputStream(
            Supplier<InputStream> open, Function<Throwable, E> onError, int chunkSize) {
        return new Stream<>(ctx -> new Pull<byte[], E>() {
            InputStream in;
            boolean done;

            public Step<byte[], E> pull() {
                if (done) return Step.end();
                try {
                    if (in == null) in = open.get();
                    byte[] buf = new byte[chunkSize];
                    int n = in.read(buf);
                    if (n < 0) {
                        close();
                        return Step.end();
                    }
                    return Step.emit(n == buf.length ? buf : Arrays.copyOf(buf, n));
                } catch (IOException e) {
                    close();
                    return Step.fail(onError.apply(e));
                } catch (Throwable t) {
                    close();
                    return Step.die(t);
                }
            }

            public void close() {
                done = true;
                if (in != null) {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                    }
                    in = null;
                }
            }
        });
    }

    /// Stream over a blocking Source (adapter for queues / pubsub subscriptions).
    public static <A, E> Stream<A, E> fromSource(Source<A> src) {
        return new Stream<>(ctx -> new Pull<A, E>() {
            boolean done;

            public Step<A, E> pull() {
                if (done) return Step.end();
                try {
                    Option<A> o = src.take();
                    if (o.isNone()) {
                        done = true;
                        return Step.end();
                    }
                    return Step.emit(o.getOrNull());
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return Step.die(ie);
                }
            }

            public void close() {
                done = true;
                src.close();
            }
        });
    }

    /// Takes from a Queue until it is ended (Done) or failed; does not shut the queue down.
    @SuppressWarnings("unchecked")
    public static <A, E> Stream<A, E> fromQueue(Queue<A, E> q) {
        return queueStream(ctx -> q, false);
    }

    /// Alias of fromQueue for a subscription queue; shutting the subscription down ends the stream.
    public static <A, E> Stream<A, E> fromSubscription(Queue<A, ?> sub) {
        @SuppressWarnings("unchecked")
        Queue<A, E> q = (Queue<A, E>) sub;
        return queueStream(ctx -> q, false);
    }

    /// Subscribes when the stream is run and unsubscribes (shuts the subscription queue down) on close.
    public static <A, E> Stream<A, E> fromPubSub(PubSub<A> ps) {
        return queueStream(ctx -> {
            @SuppressWarnings("unchecked")
            Queue<A, E> q = (Queue<A, E>) (Queue<A, ?>) PubSub.<A, E>subscribe(ps).runExit(ctx).getOrThrow();
            return q;
        }, true);
    }

    @SuppressWarnings("unchecked")
    private static <A, E> Stream<A, E> queueStream(Function<Context, Queue<A, E>> get, boolean shutdownOnClose) {
        return new Stream<>(ctx -> {
            Queue<A, E> q = get.apply(ctx);
            return new Pull<A, E>() {
                boolean done;

                public Step<A, E> pull() {
                    if (done) return Step.end();
                    Step<A, Object> s = guard(() -> toStep(Queue.take(q).runExit(ctx)));
                    if (s instanceof Step.Fail<A, Object> f) {
                        done = true;
                        return f.error() instanceof Cause.Done ? Step.end() : Step.fail((E) f.error());
                    }
                    if (!(s instanceof Step.Emit)) done = true;
                    return (Step<A, E>) (Step<A, ?>) s;
                }

                public void close() {
                    done = true;
                    if (shutdownOnClose) Queue.shutdownUnsafe(q);
                }
            };
        });
    }

    public Stream<A, E> debounce(effect4j.Duration d) {
        return debounce(effect4j.Duration.toJava(d));
    }

    public static <A, E> Stream<A, E> debounce(Stream<A, E> s, effect4j.Duration d) {
        return s.debounce(d);
    }

    // ------------------------------------------------------------------ transforms (data-first statics)

    public static <A, B, E> Stream<B, E> map(Stream<A, E> s, Function<A, B> f) {
        return s.map(f);
    }

    public static <A, E> Stream<A, E> filter(Stream<A, E> s, Predicate<A> p) {
        return s.filter(p);
    }

    public static <A, B, E> Stream<B, E> mapEffect(Stream<A, E> s, Function<A, Effect<B, E>> f) {
        return s.mapEffect(f);
    }

    public static <A, B, E> Stream<B, E> mapEffect(Stream<A, E> s, Function<A, Effect<B, E>> f, int concurrency) {
        return s.mapEffect(f, concurrency);
    }

    public static <A, E> Stream<A, E> filterEffect(Stream<A, E> s, Function<A, Effect<Boolean, E>> p) {
        return s.filterEffect(p);
    }

    public static <A, E> Stream<A, E> tap(Stream<A, E> s, Function<A, Effect<?, E>> f) {
        return s.tap(f);
    }

    public static <A, E, E2> Stream<A, E2> mapError(Stream<A, E> s, Function<E, E2> f) {
        return s.mapError(f);
    }

    public static <A, E> Stream<A, E> concat(Stream<A, E> a, Stream<A, E> b) {
        return a.concat(b);
    }

    public static <A, E> Stream<A, E> merge(Stream<A, E> a, Stream<A, E> b) {
        return a.merge(b);
    }

    public static <A, B, E> Stream<B, E> flatMap(Stream<A, E> s, Function<A, Stream<B, E>> f) {
        return s.flatMap(f);
    }

    public static <A, E> Stream<A, E> takeUntil(Stream<A, E> s, Predicate<A> p) {
        return s.takeUntil(p);
    }

    public static <A, E> Stream<A, E> interruptWhen(Stream<A, E> s, Effect<?, E> eff) {
        return s.interruptWhen(eff);
    }

    public static <A, E> Stream<A, E> debounce(Stream<A, E> s, Duration d) {
        return s.debounce(d);
    }

    public static <A, E> Stream<A, E> provideContext(Stream<A, E> s, Context extra) {
        return s.provideContext(extra);
    }

    public static <A, E> Stream<A, E> take(Stream<A, E> s, long n) {
        return s.take(n);
    }

    public static <A, B, E> Stream<B, E> transduce(Stream<A, E> s, Sink<A, B, E> sink) {
        return s.transduce(sink);
    }

    public static <E> Stream<String, E> decodeText(Stream<byte[], E> s) {
        return s.decodeTextUnchecked();
    }

    public static <E> Stream<String, E> splitLines(Stream<String, E> s) {
        return s.splitLinesUnchecked();
    }

    // ------------------------------------------------------------------ transforms (instance)

    public <B> Stream<B, E> map(Function<A, B> f) {
        return via(this, up -> new Wrap<A, B, E, E>(up) {
            public Step<B, E> pull() {
                Step<A, E> s = up.pull();
                if (s instanceof Step.Emit<A, E> e) return guard(() -> Step.emit(f.apply(e.value())));
                return Step.retype(s);
            }
        });
    }

    public Stream<A, E> filter(Predicate<A> p) {
        return via(this, up -> new Wrap<A, A, E, E>(up) {
            public Step<A, E> pull() {
                while (true) {
                    Step<A, E> s = up.pull();
                    if (!(s instanceof Step.Emit<A, E> e)) return s;
                    Step<A, E> r = guard(() -> p.test(e.value()) ? s : null);
                    if (r != null) return r;
                }
            }
        });
    }

    public Stream<A, E> filterEffect(Function<A, Effect<Boolean, E>> p) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Wrap<A, A, E, E>(up) {
                public Step<A, E> pull() {
                    while (true) {
                        Step<A, E> s = up.pull();
                        if (!(s instanceof Step.Emit<A, E> e)) return s;
                        Step<Boolean, E> r = guard(() -> runEff(p.apply(e.value()), ctx));
                        if (r instanceof Step.Emit<Boolean, E> b) {
                            if (b.value()) return s;
                        } else {
                            return Step.retype(r);
                        }
                    }
                }
            };
        });
    }

    public Stream<A, E> tap(Function<A, Effect<?, E>> f) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Wrap<A, A, E, E>(up) {
                @SuppressWarnings("unchecked")
                public Step<A, E> pull() {
                    Step<A, E> s = up.pull();
                    if (!(s instanceof Step.Emit<A, E> e)) return s;
                    Step<Object, E> r = guard(() -> runEff((Effect<Object, E>) f.apply(e.value()), ctx));
                    return r instanceof Step.Emit ? s : Step.retype(r);
                }
            };
        });
    }

    public <B> Stream<B, E> mapEffect(Function<A, Effect<B, E>> f) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Wrap<A, B, E, E>(up) {
                public Step<B, E> pull() {
                    Step<A, E> s = up.pull();
                    if (!(s instanceof Step.Emit<A, E> e)) return Step.retype(s);
                    return guard(() -> runEff(f.apply(e.value()), ctx));
                }
            };
        });
    }

    /// Ordered mapEffect with up to `concurrency` effects in flight (each on its own virtual thread).
    public <B> Stream<B, E> mapEffect(Function<A, Effect<B, E>> f, int concurrency) {
        if (concurrency <= 1) return mapEffect(f);
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
            ArrayDeque<CompletableFuture<Step<B, E>>> window = new ArrayDeque<>();
            return new Wrap<A, B, E, E>(up) {
                boolean upEnded;

                public Step<B, E> pull() {
                    while (!upEnded && window.size() < concurrency) {
                        Step<A, E> s = up.pull();
                        if (s instanceof Step.Emit<A, E> e) {
                            window.add(CompletableFuture.supplyAsync(
                                    () -> guard(() -> runEff(f.apply(e.value()), ctx)), exec));
                        } else {
                            upEnded = true;
                            if (!(s instanceof Step.End)) window.add(CompletableFuture.completedFuture(Step.retype(s)));
                        }
                    }
                    CompletableFuture<Step<B, E>> head = window.poll();
                    if (head == null) return Step.end();
                    try {
                        Step<B, E> r = head.get();
                        if (!(r instanceof Step.Emit)) {
                            upEnded = true;
                            window.clear();
                        }
                        return r;
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return Step.die(ie);
                    } catch (Exception ex) {
                        return Step.die(ex.getCause() != null ? ex.getCause() : ex);
                    }
                }

                public void close() {
                    exec.shutdownNow();
                    up.close();
                }
            };
        });
    }

    public <E2> Stream<A, E2> mapError(Function<E, E2> f) {
        return via(this, up -> new Wrap<A, A, E, E2>(up) {
            public Step<A, E2> pull() {
                Step<A, E> s = up.pull();
                if (s instanceof Step.Fail<A, E> fl) return guard(() -> Step.fail(f.apply(fl.error())));
                return Step.retypeError(s);
            }
        });
    }

    /// On typed failure, continues with the stream produced by the handler.
    public <E2> Stream<A, E2> catchAll(Function<E, Stream<A, E2>> handler) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Pull<A, E2>() {
                Pull<A, E2> alt;

                public Step<A, E2> pull() {
                    if (alt != null) return alt.pull();
                    Step<A, E> s = up.pull();
                    if (s instanceof Step.Fail<A, E> fl) {
                        up.close();
                        Step<A, E2> r = guard(() -> {
                            alt = handler.apply(fl.error()).open(ctx);
                            return null;
                        });
                        return r != null ? r : alt.pull();
                    }
                    return Step.retypeError(s);
                }

                public void close() {
                    up.close();
                    if (alt != null) alt.close();
                }
            };
        });
    }

    public Stream<A, E> concat(Stream<A, E> other) {
        return new Stream<>(ctx -> new Pull<A, E>() {
            Pull<A, E> first = open(ctx);
            Pull<A, E> second;

            public Step<A, E> pull() {
                if (second == null) {
                    Step<A, E> s = first.pull();
                    if (!(s instanceof Step.End)) return s;
                    first.close();
                    Step<A, E> r = guard(() -> {
                        second = other.open(ctx);
                        return null;
                    });
                    if (r != null) return r;
                }
                return second.pull();
            }

            public void close() {
                first.close();
                if (second != null) second.close();
            }
        });
    }

    public <B> Stream<B, E> flatMap(Function<A, Stream<B, E>> f) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Wrap<A, B, E, E>(up) {
                Pull<B, E> cur;

                public Step<B, E> pull() {
                    while (true) {
                        if (cur != null) {
                            Step<B, E> s = cur.pull();
                            if (!(s instanceof Step.End)) return s;
                            cur.close();
                            cur = null;
                        }
                        Step<A, E> o = up.pull();
                        if (!(o instanceof Step.Emit<A, E> e)) return Step.retype(o);
                        Step<B, E> r = guard(() -> {
                            cur = f.apply(e.value()).open(ctx);
                            return null;
                        });
                        if (r != null) return r;
                    }
                }

                public void close() {
                    if (cur != null) cur.close();
                    up.close();
                }
            };
        });
    }

    /// Interleaves two streams as elements become available; fails on the first failure.
    public Stream<A, E> merge(Stream<A, E> other) {
        return new Stream<>(ctx -> {
            Pull<A, E> a = open(ctx);
            Pull<A, E> b;
            try {
                b = other.open(ctx);
            } catch (Throwable t) {
                a.close();
                throw t;
            }
            return new Pumps<A, E>(16).attach(a).attach(b).start();
        });
    }

    /// Ends the stream when `signal` succeeds; fails the stream if it fails. Upstream is interrupted.
    public Stream<A, E> interruptWhen(Effect<?, E> signal) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Pumps<A, E>(16)
                    .attach(up)
                    .task(q -> {
                        Exit<?, E> ex = signal.runExit(ctx);
                        if (Thread.currentThread().isInterrupted()) return;
                        try {
                            q.put(Stream.<A, E>haltStep(ex));
                        } catch (InterruptedException ignored) {
                        }
                    })
                    .start();
        });
    }

    private static <A, E> Step<A, E> haltStep(Exit<?, E> ex) {
        return switch (ex) {
            case Exit.Failure<?, E> f -> Step.fail(f.error());
            case Exit.Die<?, E> d -> Step.die(d.defect());
            case Exit.Success<?, E> s -> Step.end();
        };
    }

    /// Emits an element only after `quiet` has passed with no newer element.
    public Stream<A, E> debounce(Duration quiet) {
        return new Stream<>(ctx -> {
            Pumps<A, E> pumps = new Pumps<A, E>(1024).attach(open(ctx)).start();
            long nanos = quiet.toNanos();
            return new Pull<A, E>() {
                A pending;
                boolean has;

                public Step<A, E> pull() {
                    while (true) {
                        Step<A, E> s = has ? pumps.poll(nanos, TimeUnit.NANOSECONDS) : pumps.pull();
                        if (s == null) {
                            has = false;
                            return Step.emit(pending);
                        }
                        switch (s) {
                            case Step.Emit<A, E> e -> {
                                pending = e.value();
                                has = true;
                            }
                            case Step.End<A, E> e -> {
                                if (has) {
                                    has = false;
                                    return Step.emit(pending);
                                }
                                return s;
                            }
                            default -> {
                                return s;
                            }
                        }
                    }
                }

                public void close() {
                    pumps.close();
                }
            };
        });
    }

    /// Ends after (and including) the first element satisfying the predicate.
    public Stream<A, E> takeUntil(Predicate<A> p) {
        return via(this, up -> new Wrap<A, A, E, E>(up) {
            boolean done;

            public Step<A, E> pull() {
                if (done) return Step.end();
                Step<A, E> s = up.pull();
                if (s instanceof Step.Emit<A, E> e) {
                    Step<A, E> r = guard(() -> {
                        if (p.test(e.value())) done = true;
                        return s;
                    });
                    return r;
                }
                return s;
            }
        });
    }

    public Stream<A, E> takeWhile(Predicate<A> p) {
        return via(this, up -> new Wrap<A, A, E, E>(up) {
            boolean done;

            public Step<A, E> pull() {
                if (done) return Step.end();
                Step<A, E> s = up.pull();
                if (s instanceof Step.Emit<A, E> e) {
                    return guard(() -> {
                        if (p.test(e.value())) return s;
                        done = true;
                        return Step.end();
                    });
                }
                return s;
            }
        });
    }

    public Stream<A, E> take(long n) {
        return via(this, up -> new Wrap<A, A, E, E>(up) {
            long left = n;

            public Step<A, E> pull() {
                if (left <= 0) return Step.end();
                Step<A, E> s = up.pull();
                if (s instanceof Step.Emit) left--;
                return s;
            }
        });
    }

    public Stream<A, E> drop(long n) {
        return via(this, up -> new Wrap<A, A, E, E>(up) {
            long left = n;

            public Step<A, E> pull() {
                while (true) {
                    Step<A, E> s = up.pull();
                    if (s instanceof Step.Emit && left > 0) {
                        left--;
                        continue;
                    }
                    return s;
                }
            }
        });
    }

    public <B> Stream<B, E> mapConcat(Function<A, ? extends Iterable<B>> f) {
        return via(this, up -> expand(up, a -> {
            List<B> out = new ArrayList<>();
            f.apply(a).forEach(out::add);
            return out;
        }, List::of));
    }

    public <S, B> Stream<B, E> mapAccum(Supplier<S> init, BiFunction<S, A, Acc<S, B>> f) {
        return via(this, up -> {
            Object[] st = {init.get()};
            return expand(up, a -> {
                @SuppressWarnings("unchecked")
                Acc<S, B> r = f.apply((S) st[0], a);
                st[0] = r.state();
                return r.out();
            }, List::of);
        });
    }

    /// Effectful mapAccum (used by SSE framing). `onHalt` may emit trailing elements from the final state.
    public <S, B> Stream<B, E> mapAccumEffect(
            Supplier<S> init,
            BiFunction<S, A, Effect<Acc<S, B>, E>> f,
            Function<S, List<B>> onHalt) {
        return new Stream<>(ctx -> {
            Pull<A, E> up = open(ctx);
            return new Wrap<A, B, E, E>(up) {
                S state = init.get();
                final ArrayDeque<B> out = new ArrayDeque<>();
                boolean ended;

                public Step<B, E> pull() {
                    while (true) {
                        if (!out.isEmpty()) return Step.emit(out.poll());
                        if (ended) return Step.end();
                        Step<A, E> s = up.pull();
                        switch (s) {
                            case Step.Emit<A, E> e -> {
                                Step<Acc<S, B>, E> r = guard(() -> runEff(f.apply(state, e.value()), ctx));
                                if (r instanceof Step.Emit<Acc<S, B>, E> acc) {
                                    state = acc.value().state();
                                    out.addAll(acc.value().out());
                                } else {
                                    return Step.retype(r);
                                }
                            }
                            case Step.End<A, E> e -> {
                                ended = true;
                                if (onHalt != null) {
                                    Step<B, E> r = guard(() -> {
                                        out.addAll(onHalt.apply(state));
                                        return null;
                                    });
                                    if (r != null) return r;
                                }
                            }
                            default -> {
                                return Step.retype(s);
                            }
                        }
                    }
                }
            };
        });
    }

    public <B> Stream<B, E> mapAccumEffect(Supplier<?> init, BiFunction<Object, A, Effect<Acc<Object, B>, E>> f) {
        return this.<Object, B>mapAccumEffect(() -> init.get(), f, null);
    }

    /// Runs a Sink repeatedly over the stream, emitting each result (Effect's Stream.transduce).
    public <B> Stream<B, E> transduce(Sink<A, B, E> sink) {
        return via(this, up -> new Wrap<A, B, E, E>(up) {
            boolean ended;

            public Step<B, E> pull() {
                if (ended) return Step.end();
                Sink.Folder<A, B> fold;
                try {
                    fold = sink.start();
                } catch (Throwable t) {
                    return Step.die(t);
                }
                boolean any = false;
                while (true) {
                    Step<A, E> s = up.pull();
                    switch (s) {
                        case Step.Emit<A, E> e -> {
                            any = true;
                            Step<B, E> r = guard(() -> fold.offer(e.value()) ? Step.emit(fold.done()) : null);
                            if (r != null) return r;
                        }
                        case Step.End<A, E> e -> {
                            ended = true;
                            return any ? guard(() -> Step.emit(fold.done())) : Step.end();
                        }
                        default -> {
                            return Step.retype(s);
                        }
                    }
                }
            }
        });
    }

    public Stream<A, E> provideContext(Context extra) {
        return new Stream<>(ctx -> open(ctx.merge(extra)));
    }

    public Stream<A, E> ensuring(Effect<?, ?> finalizer) {
        return ensuring(this, finalizer);
    }

    // ---- text helpers (SSE framing: decodeText + splitLines + filter/mkString)

    /// UTF-8 decodes a stream of byte[] chunks, correctly handling multi-byte sequences split across
    /// chunks; strips a leading BOM. Only valid when A is byte[].
    @SuppressWarnings("unchecked")
    public Stream<String, E> decodeText() {
        return ((Stream<byte[], E>) this).decodeTextUnchecked();
    }

    @SuppressWarnings("unchecked")
    Stream<String, E> decodeTextUnchecked() {
        Stream<byte[], E> self = (Stream<byte[], E>) this;
        return via(self, up -> {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
            byte[][] carry = {new byte[0]};
            boolean[] first = {true};
            return expand(up, chunk -> {
                byte[] all = new byte[carry[0].length + chunk.length];
                System.arraycopy(carry[0], 0, all, 0, carry[0].length);
                System.arraycopy(chunk, 0, all, carry[0].length, chunk.length);
                ByteBuffer in = ByteBuffer.wrap(all);
                CharBuffer out = CharBuffer.allocate(all.length + 2);
                dec.decode(in, out, false);
                carry[0] = new byte[in.remaining()];
                in.get(carry[0]);
                return textOut(out, first);
            }, () -> {
                ByteBuffer in = ByteBuffer.wrap(carry[0]);
                CharBuffer out = CharBuffer.allocate(carry[0].length + 4);
                dec.decode(in, out, true);
                dec.flush(out);
                return textOut(out, first);
            });
        });
    }

    private static List<String> textOut(CharBuffer out, boolean[] first) {
        out.flip();
        String s = out.toString();
        if (first[0] && !s.isEmpty()) {
            first[0] = false;
            if (s.charAt(0) == '﻿') s = s.substring(1);
        }
        return s.isEmpty() ? List.of() : List.of(s);
    }

    /// Splits string chunks into lines on \n, \r\n or \r; a trailing unterminated line is emitted at end.
    @SuppressWarnings("unchecked")
    public Stream<String, E> splitLines() {
        return ((Stream<String, E>) this).splitLinesUnchecked();
    }

    @SuppressWarnings("unchecked")
    Stream<String, E> splitLinesUnchecked() {
        Stream<String, E> self = (Stream<String, E>) this;
        return via(self, up -> {
            StringBuilder sb = new StringBuilder();
            boolean[] lastCr = {false};
            return expand(up, chunk -> {
                List<String> lines = new ArrayList<>();
                for (int i = 0; i < chunk.length(); i++) {
                    char c = chunk.charAt(i);
                    if (lastCr[0]) {
                        lastCr[0] = false;
                        if (c == '\n') continue;
                    }
                    if (c == '\n') {
                        lines.add(sb.toString());
                        sb.setLength(0);
                    } else if (c == '\r') {
                        lines.add(sb.toString());
                        sb.setLength(0);
                        lastCr[0] = true;
                    } else {
                        sb.append(c);
                    }
                }
                return lines;
            }, () -> sb.length() > 0 ? List.of(sb.toString()) : List.of());
        });
    }

    // ------------------------------------------------------------------ running

    private interface Driver<A, E, R> {
        Exit<R, E> drive(Pull<A, E> p, Context ctx) throws Throwable;
    }

    @SuppressWarnings("unchecked")
    private static <A, E, R> Effect<R, E> drive(Stream<A, E> s, Driver<A, E, R> d) {
        return ctx -> {
            Pull<A, E> p = null;
            try {
                p = s.open(ctx);
                return d.drive(p, ctx);
            } catch (Eff.Failed f) {
                return Exit.fail((E) f.error());
            } catch (Throwable t) {
                return Exit.die(t);
            } finally {
                if (p != null) p.close();
            }
        };
    }

    /// Pulls until End; calls `each` per element; returns the terminal failure exit if any, else null.
    private static <A, E> Exit<Void, E> loop(Pull<A, E> p, java.util.function.Function<A, Exit<?, E>> each) {
        while (true) {
            Step<A, E> s = p.pull();
            switch (s) {
                case Step.Emit<A, E> e -> {
                    Exit<?, E> r = each.apply(e.value());
                    if (!(r instanceof Exit.Success)) return Stream.<E>failureOf(r);
                }
                case Step.End<A, E> e -> {
                    return Exit.succeed(null);
                }
                default -> {
                    return stepToExit(s);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E> Exit<Void, E> failureOf(Exit<?, E> r) {
        return (Exit<Void, E>) r;
    }

    public static <A, E> Effect<Void, E> runForEach(Stream<A, E> s, Function<A, Effect<?, E>> f) {
        return drive(s, (p, ctx) -> loop(p, a -> f.apply(a).runExit(ctx)));
    }

    public static <A, E> Effect<Void, E> runDrain(Stream<A, E> s) {
        return drive(s, (p, ctx) -> loop(p, a -> Exit.succeed(null)));
    }

    public static <A, E> Effect<List<A>, E> runCollect(Stream<A, E> s) {
        return drive(s, (p, ctx) -> {
            List<A> out = new ArrayList<>();
            Exit<Void, E> r = loop(p, a -> {
                out.add(a);
                return Exit.succeed(null);
            });
            return r instanceof Exit.Success ? Exit.succeed(out) : Exit.retype(r);
        });
    }

    public static <A, S, E> Effect<S, E> runFold(Stream<A, E> s, Supplier<S> init, BiFunction<S, A, S> f) {
        return drive(s, (p, ctx) -> {
            Object[] st = {init.get()};
            Exit<Void, E> r = loop(p, a -> {
                @SuppressWarnings("unchecked")
                S next = f.apply((S) st[0], a);
                st[0] = next;
                return Exit.succeed(null);
            });
            @SuppressWarnings("unchecked")
            Exit<S, E> out = r instanceof Exit.Success ? Exit.succeed((S) st[0]) : Exit.retype(r);
            return out;
        });
    }

    public static <A, S, E> Effect<S, E> runFoldEffect(
            Stream<A, E> s, Supplier<S> init, BiFunction<S, A, Effect<S, E>> f) {
        return drive(s, (p, ctx) -> {
            Object[] st = {init.get()};
            Exit<Void, E> r = loop(p, a -> {
                @SuppressWarnings("unchecked")
                Exit<S, E> nx = f.apply((S) st[0], a).runExit(ctx);
                if (nx instanceof Exit.Success<S, E> ok) st[0] = ok.value();
                return nx;
            });
            @SuppressWarnings("unchecked")
            Exit<S, E> out = r instanceof Exit.Success ? Exit.succeed((S) st[0]) : Exit.retype(r);
            return out;
        });
    }

    /// Runs the stream into a Sink and returns the sink's result.
    public static <A, B, E> Effect<B, E> run(Stream<A, E> s, Sink<A, B, E> sink) {
        return drive(s, (p, ctx) -> {
            Sink.Folder<A, B> fold = sink.start();
            boolean[] finished = {false};
            Exit<Void, E> r = loop(p, a -> {
                finished[0] = fold.offer(a);
                return finished[0] ? Exit.fail(null) : Exit.succeed(null);
            });
            if (finished[0]) return Exit.succeed(fold.done());
            return r instanceof Exit.Success ? Exit.succeed(fold.done()) : Exit.retype(r);
        });
    }

    /// Concatenates a stream of strings.
    public static <E> Effect<String, E> mkString(Stream<String, E> s) {
        return drive(s, (p, ctx) -> {
            StringBuilder sb = new StringBuilder();
            Exit<Void, E> r = loop(p, a -> {
                sb.append(a);
                return Exit.succeed(null);
            });
            return r instanceof Exit.Success ? Exit.succeed(sb.toString()) : Exit.retype(r);
        });
    }

    // instance pipe forms of runners
    public Effect<Void, E> runForEach(Function<A, Effect<?, E>> f) {
        return runForEach(this, f);
    }

    public Effect<Void, E> runDrain() {
        return runDrain(this);
    }

    public Effect<List<A>, E> runCollect() {
        return runCollect(this);
    }

    public <B> Effect<B, E> run(Sink<A, B, E> sink) {
        return run(this, sink);
    }

    // ------------------------------------------------------------------ interop

    /// Java spelling of Stream.toReadableStreamEffect: a blocking InputStream over a byte[] stream.
    /// Closing the InputStream releases the stream.
    public static <E> Effect<InputStream, E> toReadableStreamEffect(Stream<byte[], E> s) {
        return ctx -> Exit.succeed(new PullInputStream<>(s.open(ctx)));
    }

    public static <E> InputStream toReadableStreamWith(Stream<byte[], E> s, Context ctx) {
        return new PullInputStream<>(s.open(ctx));
    }

    /// Java spelling of Stream.toAsyncIterable: blocking iterator; close() it when done.
    public static <A, E> Effect<PullIterator<A, E>, E> toAsyncIterable(Stream<A, E> s) {
        return ctx -> Exit.succeed(new PullIterator<>(s.open(ctx)));
    }

    public static <A, E> List<A> toList(Stream<A, E> s) {
        return Effect.runSync(runCollect(s));
    }

    @SuppressWarnings("unused")
    private static final List<Object> UNUSED = Collections.emptyList();
}
