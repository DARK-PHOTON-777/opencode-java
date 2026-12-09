package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/raw.ts. STUB:drizzle-orm. Holds the shape of
 * SQLiteEffectRaw; getQuery/mapResult need drizzle's SQLiteDialect.
 */
public final class Raw {
    private Raw() {}

    public enum Action { all, get, values, run }

    public static class SQLiteEffectRaw<TResult> {
        public final Supplier<Effect<TResult, Object>> execute;
        public final Supplier<Object> getSQL;
        private final Action action;
        private final Object dialect;
        private final Function<Object, Object> mapBatchResult;

        public SQLiteEffectRaw(Supplier<Effect<TResult, Object>> execute, Supplier<Object> getSQL, Action action,
                Object dialect, Function<Object, Object> mapBatchResult) {
            this.execute = execute;
            this.getSQL = getSQL;
            this.action = action;
            this.dialect = dialect;
            this.mapBatchResult = mapBatchResult;
        }

        public Object getQuery() {
            throw new UnsupportedOperationException("stub: drizzle-orm");
        }

        public Object mapResult(Object result, boolean isFromBatch) {
            return isFromBatch ? mapBatchResult.apply(result) : result;
        }

        public SQLiteEffectRaw<TResult> _prepare() {
            return this;
        }
    }
}
