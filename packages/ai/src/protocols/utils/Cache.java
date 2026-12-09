package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/cache.ts: shared counter and lifetime mapping for provider cache lowering.

import effect4j.Effect;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.schema.Options.CacheHint;

public final class Cache {
    private Cache() {}

    public static final class Breakpoints {
        public int remaining;
        public int dropped;

        Breakpoints(int remaining) {
            this.remaining = remaining;
        }
    }

    public static Breakpoints newBreakpoints(int cap) {
        return new Breakpoints(cap);
    }

    /** Spends one breakpoint, or records it as dropped once the budget is gone. */
    public static boolean take(Breakpoints breakpoints) {
        if (breakpoints.remaining <= 0) {
            breakpoints.dropped += 1;
            return false;
        }
        breakpoints.remaining -= 1;
        return true;
    }

    public static <E> Effect<Void, E> warnDropped(Breakpoints breakpoints, String protocol, int cap) {
        if (breakpoints.dropped == 0) return Effect.void_();
        return Effect.logWarning(protocol + ": dropped " + breakpoints.dropped
                + " cache breakpoint(s); the API allows at most " + cap + " per request.");
    }

    /** A fresh `cacheControl` lowering: at most four breakpoints per request. */
    public static Function<CacheHint, Map<String, Object>> cacheControl() {
        Breakpoints breakpoints = newBreakpoints(4);
        return cache -> {
            if (cache == null || !take(breakpoints)) return null;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "ephemeral");
            out.put("ttl", cache.ttl());
            return out;
        };
    }

    /**
     * OpenAI's request-level lifetime. `prompt_cache_retention` takes only "24h" (or "in_memory") and is the only
     * control before GPT-5.6; every other lifetime goes to `prompt_cache_options.ttl`, which GPT-5.6+, Kimi and
     * DeepInfra read.
     */
    public static Map<String, Object> openAIRequestTTL(String ttl) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ttl == null) return out;
        if ("24h".equals(ttl)) {
            out.put("prompt_cache_retention", ttl);
            return out;
        }
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("ttl", ttl);
        out.put("prompt_cache_options", options);
        return out;
    }
}
