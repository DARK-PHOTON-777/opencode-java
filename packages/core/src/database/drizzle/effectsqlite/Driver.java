package opencode.core.database.drizzle.effectsqlite;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import opencode.core.database.drizzle.effectsqlite.Session.EffectSQLiteSession;
import opencode.core.database.drizzle.effectsqlite.Session.EffectSQLiteSessionOptions;
import opencode.core.database.drizzle.effectsqlite.Session.SqlClient;
import opencode.core.database.drizzle.sqlitecore.effect.Db;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Dialect;
import opencode.core.database.drizzle.sqlitecore.effect.Session.EffectLoggerShape;

/**
 * Port of core/src/database/drizzle/effect-sqlite/driver.ts.
 *
 * <p>Nested: EffectSQLiteDatabase (class). Context services SQL_CLIENT and EFFECT_LOGGER stand in for the TS
 * SqlClient and EffectLogger tags. DefaultServices is the EffectLogger.Default layer (stub:effect; no Layer for
 * EffectLogger exists yet and it throws). The TS `@example` comment is kept as documentation of make().
 */
public final class Driver {
    private Driver() {}

    /** Context tag for effect/sql/SqlClient. */
    public static final Context.Key<SqlClient> SQL_CLIENT =
            new Context.Key<>("effect/sql/SqlClient", SqlClient.class);

    /** Context tag for drizzle-orm/effect-core EffectLogger. */
    public static final Context.Key<EffectLoggerShape> EFFECT_LOGGER =
            new Context.Key<>("drizzle-orm/effect-core/EffectLogger", EffectLoggerShape.class);

    /** Port of class EffectSQLiteDatabase. */
    public static class EffectSQLiteDatabase extends Db<Object> {
        public static final String ENTITY_KIND = "EffectSQLiteDatabase";

        /** Set by make(); mirrors `db.$client = client`. */
        public SqlClient $client;

        public EffectSQLiteDatabase(Dialect dialect, EffectSQLiteSession session) {
            super(dialect, session);
        }
    }

    /** EffectLogger.Default. stub:effect (no EffectLogger layer yet). */
    public static Layer<Object> DefaultServices() {
        throw new UnsupportedOperationException("stub:effect EffectLogger.Default");
    }

    /**
     * Creates an EffectSQLiteDatabase. Requires the SqlClient and EffectLogger services to be provided.
     *
     * <p>TS example: {@code EffectDrizzleSqlite.make().pipe(Effect.provide(DefaultServices), Effect.provide(SqliteClient.layer(...)))}.
     */
    public static Effect<EffectSQLiteDatabase, Object> make() {
        return Effect.<EffectSQLiteDatabase, Object>fn("SQLiteDrizzle.make", () -> {
            SqlClient client = Eff.await(Effect.<SqlClient, Object>service(SQL_CLIENT));
            EffectLoggerShape logger = Eff.await(Effect.<EffectLoggerShape, Object>service(EFFECT_LOGGER));

            Dialect dialect = Dialect.create();
            EffectSQLiteSession session = new EffectSQLiteSession(client, dialect, new EffectSQLiteSessionOptions(logger));
            EffectSQLiteDatabase db = new EffectSQLiteDatabase(dialect, session);
            db.$client = client;
            return db;
        });
    }

    /** make() with DefaultServices already provided. */
    public static Effect<EffectSQLiteDatabase, Object> makeWithDefaults() {
        return Effect.provide(make(), DefaultServices());
    }
}
