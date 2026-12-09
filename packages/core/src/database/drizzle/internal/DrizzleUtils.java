package opencode.core.database.drizzle.internal;

import java.util.List;
import java.util.Map;

/**
 * Port of core/src/database/drizzle/internal/drizzle-utils.ts. STUB:drizzle-orm. Every function inspects drizzle's
 * runtime entity classes (Column, SQL, Subquery, Table symbols) which have no JVM counterpart.
 */
public final class DrizzleUtils {
    private DrizzleUtils() {}

    private static UnsupportedOperationException stub() {
        return new UnsupportedOperationException("stub: drizzle-orm");
    }

    public static Object getTableColumnsRuntime(Object table) {
        throw stub();
    }

    public static Object getViewSelectedFieldsRuntime(Object view) {
        throw stub();
    }

    public static Object orderSelectedFields(Map<String, Object> fields, List<String> pathPrefix) {
        throw stub();
    }

    public static Object mapUpdateSet(Object table, Map<String, Object> values) {
        long defined = values.values().stream().filter(v -> v != null).count();
        if (defined == 0) throw new RuntimeException("No values to set");
        throw stub();
    }

    public static Map<String, Object> mapResultRow(Object columns, List<Object> row, Map<String, Boolean> joinsNotNullableMap) {
        throw stub();
    }

    public static String getTableLikeName(Object table) {
        throw stub();
    }
}
