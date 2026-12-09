package opencode.core;

import static effect4j.test.Expect.*;
import static opencode.core.StateTestSupport.*;

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/state-replay.test.ts. fast-check is replaced by a seeded {@link Random} generating the same
 * shapes (numRuns 300); the failing seed is part of the assertion error.
 */
class StateReplayTest {
    record Operation(int multiply, int add) {}

    static final class Value {
        int value;
        final List<Integer> order = new ArrayList<>();

        Value(int value) {
            this.value = value;
        }
    }

    record Command(String type, int target, int callback, int registration, int source) {}

    static final int NUM_RUNS = 300;
    static final int[] MULTIPLY = {-3, -2, 2, 3};

    // Affine transforms do not generally commute; the modulus keeps long traces exact.
    static int apply(int value, Operation operation) {
        return (value * operation.multiply() + operation.add()) % 10_007;
    }

    static Operation operation(Random r) {
        return new Operation(MULTIPLY[r.nextInt(MULTIPLY.length)], r.nextInt(19) - 9);
    }

    static int source(Random r) {
        return r.nextInt(201) - 100;
    }

    static int between(Random r, int min, int max) {
        return min + r.nextInt(max - min + 1);
    }

    static Command command(Random r) {
        int pick = r.nextInt(11); // weights 4, 3, 2, 2
        if (pick < 4) return new Command("append", r.nextInt(2), r.nextInt(6), 0, 0);
        if (pick < 7) return new Command("read", r.nextInt(2), 0, 0, 0);
        if (pick < 9) return new Command("dispose", r.nextInt(2), 0, r.nextInt(101), 0);
        return new Command("reload", r.nextInt(2), 0, 0, source(r));
    }

    static void sameValue(Value actual, Value expected) {
        expect(actual.value).toBe(expected.value);
        expect(actual.order).toEqual(expected.order);
    }

    record Entry(State.Registration handle, int callback, boolean[] active) {}

    @Nested
    class StateReplayProperties {
        @Test
        @DisplayName("matches a full fold across reads, registrations, removals and batched reloads")
        void matchesFullFold() {
            for (int run = 0; run < NUM_RUNS; run++) {
                long seed = 1000L + run;
                Random r = new Random(seed);
                int[] initial = {source(r), source(r)};
                List<Operation> operations = new ArrayList<>();
                for (int i = between(r, 1, 6); i > 0; i--) operations.add(operation(r));
                List<List<Command>> batches = new ArrayList<>();
                for (int b = between(r, 1, 8); b > 0; b--) {
                    List<Command> commands = new ArrayList<>();
                    for (int c = between(r, 0, 48); c > 0; c--) commands.add(command(r));
                    batches.add(commands);
                }
                try {
                    matchesFullFoldRun(initial, operations, batches);
                } catch (Throwable t) {
                    throw new AssertionError("property failed with seed " + seed + ": " + t, t);
                }
            }
        }

        private void matchesFullFoldRun(int[] initial, List<Operation> operations, List<List<Command>> batches) {
            Effect.runSync(Effect.scoped(Eff.<Void, Object>gen(() -> {
                int[] sources = initial.clone();
                int[] notifications = {0, 0};
                int[] calls = {0};
                @SuppressWarnings("unchecked")
                State.Interface<Value, Value>[] states = new State.Interface[2];
                for (int i = 0; i < 2; i++) {
                    int index = i;
                    states[i] = create(() -> new Value(sources[index]), editor -> editor, s -> sync(() -> notifications[index]++));
                }
                List<State.TransformCallback<Value>> callbacks = new ArrayList<>();
                for (int i = 0; i < operations.size(); i++) {
                    Operation operation = operations.get(i);
                    int index = i;
                    callbacks.add(editor -> {
                        calls[0]++;
                        editor.value = apply(editor.value, operation);
                        editor.order.add(index);
                    });
                }
                List<List<Entry>> registrations = List.of(new ArrayList<>(), new ArrayList<>());
                java.util.function.IntFunction<Value> expected = index -> {
                    List<Integer> order = new ArrayList<>();
                    for (Entry entry : registrations.get(index)) if (entry.active()[0]) order.add(entry.callback());
                    int value = sources[index];
                    for (int callback : order) value = apply(value, operations.get(callback));
                    Value result = new Value(value);
                    result.order.addAll(order);
                    return result;
                };

                for (List<Command> commands : batches) {
                    int[] before = notifications.clone();
                    Set<Integer> dirty = new java.util.HashSet<>();
                    aw(State.batch(Eff.<Void, Object>gen(() -> {
                        for (Command command : commands) {
                            var state = states[command.target()];
                            switch (command.type()) {
                                case "append" -> {
                                    int callback = command.callback() % callbacks.size();
                                    var handle = aw(state.transform(callbacks.get(callback)));
                                    registrations.get(command.target()).add(new Entry(handle, callback, new boolean[] {true}));
                                    dirty.add(command.target());
                                }
                                case "read" -> sameValue(state.get(), expected.apply(command.target()));
                                case "dispose" -> {
                                    var entries = registrations.get(command.target());
                                    if (entries.isEmpty()) break;
                                    Entry entry = entries.get(command.registration() % entries.size());
                                    aw(entry.handle().dispose());
                                    if (!entry.active()[0]) break;
                                    entry.active()[0] = false;
                                    dirty.add(command.target());
                                }
                                case "reload" -> {
                                    sources[command.target()] = command.source();
                                    aw(state.reload());
                                    dirty.add(command.target());
                                }
                                default -> throw new IllegalStateException(command.type());
                            }
                        }
                        expect(notifications).toEqual(before);
                        return null;
                    })));
                    int[] after = new int[2];
                    for (int i = 0; i < 2; i++) after[i] = before[i] + (dirty.contains(i) ? 1 : 0);
                    expect(notifications).toEqual(after);
                    int flushed = calls[0];
                    for (int i = 0; i < 2; i++) sameValue(states[i].get(), expected.apply(i));
                    expect(calls[0]).toBe(flushed);
                }
                return null;
            })));
        }

        @Test
        @DisplayName("rebuilds all active callbacks once per change, reads for free otherwise, and never touches retained values")
        void rebuildsOncePerChange() {
            for (int run = 0; run < NUM_RUNS; run++) {
                long seed = 5000L + run;
                Random r = new Random(seed);
                List<List<Operation>> appends = new ArrayList<>();
                List<Integer> reads = new ArrayList<>();
                for (int c = between(r, 1, 8); c > 0; c--) {
                    List<Operation> ops = new ArrayList<>();
                    for (int i = between(r, 1, 8); i > 0; i--) ops.add(operation(r));
                    appends.add(ops);
                    reads.add(between(r, 1, 5));
                }
                int removal = r.nextInt(101);
                try {
                    rebuildsOncePerChangeRun(appends, reads, removal);
                } catch (Throwable t) {
                    throw new AssertionError("property failed with seed " + seed + ": " + t, t);
                }
            }
        }

        private void rebuildsOncePerChangeRun(List<List<Operation>> chunks, List<Integer> chunkReads, int removal) {
            Effect.runSync(Effect.scoped(Eff.<Void, Object>gen(() -> {
                int[] calls = {0};
                var state = create(() -> new Value(1), editor -> editor);
                List<State.Registration> registrations = new ArrayList<>();
                record Retained(Value value, int snapshotValue, List<Integer> snapshotOrder) {}
                List<Retained> retained = new ArrayList<>();
                int[] settled = {0};
                Runnable remember = () -> {
                    Value value = state.get();
                    retained.add(new Retained(value, value.value, new ArrayList<>(value.order)));
                };
                aw(State.batch(Eff.<Void, Object>gen(() -> {
                    for (int c = 0; c < chunks.size(); c++) {
                        int before = calls[0];
                        List<State.Registration> added = new ArrayList<>();
                        for (Operation operation : chunks.get(c)) {
                            added.add(aw(state.transform(editor -> {
                                calls[0]++;
                                editor.value = apply(editor.value, operation);
                                editor.order.add(editor.order.size());
                            })));
                        }
                        registrations.addAll(added);
                        expect(calls[0]).toBe(before);
                        // The first read after a change replays every active callback; later reads do nothing.
                        state.get();
                        expect(calls[0]).toBe(before + registrations.size());
                        for (int i = 0; i < chunkReads.get(c); i++) {
                            Value again = state.get();
                            expect(again == state.get()).toBe(true);
                        }
                        expect(calls[0]).toBe(before + registrations.size());
                        remember.run();
                    }

                    State.Registration removed = registrations.get(removal % registrations.size());
                    aw(removed.dispose());
                    int before = calls[0];
                    state.get();
                    expect(calls[0]).toBe(before + registrations.size() - 1);
                    remember.run();

                    int replayed = calls[0];
                    aw(removed.dispose());
                    state.get();
                    expect(calls[0]).toBe(replayed);

                    aw(state.reload());
                    aw(state.reload());
                    expect(calls[0]).toBe(replayed);
                    settled[0] = replayed;
                    return null;
                })));
                // Batch end notifies, and the two reloads left the value dirty: one more full rebuild.
                expect(calls[0]).toBe(settled[0] + registrations.size() - 1);
                state.get();
                expect(calls[0]).toBe(settled[0] + registrations.size() - 1);
                for (Retained entry : retained) {
                    expect(entry.value().value).toBe(entry.snapshotValue());
                    expect(entry.value().order).toEqual(entry.snapshotOrder());
                }
                Set<Value> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
                for (Retained entry : retained) distinct.add(entry.value());
                expect(distinct.size()).toBe(retained.size());
                return null;
            })));
        }
    }
}
