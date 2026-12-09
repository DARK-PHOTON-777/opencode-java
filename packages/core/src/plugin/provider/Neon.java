package opencode.core.plugin.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Port of plugin/provider/neon.ts (NeonPlugin). stub:@opencode/plugin (host Context not ported); pure data exposed. */
public final class Neon {
    private Neon() {}

    public static final String ID = "opencode.provider.neon";

    /** ctx.integration.transform: env method for integration "neon". */
    public static Map<String, Object> method() {
        // models.dev also lists NEON_AI_GATEWAY_BASE_URL, which only fills the base URL template.
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "env");
        m.put("names", List.of("NEON_AI_GATEWAY_TOKEN"));
        return m;
    }

    public static Object effect(Object ctx) {
        throw new UnsupportedOperationException("needs: packages/plugin/src/effect/plugin.ts");
    }
}
