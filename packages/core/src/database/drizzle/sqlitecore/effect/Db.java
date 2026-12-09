package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.List;

/**
 * Port of database/drizzle/sqlite-core/effect/db.ts (class {@code SQLiteEffectDatabase}).
 *
 * <p>STUB:drizzle-orm. Every query builder, raw query and transaction needs drizzle-orm's SQLite dialect and session
 * (the sibling drizzle batch); each method below throws until those are ported. The shape (method names and the
 * raw-query actions) matches upstream so callers can be written against it.
 */
public class Db<TRunResult> {

    /** Upstream constructor arguments: the SQLite dialect and the effect session, both opaque here. */
    public Db(Object dialect, Object session) {}

    private static UnsupportedOperationException stub() {
        return new UnsupportedOperationException("stub:drizzle-orm");
    }

    public Object select(Object... fields) {
        throw stub();
    }

    public Object selectDistinct(Object... fields) {
        throw stub();
    }

    public Object update(Object table) {
        throw stub();
    }

    public Object insert(Object into) {
        throw stub();
    }

    public Object delete(Object from) {
        throw stub();
    }

    public Raw.SQLiteEffectRaw<TRunResult> run(Object query) {
        throw stub();
    }

    public <T> Raw.SQLiteEffectRaw<List<T>> all(Object query) {
        throw stub();
    }

    public <T> Raw.SQLiteEffectRaw<T> get(Object query) {
        throw stub();
    }

    public <T> Raw.SQLiteEffectRaw<List<T>> values(Object query) {
        throw stub();
    }

    /** Upstream {@code transaction}: runs {@code tx} inside a transaction. */
    public <A, E> Effect<A, E> transaction(java.util.function.Function<Object, Effect<A, E>> tx, Object config) {
        throw stub();
    }
}
