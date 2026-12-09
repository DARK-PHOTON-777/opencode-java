package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.core.database.drizzle.internal.DrizzleUtils;
import opencode.core.database.drizzle.sqlitecore.effect.Session.ExecuteMethod;
import opencode.core.database.drizzle.sqlitecore.effect.Session.Query;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectPreparedQuery;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/delete.ts (class SQLiteEffectDeleteBase).
 *
 * <p>The TS conditional and type-only exports (SQLiteEffectDeleteWithout, SQLiteEffectDeleteReturning*,
 * SQLiteEffectDeleteExecute, SQLiteEffectDeletePrepare, SQLiteEffectDeleteDynamic, SQLiteEffectDelete,
 * AnySQLiteEffectDelete) are compile-time only and erased. RunnableQuery / SQLWrapper / Effect interfaces are
 * drizzle-orm / effect-TS types and are not represented.
 */
public final class Delete {
    private Delete() {}

    /** TS SQLiteDeleteConfig. */
    public static final class DeleteConfig {
        public Object table;
        public Object where;
        public Object orderBy;
        public Object limit;
        public Object returning;
    }

    /** Port of class SQLiteEffectDeleteBase. */
    public static class SQLiteEffectDeleteBase {
        public static final String ENTITY_KIND = "SQLiteEffectDelete";

        /** @internal */
        public final DeleteConfig config;

        private final Object table;
        private final SQLiteEffectSession effectSession;
        private final Session.Dialect effectDialect;

        public SQLiteEffectDeleteBase(Object table, SQLiteEffectSession effectSession, Session.Dialect effectDialect) {
            this.table = table;
            this.effectSession = effectSession;
            this.effectDialect = effectDialect;
            this.config = new DeleteConfig();
            this.config.table = table;
        }

        public SQLiteEffectDeleteBase where(Object where) {
            config.where = where;
            return this;
        }

        /** orderBy(builder) or orderBy(...columns). */
        @SuppressWarnings("unchecked")
        public SQLiteEffectDeleteBase orderBy(Object... columns) {
            if (columns.length > 0 && columns[0] instanceof Function<?, ?> builder) {
                Object columnsProxy = DrizzleUtils.getTableColumnsRuntime(config.table);
                Object orderBy = ((Function<Object, Object>) builder).apply(columnsProxy);
                config.orderBy = orderBy instanceof List<?> ? orderBy : List.of(orderBy);
                return this;
            }
            config.orderBy = new ArrayList<>(List.of(columns));
            return this;
        }

        public SQLiteEffectDeleteBase limit(Object limit) {
            config.limit = limit;
            return this;
        }

        /** returning() with no arguments selects all table columns. */
        public SQLiteEffectDeleteBase returning() {
            return returning(DrizzleUtils.getTableColumnsRuntime(table));
        }

        public SQLiteEffectDeleteBase returning(Object fields) {
            @SuppressWarnings("unchecked")
            Map<String, Object> f = (Map<String, Object>) fields;
            config.returning = DrizzleUtils.orderSelectedFields(f, List.of());
            return this;
        }

        /** @internal */
        public Object getSQL() {
            return effectDialect.buildDeleteQuery(config);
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

        public SQLiteEffectDeleteBase $dynamic() {
            return this;
        }
    }
}
