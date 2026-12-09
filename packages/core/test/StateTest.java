package opencode.core;

import static effect4j.test.Expect.*;
import static opencode.core.StateTestSupport.*;

import effect4j.Cause;
import effect4j.Deferred;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Scope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Port of core/test/state.test.ts. */
class StateTest {
    static final class Adder {
        final Values data;

        Adder(Values data) {
            this.data = data;
        }

        void add(String item) {
            data.values.add(item);
        }
    }

    static Adder adder(Values v) {
        return new Adder(v);
    }

    @Nested
    class StateSuite {
        @Test
        @DisplayName("commits a transform atomically when its updater is interrupted")
        void commitsAtomically() {
            itEffect(() -> {
                Deferred<Void, Object> rebuilding = aw(Deferred.<Void, Object, Object>make());
                Deferred<Void, Object> release = aw(Deferred.<Void, Object, Object>make());
                AtomicBoolean block = new AtomicBoolean(true);
                var state = create(Values::new, StateTest::adder, s -> block.get()
                        ? Eff.<Void, Object>fn(() -> {
                            aw(succeed(rebuilding));
                            aw(await(release));
                            return null;
                        })
                        : Effect.<Object>void_());
                Scope.Closeable scope = aw(Scope.<Object>make());
                Fiber<State.Registration, Object> fiber = aw(Effect.<State.Registration, Object, Object>fork(
                        Scope.provide(scope, state.transform(editor -> editor.add("registered")))));
                aw(await(rebuilding));
                Fiber<Exit<State.Registration, Object>, Object> interruption = aw(Effect.<
                                Exit<State.Registration, Object>, Object, Object>
                        fork(Fiber.<State.Registration, Object, Object>interrupt(fiber)));
                block.set(false);
                aw(succeed(release));
                aw(Fiber.<Exit<State.Registration, Object>, Object, Object>join(interruption));

                expect(state.get().values).toEqual(List.of("registered"));
                aw(Scope.<Object>close(scope, Exit.<Object>void_()));
                expect(state.get().values).toEqual(List.of());
                return null;
            });
        }

        @Test
        @DisplayName("makes current state visible before notifying")
        void visibleBeforeNotify() {
            itEffect(() -> {
                List<List<String>> observed = new ArrayList<>();
                State.Interface<Values, Adder>[] holder = new State.Interface[1];
                holder[0] = create(Values::new, StateTest::adder, s -> sync(() -> observed.add(new ArrayList<>(holder[0].get().values))));
                var state = holder[0];

                aw(state.transform(editor -> editor.add("value")));

                // Update events publish from notify, so consumers reading on the event
                // must observe the rebuilt state, not the previous one.
                expect(observed).toEqual(List.of(List.of("value")));
                return null;
            });
        }

        @Test
        @DisplayName("disposes a transform once and rebuilds remaining state")
        void disposesOnce() {
            itEffect(() -> {
                var state = create(Values::new, StateTest::adder);
                aw(state.transform(editor -> editor.add("first")));
                var registration = aw(state.transform(editor -> editor.add("second")));
                expect(state.get().values).toEqual(List.of("first", "second"));

                aw(registration.dispose());
                expect(state.get().values).toEqual(List.of("first"));

                aw(registration.dispose());
                expect(state.get().values).toEqual(List.of("first"));
                return null;
            });
        }

        @Test
        @DisplayName("batches notifications across domains")
        void batchesAcrossDomains() {
            itEffect(() -> {
                int[] finalized = {0};
                var first = create(Values::new, StateTest::adder, s -> sync(() -> finalized[0]++));
                var second = create(Values::new, StateTest::adder, s -> sync(() -> finalized[0]++));

                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(first.transform(editor -> editor.add("first")));
                    aw(first.transform(editor -> editor.add("second")));
                    aw(second.transform(editor -> editor.add("third")));
                    expect(finalized[0]).toBe(0);
                    return null;
                })));

                expect(first.get().values).toEqual(List.of("first", "second"));
                expect(second.get().values).toEqual(List.of("third"));
                expect(finalized[0]).toBe(2);
                return null;
            });
        }

        @Test
        @DisplayName("discards reloads and disposals after shutdown while still running cleanup")
        void discardsAfterShutdown() {
            itEffect(() -> {
                int[] finalized = {0};
                int[] disposed = {0};
                var state = create(Values::new, StateTest::adder, s -> sync(() -> finalized[0]++));
                Scope.Closeable scope = aw(Scope.<Object>make());
                aw(Scope.<Object>addFinalizer(scope, exit -> sync(() -> disposed[0]++)));
                var registration = aw(Scope.provide(scope, state.transform(editor -> editor.add("value"))));
                expect(finalized[0]).toBe(1);

                aw(State.shutdown(Scope.<Object>close(scope, Exit.<Object>void_())));
                expect(disposed[0]).toBe(1);
                expect(finalized[0]).toBe(1);

                aw(registration.dispose());
                aw(state.reload());
                expect(finalized[0]).toBe(1);
                return null;
            });
        }

        @Test
        @DisplayName("keeps teardown suppression separate from an enclosing live batch")
        void teardownSuppression() {
            itEffect(() -> {
                List<String> finalized = new ArrayList<>();
                var closing = create(Object::new, e -> e, s -> sync(() -> finalized.add("closing")));
                var live = create(Object::new, e -> e, s -> sync(() -> finalized.add("live")));
                Scope.Closeable scope = aw(Scope.<Object>make());
                aw(Scope.provide(scope, closing.transform(e -> {})));
                finalized.clear();

                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(live.transform(e -> {}));
                    aw(State.shutdown(Scope.<Object>close(scope, Exit.<Object>void_())));
                    return null;
                })));
                expect(finalized).toEqual(List.of("live"));
                return null;
            });
        }

        @Test
        @DisplayName("publishes the initial projection and skips unchanged reloads")
        void publishesInitialProjection() {
            itEffect(() -> {
                int[] notifications = {0};
                String[] label = {"first"};
                var state = create(
                        ItemsData::new,
                        data -> (java.util.function.Consumer<String>) name -> data.items.add(new Item(name, () -> {})),
                        State.<ItemsData>changes(
                                data -> data.items.stream().map(item -> Map.of("name", item.name)).toList(),
                                s -> sync(() -> notifications[0]++)));

                aw(state.transform(e -> {}));
                expect(notifications[0]).toBe(1);
                aw(state.reload());
                expect(notifications[0]).toBe(1);

                aw(state.transform(editor -> editor.accept(label[0])));
                expect(notifications[0]).toBe(2);
                aw(state.reload());
                expect(notifications[0]).toBe(2);

                label[0] = "second";
                aw(state.reload());
                expect(notifications[0]).toBe(3);
                return null;
            });
        }
    }

    record Item(String name, Runnable execute) {}

    static final class ItemsData {
        final List<Item> items = new ArrayList<>();
    }

    static final class Data {
        final List<String> values = new ArrayList<>();
        final Map<String, Integer> tags = new LinkedHashMap<>();
    }

    static final class Ints {
        final List<Integer> values = new ArrayList<>();
    }

    @Nested
    class StateRebuild {
        @Test
        @DisplayName("leaves a retained value untouched when later registrations rebuild")
        void retainedUntouched() {
            itEffect(() -> {
                var state = create(Data::new, d -> d);
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.transform(editor -> {
                        editor.values.add("first");
                        editor.tags.put("first", 1);
                    }));
                    Data retained = state.get();
                    expect(same(state.get(), retained)).toBe(true);
                    aw(state.transform(editor -> {
                        editor.values.add("second");
                        editor.tags.put("second", 2);
                    }));
                    Data current = state.get();
                    expect(same(current, retained)).toBe(false);
                    expect(current.values).toEqual(List.of("first", "second"));
                    expect(new ArrayList<>(current.tags.keySet())).toEqual(List.of("first", "second"));
                    expect(retained.values).toEqual(List.of("first"));
                    expect(new ArrayList<>(retained.tags.keySet())).toEqual(List.of("first"));
                    return null;
                })));
                return null;
            });
        }

        @Test
        @DisplayName("recreates the editor with every rebuild")
        void recreatesEditor() {
            itEffect(() -> {
                int[] drafts = {0};
                var state = create(Ints::new, data -> {
                    drafts[0]++;
                    int[] sequence = {0};
                    return (Runnable) () -> data.values.add(++sequence[0]);
                });
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.transform(editor -> editor.run()));
                    expect(state.get().values).toEqual(List.of(1));
                    expect(drafts[0]).toBe(1);
                    aw(state.transform(editor -> editor.run()));
                    expect(state.get().values).toEqual(List.of(1, 2));
                    expect(drafts[0]).toBe(2);
                    aw(state.reload());
                    expect(state.get().values).toEqual(List.of(1, 2));
                    expect(drafts[0]).toBe(3);
                    return null;
                })));
                return null;
            });
        }

        @Test
        @DisplayName("rebuilds lazily on read and notifies even without a final read")
        void rebuildsLazily() {
            itEffect(() -> {
                List<String> calls = new ArrayList<>();
                List<List<String>> notifications = new ArrayList<>();
                var state = create(Values::new, v -> v, value -> sync(() -> notifications.add(new ArrayList<>(value.values))));
                expect(state.get().values).toEqual(List.of());
                aw(State.batch(Effect.<Object>void_()));
                expect(notifications).toEqual(List.of());

                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.transform(editor -> {
                        calls.add("first");
                        editor.values.add("first");
                    }));
                    aw(state.transform(editor -> {
                        calls.add("second");
                        editor.values.add("second");
                    }));
                    expect(calls).toEqual(List.of());
                    Values view = state.get();
                    expect(view.values).toEqual(List.of("first", "second"));
                    expect(same(state.get(), view)).toBe(true);
                    expect(calls).toEqual(List.of("first", "second"));
                    aw(state.transform(editor -> {
                        calls.add("third");
                        editor.values.add("third");
                    }));
                    expect(calls).toEqual(List.of("first", "second"));
                    expect(same(state.get(), view)).toBe(false);
                    expect(state.get().values).toEqual(List.of("first", "second", "third"));
                    expect(view.values).toEqual(List.of("first", "second"));
                    expect(calls).toEqual(List.of("first", "second", "first", "second", "third"));
                    aw(state.transform(editor -> {
                        calls.add("fourth");
                        editor.values.add("fourth");
                    }));
                    expect(notifications).toEqual(List.of());
                    return null;
                })));
                expect(calls.subList(5, calls.size())).toEqual(List.of("first", "second", "third", "fourth"));
                expect(notifications).toEqual(List.of(List.of("first", "second", "third", "fourth")));
                return null;
            });
        }

        @Test
        @DisplayName("replays every callback after each change outside a batch")
        void replaysOutsideBatch() {
            itEffect(() -> {
                List<Integer> calls = new ArrayList<>();
                var state = create(() -> new Num(2), d -> d);
                aw(state.transform(editor -> {
                    calls.add(1);
                    editor.value += 3;
                }));
                aw(state.transform(editor -> {
                    calls.add(2);
                    editor.value *= 4;
                }));
                // Each registration outside a batch notifies immediately, and notification materializes.
                expect(calls).toEqual(List.of(1, 1, 2));
                expect(state.get().value).toBe(20);
                expect(calls).toEqual(List.of(1, 1, 2));
                aw(state.transform(editor -> {
                    calls.add(3);
                    editor.value -= 1;
                }));
                expect(state.get().value).toBe(19);
                expect(calls).toEqual(List.of(1, 1, 2, 1, 2, 3));
                return null;
            });
        }

        @ParameterizedTest(name = "rebuilds noncommutative edits after removing position {0}")
        @ValueSource(ints = {0, 1, 2})
        void noncommutative(int removed) {
            itEffect(() -> {
                List<Integer> calls = new ArrayList<>();
                var state = create(() -> new Num(5), d -> d);
                List<State.Registration> registrations = aw(State.batch(Effect.<State.Registration, Object>all(List.of(
                        state.transform(editor -> {
                            calls.add(0);
                            editor.value += 1;
                        }),
                        state.transform(editor -> {
                            calls.add(1);
                            editor.value *= 3;
                        }),
                        state.transform(editor -> {
                            calls.add(2);
                            editor.value -= 4;
                        })))));
                expect(state.get().value).toBe(14);
                State.Registration registration = registrations.get(removed);
                if (registration == null) throw new IllegalStateException("missing registration");
                calls.clear();
                aw(registration.dispose());
                expect(state.get().value).toBe(new int[] {11, 2, 18}[removed]);
                List<Integer> expected = new ArrayList<>(List.of(0, 1, 2));
                expected.remove(Integer.valueOf(removed));
                expect(calls).toEqual(expected);
                calls.clear();
                aw(registration.dispose());
                expect(calls).toEqual(List.of());
                return null;
            });
        }

        @Test
        @DisplayName("keeps equal callback registrations independently disposable")
        void equalCallbacks() {
            itEffect(() -> {
                var state = create(Num::new, d -> d);
                State.TransformCallback<Num> callback = editor -> editor.value++;
                var first = aw(state.transform(callback));
                var second = aw(state.transform(callback));
                expect(state.get().value).toBe(2);
                aw(first.dispose());
                expect(state.get().value).toBe(1);
                aw(first.dispose());
                expect(state.get().value).toBe(1);
                aw(second.dispose());
                expect(state.get().value).toBe(0);
                return null;
            });
        }

        @Test
        @DisplayName("does not evaluate a pending callback removed before the first read")
        void pendingRemoved() {
            itEffect(() -> {
                int[] calls = {0};
                var state = create(Num::new, d -> d);
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    var registration = aw(state.transform(e -> calls[0]++));
                    aw(registration.dispose());
                    expect(state.get().value).toBe(0);
                    return null;
                })));
                expect(calls[0]).toBe(0);
                return null;
            });
        }

        @Test
        @DisplayName("invalidates on reload and reads new inputs")
        void invalidatesOnReload() {
            itEffect(() -> {
                int[] source = {1};
                int[] calls = {0};
                int[] notifications = {0};
                var state = create(Num::new, d -> d, s -> sync(() -> notifications[0]++));
                aw(state.transform(editor -> {
                    calls[0]++;
                    editor.value += source[0];
                }));
                notifications[0] = 0;
                source[0] = 2;
                aw(state.reload());
                expect(state.get().value).toBe(2);
                expect(calls[0]).toBe(2);
                expect(notifications[0]).toBe(1);

                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    source[0] = 3;
                    aw(state.reload());
                    expect(state.get().value).toBe(3);
                    aw(state.transform(editor -> editor.value *= 10));
                    expect(state.get().value).toBe(30);
                    expect(calls[0]).toBe(4);
                    expect(notifications[0]).toBe(1);
                    return null;
                })));
                expect(notifications[0]).toBe(2);
                return null;
            });
        }

        @Test
        @DisplayName("resamples a changing initial value even when there are no transforms")
        void resamples() {
            itEffect(() -> {
                int[] source = {1};
                var state = create(() -> new Num(source[0]), d -> d);
                expect(state.get().value).toBe(1);
                // A captured input changed but nothing invalidated the value, so reads stay cached.
                source[0] = 2;
                expect(state.get().value).toBe(1);
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.reload());
                    expect(state.get().value).toBe(2);
                    return null;
                })));
                return null;
            });
        }

        @Test
        @DisplayName("keeps the previous value when a rebuild throws and retries on the next read")
        void keepsPreviousOnThrow() {
            itEffect(() -> {
                boolean[] fail = {true};
                int[] initializations = {0};
                var state = create(() -> {
                    initializations[0]++;
                    return new Values();
                }, d -> d);
                aw(state.transform(editor -> editor.values.add("first")));
                Values before = state.get();
                expect(initializations[0]).toBe(2);
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.transform(editor -> {
                        editor.values.add("second");
                        if (fail[0]) throw new RuntimeException("failed edit");
                    }));
                    expect(() -> state.get()).toThrow("failed edit");
                    expect(initializations[0]).toBe(3);
                    expect(() -> state.get()).toThrow("failed edit");
                    expect(initializations[0]).toBe(4);
                    // The partially edited container is discarded; the last complete value is untouched.
                    expect(before.values).toEqual(List.of("first"));
                    fail[0] = false;
                    expect(state.get().values).toEqual(List.of("first", "second"));
                    expect(initializations[0]).toBe(5);
                    aw(state.transform(editor -> editor.values.add("third")));
                    expect(state.get().values).toEqual(List.of("first", "second", "third"));
                    expect(initializations[0]).toBe(6);
                    return null;
                })));
                return null;
            });
        }

        @Test
        @DisplayName("recovers by disposing a failing callback without keeping its partial edits")
        void recoversByDisposing() {
            itEffect(() -> {
                var state = create(() -> new Num(2), d -> d);
                aw(state.transform(editor -> editor.value *= 3));
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    var failing = aw(state.transform(editor -> {
                        editor.value += 100;
                        throw new RuntimeException("bad callback");
                    }));
                    expect(() -> state.get()).toThrow("bad callback");
                    aw(failing.dispose());
                    expect(state.get().value).toBe(6);
                    aw(state.transform(editor -> editor.value += 1));
                    expect(state.get().value).toBe(7);
                    return null;
                })));
                return null;
            });
        }
    }

    @Nested
    class StateNotificationBoundaries {
        @ParameterizedTest(name = "cancels remaining observers when interrupted during the {0}, without rolling back registrations")
        @ValueSource(strings = {"body", "observer"})
        void cancelsObservers(String phase) {
            itEffect(() -> {
                Deferred<Void, Object> entered = aw(Deferred.<Void, Object, Object>make());
                List<String> observed = new ArrayList<>();
                AtomicBoolean block = new AtomicBoolean(true);
                var first = create(Num::new, d -> d, s -> Eff.<Void, Object>gen(() -> {
                    observed.add("first");
                    if (!phase.equals("observer") || !block.get()) return null;
                    aw(succeed(entered));
                    aw(never());
                    return null;
                }));
                var second = create(Num::new, d -> d, s -> sync(() -> observed.add("second")));
                Fiber<Void, Object> writer = aw(Effect.<Void, Object, Object>fork(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(first.transform(editor -> editor.value++));
                    aw(second.transform(editor -> editor.value++));
                    if (!phase.equals("body")) return null;
                    aw(succeed(entered));
                    aw(never());
                    return null;
                }))));
                aw(await(entered));
                aw(Fiber.<Void, Object, Object>interrupt(writer));
                block.set(false);
                expect(aw(Fiber.<Void, Object, Object>await(writer)).hasInterrupts()).toBe(true);
                expect(List.of(first.get().value, second.get().value)).toEqual(List.of(1, 1));
                expect(observed).toEqual(phase.equals("body") ? List.of() : List.of("first"));
                return null;
            });
        }

        @Test
        @DisplayName("shares nested live batches and does not retain an escaped batch")
        void sharesNestedBatches() {
            itEffect(() -> {
                int[] notifications = {0};
                var state = create(Num::new, d -> d, s -> sync(() -> notifications[0]++));
                State.Inherited inherit = aw(State.batch(Eff.<State.Inherited, Object>gen(() -> {
                    aw(state.transform(editor -> editor.value++));
                    aw(State.batch(state.transform(editor -> editor.value++)));
                    expect(state.get().value).toBe(2);
                    expect(notifications[0]).toBe(0);
                    return aw(State.inherit());
                })));
                expect(notifications[0]).toBe(1);
                aw(inherit.apply(state.transform(editor -> editor.value++)));
                expect(state.get().value).toBe(3);
                expect(notifications[0]).toBe(2);
                return null;
            });
        }

        @Test
        @DisplayName("lets observers read other pending domains and register more edits")
        void observersReadOthers() {
            itEffect(() -> {
                Scope scope = aw(Scope.<Object>current());
                List<Integer> observed = new ArrayList<>();
                boolean[] added = {false};
                var other = create(Num::new, d -> d);
                State.Interface<Object, Object>[] holder = new State.Interface[1];
                holder[0] = create(Object::new, d -> d, s -> Eff.<Void, Object>gen(() -> {
                    observed.add(other.get().value);
                    if (added[0]) return null;
                    added[0] = true;
                    aw(Scope.provide(scope, holder[0].transform(e -> {})));
                    return null;
                }));
                var state = holder[0];
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(state.transform(e -> {}));
                    aw(other.transform(editor -> editor.value = 42));
                    return null;
                })));
                expect(observed).toEqual(List.of(42, 42));
                return null;
            });
        }

        @Test
        @DisplayName("allows an observer to await a nested reload")
        void nestedReload() {
            itEffect(() -> {
                int[] source = {1};
                boolean[] reloadAgain = {false};
                List<Integer> observed = new ArrayList<>();
                State.Interface<Num, Num>[] holder = new State.Interface[1];
                holder[0] = create(Num::new, d -> d, s -> Eff.<Void, Object>gen(() -> {
                    observed.add(holder[0].get().value);
                    if (!reloadAgain[0]) return null;
                    reloadAgain[0] = false;
                    source[0] = 3;
                    aw(holder[0].reload());
                    return null;
                }));
                var state = holder[0];
                aw(state.transform(editor -> editor.value = source[0]));
                source[0] = 2;
                reloadAgain[0] = true;
                aw(state.reload());
                expect(observed).toEqual(List.of(1, 2, 3));
                return null;
            });
        }

        @Test
        @DisplayName("attempts every domain notification and preserves both batch and observer failures")
        void attemptsEveryNotification() {
            itEffect(() -> {
                List<String> observed = new ArrayList<>();
                boolean[] fail = {true};
                var first = create(Object::new, d -> d,
                        s -> fail[0] ? Effect.<Void, Object>die(new RuntimeException("observer failed")) : Effect.<Object>void_());
                var second = create(Object::new, d -> d, s -> sync(() -> observed.add("second")));
                Exit<Void, Object> exit = aw(State.batch(Eff.<Void, Object>gen(() -> {
                    aw(first.transform(e -> {}));
                    aw(second.transform(e -> {}));
                    return aw(Effect.<Void, Object>fail("body failed"));
                })).<Object>exit());
                fail[0] = false;
                expect(observed).toEqual(List.of("second"));
                expect(exit.isFailure()).toBe(true);
                if (exit.isFailure()) {
                    expect(Cause.pretty(exit.cause())).toContain("observer failed");
                    expect(Cause.pretty(exit.cause())).toContain("body failed");
                }
                return null;
            });
        }

        @Test
        @DisplayName("surfaces a failed reload notification to its caller and recovers on the next reload")
        void failedReloadNotification() {
            itEffect(() -> {
                boolean[] fail = {false};
                int[] notifications = {0};
                var state = create(Object::new, d -> d, s -> sync(() -> {
                    notifications[0]++;
                    if (fail[0]) throw new RuntimeException("notification failed");
                }));
                aw(state.transform(e -> {}));
                notifications[0] = 0;
                fail[0] = true;
                expect(aw(state.reload().<Object>exit()).isFailure()).toBe(true);
                expect(notifications[0]).toBe(1);
                fail[0] = false;
                aw(state.reload());
                expect(notifications[0]).toBe(2);
                return null;
            });
        }
    }
}
