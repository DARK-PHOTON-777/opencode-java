package opencode.core.plugin.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Port of plugin/provider/databricks.ts (DatabricksPlugin). stub:@opencode/plugin (plugin Context/define is not ported):
 * the pure transforms are implemented as static functions; {@link #effect} is unsupported until the plugin host exists.
 */
public final class Databricks {
    private Databricks() {}

    public static final String ID = "opencode.provider.databricks";

    /** ctx.integration.transform: the env method registered for integration "databricks". */
    public static Map<String, Object> method() {
        // models.dev also lists DATABRICKS_HOST, which only fills the base URL template.
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "env");
        m.put("names", List.of("DATABRICKS_TOKEN"));
        return m;
    }

    /** ctx.provider.transform: returns the new baseURL, or null when no update applies. */
    public static String baseURL(String hostEnv, Object baseURL) {
        // The template adds its own scheme, but Databricks tooling documents DATABRICKS_HOST with one.
        String host = hostEnv == null ? null : hostEnv.replaceFirst("(?i)^https?://", "").replaceFirst("/+$", "");
        if (host == null || host.isEmpty()) return null;
        if (!(baseURL instanceof String s) || !s.contains("${DATABRICKS_HOST}")) return null;
        return s.replace("${DATABRICKS_HOST}", host);
    }

    public static String baseURL(Object baseURL) {
        return baseURL(System.getenv("DATABRICKS_HOST"), baseURL);
    }

    /** ctx.model.transform: Databricks caches Claude only through explicit `cache_control` breakpoints. */
    public static boolean usesAnthropicCacheFormat(String modelIDOrId) {
        return modelIDOrId.contains("claude");
    }

    public static Object effect(Object ctx) {
        throw new UnsupportedOperationException("needs: packages/plugin/src/effect/plugin.ts");
    }
}
