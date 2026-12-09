package opencode.core;

import static effect4j.test.Expect.*;
import static opencode.core.StateTestSupport.*;

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/state-group.test.ts. */
class StateGroupTest {
    @Test
    @DisplayName("detaches every registration of a failed group and refreshes every affected domain")
    void detachesFailedGroup() {
        itEffect(() -> {
            List<String> notices = new ArrayList<>();
            List<State.Failure> failures = new ArrayList<>();
            @SuppressWarnings("unchecked")
            Effect<Void, Object>[] refresh = new Effect[] {Effect.<Object>void_()};
            boolean[] fail = {false};
            int[] calls = {0};
            State.Grouped grouped = State.group((failure, changed) -> {
                failures.add(failure);
                refresh[0] = changed;
            });
            var first = create("first", Values::new, v -> v, s -> sync(() -> notices.add("first")));
            var second = create("second", Values::new, v -> v, s -> sync(() -> notices.add("second")));
            aw(first.transform(editor -> editor.values.add("healthy")));
            var registration = aw(grouped.apply(first.transform(editor -> editor.values.add("grouped"))));
            aw(grouped.apply(first.transform(editor -> editor.values.add("also grouped"))));
            aw(grouped.apply(second.transform(editor -> {
                calls[0]++;
                editor.values.add("partial");
                if (fail[0]) throw new RuntimeException("broken");
            })));
            Values before = first.get();
            notices.clear();
            fail[0] = true;
            aw(second.reload());

            expect(first.get().values).toEqual(List.of("healthy"));
            expect(second.get().values).toEqual(List.of());
            expect(before.values).toEqual(List.of("healthy", "grouped", "also grouped"));
            expect(failures).toHaveLength(1);
            expect(failures.get(0).state()).toBe("second");
            expect(calls[0]).toBe(2);

            notices.clear();
            // The group deduplicates its domain notifications without relying on an outer batch.
            aw(refresh[0]);
            List<String> sorted = new ArrayList<>(notices);
            Collections.sort(sorted);
            expect(sorted).toEqual(List.of("first", "second"));
            aw(registration.dispose());
            expect(notices).toHaveLength(2);
            aw(grouped.apply(first.transform(editor -> editor.values.add("resurrected"))));
            expect(first.get().values).toEqual(List.of("healthy"));
            expect(failures).toHaveLength(1);
            return null;
        });
    }

    @Test
    @DisplayName("restarts an outer candidate when a nested read disables one of its contributors")
    void restartsOuterCandidate() {
        itEffect(() -> {
            boolean[] fail = {false};
            State.Grouped grouped = State.group((f, c) -> {});
            var inner = create(Num::new, d -> d);
            var outer = create(Num::new, d -> d);
            aw(grouped.apply(outer.transform(editor -> editor.value += 10)));
            aw(grouped.apply(inner.transform(editor -> {
                editor.value = 5;
                if (fail[0]) throw new RuntimeException("inner failed");
            })));
            aw(outer.transform(editor -> editor.value += inner.get().value + 1));
            expect(outer.get().value).toBe(16);

            fail[0] = true;
            aw(State.batch(Eff.<Void, Object>gen(() -> {
                aw(inner.reload());
                aw(outer.reload());
                expect(outer.get().value).toBe(1);
                expect(inner.get().value).toBe(0);
                return null;
            })));
            return null;
        });
    }

    @Test
    @DisplayName("disables multiple failing groups once each before publishing a complete fold")
    void disablesMultipleGroups() {
        itEffect(() -> {
            List<String> reported = new ArrayList<>();
            State.Grouped first = State.group((f, c) -> reported.add("first"));
            State.Grouped second = State.group((f, c) -> reported.add("second"));
            var state = create(Values::new, v -> v);
            aw(State.batch(Eff.<Void, Object>gen(() -> {
                aw(first.apply(state.transform(editor -> {
                    editor.values.add("first");
                    throw new RuntimeException("first failed");
                })));
                aw(second.apply(state.transform(editor -> {
                    editor.values.add("second");
                    throw new RuntimeException("second failed");
                })));
                aw(state.transform(editor -> editor.values.add("healthy")));
                return null;
            })));
            expect(state.get().values).toEqual(List.of("healthy"));
            expect(reported).toEqual(List.of("first", "second"));
            aw(state.reload());
            expect(reported).toEqual(List.of("first", "second"));
            return null;
        });
    }

    @Test
    @DisplayName("does not disable a group for a notification failure after successful replay")
    void notificationFailureDoesNotDisable() {
        itEffect(() -> {
            int[] reported = {0};
            boolean[] fail = {true};
            State.Grouped grouped = State.group((f, c) -> reported[0]++);
            var state = create(Num::new, d -> d,
                    s -> fail[0] ? Effect.<Void, Object>die(new RuntimeException("observer failed")) : Effect.<Object>void_());
            aw(grouped.apply(state.transform(editor -> editor.value++)).exit());
            expect(reported[0]).toBe(0);
            expect(state.get().value).toBe(1);
            fail[0] = false;
            aw(state.reload());
            expect(state.get().value).toBe(1);
            return null;
        });
    }
}
