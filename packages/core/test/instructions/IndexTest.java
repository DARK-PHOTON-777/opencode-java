package opencode.core.instructions;

import static effect4j.test.Expect.*;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Schema;
import effect4j.test.T;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors core/test/instructions/index.test.ts. */
class IndexTest {
    private static String key(String value) {
        return value;
    }

    /** Insertion-ordered map that tolerates null values (JSON null). */
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static List<Index.Source> source(String key, Object value) {
        return source(key, value, null, null, null);
    }

    private static List<Index.Source> source(
            String key,
            Object value,
            Function<String, String> initial,
            BiFunction<String, String, String> changed,
            Function<String, String> removed) {
        return Index.make(new Index.Source.Definition<String>(
                key(key),
                Schema.toCodecJson(Schema.string()),
                Effect.succeed(value),
                new Index.Source.Render<String>(
                        initial == null ? s -> s : initial,
                        changed == null ? (previous, current) -> current : changed,
                        removed)));
    }

    @Test
    @DisplayName("reads each source once and derives the initial delta and text")
    void readsEachSourceOnce() {
        T.effect(() -> {
            int[] reads = {0};
            List<Index.Source> instructions = Index.make(new Index.Source.Definition<String>(
                    key("core/date"),
                    Schema.toCodecJson(Schema.string()),
                    Effect.sync(() -> {
                        reads[0]++;
                        return "2026-07-09";
                    }),
                    new Index.Source.Render<String>(
                            date -> "Today's date: " + date,
                            (previous, current) -> "The date changed from " + previous + " to " + current,
                            null)));

            Index.Admission admitted = Eff.await(Index.read(instructions).flatMap(o -> Index.diff(o, null)));
            String hash = Index.hash("2026-07-09");

            expect(reads[0]).toBe(1);
            expect(admitted).toEqual(new Index.Admission(map("core/date", hash), map(hash, "2026-07-09")));
            expect(Index.join(Index.renderInitial(instructions, map("core/date", "2026-07-09"))))
                    .toBe("Today's date: 2026-07-09");
            return null;
        });
    }

    @Test
    @DisplayName("derives no delta when the encoded value is unchanged")
    void derivesNoDeltaWhenUnchanged() {
        T.effect(() -> {
            List<Index.Source> instructions = source("core/date", "2026-07-09");
            Index.Admission admitted = Eff.await(Index.read(instructions).flatMap(
                    o -> Index.diff(o, map("core/date", Index.hash("2026-07-09")))));

            expect(admitted).toEqual(new Index.Admission(map(), map()));
            return null;
        });
    }

    @Test
    @DisplayName("renders a changed value from stored values")
    void rendersChangedValueFromStoredValues() {
        T.effect(() -> {
            List<Index.Source> instructions = source(
                    "core/date",
                    "2026-07-10",
                    null,
                    (previous, current) -> "The date changed from " + previous + " to " + current,
                    null);
            Index.Admission admitted = Eff.await(Index.read(instructions).flatMap(
                    o -> Index.diff(o, map("core/date", Index.hash("2026-07-09")))));

            expect(admitted.delta()).toEqual(map("core/date", Index.hash("2026-07-10")));
            expect(Index.renderUpdate(instructions, map("core/date", "2026-07-09"), map("core/date", "2026-07-10")))
                    .toBe("The date changed from 2026-07-09 to 2026-07-10");
            return null;
        });
    }

    @Test
    @DisplayName("admits and renders an observed removal")
    void admitsAndRendersObservedRemoval() {
        T.effect(() -> {
            List<Index.Source> instructions = source(
                    "core/remote", Index.removed, null, null, previous -> "Stop applying " + previous);
            Index.Admission admitted = Eff.await(Index.read(instructions).flatMap(
                    o -> Index.diff(o, map("core/remote", Index.hash("instructions")))));

            expect(admitted).toEqual(new Index.Admission(map("core/remote", "removed"), map()));
            expect(Index.renderUpdate(instructions, map("core/remote", "instructions"), map("core/remote", Index.NONE)))
                    .toBe("Stop applying instructions");
            return null;
        });
    }

    @Test
    @DisplayName("treats JSON null as a value rather than a removal")
    void treatsJsonNullAsValue() {
        T.effect(() -> {
            List<Index.Source> instructions = Index.make(new Index.Source.Definition<Object>(
                    key("api/value"),
                    Schema.toCodecJson(Schema.json()),
                    Effect.succeed(null),
                    new Index.Source.Render<Object>(
                            String::valueOf,
                            (previous, current) -> String.valueOf(current),
                            previous -> "removed")));
            Index.Admission admitted = Eff.await(Index.read(instructions).flatMap(
                    o -> Index.diff(o, map("api/value", Index.hash("previous")))));

            expect(admitted).toEqual(new Index.Admission(
                    map("api/value", Index.hash(null)), map(Index.hash(null), null)));
            expect(Index.renderUpdate(instructions, map("api/value", "previous"), map("api/value", null)))
                    .toBe("null");
            return null;
        });
    }

    @Test
    @DisplayName("blocks the initial delta while any source is unavailable")
    void blocksInitialDeltaWhileUnavailable() {
        T.effect(() -> {
            Effect<Index.Admission, Object> admit = Index.read(source("core/remote", Index.unavailable))
                    .flatMap(o -> Index.diff(o, null));
            Object error = T.fail(admit);

            expect(error).toEqual(new Index.InitializationBlocked(List.of("core/remote")));
            return null;
        });
    }

    @Test
    @DisplayName("keeps the stored value while a source is unavailable mid-session")
    void keepsStoredValueWhileUnavailable() {
        T.effect(() -> {
            Index.Admission admitted = Eff.await(Index.read(source("core/remote", Index.unavailable)).flatMap(
                    o -> Index.diff(o, map("core/remote", Index.hash("instructions")))));

            expect(admitted).toEqual(new Index.Admission(map(), map()));
            return null;
        });
    }

    @Test
    @DisplayName("does not infer removal when a source is absent from the current version")
    void doesNotInferRemovalWhenAbsent() {
        T.effect(() -> {
            Index.Admission admitted = Eff.await(Index.read(Index.empty).flatMap(
                    o -> Index.diff(o, map("core/retired", Index.hash("old instructions")))));

            expect(admitted).toEqual(new Index.Admission(map(), map()));
            return null;
        });
    }

    @Test
    @DisplayName("renders a newly added source with its initial renderer")
    void rendersNewlyAddedSource() {
        T.effect(() -> {
            List<Index.Source> instructions = source("core/skills", "effect", skill -> "Available skill: " + skill, null, null);

            expect(Index.renderUpdate(instructions, map(), map("core/skills", "effect")))
                    .toBe("Available skill: effect");
            return null;
        });
    }

    @Test
    @DisplayName("hashes objects independently of key order")
    void hashesObjectsIndependentlyOfKeyOrder() {
        String hash = "21dc66ac9fce28900235d1cf33c48a7d131c80022dfa54990c7ef3070e926210";
        expect(Index.hash(map("a", 1, "b", map("x", true, "y", false)))).toBe(hash);
        expect(Index.hash(map("b", map("y", false, "x", true), "a", 1))).toBe(hash);
    }

    @Test
    @DisplayName("renders sources in composition order")
    void rendersSourcesInCompositionOrder() {
        List<Index.Source> instructions = Index.combine(List.of(
                source("core/date", "date"),
                source("core/location", "location")));

        expect(Index.join(Index.renderInitial(instructions, map("core/date", "date", "core/location", "location"))))
                .toBe("date\n\nlocation");
    }

    @Test
    @DisplayName("rejects duplicate source keys")
    void rejectsDuplicateSourceKeys() {
        expect(() -> Index.combine(List.of(source("core/date", "one"), source("core/date", "two"))))
                .toThrow(new Index.DuplicateKeyError("core/date"));
    }

    @Test
    @DisplayName("rejects empty model-visible renderings while allowing silent updates")
    void rejectsEmptyRenderingsWhileAllowingSilentUpdates() {
        List<Index.Source> empty = source("core/empty", "value", s -> "", (previous, current) -> "", null);
        List<Index.Source> silent = source("core/silent", "value", null, (previous, current) -> null, null);

        expect(() -> Index.renderInitial(empty, map("core/empty", "value")))
                .toThrow("Instruction source core/empty rendered an empty initial");
        expect(() -> Index.renderUpdate(empty, map("core/empty", "before"), map("core/empty", "after")))
                .toThrow("Instruction source core/empty rendered an empty changed");
        expect(Index.renderUpdate(silent, map("core/silent", "before"), map("core/silent", "after"))).toBe("");
    }

    @Test
    @DisplayName("diffs list values by key")
    void diffsListValuesByKey() {
        List<Item> previous = List.of(new Item("effect", "Build with Effect"), new Item("retired", "Old"));
        List<Item> current = List.of(new Item("effect", "Build with Effect v4"), new Item("writing", "Write prose"));

        expect(Index.diffByKey(previous, current, Item::name, (before, after) -> !before.description().equals(after.description())))
                .toEqual(new Index.Diff<>(
                        List.of(new Item("writing", "Write prose")),
                        List.of(new Item("retired", "Old")),
                        List.of(new Index.Change<>(
                                new Item("effect", "Build with Effect"),
                                new Item("effect", "Build with Effect v4")))));
    }

    private record Item(String name, String description) {}
}
