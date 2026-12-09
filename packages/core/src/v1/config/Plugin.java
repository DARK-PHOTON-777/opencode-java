package opencode.core.v1.config;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Port of v1/config/plugin.ts (namespace {@code ConfigPluginV1}). */
public final class Plugin {
    private Plugin() {}

    public static final Schema<Rec> Options = Schema.record(Schema.string(), Schema.unknown());

    /** {@code string | [string, Options]}. */
    public static final Schema<Object> Spec =
            Schema.union(Schema.string(), Schema.mutable(Schema.tuple(Schema.string(), Options)));
}
