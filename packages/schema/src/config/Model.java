package opencode.schema.config;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.Map;

/** Upstream {@code export * as ConfigModel from "./model.js"}. */
public final class Model {
    private Model() {}

    private static final Schema<String> ProviderID =
        opencode.schema.Provider.ID.check(Schema.isPattern("^[^/#]+$"));
    private static final Schema<String> ModelID =
        opencode.schema.Model.ID.check(Schema.isPattern("^[^#]+$"));
    private static final Schema<String> VariantID =
        opencode.schema.Model.VariantID.check(Schema.isPattern("^[^#]+$"));

    private static final Schema<Rec> Explicit = Schema.struct(
        "providerID", ProviderID,
        "model", ModelID,
        "variant", opencode.schema.Schema.optional(VariantID));

    public static final Schema<String> Short = Schema.<String>string()
        .check(Schema.isPattern("^[^/#]+/[^#]+(?:#[^#]+)?$"))
        .annotate("identifier", "Config.ModelShort");

    /** {@code Selection} type: the decoded {@link Rec} {@code {providerID, model, variant?}}. */
    public static final Schema<Rec> Selection = Schema.<Object>union(Short, Explicit)
        .pipe(Schema.<Object, Rec, Object>decodeTo(
            Explicit,
            input -> input instanceof String s ? parse(s) : input,
            input -> input))
        .annotate("identifier", "Config.ModelSelection");

    /** Equivalent of {@code Model.Ref.parse} mapped to the selection shape. */
    static Rec parse(String input) {
        int providerEnd = input.indexOf('/');
        if (providerEnd <= 0) throw new RuntimeException("Invalid model reference: " + input);
        String providerID = input.substring(0, providerEnd);
        int variantStart = input.indexOf('#', providerEnd + 1);
        String id = variantStart == -1 ? input.substring(providerEnd + 1) : input.substring(providerEnd + 1, variantStart);
        String variant = variantStart == -1 ? null : input.substring(variantStart + 1);
        if (id.isEmpty() || providerID.contains("#") || (variant != null && (variant.isEmpty() || variant.contains("#"))))
            throw new RuntimeException("Invalid model reference: " + input);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("providerID", providerID);
        m.put("model", id);
        if (variant != null && !variant.isEmpty()) m.put("variant", variant);
        return new Rec(m);
    }
}
