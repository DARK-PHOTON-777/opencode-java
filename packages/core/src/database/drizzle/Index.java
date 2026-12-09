package opencode.core.database.drizzle;

import effect4j.Effect;
import effect4j.Layer;
import opencode.core.database.drizzle.effectsqlite.Driver;

/**
 * Port of core/src/database/drizzle/index.ts.
 *
 * <p>The file re-exports effect-sqlite/driver and effect-sqlite/session (see the effectsqlite package) and exports
 * the namespace {@code EffectDrizzleSqlite}, which is this class: make, makeWithDefaults and DefaultServices delegate
 * to Driver.
 */
public final class Index {
    private Index() {}

    public static Effect<Driver.EffectSQLiteDatabase, Object> make() {
        return Driver.make();
    }

    public static Effect<Driver.EffectSQLiteDatabase, Object> makeWithDefaults() {
        return Driver.makeWithDefaults();
    }

    public static Layer<Object> DefaultServices() {
        return Driver.DefaultServices();
    }
}
