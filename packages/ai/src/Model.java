package opencode.ai;

import java.util.Map;

/**
 * Port of model.ts: a model on one provider's API, as plain data. What it does ({@code kind}), its IDs, the API it is
 * reached through with its host's connection, and what is known about it. Copy one with a record update; there is no
 * class to construct.
 *
 * <p>Upstream's per-kind {@code Fields} mapping is carried in {@link #fields}, keyed by the kind's field names
 * ({@code language}, {@code image}, {@code speech}, {@code transcription}, {@code video}, {@code decision},
 * {@code embedding}), each a {@link Deployment} or {@link LanguageFields}. The api and option values are typed by
 * their sibling modules (api.ts, schema), so they stay {@code Object} here.
 */
public record Model(String kind, String id, String provider, Object auth, Map<String, Object> fields) {

    /** What a media, decision or embedding model carries: its API and deployment defaults. */
    public record Deployment(Object api, Object transport, Object nativeOptions) {}

    /** What a language model carries beside its kind and IDs. */
    public record LanguageFields(
            Object api,
            Object options,
            Object capabilities,
            Object compatibility,
            Object limits,
            Object cost,
            Object modalities) {}

    /**
     * The language settings, or null for a model without them. {@code Provider.make} stores them as flat fields, like the
     * upstream object; a nested {@link LanguageFields} under {@code "language"} is read too.
     */
    public LanguageFields language() {
        if (fields == null) return null;
        if (fields.get("language") instanceof LanguageFields nested) return nested;
        if (!"language".equals(kind) || !fields.containsKey("api")) return null;
        return new LanguageFields(fields.get("api"), fields.get("options"), fields.get("capabilities"),
                fields.get("compatibility"), fields.get("limits"), fields.get("cost"), fields.get("modalities"));
    }

    /** Whether {@code value} is a model of {@code kind}. */
    public static boolean isModel(Object value, String kind) {
        if (value instanceof Model m) return kind.equals(m.kind());
        return value instanceof Map<?, ?> map && map.containsKey("kind") && kind.equals(map.get("kind"));
    }
}
