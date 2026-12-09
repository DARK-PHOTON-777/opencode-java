package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import opencode.core.database.drizzle.internal.DrizzleUtils;
import opencode.core.database.drizzle.sqlitecore.effect.Session.ExecuteMethod;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Query;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectPreparedQuery;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/update.ts.
 *
 * <p>Nested: SQLiteEffectUpdateBuilder (class), SQLiteEffectUpdateBase (class + interface merged), JoinConfig
 * (SQLiteUpdateConfig.joins entry), UpdateConfig (SQLiteUpdateConfig), SQLiteEffectUpdateJoinFn. The TS conditional
 * types (SQLiteEffectUpdateWithout, SQLiteEffectUpdateWithJoins, SQLiteEffectUpdateReturning*, SQLiteEffectUpdate*,
 * AnySQLiteEffectUpdate, SQLiteEffectUpdatePrepare) are compile-time only and are erased.
 *
 * <p>stub:drizzle-orm: SelectionProxyHandler, `is()`, and SQL/dialect building throw UnsupportedOperationException.
 * Column-proxy access in join ON callbacks and orderBy callbacks is therefore not available yet.
 */
public final class Update {
    private Update() {}

    /** TS SQLiteUpdateConfig. */
    public static final class UpdateConfig {
        public Object set;
        public Object table;
        public final List<JoinConfig> joins = new ArrayList<>();
        public Object from;
        public Object where;
        public Object orderBy;
        public Object limit;
        public Object returning;
    }

    /** One entry of SQLiteUpdateConfig.joins. */
    public record JoinConfig(Object on, Object table, String joinType, String alias) {}

    /** SQLiteEffectUpdateJoinFn: (table, on) => this. */
    @FunctionalInterface
    public interface SQLiteEffectUpdateJoinFn {
        SQLiteEffectUpdateBase apply(Object table, Object on);
    }

    /** Port of class SQLiteEffectUpdateBuilder. */
    public static class SQLiteEffectUpdateBuilder {
        public static final String ENTITY_KIND = "SQLiteEffectUpdateBuilder";

        protected final Object table;
        protected final SQLiteEffectSession session;
        protected final Session.Dialect dialect;

        public SQLiteEffectUpdateBuilder(Object table, SQLiteEffectSession session, Session.Dialect dialect) {
            this.table = table;
            this.session = session;
            this.dialect = dialect;
        }

        public SQLiteEffectUpdateBase set(Map<String, Object> values) {
            return new SQLiteEffectUpdateBase(table, DrizzleUtils.mapUpdateSet(table, values), session, dialect);
        }
    }

    /** Port of class SQLiteEffectUpdateBase (SQLiteEffectUpdate). */
    public static class SQLiteEffectUpdateBase {
        public static final String ENTITY_KIND = "SQLiteEffectUpdate";

        /** @internal */
        public final UpdateConfig config;

        private final SQLiteEffectSession effectSession;
        private final Session.Dialect effectDialect;

        public final SQLiteEffectUpdateJoinFn leftJoin = createJoin("left");
        public final SQLiteEffectUpdateJoinFn rightJoin = createJoin("right");
        public final SQLiteEffectUpdateJoinFn innerJoin = createJoin("inner");
        public final SQLiteEffectUpdateJoinFn fullJoin = createJoin("full");

        public SQLiteEffectUpdateBase(Object table, Object set, SQLiteEffectSession effectSession, Session.Dialect effectDialect) {
            this.config = new UpdateConfig();
            this.config.set = set;
            this.config.table = table;
            this.effectSession = effectSession;
            this.effectDialect = effectDialect;
        }

        public SQLiteEffectUpdateBase from(Object source) {
            this.config.from = source;
            return this;
        }

        private SQLiteEffectUpdateJoinFn createJoin(String joinType) {
            return (table, on) -> {
                String tableName = DrizzleUtils.getTableLikeName(table);
                if (tableName != null && config.joins.stream().anyMatch(j -> tableName.equals(j.alias()))) {
                    throw new IllegalStateException("Alias \"" + tableName + "\" is already used in this query");
                }
                Object resolvedOn = on;
                if (on instanceof BiFunction<?, ?, ?> fn) {
                    Object from = null;
                    if (config.from != null) {
                        // TS: is(table, SQLiteTable) / is(table, Subquery) / is(table, SQLiteViewBase) dispatch.
                        throw Session.stub("is() dispatch for join source");
                    }
                    @SuppressWarnings("unchecked")
                    BiFunction<Object, Object, Object> f = (BiFunction<Object, Object, Object>) fn;
                    // TS wraps both arguments in SelectionProxyHandler (stub:drizzle-orm); passed through unproxied here.
                    resolvedOn = f.apply(DrizzleUtils.getTableColumnsRuntime(config.table), from);
                }
                config.joins.add(new JoinConfig(resolvedOn, table, joinType, tableName));
                return this;
            };
        }

        public SQLiteEffectUpdateBase where(Object where) {
            config.where = where;
            return this;
        }

        /** orderBy(builder) or orderBy(...columns). */
        @SuppressWarnings("unchecked")
        public SQLiteEffectUpdateBase orderBy(Object... columns) {
            if (columns.length > 0 && columns[0] instanceof Function<?, ?> builder) {
                Object columnsProxy = DrizzleUtils.getTableColumnsRuntime(config.table);
                Object orderBy = ((Function<Object, Object>) builder).apply(columnsProxy);
                config.orderBy = orderBy instanceof List<?> ? orderBy : List.of(orderBy);
                return this;
            }
            config.orderBy = List.of(columns);
            return this;
        }

        public SQLiteEffectUpdateBase limit(Object limit) {
            config.limit = limit;
            return this;
        }

        /** returning() with no arguments selects all table columns. */
        public SQLiteEffectUpdateBase returning() {
            return returning(DrizzleUtils.getTableColumnsRuntime(config.table));
        }

        public SQLiteEffectUpdateBase returning(Object fields) {
            @SuppressWarnings("unchecked")
            Map<String, Object> f = (Map<String, Object>) fields;
            config.returning = DrizzleUtils.orderSelectedFields(f, List.of());
            return this;
        }

        /** @internal */
        public Object getSQL() {
            return effectDialect.buildUpdateQuery(config);
        }

        public Query toSQL() {
            return effectDialect.sqlToQuery(getSQL());
        }

        /** @internal */
        public SQLiteEffectPreparedQuery _prepare() {
            return effectSession.prepareQuery(
                    effectDialect.sqlToQuery(getSQL()),
                    config.returning,
                    config.returning != null ? ExecuteMethod.all : ExecuteMethod.run);
        }

        public SQLiteEffectPreparedQuery prepare() {
            return _prepare();
        }

        public Effect<Object, Object> run(Map<String, Object> placeholderValues) {
            return _prepare().run(placeholderValues);
        }

        public Effect<Object, Object> all(Map<String, Object> placeholderValues) {
            return _prepare().all(placeholderValues);
        }

        public Effect<Object, Object> get(Map<String, Object> placeholderValues) {
            return _prepare().get(placeholderValues);
        }

        public Effect<Object, Object> values(Map<String, Object> placeholderValues) {
            return _prepare().values(placeholderValues);
        }

        public Effect<Object, Object> execute(Map<String, Object> placeholderValues) {
            return _prepare().execute(placeholderValues);
        }

        public SQLiteEffectUpdateBase $dynamic() {
            return this;
        }
    }
}
