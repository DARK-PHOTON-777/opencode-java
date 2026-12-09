package opencode.core.codemode;

import effect4j.Context;
import effect4j.Duration;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Option;
import effect4j.Schema;
import effect4j.Tagged;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Upstream namespace {@code CodeModeSnapshots}. */
public final class Snapshots {
    private Snapshots() {}

    /** What a suspended run saves beside its program: the build it ran on, its run and session, and its call rows. */
    public static final Schema<Rec> HeaderSchema = Schema.struct(
            "fingerprint", Schema.string(),
            "runID", Schema.string(),
            "sessionID", Schema.string(),
            // Opaque run state: step rows, the call.key -> row map and diff baselines.
            "state", Schema.json(),
            // Whether bytes holds a suspended REPL session snapshot (optional key).
            "repl", Schema.optionalKey(Schema.bool()));

    /** Upstream type {@code Header}; repl is null when absent. */
    public record Header(String fingerprint, String runID, String sessionID, Object state, Boolean repl)
            implements Schema.Codec {}

    public record Saved(Header header, byte[] bytes) {}

    /** keep: evaluated once, only when the sweep has a file it might delete. maxAge: defaults to seven days (null). */
    public record SweepOptions(Effect<Set<String>, Object> keep, Duration maxAge) {
        public SweepOptions(Effect<Set<String>, Object> keep) {
            this(keep, null);
        }
    }

    public static final class TooLargeError extends RuntimeException implements Tagged {
        public static final String TAG = "CodeModeSnapshots.TooLargeError";
        public static final Schema<effect4j.schema.TaggedErr> SCHEMA = Schema.taggedError(
                TAG,
                fields("size", Schema.number(), "max", Schema.number()),
                r -> "Code mode snapshot is " + r.get("size") + " bytes, over the " + r.get("max") + " byte limit");
        public final long size;
        public final long max;

        public TooLargeError(long size, long max) {
            super("Code mode snapshot is " + size + " bytes, over the " + max + " byte limit");
            this.size = size;
            this.max = max;
        }

        @Override
        public String _tag() {
            return TAG;
        }

        public long size() {
            return size;
        }

        public long max() {
            return max;
        }
    }

    public static final class WriteError extends RuntimeException implements Tagged {
        public static final String TAG = "CodeModeSnapshots.WriteError";
        public static final Schema<effect4j.schema.TaggedErr> SCHEMA = Schema.taggedError(
                TAG,
                fields("runID", Schema.string(), "cause", Schema.defect()),
                r -> "Could not save Code Mode snapshot " + quote(String.valueOf(r.get("runID"))));
        public final String runID;
        public final Object cause_;

        public WriteError(String runID, Object cause) {
            super("Could not save Code Mode snapshot " + quote(runID), cause instanceof Throwable t ? t : null);
            this.runID = runID;
            this.cause_ = cause;
        }

        @Override
        public String _tag() {
            return TAG;
        }

        public String runID() {
            return runID;
        }

        public Object cause_() {
            return cause_;
        }
    }

    private static String quote(String s) {
        return com.fasterxml.jackson.databind.node.TextNode.valueOf(s).toString();
    }

    private static Map<String, Schema<?>> fields(Object... kv) {
        Map<String, Schema<?>> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Schema<?>) kv[i + 1]);
        return m;
    }

    public interface Interface {
        /**
         * A failed write leaves no snapshot behind. {@code CodeModeTool.suspend} writes after the program has
         * suspended, so there a failed write means the run is gone, not still running. Error: TooLargeError|WriteError.
         */
        Effect<Void, RuntimeException> write(String runID, Header header, byte[] bytes);

        /** A missing or unreadable snapshot is none; a damaged one is deleted before returning none. */
        Effect<Option<Saved>, Object> read(String runID);

        Effect<Void, Object> remove(String runID);

        /** Deletes snapshots {@code keep} rejects and snapshots older than {@code maxAge}. */
        Effect<Void, Object> sweep(SweepOptions options);
    }

    /** Where suspended Code Mode runs are kept until a wait resumes them. */
    public static final Context.Key<Interface> Service =
            new Context.Key<>("@opencode/CodeModeSnapshots", Interface.class);

    /** A store that lives as long as this process, for tests. */
    public static Interface memory() {
        Map<String, Saved> saved = new java.util.concurrent.ConcurrentHashMap<>();
        // Insertion order matters for nothing observable; sweep removes by key.
        return new Interface() {
            @Override
            public Effect<Void, RuntimeException> write(String runID, Header header, byte[] bytes) {
                return Effect.sync(() -> {
                    saved.put(runID, new Saved(header, bytes));
                    return null;
                });
            }

            @Override
            public Effect<Option<Saved>, Object> read(String runID) {
                return Effect.sync(() -> Option.fromNullishOr(saved.get(runID)));
            }

            @Override
            public Effect<Void, Object> remove(String runID) {
                return Effect.sync(() -> {
                    saved.remove(runID);
                    return null;
                });
            }

            @Override
            public Effect<Void, Object> sweep(SweepOptions options) {
                return effect4j.Eff.gen(() -> {
                    if (saved.isEmpty()) return null;
                    Set<String> keep = effect4j.Eff.await(options.keep());
                    for (String runID : new ArrayList<>(saved.keySet())) if (!keep.contains(runID)) saved.remove(runID);
                    return null;
                });
            }
        };
    }

    public static final Layer<Interface> memoryLayer = Layer.sync(Service, Snapshots::memory);
}
