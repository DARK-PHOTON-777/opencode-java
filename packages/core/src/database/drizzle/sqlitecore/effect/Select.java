package opencode.core.database.drizzle.sqlitecore.effect;

import effect4j.Effect;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import opencode.core.database.drizzle.internal.DrizzleUtils;
import opencode.core.database.drizzle.sqlitecore.effect.Session.ExecuteMethod;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectPreparedQuery;
import opencode.core.database.drizzle.sqlitecore.effect.Session.SQLiteEffectSession;

/**
 * Port of core/src/database/drizzle/sqlite-core/effect/select.ts.
 *
 * <p>Nested: SQLiteEffectSelectBuilder (class), SQLiteEffectSelectBase (class; extends drizzle-orm's
 * SQLiteSelectBase in TS, whose where/limit/join/etc. builder methods are not ported yet), SQLiteEffectSelectHKT and
 * SQLiteEffectSelectPrepare / AnySQLiteEffectSelect (TS type-only, erased).
 *
 * <p>stub:drizzle-orm: `is()`, Subquery field extraction, getTableColumns, and the SQLiteSelectBase superclass
 * (joinsNotNullableMap is kept as a field; the drizzle superclass state is otherwise absent).
 */
public final class Select {
    private Select() {}

    private static UnsupportedOperationException stub(String what) {
        return Session.stub(what);
    }

    /** Port of class SQLiteEffectSelectBuilder. */
    public static class SQLiteEffectSelectBuilder {
        public static final String ENTITY_KIND = "SQLiteEffectSelectBuilder";

        private final Map<String, Object> fields;
        private final SQLiteEffectSession session;
        private final Session.Dialect dialect;
        private final Boolean distinct;

        /** constructor(config: { fields, session, dialect, distinct? }). */
        public SQLiteEffectSelectBuilder(
                Map<String, Object> fields, SQLiteEffectSession session, Session.Dialect dialect, Boolean distinct) {
            this.fields = fields;
            this.session = session;
            this.dialect = dialect;
            this.distinct = distinct;
        }

        /** from(source): table, subquery, view or SQL source. The partial flag is set when fields were selected. */
        public SQLiteEffectSelectBase from(Object source) {
            boolean isPartialSelect = this.fields != null;
            Map<String, Object> resolved;
            if (this.fields != null) {
                resolved = this.fields;
            } else {
                // TS: is(source, Subquery) / is(source, SQLiteViewBase) / is(source, SQL) / getTableColumns(source).
                throw stub("is() / getTableColumns for select source");
            }
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("table", source);
            config.put("fields", resolved);
            config.put("isPartialSelect", isPartialSelect);
            config.put("session", session);
            config.put("dialect", dialect);
            config.put("withList", null);
            config.put("distinct", distinct);
            return new SQLiteEffectSelectBase(config);
        }
    }

    /** Port of class SQLiteEffectSelectBase. */
    public static class SQLiteEffectSelectBase {
        public static final String ENTITY_KIND = "SQLiteEffectSelect";

        /** The SQLiteSelectBase `config` (SQLiteSelectConfig). */
        private final Map<String, Object> config;

        /** @internal Set by the drizzle SQLiteSelectBase joins machinery (not ported). */
        public Map<String, Boolean> joinsNotNullableMap = new HashMap<>();

        public SQLiteEffectSelectBase(Map<String, Object> config) {
            this.config = config;
        }

        private Map<String, Object> effectConfig() {
            return config;
        }

        private SQLiteEffectSession session() {
            return (SQLiteEffectSession) config.get("session");
        }

        private Session.Dialect dialect() {
            return (Session.Dialect) config.get("dialect");
        }

        /** @internal */
        public Object getSQL() {
            return dialect().buildSelectQuery(effectConfig());
        }

        /** @internal */
        public SQLiteEffectPreparedQuery _prepare() {
            if (session() == null) {
                throw new IllegalStateException(
                        "Cannot execute a query on a query builder. Please use a database instance instead.");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> f = (Map<String, Object>) effectConfig().get("fields");
            SQLiteEffectPreparedQuery query = session().prepareQuery(
                    dialect().sqlToQuery(getSQL()), DrizzleUtils.orderSelectedFields(f, java.util.List.of()), ExecuteMethod.all);
            query.joinsNotNullableMap = joinsNotNullableMap;
            return query;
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
    }
}
