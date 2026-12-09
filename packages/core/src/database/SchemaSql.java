package opencode.core.database;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Port of core/src/database/schema.sql.ts. Drizzle `integer()` columns are modelled as {@link IntegerColumn}. */
public final class SchemaSql {
    private SchemaSql() {}

    /** integer().notNull().$default(...).$onUpdate(...) */
    public record IntegerColumn(boolean notNull, Supplier<Long> $default, Supplier<Long> $onUpdate) {}

    public static final Map<String, IntegerColumn> Timestamps;

    static {
        Map<String, IntegerColumn> m = new LinkedHashMap<>();
        m.put("time_created", new IntegerColumn(true, System::currentTimeMillis, null));
        m.put("time_updated", new IntegerColumn(true, null, System::currentTimeMillis));
        Timestamps = java.util.Collections.unmodifiableMap(m);
    }
}
