package opencode.core.database;

import effect4j.Effect;
import effect4j.Layer;

/** Port of core/src/database/v1-migration.noop.ts. */
public final class V1MigrationNoop {
    private V1MigrationNoop() {}

    public record Status(String status) {
        public Status {
            if (!"completed".equals(status)) throw new IllegalArgumentException("status must be completed");
        }
    }

    public static final Layer<Object> layer = Layer.empty();

    public static <E> Effect<Status, E> status() {
        return Effect.succeed(new Status("completed"));
    }

    public static <E> Effect<Status, E> run() {
        return Effect.succeed(new Status("completed"));
    }
}
