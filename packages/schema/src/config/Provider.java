package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as ConfigProvider from "./provider.js"}. {@code Cache}, {@code Cost}, {@code Limit} and
 * {@code ModelConfig} are module-private upstream and private here; their schemas are reachable through {@link #Info}.
 * {@code Schema.UndefinedOr(Schema.Json)} record values are {@code Schema.json()} (undefined has no Java value).
 */
public final class Provider {
    private Provider() {}

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    private static Object[] flatten(Map<String, Schema<?>> m) {
        Object[] kv = new Object[m.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : m.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }

    private static List<Schema<?>> settingsRecords() {
        return List.of(Schema.record(Schema.string(), Schema.json()));
    }

    public static final Schema<Rec> Settings = Schema.structWithRest(
            Schema.struct(opencode.schema.Provider.Settings.fields()), settingsRecords())
        .annotate("identifier", "Config.Provider.Settings");

    public static final Schema<Rec> ModelSettings = Schema.structWithRest(
            Schema.struct(opencode.schema.Model.Settings.fields()), settingsRecords())
        .annotate("identifier", "Config.Model.Settings");

    private static final Schema<Rec> JsonRecord = Schema.record(Schema.string(), Schema.json());

    public static final Map<String, Schema<?>> Overlays = Schema.fields(
        "settings", optional(Settings),
        "headers", optional(Schema.record(Schema.string(), Schema.string())),
        "body", optional(JsonRecord));

    private static final Map<String, Schema<?>> ModelOverlays = Schema.fields(
        "settings", optional(ModelSettings),
        "headers", optional(Schema.record(Schema.string(), Schema.string())),
        "body", optional(JsonRecord));

    /** {@code Config.Provider.Request} class schema. */
    public static final Schema<Rec> Request = Schema.clazz("Config.Provider.Request", Schema.fields(
        "headers", Overlays.get("headers"),
        "body", Overlays.get("body")));

    private static final Schema<Rec> Cache = Schema.clazz("Config.Model.Cost.Cache", Schema.fields(
        "read", optional(opencode.schema.Money.USDPerMillionTokens),
        "write", optional(opencode.schema.Money.USDPerMillionTokens)));

    private static final Schema<Rec> Cost = Schema.clazz("Config.Model.Cost", Schema.fields(
        "tier", optional(Schema.struct("type", Schema.literal("context"), "size", Schema.integer())),
        "input", opencode.schema.Money.USDPerMillionTokens,
        "output", opencode.schema.Money.USDPerMillionTokens,
        "cache", optional(Cache)));

    private static final Schema<Rec> Limit = Schema.clazz("Config.Model.Limit", Schema.fields(
        "context", optional(Schema.integer()),
        "input", optional(Schema.integer()),
        "output", optional(Schema.integer())));

    // models.dev v2's `capabilities.reasoning`. OpenCode builds the model's variants from it; no control means none.
    public static final Schema<Object> Reasoning = Schema.<Object>union(
            Schema.struct("supported", Schema.literal(false)),
            Schema.struct(
                "supported", Schema.literal(true),
                "toggle", optional(Schema.bool()),
                "effort", optional(Schema.array(Schema.string())),
                "budget", optional(Schema.struct(
                    "min", optional(Schema.integer()),
                    "max", optional(Schema.integer())))))
        .annotate("identifier", "Config.Model.Reasoning");

    private static Schema<Rec> capabilities() {
        Map<String, Schema<?>> fields = opencode.schema.Model.Capabilities.fields();
        // Partial: unset fields fall back to the base model's capabilities, then the defaults.
        return Schema.struct(Schema.fields(
                "tools", optional(cast(fields.get("tools"))),
                "freeform", fields.get("freeform"),
                "input", optional(cast(fields.get("input"))),
                "output", optional(cast(fields.get("output"))),
                "temperature", fields.get("temperature"),
                "reasoning", optional(Reasoning)))
            .annotate("identifier", "Config.Model.Capabilities");
    }

    @SuppressWarnings("unchecked")
    private static <A> Schema<A> cast(Schema<?> s) {
        return (Schema<A>) s;
    }

    private static Schema<Rec> variantSettings() {
        Map<String, Schema<?>> fields = new LinkedHashMap<>(opencode.schema.Model.Settings.fields());
        // The prompt cache belongs to the model, so a variant can't change it.
        fields.remove("cache");
        return Schema.structWithRest(Schema.struct(fields), settingsRecords())
            .annotate("identifier", "Config.Model.VariantSettings");
    }

    private static Schema<Rec> variant() {
        Map<String, Schema<?>> fields = Schema.fieldsOf(
            Schema.fields("id", opencode.schema.Model.VariantID), flatten(ModelOverlays));
        fields.put("settings", optional(variantSettings()));
        return Schema.struct(fields);
    }

    private static Schema<Rec> modelConfig() {
        Map<String, Schema<?>> fields = Schema.fields(
            "modelID", optional(opencode.schema.Model.ID),
            "type", optional(opencode.schema.Model.Type),
            "family", optional(opencode.schema.Model.Family),
            "name", optional(Schema.string()),
            "releaseDate", optional(Schema.<String>string()
                .check(Schema.isPattern("^\\d{4}-\\d{2}(-\\d{2})?$"))
                .annotate("description", "Release date as YYYY-MM-DD or YYYY-MM")),
            "compatibility", optional(opencode.schema.Model.Compatibility),
            "package", optional(Schema.string()));
        fields = Schema.fieldsOf(fields, flatten(ModelOverlays));
        fields = Schema.fieldsOf(fields,
            "capabilities", optional(capabilities()),
            "variants", optional(Schema.array(variant())),
            "cost", optional(Schema.<Object>union(Cost, Schema.array(Cost))),
            "disabled", optional(Schema.bool()),
            "limit", optional(Limit));
        return Schema.clazz("Config.Model", fields);
    }

    private static final Schema<Rec> ModelConfig = modelConfig();

    /** {@code Config.Provider} class schema ({@code Info} is its decoded {@link Rec}). */
    public static final Schema<Rec> Info = Schema.clazz("Config.Provider", Schema.fieldsOf(
        Schema.fieldsOf(
            Schema.fields(
                "canonical", optional(opencode.schema.Provider.ID),
                "name", optional(Schema.string()),
                "env", optional(Schema.array(Schema.string())),
                "package", optional(Schema.string()),
                // Defaults for every model of this provider; model compatibility overrides individual fields.
                "compatibility", optional(opencode.schema.ModelCompatibility.ProviderCompatibility)),
            flatten(Overlays)),
        "models", optional(Schema.record(Schema.string(), ModelConfig))));
}
