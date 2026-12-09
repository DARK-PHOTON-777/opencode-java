package opencode.core.modelsdev;

import effect4j.Option;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Upstream core/src/models-dev/v1.ts. models.dev v1 catalogs ({@code /api.json}) are converted to the v2 shape. v1 can't
 * say everything v2 does (one API per model, broad modality kinds), so a converted catalog behaves as v1 did.
 */
public final class V1 {
    private V1() {}

    private static final Schema<Number> Price = Schema.finite();

    private static Schema<Rec> priceFields(Object... extra) {
        Map<String, Schema<?>> f = new LinkedHashMap<>();
        f.put("input", Schema.optional(Price));
        f.put("output", Schema.optional(Price));
        f.put("cache_read", Schema.optional(Price));
        f.put("cache_write", Schema.optional(Price));
        for (int i = 0; i < extra.length; i += 2) f.put((String) extra[i], (Schema<?>) extra[i + 1]);
        return Schema.struct(f);
    }

    private static final Schema<Rec> Cost = priceFields(
            "tiers",
            Schema.optional(Schema.array(Schema.struct(
                    "tier", Schema.struct("size", Schema.finite()),
                    "input", Schema.optional(Price),
                    "output", Schema.optional(Price),
                    "cache_read", Schema.optional(Price),
                    "cache_write", Schema.optional(Price)))));

    private static final Schema<Rec> Model = Schema.struct(
            "id", Schema.string(),
            "name", Schema.string(),
            "type", Schema.optional(Schema.string()),
            "family", Schema.optional(Schema.string()),
            "release_date", Schema.string(),
            "status", Schema.optional(Schema.string()),
            "reasoning", Schema.optional(Schema.bool()),
            "reasoning_options", Schema.optional(Schema.array(Schema.struct(
                    "type", Schema.string(),
                    "values", Schema.optional(Schema.array(Schema.nullOr(Schema.string()))),
                    "min", Schema.optional(Schema.finite()),
                    "max", Schema.optional(Schema.finite())))),
            "temperature", Schema.optional(Schema.bool()),
            "tool_call", Schema.optional(Schema.bool()),
            "interleaved", Schema.optional(Schema.union(
                    Schema.bool(), Schema.string(), Schema.struct("field", Schema.string()))),
            "cost", Schema.optional(Cost),
            "limit", Schema.optional(Schema.record(Schema.string(), Schema.finite())),
            "modalities", Schema.optional(Schema.struct(
                    "input", Schema.array(Schema.string()), "output", Schema.array(Schema.string()))),
            "experimental", Schema.optional(Schema.struct(
                    "modes", Schema.optional(Schema.record(Schema.string(), Schema.struct(
                            "cost", Schema.optional(Cost),
                            "provider", Schema.optional(Schema.struct(
                                    "body", Schema.optional(Schema.record(Schema.string(), Schema.unknown())),
                                    "headers", Schema.optional(Schema.record(Schema.string(), Schema.string()))))))))),
            "provider", Schema.optional(Schema.struct(
                    "npm", Schema.optional(Schema.string()),
                    "api", Schema.optional(Schema.string()),
                    "shape", Schema.optional(Schema.string()))));

    private static final Schema<Rec> Provider = Schema.struct(
            "id", Schema.string(),
            "name", Schema.string(),
            "env", Schema.array(Schema.string()),
            "npm", Schema.string(),
            "api", Schema.optional(Schema.string()),
            "models", Schema.record(Schema.string(), Schema.unknown()));

    private static final Schema<Rec> HasNpm = Schema.struct("npm", Schema.string());

    /** v1 providers always name an AI SDK package ({@code npm}); v2 providers never do. */
    public static boolean isV1(Map<String, Object> catalog) {
        return catalog.values().stream().anyMatch(p -> Schema.decodeUnknownOption(HasNpm, p).isSome());
    }

    public static Map<String, Object> toV2(Map<String, Object> catalog) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : catalog.entrySet()) {
            Rec provider = Schema.decodeUnknownOption(Provider, e.getValue()).getOrNull();
            if (provider == null) continue;
            Map<String, Object> models = new LinkedHashMap<>();
            for (var m : provider.rec("models").entrySet()) {
                Rec model = Schema.decodeUnknownOption(Model, m.getValue()).getOrNull();
                if (model != null) models.put(m.getKey(), convertModel(model, provider));
            }
            Map<String, Object> v2 = new LinkedHashMap<>();
            v2.put("id", provider.get("id"));
            v2.put("name", provider.get("name"));
            v2.put("env", provider.get("env"));
            v2.put("models", models);
            out.put(e.getKey(), v2);
        }
        return out;
    }

    // The AI SDK packages that call the Responses API unless told otherwise.
    private static final Set<String> RESPONSES_BY_DEFAULT = Set.of("@ai-sdk/openai", "@ai-sdk/azure", "@ai-sdk/xai");

    private static void put(Map<String, Object> m, String k, Object v) {
        if (v != null) m.put(k, v);
    }

    private static Map<String, Object> convertModel(Rec model, Rec provider) {
        Rec mp = model.optRec("provider").orElse(null);
        String npm = mp != null && mp.has("npm") ? mp.str("npm") : provider.str("npm");
        String shape = mp != null && mp.has("shape") ? mp.str("shape") : null;
        String protocol = "responses".equals(shape) || (shape == null && RESPONSES_BY_DEFAULT.contains(npm))
                ? "responses"
                : "chat-completions";
        Object interleaved = model.get("interleaved");
        String field = interleaved instanceof String s ? s : interleaved instanceof Rec r ? r.str("field") : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", model.get("id"));
        out.put("type", model.has("type") ? model.get("type") : "chat");
        out.put("name", model.get("name"));
        put(out, "family", model.get("family"));
        out.put("release_date", model.get("release_date"));
        put(out, "status", model.get("status"));
        out.put("modalities", model.has("modalities")
                ? model.get("modalities")
                : Map.of("input", List.of("text"), "output", List.of("text")));
        Map<String, Object> caps = new LinkedHashMap<>();
        caps.put("tools", Map.of("supported", model.has("tool_call") ? model.get("tool_call") : false));
        caps.put("reasoning", reasoning(model));
        put(caps, "temperature", model.get("temperature"));
        out.put("capabilities", caps);
        put(out, "limit", model.get("limit"));
        if (model.has("cost")) out.put("cost", cost(model.rec("cost")));
        Map<String, Object> api = new LinkedHashMap<>();
        String baseUrl = mp != null && mp.has("api") ? mp.str("api") : provider.has("api") ? provider.str("api") : "";
        api.put("base_url", baseUrl);
        api.put("sdk", Map.of("aisdk", npm));
        if (field != null && !field.isEmpty()) api.put("compatibility", Map.of("reasoning_field", field));
        out.put("api", Map.of(protocol, api));
        Rec exp = model.optRec("experimental").orElse(null);
        if (exp != null && exp.has("modes")) {
            Map<String, Object> modes = new LinkedHashMap<>();
            for (var e : exp.rec("modes").entrySet()) {
                Rec mode = (Rec) e.getValue();
                Map<String, Object> m = new LinkedHashMap<>();
                if (mode.has("cost")) m.put("cost", cost(mode.rec("cost")));
                Rec p = mode.optRec("provider").orElse(null);
                if (p != null) {
                    put(m, "body", p.get("body"));
                    put(m, "headers", p.get("headers"));
                }
                modes.put(e.getKey(), m);
            }
            out.put("experimental", Map.of("modes", modes));
        }
        return out;
    }

    private static Map<String, Object> reasoning(Rec model) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (!(model.has("reasoning") && model.bool("reasoning"))) {
            out.put("supported", false);
            return out;
        }
        List<Rec> options = model.has("reasoning_options") ? model.recs("reasoning_options") : List.of();
        Rec effort = options.stream().filter(o -> "effort".equals(o.get("type"))).findFirst().orElse(null);
        Rec budget = options.stream().filter(o -> "budget_tokens".equals(o.get("type"))).findFirst().orElse(null);
        out.put("supported", true);
        if (options.stream().anyMatch(o -> "toggle".equals(o.get("type")))) out.put("toggle", true);
        if (effort != null) {
            List<Object> values = new ArrayList<>();
            if (effort.has("values"))
                for (Object v : effort.list("values")) if (v != null && !"null".equals(v)) values.add(v);
            out.put("effort", values);
        }
        if (budget != null) {
            Map<String, Object> b = new LinkedHashMap<>();
            if (budget.has("min")) b.put("min", budget.get("min"));
            if (budget.has("max")) b.put("max", budget.get("max"));
            out.put("budget", b);
        }
        return out;
    }

    // v1 tiers are context bands; v2 says the same with `context` overrides.
    private static Map<String, Object> cost(Rec input) {
        List<Rec> tiers = input.has("tiers") ? input.recs("tiers") : List.of();
        Map<String, Object> inCache = new LinkedHashMap<>();
        put(inCache, "read", input.get("cache_read"));
        put(inCache, "write", input.get("cache_write"));
        List<Object> inOverrides = new ArrayList<>();
        List<Object> outOverrides = new ArrayList<>();
        for (Rec tier : tiers) {
            Map<String, Object> when = Map.of("context", Map.of("gt", tier.rec("tier").get("size")));
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("when", when);
            put(o, "price", tier.get("input"));
            Map<String, Object> c = new LinkedHashMap<>();
            put(c, "read", tier.get("cache_read"));
            put(c, "write", tier.get("cache_write"));
            o.put("cache", c);
            inOverrides.add(o);
            Map<String, Object> oo = new LinkedHashMap<>();
            oo.put("when", when);
            put(oo, "price", tier.get("output"));
            outOverrides.add(oo);
        }
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("price", input.has("input") ? input.get("input") : 0);
        in.put("cache", inCache);
        in.put("overrides", inOverrides);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("price", input.has("output") ? input.get("output") : 0);
        o.put("overrides", outOverrides);
        return Map.of("text", Map.of("input", in, "output", o));
    }
}
