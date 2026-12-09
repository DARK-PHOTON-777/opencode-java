package opencode.schema.config;

import effect4j.Duration;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.Map;

/** Upstream {@code export * as ConfigExperimental from "./experimental.js"}. */
public final class Experimental {
    private Experimental() {}

    private static <A> Schema<A> optional(Schema<A> s) {
        return opencode.schema.Schema.optional(s);
    }

    /** {@code Schema.DurationFromString}: a duration string such as {@code "60 minutes"} to a {@link Duration}. */
    private static final Schema<Object> DurationFromString = Schema.<String>string().transform(
        Schema.<Object>declare(v -> v instanceof Duration, "Duration"),
        (String s) -> (Object) Duration.fromInputUnsafe(s),
        (Object d) -> Duration.toMillis((Duration) d) + " millis");

    private static Schema<Object> generate(String tool, String kind) {
        return Schema.<Object>union(
                Schema.bool(),
                Schema.struct(
                    "model", optional(Model.Selection).annotate("description",
                        "Default model for the " + tool + " tool when the agent doesn't choose one, as providerID/modelID. "
                            + "Falls back to automatic selection when it isn't available.")))
            .optionalKey()
            .annotate("description",
                "Settings for the " + tool + " tool, which is offered while a connected provider has " + kind + " model.");
    }

    private static Map<String, Schema<?>> fields() {
        Map<String, Schema<?>> f = new LinkedHashMap<>();
        f.put("portable_shell_scanner", optional(Schema.bool()).annotate("description",
            "Deprecated: the built-in shell permission scanner is now always enabled."));
        f.put("codemode_vm", optional(Schema.bool()).annotate("description",
            "Deprecated: ignored because Code Mode always runs on the VM."));
        f.put("all_flags", optional(Schema.bool()).annotate("description",
            "Enable all flags except opt-in-only flags on any build channel, like OPENCODE_FLAGS=all. Per-flag config "
                + "settings take precedence over all_flags; false leaves the build defaults in effect."));
        for (Map.Entry<String, String> e : Flag.registry.entrySet()) {
            String key = e.getKey();
            String description = e.getValue();
            f.put(key, optional(Schema.bool()).annotate("description",
                Flag.optInOnly.contains(key) || Flag.localOnly.contains(key)
                    ? description
                    : description + " Defaults to on in local and dev builds and off in releases."));
        }
        f.put("video_generate", generate("generate_video", "a video"));
        f.put("part_rows", optional(Schema.bool()).annotate("description",
            "Write each assistant part as its own session_part row instead of rewriting the whole message on every "
                + "event. Defaults to true; set false to fall back to whole-message writes."));
        f.put("image_generate", generate("generate_image", "an image"));
        f.put("subagent_depth", optional(opencode.schema.Schema.NonNegativeInt).annotate("description",
            "Maximum subagent nesting depth. Defaults to 1."));
        f.put("location_idle_timeout", optional(Schema.<Object>union(DurationFromString, Schema.literal(false)))
            .annotate("description",
                "How long a location can go without session activity before its services are unloaded. Running "
                    + "sessions and background jobs keep a location loaded. Set to false to never unload (default: \"60 minutes\")"));
        f.put("machine_relays", optional(Schema.<Object>union(
                Schema.array(opencode.schema.Machine.RelayUrl), Schema.literal(false)))
            .annotate("description",
                "Iroh relay server URLs (`http://` or `https://`) for machine connections. Omit to use n0's public "
                    + "relays, set to `false` or `[]` to disable relays (direct UDP only), or provide one or more custom "
                    + "relay URLs. Changes take effect on server restart."));
        f.put("policies", optional(Schema.array(Policy.Info)).annotate("description",
            "Deprecated: use top-level policies. Ordered policies controlling access to configured resources"));
        return f;
    }

    /** {@code ConfigExperimental.Info} class schema ({@code Info} is its decoded {@link Rec}). */
    public static final Schema<Rec> Info = Schema.clazz("ConfigExperimental.Info", fields());
}
