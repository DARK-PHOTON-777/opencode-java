package opencode.core.instructions;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Schema;
import effect4j.Tagged;
import effect4j.schema.ParseOptions;
import effect4j.schema.Rec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import opencode.core.util.CanonicalJson;
import opencode.schema.Instruction;

/**
 * Port of core/src/instructions/index.ts (namespace {@code Instructions}).
 *
 * <p>Java deviations from the TypeScript shape:
 * <ul>
 *   <li>{@code Option<Json>} entries in a delta are a {@code Map<String, Object>} whose value is either the JSON value
 *       (JSON {@code null} is Java {@code null}) or {@link #NONE} for {@code Option.none()}, because effect4j's
 *       {@code Option.some(null)} is rejected.</li>
 *   <li>Schema decoding uses {@code decodeUnknownExit} so JSON {@code null} stays a value, not a missing one.</li>
 * </ul>
 */
public final class Index {
    private Index() {}

    public static final Schema<String> Key = Instruction.Key;
    public static final Schema<String> Hash = Instruction.Hash;
    public static final Schema<Rec> Values = Instruction.Values;
    public static final Schema<Rec> Delta = Instruction.Delta;

    /** The NonValue tagged enum: {@code Unavailable}. */
    public enum Unavailable {
        INSTANCE
    }

    /** The NonValue tagged enum: {@code Removed}. */
    public enum Removed {
        INSTANCE
    }

    /** The read failed temporarily; the stored value stands. */
    public static final Unavailable unavailable = Unavailable.INSTANCE;
    /** An observed absence: the source exists but its value is gone. */
    public static final Removed removed = Removed.INSTANCE;

    /** Stands for {@code Option.none()} inside delta maps (see class comment). */
    public static final Object NONE = new Object() {
        @Override
        public String toString() {
            return "Option.none()";
        }
    };

    /** Sentinel for a failed decode, which the TypeScript code expresses as {@code undefined}. */
    private static final Object MISSING = new Object();

    /**
     * One composable instruction source over canonical JSON. {@code initial}, {@code changed} and {@code removed}
     * return {@code null} where upstream returns {@code undefined}.
     */
    public record Source(
            String key,
            Effect<Object, Object> read,
            Function<Object, String> initial,
            BiFunction<Object, Object, String> changed,
            Function<Object, String> removed) {

        /** The typed definition supplied when constructing a source. */
        public record Definition<A>(
                String key, Schema<A> codec, Effect<Object, Object> read, Render<A> render) {}

        /** Renderers of a typed definition; {@code removed} may be null (upstream optional). */
        public record Render<A>(Function<A, String> initial, BiFunction<A, A, String> changed, Function<A, String> removed) {}
    }

    /** Ordered sources; identical values render identical bytes. */
    public static final List<Source> empty = List.of();

    /** One source's observed value: JSON, {@link #unavailable} or {@link #removed}. */
    public record Observed(String key, Object value) {}

    public record Admission(Map<String, Object> delta, Map<String, Object> blobs) {}

    /** One source's rendered text, keyed so consumers can tell the sources apart. */
    public record Rendered(String key, String text) {}

    /** Typed failure: sources were unavailable while initializing. */
    public static final class InitializationBlocked extends RuntimeException implements Tagged {
        public static final String TAG = "Instructions.InitializationBlocked";
        private final List<String> keys;

        public InitializationBlocked(List<String> keys) {
            super("Instruction initialization blocked by unavailable sources: " + String.join(", ", keys));
            this.keys = List.copyOf(keys);
        }

        public List<String> keys() {
            return keys;
        }

        @Override
        public String _tag() {
            return TAG;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof InitializationBlocked other && keys.equals(other.keys);
        }

        @Override
        public int hashCode() {
            return keys.hashCode();
        }
    }

    /** Typed failure: two sources share one key. */
    public static final class DuplicateKeyError extends RuntimeException implements Tagged {
        public static final String TAG = "Instructions.DuplicateKeyError";
        private final String key;

        public DuplicateKeyError(String key) {
            super("Duplicate instruction key: " + key);
            this.key = key;
        }

        public String key() {
            return key;
        }

        @Override
        public String _tag() {
            return TAG;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof DuplicateKeyError other && Objects.equals(key, other.key);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(key);
        }
    }

    /** Closes a typed definition into one {@link Source}, so differently typed sources compose. */
    public static <A> List<Source> make(Source.Definition<A> source) {
        Schema<A> codec = source.codec();
        Source.Render<A> render = source.render();
        return List.of(new Source(
                source.key(),
                source.read().map(value -> {
                    if (value == unavailable) return unavailable;
                    if (value == removed) return removed;
                    return Schema.encodeSync(codec, value);
                }),
                value -> {
                    Object decoded = decodeValue(codec, value);
                    if (decoded == MISSING) return null;
                    return initialText(source, render, decoded);
                },
                (previous, current) -> {
                    Object before = decodeValue(codec, previous);
                    Object after = decodeValue(codec, current);
                    if (after == MISSING) return null;
                    if (before == MISSING) return initialText(source, render, after);
                    String text = render.changed().apply(cast(before), cast(after));
                    return text == null ? null : requireText(source.key(), "changed", text);
                },
                previous -> {
                    Object decoded = decodeValue(codec, previous);
                    if (decoded == MISSING || render.removed() == null) return null;
                    return requireText(source.key(), "removed", render.removed().apply(cast(decoded)));
                }));
    }

    public static List<Source> combine(List<List<Source>> values) {
        List<Source> sources = values.stream().flatMap(List::stream).toList();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Source source : sources) {
            if (!keys.add(source.key())) throw new DuplicateKeyError(source.key());
        }
        return sources;
    }

    public static Effect<List<Observed>, Object> read(List<Source> value) {
        return Effect.forEach(
                value,
                source -> source.read().map(observed -> new Observed(source.key(), observed)),
                Effect.ForEachOptions.unbounded());
    }

    /**
     * Admits the observed values. Without {@code previous} (initial delta) any unavailable source blocks admission;
     * with it, unavailable sources keep their stored value and absent sources are not inferred as removed.
     */
    public static Effect<Admission, Object> diff(List<Observed> observed, Map<String, Object> previous) {
        if (previous == null) {
            List<String> blocked = observed.stream()
                    .filter(entry -> entry.value() == unavailable)
                    .map(Observed::key)
                    .toList();
            if (!blocked.isEmpty()) return Effect.fail(new InitializationBlocked(blocked));
        }
        Map<String, Object> delta = new LinkedHashMap<>();
        Map<String, Object> blobs = new LinkedHashMap<>();
        for (Observed entry : observed) {
            if (entry.value() == unavailable) continue;
            if (entry.value() == removed) {
                if (previous != null && previous.containsKey(entry.key())) delta.put(entry.key(), Instruction.removed);
                continue;
            }
            String next = hash(entry.value());
            if (previous != null && next.equals(previous.get(entry.key()))) continue;
            delta.put(entry.key(), next);
            blobs.put(next, entry.value());
        }
        return Effect.succeed(new Admission(delta, blobs));
    }

    public static List<Rendered> renderInitial(List<Source> value, Map<String, Object> values) {
        return value.stream().flatMap(source -> {
            if (!values.containsKey(source.key())) return Stream.<Rendered>empty();
            String text = source.initial().apply(values.get(source.key()));
            return text == null ? Stream.<Rendered>empty() : Stream.of(new Rendered(source.key(), text));
        }).toList();
    }

    /** The text models see for rendered sources. */
    public static String join(List<Rendered> rendered) {
        return render(rendered.stream().map(Rendered::text).toList());
    }

    public static String renderUpdate(List<Source> value, Map<String, Object> previous, Map<String, Object> delta) {
        return render(value.stream().flatMap(source -> {
            if (!delta.containsKey(source.key())) return Stream.<String>empty();
            Object current = delta.get(source.key());
            if (current == NONE) {
                if (!previous.containsKey(source.key())) return Stream.<String>empty();
                String text = source.removed().apply(previous.get(source.key()));
                return text == null ? Stream.<String>empty() : Stream.of(text);
            }
            String text = previous.containsKey(source.key())
                    ? source.changed().apply(previous.get(source.key()), current)
                    : source.initial().apply(current);
            return text == null ? Stream.<String>empty() : Stream.of(text);
        }).toList());
    }

    public static String hash(Object value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(CanonicalJson.canonicalJson(value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Map<String, Object> applyHashDelta(Map<String, Object> values, Map<String, Object> delta) {
        Map<String, Object> result = new LinkedHashMap<>(values);
        for (Map.Entry<String, Object> entry : delta.entrySet()) {
            if (Instruction.removed.equals(entry.getValue())) result.remove(entry.getKey());
            else result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }

    public record Change<A>(A previous, A current) {}

    public record Diff<A>(List<A> added, List<A> removed, List<Change<A>> changed) {}

    public static <A> Diff<A> diffByKey(
            List<A> previous, List<A> current, Function<A, String> key, BiPredicate<A, A> changed) {
        java.util.Set<String> currentKeys = current.stream().map(key).collect(Collectors.toSet());
        Map<String, A> previousByKey = new HashMap<>();
        for (A value : previous) previousByKey.put(key.apply(value), value);
        List<A> added = current.stream().filter(value -> !previousByKey.containsKey(key.apply(value))).toList();
        List<A> removed = previous.stream().filter(value -> !currentKeys.contains(key.apply(value))).toList();
        List<Change<A>> changes = new ArrayList<>();
        for (A value : current) {
            A before = previousByKey.get(key.apply(value));
            if (before != null && changed.test(before, value)) changes.add(new Change<>(before, value));
        }
        return new Diff<>(added, removed, changes);
    }

    /** Parameters of {@link #listUpdate}. */
    public record ListUpdate<A>(
            Function<A, String> key,
            BiPredicate<A, A> changed,
            Function<List<A>, List<String>> entries,
            Function<List<A>, String> render,
            Text text) {

        public record Text(String replaced, String added, String changed, Function<String, String> removed) {}
    }

    /**
     * Renders a keyed list update: added, changed, and removed entries as deltas,
     * or the full list restated when no entry differs.
     */
    public static <A> BiFunction<List<A>, List<A>, String> listUpdate(ListUpdate<A> input) {
        return (previous, current) -> {
            Diff<A> diff = diffByKey(previous, current, input.key(), input.changed());
            if (diff.added().isEmpty() && diff.changed().isEmpty() && diff.removed().isEmpty())
                return String.join("\n", input.text().replaced(), input.render().apply(current));
            List<String> lines = new ArrayList<>();
            if (!diff.added().isEmpty()) {
                lines.add(input.text().added());
                lines.addAll(input.entries().apply(diff.added()));
            }
            if (!diff.changed().isEmpty()) {
                lines.add(input.text().changed());
                lines.addAll(input.entries().apply(diff.changed().stream().map(Change::current).toList()));
            }
            if (!diff.removed().isEmpty()) {
                lines.add(input.text().removed().apply(
                        diff.removed().stream().map(input.key()).collect(Collectors.joining(", "))));
            }
            return String.join("\n", lines);
        };
    }

    private static String render(List<String> parts) {
        return String.join("\n\n", parts);
    }

    /** Decodes a stored or observed value; {@link #MISSING} when it does not decode. JSON null decodes as a value. */
    private static <A> Object decodeValue(Schema<A> codec, Object value) {
        Exit<A, ?> exit = Schema.decodeUnknownExit(codec, value, ParseOptions.DEFAULT);
        return exit instanceof Exit.Success<A, ?> success ? success.value() : MISSING;
    }

    private static <A> String initialText(Source.Definition<A> source, Source.Render<A> render, Object decoded) {
        return requireText(source.key(), "initial", render.initial().apply(cast(decoded)));
    }

    @SuppressWarnings("unchecked")
    private static <A> A cast(Object value) {
        return (A) value;
    }

    private static String requireText(String key, String kind, String text) {
        if (text.isEmpty()) throw new IllegalStateException("Instruction source " + key + " rendered an empty " + kind);
        return text;
    }
}
