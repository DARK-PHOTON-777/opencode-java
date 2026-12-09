package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Cause;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.sql.EffectDrizzleQueryError;
import opencode.core.database.drizzle.internal.DrizzleUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/session.ts.
 *
 * <p>Type parameters (TEffectHKT, TRunResult) are erased: Effect requirements live in the thread-local Context.
 * Drizzle-orm runtime objects (SQL, SQLiteDialect, PreparedQuery, EffectLoggerShape) are opaque {@code Object}s;
 * the dialect and the fillPlaceholders helper are stub:drizzle-orm and throw UnsupportedOperationException.
 *
 * <p>Nested types: SQLiteEffectPreparedQuery, SQLiteEffectSession, SQLiteEffectTransaction (TS classes), Query,
 * ExecuteMethod (SQLiteExecuteMethod | "values"), Dialect, EffectLoggerShape, SQLiteTransactionConfig,
 * EffectTransactionRollbackError (drizzle-orm/effect-core/errors).
 */
public final class Session {
    private Session() {}

    /** drizzle-orm SQLiteDialect. stub:drizzle-orm: the factory is the only place the Java side would bind it. */
    public interface Dialect {
        Query sqlToQuery(Object sql);

        Object buildUpdateQuery(Object config);

        Object buildUpdateSet(Object table, Object set);

        Object buildDeleteQuery(Object config);

        Object buildInsertQuery(Object config);

        Object buildSelectQuery(Object config);

        /** stub:drizzle-orm `new SQLiteDialect()`; every method throws until drizzle-orm is ported. */
        static Dialect create() {
            return new Dialect() {
                public Query sqlToQuery(Object sql) { throw stub("SQLiteDialect.sqlToQuery"); }
                public Object buildUpdateQuery(Object config) { throw stub("SQLiteDialect.buildUpdateQuery"); }
                public Object buildUpdateSet(Object table, Object set) { throw stub("SQLiteDialect.buildUpdateSet"); }
                public Object buildDeleteQuery(Object config) { throw stub("SQLiteDialect.buildDeleteQuery"); }
                public Object buildInsertQuery(Object config) { throw stub("SQLiteDialect.buildInsertQuery"); }
                public Object buildSelectQuery(Object config) { throw stub("SQLiteDialect.buildSelectQuery"); }
            };
        }
    }

    /** drizzle-orm `Query`: {sql, params}. */
    public record Query(String sql, List<Object> params) {}

    /** drizzle-orm/effect-core/logger EffectLoggerShape. */
    public interface EffectLoggerShape {
        Effect<Void, Object> logQuery(String sql, List<Object> params);
    }

    /** SQLiteExecuteMethod ("run" | "all" | "get") plus the Effect-only "values" method. */
    public enum ExecuteMethod { run, all, get, values }

    /** `SQLiteTransactionConfig` ({ behavior?: "deferred" | "immediate" | "exclusive" }). */
    public record SQLiteTransactionConfig(String behavior) {}

    /** drizzle-orm/effect-core/errors EffectTransactionRollbackError (tagged error returned by rollback()). */
    public static final class EffectTransactionRollbackError extends RuntimeException implements Tagged {
        public EffectTransactionRollbackError() {
            super("EffectTransactionRollbackError");
        }

        @Override
        public String _tag() {
            return "EffectTransactionRollbackError";
        }
    }

    static UnsupportedOperationException stub(String what) {
        return new UnsupportedOperationException("stub:drizzle-orm " + what);
    }

    /** Port of class SQLiteEffectPreparedQuery. */
    public static class SQLiteEffectPreparedQuery {
        /** @internal */
        public Map<String, Boolean> joinsNotNullableMap;

        private final ExecuteMethod effectExecuteMethod;
        private final BiFunction<List<Object>, ExecuteMethod, Effect<Object, Object>> executor;
        protected final Query query;
        private final EffectLoggerShape logger;
        private final Object fields;

        public SQLiteEffectPreparedQuery(
                BiFunction<List<Object>, ExecuteMethod, Effect<Object, Object>> executor,
                Query query,
                EffectLoggerShape logger,
                Object fields,
                ExecuteMethod executeMethod) {
            this.executor = executor;
            this.query = query;
            this.logger = logger;
            this.fields = fields;
            this.effectExecuteMethod = executeMethod;
        }

        public Effect<Object, Object> run(Map<String, Object> placeholderValues) {
            return executeQuery(placeholderValues, ExecuteMethod.run, null);
        }

        public Effect<Object, Object> all(Map<String, Object> placeholderValues) {
            if (fields == null) {
                return executeQuery(placeholderValues, ExecuteMethod.all, null);
            }
            return executeQuery(placeholderValues, ExecuteMethod.values, rows -> mapAllResult(rows, false));
        }

        public Effect<Object, Object> get(Map<String, Object> placeholderValues) {
            if (fields == null) {
                return executeQuery(placeholderValues, ExecuteMethod.get, null);
            }
            return executeQuery(placeholderValues, ExecuteMethod.values, rows -> mapGetResult(rows, false));
        }

        public Effect<Object, Object> values(Map<String, Object> placeholderValues) {
            return executeQuery(placeholderValues, ExecuteMethod.values, null);
        }

        public Effect<Object, Object> execute(Map<String, Object> placeholderValues) {
            return switch (effectExecuteMethod) {
                case run -> run(placeholderValues);
                case all -> all(placeholderValues);
                case get -> get(placeholderValues);
                case values -> values(placeholderValues);
            };
        }

        public Object mapRunResult(Object result, boolean isFromBatch) {
            return result;
        }

        @SuppressWarnings("unchecked")
        public Object mapAllResult(Object rows, boolean isFromBatch) {
            if (isFromBatch) {
                rows = rows instanceof List<?> ? rows : List.of();
            }
            if (fields == null) {
                return rows;
            }
            List<Object> out = new ArrayList<>();
            for (Object row : (List<Object>) rows) {
                out.add(DrizzleUtils.mapResultRow(fields, (List<Object>) row, joinsNotNullableMap));
            }
            return out;
        }

        @SuppressWarnings("unchecked")
        public Object mapGetResult(Object rows, boolean isFromBatch) {
            if (isFromBatch) {
                rows = rows instanceof List<?> ? rows : List.of();
            }
            if (fields == null) {
                return rows instanceof List<?> l ? (l.isEmpty() ? null : l.get(0)) : rows;
            }
            Object row = rows instanceof List<?> l ? (l.isEmpty() ? null : l.get(0)) : rows;
            if (row == null) {
                return null;
            }
            return DrizzleUtils.mapResultRow(fields, (List<Object>) row, joinsNotNullableMap);
        }

        private Effect<Object, Object> executeQuery(
                Map<String, Object> placeholderValues, ExecuteMethod executeMethod, Function<Object, Object> mapResult) {
            return Eff.gen(() -> {
                List<Object> params = fillPlaceholders(query.params(), placeholderValues == null ? Map.of() : placeholderValues);
                Eff.await(logger.logQuery(query.sql(), params));
                Effect<Object, Object> inner = Effect.suspend(() -> executor.apply(params, executeMethod));
                Effect<Object, Object> mapped = inner.flatMap(result -> mapQueryResult(result, mapResult))
                        .mapError(e -> (Object) new EffectDrizzleQueryError(query.sql(), Cause.fail(e)));
                return Eff.await(mapped);
            });
        }

        private static Effect<Object, Object> mapQueryResult(Object result, Function<Object, Object> mapResult) {
            if (mapResult == null) {
                return Effect.succeed(result);
            }
            return Effect.tryCatch(() -> mapResult.apply(result), t -> (Object) t);
        }

        /** drizzle-orm fillPlaceholders. stub:drizzle-orm */
        static List<Object> fillPlaceholders(List<Object> params, Map<String, Object> values) {
            throw stub("fillPlaceholders");
        }

        public Query getQuery() {
            return query;
        }

        public Object mapResult(Object response, boolean isFromBatch) {
            return switch (effectExecuteMethod) {
                case run -> mapRunResult(response, isFromBatch);
                case all -> mapAllResult(response, isFromBatch);
                case get -> mapGetResult(response, isFromBatch);
                default -> null;
            };
        }
    }

    /**
     * Port of abstract class SQLiteEffectSession. (The TS explicit-variance comment is a compile-time concern and has
     * no Java counterpart.)
     */
    public abstract static class SQLiteEffectSession {
        public final Dialect dialect;

        protected SQLiteEffectSession(Dialect dialect) {
            this.dialect = dialect;
        }

        public abstract SQLiteEffectPreparedQuery prepareQuery(Query query, Object fields, ExecuteMethod executeMethod);

        public Effect<Object, Object> run(Object query) {
            return prepareQuery(dialect.sqlToQuery(query), null, ExecuteMethod.run).run(null);
        }

        public Effect<Object, Object> all(Object query) {
            return prepareQuery(dialect.sqlToQuery(query), null, ExecuteMethod.all).all(null);
        }

        public Effect<Object, Object> get(Object query) {
            return prepareQuery(dialect.sqlToQuery(query), null, ExecuteMethod.get).get(null);
        }

        /** Mirrors the TS source, which prepares the "all" method for values(). */
        public Effect<Object, Object> values(Object query) {
            return prepareQuery(dialect.sqlToQuery(query), null, ExecuteMethod.all).values(null);
        }

        public abstract <A> Effect<A, Object> transaction(
                Function<SQLiteEffectTransaction, Effect<A, Object>> transaction, SQLiteTransactionConfig config);
    }

    /**
     * Port of abstract class SQLiteEffectTransaction. Upstream extends SQLiteEffectDatabase; the sibling Db.java on
     * disk is the stand-in {@code Db} class, so this extends {@code Db<Object>} until that port lands.
     */
    public abstract static class SQLiteEffectTransaction extends Db<Object> {
        protected SQLiteEffectTransaction(Dialect dialect, SQLiteEffectSession session) {
            super(dialect, session);
        }

        public EffectTransactionRollbackError rollback() {
            return new EffectTransactionRollbackError();
        }
    }
}
