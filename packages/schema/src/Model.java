package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Model from "./model.js"}.
 * Statics: {@code Ref.parse} -> {@link #Ref_parse}; {@code Capabilities.default()} -> {@link #Capabilities_default};
 * {@code Info.default(providerID, id)} -> {@link #Info_default}.
 * {@code Event = { Updated, Definitions }} -> {@link #Event_Updated} / {@link #Event_Definitions}.
 * Re-exports {@code Compatibility, MaxTokensField, MediaInput, ReasoningField} from model-compatibility.
 */
public final class Model {
    private Model() {}

    public static final Schema<String> ID = Schema.string().branded("Model.ID");

    private static final Event.Definition Updated = Event.ephemeral("model.updated", Map.of());
    public static final Event.Definition Event_Updated = Updated;
    public static final List<Event.Definition> Event_Definitions = Event.inventory(Updated);

    public static final Schema<String> VariantID = Schema.string().branded("Model.VariantID");

    public static final Schema<Rec> Ref = Schema.struct(
            "id", ID,
            "providerID", Provider.ID,
            "variant", opencode.schema.Schema.optional(VariantID))
        .annotate("identifier", "Model.Ref");

    /** Upstream statics {@code Ref.parse}; throws {@code Error} on an invalid reference. */
    public static Rec Ref_parse(String input) {
        int providerEnd = input.indexOf("/");
        if (providerEnd <= 0) throw new RuntimeException("Invalid model reference: " + input);
        String providerID = input.substring(0, providerEnd);
        int variantStart = input.indexOf("#", providerEnd + 1);
        String id = variantStart == -1 ? input.substring(providerEnd + 1) : input.substring(providerEnd + 1, variantStart);
        String variant = variantStart == -1 ? null : input.substring(variantStart + 1);
        if (id.isEmpty() || providerID.contains("#") || (variant != null && (variant.isEmpty() || variant.contains("#"))))
            throw new RuntimeException("Invalid model reference: " + input);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("providerID", providerID);
        out.put("id", id);
        if (variant != null && !variant.isEmpty()) out.put("variant", variant);
        return Ref.make(out);
    }

    public static final Schema<Rec> Compatibility = ModelCompatibility.Compatibility;
    public static final Schema<Object> MaxTokensField = ModelCompatibility.MaxTokensField;
    public static final Schema<Object> MediaInput = ModelCompatibility.MediaInput;
    public static final Schema<Object> ReasoningField = ModelCompatibility.ReasoningField;

    public static final Schema<String> Family = Schema.string().branded("Model.Family");

    /**
     * What a model produces, from models.dev. Open-ended: new types keep being added. Only chat models are offered for
     * sessions; an unset type means chat. Realtime models that answer in speech are offered as voice models.
     * ("chat" | "decision" | "image" | "video" | "realtime" | "embedding" | "transcription" | string; plain String in Java.)
     */
    public static final Schema<Object> Type = Schema.<Object>union(
            Schema.literals("chat", "decision", "image", "video", "realtime", "embedding", "transcription"),
            Schema.string())
        .annotate("identifier", "Model.Type");

    /** Upstream {@code Settings.schema}: {@code Struct.pick(Provider.Settings.schema.fields, [compaction, cache, encoding])}. */
    public static final Schema<Rec> Settings_schema = Provider.Settings_schema.pick("compaction", "cache", "encoding");

    // Provider packages may define arbitrary model-level options beyond OpenCode's shared compaction policy.
    public static final List<Schema<?>> Settings_records = List.of(Schema.record(Schema.string(), Schema.any()));

    public static final Schema<Rec> Settings = Schema.structWithRest(Settings_schema, Settings_records)
        .annotate("identifier", "Model.Settings");

    // Variants switch request settings. The prompt cache belongs to the model, so a variant can't change it.
    private static final Schema<Rec> VariantSettings = Schema.structWithRest(Settings_schema.omit("cache"), Settings_records)
        .annotate("identifier", "Model.VariantSettings");

    public static final Map<String, Schema<?>> Overlays = Schema.fields(
        "settings", opencode.schema.Schema.optional(Settings),
        "headers", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.string())),
        "body", opencode.schema.Schema.optional(Schema.record(Schema.string(), Schema.any())));

    public static final Schema<Rec> Capabilities = Schema.struct(
            "tools", Schema.bool(),
            /** Freeform tool input formats advertised by the selected API. Absent or empty means JSON tools only. */
            "freeform", opencode.schema.Schema.optional(Schema.array(Tool.FreeformFormat)),
            "input", Schema.array(Schema.string()),
            "output", Schema.array(Schema.string()),
            /** Whether the model accepts a sampling temperature. Unknown when unset. */
            "temperature", opencode.schema.Schema.optional(Schema.bool()))
        .annotate("identifier", "Model.Capabilities");

    /** Upstream statics {@code Capabilities.default}. */
    public static Rec Capabilities_default() {
        return Rec.of("tools", true, "input", List.of("text", "image"), "output", List.of("text"));
    }

    public static final Schema<Rec> Cost = Schema.struct(
            "tier", opencode.schema.Schema.optional(Schema.struct(
                "type", Schema.tag("context"),
                "size", Schema.integer())),
            "input", Money.USDPerMillionTokens,
            "output", Money.USDPerMillionTokens,
            "cache", Schema.struct(
                "read", Money.USDPerMillionTokens,
                "write", Money.USDPerMillionTokens))
        .annotate("identifier", "Model.Cost");

    public static final Schema<Rec> Variant = Schema.struct(Schema.fieldsOf(
            Schema.fieldsOf(Schema.fields("id", VariantID), flat(Overlays)),
            "settings", opencode.schema.Schema.optional(VariantSettings)))
        .annotate("identifier", "Model.Variant");

    public static final Schema<Rec> Info = Schema.struct(Schema.fieldsOf(
            Schema.fieldsOf(
                Schema.fields(
                    "id", ID,
                    "modelID", ID,
                    "providerID", Provider.ID,
                    "canonical", opencode.schema.Schema.optional(Provider.ID),
                    "type", opencode.schema.Schema.optional(Type),
                    "family", opencode.schema.Schema.optional(Family),
                    "name", Schema.string(),
                    "compatibility", opencode.schema.Schema.optional(Compatibility),
                    "package", opencode.schema.Schema.optional(Provider.Package)),
                flat(Overlays)),
            "capabilities", Capabilities,
            "variants", Schema.array(Variant),
            "time", Schema.struct("released", Schema.finite()),
            "cost", Schema.array(Cost),
            "status", Schema.literals("alpha", "beta", "deprecated", "active"),
            "enabled", Schema.bool(),
            "limit", Schema.struct(
                "context", Schema.integer(),
                "input", opencode.schema.Schema.optional(Schema.integer()),
                "output", Schema.integer())))
        .annotate("identifier", "Model.Info");

    /** Upstream statics {@code Info.default}. */
    public static Rec Info_default(String providerID, String id) {
        return Rec.of(
            "id", id,
            "modelID", id,
            "providerID", providerID,
            "name", id,
            "capabilities", Capabilities_default(),
            "variants", List.of(),
            "time", Rec.of("released", 0),
            "cost", List.of(),
            "status", "active",
            "enabled", true,
            "limit", Rec.of("context", 200_000, "output", 32_000));
    }

    private static Object[] flat(Map<String, Schema<?>> fields) {
        Object[] kv = new Object[fields.size() * 2];
        int i = 0;
        for (Map.Entry<String, Schema<?>> e : fields.entrySet()) {
            kv[i++] = e.getKey();
            kv[i++] = e.getValue();
        }
        return kv;
    }
}
