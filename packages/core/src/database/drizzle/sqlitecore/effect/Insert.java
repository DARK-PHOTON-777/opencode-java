package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.core.database.drizzle.sqlitecore.effect.Session.ExecuteMethod;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Query;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectPreparedQuery;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession;
import opencode.core.database.drizzle.internal.DrizzleUtils;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/insert.ts.
 *
 * <p>Nested: SQLiteEffectInsertBuilder, SQLiteEffectInsertBase, InsertConfig (SQLiteInsertConfig),
 * OnConflictDoNothingConfig, OnConflictDoUpdateConfig. The TS conditional and type-only exports
 * (SQLiteEffectInsertWithout, SQLiteEffectInsertReturning*, SQLiteEffectInsertExecute, SQLiteEffectInsertPrepare,
 * SQLiteEffectInsertDynamic, SQLiteEffectInsert, AnySQLiteEffectInsert, SQLiteInsertValue, SQLiteInsertSelection)
 * are compile-time only and erased.
 *
 * <p>stub:drizzle-orm: sql`` templates, `is()`, haveSameKeys, QueryBuilder and the insert SQL builder throw.
 */
public final class Insert {
    private Insert() {}

    /** TS SQLiteInsertConfig. */
    public static final class InsertConfig {
        public Object table;
        /** A list of row values, or the SQL / query builder result when select is true. */
        public Object values;
        public boolean select;
        public Object returning;
        public List<Object> onConflict;
    }

    /** Options of onConflictDoNothing(config = {}). */
    public record OnConflictDoNothingConfig(Object target, Object where) {
        public static final OnConflictDoNothingConfig EMPTY = new OnConflictDoNothingConfig(null, null);
    }

    /** SQLiteEffectInsertOnConflictDoUpdateConfig. The deprecated `where` is mutually exclusive with targetWhere/setWhere. */
    public record OnConflictDoUpdateConfig(
            Object target, Object where, Object targetWhere, Object setWhere, Map<String, Object> set) {}

    private static UnsupportedOperationException stub(String what) {
        return Session.stub(what);
    }

    /** Port of class SQLiteEffectInsertBuilder. */
    public static class SQLiteEffectInsertBuilder {
        public static final String ENTITY_KIND = "SQLiteEffectInsertBuilder";

        protected final Object table;
        protected final SQLiteEffectSession session;
        protected final Session.Dialect dialect;

        public SQLiteEffectInsertBuilder(Object table, SQLiteEffectSession session, Session.Dialect dialect) {
            this.table = table;
            this.session = session;
            this.dialect = dialect;
        }

        /** values(value) or values(values[]); an empty list is rejected. */
        public SQLiteEffectInsertBase values(Object value) {
            List<Object> values = value instanceof List<?> l
                    ? new ArrayList<>(l)
                    : Collections.singletonList(value);
            if (values.isEmpty()) {
                throw new IllegalArgumentException("values() must be called with at least one value");
            }
            return new SQLiteEffectInsertBase(table, values, session, dialect, false);
        }

        /** select(qb => query) or select(sql) or select(query). */
        public SQLiteEffectInsertBase select(Object selectQuery) {
            Object select = selectQuery instanceof Function<?, ?> builder
                    ? ((Function<Object, Object>) builder).apply(stubQueryBuilder())
                    : selectQuery;
            if (!isSql(select) && !haveSameKeys(DrizzleUtils.getTableColumnsRuntime(table), select)) {
                throw new IllegalArgumentException(
                        "Insert select error: selected fields are not the same or are in a different order compared to the table definition");
            }
            return new SQLiteEffectInsertBase(table, select, session, dialect, true);
        }

        private static Object stubQueryBuilder() {
            throw stub("QueryBuilder");
        }

        private static boolean isSql(Object select) {
            throw stub("is(select, SQL)");
        }

        /** drizzle-orm/utils haveSameKeys. stub:drizzle-orm */
        private static boolean haveSameKeys(Object a, Object b) {
            throw stub("haveSameKeys");
        }
    }

    /** Port of class SQLiteEffectInsertBase (SQLiteEffectInsert). */
    public static class SQLiteEffectInsertBase {
        public static final String ENTITY_KIND = "SQLiteEffectInsert";

        /** @internal */
        public final InsertConfig config;

        private final SQLiteEffectSession effectSession;
        private final Session.Dialect effectDialect;

        public SQLiteEffectInsertBase(
                Object table, Object values, SQLiteEffectSession effectSession, Session.Dialect effectDialect, boolean select) {
            this.effectSession = effectSession;
            this.effectDialect = effectDialect;
            this.config = new InsertConfig();
            this.config.table = table;
            this.config.values = values;
            this.config.select = select;
        }

        public SQLiteEffectInsertBase returning() {
            return returning(DrizzleUtils.getTableColumnsRuntime(config.table));
        }

        public SQLiteEffectInsertBase returning(Object fields) {
            @SuppressWarnings("unchecked")
            Map<String, Object> f = (Map<String, Object>) fields;
            config.returning = DrizzleUtils.orderSelectedFields(f, List.of());
            return this;
        }

        /** onConflictDoNothing(), or with a target/where. */
        public SQLiteEffectInsertBase onConflictDoNothing() {
            return onConflictDoNothing(OnConflictDoNothingConfig.EMPTY);
        }

        public SQLiteEffectInsertBase onConflictDoNothing(OnConflictDoNothingConfig config) {
            if (this.config.onConflict == null) this.config.onConflict = new ArrayList<>();
            if (config.target() == null) {
                this.config.onConflict.add(sqlFragment(" on conflict do nothing"));
                return this;
            }
            Object targetSql = targetSql(config.target());
            Object whereSql = config.where() != null ? sqlFragment(" where ", config.where()) : sqlFragment("");
            this.config.onConflict.add(sqlFragment(" on conflict ", targetSql, " do nothing", whereSql));
            return this;
        }

        public SQLiteEffectInsertBase onConflictDoUpdate(OnConflictDoUpdateConfig config) {
            if (config.where() != null && (config.targetWhere() != null || config.setWhere() != null)) {
                throw new IllegalArgumentException(
                        "You cannot use both \"where\" and \"targetWhere\"/\"setWhere\" at the same time - \"where\" is deprecated, use \"targetWhere\" or \"setWhere\" instead.");
            }
            if (this.config.onConflict == null) this.config.onConflict = new ArrayList<>();
            Object whereSql = config.where() != null ? sqlFragment(" where ", config.where()) : null;
            Object targetWhereSql = config.targetWhere() != null ? sqlFragment(" where ", config.targetWhere()) : null;
            Object setWhereSql = config.setWhere() != null ? sqlFragment(" where ", config.setWhere()) : null;
            Object targetSql = targetSql(config.target());
            Object setSql = effectDialect.buildUpdateSet(
                    this.config.table, DrizzleUtils.mapUpdateSet(this.config.table, config.set()));
            this.config.onConflict.add(
                    sqlFragment(" on conflict ", targetSql, targetWhereSql, " do update set ", setSql, whereSql, setWhereSql));
            return this;
        }

        /** Array.isArray(target) ? sql`${target}` : sql`${[target]}`. */
        private static Object targetSql(Object target) {
            return sqlFragment(target instanceof List<?> ? target : Collections.singletonList(target));
        }

        /** drizzle-orm sql`` template. stub:drizzle-orm */
        private static Object sqlFragment(Object... parts) {
            throw stub("sql``");
        }

        /** @internal */
        public Object getSQL() {
            return effectDialect.buildInsertQuery(config);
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

        public SQLiteEffectInsertBase $dynamic() {
            return this;
        }
    }
}
