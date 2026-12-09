package effect4j.schema;

import java.util.ArrayList;
import java.util.List;

/** Parse-failure tree, shaped after Effect's SchemaIssue. Use {@link #format(Issue)} for the readable message. */
public sealed interface Issue {

    /** Value had the wrong type: "Expected X, got Y". */
    record InvalidType(String expected, Object actual) implements Issue {}

    /** A check (filter) rejected a value of the right type. {@code message} is the full message. */
    record InvalidValue(Object actual, String message) implements Issue {}

    record MissingKey() implements Issue {}

    record UnexpectedKey(Object actual) implements Issue {}

    record Forbidden(String message) implements Issue {}

    /** Issue located at a path (keys are String, indexes Integer). */
    record Pointer(List<Object> path, Issue issue) implements Issue {}

    /** Several sibling issues (struct fields / array elements / checks). */
    record Composite(Object actual, List<Issue> issues) implements Issue {}

    /** No member of a union matched. */
    record AnyOf(String expected, Object actual, List<Issue> issues) implements Issue {}

    static Issue at(Object key, Issue inner) {
        if (inner instanceof Pointer p) {
            List<Object> path = new ArrayList<>();
            path.add(key);
            path.addAll(p.path());
            return new Pointer(List.copyOf(path), p.issue());
        }
        return new Pointer(List.of(key), inner);
    }

    static Issue combine(Object actual, List<Issue> issues) {
        return issues.size() == 1 ? issues.get(0) : new Composite(actual, List.copyOf(issues));
    }

    /** Renders like Effect: one line per leaf, followed by {@code "  at [\"a\"][0]"} when located. */
    static String format(Issue issue) {
        List<String> lines = new ArrayList<>();
        collect(issue, List.of(), lines);
        return String.join("\n", lines);
    }

    private static void collect(Issue i, List<Object> prefix, List<String> out) {
        switch (i) {
            case Pointer p -> {
                List<Object> path = new ArrayList<>(prefix);
                path.addAll(p.path());
                collect(p.issue(), path, out);
            }
            case Composite c -> c.issues().forEach(x -> collect(x, prefix, out));
            default -> out.add(prefix.isEmpty() ? leaf(i) : leaf(i) + "\n  at " + path(prefix));
        }
    }

    private static String path(List<Object> p) {
        StringBuilder sb = new StringBuilder();
        for (Object k : p) {
            sb.append(k instanceof Number ? "[" + k + "]" : "[" + Natives.show(k) + "]");
        }
        return sb.toString();
    }

    private static String leaf(Issue i) {
        return switch (i) {
            case InvalidType t -> "Expected " + t.expected() + ", got " + Natives.show(t.actual());
            case InvalidValue v -> v.message();
            case MissingKey m -> "Missing key";
            case UnexpectedKey u -> "Unexpected key";
            case Forbidden f -> f.message();
            case AnyOf a -> "Expected " + a.expected() + ", got " + Natives.show(a.actual());
            default -> i.toString();
        };
    }
}
