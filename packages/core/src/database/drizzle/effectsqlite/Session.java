package opencode.core.database.drizzle.effectsqlite;

import effect4j.Context;
import effect4j.Effect;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Dialect;
import opencode.core.database.drizzle.sqlitecore.effect.Session.EffectLoggerShape;
import opencode.core.database.drizzle.sqlitecore.effect.Session.ExecuteMethod;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Query;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectPreparedQuery;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteTransactionConfig;

/**
 * Port of core/src/database/drizzle/effect-sqlite/session.ts.
 *
 * <p>Nested: SqlClient (effect/sql/SqlClient, stub:effect: only the members this session uses), Statement,
 * EffectSQLiteSessionOptions, EffectSQLiteSession, EffectSQLiteTransaction, and the BEGIN-statement service
 * {@link #BEGIN_TRANSACTION}. The type-only exports EffectSQLiteQueryEffectHKT and EffectSQLiteRunResult are erased.
 *
 * <p>Shim gap: Effect.withTracerEnabled(false) (used to suppress statement spans) is not in effect4j yet; the
 * statement effects are returned without tracer suppression, and the "suppresses statement spans" test is disabled.
 */
public final class Session {
    private Session() {}

    /** Context key for BeginTransaction (effect/sql/SqlClient); the client reads it when it begins a transaction. */
    public static final Context.Key<Optional<String>> BEGIN_TRANSACTION =
            new Context.Key<>("effect/sql/SqlClient/BeginTransaction", (Class<Optional<String>>) (Class<?>) Optional.class);

    /** One prepared statement of a SqlClient (client.unsafe(sql, params)). */
    public interface Statement {
        Effect<Object, Object> values();

        Effect<Object, Object> withoutTransform();
    }

    /** effect/sql/SqlClient subset used by this session. */
    public interface SqlClient {
        /** TS `transactionStatements`; false when the runtime manages transactions natively. */
        default Boolean transactionStatements() {
            return null;
        }

        Statement unsafe(String sql, List<Object> params);

        <A> Effect<A, Object> withTransaction(Effect<A, Object> body);
    }

    /** `NativeTransactionSqlClient` is a SqlClient whose transactionStatements is false. */
    public static boolean managesTransactionsNatively(SqlClient client) {
        return Boolean.FALSE.equals(client.transactionStatements());
    }

    /** EffectSQLiteSessionOptions. */
    public record EffectSQLiteSessionOptions(EffectLoggerShape logger) {}

    /** Port of class EffectSQLiteSession. */
    public static class EffectSQLiteSession extends opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession {
        public static final String ENTITY_KIND = "EffectSQLiteSession";

        private final SqlClient client;
        private final EffectSQLiteSessionOptions options;

        public EffectSQLiteSession(SqlClient client, Dialect dialect, EffectSQLiteSessionOptions options) {
            super(dialect);
            this.client = client;
            this.options = options;
        }

        @Override
        public SQLiteEffectPreparedQuery prepareQuery(Query query, Object fields, ExecuteMethod executeMethod) {
            return new SQLiteEffectPreparedQuery(
                    (params, method) -> execute(query, params, method), query, options.logger(), fields, executeMethod);
        }

        private Effect<Object, Object> execute(Query query, List<Object> params, ExecuteMethod method) {
            Statement statement = client.unsafe(query.sql(), params);
            if (method == ExecuteMethod.values) {
                return statement.values();
            }
            if (method == ExecuteMethod.get) {
                return statement.withoutTransform().map(rows -> {
                    List<?> l = (List<?>) rows;
                    return l.isEmpty() ? null : l.get(0);
                });
            }
            return statement.withoutTransform();
        }

        /**
         * Without a behavior, or on a natively-managed client, the client's own withTransaction runs. With a behavior,
         * the BEGIN statement is passed as the BeginTransaction service; nested transactions get no BEGIN.
         */
        @Override
        public <A> Effect<A, Object> transaction(
                Function<opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectTransaction, Effect<A, Object>> transaction,
                SQLiteTransactionConfig config) {
            Effect<A, Object> body = Effect.suspend(() -> transaction.apply(new EffectSQLiteTransaction(dialect, this)));
            if (config == null || config.behavior() == null || managesTransactionsNatively(client)) {
                return client.withTransaction(body);
            }
            Effect<A, Object> begun = Effect.provideService(
                    client.withTransaction(Effect.provideService(body, BEGIN_TRANSACTION, Optional.empty())),
                    BEGIN_TRANSACTION,
                    Optional.of("BEGIN " + config.behavior().toUpperCase()));
            return begun;
        }
    }

    /** Port of class EffectSQLiteTransaction. */
    public static class EffectSQLiteTransaction
            extends opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectTransaction {
        public static final String ENTITY_KIND = "EffectSQLiteTransaction";

        public EffectSQLiteTransaction(Dialect dialect, opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession session) {
            super(dialect, session);
        }
    }
}
