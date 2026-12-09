package opencode.core.tool;

import effect4j.schema.Rec;
import java.util.LinkedHashSet;
import java.util.Set;

/** Port of tool/model-policy.ts. Decides which built-in tools a model sees; {@code model} is a {@code Model.Info} record. */
public final class ModelPolicy {
    private ModelPolicy() {}

    private static final java.util.List<String> FULL_CODE_MODE_HIDDEN = java.util.List.of("glob", "grep", "webfetch");

    /** Upstream {@code ModelTools}. */
    public record ModelTools(Set<String> hidden, Set<String> direct) {}

    /** Upstream {@code modelTools(input)}. {@code model} may be null (upstream {@code model?: Model.Info}). */
    public static ModelTools modelTools(Rec model, boolean websearch, boolean fullCodeMode) {
        Set<String> hidden = new LinkedHashSet<>();
        if (!websearch) hidden.add("websearch");
        // Code Mode programs search and fetch through shell and their `fetch` global, so these tools only add noise.
        if (fullCodeMode) hidden.addAll(FULL_CODE_MODE_HIDDEN);

        // GPT-5+ edits with patch; every other model edits with edit and write.
        if (model != null) {
            hidden.addAll(usesPatch(model) ? java.util.List.of("edit", "write") : java.util.List.of("patch"));
        }
        return new ModelTools(hidden, new LinkedHashSet<>());
    }

    private static boolean usesPatch(Rec model) {
        String id = String.valueOf(model.get("id")).toLowerCase();
        String modelID = String.valueOf(model.get("modelID")).toLowerCase();
        return (id.contains("gpt-") || modelID.contains("gpt-"))
                && !id.contains("oss") && !modelID.contains("oss")
                && !id.contains("gpt-4") && !modelID.contains("gpt-4");
    }
}
