package opencode.core.database;

import effect4j.Effect;
import effect4j.Layer;

/** Port of core/src/database/v1-migration.ts: re-exports the `#v1-migration` import (resolves to the noop variant). */
public final class V1Migration {
    private V1Migration() {}

    public static final Layer<Object> layer = V1MigrationNoop.layer;

    public static <E> Effect<V1MigrationNoop.Status, E> status() {
        return V1MigrationNoop.status();
    }

    public static <E> Effect<V1MigrationNoop.Status, E> run() {
        return V1MigrationNoop.run();
    }
}
